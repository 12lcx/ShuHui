package com.shuhui.reader.ui.discover

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedRectangle
import com.shuhui.reader.core.glass.BiliPaiGlassSprings
import com.shuhui.reader.core.glass.GlassIslandIconButton
import com.shuhui.reader.core.glass.LiquidGlassBottomSheet
import com.shuhui.reader.core.glass.LocalAppTheme
import com.shuhui.reader.core.glass.LocalIsDarkGlass
import com.shuhui.reader.core.haptics.LocalHapticEngine
import com.shuhui.reader.core.model.HapticKind
import com.shuhui.reader.core.model.ToastLevel
import com.shuhui.reader.ui.sheets.AiPillActionButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

// 真我 GT7 Pro + Android 17 (API 37) 现代移动 UA
private const val ATI_MOBILE_UA =
    "Mozilla/5.0 (Linux; Android 16; RMX5010) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/136.0.0.0 Mobile Safari/537.36"

private const val URL_HOT_TV =
    "https://movie.douban.com/j/search_subjects?type=tv&tag=%E7%83%AD%E9%97%A8&page_limit=12&page_start=0"
private const val URL_HOT_MOVIE =
    "https://movie.douban.com/j/search_subjects?type=movie&tag=%E7%83%AD%E9%97%A8&page_limit=12&page_start=0"
private const val URL_HOT_VARIETY =
    "https://movie.douban.com/j/search_subjects?type=tv&tag=%E7%BB%BC%E8%89%BA&page_limit=12&page_start=0"
private const val URL_HOT_OVERSEAS =
    "https://movie.douban.com/j/search_subjects?type=tv&tag=%E7%BE%8E%E5%89%A7&sort=recommend&page_limit=12&page_start=0"

private val atiHttpClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()
}

data class AtiHotItem(
    val title: String,
    val score: String
)

private val ATI_FALLBACK_HOT: Map<String, List<AtiHotItem>> = mapOf(
    "tv" to listOf(
        AtiHotItem("漫长的季节", "9.4"),
        AtiHotItem("繁花", "8.7"),
        AtiHotItem("三体", "8.7"),
        AtiHotItem("狂飙", "8.5"),
        AtiHotItem("山花烂漫时", "9.6"),
        AtiHotItem("我的阿勒泰", "8.9"),
        AtiHotItem("莲花楼", "8.5"),
        AtiHotItem("边水往事", "7.9"),
        AtiHotItem("庆余年 第二季", "7.3"),
        AtiHotItem("唐朝诡事录之西行", "8.6")
    ),
    "movie" to listOf(
        AtiHotItem("沙丘2", "8.2"),
        AtiHotItem("周处除三害", "8.1"),
        AtiHotItem("奥本海默", "8.8"),
        AtiHotItem("长安三万里", "8.3"),
        AtiHotItem("流浪地球2", "8.3"),
        AtiHotItem("好东西", "9.1"),
        AtiHotItem("肖申克的救赎", "9.7"),
        AtiHotItem("星际穿越", "9.4"),
        AtiHotItem("首尔之春", "8.8"),
        AtiHotItem("出走的决心", "8.8")
    ),
    "variety" to listOf(
        AtiHotItem("一年一度喜剧大赛", "8.5"),
        AtiHotItem("喜人奇妙夜", "8.2"),
        AtiHotItem("种地吧", "9.1"),
        AtiHotItem("再见爱人 第四季", "8.4"),
        AtiHotItem("花儿与少年·丝路季", "9.2"),
        AtiHotItem("现在就出发2", "8.1"),
        AtiHotItem("歌手2024", "7.8"),
        AtiHotItem("明侦", "8.6"),
        AtiHotItem("五十公里桃花坞", "7.9"),
        AtiHotItem("乐队的夏天3", "8.3")
    ),
    "overseas" to listOf(
        AtiHotItem("人生切割术", "9.1"),
        AtiHotItem("风骚律师", "9.7"),
        AtiHotItem("请回答1988", "9.7"),
        AtiHotItem("继承之战", "9.3"),
        AtiHotItem("怪奇物语", "9.1"),
        AtiHotItem("最后生还者", "9.0"),
        AtiHotItem("黑暗荣耀", "8.9"),
        AtiHotItem("流人", "8.8"),
        AtiHotItem("熊家餐馆", "8.6"),
        AtiHotItem("幕府将军", "8.6")
    )
)

