package com.shuhui.reader.ui.discover

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForwardIos
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.automirrored.outlined.TrendingUp
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedRectangle
import com.shuhui.reader.core.glass.*
import com.shuhui.reader.core.haptics.LocalHapticEngine
import com.shuhui.reader.core.model.*
import com.shuhui.reader.core.network.DiscoverAndQuarkService
import com.shuhui.reader.ui.components.BookCoverCard
import com.shuhui.reader.ui.sheets.AiPillActionButton
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * 规格 1.2 & 二 找书主页：
 * - 微信读书榜（飙升 / 热搜 / 新书 / 小说 / 总榜）+ 豆瓣榜（热门 / Top250 / 虚构 / 非虚构）
 * - 榜单列表垂直居中排布，支持封面代理多级缓存
 * - 点击榜单书籍弹出「AI 零剧透导读卡」（LRU 40 缓存，严禁透露结局反转），并可一键跳入安妮的图书馆检索下载
 * - 内置多源搜书浏览器（小明书库首选 / 夸克盘搜 / 安妮备选镜像 / Z-Library）与夸克网盘（桌面 UA 防 403、200 条分页、连续导入）
 */
@Composable
fun DiscoverPage(
    discoverService: DiscoverAndQuarkService?,
    rankings: List<RankBookEntry>,
    isLoadingRank: Boolean,
    activeSource: String,
    activeCategory: String,
    onSelectSourceAndCategory: (String, String) -> Unit,
    onClickRankBook: (RankBookEntry) -> Unit,
    onOpenAnnasBrowser: (initialQuery: String) -> Unit,
    onOpenSearchSource: (source: String, initialQuery: String, autoFallback: Boolean) -> Unit = { _, q, _ -> onOpenAnnasBrowser(q) },
    onSearchBook: (query: String) -> Unit = { q -> onOpenSearchSource("xmtx", q, true) },
    zLibLoggedIn: Boolean = false,
    onOpenQuarkDrive: () -> Unit,
    onOpenAtiSearch: () -> Unit = {},
    onOpenBookSources: (initialQuery: String) -> Unit = {},
    onOpenZLibrarySheet: () -> Unit = {},
    onShowToast: (String, ToastLevel) -> Unit = { _, _ -> },
    aiRecoHistory: List<ChatTurn> = emptyList(),
    aiRecoStreaming: String = "",
    aiRecoLoading: Boolean = false,
    aiRecoError: String? = null,
    onSendAiReco: (String) -> Unit = {},
    onClearAiReco: () -> Unit = {},
    initialAiChatOpen: Boolean = false,
    initialWebNovelOpen: Boolean = false,
    webNovelSources: List<com.shuhui.reader.core.webnovel.WebNovelSource> = emptyList(),
    webNovelResults: List<com.shuhui.reader.core.webnovel.WebNovelSearchResult> = emptyList(),
    webNovelActiveSourceId: String? = null,
    webNovelActiveExploreTitle: String? = null,
    webNovelSearching: Boolean = false,
    onSelectWebNovelSource: (String?) -> Unit = {},
    onSelectWebNovelExploreCategory: (com.shuhui.reader.core.webnovel.WebNovelExploreCategory) -> Unit = {},
    onSearchWebNovel: (String) -> Unit = {},
    onClickWebNovelResult: (com.shuhui.reader.core.webnovel.WebNovelSearchResult) -> Unit = {},
    onOpenWebNovelSourceManager: () -> Unit = {},
    shelfBookTitles: List<String> = emptyList(),
    shelfAuthors: List<String> = emptyList(),
    readingTasteProfile: ReadingTasteProfile? = null,
    shelfBooks: List<BookItem> = emptyList(),
    dismissedTitles: List<String> = emptyList(),
    excludedProfileBookIds: List<String> = emptyList(),
    onDismissBookTitle: (String) -> Unit = {},
    onRestoreDismissedBook: (String) -> Unit = {},
    onToggleExcludeProfileBook: (String) -> Unit = {},
    onOpenRecoBookAction: ((String) -> Unit)? = null,
    onOpenReadingProfile: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val isDark = LocalIsDarkGlass.current
    val appTheme = LocalAppTheme.current
    val haptics = LocalHapticEngine.current
    var directSearchQuery by remember { mutableStateOf("") }
    var aiChatTabSelected by remember(initialAiChatOpen) { mutableStateOf(initialAiChatOpen) }
    var webNovelTabSelected by remember(initialWebNovelOpen) { mutableStateOf(initialWebNovelOpen) }

    val submitDirectBookSearch: () -> Unit = {
        val clean = directSearchQuery.trim()
        if (clean.isNotEmpty()) {
            runCatching {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("bookTitle", clean))
            }
        }
        haptics?.perform(HapticKind.TAP)
        if (webNovelTabSelected) {
            onSearchWebNovel(clean)
        } else {
            onSearchBook(clean)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        // 简约高级单行顶栏：左侧搜书框（登录 Z-Library 后自动切换直连 Z-Library）+ 右侧双纯图标玻璃操作岛（阿嚏 / 图书馆 Z-Library）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .liquidGlassSurface(
                        isDark = isDark,
                        shape = Capsule(),
                        blurDp = 16.dp
                    )
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Search,
                    contentDescription = if (zLibLoggedIn) "在 Z-Library 搜索" else "搜索小明书库",
                    tint = appTheme.accent,
                    modifier = Modifier
                        .size(18.dp)
                        .clickable { submitDirectBookSearch() }
                )
                androidx.compose.foundation.text.BasicTextField(
                    value = directSearchQuery,
                    onValueChange = { directSearchQuery = it },
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(
                        fontSize = 14.sp,
                        color = if (isDark) Color(0xFFF0F4FC) else Color(0xFF1A2232)
                    ),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(appTheme.accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submitDirectBookSearch() }),
                    decorationBox = { innerTextField ->
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (directSearchQuery.isEmpty()) {
                                Text(
                                    text = when {
                                        webNovelTabSelected -> "跨源搜网文 / 作者…"
                                        zLibLoggedIn -> "Z-Library 搜书名 / 作者…"
                                        else -> "搜索书名 / 作者…"
                                    },
                                    fontSize = 13.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = if (isDark) Color(0xFF8C9BB5) else Color(0xFF7B879B)
                                )
                            }
                            innerTextField()
                        }
                    },
                    modifier = Modifier.weight(1f)
                )
                if (directSearchQuery.isNotEmpty()) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "清空搜索词",
                        tint = if (isDark) Color(0xFF8C9BB5) else Color(0xFF7B879B),
                        modifier = Modifier
                            .size(16.dp)
                            .clickable { directSearchQuery = "" }
                    )
                }
            }

            // 右侧双纯图标液态玻璃岛：阿嚏聚合盘搜 + 图书馆 (Z-Library)
            Row(
                modifier = Modifier
                    .height(44.dp)
                    .liquidGlassSurface(
                        isDark = isDark,
                        shape = Capsule(),
                        blurDp = 16.dp
                    )
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                // 搜网盘按钮（哔哩哔哩风可爱小电视简笔画图标）
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(Capsule())
                        .clickable { onOpenAtiSearch() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = androidx.compose.ui.res.painterResource(com.shuhui.reader.R.drawable.ic_pan_tv),
                        contentDescription = "阿嚏聚合盘搜",
                        tint = appTheme.accent,
                        modifier = Modifier.size(23.dp)
                    )
                }
                // 电子图书馆按钮（斜切三角形建筑简笔画图标，打开全部书库与搜书站导航）
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(Capsule())
                        .clickable {
                            haptics?.perform(HapticKind.TAP)
                            onOpenBookSources(directSearchQuery.trim())
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = androidx.compose.ui.res.painterResource(com.shuhui.reader.R.drawable.ic_library_triangle),
                        contentDescription = "书库与搜书网站导航",
                        tint = if (isDark) Color(0xFFE5EDF9) else Color(0xFF1F2937),
                        modifier = Modifier.size(23.dp)
                    )
                }
            }
        }

        // 顶部三段式切换栏：微信读书 | 豆瓣读书 | ✦ AI 荐书（AI 位于豆瓣右侧）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .liquidGlassSurface(
                    isDark = isDark,
                    shape = Capsule(),
                    blurDp = 16.dp,
                    fastCardMode = true
                )
                .padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            listOf(
                Triple("微信读书", "微信读书", "weread"),
                Triple("网文", "网文", "webnovel"),
                Triple("AI", "小荟荐书", "ai")
            ).forEach { (key, label, tabKind) ->
                val isAiTab = tabKind == "ai"
                val sel = when (tabKind) {
                    "ai" -> aiChatTabSelected
                    "webnovel" -> webNovelTabSelected
                    else -> !aiChatTabSelected && !webNovelTabSelected && activeSource == key
                }
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(34.dp)
                        .clip(Capsule())
                        .background(
                            if (sel) appTheme.accent
                            else Color.Transparent
                        )
                        .clickable {
                            haptics?.perform(HapticKind.TAP)
                            when (tabKind) {
                                "ai" -> {
                                    aiChatTabSelected = true
                                    webNovelTabSelected = false
                                }
                                "webnovel" -> {
                                    aiChatTabSelected = false
                                    webNovelTabSelected = true
                                }
                                else -> {
                                    aiChatTabSelected = false
                                    webNovelTabSelected = false
                                    onSelectSourceAndCategory(key, "飙升")
                                }
                            }
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    if (isAiTab) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = if (sel) Color.White else appTheme.accent,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                    }
                    Text(
                        text = label,
                        fontSize = 12.5.sp,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                        color = if (sel) Color.White else if (isDark) Color(0xFFD5E0F2) else Color(0xFF283347),
                        maxLines = 1
                    )
                }
            }
        }

        if (webNovelTabSelected) {
            val currentExploreCats = remember(webNovelSources, webNovelActiveSourceId) {
                val src = (if (webNovelActiveSourceId != null) webNovelSources.firstOrNull { it.id == webNovelActiveSourceId } else null)
                    ?: webNovelSources.firstOrNull { it.enabled && it.exploreCategories.isNotEmpty() }
                src?.exploreCategories.orEmpty()
            }
            DiscoverWebNovelPanel(
                sources = webNovelSources,
                activeSourceId = webNovelActiveSourceId,
                results = webNovelResults,
                exploreCategories = currentExploreCats,
                activeExploreTitle = webNovelActiveExploreTitle,
                onSelectExploreCategory = onSelectWebNovelExploreCategory,
                isSearching = webNovelSearching,
                onSelectSource = onSelectWebNovelSource,
                onOpenSourceManager = onOpenWebNovelSourceManager,
                onImportLocalJson = onOpenWebNovelSourceManager,
                onImportByUrl = onOpenWebNovelSourceManager,
                onClickResult = onClickWebNovelResult,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            )
        } else if (aiChatTabSelected) {
            DiscoverAiRecoChatPanel(
                history = aiRecoHistory,
                streamingText = aiRecoStreaming,
                isLoading = aiRecoLoading,
                errorMessage = aiRecoError,
                onSendPrompt = onSendAiReco,
                onClearHistory = onClearAiReco,
                onSearchBookTitle = { title ->
                    haptics?.perform(HapticKind.TAP)
                    onSearchBook(title)
                },
                shelfBookTitles = shelfBookTitles,
                shelfAuthors = shelfAuthors,
                readingTasteProfile = readingTasteProfile,
                shelfBooks = shelfBooks,
                dismissedTitles = dismissedTitles,
                excludedProfileBookIds = excludedProfileBookIds,
                onDismissBookTitle = onDismissBookTitle,
                onRestoreDismissedBook = onRestoreDismissedBook,
                onToggleExcludeProfileBook = onToggleExcludeProfileBook,
                onOpenRecoBookAction = onOpenRecoBookAction,
                onOpenReadingProfile = onOpenReadingProfile,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            )
        } else {
        val categories = if (activeSource == "微信读书") {
            DiscoverAndQuarkService.WEREAD_CATEGORIES.map { it.first }
        } else {
            DiscoverAndQuarkService.DOUBAN_CATEGORIES.map { it.first }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            categories.forEach { cat ->
                val sel = cat == activeCategory
                Box(
                    modifier = Modifier
                        .liquidGlassSurface(
                            isDark = isDark,
                            shape = Capsule(),
                            blurDp = 12.dp,
                            surfaceAlphaOverride = if (sel) (if (isDark) 0.78f else 0.92f) else null,
                            fastCardMode = true
                        )
                        .clickable {
                            haptics?.perform(HapticKind.TICK)
                            onSelectSourceAndCategory(activeSource, cat)
                        }
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = cat,
                        fontSize = 12.5.sp,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                        color = if (sel) {
                            appTheme.accent
                        } else {
                            if (isDark) Color(0xFFCBD7EC) else Color(0xFF4B5870)
                        }
                    )
                }
            }
        }

        // 垂直居中限制最大宽度的精品榜单列表容器（适配手机与平板居中排版）
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            if (isLoadingRank && rankings.isEmpty()) {
                ShuhuiWalkingLoader(
                    isDark = isDark,
                    progress = 0,
                    statusText = "小荟正在帮你搬运榜单"
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .widthIn(max = 640.dp)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                    contentPadding = PaddingValues(
                        start = 20.dp,
                        end = 20.dp,
                        top = 12.dp,
                        bottom = 108.dp
                    )
                ) {
                    items(rankings, key = { it.id }) { item ->
                        val coverBmp = discoverService?.rememberProxiedCover(item.coverUrl)?.value
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .liquidGlassSurface(
                                    isDark = isDark,
                                    shape = RoundedRectangle(20.dp),
                                    blurDp = 16.dp,
                                    fastCardMode = true
                                )
                                .clickable {
                                    haptics?.perform(HapticKind.TAP)
                                    onClickRankBook(item)
                                }
                                .padding(13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            // 排名徽章
                            Text(
                                text = "%02d".format(item.rank),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (item.rank <= 3) Color(0xFFF59E0B) else Color.Gray,
                                modifier = Modifier.width(24.dp)
                            )

                            BookCoverCard(
                                title = item.title,
                                author = item.author,
                                paletteIndex = item.paletteSeed,
                                remoteBitmap = coverBmp,
                                cornerRadius = 8.dp,
                                modifier = Modifier.width(54.dp)
                            )

                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = item.title,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    color = if (isDark) Color(0xFFF2F6FC) else Color(0xFF172030)
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = item.author,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        color = if (isDark) Color(0xFF93A3BE) else Color(0xFF637086),
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (item.rating.isNotBlank()) {
                                        Text(
                                            text = item.rating,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            softWrap = false,
                                            color = appTheme.accent
                                        )
                                    }
                                }
                                Text(
                                    text = item.intro,
                                    fontSize = 12.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    color = if (isDark) Color(0xFFBAC7DE) else Color(0xFF47546A)
                                )
                            }

                            // 右侧独立双图标操作列（远离书名防误触：✦=小荟零剧透导读，搜索=一键搜书下载）
                            Column(
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                RankTrailingIconButton(
                                    icon = Icons.Rounded.AutoAwesome,
                                    contentDescription = "AI 零剧透导读",
                                    accent = appTheme.accent,
                                    isDark = isDark,
                                    onClick = {
                                        haptics?.perform(HapticKind.TAP)
                                        onClickRankBook(item)
                                    }
                                )
                                RankTrailingIconButton(
                                    icon = Icons.Outlined.Search,
                                    contentDescription = "复制书名搜索下载",
                                    accent = appTheme.accent,
                                    isDark = isDark,
                                    onClick = {
                                        haptics?.perform(HapticKind.TAP)
                                        runCatching {
                                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                            cm.setPrimaryClip(ClipData.newPlainText("bookTitle", item.title))
                                        }
                                        onShowToast(
                                            if (zLibLoggedIn) "正在 Z-Library 搜索《${item.title}》…"
                                            else "已复制书名《${item.title}》，正在填入搜索框并搜索…",
                                            ToastLevel.INFO
                                        )
                                        onSearchBook(item.title)
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
        }
    }
}

/**
 * 找书页「✦ AI 荐书」多轮对话面板：
 * - 快捷口味标签一键开聊
 * - 流式打字机输出，自动提取回复中的《书名》为可点击搜书胶囊（直连小明同学书库）
 */
@Composable
private fun DiscoverAiRecoChatPanel(
    history: List<ChatTurn>,
    streamingText: String,
    isLoading: Boolean,
    errorMessage: String?,
    onSendPrompt: (String) -> Unit,
    onClearHistory: () -> Unit,
    onSearchBookTitle: (String) -> Unit,
    shelfBookTitles: List<String> = emptyList(),
    shelfAuthors: List<String> = emptyList(),
    readingTasteProfile: ReadingTasteProfile? = null,
    shelfBooks: List<BookItem> = emptyList(),
    dismissedTitles: List<String> = emptyList(),
    excludedProfileBookIds: List<String> = emptyList(),
    onDismissBookTitle: (String) -> Unit = {},
    onRestoreDismissedBook: (String) -> Unit = {},
    onToggleExcludeProfileBook: (String) -> Unit = {},
    onOpenRecoBookAction: ((String) -> Unit)? = null,
    onOpenReadingProfile: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val isDark = LocalIsDarkGlass.current
    val appTheme = LocalAppTheme.current
    val haptics = LocalHapticEngine.current
    val listState = rememberLazyListState()
    var draft by remember { mutableStateOf("") }
    var showGenreChips by remember { mutableStateOf(false) }
    var profileSheetOpen by remember { mutableStateOf(false) }
    var actionBookTitle by remember { mutableStateOf<String?>(null) }

    val quickGenres = listOf(
        "历史权谋" to "推荐几本考据扎实、节奏紧凑又好读的历史书，不要太枯燥。",
        "科幻脑洞" to "推荐几本设定惊艳、逻辑自洽的硬核或人文科幻小说。",
        "悬疑推理" to "推荐几本反转克制、氛围感强的高分悬疑推理作品。",
        "文学经典" to "推荐几本文笔细腻、适合夜晚静静阅读的文学佳作。",
        "治愈散文" to "推荐几本读完心里平静放松的散文或游记。",
        "社会观察" to "推荐几本通俗好懂、能看清现实运转逻辑的非虚构好书。"
    )

    LaunchedEffect(history.size, streamingText.length, isLoading) {
        val total = history.size + if (streamingText.isNotEmpty() || isLoading) 1 else 0
        if (total > 0) {
            runCatching { listState.animateScrollToItem(total - 1) }
        }
    }

    val sendNow: () -> Unit = {
        val clean = draft.trim()
        if (clean.isNotEmpty() && !isLoading) {
            draft = ""
            haptics?.perform(HapticKind.TAP)
            onSendPrompt(clean)
        }
    }

    val imeVisible = WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0

    Column(
        modifier = modifier
            .imePadding()
            .padding(bottom = if (imeVisible) 4.dp else 86.dp)
    ) {
        // 对话消息列表（空态收敛为 2×2 选书入口，开聊后整屏干净留白）
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            if (history.isEmpty() && !isLoading && streamingText.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Spacer(modifier = Modifier.weight(0.72f))

                    // 小荟柔光居中 + 一句话引导 + 可点动态阅读画像
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(74.dp)
                                .clip(Capsule())
                                .background(appTheme.accent.copy(alpha = if (isDark) 0.16f else 0.09f))
                                .border(0.75.dp, appTheme.accent.copy(alpha = if (isDark) 0.24f else 0.14f), Capsule()),
                            contentAlignment = Alignment.Center
                        ) {
                            ShuhuiMiniMascot(sizeDp = 50.dp, pose = ShuhuiMascotPose.THINK)
                        }
                        Text(
                            text = "今天想读点什么？",
                            fontSize = 18.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isDark) Color(0xFFF2F6FC) else Color(0xFF182130)
                        )
                        Row(
                            modifier = Modifier
                                .clip(Capsule())
                                .background(appTheme.accent.copy(alpha = if (isDark) 0.13f else 0.07f))
                                .clickable {
                                    haptics?.perform(HapticKind.TICK)
                                    if (onOpenReadingProfile != null) {
                                        onOpenReadingProfile()
                                    } else {
                                        profileSheetOpen = true
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = appTheme.accent,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = readingTasteProfile?.summaryLine ?: "说说口味，小荟慢慢记住你",
                                fontSize = 11.5.sp,
                                color = appTheme.accent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text("›", fontSize = 12.5.sp, color = appTheme.accent)
                        }
                    }

                    Spacer(modifier = Modifier.height(26.dp))

                    // 2×2 统一质感选书卡（图标锚点 + 一致玻璃边框 + 更自然文案）
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            AiStarterTile(
                                title = "书架延伸",
                                subtitle = if (shelfBookTitles.isNotEmpty()) "参考 ${shelfBookTitles.size} 册藏书" else "入门口碑佳作",
                                icon = Icons.Outlined.AutoStories,
                                isDark = isDark,
                                accent = appTheme.accent,
                                modifier = Modifier.weight(1f)
                            ) {
                                haptics?.perform(HapticKind.TAP)
                                showGenreChips = false
                                val prompt = if (shelfBookTitles.isNotEmpty()) {
                                    "请根据我书架上的书（${shelfBookTitles.take(10).joinToString("、")}）分析我的阅读口味，推荐 4 本我还没读过、最值得看的好书，每本用《书名》标出。"
                                } else {
                                    "我的书架暂时是空的，请帮我推荐 4 本入门必读、口碑极佳的高分好书，每本用《书名》标出。"
                                }
                                onSendPrompt(prompt)
                            }
                            AiStarterTile(
                                title = "同好作者",
                                subtitle = "找同气质作品",
                                icon = Icons.Outlined.PersonOutline,
                                isDark = isDark,
                                accent = appTheme.accent,
                                modifier = Modifier.weight(1f)
                            ) {
                                haptics?.perform(HapticKind.TAP)
                                showGenreChips = false
                                val validAuthors = shelfAuthors.map { it.trim() }.filter { it.isNotEmpty() && it != "佚名" && it != "本地导入" }.distinct()
                                val prompt = if (validAuthors.isNotEmpty()) {
                                    "我比较喜欢这些作者：${validAuthors.take(6).joinToString("、")}。请推荐风格相近或同水准的其他优秀作者及其代表作（4 本），每本用《书名》标出。"
                                } else {
                                    "请帮我推荐几位文笔和思想性都很出色的作者及各自最值得读的代表作（4 本），每本用《书名》标出。"
                                }
                                onSendPrompt(prompt)
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            AiStarterTile(
                                title = "进阶书单",
                                subtitle = "入门 → 深化",
                                icon = Icons.AutoMirrored.Outlined.TrendingUp,
                                isDark = isDark,
                                accent = appTheme.accent,
                                modifier = Modifier.weight(1f)
                            ) {
                                haptics?.perform(HapticKind.TAP)
                                showGenreChips = false
                                val topicHint = if (shelfBookTitles.isNotEmpty()) {
                                    "结合我书架上的书（${shelfBookTitles.take(6).joinToString("、")}）"
                                } else {
                                    "针对零基础普通读者"
                                }
                                val prompt = "请为我规划一条「阶梯书单」（入门 → 进阶 → 深化）：$topicHint，设计 3 个阶段共 4 本书，每本用《书名》标出并附作者与适合基础。"
                                onSendPrompt(prompt)
                            }
                            AiStarterTile(
                                title = "分类漫游",
                                subtitle = if (showGenreChips) "点击收起题材" else "历史 · 科幻 · 悬疑",
                                icon = Icons.Outlined.Category,
                                isDark = isDark,
                                accent = appTheme.accent,
                                modifier = Modifier.weight(1f)
                            ) {
                                haptics?.perform(HapticKind.TICK)
                                showGenreChips = !showGenreChips
                            }
                        }
                    }

                    AnimatedVisibility(visible = showGenreChips) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 12.dp)
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            quickGenres.forEach { (label, prompt) ->
                                Box(
                                    modifier = Modifier
                                        .clip(Capsule())
                                        .background(appTheme.accent.copy(alpha = if (isDark) 0.18f else 0.10f))
                                        .border(0.7.dp, appTheme.accent.copy(alpha = 0.28f), Capsule())
                                        .clickable(enabled = !isLoading) {
                                            haptics?.perform(HapticKind.TICK)
                                            showGenreChips = false
                                            onSendPrompt(prompt)
                                        }
                                        .padding(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Text(
                                        text = label,
                                        fontSize = 12.sp,
                                        color = appTheme.accent,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.weight(1.22f))
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    itemsIndexed(
                        items = history,
                        key = { idx, turn -> "${idx}_${turn.role}_${turn.content.hashCode()}" }
                    ) { idx, turn ->
                        val prevUserText = if (turn.role == "assistant" && idx > 0 && history[idx - 1].role == "user") {
                            history[idx - 1].content
                        } else ""
                        val isLatestAssistant = turn.role == "assistant" && idx == history.lastIndex && !isLoading && streamingText.isBlank()
                        AiRecoChatBubble(
                            role = turn.role,
                            text = turn.content,
                            excludeTitles = shelfBookTitles + dismissedTitles,
                            userContextText = prevUserText,
                            showChoicePills = isLatestAssistant,
                            onSearchBookTitle = { title ->
                                haptics?.perform(HapticKind.TICK)
                                if (onOpenRecoBookAction != null) {
                                    onOpenRecoBookAction(title)
                                } else {
                                    actionBookTitle = title
                                }
                            },
                            onChooseFollowUp = { choice ->
                                haptics?.perform(HapticKind.TAP)
                                onSendPrompt("更偏好：$choice")
                            }
                        )
                    }
                    if (isLoading || streamingText.isNotEmpty()) {
                        val lastUserText = history.lastOrNull { it.role == "user" }?.content.orEmpty()
                        item {
                            AiRecoChatBubble(
                                role = "assistant",
                                text = streamingText,
                                isStreamingPlaceholder = streamingText.isBlank(),
                                excludeTitles = shelfBookTitles + dismissedTitles,
                                userContextText = lastUserText,
                                showChoicePills = false,
                                onSearchBookTitle = { title ->
                                    haptics?.perform(HapticKind.TICK)
                                    if (onOpenRecoBookAction != null) {
                                        onOpenRecoBookAction(title)
                                    } else {
                                        actionBookTitle = title
                                    }
                                }
                            )
                        }
                    }
                    if (!errorMessage.isNullOrBlank()) {
                        item {
                            Text(
                                text = errorMessage,
                                fontSize = 12.sp,
                                color = Color(0xFFEF4444),
                                modifier = Modifier.padding(horizontal = 6.dp)
                            )
                        }
                    }
                }
            }
        }

        // 底部对话输入框（有历史时左侧内嵌轻巧「新对话」重置按钮，不额外占顶部行）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp)
                .liquidGlassSurface(
                    isDark = isDark,
                    shape = Capsule(),
                    blurDp = 18.dp
                )
                .padding(start = if (history.isNotEmpty()) 6.dp else 16.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (history.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(Capsule())
                        .background(if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f))
                        .clickable {
                            haptics?.perform(HapticKind.TICK)
                            onClearHistory()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AddComment,
                        contentDescription = "新对话",
                        tint = if (isDark) Color(0xFFB5C4DC) else Color(0xFF566277),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            androidx.compose.foundation.text.BasicTextField(
                value = draft,
                onValueChange = { draft = it },
                singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(
                    fontSize = 14.sp,
                    color = if (isDark) Color(0xFFF0F4FC) else Color(0xFF1A2232)
                ),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(appTheme.accent),
                keyboardOptions = KeyboardOptions(
                    imeAction = androidx.compose.ui.text.input.ImeAction.Send
                ),
                keyboardActions = KeyboardActions(
                    onSend = { sendNow() }
                ),
                decorationBox = { innerTextField ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (draft.isEmpty()) {
                            Text(
                                text = "说说你的口味，或继续追问…",
                                fontSize = 13.5.sp,
                                color = if (isDark) Color(0xFF8C9BB5) else Color(0xFF7B879B),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        innerTextField()
                    }
                },
                modifier = Modifier.weight(1f)
            )
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(Capsule())
                    .background(
                        if (draft.isNotBlank() && !isLoading) appTheme.accent
                        else appTheme.accent.copy(alpha = 0.25f)
                    )
                    .clickable(enabled = draft.isNotBlank() && !isLoading, onClick = sendNow),
                contentAlignment = Alignment.Center
            ) {
                if (isLoading) {
                    CircularProgressIndicator(
                        color = Color.White,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp)
                    )
                } else {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Send,
                        contentDescription = "发送",
                        tint = Color.White,
                        modifier = Modifier.size(17.dp)
                    )
                }
            }
        }
    }

    // 点击文中《书名》弹出的轻量 3 选 1 操作卡（若宿主已提升至顶层根布局则由宿主渲染，避免在 layerBackdrop 内自采样闪退）
    if (onOpenRecoBookAction == null) {
        actionBookTitle?.let { targetTitle ->
            BookRecoQuickActionSheet(
                visible = true,
                bookTitle = targetTitle,
                onSearchDownload = {
                    actionBookTitle = null
                    onSearchBookTitle(targetTitle)
                },
                onFindSimilar = {
                    actionBookTitle = null
                    onSendPrompt("我对《$targetTitle》挺感兴趣，请以它为锚点再推荐 3 本气质相近或值得延伸阅读的书，每本用《书名》标出。")
                },
                onDismissBook = {
                    actionBookTitle = null
                    onDismissBookTitle(targetTitle)
                },
                onDismiss = { actionBookTitle = null }
            )
        }
    }

    // 点空态画像提示行弹出的「我的阅读画像」纠偏弹窗
    if (onOpenReadingProfile == null) {
        ReadingTasteProfileSheet(
            visible = profileSheetOpen,
            profile = readingTasteProfile,
            shelfBooks = shelfBooks,
            dismissedTitles = dismissedTitles,
            excludedBookIds = excludedProfileBookIds,
            onToggleExcludeBook = onToggleExcludeProfileBook,
            onRestoreDismissed = onRestoreDismissedBook,
            onDismiss = { profileSheetOpen = false }
        )
    }
}

