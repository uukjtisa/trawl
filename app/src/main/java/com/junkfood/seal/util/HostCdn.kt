package com.junkfood.seal.util

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.
//
// Clip and file hosts with a public endpoint: Twitch, Kick, Imgur and Streamable. Measured on
// 2026-12-22. Kick's API lists its past broadcasts but leaves their file empty, so Kick is clips
// only.

import com.junkfood.seal.util.PreferenceUtil.getBoolean
import java.net.URLEncoder

private val PLAIN = mapOf("User-Agent" to DESKTOP_UA)

private val AS_JSON = PLAIN + mapOf("Accept" to "application/json")

private fun q(value: String): String = URLEncoder.encode(value, "UTF-8")

// ---------------------------------------------------------------------------- Twitch

/** The query endpoint the site itself uses, with the client id its web page sends. */
object TwitchCdn {
    private const val CLIENT_ID = "kimne78kx3ncx6brgo4mv6wki5h1ko"
    private const val TOKEN_FOR = """params:{platform:"web",playerBackend:"mediaplayer",playerType:"site"}"""
    private val CLIP =
        Regex(
            """(?:clips\.twitch\.tv/(?:embed\?clip=)?|twitch\.tv/\w+/clip/)([\w-]{5,})""",
            RegexOption.IGNORE_CASE,
        )
    private val VOD = Regex("""twitch\.tv/(?:videos|\w+/v(?:ideo)?)/(\d+)""", RegexOption.IGNORE_CASE)

    fun claims(url: String): Boolean = CLIP.containsMatchIn(url) || VOD.containsMatchIn(url)

    fun resolve(url: String): PageMedia? {
        if (!TWITCH_CDN_FIRST.getBoolean()) return null
        VOD.find(url)?.let { return vod(it.groupValues[1]) }
        val slug = CLIP.find(url)?.groupValues?.get(1) ?: return null
        val body =
            query(
                """{clip(slug:"$slug"){title broadcaster{displayName} thumbnailURL durationSeconds """ +
                    """playbackAccessToken($TOKEN_FOR){signature value} """ +
                    """videoQualities{quality sourceURL}}}"""
            ) ?: return null
        return parseClip(body, slug) { PageHttp.size(it, PLAIN) }
    }

    private fun query(graph: String): String? =
        PageHttp.postJson(
            "https://gql.twitch.tv/gql",
            """{"query":"${graph.replace("\"", "\\\"")}"}""",
            PLAIN + mapOf("Client-ID" to CLIENT_ID),
        )

    internal fun parseClip(body: String, slug: String, sizeOf: (String) -> Long): PageMedia? {
        val clip = JsonWalk.parse(body)["data"]["clip"] ?: return null
        val sig = clip["playbackAccessToken"]["signature"].text ?: return null
        val token = clip["playbackAccessToken"]["value"].text ?: return null
        val variants =
            clip["videoQualities"].items
                .mapNotNull { v ->
                    val source = v["sourceURL"].text ?: return@mapNotNull null
                    val h = v["quality"].int
                    val signed = "$source?sig=$sig&token=${q(token)}"
                    PageVariant("tw-${h}p", signed, h, sizeOf(signed))
                }
                .sortedByDescending { it.height }
        if (variants.isEmpty()) return null
        val still = clip["thumbnailURL"].text
        return PageMedia(
            id = slug,
            title = titleFrom(clip["title"].text, "Twitch clip"),
            uploader = clip["broadcaster"]["displayName"].text.orEmpty(),
            thumbnail = still,
            headers = PLAIN,
            variants = variants,
            items = listOf(PostItem(variants.first().url, true, still)),
            durationSeconds = clip["durationSeconds"].int,
        )
    }

    private fun vod(id: String): PageMedia? {
        val body =
            query(
                """{video(id:"$id"){title lengthSeconds owner{displayName} """ +
                    """previewThumbnailURL(width:640,height:360)} """ +
                    """videoPlaybackAccessToken(id:"$id",$TOKEN_FOR){signature value}}"""
            ) ?: return null
        val data = JsonWalk.parse(body)["data"]
        val access = data["videoPlaybackAccessToken"]
        val playlist =
            "https://usher.ttvnw.net/vod/$id.m3u8?allow_source=true" +
                "&nauth=${q(access["value"].text ?: return null)}" +
                "&nauthsig=${access["signature"].text ?: return null}"
        // Refused for a subscriber-only broadcast: no result, and yt-dlp says why.
        val variants = PageHttp.text(playlist, PLAIN)?.let { RedditCdn.ladder(it, playlist, "tw") }.orEmpty()
        if (variants.isEmpty()) return null
        return PageMedia(
            id = id,
            title = titleFrom(data["video"]["title"].text, "Twitch $id"),
            uploader = data["video"]["owner"]["displayName"].text.orEmpty(),
            thumbnail = data["video"]["previewThumbnailURL"].text,
            headers = PLAIN,
            variants = variants,
            durationSeconds = data["video"]["lengthSeconds"].int,
        )
    }
}

// ---------------------------------------------------------------------------- Kick

object KickCdn {
    private val CLIP = Regex("""kick\.com/\S*\b(clip_[A-Za-z0-9]+)""", RegexOption.IGNORE_CASE)

