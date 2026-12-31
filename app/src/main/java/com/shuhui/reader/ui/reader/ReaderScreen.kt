package com.shuhui.reader.ui.reader

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.os.BatteryManager
import android.os.ParcelFileDescriptor
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedRectangle
import com.shuhui.reader.core.ai.OfflineTranslateUiState
import com.shuhui.reader.core.glass.*
import com.shuhui.reader.core.haptics.LocalHapticEngine
import com.shuhui.reader.core.model.*
import com.shuhui.reader.core.tts.TtsUiState
import com.shuhui.reader.ui.sheets.OfflineTranslateSwitchCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipFile
import kotlin.math.roundToInt

data class PaginatedSlice(
    val paragraphIndex: Int,
    val text: String,
    val isContinuation: Boolean = false
)

data class ReaderPageLayout(
    val pageIndex: Int,
    val columns: List<List<PaginatedSlice>> // 手机 1 栏，宽屏/平板可自动 2 栏分栏排版！
)

data class ParagraphSelectionHit(
    val paragraphIndex: Int,
    val paragraphText: String,
    val anchorYFraction: Float
)

data class RenderedSliceLayout(
    val paragraphIndex: Int,
    val sliceText: String,
    val originX: Float,
    val originY: Float,
    val layoutResult: androidx.compose.ui.text.TextLayoutResult,
    val flatStartOffset: Int
)

data class CharSelectionState(
    val startFlat: Int,
    val endFlat: Int,
    val selectedText: String,
    val anchorParagraphIndex: Int,
    val anchorYFraction: Float,
    val startHandlePos: Offset,
    val endHandlePos: Offset
)

private data class PreviewPageMeta(
    val title: String,
    val layout: ReaderPageLayout,
    val pageNumber: Int,
    val totalPages: Int
)

@Composable
private fun rememberDownsampledWallpaper(wallpaperId: String, path: String?): Bitmap? {
    val bmp by produceState<Bitmap?>(initialValue = null, wallpaperId, path) {
        value = if (wallpaperId == "custom" && !path.isNullOrBlank()) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val f = File(path)
                    if (!f.exists()) return@runCatching null
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(f.absolutePath, bounds)
                    val maxEdge = maxOf(bounds.outWidth, bounds.outHeight)
                    var sample = 1
                    while (maxEdge / sample > 1440) {
                        sample *= 2
                    }
                    val opts = BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = Bitmap.Config.RGB_565
                    }
                    BitmapFactory.decodeFile(f.absolutePath, opts)
                }.getOrNull()
            }
        } else null
    }
    return bmp
}

data class FullTextSearchHit(
    val chapterIndex: Int,
    val chapterTitle: String,
    val snippet: String
)