private suspend fun fetchAtiHotList(category: String): List<AtiHotItem> = withContext(Dispatchers.IO) {
    val url = when (category) {
        "movie" -> URL_HOT_MOVIE
        "variety" -> URL_HOT_VARIETY
        "overseas" -> URL_HOT_OVERSEAS
        else -> URL_HOT_TV
    }
    val parsed = runCatching {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", ATI_MOBILE_UA)
            .header("Referer", "https://movie.douban.com/")
            .build()
        atiHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use emptyList<AtiHotItem>()
            val root = JSONObject(resp.body.string())
            val arr = root.optJSONArray("subjects") ?: return@use emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val title = obj.optString("title").trim()
                    if (title.isEmpty()) continue
                    val rate = obj.optString("rate").trim()
                    add(AtiHotItem(title, rate))
                }
            }
        }
    }.getOrDefault(emptyList())

    parsed.ifEmpty { ATI_FALLBACK_HOT[category].orEmpty() }
}

/**
 * 整合自「阿嚏 (原聚盘搜) v3.0.0」的 28 个实测国内直连网盘聚合源站模型
 */
data class AtiSearchSite(
    val id: String,
    val shortName: String,
    val fullName: String,
    val domain: String,
    val homeUrl: String,
    val searchUrlTemplate: String? = null,
    val quarkSearchUrlTemplate: String? = null,
    val baiduSearchUrlTemplate: String? = null,
    val inputSelector: String = "input[type='search'], input[type='text']",
    val submitSelector: String? = "button[type='submit'], .search-btn"
) {
    val isDirectUrl: Boolean get() = !searchUrlTemplate.isNullOrBlank()

    fun buildSearchUrl(keyword: String, preferDrive: String): String {
        val trimmed = keyword.trim()
        if (trimmed.isEmpty() || !isDirectUrl) return homeUrl
        val encoded = Uri.encode(trimmed)
        val tpl = when {
            preferDrive == "quark" && !quarkSearchUrlTemplate.isNullOrBlank() -> quarkSearchUrlTemplate
            preferDrive == "baidu" && !baiduSearchUrlTemplate.isNullOrBlank() -> baiduSearchUrlTemplate
            else -> searchUrlTemplate.orEmpty()
        }
        return tpl.replace("%s", encoded)
    }
}

private data class AtiSiteScoreResult(
    val site: AtiSearchSite,
    val valid: Boolean,
    val score: Int,          // 0..100（完全对齐阿嚏评分规则）
    val elapsedMs: Long,
    val hasPreferredDrive: Boolean
)

private fun AtiSiteScoreResult.tierRank(): Int {
    if (!valid) return 4
    val highRel = score >= 40
    return when {
        hasPreferredDrive && highRel -> 0
        hasPreferredDrive -> 1
        highRel -> 2
        else -> 3
    }
}

