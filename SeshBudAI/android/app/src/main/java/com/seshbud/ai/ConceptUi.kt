package com.seshbud.ai

/**
 * 1.8.0 — concept UI kit. Recreates Juan's SeshBud concept look natively:
 * drifting smoke, big glowing Bud orb, glass panels, gradient logo,
 * sesh clock pill. Palette green/purple/gold only — no blue.
 */

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

// 1.8.1 cannabisy palette: deep forest, bud/leaf greens, purple haze,
// pistil orange-gold. No blue anywhere.
internal val ConceptBg = Color(0xFF07130B)
internal val GlassPanel = Color(0x2416311E)
internal val GlassBorder = Color(0x407FB069)
internal val ConceptText = Color(0xFFF0F7E8)
internal val ConceptMuted = Color(0xFFA8C3A0)
internal val ConceptGold = Color(0xFFF5C542)
internal val LeafGreen = Color(0xFF7CF29A)
internal val BudGreen = Color(0xFF2E9E57)
internal val DeepBud = Color(0xFF14532D)
internal val PistilOrange = Color(0xFFFF9E4F)

/** Secondary accent = hue rotated toward purple/gold family, never blue. */
internal fun accentPartner(accent: Color): Color = when {
    accent == LeafGreen -> Color(0xFFB9A0FF) // chill leaf green -> purple haze
    accent == Color(0xFFC4A6FF) -> Color(0xFFFF8FCE) // creative purple haze -> pink
    accent == PistilOrange -> ConceptGold // munchies pistil orange -> gold
    accent == Color(0xFFA78BFA) -> LeafGreen // sleepy deep purple -> leaf
    accent == Color(0xFFFF8FCE) -> Color(0xFFC4A6FF) // social pink-purple -> purple
    else -> Color(0xFFB9A0FF)
}

private data class SmokePuff(
    val xFrac: Float, val yFrac: Float, val radiusFrac: Float,
    val speed: Float, val sway: Float, val phase: Float
)

/**
 * Full-screen drifting smoke (1.8.2: extra smoky). Layered large puffs,
 * curling wisps rising, soft fog banks pooling at the bottom, trichome
 * sparkle — all vibe-hued. mode: "Full" (40 puffs + wisps + fog + sparkle),
 * "Subtle" (12 faint puffs + light fog, battery/reduced-motion friendly),
 * "Off" (nothing). Alphas stay moderate so glass panels/text above read.
 */
