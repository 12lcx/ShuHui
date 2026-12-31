package com.shuhui.reader.core.tts

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import com.shuhui.reader.MainActivity
import com.shuhui.reader.R
import org.json.JSONObject
import java.io.File

/**
 * 听书实时动态 / 流体云 / 超级岛通知适配器（升级版）：
 * 1. 真我 Realme UI / OPPO ColorOS（Android 16/17 原生 Live Updates 规范）：
 *    - `android.requestPromotedOngoing = true` + 精简 `android.shortCriticalText`（如 `1.25x` / `1.25x·14:32` / `已暂停`）
 *    - 展示真实书名、章节名、段落进度条、真实书籍封面大图、睡眠定时倒计时
 *    - 5 枚快捷操作：上一句 / 暂停·继续 / 下一句 / 倍速切换 / 关闭
 * 2. 小米 HyperOS 焦点通知 / 超级岛（`param_v2` 公开协议）：
 *    - 同步真实书籍封面、左侧书名/章节状态、右侧段落进度（如 `3/18`）与进度条
 * 3. 其他安卓设备自动降级为带完整播控与进度条的常驻听书通知。
 */
object TtsLiveCloudNotifier {
    private const val CHANNEL_ID = "shuhui_tts_live_cloud"
    private const val NOTIFICATION_ID = 3301

    const val ACTION_PREV = "com.shuhui.reader.tts.ACTION_PREV"
    const val ACTION_TOGGLE = "com.shuhui.reader.tts.ACTION_TOGGLE"
    const val ACTION_NEXT = "com.shuhui.reader.tts.ACTION_NEXT"
    const val ACTION_CYCLE_SPEED = "com.shuhui.reader.tts.ACTION_CYCLE_SPEED"
    const val ACTION_CYCLE_SLEEP = "com.shuhui.reader.tts.ACTION_CYCLE_SLEEP"
    const val ACTION_STOP = "com.shuhui.reader.tts.ACTION_STOP"

    @Volatile
    var activeController: TtsController? = null

    private var sequenceCounter = 1
    private var cachedCoverPath: String? = null
    private var cachedCoverBitmap: Bitmap? = null