    fun claims(url: String): Boolean = CLIP.containsMatchIn(url)

    fun resolve(url: String): PageMedia? {
        if (!KICK_CDN_FIRST.getBoolean()) return null
        val id = CLIP.find(url)?.groupValues?.get(1) ?: return null
        return PageHttp.text("https://kick.com/api/v2/clips/$id", AS_JSON)
            ?.let { parse(it, id) { u -> PageHttp.size(u, PLAIN) } }
    }

    internal fun parse(body: String, id: String, sizeOf: (String) -> Long): PageMedia? {
        val clip = JsonWalk.parse(body)["clip"] ?: return null
        val file = clip["clip_url"].text ?: clip["video_url"].text ?: return null
        val still = clip["thumbnail_url"].text
        return PageMedia(
            id = id,
            title = titleFrom(clip["title"].text, "Kick clip"),
            uploader = clip["channel"]["username"].text ?: clip["creator"]["username"].text.orEmpty(),
            thumbnail = still,
            headers = PLAIN,
            // Newer clips are a playlist, which has no one size to ask for.
            variants = listOf(PageVariant("kick", file, 0, if (".m3u8" in file) 0L else sizeOf(file))),
            items = listOf(PostItem(file, true, still)),
            durationSeconds = clip["duration"].int,
        )
    }
}

// ---------------------------------------------------------------------------- Imgur

object ImgurCdn {
    private const val CLIENT_ID = "546c25a59c58ad7"
    private val LINK =
        Regex(
            """imgur\.com/(?:(?:a|gallery|t/[\w-]+|r/[\w-]+)/)?(?:[\w-]+-)?(\w{5,8})(?:[/?#.]|$)""",
            RegexOption.IGNORE_CASE,
        )

    fun claims(url: String): Boolean = LINK.containsMatchIn(url)

    fun resolve(url: String): PageMedia? {
        if (!IMGUR_CDN_FIRST.getBoolean()) return null
        val id = LINK.find(url)?.groupValues?.get(1) ?: return null
        // An album and a single picture have the same kind of link. Ask as a post, then as one.
        for (kind in listOf("posts", "media")) {
            val body =
                PageHttp.text(
                    "https://api.imgur.com/post/v1/$kind/$id?client_id=$CLIENT_ID&include=media,account",
                    AS_JSON,
                ) ?: continue
            parse(body, id) { PageHttp.size(it, PLAIN) }?.let { return it }
        }
        return null
    }

    internal fun parse(body: String, id: String, sizeOf: (String) -> Long): PageMedia? {
        val post = JsonWalk.parse(body) ?: return null
        val items =
            post["media"].items.mapNotNull { m ->
                val file = m["url"].text ?: return@mapNotNull null
                val moving =
                    m["type"].text == "video" || m["metadata"]["is_animated"].text == "true"
                // An animated GIF has an MP4 twin at the same address, a tenth of the size.
                val base = file.substringBeforeLast('.')
                PostItem(if (moving) "$base.mp4" else file, moving, "${base}l.jpg") to m["height"].int
            }
        if (items.isEmpty()) return null
        return PageMedia(
            id = id,
            title = titleFrom(post["title"].text, "Imgur $id"),
            uploader = post["account"]["username"].text.orEmpty(),
            thumbnail = items.first().first.thumbnail,
            headers = PLAIN,
            variants =
                items.filter { it.first.isVideo }.take(1).map { (i, h) ->
                    PageVariant("imgur", i.url, h, sizeOf(i.url))
                },
            items = items.map { it.first },
        )
    }
}

// ---------------------------------------------------------------------------- Streamable

object StreamableCdn {
    private val LINK = Regex("""streamable\.com/(?:[eos]/)?([a-z0-9]{4,8})(?:[/?#]|$)""", RegexOption.IGNORE_CASE)

    fun claims(url: String): Boolean = LINK.containsMatchIn(url)

    fun resolve(url: String): PageMedia? {
        if (!STREAMABLE_CDN_FIRST.getBoolean()) return null
        val id = LINK.find(url)?.groupValues?.get(1) ?: return null
        return PageHttp.text("https://api.streamable.com/videos/$id", AS_JSON)
            ?.let { parse(it, id) { u -> PageHttp.size(u, PLAIN) } }
    }

    internal fun parse(body: String, id: String, sizeOf: (String) -> Long): PageMedia? {
        val video = JsonWalk.parse(body) ?: return null
        val variants =
            listOf("original", "mp4", "mp4-mobile")
                .mapNotNull { key ->
                    val f = video["files"][key]
                    f["url"].text?.let { raw ->
                        val file = if (raw.startsWith("//")) "https:$raw" else raw
                        PageVariant("st-$key", file, f["height"].int, sizeOf(file))
                    }
                }
                .sortedByDescending { it.height }
        if (variants.isEmpty()) return null
        val still = video["thumbnail_url"].text?.let { if (it.startsWith("//")) "https:$it" else it }
        return PageMedia(
            id = id,
            title = titleFrom(video["title"].text, "Streamable $id"),
            uploader = "",
            thumbnail = still,
            headers = PLAIN,
            variants = variants,
            items = listOf(PostItem(variants.first().url, true, still)),
        )
    }
}
