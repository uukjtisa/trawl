package com.junkfood.seal.ui.bubble

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PanelPlaceTest {
    private fun at(bubbleTop: Int) = PanelPlace(bubbleTop, 76, top = 24, bottom = 800, wanted = 500)

    @Test
    fun `high up it opens below, low down it opens above`() {
        assertFalse(at(100).above)
        assertEquals(176, at(100).y(400))
        assertTrue(at(700).above)
        assertEquals(300, at(700).y(400))
        assertEquals("a taller window grows upwards", 250, at(700).y(450))
    }

    @Test
    fun `within its room it never covers the bubble, wherever that is`() {
        for (top in 24..724 step 10) {
            val p = at(top)
            val y = p.y(p.room)
            assertTrue("bubble at $top", y + p.room <= top || y >= top + 76)
            assertTrue("bubble at $top", p.room >= 330)
        }
    }

    @Test
    fun `too tall for its room, it still stays on the screen`() {
        for (top in listOf(24, 400, 724)) assertTrue(at(top).y(600) in 24..200)
    }

    @Test
    fun `a dragged edge stops at its limits, and at the room there is`() {
        assertEquals(350, resized(300, 50, 260, 400))
        assertEquals(260, resized(300, -200, 260, 400))
        assertEquals(400, resized(300, 900, 260, 400))
        assertEquals("less room than the least", 200, resized(300, 0, 260, 200))
    }
}
