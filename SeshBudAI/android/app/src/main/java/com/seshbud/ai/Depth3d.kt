package com.seshbud.ai

/**
 * 2.3.0 — full 3D makeover engine.
 *
 * Pure math (DepthLogic, JVM-tested) + Compose helpers: a single
 * accelerometer tilt feed (registered only while resumed, unregistered
 * on pause/dispose), layered-glass depth modifiers (soft shadow, top
 * edge light, sheen), press tilt, and pop-up rise. No 3D engine, no
 * new dependencies — Canvas + graphicsLayer only, so the moto g floor
 * holds and the APK stays in the same size class.
 *
 * Intensity Off / Subtle / Full lives in settings (default Full, he
 * asked for the full makeover). System reduced motion (animator
 * duration scale 0) caps motion to a whisper. Off = 2.2.2 look with
 * static depth shading only.
 *
 * Palette rule holds: every token below is emerald/gold/cream/amber —
 * no purple, no blue, including shadows and highlights.
 */

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

// --- Pure logic -------------------------------------------------------------

internal object DepthLogic {

    /** Normalize any stored/legacy intensity value. Unknown -> Ultra
     *  (2.4.0 fresh default; stored Full migrates via migrateIntensity). */
    fun normalizeIntensity(raw: String?): String =
        when (raw?.trim()?.lowercase()) {
            "off", "none", "flat" -> "off"
            "subtle", "low", "medium" -> "subtle"
            "full", "high" -> "full"
            else -> "ultra"
        }

    fun intensityLabel(id: String): String = when (normalizeIntensity(id)) {
        "off" -> "Off"
        "subtle" -> "Subtle"
        "full" -> "Full"
        else -> "Ultra"
    }

    /**
     * 2.4.0 Ultra migration, applied once: a stored Full (he asked for
     * "More 3d") becomes Ultra; stored Off/Subtle are preserved exactly;
     * no stored value (fresh install) defaults Ultra. Once
     * [alreadyMigrated] is true the stored choice is honored verbatim,
     * so picking Full later sticks.
     */
    fun migrateIntensity(
        stored: String?, present: Boolean, alreadyMigrated: Boolean
    ): String {
        if (alreadyMigrated) return normalizeIntensity(stored)
        if (!present) return "ultra"
        return when (normalizeIntensity(stored)) {
            "full" -> "ultra"
            else -> normalizeIntensity(stored)
        }
    }

    /**
     * Motion scale for an intensity. Reduced motion caps Full/Subtle
     * to a whisper (0.25) so parallax never fights accessibility.
     */
    fun motionScale(intensity: String, reducedMotion: Boolean): Float {
        val base = when (normalizeIntensity(intensity)) {
            "off" -> 0f
            "subtle" -> 0.5f
            "full" -> 1f
            else -> 1.35f // ultra: bigger parallax/tilt everywhere
        }
        return if (reducedMotion) min(base, 0.25f) else base
    }

    /** Static depth shading stays even at Off (2.2.2 look + shading). */
    fun shadingScale(intensity: String): Float =
        when (normalizeIntensity(intensity)) {
            "off" -> 0.55f
            "subtle" -> 0.8f
            "full" -> 1f
            else -> 1.18f
        }

    fun clampTilt(value: Float, max: Float = 1f): Float =
        value.coerceIn(-max, max)

    /** Exponential smoothing for sensor samples. */
    fun lowPass(previous: Float, sample: Float, alpha: Float = 0.16f): Float =
        previous + (sample - previous) * alpha.coerceIn(0f, 1f)

    /**
     * Parallax offset in px for a layer. [depth] is signed: negative
     * layers sit behind the subject and move against the tilt, near
     * layers (depth > 1) move most. Off (scale 0) is always zero.
     */
    fun parallaxPx(
        depth: Float, tilt: Float, motionScale: Float, maxPx: Float
    ): Float = depth * clampTilt(tilt) * motionScale.coerceIn(0f, 1.4f) * maxPx

    data class CoverFlow(
        val rotationYDeg: Float, val scale: Float,
        val alpha: Float, val zIndex: Float
    )

    /** Cover-flow transform for a card [offset] slots from center. */
    fun coverFlow(offset: Float, motionScale: Float = 1f): CoverFlow {
        val distance = abs(offset)
        val m = motionScale.coerceIn(0f, 1.4f)
        return CoverFlow(
            rotationYDeg = (-offset * 34f).coerceIn(-52f, 52f) * m,
            scale = 1f - min(distance * 0.13f, 0.30f) * (0.35f + 0.65f * m),
            alpha = 1f - min(distance * 0.30f, 0.48f),
            zIndex = -distance
        )
    }

