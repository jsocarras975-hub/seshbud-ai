package com.seshbud.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.6.0 Wave 3 — onset bands, warnings, COA, cure, vape, settings. */
class Wave3LogicTest {

    private val t0 = 1_700_000_000_000L

    @Test
    fun onsetBandsCoverAllMethodsWithOrderedRanges() {
        assertEquals(
            setOf("edible", "smoke", "vape", "dab", "tincture"),
            Wave3Logic.onsetBands.keys)
        Wave3Logic.onsetBands.values.forEach { band ->
            assertTrue(band.method, band.onsetStartMin < band.onsetEndMin)
            assertTrue(band.method, band.peakStartMin < band.peakEndMin)
            assertTrue(band.method, band.tailStartMin < band.tailEndMin)
            assertTrue(band.method, band.onsetStartMin <= band.peakStartMin)
            assertTrue(band.method, band.peakEndMin <= band.tailEndMin)
            assertTrue(band.describe().contains("Everyone's different"))
        }
        // App methods map onto bands.
        assertEquals("smoke", Wave3Logic.bandMethod("flower"))
        assertEquals("edible", Wave3Logic.bandMethod("edible"))
        assertEquals("vape", Wave3Logic.bandMethod("vape"))
        assertEquals("dab", Wave3Logic.bandMethod("dab"))
        assertEquals("tincture", Wave3Logic.bandMethod("tincture"))
        assertEquals("smoke", Wave3Logic.bandMethod("other"))
        assertEquals("smoke", Wave3Logic.bandMethod(null))
        // Edibles are the slow ones.
        assertTrue(Wave3Logic.bandFor("edible").onsetEndMin >
            Wave3Logic.bandFor("smoke").onsetEndMin)
    }

    @Test
    fun stackedCurveSamplingHasUncertaintyBand() {
        val doses = listOf(
            Wave3Logic.DoseInput("edible", t0, 10.0),
            Wave3Logic.DoseInput("vape", t0 + 60 * 60_000L, null))
        val samples = Wave3Logic.sampleStack(
            doses, t0, t0 + 8 * 3_600_000L, stepMinutes = 15)
        assertTrue(samples.size > 20)
        samples.forEach { point ->
            assertTrue(point.low <= point.high)
            assertTrue(point.low >= 0.0)
        }
        // Nothing before the first dose; something inside the window.
        assertEquals(0.0, Wave3Logic.stackedBandAt(doses, t0 - 60_000L).high, 0.001)
        val mid = Wave3Logic.stackedBandAt(doses, t0 + 150 * 60_000L)
        assertTrue(mid.high > 0.5)
        assertTrue(mid.high > mid.low) // uncertainty is real
        // Stacking two doses beats one.
        val single = Wave3Logic.stackedBandAt(
            listOf(doses[0]), t0 + 150 * 60_000L)
        assertTrue(mid.high > single.high)
        // mg scales amplitude gently and bounded.
        assertEquals(1.0, Wave3Logic.doseAmplitude(null), 0.001)
        assertTrue(Wave3Logic.doseAmplitude(40.0) >
            Wave3Logic.doseAmplitude(10.0))
        assertTrue(Wave3Logic.doseAmplitude(10_000.0) <= 3.0)
    }

    @Test
    fun antiDoubleDoseWarningRespectsPeakWindowAndBuffer() {
        val prior = listOf(Wave3Logic.DoseInput("edible", t0, 10.0))
        // Planned 60 min later: inside typical strongest window.
        val soon = Wave3Logic.DoseInput(
            "edible", t0 + 60 * 60_000L, 10.0, planned = true)
        val warning = Wave3Logic.antiDoubleDoseWarning(soon, prior, 90)
        assertNotNull(warning)
        assertTrue(warning!!.contains("Everyone's different"))
        // Planned after peak-end (240) + buffer (90) = 330 min: quiet.
        val later = Wave3Logic.DoseInput(
            "edible", t0 + 331 * 60_000L, 10.0, planned = true)
        assertNull(Wave3Logic.antiDoubleDoseWarning(later, prior, 90))
        // Bigger buffer extends the warning window.
        assertNotNull(Wave3Logic.antiDoubleDoseWarning(later, prior, 180))
        // Non-edible planned / no prior edible: no warning.
        assertNull(Wave3Logic.antiDoubleDoseWarning(
            Wave3Logic.DoseInput("vape", t0 + 60_000L), prior, 90))
        assertNull(Wave3Logic.antiDoubleDoseWarning(soon, emptyList(), 90))
        assertNull(Wave3Logic.antiDoubleDoseWarning(
            soon, listOf(Wave3Logic.DoseInput("vape", t0)), 90))
    }