val ATI_SITES: List<AtiSearchSite> = listOf(
    AtiSearchSite("fanpanba", "翻盘吧", "翻盘吧 · 多网盘纯净搜索", "fanpanba.com", "https://fanpanba.com/", "https://fanpanba.com/?q=%s", "https://fanpanba.com/?q=%s&pan=quark", "https://fanpanba.com/?q=%s&pan=baidu", "#panhub-search-input", "#panhub-search-form button[type='submit']"),
    AtiSearchSite("aipanso", "爱盘搜", "爱盘搜 · 夸克/阿里/百度", "aipanso.com", "https://aipanso.com/", "https://aipanso.com/search?k=%s", inputSelector = "input[type='search'], input[type='text']", submitSelector = "button[type='submit']"),
    AtiSearchSite("pansou", "PanSou", "PanSou盘搜 · 夸克资源聚合", "pansou.de", "https://pansou.de/", "https://pansou.de/search?q=%s", inputSelector = "input[type='search']", submitSelector = "form button[type='submit']"),
    AtiSearchSite("soali", "SoAli", "SoAli · 多网盘聚合", "soali.net", "https://soali.net/", "https://soali.net/search?q=%s", inputSelector = "input[type='search'], input[type='text']", submitSelector = "button[type='submit']"),
    AtiSearchSite("tvso", "TV搜", "TV搜 · 夸克云盘搜索", "tvso.uk", "https://tvso.uk/", "https://tvso.uk/search?q=%s", inputSelector = "input[type='search'], input[type='text']", submitSelector = "button[type='submit']"),
    AtiSearchSite("alipansou", "猫狸盘搜", "猫狸盘搜 · 阿里/夸克", "alipansou.com", "https://www.alipansou.com/", "https://www.alipansou.com/search?k=%s", inputSelector = "input[type='search'], input[type='text']", submitSelector = "button[type='submit']"),
    AtiSearchSite("yunso", "小云搜", "小云搜索 · 综合大站", "yunso.net", "https://www.yunso.net/", "https://www.yunso.net/index/user/s?wd=%s", inputSelector = "input[name='wd'], input[type='text']", submitSelector = "button[type='submit']"),
    AtiSearchSite("yiso", "易搜", "易搜 · 阿里/夸克/百度", "yiso.fun", "https://yiso.fun/", "https://yiso.fun/info?searchKey=%s", inputSelector = "input[type='search'], input[type='text']", submitSelector = "button[type='submit']"),
    AtiSearchSite("cuppaso", "咔帕搜", "咔帕搜索 · 综合云盘资源", "cuppaso.com", "https://www.cuppaso.com/", "https://www.cuppaso.com/search?keyword=%s", inputSelector = "input[type='search'], input[type='text']", submitSelector = "button[type='submit']"),
    AtiSearchSite("shuaipan", "帅盘", "帅盘搜索 · 移动端", "shuaipan.ltd", "https://www.shuaipan.ltd/M/?fromPC", "https://www.shuaipan.ltd/M/Search/?keyword=%s", inputSelector = "#keyword", submitSelector = "#searchBtn"),
    AtiSearchSite("panpansou", "盘盘搜", "盘盘搜 · 夸克/百度/迅雷", "panpansou.com", "https://panpansou.com/", "https://panpansou.com/s/%s", inputSelector = "input[type='search'], input[type='text']", submitSelector = "button[type='submit']"),
    AtiSearchSite("lzpanx", "懒盘搜", "懒盘搜索 · 多网盘聚合", "lzpanx.com", "https://www.lzpanx.com/", "https://www.lzpanx.com/search?q=%s", inputSelector = "input[type='search'], input[type='text']", submitSelector = "button[type='submit']"),
    AtiSearchSite("kkso", "KK搜", "KK网盘搜 · 夸克/百度", "kkso.net", "https://kkso.net/", "https://kkso.net/s/%s.html", inputSelector = "input[placeholder*='网盘']", submitSelector = null),
    AtiSearchSite("xmtx", "小明搜", "小明搜索 · 免登录网盘搜", "xmtx.org", "https://www.xmtx.org/pan", inputSelector = ".pan-search-input", submitSelector = ".pan-search-submit"),
    AtiSearchSite("pandashi8", "盘大师", "盘大师 · 聚合网盘搜索", "pandashi8.com", "https://www.pandashi8.com/"),
    AtiSearchSite("funletu", "趣盘搜", "趣盘搜 · 夸克/阿里", "pan.funletu.com", "https://pan.funletu.com/"),
    AtiSearchSite("quanpan", "全盘搜", "全盘搜索 · 全网网盘资源", "quanpan.xyz", "https://quanpan.xyz/", inputSelector = "#searchInput", submitSelector = ".search-btn"),
    AtiSearchSite("panlegepan", "盘了个盘", "盘了个盘 · 聚合网盘搜索", "panlegepan.com", "https://www.panlegepan.com/"),
    AtiSearchSite("kekesoso", "可可搜", "可可搜搜 · 资源搜索", "kekesoso.com", "https://kekesoso.com/"),
    AtiSearchSite("guangsuys", "盘基地", "盘基地 · 光速网盘搜索", "guangsuys.top", "https://guangsuys.top/", inputSelector = "input[type='text']", submitSelector = ".search-btn"),
    AtiSearchSite("kuakuaso", "夸夸搜", "夸夸盘搜 · 多云盘聚合", "kuakuaso.com", "https://www.kuakuaso.com/"),
    AtiSearchSite("codelicence", "云盘4K", "云盘4K · 高清网盘搜索", "codelicence.cn", "https://www.codelicence.cn/"),
    AtiSearchSite("haisou", "海搜", "海搜 · 云盘资源搜索", "haisou.cc", "https://haisou.cc/"),
    AtiSearchSite("kuaisou", "快搜", "快搜 · 多网盘聚合", "kuaisou.cc", "https://kuaisou.cc/"),
    AtiSearchSite("qianfan", "千帆搜", "千帆搜索 · 资源聚合", "pan.qianfan.app", "https://pan.qianfan.app/"),
    AtiSearchSite("miaosou", "秒搜", "秒搜 · 网盘聚合搜索", "miaosou.fun", "https://miaosou.fun/"),
    AtiSearchSite("panyq", "盘友圈", "盘友圈 · 资源分享搜索", "panyq.com", "https://panyq.com/")
)