    data class RingPoint(val x: Float, val y: Float, val front: Boolean, val depth: Float)

    /**
     * Elliptical orbit projection for voice rings. [tiltFactor] 1 =
     * flat circle (2.2.2), ~0.42 = orbit tilted toward the viewer.
     * The lower half (sin > 0) is the front arc, drawn over Bud.
     */
    fun ringPoint(angleRad: Float, radius: Float, tiltFactor: Float): RingPoint {
        val s = sin(angleRad)
        return RingPoint(
            x = cos(angleRad) * radius,
            y = s * radius * tiltFactor.coerceIn(0.15f, 1f),
            front = s > 0f,
            depth = s
        )
    }

    /** Ring tilt for a motion scale: Off keeps the old flat rings. */
    fun ringTiltFactor(motionScale: Float): Float =
        1f - 0.58f * motionScale.coerceIn(0f, 1.4f)

    data class PressTilt(val rotationXDeg: Float, val rotationYDeg: Float)

    /** Press tilt from where on the card the finger landed (0..1). */
    fun pressTilt(fracX: Float, fracY: Float, motionScale: Float): PressTilt {
        val m = motionScale.coerceIn(0f, 1.4f)
        return PressTilt(
            rotationXDeg = -(fracY.coerceIn(0f, 1f) - 0.5f) * 9f * m,
            rotationYDeg = (fracX.coerceIn(0f, 1f) - 0.5f) * 11f * m
        )
    }

    // --- Theme depth tokens (ARGB longs, palette-audited) ---------------

    data class DepthTokens(
        val shadow: Long, val highlight: Long,
        val glassTint: Long, val rim: Long
    )

    /**
     * Coherent depth lighting per theme. Daylight gets warm-brown
     * shadows + white highlight (never dark-only depth on light mode);
     * Lounge warms toward antique gold; Study stays charcoal/gold.
     */
    fun depthTokens(themeId: String): DepthTokens = when (themeId) {
        "daylight" -> DepthTokens(
            shadow = 0xFF6B5636L, highlight = 0xFFFFFFFFL,
            glassTint = 0xFFFFF8E8L, rim = 0xFFB08D3EL)
        "lounge" -> DepthTokens(
            shadow = 0xFF0A140EL, highlight = 0xFFF3EAD3L,
            glassTint = 0xFFF3EAD3L, rim = 0xFFB08D3EL)
        "study" -> DepthTokens(
            shadow = 0xFF000000L, highlight = 0xFFF3EAD3L,
            glassTint = 0xFFF3EAD3L, rim = 0xFFC9A227L)
        "oled" -> DepthTokens(
            shadow = 0xFF000000L, highlight = 0xFFF3EAD3L,
            glassTint = 0xFF1B6B4AL, rim = 0xFFC9A227L)
        else -> DepthTokens( // midnight + classic dark
            shadow = 0xFF020A05L, highlight = 0xFFF3EAD3L,
            glassTint = 0xFF1B6B4AL, rim = 0xFFC9A227L)
    }
}

// --- Live state ---------------------------------------------------------------

/** Mirrors settings.depthIntensity ("off"|"subtle"|"full"|"ultra"). */
internal val depthIntensityState = mutableStateOf("ultra")

/** System reduced motion (animator duration scale == 0). */
internal val reducedMotionState = mutableStateOf(false)

/** Effective motion scale right now (reads snapshot state). */
internal fun depthMotionScale(): Float =
    DepthLogic.motionScale(depthIntensityState.value, reducedMotionState.value)

/**
 * Shared tilt feed. Sensor values plus a drag contribution from the
 * orb; consumers read these inside draw/graphicsLayer lambdas so tilt
 * updates invalidate layers, not whole compositions.
 */
internal object DepthTilt {
    val sensorX = mutableFloatStateOf(0f)
    val sensorY = mutableFloatStateOf(0f)
    val dragX = mutableFloatStateOf(0f)
    val dragY = mutableFloatStateOf(0f)

    fun totalX(): Float =
        DepthLogic.clampTilt(sensorX.floatValue + dragX.floatValue)
    fun totalY(): Float =
        DepthLogic.clampTilt(sensorY.floatValue + dragY.floatValue)
}

