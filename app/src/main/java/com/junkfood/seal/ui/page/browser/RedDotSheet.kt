package com.junkfood.seal.ui.page.browser

// NEW FILE (Trawl project, 2026-12-23). Not inherited from upstream.

import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.junkfood.seal.R
import com.junkfood.seal.browser.BrowserTab
import com.junkfood.seal.browser.RedDotHost
import com.junkfood.seal.util.PageMedia
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** How far RedDot's panel is pulled up: 0 is the bar it rests as, 1 the whole panel. */
@Stable
internal class RedDotPull(private val scope: CoroutineScope) {
    val pull = Animatable(0f)
    var open by mutableStateOf(false)
        private set

    /** Heights in pixels: the panel's, and that of the bar, which the page makes room for. */
    var full by mutableIntStateOf(0)
    var rest by mutableIntStateOf(0)

    private val travel: Int
        get() = (full - rest).coerceAtLeast(1)

    /** How far below its open place the panel is. Never past either end, however the spring swings. */
    val down: Int
        get() = ((1f - pull.value) * travel).roundToInt().coerceIn(0, travel)

    fun drag(by: Float) {
        scope.launch { pull.snapTo((pull.value - by / travel).coerceIn(0f, 1f)) }
    }

    fun release(speed: Float) = go(pull.value - speed * 0.18f / travel > 0.5f, speed)

    fun go(up: Boolean, speed: Float = 0f) {
        open = up
        scope.launch {
            pull.animateTo(if (up) 1f else 0f, spring(0.84f, 210f, 0.0005f), initialVelocity = -speed / travel)
        }
    }
}

@Composable
internal fun rememberRedDotPull(): RedDotPull {
    val scope = rememberCoroutineScope()
    return remember { RedDotPull(scope) }
}

private val ROUND = 22.dp

/**
 * RedDot at the bottom of a page. The bar and the panel are one surface that follows the finger. At
 * rest it lies under the page and covers none of it ([RedDotPull.rest] is the room the page leaves);
 * only pulled up does it come over the page. It wears RedDot's own colours, not the theme's.
 */
@Composable
internal fun BoxScope.RedDotSheet(tab: BrowserTab, at: RedDotPull, onDownload: (PageMedia) -> Unit) {
    val ink = colorResource(R.color.reddot_ink)
    val line = colorResource(R.color.reddot_line)
    val inset = WindowInsets.navigationBars.getBottom(LocalDensity.current)
    val bar = with(LocalDensity.current) { BAR.roundToPx() }
    SideEffect { at.rest = bar + inset }
    // Only above the panel: the mini player shows the page's own video through a window in it.
    Box(
        Modifier.matchParentSize().drawBehind {
            val p = at.pull.value.coerceIn(0f, 1f)
            if (p > 0f) drawRect(Color.Black, alpha = 0.5f * p, size = Size(size.width, size.height - at.full + at.down + ROUND.toPx()))
        }
    )
    Box(
        Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.78f)
            .onSizeChanged { at.full = it.height }
            .offset { IntOffset(0, at.down) }
    ) {
        // Loaded while the bar rests, so that it comes up with the bar and not after it.
        if (RedDotHost.works) {
            Box(
                Modifier.fillMaxSize().padding(top = BAR).onGloballyPositioned { RedDotHost.panelTop = it.boundsInRoot().top }
            ) {
                key(tab.id) { Dock(tab) }
            }
        }
        // Over it until it has drawn itself; then gone, for the mini player's window in it.
        val cover by animateFloatAsState(if (RedDotHost.panelUp) 0f else 1f, tween(160), label = "cover")
        Box(
            Modifier.fillMaxSize().padding(top = BAR).drawBehind {
                // At rest this is the strip behind the phone's own buttons, and nothing shows through it.
                val hide = maxOf(cover, 1f - at.pull.value * 12f).coerceIn(0f, 1f)
                if (hide > 0f) drawRect(ink, alpha = hide)
            }
        )
        // The title, at rest and open alike: one bar, which never changes places with another.
        Box(
            Modifier.fillMaxWidth().height(BAR)
                .drawBehind {
                    // Square at rest, where the page ends right above it, and round as it rises over the page.
                    val r = CornerRadius(ROUND.toPx() * (at.pull.value * 6f).coerceIn(0f, 1f))
                    clipRect {
                        val tall = Size(size.width, size.height + ROUND.toPx() * 2)
                        drawRoundRect(ink, size = tall, cornerRadius = r)
                        drawRoundRect(line, size = tall, cornerRadius = r, style = Stroke(1.dp.toPx()))
                        drawRect(line, Offset(0f, size.height - 1.dp.toPx()), Size(size.width, 1.dp.toPx()), alpha = at.pull.value.coerceIn(0f, 1f))
                    }
                }
                .draggable(
                    rememberDraggableState { at.drag(it) },
                    Orientation.Vertical,
                    enabled = RedDotHost.works,
                    onDragStopped = { at.release(it) },
                )
        ) {
            Bar(tab, at.open, onOpen = { at.go(true) }, onClose = { at.go(false) }, onDownload = onDownload)
        }
    }
}

/** The bar, and the panel's title: the same thing. */
private val BAR = 52.dp

@Composable
private fun Dock(tab: BrowserTab) {
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { context ->
            WebView(context).apply {
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                val dm = context.resources.displayMetrics
                RedDotHost.panel(this, tab.id, (dm.widthPixels / dm.density).toInt(), (dm.heightPixels * 0.78f / dm.density - BAR.value).toInt())
            }
        },
        onRelease = {
            RedDotHost.panelGone(it)
            it.destroy()
        },
    )
}

