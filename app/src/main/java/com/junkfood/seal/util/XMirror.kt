package com.junkfood.seal.util

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/**
 * The second mirror for X, vxTwitter: asked only after X itself and FixTweet have both said no.
 *
 * X shows restricted posts to nobody who is signed out, so those hang on a mirror alone. On
 * 2026-12-22 FixTweet answered 404 for one this service still had, video and all. It names one
 * rendition rather than the whole ladder, which is why it is asked last.
 */
internal object XMirror {
    fun tweet(id: String): JsonObject? {
        // This tier's own trouble must not replace what X said about the post.
        val said = PageHttp.lastFailure.get()
        val body =
            PageHttp.text(
                "https://api.vxtwitter.com/i/status/$id",
                // A browser's user agent gets a challenge page here; an app's own name does not.
                mapOf("User-Agent" to "Trawl (+https://github.com/uukjtisa/trawl)", "Accept" to "application/json"),
            )
        val post = body?.let(::parse)
        TrawlLog.i("XMirror: $id " + if (post == null) "had nothing either" else "answered")
        if (said != null) PageHttp.lastFailure.set(said)
        return post
    }

    /** In the shape [XGuest] hands on, so one reader serves both. */
    internal fun parse(body: String): JsonObject? {
        val root = JsonWalk.parse(body)
        val media = root["media_extended"].items.mapNotNull(::item)
        if (media.isEmpty()) return null
        fun str(s: String?): JsonElement = JsonPrimitive(s.orEmpty())
        return buildJsonObject {
            put("__typename", str("Tweet"))
            put("text", str(root["text"].text))
            put("mediaDetails", JsonArray(media))
            put(
                "user",
                buildJsonObject {
                    put("screen_name", str(root["user_screen_name"].text))
                    put("name", str(root["user_name"].text))
                },
            )
        }
    }

    private fun item(m: JsonElement): JsonObject? {
        val url = m["url"].text ?: return null
        val picture = m["type"].text == "image"
        return buildJsonObject {
            put("media_url_https", JsonPrimitive(if (picture) url else m["thumbnail_url"].text.orEmpty()))
            if (!picture) {
                val clip = buildJsonObject {
                    put("content_type", JsonPrimitive("video/mp4"))
                    // No bitrate given; the pixel count orders and names it just as well.
                    put("bitrate", JsonPrimitive(m["size"]["width"].int * m["size"]["height"].int))
                    put("url", JsonPrimitive(url))
                }
                put("video_info", buildJsonObject { put("variants", JsonArray(listOf(clip))) })
            }
        }
    }
}
