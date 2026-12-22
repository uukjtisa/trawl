package com.junkfood.seal.util

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.

import com.junkfood.seal.util.PageWatchRules.Found
import com.junkfood.seal.util.PageWatchRules.Kind
import com.junkfood.seal.util.PageWatchRules.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PageWatchRulesTest {
    private val none = emptyMap<String, String>()

    private fun list(name: String, seconds: Double, height: Int = 0, master: Boolean = false) =
        Found("https://cdn/$name.m3u8", Kind.LIST, none, seconds, listOf(PageVariant("v", "u", height, 0)), master)

    private fun file(name: String) =
        Found("https://cdn/$name.mp4", Kind.FILE, none, 0.0, listOf(PageVariant("v", "u", 0, 9)))

    private fun player(src: String, seconds: Double) = Player(src, seconds, 1.0, "https://page/")

    @Test
    fun `an address says whether it is worth asking for`() {
        assertEquals(Kind.LIST, PageWatchRules.kindOf("https://a/x/master.m3u8?t=1", none))
        assertEquals(Kind.LIST, PageWatchRules.kindOf("https://a/x.mpd", none))
        assertEquals(Kind.FILE, PageWatchRules.kindOf("https://a/v.mp4", none))
        assertNull("one piece of a stream", PageWatchRules.kindOf("https://a/seg-1.ts", mapOf("Range" to "bytes=0-")))
        assertNull("a page", PageWatchRules.kindOf("https://a/watch", none))
        // CapCut and TikTok name nothing: only the player's own way of asking gives them away.
        assertEquals(Kind.FILE, PageWatchRules.kindOf("https://a/video/tos/x/", mapOf("range" to "bytes=0-")))
    }

    @Test
    fun `an ad is refused, whatever it calls itself`() {
        val ad = "https://redirector.gvt1.com/videoplayback/id/98/file/file.mp4"
        assertTrue(PageWatchRules.isAd(ad))
        assertNull(PageWatchRules.kindOf(ad, none))
        assertFalse(PageWatchRules.isAd("https://hls.ted.com/project_masters/12200/manifest.m3u8"))
    }

    @Test
    fun `players yt-dlp knows go to yt-dlp`() {
        assertTrue(PageWatchRules.isEmbed("https://www.youtube.com/embed/MP-lOxh-F3g?autoplay=0"))
        assertTrue(PageWatchRules.isYouTube("https://www.youtube-nocookie.com/embed/MP-lOxh-F3g"))
        assertTrue(PageWatchRules.isEmbed("https://player.vimeo.com/video/123"))
        assertFalse(PageWatchRules.isYouTube("https://player.vimeo.com/video/123"))
        assertFalse("read from its own player", PageWatchRules.isEmbed("https://geo.dailymotion.com/player/x1.html?video=k5"))
        assertNull("YouTube's scrambled pieces", PageWatchRules.kindOf("https://rr1.googlevideo.com/videoplayback?x", mapOf("Range" to "bytes=0-")))
        assertFalse(PageWatchRules.isEmbed("https://www.youtube.com/iframe_api"))
    }

    @Test
    fun `playlists tell their length and qualities, and whether they can be saved`() {
        val master = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=9,RESOLUTION=1920x1080\nhi.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=1,RESOLUTION=640x360\nlo.m3u8\n"
        assertTrue(PageWatchRules.canSave(master))
        assertEquals("hi.m3u8", PageWatchRules.firstChild(master))
        assertEquals(listOf(1080, 360), PageWatchRules.variants(master, "u").map { it.height })
        val media = "#EXTM3U\n#EXTINF:10.0,\na.ts\n#EXTINF:4.5,\nb.ts\n"
        assertFalse("still live", PageWatchRules.canSave(media))
        assertTrue(PageWatchRules.canSave("$media#EXT-X-ENDLIST"))
        assertEquals(14.5, PageWatchRules.seconds(media), 0.01)
        assertFalse(PageWatchRules.canSave("#EXTM3U\n#EXT-X-KEY:METHOD=SAMPLE-AES,URI=\"skd://x\"\n#EXT-X-ENDLIST"))
        val mpd = "<MPD type=\"static\" mediaPresentationDuration=\"PT1H2M3.5S\"><Representation height=\"720\"/></MPD>"
        assertTrue(PageWatchRules.canSave(mpd))
        assertEquals(3723.5, PageWatchRules.seconds(mpd), 0.01)
        assertEquals(720, PageWatchRules.variants(mpd, "u").single().height)
        assertFalse(PageWatchRules.canSave("<html>not found</html>"))
    }

    @Test
    fun `a video keeps its mark when its address is signed again`() {
        val link = PageWatchRules.marked("https://site/watch?v=1", "https://cdn/a.m3u8?sig=1")
        assertEquals("https://site/watch?v=1", PageWatchRules.unmarked(link))
        assertEquals(PageWatchRules.markFor("https://cdn/a.m3u8?sig=2"), PageWatchRules.markOf(link))
        assertEquals("picked again", link, PageWatchRules.marked(link, "https://cdn/a.m3u8?sig=3"))
        assertNull(PageWatchRules.markOf("https://site/watch?v=1#comments"))
        assertFalse(PageWatchRules.markFor("https://cdn/b.m3u8") == PageWatchRules.markOf(link))
    }

    @Test
    fun `one video in several qualities is one video`() {
        val master =
            list("master", 60.0, 1080, master = true)
                .copy(parts = PageWatchRules.parts("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\nlow.m3u8?t=1\n", "https://cdn/master.m3u8"))
        assertEquals(listOf(master), PageWatchRules.distinct(listOf(list("low", 58.0), master)))
        assertEquals("no master seen", 1, PageWatchRules.distinct(listOf(list("a", 60.0), list("b", 60.1))).size)
        assertEquals(2, PageWatchRules.distinct(listOf(list("a", 60.0), list("c", 90.0))).size)
    }

    @Test
    fun `a person is asked only when the page does not say`() {
        val two = listOf(list("a", 60.0), list("c", 90.0))
        assertNull(PageWatchRules.sure(two, null))
        assertNull(PageWatchRules.sure(two, player("blob:x", 0.0)))
        assertEquals("https://cdn/a.m3u8", PageWatchRules.sure(two, player("blob:x", 60.0))?.url)
        assertEquals("https://cdn/c.m3u8", PageWatchRules.sure(two, player("https://cdn/c.m3u8?s=1", 0.0))?.url)
        assertEquals("https://cdn/a.m3u8", PageWatchRules.sure(two.take(1), null)?.url)
    }

    @Test
    fun `YouTube's own links are left to yt-dlp`() {
        listOf("https://youtu.be/abc", "https://www.youtube.com/watch?v=abc", "https://m.youtube.com/shorts/abc")
            .forEach { assertTrue(it, PageWatchRules.isYouTubePage(it)) }
        assertFalse(PageWatchRules.isYouTubePage("https://notyoutube.com/watch?v=abc"))
        assertFalse(PageWatchRules.isYouTubePage("https://news.example/?ref=youtube.com"))
    }

    @Test
    fun `a new video on the same path is a new video`() {
        assertFalse(PageWatchRules.sameVideo("https://a/watch?v=1", "https://a/watch?v=2"))
        assertTrue(PageWatchRules.sameVideo("https://a/watch?v=1", "https://a/watch?v=1&t=30"))
        assertTrue(PageWatchRules.sameVideo("https://a/clip/9", "https://a/clip/9?from=home"))
        assertFalse(PageWatchRules.sameVideo("https://a/clip/9", "https://a/clip/10"))
        assertTrue(PageWatchRules.isYouTubeVideo("https://m.youtube.com/watch?v=abc"))
        assertTrue(PageWatchRules.isYouTubeVideo("https://youtu.be/abc"))
        assertFalse("its front page", PageWatchRules.isYouTubeVideo("https://m.youtube.com/"))
        assertFalse("a channel", PageWatchRules.isYouTubeVideo("https://www.youtube.com/@someone"))
    }

    @Test
    fun `a playlist still works after it is copied`() {
        val text = "#EXTM3U\n#EXT-X-MEDIA:TYPE=AUDIO,URI=\"a/sound.m3u8\"\n#EXT-X-STREAM-INF:BANDWIDTH=1\n../low.m3u8?t=1\nhttps://b/hi.m3u8\n"
        assertEquals(
            "#EXTM3U\n#EXT-X-MEDIA:TYPE=AUDIO,URI=\"https://h/v/x/a/sound.m3u8\"\n#EXT-X-STREAM-INF:BANDWIDTH=1\nhttps://h/v/low.m3u8?t=1\nhttps://b/hi.m3u8\n",
            PageWatchRules.standalone(text, "https://h/v/x/master.m3u8?sec=1"),
        )
    }

    @Test
    fun `among many videos, the page's own is chosen`() {
        val own = file("own")
        assertEquals(own, PageWatchRules.pick(listOf(list("other", 99.0, 1080, true), own), player("https://cdn/own.mp4?t=2", 50.0)))
        // Al Jazeera: two whole videos were asked for, and the player is showing the shorter one.
        val shown = list("a", 146.2, 1080, true)
        assertEquals(shown, PageWatchRules.pick(listOf(list("b", 180.0, 1080, true), shown), player("blob:x", 146.0)))
        // TED: the sound alone lasts as long as the talk.
        val whole = list("master", 567.0, 1080, true)
        assertEquals(whole, PageWatchRules.pick(listOf(list("audio", 567.0), list("low", 567.0, 180), whole), player("blob:x", 567.0)))
    }

    @Test
    fun `nothing is better than the wrong video`() {
        assertNull(PageWatchRules.pick(listOf(list("preview", 26.0, 360, true)), player("blob:x", 567.0)))
        assertNull(PageWatchRules.pick(emptyList(), null))
        assertEquals("no player to compare with", "https://cdn/long.m3u8", PageWatchRules.pick(listOf(list("short", 9.0), list("long", 90.0)), null)?.url)
    }
}
