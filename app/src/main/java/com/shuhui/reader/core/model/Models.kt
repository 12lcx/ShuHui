package com.shuhui.reader.core.model

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

enum class MainTab(val index: Int, val label: String) {
    SHELF(0, "书架"),
    DISCOVER(1, "找书"),
    STATS(2, "统计");

    companion object {
        fun fromIndex(index: Int): MainTab = entries.getOrElse(index.coerceIn(0, 2)) { SHELF }
    }
}

enum class BookFormat(val ext: String, val fixedLayout: Boolean) {
    EPUB("epub", false),
    TXT("txt", false),
    MD("md", false),
    DOC("doc", false),
    DOCX("docx", false),
    PDF("pdf", false), // 扫描版无文本时标记 isFixedImageOnly = true
    FB2("fb2", false),
    MOBI("mobi", false),
    AZW("azw", false),
    PRC("prc", false),
    PDB("pdb", false),
    HTML("html", false),
    XHTML("xhtml", false),
    CBZ("cbz", true);

    companion object {
        fun fromFileName(name: String): BookFormat? {
            val clean = name.substringAfterLast('.', "").lowercase().trim()
            return when (clean) {
                "epub" -> EPUB
                "txt", "text" -> TXT
                "md", "markdown" -> MD
                "doc" -> DOC
                "docx" -> DOCX
                "pdf" -> PDF
                "fb2" -> FB2
                "mobi" -> MOBI
                "azw", "azw3" -> AZW
                "prc" -> PRC
                "pdb" -> PDB
                "html", "htm" -> HTML
                "xhtml", "xht" -> XHTML
                "cbz" -> CBZ
                else -> null
            }
        }
    }
}

enum class ShelfSort(val label: String) {
    RECENT("最近"),
    TITLE("书名"),
    PROGRESS("进度")
}

enum class PageTurnMode(val label: String) {
    CURL_3D("仿真折页"),
    SLIDE("平移覆盖"),
    SCROLL("连续滚动"),
    FOCUS("专注模式")
}

enum class TtsEngineMode(val label: String) {
    EDGE_ONLINE("微软自然语音"),
    OFFLINE_KOKORO("离线 Kokoro"),
    SYSTEM("系统语音")
}

@Immutable
data class GlossaryTerm(
    val source: String,
    val target: String,
    val note: String = ""
)

enum class HapticStrength(val label: String, val amplitudeScale: Float) {
    OFF("关闭", 0f),
    LIGHT("轻柔", 0.45f),
    MEDIUM("标准", 0.75f),
    STRONG("强劲", 1.0f)
}

enum class HapticKind {
    TICK,
    NAV,
    TAP,
    TOGGLE,
    SNAP,
    LONG,
    DOUBLE
}

enum class ToastLevel(val durationMs: Long, val priority: Int) {
    INFO(2500L, 1),
    SUCCESS(2300L, 2),
    WARN(3600L, 3),
    ERROR(4600L, 4)
}

@Immutable
data class ToastMessage(
    val id: Long,
    val text: String,
    val level: ToastLevel
)

@Immutable
data class ChapterRef(
    val index: Int,
    val title: String,
    val level: Int = 0,
    val byteOffset: Long = 0L,
    val byteLength: Int = 0,
    val remoteUrl: String? = null // 网文未缓存章节的远程抓取地址（byteLength == 0 时阅读器按需拉取并追加落盘）
)

@Immutable
data class BookItem(
    val id: String,
    val sha256: String,
    val title: String,
    val author: String,
    val format: BookFormat,
    val addedAt: Long,
    val lastReadAt: Long,
    val currentChapter: Int = 0,
    val currentPageInChapter: Int = 0,
    val scrollCharOffset: Int = 0,
    val progress: Float = 0f, // 0f..1f
    val totalChars: Long = 0L,
    val totalReadMinutes: Int = 0,
    val paletteIndex: Int = 0,
    val customCoverColorArgb: Int? = null,
    val coverImagePath: String? = null,
    val defaultCoverImagePath: String? = null,
    val sourceFilePath: String? = null, // PDF/CBZ 原文件路径
    val isFixedLayout: Boolean = false,
    val chapters: List<ChapterRef> = emptyList(),
    val webNovelSourceId: String? = null,
    val webNovelBookUrl: String? = null,
    val webNovelLatestChapter: String = ""
) {
    val isWebNovel: Boolean
        get() = !webNovelSourceId.isNullOrBlank() && !webNovelBookUrl.isNullOrBlank()

    val isShortCjkTitle: Boolean
        get() = title.length in 1..7 && title.any { it.code in 0x4E00..0x9FFF }
}