    @Test
    fun dailySoftCapWarnsOnlyAndZeroIsOff() {
        assertNull(Wave3Logic.softCapWarning(500.0, 100.0, 0.0))
        assertNull(Wave3Logic.softCapWarning(20.0, 10.0, 50.0))
        val warning = Wave3Logic.softCapWarning(45.0, 10.0, 50.0)
        assertNotNull(warning)
        assertTrue(warning!!.contains("nothing is blocked"))
        assertTrue(warning.contains("55mg"))
    }

    @Test
    fun groundTimelineUsesTypicalLanguageOnly() {
        val doses = listOf(
            Wave3Logic.DoseInput("edible", t0, 20.0, "gummy"),
            Wave3Logic.DoseInput("vape", t0 + 30 * 60_000L))
        val timeline = Wave3Logic.groundTimeline(
            doses, t0 + 90 * 60_000L)
        assertEquals(2, timeline.size)
        // Most recent first.
        assertEquals("vape", timeline[0].dose.method)
        assertEquals(60L, timeline[0].elapsedMinutes)
        timeline.forEach { entry ->
            val note = entry.typicalNote.lowercase()
            assertFalse(note.contains("past peak"))
            assertFalse(note.contains("descending"))
            assertFalse(note.contains("you are peaking"))
        }
        assertTrue(Wave3Logic.GROUND_EMERGENCY_GUIDANCE
            .contains("chest pain"))
        assertTrue(Wave3Logic.GROUND_EMERGENCY_GUIDANCE
            .contains("trouble breathing"))
        assertTrue(Wave3Logic.GROUND_EMERGENCY_GUIDANCE
            .contains("fainting"))
        assertTrue(Wave3Logic.GROUND_EMERGENCY_GUIDANCE
            .contains("harming yourself"))
        assertTrue(Wave3Logic.GROUND_EMERGENCY_GUIDANCE.contains("21+"))
        // Future/blank doses excluded.
        assertTrue(Wave3Logic.groundTimeline(
            listOf(Wave3Logic.DoseInput("vape", t0 + 999_999_999L)), t0)
            .isEmpty())
    }

    @Test
    fun coaUrlValidationShowsHostAndRejectsBadLinks() {
        val ok = Wave3Logic.validateCoaUrl(
            "https://lab.example.com/coa/abc123")
        assertTrue(ok.ok)
        assertEquals("lab.example.com", ok.host)
        assertFalse(Wave3Logic.validateCoaUrl(
            "http://lab.example.com/coa").ok)
        assertFalse(Wave3Logic.validateCoaUrl("not a link").ok)
        assertFalse(Wave3Logic.validateCoaUrl("").ok)
        assertFalse(Wave3Logic.validateCoaUrl(
            "https://user:pass@lab.example.com/coa").ok)
        assertFalse(Wave3Logic.validateCoaUrl(
            "https://localhost/coa").ok)
        assertFalse(Wave3Logic.validateCoaUrl(
            "https://192.168.1.5/coa").ok)
        assertFalse(Wave3Logic.validateCoaUrl(
            "javascript:alert(1)").ok)
    }

    @Test
    fun coaTextParseReadsLabFields() {
        val parsed = Wave3Logic.parseCoaText(
            """
            Strain: Blue Dream
            THC 24.1%  CBD 0.8%
            Terpenes: myrcene, limonene, caryophyllene
            Batch: B-2026-114
            Lab: GreenLeaf Labs
            Test date: 2026-12-01
            """.trimIndent())
        assertEquals("Blue Dream", parsed.strain)
        assertEquals(24.1, parsed.thcPercent!!, 0.001)
        assertEquals(0.8, parsed.cbdPercent!!, 0.001)
        assertTrue(parsed.terpenes.any { it.equals("Myrcene", true) })
        assertTrue(parsed.terpenes.any { it.equals("Limonene", true) })
        assertEquals("B-2026-114", parsed.batch)
        assertEquals("GreenLeaf Labs", parsed.labName)
        assertEquals("2026-12-01", parsed.testDate)
        assertFalse(parsed.isEmpty)
        assertTrue(Wave3Logic.parseCoaText("hello world").isEmpty)
        assertTrue(Wave3Logic.parseCoaText(null).isEmpty)
    }

