package com.shuhui.reader

import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.ViewCarousel
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedRectangle
import com.shuhui.reader.core.ai.OfflineTranslateUiState
import com.shuhui.reader.core.glass.*
import com.shuhui.reader.core.haptics.*
import com.shuhui.reader.core.model.*
import com.shuhui.reader.ui.discover.*
import com.shuhui.reader.ui.reader.ReaderFullScreenOverlay
import com.shuhui.reader.ui.sheets.*
import com.shuhui.reader.ui.shelf.BookDetailFullSheet
import com.shuhui.reader.ui.shelf.BookshelfPage
import com.shuhui.reader.ui.stats.StatsPage

/**
 * 书荟 (ShuHui) 主入口 Activity：
 * - 沉浸式 Edge-to-Edge 状态栏与手势条安全区适配，状态栏图标明暗随日/夜主题自动联动
 * - 五大界面分区（主内容区三页同一容器保活切换 + 底部液滴透镜纯图标胶囊导航 + 全屏阅读层 + 底部抽屉弹层 + 粒子/分级提示反馈层）
 * - 拦截音量上下键无声翻页
 * - 响应外部系统「打开方式 (ACTION_VIEW)」与「分享 (ACTION_SEND)」文件直达导入并阅读
 */
class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onResume() {
        super.onResume()
        syncLauncherIconWithSystemDarkMode(resources.configuration)
    }

    override fun onPause() {
        viewModel.flushPersistNow()
        super.onPause()
    }

    override fun onStop() {
        viewModel.flushPersistNow()
        super.onStop()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        syncLauncherIconWithSystemDarkMode(newConfig)
    }

    /**
     * 检测到系统日/暗色模式变化时，立刻零延迟同步切换桌面图标（activity-alias + -night 双保险）
     */
    private fun syncLauncherIconWithSystemDarkMode(config: Configuration) {
        runCatching {
            val isNight = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            val pm = packageManager
            val lightAlias = ComponentName(this, "$packageName.MainActivityLight")
            val darkAlias = ComponentName(this, "$packageName.MainActivityDark")

            val lightState = pm.getComponentEnabledSetting(lightAlias)
            val darkState = pm.getComponentEnabledSetting(darkAlias)
            // Manifest 默认 MainActivityLight enabled=true、MainActivityDark enabled=false，
            // 日间模式下若两者均为 DEFAULT 则已处于正确状态，避免无谓触发桌面刷新
            if (!isNight &&
                (lightState == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT || lightState == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) &&
                (darkState == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT || darkState == PackageManager.COMPONENT_ENABLED_STATE_DISABLED)
            ) {
                return
            }

            val toEnable = if (isNight) darkAlias else lightAlias
            val toDisable = if (isNight) lightAlias else darkAlias
            val curEnabledState = pm.getComponentEnabledSetting(toEnable)
            val curDisabledState = pm.getComponentEnabledSetting(toDisable)

            // 先启用目标图标，再禁用旧图标，确保桌面入口零闪断、不丢快捷方式
            if (curEnabledState != PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                pm.setComponentEnabledSetting(
                    toEnable,
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP
                )
            }
            if (curDisabledState != PackageManager.COMPONENT_ENABLED_STATE_DISABLED) {
                pm.setComponentEnabledSetting(
                    toDisable,
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP
                )
            }
        }
    }

    /**
     * 真我 GT7 Pro（1.5K 120Hz Eco² 苍穹屏 / ColorOS 15+）显示适配：
     * - 挖孔区全幅沉浸延伸（零黑边）
     * - 优先请求同分辨率最高刷新率模式（120Hz），保障 3D 折页与液态玻璃底栏丝滑顺畅
     */
    private fun applyHighRefreshAndCutoutTuning() {
        val lp = window.attributes
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        val currentDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) display else null
        val curMode = currentDisplay?.mode
        val bestMode = currentDisplay?.supportedModes
            ?.filter { curMode == null || (it.physicalWidth == curMode.physicalWidth && it.physicalHeight == curMode.physicalHeight) }
            ?.maxByOrNull { it.refreshRate }
        if (bestMode != null && bestMode.refreshRate >= 90f) {
            lp.preferredDisplayModeId = bestMode.modeId
        }
        window.attributes = lp
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.shuhui.reader.core.diagnostics.BugReportManager.install(this)
        runCatching {
            enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.auto(
                    android.graphics.Color.TRANSPARENT,
                    android.graphics.Color.TRANSPARENT
                ),
                navigationBarStyle = SystemBarStyle.auto(
                    android.graphics.Color.TRANSPARENT,
                    android.graphics.Color.TRANSPARENT
                )
            )
            applyHighRefreshAndCutoutTuning()
        }
        runCatching { handleIncomingExternalIntent(intent) }
        syncLauncherIconWithSystemDarkMode(resources.configuration)

        setContent {
            val state by viewModel.uiState.collectAsStateWithLifecycle()
            val ttsState by viewModel.ttsController.state.collectAsStateWithLifecycle()
            val offlineTranslateState by viewModel.offlineTranslateState.collectAsStateWithLifecycle()
            val characterCardsState by viewModel.characterCardsState.collectAsStateWithLifecycle()
            val podcastState by viewModel.podcastState.collectAsStateWithLifecycle()
            val bookReviewState by viewModel.bookReviewState.collectAsStateWithLifecycle()
            val flashcardState by viewModel.flashcardState.collectAsStateWithLifecycle()
            val crossBookState by viewModel.crossBookState.collectAsStateWithLifecycle()
            val offlineTtsState by viewModel.offlineTtsState.collectAsStateWithLifecycle()
            val zLibSheetOpen by viewModel.zLibSheetOpen.collectAsStateWithLifecycle()
            val zLibLaunchQuery by viewModel.zLibLaunchQuery.collectAsStateWithLifecycle()
            val zLibLaunchSeq by viewModel.zLibLaunchSeq.collectAsStateWithLifecycle()
            val zLibSession by viewModel.zLibSession.collectAsStateWithLifecycle()
            val metaEnrichState by viewModel.metaEnrichState.collectAsStateWithLifecycle()
            val recapState by viewModel.recapState.collectAsStateWithLifecycle()
            val bilingualTranslations by viewModel.bilingualTranslations.collectAsStateWithLifecycle()
            val isTranslatingBilingual by viewModel.isTranslatingBilingual.collectAsStateWithLifecycle()
            val bookGlossary by viewModel.bookGlossary.collectAsStateWithLifecycle()
            val isExtractingGlossary by viewModel.isExtractingGlossary.collectAsStateWithLifecycle()
            val readerJumpSignal by viewModel.readerJumpSignal.collectAsStateWithLifecycle()
            val sysDark = isSystemInDarkTheme()
            val a11yPrefs by rememberSystemAccessibilityPrefs()
            var atiSearchOpen by remember { mutableStateOf(false) }
            var bookSourcesSheetOpen by remember { mutableStateOf(false) }
            var bookSourcesInitialQuery by remember { mutableStateOf("") }
            var recoActionBookTitle by remember { mutableStateOf<String?>(null) }
            var readingProfileSheetOpen by remember { mutableStateOf(false) }

            val effectiveDark = if (state.prefs.followSystemDark) sysDark else state.prefs.isNightMode
            val hapticEngine = rememberHapticEngine(state.prefs.hapticStrength)

            // 动态切换状态栏与导航栏图标明暗
            LaunchedEffect(effectiveDark) {
                runCatching {
                    val controller = WindowCompat.getInsetsController(window, window.decorView)
                    controller.isAppearanceLightStatusBars = !effectiveDark
                    controller.isAppearanceLightNavigationBars = !effectiveDark
                }
            }

            // 系统文件/文件夹/封面图片/壁纸图片选择器
            val multiDocLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenMultipleDocuments()
            ) { uris ->
                if (uris.isNotEmpty()) viewModel.importUris(uris)
            }

            val folderLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenDocumentTree()
            ) { treeUri ->
                if (treeUri != null) viewModel.importFolderTree(treeUri)
            }

            var pendingCoverBookId by remember { mutableStateOf<String?>(null) }
            val coverImageLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.GetContent()
            ) { uri ->
                val targetId = pendingCoverBookId
                if (uri != null && targetId != null) {
                    viewModel.updateCustomBookCoverFromUri(targetId, uri)
                }
            }

            val wallpaperImageLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.GetContent()
            ) { uri ->
                if (uri != null) viewModel.updateCustomWallpaperFromUri(uri)
            }

            val activeAppTheme = remember(effectiveDark, state.prefs.dayThemeId, state.prefs.nightThemeId) {
                resolveAppTheme(effectiveDark, state.prefs.dayThemeId, state.prefs.nightThemeId)
            }
            val baseSurfaceColor = activeAppTheme.bgTop
            // 第一层采样源：仅录制纯 Canvas 背景氛围与微光粒子（供页面内部卡片/操作岛无环采样）
            val ambientBackdrop = rememberLayerBackdrop {
                drawRect(baseSurfaceColor)
                drawContent()
            }
            // 第二层采样源：录制完整背景+页面内容（仅供外部悬浮液滴底栏、底部抽屉面板与提示条无环采样）
            val pageChromeBackdrop = rememberLayerBackdrop {
                drawRect(baseSurfaceColor)
                drawContent()
            }

            MaterialTheme(
                colorScheme = if (effectiveDark) {
                    darkColorScheme(
                        primary = activeAppTheme.accent,
                        background = activeAppTheme.bgTop,
                        surface = activeAppTheme.glassBody
                    )
                } else {
                    lightColorScheme(
                        primary = activeAppTheme.accent,
                        background = activeAppTheme.bgTop,
                        surface = activeAppTheme.glassBody
                    )
                }
            ) {
                CompositionLocalProvider(
                    LocalInnerBackdrop provides ambientBackdrop,
                    LocalChromeBackdrop provides pageChromeBackdrop,
                    LocalIsDarkGlass provides effectiveDark,
                    LocalAppTheme provides activeAppTheme,
                    LocalHapticEngine provides hapticEngine,
                    LocalAccessibilityPrefs provides a11yPrefs
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        // ==================== 分区 1：主内容区（严格双层无环采样：ambientBackdrop -> 页面 -> pageChromeBackdrop） ====================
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
                                AmbientLiquidBackdrop(
                            isDark = effectiveDark,
                            isPaused = state.activeReadingBookId != null
                        )
                            }

                            // 三页按需首访挂载并保活，切换时仅调整透明度和 zIndex，彻底消除销毁重建导致的切页卡顿
                            val visitedTabs = remember { mutableStateMapOf(state.selectedTab to true) }
                            LaunchedEffect(state.selectedTab) {
                                visitedTabs[state.selectedTab] = true
                            }

                            Box(modifier = Modifier.fillMaxSize()) {
                                if (visitedTabs[MainTab.SHELF] == true) {
                                    val isActive = state.selectedTab == MainTab.SHELF
                                    val tabAlpha by animateFloatAsState(
                                        targetValue = if (isActive) 1f else 0f,
                                        animationSpec = tween(if (a11yPrefs.reduceMotion) 0 else 180),
                                        label = "shelfAlpha"
                                    )
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .zIndex(if (isActive) 1f else -1f)
                                            .graphicsLayer {
                                                alpha = tabAlpha
                                                translationY = (1f - tabAlpha) * 6.dp.toPx()
                                            }
                                            .layout { measurable, constraints ->
                                                val p = measurable.measure(constraints)
                                                layout(p.width, p.height) {
                                                    if (isActive || tabAlpha > 0.01f) p.placeRelative(0, 0)
                                                }
                                            }
                                    ) {
                                        BookshelfPage(
                                            books = state.books,
                                            sort = state.sort,
                                            isExpanded = state.isShelfExpanded,
                                            isListView = state.isListView,
                                            dissolvingBookId = state.dissolvingBookId,
                                            onToggleExpanded = viewModel::toggleShelfExpanded,
                                            onChangeSort = viewModel::updateSort,
                                            onToggleListView = viewModel::toggleListView,
                                            onOpenBook = viewModel::openBookReader,
                                            onInspectBookDetail = viewModel::openBookDetail,
                                            onConfirmDissolveDelete = viewModel::finalizeBookDeletion,
                                            onImportSingleFile = {
                                                multiDocLauncher.launch(arrayOf("*/*"))
                                            },
                                            onImportFolder = {
                                                folderLauncher.launch(null)
                                            },
                                            onOpenQuarkDrive = viewModel::openQuarkDrive,
                                            onOpenAiSettings = { viewModel.setAiSettingsOpen(true) },
                                            onOpenGeneralSettings = { viewModel.setGeneralSettingsOpen(true) },
                                            onOpenCrossBookAsk = { viewModel.setCrossBookSheetOpen(true) },
                                            onTrySampleBook = viewModel::importSamplePublicDomainBook
                                        )
                                    }
                                }

                                if (visitedTabs[MainTab.DISCOVER] == true) {
                                    val isActive = state.selectedTab == MainTab.DISCOVER
                                    val tabAlpha by animateFloatAsState(
                                        targetValue = if (isActive) 1f else 0f,
                                        animationSpec = tween(if (a11yPrefs.reduceMotion) 0 else 180),
                                        label = "discoverAlpha"
                                    )
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .zIndex(if (isActive) 1f else -1f)
                                            .graphicsLayer {
                                                alpha = tabAlpha
                                                translationY = (1f - tabAlpha) * 6.dp.toPx()
                                            }
                                            .layout { measurable, constraints ->
                                                val p = measurable.measure(constraints)
                                                layout(p.width, p.height) {
                                                    if (isActive || tabAlpha > 0.01f) p.placeRelative(0, 0)
                                                }
                                            }
                                    ) {
                                        DiscoverPage(
                                            discoverService = viewModel.discoverService,
                                            rankings = state.rankings,
                                            isLoadingRank = state.isLoadingRank,
                                            activeSource = state.rankSource,
                                            activeCategory = state.rankCategory,
                                            onSelectSourceAndCategory = viewModel::loadRankings,
                                            onClickRankBook = viewModel::openRankBookDetail,
                                            onOpenAnnasBrowser = { q -> viewModel.openAnnasBrowser(q, "annas") },
                                            onOpenSearchSource = { src, q, autoFb -> viewModel.openAnnasBrowser(q, src, autoFb) },
                                            onSearchBook = viewModel::searchBookSmart,
                                            zLibLoggedIn = zLibSession.isLoggedIn,
                                            onOpenQuarkDrive = viewModel::openQuarkDrive,
                                            onOpenAtiSearch = { atiSearchOpen = true },
                                            onOpenBookSources = { q ->
                                                bookSourcesInitialQuery = q
                                                bookSourcesSheetOpen = true
                                            },
                                            onOpenZLibrarySheet = { viewModel.openZLibrarySheet() },
                                            onShowToast = viewModel::showToast,
                                            aiRecoHistory = state.aiRecoHistory,
                                            aiRecoStreaming = state.aiRecoStreaming,
                                            aiRecoLoading = state.aiRecoLoading,
                                            aiRecoError = state.aiRecoError,
                                            onSendAiReco = viewModel::sendAiBookRecommendation,
                                            onClearAiReco = viewModel::clearAiBookRecommendationHistory,
                                            shelfBookTitles = state.books.map { it.title },
                                            shelfAuthors = state.books.map { it.author }.distinct(),
                                            readingTasteProfile = remember(state.books, state.marks, state.days, state.aiRecoExcludedBookIds) {
                                                viewModel.buildReadingTasteProfile(state)
                                            },
                                            shelfBooks = state.books,
                                            dismissedTitles = state.aiRecoDismissedTitles,
                                            excludedProfileBookIds = state.aiRecoExcludedBookIds,
                                            onDismissBookTitle = viewModel::dismissRecommendedBook,
                                            onRestoreDismissedBook = viewModel::restoreDismissedBook,
                                            onToggleExcludeProfileBook = viewModel::toggleExcludeBookFromProfile,
                                            onOpenRecoBookAction = { title -> recoActionBookTitle = title },
                                            onOpenReadingProfile = { readingProfileSheetOpen = true },
                                            webNovelSources = state.webNovelSources,
                                            webNovelResults = state.webNovelResults,
                                            webNovelActiveSourceId = state.webNovelActiveSourceId,
                                            webNovelActiveExploreTitle = state.webNovelActiveExploreTitle,
                                            webNovelSearching = state.webNovelSearching,
                                            onSelectWebNovelSource = viewModel::selectWebNovelSource,
                                            onSelectWebNovelExploreCategory = viewModel::selectWebNovelExploreCategory,
                                            onSearchWebNovel = viewModel::searchWebNovels,
                                            onClickWebNovelResult = viewModel::openWebNovelAndCacheToShelf,
                                            onOpenWebNovelSourceManager = { viewModel.setWebNovelSourceManagerOpen(true) }
                                        )
                                    }
                                }

                                if (visitedTabs[MainTab.STATS] == true) {
                                    val isActive = state.selectedTab == MainTab.STATS
                                    val tabAlpha by animateFloatAsState(
                                        targetValue = if (isActive) 1f else 0f,
                                        animationSpec = tween(if (a11yPrefs.reduceMotion) 0 else 180),
                                        label = "statsAlpha"
                                    )
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .zIndex(if (isActive) 1f else -1f)
                                            .graphicsLayer {
                                                alpha = tabAlpha
                                                translationY = (1f - tabAlpha) * 6.dp.toPx()
                                            }
                                            .layout { measurable, constraints ->
                                                val p = measurable.measure(constraints)
                                                layout(p.width, p.height) {
                                                    if (isActive || tabAlpha > 0.01f) p.placeRelative(0, 0)
                                                }
                                            }
                                    ) {
                                        StatsPage(
                                            books = state.books,
                                            bookmarks = state.marks,
                                            daysMap = state.days,
                                            dailyGoalMinutes = state.prefs.dailyGoalMinutes,
                                            onUpdateDailyGoal = { mins ->
                                                viewModel.updatePrefs(state.prefs.copy(dailyGoalMinutes = mins))
                                            },
                                            onOpenBook = viewModel::openBookReader,
                                            onJumpToHighlight = { bk, bm ->
                                                viewModel.openBookReaderAt(bk, bm.chapterIndex, null)
                                            },
                                            onShowToast = viewModel::showToast,
                                            onOpenGeneralSettings = { viewModel.setGeneralSettingsOpen(true) },
                                            crossBookQuery = crossBookState.query,
                                            crossBookLoading = crossBookState.isLoading,
                                            crossBookAnswer = crossBookState.answer,
                                            crossBookMatchedTitles = crossBookState.matchedBookTitles,
                                            crossBookError = crossBookState.error,
                                            onAskCrossBook = viewModel::askCrossBookQuestion,
                                            onClearCrossBook = viewModel::clearCrossBookState,
                                            onOpenCrossBookSheet = { viewModel.setCrossBookSheetOpen(true) },
                                            onRequestFlashcard = viewModel::openFlashcardForHighlight
                                        )
                                    }
                                }
                            }
                        }

                        // ==================== 分区 2：底部液滴透镜纯图标胶囊导航（固定底部居中 210×58dp，阅读态仅通过 transform/opacity 隐藏） ====================
                        LiquidDropletBottomNav(
                            selectedTab = state.selectedTab,
                            onSelectTab = viewModel::selectTab,
                            visible = state.activeReadingBookId == null,
                            backdrop = pageChromeBackdrop,
                            isDark = effectiveDark,
                            modifier = Modifier.align(Alignment.BottomCenter)
                        )

                        // ==================== 分区 3：全屏阅读层（打开书时全屏覆盖主内容区） ====================
                        val readingBook = remember(state.books, state.activeReadingBookId) {
                            state.books.firstOrNull { it.id == state.activeReadingBookId }
                        }
                        if (readingBook != null) {
                            // 监听 aiCacheVersionTick 以使章末浮条在后台生成完成瞬间实时自动升级为「秒开梳理」
                            val cacheTick = state.aiCacheVersionTick
                            ReaderFullScreenOverlay(
                                book = readingBook,
                                prefs = state.prefs,
                                bookmarks = state.marks,
                                ttsState = ttsState,
                                externalVolumeTurnSignal = state.volumeTurnSignal,
                                onConsumeVolumeSignal = viewModel::consumeVolumeSignal,
                                readChapterBody = { chIdx -> viewModel.readChapterText(readingBook.id, chIdx) },
                                isChapterAiCached = { chIdx ->
                                    @Suppress("UNUSED_EXPRESSION") cacheTick
                                    viewModel.isChapterAiCached(readingBook.id, chIdx)
                                },
                                isAiGenerating = state.isAnyBackgroundAiGenerating || state.aiPanelLoading,
                                onCloseReader = viewModel::closeBookReader,
                                onUpdateProgress = { ch, pg, prog ->
                                    viewModel.updateBookReadingProgress(readingBook.id, ch, pg, prog)
                                },
                                onUpdatePrefs = viewModel::updatePrefs,
                                onPickCustomWallpaper = { wallpaperImageLauncher.launch("image/*") },
                                onTogglePageBookmark = { ch, pg, preview ->
                                    viewModel.toggleBookmark(readingBook.id, ch, pg, preview)
                                },
                                onSaveExcerpt = { ch, pg, quote ->
                                    viewModel.saveParagraphExcerpt(readingBook.id, ch, pg, quote)
                                },
                                onDeleteBookmark = viewModel::deleteBookmark,
                                onOpenChapterAi = { chIdx ->
                                    viewModel.openChapterAiPanel(readingBook.id, chIdx)
                                },
                                onOpenParagraphAi = { chTitle, para, before, after ->
                                    viewModel.openParagraphAi(readingBook.id, chTitle, para, before, after)
                                },
                                onBindTtsParagraphs = viewModel.ttsController::bindChapterParagraphs,
                                onStartTtsFromParagraph = { idx -> viewModel.ttsController.startFromParagraph(idx) },
                                onToggleTtsPlay = viewModel.ttsController::togglePlayPause,
                                onTtsPrev = viewModel.ttsController::previousParagraph,
                                onTtsNext = viewModel.ttsController::nextParagraph,
                                onTtsCycleSpeed = viewModel.ttsController::cycleSpeed,
                                onTtsCycleSleep = viewModel.ttsController::cycleSleepTimer,
                                onTtsStop = viewModel.ttsController::stop,
                                onChapterStableDwellReached = { chIdx ->
                                    viewModel.onChapterDwellPrefetchTrigger(readingBook.id, chIdx)
                                },
                                onChapterHalfwayReached = { nextChIdx ->
                                    viewModel.onChapterHalfwayPrefetchNext(readingBook.id, nextChIdx)
                                },
                                onReadingMinuteTick = {
                                    viewModel.recordOneReadingMinute(readingBook.id)
                                },
                                onShowToast = viewModel::showToast,
                                offlineTranslateState = offlineTranslateState,
                                onToggleOfflineTranslate = viewModel::toggleOfflineTranslate,
                                onRetryOfflineTranslate = viewModel.offlineTranslateManager::enableAndPrepare,
                                offlineTtsState = offlineTtsState,
                                onToggleOfflineTts = viewModel::toggleOfflineTts,
                                onRetryOfflineTts = viewModel.offlineTtsManager::enableAndPrepare,
                                onSelectOfflineTtsSpeaker = viewModel::selectOfflineTtsSpeaker,
                                onOpenTranslateText = viewModel::openTranslateForText,
                                recapState = recapState,
                                onRequestRecap = { chIdx -> viewModel.requestNoSpoilerRecap(readingBook.id, chIdx) },
                                onDismissRecap = viewModel::dismissNoSpoilerRecap,
                                bilingualTranslations = bilingualTranslations,
                                isTranslatingBilingual = isTranslatingBilingual,
                                onRequestBilingualTranslate = { chIdx, map ->
                                    viewModel.ensureBilingualForParagraphs(readingBook.id, chIdx, map)
                                },
                                bookGlossary = bookGlossary,
                                isExtractingGlossary = isExtractingGlossary,
                                onAddGlossaryTerm = { term -> viewModel.addGlossaryTerm(readingBook.id, term) },
                                onDeleteGlossaryTerm = { term -> viewModel.deleteGlossaryTerm(readingBook.id, term) },
                                onExtractGlossaryForChapter = { chIdx ->
                                    viewModel.extractGlossaryForChapter(readingBook.id, chIdx)
                                },
                                onClearBilingualCache = { viewModel.clearBilingualCache(readingBook.id) },
                                readerJumpSignal = readerJumpSignal,
                                onConsumeReaderJumpSignal = viewModel::consumeReaderJumpSignal,
                                aiConfig = state.aiConfig,
                                onOpenAiSettings = { viewModel.setAiSettingsOpen(true) },
                                onOpenCharacterCards = { chIdx -> viewModel.openCharacterCards(readingBook.id, chIdx) },
                                getChapterPaceTag = { chIdx -> viewModel.getChapterPaceTag(readingBook.id, chIdx) },
                                onEnsureWebNovelChapter = { chIdx -> viewModel.ensureWebNovelChapterLoaded(readingBook.id, chIdx) }
                            )
                        }

                        // ==================== 分区 4：底部抽屉式液态玻璃弹层群 ====================

                        // 4.1 书籍详情全屏弹层
                        val detailBook = remember(state.books, state.detailBookId) {
                            state.books.firstOrNull { it.id == state.detailBookId }
                        }
                        BookDetailFullSheet(
                            visible = detailBook != null,
                            book = detailBook,
                            onDismiss = viewModel::closeBookDetail,
                            onOpenRead = viewModel::openBookReader,
                            onOpenBookMindMap = { b -> viewModel.openBookMindMapPanel(b.id) },
                            onOpenBookReview = viewModel::openBookReviewDraft,
                            onSaveMeta = viewModel::updateBookMeta,
                            onPickNewCoverImage = { bId ->
                                pendingCoverBookId = bId
                                coverImageLauncher.launch("image/*")
                            },
                            onRestoreDefaultCover = viewModel::restoreDefaultCover,
                            onCycleCoverPalette = viewModel::cycleBookPalette,
                            onTriggerDeleteWithDissolve = viewModel::triggerBookDeleteWithDissolve,
                            onEnrichMetadataFromWeb = viewModel::startMetadataEnrich,
                            isCheckingWebNovelUpdate = state.webNovelUpdatingBookId == detailBook?.id,
                            onCheckWebNovelUpdate = viewModel::checkWebNovelUpdates
                        )

                        // 4.1b 多源元数据补全对比勾选弹层
                        val enrichBook = remember(state.books, metaEnrichState.bookId) {
                            state.books.firstOrNull { it.id == metaEnrichState.bookId }
                        }
                        com.shuhui.reader.ui.shelf.MetadataEnrichSheet(
                            visible = metaEnrichState.bookId != null && enrichBook != null,
                            book = enrichBook,
                            isLoading = metaEnrichState.isLoading,
                            candidates = metaEnrichState.candidates,
                            errorMessage = metaEnrichState.errorMessage,
                            onApplySelected = { match, c, t, a ->
                                viewModel.applyMetadataEnrich(match, c, t, a)
                            },
                            onRetry = {
                                metaEnrichState.bookId?.let { viewModel.startMetadataEnrich(it) }
                            },
                            onDismiss = viewModel::closeMetadataEnrich
                        )

                        // 4.1c Z-Library 原生书库弹层（迁移自 github.com/heartleo/zlib）
                        com.shuhui.reader.ui.discover.ZLibrarySheet(
                            visible = zLibSheetOpen,
                            session = zLibSession,
                            discoverService = viewModel.discoverService,
                            zLibService = viewModel.zLibService,
                            initialQuery = zLibLaunchQuery,
                            autoSearchSeq = zLibLaunchSeq,
                            onUpdateSession = viewModel::updateZLibSession,
                            onLogout = viewModel::logoutZLib,
                            onDownloadToShelf = viewModel::downloadZLibBookToShelf,
                            onOpenInBrowser = { url ->
                                runCatching {
                                    val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                                    cm?.setPrimaryClip(android.content.ClipData.newPlainText("书荟搜书", "zlibrary"))
                                    startActivity(
                                        android.content.Intent(
                                            android.content.Intent.ACTION_VIEW,
                                            android.net.Uri.parse(url)
                                        ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                }
                            },
                            onShowToast = viewModel::showToast,
                            onDismiss = viewModel::closeZLibrarySheet
                        )

                        // 4.1d 书库与搜书导航弹层（置于顶层根布局，避免嵌套在 layerBackdrop 与 44dp 顶栏内导致自采样闪退）
                        com.shuhui.reader.ui.discover.BookSourcesNavSheet(
                            visible = bookSourcesSheetOpen,
                            zLibLoggedIn = zLibSession.isLoggedIn,
                            onSelectSite = { siteId ->
                                bookSourcesSheetOpen = false
                                if (siteId == "zlibrary") {
                                    viewModel.openZLibrarySheet(bookSourcesInitialQuery)
                                } else {
                                    viewModel.openAnnasBrowser(bookSourcesInitialQuery, siteId, false)
                                }
                            },
                            onDismiss = { bookSourcesSheetOpen = false }
                        )

                        // 4.1e 小荟荐书点击《书名》操作卡与阅读画像弹窗（同样置于顶层根布局，避免在 layerBackdrop 内自采样闪退）
                        recoActionBookTitle?.let { targetTitle ->
                            com.shuhui.reader.ui.discover.BookRecoQuickActionSheet(
                                visible = true,
                                bookTitle = targetTitle,
                                onSearchDownload = {
                                    recoActionBookTitle = null
                                    viewModel.searchBookSmart(targetTitle)
                                },
                                onFindSimilar = {
                                    recoActionBookTitle = null
                                    viewModel.sendAiBookRecommendation(
                                        "我对《$targetTitle》挺感兴趣，请以它为锚点再推荐 3 本气质相近或值得延伸阅读的书，每本用《书名》标出。"
                                    )
                                },
                                onDismissBook = {
                                    recoActionBookTitle = null
                                    viewModel.dismissRecommendedBook(targetTitle)
                                },
                                onDismiss = { recoActionBookTitle = null }
                            )
                        }
                        com.shuhui.reader.ui.discover.ReadingTasteProfileSheet(
                            visible = readingProfileSheetOpen,
                            profile = remember(state.books, state.marks, state.days, state.aiRecoExcludedBookIds) {
                                viewModel.buildReadingTasteProfile(state)
                            },
                            shelfBooks = state.books,
                            dismissedTitles = state.aiRecoDismissedTitles,
                            excludedBookIds = state.aiRecoExcludedBookIds,
                            onToggleExcludeBook = viewModel::toggleExcludeBookFromProfile,
                            onRestoreDismissed = viewModel::restoreDismissedBook,
                            onDismiss = { readingProfileSheetOpen = false }
                        )

                        // 4.2 榜单零剧透导读弹层
                        val selectedRank = state.selectedRankEntry
                        val currentRankGuide = selectedRank?.let {
                            state.rankAi[com.shuhui.reader.core.ai.AiService.normalizeRankCacheKey(it.title, it.author)]
                        }
                        RankZeroSpoilerSheet(
                            visible = selectedRank != null,
                            entry = selectedRank,
                            guide = currentRankGuide,
                            isLoadingGuide = state.isLoadingRankGuide,
                            errorText = state.rankGuideError,
                            onRetryGuide = viewModel::fetchRankGuideForSelected,
                            searchSourceLabel = if (zLibSession.isLoggedIn) "Z-Library" else "小明书库",
                            onSearchInAnnas = viewModel::searchBookSmart,
                            onDismiss = viewModel::closeRankBookDetail
                        )

                        // 4.3 安妮的图书馆 / Z-Library / 夸克盘搜 内嵌测速浏览器弹层
                        AnnasArchiveBrowserSheet(
                            visible = state.annasBrowserOpen,
                            initialQuery = state.annasInitialQuery,
                            initialSource = state.annasInitialSource,
                            autoFallbackFromZlib = state.annasAutoFallback,
                            discoverService = viewModel.discoverService,
                            searchHistory = state.searchHistory,
                            onRecordSearchQuery = viewModel::recordSearchHistory,
                            onInterceptDownloadUrl = viewModel::interceptWebDownloadAndImport,
                            onShowToast = viewModel::showToast,
                            onSwitchToZLibrary = { q ->
                                viewModel.closeAnnasBrowser()
                                viewModel.openZLibrarySheet(q)
                            },
                            onDismiss = viewModel::closeAnnasBrowser
                        )

                        // 4.3.5 阿嚏（28 源网盘聚合搜书，右上角按钮直达）
                        AtiPanSearchSheet(
                            visible = atiSearchOpen,
                            initialQuery = "",
                            onInterceptDownloadUrl = viewModel::interceptWebDownloadAndImport,
                            onShowToast = viewModel::showToast,
                            onDismiss = { atiSearchOpen = false }
                        )

                        // 4.4 夸克网盘直连、一键备份书籍与进度恢复抽屉
                        QuarkCloudDriveSheet(
                            visible = state.quarkDriveOpen,
                            savedCookie = state.quarkCookie,
                            discoverService = viewModel.discoverService,
                            isSyncingBackup = state.quarkSyncing,
                            backupStatusText = state.quarkSyncStatus,
                            autoBackupEnabled = state.prefs.autoBackupEnabled,
                            autoBackupHour = state.prefs.autoBackupHour,
                            autoBackupMinute = state.prefs.autoBackupMinute,
                            lastAutoBackupDate = state.prefs.lastAutoBackupDate,
                            onUpdateAutoBackupSchedule = viewModel::updateAutoBackupSchedule,
                            onBackupToQuark = viewModel::backupAllBooksAndProgressToQuark,
                            onRestoreFromQuark = viewModel::restoreFromQuarkBackup,
                            onSaveCookie = viewModel::saveQuarkCookie,
                            onBatchImportQuarkFiles = viewModel::batchImportFromQuark,
                            onShowToast = viewModel::showToast,
                            onDismiss = viewModel::closeQuarkDrive
                        )

                        // 4.5 AI 本章知识卡片 / 全书思维导图梳理面板
                        val aiTargetBook = state.books.firstOrNull { it.id == state.aiPanelBookId }
                        AiInsightBottomSheet(
                            visible = state.aiPanelOpen,
                            isBookLevel = state.aiPanelIsBookLevel,
                            bookTitle = aiTargetBook?.title ?: "藏书",
                            record = state.aiPanelRecord,
                            isLoading = state.aiPanelLoading,
                            errorMessage = state.aiPanelError,
                            followUpHistory = state.aiFollowUpHistory,
                            streamingAnswer = state.aiFollowUpStreaming,
                            isAskingFollowUp = state.aiFollowUpAsking,
                            defaultViewPref = state.aiConfig.defaultView,
                            onRetry = { viewModel.generateAiPanelContent(forceRefresh = true) },
                            onOpenAiSettings = { viewModel.setAiSettingsOpen(true) },
                            onSendFollowUp = viewModel::askAiPanelFollowUp,
                            onExportMarkdown = viewModel::exportCurrentAiRecordMarkdown,
                            onShowToast = viewModel::showToast,
                            onDismiss = {
                                viewModel.resetPodcastState()
                                viewModel.closeAiPanel()
                            },
                            podcastIsLoading = podcastState.isLoading,
                            podcastIsPlaying = podcastState.isPlaying,
                            podcastScript = podcastState.scriptText,
                            podcastError = podcastState.error,
                            onTogglePodcast = viewModel::togglePlayChapterPodcast,
                            isLoadingDetails = state.aiPanelLoadingDetails,
                            onMoveToBackground = viewModel::moveAiPanelToBackground,
                            onSaveAsNote = viewModel::saveAiSummaryAsNote,
                            isSavedAsNote = state.aiPanelRecord?.let { rec ->
                                state.marks.any { it.isAiNote && it.bookId == state.aiPanelBookId && it.noteTitle == rec.headline.ifBlank { rec.title } }
                            } ?: false
                        )

                        // 4.5b 零剧透人物关系小卡面板
                        val activeReadingBookForChars = state.books.firstOrNull { it.id == state.activeReadingBookId }
                        com.shuhui.reader.ui.reader.CharacterCardsBottomSheet(
                            visible = characterCardsState.visible,
                            bookTitle = characterCardsState.bookTitle,
                            chapterTitle = characterCardsState.chapterTitle,
                            isLoading = characterCardsState.isLoading,
                            items = characterCardsState.items,
                            errorText = characterCardsState.error,
                            onRefresh = {
                                activeReadingBookForChars?.let {
                                    viewModel.openCharacterCards(it.id, it.currentChapter, forceRefresh = true)
                                }
                            },
                            onDismiss = viewModel::dismissCharacterCards
                        )

                        // 4.5c 我的读后感草稿面板
                        BookReviewDraftSheet(
                            visible = bookReviewState.visible,
                            bookTitle = bookReviewState.bookTitle,
                            usedHighlightCount = bookReviewState.usedHighlightCount,
                            isLoading = bookReviewState.isLoading,
                            draftText = bookReviewState.draftText,
                            errorText = bookReviewState.error,
                            onShowToast = viewModel::showToast,
                            onRefresh = viewModel::refreshBookReviewDraft,
                            onDismiss = viewModel::dismissBookReviewDraft
                        )

                        // 4.5d 划线复习闪卡面板
                        FlashcardReviewSheet(
                            visible = flashcardState.visible,
                            bookTitle = flashcardState.bookTitle,
                            isLoading = flashcardState.isLoading,
                            card = flashcardState.card,
                            isFlipped = flashcardState.isFlipped,
                            errorText = flashcardState.error,
                            onFlip = viewModel::toggleFlashcardFlip,
                            onDismiss = viewModel::dismissFlashcard
                        )

                        // 4.6 段落 AI 解读对话面板
                        ParagraphAiSheet(
                            visible = state.paraAiOpen,
                            chapterTitle = state.paraAiChapterTitle,
                            selectedQuote = state.paraAiSelectedText,
                            history = state.paraAiHistory,
                            streamingText = state.paraAiStreaming,
                            isStreaming = state.paraAiLoading,
                            errorMessage = state.paraAiError,
                            onAskFollowUp = { q -> viewModel.triggerParagraphAiRequest(q) },
                            onRetryInitial = { viewModel.triggerParagraphAiRequest(null) },
                            onOpenAiSettings = { viewModel.setAiSettingsOpen(true) },
                            onJumpToCitation = viewModel::jumpReaderToCitation,
                            onDismiss = viewModel::closeParagraphAi,
                            onRefresh = { viewModel.triggerParagraphAiRequest(null) },
                            onMoveToBackground = viewModel::moveParagraphAiToBackground,
                            onSaveAsNote = viewModel::saveParagraphAiAsNote,
                            isSavedAsNote = state.marks.any {
                                it.isAiNote && it.bookId == (state.paraAiBookId ?: state.activeReadingBookId) &&
                                    it.noteTitle == "精读笔记 · ${state.paraAiSelectedText.take(14)}"
                            }
                        )

                        // 4.7 AI 通道与缓存设置面板
                        val (cachedBooksCount, cachedSizeBytes) = remember(state.aiCacheVersionTick, state.aiSettingsOpen) {
                            viewModel.storage.getAiCacheStats()
                        }
                        AiSettingsBottomSheet(
                            visible = state.aiSettingsOpen,
                            config = state.aiConfig,
                            cachedBookCount = cachedBooksCount,
                            cachedBytes = cachedSizeBytes,
                            testStatusText = state.aiTestStatus,
                            isTesting = state.aiTesting,
                            onSaveConfig = viewModel::saveAiConfig,
                            onTestConnection = viewModel::testAiConnection,
                            onClearCache = viewModel::clearAllAiCache,
                            onDismiss = { viewModel.setAiSettingsOpen(false) },
                            onTestSingleEndpoint = viewModel::testSingleAiEndpoint,
                            onFetchModels = viewModel::fetchAiModels
                        )

                        // 4.8 统一设置中心（外观 / 阅读排版 / 书架与目标 / 听书与翻译 / AI 与智能 / 账号与备份）
                        GeneralAppearanceAndHapticSheet(
                            visible = state.generalSettingsOpen,
                            prefs = state.prefs,
                            isShelfExpanded = state.isShelfExpanded,
                            isListView = state.isListView,
                            onToggleShelfExpanded = viewModel::toggleShelfExpanded,
                            onToggleListView = viewModel::toggleListView,
                            aiConfig = state.aiConfig,
                            cachedBookCount = cachedBooksCount,
                            cachedBytes = cachedSizeBytes,
                            aiTestStatusText = state.aiTestStatus,
                            isAiTesting = state.aiTesting,
                            onUpdateAiConfig = { cfg -> viewModel.saveAiConfig(cfg, showConfirmToast = false) },
                            onSaveAiConfig = viewModel::saveAiConfig,
                            onTestAiConnection = viewModel::testAiConnection,
                            onTestSingleAiEndpoint = viewModel::testSingleAiEndpoint,
                            onFetchAiModels = viewModel::fetchAiModels,
                            onClearAiCache = viewModel::clearAllAiCache,
                            onPickCustomWallpaper = { wallpaperImageLauncher.launch("image/*") },
                            offlineTranslateState = offlineTranslateState,
                            onToggleOfflineTranslate = viewModel::toggleOfflineTranslate,
                            onRetryOfflineTranslate = viewModel.offlineTranslateManager::enableAndPrepare,
                            onCancelOfflineTranslate = viewModel::cancelOfflineTranslateDownload,
                            offlineTtsState = offlineTtsState,
                            onToggleOfflineTts = viewModel::toggleOfflineTts,
                            onRetryOfflineTts = viewModel.offlineTtsManager::enableAndPrepare,
                            onCancelOfflineTts = viewModel::cancelOfflineTtsDownload,
                            onSelectOfflineTtsSpeaker = viewModel::selectOfflineTtsSpeaker,
                            offlineTranslateBytes = remember(offlineTranslateState.modelDiskBytes, offlineTranslateState.stage, state.generalSettingsOpen) {
                                viewModel.offlineTranslateManager.getDiskBytes()
                            },
                            offlineTtsBytes = remember(offlineTtsState.modelDiskBytes, offlineTtsState.stage, state.generalSettingsOpen) {
                                viewModel.offlineTtsManager.getDiskBytes()
                            },
                            bilingualTempBytes = remember(state.aiCacheVersionTick, state.generalSettingsOpen) {
                                viewModel.storage.getBilingualAndTempCacheBytes()
                            },
                            onClearOfflineTranslate = viewModel::clearOfflineTranslateModel,
                            onClearOfflineTts = viewModel::clearOfflineTtsModel,
                            onClearBilingualTemp = viewModel::clearBilingualAndTempCache,
                            zLibLoggedIn = zLibSession.isLoggedIn,
                            zLibAccountLabel = zLibSession.name.ifBlank { zLibSession.email.ifBlank { zLibSession.domain } },
                            onOpenZLibrary = {
                                viewModel.setGeneralSettingsOpen(false)
                                viewModel.openZLibrarySheet()
                            },
                            onLogoutZLibrary = viewModel::logoutZLib,
                            onOpenQuarkDrive = {
                                viewModel.setGeneralSettingsOpen(false)
                                viewModel.openQuarkDrive()
                            },
                            onUpdateAutoBackupSchedule = viewModel::updateAutoBackupSchedule,
                            onOpenBookSources = {
                                viewModel.setGeneralSettingsOpen(false)
                                bookSourcesInitialQuery = ""
                                bookSourcesSheetOpen = true
                            },
                            hasUnreadCrash = state.hasUnreadCrash,
                            crashCount = state.crashLogs.size,
                            onOpenBugReport = {
                                viewModel.setGeneralSettingsOpen(false)
                                viewModel.openBugReportSheet()
                            },
                            onUpdatePrefs = viewModel::updatePrefs,
                            onDismiss = { viewModel.setGeneralSettingsOpen(false) }
                        )

                        // 4.8b 用户 Bug 收集与崩溃诊断面板（置于顶层根布局，严禁放进 layerBackdrop 子树内）
                        com.shuhui.reader.ui.sheets.BugReportBottomSheet(
                            visible = state.bugReportOpen,
                            crashLogs = state.crashLogs,
                            savedFeedbacks = state.savedBugFeedbacks,
                            extraContextSummary = remember(state.bugReportOpen, state.books.size, state.marks.size, state.activeReadingBookId) {
                                viewModel.buildBugReportContextSummary()
                            },
                            onClearCrashLogs = viewModel::clearCrashLogs,
                            onFeedbackSaved = viewModel::refreshBugReportData,
                            onShowToast = viewModel::showToast,
                            onDismiss = viewModel::closeBugReportSheet
                        )

                        // 4.9 阅读器划词 / 选段翻译面板（支持 Hy-MT3 1.8B 本地离线与云端切换）
                        TranslateBottomSheet(
                            visible = state.translateOpen,
                            sourceText = state.translateSourceText,
                            targetLang = state.translateTargetLang,
                            resultText = state.translateResultText,
                            engineLabel = state.translateEngineLabel,
                            isLoading = state.translateLoading,
                            errorMessage = state.translateError,
                            offlineEnabled = state.prefs.offlineTranslateEnabled,
                            onTranslate = viewModel::runTranslation,
                            onShowToast = viewModel::showToast,
                            onDismiss = viewModel::closeTranslateSheet
                        )

                        // 4.10b 网文「书源管理」弹窗与 链接订阅 / 粘贴 JSON 导入对话框
                        val webNovelJsonLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                            contract = androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
                        ) { uri ->
                            uri?.let { viewModel.importWebNovelSourcesFromUri(it) }
                        }
                        var showWebNovelUrlDialog by remember { mutableStateOf(false) }
                        var webNovelUrlDraft by remember { mutableStateOf("") }
                        var showWebNovelPasteDialog by remember { mutableStateOf(false) }
                        var webNovelJsonDraft by remember { mutableStateOf("") }

                        com.shuhui.reader.ui.discover.WebNovelSourceManagerSheet(
                            visible = state.webNovelSourceManagerOpen,
                            sources = state.webNovelSources,
                            onImportLocalJson = { webNovelJsonLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                            onImportByUrl = { showWebNovelUrlDialog = true },
                            onPasteJson = { showWebNovelPasteDialog = true },
                            onToggleSource = viewModel::toggleWebNovelSource,
                            onTestSource = viewModel::testWebNovelSource,
                            onDeleteSource = viewModel::deleteWebNovelSource,
                            onKeepStaticOnly = viewModel::keepOnlyStaticWebNovelSources,
                            isChecking = state.webNovelChecking,
                            checkDone = state.webNovelCheckDone,
                            checkTotal = state.webNovelCheckTotal,
                            checkOkCount = state.webNovelCheckOkCount,
                            onBatchCheck = viewModel::startBatchCheckWebNovelSources,
                            onDeleteFailed = viewModel::deleteFailedWebNovelSources,
                            onDismiss = { viewModel.setWebNovelSourceManagerOpen(false) }
                        )

                        if (showWebNovelUrlDialog) {
                            androidx.compose.material3.AlertDialog(
                                onDismissRequest = { showWebNovelUrlDialog = false },
                                title = { Text("订阅书源链接") },
                                text = {
                                    androidx.compose.material3.OutlinedTextField(
                                        value = webNovelUrlDraft,
                                        onValueChange = { webNovelUrlDraft = it },
                                        placeholder = { Text("https://…/bookSource.json") },
                                        singleLine = true
                                    )
                                },
                                confirmButton = {
                                    androidx.compose.material3.TextButton(
                                        onClick = {
                                            val u = webNovelUrlDraft.trim()
                                            showWebNovelUrlDialog = false
                                            if (u.isNotEmpty()) viewModel.importWebNovelSourcesFromUrl(u)
                                        }
                                    ) { Text("拉取导入") }
                                },
                                dismissButton = {
                                    androidx.compose.material3.TextButton(onClick = { showWebNovelUrlDialog = false }) { Text("取消") }
                                }
                            )
                        }

                        if (showWebNovelPasteDialog) {
                            androidx.compose.material3.AlertDialog(
                                onDismissRequest = { showWebNovelPasteDialog = false },
                                title = { Text("粘贴书源 JSON") },
                                text = {
                                    androidx.compose.material3.OutlinedTextField(
                                        value = webNovelJsonDraft,
                                        onValueChange = { webNovelJsonDraft = it },
                                        placeholder = { Text("粘贴单条 {} 或数组 [] Legado JSON") },
                                        maxLines = 8
                                    )
                                },
                                confirmButton = {
                                    androidx.compose.material3.TextButton(
                                        onClick = {
                                            val raw = webNovelJsonDraft.trim()
                                            showWebNovelPasteDialog = false
                                            if (raw.isNotEmpty()) viewModel.importWebNovelSourcesFromJson(raw)
                                        }
                                    ) { Text("解析导入") }
                                },
                                dismissButton = {
                                    androidx.compose.material3.TextButton(onClick = { showWebNovelPasteDialog = false }) { Text("取消") }
                                }
                            )
                        }

                        // 4.10 书架/统计页快捷入口唤起的「跨书问问 2.0」弹窗（FTS5 全文检索 + AI 扩词 + 多轮追问 + 溯源直跳章节）
                        com.shuhui.reader.ui.sheets.CrossBookAskBottomSheet(
                            visible = state.crossBookSheetOpen,
                            books = state.books,
                            query = crossBookState.query,
                            isLoading = crossBookState.isLoading,
                            answer = crossBookState.answer,
                            matchedTitles = crossBookState.matchedBookTitles,
                            error = crossBookState.error,
                            onAsk = { q -> viewModel.askCrossBookQuestion(q, isFollowUp = false) },
                            onClear = viewModel::clearCrossBookState,
                            onOpenBook = viewModel::openBookReader,
                            onDismiss = { viewModel.setCrossBookSheetOpen(false) },
                            scope = crossBookState.scope,
                            stageHint = crossBookState.stageHint,
                            history = crossBookState.history,
                            streamingAnswer = crossBookState.streamingAnswer,
                            matchedHits = crossBookState.matchedHits,
                            recentQueries = crossBookState.recentQueries,
                            onChangeScope = viewModel::setCrossBookScope,
                            onFollowUp = { q -> viewModel.askCrossBookQuestion(q, isFollowUp = true) },
                            onOpenBookAtLocation = { bk, chIdx, paraIdx -> viewModel.openBookReaderAt(bk, chIdx, paraIdx) },
                            onExportMarkdown = viewModel::exportCrossBookMarkdown,
                            onShowToast = viewModel::showToast
                        )

                        // 4.11 新手无 Key 友好引导卡：「30 秒配好 AI」
                        var directOpenFreeChannels by remember { mutableStateOf(false) }
                        com.shuhui.reader.ui.sheets.AiSetupGuideBottomSheet(
                            visible = state.aiSetupGuideOpen,
                            onOpenFreePreset = { directOpenFreeChannels = true },
                            onDismiss = viewModel::dismissAiSetupGuide
                        )
                        com.shuhui.reader.ui.sheets.AiChannelsConfigSheet(
                            visible = directOpenFreeChannels,
                            config = state.aiConfig.let {
                                if (it.channelMode == "builtin" || it.presetId == "builtin") {
                                    it.copy(channelMode = "single", presetId = "modelscope")
                                } else it
                            },
                            onSaveConfig = { updated ->
                                viewModel.saveAiConfig(updated)
                                directOpenFreeChannels = false
                            },
                            onTestAll = viewModel::testAiConnection,
                            isTestingAll = state.aiTesting,
                            testAllStatusText = state.aiTestStatus,
                            onTestSingleEndpoint = viewModel::testSingleAiEndpoint,
                            onFetchModels = viewModel::fetchAiModels,
                            onDismiss = { directOpenFreeChannels = false }
                        )

                        // ==================== 分区 5：反馈层（分级液态玻璃提示条 + 后台梳理完成通知条） ====================
                        state.pendingAiReadyBanner?.let { banner ->
                            val bannerTheme = LocalAppTheme.current
                            val bannerDark = LocalIsDarkGlass.current
                            Row(
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .statusBarsPadding()
                                    .padding(top = 60.dp, start = 20.dp, end = 20.dp)
                                    .clip(Capsule())
                                    .background(bannerTheme.accent)
                                    .clickable { viewModel.openPendingAiReadyBanner() }
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = "✦ ${banner.label}",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                Text(
                                    text = "去看看",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (bannerDark) Color(0xFF101827) else bannerTheme.accent,
                                    modifier = Modifier
                                        .clip(Capsule())
                                        .background(Color.White.copy(alpha = 0.92f))
                                        .padding(horizontal = 9.dp, vertical = 3.dp)
                                )
                            }
                        }
                        ToastBannerHost(
                            toast = state.activeToast,
                            modifier = Modifier.align(Alignment.TopCenter)
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingExternalIntent(intent)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN && event?.repeatCount == 0) {
            if (viewModel.dispatchVolumePageTurn(1)) return true
        } else if (keyCode == KeyEvent.KEYCODE_VOLUME_UP && event?.repeatCount == 0) {
            if (viewModel.dispatchVolumePageTurn(-1)) return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun handleIncomingExternalIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_VIEW -> {
                intent.data?.let { uri ->
                    viewModel.importUris(listOf(uri), openImmediatelyIfSingle = true)
                }
            }
            Intent.ACTION_SEND -> {
                val streamUri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                if (streamUri != null) {
                    viewModel.importUris(listOf(streamUri), openImmediatelyIfSingle = true)
                }
            }
        }
    }
}

