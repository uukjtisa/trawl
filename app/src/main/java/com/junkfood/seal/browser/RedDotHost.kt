package com.junkfood.seal.browser

// NEW FILE (Trawl project, 2026-12-23). Not inherited from upstream.

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.junkfood.seal.App
import com.junkfood.seal.BuildConfig
import com.junkfood.seal.util.JsonWalk
import com.junkfood.seal.util.PageHttp
import com.junkfood.seal.util.PageWatchRules
import com.junkfood.seal.util.TrawlLog
import com.junkfood.seal.util.get
import com.junkfood.seal.util.items
import com.junkfood.seal.util.text
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.Request

/**
 * Runs RedDot inside Trawl: its own code, unchanged, in pages of the app's own.
 *
 * Its worker (and the sink that builds files) live in one page nobody sees, its dock is the panel,
 * and its agent is in every page of a [BrowserTab]. `native/reddot/host.js` stands in for the browser
 * around them, and this object is the app's end of it. Everything here is on the main thread, except
 * what is answered to the engine's own requests.
 */
@SuppressLint("StaticFieldLeak")
object RedDotHost {
    private const val TAG = "RedDot"
    /** `.invalid` belongs to nobody, by the internet's own rules, so nothing outside can answer for it. */
    const val ORIGIN = "https://reddot.trawl.invalid"
    private const val PAGE_EAR = "trawlRedDot"

    private val main = Handler(Looper.getMainLooper())
    private val files = Executors.newSingleThreadExecutor()
    private var worker: WebView? = null
    private var voice: JavaScriptReplyProxy? = null
    private var ready = false
    private val unsaid = ArrayList<String>()

    private class Frame(val id: Int, val tab: Int, val url: String, val reply: JavaScriptReplyProxy)

    private val frames = HashMap<JavaScriptReplyProxy, Frame>()
    private var nextFrame = 1

    /** Pages RedDot asked to be let into: the host it talks to, and the page to name there. */
    @Volatile private var referrers: List<Pair<List<String>, String>> = emptyList()

    /** The panel has drawn itself. */
    var panelUp by mutableStateOf(false)

    /** What the panel's title has to offer beside its name: sound off, and catching previews. */
    data class Head(val mute: Boolean = false, val muted: Boolean = false, val catching: Boolean = false)

    var head by mutableStateOf(Head())
        private set

    private var dock: WebView? = null
    private var dockOpen = false

    /** The panel asked to be closed from inside. */
    var onClosePanel: (() -> Unit)? = null

    /** A direct copy was asked for: its link, and whether only the sound is wanted. */
    var onCopy: ((String, Boolean) -> Unit)? = null

    /** Tabs with a recording going, and how much it has: "0:12". */
    val recording = mutableStateMapOf<Int, String>()

    /** Where the page and the panel over it are on the screen, in pixels. Told by who lays them out. */
    @Volatile var pageTop = 0f
    @Volatile var pageHeight = 1f
    @Volatile var panelTop = 0f

