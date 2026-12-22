package com.junkfood.seal.util

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.
//
// The parsing half of the site resolvers. The shapes were measured on 2026-12-22; ids, names and
// hosts are made up, because a checked-in link rots.

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteResolversTest {
    private val noSize: (String) -> Long = { 0L }

    private fun platform(url: String): String? =
        DirectResolvers.all.firstOrNull { it.claims(url) }?.platform

    @Test
    fun `each link goes to its own site, and only there`() {
        mapOf(
                "https://www.instagram.com/reel/AbCdEfGhIjK/?igsh=x" to "Instagram",
                "https://www.instagram.com/someone/p/AbCdEfGhIjK/" to "Instagram",
                "https://www.threads.com/@some.one/post/AbCdEfGhIjK" to "Threads",
                "https://www.reddit.com/r/videos/comments/6abcde/title/" to "Reddit",
                "https://www.reddit.com/r/videos/s/AbCdEf1234" to "Reddit",
                "https://v.redd.it/abcdefghijklm" to "Reddit",
                "https://redd.it/6abcde" to "Reddit",
                "https://www.pinterest.com/pin/123456789/" to "Pinterest",
                "https://pin.it/AbCdEf" to "Pinterest",
                "https://bsky.app/profile/some.bsky.social/post/3labcdefghijk" to "Bluesky",
                "https://someblog.tumblr.com/post/12345678/slug" to "Tumblr",
                "https://www.tumblr.com/someblog/12345678/slug" to "Tumblr",
                "https://www.snapchat.com/spotlight/W7_abcDEF" to "Snapchat",
                "https://www.snapchat.com/@some.one/spotlight/W7_abcDEF" to "Snapchat",
                "https://clips.twitch.tv/SomeFunnyClip-abc123" to "Twitch",
                "https://www.twitch.tv/someone/clip/SomeFunnyClip" to "Twitch",
                "https://www.twitch.tv/videos/123456789" to "Twitch",
                "https://kick.com/someone?clip=clip_01ABCDEF" to "Kick",
                "https://kick.com/someone/clips/clip_01ABCDEF" to "Kick",
                "https://imgur.com/gallery/some-long-title-aBcDeF1" to "Imgur",
                "https://i.imgur.com/aBcDeF1.mp4" to "Imgur",
                "https://streamable.com/abc12" to "Streamable",
                "https://cdn.example.com/a.mp4" to "Direct link",
            )
            .forEach { (url, site) -> assertEquals(url, site, platform(url)) }
        listOf(
                "https://www.youtube.com/watch?v=abcdefghijk",
                "https://www.instagram.com/someone/",
                "https://www.reddit.com/r/videos/",
                "https://www.twitch.tv/someone",
                "https://kick.com/someone",
            )
            .forEach { assertNull(it, platform(it)) }
    }

    @Test
    fun `titles are safe file names`() {
        assertEquals("a_b_ c", titleFrom("\n  a/b? c\nsecond line", "x"))
        assertEquals("x", titleFrom("  ", "x"))
        assertEquals(80, titleFrom("y".repeat(200), "x").length)
    }

    @Test
    fun `entities and meta tags`() {
        assertEquals("a & \"b\" 'c' \u2764", "a &amp; &quot;b&quot; &#39;c&#x27; &#10084;".unescapeHtml())
        assertEquals("T&T", metaContent("""<meta property="og:title" content="T&amp;T"/>""", "og:title"))
        assertEquals("T", metaContent("""<meta content="T" name="og:title">""", "og:title"))
    }

    private val instagram =
        """<script type="application/json" data-x>{"a":[{"code":"OTHER","video_versions":[{"url":"https://c/no.mp4"}]},
        {"b":{"code":"CODE1","caption":{"text":"Hello: world\nmore"},"user":{"username":"me"},"original_height":1280,
        "image_versions2":{"candidates":[{"url":"https://c/s.jpg"}]},"video_duration":9.6,
        "video_versions":[{"type":101,"url":"https://c/v1.mp4?a"},{"type":102,"url":"https://c/v1.mp4?b"},{"type":103,"url":"https://c/v2.mp4"}]}}]}</script>"""

    @Test
    fun `instagram finds the asked post and not a suggested one`() {
        val media = MetaPage.media(MetaPage.find(instagram, "CODE1")!!, "CODE1", "Instagram", noSize)!!
        assertEquals("Hello_ world", media.title)
        assertEquals("me", media.uploader)
        assertEquals(9, media.durationSeconds)
        assertEquals(listOf("https://c/v1.mp4?a", "https://c/v2.mp4"), media.variants.map { it.url })
        assertEquals(1280, media.best.height)
        assertNull(MetaPage.find(instagram, "MISSING"))
    }

    @Test
    fun `a carousel keeps every picture and clip in order`() {
        val html =
            """<script type="application/json">{"code":"CODE2","carousel_media":[
            {"image_versions2":{"candidates":[{"url":"https://c/1.jpg"}]}},
            {"original_height":640,"image_versions2":{"candidates":[{"url":"https://c/2.jpg"}]},"video_versions":[{"url":"https://c/2.mp4"}]}],
            "image_versions2":{"candidates":[{"url":"https://c/1.jpg"}]}}</script>"""
        val media = MetaPage.media(MetaPage.find(html, "CODE2")!!, "CODE2", "Instagram", noSize)!!
        assertEquals(listOf(false, true), media.items.map { it.isVideo })
        assertEquals(640, media.best.height)
    }

    @Test
    fun `reddit reads the mirror, its own json and the playlist`() {
        val mirror =
            RedditCdn.parseMirror(
                """<meta property="og:site_name" content="u/me on r/videos"/><meta property="og:title" content="Hi"/>
                <meta property="og:video" content="https://m/redditvideo.mp4?video_url=https%3A%2F%2Fv.redd.it%2Fabcdefghijk%2FHLS_1.m3u8"/>""",
                "6abc",
            )!!
        assertEquals("abcdefghijk", mirror.videoId)
        assertEquals("me", mirror.uploader)

        val own =
            RedditCdn.parseJson(
                """[{"data":{"children":[{"data":{"title":"Pics","author":"me","gallery_data":{"items":[{"media_id":"b"},{"media_id":"a"}]},
                "media_metadata":{"a":{"s":{"u":"https://i/a.jpg"}},"b":{"s":{"u":"https://i/b.jpg"}}}}}]}}]""",
                "6abc",
            )!!
        assertEquals(listOf("https://i/b.jpg", "https://i/a.jpg"), own.items.map { it.url })

        val rungs =
            RedditCdn.ladder("#EXT-X-STREAM-INF:RESOLUTION=238x432\nx\n#EXT-X-STREAM-INF:RESOLUTION=352x640\ny", "https://p")
        assertEquals(listOf(640, 432), rungs.map { it.height })
        assertTrue("+ba" in rungs.first().selector)
    }

    @Test
    fun `pinterest prefers the file over the playlist`() {
        val media =
            PinterestCdn.parse(
                """{"resource_response":{"data":{"title":"Origami ","videos":{"video_list":{
                "V_HLSV4":{"url":"https://p/x.m3u8","height":1280},"V_720P":{"url":"https://p/x.mp4","height":1280}}},
                "images":{"orig":{"url":"https://p/x.jpg"}}}}}""",
                "1",
                noSize,
            )!!
        assertEquals("https://p/x.mp4", media.best.url)
        assertEquals("Origami", media.title)
        assertNull(PinterestCdn.parse("""{"resource_response":{"data":null}}""", "1", noSize))
    }

    @Test
    fun `bluesky asks the author's server for the upload`() {
        val post =
            JsonWalk.parse(
                """{"author":{"did":"did:plc:abc","handle":"me.bsky.social"},"record":{"text":"Hi","embed":{"video":{"ref":{"${'$'}link":"cid1"}}}},
                "embed":{"playlist":"https://v/p.m3u8","thumbnail":"https://v/t.jpg","aspectRatio":{"height":720,"width":1280}}}"""
            )!!
        assertEquals(
            "https://pds/xrpc/com.atproto.sync.getBlob?did=did%3Aplc%3Aabc&cid=cid1",
            BlueskyCdn.parse(post, "k", "https://pds", noSize)!!.best.url,
        )
        assertEquals("https://v/p.m3u8", BlueskyCdn.parse(post, "k", null, noSize)!!.best.url)
    }

    @Test
    fun `tumblr reads new blocks and old fields`() {
        fun wrap(post: String) = """{"response":{"timeline":{"elements":[$post]}}}"""
        val new =
            TumblrCdn.parse(
                wrap("""{"content":[{"type":"video","media":{"url":"https://t/a.mp4","height":480}},{"type":"image","media":[{"url":"s","width":1},{"url":"l","width":9}]}]}"""),
                "1", "b", noSize,
            )!!
        assertEquals("https://t/a.mp4", new.best.url)
        assertEquals("l", new.items.last().url)
        assertEquals("https://t/o.mp4", TumblrCdn.parse(wrap("""{"video_url":"https://t/o.mp4"}"""), "1", "b", noSize)!!.best.url)
    }

    @Test
    fun `clip hosts`() {
        val twitch =
            TwitchCdn.parseClip(
                """{"data":{"clip":{"title":"T","playbackAccessToken":{"signature":"s","value":"{\"a\":1}"},
                "videoQualities":[{"quality":"480","sourceURL":"https://t/l.mp4"},{"quality":"1080","sourceURL":"https://t/h.mp4"}]}}}""",
                "slug", noSize,
            )!!
        assertEquals("https://t/h.mp4?sig=s&token=%7B%22a%22%3A1%7D", twitch.best.url)
        assertNull(TwitchCdn.parseClip("""{"data":{"clip":null}}""", "slug", noSize))
        assertEquals("https://k/a.mp4", KickCdn.parse("""{"clip":{"title":"T","clip_url":"https:\/\/k\/a.mp4"}}""", "c", noSize)!!.best.url)
        val imgur =
            ImgurCdn.parse(
                """{"title":"T","media":[{"type":"image","url":"https://i/a.gif","metadata":{"is_animated":true}},{"type":"image","url":"https://i/b.jpeg","metadata":{"is_animated":false}}]}""",
                "id", noSize,
            )!!
        assertEquals(listOf("https://i/a.mp4", "https://i/b.jpeg"), imgur.items.map { it.url })
        assertEquals("https://s/a.mp4", StreamableCdn.parse("""{"title":"","files":{"mp4":{"url":"//s/a.mp4","height":720},"original":{}}}""", "id", noSize)!!.best.url)
    }

    @Test
    fun `pornhub keeps the four single-height playlists and drops the rest`() {
        val rungs =
            PornHubCdn.parseVariants(
                """x "mediaDefinitions":[{"format":"hls","videoUrl":"https:\/\/h\/240.m3u8","quality":"240"},{"format":"hls","videoUrl":"https:\/\/h\/1080.m3u8","quality":"1080"},{"format":"hls","videoUrl":"https:\/\/h\/all.m3u8","quality":[240,1080]},{"format":"mp4","videoUrl":"https:\/\/h\/get","quality":[],"remote":true}], y"""
            )
        assertEquals(listOf(1080, 240), rungs.map { it.height })
    }

    @Test
    fun `x and tiktok posts with pictures`() {
        val x =
            TwitterCdn.parsePost(
                XGuest.parse("""{"data":{"tweetResult":{"result":{"__typename":"Tweet","core":{"user_results":{"result":{"core":{"screen_name":"me"}}}},"legacy":{"full_text":"Hi","extended_entities":{"media":[{"type":"photo","media_url_https":"https://p/a.jpg"},
                {"type":"video","media_url_https":"https://p/b.jpg","video_info":{"variants":[{"content_type":"application/x-mpegURL","url":"m"},{"content_type":"video/mp4","bitrate":1,"url":"lo"},{"content_type":"video/mp4","bitrate":2,"url":"hi"}]}}]}}}}}}""")!!,
                "1",
            )!!
        assertEquals(listOf("https://p/a.jpg?name=orig", "hi"), x.items.map { it.url })
        val slides =
            TikTokCdn.parseMirror("""{"code":0,"data":{"title":"T","images":["https://t/1.jpg"],"play":"https://t/song.mp3","music":"https://t/song.mp3"}}""", "1")!!
        assertTrue(slides.variants.isEmpty())
        assertEquals("https://t/song.mp3", slides.music)
        assertNotNull(TikTokCdn.parseMirror("""{"code":0,"data":{"play":"https://t/v.mp4","size":5}}""", "1")!!.preferred)
        assertNull(TikTokCdn.parseMirror("""{"code":-1,"msg":"no"}""", "1"))
    }

    @Test
    fun `a missing x post says why`() {
        assertNull(XGuest.parse("""{"data":{"tweetResult":{}}}"""))
        assertTrue("deleted" in PageHttp.lastFailure.get()!!)
        assertNull(XGuest.parse("""{"data":{"tweetResult":{"result":{"__typename":"TweetUnavailable","reason":"NsfwLoggedOut"}}}}"""))
        assertTrue("signed in" in PageHttp.lastFailure.get()!!)
    }

    @Test
    fun `facebook titles lose the counters, odd file names are spotted`() {
        assertEquals("How to share", facebookTitle("2.8M views \u00b7 1.3K reactions | How to share | Facebook", "1"))
        assertEquals("Facebook 1", facebookTitle(null, "1"))
        assertFalse(DownloadUtil.hasMediaExtension("https://c/d/abc.1034.IRZXSOY?mo=x"))
        assertTrue(DownloadUtil.hasMediaExtension("https://c/v.mp4?x=1.2"))
    }

    @Test
    fun `tiktok links without a name, and t links, are ours`() {
        assertEquals("7635862600235928853", TikTokCdn.videoId("https://www.tiktok.com/@/video/7635862600235928853?_r=1"))
        assertEquals("1234567", TikTokCdn.videoId("https://www.tiktok.com/@a.b-c/photo/1234567"))
        assertTrue(TikTokCdn.isTikTok("https://www.tiktok.com/t/ZTR45GpSF/"))
        assertFalse(TikTokCdn.isTikTok("https://www.tiktok.com/@someone"))
    }

    @Test
    fun `a restricted x post says so, and the second mirror is read like x itself`() {
        assertNull(XGuest.parse("""{"data":{"tweetResult":{"result":{"__typename":"TweetTombstone"}}}}"""))
        assertTrue("signed in" in PageHttp.lastFailure.get()!!)
        val post =
            TwitterCdn.parsePost(
                XMirror.parse(
                    """{"text":"Hi","user_name":"Me","user_screen_name":"me","media_extended":[
                    {"type":"image","url":"https://pbs/a.jpg"},
                    {"type":"video","url":"https://v/720x1280/a.mp4","thumbnail_url":"https://pbs/t.jpg","size":{"width":720,"height":1280}}]}"""
                )!!,
                "1",
            )!!
        assertEquals(listOf(false, true), post.items.map { it.isVideo })
        assertEquals("https://v/720x1280/a.mp4", post.items[1].url)
        assertEquals("me - Hi", post.title)
        assertNull(XMirror.parse("""{"media_extended":[]}"""))
    }

    @Test
    fun `cookies go only to their own site, and not after they expire`() {
        val jar =
            sequenceOf(
                "# Netscape HTTP Cookie File",
                ".site.com\tTRUE\t/\tTRUE\t0\ta\t1",
                "#HttpOnly_.site.com\tTRUE\t/\tTRUE\t2000\tb\t2",
                ".site.com\tTRUE\t/\tTRUE\t500\told\tx",
                ".notsite.com\tTRUE\t/\tTRUE\t0\tc\t3",
            )
        assertEquals("a=1; b=2", UserCookies.header(jar, "www.site.com", 1000))
        assertFalse(UserCookies.header(jar, "evilsite.com", 1000).isNotEmpty())
    }
}
