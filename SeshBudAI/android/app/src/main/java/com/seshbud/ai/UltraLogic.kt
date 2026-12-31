package com.seshbud.ai

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * 2.4.0 "More 3D" — pure math for the Ultra wave. JVM-tested.
 * Perspective projection, orbit camera, adaptive quality, lounge
 * object catalog, roulette wheel mapping, tool-hero state mapping.
 * Palette: emerald/gold/cream/amber only — no purple, no blue.
 */
internal object UltraLogic {

    // --- 3D projection ---------------------------------------------------

    data class Vec3(val x: Float, val y: Float, val z: Float)

    data class Projected(
        val x: Float, val y: Float,
        /** Perspective scale: >1 near, <1 far. */
        val scale: Float,
        /** Fog alpha 0..1: far points fade. */
        val alpha: Float,
        /** Camera-space z after rotation; larger = nearer viewer. */
        val depth: Float
    )

    fun rotateY(p: Vec3, yawRad: Float): Vec3 {
        val c = cos(yawRad); val s = sin(yawRad)
        return Vec3(p.x * c + p.z * s, p.y, -p.x * s + p.z * c)
    }

    fun rotateX(p: Vec3, pitchRad: Float): Vec3 {
        val c = cos(pitchRad); val s = sin(pitchRad)
        return Vec3(p.x, p.y * c - p.z * s, p.y * s + p.z * c)
    }

    /**
     * Project a point (unit-ish space, roughly -1..1) through yaw/pitch
     * rotation and a perspective divide. [focal] is camera distance in
     * the same units; points at/behind the camera plane are clamped so
     * the divide never explodes or flips.
     */
    fun project(p: Vec3, yawRad: Float, pitchRad: Float, focal: Float = 3.2f): Projected {
        val r = rotateX(rotateY(p, yawRad), pitchRad)
        val denom = (focal - r.z).coerceAtLeast(0.35f)
        val scale = focal / denom
        // Fog: z=+1 (near) -> 1, z=-1 (far) -> ~0.25.
        val alpha = (0.62f + 0.38f * r.z).coerceIn(0.12f, 1f)
        return Projected(r.x * scale, r.y * scale, scale, alpha, r.z)
    }

    /** Indices sorted far-to-near so nearer points draw last (on top). */
    fun depthSortOrder(points: List<Vec3>, yawRad: Float, pitchRad: Float): List<Int> =
        points.indices.sortedBy { i ->
            rotateX(rotateY(points[i], yawRad), pitchRad).z
        }

    /** Deterministic particle shell: trichome sparkles + leaves on a
     *  sphere shell around Bud. Same seed layout every launch. */
    fun particleField(count: Int): List<Vec3> {
        if (count <= 0) return emptyList()
        val out = ArrayList<Vec3>(count)
        val golden = 2.399963f // golden angle, even sphere coverage
        for (i in 0 until count) {
            val t = (i + 0.5f) / count
            val y = 1f - 2f * t
            val ring = kotlin.math.sqrt((1f - y * y).coerceAtLeast(0f))
            val a = golden * i
            // Radius varies 0.82..1.12 so the shell has thickness.
            val radius = 0.82f + 0.30f * frac(i * 0.618034f)
            out += Vec3(cos(a) * ring * radius, y * radius * 0.82f,
                sin(a) * ring * radius)
        }
        return out
    }

    private fun frac(v: Float): Float = v - floor(v)

    /** Particle budget per intensity + adaptive level (0 best..2 min). */
    fun particleCount(intensity: String, adaptiveLevel: Int): Int {
        val base = when (DepthLogic.normalizeIntensity(intensity)) {
            "off" -> 0
            "subtle" -> 18
            "full" -> 42
            else -> 72 // ultra
        }
        val factor = when (adaptiveLevel.coerceIn(0, 2)) {
            0 -> 1f; 1 -> 0.55f; else -> 0.28f
        }
        return (base * factor).toInt()
    }

    // --- Orbit camera ------------------------------------------------------

    const val MAX_YAW_RAD = 0.85f
    const val MAX_PITCH_RAD = 0.45f

    fun clampYaw(yaw: Float): Float = yaw.coerceIn(-MAX_YAW_RAD, MAX_YAW_RAD)
    fun clampPitch(pitch: Float): Float =
        pitch.coerceIn(-MAX_PITCH_RAD, MAX_PITCH_RAD)

    /** Inertia: velocity decays exponentially; returns new velocity. */
    fun decayVelocity(velocity: Float, dtSec: Float, friction: Float = 4.2f): Float {
        if (dtSec <= 0f) return velocity
        val v = velocity * kotlin.math.exp(-friction * dtSec)
        return if (abs(v) < 0.001f) 0f else v
    }

    /** Spring a value back toward 0 (idle reset / double-tap). */
    fun springToZero(value: Float, dtSec: Float, stiffness: Float = 3.2f): Float {
        if (dtSec <= 0f) return value
        val next = value * kotlin.math.exp(-stiffness * dtSec)
        return if (abs(next) < 0.0015f) 0f else next
    }

