package com.junkfood.seal.util

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import com.junkfood.seal.App
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Newgrounds' browser check, run in the phone's own browser engine. No account.
 *
 * Since late 2026 every Newgrounds address answers a small check page first, which a browser works
 * through by itself in a few seconds and then holds a visitor session for about two hours. Trawl
 * opens the page the way any browser would, off screen, and reads with that session afterwards.
 */
internal object NewgroundsPass {
    private const val HOME = "https://www.newgrounds.com/"
    private const val CHECK_TITLE = "NG Guard"
    private const val SESSION = "newgrounds_session"
    private const val LIFE_MS = 90 * 60 * 1000L
    private const val RETRY_MS = 60 * 1000L
    private const val WAIT_SECONDS = 45L
    private const val LOOK_EVERY_MS = 700L

    private var got: Pair<Long, String>? = null
    private var failedAt = 0L

    /**
     * The visitor session as a Cookie header, or null when the check did not finish.
     *
     * Blocks for as long as the check takes, so never on the main thread. One check at a time: ten
     * links shared together wait for the same one.
     */
    @Synchronized
    fun cookies(): String? {
        if (Looper.myLooper() == Looper.getMainLooper()) return got?.second
        val now = System.currentTimeMillis()
        got?.let { (at, value) -> if (now - at < LIFE_MS) return value }
        if (now - failedAt < RETRY_MS) return null
        val value = runCheck()
        if (value == null) failedAt = System.currentTimeMillis()
        got = value?.let { System.currentTimeMillis() to it }
        TrawlLog.i("NewgroundsPass: " + if (value == null) "check did not finish" else "passed")
        return value
    }

    /** The session was refused: the next [cookies] runs the check again. */
    @Synchronized
    fun expire() {
        got = null
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun runCheck(): String? {
        val done = CountDownLatch(1)
        val main = Handler(Looper.getMainLooper())
        var view: WebView? = null
        var result: String? = null
        main.post {
            runCatching {
                    val web = WebView(App.context)
                    view = web
                    web.settings.javaScriptEnabled = true
                    web.settings.domStorageEnabled = true
                    web.settings.loadsImagesAutomatically = false
                    web.webViewClient = WebViewClient()
                    CookieManager.getInstance().setAcceptCookie(true)
                    // Never attached to a window, so it is given a size by hand: a page of no size
                    // is treated as hidden and its scripts are slowed down.
                    val w = View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY)
                    val h = View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY)
                    web.measure(w, h)
                    web.layout(0, 0, 1080, 1920)
                    web.onResume()
                    web.loadUrl(HOME)
                    val look =
                        object : Runnable {
                            override fun run() {
                                if (done.count == 0L) return
                                val cookies = CookieManager.getInstance().getCookie(HOME).orEmpty()
                                val title = web.title.orEmpty()
                                if (SESSION in cookies && title.isNotBlank() && title != CHECK_TITLE) {
                                    result = cookies
                                    done.countDown()
                                } else main.postDelayed(this, LOOK_EVERY_MS)
                            }
                        }
                    main.postDelayed(look, LOOK_EVERY_MS)
                }
                .onFailure {
                    TrawlLog.i("NewgroundsPass: no browser engine - ${it.message}")
                    done.countDown()
                }
        }
        done.await(WAIT_SECONDS, TimeUnit.SECONDS)
        done.countDown()
        main.post {
            view?.stopLoading()
            view?.destroy()
        }
        return result
    }
}
