package com.junkfood.seal.util

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.
//
// Four feeds whose own public endpoint hands over a plain file: Pinterest, Bluesky, Tumblr and
// Snapchat Spotlight. Every route was measured on 2026-12-22 and answered 206 with an MP4
// signature, without a login.

import com.junkfood.seal.util.PreferenceUtil.getBoolean
import java.net.URLEncoder
import kotlinx.serialization.json.JsonElement

private val PLAIN = mapOf("User-Agent" to DESKTOP_UA)

private fun q(value: String): String = URLEncoder.encode(value, "UTF-8")

// ---------------------------------------------------------------------------- Pinterest

/** The site's own pin endpoint. It answers only with the handler header its page sends. */
object PinterestCdn {
    private val PIN =
        Regex("""pinterest\.[a-z.]+/pin/(?:[\w-]*--)?(\d+)""", RegexOption.IGNORE_CASE)
    private val SHORT = Regex("""pin\.it/\w+""", RegexOption.IGNORE_CASE)

    fun claims(url: String): Boolean = PIN.containsMatchIn(url) || SHORT.containsMatchIn(url)

    fun pinId(url: String): String? = PIN.find(url)?.groupValues?.get(1)

    fun resolve(url: String): PageMedia? {
        if (!PINTEREST_CDN_FIRST.getBoolean()) return null
        val id = pinId(url) ?: PageHttp.finalUrl(url)?.let(::pinId) ?: return null
        val data = q("""{"options":{"field_set_key":"unauth_react_main_pin","id":"$id"}}""")
        val body =
            PageHttp.text(
                "https://www.pinterest.com/resource/PinResource/get/?data=$data",
                PLAIN +
                    mapOf(
                        "X-Pinterest-PWS-Handler" to "www/[username].js",
                        "X-Requested-With" to "XMLHttpRequest",
                        "Accept" to "application/json",
                    ),
            ) ?: return null
        return parse(body, id) { PageHttp.size(it, PLAIN) }
    }

    internal fun parse(body: String, id: String, sizeOf: (String) -> Long): PageMedia? {
        val pin = JsonWalk.parse(body)["resource_response"]["data"] ?: return null
        // An idea pin keeps its clips and pictures in pages of blocks instead of on the pin.
        val blocks = pin["story_pin_data"]["pages"].items.flatMap { it["blocks"].items }
        val clips =
            listOfNotNull(pin["videos"]["video_list"]) + blocks.mapNotNull { it["video"]["video_list"] }
        val still = pin["images"]["orig"]["url"].text
        val variants = clips.firstOrNull()?.let { ladder(it, sizeOf) }.orEmpty()
        val items =
            clips.mapNotNull { c -> ladder(c) { 0L }.firstOrNull()?.let { PostItem(it.url, true, still) } } +
                blocks.mapNotNull { it["image"]["images"]["originals"]["url"].text }
                    .map { PostItem(it, false, it) }
        if (variants.isEmpty() && items.isEmpty() && still == null) return null
        return PageMedia(
            id = id,
            title = titleFrom(pin["title"].text ?: pin["grid_title"].text, "Pinterest $id"),
            uploader = pin["closeup_attribution"]["full_name"].text ?: pin["pinner"]["full_name"].text.orEmpty(),
            thumbnail = still,
            headers = PLAIN,
            variants = variants,
            items = items.ifEmpty { listOfNotNull(still?.let { PostItem(it, false, it) }) },
        )
    }

    /** Files before playlists: some pins publish only a playlist, and yt-dlp joins that. */
    private fun ladder(list: JsonElement, sizeOf: (String) -> Long): List<PageVariant> {
        val all =
            (list as? Map<*, *>).orEmpty().values.mapNotNull { v ->
                val entry = v as? JsonElement
                entry["url"].text?.let { it to entry["height"].int }
            }
        val files = all.filter { it.first.substringBefore('?').endsWith(".mp4") }
        return files
            .ifEmpty { all.take(1) }
            .sortedByDescending { it.second }
            .mapIndexed { i, (url, h) -> PageVariant("pin-${i + 1}", url, h, if (files.isEmpty()) 0L else sizeOf(url)) }
    }
}

// ---------------------------------------------------------------------------- Bluesky

/** The open protocol: the post names a blob, and the author's own server hands the blob out. */
object BlueskyCdn {
    private val POST =
        Regex("""bsky\.app/profile/([\w.:-]+)/post/(\w+)""", RegexOption.IGNORE_CASE)

