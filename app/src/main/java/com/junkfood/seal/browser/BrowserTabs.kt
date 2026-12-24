package com.junkfood.seal.browser

// NEW FILE (Trawl project, 2026-12-23). Not inherited from upstream.

import android.annotation.SuppressLint
import android.content.Context
import android.content.MutableContextWrapper
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Message
import android.os.SystemClock
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.junkfood.seal.App
import com.junkfood.seal.App.Companion.applicationScope
import com.junkfood.seal.R
import com.junkfood.seal.database.ExtrasDb
import com.junkfood.seal.database.PageVisit
import com.junkfood.seal.util.BROWSER_TABS
import com.junkfood.seal.util.PageCatch
import com.junkfood.seal.util.PageShield
import com.junkfood.seal.util.PageWatch
import com.junkfood.seal.util.PageWatchRules
import com.junkfood.seal.util.PreferenceUtil.getString
import com.junkfood.seal.util.PreferenceUtil.updateString
import com.junkfood.seal.util.ShieldRules
import com.junkfood.seal.util.makeToast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** The open pages. They live as long as the app does, so a recording goes on while another screen is up. */
object BrowserTabs {
    const val MOST = 8
    private const val MOST_VISITS = 500

    val all = mutableStateListOf<BrowserTab>()
    var current by mutableStateOf<BrowserTab?>(null)
        private set

    private var next = 1

    /** What sites are told this browser is. */
    val agent: String by lazy { PageWatch.browserAgent(WebSettings.getDefaultUserAgent(App.context)) }

    fun of(id: Int) = all.firstOrNull { it.id == id }

    /** Null when there is no room: [MOST] is a cap on purpose, this is not a browser to live in. */
    fun open(url: String = "", replacing: String? = null): BrowserTab? {
        all.firstOrNull { it.url.isEmpty() && it.web == null }?.let { empty ->
            empty.replacing = replacing
            show(empty.id)
            if (url.isNotEmpty()) empty.go(url)
            return empty
        }
        if (all.size >= MOST) {
            App.context.makeToast(App.context.getString(R.string.browser_tabs_full, MOST))
            return null
        }
        val tab = BrowserTab(next++).apply { this.replacing = replacing }
        all += tab
        show(tab.id)
        if (url.isNotEmpty()) tab.go(url)
        return tab
    }

    /** The page of a download, in the tab that already shows it when there is one. */
    fun openFor(link: String) {
        val page = PageWatchRules.unmarked(link)
        val there = all.firstOrNull { it.url == page }
        if (there == null) open(page, replacing = link)
        else {
            there.replacing = link
            show(there.id)
        }
    }

    fun show(id: Int) {
        val tab = of(id) ?: return
        current?.takeIf { it != tab }?.leave()
        current = tab
        tab.enter()
        RedDotHost.tabIs(tab, true)
        remember()
    }

    fun close(tab: BrowserTab) {
        val at = all.indexOf(tab)
        all.remove(tab)
        tab.end()
        if (current == tab) {
            current = null
            all.getOrNull(at.coerceAtMost(all.lastIndex))?.let { show(it.id) }
        }
        remember()
    }

    /**
     * A window a page asked for. It is a tab from the start, only not shown yet, so the page that opened
     * it can still talk to it: a "Continue with..." sign-in is lost otherwise. [fine] judges where it goes.
     */
    internal fun window(from: BrowserTab, fine: (String) -> Boolean): WebView? {
        if (all.size >= MOST) {
            App.context.makeToast(App.context.getString(R.string.browser_tabs_full, MOST))
            return null
        }
        val tab = BrowserTab(next++)
        return tab.hold(from) { to ->
            if (to.startsWith("http") && fine(to) && all.size < MOST) {
                all += tab
                show(tab.id)
                true
            } else false
        }
    }

    fun mute(id: Int, on: Boolean) {
        of(id)?.mute(on)
    }

    /** The tabs of the last run, loaded only when they are looked at. */
    fun restore() {
        if (all.isNotEmpty()) return
        BROWSER_TABS.getString().lineSequence().filter { it.startsWith("http") }.take(MOST).forEach {
            all += BrowserTab(next++).apply { waiting = it; url = it; title = ShieldRules.site(it) }
        }
        all.lastOrNull()?.let { show(it.id) } ?: open()
    }

    internal fun remember() = BROWSER_TABS.updateString(all.map { it.url }.filter { it.startsWith("http") }.joinToString("\n"))

