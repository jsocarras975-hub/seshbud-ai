package com.seshbud.ai

/**
 * 2.4.0 "More 3D" — Ultra wave UI: adaptive-quality guard, shared
 * orbit camera, projected 3D particle field, Bud's lounge home scene
 * with tappable 3D objects, per-tool 3D heroes driven by real tool
 * state, and depth screen transitions. Compose Canvas + graphicsLayer
 * only; no 3D engine, no new dependencies. Palette emerald/gold/
 * cream/amber — no purple, no blue.
 */

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

// --- Adaptive quality ---------------------------------------------------------

/** 0 = full quality, 1 = eased, 2 = light. Never changes the setting. */
internal val adaptiveLevelState = mutableIntStateOf(0)

/** 2.6.0 shader budget override: auto|performance|quality. */
internal val shaderBudgetState = mutableStateOf("auto")

/** Adaptive level after the shader-budget override is applied. */
internal fun effectiveAdaptiveLevel(): Int =
    Wave3Logic.effectiveAdaptiveLevel(
        shaderBudgetState.value, adaptiveLevelState.intValue)

/**
 * Frame-time guard: samples real frame intervals, EMA-smooths them,
 * and steps particle/layer budgets down when frames run long, back up
 * after sustained good frames. Runs only while composed + frames flow
 * (background = no frames = no work).
 */
@Composable
internal fun AdaptiveQualityEffect() {
    LaunchedEffect(Unit) {
        var lastMs = -1L
        var ema = 16f
        var frames = 0
        var goodStreak = 0
        while (true) {
            withFrameMillis { frameMs ->
                if (lastMs >= 0L) {
                    val dt = (frameMs - lastMs).toFloat()
                    // Ignore tab-switch / dialog hitches > 250ms.
                    if (dt in 1f..250f) {
                        ema = ema * 0.92f + dt * 0.08f
                        frames++
                        if (frames >= 45) {
                            frames = 0
                            val (level, streak) = UltraLogic.adaptiveStep(
                                adaptiveLevelState.intValue, goodStreak, ema)
                            adaptiveLevelState.intValue = level
                            goodStreak = streak
                        }
                    }
                }
                lastMs = frameMs
            }
        }
    }
}

/** Effective particle budget right now. */
internal fun ultraParticleCount(): Int =
    Wave3Logic.particleCountWithBudget(
        depthIntensityState.value, adaptiveLevelState.intValue,
        shaderBudgetState.value)

/** True while Bud is busy/listening/speaking (set from MainActivity).
 *  Animation clocks never idle-cap while this is on. */
internal val budActiveState = mutableStateOf(false)

/**
 * 2.5.0: ONE shared animation clock for every particle pass (each
 * pass used to run its own infinite transition). Read inside draw
 * lambdas. Idle-capped when the adaptive guard has stepped down and
 * nobody is interacting/listening (Wave2Logic.idleFrameCapMs);
 * elapsed time still accumulates in real time, so motion speed is
 * unchanged — only the update rate drops.
 */
internal object UltraAnimClock {
    val timeSec = mutableFloatStateOf(0f)
}

@Composable
internal fun UltraAnimClockEffect() {
    LaunchedEffect(Unit) {
        var lastFrameMs = -1L
        var lastAdvanceMs = -1L
        while (true) {
            withFrameMillis { frameMs ->
                val interacting = UltraOrbit.dragging ||
                    (UltraOrbit.lastInteractMs > 0L &&
                        frameMs - UltraOrbit.lastInteractMs < 1_500L)
                val capMs = Wave2Logic.idleFrameCapMs(
                    effectiveAdaptiveLevel(), interacting,
                    budActiveState.value)
                if (lastFrameMs >= 0L &&
                    Wave2Logic.shouldAdvanceClock(
                        lastAdvanceMs, frameMs, capMs)
                ) {
                    val dtSec = ((frameMs - lastAdvanceMs)
                        .coerceIn(0L, 250L)) / 1000f
                    UltraAnimClock.timeSec.floatValue += dtSec
                    lastAdvanceMs = frameMs
                }
                if (lastAdvanceMs < 0L) lastAdvanceMs = frameMs
                lastFrameMs = frameMs
            }
        }
    }
}

// --- Shared orbit camera -------------------------------------------------------

/**
 * One orbit camera shared by the lounge scene and the orb particle
 * field, so dragging Bud and dragging the lounge agree. Read inside
 * draw/graphicsLayer lambdas to avoid recomposition storms.
 */
internal object UltraOrbit {
    val yaw = mutableFloatStateOf(0f)
    val pitch = mutableFloatStateOf(0f)
    var velYaw = 0f
    var velPitch = 0f
    var dragging = false
    // 2.4.1: ONE clock domain. withFrameMillis reports uptime
    // millis, so lastInteractMs is uptime millis too — it used to be
    // epoch millis, which made the idle gap permanently negative
    // and idle spring-back never fired.
    var lastInteractMs = 0L

    fun nowMs(): Long = android.os.SystemClock.uptimeMillis()

    fun touch() { lastInteractMs = nowMs() }

    fun reset() {
        yaw.floatValue = 0f; pitch.floatValue = 0f
        velYaw = 0f; velPitch = 0f
        touch()
    }
}

/** Inertia + idle spring-back driver. Call once where the lounge is. */
@Composable
internal fun UltraOrbitEffect() {
    LaunchedEffect(Unit) {
        var lastMs = -1L
        while (true) {
            withFrameMillis { frameMs ->
                if (lastMs >= 0L && !UltraOrbit.dragging) {
                    val dt = ((frameMs - lastMs).coerceIn(0L, 64L)) / 1000f
                    if (dt > 0f) {
                        if (UltraOrbit.velYaw != 0f || UltraOrbit.velPitch != 0f) {
                            UltraOrbit.yaw.floatValue = UltraLogic.clampYaw(
                                UltraOrbit.yaw.floatValue + UltraOrbit.velYaw * dt)
                            UltraOrbit.pitch.floatValue = UltraLogic.clampPitch(
                                UltraOrbit.pitch.floatValue + UltraOrbit.velPitch * dt)
                            UltraOrbit.velYaw =
                                UltraLogic.decayVelocity(UltraOrbit.velYaw, dt)
                            UltraOrbit.velPitch =
                                UltraLogic.decayVelocity(UltraOrbit.velPitch, dt)
                        } else if (Hotfix241.shouldOrbitSpringBack(
                                frameMs, UltraOrbit.lastInteractMs,
                                UltraOrbit.dragging,
                                UltraOrbit.velYaw, UltraOrbit.velPitch,
                                UltraOrbit.yaw.floatValue,
                                UltraOrbit.pitch.floatValue)) {
                            UltraOrbit.yaw.floatValue =
                                UltraLogic.springToZero(UltraOrbit.yaw.floatValue, dt)
                            UltraOrbit.pitch.floatValue =
                                UltraLogic.springToZero(UltraOrbit.pitch.floatValue, dt)
                        }
                    }
                }
                lastMs = frameMs
            }
        }
    }
}

