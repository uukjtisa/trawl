package com.junkfood.seal.ui.bubble

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.

import android.view.Choreographer
import kotlin.math.abs
import kotlin.math.sqrt

/** How a move feels. [stiffness] is how hard it pulls; under 1, [damping] lets it overshoot. */
internal enum class Feel(val stiffness: Float, val damping: Float) {
    /** Trails the finger by a hair. */
    FOLLOW(1400f, 0.9f),

    /** Snaps onto the X, and off it again. */
    MAGNET(700f, 0.6f),

    /** Lands at the side after a throw, with one soft bounce. */
    LAND(230f, 0.62f),

    /** Glides up when the window opens, and back when it closes. */
    GLIDE(360f, 0.8f),
}

/** One spring on one axis. Plain numbers, so a test can run it without a phone. */
internal class Spring(var position: Float) {
    var velocity = 0f
    var target = position
    var feel = Feel.LAND

    val atRest: Boolean
        get() = abs(target - position) < 0.5f && abs(velocity) < 20f

    fun step(seconds: Float) {
        // Small steps: one step per frame at this stiffness would overshoot and never settle.
        var left = seconds.coerceAtMost(0.05f)
        val drag = 2f * feel.damping * sqrt(feel.stiffness)
        while (left > 0f) {
            val dt = minOf(left, 1f / 480f)
            velocity += ((target - position) * feel.stiffness - velocity * drag) * dt
            position += velocity * dt
            left -= dt
        }
        if (atRest) jump(target)
    }

    fun jump(to: Float) {
        target = to
        position = to
        velocity = 0f
    }
}

/**
 * Moves the bubble's window like something with weight. Every move is the same two springs with a
 * new target, so a move that interrupts another keeps the speed it had: catch the bubble mid
 * flight, throw it again, open it on the way, and it never jumps.
 */
internal class BubbleMotion(
    startX: Float,
    startY: Float,
    /** False when the phone's animations are off. */
    private val animate: () -> Boolean,
    private val onMove: (Float, Float) -> Unit,
) : Choreographer.FrameCallback {
    private val x = Spring(startX)
    private val y = Spring(startY)
    private var lastFrame = 0L
    private var running = false

    val currentX
        get() = x.position

    val currentY
        get() = y.position

    fun to(toX: Float, toY: Float, feel: Feel, speedX: Float? = null, speedY: Float? = null) {
        x.feel = feel
        y.feel = feel
        x.target = toX
        y.target = toY
        speedX?.let { x.velocity = it }
        speedY?.let { y.velocity = it }
        if (!animate()) {
            stop()
            x.jump(toX)
            y.jump(toY)
            onMove(toX, toY)
        } else if (!running) {
            running = true
            lastFrame = 0L
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    fun stop() {
        running = false
        Choreographer.getInstance().removeFrameCallback(this)
    }

    override fun doFrame(now: Long) {
        if (!running) return
        val seconds = if (lastFrame == 0L) 1f / 60f else (now - lastFrame) / 1e9f
        lastFrame = now
        x.step(seconds)
        y.step(seconds)
        onMove(x.position, y.position)
        if (x.atRest && y.atRest) running = false
        else Choreographer.getInstance().postFrameCallback(this)
    }
}
