package com.junkfood.seal.util

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.

import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.junkfood.seal.App
import com.junkfood.seal.util.PreferenceUtil.getBoolean
import com.junkfood.seal.util.PreferenceUtil.getString
import com.junkfood.seal.util.PreferenceUtil.updateString
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import okhttp3.Request

/** Brave's adblock engine, built from `native/shield`. Every call answers "nothing" when it is absent. */
internal object ShieldEngine {
    val present = runCatching { System.loadLibrary("trawlshield") }.isSuccess

    external fun build(lists: String, out: String): Boolean

    external fun open(engine: String, resources: String): Boolean

    external fun verdict(url: String, page: String, kind: String): String

    external fun page(url: String): String

    external fun general(seen: String): String
}

/**
 * Keeps advertisements out of the pages Trawl opens, seen and unseen.
 *
 * The filter lists are fetched from their authors, not shipped: they change daily, and each has a
 * licence of its own. Until the first copy is in, only [PageWatchRules.isAd] stands guard.
 */
internal object PageShield {
    private const val TAG = "PageShield"
    private const val FRESH_MS = 4 * 24 * 60 * 60 * 1000L
    private const val UBO = "https://ublockorigin.github.io/uAssets/filters"
    private val LISTS =
        mapOf(
            "easylist" to "https://easylist.to/easylist/easylist.txt",
            "easyprivacy" to "https://easylist.to/easylist/easyprivacy.txt",
            "ubo-filters" to "$UBO/filters.min.txt",
            "ubo-badware" to "$UBO/badware.min.txt",
            "ubo-privacy" to "$UBO/privacy.min.txt",
            "ubo-quick" to "$UBO/quick-fixes.min.txt",
            "ubo-unbreak" to "$UBO/unbreak.min.txt",
            "lowe" to
                "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=adblockplus&showintro=1&mimetype=plaintext",
        )
    /** uBlock Origin's scripts and stand-ins, packed by tools/build_shield_scripts.mjs. */
    private const val SCRIPTS = "shield_scripts.json"

    @Volatile private var ready = false
    private val busy = AtomicBoolean(false)
    private val folder by lazy { File(App.context.filesDir, "shield").apply { mkdirs() } }
    private val script by lazy {
        App.context.assets.open("page_shield.js").bufferedReader().use { it.readText() }
    }

    // ---------------------------------------------------------------- where it is on

    fun isOn(page: String): Boolean =
        PAGE_SHIELD.getBoolean() && !ShieldRules.isOff(PAGE_SHIELD_OFF.getString(), page)

    fun set(page: String, on: Boolean) =
        PAGE_SHIELD_OFF.updateString(ShieldRules.switched(PAGE_SHIELD_OFF.getString(), page, on))

    // ---------------------------------------------------------------- the lists

    /** Opens the engine, and fetches newer lists when they are due. Returns at once. */
    fun prepare() {
        if (!ShieldEngine.present || !PAGE_SHIELD.getBoolean() || !busy.compareAndSet(false, true)) return
        thread(name = "shield", isDaemon = true) {
            runCatching {
                    val engine = File(folder, "engine.dat")
                    val scripts = File(folder, SCRIPTS)
                    App.context.assets.open(SCRIPTS).use { from -> scripts.outputStream().use { from.copyTo(it) } }
                    if (!ready && engine.exists()) ready = ShieldEngine.open(engine.path, scripts.path)
                    if (ready && System.currentTimeMillis() - engine.lastModified() < FRESH_MS) return@runCatching
                    if (!fetch()) return@runCatching
                    if (ShieldEngine.build(File(folder, "lists").path, engine.path)) {
                        ready = ShieldEngine.open(engine.path, scripts.path)
                    }
                    TrawlLog.i("$TAG: lists renewed, ready=$ready")
                }
                .onFailure { TrawlLog.i("$TAG: ${it.javaClass.simpleName}") }
            busy.set(false)
        }
    }

    /** All or nothing for a first set; later on, a list that fails keeps its last copy. */
    private fun fetch(): Boolean {
        val lists = File(folder, "lists").apply { mkdirs() }
        val got = LISTS.count { (name, url) -> save(url, File(lists, "$name.txt")) }
        return got > 0 && LISTS.keys.all { File(lists, "$it.txt").exists() }
    }

    private fun save(url: String, to: File): Boolean =
        runCatching {
                PageHttp.client.newCall(Request.Builder().url(url).build()).execute().use { r ->
                    val body = r.body
                    if (!r.isSuccessful || body == null) return false
                    val part = File(to.path + ".part")
                    part.outputStream().use { body.byteStream().copyTo(it) }
                    part.length() > 1_000 && part.renameTo(to)
                }
            }
            .getOrDefault(false)

    // ---------------------------------------------------------------- on a page

    /** One page view's shield. [top] is the page it shows, which a request alone does not say. */
    class Guard(private val view: WebView) {
        @Volatile
        var top = ""
            set(value) {
                field = value
                on = isOn(value)
            }

        @Volatile
        var on = true
            private set

        /** Before the first page loads. */
        fun attach() {
            prepare()
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
            view.addJavascriptInterface(Door(), "trawlDoor")
            WebViewCompat.addDocumentStartJavaScript(view, script, setOf("*"))
        }