// --- Projected particle field ---------------------------------------------------

/**
 * True projected 3D trichome/leaf field around Bud. [front] selects
 * points nearer than the art (drawn over it, occluding) vs behind it.
 * Slow idle spin + orbit camera + phone tilt.
 */
@Composable
internal fun ParticleFieldCanvas(
    accent: Color,
    front: Boolean,
    modifier: Modifier = Modifier,
    spinSpeed: Float = 0.05f,
    // 2.5.0: consolidated passes carry a larger count (see
    // Wave2Logic.particlePlan) so density holds with fewer passes.
    countOverride: Int? = null
) {
    val count = countOverride ?: ultraParticleCount()
    val points = remember(count) { UltraLogic.particleField(count) }
    Canvas(modifier) {
        val motion = depthMotionScale()
        if (motion <= 0f) return@Canvas
        // Shared idle-capped clock, read in the draw phase.
        val spin = UltraAnimClock.timeSec.floatValue *
            spinSpeed.coerceAtLeast(0.01f) * (Math.PI * 2).toFloat()
        val yaw = UltraOrbit.yaw.floatValue + spin +
            DepthTilt.totalX() * 0.35f * motion
        val pitch = UltraOrbit.pitch.floatValue +
            DepthTilt.totalY() * 0.22f * motion
        val cx = size.width / 2f
        val cy = size.height / 2f
        val radius = size.minDimension * 0.46f
        val order = UltraLogic.depthSortOrder(points, yaw, pitch)
        for (i in order) {
            val p = UltraLogic.project(points[i], yaw, pitch)
            val isFront = p.depth >= 0f
            if (isFront != front) continue
            val x = cx + p.x * radius
            val y = cy + p.y * radius
            val base = if (i % 5 == 0) 5.2f else 2.6f // every 5th = leaf
            val r = base * p.scale * (size.minDimension / 300f).coerceIn(0.6f, 1.4f)
            val color = when (i % 4) {
                0 -> ConceptGold; 1 -> LeafGreen
                2 -> AmberHaze; else -> accent
            }
            if (i % 5 == 0) {
                // Small leaf: rotated ellipse with a center vein.
                rotate(degrees = (i * 37 % 70 - 35).toFloat(),
                    pivot = Offset(x, y)) {
                    drawOval(
                        color = color.copy(alpha = 0.85f * p.alpha),
                        topLeft = Offset(x - r * 0.55f, y - r * 1.5f),
                        size = Size(r * 1.1f, r * 3f))
                    drawLine(
                        color = Color(0xFF141A15).copy(alpha = 0.35f * p.alpha),
                        start = Offset(x, y - r * 1.4f),
                        end = Offset(x, y + r * 1.4f), strokeWidth = 1f)
                }
            } else {
                drawCircle(
                    color = color.copy(alpha = 0.28f * p.alpha),
                    radius = r * 2.1f, center = Offset(x, y))
                drawCircle(
                    color = color.copy(alpha = 0.95f * p.alpha),
                    radius = r, center = Offset(x, y))
            }
        }
    }
}

// --- Depth screen transition ------------------------------------------------------

/**
 * Depth-enter for a screen surface: incoming screen rotates/scales/
 * rises into place. Keyed by [screenKey]; Off = flat fade. Input is
 * never blocked — pure graphicsLayer transform.
 */
@Composable
internal fun DepthEnterBox(
    screenKey: String,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val progress = remember(screenKey) { Animatable(0f) }
    LaunchedEffect(screenKey) {
        progress.snapTo(0f)
        progress.animateTo(1f, tween(320))
    }
    Box(
        modifier.graphicsLayer {
            val t = UltraLogic.transitionTransform(
                progress.value, incoming = true, depthMotionScale())
            alpha = t.alpha
            rotationY = t.rotationYDeg
            scaleX = t.scale; scaleY = t.scale
            translationX = t.translationXFrac * size.width
            cameraDistance = 15f * density
        }
    ) { content() }
}

/** Chat message depth entry transform for an appearance progress. */
internal fun Modifier.messageDepthEntry(progress: Float): Modifier =
    this.graphicsLayer {
        val t = UltraLogic.messageEntry(progress, depthMotionScale())
        alpha = t.alpha
        scaleX = t.scale; scaleY = t.scale
        rotationX = (1f - progress.coerceIn(0f, 1f)) * 7f *
            depthMotionScale().coerceIn(0f, 1.4f)
        translationY = (1f - progress.coerceIn(0f, 1f)) * 26f
        cameraDistance = 15f * density
        shadowElevation = 10f * progress.coerceIn(0f, 1f)
        shape = RoundedCornerShape(20.dp)
    }

// --- Bud's lounge home scene -------------------------------------------------------

/**
 * The Home hero as a perspective lounge: floor plane + rug, back-wall
 * glow per theme, Bud on a pedestal center stage, orbiting particles,
 * and tappable labeled 3D objects that are real entry points.
 * Drag orbits the camera (inertia, idle spring-back, double-tap
 * reset); phone tilt adds parallax. Off = static scene, objects
 * still tappable.
 */
