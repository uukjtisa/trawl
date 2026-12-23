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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.junkfood.seal.App
import com.junkfood.seal.util.PreferenceUtil.getBoolean
import com.junkfood.seal.util.PreferenceUtil.getString
import com.junkfood.seal.util.PreferenceUtil.updateString
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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
    private const val THIRD = "https://ublockorigin.github.io/uAssets/thirdparties"
    private val LISTS =
        mapOf(
            "easylist" to "https://easylist.to/easylist/easylist.txt",
            "easyprivacy" to "https://easylist.to/easylist/easyprivacy.txt",
            "ubo-filters" to "$UBO/filters.min.txt",
            "ubo-badware" to "$UBO/badware.min.txt",
            "ubo-privacy" to "$UBO/privacy.min.txt",
            "ubo-quick" to "$UBO/quick-fixes.min.txt",
            "ubo-unbreak" to "$UBO/unbreak.min.txt",
            "ubo-annoyances" to "$UBO/annoyances.min.txt",
            "ubo-cookies" to "$UBO/annoyances-cookies.txt",
            "annoyances" to "$THIRD/easylist-annoyances.txt",
            "cookies" to "$THIRD/easylist-cookies.txt",
            "social" to "$THIRD/easylist-social.txt",
            "lowe" to
                "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=adblockplus&showintro=1&mimetype=plaintext",
        )
    /** DuckDuckGo's list of trackers. Its licence lets a person fetch it, not an app carry it. */
    private const val RADAR = "https://staticcdn.duckduckgo.com/trackerblocking/v2.1/tds.json"
    /** uBlock Origin's scripts and stand-ins, packed by tools/build_shield_scripts.mjs. */
    private const val SCRIPTS = "shield_scripts.json"

    @Volatile private var ready = false
    private val busy = AtomicBoolean(false)
    private val folder by lazy { File(App.context.filesDir, "shield").apply { mkdirs() } }
    private val script by lazy {
        App.context.assets.open("page_shield.js").bufferedReader().use { it.readText() }
    }

    // ---------------------------------------------------------------- where it is on

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    var state by mutableStateOf(read())
        private set

    private fun read(): ShieldState {
        PAGE_SHIELD_STATE.getString().takeIf { it.isNotBlank() }?.let { kept ->
            runCatching { return json.decodeFromString<ShieldState>(kept) }
        }
        // The first shield knew only on and off.
        val off = PAGE_SHIELD_OFF.getString().lineSequence().filter { it.isNotEmpty() }
        return ShieldState(sites = off.associateWith { ShieldLevel.OFF })
    }

    fun change(how: (ShieldState) -> ShieldState) {
        val was = state
        state = how(was)
        PAGE_SHIELD_STATE.updateString(json.encodeToString(state))
        if (state.wanted() != was.wanted()) prepare(again = true)
    }

    fun levelFor(page: String): ShieldLevel = if (PAGE_SHIELD.getBoolean()) state.levelFor(page) else ShieldLevel.OFF

    fun isOn(page: String): Boolean = levelFor(page) != ShieldLevel.OFF

    // ---------------------------------------------------------------- the lists

    @Volatile private var trackers: Set<String> = emptySet()

    /** Opens the engine, and fetches newer lists when they are due. Returns at once. */
    fun prepare(again: Boolean = false) {
        if (!ShieldEngine.present || !PAGE_SHIELD.getBoolean()) return
        if (!busy.compareAndSet(false, true)) {
            if (again) redo.set(true)
            return
        }
        thread(name = "shield", isDaemon = true) {
            do {
                redo.set(false)
                runCatching(::renew).onFailure { TrawlLog.i("$TAG: ${it.javaClass.simpleName}") }
            } while (redo.get())
            busy.set(false)
        }
    }

    private val redo = AtomicBoolean(false)

    private fun renew() {
        val engine = File(folder, "engine.dat")
        val made = File(folder, "engine.lists")
        val scripts = File(folder, SCRIPTS)
        val now = state
        val wanted = now.wanted()
        App.context.assets.open(SCRIPTS).use { from -> scripts.outputStream().use { from.copyTo(it) } }
        if (!ready && engine.exists()) ready = ShieldEngine.open(engine.path, scripts.path)
        if (trackers.isEmpty()) trackers = readTrackers()
        val same = made.takeIf { it.exists() }?.readLines()?.toSet() == wanted
        val fresh = System.currentTimeMillis() - engine.lastModified() < FRESH_MS
        if (ready && same && fresh) return
        if (now.radar && (!fresh || trackers.isEmpty()) && save(RADAR, File(folder, "radar.json"))) trackers = readTrackers()
        if (!fetch(now, wanted, fresh)) return
        if (ShieldEngine.build(File(folder, "use").path, engine.path)) {
            ready = ShieldEngine.open(engine.path, scripts.path)
            made.writeText(wanted.joinToString("\n"))
        }
        TrawlLog.i("$TAG: ${wanted.size} lists in use, ${trackers.size} more trackers, ready=$ready")
    }

    /** What is there already is used when [fresh]; a list that can't be fetched keeps its last copy. */
    private fun fetch(now: ShieldState, wanted: Set<String>, fresh: Boolean): Boolean {
        val kept = File(folder, "lists").apply { mkdirs() }
        val own = now.lists.associateBy { "own-" + Integer.toHexString(it.hashCode()) }
        val use = File(folder, "use").apply { deleteRecursively(); mkdirs() }
        var got = 0
        for (name in wanted) {
            val file = File(kept, "$name.txt")
            if (!fresh || !file.exists()) (LISTS[name] ?: own[name])?.let { save(it, file) }
            if (file.exists()) {
                file.copyTo(File(use, file.name))
                got++
            }
        }
        // Nothing wanted is an answer too; nothing fetched is not.
        return got > 0 || wanted.isEmpty()
    }

    /** Those to block outright: the ones with rules of their own are in the filter lists already. */
    private fun readTrackers(): Set<String> {
        val file = File(folder, "radar.json").takeIf { it.exists() } ?: return emptySet()
        val all = JsonWalk.parse(file.readText())["trackers"] as? JsonObject ?: return emptySet()
        return all.filter { (_, t) -> t["default"].text == "block" && t["rules"].items.isEmpty() }.keys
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
                level = levelFor(value)
            }

        @Volatile
        var level = ShieldLevel.STRONG
            private set

        val on: Boolean
            get() = level != ShieldLevel.OFF

        /** Kept from this page so far. */
        var blocked by mutableIntStateOf(0)
            private set

        private val count = AtomicInteger()
        private val main = Handler(Looper.getMainLooper())

        /** "Catch a bad click" is waiting for one. */
        var watching by mutableStateOf(false)

        /** What the watched click did, for the person to judge. */
        var caught by mutableStateOf<ShieldLesson?>(null)

        /** Something was picked with "Hide something". */
        var picked by mutableStateOf<ShieldHidden?>(null)

        /** The page that was not opened, for somebody who wants it all the same. */
        var refusedPage by mutableStateOf<String?>(null)
        private var let: String? = null

        /** Before the first page loads. */
        fun attach() {
            prepare()
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
            view.addJavascriptInterface(Door(), "trawlDoor")
            WebViewCompat.addDocumentStartJavaScript(view, script, setOf("*"))
        }

        /** Another page: what was kept from the last one is not this one's. */
        fun opened() {
            count.set(0)
            blocked = 0
            watching = false
            caught = null
            level = levelFor(top)
        }

        private fun stopped(): WebResourceResponse {
            val n = count.incrementAndGet()
            main.post { if (count.get() >= n) blocked = count.get() }
            return PageWatch.refused()
        }

        /** Null lets it through. Called on the engine's own thread. */
        fun judge(request: WebResourceRequest): WebResourceResponse? {
            if (!on || request.isForMainFrame) return null
            val url = request.url.toString()
            val now = state
            if (now.ads && PageWatchRules.isAd(url) || now.isLearned(url)) return stopped()
            if (level == ShieldLevel.AGGRESSIVE && now.radar && ShieldRules.isTracker(trackers, url, top)) return stopped()
            if (!ready) return null
            val said = ShieldRules.typesOf(url, request.requestHeaders.orEmpty()).map { ShieldEngine.verdict(url, top, it) }
            // Two readings of one request: only what both would stop is stopped.
            if (said.any { it.isEmpty() }) return null
            val instead = said.firstOrNull { it.startsWith("data:") }?.let(::standIn)
            return stopped().let { instead ?: it }
        }

        /** Whether a whole page is an advert: where a tap was sent, not what it was aimed at. */
        fun isAdPage(url: String): Boolean =
            on && (PageWatchRules.isAd(url) || state.isLearned(url) || ready && ShieldEngine.verdict(url, top, "document") == "block")

        /**
         * The page is being sent to another site. [trap]: right after a window was opened, which is
         * how a click on a video becomes a visit to an advert.
         */
        fun stops(to: String, trap: Boolean): Boolean {
            if (watching) {
                watching = false
                caught = ShieldLesson(ShieldRules.site(top), ShieldRules.site(to), window = trap)
                return true
            }
            if (!on || to == let || ShieldRules.isTrustedWindow(to)) return false
            val strong = level >= ShieldLevel.STRONG
            if (!(strong && trap || isAdPage(to))) return false
            if (state.isLearned(to)) change { it.stoppedAgain(ShieldRules.site(to)) }
            refusedPage = to
            return true
        }

        /** A tap opened [to] in a window of its own. */
        fun stopsWindow(to: String): Boolean {
            val elsewhere = ShieldRules.site(to) != ShieldRules.site(top)
            if (watching && elsewhere) {
                watching = false
                caught = ShieldLesson(ShieldRules.site(top), ShieldRules.site(to), window = true)
                return true
            }
            if (!on || !elsewhere || to == let || ShieldRules.isTrustedWindow(to)) return false
            if (level < ShieldLevel.STRONG && !isAdPage(to)) return false
            if (state.isLearned(to)) change { it.stoppedAgain(ShieldRules.site(to)) }
            refusedPage = to
            return true
        }

        /** The person wants the page that was stopped. */
        fun letThrough(): String? = refusedPage.also { let = it; refusedPage = null }

        /** A link without what only says who clicked it, and where. */
        fun cleaned(to: String): String =
            if (level == ShieldLevel.AGGRESSIVE && state.links) ShieldRules.withoutTracking(to) else to

        /** The next touch on the page chooses what to hide. */
        fun pick() = view.evaluateJavascript("window.__trawlPick && window.__trawlPick()", null)

        fun hide(what: ShieldHidden) {
            change { it.copy(hidden = it.hidden + what) }
            picked = null
        }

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
            fun page(url: String): String {
                val mine = state.hiddenOn(top).map { it.selector }
                val rules = if (level >= ShieldLevel.STRONG && ready) ShieldEngine.page(url) else ""
                if (mine.isEmpty()) return rules
                val all = JsonWalk.parse(rules) as? JsonObject ?: JsonObject(emptyMap())
                return JsonObject(all + ("mine" to JsonArray(mine.map(::JsonPrimitive)))).toString()
            }

            @JavascriptInterface
            fun picked(selector: String, name: String) {
                if (selector.isBlank() || selector.length > 600) return
                main.post { picked = ShieldHidden(ShieldRules.site(top), selector, name.take(60)) }
            }

            @JavascriptInterface
            fun general(seen: String): String =
                if (level >= ShieldLevel.STRONG && ready && seen.length < 200_000) ShieldEngine.general(seen) else "[]"

            /** The page forbids scripts made from text, which the app itself may still run. */
            @JavascriptInterface
            fun refused(url: String) {
                if (level < ShieldLevel.STRONG || !ready || url != top) return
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

    fun within(host: String, site: String): Boolean = host == site || host.endsWith(".$site")

    fun isTracker(trackers: Set<String>, url: String, page: String): Boolean {
        var host = site(url)
        val home = site(page).split('.').takeLast(2).joinToString(".")
        if (within(host, home)) return false
        while ('.' in host) {
            if (host in trackers) return true
            host = host.substringAfter('.')
        }
        return false
    }

    /** Only what says who you are or where you came from, and no page needs to work. */
    private val TRACKING =
        Regex(
            "utm_\\w+|fbclid|gclid|gclsrc|dclid|gbraid|wbraid|msclkid|yclid|twclid|ttclid|li_fat_id|epik|igshid|igsh|" +
                "mc_cid|mc_eid|mkt_tok|_hsenc|_hsmi|__hssc|__hstc|__hsfp|hsCtaTracking|vero_id|vero_conv|oly_anon_id|" +
                "oly_enc_id|_openstat|ml_subscriber|ml_subscriber_hash|ref_src"
        )

    fun withoutTracking(url: String): String {
        val query = url.substringAfter('?', "").substringBefore('#')
        if (query.isEmpty()) return url
        val kept = query.split('&').filterNot { TRACKING.matches(it.substringBefore('=')) }
        if (kept.size == query.split('&').size) return url
        val tail = url.substringAfter('#', "").let { if (it.isEmpty()) "" else "#$it" }
        return url.substringBefore('?') + (if (kept.isEmpty()) "" else "?" + kept.joinToString("&")) + tail
    }

    private val ACCOUNTS =
        setOf(
            "accounts.google.com", "appleid.apple.com", "login.microsoftonline.com", "login.live.com",
            "google.com", "microsoft.com", "live.com", "apple.com", "facebook.com", "github.com", "gitlab.com",
            "discord.com", "twitter.com", "x.com", "linkedin.com", "amazon.com", "yahoo.com", "okta.com", "auth0.com",
            "steamcommunity.com", "steampowered.com", "paypal.com", "stripe.com", "klarna.com", "adyen.com",
            "checkout.com", "braintreegateway.com", "shopify.com", "gcash.com", "maya.ph", "paymongo.com",
            "xendit.co", "dragonpay.ph",
        )

    /** Signing in and paying open windows of other sites on purpose. */
    fun isTrustedWindow(url: String): Boolean = site(url).let { h -> ACCOUNTS.any { h == it || h.endsWith(".$it") } }
}
