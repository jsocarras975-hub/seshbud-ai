package com.seshbud.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI

/** 2.4.0 "More 3D" pure logic: projection, orbit, Ultra migration,
 *  adaptive quality, lounge catalog, roulette, tool heroes. */
class UltraLogicTest {

    @Test
    fun ultraMigrationFullBecomesUltraOffSubtlePreserved() {
        // Stored Full -> Ultra once (he asked for more).
        assertEquals("ultra",
            DepthLogic.migrateIntensity("full", present = true,
                alreadyMigrated = false))
        // Stored Off/Subtle preserved exactly.
        assertEquals("off",
            DepthLogic.migrateIntensity("off", true, false))
        assertEquals("subtle",
            DepthLogic.migrateIntensity("subtle", true, false))
        // Fresh install defaults Ultra.
        assertEquals("ultra",
            DepthLogic.migrateIntensity(null, present = false,
                alreadyMigrated = false))
        // After migration, picking Full sticks.
        assertEquals("full",
            DepthLogic.migrateIntensity("full", true, true))
        assertEquals("ultra", DepthLogic.normalizeIntensity("ULTRA"))
        assertEquals("ultra", DepthLogic.normalizeIntensity(null))
        assertEquals("Ultra", DepthLogic.intensityLabel("ultra"))
        // Ultra moves more than Full; reduced motion still caps.
        assertTrue(DepthLogic.motionScale("ultra", false) >
            DepthLogic.motionScale("full", false))
        assertEquals(0.25f, DepthLogic.motionScale("ultra", true), 0.001f)
        assertTrue(DepthLogic.shadingScale("ultra") >
            DepthLogic.shadingScale("full"))
    }

    @Test
    fun projectionPerspectiveDivideAndFog() {
        val near = UltraLogic.project(UltraLogic.Vec3(0.5f, 0f, 0.9f), 0f, 0f)
        val far = UltraLogic.project(UltraLogic.Vec3(0.5f, 0f, -0.9f), 0f, 0f)
        // Near points project larger and brighter than far points.
        assertTrue(near.scale > 1f && far.scale < 1f)
        assertTrue(near.x > far.x)
        assertTrue(near.alpha > far.alpha)
        assertTrue(near.depth > far.depth)
        // Center stays center at any yaw.
        val center = UltraLogic.project(UltraLogic.Vec3(0f, 0f, 0f), 0.7f, 0.3f)
        assertEquals(0f, center.x, 0.001f)
        assertEquals(0f, center.y, 0.001f)
        // Behind-camera points clamp instead of exploding/flipping.
        val behind = UltraLogic.project(UltraLogic.Vec3(0.4f, 0f, 9f), 0f, 0f)
        assertTrue(behind.scale.isFinite() && behind.x > 0f)
        // Yaw rotates x into z.
        val rotated = UltraLogic.project(
            UltraLogic.Vec3(1f, 0f, 0f), (PI / 2).toFloat(), 0f)
        assertEquals(0f, rotated.x, 0.01f)
        assertTrue(rotated.depth < -0.99f)
    }

    @Test
    fun depthSortFarToNear() {
        val points = listOf(
            UltraLogic.Vec3(0f, 0f, 0.8f),   // near
            UltraLogic.Vec3(0f, 0f, -0.8f),  // far
            UltraLogic.Vec3(0f, 0f, 0f)      // mid
        )
        assertEquals(listOf(1, 2, 0),
            UltraLogic.depthSortOrder(points, 0f, 0f))
        // Half-turn flips the order.
        assertEquals(listOf(0, 2, 1),
            UltraLogic.depthSortOrder(points, PI.toFloat(), 0f))
        // Particle field is deterministic and sized as asked.
        assertEquals(72, UltraLogic.particleField(72).size)
        assertEquals(UltraLogic.particleField(10),
            UltraLogic.particleField(10))
        assertTrue(UltraLogic.particleField(0).isEmpty())
    }