@Composable
internal fun BudLoungeScene(
    accent: Color,
    busy: Boolean,
    listening: Boolean,
    speaking: Boolean,
    expression: String,
    onOrbTap: () -> Unit,
    onObject: (UltraLogic.LoungeObject) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = paletteState.value
    val motion = depthMotionScale()
    UltraOrbitEffect()
    BoxWithConstraints(
        modifier.fillMaxWidth().height(308.dp)
            .clip(RoundedCornerShape(28.dp))
            .depthSurface(28.dp, elevation = 1.3f)
            .background(
                Brush.verticalGradient(
                    listOf(palette.sheet, palette.bg)))
            .border(1.dp, GlassBorder, RoundedCornerShape(28.dp))
            .semantics {
                contentDescription = "Bud's lounge. Drag to look around, " +
                    "double-tap to reset the view. Tap the stash jar, " +
                    "toolkit, vinyl, easel or sesh clock to open them."
            }
    ) {
        val sceneW = maxWidth
        val sceneH = maxHeight
        // Scene backdrop: wall, glow, floor perspective, rug, theme props.
        Canvas(Modifier.fillMaxSize()) {
            val yaw = UltraOrbit.yaw.floatValue +
                DepthTilt.totalX() * 0.30f * motion
            val pitch = UltraOrbit.pitch.floatValue +
                DepthTilt.totalY() * 0.18f * motion
            val w = size.width; val h = size.height
            val horizon = h * (0.60f + pitch * 0.10f)
            val vanishX = w * (0.5f - yaw * 0.22f)
            val tokens = DepthLogic.depthTokens(palette.themeId)
            // Back-wall glow behind Bud.
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        accent.copy(alpha = if (palette.isLight) 0.30f else 0.42f),
                        Color.Transparent),
                    center = Offset(vanishX, horizon - h * 0.26f),
                    radius = w * 0.52f),
                radius = w * 0.52f,
                center = Offset(vanishX, horizon - h * 0.26f))
            // Theme props on the back wall.
            when (palette.themeId) {
                "daylight" -> { // sunroom sun + rays
                    val sun = Offset(w * 0.82f - yaw * w * 0.05f, h * 0.20f)
                    drawCircle(Color(0xFFC9A227).copy(alpha = 0.85f),
                        radius = w * 0.055f, center = sun)
                    drawCircle(Color(0xFFC9A227).copy(alpha = 0.25f),
                        radius = w * 0.10f, center = sun)
                    for (i in 0 until 8) {
                        val a = i * (Math.PI / 4).toFloat()
                        drawLine(
                            Color(0xFFC9A227).copy(alpha = 0.55f),
                            Offset(sun.x + cos(a) * w * 0.07f,
                                sun.y + sin(a) * w * 0.07f),
                            Offset(sun.x + cos(a) * w * 0.105f,
                                sun.y + sin(a) * w * 0.105f),
                            strokeWidth = 3f)
                    }
                }
                "lounge" -> { // vinyl wall + warm lamp glow
                    for (i in 0 until 3) {
                        val c = Offset(
                            w * (0.16f + i * 0.13f) - yaw * w * 0.04f,
                            h * 0.18f)
                        drawCircle(Color(0xFF1E241B), radius = w * 0.045f,
                            center = c)
                        drawCircle(ConceptGold.copy(alpha = 0.8f),
                            radius = w * 0.016f, center = c)
                    }
                    drawCircle(
                        brush = Brush.radialGradient(
                            listOf(Color(0xFFB08D3E).copy(alpha = 0.5f),
                                Color.Transparent),
                            center = Offset(w * 0.88f, h * 0.34f),
                            radius = w * 0.20f),
                        radius = w * 0.20f,
                        center = Offset(w * 0.88f, h * 0.34f))
                }
                "study" -> { // desk-lamp cone
                    val lamp = Offset(w * 0.84f - yaw * w * 0.04f, h * 0.16f)
                    val cone = Path().apply {
                        moveTo(lamp.x, lamp.y)
                        lineTo(lamp.x - w * 0.16f, horizon)
                        lineTo(lamp.x + w * 0.10f, horizon)
                        close()
                    }
                    drawPath(cone, Color(0xFFC9A227).copy(alpha = 0.13f))
                    drawCircle(Color(0xFFC9A227).copy(alpha = 0.9f),
                        radius = w * 0.02f, center = lamp)
                }
                else -> { // midnight greenhouse arches
                    for (i in -2..2) {
                        val x = vanishX + i * w * 0.20f
                        drawArc(
                            color = LeafGreen.copy(alpha = 0.30f),
                            startAngle = 180f, sweepAngle = 180f,
                            useCenter = false,
                            topLeft = Offset(x - w * 0.10f, h * 0.10f),
                            size = Size(w * 0.20f, horizon),
                            style = Stroke(width = 2.5f))
                    }
                }
            }
            // Floor plane.
            val floor = Path().apply {
                moveTo(0f, horizon); lineTo(w, horizon)
                lineTo(w, h); lineTo(0f, h); close()
            }
            drawPath(floor, Brush.verticalGradient(
                listOf(
                    Color(tokens.shadow).copy(
                        alpha = if (palette.isLight) 0.10f else 0.45f),
                    Color(tokens.shadow).copy(
                        alpha = if (palette.isLight) 0.22f else 0.75f)),
                startY = horizon, endY = h))
            // Perspective floor grid converging to the vanishing point.
            val gridColor = accent.copy(alpha = if (palette.isLight) 0.28f else 0.35f)
            for (i in -5..5) {
                drawLine(gridColor,
                    Offset(vanishX + i * w * 0.055f, horizon),
                    Offset(vanishX + i * w * 0.24f, h),
                    strokeWidth = 1.6f)
            }
            for (row in 1..4) {
                val t = row / 4f
                val y = horizon + (h - horizon) * t * t
                drawLine(gridColor, Offset(0f, y), Offset(w, y),
                    strokeWidth = 1.4f)
            }
            // Rug ellipse under the pedestal.
            drawOval(
                brush = Brush.radialGradient(
                    listOf(accent.copy(alpha = 0.30f), Color.Transparent),
                    center = Offset(vanishX, h * 0.88f), radius = w * 0.34f),
                topLeft = Offset(vanishX - w * 0.34f, h * 0.80f),
                size = Size(w * 0.68f, h * 0.17f))
            // Pedestal: trapezoid + top ellipse.
            val pedTopY = h * 0.80f
            val ped = Path().apply {
                moveTo(vanishX - w * 0.13f, pedTopY)
                lineTo(vanishX + w * 0.13f, pedTopY)
                lineTo(vanishX + w * 0.17f, h * 0.94f)
                lineTo(vanishX - w * 0.17f, h * 0.94f)
                close()
            }
            drawPath(ped, Brush.verticalGradient(
                listOf(palette.sheet, Color(tokens.shadow)
                    .copy(alpha = if (palette.isLight) 0.35f else 0.8f)),
                startY = pedTopY, endY = h * 0.94f))
            drawOval(
                color = accent.copy(alpha = 0.35f),
                topLeft = Offset(vanishX - w * 0.13f, pedTopY - h * 0.018f),
                size = Size(w * 0.26f, h * 0.036f))
        }
        // Drag-orbit layer (behind objects/orb so taps win).
        if (motion > 0f) {
            // 2.4.1: tap + drag detectors run concurrently in ONE
            // pointerInput; chained pointerInputs let the drag
            // detector swallow the double-tap reset.
            Box(
                Modifier.fillMaxSize()
                    .pointerInput(Unit) {
                        kotlinx.coroutines.coroutineScope {
                            launch {
                                detectTapGestures(onDoubleTap = {
                                    UltraOrbit.reset()
                                })
                            }
                            launch {
                                detectDragGestures(
                                    onDragStart = {
                                        UltraOrbit.dragging = true
                                        UltraOrbit.velYaw = 0f
                                        UltraOrbit.velPitch = 0f
                                        UltraOrbit.touch()
                                    },
                                    onDragEnd = {
                                        UltraOrbit.dragging = false
                                        UltraOrbit.touch()
                                    },
                                    onDragCancel = {
                                        UltraOrbit.dragging = false
                                        UltraOrbit.touch()
                                    }
                                ) { change, drag ->
                                    change.consume()
                                    val dYaw = UltraLogic.dragToYaw(
                                        drag.x, size.width.toFloat(), motion)
                                    val dPitch = UltraLogic.dragToPitch(
                                        drag.y, size.height.toFloat(), motion)
                                    UltraOrbit.yaw.floatValue =
                                        UltraLogic.clampYaw(
                                            UltraOrbit.yaw.floatValue + dYaw)
                                    UltraOrbit.pitch.floatValue =
                                        UltraLogic.clampPitch(
                                            UltraOrbit.pitch.floatValue - dPitch)
                                    // Velocity for inertia (rad/sec approx).
                                    UltraOrbit.velYaw = dYaw * 14f
                                    UltraOrbit.velPitch = -dPitch * 14f
                                    UltraOrbit.touch()
                                }
                            }
                        }
                    }
            )
        }
        // 2.5.0: back particles, Bud, front particles — ONE pair of
        // passes at double count replaces the old lounge pair + orb
        // pair (same drawn density, half the passes).
        val particlePlan = Wave2Logic.particlePlan(
            depthIntensityState.value, effectiveAdaptiveLevel(),
            inLounge = true)
        ParticleFieldCanvas(accent, front = false,
            modifier = Modifier.fillMaxSize(),
            countOverride = particlePlan.loungeCountPerPass)
        Box(
            Modifier.align(Alignment.Center)
                .offset(y = (-26).dp)
                .graphicsLayer {
                    translationX = -UltraOrbit.yaw.floatValue * 26f * motion
                    translationY = UltraOrbit.pitch.floatValue * 14f * motion
                }
        ) {
            BudOrb(138.dp, accent, active = busy, listening = listening,
                speaking = speaking, expression = expression,
                onTap = onOrbTap, showParticles = false)
        }
        ParticleFieldCanvas(accent, front = true,
            modifier = Modifier.fillMaxSize(),
            countOverride = particlePlan.loungeCountPerPass)
        // Tappable 3D objects, placed by camera projection.
        // 2.5.0: orbit/tilt state is read inside the offset and
        // graphicsLayer lambdas (layout/draw phase), not during
        // composition, so orbiting no longer recomposes the lounge.
        UltraLogic.loungeObjects.sortedBy { it.sceneZ }
            .forEach { obj ->
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .offset {
                        val yawNow = UltraOrbit.yaw.floatValue +
                            DepthTilt.totalX() * 0.30f * motion
                        val pitchNow = UltraOrbit.pitch.floatValue +
                            DepthTilt.totalY() * 0.18f * motion
                        val placed = UltraLogic.loungePlacement(
                            obj, yawNow, pitchNow)
                        val xFrac = (0.5f + placed.x * 0.40f)
                            .coerceIn(0.10f, 0.90f)
                        val yFrac = (0.70f +
                            (obj.sceneZ + 1f) / 2f * 0.20f +
                            placed.y * 0.04f).coerceIn(0.52f, 0.92f)
                        IntOffset(
                            x = (sceneW.toPx() * xFrac -
                                34.dp.toPx()).roundToInt(),
                            y = (sceneH.toPx() * yFrac -
                                52.dp.toPx()).roundToInt())
                    }
                    .width(68.dp)
                    .graphicsLayer {
                        val yawNow = UltraOrbit.yaw.floatValue +
                            DepthTilt.totalX() * 0.30f * motion
                        val pitchNow = UltraOrbit.pitch.floatValue +
                            DepthTilt.totalY() * 0.18f * motion
                        val placed = UltraLogic.loungePlacement(
                            obj, yawNow, pitchNow)
                        val objScale = (0.78f + 0.30f * placed.scale -
                            0.30f).coerceIn(0.72f, 1.12f)
                        scaleX = objScale; scaleY = objScale
                        alpha = (0.55f + 0.45f * placed.alpha)
                            .coerceIn(0f, 1f)
                    }
                    .semantics {
                        contentDescription = "${obj.label}. ${obj.hint}"
                    }
                    .clickable { onObject(obj) }
                    .padding(vertical = 4.dp)
            ) {
                LoungeObjectIcon(obj.id, accent, Modifier.size(46.dp))
                Surface(
                    color = palette.sheet.copy(alpha = 0.88f),
                    shape = RoundedCornerShape(999.dp),
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp, GlassBorder)
                ) {
                    Text(obj.label, color = ConceptText, fontSize = 9.sp,
                        fontWeight = FontWeight.Bold, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(
                            horizontal = 7.dp, vertical = 2.dp))
                }
            }
        }
    }
}

