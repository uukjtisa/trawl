package com.junkfood.seal.ui.bubble

// NEW FILE (Trawl project, 2026-08-25). Not inherited from upstream.
//
// The bubble, its panel and its drop target, from design/v0.1.0-baseline-mockup-ui.html
// (.bubble / .bcore / .ring, .bpanel / .bh / .bpaste / .btask / .bfoot, .dropx).
//
// WHY THREE COMPOSABLES AND NOT ONE. Each of these is a SEPARATE OVERLAY WINDOW (see
// BubbleService). They cannot be one composable in one window, because a window big enough to
// hold a panel anchored anywhere on screen is a window covering the whole screen -- and a
// full-screen ComposeView swallows every touch meant for the app underneath it. So the bubble
// stays a 60dp window you can drag, the panel is its own wrap-content window that only exists
// while it is open, and the X is a third, deliberately untouchable one.
//
// The first cut of this file had only detectDragGestures. It moved and it drew, and that was
// all -- which is exactly what he saw: "the flaoting window aint een clickable its liek a
// design".

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.spring
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.runtime.mutableIntStateOf
import com.junkfood.seal.ui.component.TrawlSegmented
import com.junkfood.seal.util.BUBBLE_MODE
import com.junkfood.seal.util.BUBBLE_MODE_ASK
import com.junkfood.seal.util.BUBBLE_MODE_AUDIO
import com.junkfood.seal.util.BUBBLE_MODE_VIDEO
import com.junkfood.seal.util.PreferenceUtil.getInt
import com.junkfood.seal.util.PreferenceUtil.updateInt
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.junkfood.seal.R
import com.junkfood.seal.ui.theme.LocalTrawlTokens
import com.junkfood.seal.ui.theme.SealTheme
import kotlin.math.roundToInt
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.runtime.remember
import androidx.compose.material3.LocalTextStyle
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.heightIn
import kotlinx.coroutines.delay
import androidx.compose.runtime.LaunchedEffect
import com.junkfood.seal.util.PreferenceUtil.getBoolean
import com.junkfood.seal.util.PreferenceUtil
import com.junkfood.seal.util.CLIPBOARD_AUTOPASTE
import com.junkfood.seal.util.TrawlLog
import com.junkfood.seal.util.FileUtil
import androidx.compose.ui.platform.LocalContext

/** What the bubble is currently saying, in priority order. */
enum class BubbleState {
    RUNNING,
    DONE,
    ERROR,
}

/** The design's cap: beyond four rings the circle stops being readable and shows a count. */
private const val MAX_RINGS = 4

/** Panel width from the contract (`.bpanel{width:300px}`), needed by the service to place it. */
const val BUBBLE_PANEL_WIDTH_DP = 300

/** Room along the window's free edge for the corner that resizes it. */
private const val GRIP_STRIP_DP = 14

/** The bubble's own diameter, likewise needed for placement maths. */
const val BUBBLE_SIZE_DP = 60

/**
 * Transparent slack around the bubble, inside its own overlay window.
 *
 * The window is WRAP_CONTENT around whatever this composable measures, and the bubble scales to
 * 1.08 while being dragged. Sized to the circle exactly, the grown circle draws past the window's
 * surface and the compositor cuts it off square -- so the thing advertising itself as a floating
 * circle showed visible straight edges the moment you touched it. The drop target already avoids
 * this by sitting a 58dp circle inside a 90dp box; this is the same trick.
 *
 * 8dp covers the 1.08 scale (2.4dp of overflow) with room left for the shadow.
 */
const val BUBBLE_PAD_DP = 8

/** What the overlay window actually measures: the circle plus its slack on both sides. */
const val BUBBLE_WINDOW_DP = BUBBLE_SIZE_DP + 2 * BUBBLE_PAD_DP

/**
 * The two facts the bubble's window and the X's window both need to agree on.
 *
 * They are different windows with different compositions, so this is held by the Service and
 * handed to both. Snapshot state, so a change in the bubble's gesture loop recomposes the X.
 */
class BubbleUi {
    var dragging by mutableStateOf(false)
    var hot by mutableStateOf(false)
    var pressed by mutableStateOf(false)

    /** Dropped on the X: it goes down the drain before its window goes. */
    var leaving by mutableStateOf(false)