    fun visited(url: String, title: String) {
        if (!url.startsWith("http")) return
        applicationScope.launch(Dispatchers.IO) {
            ExtrasDb.dao.visit(PageVisit(url, title.ifBlank { ShieldRules.site(url) }, System.currentTimeMillis()))
            ExtrasDb.dao.trimVisits(MOST_VISITS)
        }
    }

    fun clear(signIns: Boolean, history: Boolean, cache: Boolean) {
        if (signIns) {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
            // RedDot's own pages keep unfinished recordings in theirs, so only the sites' goes.
            WebStorage.getInstance().getOrigins { origins ->
                origins.orEmpty().keys.map { it.toString() }.filter { !it.startsWith(RedDotHost.ORIGIN) }
                    .forEach { WebStorage.getInstance().deleteOrigin(it) }
            }
        }
        if (history) applicationScope.launch(Dispatchers.IO) { ExtrasDb.dao.clearVisits() }
        if (cache) (all.firstNotNullOfOrNull { it.web } ?: WebView(App.context)).clearCache(true)
    }
}

/** One page of the browser. Without a [web] it is the start page, or a tab not looked at yet. */
class BrowserTab(val id: Int) {
    var url by mutableStateOf("")
    var title by mutableStateOf("")
    var progress by mutableIntStateOf(0)
    var web by mutableStateOf<WebView?>(null)
        private set
    var canBack by mutableStateOf(false)
        private set
    var canForward by mutableStateOf(false)
        private set
    var picture by mutableStateOf<Bitmap?>(null)
        private set
    var desktop by mutableStateOf(false)
        private set
    internal var catch by mutableStateOf<PageCatch?>(null)
        private set
    internal var guard by mutableStateOf<PageShield.Guard?>(null)
        private set

    /** The failed download this page was opened for: a video taken from it takes that one's place. */
    var replacing: String? = null
    internal var waiting: String? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var windowAt = 0L

    /** A page's own drop-down lists need the screen they are shown on, and pages outlive screens. */
    private val place = MutableContextWrapper(App.context)

    fun shownIn(context: Context?) {
        place.baseContext = context ?: App.context
    }

    fun go(to: String) {
        val link = PageWatchRules.unmarked(to)
        url = link
        waiting = null
        val view = web ?: make(place).also { web = it }
        guard?.top = link
        view.loadUrl(link)
    }

    /** The tab whose page opened this one, and what is asked before it is shown. */
    private var opener: BrowserTab? = null
    private var judge: ((String) -> Boolean)? = null

    internal fun hold(from: BrowserTab, fine: (String) -> Boolean): WebView {
        opener = from
        judge = fine
        return make(place).also {
            web = it
            // One that never goes anywhere is not kept for ever.
            it.postDelayed({ if (judge != null) end() }, 20_000)
        }
    }

    internal fun enter() {
        waiting?.let(::go)
        web?.onResume()
    }

    internal fun leave() {
        snap()
        // Still drawing and playing: something may be recording in it. Its own timers slow down.
    }

    /** For the tab list. */
    fun snap() {
        val view = web ?: return
        if (view.width <= 0) return
        runCatching {
            val scale = 360f / view.width
            val shot = Bitmap.createBitmap(360, (view.height * scale).toInt().coerceIn(1, 640), Bitmap.Config.RGB_565)
            Canvas(shot).apply { scale(scale, scale); translate(-view.scrollX.toFloat(), -view.scrollY.toFloat()) }.let(view::draw)
            picture = shot
        }
    }

    fun back(): Boolean = web?.takeIf { it.canGoBack() }?.goBack() != null

    fun forward() = web?.goForward()

    fun mute(on: Boolean) {
        web?.evaluateJavascript("document.querySelectorAll('video,audio').forEach(v => { v.muted = $on; })", null)
    }

    fun asDesktop(on: Boolean) {
        desktop = on
        val view = web ?: return
        view.settings.userAgentString = if (on) DESKTOP else BrowserTabs.agent
        ChromeLike.brand(view, mobile = !on)
        view.settings.useWideViewPort = true
        view.settings.loadWithOverviewMode = on
        view.reload()
    }

    internal fun end() {
        scope.cancel()
        RedDotHost.tabGone(id)
        CookieManager.getInstance().flush()
        web?.run {
            stopLoading()
            (parent as? ViewGroup)?.removeView(this)
            destroy()
        }
        web = null
    }

