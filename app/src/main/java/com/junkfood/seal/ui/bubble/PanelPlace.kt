package com.junkfood.seal.ui.bubble

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.

/**
 * Where the window opens: right under the bubble or right above it, whichever side has more room.
 * The bubble never moves for it. All in window pixels, from the top.
 */
internal data class PanelPlace(
    val bubbleTop: Int,
    val bubbleSize: Int,
    /** The first and last row of the screen the window may use. */
    val top: Int,
    val bottom: Int,
    /** Enough for the window with a full list. */
    val wanted: Int,
) {
    private val roomBelow = bottom - (bubbleTop + bubbleSize)
    private val roomAbove = bubbleTop - top

    val above: Boolean = roomBelow < wanted && roomAbove > roomBelow

    /** What the window has to fit into, so that it does not cover the bubble. */
    val room: Int = if (above) roomAbove else roomBelow

    /** Asked again whenever the window's height changes: above, it grows upwards. */
    fun y(height: Int): Int =
        (if (above) bubbleTop - height else bubbleTop + bubbleSize)
            .coerceAtMost(bottom - height)
            .coerceAtLeast(top)
}

/** A dragged edge: never smaller than [least], unless there is not even room for that. */
internal fun resized(start: Int, drag: Int, least: Int, most: Int): Int =
    (start + drag).coerceIn(minOf(least, most), most)