/**
 * 并发测速评分（严格对齐阿嚏原版规则：精确命中 40 + 关键词覆盖 25 + 网盘链接 20 + 目标网盘加分 15）
 */
private suspend fun probeAndRankDirectSites(
    keyword: String,
    preferDrive: String
): List<AtiSiteScoreResult> = coroutineScope {
    val q = keyword.trim().lowercase()
    val tokens = q.split(Regex("\\s+")).filter { it.isNotBlank() }
    val quarkRegex = Regex("pan\\.quark\\.cn|夸克", RegexOption.IGNORE_CASE)
    val baiduRegex = Regex("pan\\.baidu\\.com|百度网盘|百度云", RegexOption.IGNORE_CASE)
    val anyPanRegex = Regex("pan\\.quark\\.cn|pan\\.baidu\\.com|alipan\\.com|aliyundrive\\.com|pan\\.xunlei\\.com|夸克|百度网盘|阿里云盘|迅雷云盘", RegexOption.IGNORE_CASE)

    ATI_SITES.filter { it.isDirectUrl }.map { site ->
        async(Dispatchers.IO) {
            val t0 = System.currentTimeMillis()
            val targetUrl = site.buildSearchUrl(keyword, preferDrive)
            runCatching {
                val req = Request.Builder()
                    .url(targetUrl)
                    .header("User-Agent", ATI_MOBILE_UA)
                    .header("Referer", site.homeUrl)
                    .build()
                atiHttpClient.newCall(req).execute().use { resp ->
                    val dt = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
                    if (resp.code !in 200..399) {
                        return@use AtiSiteScoreResult(site, false, 0, dt, false)
                    }
                    val html = resp.body.string().take(120_000)
                    val lower = html.lowercase()
                    val exactHits = if (q.isNotEmpty()) lower.split(q).size - 1 else 0
                    val coveredTokens = tokens.count { lower.contains(it) }
                    val covPct = if (tokens.isNotEmpty()) (coveredTokens * 100) / tokens.size else 0
                    val panCount = anyPanRegex.findAll(html).take(20).count()
                    val quarkCount = quarkRegex.findAll(html).take(12).count()
                    val baiduCount = baiduRegex.findAll(html).take(12).count()
                    val prefCnt = if (preferDrive == "baidu") baiduCount else quarkCount

                    val exactPart = minOf(40, exactHits * 8)
                    val covPart = (covPct * 0.25f).toInt()
                    val panPart = minOf(20, panCount * 3)
                    val prefPart = if (prefCnt > 0) minOf(15, 8 + prefCnt) else 0
                    val score = (exactPart + covPart + panPart + prefPart).coerceIn(0, 100)
                    val valid = html.length > 600 && (exactHits > 0 || panCount > 0 || covPct >= 50)
                    AtiSiteScoreResult(site, valid, score, dt, prefCnt > 0)
                }
            }.getOrElse {
                val dt = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
                AtiSiteScoreResult(site, false, 0, dt, false)
            }
        }
    }.awaitAll().sortedWith(
        compareBy<AtiSiteScoreResult> { it.tierRank() }
            .thenByDescending { it.score }
            .thenBy { it.elapsedMs }
    )
}

