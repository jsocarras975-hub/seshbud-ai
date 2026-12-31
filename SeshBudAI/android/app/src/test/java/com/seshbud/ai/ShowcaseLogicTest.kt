package com.seshbud.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShowcaseLogicTest {

    @Test fun allThemeTokensAreFreeOfPurpleAndBlue() {
        assertEquals(
            listOf("midnight", "daylight", "lounge", "study"),
            ShowcaseLogic.themes.map { it.id })
        for (theme in ShowcaseLogic.themes) {
            for (color in ShowcaseLogic.themeTokenColors(theme)) {
                assertFalse(
                    "${theme.id} token ${color.toString(16)} reads purple/blue",
                    ShowcaseLogic.isPurpleOrBlue(color))
            }
        }
        // The showcase's original lavender/purple tokens WOULD fail,
        // proving the audit catches what was recolored away.
        assertTrue(ShowcaseLogic.isPurpleOrBlue(0xFFC9B8FFL)) // lavender
        assertTrue(ShowcaseLogic.isPurpleOrBlue(0xFF0E0B1FL)) // purple bg
        assertTrue(ShowcaseLogic.isPurpleOrBlue(0xFF2244CCL)) // blue
        // Cream / near-black neutrals never count.
        assertFalse(ShowcaseLogic.isPurpleOrBlue(0xFFF7F4ECL))
        assertFalse(ShowcaseLogic.isPurpleOrBlue(0xFF0A0A0AL))
        assertFalse(ShowcaseLogic.isPurpleOrBlue(0xFFFFFFFFL))
    }

    @Test fun loungeIsSerifAndDaylightIsLight() {
        assertTrue(ShowcaseLogic.themeById("lounge")!!.serifDisplay)
        assertTrue(ShowcaseLogic.themeById("daylight")!!.isLight)
        assertFalse(ShowcaseLogic.themeById("midnight")!!.isLight)
        assertFalse(ShowcaseLogic.themeById("study")!!.isLight)
        assertNull(ShowcaseLogic.themeById("purpleHaze"))
    }

    @Test fun legacyColorModesMigrateGracefully() {
        assertEquals("midnight", ShowcaseLogic.migrateColorMode("dark"))
        assertEquals("daylight", ShowcaseLogic.migrateColorMode("light"))
        assertEquals("oled", ShowcaseLogic.migrateColorMode("oled"))
        assertEquals("system", ShowcaseLogic.migrateColorMode("system"))
        assertEquals("lounge", ShowcaseLogic.migrateColorMode("lounge"))
        assertEquals("midnight", ShowcaseLogic.migrateColorMode("whatever"))
        // Sync mapping stays inside the deployed backend's enum.
        assertEquals("dark", ShowcaseLogic.legacyColorModeForSync("midnight"))
        assertEquals("dark", ShowcaseLogic.legacyColorModeForSync("lounge"))
        assertEquals("dark", ShowcaseLogic.legacyColorModeForSync("study"))
        assertEquals("light", ShowcaseLogic.legacyColorModeForSync("daylight"))
        assertEquals("oled", ShowcaseLogic.legacyColorModeForSync("oled"))
        assertEquals("system", ShowcaseLogic.legacyColorModeForSync("system"))
    }

    @Test fun vibeDialDetentAndWrapMath() {
        // 5 vibes -> detents every 72 degrees.
        assertEquals(0f, ShowcaseLogic.detentRotationDeg(0, 5), 0.001f)
        assertEquals(144f, ShowcaseLogic.detentRotationDeg(2, 5), 0.001f)
        assertEquals(0, ShowcaseLogic.nearestDetent(10f, 5))
        assertEquals(1, ShowcaseLogic.nearestDetent(80f, 5))
        assertEquals(4, ShowcaseLogic.nearestDetent(300f, 5))
        assertEquals(0, ShowcaseLogic.nearestDetent(350f, 5)) // wraps
        assertEquals(0, ShowcaseLogic.nearestDetent(359f, 5))
        assertEquals(2, ShowcaseLogic.nearestDetent(144f + 720f, 5))
        // Shortest path: from 350 to detent 0 goes +10, not -350.
        assertEquals(10f, ShowcaseLogic.shortestDeltaDeg(350f, 0f), 0.001f)
        assertEquals(-10f, ShowcaseLogic.shortestDeltaDeg(0f, 350f), 0.001f)
        assertEquals(
            360f, ShowcaseLogic.rotationForSelection(350f, 0, 5), 0.001f)
        assertEquals(
            -72f, ShowcaseLogic.rotationForSelection(0f, 4, 5), 0.001f)
        // Accessible steppers wrap both ways.
        assertEquals(0, ShowcaseLogic.steppedDetent(4, 1, 5))
        assertEquals(4, ShowcaseLogic.steppedDetent(0, -1, 5))
    }

    @Test fun budPersonasMapToDeployedBackendPersonas() {
        assertEquals(
            listOf("chillBud", "hypeBud", "sageBud"),
            ShowcaseLogic.budPersonas.map { it.id })
        // Every mapped value is one the live 2.1.0 backend accepts.
        for (persona in ShowcaseLogic.budPersonas) {
            assertTrue(persona.backendPersona in SeshBudLogic.personas)
            assertTrue(persona.voiceSpeed in 0.5f..1.5f)
            assertTrue(persona.voicePitch in 0.5f..1.5f)
            assertEquals(
                persona.defaultReplyLength,
                ShowcaseLogic.normalizeReplyLength(persona.defaultReplyLength))
        }
        assertEquals("chillBud", ShowcaseLogic.budPersonaIdForBackend("chill"))
        assertEquals("hypeBud", ShowcaseLogic.budPersonaIdForBackend("comedian"))
        assertEquals("sageBud", ShowcaseLogic.budPersonaIdForBackend("coach"))
        assertEquals("", ShowcaseLogic.budPersonaIdForBackend("classic"))
        assertEquals("balanced", ShowcaseLogic.normalizeReplyLength("huge"))
    }

    @Test fun moodStripUsesRealCheckinsAndHonestGaps() {
        assertEquals(0L, ShowcaseLogic.epochDay(1970, 1, 1))
        assertEquals(20809L, ShowcaseLogic.epochDay(2026, 12, 22))
        val today = ShowcaseLogic.epochDay(2026, 12, 22)
        val strip = ShowcaseLogic.moodStrip(
            listOf(
                "2026-12-22" to 5,
                "2026-12-20" to 2,
                "2026-12-16" to 3,
                "2026-12-01" to 4, // outside the 7-day window
                "garbage" to 5
            ), today)
        assertEquals(7, strip.size)
        assertEquals(today - 6, strip.first().epochDay)
        assertEquals(today, strip.last().epochDay)
        assertEquals(listOf(3, null, null, null, 2, null, 5),
            strip.map { it.mood })
    }

    @Test fun moodFiltersAndHistoryGroups() {
        assertTrue(ShowcaseLogic.moodFilterMatches("All", null))
        assertTrue(ShowcaseLogic.moodFilterMatches("Low days", 2))
        assertFalse(ShowcaseLogic.moodFilterMatches("Low days", 4))
        assertFalse(ShowcaseLogic.moodFilterMatches("Low days", null))
        assertTrue(ShowcaseLogic.moodFilterMatches("Steady", 3))
        assertTrue(ShowcaseLogic.moodFilterMatches("Great days", 5))
        assertFalse(ShowcaseLogic.moodFilterMatches("Great days", null))

        val checkins = listOf("2026-12-21" to 4)
        assertEquals(4, ShowcaseLogic.moodOnIsoDay(
            "2026-12-21T18:30:00.000Z", checkins))
        assertNull(ShowcaseLogic.moodOnIsoDay("2026-12-22", checkins))

        val today = ShowcaseLogic.epochDay(2026, 12, 22)
        assertEquals("Today", ShowcaseLogic.historyGroup(
            "2026-12-22T09:00:00Z", today))
        assertEquals("Yesterday", ShowcaseLogic.historyGroup(
            "2026-12-21", today))
        assertEquals("This week", ShowcaseLogic.historyGroup(
            "2026-12-18", today))
        assertEquals("Earlier", ShowcaseLogic.historyGroup(
            "2026-11-01", today))
        assertEquals("Earlier", ShowcaseLogic.historyGroup("nope", today))
    }

    @Test fun pomodoroTimerLogic() {
        var timer = ShowcaseLogic.Pomodoro()
        assertEquals("25:00", timer.label)
        assertFalse(timer.running)
        timer = timer.ticked(60) // not running: no-op
        assertEquals(25 * 60, timer.remainingSeconds)
        timer = timer.toggled().ticked(60)
        assertEquals("24:00", timer.label)
        assertTrue(timer.progress > 0f)
        timer = timer.toggled() // pause
        assertEquals(24 * 60, timer.ticked(600).remainingSeconds)
        timer = timer.reset()
        assertEquals("25:00", timer.label)
        assertFalse(timer.completed)
        val done = timer.toggled().ticked(25 * 60 + 5)
        assertTrue(done.completed)
        assertFalse(done.running)
        assertEquals("0:00", done.label)
        assertEquals(1f, done.progress, 0.001f)
        // Restarting after completion starts a fresh run.
        assertTrue(done.toggled().running)
        assertEquals(5 * 60, timer.withDuration(5).totalSeconds)
    }

    @Test fun onboardingShowsOnceAfterGateAndSignIn() {
        assertTrue(ShowcaseLogic.shouldShowOnboarding(
            seen = false, ageConfirmed = true, signedIn = true,
            appLocked = false))
        assertFalse(ShowcaseLogic.shouldShowOnboarding(
            seen = true, ageConfirmed = true, signedIn = true,
            appLocked = false))
        assertFalse(ShowcaseLogic.shouldShowOnboarding(
            seen = false, ageConfirmed = false, signedIn = true,
            appLocked = false))
        assertFalse(ShowcaseLogic.shouldShowOnboarding(
            seen = false, ageConfirmed = true, signedIn = false,
            appLocked = false))
        assertFalse(ShowcaseLogic.shouldShowOnboarding(
            seen = false, ageConfirmed = true, signedIn = true,
            appLocked = true))
    }

    @Test fun quickReactionsActuallySendText() {
        assertTrue(ShowcaseLogic.quickReactions.isNotEmpty())
        for ((label, message) in ShowcaseLogic.quickReactions) {
            assertTrue(label.isNotBlank())
            assertTrue(message.isNotBlank())
        }
    }
}