    /** Counts finished downloads, and each one makes the bubble hop. */
    var cheers by mutableIntStateOf(0)
    var notice by mutableStateOf<BubbleNotice?>(null)

    /** Somebody chose the window's size, so it fills its window instead of the other way round. */
    var sized by mutableStateOf(false)
}

// ── the bubble ───────────────────────────────────────────────────────────────────────────────

@Composable
fun BubbleOverlay(ui: BubbleUi) {
    // Collected rather than passed: the overlay is composed by the Service, which has no access
    // to the Activity's state.
    val tasks by BubbleTasks.tasks.collectAsState()
    // The overlay is its own window, outside the activity's composition, so it must establish
    // the theme itself -- otherwise it renders with Material defaults against the user's chosen
    // palette and looks like a different app's widget.
    SealTheme {
        val tokens = LocalTrawlTokens.current
        val scheme = MaterialTheme.colorScheme
        // Not `finished`, which is DONE alone -- a failed download is not still downloading.
        val live = tasks.filterNot { it.settled }
        // What the bubble DRAWS is outstanding work, not session history. Rings and the overflow
        // badge both counted `tasks`, which retains finished and failed rows on purpose -- so a
        // drained queue still showed "+5", and a ring per row, long after everything was done.
        val active = tasks.filter { it.active }

        val state =
            when {
                tasks.any { it.error } -> BubbleState.ERROR
                tasks.isNotEmpty() && live.isEmpty() -> BubbleState.DONE
                else -> BubbleState.RUNNING
            }

        val ringColor =
            when (state) {
                BubbleState.RUNNING -> scheme.primary
                BubbleState.DONE -> tokens.ok
                BubbleState.ERROR -> tokens.bad
            }

        // Grabbing swells it; hovering the X shrinks it, so the bubble reads as being about to
        // go down the drain rather than as merely overlapping a red circle.
        val scale by
            animateFloatAsState(
                targetValue =
                    when {
                        ui.leaving -> 0f
                        ui.hot -> 0.82f
                        ui.dragging -> 1.08f
                        ui.pressed -> 0.88f
                        else -> 1f
                    },
                animationSpec = spring(dampingRatio = 0.55f, stiffness = 600f),
                label = "bubbleGrab",
            )
        val pop = remember { Animatable(0f) }
        LaunchedEffect(Unit) { pop.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = 350f)) }
        LaunchedEffect(ui.cheers) {
            if (ui.cheers == 0) return@LaunchedEffect
            pop.animateTo(1.12f, tween(110))
            pop.animateTo(1f, spring(dampingRatio = 0.4f, stiffness = 420f))
        }

        Box(
            modifier =
                // Measures the padded window, then insets back to the circle, so everything below
                // this line keeps the geometry it always had -- the rings included -- while the
                // scale has somewhere to grow into.
                Modifier.size(BUBBLE_WINDOW_DP.dp)
                    .padding(BUBBLE_PAD_DP.dp)
                    // An overshoot dips under zero on the way out, which would flip it over.
                    .graphicsScale((scale * pop.value).coerceAtLeast(0f))
                    .drawBehind {
                        // Rings sit outside the core, innermost first, 3dp thick with a 2dp gap.
                        val visible = active.take(MAX_RINGS)
                        visible.forEachIndexed { i, task ->
                            val inset = i * 5.dp.toPx()
                            val stroke = 3.dp.toPx()
                            val d = size.minDimension - inset * 2f - stroke
                            val topLeft = Offset((size.width - d) / 2f, (size.height - d) / 2f)
                            // Track first, then the filled sweep, so an empty ring still reads
                            // as "a download exists" rather than as nothing at all.
                            drawArc(
                                color = Color.White.copy(alpha = 0.09f),
                                startAngle = -90f,
                                sweepAngle = 360f,
                                useCenter = false,
                                topLeft = topLeft,
                                size = Size(d, d),
                                style = Stroke(width = stroke),
                            )
                            drawArc(
                                color = if (task.error) tokens.bad else ringColor,
                                startAngle = -90f,
                                sweepAngle = 360f * task.progress.coerceIn(0f, 1f),
                                useCenter = false,
                                topLeft = topLeft,
                                size = Size(d, d),
                                style = Stroke(width = stroke),
                            )
                        }
                    },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier =
                    Modifier.size(
                            if (active.isEmpty()) BUBBLE_SIZE_DP.dp
                            else (BUBBLE_SIZE_DP - MAX_RINGS * 5).dp
                        )
                        .clip(CircleShape)
                        .background(scheme.surfaceContainer)
                        .border(1.dp, tokens.glassLine, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (active.size > MAX_RINGS) {
                    Text(
                        text = "+${active.size - MAX_RINGS}",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.W800,
                        color = scheme.onSurface,
                    )
                } else {
                    Icon(
                        painter = painterResource(R.drawable.trawl_mark),
                        contentDescription = stringResource(R.string.floating_bubble),
                        tint = scheme.primary,
                        modifier = Modifier.size(21.dp),
                    )
                }
            }
        }
    }
}