/**
 * 规格 1.4 全屏阅读器层：
 * - 分栏排版 + 3D 对角仿真折页翻页（含 ~10% 纸背透印、页眉页脚与四边留白一起翻动）+ 上下连续滚动模式
 * - 顶部信息栏（章节标题、进度条）与底部信息栏（电量、页码/百分比、时间）
 * - 阅读菜单：顶栏（返回/书名/听书/书签）+ 底部液态玻璃工具条（目录/搜索/AI/滚动/设置/夜间 + 章节进度滑块）
 * - 长按段落弹出液态玻璃胶囊：收藏书摘 / AI 解读 / 从此段听书 / 复制
 * - 可拖动护眼标尺、0-55% 护眼暗调、6 套主题（含纯黑 OLED）、壁纸与透明度、全套字体字重间距排版、自动滚动 1x-3x、常亮、音量键翻页
 * - 听书浮条 + 6.5s 章末 AI 浮条（三态自动升级「秒开梳理」）
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ReaderFullScreenOverlay(
    book: BookItem,
    prefs: ReaderPrefs,
    bookmarks: List<BookmarkEntry>,
    ttsState: TtsUiState,
    externalVolumeTurnSignal: Int,
    onConsumeVolumeSignal: () -> Unit,
    readChapterBody: (Int) -> String,
    isChapterAiCached: (Int) -> Boolean,
    isAiGenerating: Boolean,
    onCloseReader: () -> Unit,
    onUpdateProgress: (chapterIdx: Int, pageIdx: Int, progress: Float) -> Unit,
    onUpdatePrefs: (ReaderPrefs) -> Unit,
    onPickCustomWallpaper: () -> Unit,
    onTogglePageBookmark: (chapterIdx: Int, pageIdx: Int, previewText: String) -> Unit,
    onSaveExcerpt: (chapterIdx: Int, pageIdx: Int, quote: String) -> Unit,
    onDeleteBookmark: (String) -> Unit,
    onOpenChapterAi: (chapterIdx: Int) -> Unit,
    onOpenCharacterCards: (chapterIdx: Int) -> Unit = {},
    getChapterPaceTag: (chapterIdx: Int) -> String = { "" },
    onOpenParagraphAi: (chapterTitle: String, selectedPara: String, beforeCtx: String, afterCtx: String) -> Unit,
    onBindTtsParagraphs: (List<String>, (Int) -> Unit, () -> Unit, String, String, String?) -> Unit,
    onStartTtsFromParagraph: (Int) -> Unit,
    onToggleTtsPlay: () -> Unit,
    onTtsPrev: () -> Unit,
    onTtsNext: () -> Unit,
    onTtsCycleSpeed: () -> Unit,
    onTtsCycleSleep: () -> Unit,
    onTtsStop: () -> Unit,
    onChapterStableDwellReached: (chapterIdx: Int) -> Unit,
    onChapterHalfwayReached: (nextChapterIdx: Int) -> Unit = {},
    onReadingMinuteTick: () -> Unit,
    onShowToast: (String, ToastLevel) -> Unit,
    offlineTranslateState: OfflineTranslateUiState = OfflineTranslateUiState(),
    onToggleOfflineTranslate: (Boolean) -> Unit = {},
    onRetryOfflineTranslate: () -> Unit = {},
    offlineTtsState: com.shuhui.reader.core.tts.OfflineTtsUiState = com.shuhui.reader.core.tts.OfflineTtsUiState(),
    onToggleOfflineTts: (Boolean) -> Unit = {},
    onRetryOfflineTts: () -> Unit = {},
    onSelectOfflineTtsSpeaker: (Int) -> Unit = {},
    onOpenTranslateText: (String) -> Unit = {},
    recapState: com.shuhui.reader.MainViewModel.RecapUiState = com.shuhui.reader.MainViewModel.RecapUiState(),
    onRequestRecap: (Int) -> Unit = {},
    onDismissRecap: () -> Unit = {},
    bilingualTranslations: Map<String, String> = emptyMap(),
    isTranslatingBilingual: Boolean = false,
    onRequestBilingualTranslate: (Int, Map<Int, String>) -> Unit = { _, _ -> },
    bookGlossary: List<GlossaryTerm> = emptyList(),
    isExtractingGlossary: Boolean = false,
    onAddGlossaryTerm: (GlossaryTerm) -> Unit = {},
    onDeleteGlossaryTerm: (GlossaryTerm) -> Unit = {},
    onExtractGlossaryForChapter: (Int) -> Unit = {},
    onClearBilingualCache: () -> Unit = {},
    readerJumpSignal: Triple<Int, Int, Int>? = null,
    onConsumeReaderJumpSignal: () -> Unit = {},
    aiConfig: AiConfig = AiConfig(),
    onOpenAiSettings: () -> Unit = {},
    onEnsureWebNovelChapter: (chapterIdx: Int) -> Unit = {}
) {
    val context = LocalContext.current
    val haptics = LocalHapticEngine.current
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val readerBackdrop = rememberLayerBackdrop {
        drawContent()
    }

    var chapterIndex by remember(book.id) { mutableIntStateOf(book.currentChapter.coerceIn(0, (book.chapters.size - 1).coerceAtLeast(0))) }
    var pageInChapter by remember(book.id) { mutableIntStateOf(book.currentPageInChapter.coerceAtLeast(0)) }
    var scrollFirstVisibleParaIdx by remember(book.id) { mutableIntStateOf(0) }
    var focusBlockIndex by remember(book.id) { mutableIntStateOf(0) }
    var pendingJumpParaIdx by remember(book.id) { mutableStateOf<Int?>(null) }
    var navBackStack by remember(book.id) { mutableStateOf<List<Pair<Int, Int>>>(emptyList()) }
    var navForwardStack by remember(book.id) { mutableStateOf<List<Pair<Int, Int>>>(emptyList()) }
    var activeFootnote by remember(book.id) { mutableStateOf<FootnotePreview?>(null) }
    val chapterPaginationCache = remember(book.id) { android.util.LruCache<String, List<ReaderPageLayout>>(12) }

    var menuVisible by remember { mutableStateOf(false) }
    var activeSheet by remember { mutableStateOf<String?>(null) } // "toc" | "search" | "settings"
    var selectedParagraph by remember { mutableStateOf<ParagraphSelectionHit?>(null) }
    var charSelection by remember { mutableStateOf<CharSelectionState?>(null) }
    var programmaticTurnSignal by remember { mutableIntStateOf(0) }

    // 合并外部音量键翻页信号（专注模式下切换上/下一段）
    LaunchedEffect(externalVolumeTurnSignal) {
        if (externalVolumeTurnSignal != 0) {
            if (menuVisible) menuVisible = false
            if (prefs.pageMode == PageTurnMode.FOCUS) {
                focusBlockIndex = (focusBlockIndex + externalVolumeTurnSignal).coerceAtLeast(0)
            } else {
                programmaticTurnSignal = externalVolumeTurnSignal
            }
            onConsumeVolumeSignal()
        }
    }

    // 处理 AI 引用 [第X章·第Y段] 或「今日回顾」外部跳转信号
    LaunchedEffect(readerJumpSignal) {
        val sig = readerJumpSignal ?: return@LaunchedEffect
        val targetCh = sig.second.coerceIn(0, (book.chapters.size - 1).coerceAtLeast(0))
        val targetPara = sig.third.coerceAtLeast(0)
        if (targetCh != chapterIndex) {
            chapterIndex = targetCh
            pageInChapter = 0
        }
        focusBlockIndex = targetPara
        scrollFirstVisibleParaIdx = targetPara
        pendingJumpParaIdx = targetPara
        onConsumeReaderJumpSignal()
    }

    // 屏幕常亮保持控制
    DisposableEffect(prefs.keepScreenOn) {
        val window = (context as? Activity)?.window
        if (prefs.keepScreenOn) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // 返回键优先级：自由划词/段落胶囊 -> 抽屉弹层 -> 阅读菜单 -> 退出阅读
    BackHandler {
        when {
            charSelection != null -> charSelection = null
            activeFootnote != null -> activeFootnote = null
            selectedParagraph != null -> selectedParagraph = null
            activeSheet != null -> activeSheet = null
            menuVisible -> menuVisible = false
            else -> onCloseReader()
        }
    }

    // 实时时间与电量监控
    val clockText by produceState(initialValue = currentClockString()) {
        while (true) {
            value = currentClockString()
            delay(15_000L)
        }
    }
    val batteryPercent by produceState(initialValue = readBatteryLevel(context)) {
        while (true) {
            value = readBatteryLevel(context)
            delay(30_000L)
        }
    }

    // 阅读时长统计（每满 60 秒计入今日阅读分钟数）
    LaunchedEffect(book.id) {
        while (true) {
            delay(60_000L)
            onReadingMinuteTick()
        }
    }

    // 读取当前章节正文并通过轻量 Reading IR 解析为结构化块列表（标题 / 引文 / 代码 / 脚注 / 段落）
    val currentChapterRef = book.chapters.getOrNull(chapterIndex)
    val isRemoteChapterPending = book.isWebNovel &&
        currentChapterRef != null &&
        currentChapterRef.byteLength == 0 &&
        !currentChapterRef.remoteUrl.isNullOrBlank()

    LaunchedEffect(book.id, chapterIndex, currentChapterRef?.byteLength, currentChapterRef?.remoteUrl) {
        if (book.isWebNovel && currentChapterRef != null) {
            onEnsureWebNovelChapter(chapterIndex)
        }
    }

    val rawChapterText = remember(book.id, chapterIndex, currentChapterRef?.byteOffset, currentChapterRef?.byteLength) {
        readChapterBody(chapterIndex)
    }
    val readingBlocks = remember(rawChapterText) {
        com.shuhui.reader.core.reader.ReadingIrParser.parseChapter(rawChapterText)
    }
    val paragraphs = remember(readingBlocks, isRemoteChapterPending, currentChapterRef?.title) {
        readingBlocks.map { it.text }.ifEmpty {
            if (isRemoteChapterPending) {
                listOf("正在从书源加载《${currentChapterRef.title}》，请稍候…")
            } else {
                listOf("（本章暂无文本内容）")
            }
        }
    }
    val chapterTranslations = remember(bilingualTranslations, chapterIndex) {
        val prefix = "$chapterIndex:"
        val out = LinkedHashMap<Int, String>()
        bilingualTranslations.forEach { (k, v) ->
            if (k.startsWith(prefix)) {
                k.removePrefix(prefix).toIntOrNull()?.let { pIdx -> out[pIdx] = v }
            }
        }
        out
    }
    val displayParagraphs = remember(paragraphs, prefs.bilingualMode, chapterTranslations) {
        when (prefs.bilingualMode) {
            1 -> paragraphs.mapIndexed { idx, p ->
                val tr = chapterTranslations[idx]
                if (!tr.isNullOrBlank()) "$p\n$tr" else p
            }
            2 -> paragraphs.mapIndexed { idx, p ->
                chapterTranslations[idx]?.takeIf { it.isNotBlank() } ?: p
            }
            else -> paragraphs
        }
    }

    // 解析当前主题配色（严格跟随全局日间/夜间/跟随系统深浅色设置！）
    val systemInDark = androidx.compose.foundation.isSystemInDarkTheme()
    val effectiveIsNight = if (prefs.followSystemDark) systemInDark else prefs.isNightMode
    val themePreset = remember(prefs.themeId, prefs.nightThemeId, effectiveIsNight) {
        if (effectiveIsNight) {
            READER_THEME_PRESETS.firstOrNull { it.id == prefs.themeId && it.isDark }
                ?: if (prefs.nightThemeId == "night_oled") {
                    READER_THEME_PRESETS.firstOrNull { it.id == "oled_black" }
                } else {
                    null
                }
                ?: READER_THEME_PRESETS.first { it.id == "twilight_slate" }
        } else {
            READER_THEME_PRESETS.firstOrNull { it.id == prefs.themeId && !it.isDark }
                ?: READER_THEME_PRESETS.first()
        }
    }
    val isDarkReader = themePreset.isDark

    val fontFamily = remember(prefs.fontFamilyId) {
        resolveComfortableFontFamily(prefs.fontFamilyId)
    }
    val bodyTextStyle = remember(
        prefs.fontSizeSp,
        prefs.fontWeightVal,
        prefs.lineSpacingMult,
        prefs.letterSpacingSp,
        prefs.firstLineIndent,
        prefs.textAlignJustify,
        prefs.cjkPunctuationOptimize,
        fontFamily,
        themePreset
    ) {
        TextStyle(
            fontFamily = fontFamily,
            fontSize = prefs.fontSizeSp.sp,
            fontWeight = FontWeight(prefs.fontWeightVal.coerceIn(300, 700)),
            lineHeight = (prefs.fontSizeSp * prefs.lineSpacingMult).sp,
            letterSpacing = prefs.letterSpacingSp.sp,
            color = themePreset.textPrimary,
            textAlign = if (prefs.textAlignJustify) TextAlign.Justify else TextAlign.Start,
            textIndent = if (prefs.firstLineIndent) TextIndent(firstLine = (prefs.fontSizeSp * 2f).sp) else TextIndent.None,
            lineBreak = if (prefs.cjkPunctuationOptimize) {
                LineBreak.Paragraph.copy(strictness = LineBreak.Strictness.Strict)
            } else {
                LineBreak.Simple
            },
            platformStyle = PlatformTextStyle(includeFontPadding = false)
        )
    }

    // 自定义壁纸 Bitmap（异步 IO + 降采样至最大 1440px，避免 5000 万像素原图撑爆内存/主线程卡死）
    val customWallpaperBitmap = rememberDownsampledWallpaper(prefs.wallpaperId, prefs.customWallpaperPath)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(themePreset.paperBg)
    ) {
        val viewportW = constraints.maxWidth
        val viewportH = constraints.maxHeight
        val isWideViewport = maxWidth >= 620.dp && prefs.twoColumnOnWide
        val columnCount = if (isWideViewport) 2 else 1

        val marginPx = with(density) { prefs.pageMarginDp.dp.roundToPx() }
        val statusBarTopPx = WindowInsets.statusBars.getTop(density)
        val navBarBottomPx = WindowInsets.navigationBars.getBottom(density)
        val headerHeightPx = with(density) { 44.dp.roundToPx() }
        val footerHeightPx = with(density) { 40.dp.roundToPx() }
        val verticalBodyPadPx = with(density) { 20.dp.roundToPx() }
        val paraGapPx = with(density) { prefs.paragraphSpacingDp.dp.roundToPx() }
        val colGapPx = with(density) { 28.dp.roundToPx() }

        // 精确扣除状态栏、导航栏、页眉页脚与上下留白，杜绝满页末行被底栏裁切！
        val contentAvailHeight = (
            viewportH - statusBarTopPx - navBarBottomPx - headerHeightPx - footerHeightPx - verticalBodyPadPx
            ).coerceAtLeast(160)
        val singleColWidth = ((viewportW - marginPx * 2 - (if (columnCount == 2) colGapPx else 0)) / columnCount).coerceAtLeast(120)

        // 后台预热相邻章节正文（N-1 / N+1 / N+2）到内存 LRU，切章/退出自动取消（借鉴 Legado 预加载）
        LaunchedEffect(book.id, chapterIndex) {
            withContext(Dispatchers.IO) {
                for (offset in listOf(-1, 1, 2)) {
                    val targetCh = chapterIndex + offset
                    if (targetCh in book.chapters.indices) {
                        readChapterBody(targetCh)
                    }
                }
            }
        }

        // 分栏分页计算（命中 LRU 缓存时秒开零重排；双语模式下按译文动态排版）
        val bilingualTag = if (prefs.bilingualMode == 0) "0" else "${prefs.bilingualMode}:${chapterTranslations.size}"
        val layoutCacheTag = "$singleColWidth|$contentAvailHeight|$columnCount|${bodyTextStyle.hashCode()}|$paraGapPx|$bilingualTag"
        val pages = remember(
            book.id,
            chapterIndex,
            displayParagraphs,
            layoutCacheTag,
            book.isFixedLayout
        ) {
            if (book.isFixedLayout) {
                listOf(ReaderPageLayout(0, listOf(listOf(PaginatedSlice(0, rawChapterText)))))
            } else {
                val key = "$chapterIndex|$layoutCacheTag"
                chapterPaginationCache.get(key) ?: paginateParagraphsIntoColumns(
                    paragraphs = displayParagraphs,
                    textMeasurer = textMeasurer,
                    textStyle = bodyTextStyle,
                    colWidthPx = singleColWidth,
                    colHeightPx = contentAvailHeight,
                    columnCount = columnCount,
                    paraSpacingPx = paraGapPx
                ).also { chapterPaginationCache.put(key, it) }
            }
        }

        // 将外部段落跳转精确落位到包含该段的分页上
        LaunchedEffect(pendingJumpParaIdx, pages) {
            val targetP = pendingJumpParaIdx ?: return@LaunchedEffect
            val clampedP = targetP.coerceIn(0, (paragraphs.size - 1).coerceAtLeast(0))
            val pg = pages.indexOfFirst { layout ->
                layout.columns.any { col -> col.any { it.paragraphIndex == clampedP } }
            }
            if (pg >= 0) pageInChapter = pg
            focusBlockIndex = clampedP
            scrollFirstVisibleParaIdx = clampedP
            pendingJumpParaIdx = null
        }

        val totalPages = pages.size.coerceAtLeast(1)
        val safePage = pageInChapter.coerceIn(0, totalPages - 1)
        if (safePage != pageInChapter) {
            SideEffect { pageInChapter = safePage }
        }

        // 开启双语对照 / 仅译文时，自动按需翻译当前可视段落（带本书术语表并持久化缓存）
        LaunchedEffect(book.id, chapterIndex, safePage, focusBlockIndex, scrollFirstVisibleParaIdx, prefs.pageMode, prefs.bilingualMode, pages) {
            if (prefs.bilingualMode == 0 || book.isFixedLayout) return@LaunchedEffect
            val targetIndices = when (prefs.pageMode) {
                PageTurnMode.FOCUS -> ((focusBlockIndex - 1).coerceAtLeast(0)..(focusBlockIndex + 2).coerceAtMost(paragraphs.lastIndex)).toList()
                PageTurnMode.SCROLL -> (scrollFirstVisibleParaIdx.coerceAtLeast(0)..(scrollFirstVisibleParaIdx + 6).coerceAtMost(paragraphs.lastIndex)).toList()
                else -> pages.getOrNull(safePage)?.columns?.flatten()?.map { it.paragraphIndex }?.distinct().orEmpty()
            }
            val map = LinkedHashMap<Int, String>()
            targetIndices.forEach { idx ->
                paragraphs.getOrNull(idx)?.takeIf { it.isNotBlank() }?.let { map[idx] = it }
            }
            if (map.isNotEmpty()) {
                onRequestBilingualTranslate(chapterIndex, map)
            }
        }

        // 绑定 TTS 当前章节段落，支持段落自动翻页与跨章连播
        LaunchedEffect(book.id, chapterIndex, pages) {
            onBindTtsParagraphs(
                paragraphs,
                { spokenParaIdx ->
                    val alreadyOnCurrentPage = pages.getOrNull(pageInChapter)?.columns?.any { col ->
                        col.any { it.paragraphIndex == spokenParaIdx }
                    } == true
                    if (!alreadyOnCurrentPage) {
                        val targetPage = pages.indexOfFirst { pg ->
                            pg.columns.any { col -> col.any { it.paragraphIndex == spokenParaIdx } }
                        }
                        if (targetPage >= 0 && targetPage != pageInChapter) {
                            pageInChapter = targetPage
                        }
                    }
                },
                {
                    if (chapterIndex + 1 < book.chapters.size) {
                        chapterIndex += 1
                        pageInChapter = 0
                        // 跨章后继续从新章第 0 段连播
                    } else {
                        onTtsStop()
                        onShowToast("全书已朗读完毕", ToastLevel.SUCCESS)
                    }
                },
                book.title,
                currentChapterRef?.title.orEmpty(),
                book.coverImagePath ?: book.defaultCoverImagePath
            )
            if (ttsState.isPlaying && ttsState.currentParagraphIndex >= paragraphs.size) {
                onStartTtsFromParagraph(0)
            }
        }

        // 同步阅读进度给仓库
        val bookProgress = remember(chapterIndex, safePage, totalPages, book.chapters.size) {
            val chCount = book.chapters.size.coerceAtLeast(1)
            ((chapterIndex.toFloat() + (safePage + 1).toFloat() / totalPages.toFloat()) / chCount.toFloat())
                .coerceIn(0f, 1f)
        }
        LaunchedEffect(chapterIndex, safePage, bookProgress) {
            onUpdateProgress(chapterIndex, safePage, bookProgress)
        }

        // 规格 4.4：当前章停留 5 秒（可配置）后触发后台 AI 预生成
        LaunchedEffect(
            book.id,
            chapterIndex,
            menuVisible,
            activeSheet,
            selectedParagraph,
            prefs
        ) {
            if (!book.isFixedLayout && !menuVisible && activeSheet == null && selectedParagraph == null) {
                delay(5000L)
                if (!menuVisible && activeSheet == null && selectedParagraph == null) {
                    onChapterStableDwellReached(chapterIndex)
                }
            }
        }

        // 规格 4.4：章内读过半时静默预取下一章梳理
    val isPastHalfChapter = !book.isFixedLayout && totalPages > 0 &&
        safePage >= (totalPages / 2) && chapterIndex + 1 < book.chapters.size
    LaunchedEffect(chapterIndex, isPastHalfChapter) {
        if (isPastHalfChapter) {
            delay(1500L)
            onChapterHalfwayReached(chapterIndex + 1)
        }
    }

    // 规格 4.4：章末 AI 浮条（受 AI 设置「章末自动显示 AI 提示」与「阅读页显示 AI 快捷按钮」控制）
        var showChapterEndAiBar by remember { mutableStateOf(false) }
        val isAtChapterLastPage = !book.isFixedLayout && safePage == totalPages - 1 &&
            aiConfig.autoPrompt && aiConfig.showAiEntryInReader
        LaunchedEffect(chapterIndex, isAtChapterLastPage) {
            if (isAtChapterLastPage) {
                showChapterEndAiBar = true
                delay(6500L)
                showChapterEndAiBar = false
            } else {
                showChapterEndAiBar = false
            }
        }

        val currentParagraphRects = remember { mutableStateMapOf<Int, Rect>() }
        val currentPageSlices = remember { mutableStateListOf<RenderedSliceLayout>() }
        val lastPageTurnAtMs = remember { longArrayOf(0L) }
        val cachedPrevChapterRaw = remember(book.id, chapterIndex) { arrayOfNulls<String>(1) }
        val latestPages by rememberUpdatedState(pages)
        val latestChapterIndex by rememberUpdatedState(chapterIndex)
        val latestPageInChapter by rememberUpdatedState(pageInChapter)
        val latestChapterCount by rememberUpdatedState(book.chapters.size)

        fun turnNextPage() {
            val now = android.os.SystemClock.uptimeMillis()
            if (now - lastPageTurnAtMs[0] < 60L) return
            lastPageTurnAtMs[0] = now

            selectedParagraph = null
            charSelection = null
            val maxIdx = (latestPages.size - 1).coerceAtLeast(0)
            val curPg = latestPageInChapter.coerceIn(0, maxIdx)
            val curCh = latestChapterIndex
            if (curPg < maxIdx) {
                pageInChapter = curPg + 1
                haptics?.perform(HapticKind.TICK)
            } else if (curCh + 1 < latestChapterCount) {
                chapterIndex = curCh + 1
                pageInChapter = 0
                haptics?.perform(HapticKind.SNAP)
            } else {
                onShowToast("已读至全书最后一页", ToastLevel.INFO)
            }
        }

        fun turnPrevPage() {
            val now = android.os.SystemClock.uptimeMillis()
            if (now - lastPageTurnAtMs[0] < 60L) return
            lastPageTurnAtMs[0] = now

            selectedParagraph = null
            charSelection = null
            val maxIdx = (latestPages.size - 1).coerceAtLeast(0)
            val curPg = latestPageInChapter.coerceIn(0, maxIdx)
            val curCh = latestChapterIndex
            if (curPg > 0) {
                pageInChapter = curPg - 1
                haptics?.perform(HapticKind.TICK)
            } else if (curCh > 0) {
                val prevCh = curCh - 1
                val prevKey = "$prevCh|$layoutCacheTag"
                val prevPages = if (book.isFixedLayout) 1 else {
                    val cached = chapterPaginationCache.get(prevKey)
                    if (cached != null) {
                        cached.size.coerceAtLeast(1)
                    } else {
                        val prevBody = cachedPrevChapterRaw[0] ?: readChapterBody(prevCh)
                        val prevParas = prevBody.split(Regex("\n+")).map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { listOf("") }
                        paginateParagraphsIntoColumns(
                            prevParas, textMeasurer, bodyTextStyle, singleColWidth, contentAvailHeight, columnCount, paraGapPx
                        ).also { chapterPaginationCache.put(prevKey, it) }.size.coerceAtLeast(1)
                    }
                }
                chapterIndex = prevCh
                pageInChapter = prevPages - 1
                haptics?.perform(HapticKind.SNAP)
            } else {
                onShowToast("已是全书第一页", ToastLevel.INFO)
            }
        }

        CompositionLocalProvider(
            LocalInnerBackdrop provides null,
            LocalChromeBackdrop provides readerBackdrop,
            LocalIsDarkGlass provides isDarkReader
        ) {
            // 正文阅读画布（录制到 readerBackdrop，使悬浮的阅读液态玻璃菜单、听书条、段落胶囊展现真实正文模糊与折射，而正文自身始终锐利清晰！）
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .layerBackdrop(readerBackdrop)
            ) {
                if (prefs.pageMode == PageTurnMode.FOCUS) {
                    val safeFocusIdx = focusBlockIndex.coerceIn(0, (readingBlocks.size - 1).coerceAtLeast(0))
                    val focusFrac = ((safeFocusIdx + 1).toFloat() / readingBlocks.size.coerceAtLeast(1).toFloat()).coerceIn(0.01f, 1f)
                    val focusProgress = ((chapterIndex.toFloat() + focusFrac) / book.chapters.size.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
                    LaunchedEffect(chapterIndex, safeFocusIdx) {
                        val mappedPage = pages.indexOfFirst { pg ->
                            pg.columns.any { col -> col.any { it.paragraphIndex == safeFocusIdx } }
                        }.coerceAtLeast(0)
                        onUpdateProgress(chapterIndex, mappedPage, focusProgress)
                    }
                    FocusModeReaderView(
                        book = book,
                        chapterIndex = chapterIndex,
                        chapterTitle = currentChapterRef?.title ?: book.title,
                        blocks = readingBlocks,
                        activeBlockIndex = safeFocusIdx,
                        onActiveBlockChange = { nextIdx ->
                            focusBlockIndex = nextIdx.coerceIn(0, (readingBlocks.size - 1).coerceAtLeast(0))
                        },
                        onPrevChapter = {
                            if (chapterIndex > 0) {
                                chapterIndex -= 1
                                focusBlockIndex = 0
                                pageInChapter = 0
                            }
                        },
                        onNextChapter = {
                            if (chapterIndex + 1 < book.chapters.size) {
                                chapterIndex += 1
                                focusBlockIndex = 0
                                pageInChapter = 0
                            }
                        },
                        onToggleMenu = {
                            if (selectedParagraph != null) selectedParagraph = null
                            else menuVisible = !menuVisible
                        },
                        onLongPressBlock = { blk ->
                            if (!book.isFixedLayout) {
                                selectedParagraph = ParagraphSelectionHit(
                                    paragraphIndex = blk.index,
                                    paragraphText = blk.text,
                                    anchorYFraction = 0.42f
                                )
                            }
                        },
                        ttsState = ttsState,
                        bilingualMode = prefs.bilingualMode,
                        translations = chapterTranslations,
                        isTranslatingPage = isTranslatingBilingual,
                        bodyTextStyle = bodyTextStyle,
                        themePreset = themePreset,
                        prefs = prefs,
                        customWallpaperBitmap = customWallpaperBitmap,
                        clockText = clockText,
                        batteryPercent = batteryPercent
                    )
                } else if (prefs.pageMode != PageTurnMode.SCROLL) {
                    val canPrev = safePage > 0 || chapterIndex > 0
                    val canNext = safePage + 1 < totalPages || chapterIndex + 1 < book.chapters.size
                    val chCount = book.chapters.size.coerceAtLeast(1).toFloat()
                    val nextBookProgress = remember(chapterIndex, safePage, totalPages, chCount) {
                        if (safePage + 1 < totalPages) {
                            ((chapterIndex + (safePage + 2).toFloat() / totalPages.toFloat()) / chCount).coerceIn(0f, 1f)
                        } else if (chapterIndex + 1 < book.chapters.size) {
                            ((chapterIndex + 1).toFloat() / chCount).coerceIn(0f, 1f)
                        } else bookProgress
                    }
                    val prevBookProgress = remember(chapterIndex, safePage, totalPages, chCount) {
                        if (safePage > 0) {
                            ((chapterIndex + safePage.toFloat() / totalPages.toFloat()) / chCount).coerceIn(0f, 1f)
                        } else if (chapterIndex > 0) {
                            (chapterIndex.toFloat() / chCount).coerceIn(0f, 1f)
                        } else bookProgress
                    }

                    // 跨章预读正文放 IO 线程，TextMeasurer 分页排版严格留在主线程（杜绝 Compose TextMeasurer 跨线程并发死锁 ANR！）
                    val nextChapterRaw by produceState<String?>(
                        initialValue = null,
                        key1 = book.id,
                        key2 = chapterIndex,
                        key3 = safePage == totalPages - 1
                    ) {
                        value = if (safePage + 1 >= totalPages && chapterIndex + 1 < book.chapters.size) {
                            withContext(Dispatchers.IO) { readChapterBody(chapterIndex + 1) }
                        } else null
                    }
                    val nextPreviewLayout = remember(safePage, totalPages, chapterIndex, pages, nextChapterRaw) {
                        if (safePage + 1 < totalPages) {
                            PreviewPageMeta(currentChapterRef?.title ?: book.title, pages[safePage + 1], safePage + 2, totalPages)
                        } else if (chapterIndex + 1 < book.chapters.size && nextChapterRaw != null) {
                            val nextChRef = book.chapters[chapterIndex + 1]
                            val raw = nextChapterRaw.orEmpty()
                            if (book.isFixedLayout) {
                                PreviewPageMeta(nextChRef.title, ReaderPageLayout(0, listOf(listOf(PaginatedSlice(0, raw)))), 1, 1)
                            } else {
                                // 仅取下章前 12 段做首屏预览，主线程排版耗时 < 0.5ms，120Hz 零掉帧
                                val nextParas = raw.split(Regex("\n+")).map { it.trim() }.filter { it.isNotEmpty() }.take(12).ifEmpty { listOf("") }
                                val previewPages = paginateParagraphsIntoColumns(
                                    nextParas, textMeasurer, bodyTextStyle, singleColWidth, contentAvailHeight, columnCount, paraGapPx
                                )
                                PreviewPageMeta(nextChRef.title, previewPages.first(), 1, previewPages.size.coerceAtLeast(1))
                            }
                        } else {
                            PreviewPageMeta(currentChapterRef?.title ?: book.title, pages[safePage], safePage + 1, totalPages)
                        }
                    }

                    val prevChapterRaw by produceState<String?>(
                        initialValue = null,
                        key1 = book.id,
                        key2 = chapterIndex,
                        key3 = safePage == 0
                    ) {
                        value = if (safePage == 0 && chapterIndex > 0) {
                            withContext(Dispatchers.IO) { readChapterBody(chapterIndex - 1) }.also {
                                cachedPrevChapterRaw[0] = it
                            }
                        } else null
                    }
                    val prevPreviewLayout = remember(safePage, totalPages, chapterIndex, pages, prevChapterRaw) {
                        if (safePage > 0) {
                            PreviewPageMeta(currentChapterRef?.title ?: book.title, pages[safePage - 1], safePage, totalPages)
                        } else if (chapterIndex > 0 && prevChapterRaw != null) {
                            val prevChRef = book.chapters[chapterIndex - 1]
                            val raw = prevChapterRaw.orEmpty()
                            if (book.isFixedLayout) {
                                PreviewPageMeta(prevChRef.title, ReaderPageLayout(0, listOf(listOf(PaginatedSlice(0, raw)))), 1, 1)
                            } else {
                                // 常规章节直接精确分页并写入 LRU 缓存，确保跨章回翻预览与落位页完全一致
                                val prevChIdx = chapterIndex - 1
                                val prevKey = "$prevChIdx|$layoutCacheTag"
                                val cachedPrevPages = chapterPaginationCache.get(prevKey)
                                val previewPages = if (cachedPrevPages != null) {
                                    cachedPrevPages
                                } else {
                                    val allPrevParas = raw.split(Regex("\n+")).map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { listOf("") }
                                    val prevParas = if (raw.length <= 20_000) allPrevParas else allPrevParas.takeLast(14)
                                    paginateParagraphsIntoColumns(
                                        prevParas, textMeasurer, bodyTextStyle, singleColWidth, contentAvailHeight, columnCount, paraGapPx
                                    ).also {
                                        if (raw.length <= 20_000) chapterPaginationCache.put(prevKey, it)
                                    }
                                }
                                val cnt = previewPages.size.coerceAtLeast(1)
                                PreviewPageMeta(prevChRef.title, previewPages.last(), cnt, cnt)
                            }
                        } else {
                            PreviewPageMeta(currentChapterRef?.title ?: book.title, pages[safePage], 1, totalPages)
                        }
                    }

                    // 自动滚动在翻页模式下按速度定时自动执行仿真翻页（选中段落或到达全书末页时自动暂停）
                    LaunchedEffect(prefs.autoScrollSpeed, menuVisible, activeSheet, selectedParagraph, canNext) {
                        if (prefs.autoScrollSpeed >= 1f && !menuVisible && activeSheet == null && selectedParagraph == null && canNext) {
                            while (true) {
                                val intervalMs = (9500L / prefs.autoScrollSpeed).toLong().coerceAtLeast(2200L)
                                delay(intervalMs)
                                programmaticTurnSignal = 1
                            }
                        }
                    }

                    Realistic3DPageCurlBox(
                        paperBackgroundColor = themePreset.paperBg,
                        isNightPaper = isDarkReader,
                        canTurnPrev = canPrev,
                        canTurnNext = canNext,
                        externalTurnSignal = programmaticTurnSignal,
                        onExternalTurnConsumed = { programmaticTurnSignal = 0 },
                        onTurnNext = { turnNextPage() },
                        onTurnPrev = { turnPrevPage() },
                        useSlideMode = prefs.pageMode == PageTurnMode.SLIDE,
                        isMenuVisible = menuVisible,
                        onCenterTap = {
                            if (charSelection != null) {
                                charSelection = null
                            } else if (selectedParagraph != null) {
                                selectedParagraph = null
                            } else {
                                menuVisible = !menuVisible
                                haptics?.perform(HapticKind.TAP)
                            }
                        },
                        onLongPressAt = { pos ->
                            if (book.isFixedLayout) return@Realistic3DPageCurlBox
                            val slicesSnap = currentPageSlices.toList()
                            val hitOffset = findCharFlatOffset(slicesSnap, pos, clampToNearest = false)
                            if (hitOffset != null) {
                                val totalLen = slicesSnap.lastOrNull()?.let { it.flatStartOffset + it.sliceText.length } ?: 0
                                if (totalLen > 0) {
                                    // 初始智能选中手指周围短词/分句（至少 2 字，拖动左右水滴可按单字自由增减）
                                    val (initStart, initEnd) = expandInitialCharRange(slicesSnap, hitOffset)
                                    buildCharSelectionState(slicesSnap, initStart, initEnd, viewportH.toFloat())?.let { sel ->
                                        haptics?.perform(HapticKind.LONG)
                                        selectedParagraph = null
                                        charSelection = sel
                                    }
                                }
                            } else {
                                val hitEntry = currentParagraphRects.entries.firstOrNull { (_, rect) ->
                                    pos.y in (rect.top - 12f)..(rect.bottom + 12f) &&
                                        pos.x in (rect.left - 18f)..(rect.right + 18f)
                                }
                                if (hitEntry != null) {
                                    val pIdx = hitEntry.key
                                    val fullPara = paragraphs.getOrNull(pIdx).orEmpty()
                                    if (fullPara.isNotBlank()) {
                                        haptics?.perform(HapticKind.LONG)
                                        selectedParagraph = ParagraphSelectionHit(
                                            paragraphIndex = pIdx,
                                            paragraphText = fullPara,
                                            anchorYFraction = (hitEntry.value.top / viewportH.toFloat()).coerceIn(0.15f, 0.78f)
                                        )
                                    }
                                }
                            }
                        },
                        currentPageContent = {
                            SingleRenderedPaperSheet(
                                book = book,
                                chapterTitle = currentChapterRef?.title ?: book.title,
                                pageLayout = pages[safePage],
                                pageNumber = safePage + 1,
                                totalPages = totalPages,
                                bookProgress = bookProgress,
                                clockText = clockText,
                                batteryPercent = batteryPercent,
                                themePreset = themePreset,
                                prefs = prefs,
                                customWallpaperBitmap = customWallpaperBitmap,
                                bodyTextStyle = bodyTextStyle,
                                textMeasurer = textMeasurer,
                                highlightedParaIndex = selectedParagraph?.paragraphIndex
                                    ?: if (ttsState.isPlaying) ttsState.currentParagraphIndex else -1,
                                highlightedSentenceText = if (ttsState.isPlaying) ttsState.currentSentenceText else "",
                                recordParagraphRects = currentParagraphRects,
                                recordPageSlices = currentPageSlices,
                                topInsetPx = statusBarTopPx
                            )
                        },
                        nextPageContent = {
                            SingleRenderedPaperSheet(
                                book = book,
                                chapterTitle = nextPreviewLayout.title,
                                pageLayout = nextPreviewLayout.layout,
                                pageNumber = nextPreviewLayout.pageNumber,
                                totalPages = nextPreviewLayout.totalPages,
                                bookProgress = nextBookProgress,
                                clockText = clockText,
                                batteryPercent = batteryPercent,
                                themePreset = themePreset,
                                prefs = prefs,
                                customWallpaperBitmap = customWallpaperBitmap,
                                bodyTextStyle = bodyTextStyle,
                                textMeasurer = textMeasurer,
                                highlightedParaIndex = -1,
                                recordParagraphRects = null,
                                topInsetPx = statusBarTopPx
                            )
                        },
                        prevPageContent = {
                            SingleRenderedPaperSheet(
                                book = book,
                                chapterTitle = prevPreviewLayout.title,
                                pageLayout = prevPreviewLayout.layout,
                                pageNumber = prevPreviewLayout.pageNumber,
                                totalPages = prevPreviewLayout.totalPages,
                                bookProgress = prevBookProgress,
                                clockText = clockText,
                                batteryPercent = batteryPercent,
                                themePreset = themePreset,
                                prefs = prefs,
                                customWallpaperBitmap = customWallpaperBitmap,
                                bodyTextStyle = bodyTextStyle,
                                textMeasurer = textMeasurer,
                                highlightedParaIndex = -1,
                                recordParagraphRects = null,
                                topInsetPx = statusBarTopPx
                            )
                        }
                    )
                } else {
                    // 上下连续滚动模式（含 1x–3x 像素级丝滑自动滚动）
                    val listState = rememberLazyListState(
                        initialFirstVisibleItemIndex = scrollFirstVisibleParaIdx.coerceIn(0, (paragraphs.size - 1).coerceAtLeast(0))
                    )
                    val lastScrollChapter = remember { intArrayOf(chapterIndex) }
                    LaunchedEffect(chapterIndex) {
                        if (lastScrollChapter[0] != chapterIndex) {
                            lastScrollChapter[0] = chapterIndex
                            scrollFirstVisibleParaIdx = 0
                            listState.scrollToItem(0)
                        }
                    }
                    LaunchedEffect(listState) {
                        snapshotFlow { listState.firstVisibleItemIndex }.collect { idx ->
                            scrollFirstVisibleParaIdx = idx.coerceIn(0, (paragraphs.size - 1).coerceAtLeast(0))
                        }
                    }
                    // 滚动模式听书时自动将当前朗读段平滑滚入视野
                    LaunchedEffect(ttsState.currentParagraphIndex, ttsState.isPlaying) {
                        val spoken = ttsState.currentParagraphIndex
                        if (ttsState.isPlaying && spoken in paragraphs.indices) {
                            listState.animateScrollToItem(spoken)
                        }
                    }
                    // 滚动模式实时章节进度（长章边滑边更新顶部进度条与页脚百分比）
                    val scrollChapterFrac by remember(paragraphs.size) {
                        derivedStateOf {
                            val total = paragraphs.size.coerceAtLeast(1)
                            if (!listState.canScrollForward) 1f
                            else ((listState.firstVisibleItemIndex + 1).toFloat() / total.toFloat()).coerceIn(0.01f, 0.99f)
                        }
                    }
                    val scrollBookProgress = remember(chapterIndex, scrollChapterFrac, book.chapters.size) {
                        val chCount = book.chapters.size.coerceAtLeast(1)
                        ((chapterIndex.toFloat() + scrollChapterFrac) / chCount.toFloat()).coerceIn(0f, 1f)
                    }
                    LaunchedEffect(chapterIndex, scrollBookProgress) {
                        onUpdateProgress(chapterIndex, 0, scrollBookProgress)
                    }
                    LaunchedEffect(prefs.autoScrollSpeed, menuVisible, activeSheet, selectedParagraph) {
                        if (prefs.autoScrollSpeed >= 1f && !menuVisible && activeSheet == null && selectedParagraph == null) {
                            while (true) {
                                withFrameNanos { }
                                val pxPerFrame = 0.75f * prefs.autoScrollSpeed * density.density
                                val consumed = listState.scrollBy(pxPerFrame)
                                if (consumed == 0f && !listState.canScrollForward) {
                                    if (chapterIndex + 1 < book.chapters.size) {
                                        delay(600L)
                                        chapterIndex += 1
                                    } else {
                                        break
                                    }
                                }
                            }
                        }
                    }

                    Box(modifier = Modifier.fillMaxSize()) {
                        PaperWallpaperBackground(
                            themePreset = themePreset,
                            wallpaperId = prefs.wallpaperId,
                            customWallpaperBitmap = customWallpaperBitmap,
                            wallpaperAlpha = prefs.wallpaperAlpha
                        )
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .statusBarsPadding()
                                .navigationBarsPadding()
                        ) {
                            ReaderTopStatusHeader(
                                chapterTitle = currentChapterRef?.title ?: book.title,
                                progress = scrollBookProgress,
                                themePreset = themePreset,
                                horizontalMargin = prefs.pageMarginDp.dp
                            )
                            LazyColumn(
                                state = listState,
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null
                                    ) {
                                        if (selectedParagraph != null) selectedParagraph = null
                                        else menuVisible = !menuVisible
                                    },
                                contentPadding = PaddingValues(
                                    horizontal = prefs.pageMarginDp.dp,
                                    vertical = 12.dp
                                ),
                                verticalArrangement = Arrangement.spacedBy(prefs.paragraphSpacingDp.dp)
                            ) {
                                itemsIndexed(readingBlocks) { idx, block ->
                                    val isHighlighted = selectedParagraph?.paragraphIndex == idx ||
                                        (ttsState.isPlaying && ttsState.currentParagraphIndex == idx)
                                    val activeSent = if (ttsState.isPlaying && ttsState.currentParagraphIndex == idx) ttsState.currentSentenceText else ""
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedRectangle(10.dp))
                                            .background(
                                                if (isHighlighted) themePreset.accent.copy(alpha = 0.14f)
                                                else Color.Transparent
                                            )
                                            .combinedClickable(
                                                interactionSource = remember { MutableInteractionSource() },
                                                indication = null,
                                                onClick = {
                                                    if (selectedParagraph != null) selectedParagraph = null
                                                    else menuVisible = !menuVisible
                                                },
                                                onLongClick = {
                                                    if (!book.isFixedLayout) {
                                                        haptics?.perform(HapticKind.LONG)
                                                        selectedParagraph = ParagraphSelectionHit(
                                                            paragraphIndex = idx,
                                                            paragraphText = block.text,
                                                            anchorYFraction = 0.42f
                                                        )
                                                    }
                                                }
                                            )
                                            .padding(vertical = 2.dp, horizontal = 4.dp)
                                    ) {
                                        ReadingIrBlockContent(
                                            block = block,
                                            bodyTextStyle = bodyTextStyle,
                                            themePreset = themePreset,
                                            activeSentence = activeSent,
                                            bilingualMode = prefs.bilingualMode,
                                            translatedText = chapterTranslations[idx],
                                            isTranslating = prefs.bilingualMode != 0 && chapterTranslations[idx] == null && isTranslatingBilingual
                                        )
                                    }
                                }
                                item {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 24.dp),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)
                                    ) {
                                        if (chapterIndex > 0) {
                                            SmallReaderPillButton("上一章", themePreset) {
                                                chapterIndex -= 1
                                                pageInChapter = 0
                                            }
                                        }
                                        if (chapterIndex + 1 < book.chapters.size) {
                                            SmallReaderPillButton("下一章", themePreset) {
                                                chapterIndex += 1
                                                pageInChapter = 0
                                            }
                                        }
                                    }
                                }
                            }
                            ReaderBottomStatusFooter(
                                batteryPercent = batteryPercent,
                                pageText = "${chapterIndex + 1}/${book.chapters.size} 章 · ${(scrollBookProgress * 100).roundToInt()}%",
                                clockText = clockText,
                                themePreset = themePreset,
                                horizontalMargin = prefs.pageMarginDp.dp
                            )
                        }
                    }
                }

                // 护眼暗调叠加层 (0–55%)
                if (prefs.eyeCareDimPercent > 0) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0xFF0E0B07).copy(alpha = (prefs.eyeCareDimPercent / 100f).coerceIn(0f, 0.55f)))
                    )
                }

                // 可拖动护眼标尺（横向聚焦条带，上下区域柔和压暗）
                if (prefs.eyeRulerEnabled) {
                    DraggableEyeCareRuler(
                        yFraction = prefs.eyeRulerYFraction,
                        accentColor = themePreset.accent,
                        onYFractionChange = { nextY ->
                            onUpdatePrefs(prefs.copy(eyeRulerYFraction = nextY.coerceIn(0.12f, 0.88f)))
                        }
                    )
                }
            }

            // ==================== 按字自由划词高亮层与可拖拽双水滴手柄 ====================
            charSelection?.let { sel ->
                val slicesSnap = currentPageSlices.toList()
                val handleRadiusPx = with(density) { 10.dp.toPx() }
                val handleHitRadiusPx = with(density) { 34.dp.toPx() }
                val stemHeightPx = with(density) { 26.dp.toPx() }
                val accentColor = themePreset.accent

                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(slicesSnap) {
                            awaitPointerEventScope {
                                while (true) {
                                    val downEvent = awaitPointerEvent()
                                    val down = downEvent.changes.firstOrNull() ?: continue
                                    if (!down.pressed) continue
                                    val curSel = charSelection ?: continue
                                    val dStart = (down.position - Offset(curSel.startHandlePos.x - handleRadiusPx * 0.4f, curSel.startHandlePos.y + handleRadiusPx)).getDistance()
                                    val dEnd = (down.position - Offset(curSel.endHandlePos.x + handleRadiusPx * 0.4f, curSel.endHandlePos.y + handleRadiusPx)).getDistance()
                                    val dragTarget = when {
                                        dStart <= handleHitRadiusPx && dStart <= dEnd -> "start"
                                        dEnd <= handleHitRadiusPx -> "end"
                                        else -> null
                                    }
                                    if (dragTarget == null) {
                                        // 点击空白处收起划词选区
                                        down.consume()
                                        charSelection = null
                                        continue
                                    }
                                    val anchorFixed = if (dragTarget == "start") curSel.endFlat else curSel.startFlat
                                    down.consume()
                                    while (true) {
                                        val moveEvent = awaitPointerEvent()
                                        val ch = moveEvent.changes.firstOrNull { it.id == down.id }
                                            ?: moveEvent.changes.firstOrNull()
                                            ?: break
                                        ch.consume()
                                        if (!ch.pressed) break
                                        // 手指中心略上移以对齐水滴尖端所指字符
                                        val fingerTip = Offset(ch.position.x, ch.position.y - handleRadiusPx * 1.4f)
                                        val movedOffset = findCharFlatOffset(slicesSnap, fingerTip, clampToNearest = true) ?: continue
                                        val lo = minOf(anchorFixed, movedOffset)
                                        val hi = maxOf(anchorFixed, movedOffset).let { if (it == lo) lo + 1 else it }
                                        buildCharSelectionState(slicesSnap, lo, hi, viewportH.toFloat())?.let { next ->
                                            if (next.startFlat != charSelection?.startFlat || next.endFlat != charSelection?.endFlat) {
                                                haptics?.perform(HapticKind.TICK)
                                                charSelection = next
                                            }
                                        }
                                    }
                                }
                            }
                        }
                ) {
                    val activeSel = charSelection ?: return@Canvas
                    val hlColor = accentColor.copy(alpha = if (isDarkReader) 0.34f else 0.22f)
                    slicesSnap.forEach { s ->
                        val sEnd = s.flatStartOffset + s.sliceText.length
                        val ovStart = maxOf(activeSel.startFlat, s.flatStartOffset)
                        val ovEnd = minOf(activeSel.endFlat, sEnd)
                        if (ovEnd > ovStart) {
                            val localStart = (ovStart - s.flatStartOffset).coerceIn(0, s.sliceText.length)
                            val localEnd = (ovEnd - s.flatStartOffset).coerceIn(localStart, s.sliceText.length)
                            val p = s.layoutResult.getPathForRange(localStart, localEnd)
                            p.translate(Offset(s.originX, s.originY))
                            drawPath(path = p, color = hlColor)
                        }
                    }

                    // 起始水滴手柄（竖线 + 左下水滴圆点）
                    drawLine(
                        color = accentColor,
                        start = Offset(activeSel.startHandlePos.x, activeSel.startHandlePos.y - stemHeightPx),
                        end = Offset(activeSel.startHandlePos.x, activeSel.startHandlePos.y + 2f),
                        strokeWidth = 2.4.dp.toPx()
                    )
                    drawCircle(
                        color = accentColor,
                        radius = handleRadiusPx,
                        center = Offset(activeSel.startHandlePos.x - handleRadiusPx * 0.4f, activeSel.startHandlePos.y + handleRadiusPx * 0.8f)
                    )

                    // 结束水滴手柄（竖线 + 右下水滴圆点）
                    drawLine(
                        color = accentColor,
                        start = Offset(activeSel.endHandlePos.x, activeSel.endHandlePos.y - stemHeightPx),
                        end = Offset(activeSel.endHandlePos.x, activeSel.endHandlePos.y + 2f),
                        strokeWidth = 2.4.dp.toPx()
                    )
                    drawCircle(
                        color = accentColor,
                        radius = handleRadiusPx,
                        center = Offset(activeSel.endHandlePos.x + handleRadiusPx * 0.4f, activeSel.endHandlePos.y + handleRadiusPx * 0.8f)
                    )
                }
            }

            // ==================== 长按自由划词 / 段落弹出的液态玻璃胶囊 ====================
            val activeSelectionHit = charSelection?.let { cs ->
                ParagraphSelectionHit(
                    paragraphIndex = cs.anchorParagraphIndex,
                    paragraphText = cs.selectedText,
                    anchorYFraction = cs.anchorYFraction
                )
            } ?: selectedParagraph

            activeSelectionHit?.let { hit ->
                val capsuleOffsetY = (maxHeight * (hit.anchorYFraction - 0.11f).coerceIn(0.08f, 0.78f))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = capsuleOffsetY, start = 20.dp, end = 20.dp),
                    contentAlignment = Alignment.TopCenter
                ) {
                    Row(
                        modifier = Modifier
                            .liquidGlassSurface(
                                backdrop = readerBackdrop,
                                isDark = isDarkReader,
                                shape = RoundedRectangle(22.dp),
                                blurDp = 22.dp,
                                surfaceAlphaOverride = if (isDarkReader) 0.84f else 0.92f
                            )
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ParagraphCapsuleItem("书摘", Icons.Outlined.BookmarkAdd) {
                            onSaveExcerpt(chapterIndex, safePage, hit.paragraphText)
                            selectedParagraph = null
                            charSelection = null
                        }
                        ParagraphCapsuleItem("翻译", Icons.Outlined.Translate) {
                            selectedParagraph = null
                            charSelection = null
                            onOpenTranslateText(hit.paragraphText)
                        }
                        ParagraphCapsuleItem("解读", Icons.Rounded.AutoAwesome) {
                            val before = paragraphs.subList((hit.paragraphIndex - 3).coerceAtLeast(0), hit.paragraphIndex)
                                .joinToString("\n").takeLast(450)
                            val after = paragraphs.subList((hit.paragraphIndex + 1).coerceAtMost(paragraphs.size), (hit.paragraphIndex + 4).coerceAtMost(paragraphs.size))
                                .joinToString("\n").take(450)
                            selectedParagraph = null
                            charSelection = null
                            onOpenParagraphAi(
                                currentChapterRef?.title ?: book.title,
                                hit.paragraphText.take(600),
                                before,
                                after
                            )
                        }
                        ParagraphCapsuleItem("听书", Icons.Rounded.Headphones) {
                            if (book.isFixedLayout) {
                                onShowToast("图片 / 固定版面不支持文本听书", ToastLevel.WARN)
                            } else {
                                onStartTtsFromParagraph(hit.paragraphIndex)
                            }
                            selectedParagraph = null
                            charSelection = null
                        }
                        val hitFootnoteMarkers = remember(hit.paragraphText) {
                            extractFootnoteMarkers(hit.paragraphText)
                        }
                        if (hitFootnoteMarkers.isNotEmpty()) {
                            ParagraphCapsuleItem("注释", Icons.AutoMirrored.Outlined.MenuBook) {
                                val firstMarker = hitFootnoteMarkers.first()
                                val found = resolveFootnoteContent(
                                    marker = firstMarker,
                                    currentParagraphs = paragraphs,
                                    sourceParagraphIndex = hit.paragraphIndex,
                                    chapters = book.chapters,
                                    readChapterBody = readChapterBody
                                )
                                activeFootnote = FootnotePreview(
                                    marker = firstMarker,
                                    content = found ?: "暂未在本章或注释章节中找到「$firstMarker」对应的释义，可尝试通过全书搜索查找。",
                                    allMarkers = hitFootnoteMarkers,
                                    sourceParagraphIndex = hit.paragraphIndex
                                )
                                haptics?.perform(HapticKind.TAP)
                                selectedParagraph = null
                                charSelection = null
                            }
                        }
                        ParagraphCapsuleItem("复制", Icons.Outlined.ContentCopy) {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("书荟书摘", hit.paragraphText))
                            haptics?.perform(HapticKind.TAP)
                            onShowToast("已复制选中文本（${hit.paragraphText.length} 字）", ToastLevel.SUCCESS)
                            selectedParagraph = null
                            charSelection = null
                        }
                    }
                }
            }

            // ==================== 脚注 / 尾注悬浮小窗预览（借鉴 Foliate / Anx Reader） ====================
            AnimatedVisibility(
                visible = activeFootnote != null && activeSheet == null,
                enter = slideInVertically { it / 2 } + fadeIn(),
                exit = slideOutVertically { it / 2 } + fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 18.dp, vertical = if (menuVisible) 168.dp else 54.dp)
            ) {
                val fn = activeFootnote
                if (fn != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .liquidGlassSurface(
                                backdrop = readerBackdrop,
                                isDark = isDarkReader,
                                shape = RoundedRectangle(20.dp),
                                blurDp = 24.dp,
                                surfaceAlphaOverride = if (isDarkReader) 0.90f else 0.94f
                            )
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .horizontalScroll(rememberScrollState()),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "注释 ${fn.marker}",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = themePreset.accent
                                )
                                if (fn.allMarkers.size > 1) {
                                    fn.allMarkers.forEach { m ->
                                        SmallGlassChip(
                                            text = if (m == fn.marker) "✓ $m" else m,
                                            isDark = isDarkReader
                                        ) {
                                            val body = resolveFootnoteContent(
                                                marker = m,
                                                currentParagraphs = paragraphs,
                                                sourceParagraphIndex = fn.sourceParagraphIndex,
                                                chapters = book.chapters,
                                                readChapterBody = readChapterBody
                                            )
                                            activeFootnote = fn.copy(
                                                marker = m,
                                                content = body ?: "暂未找到「$m」对应的释义。"
                                            )
                                            haptics?.perform(HapticKind.TICK)
                                        }
                                    }
                                }
                            }
                            SmallGlassChip("关闭", isDarkReader) {
                                activeFootnote = null
                            }
                        }
                        Text(
                            text = fn.content,
                            fontSize = 13.5.sp,
                            lineHeight = 20.sp,
                            color = themePreset.textPrimary,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 180.dp)
                                .verticalScroll(rememberScrollState())
                        )
                    }
                }
            }

            val guideAccent = LocalAppTheme.current.accent

            // 隔天重开前情提要引导浮条：8 秒未操作自动收起，不打扰阅读
            LaunchedEffect(recapState.visible, recapState.promptOnly) {
                if (recapState.visible && recapState.promptOnly) {
                    delay(8000L)
                    onDismissRecap()
                }
            }

            // ==================== 章末 AI 浮条（读完一章短暂出现 6.5s，配色随主题统一） ====================
            val chapterCached = isChapterAiCached(chapterIndex)
            AnimatedVisibility(
                visible = showChapterEndAiBar && !menuVisible && activeSheet == null && ttsState.currentParagraphIndex < 0 && !(recapState.visible && recapState.promptOnly),
                enter = slideInVertically { it } + fadeIn(),
                exit = slideOutVertically { it } + fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 52.dp, start = 24.dp, end = 24.dp)
            ) {
                val barLabel = when {
                    chapterCached -> "小荟帮你梳理好了 · 点击查看"
                    isAiGenerating -> "小荟正在帮你梳理本章…"
                    else -> "本章已读完 · 让小荟帮你梳理"
                }
                ReaderAiGuidePill(
                    label = barLabel,
                    accent = guideAccent,
                    isDark = isDarkReader,
                    backdrop = readerBackdrop,
                    onClick = {
                        haptics?.perform(HapticKind.TAP)
                        showChapterEndAiBar = false
                        onOpenChapterAi(chapterIndex)
                    },
                    onDismiss = {
                        haptics?.perform(HapticKind.TAP)
                        showChapterEndAiBar = false
                    }
                )
            }

            // ==================== 隔天重开「前情提要」引导浮条（与章末 AI 浮条同款配色与交互） ====================
            AnimatedVisibility(
                visible = recapState.visible && recapState.promptOnly && !menuVisible && activeSheet == null,
                enter = slideInVertically { it } + fadeIn(),
                exit = slideOutVertically { it } + fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 52.dp, start = 24.dp, end = 24.dp)
            ) {
                ReaderAiGuidePill(
                    label = "欢迎回来 · 让小荟做个前情提要",
                    accent = guideAccent,
                    isDark = isDarkReader,
                    backdrop = readerBackdrop,
                    onClick = {
                        haptics?.perform(HapticKind.TAP)
                        onRequestRecap(chapterIndex)
                    },
                    onDismiss = {
                        haptics?.perform(HapticKind.TAP)
                        onDismissRecap()
                    }
                )
            }

            // ==================== 点击引导条/菜单后展开的「前情提要」结果悬浮卡 ====================
            NoSpoilerRecapCard(
                visible = recapState.visible && !recapState.promptOnly && !menuVisible && activeSheet == null,
                isLoading = recapState.isLoading,
                recapText = recapState.text,
                errorText = recapState.error,
                isDark = isDarkReader,
                accent = guideAccent,
                onRefresh = { onRequestRecap(chapterIndex) },
                onDismiss = onDismissRecap,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 46.dp)
            )

            // ==================== 听书浮条（逐句预览、引擎角标、睡眠定时、倍速、上一句/暂停/下一句） ====================
            AnimatedVisibility(
                visible = (ttsState.isPlaying || ttsState.currentParagraphIndex >= 0) && !menuVisible,
                enter = slideInVertically { it } + fadeIn(),
                exit = slideOutVertically { it } + fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 44.dp, start = 16.dp, end = 16.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlassSurface(
                            backdrop = readerBackdrop,
                            isDark = isDarkReader,
                            shape = RoundedRectangle(24.dp),
                            blurDp = 22.dp
                        )
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "${ttsState.activeEngineLabel} · ${ttsState.currentParagraphPreview.ifBlank { "正在准备朗读…" }}",
                            fontSize = 12.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = if (isDarkReader) Color(0xFFDCE5F5) else Color(0xFF283246),
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(Capsule())
                                .clickable {
                                    haptics?.perform(HapticKind.TAP)
                                    onTtsStop()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "关闭听书",
                                tint = if (isDarkReader) Color(0xFF9AA8C2) else Color(0xFF66728A),
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        // 睡眠定时 (关 / 15 / 30 / 60 分钟)
                        val sleepLabel = if (ttsState.sleepRemainingSeconds > 0) {
                            "${ttsState.sleepRemainingSeconds / 60}:${"%02d".format(ttsState.sleepRemainingSeconds % 60)}"
                        } else "定时"
                        SmallGlassChip(sleepLabel, isDarkReader, onClick = {
                            haptics?.perform(HapticKind.TOGGLE)
                            onTtsCycleSleep()
                        })

                        // 上一段 / 播放暂停 / 下一段
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            GlassIslandIconButton(
                                icon = Icons.Outlined.SkipPrevious,
                                contentDescription = "上一段",
                                onClick = onTtsPrev
                            )
                            GlassIslandIconButton(
                                icon = if (ttsState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = if (ttsState.isPlaying) "暂停听书" else "继续听书",
                                onClick = onToggleTtsPlay,
                                tint = themePreset.accent
                            )
                            GlassIslandIconButton(
                                icon = Icons.Outlined.SkipNext,
                                contentDescription = "下一段",
                                onClick = onTtsNext
                            )
                        }

                        // 倍速 (0.8 / 1 / 1.25 / 1.5 / 2x)
                        SmallGlassChip("${ttsState.speechRate}x", isDarkReader, onClick = {
                            haptics?.perform(HapticKind.TICK)
                            onTtsCycleSpeed()
                        })
                    }
                }
            }

            // ==================== 阅读液态玻璃顶栏与底部工具条 ====================
            val isCurrentPageBookmarked = remember(bookmarks, book.id, chapterIndex, safePage) {
                bookmarks.any { !it.isExcerpt && it.bookId == book.id && it.chapterIndex == chapterIndex && it.pageIndex == safePage }
            }
            var sliderDraggingChapter by remember { mutableStateOf<Int?>(null) }

            val hudAccent = LocalAppTheme.current.accent
            val displayChapterSubtitle = remember(chapterIndex, currentChapterRef?.title, safePage, pages.size, book.chapters.size) {
                val raw = currentChapterRef?.title?.trim().orEmpty()
                val base = when {
                    raw.isBlank() -> "第 ${chapterIndex + 1} 章"
                    raw.all { it.isDigit() } -> "第 $raw 章"
                    else -> raw
                }
                val totalCh = book.chapters.size.coerceAtLeast(1)
                val chFrac = ((safePage + 1).toFloat() / pages.size.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
                val pct = (((chapterIndex + chFrac) / totalCh.toFloat()) * 100f).roundToInt().coerceIn(1, 100)
                "$base · $pct%"
            }

            AnimatedVisibility(
                visible = menuVisible,
                enter = slideInVertically { -it } + fadeIn(),
                exit = slideOutVertically { -it } + fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter)
            ) {
                ReaderHudTopBar(
                    title = book.title,
                    subtitle = sliderDraggingChapter?.let {
                        val t = book.chapters.getOrNull(it)?.title?.trim().orEmpty()
                        if (t.isBlank() || t.all { ch -> ch.isDigit() }) "松手跳转：第 ${it + 1} 章"
                        else "松手跳转：第 ${it + 1} 章 · $t"
                    } ?: displayChapterSubtitle,
                    isDragging = sliderDraggingChapter != null,
                    isPlayingTts = ttsState.isPlaying,
                    isBookmarked = isCurrentPageBookmarked,
                    accent = hudAccent,
                    isDark = isDarkReader,
                    backdrop = readerBackdrop,
                    onBack = onCloseReader,
                    onStartTts = {
                        if (book.isFixedLayout) {
                            onShowToast("图片 / 固定版面不支持文本听书", ToastLevel.WARN)
                        } else {
                            menuVisible = false
                            val firstPara = when (prefs.pageMode) {
                                PageTurnMode.FOCUS -> focusBlockIndex.coerceIn(0, (paragraphs.size - 1).coerceAtLeast(0))
                                PageTurnMode.SCROLL -> scrollFirstVisibleParaIdx.coerceIn(0, (paragraphs.size - 1).coerceAtLeast(0))
                                else -> pages.getOrNull(safePage)?.columns?.firstOrNull()?.firstOrNull()?.paragraphIndex ?: 0
                            }
                            onStartTtsFromParagraph(firstPara)
                        }
                    },
                    onToggleBookmark = {
                        haptics?.perform(HapticKind.TOGGLE)
                        val preview = if (prefs.pageMode == PageTurnMode.SCROLL) {
                            paragraphs.getOrNull(scrollFirstVisibleParaIdx)?.take(56)
                                ?: currentChapterRef?.title.orEmpty()
                        } else {
                            pages.getOrNull(safePage)?.columns?.firstOrNull()?.firstOrNull()?.text?.take(56)
                                ?: currentChapterRef?.title.orEmpty()
                        }
                        onTogglePageBookmark(chapterIndex, safePage, preview)
                    }
                )
            }

            AnimatedVisibility(
                visible = menuVisible,
                enter = slideInVertically { it } + fadeIn(),
                exit = slideOutVertically { it } + fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                val activeSliderCh = sliderDraggingChapter ?: chapterIndex
                val currentPageText = remember(pages, safePage) {
                    pages.getOrNull(safePage)?.columns?.flatten()?.joinToString("\n") { it.text }.orEmpty()
                }
                val currentPageFootnotes = remember(currentPageText) {
                    extractFootnoteMarkers(currentPageText)
                }
                fun jumpWithHistory(targetChapter: Int, targetPage: Int) {
                    val sCh = targetChapter.coerceIn(0, (book.chapters.size - 1).coerceAtLeast(0))
                    val sPg = targetPage.coerceAtLeast(0)
                    if (sCh == chapterIndex && sPg == safePage) return
                    navBackStack = (navBackStack + (chapterIndex to safePage)).takeLast(15)
                    navForwardStack = emptyList()
                    chapterIndex = sCh
                    pageInChapter = sPg
                }
                ReaderHudBottomPanel(
                    chapterCount = book.chapters.size,
                    activeSliderChapter = activeSliderCh,
                    accent = hudAccent,
                    isDark = isDarkReader,
                    backdrop = readerBackdrop,
                    showAiButton = !book.isFixedLayout && aiConfig.showAiEntryInReader,
                    backChapterLabel = navBackStack.lastOrNull()?.first?.let { "← 后退（第 ${it + 1} 章）" },
                    forwardChapterLabel = navForwardStack.lastOrNull()?.first?.let { "前进（第 ${it + 1} 章）→" },
                    footnoteCount = currentPageFootnotes.size,
                    onJumpBack = {
                        navBackStack.lastOrNull()?.let { (bCh, bPg) ->
                            haptics?.perform(HapticKind.SNAP)
                            navBackStack = navBackStack.dropLast(1)
                            navForwardStack = (navForwardStack + (chapterIndex to safePage)).takeLast(15)
                            chapterIndex = bCh.coerceIn(0, (book.chapters.size - 1).coerceAtLeast(0))
                            pageInChapter = bPg.coerceAtLeast(0)
                        }
                    },
                    onJumpForward = {
                        navForwardStack.lastOrNull()?.let { (fCh, fPg) ->
                            haptics?.perform(HapticKind.SNAP)
                            navForwardStack = navForwardStack.dropLast(1)
                            navBackStack = (navBackStack + (chapterIndex to safePage)).takeLast(15)
                            chapterIndex = fCh.coerceIn(0, (book.chapters.size - 1).coerceAtLeast(0))
                            pageInChapter = fPg.coerceAtLeast(0)
                        }
                    },
                    onOpenFootnotes = {
                        val firstFn = currentPageFootnotes.firstOrNull() ?: return@ReaderHudBottomPanel
                        haptics?.perform(HapticKind.TAP)
                        val found = resolveFootnoteContent(
                            marker = firstFn,
                            currentParagraphs = paragraphs,
                            sourceParagraphIndex = -1,
                            chapters = book.chapters,
                            readChapterBody = readChapterBody
                        )
                        activeFootnote = FootnotePreview(
                            marker = firstFn,
                            content = found ?: "暂未在本章或注释章节中找到「$firstFn」对应的释义。",
                            allMarkers = currentPageFootnotes,
                            sourceParagraphIndex = -1
                        )
                    },
                    onPrevChapter = {
                        haptics?.perform(HapticKind.SNAP)
                        sliderDraggingChapter = null
                        jumpWithHistory(chapterIndex - 1, 0)
                    },
                    onNextChapter = {
                        haptics?.perform(HapticKind.SNAP)
                        sliderDraggingChapter = null
                        jumpWithHistory(chapterIndex + 1, 0)
                    },
                    onSliderChange = { nextCh ->
                        if (nextCh != (sliderDraggingChapter ?: chapterIndex)) {
                            haptics?.perform(HapticKind.TICK)
                            sliderDraggingChapter = nextCh
                        }
                    },
                    onSliderFinish = {
                        sliderDraggingChapter?.let { target ->
                            if (target != chapterIndex) {
                                jumpWithHistory(target, 0)
                            }
                        }
                        sliderDraggingChapter = null
                    },
                    onOpenToc = {
                        menuVisible = false
                        activeSheet = "toc"
                    },
                    onOpenAiMenu = {
                        menuVisible = false
                        activeSheet = "ai_quick"
                    },
                    onOpenToolsMenu = {
                        menuVisible = false
                        activeSheet = "tools"
                    }
                )
            }

            // ==================== 弹层 0A：AI 快捷面板（前情提要 / 本章梳理 / 人物关系 / AI 设置） ====================
            ReaderAiQuickSheet(
                visible = activeSheet == "ai_quick",
                chapterTitle = displayChapterSubtitle,
                accent = hudAccent,
                isDark = isDarkReader,
                onRequestRecap = {
                    activeSheet = null
                    onRequestRecap(chapterIndex)
                },
                onOpenChapterAi = {
                    activeSheet = null
                    onOpenChapterAi(chapterIndex)
                },
                onOpenCharacters = {
                    activeSheet = null
                    onOpenCharacterCards(chapterIndex)
                },
                onOpenAiSettings = {
                    activeSheet = null
                    onOpenAiSettings()
                },
                onDismiss = { activeSheet = null }
            )

            // ==================== 弹层 0B：工具面板（日夜 / 排版 / 搜索 / 翻页方式 / 双语 / 术语表） ====================
            ReaderToolsQuickSheet(
                visible = activeSheet == "tools",
                prefs = prefs,
                effectiveIsNight = effectiveIsNight,
                isFixedLayout = book.isFixedLayout,
                glossaryCount = bookGlossary.size,
                accent = hudAccent,
                isDark = isDarkReader,
                onToggleNight = {
                    haptics?.perform(HapticKind.TOGGLE)
                    val toNight = !effectiveIsNight
                    val nextTheme = if (toNight) {
                        if (READER_THEME_PRESETS.any { it.id == prefs.themeId && it.isDark }) prefs.themeId
                        else if (prefs.nightThemeId == "night_oled") "oled_black" else "twilight_slate"
                    } else {
                        if (READER_THEME_PRESETS.any { it.id == prefs.themeId && !it.isDark }) prefs.themeId else "warm_ivory"
                    }
                    onUpdatePrefs(prefs.copy(followSystemDark = false, isNightMode = toNight, themeId = nextTheme))
                },
                onOpenSettings = {
                    activeSheet = "settings"
                },
                onOpenSearch = {
                    activeSheet = "search"
                },
                onSelectPageMode = { nextMode ->
                    haptics?.perform(HapticKind.TOGGLE)
                    selectedParagraph = null
                    val curFirstPara = when (prefs.pageMode) {
                        PageTurnMode.SCROLL -> scrollFirstVisibleParaIdx
                        PageTurnMode.FOCUS -> focusBlockIndex
                        else -> pages.getOrNull(safePage)?.columns?.firstOrNull()?.firstOrNull()?.paragraphIndex ?: 0
                    }.coerceIn(0, (paragraphs.size - 1).coerceAtLeast(0))
                    if (nextMode == PageTurnMode.SCROLL) {
                        scrollFirstVisibleParaIdx = curFirstPara
                    } else if (nextMode == PageTurnMode.FOCUS) {
                        focusBlockIndex = curFirstPara
                    } else {
                        val targetPg = pages.indexOfFirst { pg ->
                            pg.columns.any { col -> col.any { it.paragraphIndex == curFirstPara } }
                        }
                        if (targetPg >= 0) pageInChapter = targetPg
                    }
                    onUpdatePrefs(prefs.copy(pageMode = nextMode))
                },
                onSelectBilingualMode = { modeIdx ->
                    haptics?.perform(HapticKind.TOGGLE)
                    onUpdatePrefs(prefs.copy(bilingualMode = modeIdx))
                },
                onOpenGlossary = {
                    activeSheet = "glossary"
                },
                onDismiss = { activeSheet = null }
            )

            // ==================== 弹层 1：目录树（支持折叠 / 搜索 / 节奏微标签）+ 书签书摘 ====================
            ReaderTocAndMarksSheet(
                visible = activeSheet == "toc",
                book = book,
                currentChapterIndex = chapterIndex,
                bookmarks = bookmarks.filter { it.bookId == book.id },
                getChapterPaceTag = getChapterPaceTag,
                onDismiss = { activeSheet = null },
                onSelectChapter = { idx ->
                    haptics?.perform(HapticKind.TAP)
                    if (idx != chapterIndex) {
                        navBackStack = (navBackStack + (chapterIndex to safePage)).takeLast(15)
                        navForwardStack = emptyList()
                    }
                    chapterIndex = idx
                    pageInChapter = 0
                    activeSheet = null
                },
                onJumpBookmark = { bm ->
                    navBackStack = (navBackStack + (chapterIndex to safePage)).takeLast(15)
                    navForwardStack = emptyList()
                    chapterIndex = bm.chapterIndex.coerceIn(0, (book.chapters.size - 1).coerceAtLeast(0))
                    pageInChapter = bm.pageIndex.coerceAtLeast(0)
                    activeSheet = null
                },
                onDeleteBookmark = onDeleteBookmark
            )

            // ==================== 弹层 2：全书跨章全文搜索 ====================
            ReaderFullTextSearchSheet(
                visible = activeSheet == "search",
                book = book,
                readChapterBody = readChapterBody,
                onDismiss = { activeSheet = null },
                onSelectHit = { hit ->
                    chapterIndex = hit.chapterIndex
                    pageInChapter = 0
                    activeSheet = null
                }
            )

            // ==================== 弹层 4：本书术语表与双语译文缓存管理 ====================
            BookGlossarySheet(
                visible = activeSheet == "glossary",
                bookTitle = book.title,
                terms = bookGlossary,
                isExtracting = isExtractingGlossary,
                onAddTerm = onAddGlossaryTerm,
                onDeleteTerm = onDeleteGlossaryTerm,
                onAutoExtractChapterTerms = { onExtractGlossaryForChapter(chapterIndex) },
                onClearTranslationCache = onClearBilingualCache,
                onDismiss = { activeSheet = null }
            )

            // ==================== 弹层 3：阅读主题、护眼、壁纸、排版与自动滚动设置 ====================
            ReaderSettingsSheet(
                visible = activeSheet == "settings",
                prefs = prefs,
                offlineTranslateState = offlineTranslateState,
                onToggleOfflineTranslate = onToggleOfflineTranslate,
                onRetryOfflineTranslate = onRetryOfflineTranslate,
                offlineTtsState = offlineTtsState,
                onToggleOfflineTts = onToggleOfflineTts,
                onRetryOfflineTts = onRetryOfflineTts,
                onSelectOfflineTtsSpeaker = onSelectOfflineTtsSpeaker,
                onUpdatePrefs = onUpdatePrefs,
                onPickCustomWallpaper = onPickCustomWallpaper,
                onOpenAiSettings = {
                    activeSheet = null
                    onOpenAiSettings()
                },
                onDismiss = { activeSheet = null }
            )
        }
    }
}

/**
 * 单张完整纸页绘制（四边留白 + 页眉章节/进度条 + 分栏正文/固定版面页 + 页脚电量/页码/时间，整体参与 3D 折页翻动）
 */