@Composable
private fun AiStarterTile(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    isDark: Boolean,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .liquidGlassSurface(
                isDark = isDark,
                shape = RoundedRectangle(20.dp),
                blurDp = 16.dp,
                fastCardMode = true
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(RoundedRectangle(10.dp))
                .background(accent.copy(alpha = if (isDark) 0.18f else 0.10f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(17.dp)
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (isDark) Color(0xFFEEF3FC) else Color(0xFF1A2232)
            )
            Text(
                text = subtitle,
                fontSize = 11.sp,
                color = if (isDark) Color(0xFF93A3BE) else Color(0xFF6B778D),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private val AI_RECO_CHOICE_REGEX = Regex("""\|\|([^|\n]{1,12})\|([^|\n]{1,12})\|\|""")

@Composable
private fun AiRecoChatBubble(
    role: String,
    text: String,
    excludeTitles: List<String> = emptyList(),
    userContextText: String = "",
    isStreamingPlaceholder: Boolean = false,
    showChoicePills: Boolean = false,
    onSearchBookTitle: (String) -> Unit,
    onChooseFollowUp: (String) -> Unit = {}
) {
    val isDark = LocalIsDarkGlass.current
    val appTheme = LocalAppTheme.current
    val isUser = role == "user"

    val (cleanText, choices) = remember(role, text) {
        if (isUser || text.isBlank()) {
            text to null
        } else {
            val match = AI_RECO_CHOICE_REGEX.find(text)
            if (match != null) {
                val stripped = text.removeRange(match.range).trim()
                stripped to (match.groupValues[1].trim() to match.groupValues[2].trim())
            } else {
                text to null
            }
        }
    }

    val excludedSet = remember(excludeTitles, userContextText) {
        val fromShelf = excludeTitles.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        val fromUser = Regex("""《([^《》\n]{1,28})》""").findAll(userContextText)
            .map { it.groupValues[1].trim().lowercase() }
            .toList()
        (fromShelf + fromUser).toSet()
    }

    val (linkedText, clickableCount) = remember(role, cleanText, excludedSet, appTheme.accent) {
        if (isUser || cleanText.isBlank()) {
            androidx.compose.ui.text.AnnotatedString(cleanText) to 0
        } else {
            val regex = Regex("""《([^《》\n]{1,28})》""")
            var count = 0
            var cursor = 0
            val built = androidx.compose.ui.text.buildAnnotatedString {
                for (m in regex.findAll(cleanText)) {
                    val start = m.range.first
                    val end = m.range.last + 1
                    val rawTitle = m.groupValues[1].trim()
                    if (start > cursor) append(cleanText.substring(cursor, start))
                    val shouldExclude = rawTitle.lowercase() in excludedSet
                    if (rawTitle.isNotEmpty() && !shouldExclude) {
                        count += 1
                        val link = androidx.compose.ui.text.LinkAnnotation.Clickable(
                            tag = "book_$rawTitle",
                            styles = androidx.compose.ui.text.TextLinkStyles(
                                style = androidx.compose.ui.text.SpanStyle(
                                    color = appTheme.accent,
                                    fontWeight = FontWeight.SemiBold,
                                    textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline
                                )
                            ),
                            linkInteractionListener = { onSearchBookTitle(rawTitle) }
                        )
                        pushLink(link)
                        append("《$rawTitle》")
                        pop()
                    } else {
                        append("《$rawTitle》")
                    }
                    cursor = end
                }
                if (cursor < cleanText.length) append(cleanText.substring(cursor))
            }
            built to count
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 332.dp)
                .then(
                    if (isUser) {
                        Modifier
                            .clip(RoundedRectangle(18.dp))
                            .background(appTheme.accent)
                    } else {
                        Modifier.liquidGlassSurface(
                            isDark = isDark,
                            shape = RoundedRectangle(18.dp),
                            blurDp = 16.dp,
                            fastCardMode = true
                        )
                    }
                )
                .padding(horizontal = 15.dp, vertical = 12.dp)
        ) {
            if (isStreamingPlaceholder) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ShuhuiMiniMascot(sizeDp = 28.dp, pose = ShuhuiMascotPose.THINK)
                    Text(
                        text = "小荟正在翻找好书…",
                        fontSize = 13.sp,
                        color = if (isDark) Color(0xFFB5C4DC) else Color(0xFF5D6A80)
                    )
                }
            } else if (isUser) {
                Text(
                    text = cleanText,
                    fontSize = 13.5.sp,
                    lineHeight = 20.sp,
                    color = Color.White
                )
            } else {
                Text(
                    text = linkedText,
                    fontSize = 13.5.sp,
                    lineHeight = 21.sp,
                    color = if (isDark) Color(0xFFEBF1FC) else Color(0xFF1E2738)
                )
            }
        }
        if (!isUser && showChoicePills && choices != null) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(start = 2.dp)
            ) {
                listOf(choices.first, choices.second).forEach { opt ->
                    Box(
                        modifier = Modifier
                            .clip(Capsule())
                            .background(appTheme.accent.copy(alpha = if (isDark) 0.14f else 0.08f))
                            .border(0.75.dp, appTheme.accent.copy(alpha = 0.30f), Capsule())
                            .clickable { onChooseFollowUp(opt) }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = opt,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = appTheme.accent
                        )
                    }
                }
            }
        } else if (!isUser && clickableCount > 0) {
            Text(
                text = "点书名可搜书 / 找相似 / 避雷",
                fontSize = 10.5.sp,
                color = if (isDark) Color(0xFF8393AF) else Color(0xFF7D889B),
                modifier = Modifier.padding(start = 6.dp)
            )
        }
    }
}

