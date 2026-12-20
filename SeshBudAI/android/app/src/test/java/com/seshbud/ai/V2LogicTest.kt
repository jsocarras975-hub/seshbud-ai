package com.seshbud.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V2LogicTest {

    @Test fun dedupeActionsByIdAndCap() {
        val actions = listOf(
            ProposedAction("1", "log_dose", "Log it"),
            ProposedAction("1", "log_dose", "Log it again"),
            ProposedAction("", "start_sesh", "Start"),
            ProposedAction("", "start_sesh", "Start"),
            ProposedAction("2", "x", ""),
            ProposedAction("3", "y", "Why"),
            ProposedAction("4", "z", "Zed"),
            ProposedAction("5", "w", "Double")
        )
        val deduped = V2Logic.dedupeActions(actions)
        assertEquals(listOf("1", "", "3", "4"), deduped.map { it.id })
    }

    @Test fun edibleGuardrailWarnsAndScales() {
        assertFalse(V2Logic.edibleGuardrail("smoked a bowl").warn)
        assertTrue(V2Logic.edibleGuardrail("took a gummy").warn)
        assertTrue(V2Logic.edibleGuardrail("ate a 100mg edible")
            .message.contains("big edible"))
        val stacked = V2Logic.edibleGuardrail(
            "another edible?", minutesSinceLastEdible = 30, waitMinutes = 120)
        assertTrue(stacked.message.contains("30m ago"))
        assertEquals(25.0, V2Logic.extractMg("about 25 mg")!!, 0.001)
        assertNull(V2Logic.extractMg("no dose here"))
        assertEquals(90L, V2Logic.edibleWaitLeftMinutes(0L, 30 * 60_000L, 120))
        assertNull(V2Logic.edibleWaitLeftMinutes(0L, 121 * 60_000L, 120))
        assertNull(V2Logic.edibleWaitLeftMinutes(null, 0L, 120))
    }

    @Test fun handsFreeAutoSendRules() {
        assertTrue(V2Logic.shouldAutoSend(
            true, "log a dose", 0L, 2_500L, 2, ""))
        assertFalse(V2Logic.shouldAutoSend(
            true, "log a dose", 0L, 1_500L, 2, ""))
        assertFalse(V2Logic.shouldAutoSend(
            false, "log a dose", 0L, 9_000L, 2, ""))
        assertFalse(V2Logic.shouldAutoSend(
            true, "log a dose", 0L, 9_000L, 2, "Log a dose"))
        assertFalse(V2Logic.shouldAutoSend(true, "x", 0L, 9_000L, 2, ""))
        assertTrue(V2Logic.shouldAutoListen(true, true, true, false, false))
        assertFalse(V2Logic.shouldAutoListen(true, true, true, true, false))
        assertFalse(V2Logic.shouldAutoListen(true, false, true, false, false))
    }

    @Test fun personalizedPeakBlendsAndClamps() {
        assertEquals(90, V2Logic.personalizedPeakMinutes("edible", emptyList(), 90))
        val learned = V2Logic.personalizedPeakMinutes(
            "edible", listOf(60, 60, 60, 60), 90)
        assertTrue(learned in 60..75)
        assertEquals(30, V2Logic.personalizedPeakMinutes(
            "edible", listOf(5, 5, 5, 5, 5, 5), 90))
        assertTrue(V2Logic.personalizedPeakMinutes(
            "dab", listOf(300), 10) <= 45)
        assertEquals(45, V2Logic.onsetObservationMinutes(1_000L, 1_000L + 45 * 60_000L))
        assertNull(V2Logic.onsetObservationMinutes(1_000L, 11_000L))
        assertNull(V2Logic.onsetObservationMinutes(1_000L, 1_000L + 400 * 60_000L))
    }

    @Test fun onsetLevelUsesPeakOverrides() {
        val t0 = 1_700_000_000_000L
        val doses = listOf("edible" to t0)
        assertEquals(0.0, SeshBudLogic.onsetLevel(doses, t0 - 60_000L), 0.0001)
        val personalized = SeshBudLogic.onsetLevel(
            doses, t0 + 60 * 60_000L, mapOf("edible" to 60))
        val standard = SeshBudLogic.onsetLevel(doses, t0 + 60 * 60_000L)
        assertTrue(personalized > standard)
        assertTrue(personalized > 0.99)
    }

    @Test fun sweetSpotAndSpendMath() {
        assertEquals("Edible · 5mg–10mg · Blue Dream",
            V2Logic.sweetSpotHeadline("edible", 5.0, 10.0, "Blue Dream"))
        assertTrue(V2Logic.sweetSpotHeadline(null, null, null, null)
            .contains("Log a few more"))
        val items = listOf(3.5 to 10.0, 1.0 to null, 2.0 to 5.0)
        assertEquals(45.0, V2Logic.stashValue(items), 0.001)
        val now = 1_700_000_000_000L
        val dated = listOf(
            Triple(3.5, 10.0, now - 86_400_000L),
            Triple(2.0, 5.0, now - 30 * 86_400_000L),
            Triple(1.0, null, now))
        assertEquals(35.0, V2Logic.weeklySpend(dated, now), 0.001)
        assertTrue(V2Logic.budgetLabel(120.0, 100.0).contains("over"))
        assertTrue(V2Logic.budgetLabel(50.0, 100.0).contains("On track"))
        assertEquals("$12.50", V2Logic.formatMoney(12.5))
        assertEquals("Stash empty.", V2Logic.runwayLabel(0.0, 0))
        assertTrue(V2Logic.runwayLabel(7.0, null).contains("log a few doses"))
        assertTrue(V2Logic.runwayLabel(3.5, 0).contains("running low"))
        assertEquals("10.0g left (~14 days runway)", V2Logic.runwayLabel(10.0, 14))
        assertEquals("1.5g left (~1 day runway)", V2Logic.runwayLabel(1.5, 1))
    }

    @Test fun offlineQueueMergeDedupesAndCaps() {
        val a = V2Logic.QueuedDose("a", "{}", 100L)
        val b = V2Logic.QueuedDose("b", "{}", 200L)
        val merged = V2Logic.mergeQueue(listOf(b, a), listOf(a))
        assertEquals(listOf("a", "b"), merged.map { it.localId })
        assertEquals("", V2Logic.queuedLabel(0))
        assertTrue(V2Logic.queuedLabel(1).contains("1 dose"))
        assertTrue(V2Logic.queuedLabel(3).contains("3 doses"))
    }

    @Test fun pinHashingNeverStoresRaw() {
        assertTrue(V2Logic.isValidPin("1234"))
        assertFalse(V2Logic.isValidPin("123"))
        assertFalse(V2Logic.isValidPin("12a4"))
        val hash = V2Logic.hashPin("1234", "salt-one")
        assertTrue(hash.startsWith("pbkdf2$100000$"))
        assertFalse(hash.contains("1234"))
        assertTrue(V2Logic.pinMatches("1234", "salt-one", hash))
        assertFalse(V2Logic.pinMatches("9999", "salt-one", hash))
        assertFalse(V2Logic.pinMatches("1234", "salt-two", hash))
        assertFalse(V2Logic.pinMatches("1234", "salt-one", ""))
        // Legacy SHA-256 format remains accepted for existing users.
        val legacyDigest = java.security.MessageDigest.getInstance("SHA-256")
            .digest("salt-one:1234".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        assertTrue(V2Logic.pinMatches("1234", "salt-one", legacyDigest))
        assertFalse(V2Logic.pinMatches("9999", "salt-one", legacyDigest))
    }

    @Test fun galleryFilterAndTags() {
        assertEquals(listOf("poster", "daily art"),
            V2Logic.normalizeTags("Poster, daily art; #poster"))
        val meta = V2Logic.GalleryMeta(true, listOf("poster"))
        assertTrue(V2Logic.galleryMatches("art.jpg", meta, "All", ""))
        assertTrue(V2Logic.galleryMatches("art.jpg", meta, "Favorites", ""))
        assertTrue(V2Logic.galleryMatches("art.jpg", meta, "poster", "art"))
        assertFalse(V2Logic.galleryMatches("art.jpg", meta, "meme", ""))
        assertFalse(V2Logic.galleryMatches(
            "art.jpg", V2Logic.GalleryMeta(false, emptyList()), "Favorites", ""))
    }

    @Test fun seshCardPrivacyAndTemplates() {
        assertEquals("Receipt", V2Logic.normalizeCardTemplate("receipt"))
        assertEquals("Poster", V2Logic.normalizeCardTemplate("nope"))
        assertEquals(listOf("Blue Dream", "10mg", "1h 5m"),
            V2Logic.seshCardLines("Blue Dream", "10mg", "1h 5m",
                hideStrain = false, hideMg = false))
        assertEquals(listOf("A good sesh", "1h 5m"),
            V2Logic.seshCardLines("Blue Dream", "10mg", "1h 5m",
                hideStrain = true, hideMg = true))
        val v = V2Logic.terpeneRadarValue("Myrcene", "Blue Dream")
        assertTrue(v in 0.3f..1.0f)
        assertEquals(v, V2Logic.terpeneRadarValue("myrcene", "blue dream"))
        assertEquals(listOf("Myrcene", "Limonene"),
            V2Logic.parseTerpenes("Myrcene, Limonene / myrcene"))
    }

    @Test fun reminderAndDiscreetHelpers() {
        val midnight = 1_700_000_000_000L
        // 08:00 now, 20:00 reminder -> today.
        assertEquals(midnight + 20 * 3_600_000L,
            V2Logic.nextDailyTriggerMs(midnight, midnight + 8 * 3_600_000L, 20))
        // 21:00 now, 20:00 reminder -> tomorrow.
        assertEquals(midnight + 44 * 3_600_000L,
            V2Logic.nextDailyTriggerMs(midnight, midnight + 21 * 3_600_000L, 20))
        assertEquals("Daily Notes", V2Logic.notificationTitle(true, "🌿 Sesh"))
        assertEquals("🌿 Sesh", V2Logic.notificationTitle(false, "🌿 Sesh"))
        assertEquals("You have a reminder.",
            V2Logic.notificationText(true, "secret"))
    }

    @Test fun scannedLabelNormalization() {
        assertEquals(24.5, V2Logic.parseScannedNumber("24.5%")!!, 0.001)
        assertEquals(10.0, V2Logic.parseScannedNumber("$10.00")!!, 0.001)
        assertNull(V2Logic.parseScannedNumber("n/a"))
        assertNull(V2Logic.parseScannedNumber(null))
        assertEquals("vape", V2Logic.normalizeScanType("Cartridge"))
        assertEquals("edible", V2Logic.normalizeScanType("gummies"))
        assertEquals("dab", V2Logic.normalizeScanType("rosin"))
        assertEquals("flower", V2Logic.normalizeScanType("pre-roll"))
        assertEquals("flower", V2Logic.normalizeScanType(null))
    }
}
