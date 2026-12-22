package com.junkfood.seal.util

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.

import android.webkit.WebResourceRequest
import android.webkit.WebView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.junkfood.seal.util.PageWatchRules.Found
import com.junkfood.seal.util.PageWatchRules.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Listens to a page somebody has open, and lists the videos it plays as they turn up.
 *
 * The same ears as [PageWatch], without the hands: here the person drives.
 */
internal class PageCatch(private val scope: CoroutineScope) {
    /** Every video so far, the one that is playing first. */
    var videos by mutableStateOf<List<PageMedia>>(emptyList())
        private set

    private val asked = HashSet<String>()
    private val found = ArrayList<Found>()
    private val asking = Semaphore(3)
    private var player: Player? = null
    private var page = ""
    private var agent = ""
    private var title = ""
    private var image: String? = null

    /** Before the first page loads: the script has to be there before the page's own. */
    fun listenTo(view: WebView) {
        agent = view.settings.userAgentString
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(view, "trawlPage", setOf("*")) { _, message, _, _, _ ->
                message.data?.let(::hear)
            }
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(view, SCRIPT, setOf("*"))
        }
    }

    /**
     * Another page: what the last one played is not on it. A site that only [rewrote] its own address
     * is still on the same page unless the video changed, and its player will not ask again.
     */
    fun opened(url: String, rewrote: Boolean = false) {
        synchronized(this) {
            val now = url.substringBefore('#')
            if (now == page) return
            val same = rewrote && PageWatchRules.sameVideo(page, now)
            page = now
            if (same) return
            asked.clear()
            found.clear()
            player = null
            title = ""
            image = null
            // Nothing its player asks for can be used, but the page itself is enough for yt-dlp.
            if (PageWatchRules.isYouTubeVideo(now)) found += PageWatch.embedded(now, now)
        }
        show()
    }

    fun named(view: WebView) {
        title = view.title.orEmpty()
        view.evaluateJavascript("JSON.stringify(window.__trawl?__trawl.about():{})") { answer ->
            val about = JsonWalk.parse(JsonWalk.parse(answer.orEmpty()).text.orEmpty())
            about["title"].text?.let { title = it }
            image = about["image"].text?.takeIf { it.startsWith("http") }
            show()
        }
    }

    /** Called on the engine's own thread, for every request the page makes. */
    fun hear(request: WebResourceRequest) {
        if (request.isForMainFrame) return
        val url = request.url.toString()
        val sent = request.requestHeaders.orEmpty()
        val from: String
        synchronized(this) {
            from = page
            val kind = PageWatchRules.kindOf(url, sent)
            val tube = PageWatchRules.isYouTube(url)
            if (kind == null && !tube || from.isEmpty() || !asked.add(url.substringBefore('?'))) return
            if (tube) {
                // Its frame is only the player; the address without the page's wishes is the video.
                found += PageWatch.embedded(url.substringBefore('?'), from)
                scope.launch { show() }
                return
            }
            val hint = PageWatch.Hint(url, kind!!, PageWatch.headersFor(url, sent, agent, from))
            scope.launch(Dispatchers.IO) {
                val media = asking.withPermit { runCatching { PageWatch.prove(hint) }.getOrNull() }
                if (media != null) {
                    synchronized(this@PageCatch) {
                        if (PageWatchRules.sameVideo(page, from)) found += media
                    }
                    launch(Dispatchers.Main) { show() }
                }
            }
        }
    }

    private fun hear(message: String) {
        val m = JsonWalk.parse(message) ?: return
        if (m["src"] == null || (m["playing"].text?.toDoubleOrNull() ?: 0.0) <= 0) return
        val seconds = m["seconds"].text?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 } ?: 0.0
        val now = Player(m["src"].text.orEmpty(), seconds, 1.0, m["href"].text.orEmpty())
        if (now == player) return
        player = now
        show()
    }

    private fun show() {
        val (all, playing) = synchronized(this) { found.toList() to player }
        val each = PageWatchRules.distinct(all)
        val best = PageWatchRules.pick(all, playing)
        val ordered = listOfNotNull(best) + each.filter { it.url != best?.url }
        videos =
            ordered.map {
                val seconds = if (it == best && playing != null && playing.seconds > 0) playing.seconds else it.seconds
                val media = PageWatch.media(page, title, image, it, seconds)
                // On YouTube's own page the page's name is the video's.
                if (PageWatchRules.isYouTubeVideo(it.url)) media.copy(title = title) else media
            }
    }

    private companion object {
        val SCRIPT by lazy { "window.__trawlWatch = true;\n" + PageWatch.agentScript() }
    }
}
