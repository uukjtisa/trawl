package com.junkfood.seal.browser

// NEW FILE (Trawl project, 2026-12-24). Not inherited from upstream.

import org.junit.Assert.assertEquals
import org.junit.Test

class CookieSitesTest {
    @Test fun `the phone site and the desktop site are one sign-in`() {
        assertEquals("facebook.com", signInSiteOf("https://m.facebook.com/watch?v=1"))
        assertEquals("facebook.com", signInSiteOf("https://www.facebook.com"))
        assertEquals("facebook.com", signInSiteOf("facebook.com"))
    }

    @Test fun `two sites under a shared ending stay apart`() {
        assertEquals("example.co.uk", signInSiteOf("https://a.example.co.uk/x"))
        assertEquals("one.github.io", signInSiteOf("https://one.github.io/"))
    }

    @Test fun `what is not a page has no site`() {
        assertEquals("", signInSiteOf(""))
        assertEquals("", signInSiteOf("about:blank"))
        assertEquals("127.0.0.1", signInSiteOf("http://127.0.0.1:8931/a"))
    }
}