@Composable
private fun SingleRenderedPaperSheet(
    book: BookItem,
    chapterTitle: String,
    pageLayout: ReaderPageLayout,
    pageNumber: Int,
    totalPages: Int,
    bookProgress: Float,
    clockText: String,
    batteryPercent: Int,
    themePreset: ReaderThemePreset,
    prefs: ReaderPrefs,
    customWallpaperBitmap: Bitmap?,
    bodyTextStyle: TextStyle,
    textMeasurer: TextMeasurer,
    highlightedParaIndex: Int,
    highlightedSentenceText: String = "",
    recordParagraphRects: MutableMap<Int, Rect>?,
    recordPageSlices: MutableList<RenderedSliceLayout>? = null,
    topInsetPx: Int = 0
) {
    val marginDp = prefs.pageMarginDp.dp
    val paraGapPx = with(LocalDensity.current) { prefs.paragraphSpacingDp.dp.toPx() }
    val colGapPx = with(LocalDensity.current) { 28.dp.toPx() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(themePreset.paperBg)
    ) {
        PaperWallpaperBackground(
            themePreset = themePreset,
            wallpaperId = prefs.wallpaperId,
            customWallpaperBitmap = customWallpaperBitmap,
            wallpaperAlpha = prefs.wallpaperAlpha
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            ReaderTopStatusHeader(
                chapterTitle = chapterTitle,
                progress = bookProgress,
                themePreset = themePreset,
                horizontalMargin = marginDp
            )

            val rawSlice = pageLayout.columns.firstOrNull()?.firstOrNull()?.text.orEmpty()
            if (book.isFixedLayout && (rawSlice.startsWith("[PDF_PAGE:") || rawSlice.startsWith("[CBZ_ENTRY:"))) {
                FixedLayoutPageRenderer(
                    book = book,
                    marker = rawSlice,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = marginDp)
                )
            } else {
                // 预计算并缓存本页各段 TextLayoutResult，彻底消除 120Hz 折页绘制期间每帧重复排版测量的卡顿
                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = marginDp, vertical = 6.dp)
                ) {
                    val colCount = pageLayout.columns.size.coerceAtLeast(1)
                    val colWidthPx = ((constraints.maxWidth - (colCount - 1) * colGapPx) / colCount).coerceAtLeast(60f)
                    val colWidthInt = colWidthPx.roundToInt().coerceAtLeast(40)
                    val measuredColumns = remember(pageLayout, bodyTextStyle, colWidthInt, highlightedParaIndex, highlightedSentenceText) {
                        val continuationStyle = bodyTextStyle.copy(textIndent = TextIndent.None)
                        pageLayout.columns.map { slices ->
                            slices.map { slice ->
                                val sliceStyle = if (slice.isContinuation) continuationStyle else bodyTextStyle
                                val annotated = if (slice.paragraphIndex == highlightedParaIndex && highlightedSentenceText.isNotBlank()) {
                                    buildSentenceHighlightedText(slice.text, highlightedSentenceText, themePreset.accent)
                                } else null
                                val measured = if (annotated != null) {
                                    textMeasurer.measure(
                                        text = annotated,
                                        style = sliceStyle,
                                        constraints = Constraints(maxWidth = colWidthInt)
                                    )
                                } else {
                                    textMeasurer.measure(
                                        text = slice.text,
                                        style = sliceStyle,
                                        constraints = Constraints(maxWidth = colWidthInt)
                                    )
                                }
                                slice to measured
                            }
                        }
                    }

                    Canvas(modifier = Modifier.fillMaxSize()) {
                        recordParagraphRects?.clear()
                        recordPageSlices?.clear()
                        var runningFlatOffset = 0
                        val marginLeftApprox = prefs.pageMarginDp * density
                        // 精确累加状态栏挖孔高度 + 页眉高度 + 正文上内边距，长按按字命中精准不偏移
                        val topOffsetApprox = topInsetPx.toFloat() + (38f + 6f) * density

                        measuredColumns.forEachIndexed { colIdx, colEntries ->
                            val xStart = colIdx * (colWidthPx + colGapPx)
                            var yCursor = 0f
                            colEntries.forEach { (slice, layoutResult) ->
                                val h = layoutResult.size.height.toFloat()
                                if (slice.paragraphIndex == highlightedParaIndex) {
                                    drawRoundRect(
                                        color = themePreset.accent.copy(alpha = 0.18f),
                                        topLeft = Offset(xStart - 4.dp.toPx(), yCursor - 2.dp.toPx()),
                                        size = androidx.compose.ui.geometry.Size(colWidthPx + 8.dp.toPx(), h + 4.dp.toPx()),
                                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(6.dp.toPx(), 6.dp.toPx())
                                    )
                                }
                                drawText(
                                    textLayoutResult = layoutResult,
                                    topLeft = Offset(xStart, yCursor)
                                )
                                if (recordPageSlices != null) {
                                    recordPageSlices.add(
                                        RenderedSliceLayout(
                                            paragraphIndex = slice.paragraphIndex,
                                            sliceText = slice.text,
                                            originX = marginLeftApprox + xStart,
                                            originY = topOffsetApprox + yCursor,
                                            layoutResult = layoutResult,
                                            flatStartOffset = runningFlatOffset
                                        )
                                    )
                                    runningFlatOffset += slice.text.length
                                }
                                if (recordParagraphRects != null) {
                                    val absRect = Rect(
                                        left = marginLeftApprox + xStart,
                                        top = topOffsetApprox + yCursor,
                                        right = marginLeftApprox + xStart + colWidthPx,
                                        bottom = topOffsetApprox + yCursor + h
                                    )
                                    val prev = recordParagraphRects[slice.paragraphIndex]
                                    recordParagraphRects[slice.paragraphIndex] = if (prev == null) absRect else Rect(
                                        minOf(prev.left, absRect.left),
                                        minOf(prev.top, absRect.top),
                                        maxOf(prev.right, absRect.right),
                                        maxOf(prev.bottom, absRect.bottom)
                                    )
                                }
                                yCursor += h + paraGapPx
                            }
                        }
                    }
                }
            }

            ReaderBottomStatusFooter(
                batteryPercent = batteryPercent,
                pageText = "$pageNumber/$totalPages · ${(bookProgress * 100).roundToInt()}%",
                clockText = clockText,
                themePreset = themePreset,
                horizontalMargin = marginDp
            )
        }
    }
}

