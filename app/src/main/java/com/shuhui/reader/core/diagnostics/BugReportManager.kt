package com.shuhui.reader.core.diagnostics

import android.content.Context
import android.os.Build
import androidx.compose.runtime.Immutable
import com.shuhui.reader.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.UUID

@Immutable
data class CrashLogRecord(
    val id: String,
    val timestamp: Long,
    val threadName: String,
    val exceptionSummary: String,
    val stackTrace: String,
    val appVersion: String,
    val deviceInfo: String,
    val breadcrumbs: List<String> = emptyList()
)

@Immutable
data class SavedBugFeedback(
    val id: String,
    val createdAt: Long,
    val category: String,
    val description: String,
    val steps: String,
    val attachedCrashId: String? = null,
    val reportMarkdown: String
)

/**
 * 书荟用户 Bug 收集与崩溃诊断中心（纯本地零第三方 SDK，自动脱敏密钥与 Cookie）：
 * 1. 全局未捕获异常（UncaughtExceptionHandler）自动捕获闪退堆栈、机型/系统版本与最近 60 条操作面包屑
 * 2. 运行时轻量环形日志缓冲（100 条），记录网络/解析/AI/TTS/书源非致命异常
 * 3. 导出/复制结构化 Markdown 诊断包前严格脱敏 Bearer Token、API Key、Cookie 等隐私字段
 */
object BugReportManager {

    private const val MAX_BREADCRUMBS = 100
    private const val MAX_CRASH_FILES = 10
    private const val MAX_SAVED_REPORTS = 20

    val BUG_CATEGORIES = listOf(
        "闪退崩溃",
        "阅读排版",
        "AI 伴读",
        "听书朗读",
        "网文书源",
        "搜书导入",
        "其他建议"
    )

    private val lock = Any()
    private val breadcrumbs = ArrayDeque<String>(MAX_BREADCRUMBS + 4)

    @Volatile
    private var installed = false

    @Volatile
    private var appContext: Context? = null

    private var previousHandler: Thread.UncaughtExceptionHandler? = null

    private fun crashDir(ctx: Context): File = File(ctx.filesDir, "shuhui/crash_logs").apply { mkdirs() }
    private fun feedbackDir(ctx: Context): File = File(ctx.filesDir, "shuhui/bug_reports").apply { mkdirs() }
    private fun unreadCrashMarker(ctx: Context): File = File(crashDir(ctx), ".unread_crash")

    fun install(context: Context) {
        appContext = context.applicationContext
        if (installed) return
        synchronized(lock) {
            if (installed) return
            previousHandler = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                runCatching { persistCrash(context.applicationContext, thread, throwable) }
                previousHandler?.uncaughtException(thread, throwable)
            }
            installed = true
        }
        recordEvent("APP", "书荟启动 v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
    }

