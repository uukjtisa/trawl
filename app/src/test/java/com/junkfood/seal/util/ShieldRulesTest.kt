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
    fun `off for a site covers what is below it, and nothing beside it`() {
        val off = ShieldRules.switched("", "https://www.site.example/watch?v=1", on = false)
        assertEquals("site.example", off)
        assertTrue(ShieldRules.isOff(off, "https://m.site.example/"))
        assertFalse(ShieldRules.isOff(off, "https://othersite.example/"))
        assertFalse(ShieldRules.isOff("", "https://site.example/"))
        assertEquals("no line twice", off, ShieldRules.switched(off, "https://site.example/b", on = false))
        assertEquals("on again from a part of it", "", ShieldRules.switched(off, "https://m.site.example/", on = true))
    }

    @Test
    fun `a sign-in window is not a pop-up`() {
        assertTrue(ShieldRules.isTrustedWindow("https://accounts.google.com/o/oauth2"))
        assertFalse(ShieldRules.isTrustedWindow("https://accounts.google.com.ads.example/"))
    }
}