@Composable
internal fun PaperWallpaperBackground(
    themePreset: ReaderThemePreset,
    wallpaperId: String,
    customWallpaperBitmap: Bitmap?,
    wallpaperAlpha: Float
) {
    if (wallpaperId == "none" || wallpaperAlpha <= 0.01f) return
    if (wallpaperId == "custom" && customWallpaperBitmap != null) {
        Image(
            bitmap = customWallpaperBitmap.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            alpha = wallpaperAlpha.coerceIn(0f, 0.85f),
            modifier = Modifier.fillMaxSize()
        )
        return
    }
    Canvas(modifier = Modifier.fillMaxSize()) {
        when (wallpaperId) {
            "ink_mist" -> {
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            themePreset.accent.copy(alpha = 0.22f * wallpaperAlpha),
                            Color.Transparent
                        ),
                        center = Offset(size.width * 0.82f, size.height * 0.18f),
                        radius = size.maxDimension * 0.6f
                    )
                )
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0xFF8C7A6B).copy(alpha = 0.24f * wallpaperAlpha),
                            Color.Transparent
                        ),
                        center = Offset(size.width * 0.14f, size.height * 0.84f),
                        radius = size.maxDimension * 0.55f
                    )
                )
            }
            "bamboo_shadow" -> {
                drawRect(
                    brush = Brush.linearGradient(
                        colors = listOf(
                            Color(0xFF3E7B58).copy(alpha = 0.22f * wallpaperAlpha),
                            Color.Transparent,
                            Color(0xFF2B5942).copy(alpha = 0.16f * wallpaperAlpha)
                        ),
                        start = Offset(0f, 0f),
                        end = Offset(size.width, size.height)
                    )
                )
            }
            "aurora_silk" -> {
                drawRect(
                    brush = Brush.linearGradient(
                        colors = listOf(
                            Color(0xFF5D8BF4).copy(alpha = 0.24f * wallpaperAlpha),
                            Color(0xFFE5A167).copy(alpha = 0.18f * wallpaperAlpha),
                            Color.Transparent
                        )
                    )
                )
            }
        }
    }
}

