package com.junkfood.seal.download

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.

import com.junkfood.seal.util.PageHttp
import com.junkfood.seal.util.shortReason

/** When a failed download is worth another try, and how long to leave it first. */
internal object RetryPolicy {
    private const val FIRST_MS = 3_000L
    private const val LONGEST_MS = 60_000L

    /** Failures another try cannot change: the site's no, or this phone's. */
    private val FINAL =
        listOf(
            "No space left", "Permission denied", "File name too long", "Unsupported URL", "DRM",
            "Private video", "Video unavailable", "has been removed", "been terminated",
            "HTTP Error 404", "HTTP Error 410",
        )

    fun isFinal(message: String?): Boolean {
        val text = message.orEmpty()
        val reason = shortReason(text) ?: return FINAL.any { it in text }
        // "Signed in" is X's answer, but a mirror may still have the post on the next try.
        return " answered " !in reason && "signed in" !in reason && !reason.startsWith(PageHttp.UNREACHED)
    }

    /** 3, 6, 12, 24, 48 seconds, then a minute each. */
    fun waitMs(attempt: Int): Long =
        (FIRST_MS shl (attempt - 1).coerceIn(0, 5)).coerceAtMost(LONGEST_MS)
}