/** Drawn vector icons for lounge objects (no emoji color smuggling). */
@Composable
internal fun LoungeObjectIcon(id: String, accent: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width; val h = size.height
        val cx = w / 2f
        // Contact shadow.
        drawOval(Color.Black.copy(alpha = 0.30f),
            topLeft = Offset(cx - w * 0.34f, h * 0.86f),
            size = Size(w * 0.68f, h * 0.12f))
        when (id) {
            "stash-jar" -> {
                drawRoundRect(accent.copy(alpha = 0.30f),
                    topLeft = Offset(cx - w * 0.26f, h * 0.30f),
                    size = Size(w * 0.52f, h * 0.58f),
                    cornerRadius = CornerRadius(w * 0.10f, w * 0.10f))
                drawRoundRect(ConceptGold,
                    topLeft = Offset(cx - w * 0.30f, h * 0.16f),
                    size = Size(w * 0.60f, h * 0.16f),
                    cornerRadius = CornerRadius(w * 0.06f, w * 0.06f))
                // Buds inside the jar.
                listOf(-0.12f to 0.62f, 0.10f to 0.52f, 0f to 0.74f)
                    .forEach { (dx, dy) ->
                        drawCircle(BudGreen, radius = w * 0.11f,
                            center = Offset(cx + dx * w, dy * h))
                        drawCircle(LeafGreen.copy(alpha = 0.8f),
                            radius = w * 0.05f,
                            center = Offset(cx + dx * w - w * 0.03f,
                                dy * h - h * 0.04f))
                    }
                drawLine(Color.White.copy(alpha = 0.55f),
                    Offset(cx - w * 0.17f, h * 0.38f),
                    Offset(cx - w * 0.17f, h * 0.78f), strokeWidth = 3f)
            }
            "toolkit-box" -> {
                val body = Path().apply {
                    moveTo(cx - w * 0.34f, h * 0.42f)
                    lineTo(cx + w * 0.34f, h * 0.42f)
                    lineTo(cx + w * 0.28f, h * 0.88f)
                    lineTo(cx - w * 0.28f, h * 0.88f); close()
                }
                drawPath(body, Color(0xFFC23B2E))
                drawRoundRect(Color(0xFF8F2A20),
                    topLeft = Offset(cx - w * 0.36f, h * 0.34f),
                    size = Size(w * 0.72f, h * 0.14f),
                    cornerRadius = CornerRadius(w * 0.05f, w * 0.05f))
                drawArc(ConceptGold, startAngle = 180f, sweepAngle = 180f,
                    useCenter = false,
                    topLeft = Offset(cx - w * 0.18f, h * 0.10f),
                    size = Size(w * 0.36f, h * 0.34f),
                    style = Stroke(width = w * 0.07f))
                drawRoundRect(ConceptGold,
                    topLeft = Offset(cx - w * 0.09f, h * 0.52f),
                    size = Size(w * 0.18f, h * 0.16f),
                    cornerRadius = CornerRadius(w * 0.03f, w * 0.03f))
            }
            "vinyl" -> {
                drawCircle(Color(0xFF1E241B), radius = w * 0.36f,
                    center = Offset(cx, h * 0.52f))
                for (r in listOf(0.30f, 0.24f, 0.18f)) {
                    drawCircle(Color.White.copy(alpha = 0.16f),
                        radius = w * r, center = Offset(cx, h * 0.52f),
                        style = Stroke(width = 1.6f))
                }
                drawCircle(ConceptGold, radius = w * 0.11f,
                    center = Offset(cx, h * 0.52f))
                drawCircle(Color(0xFF1E241B), radius = w * 0.03f,
                    center = Offset(cx, h * 0.52f))
                drawArc(Color.White.copy(alpha = 0.35f),
                    startAngle = -140f, sweepAngle = 70f, useCenter = false,
                    topLeft = Offset(cx - w * 0.33f, h * 0.52f - w * 0.33f),
                    size = Size(w * 0.66f, w * 0.66f),
                    style = Stroke(width = 4f))
            }
            "easel" -> {
                drawLine(Color(0xFF8A5A2B),
                    Offset(cx - w * 0.26f, h * 0.92f),
                    Offset(cx, h * 0.10f), strokeWidth = w * 0.07f)
                drawLine(Color(0xFF8A5A2B),
                    Offset(cx + w * 0.26f, h * 0.92f),
                    Offset(cx, h * 0.10f), strokeWidth = w * 0.07f)
                drawRoundRect(Color(0xFFFFF8E8),
                    topLeft = Offset(cx - w * 0.30f, h * 0.18f),
                    size = Size(w * 0.60f, h * 0.52f),
                    cornerRadius = CornerRadius(w * 0.04f, w * 0.04f))
                drawCircle(ConceptGold, radius = w * 0.09f,
                    center = Offset(cx + w * 0.13f, h * 0.32f))
                val hill = Path().apply {
                    moveTo(cx - w * 0.30f, h * 0.70f)
                    quadraticBezierTo(cx - w * 0.08f, h * 0.42f,
                        cx + w * 0.06f, h * 0.70f)
                    quadraticBezierTo(cx + w * 0.18f, h * 0.52f,
                        cx + w * 0.30f, h * 0.70f)
                    close()
                }
                drawPath(hill, BudGreen)
                drawRoundRect(Color(0xFF8A5A2B),
                    topLeft = Offset(cx - w * 0.30f, h * 0.18f),
                    size = Size(w * 0.60f, h * 0.52f),
                    cornerRadius = CornerRadius(w * 0.04f, w * 0.04f),
                    style = Stroke(width = w * 0.05f))
            }
            else -> { // sesh-clock
                drawCircle(Color(0xFFFFF8E8), radius = w * 0.34f,
                    center = Offset(cx, h * 0.52f))
                drawCircle(ConceptGold, radius = w * 0.34f,
                    center = Offset(cx, h * 0.52f),
                    style = Stroke(width = w * 0.07f))
                for (i in 0 until 12) {
                    val a = i * (Math.PI / 6).toFloat()
                    drawLine(Color(0xFF1E241B).copy(alpha = 0.6f),
                        Offset(cx + sin(a) * w * 0.27f,
                            h * 0.52f - cos(a) * w * 0.27f),
                        Offset(cx + sin(a) * w * 0.31f,
                            h * 0.52f - cos(a) * w * 0.31f),
                        strokeWidth = 2f)
                }
                drawLine(Color(0xFF1E241B), Offset(cx, h * 0.52f),
                    Offset(cx + w * 0.10f, h * 0.38f), strokeWidth = w * 0.06f)
                drawLine(BudGreen, Offset(cx, h * 0.52f),
                    Offset(cx - w * 0.16f, h * 0.58f), strokeWidth = w * 0.05f)
                drawCircle(ConceptGold, radius = w * 0.045f,
                    center = Offset(cx, h * 0.52f))
            }
        }
    }
}