@Composable
fun BookRecoQuickActionSheet(
    visible: Boolean,
    bookTitle: String,
    onSearchDownload: () -> Unit,
    onFindSimilar: () -> Unit,
    onDismissBook: () -> Unit,
    onDismiss: () -> Unit
) {
    val isDark = LocalIsDarkGlass.current
    val accent = LocalAppTheme.current.accent

    LiquidGlassBottomSheet(
        visible = visible,
        title = "《$bookTitle》",
        subtitle = "想对这本书做什么？",
        onDismiss = onDismiss
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedRectangle(16.dp))
                    .background(accent)
                    .clickable(onClick = onSearchDownload)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(Icons.Outlined.Search, null, tint = Color.White, modifier = Modifier.size(18.dp))
                Column {
                    Text("搜书下载", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                    Text("优先通过 Z-Library / 书源检索校验", fontSize = 11.5.sp, color = Color.White.copy(alpha = 0.85f))
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedRectangle(16.dp))
                    .background(if (isDark) Color.White.copy(alpha = 0.07f) else Color.Black.copy(alpha = 0.04f))
                    .clickable(onClick = onFindSimilar)
                    .padding(horizontal = 16.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(Icons.Rounded.AutoAwesome, null, tint = accent, modifier = Modifier.size(18.dp))
                Column {
                    Text("找相似的", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (isDark) Color(0xFFF0F4FC) else Color(0xFF1A2232))
                    Text("以这本为起点继续往深里推荐", fontSize = 11.5.sp, color = Color.Gray)
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedRectangle(16.dp))
                    .background(if (isDark) Color.White.copy(alpha = 0.05f) else Color.Black.copy(alpha = 0.03f))
                    .clickable(onClick = onDismissBook)
                    .padding(horizontal = 16.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(Icons.Outlined.VisibilityOff, null, tint = Color(0xFF9CA3AF), modifier = Modifier.size(18.dp))
                Column {
                    Text("看过 / 不感兴趣", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = if (isDark) Color(0xFFD1D9E6) else Color(0xFF475569))
                    Text("记入避雷记忆，小荟以后不再推荐", fontSize = 11.5.sp, color = Color.Gray)
                }
            }
        }
    }
}