@Immutable
data class BookmarkEntry(
    val id: String,
    val bookId: String,
    val chapterIndex: Int,
    val chapterTitle: String,
    val pageIndex: Int,
    val quoteText: String,
    val isExcerpt: Boolean,
    val createdAt: Long,
    val isAiNote: Boolean = false,
    val noteTitle: String = ""
)

@Immutable
data class DailyStudyStat(
    val date: String, // YYYY-MM-DD
    val minutes: Int,
    val pages: Int = 0
)

@Immutable
data class AwardBadge(
    val id: String,
    val title: String,
    val subtitle: String,
    val unlockedAt: Long
)

@Immutable
data class ReaderPrefs(
    val isNightMode: Boolean = false,
    val followSystemDark: Boolean = false,
    val dayThemeId: String = "day_porcelain",
    val nightThemeId: String = "night_twilight",
    val themeId: String = "warm_ivory",
    val eyeCareDimPercent: Int = 0, // 0..55
    val wallpaperId: String = "none",
    val customWallpaperPath: String? = null,
    val wallpaperAlpha: Float = 0.28f,
    val fontFamilyId: String = "serif",
    val fontSizeSp: Float = 18.5f,
    val fontWeightVal: Int = 400,
    val lineSpacingMult: Float = 1.76f,
    val letterSpacingSp: Float = 0.55f,
    val paragraphSpacingDp: Float = 14f,
    val pageMarginDp: Float = 26f,
    val firstLineIndent: Boolean = true,
    val textAlignJustify: Boolean = true,
    val cjkPunctuationOptimize: Boolean = true,
    val twoColumnOnWide: Boolean = true,
    val pageMode: PageTurnMode = PageTurnMode.CURL_3D,
    val volumeKeyPaging: Boolean = true,
    val keepScreenOn: Boolean = true,
    val autoScrollSpeed: Float = 0f, // 0 = off, 1.0..3.0x
    val eyeRulerEnabled: Boolean = false,
    val eyeRulerYFraction: Float = 0.42f,
    val hapticStrength: HapticStrength = HapticStrength.MEDIUM,
    val dailyGoalMinutes: Int = 30,
    val offlineTranslateEnabled: Boolean = false,
    val offlineTtsEnabled: Boolean = false,
    val offlineTtsSpeakerId: Int = 47, // Kokoro v1.0 默认中文女声：晓晓
    val ttsEngineMode: TtsEngineMode = TtsEngineMode.EDGE_ONLINE,
    val edgeTtsVoiceId: String = "zh-CN-XiaoxiaoNeural",
    val bilingualMode: Int = 0, // 0=原文, 1=双语对照, 2=仅译文
    val autoBackupEnabled: Boolean = false,
    val autoBackupHour: Int = 22,
    val autoBackupMinute: Int = 0,
    val lastAutoBackupDate: String = ""
)

