package com.seshbud.ai

/**
 * 2.2.0 — design-showcase components merged into the real app:
 * animated Bud blob mascot, rotary Vibe Dial, four theme swatches,
 * persona carousel, onboarding welcome, voice-mode rings, Study
 * Pomodoro ring, Lounge vinyl/cassette cards, mood dot strip and
 * profile stats tiles.
 *
 * Implemented from the showcase descriptions + color tokens (its
 * screenshots/source lived on another machine). Midnight/Daylight
 * lavender was recolored emerald/gold/cream — no purple, no blue.
 * Juan's orb artwork stays the hero; Bud blob is the companion in
 * onboarding / persona / voice / empty states.
 */

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

internal enum class BudState { Idle, Listening, Thinking, Speaking, Waving }

/** Lounge gets serif display type; every other theme stays sans. */
internal fun showcaseFontFamily(): FontFamily =
    if (paletteState.value.serifDisplay) FontFamily.Serif else FontFamily.SansSerif

// --- Bud blob mascot -------------------------------------------------------

/**
 * Animated Canvas Bud: wobbling emerald blob, leaf sprout, blinking
 * heavy-lidded eyes, amber cheeks. Mouth/eyes react to [state];
 * Waving raises and waves an arm (onboarding).
 */
@Composable
internal fun BudBlob(
    size: Dp,
    state: BudState = BudState.Idle,
    accent: Color = LeafGreen,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "budBlob")
    val wobble by transition.animateFloat(
        initialValue = 0f, targetValue = (Math.PI * 2).toFloat(),
        animationSpec = infiniteRepeatable(
            tween(if (state == BudState.Speaking) 700 else 2600,
                easing = LinearEasing), RepeatMode.Restart),
        label = "budWobble")
    val blinkT by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(
            tween(3400, easing = LinearEasing), RepeatMode.Restart),
        label = "budBlink")
    val waveT by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(420), RepeatMode.Reverse),
        label = "budWave")
    val blinking = blinkT > 0.94f || state == BudState.Thinking && blinkT > 0.8f
    val depthMotion = depthMotionScale()
    Canvas(
        modifier.size(size)
            .graphicsLayer {
                // Larger Buds lean with tilt; tiny chat blobs stay put.
                if (size >= 54.dp) {
                    translationX = DepthLogic.parallaxPx(
                        0.5f, DepthTilt.totalX(), depthMotion, 8f)
                    translationY = DepthLogic.parallaxPx(
                        0.5f, DepthTilt.totalY(), depthMotion, 6f)
                    rotationY = DepthTilt.totalX() * 5f * depthMotion
                    cameraDistance = 14f * density
                }
            }
            .semantics { contentDescription = "Bud, your SeshBud companion" }
    ) {
        val w = this.size.width
        val h = this.size.height
        val cx = w / 2f
        val cy = h * 0.56f
        val rx = w * 0.36f
        val ry = h * 0.34f
        // 2.3.0 contact shadow grounds the blob.
        drawOval(
            brush = Brush.radialGradient(
                listOf(
                    Color(DepthLogic.depthTokens(paletteState.value.themeId)
                        .shadow).copy(
                        alpha = if (paletteState.value.isLight) 0.22f else 0.45f),
                    Color.Transparent),
                center = Offset(cx, h * 0.93f), radius = w * 0.34f),
            topLeft = Offset(cx - w * 0.34f, h * 0.87f),
            size = Size(w * 0.68f, h * 0.12f))
        // Soft glow.
        drawCircle(
            brush = Brush.radialGradient(
                listOf(accent.copy(alpha = 0.35f), Color.Transparent),
                center = Offset(cx, cy), radius = w * 0.52f),
            radius = w * 0.52f, center = Offset(cx, cy))
        // Waving arm (behind body), or a resting arm nub.
        val shoulder = Offset(cx + rx * 0.82f, cy - ry * 0.1f)
        if (state == BudState.Waving) {
            val swing = sin(waveT * Math.PI.toFloat()) * 0.55f - 0.25f
            val hand = Offset(
                shoulder.x + cos(-1.15f + swing) * w * 0.20f,
                shoulder.y + sin(-1.15f + swing) * h * 0.20f)
            drawLine(Color(0xFF2E9E57), shoulder, hand,
                strokeWidth = w * 0.055f, cap = StrokeCap.Round)
            drawCircle(Color(0xFF7CF29A), w * 0.045f, hand)
        } else {
            drawLine(
                Color(0xFF2E9E57), shoulder,
                Offset(shoulder.x + w * 0.10f, shoulder.y + h * 0.10f),
                strokeWidth = w * 0.05f, cap = StrokeCap.Round)
        }
        drawLine(
            Color(0xFF2E9E57),
            Offset(cx - rx * 0.82f, cy - ry * 0.05f),
            Offset(cx - rx * 1.05f, cy + ry * 0.35f),
            strokeWidth = w * 0.05f, cap = StrokeCap.Round)
        // Blob body: closed wobbly curve. Squash-and-stretch scales
        // with 3D intensity; Off keeps a gentle idle wobble only.
        val squash = 1f + sin(wobble) * (0.012f + 0.028f * depthMotion)
        val body = Path()
        val points = 28
        for (i in 0..points) {
            val a = i.toFloat() / points * (Math.PI * 2).toFloat()
            val wob = 1f + sin(a * 3f + wobble) * 0.035f +
                sin(a * 5f - wobble * 1.3f) * 0.02f
            val x = cx + cos(a) * rx * wob * squash
            val y = cy + sin(a) * ry * wob / squash
            if (i == 0) body.moveTo(x, y) else body.lineTo(x, y)
        }
        body.close()
        drawPath(body, brush = Brush.verticalGradient(
            listOf(Color(0xFF7CF29A), Color(0xFF2E9E57), Color(0xFF14532D)),
            startY = cy - ry, endY = cy + ry))
        drawPath(body, color = accent.copy(alpha = 0.55f),
            style = Stroke(width = w * 0.012f))
        // Rim light (top-left) + specular highlight = rounded volume.
        drawArc(
            color = Color(DepthLogic.depthTokens(paletteState.value.themeId)
                .highlight).copy(alpha = 0.50f *
                DepthLogic.shadingScale(depthIntensityState.value)),
            startAngle = 150f, sweepAngle = 110f, useCenter = false,
            topLeft = Offset(cx - rx * 0.94f, cy - ry * 0.94f),
            size = Size(rx * 1.88f, ry * 1.88f),
            style = Stroke(width = w * 0.016f, cap = StrokeCap.Round))
        drawOval(
            brush = Brush.radialGradient(
                listOf(Color.White.copy(alpha = 0.30f *
                    DepthLogic.shadingScale(depthIntensityState.value)),
                    Color.Transparent),
                center = Offset(cx - rx * 0.38f, cy - ry * 0.48f),
                radius = w * 0.20f),
            topLeft = Offset(cx - rx * 0.38f - w * 0.20f,
                cy - ry * 0.48f - h * 0.16f),
            size = Size(w * 0.40f, h * 0.32f))
        // Leaf sprout.
        val sproutBase = Offset(cx, cy - ry * 0.96f)
        drawLine(Color(0xFF14532D), sproutBase,
            Offset(cx + w * 0.02f, sproutBase.y - h * 0.07f),
            strokeWidth = w * 0.02f, cap = StrokeCap.Round)
        listOf(-0.7f, 0.15f, 0.85f).forEach { tilt ->
            val tip = Offset(
                cx + sin(tilt) * w * 0.13f,
                sproutBase.y - h * 0.07f - cos(tilt) * h * 0.09f)
            val leaf = Path().apply {
                moveTo(cx + w * 0.02f, sproutBase.y - h * 0.07f)
                quadraticTo(
                    cx + sin(tilt) * w * 0.10f, sproutBase.y - h * 0.13f,
                    tip.x, tip.y)
                quadraticTo(
                    cx + sin(tilt) * w * 0.03f, sproutBase.y - h * 0.10f,
                    cx + w * 0.02f, sproutBase.y - h * 0.07f)
                close()
            }
            drawPath(leaf, Color(0xFF2E9E57))
        }
        // Cheeks.
        drawCircle(Color(0xFFFFC46B).copy(alpha = 0.55f), w * 0.055f,
            Offset(cx - rx * 0.58f, cy + ry * 0.28f))
        drawCircle(Color(0xFFFFC46B).copy(alpha = 0.55f), w * 0.055f,
            Offset(cx + rx * 0.58f, cy + ry * 0.28f))
        // Eyes: heavy-lidded, blink, look up while thinking.
        val eyeY = cy - ry * 0.18f +
            if (state == BudState.Thinking) -ry * 0.08f else 0f
        val eyeDx = rx * 0.38f
        val eyeR = w * 0.045f
        listOf(cx - eyeDx, cx + eyeDx).forEach { eyeX ->
            if (blinking) {
                drawLine(Color(0xFF0B2413),
                    Offset(eyeX - eyeR, eyeY), Offset(eyeX + eyeR, eyeY),
                    strokeWidth = w * 0.016f, cap = StrokeCap.Round)
            } else {
                drawCircle(Color.White, eyeR * 1.25f, Offset(eyeX, eyeY))
                drawCircle(Color(0xFF0B2413), eyeR,
                    Offset(eyeX, eyeY + eyeR * 0.15f))
                drawCircle(Color.White, eyeR * 0.35f,
                    Offset(eyeX + eyeR * 0.35f, eyeY - eyeR * 0.3f))
                // Heavy lid.
                drawArc(
                    color = Color(0xFF2E9E57),
                    startAngle = 180f, sweepAngle = 180f, useCenter = true,
                    topLeft = Offset(eyeX - eyeR * 1.3f, eyeY - eyeR * 1.55f),
                    size = Size(eyeR * 2.6f, eyeR * 1.7f))
            }
        }
        // Mouth by state.
        val mouthY = cy + ry * 0.34f
        when (state) {
            BudState.Speaking -> {
                val open = 0.35f + 0.65f * kotlin.math.abs(sin(wobble * 2.2f))
                drawOval(Color(0xFF0B2413),
                    topLeft = Offset(cx - w * 0.045f, mouthY - h * 0.02f * open),
                    size = Size(w * 0.09f, h * 0.055f * open + 2f))
            }
            BudState.Listening -> drawCircle(
                Color(0xFF0B2413), w * 0.028f, Offset(cx, mouthY))
            BudState.Thinking -> drawLine(
                Color(0xFF0B2413),
                Offset(cx - w * 0.05f, mouthY + h * 0.012f),
                Offset(cx + w * 0.05f, mouthY - h * 0.012f),
                strokeWidth = w * 0.016f, cap = StrokeCap.Round)
            else -> drawArc(
                color = Color(0xFF0B2413),
                startAngle = 15f, sweepAngle = 150f, useCenter = false,
                topLeft = Offset(cx - w * 0.085f, mouthY - h * 0.075f),
                size = Size(w * 0.17f, h * 0.13f),
                style = Stroke(width = w * 0.018f, cap = StrokeCap.Round))
        }
    }
}

