package com.junkfood.seal.util

// NEW FILE (Trawl project, 2026-08-25). Not inherited from upstream.
//
// Three more direct resolvers, all of the same shape: fetch one public page or JSON endpoint,
// pull the progressive MP4s out of it, hand the URLs and the headers that make them work to
// yt-dlp. Where TikTok needed a cookie jar and X needed a derived token, these need nothing but
// the right request headers -- which is exactly why they were worth doing.
//
// EVERY CLAIM BELOW WAS MEASURED on 2026-08-25 against real public URLs, including the failure
// modes. The probes are in tools/. Nothing here is inherited from a summary.
//
// WHAT EACH ONE NEEDS, AND WHY IT IS NOT OBVIOUS
//
//   Newgrounds  `X-Requested-With: XMLHttpRequest` on /portal/video/{id}. Without that header the
//               same endpoint answers 403 with an age-gate page. With it, 200 and three quality
//               tiers -- ON AN AGE-RESTRICTED VIDEO, which is the interesting part: the gate is on
//               the HTML page, not on the media endpoint.
//
//   Facebook    A DESKTOP user agent and `Accept: text/html`. A mobile UA gets a flat 400 on every
//               attempt, and `Accept: */*` returns a page with the media keys missing -- which
//               cost a probe round, because it looks exactly like the resolver having broken.
//               /reel/<id> also 400s, so a reel URL has to be rewritten to watch/?v=<id>.
//
//   PornHub     html.unescape, and nothing else. This is the whole reason the earlier attempt
//               failed: the URLs are written into the page HTML-ESCAPED, so every `&` is `&amp;`.
//               Used verbatim the CDN answers 470; unescaped the same URL answers 206 video/mp4.
//               The signed URL also carries the requesting IP, so it works from the device that
//               resolved it and nowhere else -- resolve and download together, never share.
//
// All three return null for every failure, which means "hand it to yt-dlp and carry on".
//
// 2026-12-22: Newgrounds put a browser check in front of every request, so its route only answers
// once the person has opened Newgrounds in Trawl's login page. PornHub is registered. The person's
// own cookies reach every resolver here. The registry moved to DirectResolvers.

import com.junkfood.seal.util.PreferenceUtil.getBoolean
import java.util.concurrent.TimeUnit
import kotlinx.serialization.Serializable
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * One playable rendition.
 *
 * [selector] is a yt-dlp `-f` value, for a site whose [url] is a streaming playlist holding every
 * height at once (Reddit, a Twitch VOD). Empty for a plain file or a playlist of one height.
 */
data class PageVariant(
    val label: String,
    val url: String,
    val height: Int,
    val sizeBytes: Long,
    val selector: String = "",
)

/** One picture or clip of a post that carries several: a carousel, a slideshow, an album. */
@Serializable
data class PostItem(
    val url: String,
    val isVideo: Boolean,
    val thumbnail: String? = null,
    /** Its place in the post, from 1. 0 when nobody said. */
    val number: Int = 0,
)

/** What a page resolver hands back. Deliberately the same shape for all three. */
data class PageMedia(
    val id: String,
    val title: String,
    val uploader: String,
    val thumbnail: String?,
    val headers: Map<String, String>,
    val variants: List<PageVariant>,
    /** Every picture and clip, in the post's order. Empty for an ordinary single video. */
    val items: List<PostItem> = emptyList(),
    /** The song behind a slideshow. */
    val music: String? = null,
    val durationSeconds: Int = 0,
    /** The address it was found at, where [variants] may point at a copy of its playlist. */
    val source: String = "",
) {
    val best: PageVariant
        get() = variants.maxByOrNull { it.height } ?: variants.first()

    fun byFormatId(id: String?): PageVariant? =
        id?.takeIf { it.isNotBlank() }?.let { wanted -> variants.firstOrNull { it.label == wanted } }

    fun toFormats(): List<Format> =
        // Best first, whatever order the site listed them in: the format sheet and the saved
        // presets both read position 0 as the best.
        variants.sortedByDescending { it.height }.map { v ->
            Format(
                formatId = v.label,
                formatNote = if (v.height > 0) "${v.height}p" else null,
                ext = "mp4",
                // Stated, never left null: DownloadUtil reads a null vcodec as "audio only", which
                // is how direct downloads used to arrive as m4a files.
                vcodec = "h264",
                acodec = "mp4a.40.2",
                url = v.url,
                height = v.height.takeIf { it > 0 }?.toDouble(),
                fileSize = v.sizeBytes.takeIf { it > 0 }?.toDouble(),
                fileSizeApprox = v.sizeBytes.takeIf { it > 0 }?.toDouble(),
            )
        }
}

