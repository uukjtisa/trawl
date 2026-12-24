package com.junkfood.seal.util

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.

import com.junkfood.seal.download.DownloadStep.Id
import com.junkfood.seal.download.StepLog
import android.annotation.SuppressLint
import android.app.Presentation
import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.JsResult
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.junkfood.seal.App
import com.junkfood.seal.BuildConfig
import com.junkfood.seal.download.RetryPolicy
import com.junkfood.seal.util.PageWatchRules.Found
import com.junkfood.seal.util.PageWatchRules.Kind
import com.junkfood.seal.util.PageWatchRules.Player
import com.junkfood.seal.util.PreferenceUtil.getBoolean
import java.io.ByteArrayInputStream
import java.io.File
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The last route, for a page nothing else can read: open it in the phone's own browser engine, out
 * of sight, let the agent (assets/page_agent.js) drive it to its player, and take the video that
 * player asks for.
 *
 * Android only shows an app the requests a page makes, not the answers, so an address is never
 * more than a hint here. [PageWatchRules] decides which are worth asking for, and each one has to
 * prove what it is before it counts.
 */
internal object PageWatch {
    private const val TAG = "PageWatch"
    private const val ID = "page-"
    private const val EMBED = "pg-embed"
    private const val LONGEST_MS = 30_000L
    /** The first page after a start also waits for the browser engine itself. */
    private const val START_MS = 20_000L
    private const val TAP_AFTER_MS = 4_000L
    private const val TAP_EVERY_MS = 2_500L
    private const val MOST_TAPS = 6
    private const val LOOK_EVERY_MS = 500L

    /** Playing this long with a find in hand: the video itself has been asked for by now. */
    private const val SETTLED_MS = 2_500L
    private const val TUBE_MS = 9_000L
    private const val KEEP_MS = 30 * 60 * 1000L
    private const val MISS_MS = 10 * 60 * 1000L
    private const val MOST_ASKED = 10

    /** Smaller than this is a sound effect or the head of a stream. */
    private const val LEAST_BYTES = 100_000L

    private val hits = ConcurrentHashMap<String, Pair<Long, PageMedia>>()
    private val misses = ConcurrentHashMap<String, Long>()
    private val choices = ConcurrentHashMap<String, List<PageMedia>>()

    /** What an earlier [find] got for [url], while its addresses are still likely to work. */
    fun remembered(url: String): PageMedia? =
        hits[url]?.takeIf { (at, _) -> System.currentTimeMillis() - at < KEEP_MS }?.second

    /** The videos of a page none of which was clearly the one, for somebody to pick from. */
    fun choicesOf(url: String): List<PageMedia> = choices[url].orEmpty()

    /**
     * Keeps a picked video for the queue, and returns the link to queue it under. A page can hold
     * several, so the link carries a mark that says which: a later download finds the same one.
     */
    fun keep(pageUrl: String, media: PageMedia): String {
        val url = PageWatchRules.marked(pageUrl, media.source.ifEmpty { media.best.url })
        hits[url] = System.currentTimeMillis() to media.copy(id = ID + Integer.toHexString(url.hashCode()))
        return url
    }

    private val instead = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** [link] was found for a download that failed as [failed], whose card it takes once it is queued. */
    fun replaces(link: String, failed: String) {
        instead[link] = failed
    }

    fun tookPlaceOf(link: String): String? = instead.remove(link)

    /** Whether [id] is a video this route found: its addresses have to come from here again. */
    fun isOurs(id: String) = id.startsWith(ID)

    /** The download failed. Its addresses may simply be too old, so the next try looks again. */
    fun forget(url: String) {
        hits.remove(url)
    }

    /** Somebody tapped Retry: look again, even where nothing was found a moment ago. */
    fun lookAgain(url: String) {
        forget(url)
        misses.remove(url)
    }

    /** Not for a video the site itself says is gone, private or protected: a page changes nothing. */
    fun worthIt(url: String, error: String?): Boolean =
        PAGE_WATCH.getBoolean() &&
            url.startsWith("http", ignoreCase = true) &&
            !PageWatchRules.isYouTubePage(url) &&
            ("Unsupported URL" in error.orEmpty() || !RetryPolicy.isFinal(error)) &&
            System.currentTimeMillis() - (misses[url] ?: 0L) > MISS_MS