// --- Rotary Vibe Dial -------------------------------------------------------

/**
 * Canvas rotary dial: drag to spin (haptic detents), release to snap
 * with shortest-path wrap animation, tap a vibe to jump to it.
 * Prev/Next steppers + labels keep it fully usable without gestures.
 * Selection is reported once per settled choice via [onSelect].
 */
@Composable
internal fun VibeDial(
    vibes: List<SeshBudLogic.Vibe>,
    selectedIndex: Int,
    accent: Color,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = LocalHapticFeedback.current
    val count = vibes.size
    var rotation by remember {
        mutableFloatStateOf(ShowcaseLogic.detentRotationDeg(selectedIndex, count))
    }
    var dragging by remember { mutableStateOf(false) }
    var previewIndex by remember { mutableIntStateOf(selectedIndex) }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    // External selection changes animate the shortest way around.
    LaunchedEffect(selectedIndex) {
        if (!dragging) {
            rotation = ShowcaseLogic.rotationForSelection(
                rotation, selectedIndex, count)
            previewIndex = selectedIndex
        }
    }
    val animatedRotation by animateFloatAsState(
        targetValue = rotation,
        animationSpec = tween(if (dragging) 0 else 420),
        label = "vibeDialRotation")
    val shownIndex = if (dragging) previewIndex else selectedIndex
    val shown = vibes[shownIndex.coerceIn(0, count - 1)]

    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(228.dp)
                .graphicsLayer {
                    rotationX = 5f * depthMotionScale() -
                        DepthTilt.totalY() * 3f * depthMotionScale()
                    rotationY = DepthTilt.totalX() * 4f * depthMotionScale()
                    cameraDistance = 16f * density
                }
                .onSizeChanged { boxSize = it }
                .semantics {
                    contentDescription =
                        "Vibe dial, ${shown.name} selected. Drag to spin, " +
                            "or use the previous and next vibe buttons."
                }
                .pointerInput(count) {
                    detectTapGestures { offset ->
                        val center = Offset(size.width / 2f, size.height / 2f)
                        val tapDeg = Math.toDegrees(
                            atan2(
                                (offset.y - center.y).toDouble(),
                                (offset.x - center.x).toDouble())
                        ).toFloat()
                        val idx = ShowcaseLogic.nearestDetent(
                            rotation - (tapDeg + 90f), count)
                        if (idx != selectedIndex) {
                            haptics.performHapticFeedback(
                                HapticFeedbackType.TextHandleMove)
                            onSelect(idx)
                        }
                    }
                }
                .pointerInput(count) {
                    var lastAngle = 0f
                    detectDragGestures(
                        onDragStart = { offset ->
                            dragging = true
                            val center = Offset(
                                size.width / 2f, size.height / 2f)
                            lastAngle = Math.toDegrees(
                                atan2(
                                    (offset.y - center.y).toDouble(),
                                    (offset.x - center.x).toDouble())
                            ).toFloat()
                            previewIndex = ShowcaseLogic.nearestDetent(
                                rotation, count)
                        },
                        onDragEnd = {
                            dragging = false
                            val idx = ShowcaseLogic.nearestDetent(
                                rotation, count)
                            rotation = ShowcaseLogic.rotationForSelection(
                                rotation, idx, count)
                            previewIndex = idx
                            if (idx != selectedIndex) onSelect(idx)
                        },
                        onDragCancel = {
                            dragging = false
                            rotation = ShowcaseLogic.rotationForSelection(
                                rotation, selectedIndex, count)
                            previewIndex = selectedIndex
                        }
                    ) { change, _ ->
                        change.consume()
                        val center = Offset(size.width / 2f, size.height / 2f)
                        val angle = Math.toDegrees(
                            atan2(
                                (change.position.y - center.y).toDouble(),
                                (change.position.x - center.x).toDouble())
                        ).toFloat()
                        rotation += ShowcaseLogic.shortestDeltaDeg(
                            lastAngle, angle)
                        lastAngle = angle
                        val nearest = ShowcaseLogic.nearestDetent(
                            rotation, count)
                        if (nearest != previewIndex) {
                            previewIndex = nearest
                            haptics.performHapticFeedback(
                                HapticFeedbackType.TextHandleMove)
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val radius = size.minDimension / 2f
                val depthMotion = depthMotionScale()
                val tokens = DepthLogic.depthTokens(paletteState.value.themeId)
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(
                            accent.copy(alpha = 0.20f),
                            Color.Transparent),
                        center = center, radius = radius),
                    radius = radius, center = center)
                // Drop shadow shifts as the dial spins (light stays put).
                val shadowShift = sin(Math.toRadians(animatedRotation.toDouble()))
                    .toFloat() * radius * 0.045f * depthMotion
                drawCircle(
                    color = Color(tokens.shadow).copy(
                        alpha = if (paletteState.value.isLight) 0.18f else 0.45f),
                    radius = radius * 0.92f,
                    center = Offset(center.x + shadowShift + 3f,
                        center.y + radius * 0.045f))
                // Beveled metal-and-glass body: radial face, sweep rim.
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(
                            Color(tokens.glassTint).copy(alpha = 0.20f),
                            GlassPanel,
                            Color(tokens.shadow).copy(alpha = 0.28f)),
                        center = Offset(center.x - radius * 0.35f,
                            center.y - radius * 0.35f),
                        radius = radius * 1.25f),
                    radius = radius * 0.92f, center = center)
                drawCircle(
                    brush = Brush.sweepGradient(
                        listOf(
                            Color(tokens.highlight).copy(alpha = 0.85f),
                            accent.copy(alpha = 0.75f),
                            Color(tokens.shadow).copy(alpha = 0.55f),
                            accent.copy(alpha = 0.75f),
                            Color(tokens.highlight).copy(alpha = 0.85f)),
                        center = center),
                    radius = radius * 0.92f, center = center,
                    style = Stroke(width = 5f))
                drawCircle(
                    color = Color(tokens.shadow).copy(alpha = 0.35f),
                    radius = radius * 0.875f, center = center,
                    style = Stroke(width = 2f))
                // Recessed inner well + raised center hub.
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(
                            Color(tokens.shadow).copy(alpha = 0.30f),
                            Color.Transparent),
                        center = center, radius = radius * 0.62f),
                    radius = radius * 0.62f, center = center)
                drawCircle(
                    color = GlassBorder, radius = radius * 0.62f,
                    center = center, style = Stroke(width = 1.5f))
                drawCircle(
                    color = Color(tokens.highlight).copy(alpha = 0.35f),
                    radius = radius * 0.60f,
                    center = Offset(center.x, center.y + 1.5f),
                    style = Stroke(width = 1.2f))
                // Detent ticks.
                for (i in 0 until count) {
                    val a = Math.toRadians(
                        (-90f - i * 360f / count + animatedRotation).toDouble())
                    val inner = radius * 0.80f
                    val outer = radius * 0.90f
                    // Raised detent: dark groove first, lit tick over it.
                    drawLine(
                        color = Color(DepthLogic.depthTokens(
                            paletteState.value.themeId).shadow)
                            .copy(alpha = 0.55f),
                        start = Offset(
                            center.x + cos(a).toFloat() * inner + 1.5f,
                            center.y + sin(a).toFloat() * inner + 2f),
                        end = Offset(
                            center.x + cos(a).toFloat() * outer + 1.5f,
                            center.y + sin(a).toFloat() * outer + 2f),
                        strokeWidth = if (i == shownIndex) 6f else 3.5f,
                        cap = StrokeCap.Round)
                    drawLine(
                        color = if (i == shownIndex) accent
                            else ConceptMuted.copy(alpha = 0.55f),
                        start = Offset(
                            center.x + cos(a).toFloat() * inner,
                            center.y + sin(a).toFloat() * inner),
                        end = Offset(
                            center.x + cos(a).toFloat() * outer,
                            center.y + sin(a).toFloat() * outer),
                        strokeWidth = if (i == shownIndex) 5f else 2.5f,
                        cap = StrokeCap.Round)
                }
                // Top marker.
                val marker = Path().apply {
                    moveTo(center.x, center.y - radius * 0.99f)
                    lineTo(center.x - 9f, center.y - radius * 0.99f - 14f)
                    lineTo(center.x + 9f, center.y - radius * 0.99f - 14f)
                    close()
                }
                drawPath(marker, ConceptGold)
            }
            // Vibe emoji labels riding the dial.
            vibes.forEachIndexed { i, vibe ->
                val a = Math.toRadians(
                    (-90f - i * 360f / count + animatedRotation).toDouble())
                val labelRadius = 80f
                Box(
                    Modifier.offset {
                        IntOffset(
                            (cos(a) * labelRadius).roundToInt(),
                            (sin(a) * labelRadius).roundToInt())
                    },
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(vibe.emoji, fontSize = 19.sp)
                        Text(
                            vibe.name,
                            color = if (i == shownIndex) accent
                                else ConceptMuted,
                            fontSize = 9.sp,
                            fontWeight = if (i == shownIndex)
                                FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                BudBlob(62.dp, BudState.Idle, accent)
                Text(
                    "${shown.emoji} ${shown.name}",
                    color = ConceptText, fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = showcaseFontFamily())
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                color = GlassPanel, shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, GlassBorder),
                modifier = Modifier
                    .semantics { contentDescription = "Previous vibe" }
                    .clickable {
                        onSelect(ShowcaseLogic.steppedDetent(
                            selectedIndex, -1, count))
                    }
            ) {
                Text("◀ Prev vibe", color = ConceptText, fontSize = 12.sp,
                    modifier = Modifier.padding(
                        horizontal = 14.dp, vertical = 8.dp))
            }
            Surface(
                color = GlassPanel, shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, GlassBorder),
                modifier = Modifier
                    .semantics { contentDescription = "Next vibe" }
                    .clickable {
                        onSelect(ShowcaseLogic.steppedDetent(
                            selectedIndex, 1, count))
                    }
            ) {
                Text("Next vibe ▶", color = ConceptText, fontSize = 12.sp,
                    modifier = Modifier.padding(
                        horizontal = 14.dp, vertical = 8.dp))
            }
        }
    }
}

