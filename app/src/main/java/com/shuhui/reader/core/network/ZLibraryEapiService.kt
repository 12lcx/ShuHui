package com.shuhui.reader.core.network

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

@Immutable
data class ZLibSession(
    val domain: String = DiscoverAndQuarkService.ZLIBRARY_URL.trimEnd('/'),
    val userId: String = "",
    val userKey: String = "",
    val email: String = "",
    val name: String = "",
    val dailyAllowed: Int = -1,
    val dailyRemaining: Int = -1
) {
    val isLoggedIn: Boolean get() = userId.isNotBlank() && userKey.isNotBlank()
    val hostLabel: String get() = domain.removePrefix("https://").removePrefix("http://").trimEnd('/')
}

@Immutable
data class ZLibDomainCheck(
    val domain: String,
    val latencyMs: Long,
    val reachable: Boolean
) {
    val hostLabel: String get() = domain.removePrefix("https://").removePrefix("http://").trimEnd('/')
}

@Immutable
data class ZLibBookEntry(
    val id: String,
    val hash: String,
    val title: String,
    val author: String,
    val year: String = "",
    val extension: String = "",
    val filesizeString: String = "",
    val language: String = "",
    val coverUrl: String = "",
    val rating: String = ""
) {
    val fullId: String get() = if (hash.isNotBlank()) "$id:$hash" else id
    val suggestedFileName: String
        get() {
            val safeTitle = title.replace(Regex("""[\\/:*?"<>|]"""), "_").trim().ifBlank { "zlib_$id" }
            val ext = extension.lowercase().ifBlank { "epub" }
            return "$safeTitle.$ext"
        }
}

/**
 * 纯 Kotlin 原生 Z-Library EAPI 客户端（灵感来自 github.com/heartleo/zlib）：
 * - 复用现有 OkHttp，零 Go 二进制体积开销
 * - 支持镜像自动探活、账号登录、额度查询、搜书/筛选、热门/推荐/收藏/历史、一键下载入库
 */
class ZLibraryEapiService {

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private fun parseJsonOrFriendlyError(raw: String, httpCode: Int): JSONObject {
        val trimmed = raw.trimStart()
        if (!trimmed.startsWith("{")) {
            val hint = when {
                httpCode == 403 || httpCode == 503 || trimmed.contains("cloudflare", true) || trimmed.contains("<html", true) ->
                    "当前镜像返回了拦截页或限流（HTTP $httpCode），请切换镜像或检查代理"
                else -> "接口返回异常内容（HTTP $httpCode），请切换镜像重试"
            }
            throw IllegalStateException(hint)
        }
        return JSONObject(trimmed)
    }

    private fun buildCookieHeader(session: ZLibSession): String {
        if (!session.isLoggedIn) return ""
        return "remix_userid=${session.userId}; remix_userkey=${session.userKey}"
    }

    private fun normalizeDomain(raw: String): String {
        val t = raw.trim().trimEnd('/')
        if (t.isEmpty()) return DiscoverAndQuarkService.ZLIBRARY_URL.trimEnd('/')
        return if (t.startsWith("http://") || t.startsWith("https://")) t else "https://$t"
    }

    suspend fun probeAllDomains(): List<ZLibDomainCheck> = withContext(Dispatchers.IO) {
        coroutineScope {
            DiscoverAndQuarkService.ZLIBRARY_MIRRORS.map { raw ->
                val domain = normalizeDomain(raw)
                async {
                    val start = System.currentTimeMillis()
                    val ok = runCatching {
                        val req = Request.Builder()
                            .url("$domain/eapi/info/domains")
                            .get()
                            .header("User-Agent", DiscoverAndQuarkService.DESKTOP_UA)
                            .build()
                        client.newCall(req).execute().use { resp ->
                            resp.code in 200..499
                        }
                    }.getOrDefault(false)
                    ZLibDomainCheck(
                        domain = domain,
                        latencyMs = System.currentTimeMillis() - start,
                        reachable = ok
                    )
                }
            }.awaitAll().sortedWith(compareByDescending<ZLibDomainCheck> { it.reachable }.thenBy { it.latencyMs })
        }
    }