@Composable
private fun FixedLayoutPageRenderer(
    book: BookItem,
    marker: String,
    modifier: Modifier = Modifier
) {
    val bmp by produceState<Bitmap?>(initialValue = null, book.sourceFilePath, marker) {
        value = withContext(Dispatchers.IO) {
            val src = book.sourceFilePath?.let { File(it) } ?: return@withContext null
            if (!src.exists()) return@withContext null
            if (marker.startsWith("[PDF_PAGE:")) {
                val pageIdx = marker.removePrefix("[PDF_PAGE:").removeSuffix("]").toIntOrNull() ?: 0
                runCatching {
                    ParcelFileDescriptor.open(src, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                        PdfRenderer(pfd).use { renderer ->
                            if (pageIdx in 0 until renderer.pageCount) {
                                renderer.openPage(pageIdx).use { page ->
                                    val w = 1080
                                    val h = (w.toFloat() / page.width.coerceAtLeast(1) * page.height).toInt().coerceIn(400, 2400)
                                    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                    out.eraseColor(android.graphics.Color.WHITE)
                                    page.render(out, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                    out
                                }
                            } else null
                        }
                    }
                }.getOrNull()
            } else if (marker.startsWith("[CBZ_ENTRY:")) {
                val entryName = marker.removePrefix("[CBZ_ENTRY:").removeSuffix("]")
                runCatching {
                    ZipFile(src).use { zip ->
                        val e = zip.getEntry(entryName) ?: return@use null
                        val bytes = zip.getInputStream(e).readBytes()
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                        val longest = maxOf(bounds.outWidth, bounds.outHeight)
                        var sample = 1
                        while (longest > 0 && longest / sample > 2200) sample *= 2
                        BitmapFactory.decodeByteArray(
                            bytes,
                            0,
                            bytes.size,
                            BitmapFactory.Options().apply { inSampleSize = sample }
                        )
                    }
                }.getOrNull()
            } else null
        }
    }

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        val currentBmp = bmp
        if (currentBmp != null) {
            Image(
                bitmap = currentBmp.asImageBitmap(),
                contentDescription = "固定版面书页",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Text("正在渲染版面…", fontSize = 13.sp, color = Color.Gray)
        }
    }
}

@Composable
internal fun ReaderTopStatusHeader(
    chapterTitle: String,
    progress: Float,
    themePreset: ReaderThemePreset,
    horizontalMargin: androidx.compose.ui.unit.Dp
) {
    val animProgress by animateFloatAsState(
        targetValue = progress.coerceIn(0.01f, 1f),
        animationSpec = tween(260),
        label = "readerTopProgress"
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(38.dp)
            .padding(horizontal = horizontalMargin),
        verticalArrangement = Arrangement.Center
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = chapterTitle,
                fontSize = 11.5.sp,
                letterSpacing = 0.2.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = themePreset.textSecondary.copy(alpha = 0.72f),
                modifier = Modifier.weight(1f)
            )
        }
        Spacer(modifier = Modifier.height(5.dp))
        // 顶部极细平滑阅读进度条
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.5.dp)
                .clip(Capsule())
                .background(themePreset.textSecondary.copy(alpha = 0.14f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(animProgress)
                    .fillMaxHeight()
                    .background(themePreset.accent.copy(alpha = 0.68f))
            )
        }
    }
}

@Composable
internal fun ReaderBottomStatusFooter(
    batteryPercent: Int,
    pageText: String,
    clockText: String,
    themePreset: ReaderThemePreset,
    horizontalMargin: androidx.compose.ui.unit.Dp
) {
    val mutedColor = themePreset.textSecondary.copy(alpha = 0.72f)
    val lowBattery = batteryPercent in 1..20
    val footerNumStyle = androidx.compose.ui.text.TextStyle(
        fontSize = 11.sp,
        letterSpacing = 0.15.sp,
        fontFeatureSettings = "tnum",
        color = mutedColor
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(34.dp)
            .padding(horizontal = horizontalMargin),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        // 左侧电量图标 + 等宽数值（低电量 ≤20% 自动柔和变红提醒）
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Canvas(modifier = Modifier.size(18.dp, 10.dp)) {
                val strokeColor = if (lowBattery) Color(0xFFD9534F).copy(alpha = 0.85f) else mutedColor
                drawRoundRect(
                    color = strokeColor,
                    size = androidx.compose.ui.geometry.Size(size.width - 2.dp.toPx(), size.height),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.dp.toPx())
                )
                drawRect(
                    color = strokeColor,
                    topLeft = Offset(size.width - 1.5.dp.toPx(), size.height * 0.28f),
                    size = androidx.compose.ui.geometry.Size(1.5.dp.toPx(), size.height * 0.44f)
                )
                val fillFrac = (batteryPercent / 100f).coerceIn(0.08f, 1f)
                drawRoundRect(
                    color = strokeColor,
                    topLeft = Offset(1.8.dp.toPx(), 1.8.dp.toPx()),
                    size = androidx.compose.ui.geometry.Size((size.width - 5.6.dp.toPx()) * fillFrac, size.height - 3.6.dp.toPx()),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(1.dp.toPx())
                )
            }
            Text(
                text = "$batteryPercent%",
                style = footerNumStyle.copy(
                    color = if (lowBattery) Color(0xFFD9534F).copy(alpha = 0.85f) else mutedColor
                )
            )
        }

        // 中央页码 / 百分比（等宽数字防跳动）
        Text(
            text = pageText,
            style = footerNumStyle
        )

        // 右侧实时时间（等宽数字防跳动）
        Text(
            text = clockText,
            style = footerNumStyle
        )
    }
}

@Composable
private fun DraggableEyeCareRuler(
    yFraction: Float,
    accentColor: Color,
    onYFractionChange: (Float) -> Unit
) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val totalH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val bandHeight = 84.dp
        val bandHeightPx = with(LocalDensity.current) { bandHeight.toPx() }
        val centerY = yFraction * totalH
        val topDimH = with(LocalDensity.current) { (centerY - bandHeightPx / 2f).coerceAtLeast(0f).toDp() }

        Column(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(topDimH)
                    .background(Color.Black.copy(alpha = 0.42f))
            )
            // 可拖动透明聚焦条带
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(bandHeight)
                    .border(1.dp, accentColor.copy(alpha = 0.45f))
                    .pointerInput(totalH) {
                        detectVerticalDragGestures { change, dragAmount ->
                            change.consume()
                            onYFractionChange((yFraction + dragAmount / totalH).coerceIn(0.08f, 0.92f))
                        }
                    }
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = 8.dp)
                        .clip(Capsule())
                        .background(accentColor.copy(alpha = 0.24f))
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text("护眼标尺 ↕", fontSize = 10.sp, color = accentColor)
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .background(Color.Black.copy(alpha = 0.42f))
            )
        }
    }
}

@Composable
private fun ParagraphCapsuleItem(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit
) {
    val isDark = LocalIsDarkGlass.current
    Column(
        modifier = Modifier
            .clip(RoundedRectangle(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = LocalAppTheme.current.accent,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
            color = if (isDark) Color(0xFFF0F4FC) else Color(0xFF1A2233)
        )
    }
}

@Composable
internal fun ReaderAiGuidePill(
    label: String,
    accent: Color,
    isDark: Boolean,
    backdrop: top.yukonga.miuix.kmp.blur.LayerBackdrop? = null,
    onClick: () -> Unit,
    onDismiss: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .liquidGlassSurface(
                backdrop = backdrop,
                isDark = isDark,
                shape = Capsule(),
                blurDp = 20.dp
            )
            .background(accent.copy(alpha = if (isDark) 0.14f else 0.08f), Capsule())
            .border(
                width = 0.9.dp,
                color = accent.copy(alpha = if (isDark) 0.36f else 0.26f),
                shape = Capsule()
            )
            .clickable(onClick = onClick)
            .padding(start = 16.dp, end = if (onDismiss != null) 8.dp else 16.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = Icons.Rounded.AutoAwesome,
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(17.dp)
        )
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (isDark) Color(0xFFF1F5FC) else Color(0xFF1A2233),
            maxLines = 1
        )
        if (onDismiss != null) {
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = if (isDark) 0.18f else 0.11f))
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = "忽略",
                    tint = accent,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}

@Composable
internal fun ReaderHudTopBar(
    title: String,
    subtitle: String,
    isDragging: Boolean,
    isPlayingTts: Boolean,
    isBookmarked: Boolean,
    accent: Color,
    isDark: Boolean,
    backdrop: top.yukonga.miuix.kmp.blur.LayerBackdrop,
    onBack: () -> Unit,
    onStartTts: () -> Unit,
    onToggleBookmark: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .liquidGlassSurface(
                backdrop = backdrop,
                isDark = isDark,
                shape = Capsule(),
                blurDp = 22.dp
            )
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        GlassIslandIconButton(
            icon = Icons.AutoMirrored.Outlined.ArrowBack,
            contentDescription = "返回书架",
            onClick = onBack
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 8.dp)
        ) {
            Text(
                text = title,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (isDark) Color(0xFFF2F6FC) else Color(0xFF171E2C)
            )
            Text(
                text = subtitle,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (isDragging) accent
                else if (isDark) Color(0xFF93A3BE) else Color(0xFF667388)
            )
        }
        GlassIslandIconButton(
            icon = Icons.Rounded.Headphones,
            contentDescription = "开启听书",
            tint = if (isPlayingTts) accent else null,
            onClick = onStartTts
        )
        GlassIslandIconButton(
            icon = if (isBookmarked) Icons.Rounded.Bookmark else Icons.Outlined.BookmarkBorder,
            contentDescription = if (isBookmarked) "移除书签" else "添加书签",
            tint = if (isBookmarked) accent else null,
            onClick = onToggleBookmark
        )
    }
}

@Composable
internal fun ReaderHudBottomPanel(
    chapterCount: Int,
    activeSliderChapter: Int,
    accent: Color,
    isDark: Boolean,
    backdrop: top.yukonga.miuix.kmp.blur.LayerBackdrop,
    showAiButton: Boolean = true,
    backChapterLabel: String? = null,
    forwardChapterLabel: String? = null,
    footnoteCount: Int = 0,
    onJumpBack: () -> Unit = {},
    onJumpForward: () -> Unit = {},
    onOpenFootnotes: () -> Unit = {},
    onPrevChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onSliderChange: (Int) -> Unit,
    onSliderFinish: () -> Unit,
    onOpenToc: () -> Unit,
    onOpenAiMenu: () -> Unit,
    onOpenToolsMenu: () -> Unit
) {
    val hasContextualChips = backChapterLabel != null || forwardChapterLabel != null || footnoteCount > 0
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .liquidGlassSurface(
                backdrop = backdrop,
                isDark = isDark,
                shape = RoundedRectangle(26.dp),
                blurDp = 24.dp
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (hasContextualChips) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                backChapterLabel?.let { lbl ->
                    SmallGlassChip(lbl, isDark, onClick = onJumpBack)
                }
                forwardChapterLabel?.let { lbl ->
                    SmallGlassChip(lbl, isDark, onClick = onJumpForward)
                }
                if (footnoteCount > 0) {
                    SmallGlassChip("本页注释 $footnoteCount", isDark, onClick = onOpenFootnotes)
                }
            }
        }

        // 第一层：‹ + 全宽主题色进度条 + ›
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val canPrev = activeSliderChapter > 0
            val canNext = activeSliderChapter + 1 < chapterCount
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f))
                    .clickable(enabled = canPrev, onClick = onPrevChapter),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.ChevronLeft,
                    contentDescription = "上一章",
                    tint = if (canPrev) {
                        if (isDark) Color(0xFFEEF3FC) else Color(0xFF1F2937)
                    } else Color.Gray.copy(alpha = 0.35f),
                    modifier = Modifier.size(19.dp)
                )
            }
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.Center
            ) {
                if (chapterCount > 1) {
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp)
                            .height(10.dp)
                    ) {
                        val tickCount = (chapterCount - 1).coerceIn(1, 24)
                        val tickColor = if (isDark) Color.White.copy(alpha = 0.25f) else Color.Black.copy(alpha = 0.16f)
                        for (i in 0..tickCount) {
                            val x = size.width * (i.toFloat() / tickCount.toFloat())
                            drawLine(
                                color = tickColor,
                                start = Offset(x, size.height * 0.25f),
                                end = Offset(x, size.height * 0.75f),
                                strokeWidth = 1.dp.toPx()
                            )
                        }
                    }
                }
                Slider(
                    value = activeSliderChapter.toFloat(),
                    enabled = chapterCount > 1,
                    onValueChange = { v ->
                        onSliderChange(v.roundToInt().coerceIn(0, (chapterCount - 1).coerceAtLeast(0)))
                    },
                    onValueChangeFinished = onSliderFinish,
                    valueRange = 0f..(chapterCount - 1).coerceAtLeast(1).toFloat(),
                    modifier = Modifier.fillMaxWidth(),
                    colors = SliderDefaults.colors(
                        thumbColor = accent,
                        activeTrackColor = accent,
                        inactiveTrackColor = accent.copy(alpha = if (isDark) 0.24f else 0.16f)
                    )
                )
            }
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f))
                    .clickable(enabled = canNext, onClick = onNextChapter),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.ChevronRight,
                    contentDescription = "下一章",
                    tint = if (canNext) {
                        if (isDark) Color(0xFFEEF3FC) else Color(0xFF1F2937)
                    } else Color.Gray.copy(alpha = 0.35f),
                    modifier = Modifier.size(19.dp)
                )
            }
        }

        // 第二层：极简等宽三枚按钮（目录 | AI | 工具）
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                ReaderBottomToolItem("目录", Icons.AutoMirrored.Outlined.FormatListBulleted, isDark, onOpenToc)
            }
            if (showAiButton) {
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    ReaderBottomToolItem("AI", Icons.Rounded.AutoAwesome, isDark, onOpenAiMenu, iconTint = accent)
                }
            }
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                ReaderBottomToolItem("工具", Icons.Outlined.Tune, isDark, onOpenToolsMenu)
            }
        }
    }
}