// --- Theme swatches -----------------------------------------------------------

@Composable
internal fun ThemeSwatchRow(
    selectedId: String,
    onSelect: (ShowcaseLogic.ThemeTokens) -> Unit
) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        ShowcaseLogic.themes.forEach { theme ->
            val selected = theme.id == selectedId
            Surface(
                color = Color(theme.bg),
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(
                    if (selected) 2.5.dp else 1.dp,
                    if (selected) Color(theme.accent) else GlassBorder),
                modifier = Modifier.width(138.dp)
                    .depthSurface(18.dp, elevation = 0.8f).pressTilt3d()
                    .semantics {
                        contentDescription = "${theme.label} theme" +
                            if (selected) ", selected" else ""
                    }
                    .clickable { onSelect(theme) }
            ) {
                Column(
                    Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        listOf(theme.accent, theme.secondary, theme.text)
                            .forEach { token ->
                                Box(
                                    Modifier.size(18.dp).clip(CircleShape)
                                        .background(Color(token))
                                        .border(1.dp, GlassBorder, CircleShape))
                            }
                    }
                    Text(
                        theme.label + if (selected) " ✓" else "",
                        color = Color(theme.text), fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = if (theme.serifDisplay)
                            FontFamily.Serif else FontFamily.SansSerif)
                    Text(
                        theme.tagline, color = Color(theme.textMuted),
                        fontSize = 10.sp, lineHeight = 13.sp, minLines = 2)
                }
            }
        }
    }
}

