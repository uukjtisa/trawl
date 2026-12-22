// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.
//
// The maker's About page, the same one every app of his carries. Ported value for value from its
// contract: never restyled to fit Trawl. The palette is Trawl's; the shape and motion are not.
//
// `FontVariation` and `TextStyle(brush = ...)` are still marked experimental; opted in at file level.
@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package com.junkfood.seal.ui.about

import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import java.util.Locale
import com.junkfood.seal.R

// ---------------------------------------------------------------- the maker (from maker/maker.js)

/** Who signs the page. Filled from the maker file once per app; never typed from memory. */
object Maker {
    /** The PUBLIC handle, as it should read. Never a legal name. */
    const val HANDLE = "niccc2007"

    /** Appended to every app's description. */
    const val TAIL = "Open source, GPL-3.0, no ads, no accounts, no paywalls."

    /** Blank hides the Support card completely: no placeholder, no "coming soon". */
    const val SUPPORT_URL = "https://ko-fi.com/thethirdy2007"
    const val SUPPORT_TEXT =
        "Free and open source, always. Nothing is locked — Any value helps especially for a student like me. You could help my daily: Public transportation, food, and school supplies/materials."

    /** The maker's mark: stroked paths on a 24-unit grid. */
    val MARK_PATHS = listOf("M6 18V6l12 12V6", "M4.5 20.4c5-1.6 11-2.2 15 .2")
    const val MARK_STROKE = 1.6f
}

// ---------------------------------------------------------------- palette (contract 2)

/**
 * The nine colours the page reads. Map them from the app's theme; when the app has no `high`
 * or `accentDim`, use [SignaturePalette.derive], which keeps a saturated accent from turning
 * the plate into a coloured slab.
 */
data class SignaturePalette(
    val surface: Color, val raised: Color, val high: Color, val accentDim: Color, val accent: Color,
    val onSurface: Color, val fg2: Color, val fg3: Color, val lineSoft: Color,
) {
    /** Light or dark is read off the surface, not the system theme (contract 2). */
    val light: Boolean get() = surface.luminance() > 0.5f

    companion object {
        /** The reference palette, dark. */
        val ReferenceDark = SignaturePalette(
            surface = Color(0xFF1C1C1A), raised = Color(0xFF232320), high = Color(0xFF2A2A26),
            accentDim = Color(0xFF31434B), accent = Color(0xFF7FA8B8), onSurface = Color(0xFFE8E6E1),
            fg2 = Color(0xFF9A968D), fg3 = Color(0xFF6B6860), lineSoft = Color(0xFF232320),
        )

        /** The reference palette, light. */
        val ReferenceLight = SignaturePalette(
            surface = Color(0xFFFFFFFF), raised = Color(0xFFFAF9F6), high = Color(0xFFE4E1DA),
            accentDim = Color(0xFFCBDDE4), accent = Color(0xFF3E6E82), onSurface = Color(0xFF22211E),
            fg2 = Color(0xFF615D55), fg3 = Color(0xFF8B867C), lineSoft = Color(0xFFE9E6DF),
        )

        /** Contract 2's derivation, for an app that only has surface, accent and text colours. */
        fun derive(
            surface: Color, raised: Color, accent: Color, onSurface: Color, fg2: Color, lineSoft: Color,
            fg3: Color? = null,
        ): SignaturePalette {
            val light = surface.luminance() > 0.5f
            val muted = lerp(Color(0xFF7B878C), accent, 0.45f)
            return SignaturePalette(
                surface = surface, raised = raised,
                high = if (light) lerp(surface, Color.Black, 0.08f) else lerp(surface, Color.White, 0.055f),
                accentDim = if (light) lerp(Color.White, muted, 0.22f) else lerp(surface, muted, 0.27f),
                accent = accent, onSurface = onSurface, fg2 = fg2,
                fg3 = fg3 ?: lerp(surface, fg2, 0.72f), lineSoft = lineSoft,
            )
        }
    }
}

// ---------------------------------------------------------------- Fraunces (contract 9)

// A variable font needs the axis set as well as the weight declared. Without the variation
// setting the renderer picks the file's default instance and every weight comes out identical -
// the failure is silent and looks like the font not loading.
private fun fraunces(weight: FontWeight) = Font(
    resId = R.font.fraunces,
    weight = weight,
    variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)),
)

val SignatureFraunces = FontFamily(fraunces(FontWeight.W600), fraunces(FontWeight.W700))

// ---------------------------------------------------------------- motion (contract 10)

/** The decelerate used for anything arriving. */
val SignatureOut: Easing = CubicBezierEasing(0.2f, 0.85f, 0.3f, 1f)

