package com.junkfood.seal.ui.page.home

// NEW FILE (Trawl project, 2026-12-23). Not inherited from upstream.

import android.view.WindowManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.junkfood.seal.R
import com.junkfood.seal.util.POPUP_OPENS
import com.junkfood.seal.util.POPUP_UNTIL
import com.junkfood.seal.util.PreferenceUtil.getInt
import com.junkfood.seal.util.PreferenceUtil.getString
import com.junkfood.seal.util.PreferenceUtil.updateInt
import com.junkfood.seal.util.PreferenceUtil.updateString
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** When the popup is due: every second time Trawl is opened, unless it was sent away for a while. */
internal object PopupTurn {
    const val DAY = 24 * 60 * 60 * 1000L
    const val NEVER = -1L

    /** Pure: is it due at [now], this being open number [opens]? */
    fun isDue(opens: Int, until: Long, now: Long): Boolean = until != NEVER && now >= until && opens % 2 == 0

    /** Once for each time the app is opened, not for each return to the main screen. */
    private var counted = false

    fun take(): Boolean {
        if (counted) return false
        counted = true
        val opens = POPUP_OPENS.getInt() + 1
        POPUP_OPENS.updateInt(opens)
        return isDue(opens, POPUP_UNTIL.getString().toLongOrNull() ?: 0L, System.currentTimeMillis())
    }

    fun away(ms: Long) = POPUP_UNTIL.updateString((if (ms == NEVER) NEVER else System.currentTimeMillis() + ms).toString())
}

private const val STAYS_MS = 10_000f

/**
 * Peek, then RedDot: the maker's own two. It leaves by itself, and never stands in the way.
 *
 * The window is the whole phone, so a card that is swiped or sent away goes on to the phone's own edge.
 */
@Composable
fun ProductPopup(onDismiss: () -> Unit) {
    val pages = rememberPagerState { 2 }
    val scope = rememberCoroutineScope()
    val links = LocalUriHandler.current
    var left by remember { mutableFloatStateOf(1f) }
    var held by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var going by remember { mutableStateOf(false) }
    // 0 is in its place, 1 is past the bottom edge.
    val fall = remember { Animatable(1f) }
    // Everything on a card arrives by this one clock, each thing at its own moment.
    val arrive = remember { Animatable(0f) }
    val leave = { speed: Float ->
        if (!going) {
            going = true
            scope.launch {
                fall.animateTo(1f, spring(1f, 130f, 0.002f), initialVelocity = speed.coerceAtLeast(0f))
                onDismiss()
            }
        }
    }
    LaunchedEffect(Unit) {
        launch { fall.animateTo(0f, spring(0.78f, 170f)) }
        arrive.animateTo(1f, tween(ARRIVES_MS, easing = LinearEasing))
    }
    LaunchedEffect(Unit) {
        while (left > 0f) {
            delay(50)
            if (!held && !menu && !pages.isScrollInProgress) left -= 50f / STAYS_MS
        }
        leave(0f)
    }
    val whole = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    Dialog(onDismissRequest = { leave(0f) }, properties = whole) { // STANDARD OK: an advert in the products' own looks
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            window?.run {
                // The card brings its own coming, going and shade.
                setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
                setWindowAnimations(0)
                setDimAmount(0f)
            }
        }
        val teal = colorResource(R.color.peek_teal)
        val red = colorResource(R.color.reddot_red)
        BoxWithConstraints(
            Modifier.fillMaxSize()
                .drawBehind {
                    val there = (1f - fall.value).coerceIn(0f, 1f)
                    drawRect(Color.Black, alpha = 0.66f * there)
                    // The card's own colour on the dark around it, turning as one gives way to the other.
                    val at = (pages.currentPage + pages.currentPageOffsetFraction).coerceIn(0f, 1f)
                    drawRect(
                        Brush.radialGradient(listOf(lerp(teal, red, at).copy(alpha = 0.3f * there), Color.Transparent), radius = size.maxDimension * 0.6f)
                    )
                }
                .pointerInput(Unit) {
                    // A finger on it stops the clock, whatever the finger is there for.
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        held = true
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                        } while (event.changes.any { it.pressed })
                        held = false
                    }
                }
        ) {
            val high = constraints.maxHeight.toFloat().coerceAtLeast(1f)
            HorizontalPager(
                state = pages,
                beyondViewportPageCount = 1,
                verticalAlignment = Alignment.CenterVertically,
                modifier =
                    Modifier.fillMaxSize()
                        .draggable(
                            rememberDraggableState { by ->
                                // Down goes with the finger. Up only gives a little.
                                val give = if (fall.value <= 0f && by < 0f) 0.25f else 1f
                                if (!going) scope.launch { fall.snapTo((fall.value + by * give / high).coerceIn(-0.06f, 1f)) }
                            },
                            Orientation.Vertical,
                            onDragStopped = { speed ->
                                if (fall.value > 0.16f || speed > 1_600f) leave(speed / high)
                                else fall.animateTo(0f, spring(0.78f, 170f), initialVelocity = speed / high)
                            },
                        ),
            ) { page ->
                val peek = page == 0
                val look = if (peek) peekLook() else redDotLook()
                // How far this card is from the middle, in screens: 1 is just off to the right.
                val off = { page - pages.currentPage - pages.currentPageOffsetFraction }
                Box(
                    Modifier.fillMaxWidth().systemBarsPadding().padding(horizontal = 20.dp).graphicsLayer {
                        val o = off()
                        translationY = fall.value * (high / 2 + size.height / 2 + 24.dp.toPx())
                        rotationY = o * -26f
                        rotationZ = fall.value.coerceAtLeast(0f) * 4f
                        cameraDistance = 14f
                        scaleX = 1f - 0.12f * abs(o).coerceAtMost(1f)
                        scaleY = scaleX
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    Card(
                        look = look,
                        peek = peek,
                        off = off,
                        clock = { arrive.value * ARRIVES_MS / 1000f },
                        left = { left },
                        menu = menu && pages.currentPage == page,
                        onMenu = { menu = it },
                        onClose = { leave(0f) },
                        onSee = {
                            links.openUri(if (peek) PEEK_URL else REDDOT_URL)
                            leave(0f)
                        },
                        onOther = { scope.launch { pages.animateScrollToPage(1 - page, animationSpec = spring(0.86f, 230f)) } },
                        onAway = {
                            PopupTurn.away(it)
                            leave(0f)
                        },
                    )
                }
            }
        }
    }
}

