package com.seshbud.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI

/** 2.3.0 — 3D makeover pure logic: tilt, parallax, cover-flow,
 *  orbit rings, intensity/reduced-motion, theme depth tokens. */
class DepthLogicTest {

    @Test
    fun intensityNormalizesAndDefaultsUltra() {
        assertEquals("off", DepthLogic.normalizeIntensity("OFF"))
        assertEquals("off", DepthLogic.normalizeIntensity(" flat "))
        assertEquals("subtle", DepthLogic.normalizeIntensity("Subtle"))
        assertEquals("full", DepthLogic.normalizeIntensity("full"))
        assertEquals("ultra", DepthLogic.normalizeIntensity("ultra"))
        // 2.4.0: unknown/missing defaults Ultra (fresh installs).
        assertEquals("ultra", DepthLogic.normalizeIntensity(null))
        assertEquals("ultra", DepthLogic.normalizeIntensity("banana"))
        assertEquals("Full", DepthLogic.intensityLabel("full"))
        assertEquals("Ultra", DepthLogic.intensityLabel("ultra"))
    }

    @Test
    fun motionScaleAndReducedMotionCap() {
        assertEquals(0f, DepthLogic.motionScale("off", false), 0.001f)
        assertEquals(0.5f, DepthLogic.motionScale("subtle", false), 0.001f)
        assertEquals(1f, DepthLogic.motionScale("full", false), 0.001f)
        // Reduced motion caps Full/Subtle to a whisper, Off stays off.
        assertEquals(0.25f, DepthLogic.motionScale("full", true), 0.001f)
        assertEquals(0.25f, DepthLogic.motionScale("subtle", true), 0.001f)
        assertEquals(0f, DepthLogic.motionScale("off", true), 0.001f)
        // Static shading survives Off.
        assertTrue(DepthLogic.shadingScale("off") > 0f)
        assertTrue(DepthLogic.shadingScale("full") >
            DepthLogic.shadingScale("off"))
    }

    @Test
    fun tiltClampAndLowPass() {
        assertEquals(1f, DepthLogic.clampTilt(4f), 0.001f)
        assertEquals(-1f, DepthLogic.clampTilt(-4f), 0.001f)
        assertEquals(0.3f, DepthLogic.clampTilt(0.3f), 0.001f)
        // Low-pass moves toward the sample without overshooting.
        val step = DepthLogic.lowPass(0f, 1f)
        assertTrue(step > 0f && step < 1f)
        var value = 0f
        repeat(60) { value = DepthLogic.lowPass(value, 1f) }
        assertEquals(1f, value, 0.01f)
    }

    @Test
    fun parallaxScalesWithDepthAndIntensity() {
        // Off = no motion at any depth.
        assertEquals(0f, DepthLogic.parallaxPx(1.5f, 1f, 0f, 40f), 0.001f)
        // Near layers move more than far; behind layers move against.
        val near = DepthLogic.parallaxPx(1.5f, 1f, 1f, 40f)
        val mid = DepthLogic.parallaxPx(0.55f, 1f, 1f, 40f)
        val far = DepthLogic.parallaxPx(0.25f, 1f, 1f, 40f)
        val behind = DepthLogic.parallaxPx(-0.55f, 1f, 1f, 40f)
        assertTrue(near > mid && mid > far && far > 0f)
        assertTrue(behind < 0f)
        // Subtle is half of Full; tilt clamps.
        assertEquals(near / 2f,
            DepthLogic.parallaxPx(1.5f, 1f, 0.5f, 40f), 0.001f)
        assertEquals(near,
            DepthLogic.parallaxPx(1.5f, 9f, 1f, 40f), 0.001f)
    }

    @Test
    fun coverFlowTransforms() {
        val center = DepthLogic.coverFlow(0f)
        assertEquals(0f, center.rotationYDeg, 0.001f)
        assertEquals(1f, center.scale, 0.001f)
        assertEquals(1f, center.alpha, 0.001f)
        val right = DepthLogic.coverFlow(1f)
        val left = DepthLogic.coverFlow(-1f)
        assertTrue(right.rotationYDeg < 0f)
        assertTrue(left.rotationYDeg > 0f)
        assertEquals(right.scale, left.scale, 0.001f)
        assertTrue(right.scale < 1f && right.alpha < 1f)
        assertTrue(right.zIndex < center.zIndex)
        // Far cards clamp instead of vanishing/flipping.
        val far = DepthLogic.coverFlow(6f)
        assertTrue(far.rotationYDeg >= -52f)
        assertTrue(far.scale >= 0.65f)
        assertTrue(far.alpha >= 0.5f)
        // Off intensity: no rotation, gentler shrink.
        val flat = DepthLogic.coverFlow(1f, motionScale = 0f)
        assertEquals(0f, flat.rotationYDeg, 0.001f)
        assertTrue(flat.scale > right.scale)
    }

    @Test
    fun ringOrbitProjectionFrontBack() {
        val bottom = DepthLogic.ringPoint((PI / 2).toFloat(), 100f, 0.42f)
        assertTrue(bottom.front)
        assertEquals(42f, bottom.y, 0.5f)
        val top = DepthLogic.ringPoint((-PI / 2).toFloat(), 100f, 0.42f)
        assertFalse(top.front)
        assertEquals(-42f, top.y, 0.5f)
        val side = DepthLogic.ringPoint(0f, 100f, 0.42f)
        assertEquals(100f, side.x, 0.5f)
        assertEquals(0f, side.y, 0.5f)
        // Off keeps flat rings; Full tilts the orbit.
        assertEquals(1f, DepthLogic.ringTiltFactor(0f), 0.001f)
        assertEquals(0.42f, DepthLogic.ringTiltFactor(1f), 0.001f)
        assertTrue(DepthLogic.ringTiltFactor(1.35f) < 0.42f)
        assertTrue(DepthLogic.ringTiltFactor(0.5f) in 0.42f..1f)
    }

    @Test
    fun pressTiltFromFingerPosition() {
        val center = DepthLogic.pressTilt(0.5f, 0.5f, 1f)
        assertEquals(0f, center.rotationXDeg, 0.001f)
        assertEquals(0f, center.rotationYDeg, 0.001f)
        val corner = DepthLogic.pressTilt(1f, 0f, 1f)
        assertTrue(corner.rotationYDeg > 0f)
        assertTrue(corner.rotationXDeg > 0f)
        val off = DepthLogic.pressTilt(1f, 0f, 0f)
        assertEquals(0f, off.rotationXDeg, 0.001f)
        assertEquals(0f, off.rotationYDeg, 0.001f)
    }

    @Test
    fun themeDepthTokensPaletteClean() {
        // Every theme's depth tokens avoid purple/blue hues
        // (175-330 degrees at meaningful saturation), Daylight
        // included — no dark-only depth smuggled onto light mode.
        for (themeId in listOf("midnight", "daylight", "lounge",
            "study", "oled", "system", "unknown")) {
            val tokens = DepthLogic.depthTokens(themeId)
            for (argb in listOf(tokens.shadow, tokens.highlight,
                tokens.glassTint, tokens.rim)) {
                val hue = ShowcaseLogic.hueDegrees(argb)
                val sat = ShowcaseLogic.saturation(argb)
                assertTrue(
                    "$themeId token hue=$hue sat=$sat",
                    hue < 0 || sat < 0.12 || hue < 175.0 || hue > 330.0)
            }
        }
        // Daylight depth is warm, not near-black.
        val daylight = DepthLogic.depthTokens("daylight")
        assertTrue(daylight.shadow != 0xFF000000L)
    }
}
