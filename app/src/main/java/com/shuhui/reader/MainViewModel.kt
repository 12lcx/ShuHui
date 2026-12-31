package com.shuhui.reader

import android.app.Application
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.shuhui.reader.core.ai.AiService
import com.shuhui.reader.core.ai.LocalOfflineTranslateManager
import com.shuhui.reader.core.ai.OfflineTranslateUiState
import com.shuhui.reader.core.model.*
import com.shuhui.reader.core.network.DiscoverAndQuarkService
import com.shuhui.reader.core.parser.EbookParserEngine
import com.shuhui.reader.core.store.ShuHuiStorage
import com.shuhui.reader.core.tts.TtsController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.UUID

data class ShuHuiAppUiState(
    val selectedTab: MainTab = MainTab.SHELF,
    val books: List<BookItem> = emptyList(),
    val marks: List<BookmarkEntry> = emptyList(),
    val days: Map<String, DailyStudyStat> = emptyMap(),
    val awards: Map<String, AwardBadge> = emptyMap(),
    val rankAi: Map<String, RankZeroSpoilerGuide> = emptyMap(),
    val aiConfig: AiConfig = AiConfig(),
    val prefs: ReaderPrefs = ReaderPrefs(),
    val sort: ShelfSort = ShelfSort.RECENT,
    val isListView: Boolean = false,
    val isShelfExpanded: Boolean = false,
    val searchHistory: List<String> = emptyList(),
    val quarkCookie: String = "",

    // 阅读器打开态
    val activeReadingBookId: String? = null,
    val volumeTurnSignal: Int = 0,

    // 书籍详情与粒子消散态
    val detailBookId: String? = null,
    val dissolvingBookId: String? = null,

    // 找书榜单态
    val rankSource: String = "微信读书",
    val rankCategory: String = "飙升",
    val rankings: List<RankBookEntry> = emptyList(),
    val isLoadingRank: Boolean = false,
    val selectedRankEntry: RankBookEntry? = null,
    val isLoadingRankGuide: Boolean = false,
    val rankGuideError: String? = null,

    // 安妮的图书馆 & 夸克网盘抽屉
    val annasBrowserOpen: Boolean = false,
    val annasInitialQuery: String = "",
    val annasInitialSource: String = "annas",
    val annasAutoFallback: Boolean = false,
    val quarkDriveOpen: Boolean = false,
    val quarkSyncing: Boolean = false,
    val quarkSyncStatus: String? = null,

    // AI 梳理面板态
    val aiPanelOpen: Boolean = false,
    val aiPanelIsBookLevel: Boolean = false,
    val aiPanelBookId: String? = null,
    val aiPanelChapterIndex: Int = 0,
    val aiPanelRecord: AiSummaryRecord? = null,
    val aiPanelLoading: Boolean = false,
    val aiPanelLoadingDetails: Boolean = false,
    val aiPanelError: String? = null,
    val aiFollowUpHistory: List<ChatTurn> = emptyList(),
    val aiFollowUpStreaming: String = "",
    val aiFollowUpAsking: Boolean = false,
    val isAnyBackgroundAiGenerating: Boolean = false,
    val aiCacheVersionTick: Int = 0,

    // 快捷入口 & 新手引导 & 后台完成轻提示条
    val crossBookSheetOpen: Boolean = false,
    val aiSetupGuideOpen: Boolean = false,
    val pendingAiReadyBanner: PendingAiReadyBanner? = null,

    // 段落 AI 解读态
    val paraAiOpen: Boolean = false,
    val paraAiBookId: String? = null,
    val paraAiChapterTitle: String = "",
    val paraAiSelectedText: String = "",
    val paraAiBeforeCtx: String = "",
    val paraAiAfterCtx: String = "",
    val paraAiHistory: List<ChatTurn> = emptyList(),
    val paraAiStreaming: String = "",
    val paraAiLoading: Boolean = false,
    val paraAiError: String? = null,

    // AI 设置与通用设置抽屉
    val aiSettingsOpen: Boolean = false,
    val aiTestStatus: String? = null,
    val aiTesting: Boolean = false,
    val generalSettingsOpen: Boolean = false,

    // 阅读器划词 / 选段翻译面板态（支持本地离线 Hy-MT3 1.8B 与云端双通道切换）
    val translateOpen: Boolean = false,
    val translateSourceText: String = "",
    val translateTargetLang: String = "简体中文",
    val translateResultText: String = "",
    val translateEngineLabel: String = "",
    val translateLoading: Boolean = false,
    val translateError: String? = null,

    // 找书页 AI 对话荐书态（含跨会话记忆、避雷书名与画像排除）
    val aiRecoHistory: List<ChatTurn> = emptyList(),
    val aiRecoDismissedTitles: List<String> = emptyList(),
    val aiRecoExcludedBookIds: List<String> = emptyList(),
    val aiRecoStreaming: String = "",
    val aiRecoLoading: Boolean = false,
    val aiRecoError: String? = null,

    // 网文书源与发现榜状态（默认空，不混入微信读书）
    val webNovelSources: List<com.shuhui.reader.core.webnovel.WebNovelSource> = emptyList(),
    val webNovelActiveSourceId: String? = null,
    val webNovelActiveExploreTitle: String? = null,
    val webNovelResults: List<com.shuhui.reader.core.webnovel.WebNovelSearchResult> = emptyList(),
    val webNovelSearching: Boolean = false,
    val webNovelSourceManagerOpen: Boolean = false,
    val webNovelChecking: Boolean = false,
    val webNovelCheckDone: Int = 0,
    val webNovelCheckTotal: Int = 0,
    val webNovelCheckOkCount: Int = 0,
    val webNovelUpdatingBookId: String? = null,

    // 用户 Bug 收集与崩溃诊断中心
    val bugReportOpen: Boolean = false,
    val crashLogs: List<com.shuhui.reader.core.diagnostics.CrashLogRecord> = emptyList(),
    val savedBugFeedbacks: List<com.shuhui.reader.core.diagnostics.SavedBugFeedback> = emptyList(),
    val hasUnreadCrash: Boolean = false,

    // 分级提示条（高级别在时长内不被低级别覆盖）
    val activeToast: ToastMessage? = null
)