private const val ARRIVES_MS = 1_500

/** From 0 to 1 over [takes] seconds from [from] on, fast at first. */
private fun came(clock: Float, from: Float, takes: Float): Float {
    val t = 1f - ((clock - from) / takes).coerceIn(0f, 1f)
    return 1f - t * t * t
}

/** One line of a card: it comes in after the one above it, and trails a little when the card is swiped. */
private fun Modifier.line(nth: Int, clock: () -> Float, off: () -> Float) = graphicsLayer {
    val here = came(clock(), 0.38f + nth * 0.055f, 0.45f)
    alpha = here
    translationY = (1f - here) * 18.dp.toPx()
    translationX = off() * (20 + nth * 9).dp.toPx()
}

private class Look(
    val top: Color, val middle: Color, val bottom: Color, val menu: Color, val dim: Color,
    val button: Color, val onButton: Color, val tick: Color,
)

@Composable
private fun peekLook() =
    Look(
        colorResource(R.color.peek_teal), colorResource(R.color.peek_mid), colorResource(R.color.peek_deep),
        colorResource(R.color.peek_menu), colorResource(R.color.peek_dim), colorResource(R.color.peek_mint),
        colorResource(R.color.peek_on_mint), colorResource(R.color.peek_mint),
    )

@Composable
private fun redDotLook() =
    Look(
        colorResource(R.color.reddot_deep), colorResource(R.color.reddot_ink), colorResource(R.color.reddot_ink),
        colorResource(R.color.reddot_menu), colorResource(R.color.reddot_dim), colorResource(R.color.reddot_red),
        Color.White, colorResource(R.color.reddot_tick),
    )

