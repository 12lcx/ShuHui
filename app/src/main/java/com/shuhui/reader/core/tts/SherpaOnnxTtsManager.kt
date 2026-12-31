package com.shuhui.reader.core.tts

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.StatFs
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.shuhui.reader.core.ai.OfflineModelStage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import kotlin.math.max

data class OfflineTtsUiState(
    val stage: OfflineModelStage = OfflineModelStage.OFF,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = SherpaOnnxTtsManager.TOTAL_EXPECTED_BYTES,
    val speedBytesPerSec: Long = 0L,
    val modelDiskBytes: Long = 0L,
    val errorMessage: String? = null
) {
    val progress: Float
        get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

data class KokoroVoiceOption(
    val sid: Int,
    val label: String,
    val genderTag: String,
    val styleHint: String
)

/**
 * k2-fsa/sherpa-onnx（Apache-2.0）Kokoro-multi-lang v1.0（int8）多音色离线听书管理器：
 * - 内置 8 个中文男女声音色（晓晓/晓伊/小贝/小妮/云健/云希/云夏/云扬）
 * - 默认关闭：不下载、不加载、零磁盘与内存占用，自动走系统 TextToSpeech
 * - 开启后：从 hf-mirror.com 主线（huggingface.co 备线）按文件断点续传下载（约 163MB）
 * - 采用 4 线程 + 双句生产者/消费者预合成流水线，连续听书句间几乎零停顿
 * - 关闭开关立即取消下载/播报、释放原生内存并删除模型文件
 */
class SherpaOnnxTtsManager(context: Context) {

    data class ModelFileSpec(val relPath: String, val sizeBytes: Long)

    companion object {
        const val MODEL_DISPLAY_NAME = "Kokoro v1.0 多音色 (中英双语)"
        const val DEFAULT_SPEAKER_ID = 47 // 晓晓（女声）

        val CHINESE_VOICES = listOf(
            KokoroVoiceOption(47, "晓晓", "女", "温润自然"),
            KokoroVoiceOption(48, "晓伊", "女", "轻柔清亮"),
            KokoroVoiceOption(45, "小贝", "女", "活泼明快"),
            KokoroVoiceOption(46, "小妮", "女", "知性平缓"),
            KokoroVoiceOption(49, "云健", "男", "沉稳讲史"),
            KokoroVoiceOption(50, "云希", "男", "清朗小说"),
            KokoroVoiceOption(51, "云夏", "男", "年轻活力"),
            KokoroVoiceOption(52, "云扬", "男", "新闻播音")
        )

        private const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        private val REPO_BASES = listOf(
            "https://hf-mirror.com/csukuangfj/kokoro-int8-multi-lang-v1_0/resolve/main/",
            "https://huggingface.co/csukuangfj/kokoro-int8-multi-lang-v1_0/resolve/main/"
        )

        val MODEL_FILES = listOf(
            ModelFileSpec("model.int8.onnx", 114202993L),
            ModelFileSpec("voices.bin", 28200960L),
            ModelFileSpec("lexicon-zh.txt", 2365182L),
            ModelFileSpec("lexicon-us-en.txt", 5956885L),
            ModelFileSpec("tokens.txt", 687L),
            ModelFileSpec("date-zh.fst", 59154L),
            ModelFileSpec("number-zh.fst", 64482L),
            ModelFileSpec("phone-zh.fst", 88630L),
            ModelFileSpec("dict/hmm_model.utf8", 519739L),
            ModelFileSpec("dict/idf.utf8", 5998717L),
            ModelFileSpec("dict/jieba.dict.utf8", 5071204L),
            ModelFileSpec("dict/stop_words.utf8", 8974L),
            ModelFileSpec("dict/user.dict.utf8", 829194L),
            ModelFileSpec("dict/pos_dict/char_state_tab.utf8", 327139L),
            ModelFileSpec("dict/pos_dict/prob_emit.utf8", 1687686L),
            ModelFileSpec("dict/pos_dict/prob_start.utf8", 4347L),
            ModelFileSpec("dict/pos_dict/prob_trans.utf8", 124159L)
        )

        val TOTAL_EXPECTED_BYTES: Long = MODEL_FILES.sumOf { it.sizeBytes }
    }

    private val modelDir = File(context.filesDir, "models/sherpa_kokoro_v1_0")
    private val legacyMeloDir = File(context.filesDir, "models/sherpa_melo_zh_en")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val engineMutex = Mutex()
    private var prepareJob: Job? = null
    private var speakJob: Job? = null

    @Volatile
    private var offlineTts: OfflineTts? = null

    @Volatile
    private var activeTrack: AudioTrack? = null

    @Volatile
    private var cancelSpeakingFlag: Boolean = false

    @Volatile
    private var activeDownloadCall: okhttp3.Call? = null

    private val downloadClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private val _state = MutableStateFlow(initialStateSnapshot())
    val state: StateFlow<OfflineTtsUiState> = _state.asStateFlow()

    private fun initialStateSnapshot(): OfflineTtsUiState {
        val disk = computeDiskBytes()
        return OfflineTtsUiState(
            stage = OfflineModelStage.OFF,
            downloadedBytes = disk.coerceAtMost(TOTAL_EXPECTED_BYTES),
            modelDiskBytes = disk
        )
    }

    fun isReady(): Boolean = _state.value.stage == OfflineModelStage.READY && offlineTts != null

    fun enableAndPrepare() {
        if (isReady()) return
        if (prepareJob?.isActive == true) return

        prepareJob = scope.launch {
            runCatching {
                // 清理旧版单音色 MeloTTS 目录，避免占双倍空间
                if (legacyMeloDir.exists()) runCatching { legacyMeloDir.deleteRecursively() }
                modelDir.mkdirs()

                if (!areAllFilesComplete()) {
                    val already = computeDiskBytes()
                    val needed = (TOTAL_EXPECTED_BYTES - already).coerceAtLeast(0L) + 120L * 1024L * 1024L
                    val available = StatFs(modelDir.absolutePath).availableBytes
                    if (available < needed) {
                        val needMb = (needed / (1024L * 1024L)).coerceAtLeast(1L)
                        val availMb = (available / (1024L * 1024L)).coerceAtLeast(0L)
                        throw IllegalStateException("手机剩余空间不足（需约 ${needMb}MB，当前可用 ${availMb}MB）")
                    }
                    downloadAllFilesWithResume()
                }

                _state.update {
                    it.copy(
                        stage = OfflineModelStage.VERIFYING,
                        downloadedBytes = TOTAL_EXPECTED_BYTES,
                        totalBytes = TOTAL_EXPECTED_BYTES,
                        speedBytesPerSec = 0L,
                        errorMessage = null
                    )
                }
                if (!areAllFilesComplete()) {
                    throw IllegalStateException("模型文件不完整，请点击重试")
                }

                loadEngineInternal()
            }.onFailure { err ->
                if (err is CancellationException || !isActive) return@onFailure
                val disk = computeDiskBytes()
                _state.update {
                    it.copy(
                        stage = OfflineModelStage.ERROR,
                        downloadedBytes = disk.coerceAtMost(TOTAL_EXPECTED_BYTES),
                        speedBytesPerSec = 0L,
                        modelDiskBytes = disk,
                        errorMessage = err.message ?: "Kokoro 语音模型准备失败"
                    )
                }
            }
        }
    }

    fun getDiskBytes(): Long = computeDiskBytes()

    fun cancelDownload() {
        runCatching { activeDownloadCall?.cancel() }
        activeDownloadCall = null
        prepareJob?.cancel()
        prepareJob = null
        val disk = computeDiskBytes()
        _state.update {
            it.copy(
                stage = OfflineModelStage.OFF,
                downloadedBytes = disk.coerceAtMost(TOTAL_EXPECTED_BYTES),
                totalBytes = TOTAL_EXPECTED_BYTES,
                speedBytesPerSec = 0L,
                modelDiskBytes = disk,
                errorMessage = null
            )
        }
    }

    fun disableAndDelete() {
        runCatching { activeDownloadCall?.cancel() }
        activeDownloadCall = null
        prepareJob?.cancel()
        prepareJob = null
        stopPlayback()
        scope.launch {
            engineMutex.withLock {
                runCatching { offlineTts?.release() }
                offlineTts = null
            }
            runCatching { modelDir.deleteRecursively() }
            runCatching { legacyMeloDir.deleteRecursively() }
            _state.value = OfflineTtsUiState(
                stage = OfflineModelStage.OFF,
                downloadedBytes = 0L,
                totalBytes = TOTAL_EXPECTED_BYTES,
                speedBytesPerSec = 0L,
                modelDiskBytes = 0L,
                errorMessage = null
            )
        }
    }

    fun releaseOnDestroy() {
        runCatching { activeDownloadCall?.cancel() }
        activeDownloadCall = null
        prepareJob?.cancel()
        prepareJob = null
        stopPlayback()
        scope.launch {
            engineMutex.withLock {
                runCatching { offlineTts?.release() }
                offlineTts = null
            }
        }
    }

    fun stopPlayback() {
        cancelSpeakingFlag = true
        speakJob?.cancel()
        speakJob = null
        val track = activeTrack
        activeTrack = null
        if (track != null) {
            runCatching {
                track.pause()
                track.flush()
                track.release()
            }
        }
    }

    /**
     * 使用 Kokoro v1.0 预合成流水线播报一段文字；正常读完回调 onCompleted（主线程）。
     */
    fun speakParagraph(
        text: String,
        speed: Float,
        speakerId: Int = DEFAULT_SPEAKER_ID,
        onCompleted: () -> Unit,
        onFailure: (String) -> Unit
    ) {
        stopPlayback()
        cancelSpeakingFlag = false
        val safeText = text.trim()
        if (safeText.isEmpty()) {
            scope.launch(Dispatchers.Main) { onCompleted() }
            return
        }
        val engine = offlineTts
        if (engine == null || !isReady()) {
            scope.launch(Dispatchers.Main) { onFailure("Kokoro 语音模型未就绪") }
            return
        }

        speakJob = scope.launch(Dispatchers.IO) {
            var track: AudioTrack? = null
            try {
                val sampleRate = runCatching { engine.sampleRate() }.getOrDefault(24000).coerceAtLeast(8000)
                val minBufBytes = AudioTrack.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_FLOAT
                ).coerceAtLeast(4096)

                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(max(minBufBytes * 2, sampleRate * 4 / 2))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                activeTrack = track
                track.play()

                val safeSpeed = speed.coerceIn(0.6f, 2.5f)
                val safeSid = speakerId.coerceIn(45, 52)
                val chunks = splitIntoSentences(safeText)
                val pcmQueue = Channel<com.k2fsa.sherpa.onnx.GeneratedAudio>(capacity = 2)

                // 生产者：后台预先合成下 1～2 句，播当前句时不等待，消除句间卡顿
                val producerJob = launch(Dispatchers.IO) {
                    try {
                        for (chunk in chunks) {
                            if (!isActive || cancelSpeakingFlag) break
                            val generated = engineMutex.withLock {
                                if (!isActive || cancelSpeakingFlag) null
                                else engine.generate(chunk, safeSid, safeSpeed)
                            }
                            if (generated != null && generated.samples.isNotEmpty() && !cancelSpeakingFlag) {
                                pcmQueue.send(generated)
                            }
                        }
                    } finally {
                        pcmQueue.close()
                    }
                }

                // 消费者：连续写入 AudioTrack 播放，句间几乎零停顿
                for (audio in pcmQueue) {
                    if (!isActive || cancelSpeakingFlag) break
                    val samples = audio.samples
                    var offset = 0
                    val block = 4096
                    while (offset < samples.size && isActive && !cancelSpeakingFlag) {
                        val len = (samples.size - offset).coerceAtMost(block)
                        val written = runCatching {
                            track.write(samples, offset, len, AudioTrack.WRITE_BLOCKING)
                        }.getOrDefault(-1)
                        if (written <= 0) break
                        offset += written
                    }
                }
                producerJob.cancel()

                val finishedNormally = isActive && !cancelSpeakingFlag
                if (finishedNormally) {
                    withContext(Dispatchers.Main) {
                        onCompleted()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (!cancelSpeakingFlag && isActive) {
                    withContext(Dispatchers.Main) {
                        onFailure("离线听书合成异常：${e.message?.take(60) ?: "未知错误"}")
                    }
                }
            } finally {
                if (activeTrack === track) activeTrack = null
                runCatching {
                    track?.pause()
                    track?.flush()
                    track?.release()
                }
            }
        }
    }

    private fun splitIntoSentences(text: String): List<String> {
        val raw = text.split(Regex("""(?<=[。！？；!?;])"""))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (raw.isEmpty()) return listOf(text)
        val merged = mutableListOf<String>()
        val buf = StringBuilder()
        for (part in raw) {
            if (buf.length + part.length <= 160) {
                buf.append(part)
            } else {
                if (buf.isNotEmpty()) merged.add(buf.toString())
                buf.clear()
                buf.append(part)
            }
        }
        if (buf.isNotEmpty()) merged.add(buf.toString())
        return merged.ifEmpty { listOf(text) }
    }

    private suspend fun loadEngineInternal() {
        _state.update {
            it.copy(
                stage = OfflineModelStage.LOADING,
                downloadedBytes = TOTAL_EXPECTED_BYTES,
                totalBytes = TOTAL_EXPECTED_BYTES,
                speedBytesPerSec = 0L,
                modelDiskBytes = computeDiskBytes(),
                errorMessage = null
            )
        }
        engineMutex.withLock {
            if (offlineTts != null) return@withLock
            val ruleFsts = listOf(
                File(modelDir, "phone-zh.fst"),
                File(modelDir, "date-zh.fst"),
                File(modelDir, "number-zh.fst")
            ).filter { it.exists() }.joinToString(",") { it.absolutePath }

            val lexiconPaths = listOf(
                File(modelDir, "lexicon-us-en.txt"),
                File(modelDir, "lexicon-zh.txt")
            ).filter { it.exists() }.joinToString(",") { it.absolutePath }

            val kokoroConfig = OfflineTtsKokoroModelConfig(
                model = File(modelDir, "model.int8.onnx").absolutePath,
                voices = File(modelDir, "voices.bin").absolutePath,
                tokens = File(modelDir, "tokens.txt").absolutePath,
                dataDir = "",
                lexicon = lexiconPaths,
                lang = "",
                dictDir = File(modelDir, "dict").absolutePath,
                lengthScale = 1.0f
            )
            val modelConfig = OfflineTtsModelConfig(
                kokoro = kokoroConfig,
                numThreads = 4,
                debug = false,
                provider = "cpu"
            )
            val config = OfflineTtsConfig(
                model = modelConfig,
                ruleFsts = ruleFsts,
                ruleFars = "",
                maxNumSentences = 2,
                silenceScale = 0.06f
            )
            offlineTts = OfflineTts(assetManager = null, config = config)
        }
        _state.update {
            it.copy(
                stage = OfflineModelStage.READY,
                downloadedBytes = TOTAL_EXPECTED_BYTES,
                totalBytes = TOTAL_EXPECTED_BYTES,
                speedBytesPerSec = 0L,
                modelDiskBytes = computeDiskBytes(),
                errorMessage = null
            )
        }
    }

    private suspend fun downloadAllFilesWithResume() {
        var finishedBytes = 0L
        var lastSpeedCheckAt = System.currentTimeMillis()
        var bytesSinceCheck = 0L
        var currentSpeed = 0L

        val ctx = currentCoroutineContext()
        for (spec in MODEL_FILES) {
            if (!ctx.isActive) return
            val target = File(modelDir, spec.relPath)
            val part = File(modelDir, "${spec.relPath}.part")
            target.parentFile?.mkdirs()

            if (target.exists() && target.length() == spec.sizeBytes) {
                finishedBytes += spec.sizeBytes
                continue
            }

            var fileDone = false
            var lastErr: Exception? = null
            for (base in REPO_BASES) {
                if (!ctx.isActive) return
                val url = base + spec.relPath
                try {
                    val resumeFrom = if (part.exists()) part.length().coerceAtLeast(0L) else 0L
                    if (resumeFrom == spec.sizeBytes) {
                        part.renameTo(target)
                        fileDone = true
                        finishedBytes += spec.sizeBytes
                        break
                    }
                    val reqBuilder = Request.Builder()
                        .url(url)
                        .header("User-Agent", DESKTOP_UA)
                    val actualResume = if (resumeFrom in 1 until spec.sizeBytes) {
                        reqBuilder.header("Range", "bytes=$resumeFrom-")
                        resumeFrom
                    } else 0L

                    val call = downloadClient.newCall(reqBuilder.build())
                    activeDownloadCall = call
                    try {
                        call.execute().use { resp ->
                            if (!resp.isSuccessful && resp.code != 206) {
                                throw IllegalStateException("HTTP ${resp.code}")
                            }
                            val append = resp.code == 206 && actualResume > 0L
                            var localWritten = if (append) actualResume else 0L
                            FileOutputStream(part, append).use { out ->
                                val input = resp.body.byteStream()
                                val buf = ByteArray(64 * 1024)
                                while (ctx.isActive) {
                                    val read = input.read(buf)
                                    if (read <= 0) break
                                    out.write(buf, 0, read)
                                    localWritten += read
                                    bytesSinceCheck += read
                                    val now = System.currentTimeMillis()
                                    val dt = now - lastSpeedCheckAt
                                    if (dt >= 350L) {
                                        currentSpeed = (bytesSinceCheck * 1000L / dt.coerceAtLeast(1L))
                                        lastSpeedCheckAt = now
                                        bytesSinceCheck = 0L
                                        val totalNow = (finishedBytes + localWritten).coerceAtMost(TOTAL_EXPECTED_BYTES)
                                        _state.update {
                                            it.copy(
                                                stage = OfflineModelStage.DOWNLOADING,
                                                downloadedBytes = totalNow,
                                                totalBytes = TOTAL_EXPECTED_BYTES,
                                                speedBytesPerSec = currentSpeed,
                                                modelDiskBytes = totalNow,
                                                errorMessage = null
                                            )
                                        }
                                    }
                                }
                            }
                            if (!ctx.isActive) return
                            if (part.length() != spec.sizeBytes) {
                                throw IllegalStateException("下载长度不匹配 (${spec.relPath})")
                            }
                            if (target.exists()) target.delete()
                            if (!part.renameTo(target)) {
                                part.copyTo(target, overwrite = true)
                                part.delete()
                            }
                            finishedBytes += spec.sizeBytes
                            fileDone = true
                        }
                    } finally {
                        if (activeDownloadCall === call) activeDownloadCall = null
                    }
                    if (fileDone) break
                } catch (e: Exception) {
                    if (e is CancellationException || !ctx.isActive) throw CancellationException("下载已取消")
                    lastErr = e
                }
            }
            if (!fileDone) {
                throw IllegalStateException("下载 ${spec.relPath} 失败：${lastErr?.message?.take(60) ?: "网络异常"}")
            }
            _state.update {
                it.copy(
                    stage = OfflineModelStage.DOWNLOADING,
                    downloadedBytes = finishedBytes.coerceAtMost(TOTAL_EXPECTED_BYTES),
                    totalBytes = TOTAL_EXPECTED_BYTES,
                    speedBytesPerSec = currentSpeed,
                    modelDiskBytes = finishedBytes,
                    errorMessage = null
                )
            }
        }
    }

    private fun areAllFilesComplete(): Boolean {
        return MODEL_FILES.all { spec ->
            val f = File(modelDir, spec.relPath)
            f.exists() && f.length() == spec.sizeBytes
        }
    }

    private fun computeDiskBytes(): Long {
        if (!modelDir.exists()) return 0L
        return modelDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }
}
