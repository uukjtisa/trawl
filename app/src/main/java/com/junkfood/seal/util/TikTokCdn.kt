package com.junkfood.seal.util

// NEW FILE (Trawl project, 2026-08-25). Not inherited from upstream.
//
// Direct TikTok video resolution, bypassing yt-dlp's TikTok extractor.
//
// WHY THIS EXISTS. yt-dlp's TikTok web path fails with "Unable to extract universal data for
// rehydration" because TikTok fingerprints the TLS handshake and wants curl_cffi impersonation,
// which the Android build of yt-dlp does not ship. Measured, not assumed:
//
//   * the desktop page over plain HTTP returns 200 with ~1.4 KB -- a stub, no data at all;
//   * the mobile API (api22-normal-c-...) returns 200 with an EMPTY BODY, or 429; it now
//     requires request signing (X-Gorgon), which is a moving target and a maintenance trap;
//   * oEmbed works but carries metadata only, no video URL;
//   * m.tiktok.com/v/<id>.html returns the FULL ~290 KB page with the rehydration JSON in it.
//
// So the mobile share page is the way in, and no WebView is needed -- which was the open
// question. A hidden WebView would have worked (a real Chromium engine has a real browser's TLS
// fingerprint) but it is a lot of lifecycle machinery to avoid, and this avoids it.
//
// THE PART THAT IS NOT OBVIOUS: THE URL IS SESSION-BOUND, NOT MERELY TEMPORARY. A playAddr
// fetched here returns 403 to any client that did not also fetch the page -- verified, including
// with a correct Referer. It is tied to the cookies TikTok sets on that page request
// (msToken, tt_chain_token, tt_csrf_token, ttwid). That is why a CDN link copied out of a browser
// "expires in a few hours": it was never portable in the first place.
//
// Consequently this returns HEADERS as well as a URL, and the download must send them. Resolve
// and download therefore have to happen close together, and the result is cached only briefly.
//
// THIS IS A BRIDGE, NOT A FEATURE. Undocumented and liable to change. Every failure path falls
// back to handing the original URL to yt-dlp, so the worst case is the behaviour we had before.

import com.junkfood.seal.download.StepLog
import com.junkfood.seal.App
import com.junkfood.seal.util.FileUtil.getCookiesFile
import com.junkfood.seal.util.PreferenceUtil.getBoolean
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

private const val TAG = "TikTokCdn"

/**
 * TikTok's "content classification unavailable".
 *
 * The reflow page still returns 200 and still carries the rehydration blob; the video detail
 * scope simply holds this code and a null itemInfo instead of the item. Measured 2026-09-10.
 * It is an age gate: oEmbed answers the same item with an empty title and "@" for the author,
 * and the desktop page returns the 1.4 KB stub. No unauthenticated client gets the media.
 */
private const val STATUS_CONTENT_CLASSIFICATION = 10249

/**
 * A resolved TikTok clip.
 *
 * [headers] is not optional decoration -- without the session cookies the URL is a 403 for
 * everyone, including yt-dlp. They travel together or not at all.
 */
/**
 * Which of TikTok's two renders this is.
 *
 * Not a quality ladder -- they are the same pixels at different bitrates. The choice is whether
 * you would rather have the branding or the bits.
 */
enum class TikTokVariantKind(val formatId: String) {
    /** `playAddr`. Lower bitrate, nothing burned in. What a downloader should hand you by default. */
    CLEAN("ttcdn-clean"),

    /** `downloadAddr`. Higher bitrate, TikTok logo and the author's handle burned into the frame. */
    WATERMARKED("ttcdn-wm"),
}

/** One render, with the real byte count rather than a guess. */
data class TikTokVariant(
    val kind: TikTokVariantKind,
    val url: String,
    val sizeBytes: Long,
)