    /** Drag pixels -> orbit radians, scaled by intensity motion. */
    fun dragToYaw(dragPx: Float, widthPx: Float, motionScale: Float): Float =
        if (widthPx <= 0f) 0f
        else dragPx / widthPx * 2.4f * motionScale.coerceIn(0f, 1.4f)

    fun dragToPitch(dragPx: Float, heightPx: Float, motionScale: Float): Float =
        if (heightPx <= 0f) 0f
        else dragPx / heightPx * 1.5f * motionScale.coerceIn(0f, 1.4f)

    // --- Adaptive quality ----------------------------------------------------

    /**
     * Frame-time guard. Level 0 = full particles/layers, 1 = reduced,
     * 2 = minimal. Steps DOWN quickly when frames run long, steps back
     * UP only after a sustained run of good frames (hysteresis, so it
     * never flaps). Never touches the saved intensity setting.
     * Returns (newLevel, newGoodStreak).
     */
    fun adaptiveStep(
        level: Int, goodStreak: Int, avgFrameMs: Float
    ): Pair<Int, Int> {
        val lvl = level.coerceIn(0, 2)
        return when {
            avgFrameMs > 40f && lvl < 2 -> 2 to 0
            avgFrameMs > 26f && lvl < 2 -> (lvl + 1) to 0
            avgFrameMs < 15f && lvl > 0 -> {
                val streak = goodStreak + 1
                if (streak >= 4) (lvl - 1) to 0 else lvl to streak
            }
            else -> lvl to 0
        }
    }

    fun adaptiveLabel(level: Int): String = when (level.coerceIn(0, 2)) {
        0 -> "Full quality"
        1 -> "Eased off a little to stay smooth"
        else -> "Light mode to stay smooth on this phone"
    }

    // --- Lounge scene objects ------------------------------------------------

    data class LoungeObject(
        val id: String, val label: String, val hint: String,
        /** goTab id, or "tool:<id>" for a tool page, or "toolkit-popup". */
        val destination: String,
        /** Scene position, x -1..1 (left..right), z -1..1 (back..front). */
        val sceneX: Float, val sceneZ: Float
    )

    val loungeObjects: List<LoungeObject> = listOf(
        LoungeObject("stash-jar", "Stash jar", "Open your stash",
            "Stash", -0.78f, 0.25f),
        LoungeObject("toolkit-box", "Toolkit", "Open the Toolkit menu",
            "toolkit-popup", 0.78f, 0.25f),
        LoungeObject("vinyl", "Vinyl", "Open vibe playlists",
            "tool:vibe-playlists", -0.62f, -0.55f),
        LoungeObject("easel", "Easel", "Make today's art",
            "tool:daily-art", 0.62f, -0.55f),
        LoungeObject("sesh-clock", "Sesh clock", "Open your sesh",
            "Sesh", 0f, -0.85f)
    )

    fun loungeObjectById(id: String): LoungeObject? =
        loungeObjects.firstOrNull { it.id == id }

    /** Project a lounge object through the camera; returns screen
     *  fractions (0..1) for placement plus depth for z-order/scale. */
    fun loungePlacement(
        obj: LoungeObject, yawRad: Float, pitchRad: Float
    ): Projected = project(
        Vec3(obj.sceneX, 0f, obj.sceneZ), yawRad, pitchRad, focal = 3.4f)

    // --- Roulette wheel -------------------------------------------------------

    /**
     * Segment index under the pointer (top, -90 degrees) for a wheel
     * rotated [rotationDeg]. Segments are laid out clockwise from top.
     */
    fun rouletteSegmentForAngle(rotationDeg: Float, segmentCount: Int): Int {
        if (segmentCount <= 0) return 0
        val seg = 360f / segmentCount
        val normalized = ((rotationDeg % 360f) + 360f) % 360f
        // Pointer at top reads the segment that rotated INTO the top:
        // wheel turning clockwise by R brings segment floor((360-R)/seg).
        val idx = floor(((360f - normalized) % 360f) / seg).toInt()
        return idx.coerceIn(0, segmentCount - 1)
    }

    /**
     * Target rotation so the wheel lands with [index] under the pointer,
     * spinning at least [fullSpins] extra turns from [currentDeg].
     * A small deterministic jitter inside the segment keeps it organic
     * without ever crossing into a neighbor segment.
     */
    fun rouletteTargetAngle(
        currentDeg: Float, index: Int, segmentCount: Int,
        fullSpins: Int = 5, jitterFrac: Float = 0.5f
    ): Float {
        if (segmentCount <= 0) return currentDeg
        val seg = 360f / segmentCount
        val safeIndex = index.coerceIn(0, segmentCount - 1)
        val jitter = (jitterFrac.coerceIn(0.15f, 0.85f) - 0.5f) * seg * 0.7f
        // Rotation that puts segment center at the top pointer.
        val landing = (360f - (safeIndex + 0.5f) * seg + jitter)
        val currentMod = ((currentDeg % 360f) + 360f) % 360f
        var delta = landing - currentMod
        while (delta < 0f) delta += 360f
        return currentDeg + delta + fullSpins.coerceAtLeast(0) * 360f
    }

