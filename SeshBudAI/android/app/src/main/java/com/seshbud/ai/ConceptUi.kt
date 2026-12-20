package com.seshbud.ai

/**
 * 1.8.0 — concept UI kit. Recreates Juan's SeshBud concept look natively:
 * drifting smoke, big glowing Bud orb, glass panels, gradient logo,
 * sesh clock pill. Palette green/purple/gold only — no blue.
 */

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateColorAsState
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

internal val ConceptBg = Color(0xFF0B0F0C)
internal val GlassPanel = Color(0x14FFFFFF)
internal val GlassBorder = Color(0x2EFFFFFF)
internal val ConceptText = Color(0xFFEEF5EF)
internal val ConceptMuted = Color(0xFF9FB0A3)
internal val ConceptGold = Color(0xFFF5C542)

/** Secondary accent = hue rotated toward purple/gold family, never blue. */
internal fun accentPartner(accent: Color): Color = when {
    accent == Color(0xFF8BF0B0) -> Color(0xFFB9A0FF) // chill green -> purple
    accent == Color(0xFFC4A6FF) -> Color(0xFFFF9EC7) // creative purple -> pink
    accent == Color(0xFFFFB27A) -> Color(0xFFF5C542) // munchies orange -> gold
    accent == Color(0xFFB9A0FF) -> Color(0xFF8BF0B0) // sleepy purple -> green
    accent == Color(0xFFFF9EC7) -> Color(0xFFC4A6FF) // social pink -> purple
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
                    colors = listOf(color.copy(alpha = 0.13f), color.copy(alpha = 0f)),
                    center = Offset(x, y), radius = r
                ),
                radius = r, center = Offset(x, y)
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
    modifier: Modifier = Modifier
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
                        animatedAccent,
                        partner,
                        partner.copy(alpha = 0.15f)
                    ),
                    center = Offset(center.x - orbR * 0.35f, center.y - orbR * 0.4f),
                    radius = orbR * 1.55f
                ),
                radius = orbR, center = center
            )
            // Chill face: closed happy eyes + smile
            val ink = Color(0xFF06100A).copy(alpha = 0.75f)
            val eyeY = center.y - orbR * 0.08f
            val eyeDx = orbR * 0.38f
            val eyeR = orbR * 0.20f
            listOf(center.x - eyeDx, center.x + eyeDx).forEach { ex ->
                drawArc(
                    color = ink, startAngle = 15f, sweepAngle = 150f, useCenter = false,
                    topLeft = Offset(ex - eyeR, eyeY - eyeR),
                    size = androidx.compose.ui.geometry.Size(eyeR * 2, eyeR * 2),
                    style = Stroke(width = orbR * 0.09f, cap = StrokeCap.Round)
                )
            }
            drawArc(
                color = ink, startAngle = 25f, sweepAngle = 130f, useCenter = false,
                topLeft = Offset(center.x - orbR * 0.34f, center.y + orbR * 0.02f),
                size = androidx.compose.ui.geometry.Size(orbR * 0.68f, orbR * 0.55f),
                style = Stroke(width = orbR * 0.09f, cap = StrokeCap.Round)
            )
        }
    }
}

/** Gradient "SeshBud AI" logo text like the concept header. */
@Composable
internal fun GradientLogo(accent: Color, fontSize: Int = 22) {
    val partner = accentPartner(accent)
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(brush = Brush.horizontalGradient(listOf(accent, partner)))) {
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
