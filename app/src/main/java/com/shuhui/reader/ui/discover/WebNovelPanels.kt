package com.shuhui.reader.ui.discover

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedRectangle
import com.shuhui.reader.core.glass.LiquidGlassBottomSheet
import com.shuhui.reader.core.glass.LocalAppTheme
import com.shuhui.reader.core.glass.LocalIsDarkGlass
import com.shuhui.reader.core.glass.shuHuiSwitchColors
import com.shuhui.reader.core.glass.liquidGlassSurface
import com.shuhui.reader.core.webnovel.WebNovelSearchResult
import com.shuhui.reader.core.webnovel.WebNovelSource

/**
 * 找书页中间栏「网文」主面板：
 * - 无书源时展示清爽空态（导入书源 / 粘贴订阅链接）
 * - 有书源时顶部一行紧凑书源切换条（右侧固定「+ 书源」），下方为干净横排书卡列表
 */
@Composable
fun DiscoverWebNovelPanel(
    sources: List<WebNovelSource>,
    activeSourceId: String?, // null = 全部已启用源
    results: List<WebNovelSearchResult>,
    exploreCategories: List<com.shuhui.reader.core.webnovel.WebNovelExploreCategory> = emptyList(),
    activeExploreTitle: String? = null,
    onSelectExploreCategory: (com.shuhui.reader.core.webnovel.WebNovelExploreCategory) -> Unit = {},
    isSearching: Boolean = false,
    onSelectSource: (String?) -> Unit = {},
    onOpenSourceManager: () -> Unit = {},
    onImportLocalJson: () -> Unit = {},
    onImportByUrl: () -> Unit = {},
    onClickResult: (WebNovelSearchResult) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val isDark = LocalIsDarkGlass.current
    val appTheme = LocalAppTheme.current
    val subColor = if (isDark) Color(0xFF93A3BE) else Color(0xFF6B778D)
    val titleColor = if (isDark) Color(0xFFF0F4FC) else Color(0xFF1A2232)

    Column(modifier = modifier.fillMaxSize()) {
        if (sources.isEmpty()) {
            // 未导入书源空态（延续小荟温润留白风格）
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 28.dp)
                    .padding(bottom = 86.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(modifier = Modifier.weight(0.75f))
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(72.dp)
                            .clip(Capsule())
                            .background(appTheme.accent.copy(alpha = if (isDark) 0.16f else 0.09f))
                            .border(0.75.dp, appTheme.accent.copy(alpha = if (isDark) 0.24f else 0.14f), Capsule()),
                        contentAlignment = Alignment.Center
                    ) {
                        ShuhuiMiniMascot(sizeDp = 48.dp, pose = ShuhuiMascotPose.SEARCH)
                    }
                    Text(
                        text = "还没有导入网文书源",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = titleColor
                    )
                    Text(
                        text = "兼容阅读（Legado）常见 JSON 书源规则，导入后即可直接搜索、在线阅读并缓存章节",
                        fontSize = 12.5.sp,
                        lineHeight = 19.sp,
                        color = subColor,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(Capsule())
                                .background(appTheme.accent)
                                .clickable(onClick = onImportLocalJson)
                                .padding(horizontal = 20.dp, vertical = 10.dp)
                        ) {
                            Text("导入书源", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                        }
                        Box(
                            modifier = Modifier
                                .clip(Capsule())
                                .background(appTheme.accent.copy(alpha = if (isDark) 0.16f else 0.10f))
                                .border(0.8.dp, appTheme.accent.copy(alpha = 0.30f), Capsule())
                                .clickable(onClick = onImportByUrl)
                                .padding(horizontal = 18.dp, vertical = 10.dp)
                        ) {
                            Text("链接订阅", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = appTheme.accent)
                        }
                    }
                }
                Spacer(modifier = Modifier.weight(1.25f))
            }
        } else {
            // 单行紧凑书源过滤条（左侧可横滑+右缘柔和渐变淡出，右侧固定「+ 书源」）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, top = 2.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(end = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        WebNovelSourceChip(
                            label = "全部源 (${sources.count { it.enabled }})",
                            selected = activeSourceId == null,
                            isDark = isDark,
                            accent = appTheme.accent,
                            onClick = { onSelectSource(null) }
                        )
                        sources.filter { it.enabled }.forEach { src ->
                            WebNovelSourceChip(
                                label = src.name,
                                selected = activeSourceId == src.id,
                                isDark = isDark,
                                accent = appTheme.accent,
                                onClick = { onSelectSource(src.id) }
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .width(22.dp)
                            .height(30.dp)
                            .background(
                                androidx.compose.ui.graphics.Brush.horizontalGradient(
                                    colors = listOf(Color.Transparent, appTheme.bgTop)
                                )
                            )
                    )
                }
                Row(
                    modifier = Modifier
                        .clip(Capsule())
                        .background(appTheme.accent.copy(alpha = if (isDark) 0.18f else 0.10f))
                        .border(0.75.dp, appTheme.accent.copy(alpha = 0.28f), Capsule())
                        .clickable(onClick = onOpenSourceManager)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Icon(Icons.Outlined.Add, null, tint = appTheme.accent, modifier = Modifier.size(14.dp))
                    Text("书源", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = appTheme.accent, maxLines = 1)
                }
            }

            // 书源自带 exploreUrl 发现榜分类条（仅在当前源含发现规则时显示）
            if (exploreCategories.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    exploreCategories.forEach { cat ->
                        val sel = activeExploreTitle == cat.title
                        Box(
                            modifier = Modifier
                                .clip(Capsule())
                                .background(
                                    if (sel) appTheme.accent.copy(alpha = if (isDark) 0.24f else 0.14f)
                                    else Color.Transparent
                                )
                                .border(
                                    0.7.dp,
                                    if (sel) appTheme.accent.copy(alpha = 0.42f)
                                    else if (isDark) Color.White.copy(alpha = 0.10f)
                                    else Color.Black.copy(alpha = 0.08f),
                                    Capsule()
                                )
                                .clickable { onSelectExploreCategory(cat) }
                                .padding(horizontal = 11.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = cat.title,
                                fontSize = 11.5.sp,
                                fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (sel) appTheme.accent else subColor,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            if (isSearching) {
                Box(modifier = Modifier.fillMaxSize().padding(bottom = 96.dp), contentAlignment = Alignment.Center) {
                    ShuhuiWalkingLoader(
                        isDark = isDark,
                        progress = 0,
                        statusText = "小荟正在跨源搜索网文",
                        pose = ShuhuiMascotPose.SEARCH
                    )
                }
            } else if (results.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 24.dp).padding(bottom = 86.dp),
                    contentAlignment = Alignment.Center
                ) {
                    val activeSrc = activeSourceId?.let { id -> sources.firstOrNull { it.id == id } }
                    val isWebViewOnly = activeSrc?.requiresWebViewOnly == true
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ShuhuiMiniMascot(sizeDp = 50.dp, pose = if (isWebViewOnly) ShuhuiMascotPose.PUZZLED else ShuhuiMascotPose.READ)
                        Text(
                            text = if (isWebViewOnly) "该书源需完整浏览器登录渲染" else "在上方搜索框输入书名或作者",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = titleColor
                        )
                        Text(
                            text = if (isWebViewOnly) "请切换其他书源，或直接输入书名全源搜索"
                            else "已启用 ${sources.count { it.enabled }} 个书源，点书即可入架追更",
                            fontSize = 12.sp,
                            color = subColor,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 108.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(results, key = { it.id }) { item ->
                        WebNovelResultCard(
                            item = item,
                            isDark = isDark,
                            accent = appTheme.accent,
                            titleColor = titleColor,
                            subColor = subColor,
                            onClick = { onClickResult(item) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WebNovelSourceChip(
    label: String,
    selected: Boolean,
    isDark: Boolean,
    accent: Color,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(Capsule())
            .background(
                if (selected) accent
                else if (isDark) Color.White.copy(alpha = 0.08f)
                else Color.Black.copy(alpha = 0.045f)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) Color.White else if (isDark) Color(0xFFD5E0F2) else Color(0xFF3E4A5E),
            maxLines = 1
        )
    }
}

@Composable
private fun WebNovelResultCard(
    item: WebNovelSearchResult,
    isDark: Boolean,
    accent: Color,
    titleColor: Color,
    subColor: Color,
    onClick: () -> Unit
) {
    val coverColors = remember(item.title) {
        val palettes = listOf(
            Color(0xFF3B5A7A) to Color(0xFF22364B),
            Color(0xFF5D4C6E) to Color(0xFF362943),
            Color(0xFF396B59) to Color(0xFF1E3E33),
            Color(0xFF8C5A3C) to Color(0xFF52311E)
        )
        palettes[(item.title.hashCode().let { if (it < 0) -it else it }) % palettes.size]
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .liquidGlassSurface(
                isDark = isDark,
                shape = RoundedRectangle(18.dp),
                blurDp = 14.dp,
                fastCardMode = true
            )
            .clickable(onClick = onClick)
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 简约书封占位（四字书名自动排成整齐 2×2，后续有 coverUrl 可无缝切 AsyncImage）
        val coverTitle = remember(item.title) {
            val t = item.title.trim()
            when {
                t.length == 4 -> "${t.substring(0, 2)}\n${t.substring(2, 4)}"
                t.length > 4 -> "${t.substring(0, 2)}\n${t.substring(2, 4)}"
                else -> t
            }
        }
        Box(
            modifier = Modifier
                .width(56.dp)
                .height(78.dp)
                .clip(RoundedRectangle(10.dp))
                .background(Brush.verticalGradient(listOf(coverColors.first, coverColors.second)))
                .padding(6.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = coverTitle,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                color = Color.White.copy(alpha = 0.94f),
                maxLines = 2
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = item.title,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = titleColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 6.dp)
                )
                Text(
                    text = item.sourceName,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    color = accent,
                    modifier = Modifier
                        .clip(Capsule())
                        .background(accent.copy(alpha = if (isDark) 0.18f else 0.10f))
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                    maxLines = 1
                )
            }
            Text(
                text = buildString {
                    append(item.author.ifBlank { "佚名" })
                    if (item.categoryOrStatus.isNotBlank()) append(" · ${item.categoryOrStatus}")
                    if (item.wordCount.isNotBlank()) append(" · ${item.wordCount}")
                },
                fontSize = 11.5.sp,
                color = subColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (item.intro.isNotBlank()) {
                Text(
                    text = item.intro,
                    fontSize = 12.sp,
                    lineHeight = 16.5.sp,
                    color = if (isDark) Color(0xFFB8C6DD) else Color(0xFF475569),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (item.latestChapter.isNotBlank()) {
                Text(
                    text = "最新：${item.latestChapter}",
                    fontSize = 11.sp,
                    color = accent.copy(alpha = 0.88f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * 「书源管理」弹窗：支持本地 JSON / 链接订阅 / 粘贴 JSON 三种导入，以及开关/测速/删除
 */
@Composable
fun WebNovelSourceManagerSheet(
    visible: Boolean,
    sources: List<WebNovelSource>,
    onImportLocalJson: () -> Unit = {},
    onImportByUrl: () -> Unit = {},
    onPasteJson: () -> Unit = {},
    onToggleSource: (sourceId: String, enabled: Boolean) -> Unit = { _, _ -> },
    onTestSource: (sourceId: String) -> Unit = {},
    onDeleteSource: (sourceId: String) -> Unit = {},
    onKeepStaticOnly: () -> Unit = {},
    isChecking: Boolean = false,
    checkDone: Int = 0,
    checkTotal: Int = 0,
    checkOkCount: Int = 0,
    onBatchCheck: () -> Unit = {},
    onDeleteFailed: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val isDark = LocalIsDarkGlass.current
    val appTheme = LocalAppTheme.current
    val titleColor = if (isDark) Color(0xFFF0F4FC) else Color(0xFF1A2232)
    val subColor = if (isDark) Color(0xFF93A3BE) else Color(0xFF6B778D)

    LiquidGlassBottomSheet(
        visible = visible,
        title = "书源管理",
        subtitle = "已导入 ${sources.size} · 启用 ${sources.count { it.enabled }} 个",
        fullHeightFraction = 0.80f,
        onDismiss = onDismiss
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // 顶部 3 种导入方式
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ImportSourceTile("本地文件", Icons.Outlined.FileOpen, isDark, appTheme.accent, Modifier.weight(1f), onImportLocalJson)
                ImportSourceTile("链接订阅", Icons.Outlined.Link, isDark, appTheme.accent, Modifier.weight(1f), onImportByUrl)
                ImportSourceTile("粘贴书源", Icons.Outlined.ContentPaste, isDark, appTheme.accent, Modifier.weight(1f), onPasteJson)
            }

            if (sources.isNotEmpty()) {
                val runnableCount = remember(sources) { sources.count { !it.requiresWebViewOnly } }
                val failedCount = remember(sources) { sources.count { it.lastStatusOk == false } }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isChecking) "真搜检测 $checkDone/$checkTotal · 可用 $checkOkCount"
                            else "可运行 $runnableCount 个（含 XPath / JS）",
                            fontSize = 11.5.sp,
                            color = subColor
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (!isChecking && failedCount > 0) {
                                Text(
                                    text = "清失效($failedCount)",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color(0xFFEF4444),
                                    modifier = Modifier
                                        .clip(Capsule())
                                        .background(Color(0xFFEF4444).copy(alpha = if (isDark) 0.16f else 0.09f))
                                        .clickable(onClick = onDeleteFailed)
                                        .padding(horizontal = 9.dp, vertical = 4.dp)
                                )
                            }
                            Text(
                                text = if (isChecking) "停止" else "一键检测",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                                modifier = Modifier
                                    .clip(Capsule())
                                    .background(if (isChecking) Color(0xFFEF4444) else appTheme.accent)
                                    .clickable(onClick = onBatchCheck)
                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                            if (!isChecking) {
                                Text(
                                    text = "仅常规源",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = appTheme.accent,
                                    modifier = Modifier
                                        .clip(Capsule())
                                        .background(appTheme.accent.copy(alpha = if (isDark) 0.16f else 0.10f))
                                        .clickable(onClick = onKeepStaticOnly)
                                        .padding(horizontal = 9.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                    if (isChecking && checkTotal > 0) {
                        androidx.compose.material3.LinearProgressIndicator(
                            progress = { (checkDone.toFloat() / checkTotal).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(Capsule()),
                            color = appTheme.accent,
                            trackColor = appTheme.accent.copy(alpha = 0.15f)
                        )
                    }
                }
            }

            if (sources.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ShuhuiMiniMascot(sizeDp = 50.dp, pose = ShuhuiMascotPose.IDLE)
                    Text("暂未导入书源，点击上方任一方式添加", fontSize = 13.sp, color = subColor)
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    sources.forEach { src ->
                        val statusColor = when (src.lastStatusOk) {
                            true -> Color(0xFF10B981)
                            false -> Color(0xFFEF4444)
                            null -> Color(0xFF9CA3AF)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedRectangle(15.dp))
                                .background(if (isDark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.032f))
                                .padding(horizontal = 13.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(Capsule())
                                    .background(statusColor)
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Text(
                                        text = src.name,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = titleColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    val ruleTag = when {
                                        src.requiresWebViewOnly -> "WebView"
                                        src.usesJs && src.usesXpath -> "JS·XP"
                                        src.usesJs -> "JS"
                                        src.usesXpath -> "XPath"
                                        else -> null
                                    }
                                    if (ruleTag != null) {
                                        Text(
                                            text = ruleTag,
                                            fontSize = 9.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = if (src.requiresWebViewOnly) Color.Gray else appTheme.accent,
                                            modifier = Modifier
                                                .clip(RoundedRectangle(4.dp))
                                                .background(
                                                    if (src.requiresWebViewOnly) {
                                                        if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.06f)
                                                    } else {
                                                        appTheme.accent.copy(alpha = if (isDark) 0.16f else 0.10f)
                                                    }
                                                )
                                                .padding(horizontal = 4.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = src.baseUrl.removePrefix("https://").removePrefix("http://").trimEnd('/'),
                                        fontSize = 11.sp,
                                        color = subColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    src.lastLatencyMs?.let { ms ->
                                        Text(
                                            text = "${ms}ms",
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = statusColor,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                            Icon(
                                imageVector = Icons.Outlined.Speed,
                                contentDescription = "测速",
                                tint = appTheme.accent,
                                modifier = Modifier
                                    .size(19.dp)
                                    .clickable { onTestSource(src.id) }
                            )
                            Icon(
                                imageVector = Icons.Outlined.DeleteOutline,
                                contentDescription = "删除书源",
                                tint = Color.Gray,
                                modifier = Modifier
                                    .size(19.dp)
                                    .clickable { onDeleteSource(src.id) }
                            )
                            Switch(
                                checked = src.enabled,
                                onCheckedChange = { onToggleSource(src.id, it) },
                                colors = shuHuiSwitchColors()
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ImportSourceTile(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    isDark: Boolean,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedRectangle(14.dp))
            .background(accent.copy(alpha = if (isDark) 0.14f else 0.08f))
            .border(0.75.dp, accent.copy(alpha = if (isDark) 0.24f else 0.16f), RoundedRectangle(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Icon(icon, null, tint = accent, modifier = Modifier.size(18.dp))
        Text(
            text = label,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = accent,
            maxLines = 1
        )
    }
}