@Immutable
data class AiConfig(
    val channelMode: String = "builtin", // builtin | single | dual
    val dualStrategy: String = "failover", // failover(省额度) | hedged(并发竞速)
    val presetId: String = "builtin",
    val baseUrl: String = "",
    val apiKey: String = "",
    val model: String = "",
    val customHeadersJson: String = "",
    val backupEnabled: Boolean = true,
    val backupPresetId: String = "zhipu",
    val backupBaseUrl: String = "",
    val backupApiKey: String = "",
    val backupModel: String = "",
    val backupCustomHeadersJson: String = "",
    val defaultView: String = "cards", // cards | flow | mindmap
    val autoPrompt: Boolean = true, // 章末自动弹出 AI 梳理提示浮条（关闭则仅点按钮触发）
    val autoRecapOnReopen: Boolean = true, // 隔天重开自动弹出不剧透前情提要（关闭则仅点按钮触发）
    val showAiEntryInReader: Boolean = true, // 阅读页菜单是否显示 AI 快捷入口
    val prefetchEnabled: Boolean = true,
    val prefetchWifiOnly: Boolean = true, // 仅在 Wi-Fi 下执行静默预取（默认开启）
    val prefetchChapterSummary: Boolean = true, // 当前章停留时后台静默梳理
    val prefetchNextChapter: Boolean = true, // 当前章读过半时静默预取下一章梳理
    val prefetchBookMindMap: Boolean = true, // 导入新书后静默生成全书思维导图
    val prefetchRecapOnExit: Boolean = true, // 退出阅读保存进度时静默预生成前情提要
    val prefetchRankGuides: Boolean = true, // 推荐榜加载完成后静默预热榜单全部零剧透导读
    val chapterDwellSeconds: Int = 5,
    val bookQueueIntervalMs: Long = 1200L
)

@Immutable
data class AiKnowledgeCard(
    val tag: String, // 核心观点 | 关键人物 | 重要概念 | 情节伏笔 | 金句摘录
    val title: String,
    val body: String,
    val quote: String = ""
)

@Immutable
data class AiFlowStep(
    val kind: String, // 起因 | 发展 | 转折 | 高潮 | 结论 | 推导
    val title: String,
    val detail: String
)

@Immutable
data class AiMindMapNode(
    val title: String,
    val note: String = "",
    val children: List<AiMindMapNode> = emptyList()
)

@Immutable
data class AiSummaryRecord(
    val key: String, // "book" 或 "ch_<index>"
    val title: String,
    val headline: String,
    val summary: String,
    val cards: List<AiKnowledgeCard>,
    val flow: List<AiFlowStep>,
    val questions: List<String>,
    val mindmap: AiMindMapNode? = null,
    val paceTag: String = "", // 4字内章节节奏微标签（如：慢热铺陈 / 情绪高点 / 信息密集）
    val podcastScript: String = "", // 2 分钟播客稿缓存
    val at: Long = System.currentTimeMillis(),
    val usedAt: Long = System.currentTimeMillis(),
    val model: String = ""
)

@Immutable
data class CharacterCardItem(
    val name: String,
    val role: String, // 身份或定位（简短）
    val relation: String, // 与主角/他人的关系
    val firstSeen: String = "", // 首次出场章节/场景（可选）
    val note: String = "" // 截止当前进度不剧透备注
)

@Immutable
data class FlashcardItem(
    val question: String,
    val answer: String,
    val quote: String = ""
)

@Immutable
data class RankBookEntry(
    val id: String,
    val sourceGroup: String, // "微信读书" | "豆瓣读书"
    val category: String,
    val rank: Int,
    val title: String,
    val author: String,
    val rating: String,
    val intro: String,
    val coverUrl: String = "",
    val paletteSeed: Int = 0
)

@Immutable
data class RankZeroSpoilerGuide(
    val cacheKey: String, // 去噪书名|作者
    val aboutTitle: String,
    val about: String,
    val vibeTitle: String,
    val vibe: String,
    val usedAt: Long = System.currentTimeMillis()
)

@Immutable
data class ChatTurn(
    val role: String, // "user" | "assistant"
    val content: String
)

@Immutable
data class AiRecoMemory(
    val history: List<ChatTurn> = emptyList(),
    val dismissedTitles: List<String> = emptyList(),
    val excludedProfileBookIds: List<String> = emptyList()
)

@Immutable
data class ReadingTasteProfile(
    val summaryLine: String = "说说你想看的书，小荟会慢慢记住你的口味",
    val avgDailyMinutes: Int = 0,
    val favoriteBookIds: List<String> = emptyList(),
    val favoriteTitles: List<String> = emptyList(),
    val dustyTitles: List<String> = emptyList(),
    val topAuthors: List<String> = emptyList(),
    val highlightSamples: List<String> = emptyList(),
    val promptText: String = ""
)

