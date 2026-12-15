package com.redmod.loader.core

import android.annotation.SuppressLint
import android.content.Context
import android.util.Base64
import android.util.Log
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewClientCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Компилятор "на телефоне": внутри приложения живёт WebView со страницей
 * assets/compiler/index.html. Страница содержит .NET WASM сборку Roslyn
 * (Blazor), которая реально компилирует C# в DLL прямо на устройстве.
 *
 * Если WASM-сборка не положена в assets/compiler, страница вернёт ok=false,
 * и приложение сможет переключиться на ПК-компилятор (режим AUTO).
 */
@SuppressLint("SetJavaScriptEnabled")
class RoslynDeviceCompiler(private val context: Context) : Compiler {

    override val name: String = "Device"

    private val pending = ConcurrentHashMap<Int, CompletableDeferred<JSONObject>>()
    private val pendingRefs = ConcurrentHashMap<Int, CompletableDeferred<JSONObject>>()
    private val counter = AtomicInteger(0)

    /** Подпись уже зарегистрированных в WASM ссылок; сбрасывается при перезагрузке страницы. */
    @Volatile
    private var refsSignature: String? = null

    @Volatile
    private var ready = false

    private var webView: WebView? = null

    private fun ensureWebView() {
        if (webView != null) return
        val wv = WebView(context)
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = true
            allowFileAccessFromFileURLs = true
            allowUniversalAccessFromFileURLs = true
        }
        val assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", MimePathHandler(context))
            .build()