    suspend fun login(domain: String, email: String, password: String): Result<ZLibSession> =
        withContext(Dispatchers.IO) {
            runCatching {
                val base = normalizeDomain(domain)
                val body = FormBody.Builder()
                    .add("email", email.trim())
                    .add("password", password)
                    .build()
                val req = Request.Builder()
                    .url("$base/eapi/user/login")
                    .post(body)
                    .header("User-Agent", DiscoverAndQuarkService.DESKTOP_UA)
                    .build()
                client.newCall(req).execute().use { resp ->
                    val raw = resp.body.string()
                    val json = parseJsonOrFriendlyError(raw, resp.code)
                    if (json.optInt("success", 0) != 1) {
                        val msg = json.optString("error").ifBlank { "登录失败（HTTP ${resp.code}）" }
                        throw IllegalStateException(msg)
                    }
                    val user = json.optJSONObject("user") ?: throw IllegalStateException("未返回用户信息")
                    val uid = user.optString("id")
                    val ukey = user.optString("remix_userkey")
                    if (uid.isBlank() || ukey.isBlank()) {
                        throw IllegalStateException("未获取到有效登录凭证")
                    }
                    ZLibSession(
                        domain = base,
                        userId = uid,
                        userKey = ukey,
                        email = user.optString("email", email.trim()),
                        name = user.optString("name", ""),
                        dailyAllowed = user.optInt("downloads_limit", -1),
                        dailyRemaining = user.optInt("downloads_today", -1).let { used ->
                            val limit = user.optInt("downloads_limit", -1)
                            if (limit >= 0 && used >= 0) (limit - used).coerceAtLeast(0) else -1
                        }
                    )
                }
            }
        }

    suspend fun fetchProfile(session: ZLibSession): Result<ZLibSession> = withContext(Dispatchers.IO) {
        runCatching {
            if (!session.isLoggedIn) throw IllegalStateException("请先登录 Z-Library 账号")
            val req = Request.Builder()
                .url("${normalizeDomain(session.domain)}/eapi/user/profile")
                .get()
                .header("User-Agent", DiscoverAndQuarkService.DESKTOP_UA)
                .header("Cookie", buildCookieHeader(session))
                .build()
            client.newCall(req).execute().use { resp ->
                val json = parseJsonOrFriendlyError(resp.body.string(), resp.code)
                if (json.optInt("success", 0) != 1) {
                    throw IllegalStateException(json.optString("error").ifBlank { "读取账号信息失败" })
                }
                val u = json.optJSONObject("user") ?: return@use session
                val limit = u.optInt("downloads_limit", session.dailyAllowed)
                val used = u.optInt("downloads_today", -1)
                val rem = if (limit >= 0 && used >= 0) (limit - used).coerceAtLeast(0) else session.dailyRemaining
                session.copy(
                    email = u.optString("email", session.email),
                    name = u.optString("name", session.name),
                    dailyAllowed = limit,
                    dailyRemaining = rem
                )
            }
        }
    }

    suspend fun searchBooks(
        session: ZLibSession,
        query: String,
        extensions: List<String> = emptyList(),
        language: String = "",
        page: Int = 1,
        limit: Int = 20
    ): Result<List<ZLibBookEntry>> = withContext(Dispatchers.IO) {
        runCatching {
            val formBuilder = FormBody.Builder()
                .add("message", query.trim())
                .add("page", page.coerceAtLeast(1).toString())
                .add("limit", limit.toString())
            extensions.forEach { ext ->
                if (ext.isNotBlank()) formBuilder.add("extensions[]", ext.lowercase())
            }
            if (language.isNotBlank()) {
                formBuilder.add("languages[]", language)
            }
            val reqBuilder = Request.Builder()
                .url("${normalizeDomain(session.domain)}/eapi/book/search")
                .post(formBuilder.build())
                .header("User-Agent", DiscoverAndQuarkService.DESKTOP_UA)
            if (session.isLoggedIn) {
                reqBuilder.header("Cookie", buildCookieHeader(session))
            }
            client.newCall(reqBuilder.build()).execute().use { resp ->
                val json = parseJsonOrFriendlyError(resp.body.string(), resp.code)
                if (json.optInt("success", 0) != 1) {
                    throw IllegalStateException(json.optString("error").ifBlank { "搜索失败（HTTP ${resp.code}）" })
                }
                parseBookArray(json.optJSONArray("books"))
            }
        }
    }