    @Test
    fun coaEnvelopeParseMatchesSharedSpec() {
        val (parsed, manual) = Wave3Logic.coaFromMap(mapOf(
            "extraction" to mapOf(
                "strain" to "Gelato", "thcPercent" to 22.5,
                "cbdPercent" to 0.4,
                "terpenes" to listOf("limonene", "linalool"),
                "batch" to "G-9", "labName" to "LabCo",
                "testDate" to "2026-11-20", "confidence" to 0.92),
            "sourceUrl" to "https://lab.example.com/x",
            "manualEntry" to false))
        assertFalse(manual)
        assertEquals("Gelato", parsed.strain)
        assertEquals(22.5, parsed.thcPercent!!, 0.001)
        assertEquals(listOf("limonene", "linalool"), parsed.terpenes)
        assertEquals("G-9", parsed.batch)
        assertEquals(0.92, parsed.confidence!!, 0.001)
        val (empty, manualEmpty) = Wave3Logic.coaFromMap(
            mapOf("extraction" to emptyMap<String, Any?>(),
                "manualEntry" to true))
        assertTrue(empty.isEmpty)
        assertTrue(manualEmpty)
    }

    @Test
    fun cureScheduleBurpDueQuietHoursAndHumidity() {
        val entry = Wave3Logic.CureEntry(
            id = "c1", stashId = "s1", strain = "Gelato",
            startMs = t0, burpIntervalHours = 24)
        // Due exactly 24h later (quiet hours off: start == end).
        assertEquals(t0 + 24 * 3_600_000L,
            Wave3Logic.nextBurpDueMs(entry, 0, 0, "UTC"))
        assertFalse(Wave3Logic.burpDue(
            entry, t0 + 23 * 3_600_000L, 0, 0, "UTC"))
        assertTrue(Wave3Logic.burpDue(
            entry, t0 + 24 * 3_600_000L, 0, 0, "UTC"))
        // After a burp, the clock restarts from the burp.
        val burped = entry.copy(lastBurpMs = t0 + 30 * 3_600_000L)
        assertEquals(t0 + 54 * 3_600_000L,
            Wave3Logic.nextBurpDueMs(burped, 0, 0, "UTC"))
        // Quiet hours slide a 3am due time to 8am.
        assertTrue(Wave3Logic.inQuietHours(3, 22, 8))
        assertFalse(Wave3Logic.inQuietHours(12, 22, 8))
        assertFalse(Wave3Logic.inQuietHours(3, 0, 0))
        val night = Wave3Logic.CureEntry(
            id = "c2", startMs =
                java.time.Instant.parse("2026-01-01T03:00:00Z")
                    .toEpochMilli(),
            burpIntervalHours = 24)
        val shifted = Wave3Logic.nextBurpDueMs(night, 22, 8, "UTC")
        assertEquals(
            java.time.Instant.parse("2026-01-02T08:00:00Z").toEpochMilli(),
            shifted)
        // Humidity target 58-62.
        assertTrue(Wave3Logic.humidityStatus(60).contains("inside"))
        assertTrue(Wave3Logic.humidityStatus(50).contains("below"))
        assertTrue(Wave3Logic.humidityStatus(70).contains("above"))
        assertTrue(Wave3Logic.humidityStatus(null).contains("58"))
        // Freshness age.
        assertEquals(10L, Wave3Logic.cureAgeDays(
            t0, t0 + 10 * 86_400_000L))
        assertTrue(Wave3Logic.freshnessLabel(t0, t0).contains("today"))
        assertTrue(Wave3Logic.freshnessLabel(
            t0, t0 + 20 * 86_400_000L).contains("2w"))
    }

    @Test
    fun curePayloadRoundTrips() {
        val entry = Wave3Logic.CureEntry(
            id = "c1", stashId = "s1", strain = "Gelato",
            startMs = t0, burpIntervalHours = 12,
            lastBurpMs = t0 + 3_600_000L,
            humidity = listOf(Wave3Logic.HumidityLog(t0, 60)),
            notes = "jar A")
        val payload = Wave3Logic.curePayloadMap(entry) +
            mapOf("id" to entry.id)
        val back = Wave3Logic.cureFromMap(payload)
        assertNotNull(back)
        assertEquals("Gelato", back!!.strain)
        assertEquals(12, back.burpIntervalHours)
        assertEquals(1, back.humidity.size)
        assertEquals(60, back.humidity[0].percent)
        val list = Wave3Logic.cureListFromMap(
            mapOf("items" to listOf(payload)))
        assertEquals(1, list.size)
    }

