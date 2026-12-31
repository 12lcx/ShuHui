package com.shuhui.reader.core.webnovel

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.select.Elements
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.Charset
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * 轻量 Legado 书源引擎（零额外依赖）：
 * - 兼容导入单条或数组 JSON 书源（本地文件 / 订阅链接 / 粘贴文本）
 * - 解析 `exploreUrl` 发现榜（JSON 数组格式 与 `标题::url` 行/&& 格式）
 * - 支持源级 `header`、GBK/GB2312/UTF-8 自动解码、`nextContentUrl` / `nextTocUrl` 分页拼接
 * - 支持 Legado CSS/简写（class./id./tag.）、下标（.0 / .-1）、排除（!0）、`||` 回退、@text/@html/@href/@src、##正则替换与简单 JSONPath
 * - 安全约束：默认不执行 `@js:` / `<js>` 脚本；单源 8s 超时；响应体上限 4MB
 */
object WebNovelSourceEngine {

    private const val MAX_BODY_BYTES = 4 * 1024 * 1024
    private const val MAX_CONTENT_PAGES = 12
    private const val MAX_TOC_PAGES = 10
    private const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    fun init(context: android.content.Context) {
        WebNovelJsSandbox.init(context)
    }

    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    fun parseSourcesFromJson(rawJson: String): List<WebNovelSource> {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return emptyList()
        val array = when {
            trimmed.startsWith("[") -> JSONArray(trimmed)
            trimmed.startsWith("{") -> JSONArray().put(JSONObject(trimmed))
            else -> throw IllegalArgumentException("JSON 格式不正确，需要以 { 或 [ 开头")
        }
        val result = ArrayList<WebNovelSource>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val name = obj.optString("bookSourceName").trim()
            val baseUrl = obj.optString("bookSourceUrl").trim()
            if (name.isEmpty() || baseUrl.isEmpty()) continue
            val id = "ws_" + baseUrl.hashCode().toUInt().toString(16) + "_" +
                name.take(4).hashCode().toUInt().toString(16)
            result.add(
                WebNovelSource(
                    id = id,
                    name = name,
                    baseUrl = baseUrl,
                    group = obj.optString("bookSourceGroup").trim(),
                    enabled = obj.optBoolean("enabled", true),
                    header = obj.optString("header").trim(),
                    searchUrl = obj.optString("searchUrl").trim(),
                    exploreUrl = obj.optString("exploreUrl").trim(),
                    ruleSearch = parseRuleSearch(obj.optJSONObject("ruleSearch")),
                    ruleExplore = parseRuleSearch(obj.optJSONObject("ruleExplore")),
                    ruleBookInfo = parseRuleBookInfo(obj.optJSONObject("ruleBookInfo")),
                    ruleToc = parseRuleToc(obj.optJSONObject("ruleToc")),
                    ruleContent = parseRuleContent(obj.optJSONObject("ruleContent")),
                    rawJson = obj.toString()
                )
            )
        }
        return result.distinctBy { it.baseUrl.trimEnd('/') + "|" + it.name }
    }

    private fun parseRuleSearch(obj: JSONObject?): WebNovelRuleSearch {
        if (obj == null) return WebNovelRuleSearch()
        return WebNovelRuleSearch(
            bookList = obj.optString("bookList").trim(),
            name = obj.optString("name").trim(),
            author = obj.optString("author").trim(),
            bookUrl = obj.optString("bookUrl").trim(),
            coverUrl = obj.optString("coverUrl").trim(),
            intro = obj.optString("intro").trim(),
            kind = obj.optString("kind").trim(),
            lastChapter = obj.optString("lastChapter").trim(),
            wordCount = obj.optString("wordCount").trim()
        )
    }

    private fun parseRuleBookInfo(obj: JSONObject?): WebNovelRuleBookInfo {
        if (obj == null) return WebNovelRuleBookInfo()
        return WebNovelRuleBookInfo(
            name = obj.optString("name").trim(),
            author = obj.optString("author").trim(),
            intro = obj.optString("intro").trim(),
            coverUrl = obj.optString("coverUrl").trim(),
            tocUrl = obj.optString("tocUrl").trim()
        )
    }

    private fun parseRuleToc(obj: JSONObject?): WebNovelRuleToc {
        if (obj == null) return WebNovelRuleToc()
        return WebNovelRuleToc(
            chapterList = obj.optString("chapterList").trim(),
            chapterName = obj.optString("chapterName").trim(),
            chapterUrl = obj.optString("chapterUrl").trim(),
            nextTocUrl = obj.optString("nextTocUrl").trim()
        )
    }

    private fun parseRuleContent(obj: JSONObject?): WebNovelRuleContent {
        if (obj == null) return WebNovelRuleContent()
        return WebNovelRuleContent(
            content = obj.optString("content").trim(),
            nextContentUrl = obj.optString("nextContentUrl").trim(),
            replaceRegex = obj.optString("replaceRegex").trim()
        )
    }

    fun parseExploreCategories(exploreUrl: String, baseUrl: String): List<WebNovelExploreCategory> {
        val raw = exploreUrl.trim()
        if (raw.isEmpty() || raw.contains("<js>") || raw.startsWith("@js:")) return emptyList()
        val out = mutableListOf<WebNovelExploreCategory>()
        if (raw.startsWith("[")) {
            runCatching {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val title = o.optString("title").trim()
                    val url = o.optString("url").trim()
                    if (title.isNotEmpty() && url.isNotEmpty()) {
                        out.add(WebNovelExploreCategory(title, resolveUrl(baseUrl, url.replace("{{page}}", "1"))))
                    }
                }
            }
        } else {
            val parts = raw.split(Regex("(&&|\\r?\\n)+"))
            for (part in parts) {
                val p = part.trim()
                if (!p.contains("::")) continue
                val title = p.substringBefore("::").trim()
                val url = p.substringAfter("::").trim()
                if (title.isNotEmpty() && url.isNotEmpty()) {
                    out.add(WebNovelExploreCategory(title, resolveUrl(baseUrl, url.replace("{{page}}", "1"))))
                }
            }
        }
        return out.take(24)
    }

    suspend fun importSourcesFromUrl(url: String): List<WebNovelSource> = withContext(Dispatchers.IO) {
        val clean = url.trim()
        if (!clean.startsWith("http://") && !clean.startsWith("https://")) {
            throw IllegalArgumentException("订阅链接必须以 http:// 或 https:// 开头")
        }
        val body = fetchText(clean, clean, sourceHeaderJson = "")
        parseSourcesFromJson(body)
    }

    suspend fun testSource(source: WebNovelSource): Pair<Boolean, Long> = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        val ok = try {
            if (!source.requiresWebViewOnly && source.searchUrl.isNotBlank() && source.ruleSearch.bookList.isNotBlank()) {
                // 真搜索测活：用高频书名探测，必须解析出至少 1 条有效结果才算真正可用（同时支持静态 / XPath / 轻量 JS 源）
                searchSingleSource(source, "庆余年").isNotEmpty()
            } else {
                val reqBuilder = Request.Builder()
                    .url(source.baseUrl)
                    .header("User-Agent", DESKTOP_UA)
                applyHeaderJson(reqBuilder, source.header)
                client.newCall(reqBuilder.build()).execute().use { it.isSuccessful || it.code in 200..399 }
            }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (_: Throwable) {
            false
        }
        val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)
        ok to elapsed
    }

    /**
     * 批量并发检测静态书源（每批 8 并发，逐条回调实时更新进度）
     */
    suspend fun batchCheckSources(
        sources: List<WebNovelSource>,
        concurrency: Int = 8,
        onResult: (sourceId: String, ok: Boolean, latencyMs: Long) -> Unit
    ) = coroutineScope {
        val sem = kotlinx.coroutines.sync.Semaphore(concurrency.coerceIn(2, 12))
        sources.map { src ->
            async(Dispatchers.IO) {
                sem.acquire()
                try {
                    val (ok, ms) = testSource(src)
                    onResult(src.id, ok, ms)
                } finally {
                    sem.release()
                }
            }
        }.awaitAll()
    }

    /**
     * 按搜索词相关度 + 元数据完整度 + 源延迟 对结果质量打分并按「书名|作者」去重
     */
    fun rankAndDedupeResults(
        raw: List<WebNovelSearchResult>,
        query: String,
        latencyBySourceId: Map<String, Long> = emptyMap()
    ): List<WebNovelSearchResult> {
        val q = query.trim().lowercase()
        fun score(item: WebNovelSearchResult): Int {
            val t = item.title.trim().lowercase()
            val a = item.author.trim().lowercase()
            var s = 0
            when {
                t == q -> s += 120
                t.startsWith(q) -> s += 80
                t.contains(q) -> s += 55
                a.contains(q) -> s += 35
            }
            if (item.author.isNotBlank()) s += 15
            if (item.latestChapter.isNotBlank()) s += 12
            if (item.intro.length >= 12) s += 10
            if (item.wordCount.isNotBlank()) s += 5
            val ms = latencyBySourceId[item.sourceId]
            if (ms != null) {
                s += when {
                    ms < 800L -> 15
                    ms < 2000L -> 8
                    else -> 0
                }
            }
            return s
        }
        return raw
            .sortedByDescending { score(it) }
            .distinctBy { "${it.title.trim().lowercase()}|${it.author.trim().lowercase()}" }
            .take(50)
    }

    /**
     * 流式跨源并发搜索：最快的源先出结果，不等慢源超时
     */
    suspend fun searchAcrossSourcesStreaming(
        sources: List<WebNovelSource>,
        query: String,
        activeSourceId: String? = null,
        onPartialUpdate: (List<WebNovelSearchResult>) -> Unit
    ): List<WebNovelSearchResult> = coroutineScope {
        val q = query.trim()
        if (q.isEmpty()) return@coroutineScope emptyList()
        val targets = sources
            .filter { it.enabled && !it.requiresWebViewOnly && it.searchUrl.isNotBlank() && (activeSourceId == null || it.id == activeSourceId) }
            .sortedWith(
                compareByDescending<WebNovelSource> { it.lastStatusOk == true }
                    .thenByDescending { !it.requiresJsOrXpath }
                    .thenBy { it.lastLatencyMs ?: Long.MAX_VALUE }
            )
            .let { if (activeSourceId == null) it.take(16) else it }
        if (targets.isEmpty()) return@coroutineScope emptyList()

        val latencyMap = targets.mapNotNull { s -> s.lastLatencyMs?.let { s.id to it } }.toMap()
        val collected = mutableListOf<WebNovelSearchResult>()
        val mutex = kotlinx.coroutines.sync.Mutex()
        val sem = kotlinx.coroutines.sync.Semaphore(6)

        targets.map { src ->
            async(Dispatchers.IO) {
                sem.acquire()
                try {
                    val found = runCatching { searchSingleSource(src, q) }.getOrDefault(emptyList())
                    if (found.isNotEmpty()) {
                        val snapshot = mutex.withLock {
                            collected.addAll(found)
                            rankAndDedupeResults(collected, q, latencyMap)
                        }
                        onPartialUpdate(snapshot)
                    }
                } finally {
                    sem.release()
                }
            }
        }.awaitAll()

        rankAndDedupeResults(collected, q, latencyMap)
    }

    suspend fun searchAcrossSources(
        sources: List<WebNovelSource>,
        query: String,
        activeSourceId: String? = null
    ): List<WebNovelSearchResult> = coroutineScope {
        val q = query.trim()
        if (q.isEmpty()) return@coroutineScope emptyList()
        val targets = sources.filter {
            it.enabled && it.searchUrl.isNotBlank() && (activeSourceId == null || it.id == activeSourceId)
        }
        if (targets.isEmpty()) return@coroutineScope emptyList()
        targets.map { src ->
            async(Dispatchers.IO) {
                runCatching { searchSingleSource(src, q) }.getOrDefault(emptyList())
            }
        }.awaitAll()
            .flatten()
            .distinctBy { "${it.sourceId}|${it.title}|${it.author}" }
            .take(60)
    }

    private suspend fun searchSingleSource(source: WebNovelSource, query: String): List<WebNovelSearchResult> {
        if (source.searchUrl.isBlank() || source.ruleSearch.bookList.isBlank()) return emptyList()
        val charsetHint = extractCharsetOption(source.searchUrl)
        val encName = if (charsetHint != null && (charsetHint.contains("gb", true))) "GBK" else "UTF-8"
        val encoded = URLEncoder.encode(query, encName)
        val (preUrl, jsCode) = WebNovelJsSandbox.splitRuleAndJs(source.searchUrl)
        val targetRaw = if (!jsCode.isNullOrBlank()) {
            val baseInput = preUrl.replace("{{key}}", encoded).replace("{{page}}", "1")
            WebNovelJsSandbox.evalJs(jsCode, resultInput = baseInput, baseUrl = source.baseUrl, key = query, page = 1)
                .replace("{{key}}", encoded)
                .replace("{{page}}", "1")
        } else {
            source.searchUrl.replace("{{key}}", encoded).replace("{{page}}", "1")
        }
        if (targetRaw.isBlank()) return emptyList()
        val responseBody = executeLegadoUrlSpec(source.baseUrl, targetRaw, source.header, charsetHint)
        return parseBookList(source, source.ruleSearch, responseBody, limit = 20)
    }

    suspend fun fetchExploreRanking(
        source: WebNovelSource,
        category: WebNovelExploreCategory
    ): List<WebNovelSearchResult> = withContext(Dispatchers.IO) {
        val rule = if (source.ruleExplore.bookList.isNotBlank()) source.ruleExplore else source.ruleSearch
        if (rule.bookList.isBlank()) return@withContext emptyList()
        val responseBody = executeLegadoUrlSpec(source.baseUrl, category.url, source.header)
        parseBookList(source, rule, responseBody, limit = 30)
    }

    suspend fun fetchBookDetail(
        source: WebNovelSource,
        item: WebNovelSearchResult
    ): WebNovelBookDetail = withContext(Dispatchers.IO) {
        val bookHtml = fetchText(item.bookUrl, source.baseUrl, source.header)
        val doc = Jsoup.parse(bookHtml, item.bookUrl)
        val intro = if (source.ruleBookInfo.intro.isNotBlank()) {
            evalRuleWithJs(doc, source.ruleBookInfo.intro, item.bookUrl).ifBlank { item.intro }
        } else item.intro

        val tocUrlRaw = if (source.ruleBookInfo.tocUrl.isNotBlank()) {
            evalRuleWithJs(doc, source.ruleBookInfo.tocUrl, item.bookUrl)
        } else ""
        var curTocUrl: String? = if (tocUrlRaw.isNotBlank()) resolveUrl(item.bookUrl, tocUrlRaw) else item.bookUrl
        val chapters = mutableListOf<WebNovelChapterItem>()
        val visited = HashSet<String>()

        if (source.ruleToc.chapterList.isNotBlank()) {
            var pageCount = 0
            while (!curTocUrl.isNullOrBlank() && curTocUrl !in visited && pageCount < MAX_TOC_PAGES && chapters.size < 2000) {
                val activeTocUrl = curTocUrl
                visited.add(activeTocUrl)
                val html = if (activeTocUrl == item.bookUrl && pageCount == 0) bookHtml else fetchText(activeTocUrl, item.bookUrl, source.header)
                val tocDoc = Jsoup.parse(html, activeTocUrl)
                val elements = selectElementsWithExclude(tocDoc, source.ruleToc.chapterList.substringBefore("##"))
                elements.forEach { el ->
                    val name = evalRuleWithJs(el, source.ruleToc.chapterName.ifBlank { "text" }, activeTocUrl).trim()
                    val href = evalRuleWithJs(el, source.ruleToc.chapterUrl.ifBlank { "href" }, activeTocUrl).trim()
                    if (name.isNotEmpty() && href.isNotEmpty()) {
                        chapters.add(WebNovelChapterItem(name, resolveUrl(activeTocUrl, href)))
                    }
                }
                val nextUrl = if (source.ruleToc.nextTocUrl.isNotBlank()) {
                    val rawNext = evalRuleWithJs(tocDoc, source.ruleToc.nextTocUrl, activeTocUrl)
                    if (rawNext.isNotBlank()) resolveUrl(activeTocUrl, rawNext) else null
                } else null
                curTocUrl = if (nextUrl != null && nextUrl !in visited) nextUrl else null
                pageCount++
            }
        }

        WebNovelBookDetail(item, intro, chapters.distinctBy { it.url })
    }

    suspend fun fetchChapterContent(
        source: WebNovelSource,
        chapterUrl: String
    ): String = withContext(Dispatchers.IO) {
        val sb = StringBuilder()
        val visited = HashSet<String>()
        var curUrl: String? = chapterUrl
        var pageCount = 0

        while (!curUrl.isNullOrBlank() && curUrl !in visited && pageCount < MAX_CONTENT_PAGES) {
            visited.add(curUrl)
            val html = fetchText(curUrl, source.baseUrl, source.header)
            if (html.trimStart().startsWith("{")) {
                val raw = evalJsonRule(html, source.ruleContent.content)
                sb.append(cleanHtmlParagraphs(raw, source.ruleContent.replaceRegex))
                break
            }
            val doc = Jsoup.parse(html, curUrl)
            val raw = evalRuleWithJs(
                doc,
                source.ruleContent.content.ifBlank { "div#content@html" },
                curUrl,
                preferHtml = true
            )
            val cleaned = cleanHtmlParagraphs(raw, source.ruleContent.replaceRegex)
            if (cleaned.isNotBlank()) {
                if (sb.isNotEmpty()) sb.append("\n\n")
                sb.append(cleaned)
            }

            val nextUrl = if (source.ruleContent.nextContentUrl.isNotBlank()) {
                val rawNext = evalRuleWithJs(doc, source.ruleContent.nextContentUrl, curUrl)
                if (rawNext.isNotBlank()) resolveUrl(curUrl, rawNext) else null
            } else null
            curUrl = if (nextUrl != null && nextUrl !in visited && !isSameBaseChapterFinished(chapterUrl, nextUrl)) nextUrl else null
            pageCount++
        }
        sb.toString().trim()
    }

    /** 防止 nextContentUrl 误抓到“下一章”导致无限拼接 */
    private fun isSameBaseChapterFinished(firstUrl: String, nextUrl: String): Boolean {
        val f = firstUrl.substringAfterLast('/').substringBefore('.').substringBefore('_')
        val n = nextUrl.substringAfterLast('/').substringBefore('.').substringBefore('_')
        return f.isNotEmpty() && n.isNotEmpty() && f != n && !nextUrl.contains("_")
    }

    private suspend fun parseBookList(
        source: WebNovelSource,
        rule: WebNovelRuleSearch,
        body: String,
        limit: Int
    ): List<WebNovelSearchResult> {
        val trimmed = body.trimStart()
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            return parseJsonBookList(source, rule, trimmed, limit)
        }
        val doc = Jsoup.parse(body, source.baseUrl)
        val elements = selectElementsWithExclude(doc, rule.bookList.substringBefore("##"))
        val out = mutableListOf<WebNovelSearchResult>()
        for (el in elements.take(limit)) {
            val title = evalRuleWithJs(el, rule.name, source.baseUrl).trim()
            val bookUrl = evalRuleWithJs(el, rule.bookUrl, source.baseUrl).trim()
            if (title.isEmpty() || bookUrl.isEmpty()) continue
            out.add(
                WebNovelSearchResult(
                    id = "wn_" + UUID.nameUUIDFromBytes("${source.id}|$bookUrl".toByteArray()).toString().take(10),
                    sourceId = source.id,
                    sourceName = source.name,
                    title = title,
                    author = evalRuleWithJs(el, rule.author, source.baseUrl).trim(),
                    bookUrl = resolveUrl(source.baseUrl, bookUrl),
                    latestChapter = evalRuleWithJs(el, rule.lastChapter, source.baseUrl).trim(),
                    categoryOrStatus = evalRuleWithJs(el, rule.kind, source.baseUrl).trim(),
                    intro = evalRuleWithJs(el, rule.intro, source.baseUrl).trim(),
                    coverUrl = evalRuleWithJs(el, rule.coverUrl, source.baseUrl).trim(),
                    wordCount = evalRuleWithJs(el, rule.wordCount, source.baseUrl).trim()
                )
            )
        }
        return out
    }

    private fun parseJsonBookList(
        source: WebNovelSource,
        rule: WebNovelRuleSearch,
        jsonText: String,
        limit: Int
    ): List<WebNovelSearchResult> {
        val path = rule.bookList.removePrefix("$.").removePrefix("$")
        val arr = traverseJsonArray(jsonText, path) ?: return emptyList()
        val out = mutableListOf<WebNovelSearchResult>()
        for (i in 0 until minOf(arr.length(), limit)) {
            val itemObj = arr.optJSONObject(i) ?: continue
            val itemStr = itemObj.toString()
            val title = evalJsonRule(itemStr, rule.name).trim()
            val bookUrl = evalJsonRule(itemStr, rule.bookUrl).trim()
            if (title.isEmpty() || bookUrl.isEmpty()) continue
            out.add(
                WebNovelSearchResult(
                    id = "wn_" + UUID.nameUUIDFromBytes("${source.id}|$bookUrl".toByteArray()).toString().take(10),
                    sourceId = source.id,
                    sourceName = source.name,
                    title = title,
                    author = evalJsonRule(itemStr, rule.author).trim(),
                    bookUrl = resolveUrl(source.baseUrl, bookUrl),
                    latestChapter = evalJsonRule(itemStr, rule.lastChapter).trim(),
                    categoryOrStatus = evalJsonRule(itemStr, rule.kind).trim(),
                    intro = evalJsonRule(itemStr, rule.intro).trim(),
                    coverUrl = evalJsonRule(itemStr, rule.coverUrl).trim(),
                    wordCount = evalJsonRule(itemStr, rule.wordCount).trim()
                )
            )
        }
        return out
    }

    private fun executeLegadoUrlSpec(
        baseUrl: String,
        urlSpec: String,
        sourceHeaderJson: String = "",
        charsetHint: String? = null
    ): String {
        val trimmed = urlSpec.trim()
        val commaIdx = trimmed.indexOf(",{")
        val pureUrl = resolveUrl(baseUrl, if (commaIdx > 0) trimmed.substring(0, commaIdx).trim() else trimmed)
        val optJson = if (commaIdx > 0) runCatching { JSONObject(trimmed.substring(commaIdx + 1)) }.getOrNull() else null
        val method = optJson?.optString("method", "GET")?.uppercase() ?: "GET"
        val bodyStr = optJson?.optString("body").orEmpty()
        val reqCharset = optJson?.optString("charset")?.takeIf { it.isNotBlank() } ?: charsetHint
        val reqBuilder = Request.Builder()
            .url(pureUrl)
            .header("User-Agent", DESKTOP_UA)
            .header("Referer", baseUrl)
        applyHeaderJson(reqBuilder, sourceHeaderJson)
        optJson?.optJSONObject("headers")?.let { h ->
            h.keys().forEach { k -> reqBuilder.header(k, h.optString(k)) }
        }
        if (method == "POST") {
            val enc = if (reqCharset != null && reqCharset.contains("gb", true)) "GBK" else "UTF-8"
            val mt = "application/x-www-form-urlencoded; charset=$enc".toMediaTypeOrNull()
            reqBuilder.post(bodyStr.toRequestBody(mt))
        }
        return client.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            val bytes = readBoundedBytes(resp)
            decodeBytesSmart(bytes, resp.header("Content-Type"), reqCharset)
        }
    }

    private fun fetchText(url: String, referer: String, sourceHeaderJson: String): String {
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", DESKTOP_UA)
            .header("Referer", referer)
        applyHeaderJson(reqBuilder, sourceHeaderJson)
        return client.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            val bytes = readBoundedBytes(resp)
            decodeBytesSmart(bytes, resp.header("Content-Type"), null)
        }
    }

    private fun readBoundedBytes(resp: okhttp3.Response): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        resp.body.byteStream().use { input ->
            val buf = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val r = input.read(buf)
                if (r <= 0) break
                total += r
                if (total > MAX_BODY_BYTES) throw IllegalStateException("响应体超过 4MB 上限")
                out.write(buf, 0, r)
            }
        }
        return out.toByteArray()
    }

    private fun applyHeaderJson(builder: Request.Builder, rawHeader: String) {
        val h = rawHeader.trim()
        if (!h.startsWith("{")) return
        runCatching {
            val obj = JSONObject(h)
            obj.keys().forEach { k ->
                val v = obj.optString(k).trim()
                if (k.isNotBlank() && v.isNotEmpty()) builder.header(k, v)
            }
        }
    }

    private fun extractCharsetOption(urlSpec: String): String? {
        val idx = urlSpec.indexOf(",{")
        if (idx < 0) return null
        return runCatching {
            JSONObject(urlSpec.substring(idx + 1)).optString("charset").trim().ifBlank { null }
        }.getOrNull()
    }

    private fun decodeBytesSmart(bytes: ByteArray, contentTypeHeader: String?, hint: String?): String {
        val candidates = listOfNotNull(
            hint,
            contentTypeHeader?.let { Regex("charset=([\\w-]+)", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1) }
        )
        for (c in candidates) {
            val cs = resolveCharset(c)
            if (cs != null) return String(bytes, cs)
        }
        // 嗅探 HTML 头部 <meta charset=...>
        val head = String(bytes, 0, minOf(bytes.size, 2048), Charsets.ISO_8859_1)
        val metaMatch = Regex("charset=[\"']?([\\w-]+)", RegexOption.IGNORE_CASE).find(head)?.groupValues?.get(1)
        val metaCs = metaMatch?.let { resolveCharset(it) }
        return String(bytes, metaCs ?: Charsets.UTF_8)
    }

    private fun resolveCharset(raw: String): Charset? {
        val n = raw.trim().lowercase()
        val mapped = when {
            n == "gb2312" || n == "gbk" || n == "gb18030" -> "GB18030"
            n == "utf8" || n == "utf-8" -> "UTF-8"
            else -> raw.trim()
        }
        return runCatching { Charset.forName(mapped) }.getOrNull()
    }

    /**
     * 支持前置静态/XPath 规则 + 后置 `<js>...</js>` / `@js:...` 脚本变换
     */
    private suspend fun evalRuleWithJs(
        root: Element,
        rawRule: String,
        baseUrl: String,
        preferHtml: Boolean = false
    ): String {
        val rule = rawRule.trim()
        if (rule.isEmpty()) return ""
        val (preRule, jsCode) = WebNovelJsSandbox.splitRuleAndJs(rule)
        val baseResult = if (preRule.isNotBlank()) {
            evalRuleWithFallback(root, preRule, baseUrl, preferHtml)
        } else if (jsCode != null) {
            if (preferHtml) root.html() else root.text()
        } else ""
        if (jsCode.isNullOrBlank()) return baseResult
        return WebNovelJsSandbox.evalJs(jsCode, resultInput = baseResult, baseUrl = baseUrl)
    }

    /**
     * 支持 `a || b` 回退语法（返回第一个非空匹配），兼容 CSS、Legado 简写与 `@XPath:` / `//...` 规则
     */
    private fun evalRuleWithFallback(
        root: Element,
        rawRule: String,
        baseUrl: String,
        preferHtml: Boolean = false
    ): String {
        val rule = rawRule.trim()
        if (rule.isEmpty()) return ""
        val alts = rule.split("||")
        for (alt in alts) {
            val res = evalElementRule(root, alt.trim(), baseUrl, preferHtml)
            if (res.isNotBlank()) return res
        }
        return ""
    }

    private fun evalXpathValue(root: Element, rawXpath: String, baseUrl: String, preferHtml: Boolean): String {
        val regexParts = rawXpath.split("##")
        var expr = regexParts[0].trim()
        if (expr.startsWith("@XPath:", ignoreCase = true)) {
            expr = expr.substring(7).trim()
        }
        if (expr.isEmpty()) return ""

        // 解析结尾 `/text()`、`/@attr`、`string(...)` 语义
        var targetAttr: String? = null
        var wantText = false
        val attrMatch = Regex("""/@([a-zA-Z0-9_:-]+)$""").find(expr)
        if (attrMatch != null) {
            targetAttr = attrMatch.groupValues[1]
            expr = expr.removeRange(attrMatch.range).ifBlank { "." }
        } else if (expr.endsWith("/text()")) {
            wantText = true
            expr = expr.removeSuffix("/text()").ifBlank { "." }
        } else if (expr.startsWith("string(") && expr.endsWith(")")) {
            wantText = true
            expr = expr.removePrefix("string(").removeSuffix(")").trim().ifBlank { "." }
        }

        // Jsoup 1.22.2 原生支持 Element.selectXpath
        val matched = if (expr == ".") Elements(listOf(root)) else {
            val normalizedExpr = if (expr.startsWith("//") && root.parent() != null) ".$expr" else expr
            runCatching { root.selectXpath(normalizedExpr) }.getOrNull()
                ?: runCatching { root.selectXpath(expr) }.getOrNull()
                ?: Elements()
        }
        if (matched.isEmpty()) return ""

        var value = when {
            targetAttr != null -> {
                val rawAttr = matched.first()?.attr(targetAttr).orEmpty()
                if (targetAttr.equals("href", true) || targetAttr.equals("src", true) || targetAttr.equals("data-original", true)) {
                    resolveUrl(baseUrl, rawAttr)
                } else rawAttr
            }
            wantText -> matched.joinToString("\n") { it.text().trim() }
            preferHtml -> matched.joinToString("\n") { it.html() }
            else -> matched.first()?.text().orEmpty()
        }

        if (regexParts.size >= 2) {
            val pattern = regexParts[1]
            val rep = regexParts.getOrElse(2) { "" }
            runCatching { value = Regex(pattern).replace(value, rep) }
        }
        return value.trim()
    }

    private fun evalElementRule(root: Element, rawRule: String, baseUrl: String, preferHtml: Boolean = false): String {
        val rule = rawRule.trim()
        if (rule.isEmpty()) return ""
        if (rule.startsWith("@XPath:", ignoreCase = true) || rule.startsWith("//") || rule.startsWith("./")) {
            return evalXpathValue(root, rule, baseUrl, preferHtml)
        }
        val regexParts = rule.split("##")
        val selectorPart = regexParts[0].trim()
        val segments = selectorPart.split("@").map { it.trim() }.filter { it.isNotEmpty() }
        if (segments.isEmpty()) return ""

        val attrNames = setOf("text", "textnodes", "owntext", "html", "href", "src", "data-original", "content", "alt", "title")
        val lastIsAttr = segments.last().lowercase() in attrNames
        val attr = if (lastIsAttr) segments.last().lowercase() else if (preferHtml) "html" else "text"
        val cssParts = if (lastIsAttr) segments.dropLast(1) else segments

        val target: Element = if (cssParts.isEmpty()) root else {
            var current: Element = root
            for (seg in cssParts) {
                val (css, idx) = parseSegmentAndIndex(seg)
                val matched = runCatching { current.select(css) }.getOrNull() ?: return ""
                if (matched.isEmpty()) return ""
                val resolvedIdx = if (idx < 0) matched.size + idx else idx
                current = matched.getOrNull(resolvedIdx) ?: return ""
            }
            current
        }

        var value = when (attr) {
            "text", "textnodes" -> target.text()
            "owntext" -> target.ownText()
            "html" -> target.html()
            "href" -> resolveUrl(baseUrl, target.attr("href"))
            "src", "data-original" -> resolveUrl(baseUrl, target.attr(attr).ifBlank { target.attr("src") })
            else -> target.attr(attr)
        }

        if (regexParts.size >= 2) {
            val pattern = regexParts[1]
            val rep = regexParts.getOrElse(2) { "" }
            runCatching { value = Regex(pattern).replace(value, rep) }
        }
        return value.trim()
    }

    /**
     * 解析 Legado 列表选择器中的 `!0` / `!0:1` 排除索引、`@XPath:` / `//...` 与 `class.xxx` 简写
     */
    private fun selectElementsWithExclude(root: Element, rawListRule: String): List<Element> {
        val trimmed = rawListRule.trim().let { WebNovelJsSandbox.splitRuleAndJs(it).first }
        if (trimmed.isEmpty()) return emptyList()

        // 原生 XPath 列表选择器（支持 `@XPath://...` 或 `//...`）
        if (trimmed.startsWith("@XPath:", ignoreCase = true) || trimmed.startsWith("//") || trimmed.startsWith("./")) {
            val xpathExpr = if (trimmed.startsWith("@XPath:", ignoreCase = true)) trimmed.substring(7).trim() else trimmed
            return runCatching { root.selectXpath(xpathExpr).toList() }.getOrDefault(emptyList())
        }

        val exclPart = if (trimmed.contains("!")) trimmed.substringAfterLast("!").trim() else ""
        val baseRule = if (exclPart.isNotEmpty() && exclPart.matches(Regex("[\\d:,-]+"))) {
            trimmed.substringBeforeLast("!").trim()
        } else trimmed

        // 按 `@` 链逐级展开，支持如 `class.list@tag.li`
        var current: Elements = Elements(listOf(root))
        for (seg in baseRule.split("@").map { it.trim() }.filter { it.isNotEmpty() }) {
            val (css, idx) = parseSegmentAndIndex(seg)
            if (css.isBlank()) continue
            val next = Elements()
            for (el in current) {
                val found = runCatching { el.select(css) }.getOrNull() ?: continue
                if (seg.matches(Regex(".*\\.-?\\d+$"))) {
                    val rIdx = if (idx < 0) found.size + idx else idx
                    found.getOrNull(rIdx)?.let { next.add(it) }
                } else {
                    next.addAll(found)
                }
            }
            current = next
        }

        if (exclPart.isBlank() || !exclPart.matches(Regex("[\\d:,-]+"))) return current
        val excludedIndices = parseExcludeIndices(exclPart, current.size)
        return current.filterIndexed { i, _ -> i !in excludedIndices }
    }

    private fun parseExcludeIndices(expr: String, total: Int): Set<Int> {
        val out = HashSet<Int>()
        for (tok in expr.split(":", ",")) {
            val t = tok.trim().toIntOrNull() ?: continue
            val idx = if (t < 0) total + t else t
            if (idx in 0 until total) out.add(idx)
        }
        return out
    }

    /**
     * 将 Legado 简写（`class.item.0`、`id.box`、`tag.a.-1`）转为 `(cssSelector, index)`
     */
    private fun parseSegmentAndIndex(rawSeg: String): Pair<String, Int> {
        val s = rawSeg.trim()
        if (s.startsWith("@css:")) return s.removePrefix("@css:").trim() to 0
        if (s.startsWith("class.") || s.startsWith("id.") || s.startsWith("tag.")) {
            val tokens = s.split(".").filter { it.isNotBlank() }
            if (tokens.size >= 2) {
                val kind = tokens[0]
                val name = tokens[1]
                val idx = tokens.getOrNull(2)?.toIntOrNull() ?: 0
                val css = when (kind) {
                    "class" -> ".$name"
                    "id" -> "#$name"
                    "tag" -> name
                    else -> s
                }
                return css to idx
            }
        }
        val dotIdx = s.lastIndexOf('.')
        if (dotIdx > 0) {
            val maybeIdx = s.substring(dotIdx + 1).toIntOrNull()
            if (maybeIdx != null) {
                return s.substring(0, dotIdx).trim() to maybeIdx
            }
        }
        return s.replace("!", "") to 0
    }

    private fun traverseJsonArray(jsonText: String, rawPath: String): JSONArray? {
        return runCatching {
            val clean = rawPath.trim().trimStart('.')
            var cur: Any? = if (jsonText.startsWith("[")) JSONArray(jsonText) else JSONObject(jsonText)
            if (clean.isEmpty()) return cur as? JSONArray
            for (seg in clean.split(".")) {
                if (cur == null) break
                val s = seg.replace("[*]", "").trim()
                cur = when {
                    cur is JSONObject && s.isNotEmpty() -> cur.opt(s)
                    cur is JSONArray && s.toIntOrNull() != null -> cur.opt(s.toInt())
                    else -> cur
                }
            }
            cur as? JSONArray
        }.getOrNull()
    }

    private fun evalJsonRule(jsonStr: String, rawRule: String): String {
        val rule = rawRule.trim().removePrefix("$.").removePrefix("$")
        if (rule.isEmpty()) return ""
        return runCatching {
            var cur: Any? = JSONObject(jsonStr)
            for (seg in rule.split(".")) {
                if (cur == null) break
                cur = when {
                    cur is JSONObject -> cur.opt(seg.trim())
                    else -> null
                }
            }
            cur?.toString()?.takeUnless { it == "null" }.orEmpty()
        }.getOrDefault("")
    }

    private fun cleanHtmlParagraphs(rawHtml: String, replaceRegex: String): String {
        // 用占位符保留 <br> / </p> / </div> 换行，避免 Jsoup.parse().text() 把所有换行折叠为空格
        val paraToken = " ___SHUHUI_PARA___ "
        val lineToken = " ___SHUHUI_BR___ "
        var text = rawHtml
            .replace(Regex("(?i)<script[^>]*>[\\s\\S]*?</script>"), "")
            .replace(Regex("(?i)<style[^>]*>[\\s\\S]*?</style>"), "")
            .replace(Regex("(?i)<br\\s*/?>"), lineToken)
            .replace(Regex("(?i)</(p|div|li|h[1-6])>"), paraToken)
            .replace(Regex("(?i)<p(\\s[^>]*)?>"), paraToken)
        text = Jsoup.parse(text).text()
            .replace("___SHUHUI_PARA___", "\n\n")
            .replace("___SHUHUI_BR___", "\n")
            .replace("\u00A0", " ")
            .replace("\u3000", " ")
            .lines()
            .joinToString("\n") { it.replace(Regex("[ \\t]+"), " ").trim() }
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
        if (replaceRegex.isNotBlank()) {
            runCatching { text = Regex(replaceRegex).replace(text, "") }
        }
        return text
    }

    fun resolveUrl(baseUrl: String, relative: String): String {
        val rel = relative.trim()
        if (rel.isEmpty()) return ""
        if (rel.startsWith("http://") || rel.startsWith("https://")) return rel
        return runCatching { URI(baseUrl).resolve(rel).toString() }.getOrDefault(rel)
    }
}
