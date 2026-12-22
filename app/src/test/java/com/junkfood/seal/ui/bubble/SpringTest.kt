package com.junkfood.seal.ui.bubble

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpringTest {
    private fun run(feel: Feel, from: Float, to: Float, speed: Float = 0f, fps: Int = 60): List<Float> {
        val s = Spring(from)
        s.feel = feel
        s.target = to
        s.velocity = speed
        val path = ArrayList<Float>()
        while (!s.atRest && path.size < fps * 5) {
            s.step(1f / fps)
            path += s.position
        }
        return path
    }

    @Test
    fun `every move arrives, and soon`() {
        for (feel in Feel.entries) for (fps in listOf(30, 60, 120)) {
            val path = run(feel, 0f, 900f, fps = fps)
            assertEquals("$feel at $fps", 900f, path.last(), 0f)
            assertTrue("$feel at $fps took ${path.size} frames", path.size < fps * 1.5)
        }
    }

    @Test
    fun `a throw bounces once and softly, following the finger does not`() {
        val thrown = run(Feel.LAND, 0f, 900f, speed = 6000f)
        assertTrue(thrown.max() > 910f)
        assertTrue("went to ${thrown.max()}", thrown.max() < 1250f)
        assertTrue(run(Feel.FOLLOW, 0f, 100f).max() < 101f)
    }

    @Test
    fun `a long pause between frames does not fling it away`() {
        val s = Spring(0f)
        s.feel = Feel.FOLLOW
        s.target = 500f
        s.step(3f)
        assertTrue(s.position in 0f..520f)
    }
}