/**
 * Registers the accelerometer only while the app is resumed and the
 * 3D intensity allows motion. No permission needed; absent sensor =
 * drag parallax still works. Call once at the app root.
 */
@Composable
internal fun DepthTiltEffect() {
    val context = LocalContext.current
    val intensity = depthIntensityState.value
    val reduced = reducedMotionState.value
    DisposableEffect(context, intensity, reduced) {
        if (DepthLogic.motionScale(intensity, reduced) <= 0f) {
            DepthTilt.sensorX.floatValue = 0f
            DepthTilt.sensorY.floatValue = 0f
            return@DisposableEffect onDispose { }
        }
        val sensorManager =
            context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val sensor = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (sensorManager == null || sensor == null) {
            return@DisposableEffect onDispose { }
        }
        var smoothX = 0f
        var smoothY = 0f
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                // Portrait hold: gx ~ 0, gy ~ 9.8, gz ~ 0. Leaning the
                // phone sideways moves gx; tipping it forward/back
                // moves gz. Both clamped + low-passed, tiny jitter
                // dropped so layers don't redraw for nothing.
                val rawX = DepthLogic.clampTilt(-event.values[0] / 4.6f)
                val rawY = DepthLogic.clampTilt(event.values[2] / 6.5f)
                smoothX = DepthLogic.lowPass(smoothX, rawX)
                smoothY = DepthLogic.lowPass(smoothY, rawY)
                if (abs(smoothX - DepthTilt.sensorX.floatValue) > 0.004f) {
                    DepthTilt.sensorX.floatValue = smoothX
                }
                if (abs(smoothY - DepthTilt.sensorY.floatValue) > 0.004f) {
                    DepthTilt.sensorY.floatValue = smoothY
                }
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        var registered = false
        fun register() {
            if (!registered) {
                registered = sensorManager.registerListener(
                    listener, sensor, SensorManager.SENSOR_DELAY_UI)
            }
        }
        fun unregister() {
            if (registered) {
                sensorManager.unregisterListener(listener)
                registered = false
            }
            DepthTilt.sensorX.floatValue = 0f
            DepthTilt.sensorY.floatValue = 0f
            smoothX = 0f; smoothY = 0f
        }
        val owner = context as? androidx.lifecycle.LifecycleOwner
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_RESUME,
                androidx.lifecycle.Lifecycle.Event.ON_START -> register()
                androidx.lifecycle.Lifecycle.Event.ON_PAUSE,
                androidx.lifecycle.Lifecycle.Event.ON_STOP -> unregister()
                else -> Unit
            }
        }
        owner?.lifecycle?.addObserver(observer)
        register()
        onDispose {
            owner?.lifecycle?.removeObserver(observer)
            unregister()
        }
    }
}

// --- Depth modifiers ----------------------------------------------------------

/**
 * Layered-glass depth for a card surface: soft blurred drop shadow
 * behind, top edge light + diagonal sheen over the top of the content.
 * Static shading at Off, fuller at Subtle/Full. Apply to the Surface's
 * modifier (before clickable is fine — drawing never consumes input).
 */
