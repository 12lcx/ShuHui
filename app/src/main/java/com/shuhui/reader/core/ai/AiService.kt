package com.shuhui.reader.core.ai

import com.shuhui.reader.BuildConfig
import com.shuhui.reader.core.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

data class AiChannelEndpoint(
    val name: String,
    val url: String,
    val model: String,
    val apiKey: String
)

data class AiPresetOption(
    val id: String,
    val name: String,
    val baseUrl: String,
    val defaultModel: String,
    val recommendedModels: List<String> = emptyList(),
    val keyApplyUrl: String = ""
)

/**
 * 规格第四节完整 AI 业务引擎：
 * - 内置双通道（ModelScope deepseek-ai/DeepSeek-V4.1-Flash-1017 主力 + BigModel glm-4-flash-250414 备份）
 * - 支持单通道 / 双通道（故障切换省额度 or 并发竞速极速）独立配置
 * - 8 套预设可覆盖，URL 自动补全 `/chat/completions`，兼容 `/api/chat` 与 `/api/chat/stream` 代理模式
 * - 连接超时 15s、读超时 180s、响应上限 4MB、自定义 Header、最多 3 次重试（429 等 5s，其它 1s/2s，400/401/403 不在同通道重试）
 * - 支持非流式与 SSE 流式（逐行 `data:`，跳过 `[DONE]`，兼容 content / delta / reasoning_content / text / 多模态 content[]）
 * - 完整实现：本章梳理、全书梳理（含导图）、榜单零剧透导读、段落解读、梳理追问、测试连接、Markdown 导出
 */
class AiService {