    @Test
    fun vapeStepsAndDabTimerStateLogic() {
        assertEquals(listOf(170, 185, 200, 215),
            Wave3Logic.normalizeVapeSteps(listOf(215, 170, 185, 200, 170)))
        assertEquals(listOf(120, 230),
            Wave3Logic.normalizeVapeSteps(listOf(50, 999)))
        assertEquals(Wave3Logic.defaultVapeStepsC,
            Wave3Logic.normalizeVapeSteps(emptyList()))
        var state = Wave3Logic.VapeStepState(
            0, t0 + 120_000L, 120, running = true)
        assertEquals(120L, Wave3Logic.vapeStepRemainingSec(state, t0))
        // Not yet finished: same state.
        assertEquals(state, Wave3Logic.vapeStepAdvance(state, 4, t0 + 1_000L))
        // Finished: advance with a fresh deadline.
        val next = Wave3Logic.vapeStepAdvance(state, 4, t0 + 120_000L)
        assertNotNull(next)
        assertEquals(1, next!!.stepIndex)
        // Last step finishing completes the session.
        state = Wave3Logic.VapeStepState(3, t0, 120, running = true)
        assertNull(Wave3Logic.vapeStepAdvance(state, 4, t0 + 1L))

        var dab = Wave3Logic.dabStartHeat(
            Wave3Logic.DabState(heatSeconds = 45, coolSeconds = 30), t0)
        assertEquals(Wave3Logic.DabPhase.HEATING, dab.phase)
        assertEquals(45L, Wave3Logic.dabRemainingSec(dab, t0))
        dab = Wave3Logic.dabTick(dab, t0 + 45_000L)
        assertEquals(Wave3Logic.DabPhase.COOLING, dab.phase)
        dab = Wave3Logic.dabTick(dab, t0 + 75_000L)
        assertEquals(Wave3Logic.DabPhase.READY, dab.phase)
        // READY is sticky; glow is real-state driven.
        assertEquals(Wave3Logic.DabPhase.READY,
            Wave3Logic.dabTick(dab, t0 + 999_000L).phase)
        assertEquals(0f, Wave3Logic.dabHeatGlow(
            Wave3Logic.DabState(), t0), 0.001f)
        assertTrue(Wave3Logic.dabHeatGlow(
            Wave3Logic.dabStartHeat(Wave3Logic.DabState(), t0),
            t0 + 44_000L) > 0.9f)
    }

    @Test
    fun settingsNormalizeAndEnforcementHelpers() {
        assertEquals(0, Wave3Logic.normalizeAutoLockMinutes(-5))
        assertEquals(120, Wave3Logic.normalizeAutoLockMinutes(999))
        assertEquals(5, Wave3Logic.normalizeAutoLockMinutes(5))
        assertTrue(Wave3Logic.shouldRelock(1L, 0))
        assertFalse(Wave3Logic.shouldRelock(0L, 0))
        assertFalse(Wave3Logic.shouldRelock(4 * 60_000L, 5))
        assertTrue(Wave3Logic.shouldRelock(6 * 60_000L, 5))
        assertFalse(Wave3Logic.shouldRelock(-1L, 5))

        assertEquals("imperial", Wave3Logic.normalizeUnits("Imperial"))
        assertEquals("metric", Wave3Logic.normalizeUnits("bogus"))
        assertEquals("EUR", Wave3Logic.normalizeCurrency("eur"))
        assertEquals("USD", Wave3Logic.normalizeCurrency("dollars"))
        assertEquals("€12", Wave3Logic.moneyLabel(12.0, "EUR"))
        assertEquals("$12.50", Wave3Logic.moneyLabel(12.5, "USD"))
        assertEquals("28.3g", Wave3Logic.weightLabel(28.3, "metric"))
        assertTrue(Wave3Logic.weightLabel(28.349523125, "imperial")
            .startsWith("1.00 oz"))
        assertEquals("170°C", Wave3Logic.tempLabel(170, "metric"))
        assertEquals("338°F", Wave3Logic.tempLabel(170, "imperial"))

        assertEquals(0.0, Wave3Logic.normalizeDailySoftCapMg(0.0), 0.001)
        assertEquals(0.0, Wave3Logic.normalizeDailySoftCapMg(-3.0), 0.001)
        assertEquals(90, Wave3Logic.normalizeRedoseBufferMinutes(90))
        assertEquals("auto", Wave3Logic.normalizeShaderBudget("bogus"))
        assertEquals("+15550101234",
            Wave3Logic.normalizeContactPhone("+1 (555) 010-1234"))
        assertEquals("", Wave3Logic.normalizeContactPhone("123"))
        assertEquals("", Wave3Logic.normalizeContactPhone(null))

        val effective = Wave3Logic.effectiveContext(
            stash = true, journal = true, sesh = true,
            checkins = true, memories = true,
            excludeJournal = true, excludeStash = false,
            autoMemory = true, pauseAutoMemory = true)
        assertFalse(effective.journal)
        assertTrue(effective.stash)
        assertFalse(effective.autoMemory)
    }