        wv.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(msg: ConsoleMessage): Boolean {
                Log.d("redMOD/roslyn", "${msg.messageLevel()} ${msg.message()} @${msg.lineNumber()}")
                return true
            }
        }

        wv.addJavascriptInterface(Bridge(), "AndroidBridge")
        wv.webViewClient = object : WebViewClientCompat() {
            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest
            ): WebResourceResponse? = assetLoader.shouldInterceptRequest(request.url)

            override fun onPageFinished(view: WebView, url: String?) {
                // Новая страница = новый WASM-процесс: кэш ссылок нужно передать заново.
                refsSignature = null
                view.evaluateJavascript(
                    "(function(){try{return window.__redmodReady===true}catch(e){return false}})()"
                ) { value -> ready = value == "true" }
            }
        }
        wv.loadUrl("https://appassets.androidplatform.net/assets/compiler/index.html")
        webView = wv
    }

    inner class Bridge {
        @JavascriptInterface
        fun onResult(id: Int, json: String) {
            val deferred = pending.remove(id) ?: return
            try {
                deferred.complete(JSONObject(json))
            } catch (e: Exception) {
                val fallback = JSONObject()
                fallback.put("ok", false)
                fallback.put("messages", JSONArray().put("Некорректный ответ компилятора: ${e.message}"))
                deferred.complete(fallback)
            }
        }

        @JavascriptInterface
        fun onRefsResult(id: Int, json: String) {
            val deferred = pendingRefs.remove(id) ?: return
            try {
                deferred.complete(JSONObject(json))
            } catch (e: Exception) {
                val fallback = JSONObject()
                fallback.put("ok", false)
                fallback.put("message", "Некорректный ответ регистрации ссылок: ${e.message}")
                deferred.complete(fallback)
            }
        }

        @JavascriptInterface
        fun log(message: String) {
            Log.d("redMOD/roslyn", message)
        }
    }

    /** DLL, упакованные в APK: страница заберёт их сама через /assets/refs/. */
    private val assetRefNames: Set<String> by lazy {
        runCatching { context.assets.list("refs")?.toSet() ?: emptySet() }
            .getOrDefault(emptySet())
    }

    /**
     * Возвращает (имена встроенных DLL, пользовательские DLL в base64).
     * Встроенные не гоняем через evaluateJavascript: 20 МБ строкой — это лишняя
     * нагрузка на WebView. Пользовательские (добавленные вручную) передаём как есть.
     */
    private suspend fun buildRefsPayload(refs: List<File>): Pair<JSONArray, JSONArray> =
        withContext(Dispatchers.IO) {
            val assets = JSONArray()
            val inline = JSONArray()
            for (file in refs) {
                if (file.name in assetRefNames) {
                    assets.put(file.name)
                } else {
                    val obj = JSONObject()
                    obj.put("name", file.name)
                    obj.put("base64", Base64.encodeToString(file.readBytes(), Base64.NO_WRAP))
                    inline.put(obj)
                }
            }
            assets to inline
        }

    override suspend fun compile(
        assemblyName: String,
        source: String,
        refs: List<File>
    ): CompileOutcome {
        val signature = refs.joinToString("|") {
            "${it.name}:${it.length()}:${it.lastModified()}"
        }

        return withContext(Dispatchers.Main) {
            ensureWebView()
            val wv = webView ?: return@withContext CompileOutcome(
                false, null, listOf("Не удалось создать WebView"), name
            )

            var waited = 0
            while (!ready && waited < 120_000) {
                val probe = CompletableDeferred<Boolean>()
                wv.evaluateJavascript(
                    "(function(){try{return window.__redmodReady===true}catch(e){return false}})()"
                ) { value -> probe.complete(value == "true") }
                val isReady = kotlinx.coroutines.withTimeoutOrNull(2_000) { probe.await() } ?: false
                if (isReady) {
                    ready = true
                    break
                }
                delay(300)
                waited += 300
            }
            if (!ready) {
                return@withContext CompileOutcome(
                    false,
                    null,
                    listOf("Встроенный компилятор не загрузился (assets/compiler). Соберите compiler-wasm."),
                    name
                )
            }

            // Reference DLL передаём в WASM один раз; дальше Roslyn берёт их из кэша.
            if (refsSignature != signature) {
                val (assetRefs, inlineRefs) = buildRefsPayload(refs)
                val refsId = counter.incrementAndGet()
                val refsDeferred = CompletableDeferred<JSONObject>()
                pendingRefs[refsId] = refsDeferred
                val refsPayload = JSONObject().apply {
                    put("id", refsId)
                    put("signature", signature)
                    // index.html находится в /assets/compiler/, поэтому ../refs/.
                    put("refsBase", "../refs/")
                    put("assets", assetRefs)
                    put("refs", inlineRefs)
                }
                wv.evaluateJavascript(
                    "window.redmodSetRefs(${JSONObject.quote(refsPayload.toString())});", null
                )
                val registered = kotlinx.coroutines.withTimeoutOrNull(180_000) { refsDeferred.await() }
                if (registered == null) {
                    pendingRefs.remove(refsId)
                    return@withContext CompileOutcome(
                        false, null, listOf("Таймаут регистрации reference DLL в WASM (${refs.size} файлов)"), name
                    )
                }
                if (!registered.optBoolean("ok", false)) {
                    return@withContext CompileOutcome(
                        false, null,
                        listOf("Не удалось зарегистрировать reference DLL: ${registered.optString("message")}"),
                        name
                    )
                }
                refsSignature = signature
            }

            val id = counter.incrementAndGet()
            val deferred = CompletableDeferred<JSONObject>()
            pending[id] = deferred

            val payload = JSONObject().apply {
                put("id", id)
                put("assemblyName", assemblyName)
                put("source", source)
            }
            wv.evaluateJavascript("window.redmodCompile(${JSONObject.quote(payload.toString())});", null)

            val result = kotlinx.coroutines.withTimeoutOrNull(300_000) { deferred.await() }
            if (result == null) {
                pending.remove(id)
                return@withContext CompileOutcome(
                    false, null, listOf("Таймаут компиляции на устройстве"), name
                )
            }
            val ok = result.optBoolean("ok", false)
            val messages = result.optJSONArray("messages")?.let { arr ->
                (0 until arr.length()).map { arr.optString(it) }
            } ?: emptyList()
            val dll = if (ok) {
                result.optString("dllBase64").takeIf { it.isNotEmpty() }
                    ?.let { Base64.decode(it, Base64.DEFAULT) }
            } else null

            CompileOutcome(ok, dll, messages, name)
        }
    }

    fun dispose() {
        webView?.destroy()
        webView = null
    }
}

/**
 * WebViewAssetLoader по умолчанию угадывает MIME через MimeTypeMap, который
 * на Android не знает .wasm. Blazor проверяет Content-Type у модулей, поэтому
 * отдаём типы явно.
 */
private class MimePathHandler(private val context: Context) : WebViewAssetLoader.PathHandler {
    override fun handle(path: String): WebResourceResponse? {
        val assetPath = path.removePrefix("/")
        if (assetPath.isEmpty()) return null
        return try {
            val stream = context.assets.open(assetPath)
            val mime = when (assetPath.substringAfterLast('.', "").lowercase()) {
                "html", "htm" -> "text/html"
                "js", "mjs" -> "application/javascript"
                "json" -> "application/json"
                "css" -> "text/css"
                "wasm" -> "application/wasm"
                "dat", "dll", "pdb", "blat" -> "application/octet-stream"
                else -> "application/octet-stream"
            }
            val encoding = when {
                mime.startsWith("text/") || mime.contains("javascript") || mime.contains("json") -> "utf-8"
                else -> null
            }
            WebResourceResponse(mime, encoding, stream)
        } catch (e: Exception) {
            Log.w("redMOD/roslyn", "asset not found: $assetPath (${e.message})")
            null
        }
    }
}