    fun claims(url: String): Boolean = POST.containsMatchIn(url)

    fun resolve(url: String): PageMedia? {
        if (!BLUESKY_CDN_FIRST.getBoolean()) return null
        val (who, key) = POST.find(url)?.destructured ?: return null
        val body =
            PageHttp.text(
                "https://public.api.bsky.app/xrpc/app.bsky.feed.getPostThread" +
                    "?uri=${q("at://$who/app.bsky.feed.post/$key")}&depth=0&parentHeight=0",
                PLAIN,
            ) ?: return null
        val post = JsonWalk.parse(body)["thread"]["post"] ?: return null
        val did = post["author"]["did"].text ?: return null
        val server = if (blob(post) == null) null else serverOf(did)
        return parse(post, key, server) { PageHttp.size(it, PLAIN) }
    }

    /** did:plc is looked up in the public directory; did:web is a domain that says it itself. */
    private fun serverOf(did: String): String? {
        val document =
            if (did.startsWith("did:web:")) "https://${did.removePrefix("did:web:")}/.well-known/did.json"
            else "https://plc.directory/$did"
        return PageHttp.text(document, PLAIN)
            ?.let { JsonWalk.parse(it) }["service"]
            .items
            .firstOrNull { it["id"].text?.endsWith("#atproto_pds") == true }["serviceEndpoint"]
            .text
    }

    /** A quote post with its own video nests the embed one level down. */
    private fun embed(node: JsonElement?): JsonElement? = node["media"] ?: node

    private fun blob(post: JsonElement?): String? =
        embed(post["record"]["embed"])["video"]["ref"]["\$link"].text

    internal fun parse(
        post: JsonElement,
        key: String,
        server: String?,
        sizeOf: (String) -> Long,
    ): PageMedia? {
        val view = embed(post["embed"])
        val did = post["author"]["did"].text.orEmpty()
        val still = view["thumbnail"].text
        val video =
            blob(post)?.let { cid ->
                // The original upload when the author's server is known, the site's stream if not.
                if (server != null) "$server/xrpc/com.atproto.sync.getBlob?did=${q(did)}&cid=${q(cid)}"
                else view["playlist"].text
            }
        val height = view["aspectRatio"]["height"].int
        val pictures = view["images"].items.mapNotNull { i ->
            i["fullsize"].text?.let { PostItem(it, false, i["thumb"].text) }
        }
        if (video == null && pictures.isEmpty()) return null
        val handle = post["author"]["handle"].text.orEmpty()
        return PageMedia(
            id = key,
            title = titleFrom(post["record"]["text"].text, "Bluesky by $handle"),
            uploader = handle,
            thumbnail = still ?: pictures.firstOrNull()?.thumbnail,
            headers = PLAIN,
            variants =
                listOfNotNull(
                    video?.let { PageVariant("bsky", it, height, if (server != null) sizeOf(it) else 0L) }
                ),
            items = pictures.ifEmpty { listOfNotNull(video?.let { PostItem(it, true, still) }) },
        )
    }
}

// ---------------------------------------------------------------------------- Tumblr

/** The endpoint the site's own page reads, with the public token that page ships with. */
object TumblrCdn {
    private const val TOKEN = "aIcXSOoTtqrzR8L8YEIOmBeW94c3FmbSNSWAUbxsny9KKx5VFh"
    private val ON_BLOG = Regex("""//([\w-]+)\.tumblr\.com/(?:post|video/\w+)/(\d+)""", RegexOption.IGNORE_CASE)
    private val ON_SITE =
        Regex("""//(?:www\.)?tumblr\.com/(?:blog/view/)?([\w-]+)/(\d+)""", RegexOption.IGNORE_CASE)

    fun claims(url: String): Boolean = ON_BLOG.containsMatchIn(url) || ON_SITE.containsMatchIn(url)

    fun resolve(url: String): PageMedia? {
        if (!TUMBLR_CDN_FIRST.getBoolean()) return null
        val (blog, id) = (ON_BLOG.find(url) ?: ON_SITE.find(url))?.destructured ?: return null
        val body =
            PageHttp.text(
                "https://api-http2.tumblr.com/v2/blog/$blog/posts/$id/permalink?reblog_info=true",
                PLAIN + mapOf("Authorization" to "Bearer $TOKEN", "Accept" to "application/json"),
            ) ?: return null
        return parse(body, id, blog) { PageHttp.size(it, PLAIN) }
    }

