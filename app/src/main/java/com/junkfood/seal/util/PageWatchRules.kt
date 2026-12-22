package com.junkfood.seal.util

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.
//
// What a page's requests say about its video. The method is RedDot's (the same author's browser
// extension): never learn the site, watch what its player asks for, and make every find prove
// itself. Measured with tools/probe_page.py on 2026-12-22: of ten pages yt-dlp could not read, it
// found the video on nine.

import kotlin.math.abs

internal object PageWatchRules {
    enum class Kind {
        /** A streaming playlist, HLS or DASH. */
        LIST,
        FILE,
    }

    /** The largest player on the page, as the page itself describes it. */
    data class Player(val src: String, val seconds: Double, val area: Double, val frame: String)

    /** A request that proved to be media. [seconds] and [height] are 0 when it does not say. */
    data class Found(
        val url: String,
        val kind: Kind,
        val headers: Map<String, String> = emptyMap(),
        val seconds: Double = 0.0,
        val variants: List<PageVariant> = emptyList(),
        /** Holds every quality, not one of them. */
        val master: Boolean = false,
        /** The single qualities a master lists: the same video, not others. */
        val parts: Set<String> = emptySet(),
    ) {
        val height: Int
            get() = variants.maxOfOrNull { it.height } ?: 0
    }

    private val LIST = Regex("""\.(m3u8|mpd)([?#]|$)""", RegexOption.IGNORE_CASE)
    private val FILE =
        Regex("""\.(mp4|m4v|webm|mov|m4a|mp3|ogg|oga|opus|flac|wav)([?#]|$)""", RegexOption.IGNORE_CASE)
    private val PIECE =
        Regex(
            """\.(ts|m4s|m4f|cmf[va]|aac|vtt|key|js|css|png|jpe?g|webp|gif|svg|woff2?|json|html?)([?#]|$)""",
            RegexOption.IGNORE_CASE,
        )

    /** Refused, so that a player gives up on its ad and asks for the video itself. */
    private val AD =
        Regex(
            """doubleclick\.net|googlesyndication|googleadservices|2mdn\.net|imasdk\.googleapis|gvt1\.com|""" +
                """adnxs|moatads|spotx|teads|taboola|outbrain|amazon-adsystem|criteo|rubiconproject|""" +
                """pubmatic|freewheel|fwmrm|springserve|adsafeprotected|/vast[/.?]|/vpaid""",
            RegexOption.IGNORE_CASE,
        )

    /**
     * Players yt-dlp knows by name: the address of their frame is all it needs. Dailymotion's is not
     * one here: yt-dlp needs a browser's handshake for it, which its Android build does not have.
     */
    private val EMBED =
        Regex(
            """^https://(www\.)?(youtube(-nocookie)?\.com/embed/[\w-]{11}|player\.vimeo\.com/video/\d+|""" +
                """streamable\.com/[eo]/\w+|""" +
                """players\.brightcove\.net/.*videoId=|cdn\.jwplayer\.com/players/|""" +
                """(www\.)?facebook\.com/plugins/video|fast\.wistia\.(net|com)/embed/iframe)""",
            RegexOption.IGNORE_CASE,
        )

    fun isAd(url: String) = AD.containsMatchIn(url)

    fun isEmbed(url: String) = EMBED.containsMatchIn(url)

    /**
     * A link to YouTube itself. That is yt-dlp's alone: its player only ever asks for scrambled
     * pieces, so opening the page would take half a minute and find nothing.
     */
    fun isYouTubePage(url: String): Boolean {
        val host = url.substringAfter("://").substringBefore('/').substringBefore(':').lowercase()
        return host == "youtu.be" || host == "youtube.com" || host.endsWith(".youtube.com")
    }

    /** One video's own page there, which is all that yt-dlp needs. */
    fun isYouTubeVideo(url: String): Boolean {
        if (!isYouTubePage(url)) return false
        val path = url.substringAfter("://").substringAfter('/', "")
        return when {
            url.substringAfter("://").startsWith("youtu.be/") -> path.isNotEmpty()
            path.startsWith("watch") -> VIDEO_ID.containsMatchIn(path)
            else -> path.startsWith("shorts/") || path.startsWith("live/")
        }
    }