/** Every animation dies under the system's remove-animations setting. A missing key: no reduction. */
@Composable
fun signatureReduceMotion(): Boolean {
    val ctx = LocalContext.current
    return runCatching {
        Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }.getOrDefault(false)
}

// ---------------------------------------------------------------- icons (contract 6)

private fun strokeIcon(name: String, vararg d: String, width: Float = 1.7f): ImageVector {
    val b = ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
    for (spec in d) {
        b.addPath(
            pathData = PathParser().parsePathString(spec).toNodes(),
            fill = null,
            stroke = SolidColor(Color.White),
            strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
    }
    return b.build()
}

object SignatureIcons {
    val Mark = strokeIcon("mark", *Maker.MARK_PATHS.toTypedArray(), width = Maker.MARK_STROKE)
    val Heart = strokeIcon("heart", "M12 20s-7.5-4.6-7.5-9.4A4.1 4.1 0 0 1 12 8a4.1 4.1 0 0 1 7.5 2.6c0 4.8-7.5 9.4-7.5 9.4z")
    val Warn = strokeIcon("warn", "M12 4.5 21 19.5H3z", "M12 10v4.4M12 17v.01")
    val Code = strokeIcon("code", "m9 8-4 4 4 4M15 8l4 4-4 4")
    val File = strokeIcon("file", "M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8z", "M14 3v5h5")
    val Download = strokeIcon("dl", "M12 4v11M8 11l4 4 4-4M5 20h14")
    val Cog = strokeIcon(
        "cog",
        "M15 12a3 3 0 1 1-6 0 3 3 0 0 1 6 0",
        "M12 3v2.5M12 18.5V21M4.2 7.5l2.2 1.3M17.6 15.2l2.2 1.3M4.2 16.5l2.2-1.3M17.6 8.8l2.2-1.3",
    )
}

// ---------------------------------------------------------------- the page (contract 1)

data class AboutLink(val title: String, val subtitle: String, val url: String, val icon: ImageVector = SignatureIcons.Code)
data class Credit(val name: String, val what: String, val licence: String)

/**
 * The whole page, in the contract's order. [appIcon] is the app's own icon as a two-tone glyph
 * (body fg2, detail accent or the brand colour), drawn at 20.
 */
@Composable
fun SignatureAboutPage(
    p: SignaturePalette,
    appName: String,
    appIcon: ImageVector,
    description: String,
    report: AboutLink,
    source: AboutLink,
    licence: AboutLink,
    siblings: List<AboutLink>,
    credits: List<Credit>,
    version: String,
    versionSubtitle: String = "Check for updates",
    onVersion: () -> Unit,
    onOpen: (String) -> Unit,
    modifier: Modifier = Modifier,
    afterVersion: @Composable () -> Unit = {},
) {
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item { SignatureBanner(p, appIcon, "$description ${Maker.TAIL}".trim()) }
        item { AboutSectionLabel("Project", p) }
        item { SupportCard(appName, p, onOpen) }
        item { AboutRow(SignatureIcons.Warn, report.title, report.subtitle, p) { onOpen(report.url) } }
        item { AboutRow(SignatureIcons.Code, source.title, source.subtitle, p) { onOpen(source.url) } }
        item { AboutRow(SignatureIcons.File, licence.title, licence.subtitle, p) { onOpen(licence.url) } }
        for (s in siblings.filter { it.title != appName }) item { AboutRow(s.icon, s.title, s.subtitle, p) { onOpen(s.url) } }
        item { AboutSectionLabel("Built on", p) }
        item { CreditsBox(credits + Credit("Fraunces", "the name on the card", "OFL-1.1"), p) }
        item { AboutSectionLabel("Version", p) }
        item { AboutRow(SignatureIcons.Cog, "v$version · ${Maker.HANDLE}", versionSubtitle, p, trailing = false, onClick = onVersion) }
        item { afterVersion() }
    }
}

// ---------------------------------------------------------------- signature card (contract 3)

