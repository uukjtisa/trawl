package com.junkfood.seal.util

// NEW FILE (Trawl project, 2026-08-25). Not inherited from upstream.
//
// Which engine is going to handle a link, decided BEFORE the configure sheet opens so the sheet
// can offer the right choices for it.
//
// WHY THIS IS A HOST CHECK AND NOT A NETWORK PROBE. The obvious design is to resolve the link up
// front and report what came back. That would be honest but it would put a full page fetch in
// front of every configure sheet, including the thousand-plus sites where the answer is always
// "yt-dlp" -- seconds of latency to learn something a regex already knows.
//
// So the route is a claim, not a result: it says which engine will be TRIED first. The real
// resolve still happens on download, and still falls back to yt-dlp when it comes up empty. The
// UI's wording carries that distinction.
//
// ONE REGISTRY, READ BY EVERYTHING. DirectResolvers.all is the only place a supported platform is
// named. The router iterates it, the onboarding renders it, and anything else that needs the list
// asks for it. Adding a resolver is one entry here plus the resolver itself -- nothing else has a
// hardcoded "X and TikTok" in it to fall out of date, which is exactly what the first version of
// the onboarding copy did.

import com.junkfood.seal.util.PreferenceUtil.getBoolean

/** The engines a link can be handed to. */
enum class DownloadProvider(val label: String) {
    /** One of Trawl's own resolvers. */
    TRAWL_DIRECT("Trawl direct"),

    /** Everything else, which is most things. */
    YT_DLP("yt-dlp"),
}

/**
 * Every platform Trawl can resolve without yt-dlp's extractor.
 *
 * The single source of truth. If you are about to write a platform name in a string resource or a
 * when-branch, add it here instead and read it from here.
 */
object DirectResolvers {

    /**
     * @param platform what a person calls the site, shown in the UI verbatim.
     * @param claims whether this resolver handles the URL. Host matching only, no I/O.
     * @param key the preference behind the user's switch, read fresh each time.
     * @param page the resolver, for the sites that answer with a [PageMedia]. X and TikTok came
     *   first and have their own media types, so DownloadUtil calls those two by name.
     * @param post every picture and clip of a post, for the picker. The same call as [page]
     *   wherever that already carries them.
     */
    data class Entry(
        val platform: String,
        val claims: (String) -> Boolean,
        val key: String,
        val page: ((String) -> PageMedia?)? = null,
        val post: ((String) -> PageMedia?)? = page,
    ) {
        fun enabled(): Boolean = key.getBoolean()
    }