    private val VIDEO_ID = Regex("""[?&](v|id|video|vid|viewkey)=([^&#]+)""", RegexOption.IGNORE_CASE)

    /** Whether a site that rewrote its address is still showing the same video. */
    fun sameVideo(before: String, now: String): Boolean =
        before.substringBefore('?') == now.substringBefore('?') &&
            VIDEO_ID.find(before)?.groupValues?.get(2) == VIDEO_ID.find(now)?.groupValues?.get(2)

    /** Its player asks for scrambled pieces, so yt-dlp is the only way. Others are better read here. */
    fun isYouTube(url: String) = isEmbed(url) && "youtube" in url.substringBefore("/embed/")

    fun kindOf(url: String, headers: Map<String, String>): Kind? =
        when {
            !url.startsWith("http") || isAd(url) || ".googlevideo.com/" in url -> null
            LIST.containsMatchIn(url) -> Kind.LIST
            PIECE.containsMatchIn(url) -> null
            FILE.containsMatchIn(url) -> Kind.FILE
            // A player's own request asks for a file from its first byte to its last.
            headers.any { it.key.equals("Range", true) && it.value.startsWith("bytes=0-") } -> Kind.FILE
            else -> null
        }

    // ---------------------------------------------------------------- playlists

    private val EXTINF = Regex("""#EXTINF:([\d.]+)""")
    private val LOCKED =
        Regex("""SAMPLE-AES|com\.apple\.streamingkeydelivery|urn:uuid:edef8ba9|ContentProtection""", RegexOption.IGNORE_CASE)
    private val MPD_LENGTH = Regex("""mediaPresentationDuration="PT(?:(\d+)H)?(?:(\d+)M)?(?:([\d.]+)S)?"""")
    private val MPD_HEIGHT = Regex("""\bheight="(\d+)"""")

    fun isMaster(text: String) = "#EXT-X-STREAM-INF" in text

    /** The first quality listed in a master playlist: any of them says how long the video is. */
    fun firstChild(master: String): String? =
        master
            .lineSequence()
            .map { it.trim() }
            .dropWhile { !it.startsWith("#EXT-X-STREAM-INF") }
            .firstOrNull { it.isNotEmpty() && !it.startsWith("#") }

    private val URI_IN_TAG = Regex("""URI="([^"]+)"""")

    /** The same playlist with every address written out in full, so that it works from anywhere. */
    fun standalone(playlist: String, base: String): String {
        fun full(ref: String) = runCatching { java.net.URI(base).resolve(ref).toString() }.getOrDefault(ref)
        return playlist.lineSequence().joinToString("\n") { raw ->
            val line = raw.trim()
            when {
                line.isEmpty() -> line
                line.startsWith("#") -> URI_IN_TAG.replace(line) { "URI=\"${full(it.groupValues[1])}\"" }
                else -> full(line)
            }
        }
    }

    /** Protected video cannot be saved, and a live one never ends. */
    fun canSave(text: String): Boolean =
        when {
            LOCKED.containsMatchIn(text) -> false
            text.trimStart().startsWith("#EXTM3U") -> isMaster(text) || "#EXT-X-ENDLIST" in text
            "<MPD" in text -> "type=\"dynamic\"" !in text
            else -> false
        }

    fun seconds(text: String): Double =
        MPD_LENGTH.find(text)?.let { m ->
            val (h, min, s) = m.destructured
            (h.toIntOrNull() ?: 0) * 3600.0 + (min.toIntOrNull() ?: 0) * 60 + (s.toDoubleOrNull() ?: 0.0)
        } ?: EXTINF.findAll(text).sumOf { it.groupValues[1].toDoubleOrNull() ?: 0.0 }

    /** Every quality in the playlist, best first. One unnamed entry when it does not list any. */
    fun variants(text: String, url: String): List<PageVariant> {
        val fromMpd =
            MPD_HEIGHT.findAll(text).mapNotNull { it.groupValues[1].toIntOrNull() }.distinct()
                .sortedDescending()
                .map { h -> PageVariant("pg-${h}p", url, h, 0L, "bv*[height<=$h]+ba/b[height<=$h]/b") }
                .toList()
        return RedditCdn.ladder(text, url, "pg").ifEmpty { fromMpd }.ifEmpty {
            listOf(PageVariant("pg", url, 0, 0L))
        }
    }

    /** Every address a master playlist points at, without what changes from visit to visit. */
    fun parts(master: String, base: String): Set<String> {
        val whole = standalone(master, base)
        val inTags = URI_IN_TAG.findAll(whole).map { it.groupValues[1] }
        return (whole.lineSequence().filter { it.startsWith("http") } + inTags).map(::bare).toSet()
    }

    // ---------------------------------------------------------------- one of several

    private const val MARK = "#trawl-"

    /** The same for one video however its address is signed this time. */
    fun markFor(mediaUrl: String): String = Integer.toHexString(bare(mediaUrl).hashCode())

    fun marked(page: String, mediaUrl: String): String = unmarked(page) + MARK + markFor(mediaUrl)

    fun markOf(url: String): String? = url.substringAfter(MARK, "").ifEmpty { null }

    fun unmarked(url: String): String = url.substringBefore(MARK)

    /** Each video once: not a master's own qualities, and not one address seen twice. */
    fun distinct(found: List<Found>): List<Found> {
        val parts = found.flatMapTo(HashSet()) { it.parts }
        val sorted =
            found
                .filter { bare(it.url) !in parts }
                .distinctBy { bare(it.url) }
                .sortedWith(
                    compareByDescending<Found> { it.master }
                        .thenByDescending { it.seconds }
                        .thenByDescending { it.height }
                )
        // Two playlists of one host, equally long to a fraction of a second: qualities of one video.
        val each = ArrayList<Found>()
        sorted.forEach { f ->
            val twin = each.any { f.seconds > 0 && host(it.url) == host(f.url) && abs(it.seconds - f.seconds) < 0.2 }
            if (!twin) each += f
        }
        return each.sortedWith(compareByDescending<Found> { it.seconds }.thenByDescending { it.height })
    }

    private fun host(url: String) = url.substringAfter("://").substringBefore('/')

    /**
     * The one to take without asking anybody, or null when a person has to say: several videos, and
     * no player that tells which one is the page's own.
     */
    fun sure(found: List<Found>, player: Player?): Found? {
        val best = pick(found, player) ?: return null
        val known = (player?.seconds ?: 0.0) > 0 || bare(player?.src.orEmpty()) == bare(best.url)
        return best.takeIf { known || distinct(found).size <= 1 }
    }

    // ---------------------------------------------------------------- choosing

    private fun bare(url: String) = url.substringBefore('?').substringBefore('#')

    /**
     * Which of the finds is the page's own video. The rest are previews of other videos, single
     * qualities of this one, or whatever plays before it.
     *
     * Null rather than a guess when the player says how long its video is and nothing fits: a wrong
     * video that looks right is worse than none.
     */
    fun pick(found: List<Found>, player: Player?): Found? {
        val length = player?.seconds ?: 0.0
        fun own(f: Found) = player != null && bare(player.src) == bare(f.url)
        fun fits(f: Found) = length > 0 && f.seconds > 0 && abs(f.seconds - length) <= maxOf(2.0, length * 0.02)
        return found
            .filter { own(it) || length <= 0 || it.seconds <= 0 || fits(it) }
            .sortedWith(
                compareByDescending<Found> { own(it) }
                    .thenByDescending { fits(it) }
                    .thenByDescending { it.master }
                    .thenByDescending { it.kind == Kind.LIST && it.height > 0 }
                    .thenByDescending { if (length > 0) 0.0 else it.seconds }
                    .thenByDescending { it.height }
            )
            .firstOrNull()
    }
}