// --- Tool heroes -------------------------------------------------------------------

@Composable
private fun HeroShell(
    accent: Color,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier.fillMaxWidth().height(168.dp)
            .clip(RoundedCornerShape(22.dp))
            .depthSurface(22.dp, elevation = 1.1f)
            .background(Brush.verticalGradient(
                listOf(paletteState.value.sheet, paletteState.value.bg)))
            .border(1.dp, GlassBorder, RoundedCornerShape(22.dp)),
        contentAlignment = Alignment.Center
    ) { content() }
}

/** Edible timer: glass jar draining + countdown ring. */
@Composable
internal fun EdibleHero(
    running: Boolean, leftSec: Long, totalSec: Long,
    label: String, accent: Color
) {
    val fill = UltraLogic.timerFill(running, leftSec, totalSec)
    val sweep = UltraLogic.timerRingSweep(running, leftSec, totalSec)
    HeroShell(accent) {
        Canvas(Modifier.size(150.dp)) {
            val cx = size.width / 2f; val cy = size.height / 2f
            val r = size.minDimension * 0.44f
            drawCircle(GlassBorder, radius = r, center = Offset(cx, cy),
                style = Stroke(width = 7f))
            if (running) drawArc(accent, startAngle = -90f,
                sweepAngle = sweep, useCenter = false,
                topLeft = Offset(cx - r, cy - r), size = Size(r * 2, r * 2),
                style = Stroke(width = 7f,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round))
            // Jar body + lid.
            val jarW = r * 0.92f; val jarH = r * 1.24f
            val jarTop = cy - jarH / 2f + r * 0.10f
            drawRoundRect(accent.copy(alpha = 0.22f),
                topLeft = Offset(cx - jarW / 2f, jarTop),
                size = Size(jarW, jarH),
                cornerRadius = CornerRadius(r * 0.16f, r * 0.16f))
            // Fill level (gummies) drains with the wait.
            val fillH = jarH * fill
            drawRoundRect(
                Brush.verticalGradient(
                    listOf(AmberHaze, PistilOrange),
                    startY = jarTop + jarH - fillH, endY = jarTop + jarH),
                topLeft = Offset(cx - jarW / 2f + 4f, jarTop + jarH - fillH),
                size = Size(jarW - 8f, fillH),
                cornerRadius = CornerRadius(r * 0.13f, r * 0.13f))
            drawRoundRect(ConceptGold,
                topLeft = Offset(cx - jarW * 0.56f, jarTop - r * 0.20f),
                size = Size(jarW * 1.12f, r * 0.22f),
                cornerRadius = CornerRadius(r * 0.07f, r * 0.07f))
            drawLine(Color.White.copy(alpha = 0.5f),
                Offset(cx - jarW * 0.32f, jarTop + r * 0.14f),
                Offset(cx - jarW * 0.32f, jarTop + jarH - r * 0.14f),
                strokeWidth = 4f)
        }
        Text(label, color = ConceptText, fontSize = 15.sp,
            fontWeight = FontWeight.Black,
            modifier = Modifier.align(Alignment.BottomCenter)
                .padding(bottom = 8.dp))
    }
}