    @Test
    fun shaderBudgetOverridesAdaptiveGuard() {
        assertEquals(1, Wave3Logic.effectiveAdaptiveLevel("auto", 1))
        assertEquals(2, Wave3Logic.effectiveAdaptiveLevel("performance", 0))
        assertEquals(0, Wave3Logic.effectiveAdaptiveLevel("quality", 2))
        assertTrue(
            Wave3Logic.particleCountWithBudget("ultra", 0, "performance") <
                Wave3Logic.particleCountWithBudget("ultra", 0, "auto"))
        assertTrue(
            Wave3Logic.particleCountWithBudget("ultra", 2, "quality") >
                Wave3Logic.particleCountWithBudget("ultra", 2, "auto"))
        assertEquals(0,
            Wave3Logic.particleCountWithBudget("off", 0, "quality"))
    }

    @Test
    fun wave3SettingsPayloadContract() {
        val settings = SeshSettings(
            autoLockTimeoutMinutes = 15, pauseAutoMemory = true,
            excludeJournalFromContext = true,
            excludeStashFromContext = true,
            unitsSystem = "imperial", currencyCode = "EUR",
            dailySoftCapMg = 50.0, redoseBufferMinutes = 120,
            shaderBudget = "performance",
            groundMeContactName = "RJ",
            groundMeContactPhone = "+15550101234")
        val full = settings.toPayloadMap("America/Chicago")
        for (key in Wave3Logic.wave3SettingsKeys) {
            assertTrue("full payload missing $key", full.containsKey(key))
        }
        assertEquals(15, full["autoLockTimeoutMinutes"])
        assertEquals("imperial", full["unitsSystem"])
        // Phone is local-only: absent from full AND subset payloads.
        assertFalse(full.containsKey(Wave3Logic.GROUND_PHONE_KEY))
        val subset = settings.toSyncPayloadMap()
        for (key in Wave3Logic.wave3SettingsKeys) {
            assertFalse("subset must exclude $key", subset.containsKey(key))
        }
        assertFalse(subset.containsKey(Wave3Logic.GROUND_PHONE_KEY))
        for (key in Hotfix241.safeSubsetExcludedKeys) {
            assertFalse("subset leaked $key", subset.containsKey(key))
        }
        // Exclusions apply to synced context sources.
        @Suppress("UNCHECKED_CAST")
        val cs = full["contextSources"] as Map<String, Any?>
        assertEquals(false, cs["journal"])
        assertEquals(false, cs["stash"])
        @Suppress("UNCHECKED_CAST")
        val csSubset = subset["contextSources"] as Map<String, Any?>
        assertEquals(false, csSubset["journal"])
        assertEquals(false, csSubset["stash"])
    }

    @Test
    fun toolkitCatalogCompleteness() {
        assertEquals(
            emptyList<String>(),
            Wave3Logic.catalogProblems(
                ToolkitLogic.catalog, ToolkitLogic.categories))
        assertEquals(15, ToolkitLogic.catalog.size)
        for (id in Wave3Logic.wave3ToolIds) {
            assertNotNull(id, ToolkitLogic.toolById(id))
            assertTrue(id, ToolkitLogic.filterTools(id, null)
                .any { it.id == id } ||
                ToolkitLogic.matchesQuery(
                    ToolkitLogic.toolById(id)!!,
                    ToolkitLogic.toolById(id)!!.title))
        }
        // Search finds the new tools by plain words.
        assertTrue(ToolkitLogic.filterTools("ground", null)
            .any { it.id == "groundme" })
        assertTrue(ToolkitLogic.filterTools("cure burp", null)
            .any { it.id == "cure" })
        assertTrue(ToolkitLogic.filterTools("dab", null)
            .any { it.id == "vape" })
        assertTrue(ToolkitLogic.filterTools("simulator", null)
            .any { it.id == "onset" })
        // Live badges for Wave 3 tools.
        fun badge(id: String) = ToolkitLogic.statusBadge(
            id = id, edibleRunning = false, edibleLeftSec = 0,
            breathing = false, breathCycles = 0,
            windRunning = false, windLeftMs = 0,
            roulettePick = null, cardReady = false,
            artReady = false, artBusy = false,
            cureBurpDue = true, onsetWarning = true,
            vapeRunning = true, vapeLabel = "Cooling 12s")
        assertEquals("🫙 Burp due", badge("cure"))
        assertEquals("📈 Stacking heads-up", badge("onset"))
        assertEquals("♨️ Cooling 12s", badge("vape"))
    }
}