@Composable
fun SignatureBanner(p: SignaturePalette, appIcon: ImageVector, description: String) {
    val reduced = signatureReduceMotion()

    // The flourish draws ONCE on arrival - 1100 ms, 120 ms delay, SignatureOut - and never again.
    var reveal by remember { mutableFloatStateOf(if (reduced) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (reduced) return@LaunchedEffect
        kotlinx.coroutines.delay(120)
        val start = System.currentTimeMillis()
        while (true) {
            val t = (System.currentTimeMillis() - start) / 1100f
            reveal = SignatureOut.transform(t.coerceIn(0f, 1f))
            if (t >= 1f) break
            kotlinx.coroutines.delay(16)
        }
    }

    // Glare: 2.6 s streak, 6.4 s rest, 9 s cycle.
    val infinite = rememberInfiniteTransition(label = "glare")
    val ambient by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = keyframes {
                durationMillis = 9000
                0f at 0 using LinearEasing
                1f at 2600 using LinearEasing
                1f at 9000
            },
            repeatMode = RepeatMode.Restart,
        ),
        label = "glareSweep",
    )

    // Touching the name runs one sweep by hand, to completion (cutting it off mid-streak looks
    // like a dropped frame rather than like a decision).
    var touchAt by remember { mutableLongStateOf(0L) }
    var touchPhase by remember { mutableFloatStateOf(1f) }
    LaunchedEffect(touchAt) {
        if (touchAt == 0L || reduced) return@LaunchedEffect
        val start = System.currentTimeMillis()
        while (true) {
            val t = (System.currentTimeMillis() - start) / 1100f
            touchPhase = t.coerceIn(0f, 1f)
            if (t >= 1f) break
            kotlinx.coroutines.delay(16)
        }
    }
    val touching = touchAt != 0L && touchPhase < 1f
    val phase = if (touching) touchPhase else ambient

    // The name's own width, so the streak is sized to the WORD rather than to the card.
    var nameWidth by remember { mutableFloatStateOf(0f) }

    Box(
        Modifier
            .fillMaxWidth()
            .padding(10.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(Brush.linearGradient(0f to p.high, 0.55f to p.accentDim, 1f to p.surface))
            .border(1.dp, p.lineSoft, RoundedCornerShape(22.dp)),
    ) {
        // The watermark bleeds off the bottom-right corner on purpose. With `offset`, never
        // negative padding: Compose throws on a negative padding value.
        Icon(
            SignatureIcons.Mark,
            contentDescription = null,
            tint = p.onSurface.copy(alpha = 0.09f),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .offset(x = 28.dp, y = 24.dp)
                .size(158.dp)
                .rotate(-12f),
        )

        // The struck edge and the light pool: a plate rather than a panel. Almost invisible on
        // purpose; any stronger and it reads as glassy.
        Canvas(Modifier.matchParentSize()) {
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(Color.White.copy(alpha = 0.055f), Color.Transparent),
                    center = Offset(size.width * 0.22f, size.height * 0.30f),
                    radius = size.width * 0.62f,
                ),
            )
            drawLine(color = Color.White.copy(alpha = 0.07f), start = Offset(0f, 0.5f), end = Offset(size.width, 0.5f), strokeWidth = 1f)
            drawLine(
                color = Color.Black.copy(alpha = 0.18f),
                start = Offset(0f, size.height - 0.5f),
                end = Offset(size.width, size.height - 0.5f),
                strokeWidth = 1f,
            )
        }

        Column(Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // The APP icon heads the card; the maker's mark stays the watermark.
                Icon(appIcon, null, tint = Color.Unspecified, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("BUILT BY", fontSize = 9.5.sp, letterSpacing = 0.22.em, color = p.fg2, fontWeight = FontWeight.W700)
            }
            Spacer(Modifier.height(9.dp))
            Text(
                text = Maker.HANDLE,
                style = TextStyle(
                    fontFamily = SignatureFraunces,
                    fontSize = 37.sp,
                    lineHeight = 37.sp,
                    letterSpacing = 0.005.em,
                    fontWeight = FontWeight.W700,
                    // The streak is the TEXT'S OWN PAINT, never something drawn over it: an overlay
                    // composited "where the destination is opaque" lands on the whole plate.
                    brush = nameGlare(p.onSurface, p.accent, if (reduced) -1f else phase, nameWidth, p.light),
                ),
                onTextLayout = { nameWidth = it.size.width.toFloat() },
                modifier = Modifier.clickable(
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() },
                ) { touchAt = System.currentTimeMillis() },
            )
            SignatureFlourish(reveal = reveal, ink = p.accent, modifier = Modifier.padding(top = 12.dp, bottom = 10.dp))
            Text(description, fontSize = 12.sp, lineHeight = 17.sp, color = p.fg2)
        }
    }
}

/**
 * The name's paint: its own colour with a narrow brighter band travelling across it. Negative
 * [phase] means no streak at all (reduced motion), and zero [width] means plain text.
 */