/** Munchie roulette: real spinning wheel, segments = real options. */
@Composable
internal fun RouletteWheel(
    options: List<String>,
    rotationDeg: Float,
    accent: Color,
    modifier: Modifier = Modifier
) {
    val segmentColors = listOf(
        BudGreen, ConceptGold, PistilOrange, LeafGreen,
        AmberHaze, Color(0xFFA85B3F), Color(0xFF14532D),
        Color(0xFF8F6B2F))
    Box(modifier.size(196.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val cx = size.width / 2f; val cy = size.height / 2f
            val r = size.minDimension * 0.46f
            // Shadow + rim.
            drawCircle(Color.Black.copy(alpha = 0.35f), radius = r,
                center = Offset(cx, cy + 8f))
            val count = options.size.coerceAtLeast(1)
            val seg = 360f / count
            for (i in 0 until count) {
                drawArc(
                    color = segmentColors[i % segmentColors.size],
                    startAngle = -90f + rotationDeg + i * seg,
                    sweepAngle = seg - 1.5f, useCenter = true,
                    topLeft = Offset(cx - r, cy - r),
                    size = Size(r * 2, r * 2))
            }
            // Segment labels along each wedge.
            val paint = android.graphics.Paint().apply {
                isAntiAlias = true
                color = android.graphics.Color.rgb(20, 26, 21)
                textSize = (r * 0.115f).coerceIn(17f, 30f)
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                textAlign = android.graphics.Paint.Align.CENTER
            }
            for (i in 0 until count) {
                val mid = Math.toRadians(
                    (-90f + rotationDeg + (i + 0.5f) * seg).toDouble())
                val label = options.getOrElse(i) { "" }
                    .replace(Regex("[^\\p{L}\\p{N} ]"), "").trim()
                    .take(12)
                if (label.isBlank()) continue
                val lx = cx + cos(mid).toFloat() * r * 0.68f
                val ly = cy + sin(mid).toFloat() * r * 0.68f
                drawContext.canvas.nativeCanvas.save()
                drawContext.canvas.nativeCanvas.rotate(
                    (Math.toDegrees(mid) + 90).toFloat(), lx, ly)
                drawContext.canvas.nativeCanvas.drawText(label, lx, ly, paint)
                drawContext.canvas.nativeCanvas.restore()
            }
            drawCircle(Color(0xFF1E241B), radius = r * 0.20f,
                center = Offset(cx, cy))
            drawCircle(ConceptGold, radius = r * 0.20f,
                center = Offset(cx, cy), style = Stroke(width = 4f))
            drawCircle(ConceptGold, radius = r * 0.07f,
                center = Offset(cx, cy))
            // Pointer at top.
            val pointer = Path().apply {
                moveTo(cx - r * 0.10f, cy - r - 4f)
                lineTo(cx + r * 0.10f, cy - r - 4f)
                lineTo(cx, cy - r * 0.80f)
                close()
            }
            drawPath(pointer, Color(0xFFA85B3F))
        }
    }
}

/** Box breathing sphere driven by the real phase. */
@Composable
internal fun BreathHero(
    breathing: Boolean, phaseIdx: Int, phaseLabel: String,
    cycles: Int, accent: Color
) {
    // Phase progress from a 4s clock synced loosely to phase changes.
    var phaseStart by remember(phaseIdx, breathing) {
        mutableLongStateOf(System.currentTimeMillis()) }
    var progress by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(breathing, phaseIdx) {
        phaseStart = System.currentTimeMillis()
        while (breathing) {
            withFrameMillis {
                progress = ((System.currentTimeMillis() - phaseStart) / 4000f)
                    .coerceIn(0f, 1f)
            }
        }
        progress = 0f
    }
    val scale = UltraLogic.breathHeroScale(breathing, phaseIdx, progress)
    HeroShell(accent) {
        Canvas(Modifier.size(150.dp)) {
            val cx = size.width / 2f; val cy = size.height / 2f
            val baseR = size.minDimension * 0.30f
            drawOval(Color.Black.copy(alpha = 0.30f),
                topLeft = Offset(cx - baseR * scale, cy + baseR * 1.05f),
                size = Size(baseR * 2 * scale, baseR * 0.32f))
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(accent.copy(alpha = 0.95f),
                        accent.copy(alpha = 0.45f), Color.Transparent),
                    center = Offset(cx - baseR * 0.3f, cy - baseR * 0.3f),
                    radius = baseR * scale * 1.5f),
                radius = baseR * scale, center = Offset(cx, cy))
            drawCircle(Color.White.copy(alpha = 0.5f),
                radius = baseR * scale * 0.22f,
                center = Offset(cx - baseR * scale * 0.38f,
                    cy - baseR * scale * 0.42f))
            // Orbit ring tilts as the sphere breathes.
            drawOval(accent.copy(alpha = 0.55f),
                topLeft = Offset(cx - baseR * scale * 1.35f,
                    cy - baseR * scale * 0.42f),
                size = Size(baseR * scale * 2.7f, baseR * scale * 0.84f),
                style = Stroke(width = 3f))
        }
        Column(
            Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(phaseLabel, color = ConceptText, fontSize = 14.sp,
                fontWeight = FontWeight.Bold)
            Text("Cycles: $cycles", color = ConceptMuted, fontSize = 11.sp)
        }
    }
}

/** Wind-down moon/lamp dimming with remaining time. */
@Composable
internal fun WindDownHero(
    running: Boolean, progress: Float, label: String, accent: Color
) {
    val dim = if (running) UltraLogic.windDownDim(progress) else 1f
    HeroShell(accent) {
        Canvas(Modifier.size(150.dp)) {
            val cx = size.width / 2f; val cy = size.height * 0.46f
            val r = size.minDimension * 0.30f
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(ConceptGold.copy(alpha = 0.55f * dim),
                        Color.Transparent),
                    center = Offset(cx, cy), radius = r * 2.1f),
                radius = r * 2.1f, center = Offset(cx, cy))
            // Crescent moon: gold disc minus offset disc.
            drawCircle(ConceptGold.copy(alpha = 0.35f + 0.65f * dim),
                radius = r, center = Offset(cx, cy))
            drawCircle(paletteState.value.sheet,
                radius = r * 0.86f,
                center = Offset(cx + r * 0.42f, cy - r * 0.22f))
            // Stars fade IN as the lamp dims.
            val starAlpha = (1f - dim).coerceIn(0.15f, 1f)
            listOf(0.18f to 0.20f, 0.82f to 0.16f, 0.70f to 0.38f,
                0.26f to 0.42f).forEach { (fx, fy) ->
                drawCircle(Color(0xFFFFF8E8).copy(alpha = starAlpha),
                    radius = 3.2f,
                    center = Offset(size.width * fx, size.height * fy))
            }
        }
        Text(label, color = ConceptText, fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.BottomCenter)
                .padding(bottom = 8.dp))
    }
}

