package com.shuhui.reader.core.ai

import android.content.Context
import android.os.StatFs
import dev.ffmpegkit.llama.Llama
import dev.ffmpegkit.llama.LlamaConfig
import dev.ffmpegkit.llama.LlamaModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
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
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

enum class OfflineModelStage {
    OFF,
    DOWNLOADING,
    VERIFYING,
    LOADING,
    READY,
    ERROR
}

data class OfflineTranslateUiState(
    val stage: OfflineModelStage = OfflineModelStage.OFF,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = LocalOfflineTranslateManager.EXPECTED_SIZE_BYTES,
    val speedBytesPerSec: Long = 0L,
    val modelDiskBytes: Long = 0L,
    val errorMessage: String? = null
) {
    val progress: Float
        get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

/**
 * Hy-MT3 1.8B 本地离线翻译管理器：
 * - 关闭状态：不下载、不加载、不占任何磁盘与内存空间
 * - 开启状态：自动检查存储空间 → 支持断点续传下载 Hy-MT3-1.8B-Q4_K_M.gguf（ModelScope 主线 + HF-Mirror/HF 备线）
 *           → SHA-256 完整性校验 → llama.cpp (arm64-v8a) 本地加载 → 阅读器划词/选段完全离线翻译
 * - 关闭开关：立即取消下载、卸载释放内存并彻底删除模型文件，恢复小体积
 */
class LocalOfflineTranslateManager(context: Context) {

    companion object {
        const val MODEL_DISPLAY_NAME = "Hy-MT3 1.8B (Q4_K_M)"
        const val MODEL_FILE_NAME = "Hy-MT3-1.8B-Q4_K_M.gguf"
        const val EXPECTED_SIZE_BYTES = 1348432160L
        const val EXPECTED_SHA256 = "bae6e591103654ff43ef0de7d1492f6e6df1f955505f6bb2cc52e86fc399a942"
        private const val MIN_REQUIRED_FREE_BYTES = EXPECTED_SIZE_BYTES + 260L * 1024L * 1024L

        private const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        val DOWNLOAD_URLS = listOf(
            "https://modelscope.cn/models/Tencent-Hunyuan/Hy-MT3-1.8B-GGUF/resolve/master/Hy-MT3-1.8B-Q4_K_M.gguf",
            "https://hf-mirror.com/tencent/Hy-MT3-1.8B-GGUF/resolve/main/Hy-MT3-1.8B-Q4_K_M.gguf",
            "https://huggingface.co/tencent/Hy-MT3-1.8B-GGUF/resolve/main/Hy-MT3-1.8B-Q4_K_M.gguf"
        )
    }

    private val modelDir = File(context.filesDir, "models/hy_mt3")
    private val modelFile = File(modelDir, MODEL_FILE_NAME)
    private val partFile = File(modelDir, "$MODEL_FILE_NAME.part")
    private val verifiedMarker = File(modelDir, "$MODEL_FILE_NAME.verified")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inferenceMutex = Mutex()
    private var prepareJob: Job? = null

    @Volatile
    private var loadedModel: LlamaModel? = null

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
    val state: StateFlow<OfflineTranslateUiState> = _state.asStateFlow()

    private fun initialStateSnapshot(): OfflineTranslateUiState {
        val disk = if (modelFile.exists()) modelFile.length() else if (partFile.exists()) partFile.length() else 0L
        return OfflineTranslateUiState(
            stage = OfflineModelStage.OFF,
            downloadedBytes = disk,
            modelDiskBytes = disk
        )
    }

    fun isReady(): Boolean = _state.value.stage == OfflineModelStage.READY && loadedModel?.isLoaded == true

    fun enableAndPrepare() {
        if (isReady()) return
        if (prepareJob?.isActive == true) return

        prepareJob = scope.launch {
            runCatching {
                modelDir.mkdirs()

                // 1. 若本地模型已完整存在且校验过，直接加载
                if (isModelVerifiedOnDisk()) {
                    loadModelInternal()
                    return@launch
                }

                // 2. 若未下载完成，检查可用磁盘空间并执行断点续传下载
                if (!modelFile.exists() || modelFile.length() != EXPECTED_SIZE_BYTES) {
                    val alreadyPart = if (partFile.exists()) partFile.length() else 0L
                    val needed = (EXPECTED_SIZE_BYTES - alreadyPart).coerceAtLeast(0L) + 260L * 1024L * 1024L
                    val available = StatFs(modelDir.absolutePath).availableBytes
                    if (available < needed) {
                        val needGb = "%.2f".format(needed / (1024f * 1024f * 1024f))
                        val availGb = "%.2f".format(available / (1024f * 1024f * 1024f))
                        throw IllegalStateException("手机剩余空间不足（需要约 ${needGb}GB，当前可用 ${availGb}GB）")
                    }
                    downloadWithResume()
                }

                // 3. SHA-256 完整性校验
                _state.update {
                    it.copy(
                        stage = OfflineModelStage.VERIFYING,
                        downloadedBytes = EXPECTED_SIZE_BYTES,
                        totalBytes = EXPECTED_SIZE_BYTES,
                        speedBytesPerSec = 0L,
                        errorMessage = null
                    )
                }
                val actualSha = computeSha256(modelFile)
                if (!actualSha.equals(EXPECTED_SHA256, ignoreCase = true)) {
                    modelFile.delete()
                    verifiedMarker.delete()
                    throw IllegalStateException("模型 SHA-256 校验未通过，已清理损坏文件，请点击重试")
                }
                verifiedMarker.writeText("${modelFile.length()}|${modelFile.lastModified()}|$EXPECTED_SHA256")

                // 4. 加载到端侧内存
                loadModelInternal()
            }.onFailure { err ->
                if (!isActive) return@onFailure
                val disk = if (modelFile.exists()) modelFile.length() else if (partFile.exists()) partFile.length() else 0L
                _state.update {
                    it.copy(
                        stage = OfflineModelStage.ERROR,
                        downloadedBytes = disk,
                        modelDiskBytes = disk,
                        speedBytesPerSec = 0L,
                        errorMessage = err.message ?: "模型准备失败，请检查网络或存储空间"
                    )
                }
            }
        }
    }

    private fun isModelVerifiedOnDisk(): Boolean {
        if (!modelFile.exists() || modelFile.length() != EXPECTED_SIZE_BYTES) return false
        if (!verifiedMarker.exists()) return false
        val expectedText = "${modelFile.length()}|${modelFile.lastModified()}|$EXPECTED_SHA256"
        return runCatching { verifiedMarker.readText().trim() == expectedText }.getOrDefault(false)
    }

    private suspend fun downloadWithResume() = withContext(Dispatchers.IO) {
        var lastErr: Throwable? = null
        for (url in DOWNLOAD_URLS) {
            if (!isActive) return@withContext
            try {
                val existingLen = if (partFile.exists()) partFile.length() else 0L
                if (existingLen > EXPECTED_SIZE_BYTES) {
                    partFile.delete()
                }
                val resumeFrom = if (partFile.exists()) partFile.length() else 0L

                val reqBuilder = Request.Builder()
                    .url(url)
                    .header("User-Agent", DESKTOP_UA)
                if (resumeFrom in 1 until EXPECTED_SIZE_BYTES) {
                    reqBuilder.header("Range", "bytes=$resumeFrom-")
                }

                val call = downloadClient.newCall(reqBuilder.build())
                activeDownloadCall = call
                try {
                    call.execute().use { resp ->
                    if (resp.code == 416) {
                        partFile.delete()
                        throw IllegalStateException("HTTP 416 断点偏移失效，已重置分片准备重下")
                    }
                    if (!resp.isSuccessful && resp.code != 206) {
                        throw IllegalStateException("HTTP ${resp.code}")
                    }
                    val appendMode = resp.code == 206 && resumeFrom > 0L
                    var written = if (appendMode) resumeFrom else 0L
                    val total = EXPECTED_SIZE_BYTES

                    _state.update {
                        it.copy(
                            stage = OfflineModelStage.DOWNLOADING,
                            downloadedBytes = written,
                            totalBytes = total,
                            modelDiskBytes = written,
                            speedBytesPerSec = 0L,
                            errorMessage = null
                        )
                    }

                    var lastTickMs = System.currentTimeMillis()
                    var bytesSinceTick = 0L

                    resp.body.byteStream().use { input ->
                        FileOutputStream(partFile, appendMode).use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (isActive) {
                                val r = input.read(buf)
                                if (r <= 0) break
                                out.write(buf, 0, r)
                                written += r
                                bytesSinceTick += r

                                val now = System.currentTimeMillis()
                                val dt = now - lastTickMs
                                if (dt >= 350L) {
                                    val speed = (bytesSinceTick * 1000L) / dt.coerceAtLeast(1L)
                                    _state.update {
                                        it.copy(
                                            stage = OfflineModelStage.DOWNLOADING,
                                            downloadedBytes = written,
                                            totalBytes = total,
                                            modelDiskBytes = written,
                                            speedBytesPerSec = speed
                                        )
                                    }
                                    lastTickMs = now
                                    bytesSinceTick = 0L
                                }
                            }
                        }
                    }

                    if (!isActive) return@withContext
                    if (partFile.length() != EXPECTED_SIZE_BYTES) {
                        throw IllegalStateException("下载未完整（${partFile.length()} / $EXPECTED_SIZE_BYTES）")
                    }
                    if (modelFile.exists()) modelFile.delete()
                    if (!partFile.renameTo(modelFile)) {
                        partFile.copyTo(modelFile, overwrite = true)
                        partFile.delete()
                    }
                    return@withContext
                }
                } finally {
                    if (activeDownloadCall === call) activeDownloadCall = null
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (e: Throwable) {
                lastErr = e
            }
        }
        throw IllegalStateException("下载 Hy-MT3 1.8B 失败：${lastErr?.message ?: "网络异常"}")
    }

    private suspend fun loadModelInternal() {
        inferenceMutex.withLock {
            if (loadedModel?.isLoaded == true) {
                _state.update {
                    it.copy(
                        stage = OfflineModelStage.READY,
                        downloadedBytes = EXPECTED_SIZE_BYTES,
                        totalBytes = EXPECTED_SIZE_BYTES,
                        modelDiskBytes = modelFile.length(),
                        speedBytesPerSec = 0L,
                        errorMessage = null
                    )
                }
                return@withLock
            }

            _state.update {
                it.copy(
                    stage = OfflineModelStage.LOADING,
                    downloadedBytes = EXPECTED_SIZE_BYTES,
                    totalBytes = EXPECTED_SIZE_BYTES,
                    modelDiskBytes = modelFile.length(),
                    speedBytesPerSec = 0L,
                    errorMessage = null
                )
            }

            val threads = Runtime.getRuntime().availableProcessors().coerceIn(4, 6)
            val config = LlamaConfig(
                contextSize = 2048,
                threads = threads,
                gpuLayers = 0,
                temperature = 0.2f,
                topP = 0.9f,
                topK = 40,
                seed = 42
            )
            val model = Llama.loadModel(modelFile.absolutePath, config)
            loadedModel = model

            _state.update {
                it.copy(
                    stage = OfflineModelStage.READY,
                    downloadedBytes = EXPECTED_SIZE_BYTES,
                    totalBytes = EXPECTED_SIZE_BYTES,
                    modelDiskBytes = modelFile.length(),
                    speedBytesPerSec = 0L,
                    errorMessage = null
                )
            }
        }
    }

    suspend fun translate(sourceText: String, targetLanguage: String): String = withContext(Dispatchers.IO) {
        val cleanSource = sourceText.trim()
        if (cleanSource.isEmpty()) return@withContext ""

        if (!isReady()) {
            if (isModelVerifiedOnDisk()) {
                loadModelInternal()
            } else {
                throw IllegalStateException("本地 Hy-MT3 1.8B 模型尚未就绪")
            }
        }

        val isTargetZh = targetLanguage.contains("中") || targetLanguage.equals("Chinese", ignoreCase = true)
        val hasChinese = cleanSource.any { it.code in 0x4E00..0x9FFF }

        val sysPrompt = if (isTargetZh || hasChinese) {
            "你是一个专业精准的翻译引擎。"
        } else {
            "You are a precise translation engine."
        }
        val userPrompt = if (isTargetZh || hasChinese) {
            "将以下文本翻译为${targetLanguage}，注意只需要输出翻译后的结果，不要额外解释：\n$cleanSource"
        } else {
            "Translate the following segment into $targetLanguage, without additional explanation.\n$cleanSource"
        }

        val result = inferenceMutex.withLock {
            val activeModel = loadedModel ?: throw IllegalStateException("本地模型已释放")
            Llama.complete(
                model = activeModel,
                systemPrompt = sysPrompt,
                prompt = userPrompt,
                maxTokens = 1024
            )
        }

        return@withContext result.text
            .replace("<|endoftext|>", "")
            .replace("<|eos|>", "")
            .replace("<|im_end|>", "")
            .trim()
    }

    fun getDiskBytes(): Long {
        val total = (if (modelFile.exists()) modelFile.length() else 0L) +
            (if (partFile.exists()) partFile.length() else 0L)
        return total
    }

    fun cancelDownload() {
        runCatching { activeDownloadCall?.cancel() }
        activeDownloadCall = null
        prepareJob?.cancel()
        prepareJob = null
        val disk = getDiskBytes()
        _state.update {
            it.copy(
                stage = OfflineModelStage.OFF,
                downloadedBytes = disk.coerceAtMost(EXPECTED_SIZE_BYTES),
                modelDiskBytes = disk,
                speedBytesPerSec = 0L,
                errorMessage = null
            )
        }
    }

    fun disableAndDelete() {
        runCatching { activeDownloadCall?.cancel() }
        activeDownloadCall = null
        prepareJob?.cancel()
        prepareJob = null
        scope.launch {
            inferenceMutex.withLock {
                loadedModel?.let { m ->
                    runCatching { Llama.releaseModel(m) }
                }
                loadedModel = null
                runCatching {
                    partFile.delete()
                    modelFile.delete()
                    verifiedMarker.delete()
                    modelDir.deleteRecursively()
                }
                _state.value = OfflineTranslateUiState(
                    stage = OfflineModelStage.OFF,
                    downloadedBytes = 0L,
                    modelDiskBytes = 0L
                )
            }
        }
    }

    fun releaseOnDestroy() {
        runCatching { activeDownloadCall?.cancel() }
        activeDownloadCall = null
        prepareJob?.cancel()
        prepareJob = null
        scope.launch {
            inferenceMutex.withLock {
                loadedModel?.let { m ->
                    runCatching { Llama.releaseModel(m) }
                }
                loadedModel = null
            }
        }
    }

    private fun computeSha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { fis ->
            val buf = ByteArray(1024 * 1024)
            while (true) {
                val r = fis.read(buf)
                if (r <= 0) break
                md.update(buf, 0, r)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