@Composable
fun ReadingTasteProfileSheet(
    visible: Boolean,
    profile: ReadingTasteProfile?,
    shelfBooks: List<BookItem>,
    dismissedTitles: List<String>,
    excludedBookIds: List<String>,
    onToggleExcludeBook: (String) -> Unit,
    onRestoreDismissed: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val isDark = LocalIsDarkGlass.current
    val accent = LocalAppTheme.current.accent

    LiquidGlassBottomSheet(
        visible = visible,
        title = "我的阅读画像",
        subtitle = "小荟根据以下信息推荐，点书名可排除干扰项",
        onDismiss = onDismiss
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (profile != null && profile.avgDailyMinutes > 0) {
                Text(
                    text = "近期节奏：日均约 ${profile.avgDailyMinutes} 分钟",
                    fontSize = 12.5.sp,
                    color = accent,
                    fontWeight = FontWeight.Medium
                )
            }

            if (shelfBooks.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("参考藏书（点击可停用/恢复）", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color.Gray)
                    shelfBooks.take(10).forEach { bk ->
                        val excluded = bk.id in excludedBookIds
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedRectangle(12.dp))
                                .background(if (isDark) Color.White.copy(alpha = 0.055f) else Color.Black.copy(alpha = 0.032f))
                                .clickable { onToggleExcludeBook(bk.id) }
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "《${bk.title}》 · ${(bk.progress * 100).toInt()}%",
                                fontSize = 12.5.sp,
                                color = if (excluded) Color.Gray else if (isDark) Color(0xFFE6EEF9) else Color(0xFF1F2736),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = if (excluded) "已排除" else "参考中",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (excluded) Color.Gray else accent
                            )
                        }
                    }
                }
            }

            if (profile != null && profile.highlightSamples.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("参考划线偏好", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color.Gray)
                    profile.highlightSamples.take(3).forEach { q ->
                        Text(
                            text = "「$q」",
                            fontSize = 12.sp,
                            color = if (isDark) Color(0xFFCBD5E1) else Color(0xFF475569),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (dismissedTitles.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("已避雷书名（点击恢复推荐）", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color.Gray)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        dismissedTitles.forEach { t ->
                            Text(
                                text = "《$t》 ×",
                                fontSize = 11.5.sp,
                                color = Color.Gray,
                                modifier = Modifier
                                    .clip(Capsule())
                                    .background(if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f))
                                    .clickable { onRestoreDismissed(t) }
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickSourceBannerCard(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    accent: Color,
    isDark: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .liquidGlassSurface(
                isDark = isDark,
                shape = RoundedRectangle(18.dp),
                blurDp = 16.dp
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(Capsule())
                .background(accent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(19.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                color = if (isDark) Color(0xFFF1F5FC) else Color(0xFF192232)
            )
            Text(
                text = subtitle,
                fontSize = 10.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (isDark) Color(0xFF90A0BA) else Color(0xFF667388)
            )
        }
    }
}

/**
 * 榜单书籍详情与 AI 零剧透导读卡弹层（规格 4.2 & 4.5）
 */
@Composable
fun RankZeroSpoilerSheet(
    visible: Boolean,
    entry: RankBookEntry?,
    guide: RankZeroSpoilerGuide?,
    isLoadingGuide: Boolean,
    errorText: String?,
    searchSourceLabel: String = "小明书库",
    onRetryGuide: () -> Unit,
    onSearchInAnnas: (String) -> Unit,
    onDismiss: () -> Unit
) {
    if (entry == null) return
    val isDark = LocalIsDarkGlass.current
    val context = LocalContext.current

    LiquidGlassBottomSheet(
        visible = visible,
        title = entry.title,
        subtitle = "${entry.author} · ${entry.sourceGroup}「${entry.category}」第 ${entry.rank} 名",
        onDismiss = onDismiss,
        bottomBar = {
            AiPillActionButton(
                text = "在 $searchSourceLabel 搜索并下载《${entry.title}》",
                isPrimary = true,
                fillWidth = true,
                onClick = {
                    runCatching {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("bookTitle", entry.title))
                    }
                    onDismiss()
                    onSearchInAnnas(entry.title)
                }
            )
        }
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = LocalAppTheme.current.accent,
                    modifier = Modifier.size(17.dp)
                )
                Text(
                    text = "AI 零剧透导读卡（严禁剧透结局与反转）",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = LocalAppTheme.current.accent
                )
            }

            when {
                isLoadingGuide -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(vertical = 18.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.2.dp)
                        Text("正在生成零剧透导读…", fontSize = 13.5.sp, color = Color.Gray)
                    }
                }
                guide != null -> {
                    ZeroSpoilerBlock(guide.aboutTitle, guide.about, isDark)
                    ZeroSpoilerBlock(guide.vibeTitle, guide.vibe, isDark)
                }
                errorText != null -> {
                    Text(errorText, fontSize = 13.sp, color = Color(0xFFEF4444))
                    AiPillActionButton("重试生成导读", isPrimary = false, onClick = onRetryGuide)
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedRectangle(14.dp))
                    .background(if (isDark) Color.White.copy(alpha = 0.05f) else Color.Black.copy(alpha = 0.035f))
                    .padding(13.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text("出版原始简介", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color.Gray)
                Text(
                    text = entry.intro,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = if (isDark) Color(0xFFCBD6EA) else Color(0xFF3E4B63)
                )
            }
        }
    }
}

@Composable
private fun ZeroSpoilerBlock(title: String, body: String, isDark: Boolean) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedRectangle(16.dp))
            .background(if (isDark) Color(0xFF22365E).copy(alpha = 0.42f) else Color(0xFFEBF1FD))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = title,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = if (isDark) Color(0xFFF3F7FF) else Color(0xFF172238)
        )
        Text(
            text = body,
            fontSize = 13.5.sp,
            lineHeight = 20.sp,
            color = if (isDark) Color(0xFFD6E2F5) else Color(0xFF2B3952)
        )
    }
}

