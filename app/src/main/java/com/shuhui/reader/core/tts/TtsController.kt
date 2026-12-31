package com.shuhui.reader.core.tts

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.shuhui.reader.core.model.TtsEngineMode
import com.shuhui.reader.core.reader.ReadingBlockKind
import com.shuhui.reader.core.reader.ReadingIrParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale

data class TtsUiState(
    val isReady: Boolean = false,
    val isPlaying: Boolean = false,
    val currentParagraphIndex: Int = -1,
    val currentSentenceIndex: Int = -1,
    val currentSentenceText: String = "",
    val currentParagraphPreview: String = "",
    val activeEngineLabel: String = "微软自然语音",
    val speechRate: Float = 1.0f,
    val sleepRemainingSeconds: Int = 0,
    val sleepPresetMinutes: Int = 0
)

/**
 * 三引擎融合语音合成控制器（借鉴语阅「读着听、听着读，进度接得上」）：
 * - 引擎 1：免 Key 微软 Edge 在线自然语音（带下一句后台预取，零间隙连播）
 * - 引擎 2：离线 Sherpa-ONNX Kokoro 多音色神经语音
 * - 引擎 3：系统原生 Android TTS（离线自动兜底）
 * - 句子级精准高亮跟随 + 自动跳过脚注块 + 跨章连播
 */
