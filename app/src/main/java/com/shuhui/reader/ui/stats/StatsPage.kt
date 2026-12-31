package com.shuhui.reader.ui.stats

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Style
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedRectangle
import com.shuhui.reader.core.glass.*
import com.shuhui.reader.core.model.BookItem
import com.shuhui.reader.core.model.BookmarkEntry
import com.shuhui.reader.core.model.DailyStudyStat
import com.shuhui.reader.core.model.ToastLevel
import com.shuhui.reader.ui.components.BookItemCover
import com.shuhui.reader.ui.reader.HighlightExportHelper
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 统计主页（四大清晰分区）：
 * 1. 阅读概览主卡：今日目标环 + 小荟陪读一句话 + 细分隔线内嵌 累计时长 / 阅读天数 / 连续打卡
 * 2. 阅读趋势单卡：胶囊切换「近 7 天」柱状图与「近 12 周」热力图
 * 3. 阅读沉淀：紧凑玻璃条「跨书问问」（弹窗复用）+ 今日回顾旧划线（有划线时显示）
 * 4. 读过的书列表
 */
@Composable
fun StatsPage(
    books: List<BookItem>,
    bookmarks: List<BookmarkEntry> = emptyList(),
    daysMap: Map<String, DailyStudyStat>,
    dailyGoalMinutes: Int,
    onUpdateDailyGoal: (Int) -> Unit,
    onOpenBook: (BookItem) -> Unit,
    onJumpToHighlight: (BookItem, BookmarkEntry) -> Unit = { b, _ -> onOpenBook(b) },
    onShowToast: (String, ToastLevel) -> Unit = { _, _ -> },
    onOpenGeneralSettings: () -> Unit,
    crossBookQuery: String = "",
    crossBookLoading: Boolean = false,
    crossBookAnswer: String = "",
    crossBookMatchedTitles: List<String> = emptyList(),
    crossBookError: String? = null,
    onAskCrossBook: (String) -> Unit = {},
    onClearCrossBook: () -> Unit = {},
    onOpenCrossBookSheet: () -> Unit = {},
    onRequestFlashcard: (bookTitle: String, quoteText: String) -> Unit = { _, _ -> },
    initialTrendTab: Int = 0
) {
    val isDark = LocalIsDarkGlass.current
    val appTheme = LocalAppTheme.current
    val ctx = LocalContext.current
    var showGoalAdjuster by remember { mutableStateOf(false) }
    var trendTab by remember(initialTrendTab) { mutableIntStateOf(initialTrendTab.coerceIn(0, 1)) }
    var reviewBatchOffset by remember { mutableIntStateOf(0) }

    val dividerColor = if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.06f)
    val subTextColor = if (isDark) Color(0xFF93A5C2) else Color(0xFF637086)
    val titleColor = if (isDark) Color(0xFFF0F4FC) else Color(0xFF1A2232)

    val fmt = remember { SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()) }
    val shortFmt = remember { SimpleDateFormat("MM/dd", Locale.getDefault()) }

    val todayKey = remember { fmt.format(Calendar.getInstance().time) }
    val todayMinutes = daysMap[todayKey]?.minutes ?: 0
    val goalPercent = ((todayMinutes.toFloat() / dailyGoalMinutes.coerceAtLeast(1)) * 100f).roundToInt()

    // 最近 7 日数据
    val last7Days = remember(daysMap) {
        (6 downTo 0).map { offset ->
            val cal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -offset) }
            val k = fmt.format(cal.time)
            val label = if (offset == 0) "今日" else shortFmt.format(cal.time)
            label to (daysMap[k]?.minutes ?: 0)
        }
    }

    // 累计指标与连续打卡计算
    val totalMinutesAll = remember(daysMap, books) {
        maxOf(daysMap.values.sumOf { it.minutes }, books.sumOf { it.totalReadMinutes })
    }
    val activeReadingDays = remember(daysMap) {
        daysMap.values.count { it.minutes > 0 }
    }
    val streakDays = remember(daysMap, todayKey) {
        var streak = 0
        val cal = Calendar.getInstance()
        if ((daysMap[fmt.format(cal.time)]?.minutes ?: 0) == 0) {
            cal.add(Calendar.DAY_OF_YEAR, -1)
        }
        while (true) {
            val k = fmt.format(cal.time)
            if ((daysMap[k]?.minutes ?: 0) > 0) {
                streak++
                cal.add(Calendar.DAY_OF_YEAR, -1)
            } else break
        }
        streak
    }

    // 最近 84 天（12周×7天）阅读热力图
    val heatmapCells = remember(daysMap) {
        (83 downTo 0).map { offset ->
            val cal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -offset) }
            val k = fmt.format(cal.time)
            daysMap[k]?.minutes ?: 0
        }
    }

    val readBooks = remember(books) {
        books.filter { it.progress > 0f || it.totalReadMinutes > 0 }
            .sortedByDescending { it.lastReadAt }
    }
    val bookById = remember(books) { books.associateBy { it.id } }
    val reviewCandidates = remember(bookmarks, bookById) {
        bookmarks.filter { !it.isAiNote && it.quoteText.isNotBlank() && bookById.containsKey(it.bookId) }
            .sortedByDescending { it.isExcerpt }
    }
    val daySeed = remember(todayKey) { todayKey.hashCode().let { if (it < 0) -it else it } }
    val reviewItems = remember(reviewCandidates, daySeed, reviewBatchOffset) {
        if (reviewCandidates.isEmpty()) emptyList()
        else {
            val count = minOf(2, reviewCandidates.size)
            val start = (daySeed + reviewBatchOffset * 2) % reviewCandidates.size
            List(count) { idx -> reviewCandidates[(start + idx) % reviewCandidates.size] }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        LiquidGlassTopHeader(
            title = "阅读统计",
            subtitle = "日拱一卒 · 记录每一刻专注时光",
            isDark = isDark
        ) {
            GlassIslandIconButton(
                icon = Icons.Outlined.Tune,
                contentDescription = "偏好设置",
                onClick = onOpenGeneralSettings
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 20.dp,
                end = 20.dp,
                top = 8.dp,
                bottom = 110.dp
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. 阅读概览主卡（合并今日目标 + 累计时长 / 阅读天数 / 连续打卡）
            item(key = "overview_hero") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlassSurface(
                            isDark = isDark,
                            shape = RoundedRectangle(24.dp),
                            blurDp = 18.dp,
                            fastCardMode = true
                        )
                        .clickable { showGoalAdjuster = !showGoalAdjuster }
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "今日阅读",
                                fontSize = 12.5.sp,
                                color = subTextColor
                            )
                            Row(verticalAlignment = Alignment.Bottom) {
                                Text(
                                    text = "$todayMinutes",
                                    fontSize = 36.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isDark) Color(0xFFF3F7FF) else Color(0xFF172030)
                                )
                                Text(
                                    text = " / $dailyGoalMinutes 分钟",
                                    fontSize = 13.5.sp,
                                    color = Color.Gray,
                                    modifier = Modifier.padding(bottom = 6.dp)
                                )
                            }
                            Text(
                                text = if (showGoalAdjuster) "拖动下方滑块调整目标" else "每日目标 $dailyGoalMinutes 分钟 ›",
                                fontSize = 11.5.sp,
                                color = appTheme.accent.copy(alpha = 0.85f)
                            )
                        }

                        GoalRingGauge(
                            fraction = (todayMinutes.toFloat() / dailyGoalMinutes.coerceAtLeast(1)).coerceIn(0f, 1f),
                            percentLabel = "$goalPercent%",
                            isDark = isDark
                        )
                    }

                    // 全页唯一的小荟陪读状态条（未读 / 阅读中 / 达标）
                    val remainMins = (dailyGoalMinutes - todayMinutes).coerceAtLeast(0)
                    val companionMsg = when {
                        goalPercent >= 100 -> "今日目标达成，小荟为你鼓掌！"
                        todayMinutes > 0 -> "再读 $remainMins 分钟达成目标，小荟陪你"
                        else -> "今天还没翻书哦，小荟陪你读一会儿？"
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedRectangle(14.dp))
                            .background(appTheme.accent.copy(alpha = if (isDark) 0.14f else 0.08f))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        com.shuhui.reader.ui.discover.ShuhuiMiniMascot(
                            sizeDp = 28.dp,
                            pose = when {
                                goalPercent >= 100 -> com.shuhui.reader.ui.discover.ShuhuiMascotPose.HAPPY
                                todayMinutes > 0 -> com.shuhui.reader.ui.discover.ShuhuiMascotPose.READ
                                else -> com.shuhui.reader.ui.discover.ShuhuiMascotPose.IDLE
                            }
                        )
                        Text(
                            text = companionMsg,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (isDark) Color(0xFFD6E0F2) else Color(0xFF283448)
                        )
                    }

                    if (showGoalAdjuster) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "设定每日目标：$dailyGoalMinutes 分钟",
                                fontSize = 12.sp,
                                color = appTheme.accent,
                                fontWeight = FontWeight.Medium
                            )
                            Slider(
                                value = dailyGoalMinutes.toFloat(),
                                onValueChange = { onUpdateDailyGoal((it / 5f).roundToInt() * 5) },
                                valueRange = 10f..180f
                            )
                        }
                    }

                    // 细分隔线 + 内嵌三栏核心指标
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(0.6.dp)
                            .background(dividerColor)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        InlineMetricCell(
                            label = "累计时长",
                            value = if (totalMinutesAll >= 60) "${"%.1f".format(totalMinutesAll / 60f)}h" else "${totalMinutesAll}m",
                            titleColor = titleColor,
                            subColor = subTextColor,
                            modifier = Modifier.weight(1f)
                        )
                        Box(modifier = Modifier.width(0.6.dp).height(28.dp).background(dividerColor))
                        InlineMetricCell(
                            label = "阅读天数",
                            value = "${activeReadingDays}天",
                            titleColor = titleColor,
                            subColor = subTextColor,
                            modifier = Modifier.weight(1f)
                        )
                        Box(modifier = Modifier.width(0.6.dp).height(28.dp).background(dividerColor))
                        InlineMetricCell(
                            label = "连续打卡",
                            value = "${streakDays}天",
                            titleColor = titleColor,
                            subColor = subTextColor,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // 2. 阅读趋势单卡（近 7 天柱状图 | 近 12 周热力图 胶囊切换）
            item(key = "reading_trend") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlassSurface(
                            isDark = isDark,
                            shape = RoundedRectangle(22.dp),
                            blurDp = 16.dp,
                            fastCardMode = true
                        )
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "阅读趋势",
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = titleColor
                        )
                        Row(
                            modifier = Modifier
                                .clip(Capsule())
                                .background(if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f))
                                .padding(3.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            listOf("近 7 天", "近 12 周").forEachIndexed { idx, label ->
                                val selected = trendTab == idx
                                Box(
                                    modifier = Modifier
                                        .clip(Capsule())
                                        .background(if (selected) appTheme.accent else Color.Transparent)
                                        .clickable { trendTab = idx }
                                        .padding(horizontal = 11.dp, vertical = 5.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = label,
                                        fontSize = 11.5.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (selected) Color.White else subTextColor
                                    )
                                }
                            }
                        }
                    }

                    AnimatedContent(
                        targetState = trendTab,
                        transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
                        label = "statsTrendTab"
                    ) { tab ->
                        if (tab == 0) {
                            val hasAny7Day = last7Days.any { it.second > 0 }
                            if (!hasAny7Day) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(82.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "近 7 天还没有阅读记录，翻开一本书就开始累积",
                                        fontSize = 12.5.sp,
                                        color = subTextColor
                                    )
                                }
                            } else {
                            val maxMins = (last7Days.maxOfOrNull { it.second } ?: 0)
                                .coerceAtLeast(dailyGoalMinutes)
                                .coerceAtLeast(15)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Bottom
                            ) {
                                last7Days.forEach { (dayLabel, mins) ->
                                    val frac by animateFloatAsState(
                                        targetValue = (mins.toFloat() / maxMins).coerceIn(0.06f, 1f),
                                        animationSpec = tween(380),
                                        label = "barFrac"
                                    )
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(108.dp),
                                            contentAlignment = Alignment.BottomCenter
                                        ) {
                                            Column(
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                if (mins > 0) {
                                                    Text(
                                                        text = "${mins}m",
                                                        fontSize = 10.sp,
                                                        color = Color.Gray,
                                                        maxLines = 1
                                                    )
                                                }
                                                Box(
                                                    modifier = Modifier
                                                        .width(18.dp)
                                                        .height(86.dp * frac)
                                                        .clip(Capsule())
                                                        .background(
                                                            if (mins > 0) {
                                                                if (dayLabel == "今日") appTheme.accent
                                                                else appTheme.accent.copy(alpha = 0.78f)
                                                            } else {
                                                                if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.06f)
                                                            }
                                                        )
                                                )
                                            }
                                        }
                                        Text(
                                            text = dayLabel,
                                            fontSize = 10.5.sp,
                                            maxLines = 1,
                                            softWrap = false,
                                            fontWeight = if (dayLabel == "今日") FontWeight.SemiBold else FontWeight.Normal,
                                            color = if (dayLabel == "今日") appTheme.accent else Color.Gray
                                        )
                                    }
                                }
                            }
                            }
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Canvas(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(122.dp)
                                ) {
                                    val cols = 12
                                    val rows = 7
                                    val gap = 4.dp.toPx()
                                    val cellW = ((size.width - gap * (cols - 1)) / cols).coerceAtLeast(6f)
                                    val cellH = ((size.height - gap * (rows - 1)) / rows).coerceAtLeast(6f)

                                    for (c in 0 until cols) {
                                        for (r in 0 until rows) {
                                            val idx = c * rows + r
                                            val mins = heatmapCells.getOrElse(idx) { 0 }
                                            val cellColor = when {
                                                mins <= 0 -> if (isDark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.05f)
                                                mins < 15 -> appTheme.heatmapLevels[0].copy(alpha = if (isDark) 0.55f else 0.72f)
                                                mins < 30 -> appTheme.heatmapLevels[1]
                                                mins < 60 -> appTheme.heatmapLevels[2]
                                                else -> appTheme.heatmapLevels[3]
                                            }
                                            drawRoundRect(
                                                color = cellColor,
                                                topLeft = Offset(c * (cellW + gap), r * (cellH + gap)),
                                                size = Size(cellW, cellH),
                                                cornerRadius = CornerRadius(3.5.dp.toPx())
                                            )
                                        }
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("过去 84 天打卡密度", fontSize = 11.sp, color = Color.Gray)
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text("少", fontSize = 10.sp, color = Color.Gray)
                                        listOf(
                                            if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.06f),
                                            appTheme.heatmapLevels[0],
                                            appTheme.heatmapLevels[1],
                                            appTheme.heatmapLevels[2],
                                            appTheme.heatmapLevels[3]
                                        ).forEach { color ->
                                            Box(
                                                modifier = Modifier
                                                    .size(9.dp)
                                                    .clip(RoundedRectangle(2.dp))
                                                    .background(color)
                                            )
                                        }
                                        Text("多", fontSize = 10.sp, color = Color.Gray)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 3. 阅读沉淀：紧凑玻璃风「跨书问问」快捷入口（与书架共用弹窗）
            item(key = "cross_book_entry") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlassSurface(
                            isDark = isDark,
                            shape = RoundedRectangle(20.dp),
                            blurDp = 16.dp,
                            fastCardMode = true
                        )
                        .border(
                            0.75.dp,
                            appTheme.accent.copy(alpha = if (isDark) 0.22f else 0.14f),
                            RoundedRectangle(20.dp)
                        )
                        .clickable { onOpenCrossBookSheet() }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(Capsule())
                                .background(appTheme.accent.copy(alpha = if (isDark) 0.20f else 0.11f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = appTheme.accent,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(
                                text = "跨书问问",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = titleColor
                            )
                            Text(
                                text = if (crossBookQuery.isNotBlank()) "上次问过：$crossBookQuery" else "翻找书架正文与笔记，把灵感串起来",
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = subTextColor
                            )
                        }
                    }
                    Icon(
                        imageVector = Icons.Outlined.ChevronRight,
                        contentDescription = null,
                        tint = subTextColor,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // 3.5 今日回顾 · 旧划线（仅在有划线/摘录时出现）
            if (reviewItems.isNotEmpty()) {
                item(key = "daily_highlight_review") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .liquidGlassSurface(
                                isDark = isDark,
                                shape = RoundedRectangle(22.dp),
                                blurDp = 16.dp,
                                fastCardMode = true
                            )
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "今日回顾 · 旧划线",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = titleColor
                            )
                            if (reviewCandidates.size > 2) {
                                Row(
                                    modifier = Modifier
                                        .clip(Capsule())
                                        .clickable { reviewBatchOffset += 1 }
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Icon(Icons.Outlined.Refresh, null, tint = appTheme.accent, modifier = Modifier.size(13.dp))
                                    Text("换一批", fontSize = 11.5.sp, color = appTheme.accent, fontWeight = FontWeight.Medium)
                                }
                            }
                        }

                        reviewItems.forEach { bm ->
                            val bk = bookById[bm.bookId] ?: return@forEach
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedRectangle(14.dp))
                                    .background(if (isDark) Color.White.copy(alpha = 0.055f) else Color.Black.copy(alpha = 0.032f))
                                    .clickable { onJumpToHighlight(bk, bm) }
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "「${bm.quoteText.trim()}」",
                                    fontSize = 13.sp,
                                    lineHeight = 19.sp,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                    color = if (isDark) Color(0xFFE3ECFA) else Color(0xFF1F2A3C)
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "《${bk.title}》 · ${bm.chapterTitle.ifBlank { "第 ${bm.chapterIndex + 1} 章" }}",
                                        fontSize = 11.sp,
                                        color = subTextColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f).padding(end = 6.dp)
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Row(
                                            modifier = Modifier
                                                .clip(Capsule())
                                                .background(appTheme.accent.copy(alpha = if (isDark) 0.20f else 0.11f))
                                                .clickable { onRequestFlashcard(bk.title, bm.quoteText) }
                                                .padding(horizontal = 9.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                                        ) {
                                            Icon(Icons.Outlined.Style, null, tint = appTheme.accent, modifier = Modifier.size(12.dp))
                                            Text("闪卡", fontSize = 11.sp, color = appTheme.accent, fontWeight = FontWeight.Medium)
                                        }
                                        Row(
                                            modifier = Modifier
                                                .clip(Capsule())
                                                .background(appTheme.accent.copy(alpha = if (isDark) 0.20f else 0.11f))
                                                .clickable {
                                                    val saved = HighlightExportHelper.saveAndShareQuoteCard(
                                                        context = ctx,
                                                        bookTitle = bk.title,
                                                        author = bk.author,
                                                        chapterTitle = bm.chapterTitle,
                                                        quoteText = bm.quoteText
                                                    )
                                                    if (saved != null) {
                                                        onShowToast("书摘卡片已保存到相册 Pictures/ShuHui", ToastLevel.SUCCESS)
                                                    } else {
                                                        onShowToast("生成书摘卡片失败", ToastLevel.WARN)
                                                    }
                                                }
                                                .padding(horizontal = 9.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                                        ) {
                                            Icon(Icons.Outlined.Image, null, tint = appTheme.accent, modifier = Modifier.size(12.dp))
                                            Text("书摘图", fontSize = 11.sp, color = appTheme.accent, fontWeight = FontWeight.Medium)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 4. 读过的书列表
            item(key = "read_books_header") {
                Text(
                    text = "读过的书 (${readBooks.size})",
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = titleColor,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }

            if (readBooks.isEmpty()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp, bottom = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        com.shuhui.reader.ui.discover.ShuhuiMiniMascot(
                            sizeDp = 46.dp,
                            pose = com.shuhui.reader.ui.discover.ShuhuiMascotPose.READ
                        )
                        Text(
                            text = "还没有阅读记录，去书架挑本书吧",
                            fontSize = 12.5.sp,
                            color = Color.Gray
                        )
                    }
                }
            } else {
                items(readBooks, key = { it.id }) { book ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .liquidGlassSurface(
                                isDark = isDark,
                                shape = RoundedRectangle(18.dp),
                                blurDp = 14.dp,
                                fastCardMode = true
                            )
                            .clickable { onOpenBook(book) }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        BookItemCover(
                            book = book,
                            cornerRadius = 8.dp,
                            modifier = Modifier.width(44.dp)
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(
                                text = book.title,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = if (isDark) Color(0xFFF1F5FC) else Color(0xFF182030)
                            )
                            Text(
                                text = "${book.author} · 进度 ${(book.progress * 100).roundToInt()}%",
                                fontSize = 11.5.sp,
                                color = Color.Gray
                            )
                        }
                        Text(
                            text = "${book.totalReadMinutes} 分钟",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = appTheme.accent
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InlineMetricCell(
    label: String,
    value: String,
    titleColor: Color,
    subColor: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = value,
            fontSize = 19.sp,
            fontWeight = FontWeight.Bold,
            color = titleColor
        )
        Text(
            text = label,
            fontSize = 11.sp,
            color = subColor
        )
    }
}

@Composable
private fun GoalRingGauge(
    fraction: Float,
    percentLabel: String,
    isDark: Boolean
) {
    val anim by animateFloatAsState(targetValue = fraction, tween(500), label = "goalGauge")
    val accent = LocalAppTheme.current.accent
    Box(
        modifier = Modifier
            .requiredSize(68.dp)
            .aspectRatio(1f),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val sw = 6.dp.toPx()
            drawArc(
                color = accent.copy(alpha = 0.16f),
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                style = Stroke(width = sw, cap = StrokeCap.Round)
            )
            drawArc(
                color = accent,
                startAngle = -90f,
                sweepAngle = 360f * anim,
                useCenter = false,
                style = Stroke(width = sw, cap = StrokeCap.Round)
            )
        }
        Text(
            text = percentLabel,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            color = if (isDark) Color(0xFFF2F6FC) else Color(0xFF1A2232)
        )
    }
}