@Composable
internal fun SmokeBackground(accent: Color, mode: String = "Full") {
    if (mode == "Off") return
    val subtle = mode == "Subtle"
    val animatedAccent by animateColorAsState(accent, tween(700), label = "smokeAccent")
    val partner = accentPartner(animatedAccent)
    val puffs = remember(subtle) {
        val rng = Random(420)
        List(if (subtle) 12 else 40) {
            SmokePuff(
                xFrac = rng.nextFloat(),
                yFrac = rng.nextFloat(),
                radiusFrac = 0.20f + rng.nextFloat() * 0.36f,
                speed = 0.008f + rng.nextFloat() * 0.02f,
                sway = 0.02f + rng.nextFloat() * 0.05f,
                phase = rng.nextFloat() * 6.28f
            )
        }
    }
    val transition = rememberInfiniteTransition(label = "smoke")
    val t by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(if (subtle) 140_000 else 60_000, easing = LinearEasing), RepeatMode.Restart),
        label = "smokeT"
    )
    Canvas(Modifier.fillMaxSize()) {
        // Fog banks pooling at the bottom (and a faint one up top).
        val fogAlpha = if (subtle) 0.06f else 0.20f
        for (i in 0..4) {
            val fx = size.width * (0.08f + i * 0.22f + sin(t * 6.28f + i * 1.7f) * 0.03f)
            val fy = size.height * (1.02f - (i % 2) * 0.05f)
            val fr = size.minDimension * (0.42f + (i % 3) * 0.10f)
            val fc = if (i % 2 == 0) animatedAccent else partner
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(fc.copy(alpha = fogAlpha), fc.copy(alpha = 0f)),
                    center = Offset(fx, fy), radius = fr
                ),
                radius = fr, center = Offset(fx, fy)
            )
        }
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(partner.copy(alpha = fogAlpha * 0.55f), partner.copy(alpha = 0f)),
                center = Offset(size.width * 0.82f, -size.height * 0.04f),
                radius = size.minDimension * 0.55f
            ),
            radius = size.minDimension * 0.55f,
            center = Offset(size.width * 0.82f, -size.height * 0.04f)
        )
        // Layered drifting puffs.
        puffs.forEachIndexed { i, p ->
            val rise = (p.yFrac + t * p.speed * 60f) % 1.25f
            val y = size.height * (1.12f - rise)
            val x = size.width * (p.xFrac + sin(t * 6.28f + p.phase) * p.sway)
            val r = size.minDimension * p.radiusFrac
            val color = if (i % 3 == 0) partner else animatedAccent
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(color.copy(alpha = if (subtle) 0.08f else 0.22f), color.copy(alpha = 0f)),
                    center = Offset(x, y), radius = r
                ),
                radius = r, center = Offset(x, y)
            )
        }
        if (!subtle) {
            // Curling wisps: thick soft arcs spiraling as they rise.
            for (i in 0..11) {
                val seed = i * 0.618f
                val rise = (seed + t * (0.35f + (i % 4) * 0.09f)) % 1.2f
                val cx = size.width * ((seed * 1.37f) % 1f) +
                    sin(t * 12.56f + i * 2.1f) * size.width * 0.03f
                val cy = size.height * (1.10f - rise)
                val wr = size.minDimension * (0.10f + (i % 3) * 0.045f)
                val wc = if (i % 3 == 0) partner else animatedAccent
                drawArc(
                    color = wc.copy(alpha = 0.10f),
                    startAngle = (t * 360f * (if (i % 2 == 0) 1f else -1f) + i * 47f) % 360f,
                    sweepAngle = 150f, useCenter = false,
                    topLeft = Offset(cx - wr, cy - wr),
                    size = androidx.compose.ui.geometry.Size(wr * 2, wr * 2),
                    style = Stroke(width = wr * 0.55f, cap = StrokeCap.Round)
                )
            }
            // Trichome sparkle: tiny glitter dots twinkling in the smoke.
            puffs.forEachIndexed { i, p ->
                val tw = 0.25f + 0.75f * kotlin.math.abs(sin(t * 40f + p.phase * 3f))
                val sx = size.width * ((p.xFrac * 1.37f + 0.11f) % 1f)
                val sy = size.height * ((p.yFrac * 1.61f + t * p.speed * 30f) % 1f)
                drawCircle(
                    color = (if (i % 4 == 0) ConceptGold else Color.White)
                        .copy(alpha = 0.35f * tw),
                    radius = 1.6f + (i % 3),
                    center = Offset(sx, sy)
                )
            }
        }
    }
}

/**
 * The Bud orb (1.8.2 redesign): a glass sphere filled with swirling
 * vibe-hued smoke, trichome sparkle suspended inside, and a detailed
 * expressive face formed in the smoke — brows, lidded blinking eyes with
 * lashes, nose hint, blush, animated mouth. Glass cues: rim highlight,
 * specular shine, refraction edge glow, bottom crescent. Expressions per
 * vibe plus thinking / listening / speaking (mouth animates with TTS).
 * Tap = voice toggle. Single Canvas, capped particles.
 */
