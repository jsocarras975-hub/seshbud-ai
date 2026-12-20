package com.seshbud.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SeshBudLogicTest {
    @Test fun buildApiUrlTrimsTrailingSlash() {
        assertEquals("https://api.example/v1/me", SeshBudLogic.buildApiUrl("https://api.example/", "/v1/me"))
        assertEquals("https://api.example/v1/me", SeshBudLogic.buildApiUrl("https://api.example", "/v1/me"))
        assertEquals("https://api.example/v1/me", SeshBudLogic.buildApiUrl("https://api.example///", "v1/me"))
    }

    @Test fun passwordLengthRules() {
        assertFalse(SeshBudLogic.isValidPassword("short"))
        assertTrue(SeshBudLogic.isValidPassword("1234567890"))
        assertFalse(SeshBudLogic.isValidPassword("x".repeat(129)))
    }

    @Test fun emailShapeRules() {
        assertTrue(SeshBudLogic.isValidEmail(" juan@example.com "))
        assertFalse(SeshBudLogic.isValidEmail("not-an-email"))
        assertFalse(SeshBudLogic.isValidEmail("a@b"))
        assertFalse(SeshBudLogic.isValidEmail("a@@example.com"))
    }

    @Test fun personasMatchBackendContract() {
        assertEquals(listOf("classic", "comedian", "chill", "coach"), SeshBudLogic.personas)
    }

    @Test fun vibesMapToPersonasLikeWeb() {
        assertEquals(listOf("Chill","Creative","Munchies","Sleepy","Social"),
            SeshBudLogic.vibes.map { it.name })
        assertEquals(listOf("chill","classic","comedian","chill","comedian"),
            SeshBudLogic.vibes.map { it.persona })
        assertTrue(SeshBudLogic.vibes.all { it.persona in SeshBudLogic.personas })
        assertEquals("Chill", SeshBudLogic.vibeAt(-3).name)
        assertEquals("Social", SeshBudLogic.vibeAt(99).name)
        // Sleepy hue is ember amber (18) — no blue, no purple.
        assertEquals(18, SeshBudLogic.vibes[3].hue)
    }

    @Test fun onsetCurvePeaksAndPhases() {
        val t0 = 1_700_000_000_000L
        val doses = listOf("flower" to t0)
        val atPeak = SeshBudLogic.onsetLevel(doses, t0 + 20 * 60_000L)
        assertTrue(atPeak > 0.99)
        assertTrue(SeshBudLogic.onsetLevel(doses, t0) < atPeak)
        assertTrue(SeshBudLogic.onsetPhase(doses, t0 + 5 * 60_000L).contains("rising"))
        assertTrue(SeshBudLogic.onsetPhase(doses, t0 + 12 * 60_000L).contains("peaking"))
        assertTrue(SeshBudLogic.onsetPhase(doses, t0 + 60 * 60_000L).contains("coming down"))
        assertTrue(SeshBudLogic.onsetPhase(emptyList(), t0).contains("Log a dose"))
        // Edibles peak much later than flower.
        val edible = listOf("edible" to t0)
        assertTrue(SeshBudLogic.onsetLevel(edible, t0 + 90 * 60_000L) >
            SeshBudLogic.onsetLevel(edible, t0 + 20 * 60_000L))
    }

    @Test fun toleranceMeterMatchesWebFormula() {
        assertEquals(0, SeshBudLogic.tolerancePct(0, 0))
        assertEquals(22, SeshBudLogic.tolerancePct(2, 1))
        assertEquals(100, SeshBudLogic.tolerancePct(50, 50))
        assertEquals("🌱 Low", SeshBudLogic.toleranceLabel(10))
        assertEquals("🌿 Building", SeshBudLogic.toleranceLabel(40))
        assertEquals("🔥 High", SeshBudLogic.toleranceLabel(70))
        assertEquals("🌶️ Spicy", SeshBudLogic.toleranceLabel(95))
    }

    @Test fun tbreakProgressMath() {
        val day = 86_400_000L
        val start = 1_700_000_000_000L
        assertEquals(1 to 7, SeshBudLogic.tbreakProgress(7, start, start))
        assertEquals(3 to 5, SeshBudLogic.tbreakProgress(7, start, start + 2 * day))
        assertTrue(SeshBudLogic.tbreakLabel(7, start, start + 2 * day).contains("day 3 of 7"))
        assertTrue(SeshBudLogic.tbreakLabel(7, start, start + 8 * day).contains("complete"))
        assertEquals("No T-break planned.", SeshBudLogic.tbreakLabel(null, null, start))
    }
}
