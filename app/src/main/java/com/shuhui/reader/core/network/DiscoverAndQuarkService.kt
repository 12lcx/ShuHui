package com.shuhui.reader.core.network

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import com.shuhui.reader.core.model.RankBookEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.URLEncoder
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * 找书（微信读书 5 榜 + 豆瓣读书 4 榜 + 封面代理缓存 + 安妮的图书馆四镜像并发测速 + 夸克网盘桌面 UA 防 403 与 200 条分页引擎）
 */
class DiscoverAndQuarkService(context: Context) {

    private val coverDiskCacheDir = File(context.cacheDir, "cover_proxy_cache").apply { mkdirs() }
    private val downloadTempDir = File(context.cacheDir, "net_downloads").apply { mkdirs() }

    private val memoryBitmapCache = object : LruCache<String, Bitmap>(36 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    companion object {
        const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        val WEREAD_CATEGORIES = listOf(
            "飙升" to "rising",
            "热搜" to "hot_search",
            "新书" to "newbook",
            "小说" to "general_novel_rising",
            "总榜" to "all"
        )

        val DOUBAN_CATEGORIES = listOf(
            "热门" to "hot",
            "Top250" to "top250",
            "虚构" to "fiction",
            "非虚构" to "nonfiction"
        )

        // 首位默认搜书入口（实测 HTTP 200）：小明同学精选电子书库
        const val XMTX_BOOK_URL = "https://www.xmtx.org/book"

        // 2026-12 实测状态：
        // - 官方安娜的档案 (annas-archive.gl 等) 已于 2026-12-16 发布关停声明，.org/.se 连接重置
        // - www.annas-archive.li 为停放广告页，annas-archive.pm 为 JS 重定向页，已移除
        // - 仅保留当前实测返回真实书库页面的镜像（第三方镜像请勿登录或付费）
        val ANNAS_MIRRORS = listOf(
            "镜像一 (.mx)" to "https://annas-archive.mx"
        )

        // Z-Library 2026-12 实测状态：
        // - zlibrary-asia.se 为 JS 跳转页（已移除），避免跳转异常
        // - z-library.sk / 1lib.sk 在直连网络下偶发 HTTP 517，zh.z-lib.gd / zh.z-lib.fo 偶发 HTTP 503（反爬或区域限流）
        // - 不收录需付费或疑似钓鱼的第三方仿站
        val ZLIBRARY_MIRRORS = listOf(
            "https://z-library.sk/",
            "https://1lib.sk/",
            "https://zh.z-lib.gd/",
            "https://zh.z-lib.fo/"
        )
        const val ZLIBRARY_URL = "https://z-library.sk/"
        const val PANSOU_QUARK_SEARCH_URL = "https://pansou.de/?utm_source=zhuiju.me&utm_medium=referral"

        // 2026-12-29 深度实测精选清单（均验证可打开且无公众号/付费门槛；已剔除停摆/验证墙/死链站点）
        val BOOK_SEARCH_SITES: List<BookSearchSite> = listOf(
            // 国内直连（4 站）
            BookSearchSite("xmtx", "小明同学书库", "小明书库", "直连", false, XMTX_BOOK_URL, "综合中文书库，自动填入搜书并定位书籍分类"),
            BookSearchSite("kgbook", "苦瓜书盘", "苦瓜书盘", "直连", false, "https://www.kgbook.com/", "免登录直下 EPUB/MOBI，页面简洁清爽"),
            BookSearchSite("shuge", "书格", "书格", "直连", false, "https://www.shuge.org/", "免费无广告，高清古籍、善本与画册 PDF"),
            BookSearchSite("xmsoushu", "熊猫搜书", "熊猫搜书", "导航", false, "https://xmsoushu.com/", "多源聚合搜书导航，适合补充查找冷门书目"),
            // 需代理（5 站）
            BookSearchSite("zlibrary", "Z-Library 原生书库", "Z-Library", "原生", true, ZLIBRARY_URL, "主力全能书库，支持直连检索并一键下载入库"),
            BookSearchSite("libgen", "Library Genesis (LibGen)", "LibGen", "代理", true, "https://libgen.vg/", "海量外文与学术电子书，免登录直接下载"),
            BookSearchSite("haodoo", "好读 (Haodoo)", "好读", "代理", true, "https://www.haodoo.net/", "精校繁体武侠、推理与历史名作，直下 EPUB"),
            BookSearchSite("standardebooks", "Standard Ebooks", "StdEbooks", "代理", true, "https://standardebooks.org/ebooks", "英文公版精排佳作，免登录直下高品质 EPUB"),
            BookSearchSite("gutenberg", "Project Gutenberg", "Gutenberg", "代理", true, "https://www.gutenberg.org/", "7.5 万册公版经典原著，免登录直接下载")
        )

        val WEB_BOOK_SEARCH_SITES: List<BookSearchSite> = BOOK_SEARCH_SITES.filter { it.id != "zlibrary" }
    }

    data class BookSearchSite(
        val id: String,
        val name: String,
        val shortLabel: String,
        val badge: String,
        val needsProxy: Boolean,
        val homeUrl: String,
        val description: String
    )

    // ==================== 多源书籍元数据补全 & Z-Library 域名探活（借鉴 heartleo/zlib） ====================

    data class BookMetadataMatch(
        val title: String,
        val author: String,
        val coverUrl: String,
        val source: String,
        val publisher: String = "",
        val year: String = "",
        val isbn: String = ""
    )

    suspend fun fetchBookMetadataCandidates(title: String, author: String = ""): List<BookMetadataMatch> =
        withContext(Dispatchers.IO) {
            val cleanTitle = title.trim()
            if (cleanTitle.isEmpty()) return@withContext emptyList()
            val q = if (author.isNotBlank() && author != "未知作者" && author != "本地导入") "$cleanTitle $author" else cleanTitle
            val encoded = URLEncoder.encode(q, "UTF-8")
            val olEncoded = URLEncoder.encode(cleanTitle, "UTF-8")
            val out = mutableListOf<BookMetadataMatch>()

            coroutineScope {
                val doubanDeferred = async {
                    runCatching {
                        val req = Request.Builder()
                            .url("https://book.douban.com/j/subject_suggest?q=$encoded")
                            .header("User-Agent", DESKTOP_UA)
                            .header("Referer", "https://book.douban.com/")
                            .build()
                        httpClient.newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful) return@use emptyList<BookMetadataMatch>()
                            val arr = JSONArray(resp.body.string())
                            buildList {
                                for (i in 0 until minOf(arr.length(), 3)) {
                                    val obj = arr.optJSONObject(i) ?: continue
                                    val pic = obj.optString("pic").replace("/subject/s/public/", "/subject/l/public/")
                                    add(
                                        BookMetadataMatch(
                                            title = obj.optString("title", cleanTitle).ifBlank { cleanTitle },
                                            author = obj.optString("author_name").trim(),
                                            coverUrl = pic,
                                            source = "豆瓣读书",
                                            year = obj.optString("year").trim()
                                        )
                                    )
                                }
                            }
                        }
                    }.getOrDefault(emptyList())
                }

                val olDeferred = async {
                    runCatching {
                        val req = Request.Builder()
                            .url("https://openlibrary.org/search.json?q=$olEncoded&limit=3")
                            .header("User-Agent", DESKTOP_UA)
                            .build()
                        httpClient.newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful) return@use emptyList<BookMetadataMatch>()
                            val docs = JSONObject(resp.body.string()).optJSONArray("docs") ?: return@use emptyList()
                            buildList {
                                for (i in 0 until minOf(docs.length(), 2)) {
                                    val d = docs.optJSONObject(i) ?: continue
                                    val coverId = d.optInt("cover_i", 0)
                                    val olAuthor = d.optJSONArray("author_name")?.optString(0).orEmpty()
                                    val pub = d.optJSONArray("publisher")?.optString(0).orEmpty()
                                    val isbn = d.optJSONArray("isbn")?.optString(0).orEmpty()
                                    val yr = d.optInt("first_publish_year", 0).takeIf { it > 0 }?.toString().orEmpty()
                                    add(
                                        BookMetadataMatch(
                                            title = d.optString("title", cleanTitle).ifBlank { cleanTitle },
                                            author = olAuthor,
                                            coverUrl = if (coverId > 0) "https://covers.openlibrary.org/b/id/$coverId-L.jpg" else "",
                                            source = "Open Library",
                                            publisher = pub,
                                            year = yr,
                                            isbn = isbn
                                        )
                                    )
                                }
                            }
                        }
                    }.getOrDefault(emptyList())
                }

                val gbDeferred = async {
                    runCatching {
                        val req = Request.Builder()
                            .url("https://www.googleapis.com/books/v1/volumes?q=$encoded&maxResults=2")
                            .header("User-Agent", DESKTOP_UA)
                            .build()
                        httpClient.newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful) return@use emptyList<BookMetadataMatch>()
                            val items = JSONObject(resp.body.string()).optJSONArray("items") ?: return@use emptyList()
                            buildList {
                                for (i in 0 until minOf(items.length(), 2)) {
                                    val v = items.optJSONObject(i)?.optJSONObject("volumeInfo") ?: continue
                                    val thumb = v.optJSONObject("imageLinks")?.optString("thumbnail")
                                        ?.replace("http://", "https://").orEmpty()
                                    val isbn = v.optJSONArray("industryIdentifiers")
                                        ?.optJSONObject(0)?.optString("identifier").orEmpty()
                                    val authorStr = v.optJSONArray("authors")?.let { a ->
                                        (0 until a.length()).joinToString(" / ") { a.optString(it) }
                                    }.orEmpty()
                                    add(
                                        BookMetadataMatch(
                                            title = v.optString("title", cleanTitle).ifBlank { cleanTitle },
                                            author = authorStr,
                                            coverUrl = thumb,
                                            source = "Google Books",
                                            publisher = v.optString("publisher"),
                                            year = v.optString("publishedDate").take(4),
                                            isbn = isbn
                                        )
                                    )
                                }
                            }
                        }
                    }.getOrDefault(emptyList())
                }

                out.addAll(doubanDeferred.await())
                out.addAll(olDeferred.await())
                out.addAll(gbDeferred.await())
            }
            out
        }

    suspend fun fetchBookMetadata(title: String, author: String = ""): BookMetadataMatch? {
        val list = fetchBookMetadataCandidates(title, author)
        return list.firstOrNull { it.coverUrl.isNotBlank() } ?: list.firstOrNull()
    }

    /**
     * 借鉴 heartleo/zlib 的 `zlib doctor`：并发探活 Z-Library 镜像节点并返回最快可用域名与耗时
     */
    suspend fun probeBestZLibraryDomain(): Pair<String, Long>? = withContext(Dispatchers.IO) {
        kotlinx.coroutines.coroutineScope {
            val results = ZLIBRARY_MIRRORS.map { domain ->
                async {
                    val start = System.currentTimeMillis()
                    val ok = runCatching {
                        val req = Request.Builder()
                            .url(domain)
                            .head()
                            .header("User-Agent", DESKTOP_UA)
                            .build()
                        httpClient.newCall(req).execute().use { resp ->
                            resp.code in 200..499
                        }
                    }.getOrDefault(false)
                    if (ok) domain to (System.currentTimeMillis() - start) else null
                }
            }.awaitAll().filterNotNull()
            results.minByOrNull { it.second }
        }
    }

    // ==================== 封面代理与多级缓存 ====================

    suspend fun loadProxiedCoverBitmap(url: String): Bitmap? = withContext(Dispatchers.IO) {
        if (url.isBlank()) return@withContext null
        memoryBitmapCache.get(url)?.takeIf { !it.isRecycled }?.let { return@withContext it }

        val key = sha256Short(url)
        val diskFile = File(coverDiskCacheDir, "$key.img")
        if (diskFile.exists() && diskFile.length() > 128) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(diskFile.absolutePath, bounds)
            val maxEdge = maxOf(bounds.outWidth, bounds.outHeight)
            var sample = 1
            while (maxEdge / sample > 840) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeFile(diskFile.absolutePath, opts)?.let { bmp ->
                memoryBitmapCache.put(url, bmp)
                return@withContext bmp
            }
        }

        // 先尝试带源站 Referer 直连，若被防盗链 403 则自动切 wsrv.nl 封面代理
        val referer = when {
            url.contains("doubanio.com") -> "https://book.douban.com/"
            url.contains("myqcloud.com") || url.contains("qq.com") -> "https://weread.qq.com/"
            else -> "https://www.google.com/"
        }
        val candidates = listOf(
            url to referer,
            "https://wsrv.nl/?url=${URLEncoder.encode(url, "UTF-8")}&w=720&output=webp" to "https://wsrv.nl/"
        )

        for ((targetUrl, ref) in candidates) {
            val bytes = runCatching {
                val req = Request.Builder()
                    .url(targetUrl)
                    .header("User-Agent", DESKTOP_UA)
                    .header("Referer", ref)
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) resp.body.bytes() else null
                }
            }.getOrNull()

            if (bytes != null && bytes.size > 200) {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                val maxEdge = maxOf(bounds.outWidth, bounds.outHeight)
                var sample = 1
                while (maxEdge > 0 && maxEdge / sample > 840) sample *= 2
                val bmp = BitmapFactory.decodeByteArray(
                    bytes,
                    0,
                    bytes.size,
                    BitmapFactory.Options().apply { inSampleSize = sample }
                )
                if (bmp != null) {
                    runCatching {
                        val tmp = File(coverDiskCacheDir, "$key.${System.nanoTime()}.tmp")
                        tmp.writeBytes(bytes)
                        if (!tmp.renameTo(diskFile)) {
                            tmp.copyTo(diskFile, overwrite = true)
                            tmp.delete()
                        }
                    }
                    memoryBitmapCache.put(url, bmp)
                    return@withContext bmp
                }
            }
        }
        null
    }

    @Composable
    fun rememberProxiedCover(url: String?): State<Bitmap?> {
        return produceState<Bitmap?>(initialValue = url?.let { memoryBitmapCache.get(it) }, key1 = url) {
            value = if (url.isNullOrBlank()) null else loadProxiedCoverBitmap(url)
        }
    }

    // ==================== 微信读书 5 榜 + 豆瓣读书 4 榜 ====================

    suspend fun fetchRankings(sourceGroup: String, categoryLabel: String): List<RankBookEntry> =
        withContext(Dispatchers.IO) {
            val online = runCatching {
                if (sourceGroup == "微信读书") {
                    fetchWeReadOnline(categoryLabel)
                } else {
                    fetchDoubanOnline(categoryLabel)
                }
            }.getOrDefault(emptyList())

            if (online.isNotEmpty()) online else curatedFallbackRankings(sourceGroup, categoryLabel)
        }

    private fun fetchWeReadOnline(categoryLabel: String): List<RankBookEntry> {
        val code = WEREAD_CATEGORIES.firstOrNull { it.first == categoryLabel }?.second ?: "rising"
        val url = "https://weread.qq.com/web/bookListInCategory/$code?rank=1"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", DESKTOP_UA)
            .header("Referer", "https://weread.qq.com/")
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val root = JSONObject(resp.body.string())
            val books = root.optJSONArray("books") ?: return emptyList()
            val list = ArrayList<RankBookEntry>()
            for (i in 0 until minOf(books.length(), 30)) {
                val item = books.optJSONObject(i) ?: continue
                val info = item.optJSONObject("bookInfo") ?: item
                val title = info.optString("title").trim()
                if (title.isBlank()) continue
                val author = info.optString("author", "佚名").trim()
                val intro = info.optString("intro", "").trim()
                val cover = info.optString("cover", "").replace("/s_", "/t6_")
                val ratingNum = info.optInt("newRating", 880) / 10.0
                list.add(
                    RankBookEntry(
                        id = "wr_${code}_$i",
                        sourceGroup = "微信读书",
                        category = categoryLabel,
                        rank = i + 1,
                        title = title,
                        author = author,
                        rating = "推荐值 ${"%.1f".format(ratingNum)}%",
                        intro = intro.ifBlank { "微信读书「$categoryLabel」高人气上榜好书。" },
                        coverUrl = cover,
                        paletteSeed = abs(title.hashCode())
                    )
                )
            }
            return list
        }
    }

    private fun fetchDoubanOnline(categoryLabel: String): List<RankBookEntry> {
        if (categoryLabel == "Top250") {
            val req = Request.Builder()
                .url("https://book.douban.com/top250?start=0")
                .header("User-Agent", DESKTOP_UA)
                .header("Referer", "https://book.douban.com/")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val doc = Jsoup.parse(resp.body.string())
                val tables = doc.select("tr.item")
                return tables.mapIndexedNotNull { idx, tr ->
                    val title = tr.selectFirst("div.pl2 a")?.attr("title")?.trim()
                        ?: tr.selectFirst("div.pl2 a")?.text()?.trim()
                        ?: return@mapIndexedNotNull null
                    val meta = tr.selectFirst("p.pl")?.text()?.trim().orEmpty()
                    val author = meta.substringBefore('/').trim().ifBlank { "佚名" }
                    val score = tr.selectFirst("span.rating_nums")?.text()?.trim().orEmpty()
                    val quote = tr.selectFirst("span.inq")?.text()?.trim().orEmpty()
                    val cover = tr.selectFirst("a.nbg img")?.attr("src").orEmpty()
                    RankBookEntry(
                        id = "db_top_$idx",
                        sourceGroup = "豆瓣读书",
                        category = categoryLabel,
                        rank = idx + 1,
                        title = title,
                        author = author,
                        rating = if (score.isNotBlank()) "豆瓣 $score" else "豆瓣高分",
                        intro = quote.ifBlank { meta },
                        coverUrl = cover,
                        paletteSeed = abs(title.hashCode())
                    )
                }
            }
        } else {
            val subType = when (categoryLabel) {
                "虚构" -> "book_fiction"
                "非虚构" -> "book_nonfiction"
                else -> "book_latest"
            }
            val url = "https://m.douban.com/rexxar/api/v2/subject_collection/$subType/items?start=0&count=25"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36")
                .header("Referer", "https://m.douban.com/book/")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val arr = JSONObject(resp.body.string()).optJSONArray("subject_collection_items") ?: return emptyList()
                val list = ArrayList<RankBookEntry>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val title = obj.optString("title").trim()
                    if (title.isBlank()) continue
                    val info = obj.optString("card_subtitle").trim()
                    val author = info.substringBefore('/').trim().ifBlank { "佚名" }
                    val ratingVal = obj.optJSONObject("rating")?.optDouble("value", 0.0) ?: 0.0
                    val cover = obj.optJSONObject("cover")?.optString("url").orEmpty()
                    val desc = obj.optString("description").ifBlank { obj.optJSONArray("actions")?.toString().orEmpty() }
                    list.add(
                        RankBookEntry(
                            id = "db_${subType}_$i",
                            sourceGroup = "豆瓣读书",
                            category = categoryLabel,
                            rank = i + 1,
                            title = title,
                            author = author,
                            rating = if (ratingVal > 0) "豆瓣 ${"%.1f".format(ratingVal)}" else "豆瓣热门",
                            intro = desc.ifBlank { info },
                            coverUrl = cover,
                            paletteSeed = abs(title.hashCode())
                        )
                    )
                }
                return list
            }
        }
    }

    // ==================== 安妮的图书馆：四镜像并发测速与自动切线 + URL 构造 ====================

    data class MirrorSpeedResult(
        val name: String,
        val baseUrl: String,
        val latencyMs: Long, // -1 表示超时不可达
        val reachable: Boolean
    )

    suspend fun probeUrlReachable(url: String): Boolean = withContext(Dispatchers.IO) {
        val probeClient = httpClient.newBuilder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .build()
        runCatching {
            val req = Request.Builder()
                .url(url)
                .get()
                .header("User-Agent", DESKTOP_UA)
                .build()
            probeClient.newCall(req).execute().use { resp ->
                if (resp.code !in 200..399) return@use false
                val preview = resp.body.string().take(4096)
                // 过滤停放广告页、官方关停页与空白 JS 重定向壳页
                !preview.contains("The end of Anna's Archive", ignoreCase = true) &&
                    !preview.contains("<title>Redirecting...</title>", ignoreCase = true) &&
                    !preview.contains("Do Not Sell or Share My Personal Information", ignoreCase = true)
            }
        }.getOrDefault(false)
    }

    suspend fun probeAnnasMirrors(): List<MirrorSpeedResult> = coroutineScope {
        val probeClient = httpClient.newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .build()

        ANNAS_MIRRORS.map { (name, base) ->
            async(Dispatchers.IO) {
                val t0 = System.currentTimeMillis()
                val ok = runCatching {
                    val req = Request.Builder()
                        .url(base)
                        .get()
                        .header("User-Agent", DESKTOP_UA)
                        .build()
                    probeClient.newCall(req).execute().use { resp ->
                        if (resp.code !in 200..399) return@use false
                        val preview = resp.body.string().take(4096)
                        !preview.contains("The end of Anna's Archive", ignoreCase = true) &&
                            !preview.contains("<title>Redirecting...</title>", ignoreCase = true) &&
                            !preview.contains("Do Not Sell or Share My Personal Information", ignoreCase = true)
                    }
                }.getOrDefault(false)
                val dt = System.currentTimeMillis() - t0
                MirrorSpeedResult(name, base, if (ok) dt else -1L, ok)
            }
        }.awaitAll().sortedWith(compareBy<MirrorSpeedResult> { !it.reachable }.thenBy { it.latencyMs })
    }

    suspend fun resolveFastestZlibraryUrl(): String? = coroutineScope {
        val jobs = ZLIBRARY_MIRRORS.map { u ->
            async(Dispatchers.IO) { u to probeUrlReachable(u) }
        }
        jobs.awaitAll().firstOrNull { it.second }?.first
    }

    fun buildWebSearchUrl(
        source: String,
        mirrorBase: String,
        query: String,
        formatFilter: String,
        langFilter: String
    ): String {
        val trimmed = query.trim()
        val encoded = if (trimmed.isNotBlank()) URLEncoder.encode(trimmed, "UTF-8") else ""
        return when (source) {
            "xmtx" -> {
                if (trimmed.isBlank()) XMTX_BOOK_URL
                else "https://www.xmtx.org/search?q=$encoded"
            }
            "kgbook" -> "https://www.kgbook.com/"
            "shuge" -> if (trimmed.isBlank()) "https://www.shuge.org/" else "https://www.shuge.org/?s=$encoded"
            "xmsoushu" -> "https://xmsoushu.com/"
            "libgen" -> if (trimmed.isBlank()) "https://libgen.vg/" else "https://libgen.vg/index.php?req=$encoded"
            "haodoo" -> "https://www.haodoo.net/"
            "standardebooks" -> if (trimmed.isBlank()) "https://standardebooks.org/ebooks" else "https://standardebooks.org/ebooks?query=$encoded"
            "gutenberg" -> if (trimmed.isBlank()) "https://www.gutenberg.org/" else "https://www.gutenberg.org/ebooks/search/?query=$encoded"
            "zlibrary" -> {
                val base = mirrorBase.takeIf { it.contains("zlibrary") || it.contains("z-lib") }
                    ?.trimEnd('/') ?: ZLIBRARY_URL.trimEnd('/')
                if (trimmed.isBlank()) "$base/"
                else "$base/s/${encoded.replace("+", "%20")}"
            }
            "pansou" -> PANSOU_QUARK_SEARCH_URL
            else -> buildAnnasSearchUrl(mirrorBase, trimmed, formatFilter, langFilter)
        }
    }

    fun buildAnnasSearchUrl(
        mirrorBase: String,
        query: String,
        formatFilter: String, // "" | "epub" | "pdf" | "mobi" | "azw3" | "txt" | "fb2"
        langFilter: String    // "" | "zh" | "en"
    ): String {
        val cleanBase = mirrorBase.trimEnd('/')
        if (query.isBlank()) return cleanBase
        val encodedQ = URLEncoder.encode(query.trim(), "UTF-8")
        val sb = StringBuilder("$cleanBase/search?q=$encodedQ")
        if (formatFilter.isNotBlank()) sb.append("&ext=$formatFilter")
        if (langFilter.isNotBlank()) sb.append("&lang=$langFilter")
        return sb.toString()
    }

    /**
     * 拦截浏览器下载后通过 OkHttp 带 Cookie + UA 下载到临时文件供解析器自动入库
     */
    suspend fun downloadFileFromWeb(
        url: String,
        cookieHeader: String?,
        userAgent: String?,
        referer: String?,
        suggestedFileName: String?
    ): Pair<File, String> = withContext(Dispatchers.IO) {
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent?.takeIf { it.isNotBlank() } ?: DESKTOP_UA)
        if (!cookieHeader.isNullOrBlank()) reqBuilder.header("Cookie", cookieHeader)
        if (!referer.isNullOrBlank()) reqBuilder.header("Referer", referer)

        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("下载响应异常 HTTP ${resp.code}")
            val cd = resp.header("Content-Disposition").orEmpty()
            val resolvedName = extractFileName(cd, url, suggestedFileName)
            val outFile = File(downloadTempDir, "${System.currentTimeMillis()}_$resolvedName")
            val maxBytes = 150L * 1024L * 1024L
            var total = 0L
            resp.body.byteStream().use { input ->
                FileOutputStream(outFile).use { out ->
                    val buf = ByteArray(16384)
                    while (true) {
                        val r = input.read(buf)
                        if (r <= 0) break
                        total += r
                        if (total > maxBytes) {
                            outFile.delete()
                            throw IllegalArgumentException("下载文件超过 150MB 上限")
                        }
                        out.write(buf, 0, r)
                    }
                }
            }
            outFile to resolvedName
        }
    }

    // ==================== 夸克网盘：桌面 UA、Cookie 合并防 403、200 条分页、目录筛选、连续导入 ====================

    data class QuarkFileEntry(
        val fid: String,
        val fileName: String,
        val isDir: Boolean,
        val sizeBytes: Long,
        val updatedAt: Long
    )

    /**
     * Cookie 合并防 403：将旧 Cookie 与新 Set-Cookie / WebView Cookie 去重合并，保留最新键值
     */
    fun mergeCookies(vararg rawCookies: String?): String {
        val map = LinkedHashMap<String, String>()
        rawCookies.filterNotNull().forEach { cookieStr ->
            cookieStr.split(';').forEach { part ->
                val trimmed = part.trim()
                val eq = trimmed.indexOf('=')
                if (eq > 0) {
                    val k = trimmed.substring(0, eq).trim()
                    val v = trimmed.substring(eq + 1).trim()
                    val lower = k.lowercase()
                    if (lower !in setOf("path", "domain", "expires", "max-age", "samesite", "secure", "httponly") && v.isNotEmpty()) {
                        map[k] = v
                    }
                }
            }
        }
        return map.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    /**
     * 夸克网盘目录读取（严格 200 条分页 _size=200，桌面 UA + drive-pc Referer 防 403）
     */
    suspend fun listQuarkDirectory(
        pdirFid: String,
        page: Int,
        cookie: String
    ): Result<Pair<List<QuarkFileEntry>, String>> = withContext(Dispatchers.IO) {
        runCatching {
            if (cookie.isBlank()) throw IllegalArgumentException("请先登录夸克网盘或粘贴 Cookie")
            val url = "https://drive-pc.quark.cn/1/clouddrive/file/sort?pr=ucpro&fr=pc&uc_param_str=&pdir_fid=$pdirFid&_page=$page&_size=200&_fetch_total=1&_fetch_sub_dirs=0&_sort=file_type:asc,updated_at:desc"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", DESKTOP_UA)
                .header("Referer", "https://pan.quark.cn/")
                .header("Origin", "https://pan.quark.cn")
                .header("Accept", "application/json, text/plain, */*")
                .header("Cookie", cookie)
                .build()

            httpClient.newCall(req).execute().use { resp ->
                val setCookies = resp.headers("Set-Cookie").joinToString("; ") { it.substringBefore(';') }
                val mergedCookie = mergeCookies(cookie, setCookies)
                val bodyText = resp.body.string()
                if (resp.code == 403 || resp.code == 401) {
                    throw IllegalStateException("夸克鉴权失效 (${resp.code})，请刷新桌面登录或更新 Cookie")
                }
                val root = JSONObject(bodyText)
                if (root.optInt("status", 200) != 200 && root.optInt("code", 0) != 0) {
                    throw IllegalStateException(root.optString("message", "网盘列表读取失败"))
                }
                val listArr = root.optJSONObject("data")?.optJSONArray("list") ?: JSONArray()
                val items = ArrayList<QuarkFileEntry>(listArr.length())
                for (i in 0 until listArr.length()) {
                    val obj = listArr.optJSONObject(i) ?: continue
                    val isDir = obj.optBoolean("dir", false) || obj.optInt("file_type", 1) == 0
                    items.add(
                        QuarkFileEntry(
                            fid = obj.optString("fid"),
                            fileName = obj.optString("file_name"),
                            isDir = isDir,
                            sizeBytes = obj.optLong("size", 0L),
                            updatedAt = obj.optLong("updated_at", 0L)
                        )
                    )
                }
                items to mergedCookie
            }
        }
    }

    /**
     * 获取夸克单文件直链并下载到临时文件用于连续导入
     */
    suspend fun downloadQuarkFile(entry: QuarkFileEntry, cookie: String): Pair<File, String> =
        withContext(Dispatchers.IO) {
            if (entry.sizeBytes > 150L * 1024L * 1024L) {
                throw IllegalArgumentException("《${entry.fileName}》超过 150MB 上限")
            }
            val payload = JSONObject().put("fids", JSONArray().put(entry.fid)).toString()
            val req = Request.Builder()
                .url("https://drive-pc.quark.cn/1/clouddrive/file/download?pr=ucpro&fr=pc&uc_param_str=")
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .header("User-Agent", DESKTOP_UA)
                .header("Referer", "https://pan.quark.cn/")
                .header("Origin", "https://pan.quark.cn")
                .header("Cookie", cookie)
                .build()

            var mergedCookie = cookie
            val downloadUrl = httpClient.newCall(req).execute().use { resp ->
                val setCookies = resp.headers("Set-Cookie").joinToString("; ") { it.substringBefore(';') }
                mergedCookie = mergeCookies(cookie, setCookies)
                val root = JSONObject(resp.body.string())
                val arr = root.optJSONArray("data")
                val dl = arr?.optJSONObject(0)?.optString("download_url").orEmpty()
                if (dl.isBlank()) throw IllegalStateException("未能获取《${entry.fileName}》下载链接 (${root.optString("message")})")
                dl
            }

            val (file, _) = downloadFileFromWeb(
                url = downloadUrl,
                cookieHeader = mergedCookie,
                userAgent = DESKTOP_UA,
                referer = "https://pan.quark.cn/",
                suggestedFileName = entry.fileName
            )
            file to mergedCookie
        }

    /**
     * 确保夸克根目录存在「书荟」文件夹（若不存在则自动新建，遇到同名已存在则自动复用），返回 (folderFid, mergedCookie)
     */
    suspend fun ensureQuarkBackupFolder(
        folderName: String = "书荟",
        cookie: String
    ): Pair<String, String> = withContext(Dispatchers.IO) {
        var currentCk = cookie
        for (page in 1..5) {
            val (rootList, ckNext) = listQuarkDirectory("0", page, currentCk).getOrThrow()
            currentCk = ckNext
            rootList.firstOrNull { it.isDir && it.fileName == folderName }?.let {
                return@withContext it.fid to currentCk
            }
            if (rootList.size < 200) break
        }
        val payload = JSONObject()
            .put("pdir_fid", "0")
            .put("file_name", folderName)
            .put("dir_path", "")
            .put("dir_init_lock", false)
            .toString()
        val req = Request.Builder()
            .url("https://drive-pc.quark.cn/1/clouddrive/file?pr=ucpro&fr=pc&uc_param_str=")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("User-Agent", DESKTOP_UA)
            .header("Referer", "https://pan.quark.cn/")
            .header("Origin", "https://pan.quark.cn")
            .header("Cookie", currentCk)
            .build()
        httpClient.newCall(req).execute().use { resp ->
            val setCookies = resp.headers("Set-Cookie").joinToString("; ") { it.substringBefore(';') }
            val merged = mergeCookies(currentCk, setCookies)
            val bodyStr = resp.body.string()
            if (resp.code == 401 || resp.code == 403) {
                throw IllegalStateException("夸克登录态失效 (HTTP ${resp.code})，请重新登录")
            }
            val root = runCatching { JSONObject(bodyStr) }.getOrNull()
                ?: throw IllegalStateException("创建「$folderName」失败：返回异常响应 (HTTP ${resp.code})")
            val fid = root.optJSONObject("data")?.optString("fid").orEmpty()
            if (fid.isNotBlank()) return@withContext fid to merged

            // 若夸克提示同名目录已存在，则再次检索根目录复用该目录
            val msg = root.optString("message", bodyStr.take(80))
            if (root.optInt("code", 0) == 23008 || msg.contains("已存在") || msg.contains("exist", ignoreCase = true)) {
                val (retryList, ckRetry) = listQuarkDirectory("0", 1, merged).getOrThrow()
                retryList.firstOrNull { it.isDir && it.fileName == folderName }?.let {
                    return@withContext it.fid to ckRetry
                }
            }
            throw IllegalStateException("创建「$folderName」失败：$msg")
        }
    }

    /**
     * 上传本地文件到夸克网盘指定目录（pre → 秒传 hash 校验 → OSS 分片直传 → CompleteMultipartUpload(+callback) → finish）
     */
    suspend fun uploadFileToQuark(
        pdirFid: String,
        file: File,
        uploadFileName: String,
        cookie: String
    ): String = withContext(Dispatchers.IO) {
        if (cookie.isBlank()) throw IllegalArgumentException("请先登录夸克网盘")
        if (!file.exists() || file.length() <= 0L) throw IllegalArgumentException("待上传文件不存在或为空：$uploadFileName")

        val safeName = sanitizeFileName(uploadFileName)
        val fileSize = file.length()
        val (md5Hex, sha1Hex) = computeMd5AndSha1Hex(file)
        val now = System.currentTimeMillis()
        val mimeType = when (safeName.substringAfterLast('.', "").lowercase()) {
            "epub" -> "application/epub+zip"
            "pdf" -> "application/pdf"
            "json" -> "application/json"
            "txt" -> "text/plain"
            else -> "application/octet-stream"
        }

        // 1. pre 预创建上传任务
        val prePayload = JSONObject()
            .put("ccp_hash_update", true)
            .put("dir_name", "")
            .put("file_name", safeName)
            .put("format_type", mimeType)
            .put("l_created_at", now)
            .put("l_updated_at", now)
            .put("pdir_fid", pdirFid)
            .put("size", fileSize)
            .toString()

        var mergedCookie = cookie
        val preReq = Request.Builder()
            .url("https://drive-pc.quark.cn/1/clouddrive/file/upload/pre?pr=ucpro&fr=pc&uc_param_str=")
            .post(prePayload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("User-Agent", DESKTOP_UA)
            .header("Referer", "https://pan.quark.cn/")
            .header("Origin", "https://pan.quark.cn")
            .header("Cookie", mergedCookie)
            .build()

        val preRoot = httpClient.newCall(preReq).execute().use { resp ->
            val setCookies = resp.headers("Set-Cookie").joinToString("; ") { it.substringBefore(';') }
            mergedCookie = mergeCookies(mergedCookie, setCookies)
            val bodyStr = resp.body.string()
            if (!resp.isSuccessful) {
                val errMsg = runCatching { JSONObject(bodyStr).optString("message") }.getOrNull().orEmpty()
                throw IllegalStateException(
                    "上传预检失败 HTTP ${resp.code}${if (errMsg.isNotBlank()) "：$errMsg" else "（请确认夸克登录未过期）"}"
                )
            }
            val root = runCatching { JSONObject(bodyStr) }.getOrNull()
                ?: throw IllegalStateException("上传预检返回非 JSON 响应（请重新登录夸克）")
            if (root.optInt("status", 200) != 200 && root.optInt("code", 0) != 0) {
                throw IllegalStateException("上传预检失败：${root.optString("message")}")
            }
            root
        }

        val preData = preRoot.optJSONObject("data") ?: throw IllegalStateException("上传预检响应为空")
        if (preData.optBoolean("finish", false)) return@withContext mergedCookie

        val taskId = preData.optString("task_id")
        val uploadId = preData.optString("upload_id")
        val objKey = preData.optString("obj_key").trimStart('/')
        val bucket = preData.optString("bucket")
        val authInfo = preData.optString("auth_info")
        val callbackJson = preData.optJSONObject("callback")
        val serverPartSize = preRoot.optJSONObject("metadata")?.optInt("part_size", 0)
            ?.takeIf { it > 0 }
            ?: preData.optInt("part_size", 0).takeIf { it > 0 }
            ?: (4 * 1024 * 1024)
        val uploadUrlBase = preData.optString("upload_url").ifBlank { "https://$bucket.oss-cn-hangzhou.aliyuncs.com" }

        if (taskId.isBlank() || uploadId.isBlank() || objKey.isBlank() || bucket.isBlank() || authInfo.isBlank()) {
            throw IllegalStateException("上传预检参数不完整（请重新登录夸克后重试）")
        }

        // 2. 秒传哈希校验
        val hashPayload = JSONObject()
            .put("md5", md5Hex)
            .put("sha1", sha1Hex)
            .put("task_id", taskId)
            .toString()
        val hashReq = Request.Builder()
            .url("https://drive-pc.quark.cn/1/clouddrive/file/update/hash?pr=ucpro&fr=pc&uc_param_str=")
            .post(hashPayload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("User-Agent", DESKTOP_UA)
            .header("Referer", "https://pan.quark.cn/")
            .header("Origin", "https://pan.quark.cn")
            .header("Cookie", mergedCookie)
            .build()
        val hashFinished = httpClient.newCall(hashReq).execute().use { resp ->
            val setCookies = resp.headers("Set-Cookie").joinToString("; ") { it.substringBefore(';') }
            mergedCookie = mergeCookies(mergedCookie, setCookies)
            val bodyStr = resp.body.string()
            if (!resp.isSuccessful) {
                throw IllegalStateException("秒传校验失败 HTTP ${resp.code}")
            }
            val root = runCatching { JSONObject(bodyStr) }.getOrNull()
                ?: throw IllegalStateException("秒传校验返回异常响应")
            root.optJSONObject("data")?.optBoolean("finish", false) == true
        }
        if (hashFinished) return@withContext mergedCookie

        // 3. 分片上传到 OSS（使用服务端下发的 part_size；Body 传 null Content-Type 防止 OkHttp 自动追加 charset 破坏签名）
        val partSize = serverPartSize.coerceIn(100 * 1024, 16 * 1024 * 1024)
        val partEtags = mutableListOf<Pair<Int, String>>()
        val gmtFmt = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("GMT")
        }
        val cleanHost = uploadUrlBase
            .removePrefix("https://")
            .removePrefix("http://")
            .substringBefore('/')
            .trimEnd('/')
        val ossEndpoint = if (cleanHost.startsWith("$bucket.")) "https://$cleanHost" else "https://$bucket.$cleanHost"
        val uaOss = "aliyun-sdk-js/6.6.1 Chrome 131"

        FileInputStream(file).use { fis ->
            val buf = ByteArray(partSize)
            var partNumber = 1
            while (true) {
                var offset = 0
                while (offset < partSize) {
                    val r = fis.read(buf, offset, partSize - offset)
                    if (r <= 0) break
                    offset += r
                }
                if (offset <= 0) break

                val gmtDate = gmtFmt.format(Date())
                val authMeta = "PUT\n\n$mimeType\n$gmtDate\nx-oss-date:$gmtDate\nx-oss-user-agent:$uaOss\n/$bucket/$objKey?partNumber=$partNumber&uploadId=$uploadId"
                val (authKey, ckAfterAuth) = requestQuarkUploadAuth(taskId, authInfo, authMeta, mergedCookie)
                mergedCookie = ckAfterAuth

                val partBytes = if (offset == buf.size) buf else buf.copyOf(offset)
                val putReq = Request.Builder()
                    .url("$ossEndpoint/$objKey?partNumber=$partNumber&uploadId=$uploadId")
                    .put(partBytes.toRequestBody(null))
                    .header("Authorization", authKey)
                    .header("x-oss-date", gmtDate)
                    .header("x-oss-user-agent", uaOss)
                    .header("Content-Type", mimeType)
                    .build()

                val etag = httpClient.newCall(putReq).execute().use { putResp ->
                    if (!putResp.isSuccessful) {
                        val ossMsg = extractOssErrorMessage(putResp.body.string())
                        throw IllegalStateException("分片 $partNumber 上传失败 HTTP ${putResp.code}$ossMsg")
                    }
                    putResp.header("ETag")?.takeIf { it.isNotBlank() }
                        ?: throw IllegalStateException("分片 $partNumber 缺少 ETag 响应头")
                }
                partEtags.add(partNumber to etag)
                partNumber++
            }
        }

        // 4. CompleteMultipartUpload（严格对齐 Content-Type、Content-MD5 与 x-oss-callback 字典序签名）
        val completeXml = buildString {
            append("<CompleteMultipartUpload>")
            partEtags.forEach { (num, etag) ->
                append("<Part><PartNumber>$num</PartNumber><ETag>$etag</ETag></Part>")
            }
            append("</CompleteMultipartUpload>")
        }
        val completeXmlBytes = completeXml.toByteArray(Charsets.UTF_8)
        val contentMd5B64 = Base64.getEncoder().encodeToString(
            MessageDigest.getInstance("MD5").digest(completeXmlBytes)
        )
        val callbackB64 = callbackJson?.toString()?.let {
            Base64.getEncoder().encodeToString(it.toByteArray(Charsets.UTF_8))
        }.orEmpty()

        val completeDate = gmtFmt.format(Date())
        val completeMime = "application/xml"
        val canonicalHeaders = buildString {
            if (callbackB64.isNotBlank()) {
                append("x-oss-callback:").append(callbackB64).append('\n')
            }
            append("x-oss-date:").append(completeDate).append('\n')
            append("x-oss-user-agent:").append(uaOss)
        }
        val completeMeta = "POST\n$contentMd5B64\n$completeMime\n$completeDate\n$canonicalHeaders\n/$bucket/$objKey?uploadId=$uploadId"
        val (completeAuth, ckAfterCompleteAuth) = requestQuarkUploadAuth(taskId, authInfo, completeMeta, mergedCookie)
        mergedCookie = ckAfterCompleteAuth

        val completeReqBuilder = Request.Builder()
            .url("$ossEndpoint/$objKey?uploadId=$uploadId")
            .post(completeXmlBytes.toRequestBody(null))
            .header("Authorization", completeAuth)
            .header("Content-MD5", contentMd5B64)
            .header("Content-Type", completeMime)
            .header("x-oss-date", completeDate)
            .header("x-oss-user-agent", uaOss)
        if (callbackB64.isNotBlank()) {
            completeReqBuilder.header("x-oss-callback", callbackB64)
        }
        httpClient.newCall(completeReqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) {
                val ossMsg = extractOssErrorMessage(resp.body.string())
                throw IllegalStateException("合并分片失败 HTTP ${resp.code}$ossMsg")
            }
        }

        // 5. finish 确认入库
        val finishPayload = JSONObject()
            .put("obj_key", objKey)
            .put("task_id", taskId)
            .toString()
        val finishReq = Request.Builder()
            .url("https://drive-pc.quark.cn/1/clouddrive/file/upload/finish?pr=ucpro&fr=pc&uc_param_str=")
            .post(finishPayload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("User-Agent", DESKTOP_UA)
            .header("Referer", "https://pan.quark.cn/")
            .header("Origin", "https://pan.quark.cn")
            .header("Cookie", mergedCookie)
            .build()
        httpClient.newCall(finishReq).execute().use { resp ->
            val setCookies = resp.headers("Set-Cookie").joinToString("; ") { it.substringBefore(';') }
            mergedCookie = mergeCookies(mergedCookie, setCookies)
            val bodyStr = resp.body.string()
            if (!resp.isSuccessful) {
                val errMsg = runCatching { JSONObject(bodyStr).optString("message") }.getOrNull().orEmpty()
                throw IllegalStateException("完成上传确认失败 HTTP ${resp.code}${if (errMsg.isNotBlank()) "：$errMsg" else ""}")
            }
            val root = runCatching { JSONObject(bodyStr) }.getOrNull()
            if (root != null && root.optInt("status", 200) != 200 && root.optInt("code", 0) != 0) {
                throw IllegalStateException("完成上传确认失败：${root.optString("message")}")
            }
        }
        mergedCookie
    }

    /**
     * 拉取指定目录下的全部文件（自动分页，最多 1000 条）
     */
    suspend fun listAllQuarkFiles(
        dirFid: String,
        cookie: String
    ): Pair<List<QuarkFileEntry>, String> = withContext(Dispatchers.IO) {
        var currentCk = cookie
        val all = mutableListOf<QuarkFileEntry>()
        for (page in 1..5) {
            val (list, ckNext) = listQuarkDirectory(dirFid, page, currentCk).getOrThrow()
            currentCk = ckNext
            all.addAll(list)
            if (list.size < 200) break
        }
        all to currentCk
    }

    /**
     * 删除夸克网盘指定 fid 列表的文件（移入回收站 action_type = 2）
     */
    suspend fun deleteQuarkFiles(
        fids: List<String>,
        cookie: String
    ): String = withContext(Dispatchers.IO) {
        val cleanFids = fids.filter { it.isNotBlank() }.distinct()
        if (cleanFids.isEmpty() || cookie.isBlank()) return@withContext cookie
        var mergedCookie = cookie
        cleanFids.chunked(50).forEach { batch ->
            val arr = JSONArray()
            batch.forEach { arr.put(it) }
            val payload = JSONObject()
                .put("action_type", 2)
                .put("filelist", arr)
                .put("exclude_fids", JSONArray())
                .toString()
            val req = Request.Builder()
                .url("https://drive-pc.quark.cn/1/clouddrive/file/delete?pr=ucpro&fr=pc&uc_param_str=")
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .header("User-Agent", DESKTOP_UA)
                .header("Referer", "https://pan.quark.cn/")
                .header("Origin", "https://pan.quark.cn")
                .header("Cookie", mergedCookie)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val setCookies = resp.headers("Set-Cookie").joinToString("; ") { it.substringBefore(';') }
                mergedCookie = mergeCookies(mergedCookie, setCookies)
            }
        }
        mergedCookie
    }

    /**
     * 安全清理夸克「书荟」目录中的旧备份文件：
     * 仅在新备份上传完成后调用；同一进度档案或同一本书的旧版/重复副本（如 "书名(1).epub"、旧版 ".txt"）会被自动删除，
     * 且秒传复用同一个 fid 的最新文件绝不会被误删。
     */
    suspend fun cleanupSupersededBackupFiles(
        backupFid: String,
        previousEntries: List<QuarkFileEntry>,
        uploadedNames: Set<String>,
        cookie: String
    ): Pair<Int, String> = withContext(Dispatchers.IO) {
        val (afterList, ck1) = listAllQuarkFiles(backupFid, cookie)
        val oldIds = previousEntries.map { it.fid }.toSet()
        val filesOnly = afterList.filter { !it.isDir }

        val toDelete = mutableSetOf<String>()

        // 1. 进度档案只保留最新的一份
        val progressFiles = filesOnly
            .filter { it.fileName.endsWith(".shuhui.json", true) || it.fileName.contains("书荟阅读进度") }
            .sortedWith(compareByDescending<QuarkFileEntry> { it.updatedAt }.thenBy { it.fid in oldIds })
        progressFiles.drop(1).forEach { toDelete.add(it.fid) }

        // 2. 书籍文件按规范化书名（去除夸克自动加的 "(1)"/" (2)" 及后缀）只保留最新一份
        val normalizedUploadedStems = uploadedNames
            .filterNot { it.endsWith(".shuhui.json", true) || it.contains("书荟阅读进度") }
            .map { normalizeBackupStem(it) }
            .filter { it.isNotBlank() }
            .toSet()

        filesOnly
            .filterNot { it.fileName.endsWith(".shuhui.json", true) || it.fileName.contains("书荟阅读进度") }
            .groupBy { normalizeBackupStem(it.fileName) }
            .forEach { (stem, entries) ->
                if (stem.isNotBlank() && (entries.size > 1 || stem in normalizedUploadedStems)) {
                    val sorted = entries.sortedWith(
                        compareByDescending<QuarkFileEntry> { it.updatedAt }
                            .thenBy { it.fid in oldIds }
                    )
                    sorted.drop(1).forEach { toDelete.add(it.fid) }
                }
            }

        if (toDelete.isEmpty()) return@withContext 0 to ck1
        val ck2 = deleteQuarkFiles(toDelete.toList(), ck1)
        toDelete.size to ck2
    }

    private fun normalizeBackupStem(fileName: String): String {
        val withoutExt = fileName.substringBeforeLast('.', fileName).trim()
        return withoutExt.replace(Regex("""\s*[\(（]\d+[\)）]\s*$"""), "").trim().lowercase()
    }

    private fun extractOssErrorMessage(xml: String): String {
        val code = Regex("""<Code>([^<]+)</Code>""").find(xml)?.groupValues?.getOrNull(1).orEmpty()
        val msg = Regex("""<Message>([^<]+)</Message>""").find(xml)?.groupValues?.getOrNull(1).orEmpty()
        return when {
            code.isNotBlank() && msg.isNotBlank() -> "（$code: $msg）"
            code.isNotBlank() -> "（$code）"
            msg.isNotBlank() -> "（$msg）"
            else -> ""
        }
    }

    private fun requestQuarkUploadAuth(
        taskId: String,
        authInfo: String,
        authMeta: String,
        cookie: String
    ): Pair<String, String> {
        val payload = JSONObject()
            .put("auth_info", authInfo)
            .put("auth_meta", authMeta)
            .put("task_id", taskId)
            .toString()
        val req = Request.Builder()
            .url("https://drive-pc.quark.cn/1/clouddrive/file/upload/auth?pr=ucpro&fr=pc&uc_param_str=")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("User-Agent", DESKTOP_UA)
            .header("Referer", "https://pan.quark.cn/")
            .header("Origin", "https://pan.quark.cn")
            .header("Cookie", cookie)
            .build()
        httpClient.newCall(req).execute().use { resp ->
            val setCookies = resp.headers("Set-Cookie").joinToString("; ") { it.substringBefore(';') }
            val merged = mergeCookies(cookie, setCookies)
            val bodyStr = resp.body.string()
            if (!resp.isSuccessful) {
                throw IllegalStateException("获取上传授权失败 HTTP ${resp.code}")
            }
            val root = runCatching { JSONObject(bodyStr) }.getOrNull()
                ?: throw IllegalStateException("获取上传授权返回异常响应")
            val key = root.optJSONObject("data")?.optString("auth_key").orEmpty()
            if (key.isBlank()) throw IllegalStateException("获取上传授权失败：${root.optString("message")}")
            return key to merged
        }
    }

    private fun computeMd5AndSha1Hex(file: File): Pair<String, String> {
        val md5 = MessageDigest.getInstance("MD5")
        val sha1 = MessageDigest.getInstance("SHA-1")
        FileInputStream(file).use { fis ->
            val buf = ByteArray(1024 * 1024)
            while (true) {
                val r = fis.read(buf)
                if (r <= 0) break
                md5.update(buf, 0, r)
                sha1.update(buf, 0, r)
            }
        }
        val md5Hex = md5.digest().joinToString("") { "%02x".format(it) }
        val sha1Hex = sha1.digest().joinToString("") { "%02x".format(it) }
        return md5Hex to sha1Hex
    }

    // ==================== 离线精选榜单兜底（确保弱网/离线秒出高质量书单） ====================

    private fun curatedFallbackRankings(sourceGroup: String, category: String): List<RankBookEntry> {
        val pool = if (sourceGroup == "微信读书") {
            when (category) {
                "飙升" -> listOf(
                    Triple("长安的荔枝", "马伯庸", "大唐天宝十四载，九品小吏李善德接下一道跨越五千里的鲜荔枝转运死命令。以微观算学折射盛唐官场运转肌理。"),
                    Triple("额尔古纳河右岸", "迟子建", "以一位年届九旬的鄂温克族最后一位女酋长的自述口吻，铺展北方森林民族与驯鹿相依百年的苍茫史诗。"),
                    Triple("太白金星有点烦", "马伯庸", "天庭职场视角重述西游取经筹备幕后，在幽默辛辣的公文往来中照见人情世故与初心。"),
                    Triple("沧浪之水", "阎真", "知识分子池大为在时代浪潮与现实夹缝中的精神挣扎与人格蜕变，深刻叩问清高与世俗的边界。"),
                    Triple("我的阿勒泰", "李娟", "北疆阿勒泰牧场清澈明朗的四季日常，在荒野、毡房与戈壁风声里重拾蓬勃朴素的生命力。"),
                    Triple("认知觉醒", "周岭", "从脑科学、元认知与潜意识三层视角拆解焦虑根源，构建可持续自我成长的内在飞轮。")
                )
                "热搜" -> listOf(
                    Triple("三体", "刘慈欣", "从红岸基地向宇宙发出的第一声呼唤开始，两个文明在黑暗森林法则下的宏大博弈正式揭幕。"),
                    Triple("活着", "余华", "福贵一生历经时代跌宕与亲人聚散，最终与一头老牛在阳光下平静耕作，写尽中国人对苦难的坚韧承受。"),
                    Triple("平凡的世界", "路遥", "黄土高原双水村孙少安、孙少平两兄弟在改革开放大潮中挥洒汗水、追求尊严与理想的恢弘画卷。"),
                    Triple("明朝那些事儿", "当年明月", "以现代风趣笔触还原明代近三百年帝王将相的权谋抉择与人性温度，史料扎实而读来欲罢不能。"),
                    Triple("百年孤独", "加西亚·马尔克斯", "布恩迪亚家族七代人在马孔多小镇的传奇兴衰，魔幻与现实交织成拉丁美洲的百年宿命镜像。"),
                    Triple("悉达多", "赫尔曼·黑塞", "古印度贵族青年悉达多告别优渥生活，历经苦行、尘世沉沦与河边顿悟，寻得内心圆融的哲思经典。")
                )
                "新书" -> listOf(
                    Triple("食南之徒", "马伯庸", "西汉使者唐蒙借一味枸酱溯流推演南越地理格局，在岭南烟火美食背后展开大一统前夜的外交棋局。"),
                    Triple("草民", "蔡崇达", "回到闽南东石镇海风吹拂的宗祠与街巷，记录那些像野草般生生不息的普通乡亲的悲欢尊严。"),
                    Triple("失明症漫记", "若泽·萨拉马戈", "一场突如其来的白色失明席卷城市，在秩序崩解的极端寓言中审视人性的脆弱、尊严与微光。"),
                    Triple("哲学家的最后一课", "朱锐", "一位哲人在生命终章与学生的真诚对谈，坦然探讨死亡、痛苦、勇气与精神自由的澄明之书。"),
                    Triple("康熙的红票", "孙立天", "以一张尘封三百年的清宫西洋红票为线索，揭开康熙帝与西方传教士在中西历法科技交汇处的隐秘历史。")
                )
                "小说" -> listOf(
                    Triple("白鹿原", "陈忠实", "渭河平原白嘉轩与鹿子霖两大家族半个世纪的恩怨纠葛，镌刻出关中大地的礼俗魂魄与沧桑巨变。"),
                    Triple("红楼梦", "曹雪芹", "大观园内钟鸣鼎食与诗酒风流的繁华梦影，在草蛇灰线间写尽世态炎凉与中国古典审美巅峰。"),
                    Triple("围城", "钱锺书", "留洋归来的方鸿渐在婚恋、教职与旅途中的连环窘境，妙语如珠地道破现代人进退失据的精神围城。"),
                    Triple("繁花", "金宇澄", "沪语韵味铺陈六十至九十年代上海弄堂与饭局往事，千姿百态的市井男女在时代流转中冷暖自知。"),
                    Triple("基督山伯爵", "大仲马", "青年水手唐泰斯蒙冤入狱十四载，携宝藏化身基督山伯爵归来，上演波澜壮阔的恩仇史诗。")
                )
                else -> listOf(
                    Triple("人类简史", "尤瓦尔·赫拉利", "从认知革命、农业革命到科学革命，宏阔审视智人如何凭借虚构故事协作成为地球主宰。"),
                    Triple("乡土中国", "费孝通", "凝练剖析差序格局、礼治秩序与熟人社会肌理，理解中国传统社会底层逻辑的奠基之作。"),
                    Triple("苏东坡传", "林语堂", "以温润通透的笔墨描绘苏轼集文豪、书画家、地方良吏与旷达生活家于一身的璀璨人生。"),
                    Triple("被讨厌的勇气", "岸见一郎 / 古贺史健", "青年与哲人五夜对话阐释阿德勒心理学：课题分离、不被过去决定，在当下握回自由选择权。"),
                    Triple("万历十五年", "黄仁宇", "截取表面平淡的1587年横切面，剖析万历皇帝、张居正、海瑞等人在制度惯性下的历史困局。")
                )
            }
        } else {
            when (category) {
                "Top250" -> listOf(
                    Triple("红楼梦", "曹雪芹", "都云作者痴，谁解其中味。中国古典长篇小说艺术至境。"),
                    Triple("活着", "余华", "人是为活着本身而活着的，而不是为了活着之外的任何事物所活着。"),
                    Triple("百年孤独", "加西亚·马尔克斯", "生命中曾经有过的所有灿烂，原来终究都需要用寂寞来偿还。"),
                    Triple("1984", "乔治·奥威尔", "深刻冷静的现代政治寓言，警醒个体独立思考与语言真实的珍贵价值。"),
                    Triple("飘", "玛格丽特·米切尔", "无论经历怎样的战火与失去了什么，明天又是新的一天。"),
                    Triple("小王子", "圣埃克苏佩里", "所有的大人都曾经是小孩，虽然只有少数人记得。")
                )
                "虚构" -> listOf(
                    Triple("夜晚的潜水艇", "陈春成", "九篇瑰丽深邃的中文幻想短篇，在古旧山水、造笔匠艺与深海潜航之间构筑奇绝想象秘境。"),
                    Triple("克拉拉与太阳", "石黑一雄", "太阳能人工智能朋友克拉拉隔着橱窗观察人类世界，以纯净目光叩问爱与不可替代的灵魂。"),
                    Triple("明亮的夜晚", "崔恩荣", "曾祖母、祖母、母亲与“我”四代女性跨越百年的相依相惜，温柔抚平岁月褶皱里的隐痛。"),
                    Triple("那不勒斯四部曲", "埃莱娜·费兰特", "莱农与莉拉长达半个世纪的友谊、竞争与命运共振，细腻犀利地解剖女性成长与阶层突围。"),
                    Triple("树上的男爵", "伊塔洛·卡尔维诺", "十二岁少年柯希莫爬上树冠终身不再踏足地面，却在树林之上深情参与了整个人间。")
                )
                "非虚构" -> listOf(
                    Triple("置身事内", "兰小欢", "深入浅出拆解中国地方政府投融资、土地财政与产业政策运作逻辑，贴近现实的经济学佳作。"),
                    Triple("邓小平时代", "傅高义", "全景式梳理改革开放历史转折期的关键决策脉络与时代风云人物群像。"),
                    Triple("你当像鸟飞往你的山", "塔拉·韦斯特弗", "十七岁前从未踏入教室的爱达荷山区女孩，借由教育冲破原生偏执藩篱、重塑自我的真实记录。"),
                    Triple("枪炮、病菌与钢铁", "贾雷德·戴蒙德", "跨越一万三千年地理生态与农业传播史，解释各大洲人类社会发展轨迹差异的博物巨著。"),
                    Triple("秋园", "杨本芬", "一位花甲老人伏在厨房小凳上写下母亲秋园跨越民国与当代的颠沛一生，字字质朴却重若千钧。")
                )
                else -> listOf(
                    Triple("命运", "蔡崇达", "九十九岁阿太在神明与风浪环绕的海边小镇，用一生回答人该如何与无常命运握手言和。"),
                    Triple("厌女", "上野千鹤子", "犀利剖析日常生活与文化结构中隐而不显的性别偏见机制，引发广泛社会讨论的思想读本。"),
                    Triple("可能性的艺术", "刘瑜", "以广阔比较视野审视不同国家现代转型道路的分野、约束条件与历史偶然。"),
                    Triple("长安的荔枝", "马伯庸", "就算失败，我也想知道，自己倒在距离终点多远的地方。"),
                    Triple("纳瓦尔宝典", "埃里克·乔根森", "硅谷投资人纳瓦尔关于杠杆时代财富积累、阅读习惯与内心幸福哲学的精粹语录汇编。")
                )
            }
        }
        return pool.mapIndexed { idx, (t, a, intro) ->
            RankBookEntry(
                id = "curated_${sourceGroup}_${category}_$idx",
                sourceGroup = sourceGroup,
                category = category,
                rank = idx + 1,
                title = t,
                author = a,
                rating = if (sourceGroup == "微信读书") "神作 ${94 - idx}%" else "豆瓣 9.${3 - (idx % 3)}",
                intro = intro,
                coverUrl = "",
                paletteSeed = abs(t.hashCode())
            )
        }
    }

    private fun extractFileName(contentDisposition: String, url: String, suggested: String?): String {
        fun parseDisposition(header: String): String? {
            if (header.isBlank()) return null
            val utf8Match = Regex("""filename\*=(?:UTF-8|utf-8)''([^;\s]+)""", RegexOption.IGNORE_CASE).find(header)
            if (utf8Match != null) {
                val decoded = runCatching { java.net.URLDecoder.decode(utf8Match.groupValues[1], "UTF-8") }
                    .getOrDefault(utf8Match.groupValues[1])
                if (decoded.isNotBlank()) return sanitizeFileName(decoded)
            }
            val plainMatch = Regex("""filename="?([^";]+)"?""", RegexOption.IGNORE_CASE).find(header)
            if (plainMatch != null) {
                val raw = plainMatch.groupValues[1].trim()
                if (raw.isNotBlank()) return sanitizeFileName(raw)
            }
            return null
        }

        // 优先从服务器返回的 Content-Disposition 解析；若 suggested 本身是原样透传的 Content-Disposition 头也自动解析
        parseDisposition(contentDisposition)?.let { return it }
        if (!suggested.isNullOrBlank()) {
            if (suggested.contains("filename", ignoreCase = true) || suggested.contains("attachment", ignoreCase = true)) {
                parseDisposition(suggested)?.let { return it }
            } else if (suggested.contains('.')) {
                return sanitizeFileName(suggested)
            }
        }
        val pathSeg = url.substringBefore('?').substringAfterLast('/').trim()
        if (pathSeg.contains('.')) {
            val decoded = runCatching { java.net.URLDecoder.decode(pathSeg, "UTF-8") }.getOrDefault(pathSeg)
            return sanitizeFileName(decoded)
        }
        return sanitizeFileName(suggested?.takeUnless { it.contains("attachment", ignoreCase = true) } ?: "downloaded_book.epub")
    }

    private fun sanitizeFileName(raw: String): String {
        return raw.replace(Regex("""[\\/:*?"<>|]"""), "_").trim().take(120).ifBlank { "book.epub" }
    }

    private fun sha256Short(s: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }.take(24)
    }
}