/** Vibe playlists vinyl: spins faster when a playlist is saved. */
@Composable
internal fun VinylHero(
    hasSavedPlaylist: Boolean, vibeName: String, accent: Color
) {
    var rotation by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(hasSavedPlaylist) {
        var lastMs = -1L
        while (true) {
            withFrameMillis { frameMs ->
                if (lastMs >= 0L) {
                    val dt = ((frameMs - lastMs).coerceIn(0L, 64L)) / 1000f
                    rotation = (rotation + UltraLogic.vinylSpeedDegPerSec(
                        hasSavedPlaylist, depthMotionScale()) * dt) % 360f
                }
                lastMs = frameMs
            }
        }
    }
    HeroShell(accent) {
        Canvas(Modifier.size(150.dp)) {
            val cx = size.width * 0.44f; val cy = size.height / 2f
            val r = size.minDimension * 0.42f
            drawOval(Color.Black.copy(alpha = 0.32f),
                topLeft = Offset(cx - r, cy + r * 0.88f),
                size = Size(r * 2, r * 0.24f))
            drawCircle(Color(0xFF1E241B), radius = r, center = Offset(cx, cy))
            for (ring in listOf(0.86f, 0.72f, 0.58f, 0.44f)) {
                drawCircle(Color.White.copy(alpha = 0.14f),
                    radius = r * ring, center = Offset(cx, cy),
                    style = Stroke(width = 1.6f))
            }
            // Rotating label mark + grooves highlight.
            val a = Math.toRadians(rotation.toDouble())
            drawCircle(accent, radius = r * 0.30f, center = Offset(cx, cy))
            drawCircle(Color(0xFF1E241B), radius = r * 0.07f,
                center = Offset(cx, cy))
            drawCircle(Color.White.copy(alpha = 0.9f), radius = r * 0.055f,
                center = Offset(cx + cos(a).toFloat() * r * 0.20f,
                    cy + sin(a).toFloat() * r * 0.20f))
            drawArc(Color.White.copy(alpha = 0.30f),
                startAngle = -150f, sweepAngle = 65f, useCenter = false,
                topLeft = Offset(cx - r * 0.94f, cy - r * 0.94f),
                size = Size(r * 1.88f, r * 1.88f), style = Stroke(width = 5f))
            // Tonearm.
            val pivot = Offset(size.width * 0.86f, size.height * 0.20f)
            drawCircle(ConceptGold, radius = r * 0.11f, center = pivot)
            drawLine(Color(0xFFB08D3E), pivot,
                Offset(cx + r * 0.52f, cy - r * 0.30f),
                strokeWidth = r * 0.07f)
            drawCircle(Color(0xFF1E241B), radius = r * 0.07f,
                center = Offset(cx + r * 0.52f, cy - r * 0.30f))
        }
        Text(
            if (hasSavedPlaylist) "$vibeName playlist saved — tap Open below"
            else "Save a $vibeName playlist link below",
            color = ConceptText, fontSize = 12.sp,
            fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
            modifier = Modifier.align(Alignment.BottomCenter)
                .padding(bottom = 8.dp, start = 12.dp, end = 12.dp))
    }
}

