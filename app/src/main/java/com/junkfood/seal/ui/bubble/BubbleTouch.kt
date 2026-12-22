package com.junkfood.seal.ui.bubble

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.widget.FrameLayout
import kotlin.math.hypot

/**
 * Tells a tap from a drag from a throw, in screen coordinates.
 *
 * It sits around the Compose bubble because Compose reports positions inside the window, and this
 * window moves with the finger: measured from inside, a drag is nearly standing still and has no
 * speed to throw with.
 */
@SuppressLint("ViewConstructor")
internal class BubbleTouch(context: Context, private val listener: Listener) : FrameLayout(context) {
    interface Listener {
        fun onPress(down: Boolean)

        fun onTap()

        fun onDragStart()

        /** How far the finger is from where the drag started. */
        fun onDrag(dx: Float, dy: Float)

        /** Pixels a second at the moment of letting go. */
        fun onDragEnd(speedX: Float, speedY: Float)
    }

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val fastest = ViewConfiguration.get(context).scaledMaximumFlingVelocity.toFloat()
    private var tracker: VelocityTracker? = null
    private var startX = 0f
    private var startY = 0f
    private var dragging = false

    init {
        isClickable = true
        contentDescription = context.getString(com.junkfood.seal.R.string.floating_bubble)
        // TalkBack clicks without touching, so the tap has to live here.
        setOnClickListener { listener.onTap() }
    }

    override fun onInterceptTouchEvent(event: MotionEvent) = true

    override fun performClick(): Boolean = super.performClick()

    override fun onTouchEvent(event: MotionEvent): Boolean {
        track(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = event.rawX
                startY = event.rawY
                dragging = false
                listener.onPress(true)
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && hypot(event.rawX - startX, event.rawY - startY) > slop) {
                    dragging = true
                    startX = event.rawX
                    startY = event.rawY
                    listener.onDragStart()
                }
                if (dragging) listener.onDrag(event.rawX - startX, event.rawY - startY)
            }
            MotionEvent.ACTION_UP -> {
                listener.onPress(false)
                if (dragging) {
                    tracker?.computeCurrentVelocity(1000, fastest)
                    listener.onDragEnd(tracker?.xVelocity ?: 0f, tracker?.yVelocity ?: 0f)
                } else performClick()
                letGo()
            }
            MotionEvent.ACTION_CANCEL -> {
                listener.onPress(false)
                if (dragging) listener.onDragEnd(0f, 0f)
                letGo()
            }
        }
        return true
    }

    private fun track(event: MotionEvent) {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            tracker?.recycle()
            tracker = VelocityTracker.obtain()
        }
        // A second finger would make the raw position jump between the two.
        val onScreen = MotionEvent.obtain(event)
        onScreen.setLocation(event.rawX, event.rawY)
        tracker?.addMovement(onScreen)
        onScreen.recycle()
    }

    private fun letGo() {
        dragging = false
        tracker?.recycle()
        tracker = null
    }
}