    // --- Tool hero state mapping ----------------------------------------------

    /** Edible jar fill 0..1: full at start, drains as the wait runs. */
    fun timerFill(running: Boolean, leftSec: Long, totalSec: Long): Float =
        if (!running || totalSec <= 0L) 1f
        else (leftSec.toFloat() / totalSec.toFloat()).coerceIn(0f, 1f)

    /** Countdown ring sweep 0..360 for elapsed fraction. */
    fun timerRingSweep(running: Boolean, leftSec: Long, totalSec: Long): Float =
        if (!running || totalSec <= 0L) 0f
        else (1f - timerFill(true, leftSec, totalSec)) * 360f

    /**
     * Breathing sphere scale by phase (0 in, 1 hold, 2 out, 3 hold)
     * and progress through the phase 0..1. Idle = gentle 1.0.
     */
    fun breathHeroScale(breathing: Boolean, phaseIdx: Int, phaseProgress: Float): Float {
        if (!breathing) return 1f
        val p = phaseProgress.coerceIn(0f, 1f)
        val eased = p * p * (3f - 2f * p) // smoothstep
        return when (phaseIdx % 4) {
            0 -> 0.72f + 0.55f * eased   // breathe in: grow
            1 -> 1.27f                    // hold full
            2 -> 1.27f - 0.55f * eased   // breathe out: shrink
            else -> 0.72f                 // hold empty
        }
    }

    /** Wind-down lamp/moon brightness 1 -> 0.15 across the session. */
    fun windDownDim(progress: Float): Float =
        (1f - 0.85f * progress.coerceIn(0f, 1f)).coerceIn(0.15f, 1f)

    /** Battle podium lift: winner rises, loser settles. -1 = no verdict. */
    fun battleLift(side: Int, winnerSide: Int): Float = when {
        winnerSide < 0 -> 0f
        side == winnerSide -> 1f
        else -> -0.35f
    }

    /** Winner by rating; -1 tie / not enough data. */
    fun battleWinner(ratingA: Int, ratingB: Int): Int = when {
        ratingA > ratingB -> 0
        ratingB > ratingA -> 1
        else -> -1
    }

    /** Vinyl rotation speed (deg/sec): spins when a playlist is saved
     *  for the current vibe, slow idle turn otherwise. Honest state:
     *  the app can't know if external playback is actually playing. */
    fun vinylSpeedDegPerSec(hasSavedPlaylist: Boolean, motionScale: Float): Float =
        (if (hasSavedPlaylist) 55f else 9f) * motionScale.coerceIn(0f, 1.4f)

    // --- Persona cover-flow snap ----------------------------------------------

    /** Nearest persona index for a drag offset in card-width units. */
    fun personaSnapIndex(
        startIndex: Int, dragCards: Float, count: Int
    ): Int {
        if (count <= 0) return 0
        val target = startIndex - dragCards
        return floor(target + 0.5f).toInt().coerceIn(0, count - 1)
    }

    // --- Screen transition ------------------------------------------------------

    data class TransitionTransform(
        val rotationYDeg: Float, val scale: Float,
        val alpha: Float, val translationXFrac: Float
    )

    /**
     * Cube/depth screen transition. [progress] 0..1, [incoming] true for
     * the entering screen. Off/reduced motion (scale 0) = flat fade only.
     */
    fun transitionTransform(
        progress: Float, incoming: Boolean, motionScale: Float
    ): TransitionTransform {
        val p = progress.coerceIn(0f, 1f)
        val m = motionScale.coerceIn(0f, 1.4f)
        val eased = 1f - (1f - p) * (1f - p)
        return if (incoming) TransitionTransform(
            rotationYDeg = (1f - eased) * 16f * m,
            scale = 1f - (1f - eased) * 0.06f * m,
            alpha = eased,
            translationXFrac = (1f - eased) * 0.10f * m
        ) else TransitionTransform(
            rotationYDeg = -eased * 16f * m,
            scale = 1f - eased * 0.06f * m,
            alpha = 1f - eased,
            translationXFrac = -eased * 0.10f * m
        )
    }

    /** Chat message depth entry: settle from slightly below/rotated. */
    fun messageEntry(progress: Float, motionScale: Float): TransitionTransform {
        val p = progress.coerceIn(0f, 1f)
        val m = motionScale.coerceIn(0f, 1.4f)
        val eased = 1f - (1f - p) * (1f - p) * (1f - p)
        return TransitionTransform(
            rotationYDeg = 0f,
            scale = 1f - (1f - eased) * 0.05f * m,
            alpha = eased,
            translationXFrac = 0f
        )
    }
}