    val all: List<Entry> =
        listOf(
            Entry(
                platform = "TikTok",
                claims = { TikTokCdn.isTikTok(it) },
                key = TIKTOK_CDN_FIRST,
                post = TikTokCdn::post,
            ),
            Entry(
                platform = "X / Twitter",
                claims = { TwitterCdn.isTweet(it) },
                key = X_CDN_FIRST,
                post = TwitterCdn::post,
            ),
            Entry(
                platform = "Facebook",
                claims = { FacebookCdn.isFacebook(it) },
                key = FACEBOOK_CDN_FIRST,
                page = FacebookCdn::resolve,
            ),
            Entry(
                platform = "Newgrounds",
                claims = { NewgroundsCdn.isNewgrounds(it) },
                key = NEWGROUNDS_CDN_FIRST,
                page = NewgroundsCdn::resolve,
            ),
            Entry(
                platform = "Instagram",
                claims = { InstagramCdn.claims(it) },
                key = INSTAGRAM_CDN_FIRST,
                page = InstagramCdn::resolve,
            ),
            Entry(
                platform = "Threads",
                claims = { ThreadsCdn.claims(it) },
                key = THREADS_CDN_FIRST,
                page = ThreadsCdn::resolve,
            ),
            Entry(
                platform = "Reddit",
                claims = { RedditCdn.claims(it) },
                key = REDDIT_CDN_FIRST,
                page = RedditCdn::resolve,
            ),
            Entry(
                platform = "Pinterest",
                claims = { PinterestCdn.claims(it) },
                key = PINTEREST_CDN_FIRST,
                page = PinterestCdn::resolve,
            ),
            Entry(
                platform = "Bluesky",
                claims = { BlueskyCdn.claims(it) },
                key = BLUESKY_CDN_FIRST,
                page = BlueskyCdn::resolve,
            ),
            Entry(
                platform = "Tumblr",
                claims = { TumblrCdn.claims(it) },
                key = TUMBLR_CDN_FIRST,
                page = TumblrCdn::resolve,
            ),
            Entry(
                platform = "Snapchat",
                claims = { SnapchatCdn.claims(it) },
                key = SNAPCHAT_CDN_FIRST,
                page = SnapchatCdn::resolve,
            ),
            Entry(
                platform = "Twitch",
                claims = { TwitchCdn.claims(it) },
                key = TWITCH_CDN_FIRST,
                page = TwitchCdn::resolve,
            ),
            Entry(
                platform = "Kick",
                claims = { KickCdn.claims(it) },
                key = KICK_CDN_FIRST,
                page = KickCdn::resolve,
            ),
            Entry(
                platform = "Imgur",
                claims = { ImgurCdn.claims(it) },
                key = IMGUR_CDN_FIRST,
                page = ImgurCdn::resolve,
            ),
            Entry(
                platform = "Streamable",
                claims = { StreamableCdn.claims(it) },
                key = STREAMABLE_CDN_FIRST,
                page = StreamableCdn::resolve,
            ),
            Entry(
                platform = "PornHub",
                claims = { PornHubCdn.isPornHub(it) },
                key = PORNHUB_CDN_FIRST,
                page = PornHubCdn::resolve,
            ),
            // LAST in the list, because DownloadRoutes.of takes the FIRST entry that claims and
            // this one claims by URL shape rather than by host. A Facebook video URL ending in
            // .mp4 has to be recognised as Facebook, not as an anonymous file.
            Entry(
                platform = "Direct link",
                claims = { DirectFileCdn.isDirectCandidate(it) },
                key = DIRECT_FILE_FIRST,
                page = DirectFileCdn::resolve,
            ),
        )

    /**
     * The entry that answers for [url], or null for yt-dlp.
     *
     * The only lookup there is. A second list used to live beside the page resolvers, and a site
     * added to one and not the other claimed a link nothing resolved.
     */
    fun of(url: String): Entry? = all.firstOrNull { it.claims(url) && it.enabled() }

    /** The platform names, for anywhere that wants to list them. */
    fun platforms(): List<String> = all.map { it.platform }
}

sealed interface DownloadRoute {

    /**
     * A Trawl resolver claims this host and is switched on.
     *
     * [audioConvertible] is what the configure sheet keys its audio section off. Both current
     * resolvers hand back a progressive MP4, which ffmpeg can transcode to anything, so both are
     * convertible. A future resolver returning an HLS playlist would set this false rather than
     * offering an option that cannot work.
     */
    data class Direct(
        val platform: String,
        val audioConvertible: Boolean = true,
    ) : DownloadRoute

    /** No resolver of ours claims it, or the user turned the one that does off. */
    data object YtDlp : DownloadRoute

    val isDirect: Boolean
        get() = this is Direct
}

object DownloadRoutes {

    /**
     * Which engine will be tried first for [url].
     *
     * Pure and instant: no I/O, so it is safe to call from composition on every recomposition.
     * Honours each resolver's switch, because a user who turned one off should see the plain
     * yt-dlp sheet rather than a promise the download will not keep.
     */
    fun of(url: String): DownloadRoute =
        DirectResolvers.of(url)
            ?.let { DownloadRoute.Direct(it.platform) } ?: DownloadRoute.YtDlp
}