    /**
     * Blocks for as long as the page takes, half a minute at most. One page at a time: a browser
     * page is heavy, and ten failed links at once would be ten of them.
     */
    @Synchronized
    fun find(url: String): PageMedia? {
        if (Looper.myLooper() == Looper.getMainLooper()) return null
        remembered(url)?.let { return it }
        val started = SystemClock.elapsedRealtime()
        val media = runCatching {
                val page = Visit(url).run()
                if (page != null) StepLog.on(Id.CHECK)
                page?.let(::choose)
            }
            .onFailure { TrawlLog.w("$TAG: ${it.javaClass.simpleName} ${it.message}") }
            .getOrNull()
        val took = (SystemClock.elapsedRealtime() - started) / 1000
        TrawlLog.i("$TAG: ${if (media == null) "nothing" else "found ${media.variants.size} qualities"} after ${took}s")
        media?.let { m ->
            val tall = m.variants.maxOf { it.height }
            StepLog.ended(if (tall > 0) "${tall}p" else "")
        }
        if (media == null) misses[url] = System.currentTimeMillis()
        else hits[url] = System.currentTimeMillis() to media
        return media
    }

    data class Hint(val url: String, val kind: Kind, val headers: Map<String, String>)

    private class Page(
        val url: String,
        val hints: List<Hint>,
        val embeds: List<String>,
        val player: Player?,
        val title: String,
        val image: String?,
    )

    // ---------------------------------------------------------------- what was found

    private fun choose(page: Page): PageMedia? {
        val wanted = PageWatchRules.markOf(page.url)
        choices.remove(page.url)
        if (wanted == null) {
            page.player?.frame?.takeIf(PageWatchRules::isYouTube)?.let { return media(page, embedded(it, page.url)) }
        }
        val own = page.player?.src?.substringBefore('?')
        val found =
            page.hints
                .sortedWith(
                    compareByDescending<Hint> { it.url.substringBefore('?') == own }
                        .thenByDescending { it.kind == Kind.LIST }
                )
                .take(MOST_ASKED)
                .mapNotNull(::prove)
        if (wanted != null) {
            // Somebody picked this one. If it is gone, another one is not what they asked for.
            val all = found + page.embeds.map { embedded(it.substringBefore('?'), page.url) }
            return all.firstOrNull { PageWatchRules.markFor(it.url) == wanted }?.let { media(page, it) }
        }
        val best = PageWatchRules.sure(found, page.player)
        val several = PageWatchRules.distinct(found)
        // Not one of them is clearly the page's own, so whoever asked for it can say.
        if (best == null && several.size > 1) {
            choices[page.url] = several.map { media(page.url, page.title, page.image, it, it.seconds) }
            TrawlLog.i("$TAG: ${several.size} videos, none clearly the page's own")
            return null
        }
        TrawlLog.i("$TAG: ${page.hints.size} hints, ${found.size} real, ${page.embeds.size} embeds, chose ${best?.kind}")
        return (best ?: page.embeds.firstOrNull()?.let { embedded(it, page.url) })?.let { media(page, it) }
    }

    fun embedded(frame: String, referer: String) =
        Found(
            frame,
            Kind.FILE,
            mapOf("Referer" to referer),
            variants = listOf(PageVariant(EMBED, frame, 0, 0L)),
        )