    @Test
    fun orbitClampInertiaAndReset() {
        assertEquals(UltraLogic.MAX_YAW_RAD,
            UltraLogic.clampYaw(9f), 0.001f)
        assertEquals(-UltraLogic.MAX_PITCH_RAD,
            UltraLogic.clampPitch(-9f), 0.001f)
        // Inertia decays toward zero without reversing.
        var v = 2f
        repeat(120) { v = UltraLogic.decayVelocity(v, 1f / 60f) }
        assertEquals(0f, v, 0.001f)
        assertEquals(2f, UltraLogic.decayVelocity(2f, 0f), 0.001f)
        // Spring-back reaches exactly zero.
        var yaw = 0.8f
        repeat(240) { yaw = UltraLogic.springToZero(yaw, 1f / 60f) }
        assertEquals(0f, yaw, 0.001f)
        // Drag mapping: Off = no orbit, Ultra > Full.
        assertEquals(0f, UltraLogic.dragToYaw(100f, 400f, 0f), 0.001f)
        assertTrue(UltraLogic.dragToYaw(100f, 400f, 1.35f) >
            UltraLogic.dragToYaw(100f, 400f, 1f))
        assertEquals(0f, UltraLogic.dragToPitch(50f, 0f, 1f), 0.001f)
    }

    @Test
    fun adaptiveQualityStepsDownAndRecovers() {
        // Long frames step down; very long frames drop to minimal.
        assertEquals(1, UltraLogic.adaptiveStep(0, 0, 30f).first)
        assertEquals(2, UltraLogic.adaptiveStep(1, 0, 30f).first)
        assertEquals(2, UltraLogic.adaptiveStep(0, 0, 45f).first)
        // Already minimal stays minimal.
        assertEquals(2, UltraLogic.adaptiveStep(2, 0, 45f).first)
        // Good frames need a sustained streak before stepping up.
        var level = 2; var streak = 0
        repeat(3) {
            val (l, s) = UltraLogic.adaptiveStep(level, streak, 12f)
            level = l; streak = s
        }
        assertEquals(2, level)
        val (up, _) = UltraLogic.adaptiveStep(level, streak, 12f)
        assertEquals(1, up)
        // A bad frame resets the streak.
        assertEquals(0, UltraLogic.adaptiveStep(1, 3, 20f).second)
        // Particle budgets follow intensity + adaptive level.
        assertEquals(0, UltraLogic.particleCount("off", 0))
        assertTrue(UltraLogic.particleCount("ultra", 0) >
            UltraLogic.particleCount("full", 0))
        assertTrue(UltraLogic.particleCount("ultra", 2) <
            UltraLogic.particleCount("ultra", 0))
        assertTrue(UltraLogic.particleCount("subtle", 0) in 1..30)
    }

    @Test
    fun loungeCatalogCompleteAndRouted() {
        val objects = UltraLogic.loungeObjects
        assertEquals(5, objects.size)
        assertEquals(objects.size, objects.map { it.id }.toSet().size)
        // Every object routes somewhere real.
        val destinations = objects.map { it.destination }.toSet()
        assertTrue("Stash" in destinations)
        assertTrue("toolkit-popup" in destinations)
        assertTrue("tool:vibe-playlists" in destinations)
        assertTrue("tool:daily-art" in destinations)
        assertTrue("Sesh" in destinations)
        objects.forEach {
            assertTrue(it.label.isNotBlank() && it.hint.isNotBlank())
            assertTrue(it.sceneX in -1f..1f && it.sceneZ in -1f..1f)
            assertEquals(it, UltraLogic.loungeObjectById(it.id))
        }
        // Camera yaw moves placements; front objects scale larger.
        val jar = UltraLogic.loungeObjectById("stash-jar")!!
        val straight = UltraLogic.loungePlacement(jar, 0f, 0f)
        val orbited = UltraLogic.loungePlacement(jar, 0.6f, 0f)
        assertTrue(straight.x != orbited.x)
        val clock = UltraLogic.loungeObjectById("sesh-clock")!!
        assertTrue(UltraLogic.loungePlacement(jar, 0f, 0f).scale >
            UltraLogic.loungePlacement(clock, 0f, 0f).scale)
    }

    @Test
    fun rouletteWheelLandsOnRealResult() {
        val count = 8
        for (index in 0 until count) {
            val target = UltraLogic.rouletteTargetAngle(
                currentDeg = 123f, index = index, segmentCount = count)
            assertEquals("index $index", index,
                UltraLogic.rouletteSegmentForAngle(target, count))
            // At least 5 full spins of travel.
            assertTrue(target - 123f >= 5 * 360f)
        }
        // Jitter never crosses into a neighbor segment.
        for (jitter in listOf(0f, 0.15f, 0.5f, 0.85f, 1f)) {
            val target = UltraLogic.rouletteTargetAngle(
                0f, 3, count, jitterFrac = jitter)
            assertEquals(3,
                UltraLogic.rouletteSegmentForAngle(target, count))
        }
        // Angle reading wraps cleanly.
        assertEquals(
            UltraLogic.rouletteSegmentForAngle(45f, count),
            UltraLogic.rouletteSegmentForAngle(45f + 720f, count))
        assertEquals(0, UltraLogic.rouletteSegmentForAngle(10f, 0))
    }