    companion object {
        private const val MAX_RESPONSE_BYTES = 4 * 1024 * 1024 // 4MB 响应上限

        // 4.1 可选内置双通道：密钥仅通过 local.properties / 环境变量在构建期注入 BuildConfig，开源仓库默认留空，引导用户在设置中填入自己的免费 API Key
        val AI_BUILTIN = listOf(
            AiChannelEndpoint(
                name = "魔搭 ModelScope",
                url = "https://api-inference.modelscope.cn/v1/chat/completions",
                model = "deepseek-ai/DeepSeek-V4.1-Flash-1017",
                apiKey = BuildConfig.SHUHUI_BUILTIN_PRIMARY_KEY
            ),
            AiChannelEndpoint(
                name = "智谱 GLM",
                url = "https://open.bigmodel.cn/api/paas/v4/chat/completions",
                model = "glm-4-flash-250414",
                apiKey = BuildConfig.SHUHUI_BUILTIN_BACKUP_KEY
            )
        )

        val hasBuiltinChannels: Boolean
            get() = AI_BUILTIN.isNotEmpty() && AI_BUILTIN.all { it.apiKey.isNotBlank() }

        val AI_PRESETS = listOf(
            AiPresetOption("builtin", "内置双通道（开箱即用）", "", ""),
            AiPresetOption(
                id = "modelscope",
                name = "魔搭 ModelScope",
                baseUrl = "https://api-inference.modelscope.cn/v1",
                defaultModel = "deepseek-ai/DeepSeek-V4.1-Flash-1017",
                recommendedModels = listOf(
                    "deepseek-ai/DeepSeek-V4.1-Flash-1017",
                    "Qwen/Qwen3.8-27B",
                    "Qwen/Qwen3.8-Flash-Next",
                    "Qwen/Qwen4-35B-A3B"
                ),
                keyApplyUrl = "https://modelscope.cn/my/myaccesstoken"
            ),
            AiPresetOption(
                id = "zhipu",
                name = "智谱 GLM",
                baseUrl = "https://open.bigmodel.cn/api/paas/v4",
                defaultModel = "glm-4-flash-250414",
                recommendedModels = listOf(
                    "glm-4-flash-250414",
                    "glm-4.5-flash",
                    "glm-4.7-flash"
                ),
                keyApplyUrl = "https://open.bigmodel.cn/usercenter/apikeys"
            ),
            AiPresetOption(
                id = "deepseek",
                name = "DeepSeek",
                baseUrl = "https://api.deepseek.com/v1",
                defaultModel = "deepseek-chat",
                recommendedModels = listOf("deepseek-chat", "deepseek-reasoner"),
                keyApplyUrl = "https://platform.deepseek.com/api_keys"
            ),
            AiPresetOption(
                id = "silicon",
                name = "硅基流动",
                baseUrl = "https://api.siliconflow.cn/v1",
                defaultModel = "Qwen/Qwen2.5-72B-Instruct",
                recommendedModels = listOf("Qwen/Qwen2.5-72B-Instruct", "deepseek-ai/DeepSeek-V3"),
                keyApplyUrl = "https://cloud.siliconflow.cn/account/ak"
            ),
            AiPresetOption(
                id = "qwen",
                name = "通义千问",
                baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
                defaultModel = "qwen-plus",
                recommendedModels = listOf("qwen-plus", "qwen-turbo", "qwen-max"),
                keyApplyUrl = "https://bailian.console.aliyun.com/"
            ),
            AiPresetOption(
                id = "openai",
                name = "OpenAI",
                baseUrl = "https://api.openai.com/v1",
                defaultModel = "gpt-4o-mini",
                recommendedModels = listOf("gpt-4o-mini", "gpt-4.1-mini"),
                keyApplyUrl = "https://platform.openai.com/api-keys"
            ),
            AiPresetOption(
                id = "ollama",
                name = "本地 Ollama",
                baseUrl = "http://127.0.0.1:11434/v1",
                defaultModel = "qwen2.5:7b",
                recommendedModels = listOf("qwen2.5:7b", "qwen2.5:14b")
            ),
            AiPresetOption("custom", "自定义", "", "")
        )

        val AI_CONFIGURABLE_PRESETS: List<AiPresetOption>
            get() = AI_PRESETS.filter { it.id != "builtin" }

        fun normalizeRankCacheKey(title: String, author: String): String {
            val cleanTitle = title
                .replace(Regex("""[《》【】\[\]()（）「」『』\s·:：—\-]"""), "")
                .lowercase()
                .trim()
            val cleanAuthor = author
                .substringBefore('/')
                .replace(Regex("""\[.*?]|【.*?】|\(.*?\)|（.*?）|\s+"""), "")
                .lowercase()
                .trim()
            return "$cleanTitle|$cleanAuthor"
        }
    }

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(180, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    // ==================== 通道解析与自动 URL 补全 ====================

    fun resolveEndpointFromSlot(
        presetId: String,
        baseUrl: String,
        apiKey: String,
        model: String
    ): AiChannelEndpoint? {
        val preset = AI_PRESETS.firstOrNull { it.id == presetId }
        val rawUrl = baseUrl.trim().ifBlank { preset?.baseUrl.orEmpty() }
        if (rawUrl.isBlank()) return null
        val completedUrl = normalizeEndpointUrl(rawUrl)
        val resolvedModel = model.trim().ifBlank { preset?.defaultModel.orEmpty().ifBlank { "gpt-4o-mini" } }
        val displayName = preset?.name?.takeIf { preset.id != "builtin" } ?: "自定义"
        return AiChannelEndpoint(
            name = displayName,
            url = completedUrl,
            model = resolvedModel,
            apiKey = apiKey.trim()
        )
    }

    fun hasUsableChannel(config: AiConfig): Boolean {
        val mode = config.channelMode.ifBlank {
            if (config.presetId == "builtin" && config.baseUrl.isBlank()) "builtin" else "single"
        }
        return when (mode) {
            "builtin" -> AI_BUILTIN.any { it.apiKey.isNotBlank() }
            "single" -> {
                val p = resolveEndpointFromSlot(config.presetId, config.baseUrl, config.apiKey, config.model)
                p != null && (p.apiKey.isNotBlank() || config.presetId == "ollama")
            }
            "dual" -> {
                val p = resolveEndpointFromSlot(config.presetId, config.baseUrl, config.apiKey, config.model)
                val pOk = p != null && (p.apiKey.isNotBlank() || config.presetId == "ollama")
                val bOk = if (config.backupEnabled) {
                    val b = resolveEndpointFromSlot(config.backupPresetId, config.backupBaseUrl, config.backupApiKey, config.backupModel)
                    b != null && (b.apiKey.isNotBlank() || config.backupPresetId == "ollama")
                } else false
                pOk || bOk
            }
            else -> AI_BUILTIN.any { it.apiKey.isNotBlank() }
        }
    }

    fun isAuthOrKeyError(err: Throwable?): Boolean {
        val msg = err?.message.orEmpty().lowercase()
        return msg.contains("401") || msg.contains("403") || msg.contains("api key") || msg.contains("apikey") ||
            msg.contains("unauthorized") || msg.contains("invalid_api_key") || msg.contains("未配置")
    }

    fun resolveEndpoints(config: AiConfig): List<AiChannelEndpoint> {
        val mode = config.channelMode.ifBlank {
            if (config.presetId == "builtin" && config.baseUrl.isBlank()) "builtin" else "single"
        }
        if (mode == "builtin" || (config.presetId == "builtin" && config.baseUrl.isBlank() && mode != "single" && mode != "dual")) {
            return AI_BUILTIN.filter { it.apiKey.isNotBlank() }
        }
        val list = mutableListOf<AiChannelEndpoint>()
        val primary = resolveEndpointFromSlot(config.presetId, config.baseUrl, config.apiKey, config.model)
        if (primary != null && (primary.apiKey.isNotBlank() || config.presetId == "ollama")) {
            list += primary
        }
        if (mode == "dual" && config.backupEnabled) {
            val backup = resolveEndpointFromSlot(
                config.backupPresetId,
                config.backupBaseUrl,
                config.backupApiKey,
                config.backupModel
            )
            if (backup != null && (backup.apiKey.isNotBlank() || config.backupPresetId == "ollama")) {
                list += backup
            }
        }
        if (list.isEmpty()) {
            return if (primary != null) listOf(primary) else AI_BUILTIN.filter { it.apiKey.isNotBlank() }
        }
        return list
    }

    fun normalizeEndpointUrl(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        val validSuffixes = listOf(
            "/chat/completions",
            "/completions",
            "/messages",
            "/api/chat",
            "/api/chat/stream"
        )
        return if (validSuffixes.any { trimmed.endsWith(it, ignoreCase = true) }) {
            trimmed
        } else {
            "$trimmed/chat/completions"
        }
    }

    // ==================== 底层 HTTP + 重试 + 双通道静默降级 + SSE 流式引擎 ====================

    private class NonRetryableHttpException(val code: Int, message: String) : Exception(message)
    private class RetryableHttpException(val code: Int, message: String) : Exception(message)

    suspend fun requestCompletion(
        config: AiConfig,
        systemPrompt: String,
        userPrompt: String,
        history: List<ChatTurn> = emptyList(),
        stream: Boolean = false,
        onDelta: ((fullText: String, delta: String) -> Unit)? = null
    ): Pair<String, String> = withContext(Dispatchers.IO) {
        val channels = resolveEndpoints(config)
        val primaryHeaders = parseCustomHeaders(config.customHeadersJson)
        val backupHeaders = parseCustomHeaders(config.backupCustomHeadersJson)

        // 双通道策略：hedged(并发竞速) 或 failover(故障切换省额度，开源默认)
        if (channels.size >= 2) {
            if (config.dualStrategy == "hedged") {
                return@withContext executeHedgedDualChannel(
                    primary = channels[0],
                    backup = channels[1],
                    primaryHeaders = primaryHeaders,
                    backupHeaders = backupHeaders,
                    systemPrompt = systemPrompt,
                    userPrompt = userPrompt,
                    history = history,
                    stream = stream,
                    onDelta = onDelta
                )
            }
            val primaryResult = runCatching {
                executeSingleChannelWithRetries(
                    channel = channels[0],
                    customHeaders = primaryHeaders,
                    systemPrompt = systemPrompt,
                    userPrompt = userPrompt,
                    history = history,
                    stream = stream,
                    failFastOn429 = true,
                    onDelta = onDelta
                )
            }
            primaryResult.getOrNull()?.let { return@withContext it }
            val pErr = primaryResult.exceptionOrNull()
            if (pErr is CancellationException) throw pErr
            return@withContext runCatching {
                executeSingleChannelWithRetries(
                    channel = channels[1],
                    customHeaders = backupHeaders,
                    systemPrompt = systemPrompt,
                    userPrompt = userPrompt,
                    history = history,
                    stream = stream,
                    onDelta = onDelta
                )
            }.getOrElse { backupErr ->
                if (backupErr is CancellationException) throw backupErr
                throw IllegalStateException(mapFriendlyChineseError(pErr ?: backupErr))
            }
        }

        return@withContext executeSingleChannelWithRetries(
            channel = channels.first(),
            customHeaders = primaryHeaders,
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            history = history,
            stream = stream,
            onDelta = onDelta
        )
    }

    private suspend fun executeHedgedDualChannel(
        primary: AiChannelEndpoint,
        backup: AiChannelEndpoint,
        primaryHeaders: Map<String, String>,
        backupHeaders: Map<String, String>,
        systemPrompt: String,
        userPrompt: String,
        history: List<ChatTurn>,
        stream: Boolean,
        onDelta: ((fullText: String, delta: String) -> Unit)?
    ): Pair<String, String> = coroutineScope {
        val backupPromoted = AtomicBoolean(false)
        val backupBuffer = StringBuilder()
        val bufferLock = Any()

        // 备选通道在 t=0 同步启动：未晋升前将流式碎片暂存内存，一旦主力 429/失败晋升，立即吐出已缓存内容并无缝接管后续流
        val backupDeferred = async {
            runCatching {
                executeSingleChannelWithRetries(
                    channel = backup,
                    customHeaders = backupHeaders,
                    systemPrompt = systemPrompt,
                    userPrompt = userPrompt,
                    history = history,
                    stream = stream,
                    onDelta = if (onDelta == null) null else { full, delta ->
                        if (backupPromoted.get()) {
                            onDelta(full, delta)
                        } else {
                            synchronized(bufferLock) {
                                backupBuffer.clear()
                                backupBuffer.append(full)
                            }
                        }
                    }
                )
            }
        }

        val primaryResult = runCatching {
            executeSingleChannelWithRetries(
                channel = primary,
                customHeaders = primaryHeaders,
                systemPrompt = systemPrompt,
                userPrompt = userPrompt,
                history = history,
                stream = stream,
                failFastOn429 = true,
                onDelta = onDelta
            )
        }

        primaryResult.getOrNull()?.let { ok ->
            backupDeferred.cancel()
            return@coroutineScope ok
        }

        val pErr = primaryResult.exceptionOrNull()
        if (pErr is CancellationException) {
            backupDeferred.cancel()
            throw pErr
        }

        // 主力失败（含 429 限流）：立即晋升已在并发执行的备选通道，免等待直接输出备选答案
        val flushed = synchronized(bufferLock) {
            backupPromoted.set(true)
            backupBuffer.toString()
        }
        if (flushed.isNotEmpty()) {
            onDelta?.invoke(flushed, flushed)
        }

        val backupOutcome = backupDeferred.await()
        backupOutcome.getOrElse { backupErr ->
            if (backupErr is CancellationException) throw backupErr
            throw IllegalStateException(mapFriendlyChineseError(pErr ?: backupErr))
        }
    }

    private suspend fun executeSingleChannelWithRetries(
        channel: AiChannelEndpoint,
        customHeaders: Map<String, String>,
        systemPrompt: String,
        userPrompt: String,
        history: List<ChatTurn>,
        stream: Boolean,
        failFastOn429: Boolean = false,
        onDelta: ((fullText: String, delta: String) -> Unit)?
    ): Pair<String, String> {
        var lastError: Throwable? = null
        var attempt = 0
        while (attempt < 3) {
            attempt++
            try {
                val answer = executeSingleCall(
                    channel = channel,
                    customHeaders = customHeaders,
                    systemPrompt = systemPrompt,
                    userPrompt = userPrompt,
                    history = history,
                    stream = stream,
                    onDelta = onDelta
                )
                if (answer.isNotBlank()) {
                    return answer to channel.model
                } else {
                    throw RetryableHttpException(502, "模型返回内容为空")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: NonRetryableHttpException) {
                lastError = e
                break
            } catch (e: RetryableHttpException) {
                lastError = e
                if (failFastOn429 && e.code == 429) {
                    break
                }
                if (attempt < 3) {
                    val waitMs = if (e.code == 429) 5000L else if (attempt == 1) 1000L else 2000L
                    delay(waitMs)
                }
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                lastError = e
                if (attempt < 3) {
                    delay(if (attempt == 1) 1000L else 2000L)
                }
            }
        }
        throw IllegalStateException(mapFriendlyChineseError(lastError))
    }

    private suspend fun executeSingleCall(
        channel: AiChannelEndpoint,
        customHeaders: Map<String, String>,
        systemPrompt: String,
        userPrompt: String,
        history: List<ChatTurn>,
        stream: Boolean,
        onDelta: ((String, String) -> Unit)?
    ): String {
        val isProxyChat = channel.url.endsWith("/api/chat", true) || channel.url.endsWith("/api/chat/stream", true)
        val useSse = stream || channel.url.endsWith("/api/chat/stream", true)

        val msgs = JSONArray()
        if (systemPrompt.isNotBlank()) {
            msgs.put(JSONObject().put("role", "system").put("content", systemPrompt))
        }
        history.forEach { turn ->
            msgs.put(JSONObject().put("role", turn.role).put("content", turn.content))
        }
        msgs.put(JSONObject().put("role", "user").put("content", userPrompt))

        val payload = JSONObject().apply {
            put("messages", msgs)
            put("max_tokens", 4000)
            put("temperature", 0.35)
            if (!isProxyChat) {
                put("model", channel.model)
                put("stream", useSse)
                // 若是 Qwen4/思考模型，关闭过长无谓思考以显著提速结构化 JSON 响应（兼容忽略）
                if (channel.model.contains("Qwen4", ignoreCase = true) || channel.model.contains("Qwen3", ignoreCase = true)) {
                    put("enable_thinking", false)
                }
            }
        }

        val reqBuilder = Request.Builder()
            .url(channel.url)
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("Content-Type", "application/json; charset=utf-8")
            .header("Accept", if (useSse) "text/event-stream, application/json" else "application/json")

        if (channel.apiKey.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer ${channel.apiKey}")
        }
        customHeaders.forEach { (k, v) -> reqBuilder.header(k, v) }

        val call = client.newCall(reqBuilder.build())
        val ctx = currentCoroutineContext()
        val jobHandle = ctx[kotlinx.coroutines.Job]?.invokeOnCompletion {
            if (it is CancellationException) runCatching { call.cancel() }
        }
        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) {
                    val errBody = readBoundedString(resp, 32 * 1024)
                    val extracted = extractApiErrorMessage(errBody, resp.code)
                    if (resp.code in setOf(400, 401, 403)) {
                        throw NonRetryableHttpException(resp.code, extracted)
                    } else {
                        throw RetryableHttpException(resp.code, extracted)
                    }
                }

                val contentType = resp.header("Content-Type").orEmpty().lowercase()
                if (useSse && (contentType.contains("event-stream") || channel.url.endsWith("/stream", true))) {
                    val fullText = StringBuilder()
                    val reader = BufferedReader(InputStreamReader(resp.body.byteStream(), Charsets.UTF_8))
                    var totalReadBytes = 0
                    while (ctx.isActive) {
                        val line = reader.readLine() ?: break
                        totalReadBytes += line.length + 1
                        if (totalReadBytes > MAX_RESPONSE_BYTES) break
                        val trimmed = line.trim()
                        if (!trimmed.startsWith("data:")) continue
                        val dataStr = trimmed.removePrefix("data:").trim()
                        if (dataStr.isEmpty() || dataStr == "[DONE]") continue
                        val chunk = extractDeltaOrContentFromJson(dataStr)
                        if (chunk.isNotEmpty()) {
                            fullText.append(chunk)
                            onDelta?.invoke(fullText.toString(), chunk)
                        }
                    }
                    if (!ctx.isActive) throw CancellationException("AI stream cancelled")
                    return fullText.toString().trim()
                } else {
                    val rawBody = readBoundedString(resp, MAX_RESPONSE_BYTES)
                    val parsed = extractFullContentFromJson(rawBody)
                    if (parsed.isNotEmpty()) {
                        onDelta?.invoke(parsed, parsed)
                    }
                    return parsed.trim()
                }
            }
        } finally {
            jobHandle?.dispose()
        }
    }

    private fun readBoundedString(resp: okhttp3.Response, maxBytes: Int): String {
        val bytes = resp.body.byteStream().use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (true) {
                val r = input.read(buf)
                if (r <= 0) break
                val allowed = minOf(r, maxBytes - total)
                if (allowed > 0) {
                    out.write(buf, 0, allowed)
                    total += allowed
                }
                if (total >= maxBytes) break
            }
            out.toByteArray()
        }
        return String(bytes, Charsets.UTF_8)
    }

    /**
     * 响应兼容 choices[0].message.content、choices[0].delta.content、reasoning_content、choices[0].text、多模态 content[]、普通代理 {ok:true,text:"..."}
     */
    private fun extractFullContentFromJson(raw: String): String {
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return raw
        if (root.has("text") && root.optBoolean("ok", true)) {
            val proxyText = root.optString("text")
            if (proxyText.isNotBlank()) return proxyText
        }
        val choices = root.optJSONArray("choices")
        if (choices != null && choices.length() > 0) {
            val c0 = choices.optJSONObject(0) ?: return ""
            val msg = c0.optJSONObject("message") ?: c0.optJSONObject("delta")
            if (msg != null) {
                val contentText = extractContentField(msg.opt("content"))
                if (contentText.isNotBlank()) return contentText
                val reasoning = msg.optString("reasoning_content")
                if (reasoning.isNotBlank()) return reasoning
            }
            val directText = c0.optString("text")
            if (directText.isNotBlank()) return directText
        }
        return root.optString("content", "")
    }

    private fun extractDeltaOrContentFromJson(raw: String): String {
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return ""
        if (root.has("text") && !root.has("choices")) {
            return root.optString("text", "")
        }
        val choices = root.optJSONArray("choices") ?: return ""
        if (choices.length() == 0) return ""
        val c0 = choices.optJSONObject(0) ?: return ""
        val delta = c0.optJSONObject("delta") ?: c0.optJSONObject("message")
        if (delta != null) {
            val c = extractContentField(delta.opt("content"))
            if (c.isNotEmpty()) return c
        }
        return c0.optString("text", "")
    }

    private fun extractContentField(anyContent: Any?): String {
        return when (anyContent) {
            is String -> anyContent
            is JSONArray -> {
                val sb = StringBuilder()
                for (i in 0 until anyContent.length()) {
                    when (val el = anyContent.opt(i)) {
                        is String -> sb.append(el)
                        is JSONObject -> sb.append(el.optString("text", ""))
                    }
                }
                sb.toString()
            }
            else -> ""
        }
    }

    private fun extractApiErrorMessage(raw: String, code: Int): String {
        val msg = runCatching {
            val obj = JSONObject(raw)
            val errObj = obj.optJSONObject("error")
            when {
                errObj != null && errObj.optString("message").isNotBlank() -> errObj.optString("message")
                obj.optString("message").isNotBlank() -> obj.optString("message")
                obj.optString("msg").isNotBlank() -> obj.optString("msg")
                else -> raw
            }
        }.getOrDefault(raw).ifBlank { "HTTP $code" }
        return "HTTP $code: ${msg.take(180)}"
    }

    private fun mapFriendlyChineseError(t: Throwable?): String {
        val m = t?.message.orEmpty()
        return when {
            t is SocketTimeoutException || m.contains("timeout", true) -> "AI 响应超时，请稍后重试或检查网络与 API 设置"
            m.contains("HTTP 429") -> "请求过于频繁（429 限流），请稍候几秒再试"
            m.contains("HTTP 5") -> "AI 服务端暂时繁忙（5xx），已尝试重试，请稍后再试"
            m.contains("HTTP 401") || m.contains("HTTP 403") -> "API Key 鉴权未通过，请检查 AI 设置中的密钥配置"
            m.isNotBlank() -> m.take(180)
            else -> "AI 请求失败，请检查网络连接或 API 设置"
        }
    }

    private fun parseCustomHeaders(jsonStr: String): Map<String, String> {
        if (jsonStr.isBlank()) return emptyMap()
        return runCatching {
            val obj = JSONObject(jsonStr)
            val out = LinkedHashMap<String, String>()
            obj.keys().forEach { k ->
                out[k] = obj.optString(k)
            }
            out
        }.getOrDefault(emptyMap())
    }

    // ==================== 4.2 & 4.3 五类完整业务功能 ====================

    /**
     * 1a. 章节两段式 · 第一阶段（极速返回核心标题 + 节奏标签 + 摘要 + 约 2 分钟播客口语稿，先呈给读者）
     */
    suspend fun generateChapterBriefAndPodcast(
        config: AiConfig,
        book: BookItem,
        chapterIndex: Int,
        rawChapterBody: String
    ): AiSummaryRecord {
        val curTitle = book.chapters.getOrNull(chapterIndex)?.title ?: "第 ${chapterIndex + 1} 章"
        val trimmedBody = truncateChapterForPrompt(rawChapterBody, maxChars = 6000)
        val sysPrompt = """
你是「书荟」的伴读小荟。请快速阅读本章正文，仅输出单个合法 JSON 对象（禁止代码块或多余解释）：
{
  "headline": "20字内直击本章核心的凝练标题",
  "pace": "4字内节奏标签（如：慢热铺陈/信息密集/情绪高点/悬念推进/节奏轻快）",
  "summary": "2到3句简体中文核心摘要，讲清发生了什么/核心观点",
  "podcast": "240到360字自然口语单口播客稿，适合语音朗读，像朋友聊天，纯文本不含星号或列表符号，严禁剧透后文"
}
        """.trimIndent()
        val userPrompt = "书名：《${book.title}》\n章节：《$curTitle》\n正文：\n$trimmedBody"
        val (respText, usedModel) = requestCompletion(config, sysPrompt, userPrompt, stream = false)
        val json = extractFirstJsonObject(respText)
        val now = System.currentTimeMillis()
        return AiSummaryRecord(
            key = "ch_$chapterIndex",
            title = curTitle,
            headline = json.optString("headline").trim().ifBlank { "$curTitle 要点" }.take(28),
            summary = json.optString("summary").trim().ifBlank { "小荟正在继续整理本章细节卡片…" }.take(400),
            cards = emptyList(),
            flow = emptyList(),
            questions = emptyList(),
            paceTag = json.optString("pace").trim().take(4),
            podcastScript = json.optString("podcast").replace(Regex("[*#`>]+"), "").trim().take(900),
            at = now,
            usedAt = now,
            model = usedModel
        )
    }

    /**
     * 1. 本章梳理：严格输出单个合法 JSON（无思维导图！保留前 62% + 尾段，上限 9500 字）
     */
    suspend fun generateChapterSummary(
        config: AiConfig,
        book: BookItem,
        chapterIndex: Int,
        rawChapterBody: String
    ): AiSummaryRecord {
        val totalChapters = book.chapters.size.coerceAtLeast(1)
        val curTitle = book.chapters.getOrNull(chapterIndex)?.title ?: "第 ${chapterIndex + 1} 章"
        val prevTitle = book.chapters.getOrNull(chapterIndex - 1)?.title ?: "（无，当前为首章）"
        val nextTitle = book.chapters.getOrNull(chapterIndex + 1)?.title ?: "（无，当前为末章）"

        val trimmedBody = truncateChapterForPrompt(rawChapterBody, maxChars = 9500)

        val sysPrompt = """
你是「书荟」的资深书籍精读编辑。请严格基于提供的本章正文进行高质量梳理，只输出单个合法 JSON 对象，禁止输出任何额外文字、解释或 Markdown 代码块标记。

【自适应策略】先在内心判断本章文体（不输出判断）：
- 叙事/小说/悬疑类：侧重人物动机与关系变化、关键细节/伏笔、冲突转折与氛围转换；
- 社科/历史/哲学/方法论类：侧重核心论点、论证依据/案例、概念辨析与逻辑推进。

【JSON 结构与字数约束】
{
  "headline": "22字内凝练标题，直击本章核心推进或观点，不写空泛概括",
  "pace": "4字内节奏微标签（如：慢热铺陈/信息密集/情绪高点/悬念推进/节奏轻快）",
  "summary": "2到4句简体中文摘要，讲清本章发生了什么/论证了什么及在全书中的位置",
  "cards": [
    {"tag": "核心观点|关键人物|重要概念|情节伏笔|金句摘录", "title": "6-12字具体标题", "body": "60字内解读，必须落到文本细节、动作或论据", "quote": "原文逐字短引（没有则留空串，严禁编造）"}
  ],
  "flow": [
    {"kind": "起因|发展|转折|高潮|结论|推导", "title": "4-10字节点标题", "detail": "40字内因果或推进说明"}
  ],
  "questions": ["1到2个紧扣本章细节、无剧透的思考题"]
}

【硬性要求】
1. cards 输出 4-6 项，flow 输出 4-6 项，questions 输出 1-2 个，全部使用简体中文。
2. 严禁出现“深刻揭示了”“引人深思”“发人深省”“值得反复品味”等空洞套话。
3. 严禁编造正文未提及的情节、人名、数据或后续章节内容。
        """.trimIndent()

        val userPrompt = buildString {
            appendLine("书名：《${book.title}》")
            appendLine("作者：${book.author}")
            appendLine("当前位置：第 ${chapterIndex + 1}/$totalChapters 章《$curTitle》")
            appendLine("上一章：《$prevTitle》 | 下一章：《$nextTitle》")
            appendLine("本章正文：")
            append(trimmedBody)
        }

        val (respText, usedModel) = requestCompletion(config, sysPrompt, userPrompt, stream = false)
        val json = extractFirstJsonObject(respText)
        return normalizeSummaryRecord(
            key = "ch_$chapterIndex",
            title = curTitle,
            obj = json,
            includeMindMap = false, // 4.5 铁律：本章只出卡片 + 流程图，不出思维导图！
            modelName = usedModel
        )
    }

    /**
     * 2. 全书梳理：严格单 JSON，额外含三层思维导图 mindmap
     */
    suspend fun generateBookSummary(
        config: AiConfig,
        book: BookItem,
        cachedChapterRecords: Collection<AiSummaryRecord>,
        readChapterBody: (Int) -> String
    ): AiSummaryRecord {
        val tocPreview = book.chapters.take(60).joinToString("\n") { "${it.index + 1}. ${it.title}" }
        val cachedSummariesText = cachedChapterRecords
            .filter { it.key.startsWith("ch_") }
            .sortedBy { it.key.removePrefix("ch_").toIntOrNull() ?: 0 }
            .joinToString("\n") { "【${it.title}】${it.headline}：${it.summary}" }
            .take(5500)

        val extraExcerpts = if (cachedSummariesText.length < 1200 && book.chapters.isNotEmpty()) {
            val count = minOf(8, book.chapters.size)
            val step = (book.chapters.size.toFloat() / count).coerceAtLeast(1f)
            val pickedIndices = (0 until count).map { (it * step).toInt().coerceIn(0, book.chapters.lastIndex) }.distinct()
            pickedIndices.joinToString("\n\n") { idx ->
                val chTitle = book.chapters[idx].title
                val excerpt = readChapterBody(idx).trim().take(900)
                "【节选 · $chTitle】\n$excerpt"
            }.take(6500)
        } else ""

        val sysPrompt = """
你是「书荟」的全书架构梳理专家。请站在全书俯瞰视角提炼结构与主题，不要逐章做流水账复述。严格只输出单个合法 JSON 对象，禁止输出任何额外说明或 Markdown 代码块标记。

【JSON 结构与字数上限】
{
  "headline": "22字内全书核心命题或精神内核，避免口号式总结",
  "summary": "2到4句简体中文全书脉络总览（起于何处、如何展开、落向何处）",
  "mindmap": {
    "title": "10字内中心主题",
    "children": [
      {
        "title": "12字内一级分支（4到6个，按主题维度/叙事阶段/核心矛盾重组）",
        "children": [
          {"title": "16字内二级节点（2到4个，短语化便于手机竖屏阅读）", "note": "20字内精炼批注"}
        ]
      }
    ]
  },
  "cards": [
    {"tag": "核心观点|关键人物|重要概念|情节伏笔|金句摘录", "title": "6-12字标题", "body": "60字内跨章节洞察", "quote": "代表原句（若无可靠原文则留空串）"}
  ],
  "flow": [
    {"kind": "起因|发展|转折|高潮|结论|推导", "title": "4-10字阶段名", "detail": "40字内演进说明"}
  ],
  "questions": ["1到2个串联全书或映照现实的深度思考题"]
}

【硬性要求】
1. mindmap 一级分支 4-6 个，每个一级分支含 2-4 个二级分支；cards 4-6 项；flow 4-6 项；questions 1-2 个。全部简体中文。
2. 禁止出现“震撼人心”“发人深省”“值得一读”等空洞套话。
3. 严禁虚构目录、章节摘要及节选中不存在的信息。
        """.trimIndent()

        val userPrompt = buildString {
            appendLine("书名：《${book.title}》")
            appendLine("作者：${book.author}")
            appendLine("前60章目录：\n$tocPreview")
            if (cachedSummariesText.isNotBlank()) {
                appendLine("\n已缓存章节摘要：\n$cachedSummariesText")
            }
            if (extraExcerpts.isNotBlank()) {
                appendLine("\n关键章节原文节选：\n$extraExcerpts")
            }
        }

        val (respText, usedModel) = requestCompletion(config, sysPrompt, userPrompt, stream = false)
        val json = extractFirstJsonObject(respText)
        return normalizeSummaryRecord(
            key = "book",
            title = book.title,
            obj = json,
            includeMindMap = true,
            modelName = usedModel
        )
    }

    /**
     * 3. 榜单零剧透导读：严格单 JSON {aboutTitle, about, vibeTitle, vibe}，各 70–120 字，严禁剧透！
     */
    suspend fun generateRankZeroSpoilerGuide(
        config: AiConfig,
        entry: RankBookEntry
    ): RankZeroSpoilerGuide {
        val cacheKey = normalizeRankCacheKey(entry.title, entry.author)
        val safeIntro = entry.intro.take(500)

        val sysPrompt = """
你是克制、有眼光的选书导读人。请撰写一份「零剧透导读卡」，严格只输出单个合法 JSON 对象，无任何额外文字或 Markdown 标记：
{
  "aboutTitle": "4-8字短标题（如：这本书在讲什么）",
  "about": "70到110字简体中文，只交代时代/情境切口、核心问题或人物初始处境，并主动剔除出版简介中可能泄露的后期转折",
  "vibeTitle": "4-8字短标题（如：读感与适合时刻）",
  "vibe": "70到110字简体中文，具体描述行文节奏（慢热/紧凑/冷峻/温润）、阅读门槛，以及适合通勤/睡前/周末整块时间还是哪类读者"
}

【硬性要求】
1. 绝对严禁透露结局、真凶、核心反转、悬疑谜底、人物最终生死或最终命运！
2. 禁止“神作”“天花板”“不容错过”“值得一读”“堪称经典”等营销套话，用具体的阅读体验说话。
        """.trimIndent()

        val userPrompt = """
书名：《${entry.title}》
作者：${entry.author}
出版简介（请主动过滤潜在剧透）：$safeIntro
        """.trimIndent()

        val (respText, _) = requestCompletion(config, sysPrompt, userPrompt, stream = false)
        val obj = extractFirstJsonObject(respText)
        return RankZeroSpoilerGuide(
            cacheKey = cacheKey,
            aboutTitle = obj.optString("aboutTitle", "这本书在讲什么").ifBlank { "这本书在讲什么" }.take(16),
            about = obj.optString("about", safeIntro).trim().take(160),
            vibeTitle = obj.optString("vibeTitle", "阅读质感与心境").ifBlank { "阅读质感与心境" }.take(16),
            vibe = obj.optString("vibe", "文字兼具思辨深度与阅读余韵，适合在安静时段沉浸细读。").trim().take(160),
            usedAt = System.currentTimeMillis()
        )
    }

    /**
     * 4. 段落解读（严格不剧透 + 支持 /总结 /查前文 /提取金句 /白话改写 快捷指令 + 输出可点击 [第Y段] 原文引用）
     */
    suspend fun streamParagraphInterpretation(
        config: AiConfig,
        bookTitle: String,
        author: String,
        chapterTitle: String,
        selectedParagraph: String,
        beforeContext: String,
        afterContext: String,
        history: List<ChatTurn>,
        userQuestion: String?,
        onStreamUpdate: (String) -> Unit
    ): String {
        val sysPrompt = """
你是「书荟」的伴读小荟，说话温润、敏锐、言之有物。请严格遵守：
1. 【严禁剧透】只能依据给定「当前章节及已读前文」回答，绝对不可透露后续章节情节、结局、真凶或反转。
2. 【忠实文本】不确定的细节直说无法从当前段落判断，禁止脑补编造。
3. 【直接清晰】用简体中文直接给干货，不写“好的，我来为你解读”等寒暄，不输出 JSON，一般 140–240 字，禁用“深刻揭示”“发人深省”等空话。
4. 【可跳转引用】援引前文或本章具体处时，使用 [第N段] 或 [第M章·第N段] 标注，方便读者点击跳转原文；无确切段号时不要乱编数字。
        """.trimIndent()

        val expandedUserQuestion = userQuestion?.trim()?.let { q ->
            when {
                q.startsWith("/总结") -> "请用 2–3 条短要点提炼这段话的核心意思与逻辑结构，若涉及前文呼应请标出 [第N段]。${q.removePrefix("/总结").trim()}"
                q.startsWith("/查前文") -> "请严格在已读前文范围内梳理与这段话相关的人物、设定、伏笔或概念线索，有据处标 [第N段]，严禁剧透后文。${q.removePrefix("/查前文").trim()}"
                q.startsWith("/提取金句") -> "请从选中段落及紧邻上下文中逐字摘出 2–3 句最有画面感或洞见的原句，每句下附 1 句简短赏析（不超过 30 字）。${q.removePrefix("/提取金句").trim()}"
                q.startsWith("/白话改写") -> "请用平实、自然、口语化的现代白话重新讲清这段话，不丢失关键逻辑与细节，不要扩写多余内容。${q.removePrefix("/白话改写").trim()}"
                q.startsWith("/拆解") -> "请对这段外文长难句、晦涩论述或文言古文进行分层拆解：① 主干/核心意思；② 关键难词或虚词释义；③ 一句自然流畅的现代白话。严格忠实原文，不扩写不剧透。${q.removePrefix("/拆解").trim()}"
                else -> q
            }
        }

        val prompt = if (history.isEmpty() || expandedUserQuestion.isNullOrBlank()) {
            """
书名：《$bookTitle》（作者：$author）
当前章节：《$chapterTitle》
【已读前文上下文】：${beforeContext.takeLast(900)}
【当前选中段落】：${selectedParagraph.take(650)}
【紧邻句段】：${afterContext.take(260)}

请按“直译/核心意思 → 潜台词或表达手法 → 与已读前文的呼应/承启作用”的顺序精炼解读（140–240字简体中文，严禁剧透后文）。
            """.trimIndent()
        } else {
            expandedUserQuestion
        }

        val (answer, _) = requestCompletion(
            config = config,
            systemPrompt = sysPrompt,
            userPrompt = prompt,
            history = history.takeLast(7),
            stream = true,
            onDelta = { full, _ -> onStreamUpdate(full) }
        )
        return answer
    }

    /**
     * 4.5 隔天重开「前情提要」（严格仅基于已读进度 0..currentChapter 回顾，严禁剧透）
     */
    suspend fun generateNoSpoilerRecap(
        config: AiConfig,
        bookTitle: String,
        author: String,
        currentChapterTitle: String,
        readSoFarExcerpt: String
    ): String {
        val sysPrompt = """
你是「书荟」的伴读小荟。读者隔了一段时间重新打开这本书，请写一段清爽温暖的「前情提要」，帮助TA 10 秒接上进度。

【硬性要求】
1. 【绝对零剧透】只允许基于下方「已读内容摘录」总结，严禁提及任何后续剧情、反转、真相或结局。
2. 【忠实不编造】只写摘录里能确定的人物与事件，不确定处宁可不写。
3. 【格式精炼】用简体中文输出 3 个短要点（总计 100–160 字），直接以 · 开头，不要输出 JSON、大标题或开场寒暄：
· 主线处境：一句话说清目前的核心事件/议题
· 关键人物：点出目前出场的主要人物及关系（非虚构类则改为核心概念）
· 停在哪儿：一句话交代当前章节正推进到哪一幕
        """.trimIndent()
        val userPrompt = """
书名：《$bookTitle》（作者：$author）
当前读到：《$currentChapterTitle》
【已读内容摘录（仅截止当前位置）】：
${readSoFarExcerpt.takeLast(3200)}
        """.trimIndent()
        val (reply, _) = requestCompletion(config, sysPrompt, userPrompt, stream = false)
        return reply.trim().take(360)
    }

    /**
     * 4.6 整页双语对照批量翻译（带本书术语表，借鉴 Torto & 语阅）
     */
    suspend fun translateParagraphsWithGlossary(
        config: AiConfig,
        bookTitle: String,
        paragraphsByIndex: Map<Int, String>,
        glossary: List<GlossaryTerm>
    ): Map<Int, String> {
        if (paragraphsByIndex.isEmpty()) return emptyMap()
        val glossaryBlock = if (glossary.isEmpty()) "" else {
            "\n【本书专属术语表（必须严格沿用以下译名）】\n" +
                glossary.take(40).joinToString("\n") { "- ${it.source} => ${it.target}" }
        }
        val sysPrompt = """
你是出版级文学翻译专家。请将输入 JSON 对象中的每个段落逐段翻译为自然流畅、忠实原意的简体中文（若原文主体已是简体中文，则译为地道自然的英文）。

【硬性要求】
1. 只输出单个合法 JSON 对象，键名与输入完全一致（字符串形式的数字索引），值为对应的译文字符串；严禁漏段、合段或擅自拆段。
2. 忠实保留原文语气（对话口语自然、叙述流畅克制）及引号/破折号/省略号风格；不要添加译者注、括号解释或多余润色腔。
3. 严禁输出 Markdown 代码块标记或任何 JSON 之外的文字。$glossaryBlock
        """.trimIndent()

        val inputObj = JSONObject()
        paragraphsByIndex.forEach { (idx, txt) ->
            inputObj.put(idx.toString(), txt.take(900))
        }
        val userPrompt = "书名：《$bookTitle》\n待翻译段落 JSON：\n$inputObj"
        val (raw, _) = requestCompletion(config, sysPrompt, userPrompt, stream = false)
        val obj = extractFirstJsonObject(raw)
        val out = LinkedHashMap<Int, String>()
        paragraphsByIndex.keys.forEach { idx ->
            val translated = obj.optString(idx.toString()).trim()
            if (translated.isNotEmpty()) out[idx] = translated
        }
        return out
    }

    /**
     * 4.7 自动提取本章人名/地名/核心术语表（供双语对照保持译名一致）
     */
    suspend fun extractGlossaryTerms(
        config: AiConfig,
        bookTitle: String,
        chapterExcerpt: String
    ): List<GlossaryTerm> {
        val sysPrompt = """
你是书籍术语表编辑。请从章节节选中提取 5–12 个最值得统一记忆的专有名词（人名/昵称/地名/机构/关键设定/核心概念）。
- 若为外文：source 保留原文词形，target 给出自然统一的中文译名；
- 若为纯中文：source 填原文专有名词，target 填标准简称或对应英文/统一称谓。
- 跳过泛泛普通词汇（如“男人、时间、学校”），避免重复词条，note 用不超过 18 字说明其在文中的身份或含义（不剧透后续）。
严格只输出合法 JSON：{"terms":[{"source":"原文词","target":"统一译名或称谓","note":"简短说明"}]}，不要输出其他任何文字或 Markdown 标记。
        """.trimIndent()
        val userPrompt = "书名：《$bookTitle》\n节选：\n${chapterExcerpt.take(3600)}"
        val (raw, _) = requestCompletion(config, sysPrompt, userPrompt, stream = false)
        val obj = extractFirstJsonObject(raw)
        val arr = obj.optJSONArray("terms") ?: return emptyList()
        return buildList {
            for (i in 0 until minOf(arr.length(), 15)) {
                val item = arr.optJSONObject(i) ?: continue
                val s = item.optString("source").trim()
                val t = item.optString("target").trim()
                if (s.isNotEmpty() && t.isNotEmpty()) {
                    add(GlossaryTerm(s, t, item.optString("note").trim().take(48)))
                }
            }
        }
    }

    /**
     * 5. 梳理页追问：上下文 = 书名 + 摘要 + 本章原文节选 4500 字；保留最近 7 条历史；约 200 字中文回答
     */
    suspend fun streamSummaryFollowUp(
        config: AiConfig,
        bookTitle: String,
        summaryRecord: AiSummaryRecord,
        chapterRawExcerpt: String,
        history: List<ChatTurn>,
        question: String,
        onStreamUpdate: (String) -> Unit
    ): String {
        val sysPrompt = buildString {
            appendLine("你是《$bookTitle》的伴读小荟。请基于下方梳理摘要与原文节选直接回答读者追问：")
            appendLine("1. 结论先行，再给出文本依据，篇幅 150–240 字简体中文，不要输出 JSON 或寒暄；")
            appendLine("2. 若当前摘要与节选不足以回答，请坦诚说明并给出合理猜测范围，严禁编造原文不存在的情节或引文；")
            appendLine("3. 严禁剧透未读后续章节的反转或结局；禁用“深刻揭示”“发人深省”等空洞套话。")
            appendLine("【梳理标题】${summaryRecord.headline}")
            appendLine("【核心摘要】${summaryRecord.summary}")
            if (chapterRawExcerpt.isNotBlank()) {
                appendLine("【原文节选】\n${chapterRawExcerpt.take(4500)}")
            }
        }
        val (answer, _) = requestCompletion(
            config = config,
            systemPrompt = sysPrompt,
            userPrompt = question,
            history = history.takeLast(7),
            stream = true,
            onDelta = { full, _ -> onStreamUpdate(full) }
        )
        return answer
    }

    /**
     * 6. 找书页 AI 对话荐书：结合真实阅读画像 + 当前榜单 + 避雷记忆，流式推荐并将书名放入《》便于交互
     */
    suspend fun streamBookRecommendationChat(
        config: AiConfig,
        history: List<ChatTurn>,
        shelfTitles: List<String>,
        userMessage: String,
        readingProfileText: String = "",
        rankingContextText: String = "",
        dismissedTitles: List<String> = emptyList(),
        alreadyRecommendedTitles: List<String> = emptyList(),
        onStreamUpdate: (String) -> Unit
    ): String {
        val sysPrompt = buildString {
            appendLine("你是「书荟」的私人选书顾问小荟，品味克制、涉猎广博，擅长根据读者真实阅读行为与当下情绪精准荐书。")
            appendLine("【要求】")
            appendLine("1. 用自然、简洁、有判断力的简体中文直接作答，不要输出 JSON 或多余寒暄；")
            appendLine("2. 每次推荐 3～4 本契合度最高的真实存在图书（绝不杜撰书名或作者），每本必须用中文书名号《书名》包裹，附作者与 1 句具体、不剧透的推荐理由（点出题材切口或读感）；")
            appendLine("3. 尽量拉开推荐梯队（稳妥首选 / 同气质延伸 / 惊喜冷门），禁用“神作”“天花板”“必看”“闭眼入”等空洞吹捧；")
            appendLine("4. 反陈词滥调：除非读者点名，不要默认拿《活着》《三体》《百年孤独》《万历十五年》《小王子》凑数；")
            appendLine("5. 严格避开已读/已推/已避雷的书；如需求较模糊（例如只说“随便推一本”），在回答最后单独一行用 `||选项A|选项B||` 给出两个简短（不超过6字）的二选一方向，方便读者单手点击收敛口味；需求已很具体时不要输出该标记。")
            if (userMessage.contains("阶梯书单") || userMessage.contains("阅读路径")) {
                appendLine("6. 【阶梯书单模式】按「入门 → 进阶 → 深化」3 个阶段各推荐 1–2 本书（共 3–5 本），每个阶段开头注明适合什么基础的读者；书名务必真实可靠。")
            }
            if (readingProfileText.isNotBlank()) {
                appendLine("\n【读者真实阅读画像】\n$readingProfileText")
            } else if (shelfTitles.isNotEmpty()) {
                appendLine("\n读者书架已有（避开重复）：${shelfTitles.take(20).joinToString("、")}")
            }
            if (dismissedTitles.isNotEmpty()) {
                appendLine("读者明确看过或不感兴趣（严禁再推）：${dismissedTitles.takeLast(30).joinToString("、")}")
            }
            if (alreadyRecommendedTitles.isNotEmpty()) {
                appendLine("本轮或近期已推荐过（不要重复）：${alreadyRecommendedTitles.takeLast(24).joinToString("、")}")
            }
            if (rankingContextText.isNotBlank()) {
                appendLine("\n【当前热门榜单参考（问近期好书/新书时可优先从中挑选真实书目）】\n$rankingContextText")
            }
        }
        val (answer, _) = requestCompletion(
            config = config,
            systemPrompt = sysPrompt,
            userPrompt = userMessage,
            history = history.takeLast(8),
            stream = true,
            onDelta = { full, _ -> onStreamUpdate(full) }
        )
        return answer
    }

    /**
     * 8. 人物关系小卡（零剧透：严格仅基于已读进度抽取人物、身份、关系）
     */
    suspend fun generateCharacterCards(
        config: AiConfig,
        book: BookItem,
        currentChapterIndex: Int,
        readSoFarExcerpt: String
    ): List<CharacterCardItem> {
        val curTitle = book.chapters.getOrNull(currentChapterIndex)?.title ?: "第 ${currentChapterIndex + 1} 章"
        val sysPrompt = """
你是「书荟」伴读小荟，擅长帮读者整理「零剧透人物关系小卡」。
请严格仅从下方「已读内容摘录」中提取已出场的主要人物（最多 8 位），只输出单个合法 JSON 对象，禁止额外文字或 Markdown 标记：
{"characters":[{"name":"姓名或常用称谓","role":"2-8字身份","relation":"与主角或其他人的简短关系（18字内）","firstSeen":"出场章/场景（可留空）","note":"截止目前的特征或处境（24字内，严禁剧透后文）"}]}
硬性要求：
1. 绝对不能编造摘录里没出现过的人物或后文身份反转/结局。
2. 若是非虚构类无人物作品，可改为提取 3-6 位反复提及的核心学者/历史人物；确实无人则返回 {"characters":[]}。
        """.trimIndent()
        val userPrompt = "书名：《${book.title}》（作者：${book.author}）\n当前进度：《$curTitle》\n【已读内容摘录】：\n${readSoFarExcerpt.takeLast(4800)}"
        val (raw, _) = requestCompletion(config, sysPrompt, userPrompt, stream = false)
        val obj = extractFirstJsonObject(raw)
        val arr = obj.optJSONArray("characters") ?: return emptyList()
        return buildList {
            for (i in 0 until minOf(arr.length(), 10)) {
                val item = arr.optJSONObject(i) ?: continue
                val name = item.optString("name").trim()
                if (name.isEmpty()) continue
                add(
                    CharacterCardItem(
                        name = name.take(16),
                        role = item.optString("role").trim().take(16),
                        relation = item.optString("relation").trim().take(36),
                        firstSeen = item.optString("firstSeen").trim().take(16),
                        note = item.optString("note").trim().take(48)
                    )
                )
            }
        }
    }

    /**
     * 9. 2 分钟「播客式」听懂本章（350-500 字自然口语单口稿，直接配合 Edge 神经音色朗读）
     */
    suspend fun generatePodcastScript(
        config: AiConfig,
        bookTitle: String,
        chapterTitle: String,
        record: AiSummaryRecord
    ): String {
        val cardsBrief = record.cards.take(5).joinToString("\n") { "- ${it.title}：${it.body}" }
        val flowBrief = record.flow.take(5).joinToString(" → ") { it.title }
        val sysPrompt = """
你是「书荟」的电台主播小荟。请把给定的本章梳理素材改写成一段 350～500 字的自然口语化单口播客稿（朗读时长约 1.5～2 分钟）。
硬性要求：
1. 纯文本输出，不要出现 Markdown 符号（* # -）、编号列表、括号舞台指示或“欢迎收听”等浮夸片头；
2. 语气像朋友喝着茶聊天，句子短而顺口，适合语音朗读，开头直接点题切入；
3. 忠实素材内容，严禁编造或剧透后续章节。
        """.trimIndent()
        val userPrompt = """
书名：《$bookTitle》
章节：《$chapterTitle》
核心提炼：${record.headline}
摘要：${record.summary}
重点卡片：
$cardsBrief
脉络：$flowBrief
        """.trimIndent()
        val (reply, _) = requestCompletion(config, sysPrompt, userPrompt, stream = false)
        return reply
            .replace(Regex("[*#`>]+"), "")
            .trim()
            .take(1200)
    }

    /**
     * 10. 「我自己的」读后感 / 短评草稿（严格基于用户自己的划线书摘 + 已缓存摘要整理润色）
     */
    suspend fun generateBookReviewDraft(
        config: AiConfig,
        bookTitle: String,
        author: String,
        highlights: List<String>,
        cachedSummariesText: String
    ): String {
        val sysPrompt = """
你是温润克制的个人阅读记录助手。请严格基于读者本人在这本书里留下的「划线/书摘」及已读摘要，整理出一篇有个人口吻、自然真诚的读后感草稿（约 220～360 字简体中文）。
要求：
1. 用第一人称“我”的视角，像写给自己的读书随笔，不要写官腔书评、禁用“深刻揭示”“震撼人心”“值得一读”；
2. 优先围绕读者划出来的句子展开，自然串联 1～2 处原文短句；
3. 严禁编造读者未提供的内容或剧透未读章节。纯文本输出，分 2～3 个自然段。
        """.trimIndent()
        val userPrompt = buildString {
            appendLine("书名：《$bookTitle》（作者：$author）")
            if (highlights.isNotEmpty()) {
                appendLine("【我的划线与书摘】：")
                highlights.take(15).forEachIndexed { i, h -> appendLine("${i + 1}. $h") }
            }
            if (cachedSummariesText.isNotBlank()) {
                appendLine("\n【已读章节摘要参考】：\n${cachedSummariesText.take(2200)}")
            }
        }
        val (reply, _) = requestCompletion(config, sysPrompt, userPrompt, stream = false)
        return reply.trim().take(900)
    }

    /**
     * 11. 划线变复习闪卡（单段 -> Q&A 闪卡，轻量极快，GLM Flash 兜底也稳）
     */
    suspend fun generateFlashcardFromHighlight(
        config: AiConfig,
        bookTitle: String,
        highlightText: String
    ): FlashcardItem {
        val sysPrompt = """
你是知识复习闪卡助手。请把给定的书籍划线转成 1 张简洁清晰的复习闪卡（正面提问，背面解答）。
严格只输出单个合法 JSON：{"question":"18-40字启发式问题","answer":"30-80字清晰简洁答案"}，不要输出任何额外文字或 Markdown 标记。
        """.trimIndent()
        val userPrompt = "书名：《$bookTitle》\n划线内容：「${highlightText.take(450)}」"
        val (raw, _) = requestCompletion(config, sysPrompt, userPrompt, stream = false)
        val obj = extractFirstJsonObject(raw)
        val q = obj.optString("question").trim().ifBlank { "这段划线最核心表达了什么观点？" }
        val a = obj.optString("answer").trim().ifBlank { highlightText.take(100) }
        return FlashcardItem(question = q.take(64), answer = a.take(140), quote = highlightText.take(180))
    }

    data class CrossBookQueryPlan(
        val terms: List<String> = emptyList(),
        val mentionedBooks: List<String> = emptyList()
    )

    /**
     * 12a. 跨书问问极速意图扩词（将自然语言问题拆成核心词 + 同义概念词 + 点名书名，带 3.5s 超时防拖慢）
     */
    suspend fun expandCrossBookQueryTerms(
        config: AiConfig,
        question: String,
        shelfTitles: List<String>
    ): CrossBookQueryPlan {
        val localFallback = com.shuhui.reader.core.store.CrossBookSearchIndex.extractLocalQueryTerms(question)
        val matchedShelfByName = shelfTitles.filter { t ->
            t.length >= 2 && question.contains(t, ignoreCase = true)
        }
        val sysPrompt = """
你是检索扩词助手。请把读者的中文提问转成适合书架全文检索的关键词（含核心词与常见同义/近义词，2-4字为主，最多10个），并识别提问中提到的书架书名。
严格只输出单个合法 JSON，不要输出任何额外文字或 Markdown 标记：
{"terms":["词1","词2"],"books":["书名"]}
        """.trimIndent()
        val userPrompt = buildString {
            appendLine("提问：$question")
            if (shelfTitles.isNotEmpty()) {
                append("书架书目：").append(shelfTitles.take(30).joinToString("、"))
            }
        }
        val remotePlan = kotlinx.coroutines.withTimeoutOrNull(3_800L) {
            runCatching {
                val (raw, _) = requestCompletion(config, sysPrompt, userPrompt, stream = false)
                val obj = extractFirstJsonObject(raw)
                val termsArr = obj.optJSONArray("terms")
                val terms = buildList {
                    if (termsArr != null) {
                        for (i in 0 until minOf(termsArr.length(), 12)) {
                            termsArr.optString(i).trim().takeIf { it.length in 1..10 }?.let { add(it) }
                        }
                    }
                }
                val booksArr = obj.optJSONArray("books")
                val books = buildList {
                    if (booksArr != null) {
                        for (i in 0 until minOf(booksArr.length(), 6)) {
                            booksArr.optString(i).trim().takeIf { it.isNotEmpty() }?.let { add(it) }
                        }
                    }
                }
                CrossBookQueryPlan(
                    terms = (terms + localFallback).distinct().take(14),
                    mentionedBooks = (books + matchedShelfByName).distinct()
                )
            }.getOrNull()
        }
        return remotePlan ?: CrossBookQueryPlan(
            terms = localFallback,
            mentionedBooks = matchedShelfByName
        )
    }

    /**
     * 12b. 跨书串联检索与多轮追问（支持基于四层召回片段横向对比，或 0 命中时诚实兜底）
     */
    suspend fun streamCrossBookSynthesis(
        config: AiConfig,
        question: String,
        matchedSnippetsText: String,
        history: List<ChatTurn> = emptyList(),
        shelfTitles: List<String> = emptyList(),
        onStreamUpdate: (String) -> Unit
    ): String {
        val hasSnippets = matchedSnippetsText.isNotBlank()
        val sysPrompt = if (hasSnippets) {
            """
你是「书荟」的伴读小荟，正在帮读者做「跨书问问」串联对比。
下方是已从读者书架（划线/AI笔记/AI梳理卡片/已读原书正文）中精确召回的跨书片段。请严格遵守：
1. 用温润、清晰、有洞见的简体中文直接作答（约 200～340 字），不要输出 JSON 或多余寒暄；
2. 每处观点明确带上《书名》，重点指出不同书之间的呼应、对照或视角差异；
3. 严禁编造片段里不存在的书名、原话或后续未读剧透；
4. 若读者在追问（如要求对比表、行动建议或深挖某本书），请紧扣已有片段自然延展回答。
            """.trimIndent()
        } else {
            """
你是「书荟」的伴读小荟。在读者当前书架范围内暂未检索到直接匹配的原文或划线片段。
请用简洁真诚的简体中文作答（约 140～220 字）：
1. 第一句坦诚说明当前书架已检范围内暂未找到直接对应的原句或笔记；
2. 结合读者书架现有的书目（如有），简要点出其中哪 1～2 本书可能与该主题间接相关，或建议改换什么角度/切换「全书架正文」范围再查；
3. 严禁假装查到了原文或编造书架上不存在的书。
            """.trimIndent()
        }

        val userPrompt = if (history.isEmpty()) {
            if (hasSnippets) {
                "读者提问：$question\n\n【本地检索到的跨书证据片段】：\n${matchedSnippetsText.take(5000)}"
            } else {
                "读者提问：$question\n\n【读者书架书目】：${shelfTitles.take(20).joinToString("、").ifBlank { "暂无藏书" }}"
            }
        } else {
            buildString {
                appendLine("读者追问：$question")
                if (hasSnippets) {
                    appendLine("\n【参考跨书证据片段】：\n${matchedSnippetsText.take(3600)}")
                }
            }
        }

        val (answer, _) = requestCompletion(
            config = config,
            systemPrompt = sysPrompt,
            userPrompt = userPrompt,
            history = history.takeLast(6),
            stream = true,
            onDelta = { full, _ -> onStreamUpdate(full) }
        )
        return answer
    }

    /**
     * 7. 测试连接：「只回复两个字：正常」
     */
    suspend fun testConnection(config: AiConfig): Pair<Boolean, String> {
        val t0 = System.currentTimeMillis()
        return runCatching {
            val (reply, model) = requestCompletion(
                config = config,
                systemPrompt = "你是一个连通性检测助手。",
                userPrompt = "只回复两个字：正常",
                stream = false
            )
            val dt = System.currentTimeMillis() - t0
            true to "连接成功 ($model · ${dt}ms)：${reply.take(20)}"
        }.getOrElse { e ->
            false to (e.message ?: "连接测试失败")
        }
    }

    /**
     * 单通道独立测速与验证（供「模型通道配置」弹窗的主力/备选按钮单独测试）
     */
    suspend fun testSingleEndpoint(
        endpoint: AiChannelEndpoint,
        customHeadersJson: String = ""
    ): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val t0 = System.currentTimeMillis()
        runCatching {
            val customHeaders = parseCustomHeaders(customHeadersJson)
            val (reply, model) = executeSingleChannelWithRetries(
                channel = endpoint,
                customHeaders = customHeaders,
                systemPrompt = "你是一个连通性检测助手。",
                userPrompt = "只回复两个字：正常",
                history = emptyList(),
                stream = false,
                failFastOn429 = true,
                onDelta = null
            )
            val dt = System.currentTimeMillis() - t0
            true to "正常 · ${dt}ms ($model)"
        }.getOrElse { e ->
            val raw = e.message.orEmpty()
            val shortMsg = when {
                raw.contains("429") -> "429 限流"
                raw.contains("401") || raw.contains("403") -> "Key 无效"
                raw.contains("timeout", ignoreCase = true) -> "连接超时"
                else -> raw.take(26).ifBlank { "连接失败" }
            }
            false to shortMsg
        }
    }

    /**
     * 从 OpenAI 兼容端点拉取 `/models` 可选模型列表
     */
    suspend fun fetchAvailableModels(
        endpoint: AiChannelEndpoint,
        customHeadersJson: String = ""
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatching {
            val modelsUrl = endpoint.url
                .trimEnd('/')
                .replace(Regex("/chat/completions$"), "/models")
            val customHeaders = parseCustomHeaders(customHeadersJson)
            val reqBuilder = Request.Builder()
                .url(modelsUrl)
                .get()
            if (endpoint.apiKey.isNotBlank()) {
                reqBuilder.header("Authorization", "Bearer ${endpoint.apiKey}")
            }
            customHeaders.forEach { (k, v) -> reqBuilder.header(k, v) }
            client.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("HTTP ${resp.code}")
                }
                val bodyStr = readBoundedString(resp, MAX_RESPONSE_BYTES)
                val arr = JSONObject(bodyStr).optJSONArray("data") ?: JSONArray()
                val result = mutableListOf<String>()
                for (i in 0 until arr.length()) {
                    val id = arr.optJSONObject(i)?.optString("id", "").orEmpty().trim()
                    if (id.isNotBlank()) result += id
                }
                result.sorted()
            }
        }
    }

    // ==================== 4.3 输出归一化与容错解析 ====================

    private fun truncateChapterForPrompt(raw: String, maxChars: Int): String {
        val clean = raw.trim()
        if (clean.length <= maxChars) return clean
        val headCount = (maxChars * 0.62f).toInt()
        val tailCount = maxChars - headCount - 16
        return clean.take(headCount) + "\n\n[...中段省略...]\n\n" + clean.takeLast(tailCount.coerceAtLeast(200))
    }

    private fun extractFirstJsonObject(raw: String): JSONObject {
        val stripped = raw.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        runCatching { return JSONObject(stripped) }
        val firstBrace = stripped.indexOf('{')
        val lastBrace = stripped.lastIndexOf('}')
        if (firstBrace >= 0 && lastBrace > firstBrace) {
            val sub = stripped.substring(firstBrace, lastBrace + 1)
            runCatching { return JSONObject(sub) }
        }
        throw IllegalStateException("AI 返回格式非有效 JSON，请重试")
    }

    /**
     * 规格 4.3 归一化：
     * cards ≤10、flow ≤10、questions ≤3、导图深度 ≤3 且每层子节点 ≤6；
     * 兼容字段名别名 core/overview、type、content/detail/desc
     */
    private fun normalizeSummaryRecord(
        key: String,
        title: String,
        obj: JSONObject,
        includeMindMap: Boolean,
        modelName: String
    ): AiSummaryRecord {
        val validTags = setOf("核心观点", "关键人物", "重要概念", "情节伏笔", "金句摘录")
        val validKinds = setOf("起因", "发展", "转折", "高潮", "结论", "推导")

        val headline = obj.optString("headline")
            .ifBlank { obj.optString("core") }
            .ifBlank { "$title 核心脉络" }
            .take(36)
        val paceTag = obj.optString("pace").trim()
            .replace(Regex("[。，、；：\\s]+"), "")
            .take(4)

        val summary = obj.optString("summary")
            .ifBlank { obj.optString("overview") }
            .ifBlank { obj.optString("desc") }
            .take(400)

        val cards = mutableListOf<AiKnowledgeCard>()
        val cardsArr = obj.optJSONArray("cards") ?: JSONArray()
        for (i in 0 until minOf(cardsArr.length(), 10)) {
            val c = cardsArr.optJSONObject(i) ?: continue
            val rawTag = c.optString("tag").ifBlank { c.optString("type") }.trim()
            val normalizedTag = validTags.firstOrNull { rawTag.contains(it) } ?: "核心观点"
            val cTitle = c.optString("title").ifBlank { normalizedTag }.take(28)
            val cBody = c.optString("body")
                .ifBlank { c.optString("content") }
                .ifBlank { c.optString("detail") }
                .ifBlank { c.optString("desc") }
                .take(80)
            val quote = c.optString("quote").take(90)
            if (cBody.isNotBlank() || cTitle.isNotBlank()) {
                cards.add(AiKnowledgeCard(normalizedTag, cTitle, cBody, quote))
            }
        }

        val flow = mutableListOf<AiFlowStep>()
        val flowArr = obj.optJSONArray("flow") ?: JSONArray()
        for (i in 0 until minOf(flowArr.length(), 10)) {
            val f = flowArr.optJSONObject(i) ?: continue
            val rawKind = f.optString("kind").ifBlank { f.optString("type") }.trim()
            val normalizedKind = validKinds.firstOrNull { rawKind.contains(it) } ?: "发展"
            val fTitle = f.optString("title").ifBlank { "阶段 ${i + 1}" }.take(28)
            val fDetail = f.optString("detail")
                .ifBlank { f.optString("content") }
                .ifBlank { f.optString("desc") }
                .take(64)
            flow.add(AiFlowStep(normalizedKind, fTitle, fDetail))
        }

        val questions = mutableListOf<String>()
        val qArr = obj.optJSONArray("questions") ?: JSONArray()
        for (i in 0 until minOf(qArr.length(), 3)) {
            val q = when (val item = qArr.opt(i)) {
                is String -> item
                is JSONObject -> item.optString("question").ifBlank { item.optString("content") }
                else -> ""
            }.trim()
            if (q.isNotBlank()) questions.add(q)
        }

        val mindmap = if (includeMindMap) {
            obj.optJSONObject("mindmap")?.let { normalizeMindMapNode(it, depth = 1, fallbackTitle = title) }
                ?: AiMindMapNode(
                    title = title.take(10),
                    children = cards.take(5).map { c ->
                        AiMindMapNode(
                            title = c.title.take(12),
                            children = listOf(AiMindMapNode(title = c.body.take(16), note = c.body))
                        )
                    }
                )
        } else null

        val now = System.currentTimeMillis()
        return AiSummaryRecord(
            key = key,
            title = title,
            headline = headline,
            summary = summary,
            cards = cards,
            flow = flow,
            questions = questions,
            mindmap = mindmap,
            paceTag = paceTag,
            at = now,
            usedAt = now,
            model = modelName
        )
    }

    private fun normalizeMindMapNode(obj: JSONObject, depth: Int, fallbackTitle: String = "节点"): AiMindMapNode {
        val maxTitleLen = when (depth) {
            1 -> 12
            2 -> 14
            else -> 18
        }
        val title = obj.optString("title")
            .ifBlank { obj.optString("name") }
            .ifBlank { fallbackTitle }
            .take(maxTitleLen)
        val note = obj.optString("note")
            .ifBlank { obj.optString("detail") }
            .ifBlank { obj.optString("desc") }
            .take(80)

        val children = mutableListOf<AiMindMapNode>()
        if (depth < 3) {
            val arr = obj.optJSONArray("children") ?: JSONArray()
            for (i in 0 until minOf(arr.length(), 6)) {
                arr.optJSONObject(i)?.let { childObj ->
                    children.add(normalizeMindMapNode(childObj, depth + 1, "分支 ${i + 1}"))
                }
            }
        }
        return AiMindMapNode(title = title, note = note, children = children)
    }

    // ==================== 4.5 导出完整 Markdown ====================

    fun exportRecordToMarkdown(
        bookTitle: String,
        record: AiSummaryRecord,
        followUpHistory: List<ChatTurn>
    ): String = buildString {
        appendLine("# 《$bookTitle》· ${if (record.key == "book") "全书知识导图与梳理" else "${record.title} · 本章梳理"}")
        appendLine()
        appendLine("> **核心提炼**：${record.headline}")
        appendLine()
        appendLine("## 摘要")
        appendLine(record.summary)
        appendLine()

        record.mindmap?.let { root ->
            appendLine("## 思维导图")
            fun appendNode(node: AiMindMapNode, indent: Int) {
                val pad = "  ".repeat(indent)
                val noteSuffix = if (node.note.isNotBlank()) " — *${node.note}*" else ""
                appendLine("$pad- **${node.title}**$noteSuffix")
                node.children.forEach { appendNode(it, indent + 1) }
            }
            appendNode(root, 0)
            appendLine()
        }

        if (record.cards.isNotEmpty()) {
            appendLine("## 知识卡片")
            record.cards.forEach { c ->
                appendLine("### 【${c.tag}】${c.title}")
                appendLine(c.body)
                if (c.quote.isNotBlank()) {
                    appendLine("> 「${c.quote}」")
                }
                appendLine()
            }
        }

        if (record.flow.isNotEmpty()) {
            appendLine("## 脉络流程图")
            record.flow.forEachIndexed { idx, step ->
                appendLine("${idx + 1}. **[${step.kind}] ${step.title}**：${step.detail}")
            }
            appendLine()
        }

        if (record.questions.isNotEmpty()) {
            appendLine("## 思考题")
            record.questions.forEachIndexed { idx, q ->
                appendLine("${idx + 1}. $q")
            }
            appendLine()
        }

        if (followUpHistory.isNotEmpty()) {
            appendLine("## 伴读追问记录")
            followUpHistory.forEach { turn ->
                val who = if (turn.role == "user") "**问**" else "**AI 解答**"
                appendLine("- $who：${turn.content}")
            }
        }
    }
}