/**
 * 内置多源搜书浏览器弹层：
 * - 支持小明书库（首选）/ 夸克盘搜 / 安妮备选镜像 / Z-Library
 * - 支持自动复制书名、填入网页搜索框并触发搜索
 * - 格式筛选（EPUB / PDF / MOBI / AZW3 / TXT / FB2）与语言筛选（中文 / English / 全部）
 * - 搜索历史快捷胶囊
 * - WebView 下载拦截器自动下载并经 SHA-256 去重解析入库！
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun AnnasArchiveBrowserSheet(
    visible: Boolean,
    initialQuery: String,
    initialSource: String = "annas",
    autoFallbackFromZlib: Boolean = false,
    discoverService: DiscoverAndQuarkService?,
    searchHistory: List<String>,
    onRecordSearchQuery: (String) -> Unit,
    onInterceptDownloadUrl: (url: String, cookie: String?, ua: String?, referer: String?, suggestedName: String?) -> Unit,
    onShowToast: (String, ToastLevel) -> Unit = { _, _ -> },
    onSwitchToZLibrary: (String) -> Unit = {},
    onDismiss: () -> Unit
) {
    val isDark = LocalIsDarkGlass.current
    val scope = rememberCoroutineScope()

    var activeSource by remember(initialSource, visible) { mutableStateOf(initialSource) }
    var query by remember(initialQuery, visible) { mutableStateOf(initialQuery) }
    var formatFilter by remember { mutableStateOf("") }
    var langFilter by remember { mutableStateOf("") }
    var mirrors by remember {
        mutableStateOf(
            DiscoverAndQuarkService.ANNAS_MIRRORS.map {
                DiscoverAndQuarkService.MirrorSpeedResult(it.first, it.second, -1L, true)
            }
        )
    }
    var activeMirrorBase by remember { mutableStateOf(DiscoverAndQuarkService.ANNAS_MIRRORS.first().second) }
    var isProbing by remember { mutableStateOf(false) }
    var targetUrl by remember(initialSource, initialQuery, visible) {
        mutableStateOf(
            if (!visible) "" else when (initialSource) {
                "xmtx" -> DiscoverAndQuarkService.XMTX_BOOK_URL
                "pansou" -> DiscoverAndQuarkService.PANSOU_QUARK_SEARCH_URL
                else -> discoverService?.buildWebSearchUrl(
                    initialSource,
                    DiscoverAndQuarkService.ANNAS_MIRRORS.first().second,
                    initialQuery,
                    "",
                    ""
                ) ?: DiscoverAndQuarkService.BOOK_SEARCH_SITES.firstOrNull { it.id == initialSource }?.homeUrl.orEmpty()
            }
        )
    }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var loadProgress by remember(visible) { mutableStateOf(0) }
    var canGoBack by remember(visible) { mutableStateOf(false) }
    var didAutoFallback by remember(visible, initialQuery) { mutableStateOf(false) }
    // 记录已自动填入搜索框并提交过的 (source|query)，避免搜索结果页重复触发导致死循环
    var lastAutoSubmittedKey by remember(visible, initialQuery) { mutableStateOf("") }
    val latestSource by rememberUpdatedState(activeSource)
    val latestQuery by rememberUpdatedState(query)

    fun loadIfDifferent(url: String) {
        val wv = webViewRef ?: return
        val cur = wv.url.orEmpty()
        if (cur.isBlank() || cur.trimEnd('/') != url.trimEnd('/')) {
            wv.loadUrl(url)
        }
    }

    fun injectAutoFillAndSearch(view: WebView?, pageUrl: String?, source: String, rawQuery: String) {
        if (view == null) return
        val q = rawQuery.trim()
        if (q.isBlank()) return
        val urlLower = pageUrl.orEmpty().lowercase()
        val alreadyOnResultPage =
            urlLower.contains("/search?") ||
                urlLower.contains("?q=") ||
                urlLower.contains("&q=") ||
                urlLower.contains("?s=") ||
                urlLower.contains("&s=") ||
                urlLower.contains("?query=") ||
                urlLower.contains("&query=") ||
                urlLower.contains("?req=") ||
                urlLower.contains("&req=") ||
                urlLower.contains("?kw=") ||
                urlLower.contains("&kw=") ||
                urlLower.contains("?keyword=") ||
                urlLower.contains("/s/")
        if (alreadyOnResultPage) {
            if (source == "xmtx") {
                val clickBooksTabJs = """
                    (function() {
                      var urlKey = location.href;
                      if (window.__shuhuiBookTabUrl === urlKey) return;
                      var tries = 0;
                      function clickBookTab() {
                        tries++;
                        var els = document.querySelectorAll('button, a, [role="tab"]');
                        for (var i = 0; i < els.length; i++) {
                          var el = els[i];
                          if (el.closest('header') || el.closest('nav')) continue;
                          var txt = (el.textContent || '').replace(/\s+/g, ' ').trim();
                          if (/^书籍(?:\s*\d+)?$/.test(txt)) {
                            window.__shuhuiBookTabUrl = urlKey;
                            el.click();
                            return true;
                          }
                        }
                        if (tries < 12) setTimeout(clickBookTab, 250);
                        return false;
                      }
                      setTimeout(clickBookTab, 180);
                    })();
                """.trimIndent()
                runCatching { view.evaluateJavascript(clickBooksTabJs, null) }
            }
            return
        }

        val key = "$source|$q"
        if (lastAutoSubmittedKey == key) return
        lastAutoSubmittedKey = key

        val qJson = org.json.JSONObject.quote(q)
        val js = """
            (function() {
              var q = $qJson;
              var tries = 0;
              function tryFillAndSubmit() {
                tries++;
                var selectors = [
                  '#SearchWord',
                  '#jd-nav-search input[name="q"]',
                  'input[type="search"]',
                  'input[name="q"]',
                  'input[name="s"]',
                  'input[name="req"]',
                  'input[name="kw"]',
                  'input[name="keyword"]',
                  'input[name="search"]',
                  'input[placeholder*="搜索"]',
                  'input[placeholder*="Search"]',
                  'form[role="search"] input'
                ];
                var input = null;
                for (var i = 0; i < selectors.length; i++) {
                  var el = document.querySelector(selectors[i]);
                  if (el && el.offsetParent !== null && !el.disabled && !el.readOnly) {
                    input = el;
                    break;
                  }
                }
                if (!input) {
                  if (tries < 15) setTimeout(tryFillAndSubmit, 250);
                  return false;
                }
                try {
                  input.focus();
                  var setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;
                  if (setter) {
                    setter.call(input, q);
                  } else {
                    input.value = q;
                  }
                  input.dispatchEvent(new Event('input', { bubbles: true }));
                  input.dispatchEvent(new Event('change', { bubbles: true }));
                } catch (e) {
                  input.value = q;
                }
                setTimeout(function() {
                  var form = input.form || input.closest('form');
                  var btn = document.getElementById('SearchButton') || (form ? (form.querySelector('button[type="submit"], input[type="submit"], button[aria-label*="搜"], button[aria-label*="Search"]') || form.querySelector('button')) : null);
                  if (btn) {
                    btn.click();
                  } else if (form) {
                    if (form.requestSubmit) form.requestSubmit(); else form.submit();
                  } else {
                    input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true }));
                    input.dispatchEvent(new KeyboardEvent('keypress', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true }));
                    input.dispatchEvent(new KeyboardEvent('keyup', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true }));
                  }
                }, 180);
                return true;
              }
              tryFillAndSubmit();
            })();
        """.trimIndent()
        view.evaluateJavascript(js, null)
    }

    fun switchToFastestAnnasMirror() {
        val svc = discoverService ?: return
        scope.launch {
            isProbing = true
            val cachedFastest = mirrors.firstOrNull { it.reachable && it.latencyMs >= 0 }?.baseUrl
            val fastest = if (cachedFastest != null) {
                cachedFastest
            } else {
                val results = svc.probeAnnasMirrors()
                mirrors = results
                results.firstOrNull { it.reachable }?.baseUrl ?: activeMirrorBase
            }
            activeMirrorBase = fastest
            isProbing = false
            activeSource = "annas"
            val u = svc.buildAnnasSearchUrl(fastest, query, formatFilter, langFilter)
            targetUrl = u
            webViewRef?.loadUrl(u)
            onShowToast("已更换至最快安妮镜像：$fastest", ToastLevel.INFO)
        }
    }

    // 打开时自动并发探测五条镜像速度；若从榜单点击「搜索」进入 Z-Library，同步检测 Z-Library 连通性，不可达则自动降级为夸克盘搜
    LaunchedEffect(visible, activeSource) {
        if (!visible) return@LaunchedEffect
        val svc = discoverService ?: return@LaunchedEffect
        if (activeSource == "annas") {
            isProbing = true
            val results = svc.probeAnnasMirrors()
            mirrors = results
            val fastest = results.firstOrNull { it.reachable }?.baseUrl ?: activeMirrorBase
            activeMirrorBase = fastest
            isProbing = false
            val u = svc.buildWebSearchUrl("annas", fastest, query, formatFilter, langFilter)
            targetUrl = u
            webViewRef?.loadUrl(u)
        } else if (activeSource == "zlibrary" && autoFallbackFromZlib && !didAutoFallback) {
            val u = svc.buildWebSearchUrl("zlibrary", activeMirrorBase, query, formatFilter, langFilter)
            targetUrl = u
            webViewRef?.loadUrl(u)
            coroutineScope {
                val zlibDeferred = async { svc.resolveFastestZlibraryUrl() }
                val annasDeferred = async { svc.probeAnnasMirrors() }
                val annasResults = annasDeferred.await()
                mirrors = annasResults
                annasResults.firstOrNull { it.reachable }?.let { activeMirrorBase = it.baseUrl }

                val reachableZlib = zlibDeferred.await()
                if (reachableZlib != null && activeSource == "zlibrary") {
                    val liveZlibUrl = svc.buildWebSearchUrl("zlibrary", reachableZlib, query, formatFilter, langFilter)
                    targetUrl = liveZlibUrl
                    webViewRef?.loadUrl(liveZlibUrl)
                } else if (reachableZlib == null && activeSource == "zlibrary" && !didAutoFallback) {
                    didAutoFallback = true
                    activeSource = "pansou"
                    val pansouUrl = DiscoverAndQuarkService.PANSOU_QUARK_SEARCH_URL
                    targetUrl = pansouUrl
                    webViewRef?.loadUrl(pansouUrl)
                    onShowToast("Z-Library 暂不可达，已切换夸克网盘搜书（书名已复制）", ToastLevel.WARN)
                }
            }
        } else if (activeSource == "xmtx") {
            // 小明书库：先打开书库主页 /book，页面加载完成后自动将书名填入站内搜索框并触发搜索
            val entryUrl = if (query.isNotBlank() && autoFallbackFromZlib) {
                DiscoverAndQuarkService.XMTX_BOOK_URL
            } else {
                svc.buildWebSearchUrl("xmtx", activeMirrorBase, query, formatFilter, langFilter)
            }
            targetUrl = entryUrl
            loadIfDifferent(entryUrl)
        } else {
            val u = svc.buildWebSearchUrl(activeSource, activeMirrorBase, query, formatFilter, langFilter)
            targetUrl = u
            loadIfDifferent(u)
        }
        if (query.isNotBlank()) onRecordSearchQuery(query)
    }

    val curSiteMeta = remember(activeSource) {
        DiscoverAndQuarkService.BOOK_SEARCH_SITES.firstOrNull { it.id == activeSource }
    }
    val sheetTitle = when {
        curSiteMeta != null -> curSiteMeta.name
        activeSource == "pansou" -> "夸克网盘搜书 (Pansou)"
        else -> "网页搜书"
    }
    val sheetSubtitle = when {
        activeSource == "xmtx" -> null
        activeSource == "pansou" -> "网盘搜索 ${DiscoverAndQuarkService.PANSOU_QUARK_SEARCH_URL} · 支持自动填入搜索"
        curSiteMeta != null -> {
            val netTag = if (curSiteMeta.needsProxy) "需代理" else "国内直连"
            "$netTag · ${curSiteMeta.description}"
        }
        else -> null
    }

    LiquidGlassBottomSheet(
        visible = visible,
        title = sheetTitle,
        subtitle = sheetSubtitle,
        fullHeightFraction = 0.94f,
        scrollableBody = false,
        solidContainerForWebView = true,
        onDismiss = onDismiss,
        headerTrailing = {
            val openExtCtx = LocalContext.current
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (canGoBack) {
                    GlassIslandIconButton(
                        icon = Icons.Outlined.ArrowBackIosNew,
                        contentDescription = "网页返回上一页",
                        onClick = { webViewRef?.goBack() }
                    )
                }
                GlassIslandIconButton(
                    icon = Icons.Outlined.OpenInBrowser,
                    contentDescription = "在系统浏览器中打开",
                    onClick = {
                        val openUrl = webViewRef?.url?.takeIf { it.startsWith("http") }
                            ?: targetUrl.takeIf { it.startsWith("http") }
                            ?: DiscoverAndQuarkService.XMTX_BOOK_URL
                        runCatching {
                            val intent = android.content.Intent(
                                android.content.Intent.ACTION_VIEW,
                                android.net.Uri.parse(openUrl)
                            )
                            openExtCtx.startActivity(intent)
                        }.onFailure {
                            onShowToast("无法唤起系统浏览器", ToastLevel.WARN)
                        }
                    }
                )
                GlassIslandIconButton(
                    icon = Icons.Outlined.Refresh,
                    contentDescription = "刷新网页",
                    onClick = { webViewRef?.reload() }
                )
                if (activeSource == "annas") {
                    GlassIslandIconButton(
                        icon = Icons.Outlined.Speed,
                        contentDescription = "重新测速切线",
                        onClick = {
                            val svc = discoverService ?: return@GlassIslandIconButton
                            scope.launch {
                                isProbing = true
                                val results = svc.probeAnnasMirrors()
                                mirrors = results
                                results.firstOrNull { it.reachable }?.let { best ->
                                    activeMirrorBase = best.baseUrl
                                    val next = svc.buildAnnasSearchUrl(best.baseUrl, query, formatFilter, langFilter)
                                    targetUrl = next
                                    webViewRef?.loadUrl(next)
                                }
                                isProbing = false
                            }
                        }
                    )
                }
            }
        }
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // 书库站点快速切换栏（首位直达 Z-Library 原生书库 + 国内直连 + 需代理，右侧渐隐暗示可滑动）
            val siteFadeBg = if (isDark) LocalAppTheme.current.glassBody.copy(alpha = 0.96f) else Color(0xFFFAF8F4)
            Box(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(start = 16.dp, end = 34.dp, top = 4.dp, bottom = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .clip(Capsule())
                            .background(LocalAppTheme.current.accent.copy(alpha = if (isDark) 0.24f else 0.14f))
                            .border(
                                0.75.dp,
                                LocalAppTheme.current.accent.copy(alpha = 0.45f),
                                Capsule()
                            )
                            .clickable { onSwitchToZLibrary(query.trim()) }
                            .padding(horizontal = 11.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = "Z-Library",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = LocalAppTheme.current.accent,
                            maxLines = 1
                        )
                    }
                    DiscoverAndQuarkService.WEB_BOOK_SEARCH_SITES.forEach { site ->
                        val sel = site.id == activeSource
                        val accent = LocalAppTheme.current.accent
                        Box(
                            modifier = Modifier
                                .clip(Capsule())
                                .background(
                                    if (sel) accent
                                    else if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f)
                                )
                                .clickable {
                                    activeSource = site.id
                                    lastAutoSubmittedKey = ""
                                    val u = discoverService?.buildWebSearchUrl(site.id, activeMirrorBase, query, formatFilter, langFilter)
                                        ?: site.homeUrl
                                    targetUrl = u
                                    webViewRef?.loadUrl(u)
                                }
                                .padding(horizontal = 11.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = if (site.needsProxy) "${site.shortLabel} · 代理" else site.shortLabel,
                                fontSize = 11.5.sp,
                                fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (sel) Color.White else if (isDark) Color(0xFFD5E0F2) else Color(0xFF2A3448),
                                maxLines = 1
                            )
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .width(28.dp)
                        .height(34.dp)
                        .background(
                            Brush.horizontalGradient(
                                colors = listOf(Color.Transparent, siteFadeBg)
                            )
                        )
                )
            }

            // 统一搜索动作（供按钮、键盘搜索键、历史词共用）
            val performSearch: (String) -> Unit = { rawQ ->
                val cleanQ = rawQ.trim()
                query = cleanQ
                onRecordSearchQuery(cleanQ)
                lastAutoSubmittedKey = ""
                if (activeSource == "pansou") {
                    val u = DiscoverAndQuarkService.PANSOU_QUARK_SEARCH_URL
                    targetUrl = u
                    val cur = webViewRef?.url.orEmpty()
                    if (cur.contains("pansou.de")) {
                        injectAutoFillAndSearch(webViewRef, cur, activeSource, cleanQ)
                    } else {
                        webViewRef?.loadUrl(u)
                    }
                } else {
                    val u = discoverService?.buildWebSearchUrl(activeSource, activeMirrorBase, cleanQ, formatFilter, langFilter)
                    if (u != null) {
                        targetUrl = u
                        webViewRef?.loadUrl(u)
                    }
                }
            }

            // 搜索栏
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("输入书名 / 作者 / ISBN 搜索…", fontSize = 13.sp) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { performSearch(query) }),
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "清空搜索词",
                                modifier = Modifier
                                    .size(18.dp)
                                    .clickable { query = "" }
                            )
                        }
                    },
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.04f),
                        unfocusedContainerColor = if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.04f),
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .clip(Capsule())
                )
                AiPillActionButton("搜索", isPrimary = true, onClick = { performSearch(query) })
            }

            // 直接展示搜索结果，不再显示格式/语言筛选标签

            // 搜索历史胶囊（统一单色矢量图标，替代彩色系统 Emoji）
            if (searchHistory.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    searchHistory.take(8).forEach { hist ->
                        Row(
                            modifier = Modifier
                                .clip(Capsule())
                                .background(if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.045f))
                                .clickable { performSearch(hist) }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.History,
                                contentDescription = null,
                                tint = Color.Gray,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = hist,
                                fontSize = 11.5.sp,
                                color = if (isDark) Color(0xFFD5E0F2) else Color(0xFF334054),
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            // 网页加载进度条
            if (loadProgress in 1..99) {
                LinearProgressIndicator(
                    progress = { loadProgress / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                )
            }

            // 内嵌 WebView（带电子书链接嗅探与 DownloadListener 下载自动入库拦截）
            val startUrl = targetUrl.ifBlank {
                when (activeSource) {
                    "xmtx" -> DiscoverAndQuarkService.XMTX_BOOK_URL
                    "pansou" -> DiscoverAndQuarkService.PANSOU_QUARK_SEARCH_URL
                    else -> curSiteMeta?.homeUrl ?: activeMirrorBase
                }
            }
            if (androidx.compose.ui.platform.LocalInspectionMode.current) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp)
                        .clip(RoundedRectangle(18.dp))
                        .background(if (isDark) Color.White.copy(alpha = 0.05f) else Color.Black.copy(alpha = 0.04f))
                        .border(0.75.dp, if (isDark) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.08f), RoundedRectangle(18.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(24.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.TravelExplore,
                            contentDescription = null,
                            tint = LocalAppTheme.current.accent,
                            modifier = Modifier.size(34.dp)
                        )
                        Text(
                            text = "内嵌网页搜书区（预览占位）",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isDark) Color(0xFFEEF3FC) else Color(0xFF1B2333)
                        )
                        Text(
                            text = "真机将直连：$startUrl\n并自动把「$query」填入站内搜索框",
                            fontSize = 12.sp,
                            color = Color.Gray
                        )
                    }
                }
            } else Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(top = 6.dp)
                    .background(if (isDark) Color(0xFF12161E) else Color.White)
            ) {
                AndroidView(
                    factory = { ctx ->
                        WebView(ctx).apply {
                            webViewRef = this
                            setBackgroundColor(if (isDark) 0xFF12161E.toInt() else android.graphics.Color.WHITE)
                            settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true
                        settings.textZoom = 100
                        settings.setSupportZoom(true)
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                        settings.userAgentString = DiscoverAndQuarkService.DESKTOP_UA
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                loadProgress = newProgress
                                canGoBack = view?.canGoBack() == true
                            }
                        }

                        setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
                            val ck = CookieManager.getInstance().getCookie(url)
                            val suggested = runCatching {
                                android.webkit.URLUtil.guessFileName(url, contentDisposition, mimeType)
                            }.getOrNull()?.takeIf { it.isNotBlank() }
                            onInterceptDownloadUrl(url, ck, userAgent, this.url, suggested)
                        }

                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                val u = request?.url?.toString() ?: return false
                                val pathLower = u.substringBefore('?').lowercase()
                                val directBookExts = listOf(".epub", ".mobi", ".azw3", ".azw", ".pdf", ".txt", ".fb2", ".cbz", ".docx")
                                if (directBookExts.any { pathLower.endsWith(it) }) {
                                    val ck = CookieManager.getInstance().getCookie(u)
                                    onInterceptDownloadUrl(u, ck, settings.userAgentString, view?.url, pathLower.substringAfterLast('/'))
                                    return true
                                }
                                return false
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                injectWebViewCompatCss(view)
                                val src = latestSource
                                if (src == "xmtx" || src == "pansou") {
                                    injectAutoFillAndSearch(view, url, src, latestQuery)
                                }
                            }

                            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                                super.doUpdateVisitedHistory(view, url, isReload)
                                canGoBack = view?.canGoBack() == true
                                injectWebViewCompatCss(view)
                                val src = latestSource
                                if (src == "xmtx" || src == "pansou") {
                                    injectAutoFillAndSearch(view, url, src, latestQuery)
                                }
                            }

                            override fun onReceivedError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                error: WebResourceError?
                            ) {
                                super.onReceivedError(view, request, error)
                                val src = latestSource
                                if (request?.isForMainFrame == true && (src == "zlibrary" || src == "xmtx") && autoFallbackFromZlib && !didAutoFallback) {
                                    didAutoFallback = true
                                    lastAutoSubmittedKey = ""
                                    activeSource = "pansou"
                                    val pansouUrl = DiscoverAndQuarkService.PANSOU_QUARK_SEARCH_URL
                                    targetUrl = pansouUrl
                                    view?.loadUrl(pansouUrl)
                                    val name = if (src == "xmtx") "小明书库" else "Z-Library"
                                    onShowToast("$name 页面加载失败，已自动切换为夸克网盘搜书", ToastLevel.WARN)
                                }
                            }

                            override fun onReceivedHttpError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                errorResponse: WebResourceResponse?
                            ) {
                                super.onReceivedHttpError(view, request, errorResponse)
                                val code = errorResponse?.statusCode ?: 0
                                val src = latestSource
                                if (request?.isForMainFrame == true && code >= 400 && (src == "zlibrary" || (src == "xmtx" && code >= 500)) && autoFallbackFromZlib && !didAutoFallback) {
                                    didAutoFallback = true
                                    lastAutoSubmittedKey = ""
                                    activeSource = "pansou"
                                    val pansouUrl = DiscoverAndQuarkService.PANSOU_QUARK_SEARCH_URL
                                    targetUrl = pansouUrl
                                    view?.loadUrl(pansouUrl)
                                    val name = if (src == "xmtx") "小明书库" else "Z-Library"
                                    onShowToast("$name 返回异常 ($code)，已自动切换为夸克网盘搜书", ToastLevel.WARN)
                                }
                            }
                        }
                        loadUrl(startUrl)
                    }
                },
                update = { wv ->
                    webViewRef = wv
                    wv.setBackgroundColor(if (isDark) 0xFF12161E.toInt() else android.graphics.Color.WHITE)
                },
                onRelease = { wv ->
                    wv.stopLoading()
                    wv.destroy()
                    if (webViewRef === wv) webViewRef = null
                },
                modifier = Modifier.fillMaxSize()
                )
                androidx.compose.animation.AnimatedVisibility(
                    visible = loadProgress in 0..84,
                    exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(260)),
                    modifier = Modifier.fillMaxSize()
                ) {
                    ShuhuiWalkingLoader(
                        isDark = isDark,
                        progress = loadProgress,
                        statusText = "小荟正在翻找「${curSiteMeta?.shortLabel ?: "书库"}」，请耐心等待",
                        pose = ShuhuiMascotPose.SEARCH
                    )
                }
            }
        }
    }
}

@Composable
internal fun BookSourcesNavSheet(
    visible: Boolean,
    zLibLoggedIn: Boolean,
    onSelectSite: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val isDark = LocalIsDarkGlass.current
    val appTheme = LocalAppTheme.current
    val directSites = remember { DiscoverAndQuarkService.BOOK_SEARCH_SITES.filter { !it.needsProxy } }
    val proxySites = remember { DiscoverAndQuarkService.BOOK_SEARCH_SITES.filter { it.needsProxy } }

    LiquidGlassBottomSheet(
        visible = visible,
        title = "书库与搜书导航",
        subtitle = "精选常用书库 · 国内直连 4 站 + 需代理 5 站",
        onDismiss = onDismiss
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            BookSourceGroupSection(
                header = "国内直连",
                sites = directSites,
                isDark = isDark,
                accent = appTheme.accent,
                zLibLoggedIn = zLibLoggedIn,
                onSelectSite = onSelectSite
            )
            BookSourceGroupSection(
                header = "需代理 / 外文与综合",
                sites = proxySites,
                isDark = isDark,
                accent = appTheme.accent,
                zLibLoggedIn = zLibLoggedIn,
                onSelectSite = onSelectSite
            )
        }
    }
}

@Composable
private fun BookSourceGroupSection(
    header: String,
    sites: List<DiscoverAndQuarkService.BookSearchSite>,
    isDark: Boolean,
    accent: Color,
    zLibLoggedIn: Boolean,
    onSelectSite: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = header,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (isDark) Color(0xFF9EB0CC) else Color(0xFF5D6B82),
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        sites.forEach { site ->
            val isZLib = site.id == "zlibrary"
            val badgeText = if (isZLib && zLibLoggedIn) "已登录" else site.badge
            val badgeColor = when {
                isZLib && zLibLoggedIn -> Color(0xFF16A34A)
                !site.needsProxy -> Color(0xFF16A34A)
                site.badge == "验证" -> Color(0xFFD97706)
                else -> accent
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedRectangle(14.dp))
                    .background(if (isDark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.035f))
                    .border(
                        0.75.dp,
                        if (isDark) Color.White.copy(alpha = 0.09f) else Color.Black.copy(alpha = 0.06f),
                        RoundedRectangle(14.dp)
                    )
                    .clickable { onSelectSite(site.id) }
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = site.name,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isDark) Color(0xFFEEF3FC) else Color(0xFF1B2333)
                        )
                        Box(
                            modifier = Modifier
                                .clip(Capsule())
                                .background(badgeColor.copy(alpha = if (isDark) 0.22f else 0.12f))
                                .padding(horizontal = 7.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = badgeText,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = badgeColor
                            )
                        }
                    }
                    Text(
                        text = site.description,
                        fontSize = 11.5.sp,
                        color = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowForwardIos,
                    contentDescription = null,
                    tint = if (isDark) Color(0xFF6E7F99) else Color(0xFF94A3B8),
                    modifier = Modifier.size(13.dp)
                )
            }
        }
    }
}

internal enum class ShuhuiMascotPose {
    /** 坐姿看书 → 掀页 → 抚平落页（3 帧） */
    READ,
    /** 抱书走路：收脚过渡 ↔ 迈步（2 帧真步态 + 转向镜像） */
    WALK,
    /** 拿放大镜找书：远眺 → 俯身查书 → 翻书（3 帧） */
    SEARCH,
    /** 托腮思考 ↔ 抬头灵光星芒（2 帧） */
    THINK,
    /** 开心雀跃：挥手 → 屈膝蓄力 → 跃起举书（2 帧 + 弹性缩放） */
    HAPPY,
    /** 歪头困惑：摊手 → 小问号 → 轻扶额头（3 帧） */
    PUZZLED,
    /** 安静等书：抱膝小憩 → 伸懒腰 → 捧书招手（3 帧） */
    IDLE
}