@Composable
private fun Card(
    look: Look,
    peek: Boolean,
    off: () -> Float,
    clock: () -> Float,
    left: () -> Float,
    menu: Boolean,
    onMenu: (Boolean) -> Unit,
    onClose: () -> Unit,
    onSee: () -> Unit,
    onOther: () -> Unit,
    onAway: (Long) -> Unit,
) {
    val shape = MaterialTheme.shapes.extraLarge
    Column(
        Modifier.widthIn(max = 380.dp).fillMaxWidth().clip(shape)
            .background(Brush.verticalGradient(0f to look.top, 0.46f to look.middle, 1f to look.bottom))
            .border(1.dp, Color.White.copy(alpha = 0.11f), shape)
    ) {
        // Clipped: the picture is larger than its place and moves about in it.
        Box(Modifier.fillMaxWidth().height(196.dp).clipToBounds()) {
            val idle = rememberInfiniteTransition(label = "idle")
            val drift by idle.animateFloat(0f, 1f, infiniteRepeatable(tween(3_000, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "drift")
            // A light over the picture: a second of it, then five of nothing.
            val light by
                idle.animateFloat(
                    0f, 1f,
                    infiniteRepeatable(keyframes { durationMillis = 6_000; 0f at 1_200 using LinearEasing; 1f at 2_300; 1f at 6_000 }),
                    label = "light",
                )
            Image(
                painterResource(if (peek) R.drawable.peek_shot else R.drawable.reddot_shot),
                null,
                contentScale = ContentScale.FillWidth,
                alignment = Alignment.TopStart,
                modifier =
                    Modifier.fillMaxSize()
                        .graphicsLayer {
                            val here = came(clock(), 0.12f, 0.7f)
                            val o = off()
                            alpha = here
                            // It travels less than the card it is on, which is what gives it depth.
                            translationX = (30 - 14 * drift - 70 * o).dp.toPx()
                            translationY = (26 - 8 * drift + 90 * (1f - here)).dp.toPx()
                            rotationY = -14f + 3 * drift + 10 * o
                            rotationX = 6f - 2 * drift
                            rotationZ = 2f
                            cameraDistance = 14f
                        }
                        .drawWithContent {
                            drawContent()
                            if (light > 0f && light < 1f) {
                                val x = size.width * (light * 1.8f - 0.4f)
                                val wide = size.width * 0.16f
                                drawRect(
                                    Brush.linearGradient(
                                        listOf(Color.Transparent, Color.White.copy(alpha = 0.22f), Color.Transparent),
                                        Offset(x - wide, 0f), Offset(x + wide, wide),
                                    )
                                )
                            }
                        },
            )
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.3f to look.middle.copy(alpha = 0f), 0.97f to look.middle)))
            Row(
                Modifier.align(Alignment.BottomStart).padding(start = 20.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val icon =
                    Modifier.size(54.dp).graphicsLayer {
                        // Past its size and back.
                        val t = ((clock() - 0.3f) / 0.5f).coerceIn(0f, 1f) - 1f
                        val s = (1f + 2.6f * t * t * t + 1.6f * t * t).coerceAtLeast(0f)
                        scaleX = s
                        scaleY = s
                        translationX = off() * 24.dp.toPx()
                    }
                if (peek) PeekEye(icon)
                else {
                    val ring by idle.animateFloat(0f, 1f, infiniteRepeatable(tween(1_800, easing = LinearEasing)), label = "ring")
                    val red = look.button
                    Image(
                        painterResource(R.drawable.reddot_icon),
                        null,
                        icon.drawBehind {
                            for (k in 0..1) {
                                val t = (ring + k * 0.5f) % 1f
                                drawCircle(red, size.minDimension / 2 * (0.7f + 0.9f * t), alpha = 0.7f * (1f - t), style = Stroke(2.dp.toPx()))
                            }
                        },
                    )
                }
                Image(
                    painterResource(if (peek) R.drawable.peek_word else R.drawable.reddot_word),
                    stringResource(if (peek) R.string.popup_peek else R.string.popup_reddot),
                    contentScale = ContentScale.FillHeight,
                    modifier =
                        Modifier.height(30.dp).graphicsLayer { translationX = off() * 44.dp.toPx() }.drawWithContent {
                            clipRect(right = size.width * came(clock(), 0.45f, 0.5f)) { this@drawWithContent.drawContent() }
                        },
                )
            }
            Box(Modifier.align(Alignment.TopEnd).padding(12.dp).size(44.dp).clip(CircleShape).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(40.dp)) {
                    val line = 3.dp.toPx()
                    drawCircle(Color.Black.copy(alpha = 0.4f))
                    drawCircle(Color.White.copy(alpha = 0.13f), radius = (size.minDimension - line) / 2, style = Stroke(line))
                    drawArc(
                        Color.White, -90f, 360f * left().coerceIn(0f, 1f), false,
                        topLeft = Offset(line / 2, line / 2), size = Size(size.width - line, size.height - line),
                        style = Stroke(line, cap = StrokeCap.Round),
                    )
                }
                Icon(Icons.Outlined.Close, stringResource(R.string.close), tint = Color.White, modifier = Modifier.size(18.dp))
            }
        }
        val scroll = rememberScrollState()
        // Only where it does not fit, else it would keep the finger that sends the card away.
        Column(Modifier.verticalScroll(scroll, enabled = scroll.maxValue > 0).padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 16.dp)) {
            Text(
                stringResource(if (peek) R.string.popup_peek_where else R.string.popup_reddot_where),
                style = MaterialTheme.typography.labelMedium,
                color = Color.White,
                modifier =
                    Modifier.line(0, clock, off).border(1.dp, Color.White.copy(alpha = 0.2f), CircleShape).padding(horizontal = 12.dp, vertical = 4.dp),
            )
            Text(
                stringResource(if (peek) R.string.popup_peek_title else R.string.popup_reddot_title),
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
                modifier = Modifier.line(1, clock, off).padding(top = 12.dp, bottom = 4.dp),
            )
            if (!peek) {
                listOf(R.string.popup_reddot_1, R.string.popup_reddot_2, R.string.popup_reddot_3).forEachIndexed { nth, it ->
                    Row(Modifier.line(2 + nth, clock, off).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Outlined.Check, null, tint = look.tick, modifier = Modifier.size(20.dp))
                        Text(stringResource(it), style = MaterialTheme.typography.bodyMedium, color = Color.White)
                    }
                }
            }
            Text(
                stringResource(if (peek) R.string.popup_peek_text else R.string.popup_reddot_text),
                style = MaterialTheme.typography.bodyMedium,
                color = look.dim,
                modifier = Modifier.line(if (peek) 2 else 5, clock, off).padding(top = 4.dp, bottom = 16.dp),
            )
            Row(Modifier.line(if (peek) 3 else 6, clock, off), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onSee,
                    colors = ButtonDefaults.buttonColors(containerColor = look.button, contentColor = look.onButton),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(if (peek) R.string.popup_see_peek else R.string.popup_see_reddot), maxLines = 1)
                }
                Button(
                    onClick = onOther,
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White.copy(alpha = 0.11f), contentColor = Color.White),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(if (peek) R.string.popup_next else R.string.popup_back), maxLines = 1)
                }
            }
            Row(Modifier.line(if (peek) 4 else 7, clock, off).fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    repeat(2) { i ->
                        Canvas(Modifier.size(if ((i == 0) == peek) 22.dp else 8.dp, 8.dp)) {
                            val on = (i == 0) == peek
                            drawRoundRect(if (on) look.button else Color.White.copy(alpha = 0.2f), cornerRadius = CornerRadius(size.height / 2))
                        }
                    }
                }
                Box {
                    Text(
                        stringResource(R.string.popup_away),
                        style = MaterialTheme.typography.labelLarge,
                        color = look.dim,
                        modifier = Modifier.clip(MaterialTheme.shapes.small).clickable { onMenu(true) }.padding(horizontal = 8.dp, vertical = 12.dp),
                    )
                    // Solid, in the card's own colour.
                    DropdownMenu(expanded = menu, onDismissRequest = { onMenu(false) }, containerColor = look.menu) {
                        listOf(
                                R.string.popup_away_day to PopupTurn.DAY,
                                R.string.popup_away_3days to 3 * PopupTurn.DAY,
                                R.string.popup_away_week to 7 * PopupTurn.DAY,
                                R.string.popup_away_never to PopupTurn.NEVER,
                            )
                            .forEach { (name, ms) ->
                                DropdownMenuItem(
                                    text = { Text(stringResource(name), color = Color.White) },
                                    onClick = {
                                        onMenu(false)
                                        onAway(ms)
                                    },
                                )
                            }
                    }
                }
            }
        }
    }
}