@Immutable
data class ReaderThemePreset(
    val id: String,
    val name: String,
    val isDark: Boolean,
    val paperBg: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val accent: Color
)

val READER_THEME_PRESETS = listOf(
    ReaderThemePreset(
        id = "warm_ivory",
        name = "宣纸暖白",
        isDark = false,
        paperBg = Color(0xFFF7F3EA),
        textPrimary = Color(0xFF22201C),
        textSecondary = Color(0xFF777166),
        accent = Color(0xFF8C5828)
    ),
    ReaderThemePreset(
        id = "pure_snow",
        name = "素白清笺",
        isDark = false,
        paperBg = Color(0xFFFDFDFD),
        textPrimary = Color(0xFF1A1D24),
        textSecondary = Color(0xFF6E7585),
        accent = Color(0xFF2E5CB8)
    ),
    ReaderThemePreset(
        id = "celadon_mist",
        name = "天青护眼",
        isDark = false,
        paperBg = Color(0xFFE7F0E8),
        textPrimary = Color(0xFF1E2B22),
        textSecondary = Color(0xFF5D7363),
        accent = Color(0xFF2D7654)
    ),
    ReaderThemePreset(
        id = "amber_parchment",
        name = "古籍羊皮",
        isDark = false,
        paperBg = Color(0xFFEDE2CC),
        textPrimary = Color(0xFF2C2217),
        textSecondary = Color(0xFF7B6751),
        accent = Color(0xFF9C5B23)
    ),
    ReaderThemePreset(
        id = "twilight_slate",
        name = "暮夜深海",
        isDark = true,
        paperBg = Color(0xFF131924),
        textPrimary = Color(0xFFD6DFEE),
        textSecondary = Color(0xFF7C8CA6),
        accent = Color(0xFF6CA2FF)
    ),
    ReaderThemePreset(
        id = "pure_oled",
        name = "纯黑 OLED",
        isDark = true,
        paperBg = Color(0xFF000000),
        textPrimary = Color(0xFFC9CFD8),
        textSecondary = Color(0xFF666E7A),
        accent = Color(0xFF5E97FF)
    )
)

@Immutable
data class CoverPalette(
    val topColor: Color,
    val bottomColor: Color,
    val titleColor: Color,
    val spineAccent: Color
)

@Immutable
data class AppThemePreset(
    val id: String,
    val name: String,
    val subtitle: String,
    val isDark: Boolean,
    val isPureOled: Boolean = false,
    val bgTop: Color,
    val bgBottom: Color,
    val glowPrimary: Color,
    val glowSecondary: Color,
    val moteColor: Color,
    val glassBody: Color,
    val glassAlpha: Float,
    val accent: Color,
    val accentSoft: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val navActiveTint: Color,
    val heatmapLevels: List<Color>
)

