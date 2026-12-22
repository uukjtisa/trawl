package com.junkfood.seal.util

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.

import java.net.URLEncoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/**
 * Reads a post the way x.com does for somebody who is not signed in: a guest token, then the
 * site's own query for one post.
 *
 * The syndication endpoint this replaces answers 403 for every post since December 2026 (measured
 * 2026-12-22 on seven header sets, from a PC and a phone). The bearer is the public one x.com's
 * web page ships; it identifies the site, not a person.
 */
internal object XGuest {
    private const val BEARER =
        "AAAAAAAAAAAAAAAAAAAAANRILgAAAAAAnNwIzUejRCOuH5E6I8xnZz4puTs%3D1Zv7ttfk8LF81IUq16cHjhLTvJu4FA33AGWWjCpTnA"
    private const val QUERY =
        "https://x.com/i/api/graphql/2ICDjqPd81tulZcYrtpTuQ/TweetResultByRestId"
    private const val TOKEN_LIFE_MS = 60 * 60 * 1000L

    private val ON =
        ("creator_subscriptions_tweet_preview_api_enabled tweetypie_unmention_optimization_enabled " +
                "responsive_web_edit_tweet_api_enabled " +
                "graphql_is_translatable_rweb_tweet_is_translatable_enabled " +
                "view_counts_everywhere_api_enabled longform_notetweets_consumption_enabled " +
                "freedom_of_speech_not_reach_fetch_enabled standardized_nudges_misinfo " +
                "tweet_with_visibility_results_prefer_gql_limited_actions_policy_enabled " +
                "longform_notetweets_rich_text_read_enabled longform_notetweets_inline_media_enabled " +
                "responsive_web_graphql_exclude_directive_enabled " +
                "responsive_web_graphql_timeline_navigation_enabled")
            .split(' ')
    private val OFF =
        ("responsive_web_twitter_article_tweet_consumption_enabled tweet_awards_web_tipping_enabled " +
                "verified_phone_label_enabled responsive_web_media_download_video_enabled " +
                "responsive_web_graphql_skip_user_profile_image_extensions_enabled " +
                "responsive_web_enhance_cards_enabled")
            .split(' ')

    private val features =
        (ON.map { "\"$it\":true" } + OFF.map { "\"$it\":false" }).joinToString(",", "{", "}")

    @Volatile private var token: Pair<Long, String>? = null

    /** The post in the shape the syndication endpoint used, which the parsers here read. */
    fun tweet(id: String): JsonObject? = query(id) ?: run {
        // Once more with a fresh token: they are also withdrawn early.
        if (token == null) return null
        token = null
        query(id)
    }

    private fun query(id: String): JsonObject? {
        val guest = guestToken() ?: return null
        val variables =
            """{"tweetId":"$id","withCommunity":false,"includePromotedContent":false,"withVoice":false}"""
        val body =
            PageHttp.text(
                "$QUERY?variables=${q(variables)}&features=${q(features)}",
                headers() + ("x-guest-token" to guest),
            ) ?: return null
        return parse(body)
    }

    private fun headers() =
        mapOf("User-Agent" to DESKTOP_UA, "Authorization" to "Bearer $BEARER", "Accept" to "application/json")

    private fun guestToken(): String? {
        token?.let { (at, value) -> if (System.currentTimeMillis() - at < TOKEN_LIFE_MS) return value }
        val body = PageHttp.postJson("https://api.x.com/1.1/guest/activate.json", "", headers())
        return body
            ?.let { JsonWalk.parse(it)["guest_token"].text }
            ?.also { token = System.currentTimeMillis() to it }
    }

    private fun q(s: String) = URLEncoder.encode(s, "UTF-8")

    internal fun parse(body: String): JsonObject? {
        val result = JsonWalk.parse(body)["data"]["tweetResult"]["result"]
        if (result == null) {
            PageHttp.lastFailure.set("X says this post is deleted or not public")
            return null
        }
        val kind = result["__typename"].text
        if (kind == "TweetUnavailable" || kind == "TweetTombstone" || result["tombstone"] != null) {
            PageHttp.lastFailure.set(
                when (val reason = result["reason"].text) {
                    "NsfwLoggedOut",
                    "NsfwViewerHasNoStatedAge" -> "X only shows this post to people signed in (age-restricted)"
                    "Protected" -> "this account is private"
                    else ->
                        result["tombstone"]["text"]["text"].text
                            ?: reason
                            ?: "X only shows this post to people signed in"
                }
            )
            return null
        }
        val post = result["tweet"] ?: result
        return flatten(post)?.let { flat ->
            val quoted = post["quoted_status_result"]["result"]
            val inner = (quoted["tweet"] ?: quoted)?.let(::flatten)
            if (inner == null) flat else JsonObject(flat + ("quoted_tweet" to inner))
        }
    }

    private fun flatten(post: JsonElement): JsonObject? {
        val legacy = post["legacy"] ?: return null
        val user = post["core"]["user_results"]["result"]
        // The name moved from "legacy" to "core" for some accounts.
        fun name(key: String): JsonElement =
            JsonPrimitive(user["legacy"][key].text ?: user["core"][key].text.orEmpty())
        return buildJsonObject {
            put("__typename", JsonPrimitive("Tweet"))
            put("text", legacy["full_text"] ?: JsonNull)
            put("mediaDetails", legacy["extended_entities"]["media"] ?: JsonNull)
            put(
                "user",
                buildJsonObject {
                    put("screen_name", name("screen_name"))
                    put("name", name("name"))
                },
            )
        }
    }
}
