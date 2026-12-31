package com.shuhui.reader.core.webnovel

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.WebSettings
import android.webkit.WebView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.URLEncoder
import java.security.MessageDigest
import kotlin.coroutines.resume

/**
 * 零额外第三方依赖的轻量 Legado JS 规则沙箱：
 * - 第一层（微秒级纯 Kotlin 快速求值）：处理最高频的字符串拼接、replace、编码、base64 等简单表达式，无需唤醒 WebView
 * - 第二层（Android 系统内置 V8 WebView 离屏沙箱）：按需懒初始化、断网/无外链、4s 超时与互斥锁保护
 * - 注入 Legado 常用变量与桥接函数：result / baseUrl / key / page / src / source / java.{base64Encode,base64Decode,md5Encode,md5Encode16,encodeURI,hexDecodeToString,get,put}
 */
object WebNovelJsSandbox {

    @Volatile
    private var appContext: Context? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private val evalMutex = Mutex()
    private val varStore = java.util.concurrent.ConcurrentHashMap<String, String>()

    @Volatile
    private var webView: WebView? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    /**
     * 拆分 Legado 规则中的前置规则段与 JS 段（支持 `<js>...</js>` 及 `@js:...` 两种语法）
     * 返回 Pair(preRule, jsCode?)
     */
    fun splitRuleAndJs(rawRule: String): Pair<String, String?> {
        val trimmed = rawRule.trim()
        if (trimmed.isEmpty()) return "" to null

        val jsTagStart = trimmed.indexOf("<js>", ignoreCase = true)
        val jsTagEnd = trimmed.indexOf("</js>", ignoreCase = true)
        if (jsTagStart >= 0 && jsTagEnd > jsTagStart) {
            val pre = trimmed.substring(0, jsTagStart).trim()
            val code = trimmed.substring(jsTagStart + 4, jsTagEnd).trim()
            return pre to code
        }

        val atJsIdx = trimmed.indexOf("@js:", ignoreCase = true)
        if (atJsIdx >= 0) {
            val pre = trimmed.substring(0, atJsIdx).trim()
            val code = trimmed.substring(atJsIdx + 4).trim()
            return pre to code
        }

        return trimmed to null
    }

    /**
     * 执行一段 Legado JS 规则，返回字符串结果（超时或异常时优雅回退为原 input）
     */
    suspend fun evalJs(
        jsCode: String,
        resultInput: String = "",
        baseUrl: String = "",
        key: String = "",
        page: Int = 1,
        extraVars: Map<String, String> = emptyMap()
    ): String {
        val code = jsCode.trim()
        if (code.isEmpty()) return resultInput

        // 快速路径：纯 Kotlin 解析常见简单单行表达式，避免频繁切主线程
        tryFastKotlinEval(code, resultInput, baseUrl, key, page)?.let { return it }

        val ctx = appContext ?: return resultInput

        return evalMutex.withLock {
            withTimeoutOrNull(4_000L) {
                evaluateInOffscreenWebView(ctx, code, resultInput, baseUrl, key, page, extraVars)
            } ?: resultInput
        }
    }

    private fun tryFastKotlinEval(
        code: String,
        resultInput: String,
        baseUrl: String,
        key: String,
        page: Int
    ): String? {
        // 1. 直接返回变量
        when (code) {
            "result" -> return resultInput
            "baseUrl" -> return baseUrl
            "key" -> return key
            "page" -> return page.toString()
        }
        // 2. 纯字符串拼接：`baseUrl + "/search?q=" + key`
        val simpleConcat = Regex("""^baseUrl\s*\+\s*['"]([^'"]+)['"]\s*\+\s*key$""").matchEntire(code)
        if (simpleConcat != null) {
            return baseUrl.trimEnd('/') + simpleConcat.groupValues[1] + URLEncoder.encode(key, "UTF-8")
        }
        // 3. `java.base64Decode(result)` / `java.base64Encode(result)` / `java.md5Encode(result)`
        when (code) {
            "java.base64Decode(result)" -> return runCatching {
                String(Base64.decode(resultInput.trim(), Base64.DEFAULT), Charsets.UTF_8)
            }.getOrDefault(resultInput)
            "java.base64Encode(result)" -> return Base64.encodeToString(
                resultInput.toByteArray(Charsets.UTF_8),
                Base64.NO_WRAP
            )
            "java.md5Encode(result)" -> return md5Hex(resultInput)
            "java.md5Encode16(result)" -> return md5Hex(resultInput).substring(8, 24)
        }
        return null
    }