@Composable
internal fun ShuhuiMiniMascot(
    sizeDp: androidx.compose.ui.unit.Dp = 26.dp,
    tint: Color = LocalAppTheme.current.accent,
    excited: Boolean = false,
    pose: ShuhuiMascotPose = ShuhuiMascotPose.READ
) {
    val effectivePose = if (excited && pose == ShuhuiMascotPose.READ) ShuhuiMascotPose.HAPPY else pose
    val cycleMs = when (effectivePose) {
        ShuhuiMascotPose.READ -> 2600
        ShuhuiMascotPose.WALK -> 640
        ShuhuiMascotPose.SEARCH -> 2400
        ShuhuiMascotPose.THINK -> 2200
        ShuhuiMascotPose.HAPPY -> 1050
        ShuhuiMascotPose.PUZZLED -> 2600
        ShuhuiMascotPose.IDLE -> 3600
    }
    val inf = rememberInfiniteTransition(label = "shuhuiMini")
    val phase by inf.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(cycleMs, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "miniFramePhase"
    )
    val resId = when (effectivePose) {
        ShuhuiMascotPose.READ -> when {
            phase < 0.56f -> com.shuhui.reader.R.drawable.ic_mascot_read_1
            phase < 0.72f -> com.shuhui.reader.R.drawable.ic_mascot_read_2
            phase < 0.86f -> com.shuhui.reader.R.drawable.ic_mascot_read_3
            else -> com.shuhui.reader.R.drawable.ic_mascot_read_1
        }
        ShuhuiMascotPose.WALK -> if (phase < 0.5f) {
            com.shuhui.reader.R.drawable.ic_mascot_walk_pass
        } else {
            com.shuhui.reader.R.drawable.ic_mascot_walk_stride
        }
        ShuhuiMascotPose.SEARCH -> when {
            phase < 0.35f -> com.shuhui.reader.R.drawable.ic_mascot_search_1
            phase < 0.72f -> com.shuhui.reader.R.drawable.ic_mascot_search_2
            else -> com.shuhui.reader.R.drawable.ic_mascot_search_3
        }
        ShuhuiMascotPose.THINK -> if (phase < 0.52f) {
            com.shuhui.reader.R.drawable.ic_mascot_think_1
        } else {
            com.shuhui.reader.R.drawable.ic_mascot_think_2
        }
        ShuhuiMascotPose.HAPPY -> if (phase < 0.55f) {
            com.shuhui.reader.R.drawable.ic_mascot_happy_1
        } else {
            com.shuhui.reader.R.drawable.ic_mascot_happy_2
        }
        ShuhuiMascotPose.PUZZLED -> when {
            phase < 0.33f -> com.shuhui.reader.R.drawable.ic_mascot_puzzled_1
            phase < 0.70f -> com.shuhui.reader.R.drawable.ic_mascot_puzzled_2
            else -> com.shuhui.reader.R.drawable.ic_mascot_puzzled_3
        }
        ShuhuiMascotPose.IDLE -> when {
            phase < 0.39f -> com.shuhui.reader.R.drawable.ic_mascot_idle_1
            phase < 0.67f -> com.shuhui.reader.R.drawable.ic_mascot_idle_2
            else -> com.shuhui.reader.R.drawable.ic_mascot_idle_3
        }
    }
    // 轻微物理动势（如 HAPPY 起跳前的蓄力微蹲与跃起弹性）
    var microY = 0.dp
    var scaleX = 1f
    var scaleY = 1f
    when (effectivePose) {
        ShuhuiMascotPose.HAPPY -> when {
            phase in 0.40f..0.55f -> {
                microY = 1.5.dp
                scaleX = 1.05f
                scaleY = 0.94f
            }
            phase > 0.55f -> {
                microY = (-3.5).dp
                scaleX = 0.98f
                scaleY = 1.03f
            }
        }
        ShuhuiMascotPose.WALK -> if (phase < 0.5f) microY = (-1.5).dp
        ShuhuiMascotPose.THINK -> if (phase >= 0.52f) microY = (-1.0).dp
        else -> Unit
    }
    val effectiveTint = if (LocalAppTheme.current.isDark &&
        (tint.red * 0.299f + tint.green * 0.587f + tint.blue * 0.114f) < 0.52f
    ) {
        androidx.compose.ui.graphics.lerp(tint, Color(0xFFF2E8DC), 0.58f)
    } else {
        tint
    }
    val bmp = androidx.compose.ui.graphics.ImageBitmap.imageResource(
        id = resId
    )
    val highQualityPainter = remember(bmp) {
        androidx.compose.ui.graphics.painter.BitmapPainter(
            image = bmp,
            filterQuality = androidx.compose.ui.graphics.FilterQuality.High
        )
    }
    androidx.compose.foundation.Image(
        painter = highQualityPainter,
        contentDescription = null,
        colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(effectiveTint),
        modifier = Modifier
            .size(sizeDp)
            .offset(y = microY)
            .graphicsLayer {
                this.scaleX = scaleX
                this.scaleY = scaleY
            }
    )
}