        /** Null lets it through. Called on the engine's own thread. */
        fun judge(request: WebResourceRequest): WebResourceResponse? {
            if (!on || request.isForMainFrame) return null
            val url = request.url.toString()
            if (PageWatchRules.isAd(url)) return PageWatch.refused()
            if (!ready) return null
            val said = ShieldRules.typesOf(url, request.requestHeaders.orEmpty()).map { ShieldEngine.verdict(url, top, it) }
            // Two readings of one request: only what both would stop is stopped.
            if (said.any { it.isEmpty() }) return null
            return said.firstOrNull { it.startsWith("data:") }?.let(::standIn) ?: PageWatch.refused()
        }

        /** Whether a whole page is an advert: where a tap was sent, not what it was aimed at. */
        fun isAdPage(url: String): Boolean =
            on && (PageWatchRules.isAd(url) || ready && ShieldEngine.verdict(url, top, "document") == "block")

        private fun standIn(data: String): WebResourceResponse {
            val type = data.substringAfter("data:").substringBefore(';').substringBefore(',')
            val body = data.substringAfter(',')
            val bytes =
                if (";base64" in data.substringBefore(',')) Base64.decode(body, Base64.DEFAULT)
                else Uri.decode(body).toByteArray()
            return WebResourceResponse(
                type, "utf-8", 200, "OK", mapOf("Access-Control-Allow-Origin" to "*"), ByteArrayInputStream(bytes),
            )
        }

        /** What a page's script may ask. It only ever reads rules that are public anyway. */
        private inner class Door {
            @JavascriptInterface
            fun page(url: String): String = if (on && ready) ShieldEngine.page(url) else ""

            @JavascriptInterface
            fun general(seen: String): String =
                if (on && ready && seen.length < 200_000) ShieldEngine.general(seen) else "[]"

            /** The page forbids scripts made from text, which the app itself may still run. */
            @JavascriptInterface
            fun refused(url: String) {
                if (!on || !ready || url != top) return
                val rules = JsonWalk.parse(ShieldEngine.page(url))
                val run = rules["script"].text?.takeIf { it.isNotEmpty() } ?: return
                Handler(Looper.getMainLooper()).post { runCatching { view.evaluateJavascript(run, null) } }
            }
        }
    }
}

/** The parts that need no phone. */
internal object ShieldRules {
    private val SCRIPT = Regex("""\.m?js([?#]|$)""", RegexOption.IGNORE_CASE)
    private val STYLE = Regex("""\.css([?#]|$)""", RegexOption.IGNORE_CASE)
    private val IMAGE = Regex("""\.(png|jpe?g|gif|webp|svg|avif|ico)([?#]|$)""", RegexOption.IGNORE_CASE)
    private val FONT = Regex("""\.(woff2?|ttf|otf)([?#]|$)""", RegexOption.IGNORE_CASE)
    private val MEDIA =
        Regex("""\.(mp4|m4v|webm|mov|m4a|mp3|ogg|opus|ts|m4s)([?#]|$)""", RegexOption.IGNORE_CASE)

    /**
     * What a request is for, in the filter lists' words. Android does not say, so it is read off the
     * address and headers. Two answers when it cannot be told.
     */
    fun typesOf(url: String, sent: Map<String, String>): List<String> {
        fun header(name: String) = sent.entries.firstOrNull { it.key.equals(name, true) }?.value.orEmpty()
        val accept = header("Accept")
        when (header("Sec-Fetch-Dest")) {
            "script" -> return listOf("script")
            "iframe", "frame" -> return listOf("subdocument")
            "image" -> return listOf("image")
            "style" -> return listOf("stylesheet")
            "font" -> return listOf("font")
            "video", "audio", "track" -> return listOf("media")
            "empty" -> return listOf("xmlhttprequest")
        }
        return when {
            accept.startsWith("text/html") -> listOf("subdocument")
            accept.startsWith("image/") -> listOf("image")
            accept.startsWith("text/css") -> listOf("stylesheet")
            header("Range").isNotEmpty() -> listOf("media")
            SCRIPT.containsMatchIn(url) -> listOf("script")
            STYLE.containsMatchIn(url) -> listOf("stylesheet")
            IMAGE.containsMatchIn(url) -> listOf("image")
            FONT.containsMatchIn(url) -> listOf("font")
            MEDIA.containsMatchIn(url) -> listOf("media")
            else -> listOf("script", "xmlhttprequest")
        }
    }

    fun site(url: String): String =
        url.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
            .substringAfterLast('@').substringBefore(':').lowercase().removePrefix("www.")

    /** A site that is off covers everything below it, as in Peek. */
    fun isOff(sites: String, page: String): Boolean {
        val host = site(page)
        return sites.lineSequence().any { it.isNotEmpty() && (host == it || host.endsWith(".$it")) }
    }

    fun switched(sites: String, page: String, on: Boolean): String {
        val host = site(page)
        if (host.isEmpty()) return sites
        val kept = sites.lineSequence().filter { it.isNotEmpty() && !(host == it || on && host.endsWith(".$it")) }
        return (if (on) kept else kept + host).joinToString("\n")
    }

    private val ACCOUNTS =
        setOf(
            "accounts.google.com", "appleid.apple.com", "login.microsoftonline.com", "login.live.com",
            "facebook.com", "github.com", "discord.com", "api.twitter.com", "x.com", "paypal.com",
        )

    /** Signing in and paying open windows of other sites on purpose. */
    fun isTrustedWindow(url: String): Boolean = site(url).let { h -> ACCOUNTS.any { h == it || h.endsWith(".$it") } }
}
