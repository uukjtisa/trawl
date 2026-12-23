package com.junkfood.seal.ui.page.home

// NEW FILE (Trawl project, 2026-12-23). Not inherited from upstream.

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PopupTurnTest {
    @Test
    fun `every second opening, and never the first`() {
        assertFalse(PopupTurn.isDue(1, 0, 100))
        assertTrue(PopupTurn.isDue(2, 0, 100))
        assertFalse(PopupTurn.isDue(3, 0, 100))
    }

    @Test
    fun `sent away for a day, or for good`() {
        assertFalse(PopupTurn.isDue(2, 200, 100))
        assertTrue(PopupTurn.isDue(2, 200, 200))
        assertFalse(PopupTurn.isDue(2, PopupTurn.NEVER, Long.MAX_VALUE))
    }
}