val APP_DAY_THEMES = listOf(
    AppThemePreset(
        id = "day_porcelain",
        name = "云宣暖釉",
        subtitle = "温润宣纸 · 琥珀胡桃",
        isDark = false,
        bgTop = Color(0xFFFAF6EE),
        bgBottom = Color(0xFFF0E9DC),
        glowPrimary = Color(0x28D49B63),
        glowSecondary = Color(0x1E83A89A),
        moteColor = Color(0xFF9C7B56),
        glassBody = Color(0xFFFFFCF7),
        glassAlpha = 0.68f,
        accent = Color(0xFF8C5828),
        accentSoft = Color(0xFFF3E7D7),
        textPrimary = Color(0xFF231D16),
        textSecondary = Color(0xFF6E6254),
        navActiveTint = Color(0xFF8C5828),
        heatmapLevels = listOf(Color(0xFFE5C49F), Color(0xFFD19B66), Color(0xFFB3763E), Color(0xFF8C5828))
    ),
    AppThemePreset(
        id = "day_celadon",
        name = "松烟青瓷",
        subtitle = "宋韵天青 · 竹影清茗",
        isDark = false,
        bgTop = Color(0xFFF2F6F2),
        bgBottom = Color(0xFFE4EDE6),
        glowPrimary = Color(0x266EA690),
        glowSecondary = Color(0x1EDEB77A),
        moteColor = Color(0xFF4F7D6C),
        glassBody = Color(0xFFF9FCFA),
        glassAlpha = 0.68f,
        accent = Color(0xFF216A55),
        accentSoft = Color(0xFFDDF0E8),
        textPrimary = Color(0xFF172620),
        textSecondary = Color(0xFF536A60),
        navActiveTint = Color(0xFF216A55),
        heatmapLevels = listOf(Color(0xFFA7D9C6), Color(0xFF6BBF9F), Color(0xFF399475), Color(0xFF216A55))
    ),
    AppThemePreset(
        id = "day_blush",
        name = "晨露绯樱",
        subtitle = "柔粉釉底 · 玫瑰木棕",
        isDark = false,
        bgTop = Color(0xFFFAF2F1),
        bgBottom = Color(0xFFF1E3E2),
        glowPrimary = Color(0x26DC9296),
        glowSecondary = Color(0x1CE3BE9C),
        moteColor = Color(0xFFA1696C),
        glassBody = Color(0xFFFFFAFA),
        glassAlpha = 0.70f,
        accent = Color(0xFF9C4D54),
        accentSoft = Color(0xFFF6E2E4),
        textPrimary = Color(0xFF291A1C),
        textSecondary = Color(0xFF735A5D),
        navActiveTint = Color(0xFF9C4D54),
        heatmapLevels = listOf(Color(0xFFEBB6BA), Color(0xFFD7888E), Color(0xFFB9646B), Color(0xFF9C4D54))
    ),
    AppThemePreset(
        id = "day_iris",
        name = "霁月霜紫",
        subtitle = "珠光浅紫 · 烟霞紫鸢",
        isDark = false,
        bgTop = Color(0xFFF5F3FA),
        bgBottom = Color(0xFFE9E6F3),
        glowPrimary = Color(0x269282CC),
        glowSecondary = Color(0x1CD79FB6),
        moteColor = Color(0xFF7266A3),
        glassBody = Color(0xFFFCFBFF),
        glassAlpha = 0.68f,
        accent = Color(0xFF564796),
        accentSoft = Color(0xFFE8E3FA),
        textPrimary = Color(0xFF1E1B2B),
        textSecondary = Color(0xFF5E5875),
        navActiveTint = Color(0xFF564796),
        heatmapLevels = listOf(Color(0xFFC2B7EC), Color(0xFF9887DB), Color(0xFF7361BD), Color(0xFF564796))
    ),
    AppThemePreset(
        id = "day_azure",
        name = "琉璃晴岚",
        subtitle = "澄净晴空 · 钴蓝琉璃",
        isDark = false,
        bgTop = Color(0xFFF2F5FA),
        bgBottom = Color(0xFFE7EDF7),
        glowPrimary = Color(0x247BA7F5),
        glowSecondary = Color(0x1EEFB97D),
        moteColor = Color(0xFF5D7DB8),
        glassBody = Color(0xFFFFFFFF),
        glassAlpha = 0.64f,
        accent = Color(0xFF2855B8),
        accentSoft = Color(0xFFE4EDFD),
        textPrimary = Color(0xFF171E2C),
        textSecondary = Color(0xFF5D6A82),
        navActiveTint = Color(0xFF2454B5),
        heatmapLevels = listOf(Color(0xFF93C5FD), Color(0xFF60A5FA), Color(0xFF3B82F6), Color(0xFF1D4ED8))
    )
)