@Composable
internal fun ShuhuiWalkingLoader(
    isDark: Boolean,
    progress: Int,
    statusText: String = "小荟正在找书，请耐心等待",
    pose: ShuhuiMascotPose = ShuhuiMascotPose.WALK
) {
    val rawAccent = LocalAppTheme.current.accent
    val accentLum = rawAccent.red * 0.299f + rawAccent.green * 0.587f + rawAccent.blue * 0.114f
    val accent = if (isDark && accentLum < 0.60f) {
        androidx.compose.ui.graphics.lerp(rawAccent, Color(0xFFF2E8DC), 0.64f)
    } else {
        rawAccent
    }
    val bgColor = if (isDark) Color(0xFF12161E) else Color.White
    val textColor = if (isDark) Color(0xFFD6E0F2) else Color(0xFF283448)
    val subColor = if (isDark) Color(0xFF8EA0BE) else Color(0xFF6B788E)
    val trackColor = if (isDark) Color.White.copy(alpha = 0.18f) else accent.copy(alpha = 0.18f)

    val inf = rememberInfiniteTransition(label = "shuhuiWalk")
    val walkPhase by inf.animateFloat(
        initialValue = 0f,
        targetValue = 2f,
        animationSpec = infiniteRepeatable(
            animation = tween(if (pose == ShuhuiMascotPose.SEARCH) 4200 else 3200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "walkPhase"
    )
    val stepPhase by inf.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(360, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "stepPhase"
    )
    val dotPhase by inf.animateFloat(
        initialValue = 0f,
        targetValue = 4f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "dotPhase"
    )

    val goingRight = walkPhase <= 1f
    val normalizedX = if (goingRight) walkPhase else (2f - walkPhase)
    val walkOffsetX = when (pose) {
        ShuhuiMascotPose.WALK -> (-56f + normalizedX * 112f).dp
        ShuhuiMascotPose.SEARCH -> (-22f + normalizedX * 44f).dp
        else -> 0.dp
    }
    val shadowScale = when (pose) {
        ShuhuiMascotPose.WALK -> 1f - stepPhase * 0.22f
        ShuhuiMascotPose.SEARCH -> 0.94f
        else -> 1f
    }
    val dots = ".".repeat(dotPhase.toInt().coerceIn(0, 3))

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bgColor),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(horizontal = 32.dp)
        ) {
            Box(
                modifier = Modifier
                    .width(196.dp)
                    .height(98.dp),
                contentAlignment = Alignment.BottomCenter
            ) {
                if (pose == ShuhuiMascotPose.WALK || pose == ShuhuiMascotPose.SEARCH) {
                    // 脚下虚线书路
                    androidx.compose.foundation.Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .align(Alignment.BottomCenter)
                    ) {
                        val dash = 12f
                        val gap = 10f
                        var x = 8f
                        val y = size.height * 0.55f
                        while (x < size.width - 8f) {
                            drawLine(
                                color = trackColor,
                                start = androidx.compose.ui.geometry.Offset(x, y),
                                end = androidx.compose.ui.geometry.Offset((x + dash).coerceAtMost(size.width - 8f), y),
                                strokeWidth = 3f,
                                cap = androidx.compose.ui.graphics.StrokeCap.Round
                            )
                            x += dash + gap
                        }
                    }
                }
                // 脚下柔和接地小影子
                Box(
                    modifier = Modifier
                        .offset(x = walkOffsetX, y = (-2).dp)
                        .width(if (pose == ShuhuiMascotPose.WALK || pose == ShuhuiMascotPose.SEARCH) 26.dp else 44.dp)
                        .height(4.dp)
                        .graphicsLayer {
                            scaleX = shadowScale
                            alpha = 0.16f * shadowScale
                        }
                        .clip(Capsule())
                        .background(if (isDark) Color.White else accent)
                )
                if (pose == ShuhuiMascotPose.WALK) {
                    val isPassing = stepPhase >= 0.5f
                    val walkResId = if (isPassing) {
                        com.shuhui.reader.R.drawable.ic_mascot_walk_pass
                    } else {
                        com.shuhui.reader.R.drawable.ic_mascot_walk_stride
                    }
                    val strideLiftY = if (isPassing) (-2.0f).dp else 0.dp
                    val walkBmp = androidx.compose.ui.graphics.ImageBitmap.imageResource(id = walkResId)
                    val walkPainter = remember(walkBmp) {
                        androidx.compose.ui.graphics.painter.BitmapPainter(
                            image = walkBmp,
                            filterQuality = androidx.compose.ui.graphics.FilterQuality.High
                        )
                    }
                    androidx.compose.foundation.Image(
                        painter = walkPainter,
                        contentDescription = null,
                        colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(accent),
                        modifier = Modifier
                            .size(82.dp)
                            .offset(x = walkOffsetX, y = 0.dp + strideLiftY)
                            .graphicsLayer { scaleX = if (goingRight) 1f else -1f }
                    )
                } else {
                    Box(
                        modifier = Modifier.offset(
                            x = walkOffsetX,
                            y = if (pose == ShuhuiMascotPose.SEARCH) 1.dp else 0.dp
                        )
                    ) {
                        ShuhuiMiniMascot(
                            sizeDp = if (pose == ShuhuiMascotPose.SEARCH) 82.dp else 74.dp,
                            tint = accent,
                            pose = pose
                        )
                    }
                }
            }

            Text(
                text = "$statusText$dots",
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = textColor
            )
            if (progress in 1..99) {
                Text(
                    text = "已加载 $progress%",
                    fontSize = 11.5.sp,
                    color = subColor
                )
            }
        }
    }
}

internal fun injectWebViewCompatCss(view: WebView?) {
    view ?: return
    val js = """
        (function(){
          if (!window.__shuhuiReducedMotionPatched && typeof window.matchMedia === 'function') {
            var origMM = window.matchMedia.bind(window);
            window.matchMedia = function(q) {
              if (typeof q === 'string' && q.indexOf('prefers-reduced-motion') !== -1 && q.indexOf('reduce') !== -1) {
                return {
                  matches: true,
                  media: q,
                  onchange: null,
                  addListener: function() {},
                  removeListener: function() {},
                  addEventListener: function() {},
                  removeEventListener: function() {},
                  dispatchEvent: function() { return false; }
                };
              }
              return origMM(q);
            };
            window.__shuhuiReducedMotionPatched = true;
          }
          function applyCompatCss() {
            var old = document.getElementById('shuhui-webview-compat');
            if (old) old.remove();
            var s = document.createElement('style');
            s.id = 'shuhui-webview-compat';
            s.textContent =
              '*, *::before, *::after { -webkit-backdrop-filter: none !important; backdrop-filter: none !important; }' +
              '.pan-modal-backdrop, .pub-modal-backdrop, .auth-modal-mask, .jd-modal-mask { isolation: auto !important; overflow-y: auto !important; align-items: flex-start !important; }' +
              '.pan-modal, .pub-modal, .auth-modal-box, .jd-modal { overflow: visible !important; max-height: none !important; height: auto !important; margin: auto !important; flex-shrink: 0 !important; transform: none !important; animation: none !important; transition: none !important; }';
            (document.head || document.documentElement).appendChild(s);
          }
          applyCompatCss();
          if (!window.__shuhuiAstroCompatHooked) {
            window.__shuhuiAstroCompatHooked = true;
            document.addEventListener('astro:after-swap', applyCompatCss);
            document.addEventListener('astro:page-load', applyCompatCss);
          }
        })();
    """.trimIndent()
    runCatching { view.evaluateJavascript(js, null) }
}