@Composable
internal fun ReaderAiQuickSheet(
    visible: Boolean,
    chapterTitle: String,
    accent: Color,
    isDark: Boolean,
    onRequestRecap: () -> Unit,
    onOpenChapterAi: () -> Unit,
    onOpenCharacters: () -> Unit = {},
    onOpenAiSettings: () -> Unit,
    onDismiss: () -> Unit
) {
    val cardBg = if (isDark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.035f)
    val cardBorder = if (isDark) Color.White.copy(alpha = 0.09f) else Color.Black.copy(alpha = 0.06f)
    LiquidGlassBottomSheet(
        visible = visible,
        title = "小荟 AI",
        subtitle = chapterTitle,
        fullHeightFraction = 0.56f,
        onDismiss = onDismiss
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ReaderQuickActionRow(
                icon = Icons.Outlined.HistoryEdu,
                title = "前情提要",
                desc = "回顾已读剧情与人物，安心续读",
                accent = accent,
                isDark = isDark,
                cardBg = cardBg,
                cardBorder = cardBorder,
                onClick = onRequestRecap
            )
            ReaderQuickActionRow(
                icon = Icons.Rounded.AutoAwesome,
                title = "本章知识梳理",
                desc = "知识卡片 · 脉络流程 · 听2分钟播客",
                accent = accent,
                isDark = isDark,
                cardBg = cardBg,
                cardBorder = cardBorder,
                onClick = onOpenChapterAi
            )
            ReaderQuickActionRow(
                icon = Icons.Outlined.Group,
                title = "人物关系",
                desc = "按当前进度整理已出场人物（零剧透）",
                accent = accent,
                isDark = isDark,
                cardBg = cardBg,
                cardBorder = cardBorder,
                onClick = onOpenCharacters
            )
            ReaderQuickActionRow(
                icon = Icons.Outlined.Tune,
                title = "AI 设置",
                desc = "调整阅读轻提示、模型与缓存",
                accent = accent,
                isDark = isDark,
                cardBg = cardBg,
                cardBorder = cardBorder,
                onClick = onOpenAiSettings
            )
        }
    }
}

@Composable
internal fun CharacterCardsBottomSheet(
    visible: Boolean,
    bookTitle: String,
    chapterTitle: String,
    isLoading: Boolean,
    items: List<CharacterCardItem>,
    errorText: String?,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit
) {
    val isDark = LocalIsDarkGlass.current
    val accent = LocalAppTheme.current.accent
    val cardBg = if (isDark) Color.White.copy(alpha = 0.055f) else Color.Black.copy(alpha = 0.032f)
    val cardBorder = if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f)
    LiquidGlassBottomSheet(
        visible = visible,
        title = "人物关系小卡",
        subtitle = "《$bookTitle》· 截止 $chapterTitle（零剧透）",
        fullHeightFraction = 0.72f,
        headerTrailing = {
            GlassIslandIconButton(
                icon = Icons.Outlined.Refresh,
                contentDescription = "重新整理",
                tint = accent,
                onClick = { if (!isLoading) onRefresh() }
            )
        },
        onDismiss = onDismiss
    ) {
        when {
            isLoading -> {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    androidx.compose.material3.CircularProgressIndicator(
                        color = accent,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Text("小荟正在整理已出场人物…", fontSize = 13.sp, color = Color.Gray)
                }
            }
            !errorText.isNullOrBlank() -> {
                Text(errorText, fontSize = 13.sp, color = Color(0xFFDC2626))
            }
            items.isEmpty() -> {
                Text("当前已读内容暂未识别到明确人物。", fontSize = 13.sp, color = Color.Gray)
            }
            else -> {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items.forEach { p ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedRectangle(16.dp))
                                .background(cardBg)
                                .border(0.75.dp, cardBorder, RoundedRectangle(16.dp))
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = p.name,
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isDark) Color(0xFFF1F5FC) else Color(0xFF1A2233)
                                )
                                if (p.role.isNotBlank()) {
                                    Text(
                                        text = p.role,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = accent,
                                        modifier = Modifier
                                            .clip(Capsule())
                                            .background(accent.copy(alpha = if (isDark) 0.20f else 0.10f))
                                            .padding(horizontal = 8.dp, vertical = 2.dp)
                                    )
                                }
                                if (p.firstSeen.isNotBlank()) {
                                    Text(
                                        text = if (p.firstSeen.startsWith("初见")) p.firstSeen else "初见 · ${p.firstSeen}",
                                        fontSize = 11.sp,
                                        color = Color.Gray,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (p.relation.isNotBlank()) {
                                Text(
                                    text = "关系：${p.relation}",
                                    fontSize = 12.5.sp,
                                    color = if (isDark) Color(0xFFD5E0F2) else Color(0xFF334158)
                                )
                            }
                            if (p.note.isNotBlank()) {
                                Text(
                                    text = p.note,
                                    fontSize = 12.sp,
                                    color = Color.Gray
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ReaderToolsQuickSheet(
    visible: Boolean,
    prefs: ReaderPrefs,
    effectiveIsNight: Boolean,
    isFixedLayout: Boolean,
    glossaryCount: Int,
    accent: Color,
    isDark: Boolean,
    onToggleNight: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSearch: () -> Unit,
    onSelectPageMode: (PageTurnMode) -> Unit,
    onSelectBilingualMode: (Int) -> Unit,
    onOpenGlossary: () -> Unit,
    onDismiss: () -> Unit
) {
    val labelColor = if (isDark) Color(0xFF9EB0CC) else Color(0xFF5D6B82)
    val cardBg = if (isDark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.035f)
    val cardBorder = if (isDark) Color.White.copy(alpha = 0.09f) else Color.Black.copy(alpha = 0.06f)
    LiquidGlassBottomSheet(
        visible = visible,
        title = "阅读工具",
        fullHeightFraction = 0.62f,
        onDismiss = onDismiss
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            // 顶部三大高频快捷卡：日夜 / 排版设置 / 书内搜索
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ReaderToolTile(
                    icon = if (effectiveIsNight) Icons.Outlined.LightMode else Icons.Outlined.DarkMode,
                    label = if (effectiveIsNight) "日间模式" else "夜间模式",
                    accent = accent,
                    isDark = isDark,
                    cardBg = cardBg,
                    cardBorder = cardBorder,
                    modifier = Modifier.weight(1f),
                    onClick = onToggleNight
                )
                ReaderToolTile(
                    icon = Icons.Outlined.TextFields,
                    label = "排版设置",
                    accent = accent,
                    isDark = isDark,
                    cardBg = cardBg,
                    cardBorder = cardBorder,
                    modifier = Modifier.weight(1f),
                    onClick = onOpenSettings
                )
                ReaderToolTile(
                    icon = Icons.Outlined.Search,
                    label = "书内搜索",
                    accent = accent,
                    isDark = isDark,
                    cardBg = cardBg,
                    cardBorder = cardBorder,
                    modifier = Modifier.weight(1f),
                    onClick = onOpenSearch
                )
            }

            // 翻页方式四段胶囊（附当前模式一句话说明，初次上手一目了然）
            val pageModeHint = when (prefs.pageMode) {
                PageTurnMode.CURL_3D -> "拟真纸书翻页"
                PageTurnMode.SLIDE -> "左右平移滑页"
                PageTurnMode.SCROLL -> "上下连续滚动"
                PageTurnMode.FOCUS -> "逐段居中聚焦"
            }
            SettingsSectionCard(
                title = "翻页方式",
                hint = pageModeHint,
                labelColor = labelColor,
                isDark = isDark
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(Capsule())
                        .background(if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f))
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf(
                        PageTurnMode.CURL_3D to "仿真",
                        PageTurnMode.SLIDE to "平移",
                        PageTurnMode.SCROLL to "滚动",
                        PageTurnMode.FOCUS to "专注"
                    ).forEach { (mode, lbl) ->
                        val sel = prefs.pageMode == mode
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(Capsule())
                                .background(if (sel) accent else Color.Transparent)
                                .clickable { onSelectPageMode(mode) }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = lbl,
                                fontSize = 12.5.sp,
                                fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (sel) Color.White else if (isDark) Color(0xFFD5E0F2) else Color(0xFF283246),
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            if (!isFixedLayout) {
                SettingsSectionCard(title = "双语与术语", labelColor = labelColor, isDark = isDark) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(Capsule())
                            .background(if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f))
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf(0 to "原文", 1 to "双语对照", 2 to "仅译文").forEach { (idx, lbl) ->
                            val sel = prefs.bilingualMode == idx
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(Capsule())
                                    .background(if (sel) accent else Color.Transparent)
                                    .clickable { onSelectBilingualMode(idx) }
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = lbl,
                                    fontSize = 12.5.sp,
                                    fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (sel) Color.White else if (isDark) Color(0xFFD5E0F2) else Color(0xFF283246),
                                    maxLines = 1
                                )
                            }
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedRectangle(12.dp))
                            .background(if (isDark) Color.White.copy(alpha = 0.05f) else Color.Black.copy(alpha = 0.03f))
                            .clickable(onClick = onOpenGlossary)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (glossaryCount > 0) "本书术语表（$glossaryCount 词条）" else "本书术语表",
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (isDark) Color(0xFFEEF3FC) else Color(0xFF1F2937)
                        )
                        Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = Color.Gray)
                    }
                }
            }
        }
    }
}

@Composable
private fun ReaderQuickActionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    desc: String,
    accent: Color,
    isDark: Boolean,
    cardBg: Color,
    cardBorder: Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedRectangle(16.dp))
            .background(cardBg)
            .border(0.75.dp, cardBorder, RoundedRectangle(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedRectangle(11.dp))
                .background(accent.copy(alpha = if (isDark) 0.22f else 0.12f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(19.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (isDark) Color(0xFFF0F4FC) else Color(0xFF1A2232)
            )
            Text(text = desc, fontSize = 11.5.sp, color = Color.Gray)
        }
        Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = Color.Gray)
    }
}

@Composable
private fun ReaderToolTile(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    accent: Color,
    isDark: Boolean,
    cardBg: Color,
    cardBorder: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedRectangle(16.dp))
            .background(cardBg)
            .border(0.75.dp, cardBorder, RoundedRectangle(16.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 13.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(icon, contentDescription = label, tint = accent, modifier = Modifier.size(21.dp))
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = if (isDark) Color(0xFFEEF3FC) else Color(0xFF1F2937),
            maxLines = 1
        )
    }
}

@Composable
private fun ReaderBottomToolItem(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    isDark: Boolean,
    onClick: () -> Unit,
    iconTint: Color? = null
) {
    val haptics = LocalHapticEngine.current
    Column(
        modifier = Modifier
            .clip(RoundedRectangle(14.dp))
            .clickable {
                haptics?.perform(HapticKind.TAP)
                onClick()
            }
            .padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = iconTint ?: if (isDark) Color(0xFFE6EEFC) else Color(0xFF1F283A),
            modifier = Modifier.size(21.dp)
        )
        Text(
            text = label,
            fontSize = 11.sp,
            color = if (isDark) Color(0xFFBAC8E0) else Color(0xFF47546B)
        )
    }
}

@Composable
internal fun SmallGlassChip(
    text: String,
    isDark: Boolean,
    enabled: Boolean = true,
    selected: Boolean = false,
    onClick: () -> Unit
) {
    val accent = LocalAppTheme.current.accent
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled) 1.07f else 1f,
        animationSpec = BiliPaiGlassSprings.crisp(),
        label = "smallChipBloom"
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
                    !enabled -> if (isDark) Color.White.copy(alpha = 0.04f) else Color.Black.copy(alpha = 0.02f)
                    selected -> accent.copy(alpha = if (isDark) 0.24f else 0.13f)
                    isPressed -> if (isDark) Color.White.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.90f)
                    else -> if (isDark) Color.White.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.64f)
                }
            )
            .border(
                if (selected) 1.dp else 0.75.dp,
                when {
                    selected -> accent.copy(alpha = if (isDark) 0.65f else 0.55f)
                    isDark -> Color.White.copy(alpha = 0.16f)
                    else -> Color.White.copy(alpha = 0.85f)
                },
                Capsule()
            )
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(
            text = text,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = when {
                selected -> accent
                isDark -> Color(0xFFE6EEFC).copy(alpha = if (enabled) 1f else 0.4f)
                else -> Color(0xFF1E2636).copy(alpha = if (enabled) 1f else 0.4f)
            }
        )
    }
}

@Composable
internal fun SmallReaderPillButton(
    text: String,
    themePreset: ReaderThemePreset,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(Capsule())
            .border(1.dp, themePreset.accent.copy(alpha = 0.4f), Capsule())
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 8.dp)
    ) {
        Text(text, fontSize = 13.sp, color = themePreset.accent, fontWeight = FontWeight.Medium)
    }
}

// ==================== 目录树（折叠 + 搜索）与书签书摘抽屉 ====================

@Composable
private fun ReaderTocAndMarksSheet(
    visible: Boolean,
    book: BookItem,
    currentChapterIndex: Int,
    bookmarks: List<BookmarkEntry>,
    getChapterPaceTag: (Int) -> String = { "" },
    onDismiss: () -> Unit,
    onSelectChapter: (Int) -> Unit,
    onJumpBookmark: (BookmarkEntry) -> Unit,
    onDeleteBookmark: (String) -> Unit
) {
    val isDark = LocalIsDarkGlass.current
    val appTheme = LocalAppTheme.current
    var tabIdx by remember { mutableIntStateOf(0) } // 0 = 目录, 1 = 书签与书摘, 2 = 我的笔记
    val regularMarks = remember(bookmarks) { bookmarks.filter { !it.isAiNote } }
    val aiNotes = remember(bookmarks) { bookmarks.filter { it.isAiNote } }
    var query by remember { mutableStateOf("") }
    val collapsedParents = remember { mutableStateMapOf<Int, Boolean>() }
    val tocListState = rememberLazyListState()

    LiquidGlassBottomSheet(
        visible = visible,
        title = book.title,
        subtitle = "共 ${book.chapters.size} 章 · 书签 ${regularMarks.size} 条 · 笔记 ${aiNotes.size} 篇",
        onDismiss = onDismiss,
        scrollableBody = false
    ) {
        val hasAnyParent = remember(book.chapters) {
            book.chapters.indices.any { i ->
                book.chapters.getOrNull(i + 1)?.let { it.level > book.chapters[i].level } == true
            }
        }
        val allParentsCollapsed = hasAnyParent && collapsedParents.values.any { it }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            listOf("目录树", "书签 (${regularMarks.size})", "我的笔记 (${aiNotes.size})").forEachIndexed { idx, label ->
                val sel = tabIdx == idx
                Box(
                    modifier = Modifier
                        .clip(Capsule())
                        .background(
                            if (sel) appTheme.accent
                            else (if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f))
                        )
                        .clickable { tabIdx = idx }
                        .padding(horizontal = 16.dp, vertical = 7.dp)
                ) {
                    Text(
                        text = label,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                        color = if (sel) Color.White else if (isDark) Color(0xFFD5E0F2) else Color(0xFF2A3448)
                    )
                }
            }
            if (tabIdx == 0 && hasAnyParent) {
                Box(
                    modifier = Modifier
                        .clip(Capsule())
                        .background(if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f))
                        .clickable {
                            if (allParentsCollapsed) {
                                collapsedParents.clear()
                            } else {
                                book.chapters.forEachIndexed { i, ch ->
                                    if (book.chapters.getOrNull(i + 1)?.let { it.level > ch.level } == true) {
                                        collapsedParents[ch.index] = true
                                    }
                                }
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 7.dp)
                ) {
                    Text(
                        text = if (allParentsCollapsed) "展开全部" else "折叠分册",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                        color = appTheme.accent
                    )
                }
            }
        }

        if (tabIdx == 0) {
            TextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("搜索章节标题…", fontSize = 13.sp) },
                singleLine = true,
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
                    focusedContainerColor = if (isDark) Color.White.copy(alpha = 0.07f) else Color.Black.copy(alpha = 0.04f),
                    unfocusedContainerColor = if (isDark) Color.White.copy(alpha = 0.07f) else Color.Black.copy(alpha = 0.04f),
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp)
                    .clip(Capsule())
            )

            val visibleChapters = remember(book.chapters, query, collapsedParents.toMap()) {
                if (query.isNotBlank()) {
                    book.chapters.filter { it.title.contains(query.trim(), ignoreCase = true) }
                } else {
                    val out = mutableListOf<ChapterRef>()
                    var skipUntilLevel = Int.MAX_VALUE
                    for (ch in book.chapters) {
                        if (ch.level > skipUntilLevel) continue
                        skipUntilLevel = Int.MAX_VALUE
                        out.add(ch)
                        if (collapsedParents[ch.index] == true) {
                            skipUntilLevel = ch.level
                        }
                    }
                    out
                }
            }

            LaunchedEffect(visible, tabIdx, currentChapterIndex, visibleChapters.size) {
                if (visible && tabIdx == 0 && query.isBlank()) {
                    val idx = visibleChapters.indexOfFirst { it.index == currentChapterIndex }
                    if (idx > 2) tocListState.scrollToItem(idx - 2)
                }
            }

            LazyColumn(
                state = tocListState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp)
            ) {
                itemsIndexed(visibleChapters) { _, ch ->
                    val hasChildren = book.chapters.getOrNull(ch.index + 1)?.let { it.level > ch.level } == true
                    val isCollapsed = collapsedParents[ch.index] == true
                    val isCur = ch.index == currentChapterIndex
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedRectangle(12.dp))
                            .background(
                                if (isCur) appTheme.accent.copy(alpha = if (isDark) 0.18f else 0.12f)
                                else Color.Transparent
                            )
                            .clickable { onSelectChapter(ch.index) }
                            .padding(
                                start = (10 + ch.level * 16).dp,
                                end = 10.dp,
                                top = 11.dp,
                                bottom = 11.dp
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = ch.title,
                            fontSize = 14.sp,
                            fontWeight = if (isCur) FontWeight.Bold else FontWeight.Normal,
                            color = if (isCur) appTheme.accent else {
                                if (isDark) Color(0xFFE1E8F5) else Color(0xFF1F2736)
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        val pace = remember(ch.index, visible) { getChapterPaceTag(ch.index) }
                        if (pace.isNotBlank()) {
                            Text(
                                text = pace,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = appTheme.accent,
                                maxLines = 1,
                                modifier = Modifier
                                    .padding(start = 6.dp)
                                    .clip(Capsule())
                                    .background(appTheme.accent.copy(alpha = if (isDark) 0.18f else 0.10f))
                                    .padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                        if (hasChildren && query.isBlank()) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(Capsule())
                                    .clickable {
                                        collapsedParents[ch.index] = !isCollapsed
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (isCollapsed) Icons.Outlined.ChevronRight else Icons.Outlined.ExpandMore,
                                    contentDescription = if (isCollapsed) "展开子章节" else "折叠子章节",
                                    tint = Color.Gray,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }
        } else if (tabIdx == 2) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (aiNotes.isEmpty()) {
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            com.shuhui.reader.ui.discover.ShuhuiMiniMascot(
                                sizeDp = 52.dp,
                                pose = com.shuhui.reader.ui.discover.ShuhuiMascotPose.READ
                            )
                            Text(
                                text = "还没有收藏的 AI 笔记",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (isDark) Color(0xFFDCE5F5) else Color(0xFF2A3448)
                            )
                            Text(
                                text = "在章节梳理或段落精读里点击「存为读书笔记」，精华就会归档到这里",
                                fontSize = 12.sp,
                                color = Color.Gray
                            )
                        }
                    }
                } else {
                    itemsIndexed(aiNotes) { _, note ->
                        var expanded by remember(note.id) { mutableStateOf(false) }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedRectangle(16.dp))
                                .background(appTheme.accent.copy(alpha = if (isDark) 0.14f else 0.08f))
                                .border(0.75.dp, appTheme.accent.copy(alpha = 0.24f), RoundedRectangle(16.dp))
                                .clickable { expanded = !expanded }
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = note.noteTitle.ifBlank { "AI 读书笔记" },
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = appTheme.accent,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = "跳到章节",
                                        fontSize = 11.sp,
                                        color = appTheme.accent,
                                        modifier = Modifier
                                            .clip(Capsule())
                                            .clickable { onJumpBookmark(note) }
                                            .padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                    Icon(
                                        imageVector = Icons.Outlined.DeleteOutline,
                                        contentDescription = "删除笔记",
                                        tint = Color.Gray,
                                        modifier = Modifier
                                            .size(20.dp)
                                            .clickable { onDeleteBookmark(note.id) }
                                    )
                                }
                            }
                            Text(
                                text = note.chapterTitle,
                                fontSize = 11.5.sp,
                                color = Color.Gray
                            )
                            Text(
                                text = note.quoteText,
                                fontSize = 13.sp,
                                lineHeight = 19.sp,
                                maxLines = if (expanded) 40 else 4,
                                overflow = TextOverflow.Ellipsis,
                                color = if (isDark) Color(0xFFE4ECF8) else Color(0xFF202838)
                            )
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (regularMarks.isEmpty()) {
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            com.shuhui.reader.ui.discover.ShuhuiMiniMascot(
                                sizeDp = 52.dp,
                                pose = com.shuhui.reader.ui.discover.ShuhuiMascotPose.IDLE
                            )
                            Text(
                                text = "还没有书签或书摘哦，点击顶栏书签或长按正文就能收藏啦",
                                fontSize = 13.sp,
                                color = Color.Gray
                            )
                        }
                    }
                } else {
                    item {
                        val exportCtx = LocalContext.current
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(bottom = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SmallGlassChip("导出 Markdown", isDark) {
                                HighlightExportHelper.shareText(
                                    exportCtx,
                                    "《${book.title}》Markdown 笔记",
                                    HighlightExportHelper.buildMarkdown(book, regularMarks)
                                )
                            }
                            SmallGlassChip("导出 Obsidian", isDark) {
                                HighlightExportHelper.shareText(
                                    exportCtx,
                                    "《${book.title}》Obsidian 笔记",
                                    HighlightExportHelper.buildObsidianCallout(book, regularMarks)
                                )
                            }
                            SmallGlassChip("生成书摘卡片图", isDark) {
                                val target = regularMarks.firstOrNull { it.isExcerpt } ?: regularMarks.first()
                                HighlightExportHelper.saveAndShareQuoteCard(
                                    context = exportCtx,
                                    bookTitle = book.title,
                                    author = book.author,
                                    chapterTitle = target.chapterTitle,
                                    quoteText = target.quoteText
                                )
                            }
                        }
                    }
                    itemsIndexed(regularMarks) { _, bm ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedRectangle(16.dp))
                                .background(if (isDark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.04f))
                                .clickable { onJumpBookmark(bm) }
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${if (bm.isExcerpt) "✦ 书摘" else "🔖 书签"} · ${bm.chapterTitle}",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = appTheme.accent
                                )
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(Capsule())
                                        .clickable { onDeleteBookmark(bm.id) },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.DeleteOutline,
                                        contentDescription = "删除书签",
                                        tint = Color.Gray,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            Text(
                                text = bm.quoteText,
                                fontSize = 13.5.sp,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                                color = if (isDark) Color(0xFFE4ECF8) else Color(0xFF202838)
                            )
                        }
                    }
                }
            }
        }
    }
}