internal enum class UnifiedSettingsSection(val title: String, val subtitle: String?) {
    ROOT("设置", null),
    APPEARANCE("外观与交互", "主题色 · 深浅模式 · 触觉反馈"),
    READING("阅读与排版", "字体 · 间距 · 纸张 · 翻页 · 双语"),
    SHELF_GOAL("书架与目标", "布局视图 · 每日阅读目标"),
    AUDIO_OFFLINE("听书与翻译", "朗读引擎 · 音色 · 离线模型"),
    AI("AI 与智能", "显示方式 · 默认视图 · 模型通道 · 缓存"),
    ACCOUNT_BACKUP("账号与备份", "Z-Library · 夸克定时备份 · 书源")
}

@Composable
internal fun GeneralAppearanceAndHapticSheet(
    visible: Boolean,
    prefs: ReaderPrefs,
    isShelfExpanded: Boolean = false,
    isListView: Boolean = false,
    onToggleShelfExpanded: () -> Unit = {},
    onToggleListView: () -> Unit = {},
    aiConfig: AiConfig = AiConfig(),
    cachedBookCount: Int = 0,
    cachedBytes: Long = 0L,
    aiTestStatusText: String? = null,
    isAiTesting: Boolean = false,
    onUpdateAiConfig: (AiConfig) -> Unit = {},
    onSaveAiConfig: (AiConfig) -> Unit = {},
    onTestAiConnection: (AiConfig) -> Unit = {},
    onTestSingleAiEndpoint: (suspend (com.shuhui.reader.core.ai.AiChannelEndpoint, String) -> Pair<Boolean, String>)? = null,
    onFetchAiModels: (suspend (com.shuhui.reader.core.ai.AiChannelEndpoint, String) -> Result<List<String>>)? = null,
    onClearAiCache: () -> Unit = {},
    onOpenAiSettings: () -> Unit = {},
    onPickCustomWallpaper: () -> Unit = {},
    offlineTranslateState: OfflineTranslateUiState,
    onToggleOfflineTranslate: (Boolean) -> Unit,
    onRetryOfflineTranslate: () -> Unit,
    onCancelOfflineTranslate: () -> Unit = {},
    offlineTtsState: com.shuhui.reader.core.tts.OfflineTtsUiState,
    onToggleOfflineTts: (Boolean) -> Unit,
    onRetryOfflineTts: () -> Unit,
    onCancelOfflineTts: () -> Unit = {},
    onSelectOfflineTtsSpeaker: (Int) -> Unit,
    offlineTranslateBytes: Long = 0L,
    offlineTtsBytes: Long = 0L,
    bilingualTempBytes: Long = 0L,
    onClearOfflineTranslate: () -> Unit = {},
    onClearOfflineTts: () -> Unit = {},
    onClearBilingualTemp: () -> Unit = {},
    zLibLoggedIn: Boolean = false,
    zLibAccountLabel: String = "",
    onOpenZLibrary: () -> Unit = {},
    onLogoutZLibrary: () -> Unit = {},
    onOpenQuarkDrive: () -> Unit = {},
    onUpdateAutoBackupSchedule: (Boolean, Int, Int) -> Unit = { _, _, _ -> },
    onOpenBookSources: () -> Unit = {},
    hasUnreadCrash: Boolean = false,
    crashCount: Int = 0,
    onOpenBugReport: () -> Unit = {},
    onUpdatePrefs: (ReaderPrefs) -> Unit,
    onDismiss: () -> Unit,
    initialSection: UnifiedSettingsSection = UnifiedSettingsSection.ROOT
) {
    val isDark = LocalIsDarkGlass.current
    val appTheme = LocalAppTheme.current
    val haptics = LocalHapticEngine.current
    val context = LocalContext.current
    val groupLabelColor = if (isDark) Color(0xFF9EB0CC) else Color(0xFF5D6B82)
    val cardBg = if (isDark) Color.White.copy(alpha = 0.055f) else Color.Black.copy(alpha = 0.032f)
    val cardBorder = if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f)

    var section by remember(visible) { mutableStateOf(initialSection) }
    var aiDraft by remember(aiConfig, visible) { mutableStateOf(aiConfig) }
    var aiChannelsSheetOpen by remember(visible) { mutableStateOf(false) }
    var confirmResetReading by remember(visible) { mutableStateOf(false) }

    val activeThemeName = remember(isDark, prefs.dayThemeId, prefs.nightThemeId) {
        if (isDark) APP_NIGHT_THEMES.firstOrNull { it.id == prefs.nightThemeId }?.name ?: "暮夜深海"
        else APP_DAY_THEMES.firstOrNull { it.id == prefs.dayThemeId }?.name ?: "云宣暖釉"
    }
    val activePaperName = remember(prefs.themeId) {
        READER_THEME_PRESETS.firstOrNull { it.id == prefs.themeId }?.name ?: "暖米宣纸"
    }
    val fontName = when (prefs.fontFamilyId) {
        "sans" -> "黑体"
        "cursive" -> "楷韵"
        "mono" -> "等宽"
        else -> "雅宋"
    }
    val offlineEnabledCount = (if (prefs.offlineTranslateEnabled) 1 else 0) + (if (prefs.offlineTtsEnabled) 1 else 0)
    val aiAutoOn = aiConfig.autoPrompt || aiConfig.autoRecapOnReopen
    val aiPresetName = when (aiConfig.channelMode) {
        "builtin" -> "内置双通道"
        "dual" -> "双通道"
        else -> com.shuhui.reader.core.ai.AiService.AI_PRESETS.firstOrNull { it.id == aiConfig.presetId }?.name ?: "自定义"
    }
    val edgeVoiceShort = com.shuhui.reader.core.tts.EdgeTtsEngine.VOICE_OPTIONS.firstOrNull { it.id == prefs.edgeTtsVoiceId }?.shortName ?: "晓晓"
    val ttsSummary = when (prefs.ttsEngineMode) {
        TtsEngineMode.EDGE_ONLINE -> "Edge $edgeVoiceShort"
        TtsEngineMode.OFFLINE_KOKORO -> "离线 Kokoro"
        TtsEngineMode.SYSTEM -> "系统语音"
    }
    val backupTimeText = "${prefs.autoBackupHour.coerceIn(0, 23).toString().padStart(2, '0')}:${prefs.autoBackupMinute.coerceIn(0, 59).toString().padStart(2, '0')}"

    LiquidGlassBottomSheet(
        visible = visible,
        title = section.title,
        subtitle = section.subtitle,
        onDismiss = onDismiss,
        bottomBar = if (section == UnifiedSettingsSection.AI) {
            {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        AiPillActionButton(
                            text = if (isAiTesting) "测试中…" else "测试连接",
                            isPrimary = false,
                            fillWidth = true,
                            onClick = { if (!isAiTesting) onTestAiConnection(aiDraft) }
                        )
                    }
                    Box(modifier = Modifier.weight(1f)) {
                        AiPillActionButton(
                            text = "保存配置",
                            isPrimary = true,
                            fillWidth = true,
                            onClick = {
                                onSaveAiConfig(aiDraft)
                                section = UnifiedSettingsSection.ROOT
                            }
                        )
                    }
                }
            }
        } else null
    ) {
        if (visible && section != UnifiedSettingsSection.ROOT) {
            BackHandler {
                haptics?.perform(HapticKind.TAP)
                section = UnifiedSettingsSection.ROOT
            }
        }

        if (section != UnifiedSettingsSection.ROOT) {
            Row(
                modifier = Modifier
                    .padding(bottom = 12.dp)
                    .clip(Capsule())
                    .background(if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f))
                    .clickable {
                        haptics?.perform(HapticKind.TAP)
                        section = UnifiedSettingsSection.ROOT
                    }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = "返回设置总览",
                    tint = appTheme.accent,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "返回设置总览",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = appTheme.accent
                )
            }
        }

        AnimatedContent(
            targetState = section,
            transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(120)) },
            label = "unifiedSettingsSection"
        ) { target ->
            when (target) {
                UnifiedSettingsSection.ROOT -> UnifiedSettingsRootSection(
                    isDark = isDark,
                    appTheme = appTheme,
                    groupLabelColor = groupLabelColor,
                    cardBg = cardBg,
                    cardBorder = cardBorder,
                    prefs = prefs,
                    isListView = isListView,
                    activeThemeName = activeThemeName,
                    activePaperName = activePaperName,
                    fontName = fontName,
                    ttsSummary = ttsSummary,
                    offlineEnabledCount = offlineEnabledCount,
                    aiAutoOn = aiAutoOn,
                    aiPresetName = aiPresetName,
                    zLibLoggedIn = zLibLoggedIn,
                    backupTimeText = backupTimeText,
                    hasUnreadCrash = hasUnreadCrash,
                    crashCount = crashCount,
                    onOpenBugReport = onOpenBugReport,
                    confirmResetReading = confirmResetReading,
                    onConfirmResetReadingChange = { confirmResetReading = it },
                    onSelectSection = { targetSec ->
                        haptics?.perform(HapticKind.TICK)
                        if (targetSec == UnifiedSettingsSection.AI) aiDraft = aiConfig
                        section = targetSec
                    },
                    onToggleAiAuto = { auto ->
                        onUpdateAiConfig(aiConfig.copy(autoPrompt = auto, autoRecapOnReopen = auto))
                    },
                    onResetReadingPrefs = {
                        val def = ReaderPrefs()
                        onUpdatePrefs(
                            prefs.copy(
                                fontFamilyId = def.fontFamilyId,
                                fontSizeSp = def.fontSizeSp,
                                fontWeightVal = def.fontWeightVal,
                                lineSpacingMult = def.lineSpacingMult,
                                letterSpacingSp = def.letterSpacingSp,
                                paragraphSpacingDp = def.paragraphSpacingDp,
                                pageMarginDp = def.pageMarginDp,
                                firstLineIndent = def.firstLineIndent,
                                textAlignJustify = def.textAlignJustify,
                                cjkPunctuationOptimize = def.cjkPunctuationOptimize,
                                twoColumnOnWide = def.twoColumnOnWide,
                                eyeCareDimPercent = def.eyeCareDimPercent,
                                wallpaperId = def.wallpaperId,
                                pageMode = def.pageMode,
                                autoScrollSpeed = def.autoScrollSpeed,
                                eyeRulerEnabled = def.eyeRulerEnabled,
                                bilingualMode = def.bilingualMode
                            )
                        )
                        confirmResetReading = false
                        haptics?.perform(HapticKind.SNAP)
                    }
                )

                UnifiedSettingsSection.APPEARANCE -> UnifiedSettingsAppearanceSection(
                    isDark = isDark,
                    appTheme = appTheme,
                    groupLabelColor = groupLabelColor,
                    cardBg = cardBg,
                    cardBorder = cardBorder,
                    prefs = prefs,
                    onUpdatePrefs = onUpdatePrefs
                )

                UnifiedSettingsSection.READING -> com.shuhui.reader.ui.reader.ReaderSettingsTabsContent(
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
                        aiDraft = aiConfig
                        section = UnifiedSettingsSection.AI
                    },
                    includeAudioAndOffline = false,
                    includeAiEntry = false
                )

                UnifiedSettingsSection.SHELF_GOAL -> UnifiedSettingsShelfGoalSection(
                    isDark = isDark,
                    appTheme = appTheme,
                    groupLabelColor = groupLabelColor,
                    cardBg = cardBg,
                    cardBorder = cardBorder,
                    prefs = prefs,
                    isShelfExpanded = isShelfExpanded,
                    isListView = isListView,
                    onToggleShelfExpanded = onToggleShelfExpanded,
                    onToggleListView = onToggleListView,
                    onUpdatePrefs = onUpdatePrefs
                )

                UnifiedSettingsSection.AUDIO_OFFLINE -> Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    com.shuhui.reader.ui.reader.EdgeTtsEngineSelectorCard(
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
                    OfflineTranslateSwitchCard(
                        enabled = prefs.offlineTranslateEnabled,
                        state = offlineTranslateState,
                        onToggle = onToggleOfflineTranslate,
                        onRetry = onRetryOfflineTranslate,
                        onCancelDownload = onCancelOfflineTranslate
                    )
                    com.shuhui.reader.ui.sheets.OfflineTtsSwitchCard(
                        enabled = prefs.offlineTtsEnabled,
                        state = offlineTtsState,
                        selectedSpeakerId = prefs.offlineTtsSpeakerId,
                        onSelectSpeakerId = onSelectOfflineTtsSpeaker,
                        onToggle = onToggleOfflineTts,
                        onRetry = onRetryOfflineTts,
                        onCancelDownload = onCancelOfflineTts
                    )
                    com.shuhui.reader.ui.sheets.ModelAndCacheStorageCard(
                        offlineTranslateBytes = offlineTranslateBytes,
                        offlineTtsBytes = offlineTtsBytes,
                        aiCacheBytes = cachedBytes,
                        aiCacheBookCount = cachedBookCount,
                        bilingualTempBytes = bilingualTempBytes,
                        onClearOfflineTranslate = onClearOfflineTranslate,
                        onClearOfflineTts = onClearOfflineTts,
                        onClearAiCache = onClearAiCache,
                        onClearBilingualTemp = onClearBilingualTemp
                    )
                }

                UnifiedSettingsSection.AI -> AiSettingsBodyContent(
                    draft = aiDraft,
                    onDraftChange = { aiDraft = it },
                    cachedBookCount = cachedBookCount,
                    cachedBytes = cachedBytes,
                    testStatusText = aiTestStatusText,
                    onOpenChannelsConfig = { aiChannelsSheetOpen = true },
                    onClearCache = onClearAiCache
                )

                UnifiedSettingsSection.ACCOUNT_BACKUP -> UnifiedSettingsAccountBackupSection(
                    isDark = isDark,
                    appTheme = appTheme,
                    groupLabelColor = groupLabelColor,
                    cardBg = cardBg,
                    cardBorder = cardBorder,
                    prefs = prefs,
                    backupTimeText = backupTimeText,
                    zLibLoggedIn = zLibLoggedIn,
                    zLibAccountLabel = zLibAccountLabel,
                    onOpenZLibrary = onOpenZLibrary,
                    onLogoutZLibrary = onLogoutZLibrary,
                    onOpenQuarkDrive = onOpenQuarkDrive,
                    onUpdateAutoBackupSchedule = onUpdateAutoBackupSchedule,
                    onOpenBookSources = onOpenBookSources
                )
            }
        }
    }

    AiChannelsConfigSheet(
        visible = visible && aiChannelsSheetOpen,
        config = aiDraft,
        onSaveConfig = { updated ->
            aiDraft = updated
            onSaveAiConfig(updated)
        },
        onTestAll = onTestAiConnection,
        isTestingAll = isAiTesting,
        testAllStatusText = aiTestStatusText,
        onTestSingleEndpoint = onTestSingleAiEndpoint,
        onFetchModels = onFetchAiModels,
        onDismiss = { aiChannelsSheetOpen = false }
    )
}