private enum class Says { NOTHING, FOUND, RECORDING }

/** The panel at rest: what is on the page, and the quickest way to have it. */
@Composable
private fun Bar(tab: BrowserTab, open: Boolean, onOpen: () -> Unit, onClose: () -> Unit, onDownload: (PageMedia) -> Unit) {
    val videos = tab.catch?.videos.orEmpty()
    val video = videos.firstOrNull()
    val recording = RedDotHost.recording[tab.id]
    val ink = colorResource(R.color.reddot_ink)
    val words = colorResource(R.color.reddot_text)
    val says = if (recording != null) Says.RECORDING else if (video != null) Says.FOUND else Says.NOTHING
    Row(
        Modifier.fillMaxSize().padding(end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).fillMaxHeight().clickable(enabled = RedDotHost.works && !open, onClick = onOpen).padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Mark(live = recording != null, found = video?.source)
            AnimatedContent(
                targetState = says to video?.title.orEmpty().ifBlank { tab.title },
                // What it says rolls up out of the way of what it says next.
                transitionSpec = {
                    (slideInVertically(spring(0.8f, 380f)) { it } + fadeIn(tween(220))) togetherWith
                        (slideOutVertically(tween(220)) { -it } + fadeOut(tween(140)))
                },
                contentKey = { (kind, title) -> if (kind == Says.FOUND) title else kind.name },
                modifier = Modifier.weight(1f),
                label = "says",
            ) { (kind, title) ->
                Column {
                    Text(
                        text =
                            when (kind) {
                                Says.RECORDING -> stringResource(R.string.reddot_recording, recording ?: "0:00")
                                Says.FOUND -> title
                                Says.NOTHING -> stringResource(R.string.reddot_trawl)
                            },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = words,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text =
                            when (kind) {
                                Says.RECORDING -> stringResource(if (open) R.string.reddot_trawl else R.string.reddot_open_controls)
                                Says.NOTHING -> stringResource(R.string.page_press_play)
                                Says.FOUND ->
                                    if (videos.size > 1) stringResource(R.string.reddot_found_several, videos.size) else video?.factLine().orEmpty()
                            },
                        style = MaterialTheme.typography.bodySmall,
                        color = colorResource(if (kind == Says.RECORDING) R.color.reddot_tick else R.color.reddot_note),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        AnimatedVisibility(
            visible = says == Says.FOUND && !open,
            enter = scaleIn(spring(0.55f, Spring.StiffnessMediumLow), initialScale = 0.6f) + fadeIn(tween(160)),
            exit = scaleOut(tween(160), targetScale = 0.6f) + fadeOut(tween(140)),
        ) {
            val touch = remember { MutableInteractionSource() }
            val pressed by touch.collectIsPressedAsState()
            val size by animateFloatAsState(if (pressed) 0.94f else 1f, spring(0.6f, 700f), label = "press")
            Button(
                onClick = { video?.let(onDownload) },
                interactionSource = touch,
                shape = MaterialTheme.shapes.small,
                colors = ButtonDefaults.buttonColors(containerColor = words, contentColor = ink),
                contentPadding = PaddingValues(horizontal = 16.dp),
                modifier = Modifier.padding(end = 8.dp).height(36.dp).graphicsLayer { scaleX = size; scaleY = size },
            ) {
                Text(stringResource(R.string.download))
            }
        }
        // The panel's own two buttons, on the bar they belong to while it is open.
        AnimatedVisibility(visible = open, enter = fadeIn(tween(200)) + scaleIn(tween(200), 0.7f), exit = fadeOut(tween(120))) {
            val head = RedDotHost.head
            Row {
                if (head.mute)
                    IconButton(onClick = RedDotHost::pressMute) {
                        Icon(
                            if (head.muted) Icons.AutoMirrored.Outlined.VolumeOff else Icons.AutoMirrored.Outlined.VolumeUp,
                            stringResource(R.string.reddot_mute),
                            tint = colorResource(R.color.reddot_note),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                IconButton(onClick = RedDotHost::pressCatch) {
                    Icon(
                        Icons.Outlined.MyLocation,
                        stringResource(R.string.reddot_catch_mode),
                        tint = colorResource(if (head.catching) R.color.reddot_red else R.color.reddot_note),
                        modifier = Modifier.size(20.dp),
                    )
                }
                IconButton(onClick = onClose) {
                    Icon(Icons.Outlined.Close, stringResource(R.string.close), tint = colorResource(R.color.reddot_note), modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

/** RedDot's dot. Two rings go out when a video is found, and they keep coming while it records. */
@Composable
private fun Mark(live: Boolean, found: String?) {
    val red = colorResource(R.color.reddot_red)
    val once = remember { Animatable(1f) }
    LaunchedEffect(found) {
        if (found != null) repeat(2) {
            once.snapTo(0f)
            once.animateTo(1f, tween(900, easing = LinearOutSlowInEasing))
        }
    }
    val ring =
        if (live)
            rememberInfiniteTransition(label = "dot")
                .animateFloat(0f, 1f, infiniteRepeatable(tween(1_600, easing = LinearOutSlowInEasing), RepeatMode.Restart), label = "ring")
        else once.asState()
    Canvas(Modifier.size(20.dp)) {
        val mid = Offset(size.width / 2, size.height / 2)
        drawCircle(red, 10.dp.toPx(), mid, alpha = 0.18f)
        drawCircle(red, 6.dp.toPx(), mid)
        val out = ring.value
        if (out < 1f) drawCircle(red, (6 + 12 * out).dp.toPx(), mid, alpha = 0.9f * (1f - out), style = Stroke(2.dp.toPx()))
    }
}