    val works: Boolean
        get() =
            WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) &&
                WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)

    private val pageScript by lazy {
        "(() => { if (!/^https?:/.test(location.href)) return;\n" + asset("page.js") + "\n})();"
    }

    // ---------------------------------------------------------------- its own pages

    @SuppressLint("SetJavaScriptEnabled")
    private fun own(view: WebView) =
        view.apply {
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                mediaPlaybackRequiresUserGesture = false
            }
            webViewClient = OwnPages
        }

    fun start() {
        if (worker != null || !works) return
        if (BuildConfig.DEBUG) WebView.setWebContentsDebuggingEnabled(true)
        val view = own(WebView(App.context))
        worker = view
        WebViewCompat.addWebMessageListener(view, "trawlHost", setOf(ORIGIN)) { _, message, _, _, reply ->
            voice = reply
            if (message.type == WebMessageCompat.TYPE_ARRAY_BUFFER) fileBytes(message.arrayBuffer)
            else message.data?.let(::fromWorker)
        }
        view.onResume()
        val binary = WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_ARRAY_BUFFER)
        view.loadUrl("$ORIGIN/worker.html" + if (binary) "?binary" else "")
    }

    /** The dock for [tab], sized by whoever shows it. */
    fun panel(view: WebView, tab: Int, width: Int, height: Int) {
        start()
        panelUp = false
        head = Head()
        dock = view
        own(view)
        view.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        view.loadUrl("$ORIGIN/dock/dock.html?tab=$tab&vw=$width&vh=$height&vvh=$height&fs=0")
    }

    private object OwnPages : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val url = request.url.toString()
            return if (url.startsWith("$ORIGIN/")) ownFile(request.url.path.orEmpty()) else outside(request)
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
            !request.url.toString().startsWith("$ORIGIN/")
    }

    private fun asset(name: String) =
        App.context.assets.open("reddot/$name").bufferedReader().use { it.readText() }

    private fun ownFile(path: String): WebResourceResponse {
        val name = path.removePrefix("/")
        val type =
            when (name.substringAfterLast('.')) {
                "html" -> "text/html"
                "js", "mjs" -> "text/javascript"
                "css" -> "text/css"
                "svg" -> "image/svg+xml"
                "png" -> "image/png"
                "json" -> "application/json"
                "wasm" -> "application/wasm"
                else -> "application/octet-stream"
            }
        return runCatching {
                WebResourceResponse(type, "utf-8", 200, "OK", mapOf("Cache-Control" to "no-cache"), App.context.assets.open("reddot/$name"))
            }
            .getOrElse { WebResourceResponse("text/plain", "utf-8", 404, "Not found", emptyMap(), ByteArrayInputStream(ByteArray(0))) }
    }

    /**
     * RedDot reads a site's playlist or the head of a file to see what it is. A page of the app may
     * not, and the site may want to hear which page it is for, so the app asks in its place.
     */
    private fun outside(request: WebResourceRequest): WebResourceResponse? {
        val url = request.url.toString()
        if (!url.startsWith("http")) return null
        val open =
            mapOf(
                "Access-Control-Allow-Origin" to ORIGIN,
                "Access-Control-Allow-Credentials" to "true",
                "Access-Control-Allow-Headers" to "*, Range",
                "Access-Control-Expose-Headers" to "*, Content-Length, Content-Range, Content-Type",
            )
        fun refused(code: Int, why: String) =
            WebResourceResponse("text/plain", "utf-8", code, why, open, ByteArrayInputStream(ByteArray(0)))
        if (request.method == "OPTIONS") return refused(204, "No content")
        if (request.method != "GET" && request.method != "HEAD") return null
        return runCatching {
                val host = request.url.host.orEmpty().lowercase()
                val from = referrers.firstOrNull { (sites, _) -> sites.any { host == it || host.endsWith(".$it") } }?.second
                val ask =
                    Request.Builder().url(url).method(request.method, null).apply {
                        request.requestHeaders.orEmpty()
                            .filterKeys { !it.equals("Referer", true) && !it.equals("Origin", true) && !it.startsWith("sec-", true) }
                            .forEach { (k, v) -> header(k, v) }
                        from?.let { header("Referer", it) }
                        CookieManager.getInstance().getCookie(url)?.takeIf { it.isNotBlank() }?.let { header("Cookie", it) }
                    }
                val r = PageHttp.client.newCall(ask.build()).execute()
                val type = r.header("Content-Type").orEmpty()
                val said =
                    r.headers.toMap()
                        .filterKeys { !it.startsWith("Access-Control", true) && !it.equals("Content-Encoding", true) && !it.equals("Set-Cookie", true) }
                WebResourceResponse(
                    type.substringBefore(';').ifBlank { "application/octet-stream" },
                    type.substringAfter("charset=", "").ifBlank { null },
                    r.code.takeIf { it !in 300..399 } ?: 502,
                    r.message.ifBlank { "OK" },
                    said + open,
                    r.body?.byteStream() ?: ByteArrayInputStream(ByteArray(0)),
                )
            }
            .getOrElse { refused(502, "No answer") }
    }

    // ---------------------------------------------------------------- the pages in the tabs

    /** Before the tab's first page loads. */
    fun attach(view: WebView, tab: Int) {
        if (!works) return
        start()
        WebViewCompat.addWebMessageListener(view, PAGE_EAR, setOf("*")) { _, message, _, isMain, reply ->
            message.data?.let { fromPage(tab, it, isMain, reply) }
        }
        WebViewCompat.addDocumentStartJavaScript(view, pageScript, setOf("*"))
    }

    private fun fromPage(tab: Int, said: String, isMain: Boolean, reply: JavaScriptReplyProxy) {
        val m = JsonWalk.parse(said) as? JsonObject ?: return
        if (m["k"].text == "here") {
            if (isMain) {
                frames.values.removeAll { it.tab == tab }
                recording.remove(tab)
            }
            frames[reply] = Frame(if (isMain) 0 else nextFrame++, tab, m["url"].text.orEmpty(), reply)
            return
        }
        val frame = frames[reply] ?: return
        val told = m["msg"]
        if (told["type"].text == "status") {
            val seconds = told["summary"]["recorded"].text?.toDoubleOrNull()?.toInt() ?: 0
            recording[tab] = "%d:%02d".format(seconds / 60, seconds % 60)
        } else if (m["k"].text == "bye" || m["m"]["op"].text == "stop") recording.remove(tab)
        toWorker(
            buildJsonObject {
                put("k", "page")
                put("tab", tab)
                put("frame", frame.id)
                put("url", frame.url)
                put("m", m)
            }
        )
    }

    private fun toFrames(tab: Int, frame: Int?, said: String): Boolean {
        val to = frames.values.filter { it.tab == tab && (frame == null || it.id == frame) }
        to.forEach { runCatching { it.reply.postMessage(said) } }
        return to.isNotEmpty()
    }

    /** A tab opened, went somewhere, or came to the front. */
    fun tabIs(tab: BrowserTab, active: Boolean) =
        event("tab") {
            add(
                buildJsonObject {
                    put("id", tab.id)
                    put("url", tab.url)
                    put("title", tab.title)
                    put("active", active)
                }
            )
        }

    fun loaded(tab: BrowserTab) =
        event("onCompleted") {
            add(buildJsonObject { put("tabId", tab.id); put("frameId", 0); put("url", tab.url) })
        }

    fun tabGone(tab: Int) {
        recording.remove(tab)
        frames.values.removeAll { it.tab == tab }
        event("tabGone") { add(JsonPrimitive(tab)) }
    }

    /** The panel is pulled up: it wakes. */
    fun panelShown() {
        dockOpen = true
        event("panelShown") {}
    }

    /** The panel is put away: the page gets its video back, and the panel idles. */
    fun panelHidden() {
        dockOpen = false
        event("panelHidden") {}
    }

    fun panelGone(view: WebView) {
        if (dock !== view) return
        dock = null
        panelUp = false
    }

    fun pressMute() = press("muteBtn")

    fun pressCatch() = press("hovBtn")

    private fun press(button: String) {
        dock?.evaluateJavascript("document.getElementById('$button').click()", null)
    }

    /** Off the main thread, for every request of a page: what may be a video is looked at by RedDot. */
    fun heard(tab: Int, page: String, request: WebResourceRequest) {
        if (request.isForMainFrame) return
        val url = request.url.toString()
        val kind = PageWatchRules.kindOf(url, request.requestHeaders.orEmpty()) ?: return
        val type =
            when {
                kind == PageWatchRules.Kind.FILE -> "video/mp4"
                ".mpd" in url.lowercase() -> "application/dash+xml"
                else -> "application/vnd.apple.mpegurl"
            }
        main.post {
            event("headers") {
                add(
                    buildJsonObject {
                        put("url", url)
                        put("tabId", tab)
                        put("frameId", 0)
                        put("initiator", page)
                        put("type", if (kind == PageWatchRules.Kind.FILE) "media" else "xmlhttprequest")
                        put("method", "GET")
                        put("statusCode", 200)
                        put("timeStamp", System.currentTimeMillis())
                        put(
                            "responseHeaders",
                            buildJsonArray { add(buildJsonObject { put("name", "content-type"); put("value", type) }) },
                        )
                    }
                )
            }
        }
    }

    // ---------------------------------------------------------------- the worker

    private fun event(name: String, args: kotlinx.serialization.json.JsonArrayBuilder.() -> Unit) =
        toWorker(buildJsonObject { put("k", "event"); put("name", name); put("args", buildJsonArray(args)) })

    private fun toWorker(said: JsonObject) {
        if (!ready) {
            if (worker != null) unsaid += said.toString()
            return
        }
        runCatching { voice?.postMessage(said.toString()) }
    }

    private fun fromWorker(said: String) {
        val m = JsonWalk.parse(said) as? JsonObject ?: return
        when (m["k"].text) {
            "ready" -> {
                ready = true
                TrawlLog.i("$TAG: its worker is up")
                val held = unsaid.toList()
                unsaid.clear()
                held.forEach { runCatching { voice?.postMessage(it) } }
            }
            "page" -> toFrames(m["tab"].text?.toIntOrNull() ?: return, m["frame"].text?.toIntOrNull(), m["m"].toString())
            "changed" -> frames.values.forEach { runCatching { it.reply.postMessage(said) } }
            "call" -> {
                val id = m["id"] ?: return
                val name = m["name"].text.orEmpty()
                runCatching { call(name, m["args"].items) { ok, value -> done(id, ok, value) } }
                    .onFailure {
                        TrawlLog.w("$TAG: $name ${it.javaClass.simpleName} ${it.message}")
                        done(id, false, JsonPrimitive(it.message.orEmpty()))
                    }
            }
        }
    }

    private fun done(id: JsonElement, ok: Boolean, value: JsonElement = JsonNull) {
        val said = buildJsonObject { put("k", "done"); put("id", id); put("ok", ok); put("value", value) }
        if (Looper.myLooper() == Looper.getMainLooper()) toWorker(said) else main.post { toWorker(said) }
    }

    private fun call(name: String, args: List<JsonElement>, answer: (Boolean, JsonElement) -> Unit) {
        fun str(i: Int) = args.getOrNull(i).text.orEmpty()
        fun num(i: Int) = args.getOrNull(i).text?.toDoubleOrNull()?.toInt() ?: 0
        val fine = { v: JsonElement -> answer(true, v) }
        when (name) {
            "wake" -> {
                val there = toFrames(num(0), num(1), """{"k":"wake"}""")
                fine(JsonPrimitive(there))
            }
            "rules" -> {
                referrers = args.getOrNull(0).items.mapNotNull(::referrer)
                fine(JsonNull)
            }
            "tabCreate" -> {
                val tab = BrowserTabs.open(str(0))
                fine(buildJsonObject { put("id", tab?.id ?: -1); put("url", str(0)); put("windowId", 1) })
            }
            "tabUpdate" -> {
                val to = args.getOrNull(1)
                if (to["active"].text == "true") BrowserTabs.show(num(0))
                to["muted"].text?.let { BrowserTabs.mute(num(0), it == "true") }
                fine(buildJsonObject { put("id", num(0)); put("windowId", 1) })
            }
            "tabReload" -> {
                BrowserTabs.of(num(0))?.web?.reload()
                fine(JsonNull)
            }
            "panelClose" -> {
                onClosePanel?.invoke()
                fine(JsonNull)
            }
            "panelReady" -> {
                // Ready is not yet drawn: what is behind it must stay until it is.
                dock?.postVisualStateCallback(
                    1,
                    object : WebView.VisualStateCallback() {
                        override fun onComplete(requestId: Long) {
                            panelUp = true
                        }
                    },
                )
                if (dockOpen) event("panelShown") {}
                fine(JsonNull)
            }
            "panelHead" -> {
                val h = args.getOrNull(0)
                head = Head(h["mute"].text == "true", h["muted"].text == "true", h["catching"].text == "true")
                fine(JsonNull)
            }
            // The mini player's window, from the panel's own measure to shares of the page behind it.
            "pageShare" -> {
                val r = args.getOrNull(0)
                fun n(k: String) = r[k].text?.toFloatOrNull() ?: 0f
                val panel = App.context.resources.displayMetrics.density
                val top = panelTop - pageTop + n("top") * panel
                fine(
                    buildJsonObject {
                        put("left", n("left"))
                        put("width", n("width"))
                        put("top", top / pageHeight)
                        put("height", n("height") * panel / pageHeight)
                    }
                )
            }
            "copy" -> {
                val c = args.getOrNull(0) as? JsonObject ?: return fine(JsonNull)
                RedDotFiles.copy(c, BrowserTabs.of(num(1))?.url.orEmpty()) { ok -> answer(true, JsonPrimitive(ok)) }
            }
            "fileOpen" -> files.execute { fine(JsonPrimitive(RedDotFiles.open(str(0)))) }
            "fileWrite" ->
                files.execute {
                    val ok = RedDotFiles.write(num(0), android.util.Base64.decode(str(1), android.util.Base64.DEFAULT))
                    answer(ok, JsonNull)
                }
            "fileClose" -> {
                val page = BrowserTabs.current?.url.orEmpty()
                files.execute {
                    val path = RedDotFiles.finish(num(0), page)
                    answer(path != null, JsonPrimitive(path.orEmpty()))
                    main.post { saved(num(0), path != null) }
                }
            }
            "fileFail" -> files.execute {
                RedDotFiles.drop(num(0))
                fine(JsonNull)
                main.post { saved(num(0), false) }
            }
            "downloadInfo" -> fine(RedDotFiles.info(num(0)) ?: JsonNull)
            "downloadCancel", "downloadRemove" -> files.execute {
                RedDotFiles.drop(num(0))
                fine(JsonNull)
            }
            "show" -> {
                RedDotFiles.show(num(0))
                fine(JsonNull)
            }
            else -> answer(false, JsonPrimitive("Trawl can't do that: $name"))
        }
    }

    private fun saved(id: Int, ok: Boolean) =
        event("download") {
            add(
                buildJsonObject {
                    put("id", id)
                    put("state", buildJsonObject { put("previous", "in_progress"); put("current", if (ok) "complete" else "interrupted") })
                    if (!ok) put("error", buildJsonObject { put("current", "FILE_FAILED") })
                }
            )
        }

    /** [length of the head][{id, file}][the bytes], see host.js. */
    private fun fileBytes(all: ByteArray) {
        val b = ByteBuffer.wrap(all)
        val head = ByteArray(b.int).also(b::get)
        val m = JsonWalk.parse(head.decodeToString()) as? JsonObject ?: return
        val id = m["id"] ?: return
        val file = m["file"].text?.toIntOrNull() ?: return
        files.execute { done(id, RedDotFiles.write(file, all, b.position(), b.remaining())) }
    }

    private fun referrer(rule: JsonElement): Pair<List<String>, String>? {
        val to =
            rule["action"]["requestHeaders"].items
                .firstOrNull { it["header"].text.equals("referer", true) }
                ?.get("value").text ?: return null
        val sites = rule["condition"]["requestDomains"].items.mapNotNull { it.text?.lowercase() }
        return if (sites.isEmpty()) null else sites to to
    }
}