@Composable
private fun UnifiedSettingsRootSection(
    isDark: Boolean,
    appTheme: AppThemePreset,
    groupLabelColor: Color,
    cardBg: Color,
    cardBorder: Color,
    prefs: ReaderPrefs,
    isListView: Boolean,
    activeThemeName: String,
    activePaperName: String,
    fontName: String,
    ttsSummary: String,
    offlineEnabledCount: Int,
    aiAutoOn: Boolean,
    aiPresetName: String,
    zLibLoggedIn: Boolean,
    backupTimeText: String,
    hasUnreadCrash: Boolean = false,
    crashCount: Int = 0,
    onOpenBugReport: () -> Unit = {},
    confirmResetReading: Boolean,
    onConfirmResetReadingChange: (Boolean) -> Unit,
    onSelectSection: (UnifiedSettingsSection) -> Unit,
    onToggleAiAuto: (Boolean) -> Unit,
    onResetReadingPrefs: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SettingsStatusPill(
                label = if (isDark) "夜间 · $activeThemeName" else "日间 · $activeThemeName",
                accent = appTheme.accent,
                isDark = isDark,
                modifier = Modifier.weight(1f)
            )
            SettingsStatusPill(
                label = if (aiAutoOn) "AI 自动提示" else "AI 手动触发",
                accent = appTheme.accent,
                isDark = isDark,
                modifier = Modifier.weight(1f)
            )
            SettingsStatusPill(
                label = "离线包 $offlineEnabledCount/2",
                accent = appTheme.accent,
                isDark = isDark,
                modifier = Modifier.weight(0.84f)
            )
        }

        SettingsNavCard(
            icon = Icons.Outlined.Palette,
            title = "外观与交互",
            subtitle = "跟随系统 · 主题色 · 触觉反馈",
            summary = "$activeThemeName · 触觉${prefs.hapticStrength.label}",
            accent = appTheme.accent,
            isDark = isDark,
            onClick = { onSelectSection(UnifiedSettingsSection.APPEARANCE) }
        )
        SettingsNavCard(
            icon = Icons.AutoMirrored.Outlined.MenuBook,
            title = "阅读与排版",
            subtitle = "字体间距 · 纸张壁纸 · 翻页与双语",
            summary = "$fontName ${"%.1f".format(prefs.fontSizeSp)} · $activePaperName",
            accent = appTheme.accent,
            isDark = isDark,
            onClick = { onSelectSection(UnifiedSettingsSection.READING) }
        )
        SettingsNavCard(
            icon = Icons.Outlined.ViewCarousel,
            title = "书架与目标",
            subtitle = "轮播或全部 · 网格或列表 · 每日目标",
            summary = "${if (isListView) "列表" else "网格"} · ${prefs.dailyGoalMinutes}分钟/天",
            accent = appTheme.accent,
            isDark = isDark,
            onClick = { onSelectSection(UnifiedSettingsSection.SHELF_GOAL) }
        )
        SettingsNavCard(
            icon = Icons.Outlined.Headphones,
            title = "听书与翻译",
            subtitle = "Edge 在线音色 · 离线翻译与听书模型",
            summary = "$ttsSummary · 离线包 $offlineEnabledCount/2",
            accent = appTheme.accent,
            isDark = isDark,
            onClick = { onSelectSection(UnifiedSettingsSection.AUDIO_OFFLINE) }
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedRectangle(18.dp))
                .background(cardBg)
                .border(0.75.dp, cardBorder, RoundedRectangle(18.dp))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelectSection(UnifiedSettingsSection.AI) }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedRectangle(11.dp))
                        .background(appTheme.accent.copy(alpha = if (isDark) 0.22f else 0.12f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AutoAwesome,
                        contentDescription = null,
                        tint = appTheme.accent,
                        modifier = Modifier.size(19.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "AI 与智能",
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = appTheme.textPrimary
                    )
                    Text(
                        text = "$aiPresetName · 触发 · 视图 · 缓存",
                        fontSize = 11.5.sp,
                        color = Color.Gray,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = Color.Gray)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (isDark) Color.White.copy(alpha = 0.03f) else Color.Black.copy(alpha = 0.02f))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "阅读时自动浮现 AI 轻提示",
                    fontSize = 12.sp,
                    color = groupLabelColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                )
                Switch(
                    checked = aiAutoOn,
                    onCheckedChange = onToggleAiAuto,
                    colors = shuHuiSwitchColors()
                )
            }
        }

        SettingsNavCard(
            icon = Icons.Outlined.CloudSync,
            title = "账号与备份",
            subtitle = "Z-Library · 夸克定时备份 · 书源导航",
            summary = "${if (zLibLoggedIn) "Z-Lib已登录" else "Z-Lib未登录"} · 备份${if (prefs.autoBackupEnabled) backupTimeText else "关"}",
            accent = appTheme.accent,
            isDark = isDark,
            onClick = { onSelectSection(UnifiedSettingsSection.ACCOUNT_BACKUP) }
        )

        SettingsNavCard(
            icon = Icons.Outlined.BugReport,
            title = "问题反馈与诊断",
            subtitle = "提交建议 · 导出日志帮助排查问题",
            summary = when {
                hasUnreadCrash -> "有新崩溃日志($crashCount)"
                crashCount > 0 -> "崩溃记录 $crashCount 条"
                else -> "运行正常 · 点击反馈"
            },
            accent = if (hasUnreadCrash) Color(0xFFEF4444) else appTheme.accent,
            isDark = isDark,
            onClick = onOpenBugReport
        )

        if (!confirmResetReading) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedRectangle(14.dp))
                    .border(0.75.dp, cardBorder, RoundedRectangle(14.dp))
                    .clickable { onConfirmResetReadingChange(true) }
                    .padding(vertical = 11.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "恢复默认阅读排版与翻页参数",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = groupLabelColor
                )
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedRectangle(14.dp))
                    .background(Color(0xFFEF4444).copy(alpha = if (isDark) 0.16f else 0.08f))
                    .border(0.75.dp, Color(0xFFEF4444).copy(alpha = 0.3f), RoundedRectangle(14.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "确认恢复默认排版？",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFFDC2626)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "取消",
                        fontSize = 12.5.sp,
                        color = groupLabelColor,
                        modifier = Modifier
                            .clip(Capsule())
                            .clickable { onConfirmResetReadingChange(false) }
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                    Text(
                        text = "确认重置",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        modifier = Modifier
                            .clip(Capsule())
                            .background(Color(0xFFDC2626))
                            .clickable(onClick = onResetReadingPrefs)
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun UnifiedSettingsAppearanceSection(
    isDark: Boolean,
    appTheme: AppThemePreset,
    groupLabelColor: Color,
    cardBg: Color,
    cardBorder: Color,
    prefs: ReaderPrefs,
    onUpdatePrefs: (ReaderPrefs) -> Unit
) {
    val haptics = LocalHapticEngine.current
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedRectangle(18.dp))
                .background(cardBg)
                .border(0.75.dp, cardBorder, RoundedRectangle(18.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("外观主题", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = groupLabelColor)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("跟随系统深色", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = appTheme.textPrimary)
                    Text("自动匹配手机日间 / 夜间模式", fontSize = 11.5.sp, color = Color.Gray)
                }
                Switch(
                    checked = prefs.followSystemDark,
                    onCheckedChange = { onUpdatePrefs(prefs.copy(followSystemDark = it)) },
                    colors = shuHuiSwitchColors()
                )
            }
            if (!prefs.followSystemDark) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("夜间深色模式", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = appTheme.textPrimary)
                    Switch(
                        checked = prefs.isNightMode,
                        onCheckedChange = { night ->
                            val nextReaderTheme = if (night) {
                                if (prefs.nightThemeId == "night_oled") "pure_oled" else "twilight_slate"
                            } else "warm_ivory"
                            onUpdatePrefs(prefs.copy(isNightMode = night, themeId = nextReaderTheme))
                        },
                        colors = shuHuiSwitchColors()
                    )
                }
            }
            Text("日间主题", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = groupLabelColor)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                APP_DAY_THEMES.forEach { preset ->
                    val selected = !isDark && prefs.dayThemeId == preset.id
                    ThemeSwatchCard(
                        preset = preset,
                        selected = selected,
                        isDarkUi = isDark,
                        onClick = {
                            haptics?.perform(HapticKind.SNAP)
                            onUpdatePrefs(
                                prefs.copy(
                                    followSystemDark = false,
                                    isNightMode = false,
                                    dayThemeId = preset.id,
                                    themeId = if (preset.id == "day_celadon") "celadon_mist" else "warm_ivory"
                                )
                            )
                        }
                    )
                }
            }
            Text("夜间主题", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = groupLabelColor)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                APP_NIGHT_THEMES.forEach { preset ->
                    val selected = isDark && prefs.nightThemeId == preset.id
                    ThemeSwatchCard(
                        preset = preset,
                        selected = selected,
                        isDarkUi = isDark,
                        onClick = {
                            haptics?.perform(HapticKind.SNAP)
                            onUpdatePrefs(
                                prefs.copy(
                                    followSystemDark = false,
                                    isNightMode = true,
                                    nightThemeId = preset.id,
                                    themeId = if (preset.isPureOled) "pure_oled" else "twilight_slate"
                                )
                            )
                        }
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedRectangle(18.dp))
                .background(cardBg)
                .border(0.75.dp, cardBorder, RoundedRectangle(18.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("触觉反馈", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = groupLabelColor)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(Capsule())
                    .background(if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f))
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                HapticStrength.entries.forEach { st ->
                    val sel = prefs.hapticStrength == st
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(Capsule())
                            .background(if (sel) appTheme.accent else Color.Transparent)
                            .clickable {
                                onUpdatePrefs(prefs.copy(hapticStrength = st))
                                haptics?.perform(HapticKind.SNAP)
                            }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = st.label,
                            fontSize = 12.5.sp,
                            fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (sel) Color.White else appTheme.textPrimary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun UnifiedSettingsShelfGoalSection(
    isDark: Boolean,
    appTheme: AppThemePreset,
    groupLabelColor: Color,
    cardBg: Color,
    cardBorder: Color,
    prefs: ReaderPrefs,
    isShelfExpanded: Boolean,
    isListView: Boolean,
    onToggleShelfExpanded: () -> Unit,
    onToggleListView: () -> Unit,
    onUpdatePrefs: (ReaderPrefs) -> Unit
) {
    val haptics = LocalHapticEngine.current
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedRectangle(18.dp))
                .background(cardBg)
                .border(0.75.dp, cardBorder, RoundedRectangle(18.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("书架布局", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = groupLabelColor)
            Text("展示形式", fontSize = 12.5.sp, color = appTheme.textPrimary)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(Capsule())
                    .background(if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f))
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                listOf(false to "大封面轮播", true to "展开全部藏书").forEach { (exp, label) ->
                    val sel = isShelfExpanded == exp
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(Capsule())
                            .background(if (sel) appTheme.accent else Color.Transparent)
                            .clickable {
                                if (isShelfExpanded != exp) {
                                    haptics?.perform(HapticKind.SNAP)
                                    onToggleShelfExpanded()
                                }
                            }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            fontSize = 12.5.sp,
                            fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (sel) Color.White else appTheme.textPrimary
                        )
                    }
                }
            }
            Text("全部藏书排列", fontSize = 12.5.sp, color = appTheme.textPrimary)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(Capsule())
                    .background(if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f))
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                listOf(false to "封面网格", true to "列表视图").forEach { (listMode, label) ->
                    val sel = isListView == listMode
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(Capsule())
                            .background(if (sel) appTheme.accent else Color.Transparent)
                            .clickable {
                                if (isListView != listMode) {
                                    haptics?.perform(HapticKind.SNAP)
                                    onToggleListView()
                                }
                            }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            fontSize = 12.5.sp,
                            fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (sel) Color.White else appTheme.textPrimary
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedRectangle(18.dp))
                .background(cardBg)
                .border(0.75.dp, cardBorder, RoundedRectangle(18.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("每日阅读目标", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = groupLabelColor)
                Text(
                    text = "${prefs.dailyGoalMinutes} 分钟 / 天",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = appTheme.accent
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(15, 30, 45, 60).forEach { mins ->
                    val sel = prefs.dailyGoalMinutes == mins
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(Capsule())
                            .background(
                                if (sel) appTheme.accent
                                else if (isDark) Color.White.copy(alpha = 0.08f)
                                else Color.Black.copy(alpha = 0.05f)
                            )
                            .clickable {
                                haptics?.perform(HapticKind.SNAP)
                                onUpdatePrefs(prefs.copy(dailyGoalMinutes = mins))
                            }
                            .padding(vertical = 7.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "${mins}m",
                            fontSize = 12.5.sp,
                            fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (sel) Color.White else appTheme.textPrimary
                        )
                    }
                }
            }
            Slider(
                value = prefs.dailyGoalMinutes.toFloat().coerceIn(10f, 180f),
                onValueChange = { raw ->
                    val snapped = ((raw / 5f).toInt() * 5).coerceIn(10, 180)
                    onUpdatePrefs(prefs.copy(dailyGoalMinutes = snapped))
                },
                valueRange = 10f..180f
            )
        }
    }
}