    internal fun parse(body: String, id: String, blog: String, sizeOf: (String) -> Long): PageMedia? {
        val post =
            JsonWalk.parse(body)["response"]["timeline"]["elements"].items.firstOrNull() ?: return null
        // The post's own blocks, then those of the posts it reblogs. Older posts keep theirs in
        // named fields instead.
        val blocks =
            (post["content"].items + post["trail"].items.flatMap { it["content"].items })
        val clips =
            blocks
                .filter { it["type"].text == "video" }
                .mapNotNull { b ->
                    val m = b["media"].let { if (it.items.isNotEmpty()) it.items.first() else it }
                    (m["url"].text ?: b["url"].text)?.takeIf { ".mp4" in it }?.let { it to m["height"].int }
                }
                .ifEmpty {
                    listOfNotNull(post["video_url"].text?.let { it to post["thumbnail_height"].int })
                }
                .distinctBy { it.first }
        val pictures =
            blocks
                .filter { it["type"].text == "image" }
                .mapNotNull { b -> b["media"].items.maxByOrNull { it["width"].int }["url"].text }
                .ifEmpty { post["photos"].items.mapNotNull { it["original_size"]["url"].text } }
                .distinct()
        if (clips.isEmpty() && pictures.isEmpty()) return null
        val still =
            post["thumbnail_url"].text
                ?: blocks.firstNotNullOfOrNull { it["poster"].items.firstOrNull()["url"].text }
                ?: pictures.firstOrNull()
        return PageMedia(
            id = id,
            title = titleFrom(post["summary"].text, "Tumblr $id"),
            uploader = post["blog_name"].text ?: blog,
            thumbnail = still,
            headers = PLAIN,
            variants =
                clips.take(1).map { (u, h) -> PageVariant("tumblr", u, h, sizeOf(u)) },
            items = clips.map { PostItem(it.first, true, still) } + pictures.map { PostItem(it, false, it) },
        )
    }
}

// ---------------------------------------------------------------------------- Snapchat Spotlight

/** The share page states the file in its og:video tag. */
object SnapchatCdn {
    private val SPOT =
        Regex("""snapchat\.com/(?:@[\w.-]+/)?spotlight/([\w-]+)""", RegexOption.IGNORE_CASE)
    private val SHORT = Regex("""snapchat\.com/t/\w+""", RegexOption.IGNORE_CASE)

    fun claims(url: String): Boolean = SPOT.containsMatchIn(url) || SHORT.containsMatchIn(url)

    fun resolve(url: String): PageMedia? {
        if (!SNAPCHAT_CDN_FIRST.getBoolean()) return null
        // Measured on the phone 2026-12-22: 403 as a browser, 200 as a link preview.
        val html = PageHttp.text(url, PREVIEW) ?: return null
        val id = SPOT.find(url)?.groupValues?.get(1) ?: metaContent(html, "og:url")?.let { SPOT.find(it) }?.groupValues?.get(1)
        return parse(html, id ?: return null) { PageHttp.size(it, PLAIN) }
    }

    internal fun parse(html: String, id: String, sizeOf: (String) -> Long): PageMedia? {
        val file = metaContent(html, "og:video") ?: metaContent(html, "og:video:secure_url") ?: return null
        val name = metaContent(html, "og:title")?.removeSuffix(" on Snapchat").orEmpty()
        // og:image is the preview card, which Snapchat refuses to anybody but a preview reader.
        val still =
            Regex(""""thumbnailUrl"\s*:\s*"([^"]+)"""").find(html)?.groupValues?.get(1)?.unescapeUrl()
                ?: metaContent(html, "og:image")
        return PageMedia(
            // The id is long enough to break a file name; its start is already unique.
            id = id.take(24),
            title = titleFrom(metaContent(html, "og:description")?.takeUnless { "brought to you by" in it }, "Spotlight by $name"),
            uploader = name,
            thumbnail = still,
            headers = PLAIN,
            variants =
                listOf(PageVariant("snap", file, metaContent(html, "og:video:height")?.toIntOrNull() ?: 0, sizeOf(file))),
            items = listOf(PostItem(file, true, still)),
        )
    }
}