// --- Persona carousel -----------------------------------------------------------

@Composable
internal fun PersonaCarousel(
    selectedId: String,
    accent: Color,
    onSelect: (ShowcaseLogic.BudPersona) -> Unit
) {
    val selectedIndex = ShowcaseLogic.budPersonas
        .indexOfFirst { it.id == selectedId }.coerceAtLeast(0)
    var spinDrag by remember { mutableFloatStateOf(0f) }
    Row(
        Modifier.fillMaxWidth()
            // 2.4.0 drag-to-spin: release snaps to nearest persona
            // and applies it (same as tapping the card).
            .pointerInput(selectedIndex) {
                detectHorizontalDragGestures(
                    onDragStart = { spinDrag = 0f },
                    onDragEnd = {
                        val idx = UltraLogic.personaSnapIndex(
                            selectedIndex, spinDrag / 220f,
                            ShowcaseLogic.budPersonas.size)
                        if (idx != selectedIndex) {
                            onSelect(ShowcaseLogic.budPersonas[idx])
                        }
                        spinDrag = 0f
                    },
                    onDragCancel = { spinDrag = 0f }
                ) { change, dragAmount ->
                    spinDrag += dragAmount
                    change.consume()
                }
            }
            .horizontalScroll(rememberScrollState())
            .padding(vertical = 14.dp, horizontal = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        ShowcaseLogic.budPersonas.forEachIndexed { personaIndex, persona ->
            val selected = persona.id == selectedId
            // 2.3.0 cover-flow: side cards rotate away, shrink, dim.
            val flow = DepthLogic.coverFlow(
                (personaIndex - selectedIndex).toFloat(), depthMotionScale())
            val flowRotation by animateFloatAsState(
                flow.rotationYDeg, tween(420), label = "personaFlowRot")
            val flowScale by animateFloatAsState(
                flow.scale, tween(420), label = "personaFlowScale")
            val flowAlpha by animateFloatAsState(
                flow.alpha, tween(420), label = "personaFlowAlpha")
            Surface(
                color = if (selected) accent.copy(alpha = 0.16f) else GlassPanel,
                shape = RoundedCornerShape(22.dp),
                border = BorderStroke(
                    if (selected) 2.dp else 1.dp,
                    if (selected) accent else GlassBorder),
                modifier = Modifier.width(196.dp)
                    .zIndex(flow.zIndex)
                    .graphicsLayer {
                        rotationY = flowRotation
                        scaleX = flowScale
                        scaleY = flowScale
                        alpha = flowAlpha
                        // Deeper arc: side cards drop + recede.
                        translationY = kotlin.math.abs(
                            personaIndex - selectedIndex) * 14f *
                            depthMotionScale()
                        cameraDistance = 13f * density
                        shadowElevation = if (selected) 20f else 8f
                        shape = RoundedCornerShape(22.dp)
                    }
                    .depthSurface(22.dp,
                        elevation = if (selected) 1.2f else 0.7f)
                    .pressTilt3d()
                    .semantics {
                        contentDescription = persona.label +
                            if (selected) ", selected" else ""
                    }
                    .clickable { onSelect(persona) }
            ) {
                Column(
                    Modifier.padding(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    BudBlob(
                        84.dp,
                        when (persona.id) {
                            "hypeBud" -> BudState.Waving
                            "sageBud" -> BudState.Thinking
                            else -> BudState.Idle
                        },
                        accent)
                    Text(
                        persona.label + if (selected) " ✓" else "",
                        color = ConceptText, fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = showcaseFontFamily())
                    Text(
                        persona.tagline, color = ConceptMuted,
                        fontSize = 11.sp, lineHeight = 14.sp,
                        textAlign = TextAlign.Center, minLines = 2)
                    Text(
                        "Voice ${"%.2f".format(persona.voiceSpeed)}x · " +
                            "replies: ${persona.defaultReplyLength}",
                        color = accent, fontSize = 10.sp,
                        fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

// --- Onboarding welcome -----------------------------------------------------------

@Composable
internal fun OnboardingOverlay(
    accent: Color,
    displayName: String,
    onDone: () -> Unit,
    onSkip: () -> Unit
) {
    val transition = rememberInfiniteTransition(label = "onboarding")
    val floatT by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2400), RepeatMode.Reverse),
        label = "onboardingFloat")
    Box(
        Modifier.fillMaxSize()
            .background(paletteState.value.bg.copy(alpha = 0.97f))
            .pointerInput(Unit) { detectTapGestures { } }
            .padding(24.dp)
    ) {
        Column(
            Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            // Floating chat snippets.
            val snippets = listOf(
                "What should I smoke tonight? 🌿",
                "Log a 10mg edible 🍬",
                "Wind me down 🌙"
            )
            snippets.forEachIndexed { i, snippet ->
                Surface(
                    color = GlassPanel, shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, GlassBorder),
                    modifier = Modifier
                        .offset {
                            IntOffset(
                                x = (if (i % 2 == 0) -34 else 34),
                                y = ((floatT - 0.5f) * 14f *
                                    (if (i % 2 == 0) 1 else -1)).roundToInt())
                        }
                        .padding(vertical = 3.dp)
                ) {
                    Text(snippet, color = ConceptText, fontSize = 12.sp,
                        modifier = Modifier.padding(
                            horizontal = 14.dp, vertical = 7.dp))
                }
            }
            Spacer(Modifier.height(16.dp))
            BudBlob(168.dp, BudState.Waving, accent)
            Spacer(Modifier.height(10.dp))
            Text(
                if (displayName.isBlank()) "Yo, I'm Bud 👋"
                else "Yo ${displayName.trim()}, I'm Bud 👋",
                color = ConceptText, fontSize = 26.sp,
                fontWeight = FontWeight.Black,
                fontFamily = showcaseFontFamily(),
                textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text(
                "New look, same Bud: spin the Vibe Dial, pick your " +
                    "persona, and try the Midnight, Daylight, Lounge " +
                    "and Study themes in Settings. Your seshes, stash " +
                    "and memories are right where you left them.",
                color = ConceptMuted, fontSize = 14.sp, lineHeight = 20.sp,
                textAlign = TextAlign.Center)
            Spacer(Modifier.height(22.dp))
            Button(
                onClick = onDone,
                colors = ButtonDefaults.buttonColors(
                    containerColor = accent,
                    contentColor = Color(0xFF07130B)),
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Let's sesh 🌿", fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(vertical = 6.dp))
            }
            TextButton(onClick = onSkip) {
                Text("Skip for now", color = ConceptMuted)
            }
        }
    }
}

// --- Voice mode ----------------------------------------------------------------

@Composable
internal fun VoiceOverlay(
    state: BudState,
    transcript: String,
    status: String,
    accent: Color,
    speakReplies: Boolean,
    onStop: () -> Unit,
    onToggleMute: () -> Unit,
    canUseText: Boolean = false,
    onUseText: () -> Unit = {}
) {
    val transition = rememberInfiniteTransition(label = "voiceRings")
    val ringT by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(
            tween(2100, easing = LinearEasing), RepeatMode.Restart),
        label = "voiceRingT")
    Box(
        Modifier.fillMaxSize()
            .background(paletteState.value.bg.copy(alpha = 0.94f))
            .pointerInput(Unit) { detectTapGestures { } }
            .padding(24.dp)
    ) {
        Column(
            Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(
                Modifier.size(264.dp),
                contentAlignment = Alignment.Center
            ) {
                // 2.3.0 orbit rings: elliptical projection, back arc
                // behind Bud, front arc brighter and in front of him.
                // Off intensity keeps the old flat circular rings.
                val ringMotion = depthMotionScale()
                val tiltFactor = DepthLogic.ringTiltFactor(ringMotion)
                @Composable
                fun OrbitRings(front: Boolean) {
                    Canvas(Modifier.fillMaxSize()) {
                        val center = Offset(size.width / 2f, size.height / 2f)
                        val maxR = size.minDimension / 2f
                        for (ring in 0 until 3) {
                            val phase = (ringT + ring / 3f) % 1f
                            val baseR = maxR * (0.42f + phase * 0.55f)
                            val path = Path()
                            val points = 64
                            var started = false
                            for (i in 0..points) {
                                val a = i.toFloat() / points *
                                    (Math.PI * 2).toFloat()
                                val wob = 1f + sin(a * 3f + phase * 9f) * 0.05f +
                                    sin(a * 5f - phase * 6f) * 0.03f
                                val pt = DepthLogic.ringPoint(
                                    a, baseR * wob, tiltFactor)
                                if (pt.front != front && ringMotion > 0f) {
                                    started = false
                                    continue
                                }
                                val x = center.x + pt.x
                                val y = center.y + pt.y +
                                    DepthLogic.parallaxPx(
                                        if (front) 0.8f else -0.4f,
                                        DepthTilt.totalY(), ringMotion, 6f)
                                if (!started) {
                                    path.moveTo(x, y); started = true
                                } else path.lineTo(x, y)
                            }
                            if (ringMotion <= 0f) path.close()
                            drawPath(
                                path,
                                color = accent.copy(
                                    alpha = (1f - phase) *
                                        if (front) 0.75f else 0.34f),
                                style = Stroke(
                                    width = if (front) 3.2f else 2.2f,
                                    cap = StrokeCap.Round))
                        }
                        // A glowing leaf-dot rides the orbit.
                        val orbitA = ringT * (Math.PI * 2).toFloat()
                        val dot = DepthLogic.ringPoint(
                            orbitA, maxR * 0.78f, tiltFactor)
                        if (dot.front == front || ringMotion <= 0f) {
                            drawCircle(
                                color = ConceptGold.copy(alpha = 0.95f),
                                radius = if (front) 6f else 4f,
                                center = Offset(
                                    center.x + dot.x, center.y + dot.y))
                            drawCircle(
                                color = ConceptGold.copy(alpha = 0.25f),
                                radius = if (front) 13f else 9f,
                                center = Offset(
                                    center.x + dot.x, center.y + dot.y))
                        }
                    }
                }
                OrbitRings(front = false)
                // 2.4.0 particle sphere shell (state-reactive speed/
                // pulse; no fake mic level — recognizer exposes none).
                VoiceParticleShell(state, accent, Modifier.fillMaxSize())
                BudBlob(168.dp, state, accent)
                OrbitRings(front = true)
            }
            Spacer(Modifier.height(14.dp))
            Text(
                when (state) {
                    BudState.Listening -> "Listening…"
                    BudState.Speaking -> "Bud is speaking…"
                    BudState.Thinking -> "Thinking…"
                    else -> "Voice mode"
                },
                color = ConceptText, fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = showcaseFontFamily())
            Spacer(Modifier.height(8.dp))
            if (transcript.isNotBlank()) {
                // Live transcript, newest word highlighted.
                val words = transcript.trim().split(" ")
                Text(
                    buildAnnotatedString {
                        words.forEachIndexed { i, word ->
                            if (i == words.lastIndex) {
                                withStyle(SpanStyle(
                                    color = accent,
                                    fontWeight = FontWeight.Bold)) {
                                    append(word)
                                }
                            } else append(word)
                            if (i < words.lastIndex) append(" ")
                        }
                    },
                    color = ConceptText, fontSize = 16.sp,
                    lineHeight = 22.sp, textAlign = TextAlign.Center)
            } else {
                Text(
                    "Say something — your words show up here live.",
                    color = ConceptMuted, fontSize = 13.sp,
                    textAlign = TextAlign.Center)
            }
            if (status.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(status, color = accent, fontSize = 12.sp,
                    textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(22.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onStop,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFFF9C9C),
                        contentColor = Color(0xFF07130B)),
                    shape = RoundedCornerShape(999.dp)
                ) { Text("⏹ Stop voice", fontWeight = FontWeight.Bold) }
                if (canUseText) {
                    Button(
                        onClick = onUseText,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = accent,
                            contentColor = Color(0xFF07130B)),
                        shape = RoundedCornerShape(999.dp)
                    ) { Text("Use this text", fontWeight = FontWeight.Bold) }
                }
                Surface(
                    color = GlassPanel, shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, GlassBorder),
                    modifier = Modifier.clickable { onToggleMute() }
                ) {
                    Text(
                        if (speakReplies) "🔊 Replies on" else "🔇 Replies muted",
                        color = ConceptText, fontSize = 13.sp,
                        modifier = Modifier.padding(
                            horizontal = 16.dp, vertical = 11.dp))
                }
            }
        }
    }
}

// --- Study Pomodoro --------------------------------------------------------------

@Composable
internal fun PomodoroCard(
    accent: Color,
    onStatus: (String) -> Unit
) {
    // 2.4.1: end time / remaining persist in prefs, so leaving the
    // card (or the app) and coming back restores the real timer —
    // a running timer is anchored to its end time, not to ticks.
    val pomoContext = androidx.compose.ui.platform.LocalContext.current
    val pomoPrefs = remember {
        pomoContext.getSharedPreferences(
            "seshbud_prefs", android.content.Context.MODE_PRIVATE)
    }
    var total by rememberSaveable {
        mutableIntStateOf(pomoPrefs.getInt("pomodoro_total_sec", 25 * 60)) }
    var remaining by rememberSaveable {
        val (restored, _) = Hotfix241.pomodoroRestore(
            running = pomoPrefs.getBoolean("pomodoro_running", false),
            endMs = pomoPrefs.getLong("pomodoro_end_ms", 0L),
            storedRemainingSec = pomoPrefs.getInt(
                "pomodoro_remaining_sec", 25 * 60),
            nowMs = System.currentTimeMillis())
        mutableIntStateOf(restored)
    }
    var running by rememberSaveable {
        mutableStateOf(pomoPrefs.getBoolean("pomodoro_running", false) &&
            remaining > 0) }
    var completed by rememberSaveable {
        mutableStateOf(pomoPrefs.getBoolean("pomodoro_completed", false) ||
            (pomoPrefs.getBoolean("pomodoro_running", false) &&
                remaining <= 0)) }
    fun persistPomodoro() {
        pomoPrefs.edit()
            .putInt("pomodoro_total_sec", total)
            .putInt("pomodoro_remaining_sec", remaining)
            .putBoolean("pomodoro_running", running)
            .putBoolean("pomodoro_completed", completed)
            .putLong("pomodoro_end_ms",
                if (running) System.currentTimeMillis() +
                    remaining * 1000L else 0L)
            .apply()
    }
    val timer = ShowcaseLogic.Pomodoro(total, remaining, running, completed)
    LaunchedEffect(running, completed) {
        if (completed && !running) persistPomodoro()
        while (running && !completed) {
            kotlinx.coroutines.delay(1000)
            // Recompute from the persisted end time so drift / time
            // away from the card never stretches the timer.
            val endMs = pomoPrefs.getLong("pomodoro_end_ms", 0L)
            val (left, done) = if (endMs > 0L) Hotfix241.pomodoroRestore(
                true, endMs, remaining, System.currentTimeMillis())
            else ShowcaseLogic.Pomodoro(
                total, remaining, running, completed).ticked(1)
                .let { it.remainingSeconds to it.completed }
            remaining = left
            if (done) {
                completed = true
                running = false
                persistPomodoro()
                onStatus("⏰ Focus sesh complete — nice work. " +
                    "Stretch, hydrate, then go again when ready.")
            }
        }
    }
    Surface(
        color = GlassPanel, shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, GlassBorder),
        modifier = Modifier.fillMaxWidth().depthSurface(24.dp)
    ) {
        Row(
            Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Box(Modifier.size(104.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val stroke = 9f
                    drawArc(
                        color = GlassBorder, startAngle = -90f,
                        sweepAngle = 360f, useCenter = false,
                        topLeft = Offset(stroke, stroke),
                        size = Size(
                            size.width - stroke * 2, size.height - stroke * 2),
                        style = Stroke(width = stroke, cap = StrokeCap.Round))
                    drawArc(
                        color = if (completed) ConceptGold else accent,
                        startAngle = -90f,
                        sweepAngle = 360f * timer.progress,
                        useCenter = false,
                        topLeft = Offset(stroke, stroke),
                        size = Size(
                            size.width - stroke * 2, size.height - stroke * 2),
                        style = Stroke(width = stroke, cap = StrokeCap.Round))
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(timer.label, color = ConceptText, fontSize = 20.sp,
                        fontWeight = FontWeight.Black)
                    Text(
                        if (completed) "done ✓" else "focus",
                        color = ConceptMuted, fontSize = 10.sp)
                }
            }
            Column(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("📚 Study sesh", color = ConceptText, fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = showcaseFontFamily())
                Text(
                    if (completed) "Timer finished. Reset or start " +
                        "another round."
                    else "One focused block. Bud keeps the ring; " +
                        "you keep the streak.",
                    color = ConceptMuted, fontSize = 12.sp, lineHeight = 16.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(5, 15, 25, 45).forEach { minutes ->
                        FilterChip(
                            selected = total == minutes * 60,
                            onClick = {
                                val next = timer.withDuration(minutes)
                                total = next.totalSeconds
                                remaining = next.remainingSeconds
                                running = false
                                completed = false
                                persistPomodoro()
                                onStatus("Focus timer set to $minutes min.")
                            },
                            label = { Text("${minutes}m", fontSize = 11.sp) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            val next = timer.toggled()
                            total = next.totalSeconds
                            remaining = next.remainingSeconds
                            running = next.running
                            completed = next.completed
                            persistPomodoro()
                            onStatus(
                                if (next.running) "▶ Focus timer running."
                                else "⏸ Focus timer paused at ${next.label}.")
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = accent,
                            contentColor = Color(0xFF07130B)),
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Text(
                            when {
                                completed -> "↻ Go again"
                                running -> "⏸ Pause"
                                remaining < total -> "▶ Resume"
                                else -> "▶ Start"
                            },
                            fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                    Surface(
                        color = Color.Transparent,
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(1.dp, GlassBorder),
                        modifier = Modifier.clickable {
                            val next = timer.reset()
                            remaining = next.remainingSeconds
                            running = false
                            completed = false
                            persistPomodoro()
                            onStatus("Focus timer reset to ${next.label}.")
                        }
                    ) {
                        Text("Reset", color = ConceptText, fontSize = 13.sp,
                            modifier = Modifier.padding(
                                horizontal = 16.dp, vertical = 11.dp))
                    }
                }
            }
        }
    }
}

// --- Lounge vinyl / cassette cards -------------------------------------------------

@Composable
internal fun LoungeHomeCards(
    recentTitles: List<String>,
    accent: Color,
    onOpenToolkit: () -> Unit,
    onOpenHistory: () -> Unit,
    onChat: (String) -> Unit
) {
    val transition = rememberInfiniteTransition(label = "vinyl")
    val spin by transition.animateFloat(
        initialValue = 0f, targetValue = 360f,
        animationSpec = infiniteRepeatable(
            tween(9000, easing = LinearEasing), RepeatMode.Restart),
        label = "vinylSpin")
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Surface(
            color = GlassPanel, shape = RoundedCornerShape(24.dp),
            border = BorderStroke(1.dp, GlassBorder),
            modifier = Modifier.fillMaxWidth().depthSurface(24.dp)
                .pressTilt3d().clickable { onOpenToolkit() }
        ) {
            Row(
                Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Canvas(
                    Modifier.size(92.dp).graphicsLayer { rotationZ = spin }
                ) {
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val r = size.minDimension / 2f
                    drawCircle(Color(0xFF101410), r, center)
                    listOf(0.82f, 0.68f, 0.54f).forEach { f ->
                        drawCircle(
                            Color(0xFF2A332A), r * f, center,
                            style = Stroke(width = 1.6f))
                    }
                    drawCircle(accent, r * 0.34f, center)
                    drawCircle(Color(0xFF14261C), r * 0.07f, center)
                    drawCircle(
                        ConceptGold, r * 0.05f,
                        Offset(center.x + r * 0.62f, center.y))
                }
                Column(Modifier.weight(1f)) {
                    Text("🎧 Lounge side A", color = ConceptText,
                        fontSize = 16.sp, fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Serif)
                    Text(
                        "Vibe playlists live in the Toolkit — paste a " +
                            "Spotify or YouTube link per vibe.",
                        color = ConceptMuted, fontSize = 12.sp,
                        lineHeight = 16.sp)
                    Text("Open playlists →", color = accent,
                        fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Surface(
            color = GlassPanel, shape = RoundedCornerShape(24.dp),
            border = BorderStroke(1.dp, GlassBorder),
            modifier = Modifier.fillMaxWidth().depthSurface(24.dp)
                .pressTilt3d().clickable { onOpenHistory() }
        ) {
            Column(
                Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("📼 Recent seshes on tape", color = ConceptText,
                    fontSize = 16.sp, fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Serif)
                // Cassette window with two reels.
                Canvas(Modifier.fillMaxWidth().height(54.dp)) {
                    val reelY = size.height / 2f
                    drawRoundRect(
                        color = Color(0xFF101410),
                        cornerRadius = androidx.compose.ui.geometry
                            .CornerRadius(14f, 14f))
                    listOf(0.30f, 0.70f).forEach { fx ->
                        val c = Offset(size.width * fx, reelY)
                        drawCircle(Color(0xFFF3E6C8), 17f, c)
                        drawCircle(Color(0xFF14261C), 6f, c)
                        for (spoke in 0 until 6) {
                            val a = Math.toRadians(
                                (spoke * 60f + spin).toDouble())
                            drawLine(
                                Color(0xFF14261C), c,
                                Offset(
                                    c.x + cos(a).toFloat() * 15f,
                                    c.y + sin(a).toFloat() * 15f),
                                strokeWidth = 3f, cap = StrokeCap.Round)
                        }
                    }
                    drawLine(
                        accent.copy(alpha = 0.8f),
                        Offset(size.width * 0.30f, reelY - 17f),
                        Offset(size.width * 0.70f, reelY - 17f),
                        strokeWidth = 3f)
                }
                if (recentTitles.isEmpty()) {
                    Text(
                        "No tapes yet — your recent chats will " +
                            "show up here. Tap to open History.",
                        color = ConceptMuted, fontSize = 12.sp)
                } else {
                    recentTitles.take(3).forEach { title ->
                        Text("• $title", color = ConceptText,
                            fontSize = 12.sp, maxLines = 1)
                    }
                    Text("Open History →", color = accent,
                        fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Surface(
            color = accent.copy(alpha = 0.16f),
            shape = RoundedCornerShape(24.dp),
            border = BorderStroke(1.dp, accent.copy(alpha = 0.6f)),
            modifier = Modifier.fillMaxWidth().clickable {
                onChat("Put on a lounge vibe: suggest a mellow " +
                    "playlist direction and a strain pairing for tonight.")
            }
        ) {
            Text(
                "🍸 Ask Bud for tonight's lounge pairing →",
                color = ConceptText, fontSize = 14.sp,
                fontWeight = FontWeight.Bold, fontFamily = FontFamily.Serif,
                modifier = Modifier.padding(16.dp))
        }
    }
}

// --- Mood dot strip + stats tiles -------------------------------------------------

@Composable
internal fun MoodDotStrip(
    strip: List<ShowcaseLogic.MoodDay>,
    accent: Color
) {
    val dayNames = listOf("Su", "Mo", "Tu", "We", "Th", "Fr", "Sa")
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("LAST 7 DAYS · MOOD", color = ConceptMuted, fontSize = 10.sp,
            fontWeight = FontWeight.Bold)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            strip.forEach { day ->
                val weekday = dayNames[
                    (((day.epochDay + 4) % 7 + 7) % 7).toInt()]
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier.size(26.dp).clip(CircleShape)
                            .background(
                                when (day.mood) {
                                    null -> Color.Transparent
                                    1 -> Color(0xFFFF7A66)
                                    2 -> Color(0xFFFF9E4F)
                                    3 -> ConceptGold
                                    4 -> Color(0xFF7CF29A)
                                    else -> Color(0xFFD4FF3A)
                                })
                            .border(
                                1.dp,
                                if (day.mood == null) GlassBorder
                                else Color.Transparent,
                                CircleShape)
                            .semantics {
                                contentDescription = "$weekday mood " +
                                    (day.mood?.let { "$it of 5" }
                                        ?: "no check-in")
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            day.mood?.toString() ?: "–",
                            color = if (day.mood == null) ConceptMuted
                                else Color(0xFF07130B),
                            fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    Text(weekday, color = ConceptMuted, fontSize = 10.sp)
                }
            }
        }
        if (strip.all { it.mood == null }) {
            Text(
                "No check-ins this week yet — tap Check in on the " +
                    "Sesh tab and your dots will light up.",
                color = ConceptMuted, fontSize = 11.sp)
        }
    }
}

@Composable
internal fun StatsTiles(
    stats: List<Pair<String, String>>,
    accent: Color
) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        stats.forEach { (value, label) ->
            Surface(
                color = GlassPanel, shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.dp, GlassBorder),
                modifier = Modifier.width(118.dp).depthSurface(18.dp, elevation = 0.7f)
            ) {
                Column(
                    Modifier.padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(value, color = accent, fontSize = 19.sp,
                        fontWeight = FontWeight.Black, maxLines = 1,
                        fontFamily = showcaseFontFamily())
                    Text(label, color = ConceptMuted, fontSize = 10.sp,
                        textAlign = TextAlign.Center, maxLines = 2)
                }
            }
        }
    }
}