/** Peek's mark, from its own drawing (944 units square), with the blink it has on its home page. */
@Composable
private fun PeekEye(modifier: Modifier) {
    val lid by
        rememberInfiniteTransition(label = "eye")
            .animateFloat(
                1f, 1f,
                infiniteRepeatable(
                    keyframes {
                        durationMillis = 4_500
                        1f at 4_200 using LinearEasing
                        0.06f at 4_350 using LinearEasing
                        1f at 4_500
                    }
                ),
                label = "lid",
            )
    val gaze by
        rememberInfiniteTransition(label = "gaze")
            .animateFloat(
                0f, 0f,
                infiniteRepeatable(
                    keyframes {
                        durationMillis = 9_000
                        0f at 2_000 using FastOutSlowInEasing
                        -70f at 2_250
                        -70f at 3_400 using FastOutSlowInEasing
                        0f at 3_650
                        0f at 5_000 using FastOutSlowInEasing
                        70f at 5_250
                        70f at 6_400 using FastOutSlowInEasing
                        0f at 6_650
                    }
                ),
                label = "look",
            )
    val teal = colorResource(R.color.peek_teal)
    val deep = colorResource(R.color.peek_menu)
    val mint = colorResource(R.color.peek_mint)
    val pupil = colorResource(R.color.peek_deep)
    Canvas(modifier) {
        val k = size.width / 944f
        fun at(x: Float, y: Float) = Offset((x - 40) * k, (y - 40) * k)
        val card = Path().apply { addRoundRect(RoundRect(Rect(Offset.Zero, size), CornerRadius(210 * k))) }
        clipPath(card) {
            drawRect(Brush.verticalGradient(listOf(teal, deep)))
            scale(1f, lid, at(512f, 600f)) {
                drawCircle(Color.White, 320 * k, at(512f, 570f))
                drawCircle(pupil, 132 * k, at(512f + gaze, 500f))
                drawCircle(Color.White, 36 * k, at(572f + gaze, 446f))
            }
            drawRect(mint, at(40f, 600f), Size(size.width, 384 * k))
        }
    }
}

private const val REDDOT_URL = "https://github.com/uukjtisa/reddot#installing-it"
private const val PEEK_URL = "https://github.com/uukjtisa/peek"
