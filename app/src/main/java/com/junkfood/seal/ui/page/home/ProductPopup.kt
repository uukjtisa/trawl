package com.junkfood.seal.ui.page.home

// NEW FILE (Trawl project, 2026-12-23). Not inherited from upstream.

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.junkfood.seal.R
import com.junkfood.seal.util.POPUP_OPENS
import com.junkfood.seal.util.POPUP_UNTIL
import com.junkfood.seal.util.PreferenceUtil.getInt
import com.junkfood.seal.util.PreferenceUtil.getString
import com.junkfood.seal.util.PreferenceUtil.updateInt
import com.junkfood.seal.util.PreferenceUtil.updateString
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

/** Peek, then RedDot: the maker's own two. It leaves by itself, and never stands in the way. */
@Composable
fun ProductPopup(onDismiss: () -> Unit) {
    val pages = rememberPagerState { 2 }
    val scope = rememberCoroutineScope()
    val links = LocalUriHandler.current
    var left by remember { mutableFloatStateOf(1f) }
    var held by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (left > 0f) {
            delay(50)
            if (!held && !menu && !pages.isScrollInProgress) left -= 50f / STAYS_MS
        }
        onDismiss()
    }
    val wide = DialogProperties(usePlatformDefaultWidth = false)
    Dialog(onDismissRequest = onDismiss, properties = wide) { // STANDARD OK: an advert in the products' own looks
        Box(
            Modifier.widthIn(max = 380.dp).padding(horizontal = 20.dp).pointerInput(Unit) {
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
            HorizontalPager(state = pages, pageSpacing = 40.dp, verticalAlignment = Alignment.CenterVertically) { page ->
                val peek = page == 0
                val look = if (peek) peekLook() else redDotLook()
                Card(
                    look = look,
                    peek = peek,
                    left = left,
                    menu = menu && pages.currentPage == page,
                    onMenu = { menu = it },
                    onClose = onDismiss,
                    onSee = {
                        links.openUri(if (peek) PEEK_URL else REDDOT_URL)
                        onDismiss()
                    },
                    onOther = { scope.launch { pages.animateScrollToPage(1 - page) } },
                    onAway = {
                        PopupTurn.away(it)
                        onDismiss()
                    },
                )
            }
        }
    }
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
    left: Float,
    menu: Boolean,
    onMenu: (Boolean) -> Unit,
    onClose: () -> Unit,
    onSee: () -> Unit,
    onOther: () -> Unit,
    onAway: (Long) -> Unit,
) {
    val shape = MaterialTheme.shapes.extraLarge
    Column(
        Modifier.fillMaxWidth().clip(shape)
            .background(Brush.verticalGradient(0f to look.top, 0.46f to look.middle, 1f to look.bottom))
            .border(1.dp, Color.White.copy(alpha = 0.11f), shape)
    ) {
        Box(Modifier.fillMaxWidth().height(196.dp)) {
            val drift by
                rememberInfiniteTransition(label = "drift")
                    .animateFloat(0f, 1f, infiniteRepeatable(tween(6_000), RepeatMode.Reverse), label = "drift")
            Image(
                painterResource(if (peek) R.drawable.peek_shot else R.drawable.reddot_shot),
                null,
                contentScale = ContentScale.FillWidth,
                alignment = Alignment.TopStart,
                modifier =
                    Modifier.fillMaxSize().graphicsLayer {
                        translationX = (30 - 14 * drift).dp.toPx()
                        translationY = (26 - 8 * drift).dp.toPx()
                        rotationY = -14f
                        rotationX = 6f
                        rotationZ = 2f
                        cameraDistance = 14f
                    },
            )
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.3f to look.middle.copy(alpha = 0f), 0.97f to look.middle)))
            Row(
                Modifier.align(Alignment.BottomStart).padding(start = 20.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (peek) PeekEye(Modifier.size(54.dp)) else Image(painterResource(R.drawable.reddot_icon), null, Modifier.size(54.dp))
                Image(
                    painterResource(if (peek) R.drawable.peek_word else R.drawable.reddot_word),
                    stringResource(if (peek) R.string.popup_peek else R.string.popup_reddot),
                    contentScale = ContentScale.FillHeight,
                    modifier = Modifier.height(30.dp),
                )
            }
            Box(Modifier.align(Alignment.TopEnd).padding(12.dp).size(44.dp).clip(CircleShape).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(40.dp)) {
                    val line = 3.dp.toPx()
                    drawCircle(Color.Black.copy(alpha = 0.4f))
                    drawCircle(Color.White.copy(alpha = 0.13f), radius = (size.minDimension - line) / 2, style = Stroke(line))
                    drawArc(
                        Color.White, -90f, 360f * left.coerceIn(0f, 1f), false,
                        topLeft = Offset(line / 2, line / 2), size = Size(size.width - line, size.height - line),
                        style = Stroke(line, cap = StrokeCap.Round),
                    )
                }
                Icon(Icons.Outlined.Close, stringResource(R.string.close), tint = Color.White, modifier = Modifier.size(18.dp))
            }
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 16.dp)) {
            Text(
                stringResource(if (peek) R.string.popup_peek_where else R.string.popup_reddot_where),
                style = MaterialTheme.typography.labelMedium,
                color = Color.White,
                modifier =
                    Modifier.border(1.dp, Color.White.copy(alpha = 0.2f), CircleShape).padding(horizontal = 12.dp, vertical = 4.dp),
            )
            Text(
                stringResource(if (peek) R.string.popup_peek_title else R.string.popup_reddot_title),
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
                modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
            )
            if (!peek) {
                listOf(R.string.popup_reddot_1, R.string.popup_reddot_2, R.string.popup_reddot_3).forEach {
                    Row(Modifier.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Outlined.Check, null, tint = look.tick, modifier = Modifier.size(20.dp))
                        Text(stringResource(it), style = MaterialTheme.typography.bodyMedium, color = Color.White)
                    }
                }
            }
            Text(
                stringResource(if (peek) R.string.popup_peek_text else R.string.popup_reddot_text),
                style = MaterialTheme.typography.bodyMedium,
                color = look.dim,
                modifier = Modifier.padding(top = 4.dp, bottom = 16.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    repeat(2) { i ->
                        val here = (i == 0) == peek
                        val wide by animateDpAsState(if (here) 20.dp else 8.dp, label = "dot")
                        Box(Modifier.size(wide, 8.dp).background(if (here) look.button else Color.White.copy(alpha = 0.2f), CircleShape))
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
                drawCircle(pupil, 132 * k, at(512f, 500f))
                drawCircle(Color.White, 36 * k, at(572f, 446f))
            }
            drawRect(mint, at(40f, 600f), Size(size.width, 384 * k))
        }
    }
}

private const val REDDOT_URL = "https://github.com/uukjtisa/reddot#installing-it"
private const val PEEK_URL = "https://github.com/uukjtisa/peek"