internal fun Modifier.depthSurface(
    corner: Dp = 20.dp,
    elevation: Float = 1f
): Modifier = this
    .drawWithCache {
        val tokens = DepthLogic.depthTokens(paletteState.value.themeId)
        val shading = DepthLogic.shadingScale(depthIntensityState.value)
        val light = paletteState.value.isLight
        val shadowColor = Color(tokens.shadow)
            .copy(alpha = (if (light) 0.20f else 0.42f) * shading * elevation)
        val highlight = Color(tokens.highlight)
        val cornerPx = corner.toPx()
        val blurPx = (14f * elevation).coerceAtLeast(4f)
        val shadowPaint = android.graphics.Paint().apply {
            isAntiAlias = true
            color = android.graphics.Color.argb(
                (shadowColor.alpha * 255).toInt(),
                (shadowColor.red * 255).toInt(),
                (shadowColor.green * 255).toInt(),
                (shadowColor.blue * 255).toInt())
            maskFilter = android.graphics.BlurMaskFilter(
                blurPx, android.graphics.BlurMaskFilter.Blur.NORMAL)
        }
        onDrawBehind {
            drawContext.canvas.nativeCanvas.drawRoundRect(
                2f, 5f * elevation + 2f,
                size.width - 2f, size.height + 3f * elevation,
                cornerPx, cornerPx, shadowPaint)
        }
    }
    .drawWithContent {
        drawContent()
        val tokens = DepthLogic.depthTokens(paletteState.value.themeId)
        val shading = DepthLogic.shadingScale(depthIntensityState.value)
        val light = paletteState.value.isLight
        val highlight = Color(tokens.highlight)
        val cornerPx = corner.toPx()
        val clip = Path().apply {
            addRoundRect(
                androidx.compose.ui.geometry.RoundRect(
                    0f, 0f, size.width, size.height,
                    CornerRadius(cornerPx, cornerPx)))
        }
        clipPath(clip) {
            // Diagonal glass sheen, top-weighted so text stays readable.
            drawRect(
                brush = Brush.linearGradient(
                    colors = listOf(
                        highlight.copy(
                            alpha = (if (light) 0.16f else 0.10f) * shading),
                        Color.Transparent),
                    start = Offset(0f, 0f),
                    end = Offset(size.width * 0.65f, size.height * 0.9f)),
                size = Size(size.width, size.height * 0.62f))
            // Bottom inner shade grounds the card.
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.Transparent,
                        Color(tokens.shadow).copy(
                            alpha = (if (light) 0.05f else 0.16f) * shading)),
                    startY = size.height * 0.55f, endY = size.height),
                topLeft = Offset(0f, size.height * 0.55f),
                size = Size(size.width, size.height * 0.45f))
        }
        // Top edge light.
        drawLine(
            color = highlight.copy(alpha = (if (light) 0.55f else 0.34f) * shading),
            start = Offset(cornerPx * 0.9f, 1.2f),
            end = Offset(size.width - cornerPx * 0.9f, 1.2f),
            strokeWidth = 1.6f)
    }

/**
 * Subtle press tilt + scale. Observes the initial pointer pass without
 * consuming anything, so clicks, long-press menus and scrolling keep
 * working exactly as before; springs back on release/cancel.
 */
internal fun Modifier.pressTilt3d(): Modifier = composed {
    val rotX = remember { Animatable(0f) }
    val rotY = remember { Animatable(0f) }
    val pressScale = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()
    this
        .graphicsLayer {
            rotationX = rotX.value
            rotationY = rotY.value
            scaleX = pressScale.value
            scaleY = pressScale.value
            cameraDistance = 14f * density
        }
        .pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val down = awaitFirstDown(
                        requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val motion = depthMotionScale()
                    if (motion > 0f && size.width > 0 && size.height > 0) {
                        val tilt = DepthLogic.pressTilt(
                            down.position.x / size.width,
                            down.position.y / size.height, motion)
                        scope.launch {
                            launch { rotX.animateTo(tilt.rotationXDeg, spring()) }
                            launch { rotY.animateTo(tilt.rotationYDeg, spring()) }
                            launch {
                                pressScale.animateTo(
                                    1f - 0.018f * motion, spring())
                            }
                        }
                    }
                    waitForUpOrCancellation(PointerEventPass.Initial)
                    scope.launch {
                        launch { rotX.animateTo(0f, spring()) }
                        launch { rotY.animateTo(0f, spring()) }
                        launch { pressScale.animateTo(1f, spring()) }
                    }
                }
            }
        }
}

/**
 * Pop-ups rise toward the viewer: scale + translate + slight rotationX
 * + real shadow elevation, driven by an appearance [progress] 0..1.
 * Reduced motion / Off keeps it a gentle fade-scale.
 */
internal fun Modifier.popupRise(progress: Float): Modifier =
    this.graphicsLayer {
        val motion = depthMotionScale()
        val p = progress.coerceIn(0f, 1f)
        alpha = p
        val lift = (1f - p) * (0.35f + 0.65f * motion)
        scaleX = 1f - 0.10f * lift
        scaleY = 1f - 0.10f * lift
        translationY = 44f * lift
        // 2.4.0: once risen, the pop-up leans gently with phone tilt.
        rotationX = 9f * lift - DepthTilt.totalY() * 3.5f * motion * p
        rotationY = DepthTilt.totalX() * 4.5f * motion * p
        cameraDistance = 16f * density
        shadowElevation = 26f * p
        shape = androidx.compose.foundation.shape.RoundedCornerShape(28.dp)
        clip = false
    }