@Composable
private fun UnifiedSettingsAccountBackupSection(
    isDark: Boolean,
    appTheme: AppThemePreset,
    groupLabelColor: Color,
    cardBg: Color,
    cardBorder: Color,
    prefs: ReaderPrefs,
    backupTimeText: String,
    zLibLoggedIn: Boolean,
    zLibAccountLabel: String,
    onOpenZLibrary: () -> Unit,
    onLogoutZLibrary: () -> Unit,
    onOpenQuarkDrive: () -> Unit,
    onUpdateAutoBackupSchedule: (Boolean, Int, Int) -> Unit,
    onOpenBookSources: () -> Unit
) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedRectangle(18.dp))
                .background(cardBg)
                .border(0.75.dp, cardBorder, RoundedRectangle(18.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Z-Library 书库账号", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = groupLabelColor)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = if (zLibLoggedIn) "已登录" else "未登录",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (zLibLoggedIn) Color(0xFF10B981) else appTheme.textPrimary
                    )
                    Text(
                        text = if (zLibLoggedIn) zLibAccountLabel.ifBlank { "搜索默认走 Z-Library" }
                        else "登录后推荐页与顶栏搜索自动默认走 Z-Library",
                        fontSize = 11.5.sp,
                        color = Color.Gray,
                        maxLines = 2
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (zLibLoggedIn) {
                        Text(
                            text = "退出",
                            fontSize = 12.sp,
                            color = Color(0xFFDC2626),
                            modifier = Modifier
                                .clip(Capsule())
                                .background(Color(0xFFDC2626).copy(alpha = if (isDark) 0.16f else 0.08f))
                                .clickable(onClick = onLogoutZLibrary)
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                    Text(
                        text = if (zLibLoggedIn) "打开" else "去登录",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        modifier = Modifier
                            .clip(Capsule())
                            .background(appTheme.accent)
                            .clickable(onClick = onOpenZLibrary)
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedRectangle(18.dp))
                .background(cardBg)
                .border(0.75.dp, cardBorder, RoundedRectangle(18.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("夸克网盘云备份", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = groupLabelColor)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("每日定时自动备份", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = appTheme.textPrimary)
                    Text(
                        text = if (prefs.lastAutoBackupDate.isNotBlank()) "上次自动备份：${prefs.lastAutoBackupDate}"
                        else "自动备份藏书列表与阅读进度",
                        fontSize = 11.5.sp,
                        color = Color.Gray
                    )
                }
                Switch(
                    checked = prefs.autoBackupEnabled,
                    onCheckedChange = {
                        onUpdateAutoBackupSchedule(it, prefs.autoBackupHour, prefs.autoBackupMinute)
                    },
                    colors = shuHuiSwitchColors()
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedRectangle(12.dp))
                    .background(if (isDark) Color.White.copy(alpha = 0.05f) else Color.Black.copy(alpha = 0.03f))
                    .clickable {
                        android.app.TimePickerDialog(
                            context,
                            { _, h, m -> onUpdateAutoBackupSchedule(true, h, m) },
                            prefs.autoBackupHour.coerceIn(0, 23),
                            prefs.autoBackupMinute.coerceIn(0, 59),
                            true
                        ).show()
                    }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("自动备份时间", fontSize = 13.5.sp, color = appTheme.textPrimary)
                Text(
                    text = "$backupTimeText ▾",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = appTheme.accent
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedRectangle(12.dp))
                    .background(if (isDark) Color.White.copy(alpha = 0.05f) else Color.Black.copy(alpha = 0.03f))
                    .clickable(onClick = onOpenQuarkDrive)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("打开夸克网盘管理 / 手动备份恢复", fontSize = 13.5.sp, color = appTheme.textPrimary)
                Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = Color.Gray)
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedRectangle(18.dp))
                .background(cardBg)
                .border(0.75.dp, cardBorder, RoundedRectangle(18.dp))
                .clickable(onClick = onOpenBookSources)
                .padding(horizontal = 14.dp, vertical = 13.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("搜书源导航", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = appTheme.textPrimary)
                Text("管理并直达 9 个已验证中英文书源", fontSize = 11.5.sp, color = Color.Gray)
            }
            Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = Color.Gray)
        }
    }
}