    /** Asks for what a player asked for, and says what it is. Null when it is not a video. */
    fun prove(hint: Hint): Found? {
        if (hint.kind == Kind.FILE) {
            val (_, size) = DirectFileCdn.verify(hint.url, hint.headers) ?: return null
            if (size in 1 until LEAST_BYTES) return null
            return Found(
                hint.url, hint.kind, hint.headers,
                variants = listOf(PageVariant("pg-source", hint.url, 0, size)),
            )
        }
        val text = PageHttp.text(hint.url, hint.headers) ?: return null
        if (!PageWatchRules.canSave(text)) return null
        val master = PageWatchRules.isMaster(text)
        val timed =
            if (!master) text
            else {
                val child = PageWatchRules.firstChild(text)?.let { join(hint.url, it) }
                val inside = child?.let { PageHttp.text(it, hint.headers) }.orEmpty()
                // The lock and the "still live" mark are only written in there.
                if (inside.isNotEmpty() && !PageWatchRules.canSave(inside)) return null
                inside
            }
        // Some hosts refuse yt-dlp for this one file and nothing else (Dailymotion). It has already
        // been read here, so yt-dlp gets a copy, and only fetches the video itself.
        val source = if (master) saved(hint.url, text) ?: hint.url else hint.url
        return Found(
            hint.url, hint.kind, hint.headers,
            seconds = PageWatchRules.seconds(timed),
            variants = PageWatchRules.variants(text, source),
            master = master || "<MPD" in text,
            parts = if (master) PageWatchRules.parts(text, hint.url) else emptySet(),
        )
    }

    private fun saved(url: String, playlist: String): String? =
        runCatching {
                val folder = File(App.context.cacheDir, "playlists").apply { mkdirs() }
                val old = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
                folder.listFiles().orEmpty().filter { it.lastModified() < old }.forEach { it.delete() }
                val file = File(folder, Integer.toHexString(url.hashCode()) + ".m3u8")
                file.writeText(PageWatchRules.standalone(playlist, url))
                "file://" + file.absolutePath
            }
            .getOrNull()

    private fun join(base: String, ref: String): String? =
        runCatching { URI(base).resolve(ref).toString() }.getOrNull()

    private fun media(page: Page, found: Found): PageMedia =
        media(page.url, page.title, page.image, found, page.player?.seconds ?: found.seconds)

    fun media(url: String, title: String, image: String?, found: Found, seconds: Double): PageMedia {
        val host = DirectFileCdn.hostOf(url).removePrefix("www.")
        return PageMedia(
            id = ID + Integer.toHexString(url.hashCode()),
            // A player from elsewhere knows the video's own name; the page around it may be a list.
            title = if (found.variants.first().label == EMBED) "" else title.replace(Regex("""[/\\:*?"<>|\r\n\t]"""), "_").trim().take(90).ifBlank { host },
            uploader = host,
            thumbnail = image,
            headers = found.headers,
            variants = found.variants,
            durationSeconds = seconds.toInt(),
            source = found.url,
        )
    }

    // ---------------------------------------------------------------- the visit

    private class Visit(private val url: String) {
        /** The page is driven on the main thread, for a download that waits on another. */
        private val task = StepLog.task
        private val main = Handler(Looper.getMainLooper())
        private val done = CountDownLatch(1)
        private val hints = LinkedHashMap<String, Hint>()
        private val embeds = LinkedHashSet<String>()
        private var web: WebView? = null
        private var stage: Stage? = null
        private var agent = ""
        private var player: Player? = null
        private var playingSince = 0L
        private var startedAt = 0L
        private var lastTap = 0L
        private var taps = 0
        private var opened = false
        private var arrived = false
        @Volatile private var guard: PageShield.Guard? = null

        /** The page is showing something else than what was asked for: none of it counts. */
        @Volatile private var lost = false
        private var title = ""
        private var image: String? = null

        fun run(): Page? {
            val script = agentScript()
            StepLog.on(Id.OPEN_PAGE)
            main.post {
                runCatching { open(script) }
                    .onFailure {
                        TrawlLog.i("$TAG: no browser engine - ${it.message}")
                        done.countDown()
                    }
            }
            done.await(LONGEST_MS + START_MS + 5_000L, TimeUnit.MILLISECONDS)
            done.countDown()
            main.post {
                web?.stopLoading()
                web?.loadUrl("about:blank")
                stage?.close()
                web?.destroy()
                web = null
            }
            return synchronized(hints) {
                if (lost || hints.isEmpty() && embeds.isEmpty()) null
                else Page(url, hints.values.toList(), embeds.toList(), player, title, image)
            }
        }

