package com.shuhui.reader.ui.preview

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedRectangle
import com.shuhui.reader.core.glass.AmbientLiquidBackdrop
import com.shuhui.reader.core.glass.LiquidDropletBottomNav
import com.shuhui.reader.core.glass.LocalAppTheme
import com.shuhui.reader.core.glass.LocalChromeBackdrop
import com.shuhui.reader.core.glass.LocalInnerBackdrop
import com.shuhui.reader.core.glass.LocalIsDarkGlass
import com.shuhui.reader.core.model.*
import com.shuhui.reader.core.tts.TtsUiState
import com.shuhui.reader.ui.discover.AnnasArchiveBrowserSheet
import com.shuhui.reader.ui.discover.AtiPanSearchSheet
import com.shuhui.reader.ui.discover.DiscoverPage
import com.shuhui.reader.ui.discover.QuarkCloudDriveSheet
import com.shuhui.reader.core.network.DiscoverAndQuarkService
import com.shuhui.reader.ui.reader.ReaderFullScreenOverlay
import com.shuhui.reader.ui.sheets.AiChannelTestState
import com.shuhui.reader.ui.sheets.AiChannelsConfigSheet
import com.shuhui.reader.ui.sheets.AiInsightBottomSheet
import com.shuhui.reader.ui.sheets.AiSettingsBottomSheet
import com.shuhui.reader.ui.sheets.ParagraphAiSheet
import com.shuhui.reader.ui.sheets.TranslateBottomSheet
import com.shuhui.reader.ui.shelf.BookDetailFullSheet
import com.shuhui.reader.ui.shelf.BookshelfPage
import com.shuhui.reader.ui.stats.StatsPage
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

private val PREVIEW_SAMPLE_BOOKS = listOf(
    BookItem(
        id = "b1",
        sha256 = "sha1",
        title = "人间词话",
        author = "王国维",
        format = BookFormat.EPUB,
        addedAt = 1790000000000L,
        lastReadAt = 1790000500000L,
        currentChapter = 0,
        currentPageInChapter = 0,
        progress = 0.64f,
        totalChars = 28500L,
        totalReadMinutes = 86,
        paletteIndex = 0,
        chapters = listOf(
            ChapterRef(0, "卷上 · 境界说", 0, 0, 1200),
            ChapterRef(1, "卷下 · 历代词评", 0, 1200, 1600)
        )
    ),
    BookItem(
        id = "b2",
        sha256 = "sha2",
        title = "陶庵梦忆",
        author = "张岱",
        format = BookFormat.EPUB,
        addedAt = 1790000100000L,
        lastReadAt = 1790000400000L,
        currentChapter = 0,
        progress = 0.38f,
        totalChars = 42000L,
        totalReadMinutes = 54,
        paletteIndex = 2,
        chapters = listOf(ChapterRef(0, "湖心亭看雪", 0, 0, 900))
    ),
    BookItem(
        id = "b3",
        sha256 = "sha3",
        title = "小王子",
        author = "圣埃克苏佩里",
        format = BookFormat.EPUB,
        addedAt = 1790000200000L,
        lastReadAt = 1790000300000L,
        currentChapter = 0,
        progress = 0.85f,
        totalChars = 35000L,
        totalReadMinutes = 112,
        paletteIndex = 1,
        chapters = listOf(ChapterRef(0, "第一章 · 玫瑰与狐狸", 0, 0, 1500))
    ),
    BookItem(
        id = "b4",
        sha256 = "sha4",
        title = "浮生六记",
        author = "沈复",
        format = BookFormat.TXT,
        addedAt = 1790000220000L,
        lastReadAt = 1790000280000L,
        progress = 0.22f,
        totalChars = 38000L,
        totalReadMinutes = 29,
        paletteIndex = 4
    ),
    BookItem(
        id = "b5",
        sha256 = "sha5",
        title = "东京梦华录",
        author = "孟元老",
        format = BookFormat.MOBI,
        addedAt = 1790000240000L,
        lastReadAt = 1790000260000L,
        progress = 0.51f,
        totalChars = 64000L,
        totalReadMinutes = 75,
        paletteIndex = 5
    ),
    BookItem(
        id = "b6",
        sha256 = "sha6",
        title = "设计心理学与现代交互体验",
        author = "唐·诺曼",
        format = BookFormat.PDF,
        addedAt = 1790000250000L,
        lastReadAt = 1790000255000L,
        progress = 0.15f,
        totalChars = 98000L,
        totalReadMinutes = 18,
        paletteIndex = 3
    )
)

@Composable
private fun ShuHuiPreviewScaffold(
    isDark: Boolean,
    dayThemeId: String = "day_porcelain",
    nightThemeId: String = "night_twilight",
    selectedTab: MainTab = MainTab.SHELF,
    showBottomNav: Boolean = true,
    overlay: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val activeTheme = resolveAppTheme(isDark, dayThemeId, nightThemeId)
    val baseSurfaceColor = activeTheme.bgTop
    val ambientBackdrop = rememberLayerBackdrop {
        drawRect(baseSurfaceColor)
        drawContent()
    }
    val pageChromeBackdrop = rememberLayerBackdrop {
        drawRect(baseSurfaceColor)
        drawContent()
    }

    MaterialTheme(
        colorScheme = if (isDark) {
            darkColorScheme(
                primary = activeTheme.accent,
                background = activeTheme.bgTop,
                surface = activeTheme.glassBody
            )
        } else {
            lightColorScheme(
                primary = activeTheme.accent,
                background = activeTheme.bgTop,
                surface = activeTheme.glassBody
            )
        }
    ) {
        CompositionLocalProvider(
            LocalInnerBackdrop provides ambientBackdrop,
            LocalChromeBackdrop provides pageChromeBackdrop,
            LocalIsDarkGlass provides isDark,
            LocalAppTheme provides activeTheme
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .layerBackdrop(pageChromeBackdrop)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .layerBackdrop(ambientBackdrop)
                    ) {
                        AmbientLiquidBackdrop(isDark = isDark)
                    }
                    content()
                }
                if (showBottomNav) {
                    LiquidDropletBottomNav(
                        selectedTab = selectedTab,
                        onSelectTab = {},
                        visible = true,
                        backdrop = pageChromeBackdrop,
                        isDark = isDark,
                        modifier = Modifier.align(Alignment.BottomCenter)
                    )
                }
                overlay?.invoke()
            }
        }
    }
}