// ── the drop target ──────────────────────────────────────────────────────────────────────────

/**
 * `.dropx` -- the X at bottom centre that appears while the bubble is being dragged.
 *
 * Purely a picture. Its window is FLAG_NOT_TOUCHABLE and the hit test is done by distance in the
 * Service, exactly as the mockup does it -- which also means the X can never eat a touch meant
 * for whatever app is underneath.
 */
@Composable
fun BubbleDropTarget(ui: BubbleUi) {
    SealTheme {
        val tokens = LocalTrawlTokens.current
        val scale by
            animateFloatAsState(
                targetValue =
                    when {
                        !ui.dragging -> 0.7f
                        ui.hot -> 1.28f
                        else -> 1f
                    },
                animationSpec = tween(200, easing = CubicBezierEasing(0.2f, 0.8f, 0.3f, 1f)),
                label = "dropxScale",
            )
        val alpha by
            animateFloatAsState(
                targetValue = if (ui.dragging) 1f else 0f,
                animationSpec = tween(200),
                label = "dropxAlpha",
            )
        Box(Modifier.size(90.dp), contentAlignment = Alignment.Center) {
            Box(
                modifier =
                    Modifier.size(58.dp)
                        .graphicsScale(scale, alpha)
                        .clip(CircleShape)
                        .background(tokens.bad.copy(alpha = if (ui.hot) 0.45f else 0.18f))
                        .border(1.dp, tokens.bad.copy(alpha = 0.5f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.bubble_dismiss),
                    tint = if (ui.hot) Color.White else tokens.bad,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }
}

// ── the panel ────────────────────────────────────────────────────────────────────────────────

/**
 * `.bpanel` -- what a tap on the bubble opens.
 *
 * The rows carry the verb that fits the row's own state. A single "cancel" for everything would
 * be simpler and would also be the wrong control on three states out of four: you pause a
 * running download, you resume a paused one, and a failed one wants retrying, not deleting.
 */
@Composable
internal fun BubblePanel(
    onAction: (String, BubbleAction) -> Unit,
    onRetryFailed: () -> Unit,
    onClear: () -> Unit,
    onDownload: (String) -> Unit,
    onReadClipboard: () -> String,
    listMaxDp: Int,
    sized: Boolean,
    gripLeft: Boolean,
    gripTop: Boolean,
    resize: PanelResize,
    onInputFocus: (Boolean) -> Unit,
    notice: BubbleNotice?,
    onNoticeDismiss: () -> Unit,
    onClose: () -> Unit,
    onHide: () -> Unit,
    onTurnOff: () -> Unit,
) {
    var url by remember { mutableStateOf("") }
    var autoPaste by remember { mutableStateOf(CLIPBOARD_AUTOPASTE.getBoolean()) }
    var mode by remember { mutableIntStateOf(BUBBLE_MODE.getInt()) }
    val download = {
        onDownload(url)
        // On Video and Audio the window stays, so the field makes room for the next link.
        if (mode != BUBBLE_MODE_ASK) url = ""
    }

    // Opening the panel is the only moment the clipboard is legally readable -- since Android 10
    // an unfocused app gets null, and this window has just taken focus. The link is pasted, not
    // acted on: it lands where it was going anyway and the decision stays with the download
    // button. The small delay lets focus actually arrive.
    LaunchedEffect(autoPaste) {
        if (!autoPaste) return@LaunchedEffect
        delay(400)
        if (url.isEmpty()) {
            onReadClipboard().takeIf { it.isNotBlank() }?.let { url = it }
        }
    }
    val tasks by BubbleTasks.tasks.collectAsState()
    SealTheme {
        val tokens = LocalTrawlTokens.current
        val scheme = MaterialTheme.colorScheme
        // Not `finished`, which is DONE alone -- a failed download is not still downloading.
        val live = tasks.filterNot { it.settled }
        Box(
            modifier =
                (if (sized) Modifier.fillMaxSize() else Modifier.width(BUBBLE_PANEL_WIDTH_DP.dp))
                    .clip(RoundedCornerShape(22.dp))
                    .background(scheme.surfaceContainer)
                    .border(1.dp, tokens.glassLine, RoundedCornerShape(22.dp))
        ) {
        Column(
            modifier =
                Modifier.padding(13.dp)
                    // A strip of its own for the corner to be dragged by, clear of every button.
                    .padding(
                        top = if (gripTop) GRIP_STRIP_DP.dp else 0.dp,
                        bottom = if (gripTop) 0.dp else GRIP_STRIP_DP.dp,
                    )
        ) {
            // .bh
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 2.dp, bottom = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.trawl_mark),
                    contentDescription = null,
                    tint = scheme.primary,
                    modifier = Modifier.size(19.dp),
                )
                Text(
                    text =
                        if (live.isEmpty()) {
                            val failed = tasks.count { it.state == BubbleTaskState.ERROR }
                            if (failed > 0) stringResource(R.string.bubble_failed, failed)
                            else stringResource(R.string.bubble_all_done)
                        }
                        else stringResource(R.string.bubble_downloading, live.size),
                    fontSize = 13.sp,
                    fontWeight = FontWeight(650),
                    color = scheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    Modifier.size(28.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onClose),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.close),
                        tint = scheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            // `.bpaste`, but a real launcher rather than a shortcut into the app. A link
            // pasted here starts a download from here; the only thing handed off is the
            // CONFIGURE step, which is QuickDownloadActivity's whole job and would be a bad
            // thing to reimplement inside a 300dp overlay.
            Row(
                modifier =
                    Modifier.fillMaxWidth()
                        .padding(bottom = 6.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(scheme.surface)
                        .dashedOutline(scheme.outline, 13.dp)
                        .padding(start = 10.dp, end = 5.dp, top = 5.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (url.isEmpty()) {
                        Text(
                            text = stringResource(R.string.bubble_paste),
                            fontSize = 12.sp,
                            fontWeight = FontWeight(650),
                            color = scheme.onSurfaceVariant,
                        )
                    }
                    BasicTextField(
                        value = url,
                        onValueChange = { url = it },
                        singleLine = true,
                        textStyle =
                            LocalTextStyle.current.copy(
                                fontSize = 12.sp,
                                fontWeight = FontWeight(650),
                                color = scheme.onSurface,
                            ),
                        cursorBrush = SolidColor(scheme.primary),
                        keyboardOptions =
                            KeyboardOptions(
                                keyboardType = KeyboardType.Uri,
                                imeAction = ImeAction.Go,
                            ),
                        keyboardActions = KeyboardActions(onGo = { if (url.isNotBlank()) download() }),
                        modifier =
                            Modifier.fillMaxWidth().onFocusChanged { onInputFocus(it.isFocused) },
                    )
                }
                // Only present when there is something to clear: a permanently visible X on an
                // empty field is a control that does nothing most of the time.
                if (url.isNotEmpty()) {
                    Box(
                        Modifier.size(30.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .clickable { url = "" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.clear),
                            tint = scheme.onSurfaceVariant,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                }
                // Reading the clipboard is legal here only because this window takes focus --
                // since Android 10 an unfocused app gets null, silently. That is exactly why
                // the first cut had to bounce to the Activity instead.
                Box(
                    Modifier.size(30.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .clickable { onReadClipboard().takeIf { it.isNotBlank() }?.let { url = it } },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_paste_trawl),
                        contentDescription = stringResource(R.string.paste),
                        tint = scheme.onSurfaceVariant,
                        modifier = Modifier.size(15.dp),
                    )
                }
                Box(
                    Modifier.size(30.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(
                            if (url.isBlank()) tokens.surfaceHigh else scheme.primary
                        )
                        .clickable(enabled = url.isNotBlank()) { download() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_download_trawl),
                        contentDescription = stringResource(R.string.download),
                        tint =
                            if (url.isBlank()) scheme.onSurfaceVariant else scheme.onPrimary,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }

            TrawlSegmented(
                options =
                    listOf(
                        BUBBLE_MODE_ASK to stringResource(R.string.bubble_ask_first),
                        BUBBLE_MODE_VIDEO to stringResource(R.string.video),
                        BUBBLE_MODE_AUDIO to stringResource(R.string.audio),
                    ),
                selected = mode,
                onSelect = {
                    mode = it
                    BUBBLE_MODE.updateInt(it)
                },
                modifier = Modifier.padding(bottom = 8.dp),
            )
            notice?.let {
                BubbleNoticeCard(
                    notice = it,
                    onDismiss = onNoticeDismiss,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                )
            }

            if (tasks.isEmpty()) {
                // .bempty
                Column(
                    modifier =
                        Modifier.fillMaxWidth()
                            .then(if (sized) Modifier.weight(1f) else Modifier)
                            .padding(top = 14.dp, bottom = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement =
                        Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_fish),
                        contentDescription = null,
                        tint = tokens.ok,
                        modifier = Modifier.size(60.dp),
                    )
                    Text(
                        text = stringResource(R.string.bubble_empty),
                        fontSize = 11.5.sp,
                        lineHeight = 17.sp,
                        color = scheme.onSurfaceVariant,
                    )
                }
            } else {
                // Scrolls rather than truncates. `take(4)` hid the rest of the queue, and letting
                // the column grow instead would push the footer -- "Hide bubble" and "Turn off" --
                // off the bottom of the screen, which is where the way out lives.
                //
                // EVERY row, not just the unfinished ones. This listed `live`, so a DONE row was
                // retained in BubbleTasks, counted by the badge, and never actually shown -- which
                // is why the count could say 5 with nothing on screen to act on. It also left the
                // row's own "tap a finished download to play it" branch unreachable, since the
                // only rows that could be tapped were the ones still running.
                Column(
                    modifier =
                        (if (sized) Modifier.weight(1f) else Modifier.heightIn(max = listMaxDp.dp))
                            .verticalScroll(rememberScrollState())
                ) {
                    tasks.forEach { task -> BubbleTaskRow(task, onAction) }
                }
                val failed = tasks.count { it.state == BubbleTaskState.ERROR }
                val settled = tasks.count { it.settled }
                // Only the ones with something to do: a dead button here costs a row of a small
                // window.
                if (settled > 0) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (failed > 0) {
                            FootButton(
                                text = stringResource(R.string.bubble_retry_failed, failed),
                                color = scheme.primary,
                                border = scheme.primary.copy(alpha = 0.35f),
                                onClick = onRetryFailed,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        FootButton(
                            text = stringResource(R.string.clear),
                            color = scheme.onSurfaceVariant,
                            border = scheme.outline,
                            onClick = onClear,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            Row(
                modifier =
                    Modifier.fillMaxWidth()
                        .padding(top = 4.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .clickable {
                            autoPaste = !autoPaste
                            PreferenceUtil.updateValue(CLIPBOARD_AUTOPASTE, autoPaste)
                        }
                        .padding(horizontal = 6.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_paste_trawl),
                    contentDescription = null,
                    tint = if (autoPaste) scheme.primary else scheme.onSurfaceVariant,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = stringResource(R.string.clipboard_autopaste),
                    fontSize = 11.sp,
                    fontWeight = FontWeight(550),
                    color = scheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = stringResource(if (autoPaste) R.string.state_on else R.string.state_off),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.W700,
                    letterSpacing = 0.06.em,
                    color = if (autoPaste) tokens.ok else scheme.onSurfaceVariant,
                )
            }

            // .bfoot -- "hide" is for this download, "turn off" is for good. Two different
            // intentions that a single X would collapse into one ambiguous gesture.
            Row(
                modifier =
                    Modifier.fillMaxWidth()
                        .padding(top = 10.dp)
                        .drawTopRule(scheme.outline),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FootButton(
                    text = stringResource(R.string.bubble_hide),
                    color = scheme.onSurfaceVariant,
                    border = scheme.outline,
                    onClick = onHide,
                    modifier = Modifier.weight(1f),
                )
                FootButton(
                    text = stringResource(R.string.bubble_turn_off),
                    color = tokens.bad,
                    border = tokens.bad.copy(alpha = 0.35f),
                    onClick = onTurnOff,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        PanelGrip(
            atLeft = gripLeft,
            atTop = gripTop,
            resize = resize,
            modifier =
                Modifier.align(
                    if (gripTop) (if (gripLeft) Alignment.TopStart else Alignment.TopEnd)
                    else (if (gripLeft) Alignment.BottomStart else Alignment.BottomEnd)
                ),
        )
        }
    }
}

/** The window grows out of the bubble beside it, and shrinks back into it. */
@Composable
internal fun GrowFromBubble(
    shown: Boolean,
    originX: Float,
    originY: Float,
    content: @Composable () -> Unit,
) {
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    val grown by
        animateFloatAsState(
            targetValue = if (shown && entered) 1f else 0f,
            // No overshoot: past full size its own window would cut the edges off.
            animationSpec = spring(dampingRatio = 1f, stiffness = if (shown) 420f else 1100f),
            label = "panelGrow",
        )
    Box(
        Modifier.graphicsLayer {
            transformOrigin = TransformOrigin(originX, originY)
            scaleX = 0.35f + 0.65f * grown
            scaleY = 0.35f + 0.65f * grown
            alpha = (grown * 1.8f).coerceAtMost(1f)
        }
    ) {
        content()
    }
}

/** `.btask` -- name, status, a 3dp progress hairline, and the verb that fits its state. */
/**
 * One row, with the swipe that was missing.
 *
 * ONLY SETTLED ROWS SWIPE. A finished or failed row is the stale thing the panel had no verb for
 * -- Clear was all-or-nothing, so one dead row meant losing the live ones too. A running row is
 * deliberately not swipeable: it already carries pause and cancel as explicit buttons, and a
 * gesture that silently killed a download in progress is a worse bug than the one being fixed.
 */
@Composable
private fun BubbleTaskRow(task: BubbleTask, onAction: (String, BubbleAction) -> Unit) {
    if (!task.settled) {
        BubbleTaskRowContent(task, onAction)
        return
    }
    val dismissState = rememberSwipeToDismissBoxState()
    val onDismiss = { BubbleTasks.dismiss(task.id) }
    LaunchedEffect(dismissState.currentValue) {
        when (dismissState.currentValue) {
            SwipeToDismissBoxValue.EndToStart,
            SwipeToDismissBoxValue.StartToEnd -> onDismiss()
            else -> {}
        }
    }
    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromEndToStart = true,
        enableDismissFromStartToEnd = true,
        backgroundContent = {
            Box(
                Modifier.fillMaxSize()
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            ) {
                Icon(
                    Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.clear),
                    modifier = Modifier.align(Alignment.CenterEnd).padding(end = 12.dp).size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
    ) {
        BubbleTaskRowContent(task, onAction)
    }
}

@Composable
private fun BubbleTaskRowContent(task: BubbleTask, onAction: (String, BubbleAction) -> Unit) {
    val tokens = LocalTrawlTokens.current
    val scheme = MaterialTheme.colorScheme
    val bad = task.state == BubbleTaskState.ERROR
    // Null for a finished row: there is no verb left. It offered PAUSE, because DONE fell through
    // to the catch-all -- harmless while finished rows were never drawn, and plainly wrong the
    // moment they were. Opening it is the row's own tap, and forgetting it is the swipe.
    val control: Pair<ImageVector, BubbleAction>? =
        when (task.state) {
            BubbleTaskState.ERROR ->
                if (task.pick) Icons.Outlined.Checklist to BubbleAction.PICK
                else Icons.Rounded.Refresh to BubbleAction.RETRY
            BubbleTaskState.PAUSED -> Icons.Rounded.PlayArrow to BubbleAction.RESUME
            // Pausing something that has not started is a no-op dressed as a control; a queued
            // task's only meaningful verb is "drop it".
            BubbleTaskState.QUEUED -> Icons.Rounded.Close to BubbleAction.CANCEL
            BubbleTaskState.DONE -> null
            BubbleTaskState.RUNNING -> Icons.Rounded.Pause to BubbleAction.PAUSE
        }
    val context = LocalContext.current
    val playable = task.state == BubbleTaskState.DONE && !task.filePath.isNullOrBlank()
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                // Only finished rows with a real path react. A running row has nothing to open,
                // and a dead click on a control surface reads as a broken app.
                .then(
                    if (playable)
                        Modifier.clickable {
                            FileUtil.openFile(task.filePath.orEmpty()) {
                                TrawlLog.w("Bubble: could not open ${task.filePath}: ${it.message}")
                            }
                        }
                    else Modifier
                )
                .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = task.title.ifBlank { stringResource(R.string.unknown) },
                fontSize = 12.sp,
                fontWeight = FontWeight(550),
                color = scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = task.statusLine(),
                fontSize = 10.5.sp,
                fontWeight = if (bad) FontWeight.W600 else FontWeight.Normal,
                color = if (bad) tokens.bad else scheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 3.dp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // .mini -- a failed row fills red rather than showing how far it got, because how
            // far it got is not the news.
            Box(
                Modifier.fillMaxWidth()
                    .padding(top = 6.dp)
                    .height(3.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.1f))
            ) {
                Box(
                    Modifier.fillMaxWidth(
                            if (bad) 1f else task.progress.coerceIn(0f, 1f)
                        )
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(50))
                        .background(if (bad) tokens.bad else scheme.primary)
                )
            }
        }
        control?.let { (icon, action) ->
            Box(
                Modifier.size(30.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(tokens.surfaceHigh)
                    .clickable { onAction(task.id, action) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = action.name,
                    tint = scheme.onSurfaceVariant,
                    modifier = Modifier.size(15.dp),
                )
            }
        }
    }
}

@Composable
private fun BubbleTask.statusLine(): String =
    when (state) {
        BubbleTaskState.QUEUED -> stringResource(R.string.bubble_queued)
        BubbleTaskState.PAUSED -> stringResource(R.string.status_paused)
        BubbleTaskState.ERROR -> reason.ifBlank { stringResource(R.string.bubble_failed) }
        BubbleTaskState.DONE -> stringResource(R.string.completed)
        BubbleTaskState.RUNNING -> {
            val pct = "${(progress.coerceIn(0f, 1f) * 100).roundToInt()}%"
            if (detail.isBlank()) pct else "$pct · $detail"
        }
    }

@Composable
private fun FootButton(
    text: String,
    color: Color,
    border: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .height(36.dp)
            .clip(RoundedCornerShape(11.dp))
            .border(BorderStroke(1.dp, border), RoundedCornerShape(11.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, fontSize = 11.5.sp, fontWeight = FontWeight.W600, color = color)
    }
}

// ── small drawing helpers ────────────────────────────────────────────────

/** Scale (and optionally fade) without disturbing layout -- these all sit in fixed-size windows. */
private fun Modifier.graphicsScale(scale: Float, alpha: Float = 1f): Modifier = graphicsLayer {
    scaleX = scale
    scaleY = scale
    this.alpha = alpha
}

/**
 * A dashed rounded outline.
 *
 * `Modifier.border` cannot dash -- it takes a Brush, not a PathEffect -- so the paste row's
 * "empty slot" border has to be drawn. Dashed rather than solid on purpose: it is the one row in
 * the panel that holds nothing yet.
 */
private fun Modifier.dashedOutline(color: Color, radius: Dp): Modifier = drawBehind {
    drawRoundRect(
        color = color,
        cornerRadius = CornerRadius(radius.toPx(), radius.toPx()),
        style =
            Stroke(
                width = 1.dp.toPx(),
                pathEffect =
                    PathEffect.dashPathEffect(
                        floatArrayOf(4.dp.toPx(), 3.dp.toPx()),
                        0f,
                    ),
            ),
    )
}

/** `.bfoot`'s separator. A top border on a Row would also draw down the sides. */
private fun Modifier.drawTopRule(color: Color): Modifier = drawBehind {
    drawLine(
        color = color,
        start = Offset(0f, 0f),
        end = Offset(size.width, 0f),
        strokeWidth = 1.dp.toPx(),
    )
}