// ==================== 全书全文检索抽屉 ====================

@Composable
private fun ReaderFullTextSearchSheet(
    visible: Boolean,
    book: BookItem,
    readChapterBody: (Int) -> String,
    onDismiss: () -> Unit,
    onSelectHit: (FullTextSearchHit) -> Unit
) {
    val isDark = LocalIsDarkGlass.current
    var keyword by remember { mutableStateOf("") }
    val hits by produceState(initialValue = emptyList<FullTextSearchHit>(), keyword, book.id, visible) {
        val q = keyword.trim()
        if (!visible || q.length < 1) {
            value = emptyList()
            return@produceState
        }
        delay(220L)
        value = withContext(Dispatchers.IO) {
            val found = ArrayList<FullTextSearchHit>()
            for (ch in book.chapters) {
                kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.let {
                    if (!it.isActive) return@withContext found
                }
                val body = readChapterBody(ch.index)
                var pos = body.indexOf(q, ignoreCase = true)
                while (pos >= 0 && found.size < 120) {
                    val s = (pos - 22).coerceAtLeast(0)
                    val e = (pos + q.length + 34).coerceAtMost(body.length)
                    val snippet = body.substring(s, e).replace('\n', ' ')
                    found.add(FullTextSearchHit(ch.index, ch.title, "…$snippet…"))
                    pos = body.indexOf(q, pos + q.length, ignoreCase = true)
                }
                if (found.size >= 120) break
            }
            found
        }
    }

    LiquidGlassBottomSheet(
        visible = visible,
        title = "全文搜索",
        subtitle = if (keyword.isBlank()) "跨章节检索《${book.title}》全文" else "找到 ${hits.size} 处匹配",
        onDismiss = onDismiss,
        scrollableBody = false
    ) {
        TextField(
            value = keyword,
            onValueChange = { keyword = it },
            placeholder = { Text("输入要查找的词句…", fontSize = 13.5.sp) },
            trailingIcon = {
                if (keyword.isNotEmpty()) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "清空搜索词",
                        modifier = Modifier
                            .size(18.dp)
                            .clickable { keyword = "" }
                    )
                }
            },
            singleLine = true,
            colors = TextFieldDefaults.colors(
                focusedContainerColor = if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.04f),
                unfocusedContainerColor = if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.04f),
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp)
                .clip(Capsule())
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            itemsIndexed(hits) { _, hit ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedRectangle(14.dp))
                        .background(if (isDark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.04f))
                        .clickable { onSelectHit(hit) }
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = hit.chapterTitle,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isDark) Color(0xFF8AB8FF) else Color(0xFF2855B8)
                    )
                    Text(
                        text = hit.snippet,
                        fontSize = 13.5.sp,
                        color = if (isDark) Color(0xFFE4ECF8) else Color(0xFF1E2636)
                    )
                }
            }
        }
    }
}

// ==================== 阅读器主题、护眼、壁纸与排版精细设置抽屉 ====================

@Composable
internal fun ReaderSettingsSheet(
    visible: Boolean,
    prefs: ReaderPrefs,
    offlineTranslateState: OfflineTranslateUiState,
    onToggleOfflineTranslate: (Boolean) -> Unit,
    onRetryOfflineTranslate: () -> Unit,
    offlineTtsState: com.shuhui.reader.core.tts.OfflineTtsUiState,
    onToggleOfflineTts: (Boolean) -> Unit,
    onRetryOfflineTts: () -> Unit,
    onSelectOfflineTtsSpeaker: (Int) -> Unit,
    onUpdatePrefs: (ReaderPrefs) -> Unit,
    onPickCustomWallpaper: () -> Unit,
    onOpenAiSettings: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val isDark = LocalIsDarkGlass.current
    val accent = LocalAppTheme.current.accent
    val haptics = LocalHapticEngine.current
    val labelColor = if (isDark) Color(0xFF9EB0CC) else Color(0xFF5D6B82)
    var activeTab by remember { mutableIntStateOf(0) } // 0 = 排版, 1 = 显示, 2 = 听读与翻页

    LiquidGlassBottomSheet(
        visible = visible,
        title = "阅读设置",
        onDismiss = onDismiss
    ) {
        ReaderSettingsTabsContent(
            prefs = prefs,
            offlineTranslateState = offlineTranslateState,
            onToggleOfflineTranslate = onToggleOfflineTranslate,
            onRetryOfflineTranslate = onRetryOfflineTranslate,
            offlineTtsState = offlineTtsState,
            onToggleOfflineTts = onToggleOfflineTts,
            onRetryOfflineTts = onRetryOfflineTts,
            onSelectOfflineTtsSpeaker = onSelectOfflineTtsSpeaker,
            onUpdatePrefs = onUpdatePrefs,
            onPickCustomWallpaper = onPickCustomWallpaper,
            onOpenAiSettings = onOpenAiSettings,
            includeAudioAndOffline = true,
            includeAiEntry = true
        )
    }
}

@Composable
internal fun ReaderSettingsTabsContent(
    prefs: ReaderPrefs,
    offlineTranslateState: OfflineTranslateUiState = OfflineTranslateUiState(),
    onToggleOfflineTranslate: (Boolean) -> Unit = {},
    onRetryOfflineTranslate: () -> Unit = {},
    offlineTtsState: com.shuhui.reader.core.tts.OfflineTtsUiState = com.shuhui.reader.core.tts.OfflineTtsUiState(),
    onToggleOfflineTts: (Boolean) -> Unit = {},
    onRetryOfflineTts: () -> Unit = {},
    onSelectOfflineTtsSpeaker: (Int) -> Unit = {},
    onUpdatePrefs: (ReaderPrefs) -> Unit,
    onPickCustomWallpaper: () -> Unit,
    onOpenAiSettings: () -> Unit = {},
    includeAudioAndOffline: Boolean = true,
    includeAiEntry: Boolean = true
) {
    val isDark = LocalIsDarkGlass.current
    val accent = LocalAppTheme.current.accent
    val haptics = LocalHapticEngine.current
    val labelColor = if (isDark) Color(0xFF9EB0CC) else Color(0xFF5D6B82)
    var activeTab by remember { mutableIntStateOf(0) }
    val tabLabels = if (includeAudioAndOffline) {
        listOf("排版", "显示", "听读与翻页")
    } else {
        listOf("排版", "显示", "翻页与辅助")
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            // 顶部三段式分组切换栏
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(Capsule())
                    .background(if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f))
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                tabLabels.forEachIndexed { idx, label ->
                    val sel = activeTab == idx
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(Capsule())
                            .background(if (sel) accent else Color.Transparent)
                            .clickable {
                                haptics?.perform(HapticKind.TICK)
                                activeTab = idx
                            }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            fontSize = 13.sp,
                            fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (sel) Color.White else if (isDark) Color(0xFFD5E0F2) else Color(0xFF283246),
                            maxLines = 1
                        )
                    }
                }
            }

            when (activeTab) {
                0 -> {
                    // ==================== 分组 1：排版 ====================
                    SettingsSectionCard(title = "预设与字体", labelColor = labelColor, isDark = isDark) {
                        val matchClassic = prefs.fontFamilyId == "serif" && kotlin.math.abs(prefs.fontSizeSp - 18.5f) < 0.2f && kotlin.math.abs(prefs.lineSpacingMult - 1.76f) < 0.03f
                        val matchAiry = prefs.fontFamilyId == "serif" && kotlin.math.abs(prefs.fontSizeSp - 20f) < 0.2f && kotlin.math.abs(prefs.lineSpacingMult - 1.90f) < 0.03f
                        val matchCompact = prefs.fontFamilyId == "sans" && kotlin.math.abs(prefs.fontSizeSp - 17f) < 0.2f && kotlin.math.abs(prefs.lineSpacingMult - 1.56f) < 0.03f
                        val matchLarge = prefs.fontFamilyId == "sans" && kotlin.math.abs(prefs.fontSizeSp - 23f) < 0.2f && kotlin.math.abs(prefs.lineSpacingMult - 1.85f) < 0.03f
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SmallGlassChip("纸书雅致", isDark, selected = matchClassic) {
                                haptics?.perform(HapticKind.SNAP)
                                onUpdatePrefs(
                                    prefs.copy(
                                        fontFamilyId = "serif",
                                        fontSizeSp = 18.5f,
                                        fontWeightVal = 400,
                                        lineSpacingMult = 1.76f,
                                        letterSpacingSp = 0.55f,
                                        paragraphSpacingDp = 14f,
                                        pageMarginDp = 26f,
                                        firstLineIndent = true
                                    )
                                )
                            }
                            SmallGlassChip("护眼舒朗", isDark, selected = matchAiry) {
                                haptics?.perform(HapticKind.SNAP)
                                onUpdatePrefs(
                                    prefs.copy(
                                        fontFamilyId = "serif",
                                        fontSizeSp = 20f,
                                        fontWeightVal = 400,
                                        lineSpacingMult = 1.90f,
                                        letterSpacingSp = 0.75f,
                                        paragraphSpacingDp = 16f,
                                        pageMarginDp = 28f,
                                        firstLineIndent = true
                                    )
                                )
                            }
                            SmallGlassChip("紧凑高效", isDark, selected = matchCompact) {
                                haptics?.perform(HapticKind.SNAP)
                                onUpdatePrefs(
                                    prefs.copy(
                                        fontFamilyId = "sans",
                                        fontSizeSp = 17f,
                                        fontWeightVal = 400,
                                        lineSpacingMult = 1.56f,
                                        letterSpacingSp = 0.30f,
                                        paragraphSpacingDp = 10f,
                                        pageMarginDp = 20f,
                                        firstLineIndent = false
                                    )
                                )
                            }
                            SmallGlassChip("大字清晰", isDark, selected = matchLarge) {
                                haptics?.perform(HapticKind.SNAP)
                                onUpdatePrefs(
                                    prefs.copy(
                                        fontFamilyId = "sans",
                                        fontSizeSp = 23f,
                                        fontWeightVal = 500,
                                        lineSpacingMult = 1.85f,
                                        letterSpacingSp = 0.80f,
                                        paragraphSpacingDp = 16f,
                                        pageMarginDp = 22f,
                                        firstLineIndent = true
                                    )
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(
                                "serif" to "雅宋",
                                "sans" to "黑体",
                                "cursive" to "楷韵",
                                "mono" to "等宽"
                            ).forEach { (fid, fname) ->
                                val sel = prefs.fontFamilyId == fid
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(Capsule())
                                        .background(
                                            if (sel) accent
                                            else if (isDark) Color.White.copy(alpha = 0.08f)
                                            else Color.Black.copy(alpha = 0.05f)
                                        )
                                        .clickable {
                                            haptics?.perform(HapticKind.TAP)
                                            onUpdatePrefs(prefs.copy(fontFamilyId = fid))
                                        }
                                        .padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = fname,
                                        fontSize = 12.5.sp,
                                        fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (sel) Color.White else if (isDark) Color(0xFFD5E0F2) else Color(0xFF283246),
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }

                    SettingsSectionCard(title = "文字与间距", labelColor = labelColor, isDark = isDark) {
                        val weightLabel = when {
                            prefs.fontWeightVal <= 300 -> "纤细"
                            prefs.fontWeightVal <= 400 -> "常规"
                            prefs.fontWeightVal <= 500 -> "偏粗"
                            prefs.fontWeightVal <= 600 -> "加粗"
                            else -> "特粗"
                        }
                        SettingSliderRow(
                            title = "字号",
                            valueText = "${"%.1f".format(prefs.fontSizeSp)} 号",
                            value = prefs.fontSizeSp,
                            range = 14f..32f,
                            onChange = { onUpdatePrefs(prefs.copy(fontSizeSp = it)) }
                        )
                        SettingSliderRow(
                            title = "字重",
                            valueText = weightLabel,
                            value = prefs.fontWeightVal.toFloat(),
                            range = 300f..700f,
                            onChange = { onUpdatePrefs(prefs.copy(fontWeightVal = (it / 100f).roundToInt() * 100)) }
                        )
                        SettingSliderRow(
                            title = "行距",
                            valueText = "${"%.2f".format(prefs.lineSpacingMult)} 倍",
                            value = prefs.lineSpacingMult,
                            range = 1.3f..2.3f,
                            onChange = { onUpdatePrefs(prefs.copy(lineSpacingMult = it)) }
                        )
                        SettingSliderRow(
                            title = "字距",
                            valueText = "${"%.2f".format(prefs.letterSpacingSp)}",
                            value = prefs.letterSpacingSp,
                            range = 0f..2.0f,
                            onChange = { onUpdatePrefs(prefs.copy(letterSpacingSp = it)) }
                        )
                        SettingSliderRow(
                            title = "段距",
                            valueText = "${prefs.paragraphSpacingDp.roundToInt()}",
                            value = prefs.paragraphSpacingDp,
                            range = 4f..28f,
                            onChange = { onUpdatePrefs(prefs.copy(paragraphSpacingDp = it)) }
                        )
                        SettingSliderRow(
                            title = "页边距",
                            valueText = "${prefs.pageMarginDp.roundToInt()}",
                            value = prefs.pageMarginDp,
                            range = 14f..44f,
                            onChange = { onUpdatePrefs(prefs.copy(pageMarginDp = it)) }
                        )
                    }

                    SettingsSectionCard(title = "排版细节", labelColor = labelColor, isDark = isDark) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SmallGlassChip(if (prefs.firstLineIndent) "✓ 段首缩进" else "段首缩进", isDark) {
                                haptics?.perform(HapticKind.TOGGLE)
                                onUpdatePrefs(prefs.copy(firstLineIndent = !prefs.firstLineIndent))
                            }
                            SmallGlassChip(if (prefs.textAlignJustify) "✓ 两端对齐" else "左对齐", isDark) {
                                haptics?.perform(HapticKind.TOGGLE)
                                onUpdatePrefs(prefs.copy(textAlignJustify = !prefs.textAlignJustify))
                            }
                            SmallGlassChip(if (prefs.cjkPunctuationOptimize) "✓ 中文避头尾" else "中文避头尾", isDark) {
                                haptics?.perform(HapticKind.TOGGLE)
                                onUpdatePrefs(prefs.copy(cjkPunctuationOptimize = !prefs.cjkPunctuationOptimize))
                            }
                            SmallGlassChip(if (prefs.twoColumnOnWide) "✓ 宽屏双栏" else "单栏排版", isDark) {
                                haptics?.perform(HapticKind.TOGGLE)
                                onUpdatePrefs(prefs.copy(twoColumnOnWide = !prefs.twoColumnOnWide))
                            }
                        }
                    }
                }

                1 -> {
                    // ==================== 分组 2：显示 ====================
                    SettingsSectionCard(title = "纸张与护眼", labelColor = labelColor, isDark = isDark) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            READER_THEME_PRESETS.forEach { preset ->
                                val selected = prefs.themeId == preset.id
                                Column(
                                    modifier = Modifier
                                        .widthIn(min = 72.dp)
                                        .clip(RoundedRectangle(12.dp))
                                        .background(preset.paperBg)
                                        .border(
                                            width = if (selected) 2.dp else 0.8.dp,
                                            color = if (selected) preset.accent else Color.Gray.copy(alpha = 0.35f),
                                            shape = RoundedRectangle(12.dp)
                                        )
                                        .clickable {
                                            haptics?.perform(HapticKind.TAP)
                                            onUpdatePrefs(prefs.copy(themeId = preset.id, isNightMode = preset.isDark))
                                        }
                                        .padding(vertical = 10.dp, horizontal = 10.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text(
                                        text = preset.name,
                                        fontSize = 11.5.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        color = preset.textPrimary,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }

                        SettingSliderRow(
                            title = "护眼暗调",
                            valueText = "${prefs.eyeCareDimPercent}%",
                            value = prefs.eyeCareDimPercent.toFloat(),
                            range = 0f..55f,
                            onChange = { onUpdatePrefs(prefs.copy(eyeCareDimPercent = it.roundToInt().coerceIn(0, 55))) }
                        )
                    }

                    SettingsSectionCard(title = "氛围壁纸", labelColor = labelColor, isDark = isDark) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(
                                "none" to "无壁纸",
                                "ink_mist" to "水墨烟云",
                                "bamboo_shadow" to "竹影清风",
                                "aurora_silk" to "流光素绢",
                                "custom" to "自选图片"
                            ).forEach { (id, name) ->
                                SmallGlassChip(
                                    text = if (prefs.wallpaperId == id) "✓ $name" else name,
                                    isDark = isDark
                                ) {
                                    haptics?.perform(HapticKind.TAP)
                                    if (id == "custom") {
                                        onPickCustomWallpaper()
                                    } else {
                                        onUpdatePrefs(prefs.copy(wallpaperId = id))
                                    }
                                }
                            }
                        }
                        if (prefs.wallpaperId != "none") {
                            SettingSliderRow(
                                title = "壁纸透明度",
                                valueText = "${(prefs.wallpaperAlpha * 100).roundToInt()}%",
                                value = prefs.wallpaperAlpha,
                                range = 0.05f..0.85f,
                                onChange = { onUpdatePrefs(prefs.copy(wallpaperAlpha = it)) }
                            )
                        }
                    }
                }

                else -> {
                    // ==================== 分组 3：听读与翻页 ====================
                    SettingsSectionCard(title = "翻页与辅助", labelColor = labelColor, isDark = isDark) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            PageTurnMode.entries.forEach { mode ->
                                SmallGlassChip(
                                    text = if (prefs.pageMode == mode) "✓ ${mode.label}" else mode.label,
                                    isDark = isDark
                                ) {
                                    haptics?.perform(HapticKind.TOGGLE)
                                    onUpdatePrefs(prefs.copy(pageMode = mode))
                                }
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(0f to "不滚动", 1f to "1.0x", 1.5f to "1.5x", 2f to "2.0x", 3f to "3.0x").forEach { (spd, title) ->
                                SmallGlassChip(
                                    text = if (kotlin.math.abs(prefs.autoScrollSpeed - spd) < 0.05f) "✓ $title" else title,
                                    isDark = isDark
                                ) {
                                    haptics?.perform(HapticKind.TOGGLE)
                                    onUpdatePrefs(prefs.copy(autoScrollSpeed = spd))
                                }
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SmallGlassChip(if (prefs.eyeRulerEnabled) "✓ 护眼标尺" else "护眼标尺", isDark) {
                                haptics?.perform(HapticKind.TOGGLE)
                                onUpdatePrefs(prefs.copy(eyeRulerEnabled = !prefs.eyeRulerEnabled))
                            }
                            SmallGlassChip(if (prefs.volumeKeyPaging) "✓ 音量键翻页" else "音量键翻页", isDark) {
                                haptics?.perform(HapticKind.TOGGLE)
                                onUpdatePrefs(prefs.copy(volumeKeyPaging = !prefs.volumeKeyPaging))
                            }
                            SmallGlassChip(if (prefs.keepScreenOn) "✓ 屏幕常亮" else "屏幕常亮", isDark) {
                                haptics?.perform(HapticKind.TOGGLE)
                                onUpdatePrefs(prefs.copy(keepScreenOn = !prefs.keepScreenOn))
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(Capsule())
                                .background(if (isDark) Color.White.copy(alpha = 0.07f) else Color.Black.copy(alpha = 0.045f))
                                .padding(3.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            listOf(0 to "默认原文", 1 to "双语对照", 2 to "仅译文").forEach { (modeIdx, modeLabel) ->
                                val sel = prefs.bilingualMode == modeIdx
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(Capsule())
                                        .background(if (sel) accent else Color.Transparent)
                                        .clickable {
                                            haptics?.perform(HapticKind.TAP)
                                            onUpdatePrefs(prefs.copy(bilingualMode = modeIdx))
                                        }
                                        .padding(vertical = 7.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = modeLabel,
                                        fontSize = 12.sp,
                                        fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (sel) Color.White else if (isDark) Color(0xFFD5E0F2) else Color(0xFF283246),
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }

                    if (includeAudioAndOffline) {
                        EdgeTtsEngineSelectorCard(
                            selectedMode = prefs.ttsEngineMode,
                            selectedEdgeVoiceId = prefs.edgeTtsVoiceId,
                            onSelectMode = { mode ->
                                onUpdatePrefs(
                                    prefs.copy(
                                        ttsEngineMode = mode,
                                        offlineTtsEnabled = mode == TtsEngineMode.OFFLINE_KOKORO
                                    )
                                )
                                if (mode == TtsEngineMode.OFFLINE_KOKORO && !prefs.offlineTtsEnabled) {
                                    onToggleOfflineTts(true)
                                }
                            },
                            onSelectEdgeVoice = { voiceId ->
                                onUpdatePrefs(prefs.copy(edgeTtsVoiceId = voiceId, ttsEngineMode = TtsEngineMode.EDGE_ONLINE))
                            }
                        )

                        if (prefs.ttsEngineMode == TtsEngineMode.OFFLINE_KOKORO || prefs.offlineTtsEnabled) {
                            com.shuhui.reader.ui.sheets.OfflineTtsSwitchCard(
                                enabled = prefs.offlineTtsEnabled,
                                state = offlineTtsState,
                                selectedSpeakerId = prefs.offlineTtsSpeakerId,
                                onSelectSpeakerId = onSelectOfflineTtsSpeaker,
                                onToggle = onToggleOfflineTts,
                                onRetry = onRetryOfflineTts
                            )
                        }

                        OfflineTranslateSwitchCard(
                            enabled = prefs.offlineTranslateEnabled,
                            state = offlineTranslateState,
                            onToggle = onToggleOfflineTranslate,
                            onRetry = onRetryOfflineTranslate
                        )
                    }

                    if (includeAiEntry) {
                        SettingsSectionCard(title = "AI 与智能", labelColor = labelColor, isDark = isDark) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedRectangle(12.dp))
                                    .clickable { onOpenAiSettings() }
                                    .padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "AI 设置（自动/手动显示、模型、缓存）",
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = if (isDark) Color(0xFFEEF3FC) else Color(0xFF1A2233)
                                    )
                                    Text(
                                        text = "调整章末提示、隔天前情提要、后台预生成",
                                        fontSize = 11.5.sp,
                                        color = Color.Gray
                                    )
                                }
                                Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = Color.Gray)
                            }
                        }
                    }
                }
            }
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    labelColor: Color,
    isDark: Boolean,
    hint: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedRectangle(18.dp))
            .background(if (isDark) Color.White.copy(alpha = 0.055f) else Color.Black.copy(alpha = 0.032f))
            .border(
                0.75.dp,
                if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f),
                RoundedRectangle(18.dp)
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(11.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = labelColor
            )
            if (!hint.isNullOrBlank()) {
                Text(
                    text = hint,
                    fontSize = 11.sp,
                    color = labelColor.copy(alpha = 0.78f)
                )
            }
        }
        content()
    }
}