@Composable
internal fun BudOrb(
    size: Dp,
    accent: Color,
    active: Boolean,
    listening: Boolean,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
    expression: String = "Chill",
    speaking: Boolean = false
) {
    val animatedAccent by animateColorAsState(accent, tween(700), label = "orbAccent")
    val partner = accentPartner(animatedAccent)
    val transition = rememberInfiniteTransition(label = "orb")
    val breathe by transition.animateFloat(
        initialValue = 1f,
        targetValue = if (active || listening || speaking) 1.12f else 1.045f,
        animationSpec = infiniteRepeatable(
            tween(if (active || listening || speaking) 450 else 2500), RepeatMode.Reverse
        ), label = "orbBreathe"
    )
    val ringT by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(4000, easing = LinearEasing), RepeatMode.Restart),
        label = "orbRing"
    )
    // Slow swirl driving the smoke inside the glass.
    val swirlT by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(14_000, easing = LinearEasing), RepeatMode.Restart),
        label = "orbSwirl"
    )
    // Blink cycle: lids close briefly near the end of each ~4.2s loop.
    val blinkT by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(4200, easing = LinearEasing), RepeatMode.Restart),
        label = "orbBlink"
    )
    // Mouth flap while TTS is speaking.
    val talkT by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(190), RepeatMode.Reverse),
        label = "orbTalk"
    )
    // Deterministic smoke blobs + suspended trichomes (capped counts).
    val blobs = remember {
        val rng = Random(777)
        List(14) {
            floatArrayOf(
                rng.nextFloat() * 6.28f,          // base angle
                0.15f + rng.nextFloat() * 0.55f,  // orbit radius frac
                0.34f + rng.nextFloat() * 0.34f,  // blob radius frac
                0.5f + rng.nextFloat(),           // swirl speed factor
                if (rng.nextBoolean()) 1f else -1f
            )
        }
    }
    val trichomes = remember {
        val rng = Random(31337)
        List(18) {
            floatArrayOf(rng.nextFloat() * 6.28f, 0.2f + rng.nextFloat() * 0.68f,
                rng.nextFloat() * 6.28f)
        }
    }
    Box(
        modifier.size(size)
            .semantics { contentDescription = "Bud orb — tap to talk" }
            .clickable { onTap() },
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.fillMaxSize().graphicsLayer(scaleX = breathe, scaleY = breathe)) {
            val center = Offset(this.size.width / 2f, this.size.height / 2f)
            val orbR = this.size.minDimension * 0.34f
            val swirl = swirlT * 6.2832f
            // Expanding rings outside the glass.
            listOf(ringT, (ringT + 0.5f) % 1f).forEach { rt ->
                drawCircle(
                    color = (if (listening) ConceptGold else animatedAccent)
                        .copy(alpha = 0.45f * (1f - rt)),
                    radius = orbR * (1.05f + rt * 0.55f),
                    center = center,
                    style = Stroke(width = 2.5f)
                )
            }
            // Outer glow halo.
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(animatedAccent.copy(alpha = 0.55f), Color.Transparent),
                    center = center, radius = orbR * 1.9f
                ),
                radius = orbR * 1.9f, center = center
            )
            // ---- Inside the glass (clipped to the sphere) ----
            val sphere = Path().apply {
                addOval(androidx.compose.ui.geometry.Rect(
                    center.x - orbR, center.y - orbR, center.x + orbR, center.y + orbR))
            }
            clipPath(sphere) {
                // Deep bud-green depths.
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFF1D4A2E), Color(0xFF0C2417), Color(0xFF05130B)),
                        center = Offset(center.x - orbR * 0.3f, center.y - orbR * 0.35f),
                        radius = orbR * 1.6f
                    ),
                    radius = orbR, center = center
                )
                // Swirling smoke blobs, vibe-hued.
                blobs.forEachIndexed { i, b ->
                    val ang = b[0] + swirl * b[3] * b[4] * 0.45f
                    val bx = center.x + cos(ang) * orbR * b[1]
                    val by = center.y + sin(ang) * orbR * b[1] * 0.92f -
                        sin(swirl * 2f + b[0]) * orbR * 0.05f
                    val br = orbR * b[2]
                    val bc = when (i % 4) {
                        0 -> partner
                        1 -> LeafGreen
                        2 -> animatedAccent
                        else -> ConceptGold
                    }
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(bc.copy(alpha = 0.30f), bc.copy(alpha = 0f)),
                            center = Offset(bx, by), radius = br
                        ),
                        radius = br, center = Offset(bx, by)
                    )
                }
                // Smoke curls: soft rotating arcs inside the sphere.
                for (i in 0..4) {
                    val cr = orbR * (0.42f + i * 0.13f)
                    val cc = if (i % 2 == 0) animatedAccent else partner
                    drawArc(
                        color = cc.copy(alpha = 0.13f),
                        startAngle = (swirlT * 360f * (if (i % 2 == 0) 1f else -0.7f) + i * 72f) % 360f,
                        sweepAngle = 130f, useCenter = false,
                        topLeft = Offset(center.x - cr, center.y - cr),
                        size = androidx.compose.ui.geometry.Size(cr * 2, cr * 2),
                        style = Stroke(width = orbR * 0.16f, cap = StrokeCap.Round)
                    )
                }
                // Trichome sparkle suspended in the smoke.
                trichomes.forEachIndexed { i, tr ->
                    val ang = tr[0] + swirl * 0.30f
                    val tx = center.x + cos(ang) * orbR * tr[1]
                    val ty = center.y + sin(ang) * orbR * tr[1]
                    val tw = 0.3f + 0.7f * kotlin.math.abs(sin(swirl * 3f + tr[2]))
                    drawCircle(
                        color = (if (i % 3 == 0) ConceptGold else Color.White)
                            .copy(alpha = 0.55f * tw),
                        radius = orbR * 0.022f + 1f,
                        center = Offset(tx, ty)
                    )
                }
                // ---- The face, formed in the smoke ----
                val ink = Color(0xFF04120A).copy(alpha = 0.82f)
                val glowInk = Color(0xFFE9FFE9).copy(alpha = 0.55f)
                val eyeY = center.y - orbR * 0.10f
                val eyeDx = orbR * 0.38f
                val eyeW = orbR * 0.21f
                val strokeW = orbR * 0.075f
                val blink = when {
                    blinkT < 0.90f -> 0f
                    blinkT < 0.95f -> (blinkT - 0.90f) / 0.05f
                    else -> 1f - (blinkT - 0.95f) / 0.05f
                }
                // Expression parameters: lid cover, brow lift/tilt, iris lift.
                val lidCover: Float
                val browLift: Float
                val browTilt: Float
                val irisLift: Float
                when {
                    listening -> { lidCover = 0f; browLift = 0.16f; browTilt = 0f; irisLift = 0f }
                    active -> { lidCover = 0.08f; browLift = 0.10f; browTilt = 0.10f; irisLift = -0.35f }
                    expression == "Sleepy" -> { lidCover = 0.88f; browLift = -0.06f; browTilt = -0.08f; irisLift = 0.2f }
                    expression == "Munchies" -> { lidCover = 0f; browLift = 0.14f; browTilt = 0f; irisLift = 0f }
                    expression == "Creative" -> { lidCover = 0f; browLift = 0.20f; browTilt = 0.06f; irisLift = -0.1f }
                    expression == "Social" -> { lidCover = 0.05f; browLift = 0.12f; browTilt = 0f; irisLift = 0f }
                    else -> { lidCover = 0.45f; browLift = 0.03f; browTilt = 0f; irisLift = 0.05f } // Chill half-lid
                }
                val openAmt = (1f - lidCover) * (1f - blink)
                fun brow(ex: Float, side: Float) {
                    val by = eyeY - orbR * (0.34f + browLift)
                    val tilt = browTilt * side * orbR
                    val path = Path().apply {
                        moveTo(ex - eyeW * 1.05f, by + tilt)
                        quadraticBezierTo(ex, by - orbR * 0.13f, ex + eyeW * 1.05f, by - tilt)
                    }
                    drawPath(path, glowInk.copy(alpha = 0.35f),
                        style = Stroke(width = strokeW * 2.1f, cap = StrokeCap.Round))
                    drawPath(path, ink, style = Stroke(width = strokeW, cap = StrokeCap.Round))
                }
                fun eye(ex: Float, side: Float) {
                    val eh = eyeW * (0.18f + 0.82f * openAmt)
                    if (expression == "Social" && !active && !listening) {
                        // Heart eyes.
                        val hs = orbR * 0.21f * (0.35f + 0.65f * openAmt)
                        val heart = Path().apply {
                            moveTo(ex, eyeY + hs * 0.95f)
                            cubicTo(ex - hs * 1.55f, eyeY - hs * 0.2f,
                                ex - hs * 0.7f, eyeY - hs * 1.35f, ex, eyeY - hs * 0.45f)
                            cubicTo(ex + hs * 0.7f, eyeY - hs * 1.35f,
                                ex + hs * 1.55f, eyeY - hs * 0.2f, ex, eyeY + hs * 0.95f)
                            close()
                        }
                        drawPath(heart, Color(0xFFFF6FA5).copy(alpha = 0.30f),
                            style = Stroke(width = strokeW * 2.4f))
                        drawPath(heart, Color(0xFFFF6FA5))
                        return
                    }
                    // Almond eye white (smoke-pale), iris, pupil, highlight.
                    val almond = Path().apply {
                        moveTo(ex - eyeW, eyeY)
                        quadraticBezierTo(ex, eyeY - eh * 1.5f, ex + eyeW, eyeY)
                        quadraticBezierTo(ex, eyeY + eh * 1.5f, ex - eyeW, eyeY)
                        close()
                    }
                    drawPath(almond, Color(0xFFF4FFF2).copy(alpha = 0.92f))
                    if (openAmt > 0.12f) {
                        val irisR = eyeW * 0.52f * openAmt
                        val ix = ex
                        val iy = eyeY + irisLift * eyeW
                        if (expression == "Creative" && !active && !listening) {
                            // Sparkle-star pupils.
                            val sr = irisR * 1.25f
                            drawLine(ConceptGold, Offset(ix - sr, iy), Offset(ix + sr, iy),
                                strokeWidth = strokeW * 0.8f, cap = StrokeCap.Round)
                            drawLine(ConceptGold, Offset(ix, iy - sr), Offset(ix, iy + sr),
                                strokeWidth = strokeW * 0.8f, cap = StrokeCap.Round)
                            drawCircle(ink, radius = irisR * 0.42f, center = Offset(ix, iy))
                        } else {
                            drawCircle(animatedAccent, radius = irisR, center = Offset(ix, iy))
                            drawCircle(ink, radius = irisR * 0.55f, center = Offset(ix, iy))
                        }
                        drawCircle(Color.White.copy(alpha = 0.95f), radius = irisR * 0.28f,
                            center = Offset(ix + irisR * 0.35f, iy - irisR * 0.35f))
                    }
                    // Upper lid line + lashes, lower lid whisper.
                    val lid = Path().apply {
                        moveTo(ex - eyeW, eyeY)
                        quadraticBezierTo(ex, eyeY - eh * 1.5f, ex + eyeW, eyeY)
                    }
                    drawPath(lid, ink, style = Stroke(width = strokeW, cap = StrokeCap.Round))
                    for (l in -1..1) {
                        val lx = ex + l * eyeW * 0.62f + side * eyeW * 0.10f
                        val ly = eyeY - eh * (1.18f - kotlin.math.abs(l) * 0.28f)
                        drawLine(ink, Offset(lx, ly),
                            Offset(lx + side * orbR * 0.035f, ly - orbR * 0.075f),
                            strokeWidth = strokeW * 0.7f, cap = StrokeCap.Round)
                    }
                    val lower = Path().apply {
                        moveTo(ex - eyeW * 0.8f, eyeY + eh * 0.55f)
                        quadraticBezierTo(ex, eyeY + eh * 1.45f, ex + eyeW * 0.8f, eyeY + eh * 0.55f)
                    }
                    drawPath(lower, ink.copy(alpha = 0.35f),
                        style = Stroke(width = strokeW * 0.55f, cap = StrokeCap.Round))
                }
                brow(center.x - eyeDx, -1f); brow(center.x + eyeDx, 1f)
                eye(center.x - eyeDx, -1f); eye(center.x + eyeDx, 1f)
                // Nose hint: soft curve + nostril dots.
                val nose = Path().apply {
                    moveTo(center.x + orbR * 0.03f, eyeY + orbR * 0.16f)
                    quadraticBezierTo(center.x - orbR * 0.05f, center.y + orbR * 0.20f,
                        center.x + orbR * 0.06f, center.y + orbR * 0.24f)
                }
                drawPath(nose, ink.copy(alpha = 0.45f),
                    style = Stroke(width = strokeW * 0.7f, cap = StrokeCap.Round))
                drawCircle(ink.copy(alpha = 0.4f), radius = orbR * 0.022f,
                    center = Offset(center.x - orbR * 0.055f, center.y + orbR * 0.255f))
                drawCircle(ink.copy(alpha = 0.4f), radius = orbR * 0.022f,
                    center = Offset(center.x + orbR * 0.075f, center.y + orbR * 0.255f))
                // Blush in the smoke.
                val blushA = when (expression) {
                    "Social" -> 0.34f; "Munchies" -> 0.28f; "Sleepy" -> 0.18f; else -> 0.14f
                }
                listOf(-1f, 1f).forEach { side ->
                    val bx = center.x + side * orbR * 0.56f
                    val by = center.y + orbR * 0.26f
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(Color(0xFFFF9EBB).copy(alpha = blushA),
                                Color(0xFFFF9EBB).copy(alpha = 0f)),
                            center = Offset(bx, by), radius = orbR * 0.24f
                        ),
                        radius = orbR * 0.24f, center = Offset(bx, by)
                    )
                }
                // Mouth.
                val mouthY = center.y + orbR * 0.46f
                fun smileArc(width: Float, depth: Float, top: Float = 0f) {
                    drawArc(
                        color = ink, startAngle = 22f, sweepAngle = 136f, useCenter = false,
                        topLeft = Offset(center.x - orbR * width, mouthY - orbR * depth + orbR * top),
                        size = androidx.compose.ui.geometry.Size(orbR * width * 2, orbR * depth * 2),
                        style = Stroke(width = strokeW, cap = StrokeCap.Round)
                    )
                }
                fun openMouth(width: Float, height: Float, tongue: Boolean) {
                    drawOval(
                        color = ink,
                        topLeft = Offset(center.x - orbR * width, mouthY - orbR * height * 0.4f),
                        size = androidx.compose.ui.geometry.Size(orbR * width * 2, orbR * height)
                    )
                    if (tongue) {
                        drawOval(
                            color = Color(0xFFFF8FAB),
                            topLeft = Offset(center.x - orbR * width * 0.55f,
                                mouthY + orbR * height * 0.18f),
                            size = androidx.compose.ui.geometry.Size(
                                orbR * width * 1.1f, orbR * height * 0.5f)
                        )
                    }
                }
                when {
                    speaking -> openMouth(0.20f, 0.10f + talkT * 0.24f, tongue = talkT > 0.45f)
                    listening -> openMouth(0.13f, 0.20f, tongue = false)
                    active -> {
                        // Thinking: wavy flat mouth.
                        val wave = Path().apply {
                            moveTo(center.x - orbR * 0.20f, mouthY)
                            quadraticBezierTo(center.x - orbR * 0.07f, mouthY - orbR * 0.07f,
                                center.x, mouthY)
                            quadraticBezierTo(center.x + orbR * 0.07f, mouthY + orbR * 0.07f,
                                center.x + orbR * 0.20f, mouthY)
                        }
                        drawPath(wave, ink, style = Stroke(width = strokeW, cap = StrokeCap.Round))
                    }
                    expression == "Sleepy" -> openMouth(0.11f, 0.16f, tongue = false)
                    expression == "Munchies" -> {
                        // Wide grin with tongue + teeth hint.
                        drawArc(
                            color = ink, startAngle = 12f, sweepAngle = 156f, useCenter = true,
                            topLeft = Offset(center.x - orbR * 0.42f, mouthY - orbR * 0.34f),
                            size = androidx.compose.ui.geometry.Size(orbR * 0.84f, orbR * 0.78f)
                        )
                        drawOval(
                            color = Color(0xFFFF8FAB),
                            topLeft = Offset(center.x - orbR * 0.24f, mouthY + orbR * 0.10f),
                            size = androidx.compose.ui.geometry.Size(orbR * 0.48f, orbR * 0.30f)
                        )
                        drawArc(
                            color = Color.White.copy(alpha = 0.9f), startAngle = 25f,
                            sweepAngle = 130f, useCenter = false,
                            topLeft = Offset(center.x - orbR * 0.40f, mouthY - orbR * 0.32f),
                            size = androidx.compose.ui.geometry.Size(orbR * 0.80f, orbR * 0.72f),
                            style = Stroke(width = strokeW * 0.8f, cap = StrokeCap.Round)
                        )
                    }
                    expression == "Social" -> { smileArc(0.40f, 0.34f); smileArc(0.30f, 0.24f, 0.05f) }
                    expression == "Creative" -> smileArc(0.36f, 0.30f)
                    else -> smileArc(0.32f, 0.26f) // Chill content smile
                }
                // Bottom crescent refraction inside the glass.
                drawArc(
                    color = partner.copy(alpha = 0.20f), startAngle = 35f, sweepAngle = 110f,
                    useCenter = false,
                    topLeft = Offset(center.x - orbR * 0.88f, center.y - orbR * 0.88f),
                    size = androidx.compose.ui.geometry.Size(orbR * 1.76f, orbR * 1.76f),
                    style = Stroke(width = orbR * 0.13f, cap = StrokeCap.Round)
                )
                // Specular shine: tilted soft ellipse + hot dot, top-left.
                rotate(-32f, pivot = Offset(center.x - orbR * 0.42f, center.y - orbR * 0.52f)) {
                    drawOval(
                        brush = Brush.radialGradient(
                            colors = listOf(Color.White.copy(alpha = 0.50f),
                                Color.White.copy(alpha = 0f)),
                            center = Offset(center.x - orbR * 0.42f, center.y - orbR * 0.52f),
                            radius = orbR * 0.42f
                        ),
                        topLeft = Offset(center.x - orbR * 0.78f, center.y - orbR * 0.72f),
                        size = androidx.compose.ui.geometry.Size(orbR * 0.72f, orbR * 0.40f)
                    )
                }
                drawCircle(Color.White.copy(alpha = 0.85f), radius = orbR * 0.045f,
                    center = Offset(center.x - orbR * 0.50f, center.y - orbR * 0.60f))
            }
            // ---- Glass rim (outside clip): refraction edge + rim light ----
            drawCircle(
                color = animatedAccent.copy(alpha = 0.28f), radius = orbR,
                center = center, style = Stroke(width = orbR * 0.07f)
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.16f), radius = orbR * 0.985f,
                center = center, style = Stroke(width = 1.6f)
            )
            // Bright rim arc top-left, partner rim arc bottom-right.
            drawArc(
                color = Color.White.copy(alpha = 0.75f), startAngle = 150f, sweepAngle = 95f,
                useCenter = false,
                topLeft = Offset(center.x - orbR, center.y - orbR),
                size = androidx.compose.ui.geometry.Size(orbR * 2, orbR * 2),
                style = Stroke(width = 3f, cap = StrokeCap.Round)
            )
            drawArc(
                color = partner.copy(alpha = 0.55f), startAngle = -25f, sweepAngle = 80f,
                useCenter = false,
                topLeft = Offset(center.x - orbR, center.y - orbR),
                size = androidx.compose.ui.geometry.Size(orbR * 2, orbR * 2),
                style = Stroke(width = 2.5f, cap = StrokeCap.Round)
            )
            // Trichome sparkles drifting around the orb.
            val tw = 0.35f + 0.65f * kotlin.math.abs(sin(ringT * 6.28f * 2f))
            fun sparkle(cx: Float, cy: Float, r: Float, alpha: Float) {
                val c = ConceptGold.copy(alpha = alpha)
                drawLine(c, Offset(cx - r, cy), Offset(cx + r, cy),
                    strokeWidth = orbR * 0.045f, cap = StrokeCap.Round)
                drawLine(c, Offset(cx, cy - r), Offset(cx, cy + r),
                    strokeWidth = orbR * 0.045f, cap = StrokeCap.Round)
                drawCircle(Color.White.copy(alpha = alpha), radius = r * 0.22f,
                    center = Offset(cx, cy))
            }
            sparkle(center.x - orbR * 1.25f, center.y - orbR * 0.95f, orbR * 0.16f, tw)
            sparkle(center.x + orbR * 1.3f, center.y - orbR * 0.55f, orbR * 0.12f, 1f - tw * 0.6f)
            sparkle(center.x + orbR * 1.15f, center.y + orbR * 0.85f, orbR * 0.10f, tw * 0.8f)
        }
        if (expression == "Sleepy" && !active && !listening && !speaking) {
            Text("Z z", color = ConceptGold, fontWeight = FontWeight.Black,
                fontSize = (size.value * 0.13f).sp,
                modifier = Modifier.align(Alignment.TopEnd)
                    .padding(end = size * 0.06f, top = size * 0.02f))
        }
    }
}