internal const val DESKTOP_UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

/** What a browser sends when a person opens a link. Instagram only fills its page in for this. */
internal val NAVIGATION =
    mapOf(
        "User-Agent" to DESKTOP_UA,
        "Accept" to "text/html,application/xhtml+xml,*/*;q=0.8",
        "Accept-Language" to "en-US,en;q=0.9",
        "Sec-Fetch-Mode" to "navigate",
        "Sec-Fetch-Dest" to "document",
        "Sec-Fetch-Site" to "none",
        "Upgrade-Insecure-Requests" to "1",
    )

/**
 * A chat app fetching a link preview. Some sites refuse a client that claims to be a browser and
 * does not connect like one, and serve previews to anybody.
 */
internal val PREVIEW =
    mapOf("User-Agent" to "Mozilla/5.0 (compatible; Discordbot/2.0; +https://discordapp.com)")

internal object PageHttp {
    /** Why the last request on this thread failed, for the trace. */
    val lastFailure = ThreadLocal<String?>()

    /** How a reason starts when the request never got an answer. */
    const val UNREACHED = "could not reach"

    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    /** Body as text, or null. Never throws: a resolver that throws cannot fall back. */
    fun text(url: String, headers: Map<String, String>): String? =
        runCatching {
                val b = Request.Builder().url(url)
                headers.forEach { (k, v) -> b.header(k, v) }
                signIn(b, url, headers)
                client.newCall(b.build()).execute().use { r ->
                    if (r.isSuccessful) r.body?.string()
                    else {
                        TrawlLog.i("PageHttp: ${r.request.url.host} answered HTTP ${r.code}")
                        lastFailure.set("${r.request.url.host} answered ${r.code}")
                        null
                    }
                }
            }
            .onFailure { lastFailure.set("$UNREACHED ${url.substringAfter("://").substringBefore('/')}: ${it.javaClass.simpleName}") }
            .getOrNull()

    /** POSTs a JSON body, for the sites whose public API is a query endpoint. */
    fun postJson(url: String, body: String, headers: Map<String, String>): String? =
        runCatching {
                val b =
                    Request.Builder().url(url).post(body.toRequestBody("application/json".toMediaType()))
                headers.forEach { (k, v) -> b.header(k, v) }
                client.newCall(b.build()).execute().use { r ->
                    if (r.isSuccessful) r.body?.string()
                    else {
                        lastFailure.set("${r.request.url.host} answered ${r.code}")
                        null
                    }
                }
            }
            .onFailure { lastFailure.set("$UNREACHED ${url.substringAfter("://").substringBefore('/')}: ${it.javaClass.simpleName}") }
            .getOrNull()

    /** Where a share link lands, or null. The body is never read. */
    fun finalUrl(url: String, headers: Map<String, String> = NAVIGATION): String? =
        runCatching {
                val b = Request.Builder().url(url)
                headers.forEach { (k, v) -> b.header(k, v) }
                client.newCall(b.build()).execute().use { it.request.url.toString() }
            }
            .getOrNull()

    /**
     * Sends the person's own cookies for this site, when they signed in and turned cookies on.
     *
     * One place, so every page resolver has it. A site that checks the browser first (Newgrounds)
     * ties the pass to the user agent that earned it, so the cookies travel with the login page's.
     */
    private fun signIn(b: Request.Builder, url: String, headers: Map<String, String>) {
        val cookies = UserCookies.headerFor(url)
        if (cookies.isBlank()) return
        val own = headers["Cookie"].orEmpty()
        b.header("Cookie", if (own.isBlank()) cookies else "$own; $cookies")
        UserCookies.userAgent().takeIf { it.isNotBlank() }?.let { b.header("User-Agent", it) }
    }

    /**
     * Real byte count via a one-byte ranged GET.
     *
     * Zero on failure. An absent size renders as blank in the picker, which is honest; a guessed
     * one is not.
     */
    fun size(url: String, headers: Map<String, String>): Long =
        runCatching {
                val b = Request.Builder().url(url).header("Range", "bytes=0-0")
                headers.forEach { (k, v) -> b.header(k, v) }
                client.newCall(b.build()).execute().use { r ->
                    // A refusal has a length too, of its error page.
                    if (!r.isSuccessful) 0L
                    else r.header("Content-Range")?.substringAfter('/')?.toLongOrNull()
                        ?: r.header("Content-Length")?.toLongOrNull() ?: 0L
                }
            }
            .getOrDefault(0L)
}

/**
 * Undo HTML entity escaping in a URL pulled out of page markup.
 *
 * `&amp;` is the one that matters and the one that broke PornHub, but the others cost nothing to
 * handle and appear in the same markup.
 */
internal fun String.unescapeUrl(): String =
    replace("\\/", "/")
        .replace("&amp;", "&")
        .replace("&#038;", "&")
        .replace("&quot;", "\"")
        .replace("\\u0025", "%")
        .replace("\\u0026", "&")

private val NUMERIC_ENTITY = Regex("""&#(x[0-9a-fA-F]+|\d+);""")

/** The entities that turn up in titles and meta tags. */
internal fun String.unescapeHtml(): String =
    replace(NUMERIC_ENTITY) { m ->
            val raw = m.groupValues[1]
            val code = if (raw[0] == 'x') raw.drop(1).toIntOrNull(16) else raw.toIntOrNull()
            code?.takeIf(Character::isValidCodePoint)?.let { String(Character.toChars(it)) } ?: m.value
        }
        .replace("&quot;", "\"")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")

/** `<meta property="og:title" content="...">`, whichever way round the attributes are written. */
internal fun metaContent(html: String, property: String): String? {
    val p = Regex.escape(property)
    return (Regex("""<meta[^>]*(?:property|name)="$p"[^>]*content="([^"]*)"""").find(html)
            ?: Regex("""<meta[^>]*content="([^"]*)"[^>]*(?:property|name)="$p"""").find(html))
        ?.groupValues
        ?.get(1)
        ?.unescapeHtml()
        ?.takeIf { it.isNotBlank() }
}

/** A post has a caption, not a title: its first line, kept short enough to be a file name. */
internal fun titleFrom(caption: String?, fallback: String): String =
    (caption?.lineSequence()?.map { it.trim() }?.firstOrNull { it.isNotEmpty() } ?: fallback)
        .replace(NOT_IN_FILE_NAMES, "_")
        .take(80)
        .trim()

/**
 * yt-dlp replaces these when it writes the file, and the scan after a download finds the file BY
 * this title, so a title that still held one would match nothing.
 */
private val NOT_IN_FILE_NAMES = Regex("""[/\\:*?"<>|\r\n\t]""")

// ---------------------------------------------------------------------------- Newgrounds

object NewgroundsCdn {
    private const val TAG = "NewgroundsCdn"
    private val ID = Regex("""newgrounds\.com/portal/view/(\d+)""", RegexOption.IGNORE_CASE)

    fun isNewgrounds(url: String): Boolean = ID.containsMatchIn(url)

    fun portalId(url: String): String? = ID.find(url)?.groupValues?.get(1)

    /** The media list, behind the site's browser check. */
    private fun read(id: String, headers: Map<String, String>): String? {
        val session = NewgroundsPass.cookies()
        if (session == null) {
            PageHttp.lastFailure.set("Newgrounds' browser check did not finish")
            return null
        }
        return PageHttp.text(
            "https://www.newgrounds.com/portal/video/$id",
            headers + ("Cookie" to session),
        )
    }

    fun resolve(url: String): PageMedia? {
        if (!NEWGROUNDS_CDN_FIRST.getBoolean()) return null
        val id = portalId(url) ?: return null

        // The header is the whole trick. Without it this same URL returns 403 and an age-gate.
        val headers =
            mapOf(
                "User-Agent" to DESKTOP_UA,
                "X-Requested-With" to "XMLHttpRequest",
                "Referer" to "https://www.newgrounds.com/",
                "Accept" to "application/json, text/javascript, */*",
            )
        val body =
            read(id, headers)
                ?: run {
                    // A session can be withdrawn early. Once more with a fresh one.
                    NewgroundsPass.expire()
                    read(id, headers)
                }
                ?: run {
                    TrawlLog.i("$TAG: $id portal/video returned nothing")
                    return null
                }

        val mediaHeaders =
            mapOf("User-Agent" to DESKTOP_UA, "Referer" to "https://www.newgrounds.com/")

        // The JSON nests sources by quality label ("1080p", "720p", "360p"), each with a src.
        val variants =
            Regex(""""(\d{3,4})p"\s*:\s*\[\s*\{[^}]*?"src"\s*:\s*"([^"]+)"""")
                .findAll(body)
                .map { m ->
                    val h = m.groupValues[1].toIntOrNull() ?: 0
                    val u = m.groupValues[2].unescapeUrl()
                    PageVariant("ng-${h}p", u, h, PageHttp.size(u, mediaHeaders))
                }
                .toList()
                .ifEmpty {
                    // Fallback: any src at all, if the shape changed but the field did not.
                    Regex(""""src"\s*:\s*"([^"]+\.mp4[^"]*)"""")
                        .findAll(body)
                        .mapIndexed { i, m ->
                            val u = m.groupValues[1].unescapeUrl()
                            PageVariant("ng-$i", u, 0, PageHttp.size(u, mediaHeaders))
                        }
                        .toList()
                }

        if (variants.isEmpty()) {
            TrawlLog.i("$TAG: $id had no sources")
            return null
        }
        val title =
            Regex(""""title"\s*:\s*"([^"]+)"""").find(body)?.groupValues?.get(1)?.unescapeUrl()
                ?: "Newgrounds $id"
        val author =
            Regex(""""author"\s*:\s*"([^"]+)"""").find(body)?.groupValues?.get(1)?.unescapeUrl()
                .orEmpty()
        TrawlLog.i("$TAG: $id resolved ${variants.size} rungs, best ${variants.maxOf { it.height }}p")
        // The answer carries no picture, so one is taken from the smallest size.
        val ladder = variants.sortedBy { it.height }
        val still = RemoteFrame.of(ladder.first().url, mediaHeaders)
        return PageMedia(id, title, author, still, mediaHeaders, ladder)
    }
}

// ---------------------------------------------------------------------------- Facebook

/** Facebook wraps the title: "2.8M views · 1.3K reactions | The title | Page | Facebook". */
internal fun facebookTitle(raw: String?, id: String): String {
    val parts =
        raw.orEmpty()
            .split(" | ")
            .map { it.trim() }
            .filterNot { it.isEmpty() || it == "Facebook" || COUNTS.containsMatchIn(it) }
    return titleFrom(parts.firstOrNull(), "Facebook $id")
}

private val COUNTS = Regex("""^[\d.,]+[KMB]? (?:views|reactions|likes|comments)\b""", RegexOption.IGNORE_CASE)

object FacebookCdn {
    private const val TAG = "FacebookCdn"
    private val ID =
        Regex(
            """facebook\.com/(?:reel/(\d+)|watch/?\?v=(\d+)|[\w.\-]+/videos/(?:[\w.\-]+/)?(\d+))""",
            RegexOption.IGNORE_CASE,
        )
    private val SHORT = Regex("""fb\.watch/[\w-]+""", RegexOption.IGNORE_CASE)

    fun isFacebook(url: String): Boolean = ID.containsMatchIn(url) || SHORT.containsMatchIn(url)

    fun videoId(url: String): String? =
        ID.find(url)?.groupValues?.drop(1)?.firstOrNull { it.isNotBlank() }

    fun resolve(url: String): PageMedia? {
        if (!FACEBOOK_CDN_FIRST.getBoolean()) return null
        val id = videoId(url) ?: return null

        // Desktop UA and Accept: text/html are BOTH load-bearing. A mobile UA gets 400 every time,
        // and Accept: */* returns the page with the media keys stripped out -- which reads as the
        // resolver being broken rather than as a header problem, and cost a probe round to find.
        val headers =
            mapOf(
                "User-Agent" to DESKTOP_UA,
                "Accept" to "text/html,application/xhtml+xml,*/*;q=0.8",
                "Accept-Language" to "en-US,en;q=0.9",
            )
        // /reel/<id> answers 400. watch/?v=<id> answers 200 for the same id.
        val body =
            PageHttp.text("https://www.facebook.com/watch/?v=$id", headers)
                ?: run {
                    TrawlLog.i("$TAG: $id watch page returned nothing")
                    return null
                }

        fun pick(key: String, label: String, height: Int): PageVariant? =
            Regex(""""$key"\s*:\s*"([^"]+)"""")
                .find(body)
                ?.groupValues
                ?.get(1)
                ?.unescapeUrl()
                ?.takeIf { it.startsWith("http") }
                ?.let { PageVariant(label, it, height, PageHttp.size(it, headers)) }

        // Heights are nominal: Facebook does not state them here, and the labels are what the
        // picker shows. HD before SD so `best` picks HD.
        val variants =
            listOfNotNull(
                pick("browser_native_sd_url", "fb-sd", 480),
                pick("browser_native_hd_url", "fb-hd", 720),
            )
        if (variants.isEmpty()) {
            TrawlLog.i("$TAG: $id carried no browser_native urls (private, removed or gated)")
            return null
        }
        val title =
            Regex("""<meta property="og:title" content="([^"]+)"""")
                .find(body)
                ?.groupValues
                ?.get(1)
                ?.unescapeHtml()
                .let { facebookTitle(it, id) }
        TrawlLog.i("$TAG: $id resolved ${variants.size} rungs")
        // Signed out, Facebook names no picture for many videos; a frame stands in.
        val still =
            metaContent(body, "og:image")
                ?: RemoteFrame.of(variants.minBy { it.height }.url, headers)
        return PageMedia(id, title, "", still, headers, variants)
    }
}

// ---------------------------------------------------------------------------- PornHub

/**
 * Measured 2026-08-25 and again 2026-12-22: `mediaDefinitions` offers 240, 480, 720 and 1080, every
 * one of them a streaming playlist of a single height with the sound in it. The URLs read like
 * files (`.../1080P_4000K_<id>.mp4/master.m3u8`), which is a trap: `.mp4` there is a folder. The
 * playlist is handed to yt-dlp, which joins the pieces, so the full 1080p arrives.
 */
object PornHubCdn {
    private const val TAG = "PornHubCdn"
    private val KEY = Regex("""pornhub\.(?:com|org|net)/view_video\.php\?viewkey=(\w+)""", RegexOption.IGNORE_CASE)

    fun isPornHub(url: String): Boolean = KEY.containsMatchIn(url)

    fun viewKey(url: String): String? = KEY.find(url)?.groupValues?.get(1)

    fun resolve(url: String): PageMedia? {
        if (!PORNHUB_CDN_FIRST.getBoolean()) return null
        val key = viewKey(url) ?: return null

        val headers =
            mapOf(
                "User-Agent" to DESKTOP_UA,
                "Accept" to "text/html,application/xhtml+xml,*/*;q=0.8",
                "Referer" to "https://www.pornhub.com/",
                // The page gates on an age cookie rather than a login.
                "Cookie" to "age_verified=1; platform=pc",
            )
        val body =
            PageHttp.text("https://www.pornhub.com/view_video.php?viewkey=$key", headers)
                ?: run {
                    TrawlLog.i("$TAG: $key page returned nothing")
                    return null
                }

        val variants = parseVariants(body)
        if (variants.isEmpty()) {
            TrawlLog.i("$TAG: $key exposed no playable renditions")
            return null
        }
        val title =
            Regex("""<meta property="og:title" content="([^"]+)"""")
                .find(body)
                ?.groupValues
                ?.get(1)
                ?.unescapeUrl() ?: key
        TrawlLog.i("$TAG: $key resolved ${variants.size} rungs, best ${variants.maxOf { it.height }}p")
        return PageMedia(key, title, "", metaContent(body, "og:image"), headers, variants)
    }

    internal fun parseVariants(body: String): List<PageVariant> =
        Regex(""""mediaDefinitions"\s*:\s*(\[.*?\}\])""", RegexOption.DOT_MATCHES_ALL)
            .find(body)
            ?.let { JsonWalk.parse(it.groupValues[1]) }
            .items
            .filter { it["format"].text == "hls" }
            .mapNotNull { d ->
                val height = d["quality"].int
                d["videoUrl"].text?.takeIf { height > 0 }?.let { PageVariant("ph-${height}p", it, height, 0L) }
            }
            .distinctBy { it.height }
            .sortedByDescending { it.height }
}

/**
 * What a resolver offers for one link, in the app's own types.
 *
 * A single shape for all five resolvers so the direct format screen does not need a branch per
 * platform. [formats] is ordered best first; [headers] is empty where the CDN does not require
 * any, and load-bearing where it does -- a TikTok URL without them is a 403.
 */
data class DirectResolution(
    val platform: String,
    val title: String,
    val formats: List<Format>,
    val headers: Map<String, String>,
)