@Immutable
data class PendingAiReadyBanner(
    val id: Long,
    val label: String,
    val isParagraph: Boolean,
    val bookId: String,
    val chapterIndex: Int = 0,
    val chapterTitle: String = "",
    val selectedText: String = "",
    val beforeCtx: String = "",
    val afterCtx: String = ""
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    val storage = ShuHuiStorage(application)
    val crossBookSearchIndex = com.shuhui.reader.core.store.CrossBookSearchIndex(application)
    val parser = EbookParserEngine(application, storage)
    val discoverService = DiscoverAndQuarkService(application)
    val zLibService = com.shuhui.reader.core.network.ZLibraryEapiService()
    val aiService = AiService()

    data class MetaEnrichUiState(
        val bookId: String? = null,
        val isLoading: Boolean = false,
        val candidates: List<DiscoverAndQuarkService.BookMetadataMatch> = emptyList(),
        val errorMessage: String? = null
    )

    private val zLibPrefs = application.getSharedPreferences("shuhui_zlib", android.content.Context.MODE_PRIVATE)
    private val crossBookHistoryPrefs = application.getSharedPreferences("shuhui_crossbook_history", android.content.Context.MODE_PRIVATE)
    private val _zLibSheetOpen = MutableStateFlow(false)
    val zLibSheetOpen: StateFlow<Boolean> = _zLibSheetOpen.asStateFlow()
    private val _zLibLaunchQuery = MutableStateFlow("")
    val zLibLaunchQuery: StateFlow<String> = _zLibLaunchQuery.asStateFlow()
    private val _zLibLaunchSeq = MutableStateFlow(0)
    val zLibLaunchSeq: StateFlow<Int> = _zLibLaunchSeq.asStateFlow()
    private val _zLibSession = MutableStateFlow(
        com.shuhui.reader.core.network.ZLibSession(
            domain = zLibPrefs.getString("domain", DiscoverAndQuarkService.ZLIBRARY_URL.trimEnd('/')).orEmpty()
                .ifBlank { DiscoverAndQuarkService.ZLIBRARY_URL.trimEnd('/') },
            userId = zLibPrefs.getString("userId", "").orEmpty(),
            userKey = zLibPrefs.getString("userKey", "").orEmpty(),
            email = zLibPrefs.getString("email", "").orEmpty(),
            name = zLibPrefs.getString("name", "").orEmpty(),
            dailyAllowed = zLibPrefs.getInt("dailyAllowed", -1),
            dailyRemaining = zLibPrefs.getInt("dailyRemaining", -1)
        )
    )
    val zLibSession: StateFlow<com.shuhui.reader.core.network.ZLibSession> = _zLibSession.asStateFlow()
    private val _metaEnrichState = MutableStateFlow(MetaEnrichUiState())
    val metaEnrichState: StateFlow<MetaEnrichUiState> = _metaEnrichState.asStateFlow()

    fun openZLibrarySheet(initialQuery: String = "") {
        val clean = initialQuery.trim()
        if (clean.isNotEmpty()) {
            _zLibLaunchQuery.value = clean
            _zLibLaunchSeq.value += 1
        }
        _zLibSheetOpen.value = true
    }

    /** 根据 Z-Library 登录态智能路由搜书：已登录自动切至 Z-Library 原生书库，未登录走小明同学书库 */
    fun searchBookSmart(query: String) {
        if (_zLibSession.value.isLoggedIn) {
            openZLibrarySheet(query)
        } else {
            openAnnasBrowser(query, "xmtx", true)
        }
    }

    fun closeZLibrarySheet() {
        _zLibSheetOpen.value = false
    }

    fun updateZLibSession(session: com.shuhui.reader.core.network.ZLibSession) {
        _zLibSession.value = session
        zLibPrefs.edit()
            .putString("domain", session.domain)
            .putString("userId", session.userId)
            .putString("userKey", session.userKey)
            .putString("email", session.email)
            .putString("name", session.name)
            .putInt("dailyAllowed", session.dailyAllowed)
            .putInt("dailyRemaining", session.dailyRemaining)
            .apply()
    }

    fun logoutZLib() {
        val domain = _zLibSession.value.domain
        updateZLibSession(com.shuhui.reader.core.network.ZLibSession(domain = domain))
        showToast("已退出 Z-Library 账号", ToastLevel.INFO)
    }

    fun downloadZLibBookToShelf(entry: com.shuhui.reader.core.network.ZLibBookEntry) {
        val sess = _zLibSession.value
        if (!sess.isLoggedIn) {
            showToast("请先登录 Z-Library 账号", ToastLevel.WARN)
            return
        }
        showToast("正在从 Z-Library 下载《${entry.title}》…", ToastLevel.INFO)
        viewModelScope.launch(Dispatchers.IO) {
            val tmp = storage.tempFile("zlib_${entry.id}")
            val dl = zLibService.downloadBookToFile(sess, entry, tmp)
            dl.onSuccess { file ->
                val outcome = parser.importLocalFile(file, entry.suggestedFileName, currentShaMap())
                runCatching { file.delete() }
                withContext(Dispatchers.Main) {
                    when (outcome) {
                        is EbookParserEngine.ImportOutcome.Success -> {
                            appendImportedBook(outcome.book)
                            showToast("已入库书架：《${outcome.book.title}》", ToastLevel.SUCCESS)
                            viewModelScope.launch {
                                zLibService.fetchProfile(_zLibSession.value).onSuccess { updateZLibSession(it) }
                            }
                        }
                        is EbookParserEngine.ImportOutcome.Duplicate -> {
                            showToast("书架中已存在：《${outcome.existingTitle}》", ToastLevel.INFO)
                        }
                        is EbookParserEngine.ImportOutcome.Error -> {
                            showToast("解析失败：${outcome.reason}", ToastLevel.ERROR)
                        }
                    }
                }
            }.onFailure { err ->
                runCatching { tmp.delete() }
                withContext(Dispatchers.Main) {
                    showToast("下载失败：${err.message ?: "请检查网络或额度"}", ToastLevel.ERROR)
                }
            }
        }
    }

    fun startMetadataEnrich(bookId: String) {
        val target = _uiState.value.books.firstOrNull { it.id == bookId } ?: return
        _metaEnrichState.value = MetaEnrichUiState(bookId = bookId, isLoading = true)
        viewModelScope.launch(Dispatchers.IO) {
            val list = discoverService.fetchBookMetadataCandidates(target.title, target.author)
            withContext(Dispatchers.Main) {
                if (_metaEnrichState.value.bookId == bookId) {
                    _metaEnrichState.value = MetaEnrichUiState(
                        bookId = bookId,
                        isLoading = false,
                        candidates = list,
                        errorMessage = if (list.isEmpty()) "未在豆瓣 / Open Library / Google Books 找到匹配条目" else null
                    )
                }
            }
        }
    }

    fun closeMetadataEnrich() {
        _metaEnrichState.value = MetaEnrichUiState()
    }

    fun applyMetadataEnrich(
        match: DiscoverAndQuarkService.BookMetadataMatch,
        applyCover: Boolean,
        applyTitle: Boolean,
        applyAuthor: Boolean
    ) {
        val bookId = _metaEnrichState.value.bookId ?: return
        if (!applyCover && !applyTitle && !applyAuthor) {
            closeMetadataEnrich()
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            var newCoverPath: String? = null
            var newColor: Int? = null
            if (applyCover && match.coverUrl.isNotBlank()) {
                val bmp = discoverService.loadProxiedCoverBitmap(match.coverUrl)
                if (bmp != null) {
                    val out = storage.coverFile(bookId, "enriched_${System.currentTimeMillis()}")
                    FileOutputStream(out).use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 94, it) }
                    newCoverPath = out.absolutePath
                    newColor = parser.extractDominantCoverColor(out.absolutePath)
                }
            }
            withContext(Dispatchers.Main) {
                _uiState.update { s ->
                    s.copy(
                        books = s.books.map { b ->
                            if (b.id == bookId) {
                                b.copy(
                                    title = if (applyTitle && match.title.isNotBlank()) match.title else b.title,
                                    author = if (applyAuthor && match.author.isNotBlank()) match.author else b.author,
                                    coverImagePath = newCoverPath ?: b.coverImagePath,
                                    customCoverColorArgb = newColor ?: b.customCoverColorArgb
                                )
                            } else b
                        }
                    )
                }
                persistCurrentState()
                closeMetadataEnrich()
                showToast("已应用 ${match.source} 元数据", ToastLevel.SUCCESS)
            }
        }
    }
    val offlineTranslateManager = LocalOfflineTranslateManager(application)
    val offlineTranslateState: StateFlow<OfflineTranslateUiState> = offlineTranslateManager.state
    val offlineTtsManager = com.shuhui.reader.core.tts.SherpaOnnxTtsManager(application)
    val offlineTtsState: StateFlow<com.shuhui.reader.core.tts.OfflineTtsUiState> = offlineTtsManager.state
    val ttsController = TtsController(
        context = application,
        scope = viewModelScope,
        sherpaManager = offlineTtsManager,
        engineModeProvider = { _uiState.value.prefs.ttsEngineMode },
        edgeVoiceIdProvider = { _uiState.value.prefs.edgeTtsVoiceId },
        useSherpaProvider = { _uiState.value.prefs.offlineTtsEnabled },
        speakerIdProvider = { _uiState.value.prefs.offlineTtsSpeakerId },
        onError = { errMsg -> showToast(errMsg, ToastLevel.WARN) }
    )

    private val _uiState = MutableStateFlow(ShuHuiAppUiState())
    val uiState: StateFlow<ShuHuiAppUiState> = _uiState.asStateFlow()

    private var toastJob: Job? = null
    private var persistJob: Job? = null
    private var currentToastExpiresAt = 0L
    private var currentToastPriority = 0

    // 内存章节正文 LRU 缓存（避免翻章/预读邻章时在主线程重复 RandomAccessFile 读盘）
    private val chapterTextCache = android.util.LruCache<String, String>(16)

    // 新书入库每 1.2s 串行生成全书导图队列（规格 4.4）
    private val bookMindMapPrefetchQueue = Channel<String>(Channel.UNLIMITED)

    private data class ProgressBackupItem(
        val sha256: String,
        val title: String,
        val author: String,
        val currentChapter: Int,
        val currentPageInChapter: Int,
        val scrollCharOffset: Int,
        val progress: Float,
        val totalReadMinutes: Int,
        val lastReadAt: Long,
        val coverBase64: String = ""
    )
    private data class BookmarkBackupItem(
        val bookTitle: String,
        val chapterIndex: Int,
        val chapterTitle: String,
        val pageIndex: Int,
        val quoteText: String,
        val isExcerpt: Boolean,
        val isAiNote: Boolean,
        val noteTitle: String,
        val createdAt: Long
    )
    private val pendingProgressBackups = mutableListOf<ProgressBackupItem>()
    private val pendingBookmarkBackups = mutableListOf<BookmarkBackupItem>()

    init {
        com.shuhui.reader.core.diagnostics.BugReportManager.install(application)
        com.shuhui.reader.core.webnovel.WebNovelSourceEngine.init(application)
        viewModelScope.launch(Dispatchers.IO) {
            val loaded = runCatching { storage.loadAppState() }
                .getOrDefault(ShuHuiStorage.PersistedAppState())
            val initialBooks = if (!loaded.seededDefaults && loaded.books.isEmpty()) {
                runCatching { storage.seedStarterBooksIfEmpty() }.getOrDefault(emptyList())
            } else {
                loaded.books
            }
            val recoMemory = runCatching { storage.loadAiRecoMemory() }.getOrDefault(AiRecoMemory())
            val loadedWebSources = runCatching { sortWebNovelSources(storage.loadWebNovelSources()) }.getOrDefault(emptyList())
            val loadedCrashes = runCatching { com.shuhui.reader.core.diagnostics.BugReportManager.loadCrashLogs(application) }.getOrDefault(emptyList())
            val loadedFeedbacks = runCatching { com.shuhui.reader.core.diagnostics.BugReportManager.loadSavedFeedbacks(application) }.getOrDefault(emptyList())
            val unreadCrash = runCatching { com.shuhui.reader.core.diagnostics.BugReportManager.hasUnreadCrash(application) }.getOrDefault(false)

            withContext(Dispatchers.Main) {
                _uiState.update { cur ->
                    cur.copy(
                        books = if (cur.books.isEmpty()) initialBooks else (cur.books + initialBooks).distinctBy { it.sha256 },
                        marks = loaded.marks,
                        days = loaded.days,
                        awards = loaded.awards,
                        rankAi = loaded.rankAi,
                        aiConfig = loaded.ai,
                        prefs = loaded.prefs,
                        sort = loaded.sort,
                        isListView = loaded.isListView,
                        isShelfExpanded = loaded.isShelfExpanded,
                        searchHistory = loaded.searchHistory,
                        quarkCookie = loaded.quarkCookie,
                        aiRecoHistory = recoMemory.history,
                        aiRecoDismissedTitles = recoMemory.dismissedTitles,
                        aiRecoExcludedBookIds = recoMemory.excludedProfileBookIds,
                        webNovelSources = loadedWebSources,
                        crashLogs = loadedCrashes,
                        savedBugFeedbacks = loadedFeedbacks,
                        hasUnreadCrash = unreadCrash
                    )
                }
                if (unreadCrash && loadedCrashes.isNotEmpty()) {
                    showToast("检测到上次异常退出，可在 设置 → 问题反馈 导出日志", ToastLevel.WARN)
                }
                if (!loaded.seededDefaults) {
                    persistCurrentState()
                }
                if (loaded.prefs.offlineTranslateEnabled) {
                    offlineTranslateManager.enableAndPrepare()
                }
                if (loaded.prefs.offlineTtsEnabled) {
                    offlineTtsManager.enableAndPrepare()
                }
                if (loaded.prefs.autoBackupEnabled) {
                    com.shuhui.reader.core.network.QuarkAutoBackupScheduler.scheduleNext(
                        getApplication(),
                        loaded.prefs.autoBackupHour,
                        loaded.prefs.autoBackupMinute
                    )
                }
                loadRankings("微信读书", "飙升")
            }
            // 若今天已过定时备份时间且尚未备份（如系统省电延迟了闹钟），启动后后台静默补备一次
            val today = com.shuhui.reader.core.network.QuarkAutoBackupScheduler.todayKey()
            if (loaded.prefs.autoBackupEnabled &&
                loaded.quarkCookie.isNotBlank() &&
                initialBooks.isNotEmpty() &&
                loaded.prefs.lastAutoBackupDate != today &&
                com.shuhui.reader.core.network.QuarkAutoBackupScheduler.isPastTodaySchedule(
                    loaded.prefs.autoBackupHour,
                    loaded.prefs.autoBackupMinute
                )
            ) {
                com.shuhui.reader.core.network.QuarkAutoBackupScheduler.performHeadlessBackup(getApplication())
                    .onSuccess { count ->
                        if (count > 0) {
                            withContext(Dispatchers.Main) {
                                _uiState.update { cur ->
                                    cur.copy(
                                        prefs = cur.prefs.copy(lastAutoBackupDate = today),
                                        quarkSyncStatus = "✓ 今日自动备份完成（$count 本书已存入「书荟」）"
                                    )
                                }
                            }
                        }
                    }
            }
        }

        // 启动新书全书导图串行后台预生成消费者（每 1.2 秒串行处理）
        startBookMindMapPrefetchWorker()
    }

    override fun onCleared() {
        persistJob?.cancel()
        persistNow()
        ttsController.shutdown()
        offlineTtsManager.releaseOnDestroy()
        offlineTranslateManager.releaseOnDestroy()
        super.onCleared()
    }

    // ==================== 规格 1.5 分级提示条（高级别在有效时长内绝不被低级别覆盖） ====================

    fun showToast(text: String, level: ToastLevel = ToastLevel.INFO) {
        if (level == ToastLevel.ERROR || level == ToastLevel.WARN) {
            com.shuhui.reader.core.diagnostics.BugReportManager.recordEvent(level.name, text)
        }
        val now = System.currentTimeMillis()
        if (_uiState.value.activeToast != null &&
            now < currentToastExpiresAt &&
            level.priority < currentToastPriority
        ) {
            return
        }
        toastJob?.cancel()
        val msg = ToastMessage(id = now, text = text, level = level)
        currentToastPriority = level.priority
        currentToastExpiresAt = now + level.durationMs
        _uiState.update { it.copy(activeToast = msg) }
        toastJob = viewModelScope.launch {
            delay(level.durationMs)
            _uiState.update { state ->
                if (state.activeToast?.id == msg.id) state.copy(activeToast = null) else state
            }
            currentToastPriority = 0
        }
    }

    // ==================== 导航与视图控制 ====================

    fun selectTab(tab: MainTab) {
        _uiState.update { it.copy(selectedTab = tab) }
    }

    fun toggleShelfExpanded() {
        _uiState.update { it.copy(isShelfExpanded = !it.isShelfExpanded) }
        persistCurrentState()
    }

    fun toggleListView() {
        _uiState.update { it.copy(isListView = !it.isListView) }
        persistCurrentState()
    }

    fun updateSort(sort: ShelfSort) {
        _uiState.update { it.copy(sort = sort) }
        persistCurrentState()
    }

    fun updatePrefs(newPrefs: ReaderPrefs) {
        _uiState.update { it.copy(prefs = newPrefs) }
        persistCurrentState()
    }

    fun setGeneralSettingsOpen(open: Boolean) {
        _uiState.update { it.copy(generalSettingsOpen = open) }
    }

    // ==================== 用户 Bug 收集与崩溃诊断面板 ====================

    fun openBugReportSheet() {
        val app = getApplication<Application>()
        com.shuhui.reader.core.diagnostics.BugReportManager.markCrashRead(app)
        _uiState.update { it.copy(bugReportOpen = true, hasUnreadCrash = false) }
        refreshBugReportData()
    }

    fun closeBugReportSheet() {
        _uiState.update { it.copy(bugReportOpen = false) }
    }

    fun refreshBugReportData() {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val crashes = com.shuhui.reader.core.diagnostics.BugReportManager.loadCrashLogs(app)
            val feedbacks = com.shuhui.reader.core.diagnostics.BugReportManager.loadSavedFeedbacks(app)
            _uiState.update { it.copy(crashLogs = crashes, savedBugFeedbacks = feedbacks) }
        }
    }

    fun clearCrashLogs() {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            com.shuhui.reader.core.diagnostics.BugReportManager.clearCrashLogs(app)
            _uiState.update { it.copy(crashLogs = emptyList(), hasUnreadCrash = false) }
        }
        showToast("已清空崩溃日志记录", ToastLevel.INFO)
    }

    fun buildBugReportContextSummary(): String {
        val s = _uiState.value
        val activeBook = s.books.firstOrNull { it.id == s.activeReadingBookId }
        return buildString {
            appendLine("书架藏书: ${s.books.size} 本 · 书签笔记: ${s.marks.size} 条")
            appendLine("当前页面: ${s.selectedTab.label}${if (activeBook != null) "（阅读中: 《${activeBook.title}》第 ${activeBook.currentChapter + 1}/${activeBook.chapters.size} 章）" else ""}")
            appendLine("AI 模式: ${s.aiConfig.channelMode} (${s.aiConfig.presetId}) · TTS: ${s.prefs.ttsEngineMode.label}")
            append("网文书源: ${s.webNovelSources.size} 个（启用 ${s.webNovelSources.count { it.enabled }} 个）")
        }
    }

    // ==================== 书籍打开、进度、书签、编辑与粒子消散删除 ====================

    @androidx.compose.runtime.Immutable
    data class RecapUiState(
        val visible: Boolean = false,
        val promptOnly: Boolean = false,
        val bookId: String? = null,
        val isLoading: Boolean = false,
        val text: String? = null,
        val error: String? = null
    )

    private val _recapState = MutableStateFlow(RecapUiState())
    val recapState: StateFlow<RecapUiState> = _recapState.asStateFlow()

    private val _bilingualTranslations = MutableStateFlow<Map<String, String>>(emptyMap())
    val bilingualTranslations: StateFlow<Map<String, String>> = _bilingualTranslations.asStateFlow()

    private val _isTranslatingBilingual = MutableStateFlow(false)
    val isTranslatingBilingual: StateFlow<Boolean> = _isTranslatingBilingual.asStateFlow()

    private val _bookGlossary = MutableStateFlow<List<GlossaryTerm>>(emptyList())
    val bookGlossary: StateFlow<List<GlossaryTerm>> = _bookGlossary.asStateFlow()

    private val _isExtractingGlossary = MutableStateFlow(false)
    val isExtractingGlossary: StateFlow<Boolean> = _isExtractingGlossary.asStateFlow()

    // (seq, chapterIndex, paragraphIndex) — 供 AI 引用直跳 & 今日回顾旧划线跳转使用
    private val _readerJumpSignal = MutableStateFlow<Triple<Int, Int, Int>?>(null)
    val readerJumpSignal: StateFlow<Triple<Int, Int, Int>?> = _readerJumpSignal.asStateFlow()
    private var readerJumpSeq = 0
    private var recapJob: Job? = null
    private var rankGuidePrefetchJob: Job? = null
    private var aiPanelJob: Job? = null
    private var aiFollowUpJob: Job? = null
    private var paraAiJob: Job? = null
    private var aiRecoJob: Job? = null
    private var translateJob: Job? = null
    private var webNovelSearchJob: Job? = null
    private var webNovelExploreJob: Job? = null
    private val inFlightNextChapterKeys: MutableSet<String> =
        java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap())
    private var bilingualJob: Job? = null
    private val inFlightBilingualKeys: MutableSet<String> =
        java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap())

    fun openBookReader(book: BookItem) {
        openBookReaderAt(book, null, null)
    }

    fun openBookReaderAt(book: BookItem, targetChapter: Int?, targetParagraph: Int?) {
        val now = System.currentTimeMillis()
        val prevLastRead = book.lastReadAt
        val effectiveChapter = targetChapter?.coerceIn(0, (book.chapters.size - 1).coerceAtLeast(0)) ?: book.currentChapter
        _uiState.update { s ->
            val updated = s.books.map {
                if (it.id == book.id) it.copy(
                    lastReadAt = now,
                    currentChapter = effectiveChapter,
                    currentPageInChapter = if (targetChapter != null) 0 else it.currentPageInChapter
                ) else it
            }
            s.copy(books = updated, activeReadingBookId = book.id)
        }
        if (targetChapter != null && targetParagraph != null) {
            readerJumpSeq += 1
            _readerJumpSignal.value = Triple(readerJumpSeq, effectiveChapter, targetParagraph.coerceAtLeast(0))
        }
        // 加载本书术语表与已缓存双语译文
        viewModelScope.launch(Dispatchers.IO) {
            val loadedGlossary = storage.loadBookGlossary(book.id)
            val loadedTrans = storage.loadBookTranslations(book.id)
            _bookGlossary.value = loadedGlossary
            _bilingualTranslations.value = loadedTrans
        }
        // 隔天（或间隔 >= 6 小时）重开且已有阅读进度时，先显示轻巧的引导浮条，用户点击后再调用 API 生成
        val elapsedMs = now - prevLastRead
        val shouldAutoRecap = _uiState.value.aiConfig.autoRecapOnReopen &&
            !book.isFixedLayout &&
            (book.currentChapter > 0 || book.currentPageInChapter > 1) &&
            prevLastRead > 0L &&
            elapsedMs >= 6L * 3600_000L
        if (shouldAutoRecap) {
            _recapState.value = RecapUiState(visible = true, promptOnly = true, bookId = book.id)
        } else {
            _recapState.value = RecapUiState()
        }
        persistCurrentState()
    }

    fun requestNoSpoilerRecap(bookId: String, currentChapterIdx: Int, forceRefresh: Boolean = false) {
        val book = _uiState.value.books.firstOrNull { it.id == bookId } ?: return
        if (book.isFixedLayout) {
            showToast("固定版面书籍暂不支持文本前情提要", ToastLevel.INFO)
            return
        }
        recapJob?.cancel()
        if (!forceRefresh) {
            val cached = storage.loadBookRecapCache(bookId, currentChapterIdx)
            if (!cached.isNullOrBlank()) {
                _recapState.value = RecapUiState(visible = true, promptOnly = false, bookId = bookId, isLoading = false, text = cached)
                return
            }
        }
        if (!ensureAiConfiguredOrGuide()) return
        _recapState.value = RecapUiState(visible = true, promptOnly = false, bookId = bookId, isLoading = true)
        recapJob = viewModelScope.launch {
            runCatching {
                val excerpt = buildRecapExcerpt(book, currentChapterIdx)
                val chTitle = book.chapters.getOrNull(currentChapterIdx)?.title ?: "第 ${currentChapterIdx + 1} 章"
                aiService.generateNoSpoilerRecap(
                    config = _uiState.value.aiConfig,
                    bookTitle = book.title,
                    author = book.author,
                    currentChapterTitle = chTitle,
                    readSoFarExcerpt = excerpt
                )
            }.onSuccess { recap ->
                storage.saveBookRecapCache(bookId, currentChapterIdx, recap)
                _recapState.value = RecapUiState(visible = true, promptOnly = false, bookId = bookId, isLoading = false, text = recap)
            }.onFailure { err ->
                if (err is kotlinx.coroutines.CancellationException) return@onFailure
                _recapState.value = RecapUiState(
                    visible = true,
                    promptOnly = false,
                    bookId = bookId,
                    isLoading = false,
                    error = "前情提要生成失败：${err.message?.take(48) ?: "请稍后重试"}"
                )
            }
        }
    }

    private suspend fun buildRecapExcerpt(book: BookItem, currentChapterIdx: Int): String = withContext(Dispatchers.IO) {
        val sb = StringBuilder()
        val startCh = (currentChapterIdx - 2).coerceAtLeast(0)
        for (ch in startCh..currentChapterIdx.coerceAtMost(book.chapters.lastIndex)) {
            val chTitle = book.chapters.getOrNull(ch)?.title ?: "第 ${ch + 1} 章"
            val raw = readChapterText(book.id, ch)
            val clean = com.shuhui.reader.core.reader.ReadingIrParser.parseChapter(raw)
                .joinToString("\n") { it.text }
            sb.appendLine("【$chTitle】")
            sb.appendLine(clean.take(1200))
            sb.appendLine()
        }
        sb.toString()
    }

    private fun isOnWifi(): Boolean {
        val cm = getApplication<Application>().getSystemService(android.content.Context.CONNECTIVITY_SERVICE)
            as? android.net.ConnectivityManager ?: return true
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)
    }

    private fun canRunSilentPrefetch(cfg: AiConfig): Boolean {
        if (!cfg.prefetchEnabled) return false
        if (cfg.prefetchWifiOnly && !isOnWifi()) return false
        return aiService.hasUsableChannel(cfg)
    }

    private fun ensureAiConfiguredOrGuide(): Boolean {
        if (aiService.hasUsableChannel(_uiState.value.aiConfig)) return true
        _uiState.update { it.copy(aiSetupGuideOpen = true) }
        return false
    }

    fun dismissAiSetupGuide() {
        _uiState.update { it.copy(aiSetupGuideOpen = false) }
    }

    fun setCrossBookSheetOpen(open: Boolean) {
        _uiState.update { it.copy(crossBookSheetOpen = open) }
        if (open) {
            // 打开弹窗即在后台静默预热 SQLite FTS5 增量索引，提问时 10ms 级秒出
            val snapshotBooks = _uiState.value.books
            viewModelScope.launch(Dispatchers.IO) {
                runCatching { crossBookSearchIndex.ensureBodyIndexed(snapshotBooks, storage) }
            }
        }
    }

    fun dismissPendingAiReadyBanner() {
        _uiState.update { it.copy(pendingAiReadyBanner = null) }
    }

    fun openPendingAiReadyBanner() {
        val banner = _uiState.value.pendingAiReadyBanner ?: return
        _uiState.update { it.copy(pendingAiReadyBanner = null) }
        if (banner.isParagraph) {
            openParagraphAi(banner.bookId, banner.chapterTitle, banner.selectedText, banner.beforeCtx, banner.afterCtx)
        } else {
            openChapterAiPanel(banner.bookId, banner.chapterIndex)
        }
    }

    private fun postAiReadyBanner(banner: PendingAiReadyBanner) {
        _uiState.update { it.copy(pendingAiReadyBanner = banner) }
        viewModelScope.launch {
            delay(8500L)
            _uiState.update { cur ->
                if (cur.pendingAiReadyBanner?.id == banner.id) cur.copy(pendingAiReadyBanner = null) else cur
            }
        }
    }

    fun moveAiPanelToBackground() {
        _uiState.update { it.copy(aiPanelOpen = false) }
        showToast("已转入后台梳理，完成后顶部轻提示通知你", ToastLevel.INFO)
    }

    fun moveParagraphAiToBackground() {
        _uiState.update { it.copy(paraAiOpen = false) }
        showToast("小荟正在后台品读，完成后顶部轻提示通知你", ToastLevel.INFO)
    }

    private fun prefetchRecapOnExitIfNeeded(book: BookItem, currentChapterIdx: Int) {
        val cfg = _uiState.value.aiConfig
        if (!canRunSilentPrefetch(cfg) || !cfg.prefetchRecapOnExit) return
        if (book.isFixedLayout || book.chapters.isEmpty()) return
        if (currentChapterIdx == 0 && book.currentPageInChapter <= 1) return
        val safeCh = currentChapterIdx.coerceIn(0, book.chapters.lastIndex)
        if (!storage.loadBookRecapCache(book.id, safeCh).isNullOrBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val excerpt = buildRecapExcerpt(book, safeCh)
                val chTitle = book.chapters.getOrNull(safeCh)?.title ?: "第 ${safeCh + 1} 章"
                val recap = aiService.generateNoSpoilerRecap(
                    config = _uiState.value.aiConfig,
                    bookTitle = book.title,
                    author = book.author,
                    currentChapterTitle = chTitle,
                    readSoFarExcerpt = excerpt
                )
                storage.saveBookRecapCache(book.id, safeCh, recap)
            }
        }
    }

    fun dismissNoSpoilerRecap() {
        recapJob?.cancel()
        _recapState.value = RecapUiState()
    }

    fun ensureBilingualForParagraphs(bookId: String, chapterIdx: Int, paragraphsByIndex: Map<Int, String>) {
        if (paragraphsByIndex.isEmpty()) return
        val existing = _bilingualTranslations.value
        val missing = LinkedHashMap<Int, String>()
        paragraphsByIndex.forEach { (pIdx, text) ->
            val key = "$chapterIdx:$pIdx"
            val clean = text.trim()
            if (clean.length >= 2 && existing[key].isNullOrBlank() && key !in inFlightBilingualKeys) {
                missing[pIdx] = clean
            }
        }
        if (missing.isEmpty()) return
        val book = _uiState.value.books.firstOrNull { it.id == bookId } ?: return
        missing.keys.forEach { inFlightBilingualKeys.add("$chapterIdx:$it") }
        _isTranslatingBilingual.value = true
        bilingualJob = viewModelScope.launch {
            try {
                val glossary = _bookGlossary.value
                val translatedMap = aiService.translateParagraphsWithGlossary(
                    config = _uiState.value.aiConfig,
                    bookTitle = book.title,
                    paragraphsByIndex = missing,
                    glossary = glossary
                )
                if (translatedMap.isNotEmpty()) {
                    val keyedUpdates = translatedMap.entries.associate { (pIdx, txt) -> "$chapterIdx:$pIdx" to txt }
                    withContext(Dispatchers.IO) {
                        storage.putBookTranslations(bookId, keyedUpdates)
                    }
                    _bilingualTranslations.value = _bilingualTranslations.value + keyedUpdates
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (err: Throwable) {
                showToast("双语翻译暂不可用：${err.message?.take(36) ?: "请稍后重试"}", ToastLevel.WARN)
            } finally {
                missing.keys.forEach { inFlightBilingualKeys.remove("$chapterIdx:$it") }
                if (inFlightBilingualKeys.isEmpty()) {
                    _isTranslatingBilingual.value = false
                }
            }
        }
    }

    fun addGlossaryTerm(bookId: String, term: GlossaryTerm) {
        val next = (_bookGlossary.value.filterNot { it.source.equals(term.source, ignoreCase = true) } + term)
        _bookGlossary.value = next
        viewModelScope.launch(Dispatchers.IO) { storage.saveBookGlossary(bookId, next) }
        showToast("已添加术语：${term.source} → ${term.target}", ToastLevel.SUCCESS)
    }

    fun deleteGlossaryTerm(bookId: String, term: GlossaryTerm) {
        val next = _bookGlossary.value.filterNot { it.source == term.source && it.target == term.target }
        _bookGlossary.value = next
        viewModelScope.launch(Dispatchers.IO) { storage.saveBookGlossary(bookId, next) }
    }

    fun extractGlossaryForChapter(bookId: String, chapterIdx: Int) {
        val book = _uiState.value.books.firstOrNull { it.id == bookId } ?: return
        _isExtractingGlossary.value = true
        viewModelScope.launch {
            runCatching {
                val excerpt = withContext(Dispatchers.IO) {
                    val raw = readChapterText(bookId, chapterIdx)
                    com.shuhui.reader.core.reader.ReadingIrParser.parseChapter(raw).joinToString("\n") { it.text }
                }
                aiService.extractGlossaryTerms(_uiState.value.aiConfig, book.title, excerpt)
            }.onSuccess { extracted ->
                if (extracted.isEmpty()) {
                    showToast("本章未识别到需要固定的专属术语", ToastLevel.INFO)
                } else {
                    val existing = _bookGlossary.value
                    val merged = LinkedHashMap<String, GlossaryTerm>()
                    existing.forEach { merged[it.source.lowercase()] = it }
                    extracted.forEach { merged.putIfAbsent(it.source.lowercase(), it) }
                    val finalList = merged.values.toList()
                    _bookGlossary.value = finalList
                    withContext(Dispatchers.IO) { storage.saveBookGlossary(bookId, finalList) }
                    showToast("已自动提取 ${extracted.size} 条本书术语", ToastLevel.SUCCESS)
                }
            }.onFailure { err ->
                showToast("术语提取失败：${err.message?.take(36) ?: "请重试"}", ToastLevel.WARN)
            }
            _isExtractingGlossary.value = false
        }
    }

    fun clearBilingualCache(bookId: String) {
        _bilingualTranslations.value = emptyMap()
        inFlightBilingualKeys.clear()
        viewModelScope.launch(Dispatchers.IO) { storage.clearBookTranslations(bookId) }
        showToast("已清空本书双语译文缓存（术语表已保留）", ToastLevel.SUCCESS)
    }

    fun jumpReaderToCitation(chapterIdx: Int?, paragraphIdx: Int) {
        val activeBookId = _uiState.value.activeReadingBookId ?: return
        val book = _uiState.value.books.firstOrNull { it.id == activeBookId } ?: return
        val targetCh = (chapterIdx ?: book.currentChapter).coerceIn(0, (book.chapters.size - 1).coerceAtLeast(0))
        closeParagraphAi()
        readerJumpSeq += 1
        _readerJumpSignal.value = Triple(readerJumpSeq, targetCh, paragraphIdx.coerceAtLeast(0))
    }

    fun consumeReaderJumpSignal() {
        _readerJumpSignal.value = null
    }

    fun closeBookReader() {
        val closingBookId = _uiState.value.activeReadingBookId
        val closingBook = closingBookId?.let { id -> _uiState.value.books.firstOrNull { it.id == id } }
        ttsController.stop()
        recapJob?.cancel()
        bilingualJob?.cancel()
        inFlightBilingualKeys.clear()
        _recapState.value = RecapUiState()
        _uiState.update { it.copy(activeReadingBookId = null) }
        persistCurrentState()
        if (closingBook != null) {
            prefetchRecapOnExitIfNeeded(closingBook, closingBook.currentChapter)
        }
    }

    fun dispatchVolumePageTurn(direction: Int): Boolean {
        val s = _uiState.value
        if (s.activeReadingBookId == null || !s.prefs.volumeKeyPaging) return false
        _uiState.update { it.copy(volumeTurnSignal = direction) }
        return true
    }

    fun consumeVolumeSignal() {
        _uiState.update { it.copy(volumeTurnSignal = 0) }
    }

    fun updateBookReadingProgress(bookId: String, chapterIdx: Int, pageIdx: Int, progress: Float) {
        _uiState.update { s ->
            val nextBooks = s.books.map { b ->
                if (b.id == bookId) {
                    b.copy(
                        currentChapter = chapterIdx,
                        currentPageInChapter = pageIdx,
                        progress = progress.coerceIn(0f, 1f),
                        lastReadAt = System.currentTimeMillis()
                    )
                } else b
            }
            s.copy(books = nextBooks)
        }
        persistCurrentState()
    }

    fun recordOneReadingMinute(bookId: String) {
        val todayKey = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Calendar.getInstance().time)
        _uiState.update { s ->
            val curDay = s.days[todayKey] ?: DailyStudyStat(todayKey, 0, 0)
            val nextDays = LinkedHashMap(s.days).apply {
                put(todayKey, curDay.copy(minutes = curDay.minutes + 1))
            }
            val nextBooks = s.books.map { b ->
                if (b.id == bookId) b.copy(totalReadMinutes = b.totalReadMinutes + 1) else b
            }
            val nextAwards = LinkedHashMap(s.awards)
            val todayMins = curDay.minutes + 1
            if (todayMins >= s.prefs.dailyGoalMinutes && !nextAwards.containsKey("goal_first")) {
                nextAwards["goal_first"] = AwardBadge("goal_first", "达成目标", "首次完成每日阅读目标", System.currentTimeMillis())
                showToast("🎉 恭喜达成今日阅读目标！", ToastLevel.SUCCESS)
            }
            s.copy(days = nextDays, books = nextBooks, awards = nextAwards)
        }
        persistCurrentState()
    }

    fun readChapterText(bookId: String, chapterIndex: Int): String {
        val cacheKey = "${bookId}_$chapterIndex"
        chapterTextCache.get(cacheKey)?.let { return it }
        val book = _uiState.value.books.firstOrNull { it.id == bookId } ?: return ""
        val ref = book.chapters.getOrNull(chapterIndex) ?: return ""
        val text = storage.readChapterText(bookId, ref.byteOffset, ref.byteLength)
        if (text.isNotEmpty()) chapterTextCache.put(cacheKey, text)
        return text
    }

    fun toggleBookmark(bookId: String, chapterIdx: Int, pageIdx: Int, preview: String) {
        val book = _uiState.value.books.firstOrNull { it.id == bookId } ?: return
        val chTitle = book.chapters.getOrNull(chapterIdx)?.title ?: "第 ${chapterIdx + 1} 章"
        val existing = _uiState.value.marks.firstOrNull {
            !it.isExcerpt && it.bookId == bookId && it.chapterIndex == chapterIdx && it.pageIndex == pageIdx
        }
        if (existing != null) {
            _uiState.update { s -> s.copy(marks = s.marks.filterNot { it.id == existing.id }) }
            showToast("已移除本页书签", ToastLevel.INFO)
        } else {
            val entry = BookmarkEntry(
                id = "bm_" + UUID.randomUUID().toString().take(8),
                bookId = bookId,
                chapterIndex = chapterIdx,
                chapterTitle = chTitle,
                pageIndex = pageIdx,
                quoteText = preview,
                isExcerpt = false,
                createdAt = System.currentTimeMillis()
            )
            _uiState.update { s -> s.copy(marks = listOf(entry) + s.marks) }
            showToast("已添加书签", ToastLevel.SUCCESS)
        }
        persistCurrentState()
    }

    fun saveParagraphExcerpt(bookId: String, chapterIdx: Int, pageIdx: Int, quote: String) {
        val book = _uiState.value.books.firstOrNull { it.id == bookId } ?: return
        val chTitle = book.chapters.getOrNull(chapterIdx)?.title ?: "第 ${chapterIdx + 1} 章"
        val entry = BookmarkEntry(
            id = "ex_" + UUID.randomUUID().toString().take(8),
            bookId = bookId,
            chapterIndex = chapterIdx,
            chapterTitle = chTitle,
            pageIndex = pageIdx,
            quoteText = quote,
            isExcerpt = true,
            createdAt = System.currentTimeMillis()
        )
        _uiState.update { s -> s.copy(marks = listOf(entry) + s.marks) }
        persistCurrentState()
        showToast("已收藏到书摘", ToastLevel.SUCCESS)
    }

    fun deleteBookmark(markId: String) {
        _uiState.update { s -> s.copy(marks = s.marks.filterNot { it.id == markId }) }
        persistCurrentState()
    }

    fun openBookDetail(book: BookItem) {
        _uiState.update { it.copy(detailBookId = book.id) }
    }

    fun closeBookDetail() {
        _uiState.update { it.copy(detailBookId = null) }
    }

    fun updateBookMeta(bookId: String, newTitle: String, newAuthor: String) {
        _uiState.update { s ->
            s.copy(
                books = s.books.map {
                    if (it.id == bookId) it.copy(title = newTitle, author = newAuthor) else it
                }
            )
        }
        persistCurrentState()
        showToast("藏书信息已保存", ToastLevel.SUCCESS)
    }

    fun cycleBookPalette(bookId: String) {
        _uiState.update { s ->
            s.copy(
                books = s.books.map {
                    if (it.id == bookId) {
                        it.copy(
                            paletteIndex = (it.paletteIndex + 1) % BOOK_COVER_PALETTES.size,
                            customCoverColorArgb = null,
                            coverImagePath = null
                        )
                    } else it
                }
            )
        }
        persistCurrentState()
    }

    fun restoreDefaultCover(bookId: String) {
        val target = _uiState.value.books.firstOrNull { it.id == bookId } ?: return
        viewModelScope.launch {
            val domColor = withContext(Dispatchers.IO) {
                target.defaultCoverImagePath?.let { p -> parser.extractDominantCoverColor(p) }
            }
            _uiState.update { s ->
                s.copy(
                    books = s.books.map {
                        if (it.id == bookId) {
                            it.copy(coverImagePath = it.defaultCoverImagePath, customCoverColorArgb = domColor)
                        } else it
                    }
                )
            }
            persistCurrentState()
            showToast("已恢复原始封面", ToastLevel.INFO)
        }
    }

    fun autoEnrichBookMetadata(bookId: String) {
        val target = _uiState.value.books.firstOrNull { it.id == bookId } ?: return
        showToast("小荟正在联网补全《${target.title}》封面与信息…", ToastLevel.INFO)
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val meta = discoverService.fetchBookMetadata(target.title, target.author)
                    ?: throw IllegalStateException("未在豆瓣或 Open Library 找到匹配条目")
                val bmp = discoverService.loadProxiedCoverBitmap(meta.coverUrl)
                    ?: throw IllegalStateException("找到条目但封面下载失败")
                val out = storage.coverFile(bookId, "enriched_${System.currentTimeMillis()}")
                FileOutputStream(out).use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 94, it) }
                val dominant = parser.extractDominantCoverColor(out.absolutePath)
                withContext(Dispatchers.Main) {
                    _uiState.update { s ->
                        s.copy(
                            books = s.books.map {
                                if (it.id == bookId) {
                                    val newAuthor = if (it.author.isBlank() || it.author == "未知作者" || it.author == "本地导入") {
                                        meta.author.ifBlank { it.author }
                                    } else it.author
                                    it.copy(
                                        author = newAuthor,
                                        coverImagePath = out.absolutePath,
                                        customCoverColorArgb = dominant
                                    )
                                } else it
                            }
                        )
                    }
                    persistCurrentState()
                    showToast("已从${meta.source}补全高清封面并自动取色", ToastLevel.SUCCESS)
                }
            }.onFailure { err ->
                withContext(Dispatchers.Main) {
                    showToast("补全失败：${err.message ?: "请检查网络"}", ToastLevel.WARN)
                }
            }
        }
    }

    fun updateCustomBookCoverFromUri(bookId: String, imageUri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val app = getApplication<Application>()
                val bytes = app.contentResolver.openInputStream(imageUri)?.use { it.readBytes() }
                    ?: throw IllegalArgumentException("无法读取图片")
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                val maxEdge = maxOf(bounds.outWidth, bounds.outHeight)
                var sample = 1
                while (maxEdge > 0 && maxEdge / sample > 1080) sample *= 2
                val bmp = BitmapFactory.decodeByteArray(
                    bytes,
                    0,
                    bytes.size,
                    BitmapFactory.Options().apply { inSampleSize = sample }
                ) ?: throw IllegalArgumentException("图片解码失败")
                val out = storage.coverFile(bookId, "custom_${System.currentTimeMillis()}")
                FileOutputStream(out).use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 92, it) }
                bmp.recycle()
                val dominant = parser.extractDominantCoverColor(out.absolutePath)
                withContext(Dispatchers.Main) {
                    _uiState.update { s ->
                        s.copy(
                            books = s.books.map {
                                if (it.id == bookId) it.copy(coverImagePath = out.absolutePath, customCoverColorArgb = dominant) else it
                            }
                        )
                    }
                    persistCurrentState()
                    showToast("已更换书籍封面并自动取色", ToastLevel.SUCCESS)
                }
            }.onFailure {
                withContext(Dispatchers.Main) {
                    showToast("封面更换失败：${it.message}", ToastLevel.ERROR)
                }
            }
        }
    }

    fun updateCustomWallpaperFromUri(imageUri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val app = getApplication<Application>()
                val bytes = app.contentResolver.openInputStream(imageUri)?.use { it.readBytes() } ?: return@launch
                val out = storage.coverFile("reader_wallpaper", "bg")
                out.writeBytes(bytes)
                withContext(Dispatchers.Main) {
                    updatePrefs(_uiState.value.prefs.copy(wallpaperId = "custom", customWallpaperPath = out.absolutePath))
                    showToast("已应用自选阅读壁纸", ToastLevel.SUCCESS)
                }
            }
        }
    }

    fun triggerBookDeleteWithDissolve(bookId: String) {
        // 若正在折叠轮播态，直接彻底清理；若在展开网格/列表态，先触发粒子消散动画，动画完毕后再移除
        if (!_uiState.value.isShelfExpanded) {
            finalizeBookDeletion(bookId)
        } else {
            _uiState.update { it.copy(dissolvingBookId = bookId) }
        }
    }

    fun finalizeBookDeletion(bookId: String) {
        val removedTitle = _uiState.value.books.firstOrNull { it.id == bookId }?.title
        val cachePrefix = "${bookId}_"
        chapterTextCache.snapshot().keys.filter { it.startsWith(cachePrefix) }.forEach { chapterTextCache.remove(it) }
        val excludedChanged = bookId in _uiState.value.aiRecoExcludedBookIds
        _uiState.update { s ->
            s.copy(
                books = s.books.filterNot { it.id == bookId },
                marks = s.marks.filterNot { it.bookId == bookId },
                aiRecoExcludedBookIds = s.aiRecoExcludedBookIds.filterNot { it == bookId },
                dissolvingBookId = if (s.dissolvingBookId == bookId) null else s.dissolvingBookId,
                detailBookId = if (s.detailBookId == bookId) null else s.detailBookId
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            storage.deleteBookAssets(bookId)
            crossBookSearchIndex.removeBook(bookId)
        }
        if (excludedChanged) persistAiRecoMemory()
        persistCurrentState()
        if (removedTitle != null) {
            showToast("《$removedTitle》及关联缓存已彻底清理", ToastLevel.INFO)
        }
    }

    // ==================== 本地文件、批量文件夹、系统分享、浏览器拦截与夸克连续导入 ====================

    private fun currentShaMap(): Map<String, String> =
        _uiState.value.books.associate { it.sha256 to it.title }

    fun importUris(uris: List<Uri>, openImmediatelyIfSingle: Boolean = false) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            showToast("正在解析导入 ${uris.size} 个文件…", ToastLevel.INFO)
            var addedCount = 0
            var dupCount = 0
            var lastAdded: BookItem? = null
            val runningShas = LinkedHashMap(currentShaMap())

            for (u in uris) {
                when (val res = parser.importFromUri(u, runningShas)) {
                    is EbookParserEngine.ImportOutcome.Success -> {
                        addedCount++
                        lastAdded = res.book
                        runningShas[res.book.sha256] = res.book.title
                        appendImportedBook(res.book)
                    }
                    is EbookParserEngine.ImportOutcome.Duplicate -> dupCount++
                    is EbookParserEngine.ImportOutcome.Error -> {
                        showToast(res.reason, ToastLevel.ERROR)
                    }
                }
            }

            if (addedCount > 0) {
                val dupTip = if (dupCount > 0) "（跳过重复 $dupCount 本）" else ""
                showToast("成功入库 $addedCount 本藏书$dupTip", ToastLevel.SUCCESS)
                if (openImmediatelyIfSingle && uris.size == 1 && lastAdded != null) {
                    openBookReader(lastAdded)
                }
            } else if (dupCount > 0) {
                showToast("所选书籍已在书架中（SHA-256 去重跳过）", ToastLevel.WARN)
            }
        }
    }

    fun importFolderTree(treeUri: Uri) {
        viewModelScope.launch {
            showToast("正在扫描文件夹批量导入…", ToastLevel.INFO)
            val report = parser.importFolderBatch(treeUri, currentShaMap())
            report.imported.forEach { appendImportedBook(it) }
            val msg = "批量导入完成：新增 ${report.imported.size} 本，去重 ${report.duplicateCount} 本，跳过非电子书 ${report.unsupportedCount} 个"
            showToast(msg, if (report.imported.isNotEmpty()) ToastLevel.SUCCESS else ToastLevel.INFO)
        }
    }

    private fun appendImportedBook(book: BookItem) {
        val matchedBackup = matchPendingBackup(book)
        val restoredCoverPath = if (book.coverImagePath.isNullOrBlank() && !matchedBackup?.coverBase64.isNullOrBlank()) {
            val out = storage.coverFile(book.id, "default")
            if (com.shuhui.reader.core.network.QuarkAutoBackupScheduler.decodeCoverBase64ToFile(matchedBackup.coverBase64, out)) {
                out.absolutePath
            } else null
        } else null
        val restoredCoverColor = restoredCoverPath?.let { parser.extractDominantCoverColor(it) }
        val finalBook = if (matchedBackup != null) {
            book.copy(
                currentChapter = matchedBackup.currentChapter.coerceIn(0, (book.chapters.size - 1).coerceAtLeast(0)),
                currentPageInChapter = matchedBackup.currentPageInChapter.coerceAtLeast(0),
                scrollCharOffset = matchedBackup.scrollCharOffset.coerceAtLeast(0),
                progress = matchedBackup.progress.coerceIn(0f, 1f),
                totalReadMinutes = maxOf(book.totalReadMinutes, matchedBackup.totalReadMinutes),
                lastReadAt = maxOf(book.lastReadAt, matchedBackup.lastReadAt),
                coverImagePath = book.coverImagePath ?: restoredCoverPath,
                defaultCoverImagePath = book.defaultCoverImagePath ?: restoredCoverPath,
                customCoverColorArgb = book.customCoverColorArgb ?: restoredCoverColor
            )
        } else book
        _uiState.update { s ->
            s.copy(books = listOf(finalBook) + s.books)
        }
        persistCurrentState()
        // 新书入库自动入队后台串行预生成全书思维导图（规格 4.4）
        if (!finalBook.isFixedLayout && canRunSilentPrefetch(_uiState.value.aiConfig)) {
            bookMindMapPrefetchQueue.trySend(finalBook.id)
        }
    }

    fun importSamplePublicDomainBook() {
        viewModelScope.launch {
            val sampleSha = "shuhui_sample_public_domain_v1"
            val existing = _uiState.value.books.firstOrNull { it.sha256 == sampleSha }
            if (existing != null) {
                openBookReader(existing)
                return@launch
            }
            val chapters = listOf(
                Triple(
                    "陋室铭 · 刘禹锡",
                    0,
                    """山不在高，有仙则名。水不在深，有龙则灵。斯是陋室，惟吾德馨。

苔痕上阶绿，草色入帘青。谈笑有鸿儒，往来无白丁。可以调素琴，阅金经。无丝竹之乱耳，无案牍之劳形。

南阳诸葛庐，西蜀子云亭。孔子云：何陋之有？"""
                ),
                Triple(
                    "桃花源记 · 陶渊明",
                    0,
                    """晋太元中，武陵人捕鱼为业。缘溪行，忘路之远近。忽逢桃花林，夹岸数百步，中无杂树，芳草鲜美，落英缤纷。渔人甚异之，复前行，欲穷其林。

林尽水源，便得一山，山有小口，仿佛若有光。便舍船，从口入。初极狭，才通人。复行数十步，豁然开朗。土地平旷，屋舍俨然，有良田、美池、桑竹之属。阡陌交通，鸡犬相闻。其中往来种作，男女衣着，悉如外人。黄发垂髫，并怡然自乐。

见渔人，乃大惊，问所从来。具答之。便要还家，设酒杀鸡作食。村中闻有此人，咸来问讯。自云先世避秦时乱，率妻子邑人来此绝境，不复出焉，遂与外人间隔。问今是何世，乃不知有汉，无论魏晋。此人一一为具言所闻，皆叹惋。"""
                ),
                Triple(
                    "湖心亭看雪 · 张岱",
                    0,
                    """崇祯五年十二月，余住西湖。大雪三日，湖中人鸟声俱绝。

是日更定矣，余挐一小舟，拥毳衣炉火，独往湖心亭看雪。雾凇沆砀，天与云与山与水，上下一白，湖上影子，惟长堤一痕、湖心亭一点、与余舟一芥、舟中人两三粒而已。

到亭上，有两人铺毡对坐，一童子烧酒炉正沸。见余大喜曰：“湖中焉得更有此人！”拉余同饮。余强饮三大白而别。问其姓氏，是金陵人，客此。及下船，舟子喃喃曰：“莫说相公痴，更有痴似相公者！”"""
                )
            )
            val bookId = "bk_sample_prose_v1"
            val (refs, totalChars) = withContext(Dispatchers.IO) {
                storage.writeBookChapters(bookId, chapters)
            }
            val now = System.currentTimeMillis()
            val sampleBook = BookItem(
                id = bookId,
                sha256 = sampleSha,
                title = "古典散文三篇",
                author = "刘禹锡 / 陶渊明 / 张岱",
                format = BookFormat.TXT,
                addedAt = now,
                lastReadAt = now,
                paletteIndex = 2,
                totalChars = totalChars,
                chapters = refs
            )
            _uiState.update { s -> s.copy(books = listOf(sampleBook) + s.books) }
            persistCurrentState()
            showToast("已为你放入公版示例短篇，直接开始阅读吧", ToastLevel.SUCCESS)
            openBookReader(sampleBook)
        }
    }

    private fun matchPendingBackup(book: BookItem): ProgressBackupItem? {
        val cleanTitle = book.title.trim().lowercase()
        val cleanAuthor = book.author.trim().lowercase()
        return pendingProgressBackups.firstOrNull {
            (it.sha256.isNotBlank() && it.sha256 == book.sha256) ||
                (it.title.trim().lowercase() == cleanTitle && (it.author.isBlank() || it.author.trim().lowercase() == cleanAuthor))
        } ?: pendingProgressBackups.firstOrNull { it.title.trim().lowercase() == cleanTitle }
    }

    // ==================== 找书榜单、安妮的图书馆下载拦截、夸克网盘连续导入 ====================

    fun loadRankings(source: String, category: String) {
        _uiState.update { it.copy(rankSource = source, rankCategory = category, isLoadingRank = true) }
        viewModelScope.launch {
            val list = discoverService.fetchRankings(source, category)
            _uiState.update { it.copy(rankings = list, isLoadingRank = false) }
            startRankGuidesPrefetch(list)
        }
    }

    private fun startRankGuidesPrefetch(entries: List<RankBookEntry>) {
        rankGuidePrefetchJob?.cancel()
        val cfg = _uiState.value.aiConfig
        if (!canRunSilentPrefetch(cfg) || !cfg.prefetchRankGuides || entries.isEmpty()) return
        rankGuidePrefetchJob = viewModelScope.launch(Dispatchers.IO) {
            for (entry in entries) {
                val curCfg = _uiState.value.aiConfig
                if (!canRunSilentPrefetch(curCfg) || !curCfg.prefetchRankGuides) break
                val cacheKey = AiService.normalizeRankCacheKey(entry.title, entry.author)
                if (_uiState.value.rankAi.containsKey(cacheKey)) continue
                runCatching {
                    aiService.generateRankZeroSpoilerGuide(curCfg, entry)
                }.onSuccess { guide ->
                    _uiState.update { s ->
                        val nextMap = LinkedHashMap(s.rankAi)
                        nextMap[guide.cacheKey] = guide
                        val trimmed = nextMap.values.sortedByDescending { it.usedAt }.take(100).associateBy { it.cacheKey }
                        s.copy(rankAi = trimmed)
                    }
                    persistCurrentState()
                }
                delay(600L)
            }
        }
    }

    fun openRankBookDetail(entry: RankBookEntry) {
        val cacheKey = AiService.normalizeRankCacheKey(entry.title, entry.author)
        val cached = _uiState.value.rankAi[cacheKey]
        _uiState.update {
            it.copy(
                selectedRankEntry = entry,
                rankGuideError = null,
                isLoadingRankGuide = cached == null
            )
        }
        if (cached != null) {
            // 更新 LRU usedAt
            _uiState.update { s ->
                val map = LinkedHashMap(s.rankAi)
                map[cacheKey] = cached.copy(usedAt = System.currentTimeMillis())
                s.copy(rankAi = map)
            }
            persistCurrentState()
            return
        }
        fetchRankGuideForSelected()
    }

    fun fetchRankGuideForSelected() {
        val entry = _uiState.value.selectedRankEntry ?: return
        _uiState.update { it.copy(isLoadingRankGuide = true, rankGuideError = null) }
        viewModelScope.launch {
            runCatching {
                aiService.generateRankZeroSpoilerGuide(_uiState.value.aiConfig, entry)
            }.onSuccess { guide ->
                _uiState.update { s ->
                    val nextMap = LinkedHashMap(s.rankAi)
                    nextMap[guide.cacheKey] = guide
                    val trimmed = nextMap.values.sortedByDescending { it.usedAt }.take(100).associateBy { it.cacheKey }
                    s.copy(rankAi = trimmed, isLoadingRankGuide = false)
                }
                persistCurrentState()
            }.onFailure { err ->
                _uiState.update { it.copy(isLoadingRankGuide = false, rankGuideError = err.message ?: "导读生成失败") }
            }
        }
    }

    fun closeRankBookDetail() {
        _uiState.update { it.copy(selectedRankEntry = null) }
    }

    fun openAnnasBrowser(query: String, source: String = "xmtx", autoFallback: Boolean = true) {
        _uiState.update {
            it.copy(
                annasBrowserOpen = true,
                annasInitialQuery = query,
                annasInitialSource = source,
                annasAutoFallback = autoFallback
            )
        }
    }

    fun closeAnnasBrowser() {
        _uiState.update { it.copy(annasBrowserOpen = false) }
    }

    fun recordSearchHistory(q: String) {
        val clean = q.trim()
        if (clean.isEmpty()) return
        _uiState.update { s ->
            val next = (listOf(clean) + s.searchHistory.filterNot { it.equals(clean, true) }).take(16)
            s.copy(searchHistory = next)
        }
        persistCurrentState()
    }

    fun interceptWebDownloadAndImport(
        url: String,
        cookie: String?,
        userAgent: String?,
        referer: String?,
        suggestedName: String?
    ) {
        viewModelScope.launch {
            showToast("已拦截书籍下载，正在后台下载并解析入库…", ToastLevel.INFO)
            runCatching {
                val (tmpFile, fileName) = discoverService.downloadFileFromWeb(url, cookie, userAgent, referer, suggestedName)
                try {
                    when (val res = parser.importLocalFile(tmpFile, fileName, currentShaMap())) {
                        is EbookParserEngine.ImportOutcome.Success -> {
                            appendImportedBook(res.book)
                            showToast("《${res.book.title}》已自动入库书架！", ToastLevel.SUCCESS)
                        }
                        is EbookParserEngine.ImportOutcome.Duplicate -> {
                            showToast("《${res.existingTitle}》已在书架中（自动去重）", ToastLevel.WARN)
                        }
                        is EbookParserEngine.ImportOutcome.Error -> {
                            showToast(res.reason, ToastLevel.ERROR)
                        }
                    }
                } finally {
                    tmpFile.delete()
                }
            }.onFailure { e ->
                showToast("下载入库失败：${e.message?.take(80)}", ToastLevel.ERROR)
            }
        }
    }

    fun openQuarkDrive() {
        _uiState.update { it.copy(quarkDriveOpen = true) }
    }

    fun closeQuarkDrive() {
        _uiState.update { it.copy(quarkDriveOpen = false) }
    }

    fun saveQuarkCookie(cookie: String) {
        _uiState.update { it.copy(quarkCookie = cookie) }
        persistCurrentState()
    }

    fun batchImportFromQuark(entries: List<DiscoverAndQuarkService.QuarkFileEntry>, cookie: String) {
        if (entries.isEmpty()) return
        viewModelScope.launch {
            showToast("开始导入夸克网盘 ${entries.size} 项内容…", ToastLevel.INFO)
            var currentCk = cookie
            var okCount = 0
            var dupCount = 0
            var restoredCount = 0
            // 优先导入书籍，再自动识别进度文件（同时支持先下进度文件再下书）
            val ordered = entries.sortedBy { it.fileName.endsWith(".shuhui.json", true) || it.fileName.endsWith(".json", true) }
            for ((idx, item) in ordered.withIndex()) {
                runCatching {
                    val (tmpFile, updatedCk) = discoverService.downloadQuarkFile(item, currentCk)
                    currentCk = updatedCk
                    try {
                        if (item.fileName.endsWith(".shuhui.json", true) || item.fileName.endsWith(".json", true)) {
                            val jsonText = tmpFile.readText(Charsets.UTF_8)
                            restoredCount += applyProgressBackupJson(jsonText)
                        } else {
                            when (val res = parser.importLocalFile(tmpFile, item.fileName, currentShaMap())) {
                                is EbookParserEngine.ImportOutcome.Success -> {
                                    okCount++
                                    appendImportedBook(res.book)
                                    showToast("(${idx + 1}/${ordered.size})《${res.book.title}》已入库", ToastLevel.INFO)
                                }
                                is EbookParserEngine.ImportOutcome.Duplicate -> dupCount++
                                is EbookParserEngine.ImportOutcome.Error -> showToast(res.reason, ToastLevel.WARN)
                            }
                        }
                    } finally {
                        tmpFile.delete()
                    }
                }.onFailure { err ->
                    showToast("《${item.fileName}》下载失败：${err.message?.take(60)}", ToastLevel.ERROR)
                }
            }
            if (currentCk != cookie) saveQuarkCookie(currentCk)
            val msg = buildString {
                append("夸克导入完成：新增 $okCount 本，去重 $dupCount 本")
                if (restoredCount > 0) append("，已自动还原 $restoredCount 本阅读进度")
            }
            showToast(msg, ToastLevel.SUCCESS)
        }
    }

    fun updateAutoBackupSchedule(enabled: Boolean, hour: Int, minute: Int) {
        val safeH = hour.coerceIn(0, 23)
        val safeM = minute.coerceIn(0, 59)
        val nextPrefs = _uiState.value.prefs.copy(
            autoBackupEnabled = enabled,
            autoBackupHour = safeH,
            autoBackupMinute = safeM
        )
        updatePrefs(nextPrefs)
        val timeText = com.shuhui.reader.core.network.QuarkAutoBackupScheduler.formatTime(safeH, safeM)
        if (enabled) {
            com.shuhui.reader.core.network.QuarkAutoBackupScheduler.scheduleNext(getApplication(), safeH, safeM)
            showToast("已开启每日 $timeText 自动备份到夸克「书荟」", ToastLevel.SUCCESS)
        } else {
            com.shuhui.reader.core.network.QuarkAutoBackupScheduler.cancel(getApplication())
            showToast("已关闭每日自动备份", ToastLevel.INFO)
        }
    }

    /**
     * 一键备份全部藏书与阅读进度到夸克网盘「书荟」文件夹（不存在会自动新建）
     */
    fun backupAllBooksAndProgressToQuark(cookie: String) {
        if (cookie.isBlank()) {
            showToast("请先登录夸克网盘或粘贴 Cookie", ToastLevel.WARN)
            return
        }
        val books = _uiState.value.books
        if (books.isEmpty()) {
            showToast("当前书架暂无藏书可备份", ToastLevel.WARN)
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(quarkSyncing = true, quarkSyncStatus = "正在准备夸克「书荟」文件夹…") }
            runCatching {
                var currentCk = cookie
                val (backupFid, ck1) = discoverService.ensureQuarkBackupFolder("书荟", currentCk)
                currentCk = ck1
                if (currentCk != cookie) saveQuarkCookie(currentCk)

                val (previousEntries, ckPrev) = runCatching {
                    discoverService.listAllQuarkFiles(backupFid, currentCk)
                }.getOrDefault(emptyList<DiscoverAndQuarkService.QuarkFileEntry>() to currentCk)
                currentCk = ckPrev

                val tempDir = File(getApplication<Application>().cacheDir, "quark_backup_tmp").apply { mkdirs() }
                try {
                    var uploadedBooks = 0
                    val uploadedNames = mutableSetOf<String>()
                    val progressArr = org.json.JSONArray()

                    for ((idx, book) in books.withIndex()) {
                        _uiState.update {
                            it.copy(quarkSyncStatus = "正在备份 (${idx + 1}/${books.size})：《${book.title}》…")
                        }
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
                            // 若原文件未保留（如系统内置或老版本导入），自动从章节正文导出完整 TXT 上传
                            val exported = File(tempDir, "${book.id}.txt")
                            val contentSb = StringBuilder()
                            book.chapters.forEach { ch ->
                                contentSb.appendLine(ch.title)
                                contentSb.appendLine()
                                contentSb.appendLine(readChapterText(book.id, ch.index))
                                contentSb.appendLine()
                            }
                            val contentText = contentSb.toString().ifBlank { "${book.title}\n${book.author}\n" }
                            exported.writeText(contentText, Charsets.UTF_8)
                            uploadFile = exported
                            uploadName = "${book.title.replace(Regex("""[\\/:*?"<>|]"""), "_").trim().take(110).ifBlank { "book" }}.txt"
                            tempCreated = true
                        }

                        try {
                            currentCk = discoverService.uploadFileToQuark(backupFid, uploadFile, uploadName, currentCk)
                            if (currentCk != cookie) saveQuarkCookie(currentCk)
                            uploadedNames.add(uploadName)
                            uploadedBooks++
                        } catch (e: Exception) {
                            throw IllegalStateException("《${book.title}》${e.message ?: "上传失败"}", e)
                        } finally {
                            if (tempCreated) uploadFile.delete()
                        }

                        val coverB64 = com.shuhui.reader.core.network.QuarkAutoBackupScheduler.encodeCoverToBase64(
                            book.coverImagePath ?: book.defaultCoverImagePath
                        )
                        progressArr.put(
                            org.json.JSONObject()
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

                    _uiState.update { it.copy(quarkSyncStatus = "正在生成并上传阅读进度档案…") }
                    val marksArr = org.json.JSONArray()
                    _uiState.value.marks.forEach { m ->
                        val bookTitle = books.firstOrNull { it.id == m.bookId }?.title.orEmpty()
                        marksArr.put(
                            org.json.JSONObject()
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

                    val backupJson = org.json.JSONObject()
                        .put("version", 2)
                        .put("app", "书荟")
                        .put("exportedAt", System.currentTimeMillis())
                        .put("books", progressArr)
                        .put("bookmarks", marksArr)
                        .toString(2)

                    val progressFile = File(tempDir, "书荟阅读进度.shuhui.json")
                    progressFile.writeText(backupJson, Charsets.UTF_8)
                    try {
                        currentCk = discoverService.uploadFileToQuark(
                            pdirFid = backupFid,
                            file = progressFile,
                            uploadFileName = "书荟阅读进度.shuhui.json",
                            cookie = currentCk
                        )
                        uploadedNames.add("书荟阅读进度.shuhui.json")
                    } finally {
                        progressFile.delete()
                    }

                    // 安全清理旧的重复存档（先上传成功，再删旧副本）
                    _uiState.update { it.copy(quarkSyncStatus = "正在清理「书荟」中的旧重复备份…") }
                    var deletedOld = 0
                    runCatching {
                        val (delCount, ckClean) = discoverService.cleanupSupersededBackupFiles(
                            backupFid = backupFid,
                            previousEntries = previousEntries,
                            uploadedNames = uploadedNames,
                            cookie = currentCk
                        )
                        deletedOld = delCount
                        currentCk = ckClean
                    }

                    if (currentCk != cookie) saveQuarkCookie(currentCk)
                    val cleanTip = if (deletedOld > 0) "（已清理 $deletedOld 个旧存档）" else ""
                    _uiState.update {
                        it.copy(
                            quarkSyncing = false,
                            quarkSyncStatus = "✓ 已备份 $uploadedBooks 本书籍与全部阅读记录到「书荟」$cleanTip"
                        )
                    }
                    showToast("一键备份成功：已上传 $uploadedBooks 本书$cleanTip", ToastLevel.SUCCESS)
                } finally {
                    tempDir.deleteRecursively()
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        quarkSyncing = false,
                        quarkSyncStatus = "备份失败：${err.message?.take(80)}"
                    )
                }
                showToast("备份失败：${err.message?.take(80)}", ToastLevel.ERROR)
            }
        }
    }

    /**
     * 一键从夸克「书荟」文件夹（兼容旧版「书荟备份」）还原全部缺失书籍与阅读进度（直接定位到对应章节页码）
     */
    fun restoreFromQuarkBackup(cookie: String) {
        if (cookie.isBlank()) {
            showToast("请先登录夸克网盘或粘贴 Cookie", ToastLevel.WARN)
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(quarkSyncing = true, quarkSyncStatus = "正在查找夸克「书荟」文件夹…") }
            runCatching {
                var currentCk = cookie
                var backupFolder: DiscoverAndQuarkService.QuarkFileEntry? = null
                for (page in 1..5) {
                    val (rootList, ckNext) = discoverService.listQuarkDirectory("0", page, currentCk).getOrThrow()
                    currentCk = ckNext
                    backupFolder = rootList.firstOrNull { it.isDir && it.fileName == "书荟" }
                        ?: backupFolder
                        ?: rootList.firstOrNull { it.isDir && it.fileName == "书荟备份" }
                    if (backupFolder?.fileName == "书荟" || rootList.size < 200) break
                }
                val resolvedFolder = backupFolder
                    ?: throw IllegalStateException("未在夸克网盘根目录找到「书荟」文件夹")

                val (backupFiles, ck2) = discoverService.listAllQuarkFiles(resolvedFolder.fid, currentCk)
                currentCk = ck2

                // 1. 先下载最新进度文件并写入待匹配队列
                val progressFiles = backupFiles
                    .filter { !it.isDir && (it.fileName.endsWith(".shuhui.json", true) || it.fileName.contains("书荟阅读进度")) }
                    .sortedByDescending { it.updatedAt }
                var restoredCount = 0
                if (progressFiles.isNotEmpty()) {
                    _uiState.update { it.copy(quarkSyncStatus = "正在下载并识别阅读进度档案…") }
                    val (pf, ckP) = discoverService.downloadQuarkFile(progressFiles.first(), currentCk)
                    currentCk = ckP
                    try {
                        restoredCount += applyProgressBackupJson(pf.readText(Charsets.UTF_8))
                    } finally {
                        pf.delete()
                    }
                }

                // 2. 下载缺失的书籍文件并自动匹配进度跳页
                val bookFiles = backupFiles.filter { !it.isDir && BookFormat.fromFileName(it.fileName) != null }
                var downloadedBooks = 0
                for ((idx, bf) in bookFiles.withIndex()) {
                    _uiState.update {
                        it.copy(quarkSyncStatus = "正在还原书籍 (${idx + 1}/${bookFiles.size})：${bf.fileName}…")
                    }
                    runCatching {
                        val (tmp, ckB) = discoverService.downloadQuarkFile(bf, currentCk)
                        currentCk = ckB
                        try {
                            val res = parser.importLocalFile(tmp, bf.fileName, currentShaMap())
                            if (res is EbookParserEngine.ImportOutcome.Success) {
                                downloadedBooks++
                                appendImportedBook(res.book)
                            }
                        } finally {
                            tmp.delete()
                        }
                    }
                }

                // 3. 再次应用一次进度（确保新下载书籍也精确落位到章节与页码）
                if (pendingProgressBackups.isNotEmpty()) {
                    restoredCount = maxOf(restoredCount, applyPendingBackupsToShelf())
                }
                if (currentCk != cookie) saveQuarkCookie(currentCk)

                val summary = "✓ 还原完成：新增 $downloadedBooks 本书，已恢复 $restoredCount 本阅读进度"
                _uiState.update { it.copy(quarkSyncing = false, quarkSyncStatus = summary) }
                showToast(summary, ToastLevel.SUCCESS)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(quarkSyncing = false, quarkSyncStatus = "还原失败：${err.message?.take(80)}")
                }
                showToast("还原失败：${err.message?.take(80)}", ToastLevel.ERROR)
            }
        }
    }

    private fun applyProgressBackupJson(jsonText: String): Int {
        val root = runCatching { org.json.JSONObject(jsonText) }.getOrNull() ?: return 0
        val arr = root.optJSONArray("books") ?: return 0
        val parsed = mutableListOf<ProgressBackupItem>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            parsed.add(
                ProgressBackupItem(
                    sha256 = obj.optString("sha256"),
                    title = obj.optString("title"),
                    author = obj.optString("author"),
                    currentChapter = obj.optInt("currentChapter", 0),
                    currentPageInChapter = obj.optInt("currentPageInChapter", 0),
                    scrollCharOffset = obj.optInt("scrollCharOffset", 0),
                    progress = obj.optDouble("progress", 0.0).toFloat(),
                    totalReadMinutes = obj.optInt("totalReadMinutes", 0),
                    lastReadAt = obj.optLong("lastReadAt", System.currentTimeMillis()),
                    coverBase64 = obj.optString("coverBase64", "")
                )
            )
        }
        if (parsed.isNotEmpty()) {
            pendingProgressBackups.clear()
            pendingProgressBackups.addAll(parsed)
        }
        val bmArr = root.optJSONArray("bookmarks")
        if (bmArr != null && bmArr.length() > 0) {
            pendingBookmarkBackups.clear()
            for (i in 0 until bmArr.length()) {
                val o = bmArr.optJSONObject(i) ?: continue
                val title = o.optString("bookTitle").trim()
                val quote = o.optString("quoteText")
                if (title.isBlank()) continue
                pendingBookmarkBackups.add(
                    BookmarkBackupItem(
                        bookTitle = title,
                        chapterIndex = o.optInt("chapterIndex", 0),
                        chapterTitle = o.optString("chapterTitle"),
                        pageIndex = o.optInt("pageIndex", 0),
                        quoteText = quote,
                        isExcerpt = o.optBoolean("isExcerpt", true),
                        isAiNote = o.optBoolean("isAiNote", false),
                        noteTitle = o.optString("noteTitle", ""),
                        createdAt = o.optLong("createdAt", System.currentTimeMillis())
                    )
                )
            }
        }
        if (parsed.isEmpty() && pendingBookmarkBackups.isEmpty()) return 0
        return applyPendingBackupsToShelf()
    }

    private fun applyPendingBackupsToShelf(): Int {
        var updatedCount = 0
        var addedMarksCount = 0
        _uiState.update { s ->
            val nextBooks = s.books.map { book ->
                val matched = matchPendingBackup(book)
                if (matched != null) {
                    updatedCount++
                    val restoredCoverPath = if (book.coverImagePath.isNullOrBlank() && matched.coverBase64.isNotBlank()) {
                        val out = storage.coverFile(book.id, "default")
                        if (com.shuhui.reader.core.network.QuarkAutoBackupScheduler.decodeCoverBase64ToFile(matched.coverBase64, out)) {
                            out.absolutePath
                        } else null
                    } else null
                    val restoredCoverColor = restoredCoverPath?.let { parser.extractDominantCoverColor(it) }
                    book.copy(
                        currentChapter = matched.currentChapter.coerceIn(0, (book.chapters.size - 1).coerceAtLeast(0)),
                        currentPageInChapter = matched.currentPageInChapter.coerceAtLeast(0),
                        scrollCharOffset = matched.scrollCharOffset.coerceAtLeast(0),
                        progress = matched.progress.coerceIn(0f, 1f),
                        totalReadMinutes = maxOf(book.totalReadMinutes, matched.totalReadMinutes),
                        lastReadAt = maxOf(book.lastReadAt, matched.lastReadAt),
                        coverImagePath = book.coverImagePath ?: restoredCoverPath,
                        defaultCoverImagePath = book.defaultCoverImagePath ?: restoredCoverPath,
                        customCoverColorArgb = book.customCoverColorArgb ?: restoredCoverColor
                    )
                } else book
            }
            val nextMarks = if (pendingBookmarkBackups.isEmpty()) {
                s.marks
            } else {
                val bookByLowerTitle = nextBooks.associateBy { it.title.trim().lowercase() }
                val existingKeys = s.marks.map {
                    "${it.bookId}|${it.chapterIndex}|${it.pageIndex}|${it.isExcerpt}|${it.isAiNote}|${it.quoteText.take(60)}"
                }.toHashSet()
                val restoredMarks = mutableListOf<BookmarkEntry>()
                for (bm in pendingBookmarkBackups) {
                    val targetBook = bookByLowerTitle[bm.bookTitle.trim().lowercase()] ?: continue
                    val dedupKey = "${targetBook.id}|${bm.chapterIndex}|${bm.pageIndex}|${bm.isExcerpt}|${bm.isAiNote}|${bm.quoteText.take(60)}"
                    if (existingKeys.add(dedupKey)) {
                        restoredMarks.add(
                            BookmarkEntry(
                                id = "rst_" + UUID.randomUUID().toString().take(8),
                                bookId = targetBook.id,
                                chapterIndex = bm.chapterIndex.coerceIn(0, (targetBook.chapters.size - 1).coerceAtLeast(0)),
                                chapterTitle = bm.chapterTitle,
                                pageIndex = bm.pageIndex.coerceAtLeast(0),
                                quoteText = bm.quoteText,
                                isExcerpt = bm.isExcerpt,
                                createdAt = bm.createdAt,
                                isAiNote = bm.isAiNote,
                                noteTitle = bm.noteTitle
                            )
                        )
                    }
                }
                addedMarksCount = restoredMarks.size
                if (restoredMarks.isEmpty()) s.marks else (restoredMarks + s.marks).sortedByDescending { it.createdAt }
            }
            s.copy(books = nextBooks, marks = nextMarks)
        }
        if (updatedCount > 0 || addedMarksCount > 0) persistCurrentState()
        return updatedCount
    }

    // ==================== AI 知识梳理、全书导图、段落解读、后台预生成与设置 ====================

    fun isChapterAiCached(bookId: String, chapterIndex: Int): Boolean {
        return storage.getAiRecord(bookId, "ch_$chapterIndex", touchUsedAt = false) != null
    }

    fun openChapterAiPanel(bookId: String, chapterIndex: Int) {
        val cached = storage.getAiRecord(bookId, "ch_$chapterIndex", touchUsedAt = true)
        if (cached == null && !ensureAiConfiguredOrGuide()) return
        _uiState.update {
            it.copy(
                aiPanelOpen = true,
                aiPanelIsBookLevel = false,
                aiPanelBookId = bookId,
                aiPanelChapterIndex = chapterIndex,
                aiPanelRecord = cached,
                aiPanelLoading = cached == null,
                aiPanelLoadingDetails = false,
                aiPanelError = null,
                aiFollowUpHistory = emptyList(),
                aiFollowUpStreaming = ""
            )
        }
        if (cached != null && cached.podcastScript.isNotBlank()) {
            _podcastState.update { it.copy(scriptText = cached.podcastScript, error = null) }
        }
        if (cached == null) {
            generateAiPanelContent(forceRefresh = true)
        }
    }

    fun openBookMindMapPanel(bookId: String) {
        val book = _uiState.value.books.firstOrNull { it.id == bookId } ?: return
        if (book.isFixedLayout) {
            showToast("图片 / 固定版面不支持文本梳理与导图", ToastLevel.WARN)
            return
        }
        val cached = storage.getAiRecord(bookId, "book", touchUsedAt = true)
        if (cached == null && !ensureAiConfiguredOrGuide()) return
        _uiState.update {
            it.copy(
                aiPanelOpen = true,
                aiPanelIsBookLevel = true,
                aiPanelBookId = bookId,
                aiPanelRecord = cached,
                aiPanelLoading = cached == null,
                aiPanelLoadingDetails = false,
                aiPanelError = null,
                aiFollowUpHistory = emptyList(),
                aiFollowUpStreaming = ""
            )
        }
        if (cached == null) {
            generateAiPanelContent(forceRefresh = true)
        }
    }

    fun generateAiPanelContent(forceRefresh: Boolean) {
        val s = _uiState.value
        val bookId = s.aiPanelBookId ?: return
        val book = s.books.firstOrNull { it.id == bookId } ?: return
        if (!forceRefresh && s.aiPanelRecord != null) return
        if (!ensureAiConfiguredOrGuide()) return

        val isBookLevel = s.aiPanelIsBookLevel
        val chapterIdx = s.aiPanelChapterIndex
        val chTitle = book.chapters.getOrNull(chapterIdx)?.title ?: "第 ${chapterIdx + 1} 章"

        _uiState.update { it.copy(aiPanelLoading = true, aiPanelLoadingDetails = false, aiPanelError = null) }
        aiPanelJob?.cancel()
        aiPanelJob = viewModelScope.launch {
            if (isBookLevel) {
                runCatching {
                    val archive = withContext(Dispatchers.IO) { storage.loadBookAiArchive(bookId) }
                    aiService.generateBookSummary(
                        config = _uiState.value.aiConfig,
                        book = book,
                        cachedChapterRecords = archive.values,
                        readChapterBody = { chIdx -> readChapterText(bookId, chIdx) }
                    )
                }.onSuccess { record ->
                    withContext(Dispatchers.IO) { storage.putAiRecord(bookId, record) }
                    val cur = _uiState.value
                    _uiState.update {
                        it.copy(
                            aiPanelRecord = if (it.aiPanelBookId == bookId && it.aiPanelIsBookLevel) record else it.aiPanelRecord,
                            aiPanelLoading = false,
                            aiPanelLoadingDetails = false,
                            aiCacheVersionTick = it.aiCacheVersionTick + 1
                        )
                    }
                    if (!cur.aiPanelOpen) {
                        postAiReadyBanner(
                            PendingAiReadyBanner(
                                id = System.currentTimeMillis(),
                                label = "《${book.title}》全书梳理好啦",
                                isParagraph = false,
                                bookId = bookId,
                                chapterIndex = chapterIdx
                            )
                        )
                    }
                }.onFailure { err ->
                    if (err is kotlinx.coroutines.CancellationException) return@onFailure
                    if (aiService.isAuthOrKeyError(err)) {
                        _uiState.update { it.copy(aiPanelLoading = false, aiPanelOpen = false, aiSetupGuideOpen = true) }
                    } else {
                        _uiState.update { it.copy(aiPanelLoading = false, aiPanelError = err.message ?: "AI 梳理生成失败") }
                    }
                }
            } else {
                // 章节两段式加载：Stage 1 先秒出核心摘要与播客稿；Stage 2 异步补全卡片、脉络与思考题
                val body = withContext(Dispatchers.IO) { readChapterText(bookId, chapterIdx) }
                val cfg = _uiState.value.aiConfig
                val fullDeferred = async(Dispatchers.IO) {
                    runCatching { aiService.generateChapterSummary(cfg, book, chapterIdx, body) }
                }
                val briefResult = runCatching {
                    aiService.generateChapterBriefAndPodcast(cfg, book, chapterIdx, body)
                }
                if (briefResult.exceptionOrNull() is kotlinx.coroutines.CancellationException) {
                    fullDeferred.cancel()
                    return@launch
                }
                var stage1Podcast = ""
                briefResult.onSuccess { brief ->
                    stage1Podcast = brief.podcastScript
                    if (stage1Podcast.isNotBlank()) {
                        _podcastState.update { it.copy(scriptText = stage1Podcast, error = null) }
                    }
                    _uiState.update { cur ->
                        if (cur.aiPanelBookId == bookId && cur.aiPanelChapterIndex == chapterIdx && !cur.aiPanelIsBookLevel) {
                            cur.copy(
                                aiPanelRecord = brief,
                                aiPanelLoading = false,
                                aiPanelLoadingDetails = true,
                                aiPanelError = null
                            )
                        } else cur
                    }
                }

                val fullResult = fullDeferred.await()
                fullResult.onSuccess { fullRecord ->
                    val merged = if (stage1Podcast.isNotBlank() && fullRecord.podcastScript.isBlank()) {
                        fullRecord.copy(podcastScript = stage1Podcast)
                    } else fullRecord
                    withContext(Dispatchers.IO) { storage.putAiRecord(bookId, merged) }
                    val cur = _uiState.value
                    _uiState.update {
                        it.copy(
                            aiPanelRecord = if (it.aiPanelBookId == bookId && it.aiPanelChapterIndex == chapterIdx && !it.aiPanelIsBookLevel) merged else it.aiPanelRecord,
                            aiPanelLoading = false,
                            aiPanelLoadingDetails = false,
                            aiPanelError = null,
                            aiCacheVersionTick = it.aiCacheVersionTick + 1
                        )
                    }
                    if (!cur.aiPanelOpen) {
                        postAiReadyBanner(
                            PendingAiReadyBanner(
                                id = System.currentTimeMillis(),
                                label = "《${book.title}》· $chTitle 梳理好啦",
                                isParagraph = false,
                                bookId = bookId,
                                chapterIndex = chapterIdx
                            )
                        )
                    }
                }.onFailure { err ->
                    if (err is kotlinx.coroutines.CancellationException) return@onFailure
                    if (briefResult.isSuccess) {
                        _uiState.update { it.copy(aiPanelLoading = false, aiPanelLoadingDetails = false) }
                        showToast("知识卡片补全失败，已保留摘要与播客稿", ToastLevel.WARN)
                    } else if (aiService.isAuthOrKeyError(err)) {
                        _uiState.update { it.copy(aiPanelLoading = false, aiPanelLoadingDetails = false, aiPanelOpen = false, aiSetupGuideOpen = true) }
                    } else {
                        _uiState.update { it.copy(aiPanelLoading = false, aiPanelLoadingDetails = false, aiPanelError = err.message ?: "AI 梳理生成失败") }
                    }
                }
            }
        }
    }

    fun saveAiSummaryAsNote() {
        val s = _uiState.value
        val book = s.books.firstOrNull { it.id == s.aiPanelBookId } ?: return
        val rec = s.aiPanelRecord ?: return
        val noteContent = buildString {
            appendLine(rec.summary)
            if (rec.cards.isNotEmpty()) {
                appendLine()
                rec.cards.take(5).forEach { appendLine("· ${it.title}：${it.body}") }
            }
        }.trim()
        saveAiNote(
            bookId = book.id,
            chapterIdx = if (s.aiPanelIsBookLevel) 0 else s.aiPanelChapterIndex,
            chapterTitle = if (s.aiPanelIsBookLevel) "全书梳理" else rec.title,
            title = rec.headline.ifBlank { rec.title },
            content = noteContent
        )
    }

    fun saveParagraphAiAsNote(replyText: String) {
        val s = _uiState.value
        val bookId = s.paraAiBookId ?: s.activeReadingBookId ?: s.aiPanelBookId ?: return
        val content = "原文：「${s.paraAiSelectedText.take(120)}${if (s.paraAiSelectedText.length > 120) "…" else ""}」\n\n小荟解读：\n$replyText"
        saveAiNote(
            bookId = bookId,
            chapterIdx = s.books.firstOrNull { it.id == bookId }?.currentChapter ?: 0,
            chapterTitle = s.paraAiChapterTitle,
            title = "精读笔记 · ${s.paraAiSelectedText.take(14)}",
            content = content
        )
    }

    private fun saveAiNote(bookId: String, chapterIdx: Int, chapterTitle: String, title: String, content: String) {
        val exists = _uiState.value.marks.any {
            it.isAiNote && it.bookId == bookId && it.noteTitle == title && it.quoteText == content
        }
        if (exists) {
            showToast("这条笔记已经在「我的笔记」里啦", ToastLevel.INFO)
            return
        }
        val entry = BookmarkEntry(
            id = "note_" + UUID.randomUUID().toString().take(8),
            bookId = bookId,
            chapterIndex = chapterIdx,
            chapterTitle = chapterTitle,
            pageIndex = 0,
            quoteText = content,
            isExcerpt = true,
            createdAt = System.currentTimeMillis(),
            isAiNote = true,
            noteTitle = title
        )
        _uiState.update { s -> s.copy(marks = listOf(entry) + s.marks) }
        persistCurrentState()
        showToast("已存为读书笔记，可在目录「我的笔记」回看", ToastLevel.SUCCESS)
    }

    fun closeAiPanel() {
        _uiState.update { it.copy(aiPanelOpen = false) }
    }

    fun askAiPanelFollowUp(question: String) {
        val s = _uiState.value
        val bookId = s.aiPanelBookId ?: return
        val book = s.books.firstOrNull { it.id == bookId } ?: return
        val rec = s.aiPanelRecord ?: return
        val priorHistory = s.aiFollowUpHistory
        val excerpt = if (s.aiPanelIsBookLevel) {
            readChapterText(bookId, book.currentChapter)
        } else {
            readChapterText(bookId, s.aiPanelChapterIndex)
        }

        _uiState.update {
            it.copy(
                aiFollowUpHistory = priorHistory + ChatTurn("user", question),
                aiFollowUpStreaming = "",
                aiFollowUpAsking = true
            )
        }

        aiFollowUpJob?.cancel()
        aiFollowUpJob = viewModelScope.launch {
            runCatching {
                aiService.streamSummaryFollowUp(
                    config = _uiState.value.aiConfig,
                    bookTitle = book.title,
                    summaryRecord = rec,
                    chapterRawExcerpt = excerpt,
                    history = priorHistory.takeLast(7),
                    question = question,
                    onStreamUpdate = { live ->
                        _uiState.update { it.copy(aiFollowUpStreaming = live) }
                    }
                )
            }.onSuccess { finalAns ->
                _uiState.update { cur ->
                    cur.copy(
                        aiFollowUpHistory = cur.aiFollowUpHistory + ChatTurn("assistant", finalAns),
                        aiFollowUpStreaming = "",
                        aiFollowUpAsking = false
                    )
                }
            }.onFailure { err ->
                if (err is kotlinx.coroutines.CancellationException) return@onFailure
                _uiState.update { cur ->
                    cur.copy(
                        aiFollowUpHistory = cur.aiFollowUpHistory + ChatTurn("assistant", "回答失败：${err.message}"),
                        aiFollowUpStreaming = "",
                        aiFollowUpAsking = false
                    )
                }
            }
        }
    }

    fun exportCurrentAiRecordMarkdown(): String {
        val s = _uiState.value
        val book = s.books.firstOrNull { it.id == s.aiPanelBookId }
        val rec = s.aiPanelRecord ?: return ""
        return aiService.exportRecordToMarkdown(
            bookTitle = book?.title ?: "藏书",
            record = rec,
            followUpHistory = s.aiFollowUpHistory
        )
    }

    // 段落 AI 解读（优先本地缓存秒开，支持手动刷新与后台完成通知）
    fun openParagraphAi(
        bookId: String,
        chapterTitle: String,
        selectedPara: String,
        beforeCtx: String,
        afterCtx: String
    ) {
        val cachedTurns = storage.loadParagraphAiHistory(bookId, chapterTitle, selectedPara)
        if (cachedTurns == null && !ensureAiConfiguredOrGuide()) return
        paraAiJob?.cancel()
        _uiState.update {
            it.copy(
                paraAiOpen = true,
                paraAiBookId = bookId,
                paraAiChapterTitle = chapterTitle,
                paraAiSelectedText = selectedPara,
                paraAiBeforeCtx = beforeCtx,
                paraAiAfterCtx = afterCtx,
                paraAiHistory = cachedTurns ?: emptyList(),
                paraAiStreaming = "",
                paraAiLoading = cachedTurns == null,
                paraAiError = null
            )
        }
        if (cachedTurns == null) {
            triggerParagraphAiRequest(userFollowUp = null)
        }
    }

    fun triggerParagraphAiRequest(userFollowUp: String?) {
        val s = _uiState.value
        val targetBookId = s.paraAiBookId ?: s.activeReadingBookId ?: s.aiPanelBookId
        val book = s.books.firstOrNull { it.id == targetBookId } ?: return
        if (!ensureAiConfiguredOrGuide()) return
        val priorHistory = if (userFollowUp != null) {
            s.paraAiHistory + ChatTurn("user", userFollowUp)
        } else emptyList()
        val targetChapterTitle = s.paraAiChapterTitle
        val targetSelected = s.paraAiSelectedText
        val targetBefore = s.paraAiBeforeCtx
        val targetAfter = s.paraAiAfterCtx

        _uiState.update {
            it.copy(
                paraAiHistory = priorHistory,
                paraAiStreaming = "",
                paraAiLoading = true,
                paraAiError = null
            )
        }

        paraAiJob?.cancel()
        paraAiJob = viewModelScope.launch {
            runCatching {
                aiService.streamParagraphInterpretation(
                    config = _uiState.value.aiConfig,
                    bookTitle = book.title,
                    author = book.author,
                    chapterTitle = targetChapterTitle,
                    selectedParagraph = targetSelected,
                    beforeContext = targetBefore,
                    afterContext = targetAfter,
                    history = priorHistory.takeLast(7),
                    userQuestion = userFollowUp,
                    onStreamUpdate = { live ->
                        _uiState.update { it.copy(paraAiStreaming = live) }
                    }
                )
            }.onSuccess { ans ->
                val updatedHistory = priorHistory + ChatTurn("assistant", ans)
                withContext(Dispatchers.IO) {
                    storage.saveParagraphAiHistory(book.id, targetChapterTitle, targetSelected, updatedHistory)
                }
                val cur = _uiState.value
                _uiState.update {
                    it.copy(
                        paraAiHistory = updatedHistory,
                        paraAiStreaming = "",
                        paraAiLoading = false,
                        aiCacheVersionTick = it.aiCacheVersionTick + 1
                    )
                }
                if (!cur.paraAiOpen) {
                    postAiReadyBanner(
                        PendingAiReadyBanner(
                            id = System.currentTimeMillis(),
                            label = "《${book.title}》段落精读完成",
                            isParagraph = true,
                            bookId = book.id,
                            chapterTitle = targetChapterTitle,
                            selectedText = targetSelected,
                            beforeCtx = targetBefore,
                            afterCtx = targetAfter
                        )
                    )
                }
            }.onFailure { err ->
                if (err is kotlinx.coroutines.CancellationException) return@onFailure
                if (aiService.isAuthOrKeyError(err)) {
                    _uiState.update { it.copy(paraAiStreaming = "", paraAiLoading = false, paraAiOpen = false, aiSetupGuideOpen = true) }
                } else {
                    _uiState.update {
                        it.copy(
                            paraAiStreaming = "",
                            paraAiLoading = false,
                            paraAiError = err.message ?: "段落解读失败"
                        )
                    }
                }
            }
        }
    }

    fun closeParagraphAi() {
        _uiState.update { it.copy(paraAiOpen = false) }
    }

    // ==================== 规格 4.4 后台静默预生成（章停留 5s + 新书每 1.2s 串行导图） ====================

    fun onChapterDwellPrefetchTrigger(bookId: String, chapterIndex: Int) {
        val s = _uiState.value
        if (!canRunSilentPrefetch(s.aiConfig) || !s.aiConfig.prefetchChapterSummary) return
        if (s.activeReadingBookId != bookId) return
        if (s.aiPanelOpen || s.paraAiOpen || s.aiSettingsOpen) return
        if (s.isAnyBackgroundAiGenerating || s.aiPanelLoading) return
        if (isChapterAiCached(bookId, chapterIndex)) return

        val book = s.books.firstOrNull { it.id == bookId } ?: return
        if (book.isFixedLayout) return
        val body = readChapterText(bookId, chapterIndex)
        if (body.length < 20) return

        _uiState.update { it.copy(isAnyBackgroundAiGenerating = true) }
        viewModelScope.launch {
            runCatching {
                aiService.generateChapterSummary(
                    config = _uiState.value.aiConfig,
                    book = book,
                    chapterIndex = chapterIndex,
                    rawChapterBody = body
                )
            }.onSuccess { rec ->
                storage.putAiRecord(bookId, rec)
                _uiState.update { cur ->
                    cur.copy(
                        isAnyBackgroundAiGenerating = false,
                        aiCacheVersionTick = cur.aiCacheVersionTick + 1
                    )
                }
            }.onFailure {
                _uiState.update { it.copy(isAnyBackgroundAiGenerating = false) }
            }
        }
    }

    fun onChapterHalfwayPrefetchNext(bookId: String, nextChapterIndex: Int) {
        val s = _uiState.value
        if (!canRunSilentPrefetch(s.aiConfig) || !s.aiConfig.prefetchNextChapter) return
        if (s.activeReadingBookId != bookId) return
        if (s.isAnyBackgroundAiGenerating || s.aiPanelLoading) return
        val book = s.books.firstOrNull { it.id == bookId } ?: return
        if (book.isFixedLayout || nextChapterIndex !in book.chapters.indices) return
        if (isChapterAiCached(bookId, nextChapterIndex)) return
        val inflightKey = "$bookId#$nextChapterIndex"
        if (!inFlightNextChapterKeys.add(inflightKey)) return
        val body = readChapterText(bookId, nextChapterIndex)
        if (body.length < 20) {
            inFlightNextChapterKeys.remove(inflightKey)
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val rec = aiService.generateChapterSummary(
                    config = _uiState.value.aiConfig,
                    book = book,
                    chapterIndex = nextChapterIndex,
                    rawChapterBody = body
                )
                storage.putAiRecord(bookId, rec)
                _uiState.update { cur -> cur.copy(aiCacheVersionTick = cur.aiCacheVersionTick + 1) }
            } catch (_: Throwable) {
            } finally {
                inFlightNextChapterKeys.remove(inflightKey)
            }
        }
    }

    private fun startBookMindMapPrefetchWorker() {
        viewModelScope.launch(Dispatchers.IO) {
            for (bookId in bookMindMapPrefetchQueue) {
                delay(_uiState.value.aiConfig.bookQueueIntervalMs.coerceAtLeast(1200L))
                val s = _uiState.value
                if (!canRunSilentPrefetch(s.aiConfig) || !s.aiConfig.prefetchBookMindMap) continue
                if (storage.getAiRecord(bookId, "book", touchUsedAt = false) != null) continue
                val book = s.books.firstOrNull { it.id == bookId } ?: continue
                if (book.isFixedLayout) continue

                runCatching {
                    val archive = storage.loadBookAiArchive(bookId)
                    val rec = aiService.generateBookSummary(
                        config = s.aiConfig,
                        book = book,
                        cachedChapterRecords = archive.values,
                        readChapterBody = { idx -> readChapterText(bookId, idx) }
                    )
                    storage.putAiRecord(bookId, rec)
                    _uiState.update { cur -> cur.copy(aiCacheVersionTick = cur.aiCacheVersionTick + 1) }
                }
            }
        }
    }

    // ==================== AI 设置与连接测试 ====================

    fun setAiSettingsOpen(open: Boolean) {
        _uiState.update { it.copy(aiSettingsOpen = open, aiTestStatus = null) }
    }

    fun saveAiConfig(newCfg: AiConfig, showConfirmToast: Boolean = true) {
        _uiState.update { it.copy(aiConfig = newCfg) }
        persistCurrentState()
        if (showConfirmToast) showToast("AI 设置已保存", ToastLevel.SUCCESS)
    }

    fun testAiConnection(draftConfig: AiConfig) {
        _uiState.update { it.copy(aiTesting = true, aiTestStatus = "正在请求连通性验证…") }
        viewModelScope.launch {
            val (ok, msg) = aiService.testConnection(draftConfig)
            _uiState.update { it.copy(aiTesting = false, aiTestStatus = msg) }
            showToast(msg, if (ok) ToastLevel.SUCCESS else ToastLevel.WARN)
        }
    }

    suspend fun testSingleAiEndpoint(
        endpoint: com.shuhui.reader.core.ai.AiChannelEndpoint,
        customHeadersJson: String = ""
    ): Pair<Boolean, String> = aiService.testSingleEndpoint(endpoint, customHeadersJson)

    suspend fun fetchAiModels(
        endpoint: com.shuhui.reader.core.ai.AiChannelEndpoint,
        customHeadersJson: String = ""
    ): Result<List<String>> = aiService.fetchAvailableModels(endpoint, customHeadersJson)

    fun clearAllAiCache() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { storage.clearAllAiCache() }
            _uiState.update {
                it.copy(
                    rankAi = emptyMap(),
                    aiPanelRecord = null,
                    aiCacheVersionTick = it.aiCacheVersionTick + 1
                )
            }
            persistCurrentState()
            showToast("已清空全部本地 AI 压缩缓存（本书术语表已保留）", ToastLevel.SUCCESS)
        }
    }

    // ==================== 本地离线翻译 (Hy-MT3 1.8B) 与划词/选段翻译 ====================

    fun cancelOfflineTranslateDownload() {
        offlineTranslateManager.cancelDownload()
        showToast("已取消下载，已保留分片进度便于续传", ToastLevel.INFO)
    }

    fun cancelOfflineTtsDownload() {
        offlineTtsManager.cancelDownload()
        showToast("已取消下载，已保留分片进度便于续传", ToastLevel.INFO)
    }

    fun clearOfflineTranslateModel() {
        val nextPrefs = _uiState.value.prefs.copy(offlineTranslateEnabled = false)
        _uiState.update { it.copy(prefs = nextPrefs) }
        persistCurrentState()
        offlineTranslateManager.disableAndDelete()
        showToast("已清理 Hy-MT3 1.8B 离线翻译模型", ToastLevel.SUCCESS)
    }

    fun clearOfflineTtsModel() {
        val nextPrefs = _uiState.value.prefs.copy(offlineTtsEnabled = false)
        _uiState.update { it.copy(prefs = nextPrefs) }
        persistCurrentState()
        offlineTtsManager.disableAndDelete()
        showToast("已清理 Sherpa-ONNX 离线听书模型", ToastLevel.SUCCESS)
    }

    fun clearBilingualAndTempCache() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { storage.clearBilingualAndTempCache() }
            _bilingualTranslations.value = emptyMap()
            _uiState.update { it.copy(aiCacheVersionTick = it.aiCacheVersionTick + 1) }
            showToast("已清理双语译文与临时导入缓存", ToastLevel.SUCCESS)
        }
    }

    fun toggleOfflineTranslate(enabled: Boolean) {
        val nextPrefs = _uiState.value.prefs.copy(offlineTranslateEnabled = enabled)
        _uiState.update { it.copy(prefs = nextPrefs) }
        persistCurrentState()
        if (enabled) {
            offlineTranslateManager.enableAndPrepare()
            showToast("已开启本地离线翻译，正在准备 Hy-MT3 1.8B 模型…", ToastLevel.INFO)
        } else {
            offlineTranslateManager.disableAndDelete()
            showToast("已关闭本地离线翻译并删除模型释放空间", ToastLevel.SUCCESS)
        }
    }

    fun toggleOfflineTts(enabled: Boolean) {
        val nextPrefs = _uiState.value.prefs.copy(offlineTtsEnabled = enabled)
        _uiState.update { it.copy(prefs = nextPrefs) }
        persistCurrentState()
        if (enabled) {
            offlineTtsManager.enableAndPrepare()
            showToast("已开启 Sherpa-ONNX 离线听书，正在准备语音模型…", ToastLevel.INFO)
        } else {
            offlineTtsManager.disableAndDelete()
            showToast("已切回系统 TTS 并清理离线语音模型", ToastLevel.SUCCESS)
        }
    }

    fun selectOfflineTtsSpeaker(speakerId: Int) {
        val safeSid = speakerId.coerceIn(45, 52)
        val nextPrefs = _uiState.value.prefs.copy(offlineTtsSpeakerId = safeSid)
        _uiState.update { it.copy(prefs = nextPrefs) }
        persistCurrentState()
        val voice = com.shuhui.reader.core.tts.SherpaOnnxTtsManager.CHINESE_VOICES.firstOrNull { it.sid == safeSid }
        if (voice != null) {
            showToast("已切换音色：${voice.label}（${voice.genderTag} · ${voice.styleHint}）", ToastLevel.INFO)
        }
        val st = ttsController.state.value
        if (st.isPlaying && st.currentParagraphIndex >= 0) {
            ttsController.startFromParagraph(st.currentParagraphIndex)
        }
    }

    // ==================== 找书页 AI 对话荐书（真实阅读画像 + 榜单联动 + 跨会话记忆 + 避雷反馈） ====================

    fun buildReadingTasteProfile(state: ShuHuiAppUiState = _uiState.value): ReadingTasteProfile {
        val excludedSet = state.aiRecoExcludedBookIds.toSet()
        val eligible = state.books.filter { it.id !in excludedSet }
        val favorites = eligible
            .filter { it.totalReadMinutes >= 5 || it.progress >= 0.08f }
            .sortedByDescending { it.totalReadMinutes * 2 + (it.progress * 120).toInt() }
            .take(6)
        val now = System.currentTimeMillis()
        val dusty = eligible
            .filter { it.progress < 0.05f && it.totalReadMinutes < 5 && (now - it.addedAt) > 2L * 86_400_000L }
            .take(5)
        val topAuthors = (favorites.ifEmpty { eligible })
            .map { it.author.trim() }
            .filter { it.isNotEmpty() && it != "佚名" && it != "本地导入" && it != "未知作者" }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .map { it.key }
            .take(4)
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
        val avgMins = (0..6).map { offset ->
            val cal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -offset) }
            state.days[fmt.format(cal.time)]?.minutes ?: 0
        }.average().toInt()
        val highlights = state.marks
            .filter { it.isExcerpt && it.quoteText.isNotBlank() && it.bookId !in excludedSet }
            .sortedByDescending { it.createdAt }
            .take(4)
            .map { it.quoteText.trim().take(60) }

        val summaryParts = buildList {
            if (favorites.isNotEmpty()) add("${favorites.size} 本在读/爱看")
            if (avgMins > 0) add("日均 ${avgMins} 分钟")
            if (highlights.isNotEmpty()) add("${highlights.size} 条划线偏好")
        }
        val summaryLine = if (summaryParts.isEmpty()) {
            "说说你想看的书，小荟会慢慢记住你的口味"
        } else {
            "已参考你的阅读画像 · ${summaryParts.joinToString(" · ")}"
        }

        val promptText = buildString {
            if (favorites.isNotEmpty()) {
                appendLine("- 真爱/在读：${favorites.joinToString("、") { "《${it.title}》(${(it.progress * 100).toInt()}%/${it.totalReadMinutes}分钟)" }}")
            }
            if (dusty.isNotEmpty()) {
                appendLine("- 导入后很少打开（慎推同类硬骨头）：${dusty.joinToString("、") { "《${it.title}》" }}")
            }
            if (topAuthors.isNotEmpty()) {
                appendLine("- 偏好作者：${topAuthors.joinToString("、")}")
            }
            if (avgMins > 0) {
                val pace = when {
                    avgMins < 20 -> "碎片轻读（优先短小好入戏的作品）"
                    avgMins < 50 -> "稳定日常阅读"
                    else -> "沉浸长时阅读（可接受扎实大部头）"
                }
                appendLine("- 近期节奏：日均约 $avgMins 分钟 → $pace")
            }
            if (highlights.isNotEmpty()) {
                appendLine("- 近期划线品味：${highlights.joinToString(" / ") { "「$it」" }}")
            }
            if (eligible.isNotEmpty()) {
                appendLine("- 书架已有（请避开重复推荐）：${eligible.take(20).joinToString("、") { "《${it.title}》" }}")
            }
        }.trim()

        return ReadingTasteProfile(
            summaryLine = summaryLine,
            avgDailyMinutes = avgMins,
            favoriteBookIds = favorites.map { it.id },
            favoriteTitles = favorites.map { it.title },
            dustyTitles = dusty.map { it.title },
            topAuthors = topAuthors,
            highlightSamples = highlights,
            promptText = promptText
        )
    }

    private fun persistAiRecoMemory() {
        val s = _uiState.value
        val snapshot = AiRecoMemory(
            history = s.aiRecoHistory.takeLast(12),
            dismissedTitles = s.aiRecoDismissedTitles.distinct().takeLast(60),
            excludedProfileBookIds = s.aiRecoExcludedBookIds.distinct()
        )
        viewModelScope.launch(Dispatchers.IO) {
            storage.saveAiRecoMemory(snapshot)
        }
    }

    fun dismissRecommendedBook(rawTitle: String) {
        val clean = rawTitle.trim()
        if (clean.isEmpty()) return
        _uiState.update { s ->
            val next = (s.aiRecoDismissedTitles + clean).distinct().takeLast(60)
            s.copy(aiRecoDismissedTitles = next)
        }
        persistAiRecoMemory()
        showToast("已记住：《$clean》以后不再推荐", ToastLevel.INFO)
    }

    fun restoreDismissedBook(rawTitle: String) {
        val clean = rawTitle.trim()
        _uiState.update { s ->
            s.copy(aiRecoDismissedTitles = s.aiRecoDismissedTitles.filterNot { it == clean })
        }
        persistAiRecoMemory()
    }

    fun toggleExcludeBookFromProfile(bookId: String) {
        _uiState.update { s ->
            val next = if (bookId in s.aiRecoExcludedBookIds) {
                s.aiRecoExcludedBookIds - bookId
            } else {
                s.aiRecoExcludedBookIds + bookId
            }
            s.copy(aiRecoExcludedBookIds = next)
        }
        persistAiRecoMemory()
    }

    fun sendAiBookRecommendation(rawPrompt: String) {
        val clean = rawPrompt.trim()
        if (clean.isEmpty() || _uiState.value.aiRecoLoading) return
        if (!ensureAiConfiguredOrGuide()) return
        val s = _uiState.value
        val prior = s.aiRecoHistory
        val profile = buildReadingTasteProfile(s)
        val rankingContext = s.rankings.take(15)
            .joinToString("；") { "《${it.title}》(${it.author}/${it.rating})" }
        val alreadyRec = prior.filter { it.role == "assistant" }
            .flatMap { Regex("""《([^《》\n]{1,28})》""").findAll(it.content).map { m -> m.groupValues[1].trim() }.toList() }
            .distinct()

        _uiState.update {
            it.copy(
                aiRecoHistory = (prior + ChatTurn("user", clean)).takeLast(12),
                aiRecoStreaming = "",
                aiRecoLoading = true,
                aiRecoError = null
            )
        }
        persistAiRecoMemory()

        aiRecoJob?.cancel()
        aiRecoJob = viewModelScope.launch {
            runCatching {
                aiService.streamBookRecommendationChat(
                    config = _uiState.value.aiConfig,
                    history = prior.takeLast(8),
                    shelfTitles = s.books.map { it.title },
                    userMessage = clean,
                    readingProfileText = profile.promptText,
                    rankingContextText = rankingContext,
                    dismissedTitles = s.aiRecoDismissedTitles,
                    alreadyRecommendedTitles = alreadyRec,
                    onStreamUpdate = { live ->
                        _uiState.update { it.copy(aiRecoStreaming = live) }
                    }
                )
            }.onSuccess { finalAns ->
                _uiState.update { cur ->
                    cur.copy(
                        aiRecoHistory = (cur.aiRecoHistory + ChatTurn("assistant", finalAns)).takeLast(12),
                        aiRecoStreaming = "",
                        aiRecoLoading = false
                    )
                }
                persistAiRecoMemory()
            }.onFailure { err ->
                if (err is kotlinx.coroutines.CancellationException) return@onFailure
                _uiState.update { cur ->
                    cur.copy(
                        aiRecoStreaming = "",
                        aiRecoLoading = false,
                        aiRecoError = err.message ?: "AI 荐书请求失败，请检查 AI 设置"
                    )
                }
            }
        }
    }

    fun clearAiBookRecommendationHistory() {
        _uiState.update {
            it.copy(
                aiRecoHistory = emptyList(),
                aiRecoStreaming = "",
                aiRecoLoading = false,
                aiRecoError = null
            )
        }
        persistAiRecoMemory()
    }

    // ==================== 网文书源管理、exploreUrl 发现榜与跨源搜索 ====================

    fun setWebNovelSourceManagerOpen(open: Boolean) {
        _uiState.update { it.copy(webNovelSourceManagerOpen = open) }
    }

    private fun sortWebNovelSources(list: List<com.shuhui.reader.core.webnovel.WebNovelSource>): List<com.shuhui.reader.core.webnovel.WebNovelSource> {
        return list.sortedWith(
            compareByDescending<com.shuhui.reader.core.webnovel.WebNovelSource> { it.lastStatusOk == true }
                .thenByDescending { it.hasStaticExplore }
                .thenByDescending { !it.requiresJsOrXpath }
                .thenBy { it.lastLatencyMs ?: Long.MAX_VALUE }
                .thenByDescending { it.enabled }
        )
    }

    private var webNovelCheckJob: Job? = null
    private val inFlightWebNovelChapterKeys: MutableSet<String> =
        java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap())

    fun startBatchCheckWebNovelSources() {
        if (_uiState.value.webNovelChecking) {
            webNovelCheckJob?.cancel()
            _uiState.update { it.copy(webNovelChecking = false) }
            showToast("已停止检测", ToastLevel.INFO)
            return
        }
        val candidates = _uiState.value.webNovelSources.filter { !it.requiresWebViewOnly }
        if (candidates.isEmpty()) {
            showToast("当前没有可检测的兼容书源", ToastLevel.INFO)
            return
        }
        _uiState.update {
            it.copy(
                webNovelChecking = true,
                webNovelCheckDone = 0,
                webNovelCheckTotal = candidates.size,
                webNovelCheckOkCount = 0
            )
        }
        webNovelCheckJob = viewModelScope.launch {
            val resultMap = java.util.concurrent.ConcurrentHashMap<String, Pair<Boolean, Long>>()
            val doneCounter = java.util.concurrent.atomic.AtomicInteger(0)
            val okCounter = java.util.concurrent.atomic.AtomicInteger(0)
            try {
                com.shuhui.reader.core.webnovel.WebNovelSourceEngine.batchCheckSources(
                    sources = candidates,
                    concurrency = 8
                ) { id, ok, ms ->
                    resultMap[id] = ok to ms
                    val doneNow = doneCounter.incrementAndGet()
                    val okNow = if (ok) okCounter.incrementAndGet() else okCounter.get()
                    if (doneNow % 4 == 0 || doneNow == candidates.size) {
                        _uiState.update {
                            it.copy(
                                webNovelCheckDone = doneNow,
                                webNovelCheckOkCount = okNow
                            )
                        }
                    }
                }
                val updated = sortWebNovelSources(
                    _uiState.value.webNovelSources.map { src ->
                        val r = resultMap[src.id]
                        if (r != null) src.copy(lastStatusOk = r.first, lastLatencyMs = r.second, enabled = r.first)
                        else src.copy(enabled = false)
                    }
                )
                _uiState.update {
                    it.copy(
                        webNovelSources = updated,
                        webNovelChecking = false
                    )
                }
                withContext(Dispatchers.IO) { storage.saveWebNovelSources(updated) }
                showToast("检测完成：可用 ${okCounter.get()} 个（已自动启用并置顶）", ToastLevel.SUCCESS)
            } catch (ce: kotlinx.coroutines.CancellationException) {
                _uiState.update { it.copy(webNovelChecking = false) }
                throw ce
            }
        }
    }

    fun deleteFailedWebNovelSources() {
        val before = _uiState.value.webNovelSources.size
        val kept = sortWebNovelSources(_uiState.value.webNovelSources.filterNot { it.lastStatusOk == false })
        val removed = before - kept.size
        if (removed <= 0) {
            showToast("暂无已标记失效的书源，请先一键检测", ToastLevel.INFO)
            return
        }
        _uiState.update { it.copy(webNovelSources = kept) }
        viewModelScope.launch(Dispatchers.IO) { storage.saveWebNovelSources(kept) }
        showToast("已清理 $removed 个失效书源，剩余 ${kept.size} 个", ToastLevel.SUCCESS)
    }

    private fun mergeAndSaveWebNovelSources(newSources: List<com.shuhui.reader.core.webnovel.WebNovelSource>) {
        if (newSources.isEmpty()) {
            showToast("未识别到有效的 Legado 书源规则", ToastLevel.WARN)
            return
        }
        val existing = _uiState.value.webNovelSources
        val merged = sortWebNovelSources((existing + newSources).distinctBy { it.baseUrl.trimEnd('/') + "|" + it.name })
        _uiState.update { it.copy(webNovelSources = merged) }
        viewModelScope.launch(Dispatchers.IO) { storage.saveWebNovelSources(merged) }
        val addedCount = (merged.size - existing.size).coerceAtLeast(0)
        val staticCount = merged.count { !it.requiresJsOrXpath }
        showToast("已导入 $addedCount 个书源（静态兼容 $staticCount 个已置顶）", ToastLevel.SUCCESS)
        // 自动加载首个静态可解析 exploreUrl 的发现榜
        val firstExploreSrc = merged.firstOrNull { it.enabled && it.hasStaticExplore }
        if (firstExploreSrc != null) {
            val firstCat = firstExploreSrc.exploreCategories.first()
            _uiState.update { it.copy(webNovelActiveSourceId = firstExploreSrc.id, webNovelActiveExploreTitle = firstCat.title) }
            selectWebNovelExploreCategory(firstCat)
        }
    }

    fun keepOnlyStaticWebNovelSources() {
        val next = sortWebNovelSources(
            _uiState.value.webNovelSources.map { it.copy(enabled = !it.requiresJsOrXpath) }
        )
        _uiState.update { it.copy(webNovelSources = next) }
        viewModelScope.launch(Dispatchers.IO) { storage.saveWebNovelSources(next) }
        showToast("已仅启用 ${next.count { it.enabled }} 个静态兼容书源", ToastLevel.SUCCESS)
    }

    fun importWebNovelSourcesFromJson(rawJson: String) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    com.shuhui.reader.core.webnovel.WebNovelSourceEngine.parseSourcesFromJson(rawJson)
                }
            }.onSuccess { mergeAndSaveWebNovelSources(it) }
                .onFailure { showToast("书源解析失败：${it.message?.take(48)}", ToastLevel.WARN) }
        }
    }

    fun importWebNovelSourcesFromUrl(url: String) {
        viewModelScope.launch {
            showToast("正在拉取订阅书源…", ToastLevel.INFO)
            runCatching {
                com.shuhui.reader.core.webnovel.WebNovelSourceEngine.importSourcesFromUrl(url)
            }.onSuccess { mergeAndSaveWebNovelSources(it) }
                .onFailure { showToast("订阅导入失败：${it.message?.take(48)}", ToastLevel.WARN) }
        }
    }

    fun importWebNovelSourcesFromUri(uri: Uri) {
        viewModelScope.launch {
            runCatching {
                val raw = withContext(Dispatchers.IO) {
                    getApplication<Application>().contentResolver.openInputStream(uri)?.use {
                        it.bufferedReader(Charsets.UTF_8).readText()
                    }.orEmpty()
                }
                com.shuhui.reader.core.webnovel.WebNovelSourceEngine.parseSourcesFromJson(raw)
            }.onSuccess { mergeAndSaveWebNovelSources(it) }
                .onFailure { showToast("读取 JSON 失败：${it.message?.take(48)}", ToastLevel.WARN) }
        }
    }

    fun toggleWebNovelSource(sourceId: String, enabled: Boolean) {
        val next = _uiState.value.webNovelSources.map { if (it.id == sourceId) it.copy(enabled = enabled) else it }
        _uiState.update { it.copy(webNovelSources = next) }
        viewModelScope.launch(Dispatchers.IO) { storage.saveWebNovelSources(next) }
    }

    fun testWebNovelSource(sourceId: String) {
        val src = _uiState.value.webNovelSources.firstOrNull { it.id == sourceId } ?: return
        viewModelScope.launch {
            val (ok, ms) = com.shuhui.reader.core.webnovel.WebNovelSourceEngine.testSource(src)
            val next = _uiState.value.webNovelSources.map {
                if (it.id == sourceId) it.copy(lastStatusOk = ok, lastLatencyMs = ms) else it
            }
            _uiState.update { it.copy(webNovelSources = next) }
            withContext(Dispatchers.IO) { storage.saveWebNovelSources(next) }
            showToast(if (ok) "${src.name} 连通正常（${ms}ms）" else "${src.name} 连接失败", if (ok) ToastLevel.SUCCESS else ToastLevel.WARN)
        }
    }

    fun deleteWebNovelSource(sourceId: String) {
        val next = _uiState.value.webNovelSources.filterNot { it.id == sourceId }
        _uiState.update {
            it.copy(
                webNovelSources = next,
                webNovelActiveSourceId = if (it.webNovelActiveSourceId == sourceId) null else it.webNovelActiveSourceId
            )
        }
        viewModelScope.launch(Dispatchers.IO) { storage.saveWebNovelSources(next) }
    }

    fun selectWebNovelSource(sourceId: String?) {
        val targetSrc = if (sourceId != null) {
            _uiState.value.webNovelSources.firstOrNull { it.id == sourceId }
        } else {
            _uiState.value.webNovelSources.firstOrNull { it.enabled && it.exploreCategories.isNotEmpty() }
        }
        val firstCat = targetSrc?.exploreCategories?.firstOrNull()
        _uiState.update {
            it.copy(
                webNovelActiveSourceId = sourceId,
                webNovelActiveExploreTitle = firstCat?.title
            )
        }
        if (firstCat != null) {
            selectWebNovelExploreCategory(firstCat)
        }
    }

    fun selectWebNovelExploreCategory(category: com.shuhui.reader.core.webnovel.WebNovelExploreCategory) {
        val activeId = _uiState.value.webNovelActiveSourceId
        val src = (if (activeId != null) _uiState.value.webNovelSources.firstOrNull { it.id == activeId } else null)
            ?: _uiState.value.webNovelSources.firstOrNull { it.enabled && it.exploreCategories.any { c -> c.title == category.title } }
            ?: return
        _uiState.update { it.copy(webNovelActiveExploreTitle = category.title, webNovelSearching = true) }
        webNovelSearchJob?.cancel()
        webNovelExploreJob?.cancel()
        webNovelExploreJob = viewModelScope.launch {
            runCatching {
                com.shuhui.reader.core.webnovel.WebNovelSourceEngine.fetchExploreRanking(src, category)
            }.onSuccess { list ->
                _uiState.update { it.copy(webNovelResults = list, webNovelSearching = false) }
            }.onFailure { err ->
                if (err is kotlinx.coroutines.CancellationException) return@onFailure
                _uiState.update { it.copy(webNovelSearching = false) }
                showToast("发现榜拉取失败：${err.message?.take(40)}", ToastLevel.WARN)
            }
        }
    }

    fun searchWebNovels(query: String) {
        val q = query.trim()
        if (q.isEmpty()) return
        if (_uiState.value.webNovelSources.none { it.enabled }) {
            setWebNovelSourceManagerOpen(true)
            showToast("请先导入并启用至少一个网文书源", ToastLevel.INFO)
            return
        }
        _uiState.update { it.copy(webNovelSearching = true, webNovelActiveExploreTitle = null, webNovelResults = emptyList()) }
        webNovelExploreJob?.cancel()
        webNovelSearchJob?.cancel()
        webNovelSearchJob = viewModelScope.launch {
            runCatching {
                com.shuhui.reader.core.webnovel.WebNovelSourceEngine.searchAcrossSourcesStreaming(
                    sources = _uiState.value.webNovelSources,
                    query = q,
                    activeSourceId = _uiState.value.webNovelActiveSourceId
                ) { partial ->
                    _uiState.update { cur ->
                        cur.copy(webNovelResults = partial, webNovelSearching = false)
                    }
                }
            }.onSuccess { list ->
                _uiState.update { it.copy(webNovelResults = list, webNovelSearching = false) }
                if (list.isEmpty()) showToast("未在已启用书源搜到《$q》", ToastLevel.INFO)
            }.onFailure { err ->
                if (err is kotlinx.coroutines.CancellationException) return@onFailure
                _uiState.update { it.copy(webNovelSearching = false) }
                showToast("网文搜索失败：${err.message?.take(40)}", ToastLevel.WARN)
            }
        }
    }

    fun openWebNovelAndCacheToShelf(item: com.shuhui.reader.core.webnovel.WebNovelSearchResult) {
        val src = _uiState.value.webNovelSources.firstOrNull { it.id == item.sourceId } ?: return
        val existing = _uiState.value.books.firstOrNull {
            (it.webNovelBookUrl != null && it.webNovelBookUrl == item.bookUrl) ||
                (it.title == item.title && it.author == item.author)
        }
        if (existing != null) {
            openBookReader(existing)
            return
        }
        viewModelScope.launch {
            showToast("正在拉取《${item.title}》完整目录并缓存前 3 章…", ToastLevel.INFO)
            runCatching {
                val detail = com.shuhui.reader.core.webnovel.WebNovelSourceEngine.fetchBookDetail(src, item)
                if (detail.chapters.isEmpty()) throw IllegalStateException("该书源未解析出目录，请尝试更换其他书源")
                val initialCacheCount = minOf(3, detail.chapters.size)
                val cachedTriples = detail.chapters.take(initialCacheCount).map { ch ->
                    val text = runCatching {
                        com.shuhui.reader.core.webnovel.WebNovelSourceEngine.fetchChapterContent(src, ch.url)
                    }.getOrElse { "（本章加载失败，点击切换章节重试）" }
                    Triple(ch.title, 0, text.ifBlank { "（本章暂无正文）" })
                }
                val bookId = "wn_" + UUID.randomUUID().toString().take(8)
                val (cachedRefs, totalChars) = withContext(Dispatchers.IO) {
                    storage.writeBookChapters(bookId, cachedTriples)
                }
                // 保留完整目录：前 3 章已缓存到 .dat，其余章节记录 remoteUrl 供阅读器按需加载与自动预取
                val fullRefs = detail.chapters.mapIndexed { idx, ch ->
                    if (idx < cachedRefs.size) {
                        cachedRefs[idx].copy(remoteUrl = ch.url)
                    } else {
                        ChapterRef(
                            index = idx,
                            title = ch.title.ifBlank { "第 ${idx + 1} 章" },
                            level = 0,
                            byteOffset = 0L,
                            byteLength = 0,
                            remoteUrl = ch.url
                        )
                    }
                }
                val now = System.currentTimeMillis()
                BookItem(
                    id = bookId,
                    sha256 = "wn_${src.id}_${item.bookUrl.hashCode().toUInt().toString(16)}",
                    title = item.title,
                    author = item.author.ifBlank { src.name },
                    format = BookFormat.TXT,
                    addedAt = now,
                    lastReadAt = now,
                    paletteIndex = ((item.title.hashCode().toLong() and 0x7FFFFFFFL) % BOOK_COVER_PALETTES.size).toInt(),
                    totalChars = totalChars,
                    chapters = fullRefs,
                    webNovelSourceId = src.id,
                    webNovelBookUrl = item.bookUrl,
                    webNovelLatestChapter = detail.chapters.lastOrNull()?.title.orEmpty()
                )
            }.onSuccess { book ->
                _uiState.update { s -> s.copy(books = listOf(book) + s.books) }
                persistCurrentState()
                showToast("已入架（共 ${book.chapters.size} 章，前 3 章已缓存，后续章节按需加载）", ToastLevel.SUCCESS)
                openBookReader(book)
            }.onFailure { err ->
                com.shuhui.reader.core.diagnostics.BugReportManager.recordError("WebNovel", "打开网文《${item.title}》失败", err)
                showToast("打开网文失败：${err.message?.take(48)}", ToastLevel.WARN)
            }
        }
    }

    /**
     * 网文按需懒加载章节 + 后台静默预取下一章（追加写入 .dat，零重写开销）
     */
    fun ensureWebNovelChapterLoaded(bookId: String, chapterIndex: Int, silent: Boolean = false) {
        val book = _uiState.value.books.firstOrNull { it.id == bookId } ?: return
        if (!book.isWebNovel || chapterIndex !in book.chapters.indices) return
        val ref = book.chapters[chapterIndex]
        if (ref.byteLength > 0) {
            // 当前章已缓存，若非静默调用则顺带静默预取下 1 章实现无缝翻章
            if (!silent && chapterIndex + 1 in book.chapters.indices && book.chapters[chapterIndex + 1].byteLength == 0) {
                ensureWebNovelChapterLoaded(bookId, chapterIndex + 1, silent = true)
            }
            return
        }
        val remoteUrl = ref.remoteUrl?.takeIf { it.isNotBlank() } ?: return
        val src = _uiState.value.webNovelSources.firstOrNull { it.id == book.webNovelSourceId } ?: run {
            if (!silent) showToast("原书源已删除，无法加载未缓存章节", ToastLevel.WARN)
            return
        }
        val flightKey = "$bookId#$chapterIndex"
        if (!inFlightWebNovelChapterKeys.add(flightKey)) return

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val rawBody = com.shuhui.reader.core.webnovel.WebNovelSourceEngine.fetchChapterContent(src, remoteUrl)
                val finalBody = rawBody.ifBlank { "（本章暂无正文或书源规则需更新）" }
                val (offset, len) = storage.appendChapterText(bookId, finalBody)
                chapterTextCache.put("${bookId}_$chapterIndex", finalBody)
                withContext(Dispatchers.Main) {
                    _uiState.update { s ->
                        s.copy(
                            books = s.books.map { b ->
                                if (b.id == bookId && chapterIndex in b.chapters.indices) {
                                    val nextChapters = b.chapters.toMutableList()
                                    nextChapters[chapterIndex] = nextChapters[chapterIndex].copy(
                                        byteOffset = offset,
                                        byteLength = len
                                    )
                                    b.copy(
                                        chapters = nextChapters,
                                        totalChars = b.totalChars + finalBody.length
                                    )
                                } else b
                            }
                        )
                    }
                    persistCurrentState()
                    if (!silent && chapterIndex + 1 in book.chapters.indices) {
                        ensureWebNovelChapterLoaded(bookId, chapterIndex + 1, silent = true)
                    }
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (err: Throwable) {
                com.shuhui.reader.core.diagnostics.BugReportManager.recordError("WebNovel", "拉取章节 ${ref.title} 失败", err)
                if (!silent) {
                    withContext(Dispatchers.Main) {
                        showToast("章节加载失败：${err.message?.take(42) ?: "网络异常"}", ToastLevel.WARN)
                    }
                }
            } finally {
                inFlightWebNovelChapterKeys.remove(flightKey)
            }
        }
    }

    /**
     * 网文一键检查追更：重新抓取源站最新目录并将新增章节无缝追加至书架书籍
     */
    fun checkWebNovelUpdates(book: BookItem) {
        if (!book.isWebNovel) return
        val srcId = book.webNovelSourceId ?: return
        val bookUrl = book.webNovelBookUrl ?: return
        val src = _uiState.value.webNovelSources.firstOrNull { it.id == srcId } ?: run {
            showToast("对应书源不存在，无法检查更新", ToastLevel.WARN)
            return
        }
        if (_uiState.value.webNovelUpdatingBookId == book.id) return
        _uiState.update { it.copy(webNovelUpdatingBookId = book.id) }
        viewModelScope.launch {
            runCatching {
                val probeItem = com.shuhui.reader.core.webnovel.WebNovelSearchResult(
                    id = book.id,
                    sourceId = src.id,
                    sourceName = src.name,
                    title = book.title,
                    author = book.author,
                    bookUrl = bookUrl
                )
                com.shuhui.reader.core.webnovel.WebNovelSourceEngine.fetchBookDetail(src, probeItem)
            }.onSuccess { detail ->
                val latestBook = _uiState.value.books.firstOrNull { it.id == book.id }
                if (latestBook != null && detail.chapters.isNotEmpty()) {
                    val existingUrls = latestBook.chapters.mapNotNull { it.remoteUrl }.toHashSet()
                    val existingTitles = latestBook.chapters.map { it.title.trim() }.toHashSet()
                    val newChapters = detail.chapters.filter { ch ->
                        ch.url !in existingUrls && ch.title.trim() !in existingTitles
                    }
                    if (newChapters.isNotEmpty()) {
                        val baseIdx = latestBook.chapters.size
                        val appended = newChapters.mapIndexed { offset, ch ->
                            ChapterRef(
                                index = baseIdx + offset,
                                title = ch.title.ifBlank { "第 ${baseIdx + offset + 1} 章" },
                                level = 0,
                                byteOffset = 0L,
                                byteLength = 0,
                                remoteUrl = ch.url
                            )
                        }
                        val merged = latestBook.chapters + appended
                        _uiState.update { s ->
                            s.copy(
                                webNovelUpdatingBookId = null,
                                books = s.books.map { b ->
                                    if (b.id == book.id) b.copy(
                                        chapters = merged,
                                        webNovelLatestChapter = merged.lastOrNull()?.title.orEmpty()
                                    ) else b
                                }
                            )
                        }
                        persistCurrentState()
                        showToast("《${book.title}》发现 ${newChapters.size} 章更新！", ToastLevel.SUCCESS)
                    } else {
                        _uiState.update { it.copy(webNovelUpdatingBookId = null) }
                        showToast("《${book.title}》已是最新章节", ToastLevel.INFO)
                    }
                } else {
                    _uiState.update { it.copy(webNovelUpdatingBookId = null) }
                    showToast("未获取到更新目录", ToastLevel.INFO)
                }
            }.onFailure { err ->
                com.shuhui.reader.core.diagnostics.BugReportManager.recordError("WebNovel", "追更检查失败: ${book.title}", err)
                _uiState.update { it.copy(webNovelUpdatingBookId = null) }
                showToast("追更检查失败：${err.message?.take(42)}", ToastLevel.WARN)
            }
        }
    }

    fun openTranslateForText(rawText: String) {
        val clean = rawText.trim().take(1800)
        if (clean.isEmpty()) return
        val zhCount = clean.count { it.code in 0x4E00..0x9FFF }
        val autoTarget = if (zhCount > clean.length / 4) "English" else "简体中文"
        _uiState.update {
            it.copy(
                translateOpen = true,
                translateSourceText = clean,
                translateTargetLang = autoTarget,
                translateResultText = "",
                translateEngineLabel = "",
                translateLoading = false,
                translateError = null
            )
        }
        runTranslation(clean, autoTarget, forceCloud = false)
    }

    fun runTranslation(sourceText: String, targetLang: String, forceCloud: Boolean = false) {
        val clean = sourceText.trim()
        if (clean.isEmpty()) return
        val prefs = _uiState.value.prefs
        val useLocal = prefs.offlineTranslateEnabled && !forceCloud

        if (useLocal && !offlineTranslateManager.isReady()) {
            val st = offlineTranslateManager.state.value
            val hint = when (st.stage) {
                com.shuhui.reader.core.ai.OfflineModelStage.DOWNLOADING ->
                    "Hy-MT3 1.8B 模型下载中 (${(st.progress * 100).toInt()}%)，请稍候或点击改用云端翻译"
                com.shuhui.reader.core.ai.OfflineModelStage.VERIFYING ->
                    "正在进行 SHA-256 完整性校验，请稍候…"
                com.shuhui.reader.core.ai.OfflineModelStage.LOADING ->
                    "正在加载 Hy-MT3 1.8B 本地模型，请稍候…"
                com.shuhui.reader.core.ai.OfflineModelStage.ERROR ->
                    st.errorMessage ?: "本地模型加载失败，可重试下载或改用云端翻译"
                else -> "本地离线模型尚未准备就绪，请先等待安装完成"
            }
            _uiState.update {
                it.copy(
                    translateSourceText = clean,
                    translateTargetLang = targetLang,
                    translateLoading = false,
                    translateResultText = "",
                    translateEngineLabel = "本地离线 · Hy-MT3 1.8B（未就绪）",
                    translateError = hint
                )
            }
            return
        }

        _uiState.update {
            it.copy(
                translateSourceText = clean,
                translateTargetLang = targetLang,
                translateLoading = true,
                translateResultText = "",
                translateError = null,
                translateEngineLabel = if (useLocal) "本地离线 · Hy-MT3 1.8B（数据不出设备）" else "云端翻译 · 书荟双通道 AI"
            )
        }

        translateJob?.cancel()
        translateJob = viewModelScope.launch {
            runCatching {
                if (useLocal) {
                    offlineTranslateManager.translate(clean, targetLang)
                } else {
                    val sys = "你是专业文学翻译助手。请将用户提供的文本精准流畅地翻译为$targetLang，仅输出译文，不要附加任何解释或标题。"
                    val usr = "请翻译为$targetLang：\n$clean"
                    val (ans, _) = aiService.requestCompletion(
                        config = _uiState.value.aiConfig,
                        systemPrompt = sys,
                        userPrompt = usr,
                        stream = false
                    )
                    ans.trim()
                }
            }.onSuccess { translated ->
                _uiState.update {
                    it.copy(
                        translateLoading = false,
                        translateResultText = translated,
                        translateError = null
                    )
                }
            }.onFailure { err ->
                if (err is kotlinx.coroutines.CancellationException) return@onFailure
                _uiState.update {
                    it.copy(
                        translateLoading = false,
                        translateError = err.message ?: "翻译失败，请稍后重试"
                    )
                }
            }
        }
    }

    fun closeTranslateSheet() {
        _uiState.update { it.copy(translateOpen = false) }
    }

    // ==================== 8 项新 AI 伴读能力（适配内置双通道） ====================

    @androidx.compose.runtime.Immutable
    data class CharacterCardsUiState(
        val visible: Boolean = false,
        val bookTitle: String = "",
        val chapterTitle: String = "",
        val isLoading: Boolean = false,
        val items: List<CharacterCardItem> = emptyList(),
        val error: String? = null
    )

    @androidx.compose.runtime.Immutable
    data class PodcastUiState(
        val isLoading: Boolean = false,
        val isPlaying: Boolean = false,
        val scriptText: String = "",
        val error: String? = null
    )

    @androidx.compose.runtime.Immutable
    data class BookReviewUiState(
        val visible: Boolean = false,
        val bookTitle: String = "",
        val isLoading: Boolean = false,
        val draftText: String = "",
        val usedHighlightCount: Int = 0,
        val error: String? = null
    )

    @androidx.compose.runtime.Immutable
    data class FlashcardUiState(
        val visible: Boolean = false,
        val bookTitle: String = "",
        val isLoading: Boolean = false,
        val card: FlashcardItem? = null,
        val isFlipped: Boolean = false,
        val error: String? = null
    )

    @androidx.compose.runtime.Immutable
    data class CrossBookUiState(
        val query: String = "",
        val scope: com.shuhui.reader.core.store.CrossBookSearchScope = com.shuhui.reader.core.store.CrossBookSearchScope.READ_AND_NOTES,
        val isLoading: Boolean = false,
        val stageHint: String = "",
        val answer: String = "",
        val history: List<ChatTurn> = emptyList(),
        val streamingAnswer: String = "",
        val expandedTerms: List<String> = emptyList(),
        val matchedHits: List<com.shuhui.reader.core.store.CrossBookHit> = emptyList(),
        val matchedBookTitles: List<String> = emptyList(),
        val cachedEvidenceText: String = "",
        val recentQueries: List<String> = emptyList(),
        val error: String? = null
    )

    private val _characterCardsState = MutableStateFlow(CharacterCardsUiState())
    val characterCardsState: StateFlow<CharacterCardsUiState> = _characterCardsState.asStateFlow()

    private val _podcastState = MutableStateFlow(PodcastUiState())
    val podcastState: StateFlow<PodcastUiState> = _podcastState.asStateFlow()

    private val _bookReviewState = MutableStateFlow(BookReviewUiState())
    val bookReviewState: StateFlow<BookReviewUiState> = _bookReviewState.asStateFlow()

    private val _flashcardState = MutableStateFlow(FlashcardUiState())
    val flashcardState: StateFlow<FlashcardUiState> = _flashcardState.asStateFlow()

    private val _crossBookState = MutableStateFlow(
        CrossBookUiState(recentQueries = loadRecentCrossBookQueries())
    )
    val crossBookState: StateFlow<CrossBookUiState> = _crossBookState.asStateFlow()

    private fun loadRecentCrossBookQueries(): List<String> {
        val raw = crossBookHistoryPrefs.getString("recent_queries", "").orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = org.json.JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    arr.optString(i).trim().takeIf { it.isNotEmpty() }?.let { add(it) }
                }
            }.distinct().take(5)
        }.getOrDefault(emptyList())
    }

    private fun recordRecentCrossBookQuery(query: String): List<String> {
        val clean = query.trim()
        if (clean.isEmpty()) return _crossBookState.value.recentQueries
        val next = (listOf(clean) + _crossBookState.value.recentQueries.filterNot { it.equals(clean, ignoreCase = true) }).take(5)
        val arr = org.json.JSONArray().apply { next.forEach { put(it) } }
        crossBookHistoryPrefs.edit().putString("recent_queries", arr.toString()).apply()
        return next
    }

    private var characterJob: Job? = null
    private var podcastJob: Job? = null
    private var bookReviewJob: Job? = null
    private var flashcardJob: Job? = null
    private var crossBookJob: Job? = null

    fun getChapterPaceTag(bookId: String, chapterIndex: Int): String {
        return storage.getAiRecord(bookId, "ch_$chapterIndex", touchUsedAt = false)?.paceTag.orEmpty()
    }

    fun openCharacterCards(bookId: String, chapterIndex: Int, forceRefresh: Boolean = false) {
        val book = _uiState.value.books.firstOrNull { it.id == bookId } ?: return
        if (!forceRefresh && storage.loadBookCharactersCache(bookId, chapterIndex) == null && !ensureAiConfiguredOrGuide()) return
        if (forceRefresh && !ensureAiConfiguredOrGuide()) return
        if (book.isFixedLayout) {
            showToast("固定版面书籍暂不支持人物抽取", ToastLevel.INFO)
            return
        }
        val chTitle = book.chapters.getOrNull(chapterIndex)?.title?.let {
            if (it.isBlank() || it.all { c -> c.isDigit() }) "第 ${chapterIndex + 1} 章" else it
        } ?: "第 ${chapterIndex + 1} 章"

        characterJob?.cancel()
        if (!forceRefresh) {
            val cached = storage.loadBookCharactersCache(bookId, chapterIndex)
            if (!cached.isNullOrEmpty()) {
                _characterCardsState.value = CharacterCardsUiState(
                    visible = true,
                    bookTitle = book.title,
                    chapterTitle = chTitle,
                    items = cached
                )
                return
            }
        }
        _characterCardsState.value = CharacterCardsUiState(
            visible = true,
            bookTitle = book.title,
            chapterTitle = chTitle,
            isLoading = true
        )
        characterJob = viewModelScope.launch {
            runCatching {
                val excerpt = withContext(Dispatchers.IO) {
                    val sb = StringBuilder()
                    val startCh = (chapterIndex - 3).coerceAtLeast(0)
                    for (ch in startCh..chapterIndex.coerceAtMost(book.chapters.lastIndex)) {
                        val t = book.chapters.getOrNull(ch)?.title ?: "第 ${ch + 1} 章"
                        val raw = readChapterText(bookId, ch)
                        val clean = com.shuhui.reader.core.reader.ReadingIrParser.parseChapter(raw)
                            .joinToString("\n") { it.text }
                        sb.appendLine("【$t】").appendLine(clean.take(1400)).appendLine()
                    }
                    sb.toString()
                }
                aiService.generateCharacterCards(_uiState.value.aiConfig, book, chapterIndex, excerpt)
            }.onSuccess { list ->
                storage.saveBookCharactersCache(bookId, chapterIndex, list)
                _characterCardsState.value = CharacterCardsUiState(
                    visible = true,
                    bookTitle = book.title,
                    chapterTitle = chTitle,
                    items = list
                )
            }.onFailure { err ->
                if (err is kotlinx.coroutines.CancellationException) return@onFailure
                _characterCardsState.value = CharacterCardsUiState(
                    visible = true,
                    bookTitle = book.title,
                    chapterTitle = chTitle,
                    error = "人物关系整理失败：${err.message?.take(48) ?: "请稍后重试"}"
                )
            }
        }
    }

    fun dismissCharacterCards() {
        characterJob?.cancel()
        _characterCardsState.update { it.copy(visible = false) }
    }

    fun togglePlayChapterPodcast() {
        val cur = _podcastState.value
        if (cur.isPlaying) {
            ttsController.stop()
            _podcastState.update { it.copy(isPlaying = false) }
            return
        }
        val state = _uiState.value
        val record = state.aiPanelRecord ?: return
        val book = state.books.firstOrNull { it.id == state.aiPanelBookId } ?: return
        podcastJob?.cancel()
        val cachedScript = cur.scriptText.ifBlank { record.podcastScript }
        if (cachedScript.isNotBlank()) {
            playPodcastScriptText(book, record.title, cachedScript)
            return
        }
        if (!ensureAiConfiguredOrGuide()) return
        _podcastState.value = PodcastUiState(isLoading = true)
        podcastJob = viewModelScope.launch {
            runCatching {
                aiService.generatePodcastScript(state.aiConfig, book.title, record.title, record)
            }.onSuccess { script ->
                playPodcastScriptText(book, record.title, script)
            }.onFailure { err ->
                if (err is kotlinx.coroutines.CancellationException) return@onFailure
                _podcastState.value = PodcastUiState(error = "播客稿生成失败：${err.message?.take(40) ?: "请重试"}")
            }
        }
    }

    private fun playPodcastScriptText(book: BookItem, chapterTitle: String, script: String) {
        val paras = script.split(Regex("[\n]+")).map { it.trim() }.filter { it.isNotEmpty() }
            .ifEmpty { listOf(script) }
        ttsController.bindChapterParagraphs(
            newParagraphs = paras,
            onParagraphFocus = {},
            onChapterFinished = { _podcastState.update { it.copy(isPlaying = false) } },
            bookTitle = "听2分钟 · ${book.title}",
            chapterTitle = chapterTitle,
            coverImagePath = book.coverImagePath
        )
        ttsController.startFromParagraph(0)
        _podcastState.value = PodcastUiState(isLoading = false, isPlaying = true, scriptText = script)
    }

    fun resetPodcastState() {
        podcastJob?.cancel()
        if (_podcastState.value.isPlaying) ttsController.stop()
        _podcastState.value = PodcastUiState()
    }

    private var lastReviewBook: BookItem? = null

    fun refreshBookReviewDraft() {
        lastReviewBook?.let { openBookReviewDraft(it) }
    }

    fun openBookReviewDraft(book: BookItem) {
        if (!ensureAiConfiguredOrGuide()) return
        lastReviewBook = book
        bookReviewJob?.cancel()
        val highlights = _uiState.value.marks
            .filter { it.bookId == book.id && it.quoteText.isNotBlank() }
            .map { it.quoteText.trim() }
        _bookReviewState.value = BookReviewUiState(
            visible = true,
            bookTitle = book.title,
            isLoading = true,
            usedHighlightCount = highlights.size
        )
        bookReviewJob = viewModelScope.launch {
            runCatching {
                val summariesText = withContext(Dispatchers.IO) {
                    storage.loadBookAiArchive(book.id).values
                        .sortedBy { it.key }
                        .take(10)
                        .joinToString("\n") { "【${it.title}】${it.summary}" }
                }
                if (highlights.isEmpty() && summariesText.isBlank()) {
                    throw IllegalStateException("暂无划线或章节摘要，先读几页或划几句话吧")
                }
                aiService.generateBookReviewDraft(
                    config = _uiState.value.aiConfig,
                    bookTitle = book.title,
                    author = book.author,
                    highlights = highlights,
                    cachedSummariesText = summariesText
                )
            }.onSuccess { draft ->
                _bookReviewState.value = BookReviewUiState(
                    visible = true,
                    bookTitle = book.title,
                    draftText = draft,
                    usedHighlightCount = highlights.size
                )
            }.onFailure { err ->
                if (err is kotlinx.coroutines.CancellationException) return@onFailure
                _bookReviewState.value = BookReviewUiState(
                    visible = true,
                    bookTitle = book.title,
                    usedHighlightCount = highlights.size,
                    error = err.message ?: "草稿生成失败"
                )
            }
        }
    }

    fun dismissBookReviewDraft() {
        bookReviewJob?.cancel()
        _bookReviewState.update { it.copy(visible = false) }
    }

    fun openFlashcardForHighlight(bookTitle: String, highlightText: String) {
        if (!ensureAiConfiguredOrGuide()) return
        flashcardJob?.cancel()
        _flashcardState.value = FlashcardUiState(visible = true, bookTitle = bookTitle, isLoading = true)
        flashcardJob = viewModelScope.launch {
            runCatching {
                aiService.generateFlashcardFromHighlight(_uiState.value.aiConfig, bookTitle, highlightText)
            }.onSuccess { card ->
                _flashcardState.value = FlashcardUiState(visible = true, bookTitle = bookTitle, card = card)
            }.onFailure { err ->
                if (err is kotlinx.coroutines.CancellationException) return@onFailure
                _flashcardState.value = FlashcardUiState(
                    visible = true,
                    bookTitle = bookTitle,
                    error = "闪卡生成失败：${err.message?.take(40) ?: "请重试"}"
                )
            }
        }
    }

    fun toggleFlashcardFlip() {
        _flashcardState.update { it.copy(isFlipped = !it.isFlipped) }
    }

    fun dismissFlashcard() {
        flashcardJob?.cancel()
        _flashcardState.update { it.copy(visible = false) }
    }

    fun setCrossBookScope(scope: com.shuhui.reader.core.store.CrossBookSearchScope) {
        val prev = _crossBookState.value
        if (prev.scope == scope) return
        _crossBookState.update { it.copy(scope = scope) }
        if (prev.query.isNotBlank() && !prev.isLoading) {
            askCrossBookQuestion(prev.query, isFollowUp = false)
        }
    }

    fun askCrossBookQuestion(rawQuery: String, isFollowUp: Boolean = false) {
        val q = rawQuery.trim()
        if (q.isEmpty()) return
        if (!ensureAiConfiguredOrGuide()) return
        crossBookJob?.cancel()

        val curState = _crossBookState.value
        val activeScope = curState.scope
        val priorHistory = if (isFollowUp && curState.history.isNotEmpty()) curState.history else emptyList()
        val updatedRecent = if (isFollowUp) curState.recentQueries else recordRecentCrossBookQuery(q)

        _crossBookState.value = if (isFollowUp && priorHistory.isNotEmpty()) {
            curState.copy(
                isLoading = true,
                stageHint = "小荟正在结合刚才的书架片段继续思考…",
                history = (priorHistory + ChatTurn("user", q)).takeLast(10),
                streamingAnswer = "",
                error = null
            )
        } else {
            CrossBookUiState(
                query = q,
                scope = activeScope,
                isLoading = true,
                stageHint = "小荟正在理解你的问题…",
                history = listOf(ChatTurn("user", q)),
                recentQueries = updatedRecent
            )
        }

        crossBookJob = viewModelScope.launch {
            runCatching {
                val shelfBooks = _uiState.value.books
                val shelfMarks = _uiState.value.marks
                val shelfTitles = shelfBooks.map { it.title }
                val aiCfg = _uiState.value.aiConfig

                val hits: List<com.shuhui.reader.core.store.CrossBookHit>
                val snippetsText: String
                val expandedTerms: List<String>

                if (isFollowUp && curState.cachedEvidenceText.isNotBlank()) {
                    hits = curState.matchedHits
                    snippetsText = curState.cachedEvidenceText
                    expandedTerms = curState.expandedTerms
                } else {
                    // 1. AI 极速扩词（3.8s 超时自动降级本地停用词 + 中文 2-gram）
                    val plan = aiService.expandCrossBookQueryTerms(aiCfg, q, shelfTitles)
                    expandedTerms = plan.terms
                    _crossBookState.update {
                        it.copy(
                            expandedTerms = plan.terms.take(8),
                            stageHint = "正在翻找你的书架与笔记（${activeScope.label}）…"
                        )
                    }

                    // 2. 四层联合召回 + SQLite FTS5 正文毫秒级检索 + 每书配额防霸屏
                    hits = withContext(Dispatchers.IO) {
                        crossBookSearchIndex.searchCrossBook(
                            books = shelfBooks,
                            marks = shelfMarks,
                            storage = storage,
                            queryTerms = plan.terms,
                            mentionedBookNames = plan.mentionedBooks,
                            scope = activeScope,
                            maxTotalHits = 12,
                            maxPerBook = 3
                        )
                    }
                    snippetsText = hits.mapIndexed { idx, hit ->
                        "[${idx + 1}]【《${hit.bookTitle}》· ${hit.chapterTitle} · ${hit.sourceBadge}】${hit.snippet}"
                    }.joinToString("\n")
                }

                val matchedTitles = hits.map { it.bookTitle }.distinct()
                _crossBookState.update {
                    it.copy(
                        matchedHits = hits,
                        matchedBookTitles = matchedTitles,
                        cachedEvidenceText = snippetsText,
                        stageHint = if (hits.isNotEmpty()) {
                            "已命中 ${matchedTitles.size} 本书共 ${hits.size} 处片段，小荟正在串联对比…"
                        } else {
                            "未查到直接原文，小荟结合书架书目给些建议…"
                        }
                    )
                }

                // 3. 流式生成跨书串联回答（支持多轮追问与 0 命中优雅兜底）
                aiService.streamCrossBookSynthesis(
                    config = aiCfg,
                    question = q,
                    matchedSnippetsText = snippetsText,
                    history = priorHistory,
                    shelfTitles = shelfTitles
                ) { partial ->
                    _crossBookState.update {
                        it.copy(
                            answer = partial,
                            streamingAnswer = partial
                        )
                    }
                }
            }.onSuccess { full ->
                _crossBookState.update { cur ->
                    cur.copy(
                        isLoading = false,
                        stageHint = "",
                        answer = full,
                        streamingAnswer = "",
                        history = (cur.history + ChatTurn("assistant", full)).takeLast(10)
                    )
                }
            }.onFailure { err ->
                if (err is kotlinx.coroutines.CancellationException) return@onFailure
                com.shuhui.reader.core.diagnostics.BugReportManager.recordError("CrossBook", "跨书问问失败", err)
                _crossBookState.update {
                    it.copy(
                        isLoading = false,
                        stageHint = "",
                        streamingAnswer = "",
                        error = err.message ?: "检索失败"
                    )
                }
            }
        }
    }

    fun exportCrossBookMarkdown(): String {
        val st = _crossBookState.value
        if (st.history.isEmpty() && st.answer.isBlank()) return ""
        return buildString {
            appendLine("# 书荟 · 跨书问问笔记")
            appendLine()
            appendLine("- **主题**：${st.query}")
            appendLine("- **检索范围**：${st.scope.label}")
            if (st.matchedBookTitles.isNotEmpty()) {
                appendLine("- **关联书籍**：${st.matchedBookTitles.joinToString("、") { "《$it》" }}")
            }
            appendLine()
            st.history.forEach { turn ->
                if (turn.role == "user") {
                    appendLine("## 问：${turn.content}")
                } else {
                    appendLine(turn.content)
                }
                appendLine()
            }
            if (st.matchedHits.isNotEmpty()) {
                appendLine("## 命中的原文与笔记出处")
                st.matchedHits.forEachIndexed { idx, hit ->
                    appendLine("${idx + 1}. **《${hit.bookTitle}》· ${hit.chapterTitle}**（${hit.sourceBadge}）：${hit.snippet}")
                }
            }
        }.trim()
    }

    fun clearCrossBookState() {
        crossBookJob?.cancel()
        val cur = _crossBookState.value
        _crossBookState.value = CrossBookUiState(
            scope = cur.scope,
            recentQueries = cur.recentQueries
        )
    }

    /** 切后台 / 暂停时立即取消防抖并在 IO 线程刷盘，避免 1.2s 窗口内被系统回收导致进度/笔记丢失 */
    fun flushPersistNow() {
        persistJob?.cancel()
        persistJob = viewModelScope.launch(Dispatchers.IO) {
            persistNow()
        }
    }

    private fun persistCurrentState() {
        // 防抖 1200ms 合并高频落盘请求（如拖动排版滑块、护眼标尺、连续翻页），退出/切后台仍会由 persistNow() 立即落盘
        persistJob?.cancel()
        persistJob = viewModelScope.launch(Dispatchers.IO) {
            kotlinx.coroutines.delay(1200L)
            persistNow()
        }
    }

    private fun persistNow() {
        val s = _uiState.value
        val snapshot = ShuHuiStorage.PersistedAppState(
            seededDefaults = true,
            books = s.books,
            marks = s.marks,
            days = s.days,
            awards = s.awards,
            rankAi = s.rankAi,
            ai = s.aiConfig,
            prefs = s.prefs,
            sort = s.sort,
            isListView = s.isListView,
            isShelfExpanded = s.isShelfExpanded,
            searchHistory = s.searchHistory,
            quarkCookie = s.quarkCookie
        )
        runCatching { storage.saveAppState(snapshot) }
    }
}