/**
 * 夸克网盘面板（规格第二章：桌面 UA 登录、Cookie 合并防 403、200 条分页、目录筛选、连续导入、SHA-256 去重、手动 Cookie）
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun QuarkCloudDriveSheet(
    visible: Boolean,
    savedCookie: String,
    discoverService: DiscoverAndQuarkService?,
    isSyncingBackup: Boolean = false,
    backupStatusText: String? = null,
    autoBackupEnabled: Boolean = false,
    autoBackupHour: Int = 22,
    autoBackupMinute: Int = 0,
    lastAutoBackupDate: String = "",
    onUpdateAutoBackupSchedule: (Boolean, Int, Int) -> Unit = { _, _, _ -> },
    onBackupToQuark: (String) -> Unit = {},
    onRestoreFromQuark: (String) -> Unit = {},
    onSaveCookie: (String) -> Unit,
    onBatchImportQuarkFiles: (List<DiscoverAndQuarkService.QuarkFileEntry>, String) -> Unit,
    onShowToast: (String, ToastLevel) -> Unit,
    onDismiss: () -> Unit
) {
    val isDark = LocalIsDarkGlass.current
    val scope = rememberCoroutineScope()

    var mode by remember(savedCookie, visible) {
        mutableStateOf(if (savedCookie.isBlank()) "web_login" else "files") // "files" | "web_login" | "manual_cookie"
    }
    var manualCookieInput by remember(savedCookie) { mutableStateOf(savedCookie) }
    var dirStack by remember { mutableStateOf(listOf("0" to "根目录")) }
    var page by remember { mutableIntStateOf(1) }
    var onlyShowEbooks by remember { mutableStateOf(true) }
    var entries by remember { mutableStateOf<List<DiscoverAndQuarkService.QuarkFileEntry>>(emptyList()) }
    var isLoading by remember { mutableStateOf(false) }
    val selectedFids = remember { mutableStateMapOf<String, DiscoverAndQuarkService.QuarkFileEntry>() }

    fun loadDir(pdirFid: String, targetPage: Int, cookieToUse: String = savedCookie) {
        if (cookieToUse.isBlank() || discoverService == null) return
        scope.launch {
            isLoading = true
            val res = discoverService.listQuarkDirectory(pdirFid, targetPage, cookieToUse)
            isLoading = false
            res.onSuccess { (list, mergedCk) ->
                if (mergedCk != cookieToUse) onSaveCookie(mergedCk)
                entries = list
                page = targetPage
            }.onFailure { err ->
                onShowToast(err.message ?: "读取夸克网盘失败", ToastLevel.WARN)
            }
        }
    }

    LaunchedEffect(visible, mode, dirStack.last().first) {
        if (visible && mode == "files" && savedCookie.isNotBlank()) {
            loadDir(dirStack.last().first, 1, savedCookie)
        }
    }

    LiquidGlassBottomSheet(
        visible = visible,
        title = "夸克网盘直连",
        subtitle = "浏览导入网盘电子书 · 云端备份与还原",
        fullHeightFraction = 0.92f,
        scrollableBody = false,
        solidContainerForWebView = true,
        onDismiss = onDismiss,
        bottomBar = if (mode == "files" && selectedFids.isNotEmpty()) {
            {
                AiPillActionButton(
                    text = "连续导入已选 ${selectedFids.size} 本书籍（自动去重）",
                    isPrimary = true,
                    fillWidth = true,
                    onClick = {
                        val picked = selectedFids.values.toList()
                        selectedFids.clear()
                        onBatchImportQuarkFiles(picked, savedCookie)
                    }
                )
            }
        } else null
    ) {
        val quarkAccent = LocalAppTheme.current.accent
        Column(modifier = Modifier.fillMaxSize()) {
            // 顶部导航条：左侧视图切换，右侧按登录状态展示对应账号操作
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterMiniChip("网盘目录", mode == "files", isDark) { mode = "files" }
                    FilterMiniChip(if (savedCookie.isBlank()) "登录账号" else "切换账号", mode == "web_login", isDark) { mode = "web_login" }
                }
                if (savedCookie.isNotBlank()) {
                    Text(
                        text = "退出登录",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color(0xFFDC2626).copy(alpha = 0.85f),
                        modifier = Modifier
                            .clip(Capsule())
                            .clickable {
                                CookieManager.getInstance().removeAllCookies(null)
                                CookieManager.getInstance().flush()
                                onSaveCookie("")
                                entries = emptyList()
                                dirStack = listOf("0" to "根目录")
                                selectedFids.clear()
                                mode = "web_login"
                                onShowToast("已登出夸克网盘", ToastLevel.SUCCESS)
                            }
                            .padding(horizontal = 8.dp, vertical = 5.dp)
                    )
                }
            }

            when (mode) {
                "manual_cookie" -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "粘贴夸克网盘桌面端 Cookie（将自动与现有会话合并防 403）：",
                            fontSize = 13.sp,
                            color = Color.Gray
                        )
                        TextField(
                            value = manualCookieInput,
                            onValueChange = { manualCookieInput = it },
                            placeholder = { Text("__puus=...; __pus=...") },
                            minLines = 4,
                            maxLines = 7,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedRectangle(14.dp))
                        )
                        AiPillActionButton("合并保存并读取目录", isPrimary = true, fillWidth = true) {
                            val merged = discoverService?.mergeCookies(savedCookie, manualCookieInput) ?: manualCookieInput.trim()
                            onSaveCookie(merged)
                            mode = "files"
                            loadDir(dirStack.last().first, 1, merged)
                        }
                    }
                }

                "pansou_search" -> {
                    AndroidView(
                        factory = { ctx ->
                            WebView(ctx).apply {
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.userAgentString = DiscoverAndQuarkService.DESKTOP_UA
                                CookieManager.getInstance().setAcceptCookie(true)
                                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                                webViewClient = WebViewClient()
                                loadUrl(DiscoverAndQuarkService.PANSOU_QUARK_SEARCH_URL)
                            }
                        },
                        onRelease = { wv ->
                            wv.stopLoading()
                            wv.destroy()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    )
                }

                "web_login" -> {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "在下方桌面 UA 页面登录成功后，点击右侧提取并同步目录",
                                fontSize = 12.sp,
                                color = Color.Gray,
                                modifier = Modifier.weight(1f)
                            )
                            AiPillActionButton("提取登录态", isPrimary = true) {
                                val ck1 = CookieManager.getInstance().getCookie("https://pan.quark.cn")
                                val ck2 = CookieManager.getInstance().getCookie("https://drive-pc.quark.cn")
                                val merged = discoverService?.mergeCookies(savedCookie, ck1, ck2) ?: listOfNotNull(savedCookie, ck1, ck2).filter { it.isNotBlank() }.joinToString("; ")
                                if (merged.isBlank()) {
                                    onShowToast("尚未检测到有效 Cookie，请先完成登录", ToastLevel.WARN)
                                } else {
                                    onSaveCookie(merged)
                                    onShowToast("已合并桌面 Cookie 会话", ToastLevel.SUCCESS)
                                    mode = "files"
                                    loadDir("0", 1, merged)
                                }
                            }
                        }

                        AndroidView(
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    settings.userAgentString = DiscoverAndQuarkService.DESKTOP_UA
                                    CookieManager.getInstance().setAcceptCookie(true)
                                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                                    webViewClient = WebViewClient()
                                    loadUrl("https://pan.quark.cn/")
                                }
                            },
                            onRelease = { wv ->
                                wv.stopLoading()
                                wv.destroy()
                            },
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                        )
                    }
                }

                else -> {
                    // 云端备份收纳卡（主次分明，避免多颗实心大按钮抢占网盘目录空间）
                    val ctx = androidx.compose.ui.platform.LocalContext.current
                    val timeText = "${autoBackupHour.coerceIn(0, 23).toString().padStart(2, '0')}:${autoBackupMinute.coerceIn(0, 59).toString().padStart(2, '0')}"
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 4.dp)
                            .clip(RoundedRectangle(16.dp))
                            .background(if (isDark) Color.White.copy(alpha = 0.055f) else Color.Black.copy(alpha = 0.032f))
                            .border(
                                0.75.dp,
                                if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.06f),
                                RoundedRectangle(16.dp)
                            )
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(
                                    text = "云端备份与同步",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isDark) Color(0xFFF0F4FC) else Color(0xFF1E1A16)
                                )
                                if (lastAutoBackupDate.isNotBlank()) {
                                    Text(
                                        text = "上次自动备份：$lastAutoBackupDate",
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        color = if (isDark) Color(0xFF93A3BE) else Color(0xFF667388)
                                    )
                                }
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (autoBackupEnabled) "每日自动 · 开" else "每日自动 · 关",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (autoBackupEnabled) quarkAccent else Color.Gray,
                                    modifier = Modifier
                                        .clip(Capsule())
                                        .background(
                                            if (autoBackupEnabled) quarkAccent.copy(alpha = if (isDark) 0.20f else 0.12f)
                                            else if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f)
                                        )
                                        .clickable {
                                            onUpdateAutoBackupSchedule(!autoBackupEnabled, autoBackupHour, autoBackupMinute)
                                        }
                                        .padding(horizontal = 9.dp, vertical = 4.dp)
                                )
                                Text(
                                    text = "$timeText ▾",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (autoBackupEnabled) quarkAccent else Color.Gray,
                                    modifier = Modifier
                                        .clip(Capsule())
                                        .background(if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f))
                                        .clickable {
                                            android.app.TimePickerDialog(
                                                ctx,
                                                { _, h, m ->
                                                    onUpdateAutoBackupSchedule(true, h, m)
                                                },
                                                autoBackupHour.coerceIn(0, 23),
                                                autoBackupMinute.coerceIn(0, 59),
                                                true
                                            ).show()
                                        }
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(modifier = Modifier.weight(1f)) {
                                AiPillActionButton(
                                    text = if (isSyncingBackup) "同步中…" else "备份书籍与进度",
                                    isPrimary = true,
                                    fillWidth = true,
                                    onClick = {
                                        if (!isSyncingBackup) onBackupToQuark(savedCookie)
                                    }
                                )
                            }
                            Box(modifier = Modifier.weight(1f)) {
                                AiPillActionButton(
                                    text = "还原书籍与进度",
                                    isPrimary = false,
                                    fillWidth = true,
                                    onClick = {
                                        if (!isSyncingBackup) onRestoreFromQuark(savedCookie)
                                    }
                                )
                            }
                        }

                        if (!backupStatusText.isNullOrBlank()) {
                            Text(
                                text = backupStatusText,
                                fontSize = 11.5.sp,
                                color = if (backupStatusText.startsWith("✓")) Color(0xFF10B981)
                                else if (backupStatusText.contains("失败")) Color(0xFFEF4444)
                                else quarkAccent
                            )
                        }
                    }

                    // 面包屑导航 + 分页控制
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            dirStack.forEachIndexed { idx, (_, name) ->
                                Text(
                                    text = if (idx == 0) name else " / $name",
                                    fontSize = 12.5.sp,
                                    fontWeight = if (idx == dirStack.lastIndex) FontWeight.Bold else FontWeight.Normal,
                                    color = if (idx == dirStack.lastIndex) quarkAccent else Color.Gray,
                                    modifier = Modifier.clickable {
                                        dirStack = dirStack.take(idx + 1)
                                    }
                                )
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (page > 1) {
                                FilterMiniChip("上一页", false, isDark) {
                                    loadDir(dirStack.last().first, page - 1)
                                }
                            }
                            if (entries.size >= 200) {
                                FilterMiniChip("下一页(200条)", false, isDark) {
                                    loadDir(dirStack.last().first, page + 1)
                                }
                            }
                        }
                    }

                    val displayed = remember(entries, onlyShowEbooks) {
                        if (!onlyShowEbooks) entries
                        else entries.filter {
                            it.isDir || BookFormat.fromFileName(it.fileName) != null || it.fileName.endsWith(".shuhui.json", true)
                        }
                    }

                    if (isLoading) {
                        ShuhuiWalkingLoader(
                            isDark = isDark,
                            progress = 0,
                            statusText = "小荟正在整理云端书架"
                        )
                    } else if (savedCookie.isBlank()) {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)
                        ) {
                            ShuhuiMiniMascot(sizeDp = 50.dp, pose = ShuhuiMascotPose.IDLE)
                            Text(
                                text = "登录后小荟就能帮你同步书和进度啦",
                                fontSize = 13.sp,
                                color = Color.Gray
                            )
                            AiPillActionButton("前往登录夸克网盘", true) { mode = "web_login" }
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(displayed, key = { it.fid }) { f ->
                                val isProgressFile = !f.isDir && (f.fileName.endsWith(".shuhui.json", true) || f.fileName.contains("书荟阅读进度"))
                                val isSelectable = !f.isDir && (BookFormat.fromFileName(f.fileName) != null || isProgressFile)
                                val checked = selectedFids.containsKey(f.fid)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedRectangle(14.dp))
                                        .background(if (isDark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.035f))
                                        .clickable {
                                            if (f.isDir) {
                                                dirStack = dirStack + (f.fid to f.fileName)
                                            } else if (isSelectable) {
                                                if (checked) selectedFids.remove(f.fid)
                                                else selectedFids[f.fid] = f
                                            } else {
                                                onShowToast("暂不支持该文件后缀", ToastLevel.INFO)
                                            }
                                        }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = when {
                                            f.isDir -> Icons.Outlined.Folder
                                            isProgressFile -> Icons.Outlined.Sync
                                            else -> Icons.AutoMirrored.Outlined.MenuBook
                                        },
                                        contentDescription = null,
                                        tint = when {
                                            f.isDir -> Color(0xFFF59E0B)
                                            isProgressFile -> Color(0xFF10B981)
                                            else -> Color(0xFF3B82F6)
                                        },
                                        modifier = Modifier.size(22.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = f.fileName,
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            color = if (isDark) Color(0xFFEEF3FC) else Color(0xFF1D2636)
                                        )
                                        if (!f.isDir) {
                                            Text(
                                                text = if (isProgressFile) {
                                                    "阅读进度档案 · 下载后自动识别并跳至上次页码"
                                                } else {
                                                    "${"%.2f".format(f.sizeBytes / 1048576f)} MB"
                                                },
                                                fontSize = 11.sp,
                                                color = if (isProgressFile) Color(0xFF10B981) else Color.Gray
                                            )
                                        }
                                    }
                                    if (isSelectable) {
                                        Checkbox(
                                            checked = checked,
                                            onCheckedChange = { c ->
                                                if (c) selectedFids[f.fid] = f else selectedFids.remove(f.fid)
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterMiniChip(
    label: String,
    selected: Boolean,
    isDark: Boolean,
    onClick: () -> Unit
) {
    val appTheme = LocalAppTheme.current
    val haptics = LocalHapticEngine.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (isPressed) 1.07f else 1f,
        animationSpec = BiliPaiGlassSprings.crisp(),
        label = "chipBloom"
    )
    Box(
        modifier = Modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(Capsule())
            .background(
                when {
                    selected -> appTheme.accent
                    isPressed -> if (isDark) Color.White.copy(alpha = 0.18f) else Color.Black.copy(alpha = 0.10f)
                    else -> if (isDark) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.055f)
                }
            )
            .border(
                0.75.dp,
                if (selected) Color.White.copy(alpha = 0.28f)
                else (if (isDark) Color.White.copy(alpha = 0.16f) else Color.Black.copy(alpha = 0.07f)),
                Capsule()
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null
            ) {
                haptics?.perform(HapticKind.TICK)
                onClick()
            }
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) Color.White else if (isDark) Color(0xFFD6E0F2) else Color(0xFF2B364A)
        )
    }
}

@Composable
private fun RankTrailingIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    accent: Color,
    isDark: Boolean,
    onClick: () -> Unit
) {
    val haptics = LocalHapticEngine.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (isPressed) 1.14f else 1f,
        animationSpec = BiliPaiGlassSprings.crisp(),
        label = "rankBtnBloom"
    )
    Box(
        modifier = Modifier
            .size(36.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(Capsule())
            .background(
                if (isPressed) (if (isDark) Color.White.copy(alpha = 0.20f) else Color.White.copy(alpha = 0.92f))
                else (if (isDark) accent.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.68f))
            )
            .border(
                0.75.dp,
                if (isDark) accent.copy(alpha = 0.36f) else Color.White.copy(alpha = 0.92f),
                Capsule()
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null
            ) {
                haptics?.perform(HapticKind.TAP)
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (isDark) accent.copy(alpha = 0.96f) else accent,
            modifier = Modifier.size(18.dp)
        )
    }
}
