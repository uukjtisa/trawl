package com.junkfood.seal.util

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.
//
// Instagram and Threads. One file because they are one page format: the post page carries its media
// as JSON in <script type="application/json"> blocks, and both sites use the same media object.
//
// MEASURED 2026-12-22. Both answer without a login, but only to a request shaped like a person
// opening a link (NAVIGATION). Instagram's GraphQL endpoint answers 401 "please wait a few
// minutes", its /embed/ page no longer carries the media, and a chat bot's user agent gets a page
// without it on both sites.
//
// The media object is found by its shape and shortcode, not by its path: the path is a chain of
// module indexes ("require.0.3.0.__bbox.require.5.3...") that moves between two posts.

import com.junkfood.seal.util.PreferenceUtil.getBoolean
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

internal object MetaPage {
    private val SCRIPT =
        Regex(
            """<script type="application/json"[^>]*>(.*?)</script>""",
            RegexOption.DOT_MATCHES_ALL,
        )

    /** The post with this shortcode, out of a page that also carries suggested posts. */
    fun find(html: String, code: String): JsonObject? =
        SCRIPT.findAll(html)
            .map { it.groupValues[1] }
            .filter { code in it && ("video_versions" in it || "image_versions2" in it) }
            .flatMap { JsonWalk.objects(JsonWalk.parse(it)) }
            .firstOrNull { it["code"].text == code && (videos(it).isNotEmpty() || image(it) != null) }

    private fun videos(media: JsonElement?): List<JsonElement> =
        media["video_versions"].items.filter { it["url"].text != null }

    private fun image(media: JsonElement?): String? =
        media["image_versions2"]["candidates"].items.firstOrNull()["url"].text

    private fun item(media: JsonElement?): PostItem? {
        val still = image(media)
        val clip = videos(media).firstOrNull()["url"].text
        return when {
            clip != null -> PostItem(clip, isVideo = true, thumbnail = still)
            still != null -> PostItem(still, isVideo = false, thumbnail = still)
            else -> null
        }
    }

    /** [sizeOf] is passed in so the parsing can be tested without a network. */
    fun media(post: JsonObject, code: String, site: String, sizeOf: (String) -> Long): PageMedia? {
        val carousel = post["carousel_media"].items
        val items = carousel.mapNotNull(::item).ifEmpty { listOfNotNull(item(post)) }
        if (items.isEmpty()) return null
        // The ladder of the post's video, or of the first clip in a carousel.
        val source = if (videos(post).isNotEmpty()) post else carousel.firstOrNull { videos(it).isNotEmpty() }
        val prefix = site.take(2).lowercase()
        val variants =
            videos(source)
                .distinctBy { it["url"].text!!.substringBefore('?') }
                .mapIndexed { i, v ->
                    val url = v["url"].text!!
                    // Instagram states no height per version. The first is the full one.
                    val stated = v["height"].int
                    val height = if (stated > 0) stated else if (i == 0) source["original_height"].int else 0
                    PageVariant("$prefix-${i + 1}", url, height, sizeOf(url))
                }
        val caption = post["caption"]["text"].text
        val user = post["user"]["username"].text.orEmpty()
        return PageMedia(
            id = code,
            title = titleFrom(caption, if (user.isBlank()) "$site $code" else "$site by $user"),
            uploader = user,
            thumbnail = image(post) ?: items.first().thumbnail,
            headers = mapOf("User-Agent" to DESKTOP_UA),
            variants = variants,
            items = items,
            durationSeconds = source["video_duration"].int,
        )
    }

    fun resolve(pageUrl: String, code: String, site: String): PageMedia? {
        val html = PageHttp.text(pageUrl, NAVIGATION) ?: return null
        val post = find(html, code)
        if (post == null) {
            TrawlLog.i("$site: $code page carried no media (private, removed or login only)")
            return null
        }
        return media(post, code, site) { PageHttp.size(it, mapOf("User-Agent" to DESKTOP_UA)) }
            ?.also { TrawlLog.i("$site: $code resolved ${it.variants.size} rungs, ${it.items.size} items") }
    }
}

object InstagramCdn {
    private val POST =
        Regex("""instagram\.com/(?:[\w.]+/)?(?:p|reels?|tv)/([\w-]{5,})""", RegexOption.IGNORE_CASE)
    private val SHARE =
        Regex("""instagram\.com/share/(?:p/|reel/)?[\w-]+""", RegexOption.IGNORE_CASE)

    fun claims(url: String): Boolean = POST.containsMatchIn(url) || SHARE.containsMatchIn(url)

    fun code(url: String): String? = POST.find(url)?.groupValues?.get(1)

    fun resolve(url: String): PageMedia? {
        if (!INSTAGRAM_CDN_FIRST.getBoolean()) return null
        // The app's newer share links hide the shortcode behind a redirect.
        val code = code(url) ?: PageHttp.finalUrl(url)?.let(::code) ?: return null
        return MetaPage.resolve("https://www.instagram.com/p/$code/", code, "Instagram")
    }
}

object ThreadsCdn {
    private val POST =
        Regex("""threads\.(?:net|com)/(@[\w.]+)/post/([\w-]{5,})""", RegexOption.IGNORE_CASE)
    private val SHORT = Regex("""threads\.(?:net|com)/t/([\w-]{5,})""", RegexOption.IGNORE_CASE)

    fun claims(url: String): Boolean = POST.containsMatchIn(url) || SHORT.containsMatchIn(url)

    fun resolve(url: String): PageMedia? {
        if (!THREADS_CDN_FIRST.getBoolean()) return null
        val post =
            POST.find(url) ?: PageHttp.finalUrl(url)?.let { POST.find(it) } ?: return null
        val (user, code) = post.destructured
        return MetaPage.resolve("https://www.threads.com/$user/post/$code", code, "Threads")
    }
}
