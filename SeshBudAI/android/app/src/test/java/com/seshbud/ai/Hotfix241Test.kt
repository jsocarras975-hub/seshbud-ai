package com.seshbud.ai

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.4.1 Wave 1 hotfix logic tests (pure JVM). */
class Hotfix241Test {

    @Test fun scannerExtractionEnvelopePopulatesDraft() {
        val parse = Hotfix241.scanDraftFromMap(mapOf(
            "extraction" to mapOf(
                "strain" to "Gelato", "thcPercent" to 24.5,
                "cbdPercent" to 0.1,
                "terpenes" to listOf("myrcene", "limonene"),
                "weightGrams" to 3.5, "confidence" to 0.88),
            "manualEntry" to false))
        assertFalse(parse.manualEntry)
        assertEquals("Gelato", parse.draft.strain)
        assertEquals("24.5", parse.draft.thcPercent)
        assertEquals("0.1", parse.draft.cbdPercent)
        assertEquals("myrcene, limonene", parse.draft.terpenes)
        assertEquals("3.5", parse.draft.grams)
        assertTrue(Hotfix241.scanStatus(parse).contains("Read"))
    }

    @Test fun scannerEmptyAndManualEntryFeedback() {
        val empty = Hotfix241.scanDraftFromMap(mapOf(
            "extraction" to emptyMap<String, Any?>(),
            "manualEntry" to true))
        assertTrue(empty.draft.isEmpty)
        assertTrue(empty.manualEntry)
        assertTrue(Hotfix241.scanStatus(empty)
            .contains("type them in below"))
        // Tolerant legacy envelopes still parse.
        val legacy = Hotfix241.scanDraftFromMap(mapOf(
            "label" to mapOf("strainName" to "OG", "thc" to "20%")))
        assertEquals("OG", legacy.draft.strain)
        assertEquals("20", legacy.draft.thcPercent)
    }

    @Test fun terpeneArrayAndExplicitNullPayload() {
        val blank = Hotfix241.chemPayloadMap("", "", "", "")
        assertEquals(JsonNull, blank["thcPercent"])
        assertEquals(JsonNull, blank["cbdPercent"])
        assertEquals(JsonNull, blank["terpenes"])
        assertEquals(JsonNull, blank["pricePerGram"])
        val filled = Hotfix241.chemPayloadMap(
            "24.5", "", "Myrcene, Limonene, caryophyllene", "")
        assertEquals(24.5, filled["thcPercent"])
        assertEquals(listOf("Myrcene", "Limonene", "caryophyllene"),
            filled["terpenes"])
        assertEquals(JsonNull, filled["pricePerGram"])
        val stash = Hotfix241.stashPayloadMap(
            "Gelato", "3.5", "flower", "", "", "", "myrcene", "")
        assertEquals(listOf("myrcene"), stash["terpenes"])
        assertEquals(JsonNull, stash["thcPercent"])
    }

    @Test fun chicagoEveningDoseStaysLocalToday() {
        // 2026-12-31T01:00Z is Dec 30, 19:00 in Chicago (CST).
        val logged = java.time.Instant.parse("2026-12-31T01:00:00Z")
            .toEpochMilli()
        // 2026-12-31T05:30Z is still Dec 30, 23:30 in Chicago.
        val now = java.time.Instant.parse("2026-12-31T05:30:00Z")
            .toEpochMilli()
        assertEquals("2026-12-30",
            Hotfix241.localDateString(logged, "America/Chicago"))
        assertTrue(Hotfix241.isLocalToday(logged, now, "America/Chicago"))
        assertEquals("19:00",
            Hotfix241.localTimeLabel(logged, "America/Chicago"))
        val kept = Hotfix241.filterLocalToday(
            listOf(logged, logged - 86_400_000L), now,
            "America/Chicago") { it }
        assertEquals(listOf(logged), kept)
        // After local midnight it is no longer today.
        val afterMidnight = java.time.Instant
            .parse("2026-12-31T06:30:00Z").toEpochMilli()
        assertFalse(Hotfix241.isLocalToday(
            logged, afterMidnight, "America/Chicago"))
    }