/**
 * 书荟内置「阿嚏」多源网盘聚合搜书弹层：
 * - 首页内置电视剧 / 电影 / 综艺 / 书籍四大实时豆瓣热榜（离线内置兜底，秒开显示）
 * - 搜索后自动并发按阿嚏原版 0–100% 规则评分排序，自动切至评分最高的可用站点
 * - 深度适配真我 GT7 Pro + Android 17（API 37）移动 WebView 与暗色网页
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun AtiPanSearchSheet(
    visible: Boolean,
    initialQuery: String = "",
    onInterceptDownloadUrl: (url: String, cookie: String?, ua: String?, referer: String?, suggestedName: String?) -> Unit,
    onShowToast: (String, ToastLevel) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val isDark = LocalIsDarkGlass.current
    val appTheme = LocalAppTheme.current
    val haptics = LocalHapticEngine.current
    val scope = rememberCoroutineScope()

    var query by remember(visible, initialQuery) { mutableStateOf(initialQuery) }
    var activeSearchKeyword by remember(visible, initialQuery) { mutableStateOf(initialQuery.trim()) }
    var preferDrive by remember { mutableStateOf("quark") } // "quark" | "baidu"
    var hotCategory by remember { mutableStateOf("tv") }     // "tv" | "movie" | "variety" | "book"
    val hotCache = remember { mutableStateMapOf<String, List<AtiHotItem>>() }
    var isLoadingHot by remember { mutableStateOf(false) }

    var orderedSites by remember { mutableStateOf(ATI_SITES) }
    var siteScoreMap by remember { mutableStateOf<Map<String, AtiSiteScoreResult>>(emptyMap()) }
    var isScoring by remember { mutableStateOf(false) }
    var siteIndex by remember { mutableIntStateOf(0) }
    var showSitePicker by remember { mutableStateOf(false) }
    var showResultsBrowser by remember(visible, initialQuery) { mutableStateOf(initialQuery.isNotBlank()) }

    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var loadProgress by remember(visible) { mutableStateOf(0) }
    var canGoBack by remember(visible) { mutableStateOf(false) }
    var lastInjectedKey by remember(visible) { mutableStateOf("") }

    val activeSite = orderedSites[siteIndex.coerceIn(0, orderedSites.lastIndex)]
    val latestSite by rememberUpdatedState(activeSite)
    val latestQuery by rememberUpdatedState(activeSearchKeyword)

    // 静默拉取当前分类豆瓣热榜（先渲染离线兜底，在线返回后无感替换）
    LaunchedEffect(visible, hotCategory) {
        if (!visible) return@LaunchedEffect
        if (hotCache.containsKey(hotCategory)) return@LaunchedEffect
        hotCache[hotCategory] = ATI_FALLBACK_HOT[hotCategory].orEmpty()
        isLoadingHot = true
        val live = fetchAtiHotList(hotCategory)
        hotCache[hotCategory] = live
        isLoadingHot = false
    }

    fun injectSiteKeyword(view: WebView?, site: AtiSearchSite, rawQ: String) {
        if (view == null || site.isDirectUrl) return
        val q = rawQ.trim()
        if (q.isEmpty()) return
        val key = "${site.id}|$q"
        if (lastInjectedKey == key) return
        lastInjectedKey = key

        val qJson = JSONObject.quote(q)
        val inputSelJson = JSONObject.quote(site.inputSelector)
        val submitSelJson = JSONObject.quote(site.submitSelector ?: "")
        val js = """
            (function() {
              var q = $qJson;
              var inputSel = $inputSelJson;
              var submitSel = $submitSelJson;
              var tries = 0;
              function run() {
                tries++;
                var input = null;
                try { input = document.querySelector(inputSel); } catch (e) {}
                if (!input) {
                  var fallbacks = ['input[type="search"]', 'input[name="q"]', 'input[name="kw"]', 'input[placeholder*="搜"]', 'input[type="text"]'];
                  for (var i = 0; i < fallbacks.length; i++) {
                    var el = document.querySelector(fallbacks[i]);
                    if (el && el.offsetParent !== null && !el.disabled && !el.readOnly) { input = el; break; }
                  }
                }
                if (!input) {
                  if (tries < 14) setTimeout(run, 250);
                  return;
                }
                try {
                  input.focus();
                  var setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;
                  if (setter) setter.call(input, q); else input.value = q;
                  input.dispatchEvent(new Event('input', { bubbles: true }));
                  input.dispatchEvent(new Event('change', { bubbles: true }));
                } catch (e) {
                  input.value = q;
                }
                setTimeout(function() {
                  var btn = null;
                  if (submitSel) { try { btn = document.querySelector(submitSel); } catch (e) {} }
                  var form = input.form || input.closest('form');
                  if (!btn && form) btn = form.querySelector('button[type="submit"], input[type="submit"], button');
                  if (btn) btn.click();
                  else if (form) { if (form.requestSubmit) form.requestSubmit(); else form.submit(); }
                  else input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true }));
                }, 180);
              }
              run();
            })();
        """.trimIndent()
        view.evaluateJavascript(js, null)
    }

    fun executeScoredSearch(rawQ: String) {
        val clean = rawQ.trim()
        if (clean.isEmpty()) {
            showResultsBrowser = false
            return
        }
        query = clean
        activeSearchKeyword = clean
        showResultsBrowser = true
        showSitePicker = false
        lastInjectedKey = ""

        // 先加载当前首站保证零等待，同时后台按阿嚏规则并发评分 14 个直链站，完成后自动切换评分最高站！
        val initialUrl = orderedSites.first().buildSearchUrl(clean, preferDrive)
        webViewRef?.loadUrl(initialUrl)

        scope.launch {
            isScoring = true
            val ranked = probeAndRankDirectSites(clean, preferDrive)
            val scoreMap = ranked.associateBy { it.site.id }
            val rankedIds = ranked.map { it.site.id }.toSet()
            val remainder = ATI_SITES.filterNot { it.id in rankedIds }
            val combined = ranked.map { it.site } + remainder
            siteScoreMap = scoreMap
            orderedSites = combined
            siteIndex = 0
            isScoring = false

            val best = ranked.firstOrNull { it.valid }
            if (best != null) {
                val bestUrl = best.site.buildSearchUrl(clean, preferDrive)
                if (webViewRef?.url.orEmpty().trimEnd('/') != bestUrl.trimEnd('/')) {
                    webViewRef?.loadUrl(bestUrl)
                }
                onShowToast("已切换最高分站点：${best.site.shortName}（${best.score}% · ${best.elapsedMs}ms）", ToastLevel.INFO)
            }
        }
    }

    LaunchedEffect(visible, siteIndex, preferDrive) {
        if (!visible || !showResultsBrowser) return@LaunchedEffect
        lastInjectedKey = ""
        val u = activeSite.buildSearchUrl(activeSearchKeyword, preferDrive)
        val wv = webViewRef ?: return@LaunchedEffect
        if (wv.url.orEmpty().trimEnd('/') != u.trimEnd('/')) {
            wv.loadUrl(u)
        } else if (!activeSite.isDirectUrl && activeSearchKeyword.isNotBlank()) {
            injectSiteKeyword(wv, activeSite, activeSearchKeyword)
        }
    }

    val activeScoreInfo = siteScoreMap[activeSite.id]
    val subtitleText = when {
        !showResultsBrowser -> "实时热榜 · 电视剧 / 电影 / 综艺 / 海外剧"
        isScoring -> "正在并发评分排序，自动切换最高分站点…"
        activeScoreInfo != null && activeScoreInfo.valid ->
            "${activeSite.shortName} · 符合度 ${activeScoreInfo.score}% · ${activeScoreInfo.elapsedMs}ms（${siteIndex + 1}/${orderedSites.size}）"
        else -> "${activeSite.fullName}（${siteIndex + 1}/${orderedSites.size}）"
    }

    LiquidGlassBottomSheet(
        visible = visible,
        title = "阿嚏 · 聚合盘搜",
        subtitle = subtitleText,
        fullHeightFraction = 0.95f,
        scrollableBody = false,
        solidContainerForWebView = true,
        onDismiss = onDismiss,
        headerTrailing = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (showResultsBrowser) {
                    GlassIslandIconButton(
                        icon = Icons.Outlined.Whatshot,
                        contentDescription = "返回热榜首页",
                        onClick = { showResultsBrowser = false }
                    )
                }
                if (showResultsBrowser && canGoBack) {
                    GlassIslandIconButton(
                        icon = Icons.Outlined.ArrowBackIosNew,
                        contentDescription = "网页后退",
                        onClick = { webViewRef?.goBack() }
                    )
                }
                if (showResultsBrowser) {
                    GlassIslandIconButton(
                        icon = Icons.Outlined.Refresh,
                        contentDescription = "刷新网页",
                        onClick = { webViewRef?.reload() }
                    )
                }
                GlassIslandIconButton(
                    icon = Icons.Outlined.OpenInBrowser,
                    contentDescription = "系统浏览器打开",
                    onClick = {
                        val openUrl = webViewRef?.url?.takeIf { it.startsWith("http") } ?: activeSite.homeUrl
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(openUrl)))
                        }.onFailure {
                            onShowToast("无法唤起系统浏览器", ToastLevel.WARN)
                        }
                    }
                )
            }
        }
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // 极简液态玻璃搜索框 + 搜索按钮
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                        .clip(Capsule())
                        .background(if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f))
                        .border(0.75.dp, if (isDark) Color.White.copy(alpha = 0.16f) else Color.Black.copy(alpha = 0.08f), Capsule())
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Search,
                        contentDescription = null,
                        tint = appTheme.accent,
                        modifier = Modifier.size(17.dp)
                    )
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = TextStyle(
                            fontSize = 13.5.sp,
                            color = if (isDark) Color(0xFFF0F4FC) else Color(0xFF1A2232)
                        ),
                        cursorBrush = SolidColor(appTheme.accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { executeScoredSearch(query) }),
                        decorationBox = { inner ->
                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                                if (query.isEmpty()) {
                                    Text(
                                        text = "输入电视剧 / 电影 / 综艺 / 海外剧…",
                                        fontSize = 13.sp,
                                        color = if (isDark) Color(0xFF8C9BB5) else Color(0xFF7B879B),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                inner()
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                    if (query.isNotEmpty()) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "清空",
                            modifier = Modifier
                                .size(16.dp)
                                .clickable {
                                    query = ""
                                    showResultsBrowser = false
                                }
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .height(42.dp)
                        .clip(Capsule())
                        .background(appTheme.accent)
                        .clickable {
                            haptics?.perform(HapticKind.TAP)
                            executeScoredSearch(query)
                        }
                        .padding(horizontal = 18.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "搜索",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        color = Color.White
                    )
                }
            }

            // 优先夸克 / 优先百度 + ‹ 当前站点(评分%) 下个 ›
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf("quark" to "优先夸克", "baidu" to "优先百度").forEach { (key, label) ->
                    AtiGlassMiniPill(
                        label = label,
                        selected = preferDrive == key,
                        isDark = isDark,
                        onClick = {
                            preferDrive = key
                            if (showResultsBrowser && activeSearchKeyword.isNotBlank()) {
                                executeScoredSearch(activeSearchKeyword)
                            }
                        }
                    )
                }
                if (showResultsBrowser) {
                    AtiGlassMiniPill("‹", false, isDark) {
                        siteIndex = if (siteIndex <= 0) orderedSites.lastIndex else siteIndex - 1
                    }
                    val scoreTag = activeScoreInfo?.takeIf { it.valid }?.let { " ${it.score}%" }.orEmpty()
                    AtiGlassMiniPill(
                        label = "${activeSite.shortName}$scoreTag (${siteIndex + 1}/${orderedSites.size}) ▾",
                        selected = showSitePicker,
                        isDark = isDark,
                        onClick = { showSitePicker = !showSitePicker }
                    )
                    AtiGlassMiniPill("下个 ›", false, isDark) {
                        siteIndex = (siteIndex + 1) % orderedSites.size
                    }
                }
            }

            if (!showResultsBrowser) {
                // ==================== 阿嚏首页：电视剧 / 电影 / 综艺 / 书籍实时热榜 ====================
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    listOf(
                        "tv" to "电视剧",
                        "movie" to "电影",
                        "variety" to "综艺",
                        "overseas" to "海外剧"
                    ).forEach { (catKey, catLabel) ->
                        AtiGlassMiniPill(
                            label = catLabel,
                            selected = hotCategory == catKey,
                            isDark = isDark,
                            onClick = { hotCategory = catKey }
                        )
                    }
                    if (isLoadingHot) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = appTheme.accent
                        )
                    }
                }

                val currentHotList = hotCache[hotCategory] ?: ATI_FALLBACK_HOT[hotCategory].orEmpty()
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    itemsIndexed(currentHotList) { idx, item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedRectangle(14.dp))
                                .background(if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.035f))
                                .border(0.75.dp, if (isDark) Color.White.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.07f), RoundedRectangle(14.dp))
                                .clickable {
                                    haptics?.perform(HapticKind.TAP)
                                    executeScoredSearch(item.title)
                                }
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "%02d".format(idx + 1),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (idx < 3) Color(0xFFD97706) else if (isDark) Color(0xFF7D8CA6) else Color(0xFF8A95A8)
                            )
                            Text(
                                text = item.title,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = if (isDark) Color(0xFFF0F4FC) else Color(0xFF1A2232),
                                modifier = Modifier.weight(1f)
                            )
                            if (item.score.isNotBlank()) {
                                Text(
                                    text = item.score,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFFD97706)
                                )
                            }
                        }
                    }
                }
            } else {
                // ==================== 搜索结果：可展开 28 源站网格（带评分%）+ WebView ====================
                AnimatedVisibility(visible = showSitePicker) {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(4),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp)
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        itemsIndexed(orderedSites) { idx, site ->
                            val sel = idx == siteIndex
                            val sc = siteScoreMap[site.id]?.takeIf { it.valid }
                            Column(
                                modifier = Modifier
                                    .clip(RoundedRectangle(12.dp))
                                    .background(
                                        if (sel) appTheme.accent
                                        else (if (isDark) Color.White.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.66f))
                                    )
                                    .border(
                                        0.75.dp,
                                        if (sel) Color.White.copy(alpha = 0.28f)
                                        else (if (isDark) Color.White.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.85f)),
                                        RoundedRectangle(12.dp)
                                    )
                                    .clickable {
                                        haptics?.perform(HapticKind.TICK)
                                        siteIndex = idx
                                        showSitePicker = false
                                    }
                                    .padding(horizontal = 5.dp, vertical = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = site.shortName,
                                    fontSize = 11.sp,
                                    fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = if (sel) Color.White else if (isDark) Color(0xFFDCE5F5) else Color(0xFF232F43)
                                )
                                if (sc != null) {
                                    Text(
                                        text = "${sc.score}%",
                                        fontSize = 9.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (sel) Color.White.copy(alpha = 0.9f) else Color(0xFFD97706)
                                    )
                                }
                            }
                        }
                    }
                }

                if (loadProgress in 1..99 || isScoring) {
                    LinearProgressIndicator(
                        progress = { if (loadProgress in 1..99) loadProgress / 100f else 0.35f },
                        color = appTheme.accent,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp)
                    )
                }

                val startUrl = activeSite.buildSearchUrl(activeSearchKeyword, preferDrive)
                if (LocalInspectionMode.current) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                            .clip(RoundedRectangle(18.dp))
                            .background(if (isDark) Color.White.copy(alpha = 0.06f) else Color.White.copy(alpha = 0.56f))
                            .border(0.75.dp, if (isDark) Color.White.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.85f), RoundedRectangle(18.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(24.dp)
                        ) {
                            Icon(Icons.Outlined.TravelExplore, null, tint = appTheme.accent, modifier = Modifier.size(34.dp))
                            Text(activeSite.fullName, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Text(startUrl, fontSize = 11.5.sp, color = Color.Gray, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text("搜索后自动按阿嚏规则评分排序，优先展示最高分站点", fontSize = 11.sp, color = appTheme.accent)
                        }
                    }
                } else Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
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
                            settings.userAgentString = ATI_MOBILE_UA
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                settings.isAlgorithmicDarkeningAllowed = isDark
                            }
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
                                    canGoBack = view?.canGoBack() == true
                                    injectWebViewCompatCss(view)
                                    injectSiteKeyword(view, latestSite, latestQuery)
                                }

                                override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                                    super.doUpdateVisitedHistory(view, url, isReload)
                                    canGoBack = view?.canGoBack() == true
                                    injectWebViewCompatCss(view)
                                }
                            }

                            loadUrl(startUrl)
                        }
                    },
                    update = { wv ->
                        webViewRef = wv
                        wv.setBackgroundColor(if (isDark) 0xFF12161E.toInt() else android.graphics.Color.WHITE)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            wv.settings.isAlgorithmicDarkeningAllowed = isDark
                        }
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
                            statusText = "小荟正在聚合搜盘，请耐心等待",
                            pose = ShuhuiMascotPose.SEARCH
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AtiGlassMiniPill(
    label: String,
    selected: Boolean,
    isDark: Boolean,
    onClick: () -> Unit
) {
    val appTheme = LocalAppTheme.current
    val haptics = LocalHapticEngine.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 1.07f else 1f,
        animationSpec = BiliPaiGlassSprings.crisp(),
        label = "atiPillBloom"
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
                else (if (isDark) Color.White.copy(alpha = 0.16f) else Color.Black.copy(alpha = 0.08f)),
                Capsule()
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null
            ) {
                haptics?.perform(HapticKind.TICK)
                onClick()
            }
            .padding(horizontal = 11.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) Color.White else if (isDark) Color(0xFFD6E0F2) else Color(0xFF283448)
        )
    }
}