    private fun ensureChannel(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "书荟听书实时动态（流体云 / 超级岛）",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "听书播放时在状态栏胶囊（真我流体云 / 小米超级岛）与通知栏显示真实书名、封面、进度与播控"
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            nm.createNotificationChannel(ch)
        }
    }

    private fun loadCoverThumbnail(coverPath: String?): Bitmap? {
        if (coverPath.isNullOrBlank()) return null
        if (coverPath == cachedCoverPath && cachedCoverBitmap != null && cachedCoverBitmap?.isRecycled == false) {
            return cachedCoverBitmap
        }
        return runCatching {
            val f = File(coverPath)
            if (!f.exists() || f.length() <= 0L) return@runCatching null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.absolutePath, bounds)
            val maxEdge = maxOf(bounds.outWidth, bounds.outHeight)
            var sample = 1
            while (maxEdge / sample > 384) sample *= 2
            val bmp = BitmapFactory.decodeFile(
                f.absolutePath,
                BitmapFactory.Options().apply { inSampleSize = sample }
            ) ?: return@runCatching null
            cachedCoverPath = coverPath
            cachedCoverBitmap = bmp
            bmp
        }.getOrNull()
    }

    fun update(
        context: Context,
        state: TtsUiState,
        bookTitle: String = "书荟听书",
        chapterTitle: String = "",
        totalParagraphs: Int = 0,
        coverImagePath: String? = null
    ) {
        val appCtx = context.applicationContext
        val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (state.currentParagraphIndex < 0 && !state.isPlaying) {
            cancel(appCtx)
            return
        }
        ensureChannel(appCtx)

        val safeBook = bookTitle.trim().ifBlank { "书荟听书" }
        val statusLabel = if (state.isPlaying) "听书中" else "已暂停"
        val sleepText = if (state.sleepRemainingSeconds > 0) {
            "${state.sleepRemainingSeconds / 60}:${"%02d".format(state.sleepRemainingSeconds % 60)}"
        } else ""
        val speedText = if (state.speechRate % 1f == 0f) "${state.speechRate.toInt()}.0x" else "${state.speechRate}x"

        // 状态栏胶囊文案保持极简，防止流体云截断
        val capsuleText = when {
            !state.isPlaying -> "已暂停"
            sleepText.isNotEmpty() -> "$speedText · $sleepText"
            else -> "听书 $speedText"
        }

        val curPara = (state.currentParagraphIndex + 1).coerceAtLeast(1)
        val safeTotal = totalParagraphs.coerceAtLeast(curPara)
        val progressPercent = ((curPara.toFloat() / safeTotal.toFloat()) * 100f).toInt().coerceIn(0, 100)
        val progressLabel = if (totalParagraphs > 0) "$curPara/$totalParagraphs" else ""
        val subLine = buildString {
            if (chapterTitle.isNotBlank()) append(chapterTitle.take(18))
            if (progressLabel.isNotEmpty()) {
                if (isNotEmpty()) append(" · ")
                append(progressLabel)
            }
            if (sleepText.isNotEmpty()) {
                if (isNotEmpty()) append(" · ")
                append("${sleepText}后停")
            }
        }.ifBlank { capsuleText }

        val preview = state.currentParagraphPreview.ifBlank { "正在朗读正文…" }
        val coverBmp = loadCoverThumbnail(coverImagePath)

        val contentIntent = PendingIntent.getActivity(
            appCtx,
            0,
            Intent(appCtx, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val prevPi = actionPendingIntent(appCtx, ACTION_PREV, 101)
        val togglePi = actionPendingIntent(appCtx, ACTION_TOGGLE, 102)
        val nextPi = actionPendingIntent(appCtx, ACTION_NEXT, 103)
        val speedPi = actionPendingIntent(appCtx, ACTION_CYCLE_SPEED, 105)
        val sleepPi = actionPendingIntent(appCtx, ACTION_CYCLE_SLEEP, 106)

        val extras = Bundle().apply {
            // 1. Android 16 / 17 原生 Live Updates（真我 Realme UI / OPPO ColorOS 流体云直通）
            putBoolean("android.requestPromotedOngoing", true)
            putCharSequence("android.shortCriticalText", capsuleText)

            // 2. 小米 HyperOS 焦点通知 / 超级岛 param_v2 公开结构
            val focusJson = buildXiaomiFocusParamJson(
                bookTitle = safeBook,
                statusLabel = statusLabel,
                subLine = subLine,
                preview = preview,
                capsuleText = capsuleText,
                progressLabel = progressLabel,
                progressPercent = progressPercent,
                seq = sequenceCounter++
            )
            putString("miui.focus.param", focusJson)
            val pics = Bundle().apply {
                val icon = if (coverBmp != null) {
                    Icon.createWithBitmap(coverBmp)
                } else {
                    Icon.createWithResource(appCtx, R.mipmap.ic_launcher_round)
                }
                putParcelable("miui.focus.pic_ticker", icon)
                putParcelable("miui.focus.pic_small", icon)
                putParcelable("miui.focus.pic_aod", icon)
            }
            putBundle("miui.focus.pics", pics)
        }

        val builder = NotificationCompat.Builder(appCtx, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_shuhui_adaptive_mono)
            .setContentTitle(if (state.isPlaying) safeBook else "$safeBook · 已暂停")
            .setContentText(preview)
            .setSubText(subLine)
            .setColor(0xFF2454B5.toInt())
            .setShowWhen(false)
            .setStyle(NotificationCompat.BigTextStyle().bigText(preview).setSummaryText(subLine))
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(android.R.drawable.ic_media_previous, "", prevPi)
            .addAction(
                if (state.isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                "",
                togglePi
            )
            .addAction(android.R.drawable.ic_media_next, "", nextPi)
            .addAction(android.R.drawable.ic_media_ff, speedText, speedPi)
            .addAction(
                android.R.drawable.ic_lock_idle_alarm,
                if (state.sleepPresetMinutes > 0) "${state.sleepPresetMinutes}m" else "",
                sleepPi
            )
            .addExtras(extras)

        if (totalParagraphs > 0) {
            builder.setProgress(safeTotal, curPara.coerceAtMost(safeTotal), false)
        }
        if (coverBmp != null) {
            builder.setLargeIcon(coverBmp)
        }

        val notification = builder.build()
        runCatching {
            if (Build.VERSION.SDK_INT >= 36) {
                notification.extras.putBoolean("android.requestPromotedOngoing", true)
            }
            nm.notify(NOTIFICATION_ID, notification)
        }
    }

    fun cancel(context: Context) {
        val nm = context.applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        runCatching { nm.cancel(NOTIFICATION_ID) }
    }

    private fun actionPendingIntent(context: Context, action: String, reqCode: Int): PendingIntent {
        val intent = Intent(context, TtsLiveCloudReceiver::class.java).apply {
            this.action = action
        }
        return PendingIntent.getBroadcast(
            context,
            reqCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildXiaomiFocusParamJson(
        bookTitle: String,
        statusLabel: String,
        subLine: String,
        preview: String,
        capsuleText: String,
        progressLabel: String,
        progressPercent: Int,
        seq: Int
    ): String {
        val headerTitle = if (statusLabel == "听书中") bookTitle else "$bookTitle · $statusLabel"
        val bigIsland = JSONObject()
            .put("islandProperty", 1)
            .put(
                "imageTextInfoLeft",
                JSONObject()
                    .put("type", 1)
                    .put("picInfo", JSONObject().put("type", 1).put("pic", "miui.focus.pic_small"))
                    .put(
                        "textInfo",
                        JSONObject()
                            .put("title", bookTitle.take(10))
                            .put("content", if (statusLabel == "听书中") subLine.take(14) else statusLabel)
                    )
            )
        if (progressLabel.isNotEmpty()) {
            bigIsland.put(
                "textInfo",
                JSONObject()
                    .put("title", progressLabel)
                    .put("content", capsuleText)
            )
        }

        val paramV2 = JSONObject()
            .put("protocol", 1)
            .put("business", "audio_book")
            .put("enableFloat", false)
            .put("updatable", true)
            .put("timeout", 240)
            .put("cancel", false)
            .put("orderId", "shuhui_tts_live")
            .put("sequence", seq)
            .put("ticker", capsuleText)
            .put("tickerPic", "miui.focus.pic_ticker")
            .put("aodTitle", headerTitle)
            .put("aodPic", "miui.focus.pic_aod")
            .put(
                "param_island",
                JSONObject()
                    .put("islandProperty", 1)
                    .put(
                        "smallIslandArea",
                        JSONObject().put(
                            "picInfo",
                            JSONObject().put("type", 1).put("pic", "miui.focus.pic_small")
                        )
                    )
                    .put("bigIslandArea", bigIsland)
            )
            .put(
                "baseInfo",
                JSONObject()
                    .put("title", headerTitle)
                    .put("content", "${subLine}\n${preview.take(54)}".trim())
                    .put("type", 2)
            )
            .put(
                "progressInfo",
                JSONObject()
                    .put("progress", progressPercent)
                    .put("colorProgress", "#2454B5")
            )
        return JSONObject().put("param_v2", paramV2).toString()
    }
}

class TtsLiveCloudReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val ctrl = TtsLiveCloudNotifier.activeController ?: return
        when (intent?.action) {
            TtsLiveCloudNotifier.ACTION_PREV -> ctrl.previousParagraph()
            TtsLiveCloudNotifier.ACTION_TOGGLE -> ctrl.togglePlayPause()
            TtsLiveCloudNotifier.ACTION_NEXT -> ctrl.nextParagraph()
            TtsLiveCloudNotifier.ACTION_CYCLE_SPEED -> ctrl.cycleSpeed()
            TtsLiveCloudNotifier.ACTION_CYCLE_SLEEP -> ctrl.cycleSleepTimer()
            TtsLiveCloudNotifier.ACTION_STOP -> ctrl.stop()
        }
    }
}