    @Test fun settingsPayloadTimezoneAndSafeSubset() {
        val settings = SeshSettings()
        val full = settings.toPayloadMap("America/Chicago")
        assertEquals("America/Chicago", full["timezone"])
        assertEquals("ultra", full["depthIntensity"])
        assertTrue(full.containsKey("voice"))
        val subset = settings.toSyncPayloadMap()
        for (key in Hotfix241.safeSubsetExcludedKeys) {
            assertFalse("subset must exclude $key", subset.containsKey(key))
        }
        assertEquals("dark", subset["colorMode"])
    }

    @Test fun settingsSyncBothFailIsPlainLocalOnly() {
        assertEquals(Hotfix241.SettingsSyncOutcome.SYNCED,
            Hotfix241.settingsSyncOutcome(true, false))
        assertEquals(Hotfix241.SettingsSyncOutcome.SYNCED_SUBSET,
            Hotfix241.settingsSyncOutcome(false, true))
        assertEquals(Hotfix241.SettingsSyncOutcome.LOCAL_ONLY,
            Hotfix241.settingsSyncOutcome(false, false))
        assertTrue(Hotfix241.SETTINGS_SYNC_FAILED_MESSAGE
            .contains("saved on this phone", ignoreCase = true))
        assertTrue(Hotfix241.SETTINGS_SYNC_FAILED_MESSAGE
            .contains("will retry"))
    }

    @Test fun orbitSpringBackSingleClockDomain() {
        // Frame clock and last-interact share uptime millis.
        assertTrue(Hotfix241.shouldOrbitSpringBack(
            frameMs = 100_000L, lastInteractMs = 90_000L,
            dragging = false, velYaw = 0f, velPitch = 0f,
            yaw = 0.4f, pitch = 0f))
        assertFalse(Hotfix241.shouldOrbitSpringBack(
            frameMs = 100_000L, lastInteractMs = 99_000L,
            dragging = false, velYaw = 0f, velPitch = 0f,
            yaw = 0.4f, pitch = 0f))
        assertFalse(Hotfix241.shouldOrbitSpringBack(
            frameMs = 100_000L, lastInteractMs = 90_000L,
            dragging = true, velYaw = 0f, velPitch = 0f,
            yaw = 0.4f, pitch = 0f))
        assertFalse(Hotfix241.shouldOrbitSpringBack(
            frameMs = 100_000L, lastInteractMs = 90_000L,
            dragging = false, velYaw = 0.1f, velPitch = 0f,
            yaw = 0.4f, pitch = 0f))
        assertFalse(Hotfix241.shouldOrbitSpringBack(
            frameMs = 100_000L, lastInteractMs = 90_000L,
            dragging = false, velYaw = 0f, velPitch = 0f,
            yaw = 0f, pitch = 0f))
    }

    @Test fun queueEvictionPermanent4xxOnly() {
        assertTrue(Hotfix241.isPermanentQueueFailure(400))
        assertTrue(Hotfix241.isPermanentQueueFailure(404))
        assertTrue(Hotfix241.isPermanentQueueFailure(422))
        assertFalse(Hotfix241.isPermanentQueueFailure(401))
        assertFalse(Hotfix241.isPermanentQueueFailure(429))
        assertFalse(Hotfix241.isPermanentQueueFailure(500))
        assertFalse(Hotfix241.isPermanentQueueFailure(null))
        val msg = Hotfix241.queueDropMessage(
            """{"method":"flower","amountLabel":"1 bowl","strainName":"Gelato"}""",
            422)
        assertTrue(msg.contains("Gelato"))
        assertTrue(msg.contains("422"))
        assertTrue(msg.contains("Dropped"))
    }