/** Sesh card 3D flip preview: front design / back details. */
@Composable
internal fun SeshCardFlipHero(
    bitmap: Bitmap?,
    backLines: List<String>,
    accent: Color
) {
    var flipped by remember(bitmap) { mutableStateOf(false) }
    val flip by animateFloatAsState(
        if (flipped) 180f else 0f, tween(560), label = "cardFlip")
    HeroShell(accent) {
        if (bitmap == null) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("🌿", fontSize = 34.sp)
                Text("Make your card below — then tap it to flip it over.",
                    color = ConceptMuted, fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 24.dp))
            }
        } else {
            Box(
                Modifier.size(width = 210.dp, height = 138.dp)
                    .graphicsLayer {
                        rotationY = flip
                        cameraDistance = 14f * density
                        shadowElevation = 18f
                        shape = RoundedCornerShape(16.dp)
                    }
                    .clip(RoundedCornerShape(16.dp))
                    .border(1.dp, ConceptGold.copy(alpha = 0.7f),
                        RoundedCornerShape(16.dp))
                    .clickable { flipped = !flipped }
                    .semantics {
                        contentDescription = if (flipped)
                            "Sesh card back. Tap to flip to the front."
                        else "Sesh card front. Tap to flip to the back."
                    },
                contentAlignment = Alignment.Center
            ) {
                if (flip <= 90f) {
                    Image(bitmap.asImageBitmap(),
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop)
                } else {
                    Column(
                        Modifier.fillMaxSize()
                            .background(Brush.linearGradient(
                                listOf(Color(0xFF1E241B),
                                    Color(0xFF14532D))))
                            .graphicsLayer { rotationY = 180f }
                            .padding(14.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("SESHBUD AI", color = ConceptGold,
                            fontSize = 13.sp, fontWeight = FontWeight.Black)
                        Spacer(Modifier.height(6.dp))
                        backLines.forEach { line ->
                            Text(line, color = Color(0xFFF3EAD3),
                                fontSize = 12.sp, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            Text(if (flipped) "Back — tap to flip" else "Tap card to flip",
                color = ConceptMuted, fontSize = 11.sp,
                modifier = Modifier.align(Alignment.BottomCenter)
                    .padding(bottom = 6.dp))
        }
    }
}

/** Daily art easel that tilts and reveals the generated art. */
@Composable
internal fun EaselHero(bitmap: Bitmap?, busy: Boolean, accent: Color) {
    val reveal by animateFloatAsState(
        if (bitmap != null) 1f else 0f, tween(700), label = "artReveal")
    HeroShell(accent) {
        Box(contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(width = 190.dp, height = 158.dp)) {
                val cx = size.width / 2f
                drawLine(Color(0xFF8A5A2B),
                    Offset(cx - size.width * 0.30f, size.height * 0.98f),
                    Offset(cx, size.height * 0.04f),
                    strokeWidth = size.width * 0.035f)
                drawLine(Color(0xFF8A5A2B),
                    Offset(cx + size.width * 0.30f, size.height * 0.98f),
                    Offset(cx, size.height * 0.04f),
                    strokeWidth = size.width * 0.035f)
                drawLine(Color(0xFF8A5A2B),
                    Offset(cx - size.width * 0.34f, size.height * 0.82f),
                    Offset(cx + size.width * 0.34f, size.height * 0.82f),
                    strokeWidth = size.width * 0.04f)
            }
            Box(
                Modifier.size(width = 168.dp, height = 118.dp)
                    .offset(y = (-12).dp)
                    .graphicsLayer {
                        rotationY = (1f - reveal) * -24f *
                            depthMotionScale().coerceIn(0f, 1.4f) +
                            DepthTilt.totalX() * 5f * depthMotionScale()
                        rotationX = (1f - reveal) * 8f
                        scaleX = 0.92f + 0.08f * reveal
                        scaleY = 0.92f + 0.08f * reveal
                        cameraDistance = 14f * density
                        shadowElevation = 16f
                        shape = RoundedCornerShape(10.dp)
                    }
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFFFFF8E8))
                    .border(3.dp, Color(0xFF8A5A2B), RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                if (bitmap != null) {
                    Image(bitmap.asImageBitmap(),
                        contentDescription = "Daily themed art on the easel",
                        modifier = Modifier.fillMaxSize()
                            .graphicsLayer { alpha = reveal },
                        contentScale = ContentScale.Crop)
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(if (busy) "🎨" else "🌿", fontSize = 30.sp)
                        Text(if (busy) "Painting…" else "Blank canvas",
                            color = Color(0xFF3E5244), fontSize = 12.sp,
                            fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

/** Strain battle arena: two bud figures, winner lifts and glows. */
@Composable
internal fun BattleHero(
    nameA: String, nameB: String,
    ratingA: Int, ratingB: Int,
    accent: Color
) {
    val winner = UltraLogic.battleWinner(ratingA, ratingB)
    val liftA by animateFloatAsState(
        UltraLogic.battleLift(0, winner), spring(), label = "liftA")
    val liftB by animateFloatAsState(
        UltraLogic.battleLift(1, winner), spring(), label = "liftB")
    HeroShell(accent) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width; val h = size.height
            // Arena floor ellipse + podium steps.
            drawOval(accent.copy(alpha = 0.20f),
                topLeft = Offset(w * 0.08f, h * 0.72f),
                size = Size(w * 0.84f, h * 0.22f))
            drawOval(Color.Black.copy(alpha = 0.28f),
                topLeft = Offset(w * 0.16f, h * 0.78f),
                size = Size(w * 0.68f, h * 0.15f))
            fun fighter(cx: Float, lift: Float, isWinner: Boolean,
                        body: Color) {
                val baseY = h * 0.80f - lift * h * 0.10f
                val r = h * 0.20f
                if (isWinner) drawCircle(
                    brush = Brush.radialGradient(
                        listOf(ConceptGold.copy(alpha = 0.65f),
                            Color.Transparent),
                        center = Offset(cx, baseY - r), radius = r * 2.2f),
                    radius = r * 2.2f, center = Offset(cx, baseY - r))
                // Podium.
                drawRoundRect(Color(0xFF8A5A2B),
                    topLeft = Offset(cx - r * 1.05f, baseY),
                    size = Size(r * 2.1f, h * 0.09f),
                    cornerRadius = CornerRadius(6f, 6f))
                // Bud body: layered circles + leaf sprout + eyes.
                drawCircle(body, radius = r,
                    center = Offset(cx, baseY - r * 0.95f))
                drawCircle(body.copy(alpha = 0.75f), radius = r * 0.72f,
                    center = Offset(cx - r * 0.45f, baseY - r * 1.35f))
                drawCircle(body.copy(alpha = 0.75f), radius = r * 0.72f,
                    center = Offset(cx + r * 0.45f, baseY - r * 1.35f))
                drawCircle(LeafGreen, radius = r * 0.30f,
                    center = Offset(cx, baseY - r * 2.05f))
                drawCircle(Color(0xFF1E241B), radius = r * 0.11f,
                    center = Offset(cx - r * 0.34f, baseY - r * 1.05f))
                drawCircle(Color(0xFF1E241B), radius = r * 0.11f,
                    center = Offset(cx + r * 0.34f, baseY - r * 1.05f))
                drawArc(Color(0xFF1E241B), startAngle = 15f,
                    sweepAngle = 150f, useCenter = false,
                    topLeft = Offset(cx - r * 0.36f, baseY - r * 1.18f),
                    size = Size(r * 0.72f, r * 0.55f),
                    style = Stroke(width = 3.5f))
                if (isWinner) {
                    // Crown.
                    val crown = Path().apply {
                        moveTo(cx - r * 0.55f, baseY - r * 2.28f)
                        lineTo(cx - r * 0.55f, baseY - r * 2.62f)
                        lineTo(cx - r * 0.22f, baseY - r * 2.40f)
                        lineTo(cx, baseY - r * 2.72f)
                        lineTo(cx + r * 0.22f, baseY - r * 2.40f)
                        lineTo(cx + r * 0.55f, baseY - r * 2.62f)
                        lineTo(cx + r * 0.55f, baseY - r * 2.28f)
                        close()
                    }
                    drawPath(crown, ConceptGold)
                }
            }
            fighter(w * 0.30f, liftA, winner == 0, BudGreen)
            fighter(w * 0.70f, liftB, winner == 1, Color(0xFF14532D))
            // VS badge.
            drawCircle(ConceptGold, radius = h * 0.11f,
                center = Offset(w / 2f, h * 0.46f))
        }
        Row(
            Modifier.fillMaxWidth().align(Alignment.BottomCenter)
                .padding(bottom = 6.dp, start = 16.dp, end = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("$nameA · $ratingA/5" + if (winner == 0) " 👑" else "",
                color = ConceptText, fontSize = 12.sp,
                fontWeight = FontWeight.Bold, maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f))
            Text("VS", color = ConceptGold, fontSize = 12.sp,
                fontWeight = FontWeight.Black)
            Text((if (winner == 1) "👑 " else "") + "$nameB · $ratingB/5",
                color = ConceptText, fontSize = 12.sp,
                fontWeight = FontWeight.Bold, maxLines = 1,
                overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End,
                modifier = Modifier.weight(1f))
        }
    }
}

/** Voice particle shell: sphere of points reacting to state. */
@Composable
internal fun VoiceParticleShell(
    state: BudState, accent: Color, modifier: Modifier = Modifier
) {
    val count = ultraParticleCount()
    val points = remember(count) { UltraLogic.particleField(count) }
    val transition = rememberInfiniteTransition(label = "voiceShell")
    val spin by transition.animateFloat(
        initialValue = 0f, targetValue = (Math.PI * 2).toFloat(),
        animationSpec = infiniteRepeatable(
            tween(when (state) {
                BudState.Listening -> 9000
                BudState.Speaking -> 12000
                else -> 20000
            }, easing = LinearEasing), RepeatMode.Restart),
        label = "voiceShellSpin")
    val pulse by transition.animateFloat(
        initialValue = 0.92f, targetValue = 1.10f,
        animationSpec = infiniteRepeatable(
            tween(when (state) {
                BudState.Listening -> 620
                BudState.Speaking -> 430
                BudState.Thinking -> 900
                else -> 1800
            }), RepeatMode.Reverse),
        label = "voiceShellPulse")
    Canvas(modifier) {
        val motion = depthMotionScale()
        if (motion <= 0f) return@Canvas
        val cx = size.width / 2f; val cy = size.height / 2f
        val radius = size.minDimension * 0.44f * pulse
        val order = UltraLogic.depthSortOrder(points, spin, 0.35f)
        for (i in order) {
            val p = UltraLogic.project(points[i], spin, 0.35f)
            val x = cx + p.x * radius
            val y = cy + p.y * radius
            val r = (if (i % 6 == 0) 4.6f else 2.4f) * p.scale
            val color = when (i % 3) {
                0 -> ConceptGold; 1 -> LeafGreen; else -> accent
            }
            drawCircle(color.copy(alpha = 0.30f * p.alpha),
                radius = r * 2f, center = Offset(x, y))
            drawCircle(color.copy(alpha = 0.95f * p.alpha),
                radius = r, center = Offset(x, y))
        }
    }
}
