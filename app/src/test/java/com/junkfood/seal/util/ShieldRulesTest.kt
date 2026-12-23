package com.junkfood.seal.util

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShieldRulesTest {
    @Test
    fun `what a request is for is read off its headers, then its address`() {
        fun type(url: String, vararg h: Pair<String, String>) = ShieldRules.typesOf(url, mapOf(*h))
        assertEquals(listOf("subdocument"), type("https://a/x", "Accept" to "text/html,application/xhtml+xml"))
        assertEquals(listOf("image"), type("https://a/x", "accept" to "image/avif,image/webp"))
        assertEquals(listOf("script"), type("https://a/x.js?v=1", "Accept" to "*/*"))
        assertEquals(listOf("media"), type("https://a/x", "Accept" to "*/*", "Range" to "bytes=0-"))
        assertEquals("the header knows better", listOf("xmlhttprequest"), type("https://a/x.js", "Sec-Fetch-Dest" to "empty"))
        assertEquals("either", listOf("script", "xmlhttprequest"), type("https://a/x", "Accept" to "*/*"))
    }

    @Test
    fun `a site's level covers what is below it, and nothing beside it`() {
        val s = ShieldState().withLevel("https://www.site.example/watch?v=1", ShieldLevel.OFF)
        assertEquals(mapOf("site.example" to ShieldLevel.OFF), s.sites)
        assertEquals(ShieldLevel.OFF, s.levelFor("https://m.site.example/"))
        assertEquals(ShieldLevel.STRONG, s.levelFor("https://othersite.example/"))
        assertEquals("the general level needs no line", emptyMap<String, ShieldLevel>(), s.withLevel("https://site.example/b", ShieldLevel.STRONG).sites)
        val part = s.withLevel("https://m.site.example/", ShieldLevel.LIGHT)
        assertEquals(ShieldLevel.LIGHT, part.levelFor("https://m.site.example/x"))
        assertEquals(ShieldLevel.OFF, part.levelFor("https://site.example/x"))
    }

    @Test
    fun `the switches choose the lists`() {
        val plain = ShieldState().wanted()
        assertTrue("ubo-badware" in plain && "annoyances" in plain)
        assertFalse("cookies" in plain || "social" in plain)
        assertTrue("cookies" in ShieldState(cookies = true).wanted())
        assertEquals(emptySet<String>(), ShieldState(ads = false, trackers = false, scam = false, nag = false).wanted())
        assertEquals(plain.size + 1, ShieldState(lists = listOf("https://lists.example/mine.txt")).wanted().size)
    }

    @Test
    fun `a lesson is learned once and holds everywhere`() {
        val l = ShieldLesson("video.example", "ads.example", window = true)
        val s = ShieldState().learned(l).learned(l)
        assertEquals(1, s.lessons.size)
        assertTrue(s.isLearned("https://x.ads.example/go"))
        assertFalse(s.isLearned("https://goodads.example/"))
        assertEquals(1, s.stoppedAgain("x.ads.example").lessons.single().stopped)
    }

    @Test
    fun `a link loses what follows you and keeps what it needs`() {
        assertEquals("https://a.example/w?v=1&t=9#top", ShieldRules.withoutTracking("https://a.example/w?utm_source=x&v=1&fbclid=2&t=9#top"))
        assertEquals("https://a.example/", ShieldRules.withoutTracking("https://a.example/?gclid=1"))
        val same = "https://a.example/w?v=1"
        assertEquals(same, ShieldRules.withoutTracking(same))
    }

    @Test
    fun `a tracker on its own site is a visit`() {
        val all = setOf("track.example")
        assertTrue(ShieldRules.isTracker(all, "https://px.track.example/a", "https://news.example/"))
        assertFalse(ShieldRules.isTracker(all, "https://px.track.example/a", "https://www.track.example/"))
        assertFalse(ShieldRules.isTracker(all, "https://notrack.example/a", "https://news.example/"))
    }

    @Test
    fun `a sign-in window is not a pop-up`() {
        assertTrue(ShieldRules.isTrustedWindow("https://accounts.google.com/o/oauth2"))
        assertFalse(ShieldRules.isTrustedWindow("https://accounts.google.com.ads.example/"))
    }
}