    @Test
    fun toolHeroStateMapping() {
        // Edible jar drains; ring sweeps with elapsed time.
        assertEquals(1f, UltraLogic.timerFill(false, 0, 3600), 0.001f)
        assertEquals(0.5f, UltraLogic.timerFill(true, 1800, 3600), 0.001f)
        assertEquals(0f, UltraLogic.timerFill(true, 0, 3600), 0.001f)
        assertEquals(180f, UltraLogic.timerRingSweep(true, 1800, 3600), 0.1f)
        assertEquals(0f, UltraLogic.timerRingSweep(false, 0, 3600), 0.001f)
        // Breathing sphere grows on in, holds, shrinks on out.
        assertEquals(1f, UltraLogic.breathHeroScale(false, 0, 0.5f), 0.001f)
        assertTrue(UltraLogic.breathHeroScale(true, 0, 1f) >
            UltraLogic.breathHeroScale(true, 0, 0f))
        assertEquals(UltraLogic.breathHeroScale(true, 0, 1f),
            UltraLogic.breathHeroScale(true, 1, 0.5f), 0.001f)
        assertTrue(UltraLogic.breathHeroScale(true, 2, 1f) <
            UltraLogic.breathHeroScale(true, 2, 0f))
        // Wind-down dims monotonically, never to black.
        assertEquals(1f, UltraLogic.windDownDim(0f), 0.001f)
        assertTrue(UltraLogic.windDownDim(1f) in 0.1f..0.2f)
        assertTrue(UltraLogic.windDownDim(0.5f) <
            UltraLogic.windDownDim(0.25f))
        // Battle winner lifts, loser settles, tie stays level.
        assertEquals(0, UltraLogic.battleWinner(5, 3))
        assertEquals(1, UltraLogic.battleWinner(2, 4))
        assertEquals(-1, UltraLogic.battleWinner(4, 4))
        assertTrue(UltraLogic.battleLift(0, 0) > 0f)
        assertTrue(UltraLogic.battleLift(1, 0) < 0f)
        assertEquals(0f, UltraLogic.battleLift(0, -1), 0.001f)
        // Vinyl spins faster with a saved playlist; Off = still.
        assertTrue(UltraLogic.vinylSpeedDegPerSec(true, 1f) >
            UltraLogic.vinylSpeedDegPerSec(false, 1f))
        assertEquals(0f, UltraLogic.vinylSpeedDegPerSec(true, 0f), 0.001f)
    }

    @Test
    fun personaSnapAndTransitions() {
        assertEquals(1, UltraLogic.personaSnapIndex(1, 0.2f, 4))
        assertEquals(2, UltraLogic.personaSnapIndex(1, -0.8f, 4))
        assertEquals(0, UltraLogic.personaSnapIndex(1, 0.8f, 4))
        assertEquals(3, UltraLogic.personaSnapIndex(3, -2f, 4))
        assertEquals(0, UltraLogic.personaSnapIndex(0, 2f, 4))
        // Incoming screen starts rotated/faded, lands flat/opaque.
        val start = UltraLogic.transitionTransform(0f, true, 1.35f)
        val end = UltraLogic.transitionTransform(1f, true, 1.35f)
        assertTrue(start.rotationYDeg > 0f && start.alpha == 0f)
        assertEquals(0f, end.rotationYDeg, 0.001f)
        assertEquals(1f, end.alpha, 0.001f)
        // Off = flat fade, no rotation.
        val flat = UltraLogic.transitionTransform(0f, true, 0f)
        assertEquals(0f, flat.rotationYDeg, 0.001f)
        assertEquals(1f, flat.scale, 0.001f)
        // Message entry settles to identity.
        val msg = UltraLogic.messageEntry(1f, 1.35f)
        assertEquals(1f, msg.scale, 0.001f)
        assertEquals(1f, msg.alpha, 0.001f)
    }
}