private fun nameGlare(base: Color, highlight: Color, phase: Float, width: Float, light: Boolean): Brush {
    if (width <= 1f || phase < 0f) return SolidColor(base)
    // Away from the background: toward white on dark, deeper into the accent on light.
    val lit = if (light) lerp(highlight, Color.Black, 0.25f) else lerp(highlight, Color.White, 0.55f)
    val band = width * 0.42f
    val start = -band + phase * (width + band * 2f)
    return Brush.linearGradient(
        0.00f to base,
        0.34f to base,
        0.46f to lit,
        0.54f to lit,
        0.66f to base,
        1.00f to base,
        start = Offset(start, 0f),
        end = Offset(start + band, 0f),
        tileMode = TileMode.Clamp,
    )
}

/** The engraved rule under the name: 210 x 14, a tapering line, cap, lozenge, diminishing dots. */
@Composable
private fun SignatureFlourish(reveal: Float, ink: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.width(210.dp).height(14.dp)) {
        val w = size.width
        val midY = size.height / 2f
        val cut = w * reveal.coerceIn(0f, 1f)
        if (cut <= 0f) return@Canvas
        clipRect(right = cut) {
            drawLine(
                brush = Brush.horizontalGradient(
                    0.00f to ink,
                    0.34f to ink.copy(alpha = 0.62f),
                    0.72f to ink.copy(alpha = 0.16f),
                    1.00f to Color.Transparent,
                ),
                start = Offset(0f, midY),
                end = Offset(w, midY),
                strokeWidth = 1.6.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawLine(
                color = ink,
                start = Offset(0.8.dp.toPx(), midY - 4.dp.toPx()),
                end = Offset(0.8.dp.toPx(), midY + 4.dp.toPx()),
                strokeWidth = 1.6.dp.toPx(),
                cap = StrokeCap.Round,
            )
            val d = 4.4.dp.toPx()
            val cx = w * 0.24f
            drawPath(
                path = Path().apply {
                    moveTo(cx, midY - d)
                    lineTo(cx + d, midY)
                    lineTo(cx, midY + d)
                    lineTo(cx - d, midY)
                    close()
                },
                color = ink,
            )
            listOf(0.14f to 0.85f, 0.34f to 0.85f, 0.50f to 0.50f, 0.63f to 0.32f, 0.74f to 0.18f).forEach { (f, a) ->
                val x = w * f
                if (x < w) drawCircle(ink.copy(alpha = a), 1.6.dp.toPx(), Offset(x, midY))
            }
        }
    }
}

// ---------------------------------------------------------------- rows (contract 4 to 7)

@Composable
fun AboutSectionLabel(text: String, p: SignaturePalette, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(Locale.US),
        fontSize = 9.5.sp,
        letterSpacing = 0.9.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        color = p.fg3,
        modifier = modifier.padding(horizontal = 12.dp, vertical = 7.dp),
    )
}

/** First in Project. A tint of the accent rather than a border; blank address, no card at all. */
@Composable
fun SupportCard(appName: String, p: SignaturePalette, onOpen: (String) -> Unit) {
    if (Maker.SUPPORT_URL.isBlank()) return
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(p.accent.copy(alpha = 0.11f))
            .clickable { onOpen(Maker.SUPPORT_URL) }
            .padding(horizontal = 12.dp, vertical = 11.dp),
    ) {
        Icon(SignatureIcons.Heart, null, tint = p.accent, modifier = Modifier.size(17.dp))
        Spacer(Modifier.size(11.dp))
        Column {
            Text("Support $appName", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = p.onSurface)
            Spacer(Modifier.height(2.dp))
            Text(Maker.SUPPORT_TEXT, fontSize = 10.5.sp, lineHeight = 15.sp, color = p.fg2)
            Spacer(Modifier.height(3.dp))
            Text(Maker.SUPPORT_URL.removePrefix("https://"), fontSize = 10.5.sp, color = p.accent)
        }
    }
}

@Composable
fun AboutRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    p: SignaturePalette,
    trailing: Boolean = true,
    subtitleColor: Color = p.fg3,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = p.fg2, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp, color = p.onSurface)
            Text(subtitle, fontSize = 10.5.sp, color = subtitleColor)
        }
        if (trailing) Text("↗", fontSize = 13.sp, color = p.fg3)
    }
}

@Composable
fun CreditsBox(credits: List<Credit>, p: SignaturePalette) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp)
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, p.lineSoft, RoundedCornerShape(12.dp))
            .background(p.raised)
            .padding(vertical = 4.dp),
    ) {
        for (c in credits) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(c.name, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = p.onSurface)
                    Text(c.what, fontSize = 10.sp, color = p.fg3)
                }
                Text(
                    c.licence,
                    fontSize = 9.sp,
                    color = p.fg2,
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .border(1.dp, p.lineSoft, RoundedCornerShape(20.dp))
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
        }
    }
}
