package com.shuhui.reader.core.webnovel

import androidx.compose.runtime.Immutable

/**
 * 兼容阅读（Legado）常见 JSON 书源字段的轻量书源模型（第一期：静态 HTML / API 子集，无 JS 执行）
 */
@Immutable
data class WebNovelRuleSearch(
    val bookList: String = "",
    val name: String = "",
    val author: String = "",
    val bookUrl: String = "",
    val coverUrl: String = "",
    val intro: String = "",
    val kind: String = "",
    val lastChapter: String = "",
    val wordCount: String = ""
)

@Immutable
data class WebNovelRuleBookInfo(
    val name: String = "",
    val author: String = "",
    val intro: String = "",
    val coverUrl: String = "",
    val tocUrl: String = ""
)

@Immutable
data class WebNovelRuleToc(
    val chapterList: String = "",
    val chapterName: String = "",
    val chapterUrl: String = "",
    val nextTocUrl: String = ""
)

@Immutable
data class WebNovelRuleContent(
    val content: String = "",
    val nextContentUrl: String = "",
    val replaceRegex: String = ""
)

@Immutable
data class WebNovelExploreCategory(
    val title: String,
    val url: String
)

@Immutable
data class WebNovelSource(
    val id: String,
    val name: String,
    val baseUrl: String,
    val group: String = "",
    val enabled: Boolean = true,
    val header: String = "",
    val searchUrl: String = "",
    val exploreUrl: String = "",
    val ruleSearch: WebNovelRuleSearch = WebNovelRuleSearch(),
    val ruleExplore: WebNovelRuleSearch = WebNovelRuleSearch(),
    val ruleBookInfo: WebNovelRuleBookInfo = WebNovelRuleBookInfo(),
    val ruleToc: WebNovelRuleToc = WebNovelRuleToc(),
    val ruleContent: WebNovelRuleContent = WebNovelRuleContent(),
    val lastLatencyMs: Long? = null,
    val lastStatusOk: Boolean? = null,
    val rawJson: String = ""
) {
    val exploreCategories: List<WebNovelExploreCategory>
        get() = WebNovelSourceEngine.parseExploreCategories(exploreUrl, baseUrl)

    val usesXpath: Boolean
        get() {
            val rules = listOf(
                ruleSearch.bookList, ruleSearch.name, ruleSearch.bookUrl,
                ruleExplore.bookList, ruleExplore.name, ruleExplore.bookUrl,
                ruleToc.chapterList, ruleContent.content
            )
            return rules.any { r ->
                val t = r.trim()
                t.contains("@XPath:", ignoreCase = true) || t.startsWith("//")
            }
        }

    val usesJs: Boolean
        get() {
            val rules = listOf(
                searchUrl, exploreUrl,
                ruleSearch.bookList, ruleSearch.name, ruleSearch.bookUrl,
                ruleExplore.bookList, ruleExplore.name, ruleExplore.bookUrl,
                ruleToc.chapterList, ruleContent.content
            ).joinToString(" ")
            return rules.contains("<js>", ignoreCase = true) ||
                rules.contains("@js:", ignoreCase = true) ||
                rules.contains("java.")
        }

    /** 仅极少数强依赖完整浏览器渲染/登录交互的源暂不支持直接后台抓取 */
    val requiresWebViewOnly: Boolean
        get() = searchUrl.contains("webView", ignoreCase = true) ||
            ruleContent.content.contains("webView", ignoreCase = true)

    /** 是否属于纯静态 CSS/JSON 源（用于「仅静态」快速筛选，XPath 与轻量 JS 源现均已支持执行） */
    val requiresJsOrXpath: Boolean
        get() = usesJs || usesXpath || requiresWebViewOnly

    val hasStaticExplore: Boolean
        get() = !requiresWebViewOnly && exploreCategories.isNotEmpty() &&
            (ruleExplore.bookList.isNotBlank() || ruleSearch.bookList.isNotBlank())
}

@Immutable
data class WebNovelSearchResult(
    val id: String,
    val sourceId: String,
    val sourceName: String,
    val title: String,
    val author: String,
    val bookUrl: String,
    val latestChapter: String = "",
    val categoryOrStatus: String = "",
    val intro: String = "",
    val coverUrl: String = "",
    val wordCount: String = ""
)

@Immutable
data class WebNovelChapterItem(
    val title: String,
    val url: String
)

@Immutable
data class WebNovelBookDetail(
    val result: WebNovelSearchResult,
    val intro: String,
    val chapters: List<WebNovelChapterItem>
)
