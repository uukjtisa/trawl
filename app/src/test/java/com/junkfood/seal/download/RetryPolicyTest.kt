package com.junkfood.seal.download

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RetryPolicyTest {
    @Test
    fun `waits grow to a minute and stay there`() {
        assertEquals(listOf(3L, 6L, 12L, 24L, 48L, 60L, 60L), (1..7).map { RetryPolicy.waitMs(it) / 1000 })
        assertEquals(60_000L, RetryPolicy.waitMs(999))
    }

    @Test
    fun `passing trouble is tried again, a clear no is not`() {
        for (m in listOf(null, "", "ERROR: Connection reset", "HTTP Error 403: Forbidden",
            "Reason: could not reach x.com: UnknownHostException\n\nx",
            "Reason: api.vxtwitter.com answered 500\n\nx",
            "Reason: X only shows this post to people signed in\n\nx")) assertFalse("$m", RetryPolicy.isFinal(m))
        for (m in listOf("OSError: No space left on device", "ERROR: Private video. Sign in",
            "HTTP Error 404: Not Found",
            "Reason: X says this post is deleted or not public\n\nx")) assertTrue(m, RetryPolicy.isFinal(m))
    }
}