val APP_NIGHT_THEMES = listOf(
    AppThemePreset(
        id = "night_twilight",
        name = "暮夜深海",
        subtitle = "经典液态玻璃 · 蓝金焦散",
        isDark = true,
        bgTop = Color(0xFF0C111D),
        bgBottom = Color(0xFF11192B),
        glowPrimary = Color(0x283E72D6),
        glowSecondary = Color(0x1EE5A158),
        moteColor = Color(0xFFBFD8FF),
        glassBody = Color(0xFF12192B),
        glassAlpha = 0.56f,
        accent = Color(0xFF6DA4FF),
        accentSoft = Color(0xFF1D2C4D),
        textPrimary = Color(0xFFF0F4FC),
        textSecondary = Color(0xFF95A3BC),
        navActiveTint = Color(0xFF9AC2FF),
        heatmapLevels = listOf(Color(0xFF93C5FD), Color(0xFF60A5FA), Color(0xFF3B82F6), Color(0xFF1D4ED8))
    ),
    AppThemePreset(
        id = "night_oled",
        name = "纯黑 OLED",
        subtitle = "纯黑省电 · 保留微光粒子",
        isDark = true,
        isPureOled = true,
        bgTop = Color(0xFF000000),
        bgBottom = Color(0xFF000000),
        glowPrimary = Color(0x223E72D6),
        glowSecondary = Color(0x18B57C44),
        moteColor = Color(0xFF9EC4FF),
        glassBody = Color(0xFF0A0B0E),
        glassAlpha = 0.86f,
        accent = Color(0xFF7AA2F7),
        accentSoft = Color(0xFF141B29),
        textPrimary = Color(0xFFECEFF4),
        textSecondary = Color(0xFF818A99),
        navActiveTint = Color(0xFF8FB4FF),
        heatmapLevels = listOf(Color(0xFF3B5A99), Color(0xFF4C76C8), Color(0xFF6492EB), Color(0xFF7AA2F7))
    ),
    AppThemePreset(
        id = "night_obsidian",
        name = "墨玉黑金",
        subtitle = "暖墨曜石 · 香槟流金",
        isDark = true,
        bgTop = Color(0xFF100E0C),
        bgBottom = Color(0xFF191511),
        glowPrimary = Color(0x24C9934D),
        glowSecondary = Color(0x186E5C8A),
        moteColor = Color(0xFFE6C896),
        glassBody = Color(0xFF1B1713),
        glassAlpha = 0.62f,
        accent = Color(0xFFD6A45C),
        accentSoft = Color(0xFF2B2217),
        textPrimary = Color(0xFFF6EFE6),
        textSecondary = Color(0xFFA89986),
        navActiveTint = Color(0xFFE6BA7A),
        heatmapLevels = listOf(Color(0xFF8C6B3F), Color(0xFFB3884D), Color(0xFFD6A45C), Color(0xFFE8BE80))
    )
)

fun resolveAppTheme(isDark: Boolean, dayThemeId: String, nightThemeId: String): AppThemePreset {
    return if (isDark) {
        APP_NIGHT_THEMES.firstOrNull { it.id == nightThemeId } ?: APP_NIGHT_THEMES.first()
    } else {
        APP_DAY_THEMES.firstOrNull { it.id == dayThemeId } ?: APP_DAY_THEMES.first()
    }
}

val BOOK_COVER_PALETTES = listOf(
    CoverPalette(Color(0xFF243B61), Color(0xFF15233C), Color(0xFFF8F1E3), Color(0xFFE6C07B)),
    CoverPalette(Color(0xFF6A2E35), Color(0xFF431A20), Color(0xFFFDF4EC), Color(0xFFE8B88A)),
    CoverPalette(Color(0xFF2C4D43), Color(0xFF193029), Color(0xFFF2F6F0), Color(0xFFB7D6BE)),
    CoverPalette(Color(0xFF4F4066), Color(0xFF2E233F), Color(0xFFF7F2FA), Color(0xFFD8BAE8)),
    CoverPalette(Color(0xFF7D5836), Color(0xFF4D341E), Color(0xFFFFF8EE), Color(0xFFF1CFA0)),
    CoverPalette(Color(0xFF334E58), Color(0xFF1D2F36), Color(0xFFF0F7F9), Color(0xFF9CD0DF)),
    CoverPalette(Color(0xFF5A5247), Color(0xFF342E27), Color(0xFFFAF6F0), Color(0xFFD9C7AE)),
    CoverPalette(Color(0xFF2E3A59), Color(0xFF1B2238), Color(0xFFF3F6FF), Color(0xFF9EB6FF))
)