    private fun md5Hex(s: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(s.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun ensureWebView(context: Context): WebView? = withContext(Dispatchers.Main) {
        webView?.let { return@withContext it }
        runCatching {
            WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.blockNetworkLoads = true
                settings.loadsImagesAutomatically = false
                settings.cacheMode = WebSettings.LOAD_NO_CACHE
                loadDataWithBaseURL("https://shuhui.local/", "<html><body></body></html>", "text/html", "UTF-8", null)
                webView = this
            }
        }.getOrNull()
    }

    private suspend fun evaluateInOffscreenWebView(
        context: Context,
        code: String,
        resultInput: String,
        baseUrl: String,
        key: String,
        page: Int,
        extraVars: Map<String, String>
    ): String {
        val wv = ensureWebView(context) ?: return resultInput

        val envJson = JSONObject().apply {
            put("result", resultInput)
            put("src", resultInput)
            put("baseUrl", baseUrl)
            put("key", key)
            put("page", page)
            extraVars.forEach { (k, v) -> put(k, v) }
        }
        val storeJson = JSONObject(varStore as Map<*, *>)

        // 在闭包内注入 Legado 常用运行时变量与纯 JS 实现的 java 工具集，隔离全局污染
        val wrappedScript = """
            (function() {
              try {
                var __env = ${envJson};
                var __store = ${storeJson};
                var result = __env.result;
                var src = __env.src;
                var baseUrl = __env.baseUrl;
                var key = __env.key;
                var page = __env.page;
                var source = {
                  getKey: function() { return baseUrl; },
                  getVariable: function() { return __store["__source_var__"] || ""; },
                  setVariable: function(v) { __store["__source_var__"] = String(v == null ? "" : v); }
                };
                var book = { name: __env.bookName || "", author: __env.author || "", bookUrl: __env.bookUrl || baseUrl };
                var chapter = { title: __env.chapterTitle || "", url: __env.chapterUrl || baseUrl };
                var java = {
                  put: function(k, v) { __store[String(k)] = String(v == null ? "" : v); return v; },
                  get: function(k) { return __store[String(k)] || ""; },
                  encodeURI: function(s) { return encodeURIComponent(String(s == null ? "" : s)); },
                  base64Encode: function(s) {
                    try { return btoa(unescape(encodeURIComponent(String(s == null ? "" : s)))); } catch(e) { return ""; }
                  },
                  base64Decode: function(s) {
                    try { return decodeURIComponent(escape(atob(String(s == null ? "" : s).trim()))); } catch(e) { return String(s || ""); }
                  },
                  hexDecodeToString: function(hex) {
                    var h = String(hex || "").replace(/[^0-9a-fA-F]/g, "");
                    var out = "";
                    for (var i = 0; i < h.length; i += 2) out += "%" + h.substr(i, 2);
                    try { return decodeURIComponent(out); } catch(e) { return ""; }
                  },
                  timeFormat: function(ts) {
                    var d = new Date(Number(ts) || Date.now());
                    return d.toISOString().replace("T", " ").substring(0, 19);
                  },
                  log: function() {},
                  toast: function() {},
                  getString: function() { return ""; }
                };
                var __evalFn = function() {
                  $code
                };
                var __ret = __evalFn();
                if (__ret === undefined || __ret === null) {
                  __ret = (typeof result === "string" ? result : (result == null ? "" : JSON.stringify(result)));
                } else if (typeof __ret !== "string") {
                  __ret = JSON.stringify(__ret);
                }
                return JSON.stringify({ ok: true, value: String(__ret), store: __store });
              } catch (e) {
                return JSON.stringify({ ok: false, error: String(e && e.message ? e.message : e) });
              }
            })();
        """.trimIndent()

        // 注：支持无显式 return 的最后一行表达式（Legado 常见写法），若第一遍运行无返回值或报错则自动补 return 重试
        val rawOutput = evalJsRawOnMain(wv, wrappedScript)
        val parsed = decodeWebViewEvalString(rawOutput)
        val parsedObj = runCatching { JSONObject(parsed) }.getOrNull()
        if (parsedObj != null && parsedObj.optBoolean("ok", false)) {
            parsedObj.optJSONObject("store")?.let { st ->
                st.keys().forEach { k -> varStore[k] = st.optString(k) }
            }
            val valStr = parsedObj.optString("value")
            if (valStr.isNotEmpty() || !looksLikeExpressionWithoutReturn(code)) {
                return valStr
            }
        }

        // 若规则是单行表达式（例如 `baseUrl + '/s?k=' + encodeURIComponent(key)`）缺少 return，补 `return (...)` 再跑一次
        if (looksLikeExpressionWithoutReturn(code)) {
            val exprWrapped = wrappedScript.replace(
                "var __evalFn = function() {\n                  $code\n                };",
                "var __evalFn = function() {\n                  return ($code);\n                };"
            )
            val retryRaw = evalJsRawOnMain(wv, exprWrapped)
            val retryObj = runCatching { JSONObject(decodeWebViewEvalString(retryRaw)) }.getOrNull()
            if (retryObj != null && retryObj.optBoolean("ok", false)) {
                retryObj.optJSONObject("store")?.let { st ->
                    st.keys().forEach { k -> varStore[k] = st.optString(k) }
                }
                return retryObj.optString("value")
            }
        }

        return resultInput
    }

    private fun looksLikeExpressionWithoutReturn(code: String): Boolean {
        val trimmed = code.trim()
        if (trimmed.contains("return ")) return false
        if (trimmed.contains("\n") && trimmed.lines().count { it.isNotBlank() } > 2) return false
        return !trimmed.startsWith("var ") && !trimmed.startsWith("let ") && !trimmed.startsWith("const ") && !trimmed.startsWith("if")
    }

    private suspend fun evalJsRawOnMain(wv: WebView, script: String): String =
        suspendCancellableCoroutine { cont ->
            mainHandler.post {
                if (!cont.isActive) return@post
                runCatching {
                    wv.evaluateJavascript(script) { value ->
                        if (cont.isActive) cont.resume(value ?: "null")
                    }
                }.onFailure {
                    if (cont.isActive) cont.resume("null")
                }
            }
        }

    /** WebView.evaluateJavascript 返回的是 JSON 编码后的字符串，需做一次反引号反转义 */
    private fun decodeWebViewEvalString(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed == "null" || trimmed.isEmpty()) return ""
        return runCatching {
            JSONObject("""{"v":$trimmed}""").optString("v", "")
        }.getOrDefault(trimmed.removeSurrounding("\""))
    }
}