@Preview(
    name = "书架主页 · 日间液态玻璃",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun BookshelfDayPreview() {
    ShuHuiPreviewScaffold(isDark = false, selectedTab = MainTab.SHELF) {
        BookshelfPage(
            books = PREVIEW_SAMPLE_BOOKS,
            sort = ShelfSort.RECENT,
            isExpanded = false,
            isListView = false,
            dissolvingBookId = null,
            onToggleExpanded = {},
            onChangeSort = {},
            onToggleListView = {},
            onOpenBook = {},
            onInspectBookDetail = {},
            onConfirmDissolveDelete = {},
            onImportSingleFile = {},
            onImportFolder = {},
            onOpenQuarkDrive = {},
            onOpenAiSettings = {},
            onOpenGeneralSettings = {}
        )
    }
}

@Preview(
    name = "书架主页 · 夜间纯黑 OLED 省电",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun BookshelfNightPreview() {
    ShuHuiPreviewScaffold(isDark = true, nightThemeId = "night_oled", selectedTab = MainTab.SHELF) {
        BookshelfPage(
            books = PREVIEW_SAMPLE_BOOKS,
            sort = ShelfSort.RECENT,
            isExpanded = true,
            isListView = false,
            dissolvingBookId = null,
            onToggleExpanded = {},
            onChangeSort = {},
            onToggleListView = {},
            onOpenBook = {},
            onInspectBookDetail = {},
            onConfirmDissolveDelete = {},
            onImportSingleFile = {},
            onImportFolder = {},
            onOpenQuarkDrive = {},
            onOpenAiSettings = {},
            onOpenGeneralSettings = {}
        )
    }
}

@Preview(
    name = "书架折叠态 · 3D 大封面轮播",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun BookshelfCarouselPreview() {
    ShuHuiPreviewScaffold(isDark = false, selectedTab = MainTab.SHELF) {
        BookshelfPage(
            books = PREVIEW_SAMPLE_BOOKS,
            sort = ShelfSort.RECENT,
            isExpanded = false,
            isListView = false,
            dissolvingBookId = null,
            onToggleExpanded = {},
            onChangeSort = {},
            onToggleListView = {},
            onOpenBook = {},
            onInspectBookDetail = {},
            onConfirmDissolveDelete = {},
            onImportSingleFile = {},
            onImportFolder = {},
            onOpenQuarkDrive = {},
            onOpenAiSettings = {},
            onOpenGeneralSettings = {}
        )
    }
}

@Preview(
    name = "沉浸阅读页 · 宣纸暖白",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun ReaderImmersivePreview() {
    val sampleText = """
        词以境界为最上。有境界则自成高格，自有名句。五代北宋之词所以独绝者在此。
        有造境，有写境，此理想与写实二派之所由分。然二者颇难分别。因大诗人所造之境，必合乎自然，所写之境，亦必邻于理想故也。
        有有我之境，有无我之境。“泪眼问花花不语，乱红飞过秋千去。”“可堪孤馆闭春寒，杜鹃声里斜阳暮。”有我之境也。“采菊东篱下，悠然见南山。”“寒波澹澹起，白鸟悠悠下。”无我之境也。
        古今之成大事业、大学问者，必经过三种之境界：“昨夜西风凋碧树。独上高楼，望尽天涯路。”此第一境也。“衣带渐宽终不悔，为伊消得人憔悴。”此第二境也。“众里寻他千百度，蓦然回首，那人却在，灯火阑珊处。”此第三境也。
    """.trimIndent()

    ShuHuiPreviewScaffold(isDark = false, showBottomNav = false) {
        ReaderFullScreenOverlay(
            book = PREVIEW_SAMPLE_BOOKS.first(),
            prefs = ReaderPrefs(themeId = "warm_ivory", fontSizeSp = 19.5f),
            bookmarks = emptyList(),
            ttsState = TtsUiState(),
            externalVolumeTurnSignal = 0,
            onConsumeVolumeSignal = {},
            readChapterBody = { sampleText },
            isChapterAiCached = { true },
            isAiGenerating = false,
            onCloseReader = {},
            onUpdateProgress = { _, _, _ -> },
            onUpdatePrefs = {},
            onPickCustomWallpaper = {},
            onTogglePageBookmark = { _, _, _ -> },
            onSaveExcerpt = { _, _, _ -> },
            onDeleteBookmark = {},
            onOpenChapterAi = {},
            onOpenParagraphAi = { _, _, _, _ -> },
            onBindTtsParagraphs = { _, _, _, _, _, _ -> },
            onStartTtsFromParagraph = {},
            onToggleTtsPlay = {},
            onTtsPrev = {},
            onTtsNext = {},
            onTtsCycleSpeed = {},
            onTtsCycleSleep = {},
            onTtsStop = {},
            onChapterStableDwellReached = {},
            onReadingMinuteTick = {},
            onShowToast = { _, _ -> }
        )
    }
}

@Preview(
    name = "找书主页 · 微信读书与豆瓣榜单",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun DiscoverRankingsPreview() {
    val sampleRanks = listOf(
        RankBookEntry("r1", "微信读书", "总榜", 1, "长安的荔枝", "马伯庸", "94.6%", "大唐天宝十四载，长安城的小吏李善德突然接到一道从岭南运送鲜荔枝的绝命差事。", "", 1),
        RankBookEntry("r2", "微信读书", "总榜", 2, "额尔古纳河右岸", "迟子建", "95.8%", "在中俄边界的额尔古纳河右岸，居住着一群伴着驯鹿迁徙的鄂温克族人。", "", 2),
        RankBookEntry("r3", "微信读书", "总榜", 3, "置身事内", "兰小欢", "96.2%", "深入浅出拆解中国地方政府投融资与宏观经济运行逻辑的经典通识读本。", "", 0),
        RankBookEntry("r4", "微信读书", "总榜", 4, "百年孤独", "加西亚·马尔克斯", "95.1%", "布恩迪亚家族七代人在马孔多小镇上的传奇兴衰与魔幻现实主义史诗。", "", 4)
    )
    ShuHuiPreviewScaffold(isDark = false, dayThemeId = "day_celadon", selectedTab = MainTab.DISCOVER) {
        DiscoverPage(
            discoverService = null,
            rankings = sampleRanks,
            isLoadingRank = false,
            activeSource = "微信读书",
            activeCategory = "总榜",
            onSelectSourceAndCategory = { _, _ -> },
            onClickRankBook = {},
            onOpenAnnasBrowser = {},
            onOpenQuarkDrive = {}
        )
    }
}

@Preview(
    name = "找书 · AI 对话荐书",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun DiscoverAiChatPreview() {
    val sampleChat = listOf(
        ChatTurn("user", "刚看完《南明史》，想找几本节奏紧凑、考据扎实的历史书，不要太枯燥。"),
        ChatTurn(
            "assistant",
            "如果你喜欢《南明史》这种史料扎实又有纵深感的写法，推荐先看这几本：\n\n1. 《明朝那些事儿》（当年明月）—— 节奏轻快风趣，适合一口气刷完。\n2. 《康熙的红票》（孙立天）—— 像侦探一样还原康熙与西方传教士的隐秘往来。\n3. 《叫魂》（孔飞力）—— 学术考据与叙事悬念兼备的清史经典。\n\n||偏故事节奏|偏冷峻思辨||"
        )
    )
    ShuHuiPreviewScaffold(isDark = false, dayThemeId = "day_celadon", selectedTab = MainTab.DISCOVER) {
        DiscoverPage(
            discoverService = null,
            rankings = emptyList(),
            isLoadingRank = false,
            activeSource = "微信读书",
            activeCategory = "飙升",
            onSelectSourceAndCategory = { _, _ -> },
            onClickRankBook = {},
            onOpenAnnasBrowser = {},
            onOpenQuarkDrive = {},
            aiRecoHistory = sampleChat,
            initialAiChatOpen = true,
            shelfBookTitles = PREVIEW_SAMPLE_BOOKS.map { it.title },
            shelfAuthors = PREVIEW_SAMPLE_BOOKS.map { it.author }
        )
    }
}

@Preview(
    name = "找书 · 小荟荐书空态",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun DiscoverAiChatEmptyPreview() {
    ShuHuiPreviewScaffold(isDark = false, dayThemeId = "day_celadon", selectedTab = MainTab.DISCOVER) {
        DiscoverPage(
            discoverService = null,
            rankings = emptyList(),
            isLoadingRank = false,
            activeSource = "微信读书",
            activeCategory = "飙升",
            onSelectSourceAndCategory = { _, _ -> },
            onClickRankBook = {},
            onOpenAnnasBrowser = {},
            onOpenQuarkDrive = {},
            aiRecoHistory = emptyList(),
            initialAiChatOpen = true,
            shelfBookTitles = PREVIEW_SAMPLE_BOOKS.map { it.title },
            shelfAuthors = PREVIEW_SAMPLE_BOOKS.map { it.author },
            readingTasteProfile = ReadingTasteProfile(
                summaryLine = "已参考你的阅读画像 · 4 本在读 · 日均 26 分钟",
                avgDailyMinutes = 26,
                highlightSamples = listOf("古今之成大事业、大学问者，必经过三种之境界。")
            ),
            shelfBooks = PREVIEW_SAMPLE_BOOKS
        )
    }
}

@Preview(
    name = "找书 · 点书名 3 选 1 操作卡",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun BookRecoQuickActionSheetPreview() {
    ShuHuiPreviewScaffold(
        isDark = false,
        dayThemeId = "day_celadon",
        selectedTab = MainTab.DISCOVER,
        overlay = {
            com.shuhui.reader.ui.discover.BookRecoQuickActionSheet(
                visible = true,
                bookTitle = "康熙的红票",
                onSearchDownload = {},
                onFindSimilar = {},
                onDismissBook = {},
                onDismiss = {}
            )
        }
    ) {
        Box(modifier = Modifier.fillMaxSize())
    }
}

@Preview(
    name = "找书 · 我的阅读画像弹窗",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun ReadingTasteProfileSheetPreview() {
    ShuHuiPreviewScaffold(
        isDark = false,
        dayThemeId = "day_celadon",
        selectedTab = MainTab.DISCOVER,
        overlay = {
            com.shuhui.reader.ui.discover.ReadingTasteProfileSheet(
                visible = true,
                profile = ReadingTasteProfile(
                    summaryLine = "已参考你的阅读画像 · 4 本在读 · 日均 26 分钟",
                    avgDailyMinutes = 26,
                    highlightSamples = listOf(
                        "古今之成大事业、大学问者，必经过三种之境界。",
                        "世间一切美好，皆需慢下来仔细体会。"
                    )
                ),
                shelfBooks = PREVIEW_SAMPLE_BOOKS.take(4),
                dismissedTitles = listOf("三体", "活着"),
                excludedBookIds = listOf(PREVIEW_SAMPLE_BOOKS.getOrNull(2)?.id.orEmpty()),
                onToggleExcludeBook = {},
                onRestoreDismissed = {},
                onDismiss = {}
            )
        }
    ) {
        Box(modifier = Modifier.fillMaxSize())
    }
}

@Preview(
    name = "找书 · 小荟荐书空态（夜间）",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun DiscoverAiChatEmptyNightPreview() {
    ShuHuiPreviewScaffold(isDark = true, selectedTab = MainTab.DISCOVER) {
        DiscoverPage(
            discoverService = null,
            rankings = emptyList(),
            isLoadingRank = false,
            activeSource = "微信读书",
            activeCategory = "飙升",
            onSelectSourceAndCategory = { _, _ -> },
            onClickRankBook = {},
            onOpenAnnasBrowser = {},
            onOpenQuarkDrive = {},
            aiRecoHistory = emptyList(),
            initialAiChatOpen = true,
            shelfBookTitles = PREVIEW_SAMPLE_BOOKS.map { it.title },
            shelfAuthors = PREVIEW_SAMPLE_BOOKS.map { it.author }
        )
    }
}

@Preview(
    name = "统计页 · 空态",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun StatsEmptyPreview() {
    ShuHuiPreviewScaffold(isDark = false, dayThemeId = "day_porcelain", selectedTab = MainTab.STATS) {
        StatsPage(
            books = emptyList(),
            bookmarks = emptyList(),
            daysMap = emptyMap(),
            dailyGoalMinutes = 30,
            onUpdateDailyGoal = {},
            onOpenBook = {},
            onOpenGeneralSettings = {},
            onOpenCrossBookSheet = {}
        )
    }
}

@Preview(
    name = "流体云 / 超级岛效果示意",
    showBackground = true,
    widthDp = 412,
    heightDp = 760
)
@Composable
fun TtsLiveCloudPreview() {
    MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFF2454B5))) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF0E121A))
                .padding(horizontal = 20.dp, vertical = 28.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "1. 真我流体云 · 状态栏收起胶囊",
                fontSize = 12.sp,
                color = Color(0xFF94A3B8)
            )
            // 模拟顶部状态栏胶囊
            Row(
                modifier = Modifier
                    .clip(Capsule())
                    .background(Color(0xFF000000))
                    .border(0.8.dp, Color.White.copy(alpha = 0.14f), Capsule())
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(Capsule())
                        .background(Color(0xFF2454B5)),
                    contentAlignment = Alignment.Center
                ) {
                    Text("书", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                Text(
                    text = "1.25x · 14:32",
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Text(
                text = "2. 真我流体云 / 锁屏展开卡片（5 键播控）",
                fontSize = 12.sp,
                color = Color(0xFF94A3B8)
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedRectangle(24.dp))
                    .background(Color(0xFF1A2230))
                    .border(0.8.dp, Color.White.copy(alpha = 0.10f), RoundedRectangle(24.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 48.dp, height = 64.dp)
                            .clip(RoundedRectangle(8.dp))
                            .background(Color(0xFFD99B1E)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "南明史",
                            color = Color(0xFF1E170A),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "南明史",
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "第一节 · 3/18 · 14:32后停",
                            color = Color(0xFF9FB2CE),
                            fontSize = 11.5.sp
                        )
                        Text(
                            text = "公元1644年，在中国干支纪年中为甲申年。这一年的历史上充满了风云突变……",
                            color = Color(0xFFCBD5E1),
                            fontSize = 12.sp,
                            maxLines = 2
                        )
                    }
                }
                LinearProgressIndicator(
                    progress = { 3f / 18f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(Capsule()),
                    color = Color(0xFF5D92FF),
                    trackColor = Color.White.copy(alpha = 0.14f)
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    listOf("⏮", "⏸", "⏭", "1.25x", "⏰").forEachIndexed { idx, label ->
                        Box(
                            modifier = Modifier
                                .clip(Capsule())
                                .background(
                                    if (idx == 1) Color(0xFF2454B5) else Color.White.copy(alpha = 0.08f)
                                )
                                .padding(horizontal = if (idx == 3) 12.dp else 15.dp, vertical = 7.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                color = Color.White,
                                fontSize = if (idx == 3) 12.sp else 14.sp,
                                fontWeight = if (idx == 1 || idx == 3) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                    }
                }
            }

            Text(
                text = "3. 小米 HyperOS 超级岛 · 大岛态",
                fontSize = 12.sp,
                color = Color(0xFF94A3B8)
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(Capsule())
                    .background(Color(0xFF000000))
                    .border(0.8.dp, Color.White.copy(alpha = 0.14f), Capsule())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedRectangle(8.dp))
                            .background(Color(0xFFD99B1E)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("南", color = Color(0xFF1E170A), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                    Column {
                        Text("南明史", color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                        Text("第一节 · 3/18", color = Color(0xFF9FB2CE), fontSize = 11.sp)
                    }
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("3/18", color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                    Text("1.25x · 14:32", color = Color(0xFF5D92FF), fontSize = 11.sp)
                }
            }
        }
    }
}

@Preview(
    name = "统计主页 · 目标环与热力图",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun StatsHeatmapPreview() {
    val fmt = remember { SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()) }
    val sampleDays = remember {
        buildMap {
            for (i in 0..48) {
                val cal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -i) }
                val mins = when {
                    i == 0 -> 26
                    i % 5 == 0 -> 0
                    i % 3 == 0 -> 45
                    else -> 22 + (i % 4) * 9
                }
                if (mins > 0) put(fmt.format(cal.time), DailyStudyStat(fmt.format(cal.time), mins, mins * 2))
            }
        }
    }
    ShuHuiPreviewScaffold(isDark = false, dayThemeId = "day_blush", selectedTab = MainTab.STATS) {
        StatsPage(
            books = PREVIEW_SAMPLE_BOOKS,
            bookmarks = listOf(
                BookmarkEntry(
                    id = "pv_bm1",
                    bookId = PREVIEW_SAMPLE_BOOKS.first().id,
                    chapterIndex = 0,
                    chapterTitle = "第一章",
                    pageIndex = 2,
                    quoteText = "古今之成大事业、大学问者，必经过三种之境界。",
                    isExcerpt = true,
                    createdAt = System.currentTimeMillis()
                )
            ),
            daysMap = sampleDays,
            dailyGoalMinutes = 30,
            onUpdateDailyGoal = {},
            onOpenBook = {},
            onOpenGeneralSettings = {},
            onOpenCrossBookSheet = {}
        )
    }
}

@Preview(
    name = "统计主页 · 夜间热力图",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun StatsHeatmapNightPreview() {
    val fmt = remember { SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()) }
    val sampleDays = remember {
        buildMap {
            for (i in 0..78) {
                val cal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -i) }
                val mins = when {
                    i == 0 -> 35
                    i % 4 == 0 -> 0
                    i % 3 == 0 -> 58
                    else -> 18 + (i % 5) * 11
                }
                if (mins > 0) put(fmt.format(cal.time), DailyStudyStat(fmt.format(cal.time), mins, mins * 2))
            }
        }
    }
    ShuHuiPreviewScaffold(isDark = true, selectedTab = MainTab.STATS) {
        StatsPage(
            books = PREVIEW_SAMPLE_BOOKS,
            daysMap = sampleDays,
            dailyGoalMinutes = 30,
            onUpdateDailyGoal = {},
            onOpenBook = {},
            onOpenGeneralSettings = {},
            onOpenCrossBookSheet = {},
            initialTrendTab = 1
        )
    }
}

@Preview(
    name = "全书 AI 思维导图与知识梳理抽屉",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun AiMindMapSheetPreview() {
    val sampleRecord = AiSummaryRecord(
        key = "book",
        title = "人间词话 · 全书精读梳理",
        headline = "以“境界说”统摄古今词学美学体系",
        summary = "王国维融合中西美学，提出造境与写境、有我之境与无我之境及治学三境界。",
        cards = listOf(
            AiKnowledgeCard("核心观点", "境界说为词学本源", "词以境界为最上，有境界则自成高格、自有名句。", "词以境界为最上。"),
            AiKnowledgeCard("重要概念", "有我之境与无我之境", "以我观物故物皆著我之色彩；以物观物故不知何者为我何者为物。")
        ),
        flow = listOf(
            AiFlowStep("起因", "破除格律形式主义", "指出徒求字句工巧而无真性情者终属下乘"),
            AiFlowStep("结论", "确立三境界治学范式", "悬思立志 → 执着求索 → 豁然贯通")
        ),
        questions = listOf("“隔”与“不隔”在宋词中有哪些典型对比？"),
        mindmap = AiMindMapNode(
            title = "人间词话",
            children = listOf(
                AiMindMapNode("境界核心", children = listOf(AiMindMapNode("造境与写境"), AiMindMapNode("有我与无我"))),
                AiMindMapNode("治学三境", children = listOf(AiMindMapNode("独上高楼"), AiMindMapNode("衣带渐宽"), AiMindMapNode("灯火阑珊"))),
                AiMindMapNode("审美尺度", children = listOf(AiMindMapNode("隔与不隔"), AiMindMapNode("真景物真感情")))
            )
        ),
        model = "deepseek-ai/DeepSeek-V4.1-Flash-1017"
    )
    ShuHuiPreviewScaffold(
        isDark = true,
        selectedTab = MainTab.SHELF,
        overlay = {
            AiInsightBottomSheet(
                visible = true,
                isBookLevel = true,
                bookTitle = "人间词话",
                record = sampleRecord,
                isLoading = false,
                errorMessage = null,
                followUpHistory = emptyList(),
                streamingAnswer = "",
                isAskingFollowUp = false,
                defaultViewPref = "mindmap",
                onRetry = {},
                onOpenAiSettings = {},
                onSendFollowUp = {},
                onExportMarkdown = { "" },
                onShowToast = { _, _ -> },
                onDismiss = {}
            )
        }
    ) {
        BookshelfPage(
            books = PREVIEW_SAMPLE_BOOKS,
            sort = ShelfSort.RECENT,
            isExpanded = true,
            isListView = false,
            dissolvingBookId = null,
            onToggleExpanded = {},
            onChangeSort = {},
            onToggleListView = {},
            onOpenBook = {},
            onInspectBookDetail = {},
            onConfirmDissolveDelete = {},
            onImportSingleFile = {},
            onImportFolder = {},
            onOpenQuarkDrive = {},
            onOpenAiSettings = {},
            onOpenGeneralSettings = {}
        )
    }
}

@Preview(
    name = "找书二级抽屉 · 搜书页（示例搜索：三体）",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun DiscoverSearchSheetPreview() {
    val sampleRanks = listOf(
        RankBookEntry("r1", "微信读书", "总榜", 1, "长安的荔枝", "马伯庸", "94.6%", "大唐天宝十四载，长安城的小吏李善德突然接到一道从岭南运送鲜荔枝的绝命差事。", "", 1),
        RankBookEntry("r2", "微信读书", "总榜", 2, "额尔古纳河右岸", "迟子建", "95.8%", "在中俄边界的额尔古纳河右岸，居住着一群伴着驯鹿迁徙的鄂温克族人。", "", 2)
    )
    ShuHuiPreviewScaffold(
        isDark = false,
        dayThemeId = "day_celadon",
        selectedTab = MainTab.DISCOVER,
        overlay = {
            AnnasArchiveBrowserSheet(
                visible = true,
                initialQuery = "三体",
                initialSource = "xmtx",
                discoverService = null,
                searchHistory = listOf("三体", "长安的荔枝", "置身事内", "百年孤独"),
                onRecordSearchQuery = {},
                onInterceptDownloadUrl = { _, _, _, _, _ -> },
                onDismiss = {}
            )
        }
    ) {
        DiscoverPage(
            discoverService = null,
            rankings = sampleRanks,
            isLoadingRank = false,
            activeSource = "微信读书",
            activeCategory = "总榜",
            onSelectSourceAndCategory = { _, _ -> },
            onClickRankBook = {},
            onOpenAnnasBrowser = {},
            onOpenQuarkDrive = {},
            onOpenAtiSearch = {}
        )
    }
}

@Preview(
    name = "阿嚏 · 28源聚合盘搜弹层",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun AtiPanSearchSheetPreview() {
    val sampleRanks = listOf(
        RankBookEntry("r1", "微信读书", "总榜", 1, "长安的荔枝", "马伯庸", "94.6%", "大唐天宝十四载，长安城的小吏李善德突然接到一道从岭南运送鲜荔枝的绝命差事。", "", 1),
        RankBookEntry("r2", "微信读书", "总榜", 2, "额尔古纳河右岸", "迟子建", "95.8%", "在中俄边界的额尔古纳河右岸，居住着一群伴着驯鹿迁徙的鄂温克族人。", "", 2)
    )
    ShuHuiPreviewScaffold(
        isDark = false,
        dayThemeId = "day_celadon",
        selectedTab = MainTab.DISCOVER,
        overlay = {
            AtiPanSearchSheet(
                visible = true,
                initialQuery = "",
                onInterceptDownloadUrl = { _, _, _, _, _ -> },
                onShowToast = { _, _ -> },
                onDismiss = {}
            )
        }
    ) {
        DiscoverPage(
            discoverService = null,
            rankings = sampleRanks,
            isLoadingRank = false,
            activeSource = "微信读书",
            activeCategory = "总榜",
            onSelectSourceAndCategory = { _, _ -> },
            onClickRankBook = {},
            onOpenAnnasBrowser = {},
            onOpenQuarkDrive = {},
            onOpenAtiSearch = {}
        )
    }
}

@Preview(
    name = "二级抽屉 · 藏书详情",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun BookDetailSheetPreview() {
    ShuHuiPreviewScaffold(
        isDark = false,
        selectedTab = MainTab.SHELF,
        overlay = {
            BookDetailFullSheet(
                visible = true,
                book = PREVIEW_SAMPLE_BOOKS.first(),
                onDismiss = {},
                onOpenRead = {},
                onOpenBookMindMap = {},
                onSaveMeta = { _, _, _ -> },
                onPickNewCoverImage = {},
                onRestoreDefaultCover = {},
                onCycleCoverPalette = {},
                onTriggerDeleteWithDissolve = {}
            )
        }
    ) {
        BookshelfPage(
            books = PREVIEW_SAMPLE_BOOKS,
            sort = ShelfSort.RECENT,
            isExpanded = false,
            isListView = false,
            dissolvingBookId = null,
            onToggleExpanded = {},
            onChangeSort = {},
            onToggleListView = {},
            onOpenBook = {},
            onInspectBookDetail = {},
            onConfirmDissolveDelete = {},
            onImportSingleFile = {},
            onImportFolder = {},
            onOpenQuarkDrive = {},
            onOpenAiSettings = {},
            onOpenGeneralSettings = {}
        )
    }
}

@Preview(
    name = "二级抽屉 · 夸克网盘与每日自动备份",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun QuarkCloudDriveSheetPreview() {
    ShuHuiPreviewScaffold(
        isDark = false,
        selectedTab = MainTab.DISCOVER,
        overlay = {
            QuarkCloudDriveSheet(
                visible = true,
                savedCookie = "__puus=preview_cookie",
                discoverService = null,
                isSyncingBackup = false,
                backupStatusText = "✓ 已备份 6 本书籍与全部阅读记录到「书荟」文件夹",
                autoBackupEnabled = true,
                autoBackupHour = 22,
                autoBackupMinute = 0,
                lastAutoBackupDate = "2026-12-22",
                onUpdateAutoBackupSchedule = { _, _, _ -> },
                onBackupToQuark = {},
                onRestoreFromQuark = {},
                onSaveCookie = {},
                onBatchImportQuarkFiles = { _, _ -> },
                onShowToast = { _, _ -> },
                onDismiss = {}
            )
        }
    ) {
        DiscoverPage(
            discoverService = null,
            rankings = emptyList(),
            isLoadingRank = false,
            activeSource = "微信读书",
            activeCategory = "总榜",
            onSelectSourceAndCategory = { _, _ -> },
            onClickRankBook = {},
            onOpenAnnasBrowser = {},
            onOpenQuarkDrive = {},
            onOpenAtiSearch = {}
        )
    }
}

@Preview(
    name = "二级抽屉 · AI 设置总览（新状态卡）",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun AiSettingsSheetPreview() {
    ShuHuiPreviewScaffold(
        isDark = true,
        nightThemeId = "night_oled",
        selectedTab = MainTab.SHELF,
        overlay = {
            AiSettingsBottomSheet(
                visible = true,
                config = AiConfig(channelMode = "builtin", dualStrategy = "failover", defaultView = "mindmap"),
                cachedBookCount = 4,
                cachedBytes = 128 * 1024L,
                testStatusText = "连接成功 (DeepSeek-V4.1-Flash-1017 · 643ms)：正常",
                isTesting = false,
                onSaveConfig = {},
                onTestConnection = {},
                onClearCache = {},
                onDismiss = {}
            )
        }
    ) {
        BookshelfPage(
            books = PREVIEW_SAMPLE_BOOKS,
            sort = ShelfSort.RECENT,
            isExpanded = true,
            isListView = false,
            dissolvingBookId = null,
            onToggleExpanded = {},
            onChangeSort = {},
            onToggleListView = {},
            onOpenBook = {},
            onInspectBookDetail = {},
            onConfirmDissolveDelete = {},
            onImportSingleFile = {},
            onImportFolder = {},
            onOpenQuarkDrive = {},
            onOpenAiSettings = {},
            onOpenGeneralSettings = {}
        )
    }
}

@Preview(
    name = "独立弹窗 · 模型通道配置（双通道 · 魔搭+智谱）",
    showBackground = true,
    widthDp = 412,
    heightDp = 1280
)
@Composable
fun AiChannelsDualSheetPreview() {
    ShuHuiPreviewScaffold(
        isDark = false,
        selectedTab = MainTab.SHELF,
        overlay = {
            AiChannelsConfigSheet(
                visible = true,
                config = AiConfig(
                    channelMode = "dual",
                    dualStrategy = "failover",
                    presetId = "modelscope",
                    baseUrl = "https://api-inference.modelscope.cn/v1",
                    apiKey = "ms-demo-key-placeholder",
                    model = "deepseek-ai/DeepSeek-V4.1-Flash-1017",
                    backupEnabled = true,
                    backupPresetId = "zhipu",
                    backupBaseUrl = "https://open.bigmodel.cn/api/paas/v4",
                    backupApiKey = "zp-demo-key-placeholder",
                    backupModel = "glm-4-flash-250414"
                ),
                onSaveConfig = {},
                onDismiss = {},
                showBuiltinOption = true,
                initialPrimaryStatus = AiChannelTestState(ok = true, label = "正常 · 643ms"),
                initialBackupStatus = AiChannelTestState(ok = true, label = "正常 · 503ms"),
                initialPrimaryAdvancedExpanded = false,
                initialBackupExpanded = true
            )
        }
    ) {
        BookshelfPage(
            books = PREVIEW_SAMPLE_BOOKS,
            sort = ShelfSort.RECENT,
            isExpanded = true,
            isListView = false,
            dissolvingBookId = null,
            onToggleExpanded = {},
            onChangeSort = {},
            onToggleListView = {},
            onOpenBook = {},
            onInspectBookDetail = {},
            onConfirmDissolveDelete = {},
            onImportSingleFile = {},
            onImportFolder = {},
            onOpenQuarkDrive = {},
            onOpenAiSettings = {},
            onOpenGeneralSettings = {}
        )
    }
}

@Preview(
    name = "独立弹窗 · 模型通道配置（开源版单通道）",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun AiChannelsSingleSheetPreview() {
    ShuHuiPreviewScaffold(
        isDark = false,
        selectedTab = MainTab.SHELF,
        overlay = {
            AiChannelsConfigSheet(
                visible = true,
                config = AiConfig(
                    channelMode = "single",
                    presetId = "modelscope",
                    baseUrl = "https://api-inference.modelscope.cn/v1",
                    apiKey = "",
                    model = "deepseek-ai/DeepSeek-V4.1-Flash-1017"
                ),
                onSaveConfig = {},
                onDismiss = {},
                showBuiltinOption = false,
                initialPrimaryStatus = AiChannelTestState(ok = null, label = "未测试")
            )
        }
    ) {
        BookshelfPage(
            books = PREVIEW_SAMPLE_BOOKS,
            sort = ShelfSort.RECENT,
            isExpanded = true,
            isListView = false,
            dissolvingBookId = null,
            onToggleExpanded = {},
            onChangeSort = {},
            onToggleListView = {},
            onOpenBook = {},
            onInspectBookDetail = {},
            onConfirmDissolveDelete = {},
            onImportSingleFile = {},
            onImportFolder = {},
            onOpenQuarkDrive = {},
            onOpenAiSettings = {},
            onOpenGeneralSettings = {}
        )
    }
}

@Preview(
    name = "独立弹窗 · 模型通道配置（内置双通道）",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun AiChannelsBuiltinSheetPreview() {
    ShuHuiPreviewScaffold(
        isDark = true,
        nightThemeId = "night_oled",
        selectedTab = MainTab.SHELF,
        overlay = {
            AiChannelsConfigSheet(
                visible = true,
                config = AiConfig(
                    channelMode = "builtin",
                    dualStrategy = "hedged"
                ),
                onSaveConfig = {},
                onDismiss = {},
                showBuiltinOption = true,
                testAllStatusText = "连接成功 (DeepSeek-V4.1-Flash-1017 · 643ms)：正常"
            )
        }
    ) {
        BookshelfPage(
            books = PREVIEW_SAMPLE_BOOKS,
            sort = ShelfSort.RECENT,
            isExpanded = true,
            isListView = false,
            dissolvingBookId = null,
            onToggleExpanded = {},
            onChangeSort = {},
            onToggleListView = {},
            onOpenBook = {},
            onInspectBookDetail = {},
            onConfirmDissolveDelete = {},
            onImportSingleFile = {},
            onImportFolder = {},
            onOpenQuarkDrive = {},
            onOpenAiSettings = {},
            onOpenGeneralSettings = {}
        )
    }
}

@Preview(
    name = "二级抽屉 · AI 段落精读对话",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun ParagraphAiSheetPreview() {
    ShuHuiPreviewScaffold(
        isDark = false,
        selectedTab = MainTab.SHELF,
        overlay = {
            ParagraphAiSheet(
                visible = true,
                chapterTitle = "卷上 · 境界说",
                selectedQuote = "词以境界为最上。有境界则自成高格，自有名句。",
                history = listOf(
                    ChatTurn("assistant", "王国维在此开宗明义，将“境界”确立为评判诗词高下的最高美学尺度，强调真情实感与鲜明意象的统一。")
                ),
                streamingText = "",
                isStreaming = false,
                errorMessage = null,
                onAskFollowUp = {},
                onRetryInitial = {},
                onOpenAiSettings = {},
                onDismiss = {}
            )
        }
    ) {
        BookshelfPage(
            books = PREVIEW_SAMPLE_BOOKS,
            sort = ShelfSort.RECENT,
            isExpanded = false,
            isListView = false,
            dissolvingBookId = null,
            onToggleExpanded = {},
            onChangeSort = {},
            onToggleListView = {},
            onOpenBook = {},
            onInspectBookDetail = {},
            onConfirmDissolveDelete = {},
            onImportSingleFile = {},
            onImportFolder = {},
            onOpenQuarkDrive = {},
            onOpenAiSettings = {},
            onOpenGeneralSettings = {}
        )
    }
}

@Preview(
    name = "二级抽屉 · 划词/选段翻译",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun TranslateSheetPreview() {
    ShuHuiPreviewScaffold(
        isDark = false,
        selectedTab = MainTab.SHELF,
        overlay = {
            TranslateBottomSheet(
                visible = true,
                sourceText = "All grown-ups were once children... but only few of them remember it.",
                targetLang = "zh",
                resultText = "所有的大人都曾经是小孩……虽然只有少数人记得。",
                engineLabel = "本地离线 · Hy-MT3 1.8B（数据不出设备）",
                isLoading = false,
                errorMessage = null,
                offlineEnabled = true,
                onTranslate = { _, _, _ -> },
                onShowToast = { _, _ -> },
                onDismiss = {}
            )
        }
    ) {
        BookshelfPage(
            books = PREVIEW_SAMPLE_BOOKS,
            sort = ShelfSort.RECENT,
            isExpanded = false,
            isListView = false,
            dissolvingBookId = null,
            onToggleExpanded = {},
            onChangeSort = {},
            onToggleListView = {},
            onOpenBook = {},
            onInspectBookDetail = {},
            onConfirmDissolveDelete = {},
            onImportSingleFile = {},
            onImportFolder = {},
            onOpenQuarkDrive = {},
            onOpenAiSettings = {},
            onOpenGeneralSettings = {}
        )
    }
}

@Preview(name = "17 · 小荟加载页（找书/搬运/思考）", widthDp = 412, heightDp = 780, showBackground = true)
@Composable
fun ShuhuiWalkingLoaderPreview() {
    Column(modifier = Modifier.fillMaxSize()) {
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            com.shuhui.reader.ui.discover.ShuhuiWalkingLoader(
                isDark = false,
                progress = 42,
                statusText = "小荟正在翻找 Z-Library",
                pose = com.shuhui.reader.ui.discover.ShuhuiMascotPose.SEARCH
            )
        }
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            com.shuhui.reader.ui.discover.ShuhuiWalkingLoader(
                isDark = true,
                progress = 68,
                statusText = "小荟正在帮你搬运榜单",
                pose = com.shuhui.reader.ui.discover.ShuhuiMascotPose.WALK
            )
        }
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            com.shuhui.reader.ui.discover.ShuhuiWalkingLoader(
                isDark = false,
                progress = 0,
                statusText = "小荟正在帮你提炼全书脉络",
                pose = com.shuhui.reader.ui.discover.ShuhuiMascotPose.THINK
            )
        }
    }
}

@Preview(name = "17b · 小荟 7 套真帧动作总览（18 帧）", widthDp = 412, heightDp = 1040, showBackground = true)
@Composable
fun ShuhuiMascotPosesPreview() {
    val accent = Color(0xFF6D4C2F)
    val bgLight = Color(0xFFFAF6EF)
    val rows: List<Pair<String, List<Int>>> = listOf(
        "看书翻页 READ · 3 帧（书架/术语/今日回顾）" to listOf(
            com.shuhui.reader.R.drawable.ic_mascot_read_1,
            com.shuhui.reader.R.drawable.ic_mascot_read_2,
            com.shuhui.reader.R.drawable.ic_mascot_read_3
        ),
        "抱书走路 WALK · 2 帧（榜单/云端书架加载）" to listOf(
            com.shuhui.reader.R.drawable.ic_mascot_walk_pass,
            com.shuhui.reader.R.drawable.ic_mascot_walk_stride
        ),
        "放大镜找书 SEARCH · 3 帧（书库/Z-Lib/阿嚏/查书）" to listOf(
            com.shuhui.reader.R.drawable.ic_mascot_search_1,
            com.shuhui.reader.R.drawable.ic_mascot_search_2,
            com.shuhui.reader.R.drawable.ic_mascot_search_3
        ),
        "托腮思考 THINK · 2 帧（AI 生成/精读/翻译）" to listOf(
            com.shuhui.reader.R.drawable.ic_mascot_think_1,
            com.shuhui.reader.R.drawable.ic_mascot_think_2
        ),
        "开心雀跃 HAPPY · 2 帧（达标/梳理完成）" to listOf(
            com.shuhui.reader.R.drawable.ic_mascot_happy_1,
            com.shuhui.reader.R.drawable.ic_mascot_happy_2
        ),
        "歪头困惑 PUZZLED · 3 帧（未找到/报错/重试）" to listOf(
            com.shuhui.reader.R.drawable.ic_mascot_puzzled_1,
            com.shuhui.reader.R.drawable.ic_mascot_puzzled_2,
            com.shuhui.reader.R.drawable.ic_mascot_puzzled_3
        ),
        "安静等书 IDLE · 3 帧（空书架/空书签/未登录）" to listOf(
            com.shuhui.reader.R.drawable.ic_mascot_idle_1,
            com.shuhui.reader.R.drawable.ic_mascot_idle_2,
            com.shuhui.reader.R.drawable.ic_mascot_idle_3
        )
    )
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(bgLight)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "小荟 7 套真帧动画 · 共 18 帧",
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            color = Color(0xFF282018)
        )
        rows.forEach { (label, frames) ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
                    .background(Color.White)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = label,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = accent
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    frames.forEachIndexed { idx, res ->
                        if (idx > 0) {
                            Text("→", fontSize = 14.sp, color = accent.copy(alpha = 0.55f))
                        }
                        androidx.compose.material3.Icon(
                            painter = androidx.compose.ui.res.painterResource(res),
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(76.dp)
                        )
                    }
                }
            }
        }
    }
}

@Preview(
    name = "18 · Z-Library 原生书库",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun ZLibrarySheetPreview() {
    val sampleResults = listOf(
        com.shuhui.reader.core.network.ZLibBookEntry(
            id = "123456",
            hash = "abc123",
            title = "三体（全三册）",
            author = "刘慈欣",
            year = "2008",
            extension = "EPUB",
            filesizeString = "4.2 MB",
            language = "Chinese"
        ),
        com.shuhui.reader.core.network.ZLibBookEntry(
            id = "234567",
            hash = "def456",
            title = "放学后",
            author = "东野圭吾",
            year = "2010",
            extension = "EPUB",
            filesizeString = "768 KB",
            language = "Chinese"
        ),
        com.shuhui.reader.core.network.ZLibBookEntry(
            id = "345678",
            hash = "ghi789",
            title = "Dune",
            author = "Frank Herbert",
            year = "1965",
            extension = "PDF",
            filesizeString = "6.8 MB",
            language = "English"
        )
    )
    ShuHuiPreviewScaffold(
        isDark = false,
        selectedTab = MainTab.DISCOVER,
        overlay = {
            com.shuhui.reader.ui.discover.ZLibrarySheet(
                visible = true,
                session = com.shuhui.reader.core.network.ZLibSession(
                    domain = "https://z-library.sk",
                    userId = "8888",
                    userKey = "demo_key",
                    email = "reader@example.com",
                    name = "书荟读者",
                    dailyAllowed = 10,
                    dailyRemaining = 8
                ),
                discoverService = null,
                zLibService = null,
                initialQuery = "三体",
                previewBooks = sampleResults,
                previewLatencyMs = 248L,
                onDismiss = {}
            )
        }
    ) {
        Box(modifier = Modifier.fillMaxSize())
    }
}

@Preview(
    name = "19 · 元数据补全对比勾选",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun MetadataEnrichSheetPreview() {
    val sampleBook = PREVIEW_SAMPLE_BOOKS.first().copy(
        title = "南明史",
        author = "未知作者",
        coverImagePath = null
    )
    val sampleMatches = listOf(
        com.shuhui.reader.core.network.DiscoverAndQuarkService.BookMetadataMatch(
            title = "南明史",
            author = "顾诚",
            coverUrl = "https://img9.doubanio.com/view/subject/l/public/s123456.jpg",
            source = "豆瓣读书",
            publisher = "中国青年出版社",
            year = "2011",
            isbn = "9787515303451"
        ),
        com.shuhui.reader.core.network.DiscoverAndQuarkService.BookMetadataMatch(
            title = "南明史（修订版）",
            author = "顾诚",
            coverUrl = "https://covers.openlibrary.org/b/id/987654-L.jpg",
            source = "Open Library",
            publisher = "光明日报出版社",
            year = "2019",
            isbn = "9787511212345"
        )
    )
    ShuHuiPreviewScaffold(
        isDark = false,
        selectedTab = MainTab.SHELF,
        overlay = {
            com.shuhui.reader.ui.shelf.MetadataEnrichSheet(
                visible = true,
                book = sampleBook,
                isLoading = false,
                candidates = sampleMatches,
                onApplySelected = { _, _, _, _ -> },
                onDismiss = {}
            )
        }
    ) {
        Box(modifier = Modifier.fillMaxSize())
    }
}

@Preview(name = "20 · 三角形图书馆图标预览", widthDp = 360, heightDp = 280, showBackground = true)
@Composable
fun TriangleLibraryIconPreview() {
    Row(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxSize()
                .background(Color.White)
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically)
        ) {
            androidx.compose.material3.Icon(
                painter = androidx.compose.ui.res.painterResource(com.shuhui.reader.R.drawable.ic_library_triangle),
                contentDescription = null,
                tint = Color(0xFF1F2937),
                modifier = Modifier.size(96.dp)
            )
            androidx.compose.material3.Icon(
                painter = androidx.compose.ui.res.painterResource(com.shuhui.reader.R.drawable.ic_library_triangle),
                contentDescription = null,
                tint = Color(0xFF1F2937),
                modifier = Modifier.size(24.dp)
            )
            Text("日间 (96dp / 24dp)", fontSize = 11.sp, color = Color.Gray)
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxSize()
                .background(Color(0xFF12161E))
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically)
        ) {
            androidx.compose.material3.Icon(
                painter = androidx.compose.ui.res.painterResource(com.shuhui.reader.R.drawable.ic_library_triangle),
                contentDescription = null,
                tint = Color(0xFFE5EDF9),
                modifier = Modifier.size(96.dp)
            )
            androidx.compose.material3.Icon(
                painter = androidx.compose.ui.res.painterResource(com.shuhui.reader.R.drawable.ic_library_triangle),
                contentDescription = null,
                tint = Color(0xFFE5EDF9),
                modifier = Modifier.size(24.dp)
            )
            Text("夜间 (96dp / 24dp)", fontSize = 11.sp, color = Color(0xFF9AA8C0))
        }
    }
}

@Preview(name = "21 · 搜网盘小电视图标预览", widthDp = 360, heightDp = 280, showBackground = true)
@Composable
fun PanTvIconPreview() {
    Row(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxSize()
                .background(Color.White)
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically)
        ) {
            androidx.compose.material3.Icon(
                painter = androidx.compose.ui.res.painterResource(com.shuhui.reader.R.drawable.ic_pan_tv),
                contentDescription = null,
                tint = Color(0xFF1F2937),
                modifier = Modifier.size(96.dp)
            )
            androidx.compose.material3.Icon(
                painter = androidx.compose.ui.res.painterResource(com.shuhui.reader.R.drawable.ic_pan_tv),
                contentDescription = null,
                tint = Color(0xFF1F2937),
                modifier = Modifier.size(24.dp)
            )
            Text("日间 (96dp / 24dp)", fontSize = 11.sp, color = Color.Gray)
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxSize()
                .background(Color(0xFF12161E))
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically)
        ) {
            androidx.compose.material3.Icon(
                painter = androidx.compose.ui.res.painterResource(com.shuhui.reader.R.drawable.ic_pan_tv),
                contentDescription = null,
                tint = Color(0xFFE5EDF9),
                modifier = Modifier.size(96.dp)
            )
            androidx.compose.material3.Icon(
                painter = androidx.compose.ui.res.painterResource(com.shuhui.reader.R.drawable.ic_pan_tv),
                contentDescription = null,
                tint = Color(0xFFE5EDF9),
                modifier = Modifier.size(24.dp)
            )
            Text("夜间 (96dp / 24dp)", fontSize = 11.sp, color = Color(0xFF9AA8C0))
        }
    }
}

@Preview(
    name = "22 · 书库与搜书导航（9 站实测精选）",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun BookSourcesNavSheetPreview() {
    ShuHuiPreviewScaffold(
        isDark = false,
        selectedTab = MainTab.DISCOVER,
        overlay = {
            com.shuhui.reader.ui.discover.BookSourcesNavSheet(
                visible = true,
                zLibLoggedIn = true,
                onSelectSite = {},
                onDismiss = {}
            )
        }
    ) {
        Box(modifier = Modifier.fillMaxSize())
    }
}

@Preview(
    name = "23 · 阅读设置（三栏分组整理版）",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun ReaderSettingsSheetPreview() {
    ShuHuiPreviewScaffold(
        isDark = false,
        selectedTab = MainTab.SHELF,
        overlay = {
            com.shuhui.reader.ui.reader.ReaderSettingsSheet(
                visible = true,
                prefs = ReaderPrefs(),
                offlineTranslateState = com.shuhui.reader.core.ai.OfflineTranslateUiState(),
                onToggleOfflineTranslate = {},
                onRetryOfflineTranslate = {},
                offlineTtsState = com.shuhui.reader.core.tts.OfflineTtsUiState(),
                onToggleOfflineTts = {},
                onRetryOfflineTts = {},
                onSelectOfflineTtsSpeaker = {},
                onUpdatePrefs = {},
                onPickCustomWallpaper = {},
                onDismiss = {}
            )
        }
    ) {
        Box(modifier = Modifier.fillMaxSize())
    }
}

@Preview(
    name = "24 · 统一设置中心（总览）",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun GeneralSettingsSheetPreview() {
    ShuHuiPreviewScaffold(
        isDark = false,
        selectedTab = MainTab.SHELF,
        overlay = {
            com.shuhui.reader.GeneralAppearanceAndHapticSheet(
                visible = true,
                prefs = ReaderPrefs(),
                zLibLoggedIn = true,
                zLibAccountLabel = "demo@example.com",
                offlineTranslateState = com.shuhui.reader.core.ai.OfflineTranslateUiState(),
                onToggleOfflineTranslate = {},
                onRetryOfflineTranslate = {},
                offlineTtsState = com.shuhui.reader.core.tts.OfflineTtsUiState(),
                onToggleOfflineTts = {},
                onRetryOfflineTts = {},
                onSelectOfflineTtsSpeaker = {},
                onUpdatePrefs = {},
                onDismiss = {},
                initialSection = com.shuhui.reader.UnifiedSettingsSection.ROOT
            )
        }
    ) {
        Box(modifier = Modifier.fillMaxSize())
    }
}

@Preview(
    name = "25 · 统一设置中心（账号与备份）",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun UnifiedSettingsAccountPreview() {
    ShuHuiPreviewScaffold(
        isDark = false,
        selectedTab = MainTab.SHELF,
        overlay = {
            com.shuhui.reader.GeneralAppearanceAndHapticSheet(
                visible = true,
                prefs = ReaderPrefs(autoBackupEnabled = true, autoBackupHour = 22, autoBackupMinute = 30, lastAutoBackupDate = "2026-12-28"),
                zLibLoggedIn = true,
                zLibAccountLabel = "z-library.sk",
                offlineTranslateState = com.shuhui.reader.core.ai.OfflineTranslateUiState(),
                onToggleOfflineTranslate = {},
                onRetryOfflineTranslate = {},
                offlineTtsState = com.shuhui.reader.core.tts.OfflineTtsUiState(),
                onToggleOfflineTts = {},
                onRetryOfflineTts = {},
                onSelectOfflineTtsSpeaker = {},
                onUpdatePrefs = {},
                onDismiss = {},
                initialSection = com.shuhui.reader.UnifiedSettingsSection.ACCOUNT_BACKUP
            )
        }
    ) {
        Box(modifier = Modifier.fillMaxSize())
    }
}

@Preview(
    name = "26 · 阅读菜单（极简 2 层 · 目录/AI/工具）",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun ReaderMenuHudPreview() {
    val bg = Color(0xFFF6EFE2)
    val accent = Color(0xFF8C5A32)
    val backdrop = top.yukonga.miuix.kmp.blur.rememberLayerBackdrop()
    MaterialTheme {
        CompositionLocalProvider(
            LocalIsDarkGlass provides false,
            LocalAppTheme provides APP_DAY_THEMES.first(),
            LocalChromeBackdrop provides backdrop
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(bg)
                        .padding(horizontal = 24.dp, vertical = 104.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text(
                            text = "　　睁开眼。\n\n　　看了眼时钟，已经过了十点半。\n\n　　睡过头了！保奈美慌忙跃起。幼儿园说最晚不能超过十点入园。闹钟怎么没响呢？\n\n　　“晨会十点开始。为了让孩子生活有规律，顺利融入集体生活，请一定让孩子准时入园。休息日也要早起，不要打乱作息。”\n\n　　薰从今年四月起开始上琴美幼儿园，入园手册的开头用粗体字这么写着。这还是选了上学时间比较晚的，有的幼儿园要求八点四十五分前必须入园。",
                            fontSize = 18.5.sp,
                            lineHeight = 32.sp,
                            color = Color(0xFF282018)
                        )
                    }
                }
                Box(modifier = Modifier.align(Alignment.TopCenter)) {
                    com.shuhui.reader.ui.reader.ReaderHudTopBar(
                        title = "圣母（日本“抑压推理”代表作）",
                        subtitle = "第 4 章 · 18%",
                        isDragging = false,
                        isPlayingTts = false,
                        isBookmarked = false,
                        accent = accent,
                        isDark = false,
                        backdrop = backdrop,
                        onBack = {},
                        onStartTts = {},
                        onToggleBookmark = {}
                    )
                }
                Box(modifier = Modifier.align(Alignment.BottomCenter)) {
                    com.shuhui.reader.ui.reader.ReaderHudBottomPanel(
                        chapterCount = 22,
                        activeSliderChapter = 3,
                        accent = accent,
                        isDark = false,
                        backdrop = backdrop,
                        showAiButton = true,
                        onPrevChapter = {},
                        onNextChapter = {},
                        onSliderChange = {},
                        onSliderFinish = {},
                        onOpenToc = {},
                        onOpenAiMenu = {},
                        onOpenToolsMenu = {}
                    )
                }
            }
        }
    }
}

@Preview(
    name = "27 · 阅读 AI 快捷面板",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun ReaderAiQuickSheetPreview() {
    ShuHuiPreviewScaffold(
        isDark = false,
        selectedTab = MainTab.SHELF,
        overlay = {
            com.shuhui.reader.ui.reader.ReaderAiQuickSheet(
                visible = true,
                chapterTitle = "第 1 章",
                accent = Color(0xFF8C5A32),
                isDark = false,
                onRequestRecap = {},
                onOpenChapterAi = {},
                onOpenAiSettings = {},
                onDismiss = {}
            )
        }
    ) {
        Box(modifier = Modifier.fillMaxSize())
    }
}

@Preview(
    name = "28 · 阅读工具面板",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun ReaderToolsSheetPreview() {
    ShuHuiPreviewScaffold(
        isDark = false,
        selectedTab = MainTab.SHELF,
        overlay = {
            com.shuhui.reader.ui.reader.ReaderToolsQuickSheet(
                visible = true,
                prefs = ReaderPrefs(),
                effectiveIsNight = false,
                isFixedLayout = false,
                glossaryCount = 5,
                accent = Color(0xFF8C5A32),
                isDark = false,
                onToggleNight = {},
                onOpenSettings = {},
                onOpenSearch = {},
                onSelectPageMode = {},
                onSelectBilingualMode = {},
                onOpenGlossary = {},
                onDismiss = {}
            )
        }
    ) {
        Box(modifier = Modifier.fillMaxSize())
    }
}

@Preview(
    name = "29 · AI 引导浮条（章末 & 前情提要 · 主题统一）",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun ReaderAiGuidePillsPreview() {
    val bg = Color(0xFFF6EFE2)
    val accent = APP_DAY_THEMES.first().accent
    val backdrop = top.yukonga.miuix.kmp.blur.rememberLayerBackdrop()
    MaterialTheme {
        CompositionLocalProvider(
            LocalIsDarkGlass provides false,
            LocalAppTheme provides APP_DAY_THEMES.first(),
            LocalChromeBackdrop provides backdrop
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(bg)
                    .padding(horizontal = 18.dp, vertical = 56.dp)
            ) {
                // 顶部展示点击引导条后展开的前情提要卡片
                com.shuhui.reader.ui.reader.NoSpoilerRecapCard(
                    visible = true,
                    isLoading = false,
                    recapText = "· 主线处境：保奈美早晨惊醒发现女儿薰的幼儿园快要迟到，急忙出门。\n· 关键人物：母亲保奈美、女儿薰（刚入读琴美幼儿园）。\n· 停在哪儿：正要匆忙准备带薰赶去幼儿园。",
                    errorText = null,
                    isDark = false,
                    accent = accent,
                    onRefresh = {},
                    onDismiss = {},
                    modifier = Modifier.align(Alignment.TopCenter)
                )

                // 底部对比两条同款主题色引导浮条
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text(
                        text = "隔天重开时（默认仅显示下面这条轻巧引导，点击才生成）：",
                        fontSize = 11.5.sp,
                        color = Color(0xFF7A6D5D)
                    )
                    com.shuhui.reader.ui.reader.ReaderAiGuidePill(
                        label = "欢迎回来 · 让小荟做个前情提要",
                        accent = accent,
                        isDark = false,
                        backdrop = backdrop,
                        onClick = {},
                        onDismiss = {}
                    )
                    androidx.compose.foundation.layout.Spacer(Modifier.height(6.dp))
                    Text(
                        text = "读到章末时（同款样式与配色）：",
                        fontSize = 11.5.sp,
                        color = Color(0xFF7A6D5D)
                    )
                    com.shuhui.reader.ui.reader.ReaderAiGuidePill(
                        label = "本章已读完 · 让小荟帮你梳理",
                        accent = accent,
                        isDark = false,
                        backdrop = backdrop,
                        onClick = {},
                        onDismiss = {}
                    )
                }
            }
        }
    }
}

@Preview(
    name = "30 · 小荟 AI 知识梳理（主题配色统一版）",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun AiSummaryOutputPreview() {
    ShuHuiPreviewScaffold(
        isDark = false,
        selectedTab = MainTab.SHELF,
        overlay = {
            com.shuhui.reader.ui.sheets.AiInsightBottomSheet(
                visible = true,
                bookTitle = "圣母",
                isBookLevel = false,
                defaultViewPref = "cards",
                record = AiSummaryRecord(
                    key = "ch_0",
                    title = "第 1 章",
                    headline = "失眠惊醒的清晨，拉开了过度保护的序幕",
                    summary = "母亲保奈美在十点半惊醒，围绕幼儿园迟到与日常规矩的焦虑迅速铺开。作者用极克制的生活细节建立起紧绷气氛，为后续家庭与校园事件埋下情绪引线。",
                    cards = listOf(
                        AiKnowledgeCard("关键人物", "保奈美", "对女儿薰高度紧张的母亲，哪怕迟到半小时也会产生强烈失控感。", "睡过头了！保奈美慌忙跃起。"),
                        AiKnowledgeCard("情节伏笔", "闹钟为何没响", "看似普通的早晨疏漏，悄悄暗示着人物连日疲惫或潜在异常。")
                    ),
                    flow = listOf(
                        AiFlowStep("起因", "过点惊醒", "时钟已过十点半，打破原有晨间秩序"),
                        AiFlowStep("发展", "规矩压力", "回想起幼儿园手册里严苛的入园时间")
                    ),
                    questions = listOf("为什么作者开篇花笔墨描写「入园手册」的字眼？")
                ),
                isLoading = false,
                errorMessage = null,
                followUpHistory = listOf(
                    ChatTurn("user", "这里的「晨会十点开始」有什么作用？"),
                    ChatTurn("assistant", "它让迟到从「小失误」变成了具体的规则压力，既能看出保奈美的紧绷性格，也为后面的情绪转折做好铺垫。")
                ),
                streamingAnswer = "",
                isAskingFollowUp = false,
                onRetry = {},
                onOpenAiSettings = {},
                onSendFollowUp = {},
                onExportMarkdown = { "" },
                onShowToast = { _, _ -> },
                onDismiss = {},
                podcastScript = "这一章其实挺抓人的。保奈美一睁眼发现已经十点半了，第一反应不是自己没睡好，而是幼儿园那条十点前入园的死规矩。你有没有注意到，作者连闹钟为什么没响都没有急着解释，反而花了几行写手册上的粗体字……"
            )
        }
    ) {
        Box(modifier = Modifier.fillMaxSize())
    }
}

@Preview(
    name = "31 · 人物关系小卡（零剧透）",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun CharacterCardsSheetPreview() {
    ShuHuiPreviewScaffold(
        isDark = false,
        selectedTab = MainTab.SHELF,
        overlay = {
            com.shuhui.reader.ui.reader.CharacterCardsBottomSheet(
                visible = true,
                bookTitle = "圣母",
                chapterTitle = "第 1 章",
                isLoading = false,
                items = listOf(
                    CharacterCardItem("保奈美", "母亲", "主人公，薰的母亲", "第 1 章", "对女儿高度紧张，因迟到陷入强烈自责与不安。"),
                    CharacterCardItem("薰", "女儿", "保奈美的女儿", "第 1 章", "今年四月刚入读琴美幼儿园。")
                ),
                errorText = null,
                onRefresh = {},
                onDismiss = {}
            )
        }
    ) {
        Box(modifier = Modifier.fillMaxSize())
    }
}

@Preview(
    name = "32 · 我的读后感草稿",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun BookReviewDraftSheetPreview() {
    ShuHuiPreviewScaffold(
        isDark = false,
        selectedTab = MainTab.SHELF,
        overlay = {
            com.shuhui.reader.ui.sheets.BookReviewDraftSheet(
                visible = true,
                bookTitle = "圣母",
                usedHighlightCount = 6,
                isLoading = false,
                draftText = "读到保奈美睁眼发现已经十点半时，我一下就被那种日常失控感拽了进去。书里反复出现的「晨会十点开始」，与其说是幼儿园规矩，更像悬在她头顶的尺子。\n\n我划下的那几句大多和她的紧绷有关——当一个人把所有注意力都钉在不出差错上，反而更容易在最细小的疏漏前崩溃。往后读下去，我很想知道这份过度保护会把她带向哪里。",
                errorText = null,
                onShowToast = { _, _ -> },
                onRefresh = {},
                onDismiss = {}
            )
        }
    ) {
        Box(modifier = Modifier.fillMaxSize())
    }
}

@Preview(
    name = "33 · 划线复习闪卡",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun FlashcardReviewSheetPreview() {
    ShuHuiPreviewScaffold(
        isDark = false,
        selectedTab = MainTab.SHELF,
        overlay = {
            com.shuhui.reader.ui.sheets.FlashcardReviewSheet(
                visible = true,
                bookTitle = "圣母",
                isLoading = false,
                card = FlashcardItem(
                    question = "作者开篇为什么花笔墨描写「入园手册」上的粗体字？",
                    answer = "用冰冷具体的规则强化母亲的心理压力，让一次普通的睡过头显得像重大失控，同时为后文人物偏执的保护行为做铺垫。",
                    quote = "晨会十点开始。为了让孩子生活有规律……"
                ),
                isFlipped = true,
                errorText = null,
                onFlip = {},
                onDismiss = {}
            )
        }
    ) {
        Box(modifier = Modifier.fillMaxSize())
    }
}


@Preview(
    name = "34 · 空书架试读与跨书入口",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun BookshelfEmptyAndAskPreview() {
    ShuHuiPreviewScaffold(
        isDark = false,
        selectedTab = MainTab.SHELF
    ) {
        BookshelfPage(
            books = emptyList(),
            sort = ShelfSort.RECENT,
            isExpanded = false,
            isListView = false,
            dissolvingBookId = null,
            onToggleExpanded = {},
            onChangeSort = {},
            onToggleListView = {},
            onOpenBook = {},
            onInspectBookDetail = {},
            onConfirmDissolveDelete = {},
            onImportSingleFile = {},
            onImportFolder = {},
            onOpenQuarkDrive = {},
            onOpenAiSettings = {},
            onOpenGeneralSettings = {},
            onOpenCrossBookAsk = {},
            onTrySampleBook = {}
        )
    }
}

@Preview(
    name = "35 · 跨书问问弹窗",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun CrossBookAskSheetPreview() {
    val sampleHits = listOf(
        com.shuhui.reader.core.store.CrossBookHit(
            bookId = "b1",
            bookTitle = "圣母",
            chapterIndex = 2,
            chapterTitle = "第三章 · 入园手册",
            sourceType = "MARK",
            snippet = "她把十点前的作息一条条钉在厨房的白板上，仿佛只要秩序还在，失控就进不了这扇门。",
            score = 5.4
        ),
        com.shuhui.reader.core.store.CrossBookHit(
            bookId = "b2",
            bookTitle = "古典散文三篇",
            chapterIndex = 2,
            chapterTitle = "湖心亭看雪 · 张岱",
            sourceType = "BODY",
            snippet = "大雪三日，湖中人鸟声俱绝。是日更定矣，余挐一小舟，拥毳衣炉火，独往湖心亭看雪。",
            score = 4.2
        ),
        com.shuhui.reader.core.store.CrossBookHit(
            bookId = "b3",
            bookTitle = "小王子",
            chapterIndex = 1,
            chapterTitle = "第二章 · B612 与玫瑰",
            sourceType = "CARD",
            snippet = "建立联系与独处：在沙漠与星球之间，小王子发现真正的孤独并非无人陪伴，而是失去羁绊。",
            score = 3.8
        )
    )
    ShuHuiPreviewScaffold(
        isDark = false,
        dayThemeId = "day_porcelain",
        selectedTab = MainTab.SHELF,
        overlay = {
            com.shuhui.reader.ui.sheets.CrossBookAskBottomSheet(
                visible = true,
                books = emptyList(),
                query = "这几本书怎么看待孤独和秩序？",
                isLoading = false,
                answer = "在《圣母》里，秩序是保奈美抵御不安与孤立的盾牌——她用严苛作息把生活牢牢钉在轨道上；而在《古典散文三篇》的《湖心亭看雪》中，张岱反而在人鸟声俱绝的雪夜独处里获得辽阔自由；《小王子》则进一步区分了物理独处与失去联结后的精神孤独。",
                matchedTitles = listOf("圣母", "古典散文三篇", "小王子"),
                error = null,
                onAsk = {},
                onClear = {},
                onOpenBook = {},
                onDismiss = {},
                scope = com.shuhui.reader.core.store.CrossBookSearchScope.READ_AND_NOTES,
                matchedHits = sampleHits
            )
        }
    ) {
        Box(modifier = Modifier.fillMaxSize())
    }
}

@Preview(
    name = "35b · 跨书问问空态（动态书架示范与最近问过）",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun CrossBookAskSheetEmptyPreview() {
    val sampleBooks = listOf(
        BookItem(
            id = "b1", sha256 = "s1", title = "长安的荔枝", author = "马伯庸",
            format = BookFormat.EPUB, addedAt = 100L, lastReadAt = 300L
        ),
        BookItem(
            id = "b2", sha256 = "s2", title = "万历十五年", author = "黄仁宇",
            format = BookFormat.EPUB, addedAt = 90L, lastReadAt = 200L
        )
    )
    ShuHuiPreviewScaffold(
        isDark = false,
        dayThemeId = "day_porcelain",
        selectedTab = MainTab.SHELF,
        overlay = {
            com.shuhui.reader.ui.sheets.CrossBookAskBottomSheet(
                visible = true,
                books = sampleBooks,
                query = "",
                isLoading = false,
                answer = "",
                matchedTitles = emptyList(),
                error = null,
                onAsk = {},
                onClear = {},
                onOpenBook = {},
                onDismiss = {},
                scope = com.shuhui.reader.core.store.CrossBookSearchScope.READ_AND_NOTES,
                recentQueries = listOf("这几本书怎么看待孤独和秩序？", "体制与个人命运")
            )
        }
    ) {
        Box(modifier = Modifier.fillMaxSize())
    }
}

@Preview(
    name = "36 · AI 两段式先出摘要与存笔记",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun AiSummaryTwoStagePreview() {
    ShuHuiPreviewScaffold(
        isDark = false,
        selectedTab = MainTab.SHELF,
        overlay = {
            AiInsightBottomSheet(
                visible = true,
                isBookLevel = false,
                bookTitle = "圣母",
                record = AiSummaryRecord(
                    key = "ch_0",
                    title = "第 1 章 晨会十点开始",
                    headline = "迟到半小时引发的失控感",
                    summary = "保奈美睁眼发现已过十点半，围绕幼儿园入园规矩的细微焦虑迅速放大，展现出她对秩序的高度紧绷。",
                    cards = emptyList(),
                    flow = emptyList(),
                    questions = emptyList(),
                    paceTag = "慢热铺陈",
                    podcastScript = "这一章其实挺抓人的。保奈美一睁眼发现已经十点半了，第一反应不是自己没睡好，而是幼儿园那条十点前入园的死规矩……"
                ),
                isLoading = false,
                isLoadingDetails = true,
                errorMessage = null,
                followUpHistory = emptyList(),
                streamingAnswer = "",
                isAskingFollowUp = false,
                defaultViewPref = "cards",
                onRetry = {},
                onOpenAiSettings = {},
                onSendFollowUp = {},
                onExportMarkdown = { "" },
                onShowToast = { _, _ -> },
                onDismiss = {},
                onMoveToBackground = {},
                onSaveAsNote = {},
                isSavedAsNote = false
            )
        }
    ) {
        Box(modifier = Modifier.fillMaxSize())
    }
}

@Preview(
    name = "37 · 30 秒配好 AI 新手引导",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun AiSetupGuideSheetPreview() {
    ShuHuiPreviewScaffold(
        isDark = false,
        selectedTab = MainTab.SHELF,
        overlay = {
            com.shuhui.reader.ui.sheets.AiSetupGuideBottomSheet(
                visible = true,
                onOpenFreePreset = {},
                onDismiss = {}
            )
        }
    ) {
        Box(modifier = Modifier.fillMaxSize())
    }
}

@Preview(
    name = "38 · 模型下载与缓存管理",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun ModelStorageManagementPreview() {
    ShuHuiPreviewScaffold(
        isDark = false,
        selectedTab = MainTab.SHELF,
        overlay = {
            com.shuhui.reader.core.glass.LiquidGlassBottomSheet(
                visible = true,
                title = "听书与翻译",
                subtitle = "模型体积 · 断点续传 · 存储管理",
                onDismiss = {}
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    com.shuhui.reader.ui.sheets.OfflineTranslateSwitchCard(
                        enabled = true,
                        state = com.shuhui.reader.core.ai.OfflineTranslateUiState(
                            stage = com.shuhui.reader.core.ai.OfflineModelStage.DOWNLOADING,
                            downloadedBytes = 420L * 1024L * 1024L,
                            totalBytes = 1286L * 1024L * 1024L,
                            speedBytesPerSec = 6L * 1024L * 1024L
                        ),
                        onToggle = {},
                        onRetry = {},
                        onCancelDownload = {}
                    )
                    com.shuhui.reader.ui.sheets.OfflineTtsSwitchCard(
                        enabled = false,
                        state = com.shuhui.reader.core.tts.OfflineTtsUiState(
                            stage = com.shuhui.reader.core.ai.OfflineModelStage.OFF,
                            downloadedBytes = 48L * 1024L * 1024L,
                            totalBytes = 163L * 1024L * 1024L
                        ),
                        onToggle = {},
                        onRetry = {},
                        onCancelDownload = {}
                    )
                    com.shuhui.reader.ui.sheets.ModelAndCacheStorageCard(
                        offlineTranslateBytes = 420L * 1024L * 1024L,
                        offlineTtsBytes = 48L * 1024L * 1024L,
                        aiCacheBytes = 256L * 1024L,
                        aiCacheBookCount = 4,
                        bilingualTempBytes = 1800L * 1024L,
                        onClearOfflineTranslate = {},
                        onClearOfflineTts = {},
                        onClearAiCache = {},
                        onClearBilingualTemp = {}
                    )
                }
            }
        }
    ) {
        Box(modifier = Modifier.fillMaxSize())
    }
}


private val PREVIEW_WEB_NOVEL_SOURCES = listOf(
    com.shuhui.reader.core.webnovel.WebNovelSource(
        id = "src_1",
        name = "笔趣精选源",
        baseUrl = "https://example-biqu.org",
        group = "玄幻都市",
        enabled = true,
        exploreUrl = "玄幻榜::/rank/xuanhuan\n仙侠榜::/rank/xianxia\n都市榜::/rank/dushi\n完本榜::/full",
        lastLatencyMs = 186L,
        lastStatusOk = true
    ),
    com.shuhui.reader.core.webnovel.WebNovelSource(
        id = "src_2",
        name = "轻文书库",
        baseUrl = "https://example-light.org",
        group = "轻小说",
        enabled = true,
        ruleSearch = com.shuhui.reader.core.webnovel.WebNovelRuleSearch(bookList = "@XPath://div[@class='book']"),
        lastLatencyMs = 312L,
        lastStatusOk = true
    ),
    com.shuhui.reader.core.webnovel.WebNovelSource(
        id = "src_js",
        name = "起点风格 JS 源",
        baseUrl = "https://example-js.org",
        group = "连载",
        enabled = true,
        searchUrl = "/search?q={{key}}<js>result</js>",
        lastLatencyMs = 468L,
        lastStatusOk = true
    ),
    com.shuhui.reader.core.webnovel.WebNovelSource(
        id = "src_3",
        name = "旧站备用",
        baseUrl = "https://example-old.net",
        group = "备用",
        enabled = false,
        lastStatusOk = false
    )
)

private val PREVIEW_WEB_NOVEL_RESULTS = listOf(
    com.shuhui.reader.core.webnovel.WebNovelSearchResult(
        id = "wn_1",
        sourceId = "src_1",
        sourceName = "笔趣精选源",
        title = "长夜余火",
        author = "爱潜水的乌贼",
        bookUrl = "https://example/1",
        latestChapter = "第 882 章 终局之前",
        categoryOrStatus = "科幻 · 完结",
        wordCount = "218 万字",
        intro = "灰土之上，旧日文明的余烬在黑夜里缓缓亮起。"
    ),
    com.shuhui.reader.core.webnovel.WebNovelSearchResult(
        id = "wn_2",
        sourceId = "src_2",
        sourceName = "轻文书库",
        title = "玄鉴仙族",
        author = "季越人",
        bookUrl = "https://example/2",
        latestChapter = "第 1045 章 望月楼台",
        categoryOrStatus = "仙侠 · 连载",
        wordCount = "342 万字",
        intro = "一面残破铜镜，照见家族百年起落与修仙长路。"
    ),
    com.shuhui.reader.core.webnovel.WebNovelSearchResult(
        id = "wn_3",
        sourceId = "src_1",
        sourceName = "笔趣精选源",
        title = "诡秘之主",
        author = "爱潜水的乌贼",
        bookUrl = "https://example/3",
        latestChapter = "完本感言",
        categoryOrStatus = "奇幻 · 完结",
        wordCount = "446 万字",
        intro = "蒸汽与机械的浪潮中，谁能触及非凡？"
    )
)

@Preview(
    name = "找书 · 网文空态（未导入书源）",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun WebNovelEmptyPreview() {
    ShuHuiPreviewScaffold(isDark = false, dayThemeId = "day_porcelain", selectedTab = MainTab.DISCOVER) {
        DiscoverPage(
            discoverService = null,
            rankings = emptyList(),
            isLoadingRank = false,
            activeSource = "微信读书",
            activeCategory = "飙升",
            onSelectSourceAndCategory = { _, _ -> },
            onClickRankBook = {},
            onOpenAnnasBrowser = {},
            onOpenQuarkDrive = {},
            initialWebNovelOpen = true,
            webNovelSources = emptyList(),
            webNovelResults = emptyList()
        )
    }
}

@Preview(
    name = "找书 · 网文搜索结果列表",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun WebNovelResultsPreview() {
    ShuHuiPreviewScaffold(isDark = false, dayThemeId = "day_porcelain", selectedTab = MainTab.DISCOVER) {
        DiscoverPage(
            discoverService = null,
            rankings = emptyList(),
            isLoadingRank = false,
            activeSource = "微信读书",
            activeCategory = "飙升",
            onSelectSourceAndCategory = { _, _ -> },
            onClickRankBook = {},
            onOpenAnnasBrowser = {},
            onOpenQuarkDrive = {},
            initialWebNovelOpen = true,
            webNovelSources = PREVIEW_WEB_NOVEL_SOURCES,
            webNovelResults = PREVIEW_WEB_NOVEL_RESULTS,
            webNovelActiveExploreTitle = "玄幻榜"
        )
    }
}

@Preview(
    name = "找书 · 网文书源管理弹窗（含一键检测/清失效/仅静态与 XPath/JS 徽章）",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun WebNovelSourceManagerSheetPreview() {
    ShuHuiPreviewScaffold(
        isDark = false,
        dayThemeId = "day_porcelain",
        selectedTab = MainTab.DISCOVER,
        overlay = {
            com.shuhui.reader.ui.discover.WebNovelSourceManagerSheet(
                visible = true,
                sources = PREVIEW_WEB_NOVEL_SOURCES,
                onDismiss = {}
            )
        }
    ) {
        Box(modifier = Modifier.fillMaxSize())
    }
}

@Preview(
    name = "找书 · 网文书源管理（批量真搜测活中）",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun WebNovelSourceManagerCheckingPreview() {
    ShuHuiPreviewScaffold(
        isDark = true,
        nightThemeId = "night_twilight",
        selectedTab = MainTab.DISCOVER,
        overlay = {
            com.shuhui.reader.ui.discover.WebNovelSourceManagerSheet(
                visible = true,
                sources = PREVIEW_WEB_NOVEL_SOURCES,
                isChecking = true,
                checkDone = 18,
                checkTotal = 42,
                checkOkCount = 12,
                onDismiss = {}
            )
        }
    ) {
        Box(modifier = Modifier.fillMaxSize())
    }
}

@Preview(
    name = "设置 · 问题反馈与 Bug 收集弹窗（日间）",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun BugReportBottomSheetDayPreview() {
    val sampleCrashes = listOf(
        com.shuhui.reader.core.diagnostics.CrashLogRecord(
            id = "crash_demo_1",
            timestamp = System.currentTimeMillis() - 3600_000L,
            threadName = "main",
            exceptionSummary = "IllegalStateException: RenderNode self-sampling guard triggered",
            stackTrace = "java.lang.IllegalStateException: demo stacktrace\n\tat com.shuhui.reader.MainActivity.onCreate(MainActivity.kt:120)",
            appVersion = "v1.4.06 (156)",
            deviceInfo = "realme RMX5010 · Android 17 (API 37)"
        )
    )
    val sampleFeedbacks = listOf(
        com.shuhui.reader.core.diagnostics.SavedBugFeedback(
            id = "fb_demo_1",
            createdAt = System.currentTimeMillis() - 7200_000L,
            category = "网文书源",
            description = "部分 XPath 书源在搜索结果页未匹配到作者字段",
            steps = "1. 导入书源\n2. 搜索庆余年",
            reportMarkdown = "# 书荟 Bug 反馈"
        )
    )
    ShuHuiPreviewScaffold(
        isDark = false,
        dayThemeId = "day_porcelain",
        selectedTab = MainTab.SHELF,
        overlay = {
            com.shuhui.reader.ui.sheets.BugReportBottomSheet(
                visible = true,
                crashLogs = sampleCrashes,
                savedFeedbacks = sampleFeedbacks,
                extraContextSummary = "书架藏书: 12 本 · 网文书源: 24 个",
                onDismiss = {}
            )
        }
    ) {
        Box(modifier = Modifier.fillMaxSize())
    }
}

@Preview(
    name = "设置 · 问题反馈与 Bug 收集弹窗（夜间）",
    showBackground = true,
    widthDp = 412,
    heightDp = 915
)
@Composable
fun BugReportBottomSheetNightPreview() {
    ShuHuiPreviewScaffold(
        isDark = true,
        nightThemeId = "night_twilight",
        selectedTab = MainTab.SHELF,
        overlay = {
            com.shuhui.reader.ui.sheets.BugReportBottomSheet(
                visible = true,
                crashLogs = emptyList(),
                savedFeedbacks = emptyList(),
                extraContextSummary = "书架藏书: 12 本 · 运行正常",
                onDismiss = {}
            )
        }
    ) {
        Box(modifier = Modifier.fillMaxSize())
    }
}
