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

/** Full-screen drifting smoke: soft radial puffs rising, hue follows accent. */
@Composable
internal fun SmokeBackground(accent: Color) {
    val animatedAccent by animateColorAsState(accent, tween(700), label = "smokeAccent")
    val partner = accentPartner(animatedAccent)
    val puffs = remember {
        val rng = Random(420)
        List(24) {
            SmokePuff(
                xFrac = rng.nextFloat(),
                yFrac = rng.nextFloat(),
                radiusFrac = 0.16f + rng.nextFloat() * 0.26f,
                speed = 0.008f + rng.nextFloat() * 0.02f,
                sway = 0.02f + rng.nextFloat() * 0.05f,
                phase = rng.nextFloat() * 6.28f
            )
        }
    }
    val transition = rememberInfiniteTransition(label = "smoke")
    val t by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(60_000, easing = LinearEasing), RepeatMode.Restart),
        label = "smokeT"
    )
    Canvas(Modifier.fillMaxSize()) {
        puffs.forEachIndexed { i, p ->
            val rise = (p.yFrac + t * p.speed * 60f) % 1.25f
            val y = size.height * (1.12f - rise)
            val x = size.width * (p.xFrac + sin(t * 6.28f + p.phase) * p.sway)
            val r = size.minDimension * p.radiusFrac
            val color = if (i % 3 == 0) partner else animatedAccent
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(color.copy(alpha = 0.16f), color.copy(alpha = 0f)),
                    center = Offset(x, y), radius = r
                ),
                radius = r, center = Offset(x, y)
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

/**
 * The Bud orb: glowing gradient sphere, expanding rings, breathing scale.
 * Faster pulse + gold ring while streaming/listening. Tap = voice toggle.
 */
@Composable
internal fun BudOrb(
    size: Dp,
    accent: Color,
    active: Boolean,
    listening: Boolean,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
    expression: String = "Chill"
) {
    val animatedAccent by animateColorAsState(accent, tween(700), label = "orbAccent")
    val partner = accentPartner(animatedAccent)
    val transition = rememberInfiniteTransition(label = "orb")
    val breathe by transition.animateFloat(
        initialValue = 1f,
        targetValue = if (active || listening) 1.12f else 1.045f,
        animationSpec = infiniteRepeatable(
            tween(if (active || listening) 450 else 2500), RepeatMode.Reverse
        ), label = "orbBreathe"
    )
    val ringT by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(4000, easing = LinearEasing), RepeatMode.Restart),
        label = "orbRing"
    )
    Box(
        modifier.size(size)
            .semantics { contentDescription = "Bud orb — tap to talk" }
            .clickable { onTap() },
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.fillMaxSize().graphicsLayer(scaleX = breathe, scaleY = breathe)) {
            val center = Offset(this.size.width / 2f, this.size.height / 2f)
            val orbR = this.size.minDimension * 0.34f
            // Expanding rings (two, offset like the concept ::before/::after)
            listOf(ringT, (ringT + 0.5f) % 1f).forEach { rt ->
                drawCircle(
                    color = (if (listening) ConceptGold else animatedAccent)
                        .copy(alpha = 0.45f * (1f - rt)),
                    radius = orbR * (1.05f + rt * 0.55f),
                    center = center,
                    style = Stroke(width = 2.5f)
                )
            }
            // Outer glow
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(animatedAccent.copy(alpha = 0.55f), Color.Transparent),
                    center = center, radius = orbR * 1.9f
                ),
                radius = orbR * 1.9f, center = center
            )
            // Sphere
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.85f),
                        LeafGreen,
                        animatedAccent,
                        BudGreen,
                        partner.copy(alpha = 0.35f)
                    ),
                    center = Offset(center.x - orbR * 0.35f, center.y - orbR * 0.4f),
                    radius = orbR * 1.55f
                ),
                radius = orbR, center = center
            )
            // Face: expression per vibe; thinking/listening override.
            val ink = Color(0xFF06100A).copy(alpha = 0.78f)
            val eyeY = center.y - orbR * 0.08f
            val eyeDx = orbR * 0.38f
            val eyeR = orbR * 0.20f
            val strokeW = orbR * 0.09f
            fun closedEye(ex: Float, depth: Float = 1f) {
                drawArc(
                    color = ink, startAngle = 15f, sweepAngle = 150f, useCenter = false,
                    topLeft = Offset(ex - eyeR, eyeY - eyeR * depth),
                    size = androidx.compose.ui.geometry.Size(eyeR * 2, eyeR * 2 * depth),
                    style = Stroke(width = strokeW, cap = StrokeCap.Round)
                )
            }
            fun openEye(ex: Float, heart: Boolean = false) {
                if (heart) {
                    val hs = orbR * 0.20f
                    val path = androidx.compose.ui.graphics.Path().apply {
                        moveTo(ex, eyeY + hs * 0.9f)
                        cubicTo(ex - hs * 1.5f, eyeY - hs * 0.2f,
                            ex - hs * 0.7f, eyeY - hs * 1.3f, ex, eyeY - hs * 0.45f)
                        cubicTo(ex + hs * 0.7f, eyeY - hs * 1.3f,
                            ex + hs * 1.5f, eyeY - hs * 0.2f, ex, eyeY + hs * 0.9f)
                        close()
                    }
                    drawPath(path, color = Color(0xFFFF6FA5))
                } else {
                    drawCircle(color = ink, radius = orbR * 0.11f,
                        center = Offset(ex, eyeY))
                    drawCircle(color = Color.White.copy(alpha = 0.9f),
                        radius = orbR * 0.04f,
                        center = Offset(ex + orbR * 0.04f, eyeY - orbR * 0.04f))
                }
            }
            fun smile(width: Float = 0.34f, top: Float = 0.02f, height: Float = 0.55f) {
                drawArc(
                    color = ink, startAngle = 25f, sweepAngle = 130f, useCenter = false,
                    topLeft = Offset(center.x - orbR * width, center.y + orbR * top),
                    size = androidx.compose.ui.geometry.Size(
                        orbR * width * 2, orbR * height),
                    style = Stroke(width = strokeW, cap = StrokeCap.Round)
                )
            }
            fun sparkle(cx: Float, cy: Float, r: Float, alpha: Float) {
                val c = ConceptGold.copy(alpha = alpha)
                drawLine(c, Offset(cx - r, cy), Offset(cx + r, cy),
                    strokeWidth = strokeW * 0.55f, cap = StrokeCap.Round)
                drawLine(c, Offset(cx, cy - r), Offset(cx, cy + r),
                    strokeWidth = strokeW * 0.55f, cap = StrokeCap.Round)
                drawCircle(Color.White.copy(alpha = alpha), radius = r * 0.22f,
                    center = Offset(cx, cy))
            }
            // Trichome sparkles drifting around the orb.
            val tw = 0.35f + 0.65f * kotlin.math.abs(sin(ringT * 6.28f * 2f))
            sparkle(center.x - orbR * 1.25f, center.y - orbR * 0.95f, orbR * 0.16f, tw)
            sparkle(center.x + orbR * 1.3f, center.y - orbR * 0.55f, orbR * 0.12f, 1f - tw * 0.6f)
            sparkle(center.x + orbR * 1.15f, center.y + orbR * 0.85f, orbR * 0.10f, tw * 0.8f)
            when {
                listening -> {
                    openEye(center.x - eyeDx); openEye(center.x + eyeDx)
                    drawCircle(color = ink, radius = orbR * 0.13f,
                        center = Offset(center.x, center.y + orbR * 0.34f))
                }
                active -> {
                    // Thinking: eyes up, flat little mouth, sparkles working.
                    drawCircle(color = ink, radius = orbR * 0.10f,
                        center = Offset(center.x - eyeDx, eyeY - orbR * 0.10f))
                    drawCircle(color = ink, radius = orbR * 0.10f,
                        center = Offset(center.x + eyeDx, eyeY - orbR * 0.10f))
                    drawLine(ink, Offset(center.x - orbR * 0.16f, center.y + orbR * 0.36f),
                        Offset(center.x + orbR * 0.16f, center.y + orbR * 0.36f),
                        strokeWidth = strokeW, cap = StrokeCap.Round)
                }
                expression == "Sleepy" -> {
                    closedEye(center.x - eyeDx, 0.7f); closedEye(center.x + eyeDx, 0.7f)
                    drawCircle(color = ink, radius = orbR * 0.09f,
                        center = Offset(center.x, center.y + orbR * 0.32f))
                }
                expression == "Munchies" -> {
                    closedEye(center.x - eyeDx); closedEye(center.x + eyeDx)
                    // Open grin with tongue.
                    drawArc(
                        color = ink, startAngle = 15f, sweepAngle = 150f, useCenter = true,
                        topLeft = Offset(center.x - orbR * 0.40f, center.y + orbR * 0.02f),
                        size = androidx.compose.ui.geometry.Size(orbR * 0.80f, orbR * 0.72f)
                    )
                    drawArc(
                        color = Color(0xFFFF8FAB), startAngle = 35f, sweepAngle = 110f,
                        useCenter = true,
                        topLeft = Offset(center.x - orbR * 0.24f, center.y + orbR * 0.22f),
                        size = androidx.compose.ui.geometry.Size(orbR * 0.48f, orbR * 0.44f)
                    )
                }
                expression == "Creative" -> {
                    openEye(center.x - eyeDx); openEye(center.x + eyeDx)
                    smile(0.38f)
                    sparkle(center.x - orbR * 0.85f, center.y - orbR * 0.75f, orbR * 0.20f, tw)
                    sparkle(center.x + orbR * 0.9f, center.y + orbR * 0.15f, orbR * 0.16f, 1f - tw * 0.5f)
                }
                expression == "Social" -> {
                    openEye(center.x - eyeDx, heart = true)
                    openEye(center.x + eyeDx, heart = true)
                    smile(0.40f)
                }
                else -> { // Chill
                    closedEye(center.x - eyeDx); closedEye(center.x + eyeDx)
                    smile()
                }
            }
        }
        if (expression == "Sleepy" && !active && !listening) {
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
