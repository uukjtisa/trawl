package com.junkfood.seal.util

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.
//
// MEASURED 2026-12-22. Reddit answers 403 to every unauthenticated request that is not a browser
// running its scripts: the .json endpoints, old.reddit, the embed page. Two things still answer:
//   - the same .json with the person's own login cookies (tier 1);
//   - vxreddit, a public mirror made for chat previews, which names the post's v.redd.it id
//     (tier 2, the same arrangement as FixTweet for X).
// The media itself comes from v.redd.it, which needs neither. It is a streaming playlist holding
// every height with the sound in a separate track, so yt-dlp is handed the playlist and joins them.

import com.junkfood.seal.util.PreferenceUtil.getBoolean

object RedditCdn {
    private const val TAG = "RedditCdn"
    private val POST =
        Regex("""reddit\.com/(?:(?:r|u|user)/[\w-]+/)?comments/(\w+)""", RegexOption.IGNORE_CASE)
    private val SHARE = Regex("""reddit\.com/(?:r|u|user)/[\w-]+/s/\w+""", RegexOption.IGNORE_CASE)
    private val SHORT = Regex("""(?:^|//)(?:www\.)?redd\.it/(\w+)""", RegexOption.IGNORE_CASE)
    private val VIDEO =
        Regex("""(?:v\.redd\.it|reddit\.com/video)/(\w{8,})""", RegexOption.IGNORE_CASE)
    private val RESOLUTION = Regex("""RESOLUTION=(\d+)x(\d+)""")

    fun claims(url: String): Boolean = listOf(POST, SHARE, SHORT, VIDEO).any { it.containsMatchIn(url) }

    /** What a post turned out to hold, before its playlist is read. */
    internal data class Post(
        val id: String,
        val title: String,
        val uploader: String,
        val thumbnail: String?,
        val videoId: String?,
        val items: List<PostItem> = emptyList(),
    )

    fun resolve(url: String): PageMedia? {
        if (!REDDIT_CDN_FIRST.getBoolean()) return null
        VIDEO.find(url)?.groupValues?.get(1)?.let { id ->
            return media(Post(id, "Reddit $id", "", null, id))
        }
        val id =
            postId(url)
                ?: PageHttp.finalUrl(url)?.let(::postId)
                // Reddit refuses to follow its own share link for us; the mirror does it.
                ?: PageHttp.text(onMirror(url), BOT)?.let { metaContent(it, "og:url") }?.let(::postId)
                ?: return null
        val post = signedIn(id) ?: mirrored(id)
        if (post == null) TrawlLog.i("$TAG: $id not readable from Reddit or the mirror")
        return post?.let(::media)
    }

    fun postId(url: String): String? =
        (POST.find(url) ?: SHORT.find(url))?.groupValues?.get(1)

    private fun onMirror(url: String): String =
        "https://vxreddit.com/" + url.substringAfter("://").substringAfter('/').substringBefore('?')

    private val BOT =
        mapOf("User-Agent" to "Mozilla/5.0 (compatible; Discordbot/2.0; +https://discordapp.com)")

    private fun signedIn(id: String): Post? {
        if (UserCookies.headerFor("https://www.reddit.com/").isBlank()) return null
        return PageHttp.text("https://www.reddit.com/comments/$id/.json?raw_json=1", NAVIGATION)
            ?.let { parseJson(it, id) }
    }

    internal fun parseJson(body: String, id: String): Post? {
        val data =
            JsonWalk.parse(body).items.firstOrNull()["data"]["children"].items.firstOrNull()["data"]
                ?: return null
        // A crosspost holds nothing itself; its media sits on the post it points at.
        val source = data["crosspost_parent_list"].items.firstOrNull() ?: data
        val video =
            (source["secure_media"]["reddit_video"] ?: source["media"]["reddit_video"])["hls_url"]
                .text
                ?.let { VIDEO.find(it)?.groupValues?.get(1) }
        val metadata = source["media_metadata"]
        val gallery =
            source["gallery_data"]["items"].items.mapNotNull { g ->
                val still = metadata[g["media_id"].text.orEmpty()]["s"]
                (still["mp4"].text ?: still["u"].text ?: still["gif"].text)?.let {
                    PostItem(it, isVideo = still["mp4"].text != null, thumbnail = still["u"].text)
                }
            }
        val single =
            source["url_overridden_by_dest"].text
                ?.takeIf { source["post_hint"].text == "image" }
                ?.let { PostItem(it, isVideo = false, thumbnail = it) }
        val items = gallery.ifEmpty { listOfNotNull(single) }
        if (video == null && items.isEmpty()) return null
        return Post(
            id = id,
            title = titleFrom(data["title"].text, "Reddit $id"),
            uploader = data["author"].text.orEmpty(),
            thumbnail = source["preview"]["images"].items.firstOrNull()["source"]["url"].text,
            videoId = video,
            items = items,
        )
    }

    private fun mirrored(id: String): Post? =
        PageHttp.text("https://vxreddit.com/comments/$id", BOT)?.let { parseMirror(it, id) }

    internal fun parseMirror(html: String, id: String): Post? {
        val video =
            metaContent(html, "og:video")
                ?.let { runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }
                ?.let { VIDEO.find(it)?.groupValues?.get(1) }
        val image = metaContent(html, "og:image")
        val items =
            if (video == null && image != null) listOf(PostItem(image, isVideo = false, thumbnail = image))
            else emptyList()
        if (video == null && items.isEmpty()) return null
        return Post(
            id = id,
            title = titleFrom(metaContent(html, "og:title"), "Reddit $id"),
            uploader =
                metaContent(html, "og:site_name")
                    ?.let { Regex("""u/([\w-]+)""").find(it) }
                    ?.groupValues
                    ?.get(1)
                    .orEmpty(),
            thumbnail = image,
            videoId = video,
            items = items,
        )
    }

    private fun media(post: Post): PageMedia? {
        val playlist = post.videoId?.let { "https://v.redd.it/$it/HLSPlaylist.m3u8" }
        val variants =
            playlist?.let { p -> PageHttp.text(p, NAVIGATION)?.let { ladder(it, p) } }.orEmpty()
        if (variants.isEmpty() && post.items.isEmpty()) return null
        TrawlLog.i("$TAG: ${post.id} resolved ${variants.size} rungs, ${post.items.size} items")
        return PageMedia(
            id = post.id,
            title = post.title,
            uploader = post.uploader,
            thumbnail = post.thumbnail,
            headers = mapOf("User-Agent" to DESKTOP_UA),
            variants = variants,
            items = post.items,
        )
    }

    /** One rung per height, all of them the same playlist: the height goes in the selector. */
    internal fun ladder(playlist: String, url: String, prefix: String = "rd"): List<PageVariant> =
        RESOLUTION.findAll(playlist)
            .map { it.groupValues[1].toInt() to it.groupValues[2].toInt() }
            .distinctBy { it.second }
            .sortedByDescending { it.second }
            .map { (_, h) ->
                PageVariant("$prefix-${h}p", url, h, 0L, "bv*[height<=$h]+ba/b[height<=$h]/b")
            }
            .toList()
}