/** Gradient "SeshBud AI" logo text like the concept header. */
@Composable
internal fun GradientLogo(accent: Color, fontSize: Int = 22) {
    val partner = accentPartner(accent)
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(brush = Brush.horizontalGradient(listOf(LeafGreen, accent, partner)))) {
                append("SeshBud")
            }
            withStyle(SpanStyle(color = ConceptText)) { append(" AI") }
        },
        fontSize = fontSize.sp, fontWeight = FontWeight.Black, letterSpacing = (-0.5).sp
    )
}

/** Glass pill button (header actions, toolkit/theme). */
@Composable
internal fun GlassPillButton(label: String, accent: Color, onClick: () -> Unit) {
    Surface(
        color = GlassPanel, shape = RoundedCornerShape(999.dp),
        border = BorderStroke(1.dp, GlassBorder),
        modifier = Modifier.clickable { onClick() }
    ) {
        Text(label, color = ConceptText, fontSize = 15.sp,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp))
    }
}

/**
 * Sesh clock pill: ring progress + elapsed, or "Start sesh".
 * Ring fills over a 2-hour sesh window like the concept.
 */
@Composable
internal fun SeshClockPill(
    activeStartedMs: Long?,
    nowMs: Long,
    accent: Color,
    onClick: () -> Unit
) {
    val elapsedSec = if (activeStartedMs != null)
        maxOf(0L, (nowMs - activeStartedMs) / 1000) else 0L
    val label = if (activeStartedMs != null)
        "%d:%02d:%02d".format(elapsedSec / 3600, (elapsedSec % 3600) / 60, elapsedSec % 60)
    else "Start sesh"
    val frac = if (activeStartedMs != null)
        (elapsedSec / 7200f).coerceIn(0.02f, 1f) else 0f
    Surface(
        color = GlassPanel, shape = RoundedCornerShape(999.dp),
        border = BorderStroke(1.dp, GlassBorder),
        modifier = Modifier.clickable { onClick() }
            .semantics { contentDescription = "Sesh clock — $label" }
    ) {
        Row(
            Modifier.padding(start = 6.dp, end = 14.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Canvas(Modifier.size(30.dp)) {
                val stroke = 3.dp.toPx()
                drawCircle(
                    color = GlassBorder, style = Stroke(width = stroke),
                    radius = (size.minDimension - stroke) / 2f
                )
                if (frac > 0f) {
                    drawArc(
                        color = accent, startAngle = -90f, sweepAngle = 360f * frac,
                        useCenter = false, style = Stroke(width = stroke, cap = StrokeCap.Round),
                        topLeft = Offset(stroke / 2, stroke / 2),
                        size = androidx.compose.ui.geometry.Size(
                            size.width - stroke, size.height - stroke
                        )
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Text(label, color = ConceptText, fontSize = 13.sp,
                fontWeight = if (activeStartedMs != null) FontWeight.Bold else FontWeight.Normal)
        }
    }
}