    fun recordEvent(tag: String, message: String) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val line = "[$time][$tag] ${sanitizeSensitiveText(message).take(220)}"
        synchronized(lock) {
            if (breadcrumbs.size >= MAX_BREADCRUMBS) breadcrumbs.removeFirst()
            breadcrumbs.addLast(line)
        }
    }

    fun recordError(tag: String, message: String, throwable: Throwable? = null) {
        val errDetail = throwable?.let { "${it.javaClass.simpleName}: ${it.message.orEmpty()}" }.orEmpty()
        val combined = if (errDetail.isNotBlank()) "$message | $errDetail" else message
        recordEvent("ERR/$tag", combined)
    }

    fun getRecentBreadcrumbs(limit: Int = 60): List<String> = synchronized(lock) {
        breadcrumbs.toList().takeLast(limit)
    }

    fun hasUnreadCrash(context: Context): Boolean = unreadCrashMarker(context).exists()

    fun markCrashRead(context: Context) {
        runCatching { unreadCrashMarker(context).delete() }
    }

    fun collectDeviceSummary(context: Context): String {
        val dm = context.resources.displayMetrics
        val rt = Runtime.getRuntime()
        val usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L)
        val maxMb = rt.maxMemory() / (1024L * 1024L)
        return buildString {
            append("应用版本: v${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE})\n")
            append("设备机型: ${Build.BRAND} ${Build.MODEL} (${Build.DEVICE})\n")
            append("系统版本: Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n")
            append("屏幕分辨: ${dm.widthPixels}x${dm.heightPixels} (${dm.densityDpi}dpi)\n")
            append("内存状态: ${usedMb}MB / ${maxMb}MB")
        }
    }

    private fun persistCrash(context: Context, thread: Thread, throwable: Throwable) {
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        val stack = sanitizeSensitiveText(sw.toString()).take(16_000)
        val summary = sanitizeSensitiveText(
            "${throwable.javaClass.simpleName}: ${throwable.message?.take(160) ?: "无详细消息"}"
        )
        val now = System.currentTimeMillis()
        val id = "crash_${now}_${UUID.randomUUID().toString().take(4)}"
        val crumbsArr = JSONArray()
        getRecentBreadcrumbs(60).forEach { crumbsArr.put(it) }

        val obj = JSONObject()
            .put("id", id)
            .put("timestamp", now)
            .put("threadName", thread.name)
            .put("exceptionSummary", summary)
            .put("stackTrace", stack)
            .put("appVersion", "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            .put("deviceInfo", collectDeviceSummary(context))
            .put("breadcrumbs", crumbsArr)

        val dir = crashDir(context)
        val outFile = File(dir, "$id.json")
        outFile.writeText(obj.toString(), Charsets.UTF_8)
        unreadCrashMarker(context).writeText(id, Charsets.UTF_8)

        // 仅保留最近 10 份崩溃日志
        dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }
            ?.sortedByDescending { it.lastModified() }
            ?.drop(MAX_CRASH_FILES)
            ?.forEach { it.delete() }
    }

    fun loadCrashLogs(context: Context): List<CrashLogRecord> {
        val dir = crashDir(context)
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }
            ?.sortedByDescending { it.lastModified() }
            ?: return emptyList()
        return files.mapNotNull { file ->
            runCatching {
                val obj = JSONObject(file.readText(Charsets.UTF_8))
                val arr = obj.optJSONArray("breadcrumbs") ?: JSONArray()
                val crumbs = buildList {
                    for (i in 0 until arr.length()) {
                        arr.optString(i).takeIf { it.isNotBlank() }?.let { add(it) }
                    }
                }
                CrashLogRecord(
                    id = obj.optString("id", file.nameWithoutExtension),
                    timestamp = obj.optLong("timestamp", file.lastModified()),
                    threadName = obj.optString("threadName", "main"),
                    exceptionSummary = obj.optString("exceptionSummary", "未知异常"),
                    stackTrace = obj.optString("stackTrace", ""),
                    appVersion = obj.optString("appVersion", ""),
                    deviceInfo = obj.optString("deviceInfo", ""),
                    breadcrumbs = crumbs
                )
            }.getOrNull()
        }
    }

    fun clearCrashLogs(context: Context) {
        runCatching {
            crashDir(context).listFiles()?.forEach { it.delete() }
        }
    }

    fun loadSavedFeedbacks(context: Context): List<SavedBugFeedback> {
        val dir = feedbackDir(context)
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }
            ?.sortedByDescending { it.lastModified() }
            ?: return emptyList()
        return files.mapNotNull { f ->
            runCatching {
                val o = JSONObject(f.readText(Charsets.UTF_8))
                SavedBugFeedback(
                    id = o.optString("id", f.nameWithoutExtension),
                    createdAt = o.optLong("createdAt", f.lastModified()),
                    category = o.optString("category", "其他建议"),
                    description = o.optString("description", ""),
                    steps = o.optString("steps", ""),
                    attachedCrashId = o.optString("attachedCrashId").takeIf { it.isNotBlank() },
                    reportMarkdown = o.optString("reportMarkdown", "")
                )
            }.getOrNull()
        }
    }

    fun buildDiagnosticMarkdown(
        context: Context,
        category: String,
        description: String,
        steps: String,
        includeLatestCrash: Boolean,
        includeRuntimeLogs: Boolean,
        latestCrash: CrashLogRecord? = null,
        extraContextSummary: String = ""
    ): String {
        val timeFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
        val nowStr = timeFmt.format(Date())
        return buildString {
            appendLine("# 书荟 Bug 反馈与诊断报告")
            appendLine()
            appendLine("- **问题分类**：$category")
            appendLine("- **提交时间**：$nowStr")
            appendLine()
            appendLine("## 问题描述")
            appendLine(description.trim().ifBlank { "（用户未填写文字描述）" })
            if (steps.isNotBlank()) {
                appendLine()
                appendLine("## 复现步骤")
                appendLine(steps.trim())
            }
            appendLine()
            appendLine("## 运行环境")
            appendLine("```")
            appendLine(collectDeviceSummary(context))
            if (extraContextSummary.isNotBlank()) {
                appendLine(sanitizeSensitiveText(extraContextSummary))
            }
            appendLine("```")

            if (includeLatestCrash && latestCrash != null) {
                appendLine()
                appendLine("## 最近崩溃记录（${timeFmt.format(Date(latestCrash.timestamp))}）")
                appendLine("- 线程：`${latestCrash.threadName}`")
                appendLine("- 摘要：`${latestCrash.exceptionSummary}`")
                appendLine("```")
                appendLine(latestCrash.stackTrace.take(6000))
                appendLine("```")
            }

            if (includeRuntimeLogs) {
                val logs = getRecentBreadcrumbs(50)
                if (logs.isNotEmpty()) {
                    appendLine()
                    appendLine("## 最近运行诊断日志（已自动脱敏）")
                    appendLine("```")
                    logs.forEach { appendLine(it) }
                    appendLine("```")
                }
            }
        }.trim()
    }

    fun saveBugFeedback(
        context: Context,
        category: String,
        description: String,
        steps: String,
        attachedCrashId: String?,
        reportMarkdown: String
    ): SavedBugFeedback {
        val now = System.currentTimeMillis()
        val id = "fb_${now}_${UUID.randomUUID().toString().take(4)}"
        val record = SavedBugFeedback(
            id = id,
            createdAt = now,
            category = category,
            description = description.trim(),
            steps = steps.trim(),
            attachedCrashId = attachedCrashId,
            reportMarkdown = reportMarkdown
        )
        runCatching {
            val dir = feedbackDir(context)
            val obj = JSONObject()
                .put("id", record.id)
                .put("createdAt", record.createdAt)
                .put("category", record.category)
                .put("description", record.description)
                .put("steps", record.steps)
                .put("attachedCrashId", record.attachedCrashId ?: "")
                .put("reportMarkdown", record.reportMarkdown)
            File(dir, "$id.json").writeText(obj.toString(), Charsets.UTF_8)
            dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }
                ?.sortedByDescending { it.lastModified() }
                ?.drop(MAX_SAVED_REPORTS)
                ?.forEach { it.delete() }
        }
        return record
    }

    /**
     * 严守安全红线：自动脱敏 API Key、Bearer Token、Cookie 与账号凭证
     */
    fun sanitizeSensitiveText(raw: String): String {
        if (raw.isEmpty()) return raw
        return raw
            .replace(Regex("""(?i)(Bearer\s+)[A-Za-z0-9._\-]{8,}"""), "$1***REDACTED***")
            .replace(Regex("""\b(?:sk|ms)-[A-Za-z0-9_\-]{12,}\b"""), "***API_KEY_REDACTED***")
            .replace(Regex("""(?i)(api[_-]?key|token|password|passwd|remix_userkey|cookie)\s*[:=]\s*[^\s;,"']+"""), "$1=***REDACTED***")
    }
}