data class TikTokMedia(
    /** The aweme id. A real identifier, unlike anything derivable from the signed CDN URL. */
    val id: String,
    val variants: List<TikTokVariant>,
    val headers: Map<String, String>,
    val title: String,
    val uploader: String,
    val thumbnail: String?,
    val width: Int,
    val height: Int,
    val durationSeconds: Int,
    /** The pictures of a slideshow, in order. [variants] is empty for one. */
    val slides: List<PostItem> = emptyList(),
    /** The song playing over it. */
    val music: String? = null,
) {
    /**
     * What to download when nobody chose.
     *
     * Clean wins. A watermark is baked into the picture and cannot be taken out later, where the
     * bitrate difference is one nobody notices on a 576px-wide phone video.
     */
    val preferred: TikTokVariant
        get() = variants.firstOrNull { it.kind == TikTokVariantKind.CLEAN } ?: variants.first()

    /** Kept so every existing call site still reads the media's URL and size unchanged. */
    val url: String
        get() = preferred.url

    val sizeBytes: Long
        get() = preferred.sizeBytes

    /** The rung the user picked in the format sheet, if it is one of ours. */
    fun byFormatId(id: String?): TikTokVariant? =
        id?.takeIf { it.isNotBlank() }?.let { wanted ->
            variants.firstOrNull { it.kind.formatId == wanted }
        }

    /** Both renders, as the app's own Format type, clean first. */
    fun toFormats(): List<Format> =
        variants.map { v ->
            Format(
                formatId = v.kind.formatId,
                formatNote =
                    buildString {
                            if (height > 0) append("${height}p")
                            append(
                                if (v.kind == TikTokVariantKind.CLEAN) " - no watermark"
                                else " - watermarked"
                            )
                        }
                        .trim(),
                ext = "mp4",
                // Stated rather than left null: an unknown vcodec is read as "audio only", which
                // is how these downloads used to come back as m4a files.
                vcodec = "h264",
                acodec = "mp4a.40.2",
                url = v.url,
                width = width.takeIf { it > 0 }?.toDouble(),
                height = height.takeIf { it > 0 }?.toDouble(),
                resolution = if (width > 0) "${width}x$height" else null,
                fileSize = v.sizeBytes.takeIf { it > 0 }?.toDouble(),
                fileSizeApprox = v.sizeBytes.takeIf { it > 0 }?.toDouble(),
            )
        }

    companion object {
        const val FORMAT_ID = "ttcdn-clean"
    }
}

object TikTokCdn {