    suspend fun fetchList(
        session: ZLibSession,
        tab: String, // "popular" | "recommended" | "favorites" | "history"
        page: Int = 1
    ): Result<List<ZLibBookEntry>> = withContext(Dispatchers.IO) {
        runCatching {
            val base = normalizeDomain(session.domain)
            val endpoint = when (tab) {
                "popular" -> "$base/eapi/book/most-popular"
                "recommended" -> "$base/eapi/book/recommended"
                "favorites" -> "$base/eapi/user/book/saved?page=${page.coerceAtLeast(1)}"
                "history" -> "$base/eapi/user/book/downloaded?page=${page.coerceAtLeast(1)}"
                else -> "$base/eapi/book/most-popular"
            }
            val reqBuilder = Request.Builder()
                .url(endpoint)
                .get()
                .header("User-Agent", DiscoverAndQuarkService.DESKTOP_UA)
            if (session.isLoggedIn) {
                reqBuilder.header("Cookie", buildCookieHeader(session))
            }
            client.newCall(reqBuilder.build()).execute().use { resp ->
                val json = parseJsonOrFriendlyError(resp.body.string(), resp.code)
                if (json.optInt("success", 0) != 1) {
                    throw IllegalStateException(json.optString("error").ifBlank { "获取列表失败（HTTP ${resp.code}）" })
                }
                val arr = json.optJSONArray("books") ?: json.optJSONArray("history")
                parseBookArray(arr)
            }
        }
    }

    suspend fun downloadBookToFile(
        session: ZLibSession,
        entry: ZLibBookEntry,
        destFile: File
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            if (!session.isLoggedIn) throw IllegalStateException("请先登录 Z-Library 账号后再下载")
            if (entry.id.isBlank() || entry.hash.isBlank()) throw IllegalStateException("缺少书籍标识，请重新搜索")
            val metaReq = Request.Builder()
                .url("${normalizeDomain(session.domain)}/eapi/book/${entry.id}/${entry.hash}/file")
                .get()
                .header("User-Agent", DiscoverAndQuarkService.DESKTOP_UA)
                .header("Cookie", buildCookieHeader(session))
                .build()
            val downloadUrl = client.newCall(metaReq).execute().use { resp ->
                val json = parseJsonOrFriendlyError(resp.body.string(), resp.code)
                if (json.optInt("success", 0) != 1) {
                    throw IllegalStateException(json.optString("error").ifBlank { "获取下载链接失败（可能额度已用完）" })
                }
                json.optJSONObject("file")?.optString("downloadLink").orEmpty()
                    .ifBlank { throw IllegalStateException("未返回下载链接") }
            }

            val dlReq = Request.Builder()
                .url(downloadUrl)
                .get()
                .header("User-Agent", DiscoverAndQuarkService.DESKTOP_UA)
                .header("Cookie", buildCookieHeader(session))
                .build()
            val maxBytes = 150L * 1024L * 1024L
            client.newCall(dlReq).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("下载失败（HTTP ${resp.code}）")
                destFile.parentFile?.mkdirs()
                var total = 0L
                try {
                    resp.body.byteStream().use { input ->
                        FileOutputStream(destFile).use { output ->
                            val buf = ByteArray(16384)
                            while (true) {
                                val r = input.read(buf)
                                if (r <= 0) break
                                total += r
                                if (total > maxBytes) {
                                    throw IllegalArgumentException("下载文件超过 150MB 上限")
                                }
                                output.write(buf, 0, r)
                            }
                        }
                    }
                } catch (e: Throwable) {
                    runCatching { destFile.delete() }
                    throw e
                }
            }
            if (!destFile.exists() || destFile.length() <= 100L) {
                runCatching { destFile.delete() }
                throw IllegalStateException("下载文件为空或损坏")
            }
            destFile
        }
    }

    private fun parseBookArray(arr: JSONArray?): List<ZLibBookEntry> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id").ifBlank { continue }
                val title = obj.optString("title").trim().ifBlank { "未命名书籍" }
                add(
                    ZLibBookEntry(
                        id = id,
                        hash = obj.optString("hash"),
                        title = title,
                        author = obj.optString("author").trim().ifBlank { "未知作者" },
                        year = obj.optString("year").takeIf { it != "0" }.orEmpty(),
                        extension = obj.optString("extension").uppercase(),
                        filesizeString = obj.optString("filesizeString"),
                        language = obj.optString("language"),
                        coverUrl = obj.optString("cover"),
                        rating = obj.optString("interestScore").takeIf { it.isNotBlank() && it != "0" }.orEmpty()
                    )
                )
            }
        }
    }
}