@Composable
private fun SettingSliderRow(
    title: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit
) {
    val isDark = LocalIsDarkGlass.current
    val accent = LocalAppTheme.current.accent
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(title, fontSize = 13.sp, color = if (isDark) Color(0xFFD5E0F2) else Color(0xFF2A3448))
            Text(valueText, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = accent)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = accent,
                activeTrackColor = accent,
                inactiveTrackColor = accent.copy(alpha = if (isDark) 0.24f else 0.16f)
            )
        )
    }
}

// ==================== 分栏分页排版计算器 ====================

private fun paginateParagraphsIntoColumns(
    paragraphs: List<String>,
    textMeasurer: TextMeasurer,
    textStyle: TextStyle,
    colWidthPx: Int,
    colHeightPx: Int,
    columnCount: Int,
    paraSpacingPx: Int
): List<ReaderPageLayout> {
    val columnsList = ArrayList<List<PaginatedSlice>>()
    var currentCol = ArrayList<PaginatedSlice>()
    var yUsed = 0

    val continuationStyle = textStyle.copy(textIndent = TextIndent.None)

    paragraphs.forEachIndexed { pIdx, rawPara ->
        // 去除正文自带前导全角/半角空格，统一由 TextStyle.textIndent 精准控制 2em 首行缩进（杜绝双倍缩进 4 字 Bug！）
        var remaining = rawPara.trimStart('　', ' ', '\t')
        var isContinuation = false
        while (remaining.isNotEmpty()) {
            val activeStyle = if (isContinuation) continuationStyle else textStyle
            val res = textMeasurer.measure(
                text = remaining,
                style = activeStyle,
                constraints = Constraints(maxWidth = colWidthPx)
            )
            val totalH = res.size.height
            val avail = colHeightPx - yUsed

            if (totalH <= avail) {
                currentCol.add(PaginatedSlice(pIdx, remaining, isContinuation))
                yUsed += totalH + paraSpacingPx
                remaining = ""
            } else {
                // 查找能放进当前栏剩余高度的最后一行（ceil 向上取整杜绝 0.5px 末行裁切）
                var fittingLine = -1
                for (line in 0 until res.lineCount) {
                    if (kotlin.math.ceil(res.getLineBottom(line).toDouble()) <= avail) {
                        fittingLine = line
                    } else break
                }
                if (fittingLine >= 0) {
                    val splitOffset = res.getLineEnd(fittingLine, visibleEnd = false).coerceIn(1, remaining.length)
                    val head = remaining.substring(0, splitOffset).trimEnd()
                    if (head.isNotEmpty()) {
                        currentCol.add(PaginatedSlice(pIdx, head, isContinuation))
                    }
                    columnsList.add(currentCol)
                    currentCol = ArrayList()
                    yUsed = 0
                    remaining = remaining.substring(splitOffset).trimStart()
                    isContinuation = true
                } else if (currentCol.isNotEmpty()) {
                    // 当前栏放不下一行，换下一栏重排
                    columnsList.add(currentCol)
                    currentCol = ArrayList()
                    yUsed = 0
                } else {
                    // 极端大字号：强制至少放一行防死循环
                    val splitOffset = res.getLineEnd(0, visibleEnd = false).coerceIn(1, remaining.length)
                    currentCol.add(PaginatedSlice(pIdx, remaining.substring(0, splitOffset), isContinuation))
                    columnsList.add(currentCol)
                    currentCol = ArrayList()
                    yUsed = 0
                    remaining = remaining.substring(splitOffset).trimStart()
                    isContinuation = true
                }
            }
        }
    }
    if (currentCol.isNotEmpty()) {
        columnsList.add(currentCol)
    }
    if (columnsList.isEmpty()) {
        columnsList.add(listOf(PaginatedSlice(0, "")))
    }

    return columnsList.chunked(columnCount.coerceAtLeast(1)).mapIndexed { pgIdx, cols ->
        ReaderPageLayout(pgIdx, cols)
    }
}

private fun findCharFlatOffset(
    slices: List<RenderedSliceLayout>,
    pos: Offset,
    clampToNearest: Boolean
): Int? {
    if (slices.isEmpty()) return null
    val exactSlice = slices.firstOrNull { s ->
        val w = s.layoutResult.size.width.toFloat()
        val h = s.layoutResult.size.height.toFloat()
        pos.x in (s.originX - 18f)..(s.originX + w + 18f) &&
            pos.y in (s.originY - 10f)..(s.originY + h + 10f)
    }
    val chosen = exactSlice ?: if (clampToNearest) {
        slices.minByOrNull { s ->
            val h = s.layoutResult.size.height.toFloat()
            when {
                pos.y < s.originY -> s.originY - pos.y
                pos.y > s.originY + h -> pos.y - (s.originY + h)
                else -> 0f
            }
        }
    } else null
    chosen ?: return null
    val local = Offset(
        x = (pos.x - chosen.originX).coerceIn(0f, chosen.layoutResult.size.width.toFloat().coerceAtLeast(1f)),
        y = (pos.y - chosen.originY).coerceIn(0f, chosen.layoutResult.size.height.toFloat().coerceAtLeast(1f))
    )
    val localOffset = chosen.layoutResult.getOffsetForPosition(local)
        .coerceIn(0, (chosen.sliceText.length - 1).coerceAtLeast(0))
    return chosen.flatStartOffset + localOffset
}

private fun expandInitialCharRange(
    slices: List<RenderedSliceLayout>,
    hitFlat: Int
): Pair<Int, Int> {
    val slice = slices.firstOrNull { hitFlat in it.flatStartOffset until (it.flatStartOffset + it.sliceText.length) }
        ?: return hitFlat to (hitFlat + 1)
    val local = (hitFlat - slice.flatStartOffset).coerceIn(0, (slice.sliceText.length - 1).coerceAtLeast(0))
    val len = slice.sliceText.length
    val lo = (local - 1).coerceAtLeast(0)
    val hi = (local + 3).coerceAtMost(len).coerceAtLeast(lo + 1)
    return (slice.flatStartOffset + lo) to (slice.flatStartOffset + hi)
}

private fun buildCharSelectionState(
    slices: List<RenderedSliceLayout>,
    rawStart: Int,
    rawEnd: Int,
    viewportH: Float
): CharSelectionState? {
    if (slices.isEmpty()) return null
    val totalLen = slices.last().let { it.flatStartOffset + it.sliceText.length }
    if (totalLen <= 0) return null
    val start = rawStart.coerceIn(0, totalLen - 1)
    val end = rawEnd.coerceIn(start + 1, totalLen)

    val sb = StringBuilder()
    var anchorPara = slices.first().paragraphIndex
    var startPos = Offset.Zero
    var endPos = Offset.Zero
    var gotStart = false
    var gotEnd = false
    var firstY = 0f

    slices.forEach { s ->
        val sEnd = s.flatStartOffset + s.sliceText.length
        val ovStart = maxOf(start, s.flatStartOffset)
        val ovEnd = minOf(end, sEnd)
        if (ovEnd > ovStart) {
            val lStart = (ovStart - s.flatStartOffset).coerceIn(0, s.sliceText.length)
            val lEnd = (ovEnd - s.flatStartOffset).coerceIn(lStart, s.sliceText.length)
            if (sb.isNotEmpty() && s.paragraphIndex != anchorPara) {
                sb.append('\n')
            }
            sb.append(s.sliceText.substring(lStart, lEnd))
            if (!gotStart) {
                val b = s.layoutResult.getBoundingBox(lStart.coerceIn(0, (s.sliceText.length - 1).coerceAtLeast(0)))
                startPos = Offset(s.originX + b.left, s.originY + b.bottom)
                firstY = s.originY + b.top
                anchorPara = s.paragraphIndex
                gotStart = true
            }
            val lastIdx = (lEnd - 1).coerceIn(0, (s.sliceText.length - 1).coerceAtLeast(0))
            val eb = s.layoutResult.getBoundingBox(lastIdx)
            endPos = Offset(s.originX + eb.right, s.originY + eb.bottom)
            gotEnd = true
        }
    }
    if (!gotStart || !gotEnd) return null
    val text = sb.toString()
    if (text.isBlank()) return null
    val anchorFrac = (firstY / viewportH.coerceAtLeast(1f)).coerceIn(0.14f, 0.78f)
    return CharSelectionState(
        startFlat = start,
        endFlat = end,
        selectedText = text,
        anchorParagraphIndex = anchorPara,
        anchorYFraction = anchorFrac,
        startHandlePos = startPos,
        endHandlePos = endPos
    )
}

private fun currentClockString(): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

private fun readBatteryLevel(context: Context): Int {
    return runCatching {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        if (level >= 0 && scale > 0) (level * 100 / scale).coerceIn(1, 100) else 100
    }.getOrDefault(100)
}

private val fontFamilyCache = HashMap<String, FontFamily>()

/**
 * 优先匹配真机系统内置的高质量中文衬线/无衬线字体（如思源宋体/Noto Serif CJK），
 * 避免部分 OEM 系统将 FontFamily.Serif 回退成普通黑体影响纸书阅读质感。
 */
private fun resolveComfortableFontFamily(fontFamilyId: String): FontFamily {
    fontFamilyCache[fontFamilyId]?.let { return it }
    val resolved = when (fontFamilyId) {
        "sans" -> {
            val candidates = listOf(
                "/system/fonts/OPPOSans4.0.ttf",
                "/system/fonts/OPPO-Sans.ttf",
                "/system/fonts/OPPOSans3.0.ttf",
                "/system/fonts/SysFont-Hans-Regular.ttf",
                "/system/fonts/HarmonyOS_Sans_SC.ttf",
                "/system/fonts/NotoSansCJK-Regular.ttc"
            )
            loadFirstSystemFont(candidates) ?: FontFamily.SansSerif
        }
        "mono" -> FontFamily.Monospace
        "cursive" -> FontFamily.Cursive
        else -> {
            val candidates = listOf(
                "/system/fonts/NotoSerifCJK-Regular.ttc",
                "/system/fonts/SourceHanSerifCN-Regular.otf",
                "/system/fonts/NotoSerifSC-Regular.ttf",
                "/system/fonts/SourceHanSerifSC-Regular.otf",
                "/system/fonts/DroidSerif-Regular.ttf"
            )
            loadFirstSystemFont(candidates) ?: FontFamily.Serif
        }
    }
    fontFamilyCache[fontFamilyId] = resolved
    return resolved
}

private fun loadFirstSystemFont(paths: List<String>): FontFamily? {
    for (p in paths) {
        val f = File(p)
        if (f.exists() && f.canRead() && f.length() > 10_000L) {
            val ff = runCatching {
                val tf = android.graphics.Typeface.createFromFile(f)
                FontFamily(tf)
            }.getOrNull()
            if (ff != null) return ff
        }
    }
    return null
}

private data class FootnotePreview(
    val marker: String,
    val content: String,
    val allMarkers: List<String>,
    val sourceParagraphIndex: Int
)

private val FOOTNOTE_MARKER_REGEX = Regex("""\[\d{1,3}\]|〔\d{1,3}〕|[①②③④⑤⑥⑦⑧⑨⑩⑪⑫⑬⑭⑮⑯⑰⑱⑲⑳]|注\d{1,3}""")

private fun extractFootnoteMarkers(text: String): List<String> {
    if (text.isBlank()) return emptyList()
    return FOOTNOTE_MARKER_REGEX.findAll(text)
        .map { it.value.trim() }
        .distinct()
        .take(8)
        .toList()
}

private fun resolveFootnoteContent(
    marker: String,
    currentParagraphs: List<String>,
    sourceParagraphIndex: Int,
    chapters: List<ChapterRef>,
    readChapterBody: (Int) -> String
): String? {
    val cleanMarker = marker.trim()
    if (cleanMarker.isEmpty()) return null
    val digit = Regex("""\d+""").find(cleanMarker)?.value
    val circledIndex = "①②③④⑤⑥⑦⑧⑨⑩⑪⑫⑬⑭⑮⑯⑰⑱⑲⑳".indexOf(cleanMarker)
    val numericToken = digit ?: if (circledIndex >= 0) (circledIndex + 1).toString() else null

    fun matchLine(line: String): Boolean {
        val t = line.trimStart()
        if (t.isEmpty()) return false
        if (t.startsWith(cleanMarker)) return true
        if (numericToken != null) {
            val patterns = listOf(
                "[$numericToken]",
                "〔$numericToken〕",
                "（$numericToken）",
                "($numericToken)",
                "注$numericToken",
                "注释$numericToken",
                "$numericToken.",
                "$numericToken、",
                "$numericToken："
            )
            if (patterns.any { t.startsWith(it) }) return true
        }
        return false
    }

    // 1. 优先在本章后续/其余段落中查找对应注释定义
    currentParagraphs.forEachIndexed { idx, para ->
        if (idx != sourceParagraphIndex && matchLine(para)) {
            return para.trim()
        }
    }

    // 2. 若本章未找到，检索标题含「注/附注/脚注/尾注/注释」的章节
    chapters.forEachIndexed { idx, ch ->
        if (ch.title.contains("注") || ch.title.contains("附注") || ch.title.contains("note", ignoreCase = true)) {
            val body = runCatching { readChapterBody(idx) }.getOrDefault("")
            if (body.isNotBlank()) {
                val hit = body.split(Regex("\n+")).firstOrNull { matchLine(it) }
                if (!hit.isNullOrBlank()) return hit.trim()
            }
        }
    }
    return null
}
