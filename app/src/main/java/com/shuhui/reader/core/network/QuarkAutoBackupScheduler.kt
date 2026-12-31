package com.shuhui.reader.core.network

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import com.shuhui.reader.core.store.ShuHuiStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 夸克网盘每日定时自动备份调度器（零额外依赖，使用系统 AlarmManager + BootReceiver）
 * - 支持用户自选每天 HH:mm（如 22:00 / 02:30）
 * - 即使应用未打开，到点也会后台静默将全部藏书与阅读记录上传至夸克「书荟」文件夹
 * - 自动在完成/重启设备后重新预约次日同一时间
 */
object QuarkAutoBackupScheduler {
    const val ACTION_AUTO_BACKUP = "com.shuhui.reader.action.QUARK_AUTO_BACKUP"
    private const val REQUEST_CODE = 4201

    fun todayKey(): String = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())

    fun formatTime(hour: Int, minute: Int): String =
        "${hour.coerceIn(0, 23).toString().padStart(2, '0')}:${minute.coerceIn(0, 59).toString().padStart(2, '0')}"

    fun isPastTodaySchedule(hour: Int, minute: Int): Boolean {
        val now = Calendar.getInstance()
        val target = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
            set(Calendar.MINUTE, minute.coerceIn(0, 59))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return !now.before(target)
    }

    fun scheduleNext(context: Context, hour: Int, minute: Int) {
        val appCtx = context.applicationContext
        val alarmManager = appCtx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pi = buildPendingIntent(appCtx)

        val nextTrigger = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
            set(Calendar.MINUTE, minute.coerceIn(0, 59))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= System.currentTimeMillis() + 5_000L) {
                add(Calendar.DAY_OF_YEAR, 1)
            }
        }.timeInMillis

        runCatching {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                nextTrigger,
                pi
            )
        }
    }

    fun cancel(context: Context) {
        val appCtx = context.applicationContext
        val alarmManager = appCtx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        runCatching {
            alarmManager.cancel(buildPendingIntent(appCtx))
        }
    }

    private fun buildPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, QuarkAutoBackupReceiver::class.java).apply {
            action = ACTION_AUTO_BACKUP
        }
        return PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /**
     * 将本地书籍封面压缩为轻量 JPEG Base64，嵌入阅读进度档案，确保旧书回退为 TXT 备份时仍能完整还原封面
     */
    fun encodeCoverToBase64(coverPath: String?): String {
        if (coverPath.isNullOrBlank()) return ""
        return runCatching {
            val f = File(coverPath)
            if (!f.exists() || f.length() <= 0L) return@runCatching ""
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.absolutePath, bounds)
            val srcW = bounds.outWidth
            val srcH = bounds.outHeight
            if (srcW <= 0 || srcH <= 0) return@runCatching ""
            var sample = 1
            while (srcW / sample > 420 || srcH / sample > 600) {
                sample *= 2
            }
            val bmp = BitmapFactory.decodeFile(
                f.absolutePath,
                BitmapFactory.Options().apply { inSampleSize = sample }
            ) ?: return@runCatching ""
            val maxW = 360
            val scaled = if (bmp.width > maxW) {
                val targetH = (bmp.height.toFloat() * maxW / bmp.width).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(bmp, maxW, targetH, true).also {
                    if (it !== bmp) bmp.recycle()
                }
            } else bmp
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 78, out)
            scaled.recycle()
            Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        }.getOrDefault("")
    }

    /**
     * 将备份档案中的封面 Base64 还原为本地 PNG 文件
     */
    fun decodeCoverBase64ToFile(base64: String, targetFile: File): Boolean {
        if (base64.isBlank()) return false
        return runCatching {
            val bytes = Base64.decode(base64, Base64.DEFAULT)
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@runCatching false
            targetFile.parentFile?.mkdirs()
            FileOutputStream(targetFile).use { bmp.compress(Bitmap.CompressFormat.PNG, 92, it) }
            bmp.recycle()
            targetFile.exists() && targetFile.length() > 0L
        }.getOrDefault(false)
    }

    /**
     * 后台静默执行一次完整夸克「书荟」文件夹备份（自动清理旧重复备份，保留封面缩略图）
     */
    suspend fun performHeadlessBackup(context: Context): Result<Int> = runCatching {
        val appCtx = context.applicationContext
        val storage = ShuHuiStorage(appCtx)
        val state = storage.loadAppState()
        val cookie = state.quarkCookie
        if (cookie.isBlank()) throw IllegalStateException("未登录夸克网盘")
        if (state.books.isEmpty()) return@runCatching 0

        val service = DiscoverAndQuarkService(appCtx)
        var currentCk = cookie
        val (backupFid, ck1) = service.ensureQuarkBackupFolder("书荟", currentCk)
        currentCk = ck1
        val (previousEntries, ckPrev) = runCatching {
            service.listAllQuarkFiles(backupFid, currentCk)
        }.getOrDefault(emptyList<DiscoverAndQuarkService.QuarkFileEntry>() to currentCk)
        currentCk = ckPrev

        val tempDir = File(appCtx.cacheDir, "quark_auto_backup_tmp").apply { mkdirs() }
        try {
            var uploadedBooks = 0
            val uploadedNames = mutableSetOf<String>()
            val progressArr = JSONArray()

            for (book in state.books) {
                val srcFile = book.sourceFilePath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
                val uploadFile: File
                val uploadName: String
                var tempCreated = false

                if (srcFile != null) {
                    uploadFile = srcFile
                    val ext = book.format.ext.lowercase()
                    val rawName = if (srcFile.name.endsWith(".$ext", true)) srcFile.name else "${book.title}.$ext"
                    uploadName = rawName.replace(Regex("""[\\/:*?"<>|]"""), "_").trim().take(120).ifBlank { "book.$ext" }
                } else {
                    val exported = File(tempDir, "${book.id}.txt")
                    val sb = StringBuilder()
                    book.chapters.forEach { ch ->
                        sb.appendLine(ch.title)
                        sb.appendLine()
                        sb.appendLine(storage.readChapterText(book.id, ch.byteOffset, ch.byteLength))
                        sb.appendLine()
                    }
                    exported.writeText(sb.toString().ifBlank { "${book.title}\n${book.author}\n" }, Charsets.UTF_8)
                    uploadFile = exported
                    uploadName = "${book.title.replace(Regex("""[\\/:*?"<>|]"""), "_").trim().take(110).ifBlank { "book" }}.txt"
                    tempCreated = true
                }

                try {
                    currentCk = service.uploadFileToQuark(backupFid, uploadFile, uploadName, currentCk)
                    uploadedNames.add(uploadName)
                    uploadedBooks++
                } finally {
                    if (tempCreated) uploadFile.delete()
                }

                val coverB64 = encodeCoverToBase64(book.coverImagePath ?: book.defaultCoverImagePath)
                progressArr.put(
                    JSONObject()
                        .put("sha256", book.sha256)
                        .put("title", book.title)
                        .put("author", book.author)
                        .put("format", book.format.ext)
                        .put("fileName", uploadName)
                        .put("coverBase64", coverB64)
                        .put("currentChapter", book.currentChapter)
                        .put("currentPageInChapter", book.currentPageInChapter)
                        .put("scrollCharOffset", book.scrollCharOffset)
                        .put("progress", book.progress.toDouble())
                        .put("totalReadMinutes", book.totalReadMinutes)
                        .put("lastReadAt", book.lastReadAt)
                )
            }

            val marksArr = JSONArray()
            state.marks.forEach { m ->
                val bookTitle = state.books.firstOrNull { it.id == m.bookId }?.title.orEmpty()
                marksArr.put(
                    JSONObject()
                        .put("bookTitle", bookTitle)
                        .put("chapterIndex", m.chapterIndex)
                        .put("chapterTitle", m.chapterTitle)
                        .put("pageIndex", m.pageIndex)
                        .put("quoteText", m.quoteText)
                        .put("isExcerpt", m.isExcerpt)
                        .put("isAiNote", m.isAiNote)
                        .put("noteTitle", m.noteTitle)
                        .put("createdAt", m.createdAt)
                )
            }

            val backupJson = JSONObject()
                .put("version", 2)
                .put("app", "书荟")
                .put("exportedAt", System.currentTimeMillis())
                .put("books", progressArr)
                .put("bookmarks", marksArr)
                .toString(2)

            val progressFile = File(tempDir, "书荟阅读进度.shuhui.json")
            progressFile.writeText(backupJson, Charsets.UTF_8)
            try {
                currentCk = service.uploadFileToQuark(backupFid, progressFile, "书荟阅读进度.shuhui.json", currentCk)
                uploadedNames.add("书荟阅读进度.shuhui.json")
            } finally {
                progressFile.delete()
            }

            // 上传全部成功后，自动清理旧的重复存档（进度档案与同名旧副本）
            runCatching {
                val (_, ckClean) = service.cleanupSupersededBackupFiles(backupFid, previousEntries, uploadedNames, currentCk)
                currentCk = ckClean
            }

            val latest = storage.loadAppState()
            storage.saveAppState(
                latest.copy(
                    quarkCookie = currentCk,
                    prefs = latest.prefs.copy(lastAutoBackupDate = todayKey())
                )
            )
            uploadedBooks
        } finally {
            tempDir.deleteRecursively()
        }
    }
}

class QuarkAutoBackupReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != QuarkAutoBackupScheduler.ACTION_AUTO_BACKUP) return
        val appCtx = context.applicationContext
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val storage = ShuHuiStorage(appCtx)
                val prefs = storage.loadAppState().prefs
                if (action == Intent.ACTION_BOOT_COMPLETED) {
                    if (prefs.autoBackupEnabled) {
                        QuarkAutoBackupScheduler.scheduleNext(appCtx, prefs.autoBackupHour, prefs.autoBackupMinute)
                    }
                    return@launch
                }
                if (!prefs.autoBackupEnabled) return@launch
                // 提前预约次日同一时间
                QuarkAutoBackupScheduler.scheduleNext(appCtx, prefs.autoBackupHour, prefs.autoBackupMinute)
                QuarkAutoBackupScheduler.performHeadlessBackup(appCtx)
            } finally {
                pending.finish()
            }
        }
    }
}