    @Test fun accountScopeAndLegacyClaim() {
        val a = Hotfix241.accountScopeFor("user-a@example.com")
        val b = Hotfix241.accountScopeFor("user-b@example.com")
        assertTrue(a.isNotBlank())
        assertFalse(a == b)
        assertEquals(a, Hotfix241.accountScopeFor(" User-A@Example.com "))
        assertEquals("", Hotfix241.accountScopeFor("  "))
        assertEquals("toolkit_pins_$a",
            Hotfix241.scopedPrefKey("toolkit_pins", a))
        assertTrue(Hotfix241.mayClaimLegacy("", a))
        assertTrue(Hotfix241.mayClaimLegacy(a, a))
        assertFalse(Hotfix241.mayClaimLegacy(a, b))
        assertFalse(Hotfix241.mayClaimLegacy("", ""))
    }

    @Test fun galleryMigrationCopyVerifyIdempotent() {
        val root = Files.createTempDirectory("seshbud-gallery-test")
            .toFile()
        try {
            val legacy = File(root, "seshbud_gallery").apply { mkdirs() }
            File(legacy, "a.jpg").writeBytes(ByteArray(100) { 1 })
            File(legacy, "b.png").writeBytes(ByteArray(50) { 2 })
            val scoped = File(legacy, "scope123")
            val first = Hotfix241.migrateGalleryFiles(legacy, scoped)
            assertEquals(2, first.copied)
            assertTrue(first.verified)
            assertEquals(2, first.legacyCount)
            // Legacy originals are never deleted.
            assertTrue(File(legacy, "a.jpg").isFile)
            assertTrue(File(scoped, "a.jpg").isFile)
            val second = Hotfix241.migrateGalleryFiles(legacy, scoped)
            assertEquals(0, second.copied)
            assertEquals(2, second.alreadyPresent)
            assertTrue(second.verified)
            // A different scoped file is never overwritten.
            val scoped2 = File(legacy, "scope999").apply { mkdirs() }
            File(scoped2, "a.jpg").writeBytes(ByteArray(7) { 9 })
            val third = Hotfix241.migrateGalleryFiles(legacy, scoped2)
            assertTrue(third.verified)
            assertEquals(7L, File(scoped2, "a.jpg").length())
            assertEquals(100L, File(scoped2, "a.migrated.jpg").length())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun pinLockoutLogicAndCountdown() {
        assertEquals(0L, Hotfix241.pinLockoutDelayMs(4))
        assertEquals(30_000L, Hotfix241.pinLockoutDelayMs(5))
        assertEquals(60_000L, Hotfix241.pinLockoutDelayMs(6))
        assertEquals(300_000L, Hotfix241.pinLockoutDelayMs(20))
        assertEquals(12_000L,
            Hotfix241.pinLockoutRemainingMs(100_000L, 88_000L))
        assertEquals(0L, Hotfix241.pinLockoutRemainingMs(100_000L, 200_000L))
        assertTrue(Hotfix241.pinLockoutMessage(12_000L).contains("12s"))
    }

    @Test fun seshCardBackHonorsHideToggles() {
        val shown = Hotfix241.seshCardBackLines(
            "Gelato", "Chill", "1h", "Poster", "10mg",
            hideStrain = false, hideMg = false)
        assertTrue(shown.any { it.contains("Gelato") })
        assertTrue(shown.any { it.contains("10mg") })
        val hidden = Hotfix241.seshCardBackLines(
            "Gelato", "Chill", "1h", "Poster", "10mg",
            hideStrain = true, hideMg = true)
        assertFalse(hidden.any { it.contains("Gelato") })
        assertFalse(hidden.any { it.contains("10mg") })
        assertTrue(hidden.any { it.contains("hidden") })
    }

    @Test fun spendRunwayAndEdibleConsistency() {
        val now = 1_700_000_000_000L
        val items = listOf(
            Triple(3.5, 10.0, now - 86_400_000L),
            Triple(2.0, 5.0, now - 30 * 86_400_000L),
            Triple(1.0, 10.0, now + 86_400_000L), // future: excluded
            Triple(1.0, null, now))
        assertEquals(35.0, Hotfix241.weeklyAddedValue(items, now), 0.001)
        assertTrue(Hotfix241.valueConsumedLabel(12.5)
            .contains("value consumed"))
        assertTrue(V2Logic.budgetLabel(120.0, 100.0).contains("added"))
        // Edibles do not count toward gram runway.
        assertEquals(5.0, Hotfix241.runwayGrams(listOf(
            "flower" to 3.5, "edible" to 20.0, "vape" to 1.5)), 0.001)
        assertEquals(10, Hotfix241.estimatedRunwayDays(5.0, 0.5))
        assertNull(Hotfix241.estimatedRunwayDays(5.0, 0.0))
        assertNull(Hotfix241.estimatedRunwayDays(0.0, 0.5))
    }

    @Test fun hydrationQuietHoursAndActiveSeshOnly() {
        assertTrue(Hotfix241.isQuietHour(22))
        assertTrue(Hotfix241.isQuietHour(0))
        assertTrue(Hotfix241.isQuietHour(7))
        assertFalse(Hotfix241.isQuietHour(8))
        assertFalse(Hotfix241.isQuietHour(21))
        assertTrue(Hotfix241.shouldShowHydration(
            enabled = true, activeSesh = true, localHour = 15))
        assertFalse(Hotfix241.shouldShowHydration(
            enabled = true, activeSesh = false, localHour = 15))
        assertFalse(Hotfix241.shouldShowHydration(
            enabled = true, activeSesh = true, localHour = 23))
        assertFalse(Hotfix241.shouldShowHydration(
            enabled = false, activeSesh = true, localHour = 15))
    }

    @Test fun windDownAndPomodoroCompletion() {
        assertTrue(Hotfix241.windDownComplete(1_000L, 1_000L))
        assertFalse(Hotfix241.windDownComplete(2_000L, 1_000L))
        assertFalse(Hotfix241.windDownComplete(null, 1_000L))
        val (left, done) = Hotfix241.pomodoroRestore(
            running = true, endMs = 61_000L,
            storedRemainingSec = 1500, nowMs = 1_000L)
        assertEquals(60, left)
        assertFalse(done)
        val (left2, done2) = Hotfix241.pomodoroRestore(
            running = true, endMs = 1_000L,
            storedRemainingSec = 1500, nowMs = 5_000L)
        assertEquals(0, left2)
        assertTrue(done2)
        val (left3, done3) = Hotfix241.pomodoroRestore(
            running = false, endMs = 0L,
            storedRemainingSec = 42, nowMs = 5_000L)
        assertEquals(42, left3)
        assertFalse(done3)
    }

    @Test fun discreetSaveLabels() {
        assertEquals("Pictures/Notes", Hotfix241.discreetSaveFolder(true))
        assertEquals("Pictures/SeshBud", Hotfix241.discreetSaveFolder(false))
        assertTrue(Hotfix241.discreetSaveName(true, 123L, "jpg")
            .startsWith("note_"))
        assertFalse(Hotfix241.discreetSaveLabel(true).contains("SeshBud"))
    }

    @Test fun galleryListAndChatActionParsers() {
        val gallery = Hotfix241.parseGalleryListMap(mapOf(
            "images" to listOf(mapOf(
                "id" to "abc", "file_name" to "x.jpg",
                "favorite" to true, "tags" to listOf("bud")))))
        assertEquals(1, gallery.size)
        assertEquals("x.jpg", gallery[0].fileName)
        assertTrue(gallery[0].favorite)
        val actions = Hotfix241.parseProposedActionsMap(mapOf(
            "id" to "1", "type" to "log_dose", "label" to "Log it",
            "payload" to mapOf("method" to "edible", "mg" to 10),
            "requiresConfirmation" to true))
        assertEquals(1, actions.size)
        assertEquals("log_dose", actions[0].type)
        assertTrue(actions[0].payloadJson.contains("edible"))
    }
}