        @SuppressLint("SetJavaScriptEnabled")
        private fun open(script: String) {
            if (BuildConfig.DEBUG) WebView.setWebContentsDebuggingEnabled(true)
            val screen = Stage.open()
            stage = screen
            val view = WebView(screen?.context ?: App.context)
            web = view
            val canMute = WebViewFeature.isFeatureSupported(WebViewFeature.MUTE_AUDIO)
            view.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                // The agent silences every player, but the engine should not be able to make a sound
                // either. Older ones have no mute switch; for them only silent video may start by
                // itself, which is what the agent makes of all of them.
                mediaPlaybackRequiresUserGesture = !canMute
                loadsImagesAutomatically = false
                allowFileAccess = false
                allowContentAccess = false
                // Asked for, then refused below: without it a popup takes over this page.
                setSupportMultipleWindows(true)
                javaScriptCanOpenWindowsAutomatically = false
                // Sites hand an app's web view less than they hand a browser.
                userAgentString = browserAgent(userAgentString)
                agent = userAgentString
            }
            if (canMute) WebViewCompat.setAudioMuted(view, true) else TrawlLog.i("$TAG: no mute switch, silent players only")
            CookieManager.getInstance().setAcceptCookie(true)
            guard = PageShield.Guard(view).apply { attach() }
            guard?.top = PageWatchRules.unmarked(url)
            view.webViewClient = Client(script)
            view.webChromeClient = Quiet
            if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                WebViewCompat.addWebMessageListener(view, "trawlPage", setOf("*")) { _, message, _, _, _ ->
                    message.data?.let(::hear)
                }
            }
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                WebViewCompat.addDocumentStartJavaScript(view, script, setOf("*"))
            }
            if (screen?.show(view) != true) {
                // No screen of its own, so at least a size: a page of none does not start its player.
                val metrics = App.context.resources.displayMetrics
                val w = metrics.widthPixels.coerceAtMost(metrics.heightPixels)
                val h = metrics.heightPixels.coerceAtLeast(metrics.widthPixels)
                view.measure(
                    View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY),
                )
                view.layout(0, 0, w, h)
                TrawlLog.i("$TAG: no private screen, the page is not drawn")
            }
            view.onResume()
            startedAt = SystemClock.elapsedRealtime()
            view.loadUrl(PageWatchRules.unmarked(url))
            main.postDelayed(look, LOOK_EVERY_MS)
        }

        /** One frame's largest player. A page can say anything here, so it is only ever a hint. */
        private fun hear(message: String) {
            val m = JsonWalk.parse(message) ?: return
            if (m["lost"].text == "true") {
                TrawlLog.i("$TAG: the page went on to another video")
                lost = true
                done.countDown()
                return
            }
            when (m["did"].text) {
                "clear" -> StepLog.on(Id.CLEAR_PAGE, task = task)
                "press" -> if (playingSince == 0L) StepLog.on(Id.PRESS_PLAY, task = task)
            }
            if (m["src"] == null) return
            val heard =
                Player(
                    src = m["src"].text.orEmpty(),
                    seconds = m["seconds"].text?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 } ?: 0.0,
                    area = m["area"].text?.toDoubleOrNull() ?: 0.0,
                    frame = m["href"].text.orEmpty(),
                )
            val known = player
            if (known == null || heard.area >= known.area || heard.frame == known.frame) player = heard
            if ((m["playing"].text?.toDoubleOrNull() ?: 0.0) > 0) {
                if (playingSince == 0L) {
                    playingSince = SystemClock.elapsedRealtime()
                    StepLog.on(Id.FOUND, task = task)
                }
            }
        }

        private val look =
            object : Runnable {
                override fun run() {
                    val view = web ?: return
                    if (done.count == 0L) return
                    val now = SystemClock.elapsedRealtime()
                    val got = synchronized(hints) { hints.isNotEmpty() || embeds.isNotEmpty() }
                    // YouTube's address is all there is to wait for, once no other player shows up.
                    val tube =
                        synchronized(hints) { embeds.any(PageWatchRules::isYouTube) } &&
                            (player?.frame?.let(PageWatchRules::isYouTube) ?: (now - startedAt > TUBE_MS))
                    val settled = tube || got && playingSince > 0 && now - playingSince > SETTLED_MS
                    val limit = if (arrived) LONGEST_MS else START_MS
                    if (settled || now - startedAt > limit) return finish(view)
                    if (
                        playingSince == 0L &&
                            taps < MOST_TAPS &&
                            now - startedAt > TAP_AFTER_MS &&
                            now - lastTap > TAP_EVERY_MS
                    ) {
                        lastTap = now
                        view.evaluateJavascript("JSON.stringify(window.__trawl?__trawl.spots():[])", ::tap)
                    }
                    main.postDelayed(this, LOOK_EVERY_MS)
                }
            }

        private fun finish(view: WebView) {
            view.evaluateJavascript("JSON.stringify(window.__trawl?__trawl.about():{})") { answer ->
                val about = unquote(answer)?.let(JsonWalk::parse)
                title = about["title"].text ?: view.title.orEmpty()
                image = about["image"].text?.takeIf { it.startsWith("http") }
                done.countDown()
            }
            // A page too busy to answer has still made its requests.
            main.postDelayed({ done.countDown() }, 1_500L)
        }

        /** evaluateJavascript hands a string back as JSON, so this one is JSON inside JSON. */
        private fun unquote(answer: String?): String? =
            answer?.takeIf { it.startsWith("\"") }?.let { JsonWalk.parse(it).text }

        /** A real touch: many players only start for one. */
        private fun tap(answer: String?) {
            val view = web ?: return
            // Shares of the page's width and height, so that its own idea of a pixel does not matter.
            Regex("""\[([\d.]+),([\d.]+)]""").findAll(unquote(answer).orEmpty()).take(2).forEachIndexed { i, m ->
                taps++
                if (playingSince == 0L) StepLog.on(Id.PRESS_PLAY, task = task)
                val x = (m.groupValues[1].toFloatOrNull() ?: return@forEachIndexed) * view.width
                val y = (m.groupValues[2].toFloatOrNull() ?: return@forEachIndexed) * view.height
                main.postDelayed({ if (web != null) touch(view, x, y) }, i * 800L)
            }
        }

        private fun touch(view: View, x: Float, y: Float) {
            val at = SystemClock.uptimeMillis()
            for ((action, delay) in listOf(MotionEvent.ACTION_DOWN to 0L, MotionEvent.ACTION_UP to 60L)) {
                val event = MotionEvent.obtain(at, at + delay, action, x, y, 0)
                view.dispatchTouchEvent(event)
                event.recycle()
            }
        }

        private inner class Client(private val script: String) : WebViewClient() {
            // Called on the engine's own thread.
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val asked = request.url.toString()
                // Refused like a dead server: an empty "yes" leaves some players waiting for ever.
                if (PageWatchRules.isAd(asked)) return refused()
                if (PageWatchRules.isEmbed(asked)) synchronized(hints) { embeds += asked }
                val sent = request.requestHeaders.orEmpty()
                val kind = if (request.isForMainFrame) null else PageWatchRules.kindOf(asked, sent)
                if (kind != null) {
                    val key = asked.substringBefore('?')
                    synchronized(hints) {
                        if (key !in hints) hints[key] = Hint(asked, kind, headersFor(asked, sent, agent, url))
                    }
                    // A video is never refused by a list: it is proven afterwards, or not taken.
                    return null
                }
                return guard?.judge(request)
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val to = request.url
                if (to.scheme != "http" && to.scheme != "https") return true
                // A share link may still be on its way to the page. After that, leaving it is an ad.
                return request.isForMainFrame && opened && !request.isRedirect && !sameSite(to)
            }

            override fun onPageStarted(view: WebView, started: String, favicon: Bitmap?) {
                guard?.top = started
                if (!arrived) {
                    arrived = true
                    startedAt = SystemClock.elapsedRealtime()
                }
                if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT))
                    view.evaluateJavascript(script, null)
            }

            override fun onPageFinished(view: WebView, finished: String) {
                opened = true
            }

            private fun sameSite(to: Uri): Boolean {
                val here = web?.url?.let { DirectFileCdn.hostOf(it) }.orEmpty()
                fun site(host: String) = host.split('.').takeLast(2).joinToString(".")
                return site(here) == site(to.host.orEmpty().lowercase())
            }
        }

    }

    fun browserAgent(default: String): String =
        default.replace("; wv", "").replace(Regex("""Version/\S+ """), "")

    /** Like a dead server. */
    fun refused() =
        WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))

    /** What it takes to be let in again: who asked, from where, and the cookies that go with it. */
    fun headersFor(asked: String, sent: Map<String, String>, agent: String, page: String): Map<String, String> =
        buildMap {
            put("User-Agent", agent)
            put("Referer", sent.entries.firstOrNull { it.key.equals("Referer", true) }?.value ?: page)
            sent.entries.firstOrNull { it.key.equals("Origin", true) }?.let { put("Origin", it.value) }
            CookieManager.getInstance().getCookie(asked)?.takeIf { it.isNotBlank() }?.let { put("Cookie", it) }
        }

    /** While developing, a copy pushed to the phone goes first, so a change needs no new build. */
    fun agentScript(): String {
        if (BuildConfig.DEBUG) {
            val pushed = File(App.context.getExternalFilesDir(null), "page_agent.js")
            if (pushed.isFile) return pushed.readText()
        }
        return App.context.assets.open("page_agent.js").bufferedReader().use { it.readText() }
    }

    /**
     * A screen of the page's own, that nobody sees.
     *
     * A page on no screen is never drawn, and the engine tells it that nothing in it is visible.
     * Players that load once scrolled to then never load, and no script can fake that for a frame
     * from another site. A private virtual display makes it true: the page is on a screen, and what
     * is drawn there is thrown away.
     */
    private class Stage(
        private val pixels: ImageReader,
        private val display: VirtualDisplay,
        private val window: Presentation,
    ) {
        val context: Context
            get() = window.context

        fun show(view: View): Boolean =
            runCatching {
                    window.setContentView(view)
                    window.show()
                    true
                }
                .onFailure { TrawlLog.w("$TAG: private screen refused - ${it.message}") }
                .getOrDefault(false)

        fun close() {
            runCatching { window.dismiss() }
            runCatching { display.release() }
            runCatching { pixels.close() }
        }

        companion object {
            fun open(): Stage? =
                runCatching {
                        val app = App.context
                        // The phone's own size and density. The engine reads the density of the
                        // real screen now and then, and a page laid out for another one came out
                        // half as wide.
                        val metrics = app.resources.displayMetrics
                        val width = minOf(metrics.widthPixels, metrics.heightPixels)
                        val height = maxOf(metrics.widthPixels, metrics.heightPixels)
                        val pixels = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
                        // Emptied as it fills, or drawing stops after the second frame.
                        pixels.setOnImageAvailableListener(
                            { runCatching { it.acquireLatestImage()?.close() } },
                            Handler(Looper.getMainLooper()),
                        )
                        val display =
                            app.getSystemService(DisplayManager::class.java)
                                .createVirtualDisplay("trawl-page", width, height, metrics.densityDpi, pixels.surface, 0)
                        val window = Presentation(app, display.display)
                        // It must never take the keyboard or the back button from what is in use.
                        window.window?.addFlags(
                            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                                WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
                        )
                        Stage(pixels, display, window)
                    }
                    .onFailure { TrawlLog.w("$TAG: no private screen - ${it.message}") }
                    .getOrNull()
        }
    }

    /** Answers no to everything a page can put on the screen, since nobody sees that screen. */
    private object Quiet : WebChromeClient() {
        override fun onCreateWindow(v: WebView, dialog: Boolean, gesture: Boolean, result: android.os.Message) = false

        override fun onJsAlert(v: WebView, url: String, message: String, result: JsResult): Boolean {
            result.cancel()
            return true
        }

        override fun onJsConfirm(v: WebView, url: String, message: String, result: JsResult): Boolean {
            result.cancel()
            return true
        }

        override fun onJsBeforeUnload(v: WebView, url: String, message: String, result: JsResult): Boolean {
            result.confirm()
            return true
        }
    }
}