@Composable
private fun SettingsStatusPill(
    label: String,
    accent: Color,
    isDark: Boolean,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(Capsule())
            .background(accent.copy(alpha = if (isDark) 0.16f else 0.10f))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SettingsNavCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    summary: String,
    accent: Color,
    isDark: Boolean,
    onClick: () -> Unit
) {
    val cardShape = RoundedRectangle(18.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(if (isDark) Color.White.copy(alpha = 0.055f) else Color.Black.copy(alpha = 0.032f))
            .border(
                0.75.dp,
                if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f),
                cardShape
            )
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
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(19.dp)
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isDark) Color(0xFFF0F4FC) else Color(0xFF1A2232),
                    maxLines = 1
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = summary,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (isDark) Color(0xFFAABBD8) else Color(0xFF5A6780),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = subtitle,
                fontSize = 11.5.sp,
                color = Color.Gray,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = Color.Gray)
    }
}

@Composable
private fun ThemeSwatchCard(
    preset: AppThemePreset,
    selected: Boolean,
    isDarkUi: Boolean,
    onClick: () -> Unit
) {
    val cardShape = RoundedRectangle(16.dp)
    val borderColor = if (selected) preset.accent else if (isDarkUi) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.08f)
    Column(
        modifier = Modifier
            .width(126.dp)
            .clip(cardShape)
            .background(
                if (selected) preset.accent.copy(alpha = if (isDarkUi) 0.18f else 0.10f)
                else if (isDarkUi) Color.White.copy(alpha = 0.05f) else Color.Black.copy(alpha = 0.03f)
            )
            .border(if (selected) 1.5.dp else 0.8.dp, borderColor, cardShape)
            .clickable(onClick = onClick)
            .padding(11.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(preset.bgTop)
                    .border(1.dp, Color.Gray.copy(alpha = 0.35f), CircleShape)
            )
            Box(
                modifier = Modifier
                    .size(14.dp)
                    .clip(CircleShape)
                    .background(preset.accent)
            )
        }
        Text(
            text = preset.name,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            color = if (isDarkUi) Color(0xFFF0F4FC) else Color(0xFF1A2232),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = preset.subtitle,
            fontSize = 10.5.sp,
            lineHeight = 14.sp,
            color = if (isDarkUi) Color(0xFF93A3BE) else Color(0xFF667388),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