    private fun moved(now: String) {
        url = now
        guard?.top = now
        web?.let {
            canBack = it.canGoBack()
            canForward = it.canGoForward()
        }
        RedDotHost.tabIs(this, BrowserTabs.current == this)
        BrowserTabs.remember()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun make(context: Context): WebView =
        WebView(context).apply {
            // Else a page as tall as its view is asked for its height, and answers 0.
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                builtInZoomControls = true
                displayZoomControls = false
                useWideViewPort = true
                setSupportMultipleWindows(true)
                javaScriptCanOpenWindowsAutomatically = false
                userAgentString = BrowserTabs.agent
            }
            CookieManager.getInstance().setAcceptCookie(true)
            // A cookie notice or a sign-in is often a frame from elsewhere, and its answer has to last.
            // The shield still stops the trackers among them.
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            ChromeLike.attach(this)
            guard = PageShield.Guard(this).apply { attach() }
            catch = PageCatch(scope).also { it.listenTo(this) }
            // Named in full: in here a bare `id` is the view's own, and every page would answer for tab -1.
            RedDotHost.attach(this, this@BrowserTab.id)
            webViewClient = Pages()
            webChromeClient = Chrome()
        }

    private inner class Pages : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            guard?.judge(request)?.let { return it }
            catch?.hear(request)
            RedDotHost.heard(id, url, request)
            return null
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (request.url.scheme != "http" && request.url.scheme != "https") return true
            val to = request.url.toString()
            if (!request.isForMainFrame) return false
            val shield = guard ?: return false
            // The trick of opening the page anew and sending this one to an ad.
            val trap = SystemClock.elapsedRealtime() - windowAt < 2_000
            if (ShieldRules.site(to) != ShieldRules.site(url) && shield.stops(to, trap)) {
                App.context.makeToast(R.string.page_ad_stopped)
                return true
            }
            val clean = shield.cleaned(to)
            if (clean == to || request.isRedirect) return false
            view.loadUrl(clean)
            return true
        }

        override fun onPageStarted(view: WebView, started: String, favicon: Bitmap?) {
            judge?.let { ask ->
                if (started == "about:blank") return
                judge = null
                if (!ask(started)) {
                    view.stopLoading()
                    view.post { end() }
                    return
                }
            }
            title = ShieldRules.site(started)
            guard?.opened()
            moved(started)
            catch?.opened(started)
        }

        override fun doUpdateVisitedHistory(view: WebView, now: String, reload: Boolean) {
            // A site that swaps the video without loading a new page.
            moved(now)
            catch?.opened(now, rewrote = true)
            if (!reload) BrowserTabs.visited(now, view.title.orEmpty())
        }

        override fun onPageFinished(view: WebView, finished: String) {
            catch?.named(view)
            RedDotHost.loaded(this@BrowserTab)
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onProgressChanged(view: WebView, now: Int) {
            progress = now
        }

        override fun onReceivedTitle(view: WebView, name: String?) {
            title = name.orEmpty().ifBlank { ShieldRules.site(url) }
            catch?.named(view)
            RedDotHost.tabIs(this@BrowserTab, BrowserTabs.current == this@BrowserTab)
            val at = url
            applicationScope.launch(Dispatchers.IO) { ExtrasDb.dao.name(at, title) }
        }

        override fun onCreateWindow(view: WebView, isDialog: Boolean, byTap: Boolean, result: Message): Boolean {
            if (!byTap) return false
            windowAt = SystemClock.elapsedRealtime()
            // It only says where it wants to go once it has a window, so it gets one nobody sees yet.
            val window =
                BrowserTabs.window(this@BrowserTab) { to ->
                    val stop = guard?.let { it.on && ShieldRules.site(to) != ShieldRules.site(url) && !ShieldRules.isTrustedWindow(to) } ?: false
                    if (stop) App.context.makeToast(R.string.page_ad_stopped)
                    !stop
                } ?: return false
            (result.obj as WebView.WebViewTransport).webView = window
            result.sendToTarget()
            return true
        }

        /** A sign-in window that is done goes back to the page it was for. */
        override fun onCloseWindow(window: WebView) {
            val back = opener ?: return
            // Not from inside its own call: closing it takes the page down.
            window.post {
                BrowserTabs.close(this@BrowserTab)
                BrowserTabs.show(back.id)
            }
        }
    }

    private companion object {
        const val DESKTOP =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}