class TtsController(
    context: Context,
    private val scope: CoroutineScope,
    private val sherpaManager: SherpaOnnxTtsManager? = null,
    private val engineModeProvider: () -> TtsEngineMode = { TtsEngineMode.EDGE_ONLINE },
    private val edgeVoiceIdProvider: () -> String = { "zh-CN-XiaoxiaoNeural" },
    private val useSherpaProvider: () -> Boolean = { false },
    private val speakerIdProvider: () -> Int = { SherpaOnnxTtsManager.DEFAULT_SPEAKER_ID },
    private val onError: (String) -> Unit
) {
    companion object {
        val SPEED_OPTIONS = listOf(0.8f, 1.0f, 1.25f, 1.5f, 2.0f)
        val SLEEP_OPTIONS = listOf(0, 15, 30, 60)
    }

    private val appContext = context.applicationContext
    private val edgeEngine = EdgeTtsEngine(appContext)
    private val _state = MutableStateFlow(TtsUiState())
    val state: StateFlow<TtsUiState> = _state.asStateFlow()

    init {
        TtsLiveCloudNotifier.activeController = this
    }

    private var activeBookTitle: String = "书荟听书"
    private var activeChapterTitle: String = ""
    private var activeCoverPath: String? = null

    private fun syncLiveCloud() {
        TtsLiveCloudNotifier.activeController = this
        TtsLiveCloudNotifier.update(
            context = appContext,
            state = _state.value,
            bookTitle = activeBookTitle,
            chapterTitle = activeChapterTitle,
            totalParagraphs = paragraphs.size,
            coverImagePath = activeCoverPath
        )
    }

    private var tts: TextToSpeech? = null
    private var initializing = false
    private var pendingStartTarget: Pair<Int, Int>? = null // (paraIdx, sentIdx)
    private var paragraphs: List<String> = emptyList()
    private var sentenceCache: List<List<String>> = emptyList()
    private var skipFlags: List<Boolean> = emptyList()
    private var onNeedNextChapter: (() -> Unit)? = null
    private var onParagraphChanged: ((Int) -> Unit)? = null
    private var sleepJob: Job? = null
    private var edgePlayJob: Job? = null
    private var edgePrefetchKey: String = ""
    private var edgePrefetchDeferred: Deferred<ByteArray>? = null

    private fun resolveActiveEngine(): TtsEngineMode {
        val desired = engineModeProvider()
        return when (desired) {
            TtsEngineMode.EDGE_ONLINE -> TtsEngineMode.EDGE_ONLINE
            TtsEngineMode.OFFLINE_KOKORO -> {
                if (sherpaManager?.isReady() == true) TtsEngineMode.OFFLINE_KOKORO else TtsEngineMode.SYSTEM
            }
            TtsEngineMode.SYSTEM -> {
                if (useSherpaProvider() && sherpaManager?.isReady() == true) TtsEngineMode.OFFLINE_KOKORO
                else TtsEngineMode.SYSTEM
            }
        }
    }

    private fun ensureSystemEngineReady(andSpeakTarget: Pair<Int, Int>? = null) {
        if (_state.value.isReady && tts != null) {
            if (andSpeakTarget != null) speakSentenceWithSystem(andSpeakTarget.first, andSpeakTarget.second)
            return
        }
        pendingStartTarget = andSpeakTarget
        if (initializing) return
        initializing = true
        runCatching {
            tts = TextToSpeech(appContext) { status ->
                initializing = false
                if (status == TextToSpeech.SUCCESS) {
                    val engine = tts ?: return@TextToSpeech
                    runCatching {
                        val cnResult = engine.setLanguage(Locale.SIMPLIFIED_CHINESE)
                        if (cnResult == TextToSpeech.LANG_MISSING_DATA || cnResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                            engine.setLanguage(Locale.CHINA)
                        }
                    }
                    engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {}

                        override fun onDone(utteranceId: String?) {
                            scope.launch(Dispatchers.Main) {
                                val cur = _state.value
                                val expectedId = "shuhui_utt_${cur.currentParagraphIndex}_${cur.currentSentenceIndex}"
                                if (cur.isPlaying && (utteranceId == null || utteranceId == expectedId)) {
                                    advanceOneSentence()
                                }
                            }
                        }

                        @Suppress("OVERRIDE_DEPRECATION")
                        override fun onError(utteranceId: String?) {
                            scope.launch(Dispatchers.Main) {
                                _state.value = _state.value.copy(isPlaying = false)
                                onError("语音合成朗读出错，请检查系统 TTS 引擎")
                            }
                        }

                        override fun onError(utteranceId: String?, errorCode: Int) {
                            scope.launch(Dispatchers.Main) {
                                _state.value = _state.value.copy(isPlaying = false)
                                onError("语音朗读异常 (代码 $errorCode)")
                            }
                        }
                    })
                    _state.value = _state.value.copy(isReady = true)
                    val target = pendingStartTarget
                    pendingStartTarget = null
                    if (target != null) {
                        scope.launch(Dispatchers.Main) {
                            speakSentenceWithSystem(
                                target.first.coerceIn(0, (paragraphs.size - 1).coerceAtLeast(0)),
                                target.second.coerceAtLeast(0)
                            )
                        }
                    }
                } else {
                    pendingStartTarget = null
                    scope.launch(Dispatchers.Main) {
                        onError("系统未启用可用的中文语音合成 (TTS) 服务")
                    }
                }
            }
        }.onFailure {
            initializing = false
            pendingStartTarget = null
            onError("无法连接系统 TTS 服务")
        }
    }

    fun bindChapterParagraphs(
        newParagraphs: List<String>,
        onParagraphFocus: (Int) -> Unit,
        onChapterFinished: () -> Unit,
        bookTitle: String = "书荟听书",
        chapterTitle: String = "",
        coverImagePath: String? = null
    ) {
        val parsedBlocks = newParagraphs.mapIndexed { idx, raw ->
            val block = ReadingIrParser.parseChapter(raw).firstOrNull()
            val clean = block?.text ?: ReadingIrParser.stripMarkers(raw)
            val isFootnote = block?.kind == ReadingBlockKind.FOOTNOTE
            Triple(clean, block?.sentences ?: ReadingIrParser.splitSentences(clean), isFootnote)
        }
        paragraphs = parsedBlocks.map { it.first }
        sentenceCache = parsedBlocks.map { it.second.ifEmpty { listOf(it.first) } }
        skipFlags = parsedBlocks.map { it.third || it.first.isBlank() }
        cancelEdgePrefetch()

        onParagraphChanged = onParagraphFocus
        onNeedNextChapter = onChapterFinished
        activeBookTitle = bookTitle.ifBlank { "书荟听书" }
        activeChapterTitle = chapterTitle
        activeCoverPath = coverImagePath
        if (_state.value.isPlaying) {
            // 跨章后自动从新章第 0 句无缝继续
            speakAt(0, 0)
        } else if (_state.value.currentParagraphIndex >= 0) {
            syncLiveCloud()
        }
    }

    fun startFromParagraph(index: Int, sentenceIndex: Int = 0) {
        if (paragraphs.isEmpty()) {
            onError("当前章节无可朗读正文")
            return
        }
        val safeIdx = findNextSpeakableParagraph(index.coerceIn(0, paragraphs.lastIndex))
        if (safeIdx < 0) {
            onNeedNextChapter?.invoke()
            return
        }
        _state.value = _state.value.copy(isPlaying = true)
        speakAt(safeIdx, sentenceIndex)
    }

    fun togglePlayPause() {
        val s = _state.value
        if (s.isPlaying) {
            stopAllAudioEngines()
            _state.value = s.copy(isPlaying = false)
            syncLiveCloud()
        } else {
            val idx = if (s.currentParagraphIndex in paragraphs.indices) s.currentParagraphIndex else 0
            val sent = if (s.currentSentenceIndex >= 0) s.currentSentenceIndex else 0
            startFromParagraph(idx, sent)
        }
    }

    fun previousParagraph() {
        val curP = _state.value.currentParagraphIndex
        val curS = _state.value.currentSentenceIndex
        if (curP in sentenceCache.indices && curS > 0) {
            startFromParagraph(curP, curS - 1)
            return
        }
        var target = (curP - 1).coerceAtLeast(0)
        while (target > 0 && skipFlags.getOrElse(target) { false }) target--
        if (paragraphs.isNotEmpty()) {
            startFromParagraph(target, 0)
        }
    }

    fun nextParagraph() {
        advanceOneSentence()
    }

    fun cycleSpeed() {
        val cur = _state.value.speechRate
        val nextIdx = (SPEED_OPTIONS.indexOfFirst { kotlin.math.abs(it - cur) < 0.02f } + 1) % SPEED_OPTIONS.size
        val nextRate = SPEED_OPTIONS[nextIdx]
        runCatching { tts?.setSpeechRate(nextRate) }
        cancelEdgePrefetch()
        _state.value = _state.value.copy(speechRate = nextRate)
        syncLiveCloud()
        if (_state.value.isPlaying && _state.value.currentParagraphIndex in paragraphs.indices) {
            speakAt(_state.value.currentParagraphIndex, _state.value.currentSentenceIndex.coerceAtLeast(0))
        }
    }

    fun cycleSleepTimer() {
        val curMin = _state.value.sleepPresetMinutes
        val nextMin = SLEEP_OPTIONS[(SLEEP_OPTIONS.indexOf(curMin) + 1) % SLEEP_OPTIONS.size]
        setSleepTimer(nextMin)
    }

    fun setSleepTimer(minutes: Int) {
        sleepJob?.cancel()
        if (minutes <= 0) {
            _state.value = _state.value.copy(sleepPresetMinutes = 0, sleepRemainingSeconds = 0)
            syncLiveCloud()
            return
        }
        val totalSec = minutes * 60
        _state.value = _state.value.copy(sleepPresetMinutes = minutes, sleepRemainingSeconds = totalSec)
        syncLiveCloud()
        sleepJob = scope.launch(Dispatchers.Main) {
            var rem = totalSec
            while (rem > 0) {
                delay(1000L)
                rem--
                _state.value = _state.value.copy(sleepRemainingSeconds = rem)
                if (rem % 10 == 0 || rem <= 5) {
                    syncLiveCloud()
                }
            }
            stop()
        }
    }

    fun stop() {
        sleepJob?.cancel()
        pendingStartTarget = null
        stopAllAudioEngines()
        _state.value = _state.value.copy(
            isPlaying = false,
            currentParagraphIndex = -1,
            currentSentenceIndex = -1,
            currentSentenceText = "",
            currentParagraphPreview = "",
            sleepPresetMinutes = 0,
            sleepRemainingSeconds = 0
        )
        TtsLiveCloudNotifier.cancel(appContext)
    }

    private fun stopAllAudioEngines() {
        edgePlayJob?.cancel()
        edgePlayJob = null
        cancelEdgePrefetch()
        edgeEngine.stopPlayback()
        runCatching { tts?.stop() }
        sherpaManager?.stopPlayback()
    }

    private fun cancelEdgePrefetch() {
        edgePrefetchDeferred?.cancel()
        edgePrefetchDeferred = null
        edgePrefetchKey = ""
    }

    private fun findNextSpeakableParagraph(startIdx: Int): Int {
        var idx = startIdx.coerceAtLeast(0)
        while (idx in paragraphs.indices && (skipFlags.getOrElse(idx) { false } || paragraphs[idx].isBlank())) {
            idx++
        }
        return if (idx in paragraphs.indices) idx else -1
    }

    private fun findNextSentenceTarget(curP: Int, curS: Int): Pair<Int, Int>? {
        val sents = sentenceCache.getOrNull(curP).orEmpty()
        if (curS + 1 < sents.size) return curP to (curS + 1)
        val nextP = findNextSpeakableParagraph(curP + 1)
        return if (nextP >= 0) nextP to 0 else null
    }

    private fun advanceOneSentence() {
        val next = findNextSentenceTarget(_state.value.currentParagraphIndex, _state.value.currentSentenceIndex)
        if (next != null) {
            speakAt(next.first, next.second)
        } else if (paragraphs.isNotEmpty()) {
            onNeedNextChapter?.invoke()
        }
    }

    private fun speakAt(paraIdx: Int, sentIdx: Int) {
        val safeP = findNextSpeakableParagraph(paraIdx)
        if (safeP < 0) {
            if (paragraphs.isNotEmpty()) onNeedNextChapter?.invoke()
            return
        }
        val sents = sentenceCache.getOrNull(safeP).orEmpty()
        val safeS = sentIdx.coerceIn(0, (sents.size - 1).coerceAtLeast(0))
        val sentenceText = sents.getOrNull(safeS)?.trim().orEmpty().ifBlank { paragraphs[safeP] }
        val mode = resolveActiveEngine()

        _state.value = _state.value.copy(
            isPlaying = true,
            currentParagraphIndex = safeP,
            currentSentenceIndex = safeS,
            currentSentenceText = sentenceText,
            currentParagraphPreview = sentenceText.replace('\n', ' ').take(48),
            activeEngineLabel = mode.label
        )
        syncLiveCloud()
        onParagraphChanged?.invoke(safeP)

        when (mode) {
            TtsEngineMode.EDGE_ONLINE -> speakSentenceWithEdge(safeP, safeS, sentenceText)
            TtsEngineMode.OFFLINE_KOKORO -> speakSentenceWithSherpa(safeP, safeS, sentenceText)
            TtsEngineMode.SYSTEM -> {
                edgePlayJob?.cancel()
                edgeEngine.stopPlayback()
                sherpaManager?.stopPlayback()
                ensureSystemEngineReady(andSpeakTarget = safeP to safeS)
            }
        }
    }

    private fun speakSentenceWithEdge(paraIdx: Int, sentIdx: Int, sentenceText: String) {
        edgePlayJob?.cancel()
        edgeEngine.stopPlayback()
        runCatching { tts?.stop() }
        sherpaManager?.stopPlayback()

        val voiceId = edgeVoiceIdProvider().ifBlank { "zh-CN-XiaoxiaoNeural" }
        val speed = _state.value.speechRate
        val key = "$paraIdx:$sentIdx:$voiceId:$speed"

        edgePlayJob = scope.launch(Dispatchers.Main) {
            try {
                // 优先命中下一句预取缓存，实现零等待无缝播报
                val audioBytes = if (edgePrefetchKey == key && edgePrefetchDeferred != null) {
                    val def = edgePrefetchDeferred!!
                    edgePrefetchDeferred = null
                    edgePrefetchKey = ""
                    def.await()
                } else {
                    cancelEdgePrefetch()
                    edgeEngine.synthesizeSentence(sentenceText, voiceId, speed)
                }

                // 同步在后台预取下一句音频
                val nextTarget = findNextSentenceTarget(paraIdx, sentIdx)
                if (nextTarget != null) {
                    val nextText = sentenceCache.getOrNull(nextTarget.first)?.getOrNull(nextTarget.second).orEmpty()
                    if (nextText.isNotBlank()) {
                        val nextKey = "${nextTarget.first}:${nextTarget.second}:$voiceId:$speed"
                        edgePrefetchKey = nextKey
                        edgePrefetchDeferred = scope.async(Dispatchers.IO) {
                            edgeEngine.synthesizeSentence(nextText, voiceId, speed)
                        }
                    }
                }

                edgeEngine.playMp3Bytes(audioBytes)
                if (_state.value.isPlaying && _state.value.currentParagraphIndex == paraIdx && _state.value.currentSentenceIndex == sentIdx) {
                    advanceOneSentence()
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                // 在线语音超时/断网时自动无缝降级到离线 Kokoro 或系统语音，绝不中断阅读
                if (!_state.value.isPlaying) return@launch
                if (sherpaManager?.isReady() == true) {
                    onError("微软在线语音暂不可用，已自动切至离线 Kokoro")
                    _state.value = _state.value.copy(activeEngineLabel = TtsEngineMode.OFFLINE_KOKORO.label)
                    speakSentenceWithSherpa(paraIdx, sentIdx, sentenceText)
                } else {
                    onError("微软在线语音暂不可用（${err.message?.take(28) ?: "网络异常"}），已切至系统语音")
                    _state.value = _state.value.copy(activeEngineLabel = TtsEngineMode.SYSTEM.label)
                    ensureSystemEngineReady(andSpeakTarget = paraIdx to sentIdx)
                }
            }
        }
    }

    private fun speakSentenceWithSherpa(paraIdx: Int, sentIdx: Int, sentenceText: String) {
        edgePlayJob?.cancel()
        edgeEngine.stopPlayback()
        runCatching { tts?.stop() }
        val sherpa = sherpaManager
        if (sherpa == null || !sherpa.isReady()) {
            ensureSystemEngineReady(andSpeakTarget = paraIdx to sentIdx)
            return
        }
        sherpa.speakParagraph(
            text = sentenceText,
            speed = _state.value.speechRate,
            speakerId = speakerIdProvider(),
            onCompleted = {
                if (_state.value.isPlaying) {
                    advanceOneSentence()
                }
            },
            onFailure = { msg ->
                _state.value = _state.value.copy(isPlaying = false)
                syncLiveCloud()
                onError(msg)
            }
        )
    }

    private fun speakSentenceWithSystem(paraIdx: Int, sentIdx: Int) {
        val text = sentenceCache.getOrNull(paraIdx)?.getOrNull(sentIdx)?.trim()
            ?.ifBlank { paragraphs.getOrNull(paraIdx).orEmpty() }
            ?: return
        val engine = tts ?: return
        runCatching {
            engine.setSpeechRate(_state.value.speechRate)
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, Bundle(), "shuhui_utt_${paraIdx}_$sentIdx")
        }
    }

    fun shutdown() {
        sleepJob?.cancel()
        stopAllAudioEngines()
        TtsLiveCloudNotifier.cancel(appContext)
        if (TtsLiveCloudNotifier.activeController === this) {
            TtsLiveCloudNotifier.activeController = null
        }
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
    }
}
