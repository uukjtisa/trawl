package com.junkfood.seal.ui.bubble

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.

import android.view.MotionEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.junkfood.seal.R

/** Dragging the window's free corner, the one furthest from the bubble. */
internal interface PanelResize {
    fun start()

    /** How far the finger is from where it went down, on the screen. */
    fun by(dx: Float, dy: Float)

    fun end()

    /** Tapped twice: back to the size it comes with. */
    fun reset()
}

private const val DOUBLE_TAP_MS = 350L

/**
 * A curve along the window's corner. It reads raw screen positions, because the corner it sits on
 * moves with the finger: measured from inside the window, the drag would keep standing still.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun PanelGrip(
    atLeft: Boolean,
    atTop: Boolean,
    resize: PanelResize,
    modifier: Modifier = Modifier,
) {
    var held by remember { mutableStateOf(false) }
    val from = remember { FloatArray(2) }
    val lastTap = remember { LongArray(1) }
    val scheme = MaterialTheme.colorScheme
    val color = if (held) scheme.primary else scheme.onSurfaceVariant.copy(alpha = 0.7f)
    val label = stringResource(R.string.bubble_resize)
    Canvas(
        modifier
            .size(32.dp)
            .semantics { contentDescription = label }
            .pointerInteropFilter { event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        from[0] = event.rawX
                        from[1] = event.rawY
                        held = true
                        resize.start()
                    }
                    MotionEvent.ACTION_MOVE ->
                        resize.by(event.rawX - from[0], event.rawY - from[1])
                    MotionEvent.ACTION_UP -> {
                        held = false
                        resize.end()
                        val tapped = event.eventTime - event.downTime < DOUBLE_TAP_MS
                        if (tapped && event.eventTime - lastTap[0] < DOUBLE_TAP_MS) {
                            lastTap[0] = 0L
                            resize.reset()
                        } else lastTap[0] = if (tapped) event.eventTime else 0L
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        held = false
                        resize.end()
                    }
                }
                true
            }
            .padding(6.dp)
    ) {
        // A quarter of the circle the window's own corner is cut from.
        val d = size.minDimension * 2f
        drawArc(
            color = color,
            startAngle = if (atTop) (if (atLeft) 195f else 285f) else (if (atLeft) 105f else 15f),
            sweepAngle = 60f,
            useCenter = false,
            topLeft = Offset(if (atLeft) 0f else -d / 2f, if (atTop) 0f else -d / 2f),
            size = Size(d, d),
            style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round),
        )
    }
}