    /**
     * The page fetch needs a cookie jar, because the cookies it sets are what make the video URL
     * work. A stateless client would resolve a URL that is guaranteed to 403.
     */
    private val jar = RecordingCookieJar()

    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .cookieJar(jar)
            .followRedirects(true)
            .build()
    }

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Cached far more briefly than the X resolver's ten minutes.
     *
     * These URLs are bound to a session AND time-limited, so a stale entry is not a slow download,
     * it is a 403. Two minutes covers "resolve for the sheet, then download when the user taps"
     * and little else, which is the whole intent.
     */
    private val cache = ConcurrentHashMap<String, Pair<Long, TikTokMedia>>()

    private const val CACHE_TTL_MS = 2 * 60 * 1000L

    /** `tiktok.com/@user/video/<id>`, with or without the usual tracking query. */
    private val VIDEO_ID =
        // The name can be empty: a share link of some posts leads to "tiktok.com/@/video/...".
        Regex("""tiktok\.com/(?:@[\w.\-]*/)?(?:video|photo|v)/(\d+)""", RegexOption.IGNORE_CASE)

    /** vm./vt. short links carry no id at all and have to be followed first. */
    private val SHORT = 
        Regex("""https?://(?:(?:vm|vt)\.tiktok\.com|(?:www\.)?tiktok\.com/t)/\w+""", RegexOption.IGNORE_CASE)

    private const val MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 12; NCO-LX1) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

    fun isTikTok(url: String): Boolean =
        VIDEO_ID.containsMatchIn(url) || SHORT.containsMatchIn(url)

    fun videoId(url: String): String? {
        VIDEO_ID.find(url)?.let { return it.groupValues[1] }
        // A short link has to be followed. HEAD is enough -- we only want the Location.
        val short = SHORT.find(url)?.value ?: return null
        shortIds[short]?.let { return it }
        return (follow(short, head = true) ?: follow(short, head = false))?.also { shortIds[short] = it }
    }

    private val shortIds = ConcurrentHashMap<String, String>()

    private fun follow(short: String, head: Boolean): String? =
        runCatching {
                val b = Request.Builder().url(short).header("User-Agent", MOBILE_UA)
                if (head) b.head()
                client.newCall(b.build()).execute().use { resp ->
                    VIDEO_ID.find(resp.request.url.toString())?.groupValues?.get(1)
                }
            }
            .onFailure { PageHttp.lastFailure.set("${PageHttp.UNREACHED} TikTok: ${it.javaClass.simpleName}") }
            .getOrNull()

    /**
     * Resolves a TikTok URL to a playable direct URL plus the headers that make it work, or null
     * to leave the link to yt-dlp.
     */
    fun resolve(url: String): TikTokMedia? {
        val id = videoId(url) ?: return null
        cache[id]?.let { (at, media) ->
            if (System.currentTimeMillis() - at < CACHE_TTL_MS) return media
            cache.remove(id)
        }
        val media =
            StepLog.route("TikTok") { runCatching { fetch(id) }.getOrNull() }
                ?: StepLog.route("TikWM") { runCatching { fetchViaMirror(id) }.getOrNull() }
        if (media != null) cache[id] = System.currentTimeMillis() to media
        return media
    }

    /**
     * Tier 2: a public mirror, reached only when TikTok refused the page itself. An age-gated post
     * answers a signed-out client with no media at all (status 10231), and the mirror can often
     * still see it. The same arrangement, and the same cost, as X's: the mirror learns which post
     * was asked for, and the bytes still come from TikTok's own servers.
     */
    private fun fetchViaMirror(id: String): TikTokMedia? {
        val link = java.net.URLEncoder.encode("https://www.tiktok.com/@_/video/$id", "UTF-8")
        val ua = mapOf("User-Agent" to MOBILE_UA)
        val body = askMirror("https://www.tikwm.com/api/?hd=1&url=$link", ua)
        return body?.let { parseMirror(it, id) }.also {
            TrawlLog.i("$TAG: $id mirror " + if (it == null) "had nothing either" else "answered")
        }
    }

    private var mirrorAskedAt = 0L

    /**
     * One question a second is all the mirror answers for free, and it refuses the rest with an
     * ordinary 200. Several links shared together used to lose most of their second chances.
     */
    @Synchronized
    private fun askMirror(address: String, headers: Map<String, String>): String? {
        var body: String? = null
        repeat(3) {
            val wait = mirrorAskedAt + MIRROR_GAP_MS - System.currentTimeMillis()
            if (wait > 0) Thread.sleep(wait)
            body = PageHttp.text(address, headers)
            mirrorAskedAt = System.currentTimeMillis()
            if (body?.contains("Api Limit") != true) return body
        }
        return body
    }

    private const val MIRROR_GAP_MS = 1_200L

    internal fun parseMirror(body: String, id: String): TikTokMedia? {
        val root = JsonWalk.parse(body)
        if (root["code"].int != 0) return null
        val data = root["data"]
        val slides = data["images"].items.mapNotNull { i -> i.text?.let { PostItem(it, false, it) } }
        // The mirror repeats the song as the "video" of a slideshow.
        val clips =
            if (slides.isNotEmpty()) emptyList()
            else
                listOfNotNull(
                    data["play"].text?.let {
                        TikTokVariant(TikTokVariantKind.CLEAN, it, data["size"].int.toLong())
                    },
                    data["wmplay"].text?.let {
                        TikTokVariant(TikTokVariantKind.WATERMARKED, it, data["wm_size"].int.toLong())
                    },
                )
        if (clips.isEmpty() && slides.isEmpty()) return null
        val handle = data["author"]["unique_id"].text.orEmpty()
        return TikTokMedia(
            id = id,
            variants = clips,
            headers = mapOf("User-Agent" to MOBILE_UA),
            title = buildTitle(handle, data["title"].text.orEmpty(), id),
            uploader = data["author"]["nickname"].text ?: handle,
            thumbnail = data["cover"].text,
            width = 0,
            height = 0,
            durationSeconds = data["duration"].int,
            slides = slides,
            music = data["music"].text,
        )
    }

    /** The pictures and the song of a slideshow, for the picker. */
    fun post(url: String): PageMedia? =
        resolve(url)
            ?.takeIf { it.slides.isNotEmpty() }
            ?.let {
                PageMedia(
                    id = it.id,
                    title = it.title,
                    uploader = it.uploader,
                    thumbnail = it.thumbnail ?: it.slides.first().url,
                    headers = it.headers,
                    variants = emptyList(),
                    items = it.slides,
                    music = it.music,
                )
            }

    /**
     * The user's own TikTok cookies, when they have signed in and enabled cookies.
     *
     * Read out of the very Netscape file the app already builds for yt-dlp, so signing in once
     * serves both the resolver and the fallback. Empty string when there is nothing to send,
     * which leaves the request exactly as it was.
     *
     * This is the only thing that moves a [STATUS_CONTENT_CLASSIFICATION] refusal. The gate is
     * server-side and applies to the content, so the fix is being a client TikTok has already
     * decided may view it -- the same reason yt-dlp takes --cookies.
     */
    private fun userCookieHeader(): String = UserCookies.headerFor("https://m.tiktok.com/")

    private fun fetch(id: String): TikTokMedia? {
        val pageUrl = "https://m.tiktok.com/v/$id.html"
        val signedIn = userCookieHeader()
        val req =
            Request.Builder()
                .url(pageUrl)
                // The MOBILE user agent is load-bearing. The desktop page answers this client
                // with a 1.4 KB stub; the mobile share page answers with the whole thing.
                .header("User-Agent", MOBILE_UA)
                .header("Accept", "text/html,application/xhtml+xml")
                .apply { if (signedIn.isNotBlank()) header("Cookie", signedIn) }
                .build()

        val html =
            runCatching {
                    client.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) {
                            TrawlLog.i("$TAG: $id page returned HTTP ${resp.code}")
                            null
                        } else resp.body?.string()
                    }
                }
                .getOrElse {
                    TrawlLog.i("$TAG: $id page fetch failed - ${it.message}")
                    PageHttp.lastFailure.set("${PageHttp.UNREACHED} TikTok: ${it.javaClass.simpleName}")
                    null
                } ?: return null

        val blob =
            Regex(
                    """<script id="__UNIVERSAL_DATA_FOR_REHYDRATION__"[^>]*>(.*?)</script>""",
                    RegexOption.DOT_MATCHES_ALL,
                )
                .find(html)
                ?.groupValues
                ?.get(1)
                ?: run {
                    TrawlLog.i("$TAG: $id page carried no rehydration data (${html.length} bytes)")
                    return null
                }

        val root = runCatching { json.parseToJsonElement(blob).jsonObject }.getOrNull() ?: return null
        val scope = root["__DEFAULT_SCOPE__"]?.jsonObject ?: return null

        // The mobile share page uses the "reflow" scope; the desktop page uses
        // "webapp.video-detail". Both are read so a change of entry point does not break this.
        val detail =
            scope["webapp.reflow.video.detail"]?.jsonObject
                ?: scope["webapp.video-detail"]?.jsonObject

        val item =
            detail?.get("itemInfo")?.jsonObject?.get("itemStruct")?.jsonObject
                ?: run {
                    // Report what TikTok said rather than guessing. The old message claimed
                    // "private, removed or region-locked" and was wrong on all three for the
                    // case that actually turns up, which cost an afternoon of looking at the
                    // parser instead of at the response.
                    val code = detail?.get("statusCode")?.jsonPrimitive?.intOrNull
                    val message = detail?.get("statusMessage")?.jsonPrimitive?.contentOrNull
                    val hint =
                        if (code == STATUS_CONTENT_CLASSIFICATION) {
                            if (signedIn.isBlank())
                                " - age-gated; sign in to TikTok under Settings > Cookies"
                            else " - age-gated, and the stored cookies were not accepted"
                        } else ""
                    TrawlLog.i(
                        "$TAG: $id carried no itemStruct" +
                            (code?.let { " - status $it" }.orEmpty()) +
                            (message?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()) +
                            hint
                    )
                    return null
                }

        val slides =
            item["imagePost"]["images"].items.mapNotNull { i ->
                i["imageURL"]["urlList"].items.firstOrNull().text?.let { PostItem(it, false, it) }
            }
        val video = item["video"]?.jsonObject ?: return null
        // Both renders, not one. playAddr is clean and downloadAddr is the branded export -- the
        // opposite of what the field names suggest, and verified frame by frame rather than
        // assumed. The old code took downloadAddr as "the source file" and shipped a watermark.
        fun addr(key: String) = video[key]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }

        val clean = addr("playAddr")
        val watermarked = addr("downloadAddr")
        if (clean == null && watermarked == null && slides.isEmpty()) {
            TrawlLog.i("$TAG: $id carried no playable address")
            return null
        }

        val cookieHeader = jar.headerFor(pageUrl)
        val headers =
            mapOf(
                "User-Agent" to MOBILE_UA,
                "Referer" to "https://www.tiktok.com/",
                "Cookie" to cookieHeader,
            )

        val author = item["author"]?.jsonObject
        val handle = author?.get("uniqueId")?.jsonPrimitive?.contentOrNull.orEmpty()
        val nick = author?.get("nickname")?.jsonPrimitive?.contentOrNull.orEmpty()
        val desc = item["desc"]?.jsonPrimitive?.contentOrNull.orEmpty()

        // One ranged GET per render. Two round trips instead of one, on a short timeout, in
        // exchange for the picker showing a real size on both rows rather than a blank on one.
        val variants =
            listOfNotNull(
                    clean?.takeIf { slides.isEmpty() }?.let {
                        TikTokVariant(TikTokVariantKind.CLEAN, it, contentLength(it, headers))
                    },
                    watermarked
                        ?.takeIf { it != clean && slides.isEmpty() }
                        ?.let {
                            TikTokVariant(
                                TikTokVariantKind.WATERMARKED,
                                it,
                                contentLength(it, headers),
                            )
                        },
                )
                .sortedBy { it.kind.ordinal }

        val media =
            TikTokMedia(
                id = id,
                variants = variants,
                headers = headers,
                title = buildTitle(handle, desc, id),
                uploader = nick.ifBlank { handle },
                thumbnail = video["cover"]?.jsonPrimitive?.contentOrNull,
                width = video["width"]?.jsonPrimitive?.intOrNull ?: 0,
                height = video["height"]?.jsonPrimitive?.intOrNull ?: 0,
                durationSeconds = video["duration"]?.jsonPrimitive?.intOrNull ?: 0,
                slides = slides,
                music = item["music"]["playUrl"].text,
            )
        TrawlLog.i(
            "$TAG: $id resolved ${media.width}x${media.height}, " +
                variants.joinToString { "${it.kind.name.lowercase()}=${it.sizeBytes}B" }
        )
        return media
    }

    /**
     * Real byte count, via a ranged GET.
     *
     * A HEAD is the obvious choice and TikTok's edge does not answer it usefully; a one-byte
     * ranged GET comes back 206 with the full length in Content-Range, which is what the size in
     * the picker is built from. Zero on failure -- an absent size is honest, a guessed one is not.
     */
    private fun contentLength(url: String, headers: Map<String, String>): Long {
        val builder = Request.Builder().url(url).header("Range", "bytes=0-0")
        headers.forEach { (k, v) -> if (v.isNotBlank()) builder.header(k, v) }
        return runCatching {
                client.newCall(builder.build()).execute().use { resp ->
                    if (!resp.isSuccessful) 0L
                    else resp.header("Content-Range")?.substringAfter('/')?.toLongOrNull()
                        ?: resp.header("Content-Length")?.toLongOrNull()
                        ?: 0L
                }
            }
            .getOrDefault(0L)
    }

    private fun buildTitle(handle: String, desc: String, id: String): String {
        val line =
            desc.lineSequence()
                .firstOrNull { it.isNotBlank() }
                .orEmpty()
                .replace(Regex("""https?://\S+"""), "")
        // Filename-safe at the source. yt-dlp sanitises these characters when it writes the
        // file, and the post-download scan matches the file BY this title -- so a title
        // containing one would no longer match the file it produced.
        .replace(Regex("""[/\\:*?"<>|\r\n\t]"""), "_")
                .trim()
                .take(70)
                .trim()
        return when {
            handle.isNotBlank() && line.isNotBlank() -> "$handle - $line"
            handle.isNotBlank() -> "$handle - $id"
            line.isNotBlank() -> line
            else -> id
        }
    }
}

/**
 * A cookie jar that remembers what TikTok set, so those cookies can be replayed to the CDN.
 *
 * OkHttp's default jar discards everything, which for this host means resolving a URL that is
 * guaranteed to 403.
 */
private class RecordingCookieJar : CookieJar {
    private val store = ConcurrentHashMap<String, Cookie>()

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        cookies.forEach { store[it.name] = it }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> = store.values.toList()

    /** The cookies as a single request header, which is what yt-dlp will be handed. */
    fun headerFor(@Suppress("UNUSED_PARAMETER") url: String): String =
        store.values.joinToString("; ") { "${it.name}=${it.value}" }
}
