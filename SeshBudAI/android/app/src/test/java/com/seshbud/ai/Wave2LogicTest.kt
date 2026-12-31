package com.seshbud.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.5.0 Wave 2 pure-logic tests. */
class Wave2LogicTest {

    private fun item(
        thumb: String? = null, full: String? = null
    ) = Hotfix241.GalleryListItem(
        id = "img-1", fileName = "a.jpg", favorite = false,
        tags = emptyList(), thumbUrl = thumb, fullUrl = full,
        hasThumb = thumb != null)

    // --- gallery cache key / legacy detection ---------------------------

    @Test fun cacheFileNameKeyedByIdAndVariant() {
        assertEquals("thumb_img-1.jpg",
            Wave2Logic.galleryCacheFileName("img-1", "thumb"))
        assertEquals("full_img-1.jpg",
            Wave2Logic.galleryCacheFileName("img-1", "full"))
        assertEquals("thumb_ABC_123.jpg",
            Wave2Logic.galleryCacheFileName("ABC_123", "THUMB"))
    }

    @Test fun cacheFileNameSanitizesAndRejects() {
        // Path traversal in an id can never escape the cache dir.
        val name = Wave2Logic.galleryCacheFileName("../../etc/passwd", "full")
        assertTrue(name != null && !name.contains("/") &&
            !name.contains(".."))
        assertNull(Wave2Logic.galleryCacheFileName("", "thumb"))
        assertNull(Wave2Logic.galleryCacheFileName("img-1", "medium"))
        assertNull(Wave2Logic.galleryCacheFileName("///", "thumb"))
    }

    @Test fun legacyDetection() {
        val usage = Wave2Logic.GalleryUsage(1, 10, 1000, 2_147_483_648L)
        // Live 2.1.0: images, no URLs, no usage.
        assertTrue(Wave2Logic.isLegacyGallery(listOf(item()), null))
        // New server with URLs + usage.
        assertFalse(Wave2Logic.isLegacyGallery(
            listOf(item("/v1/gallery/img-1/thumb?t=x",
                "/v1/gallery/img-1/content?t=x")), usage))
        // New server, old image without a thumbnail: fullUrl + usage
        // still present, so not legacy.
        assertFalse(Wave2Logic.isLegacyGallery(
            listOf(item(full = "/v1/gallery/img-1/content?t=x")), usage))
        // Empty gallery is never "legacy" (nothing to load slowly).
        assertFalse(Wave2Logic.isLegacyGallery(emptyList(), null))
    }

    @Test fun usageParsingAndFormatting() {
        val usage = Wave2Logic.parseUsageMap(mapOf(
            "usage" to mapOf(
                "count" to 12.0, "bytes" to 3_565_158.0,
                "maxCount" to 1000.0, "maxBytes" to 2_147_483_648.0)))
        assertEquals("12 of 1000 images · 3.4 MB of 2 GB",
            Wave2Logic.formatUsage(usage!!))
        // Absent on live backend -> null, count-only line, no fake quota.
        assertNull(Wave2Logic.parseUsageMap(mapOf("images" to emptyList<Any>())))
        assertEquals("3 cloud images", Wave2Logic.usageLine(null, 3))
        assertEquals("1 cloud image", Wave2Logic.usageLine(null, 1))
        assertNull(Wave2Logic.usageLine(null, null))
        // Malformed usage is rejected, not displayed.
        assertNull(Wave2Logic.parseUsageMap(mapOf(
            "usage" to mapOf("count" to 1.0))))
    }

    @Test fun formatBytesUnits() {
        assertEquals("0 B", Wave2Logic.formatBytes(0))
        assertEquals("512 B", Wave2Logic.formatBytes(512))
        assertEquals("1 KB", Wave2Logic.formatBytes(1024))
        assertEquals("255 KB", Wave2Logic.formatBytes(261_120))
        assertEquals("2 GB", Wave2Logic.formatBytes(2_147_483_648L))
    }

    @Test fun quotaMessageOnlyForQuotaCode() {
        val usage = Wave2Logic.GalleryUsage(
            1000, 2_147_483_648L, 1000, 2_147_483_648L)
        val msg = Wave2Logic.quotaMessage(
            "Gallery full — delete some images to save more.",
            "gallery_quota_exceeded", usage)
        assertTrue(msg!!.contains("Gallery full"))
        assertTrue(msg.contains("1000 of 1000 images"))
        assertNull(Wave2Logic.quotaMessage(
            "Boom", "something_else", usage))
        assertNull(Wave2Logic.quotaMessage("Boom", null, usage))
    }

    @Test fun thumbTargetSize() {
        assertEquals(320 to 240, Wave2Logic.thumbTargetSize(1280, 960))
        assertEquals(240 to 320, Wave2Logic.thumbTargetSize(960, 1280))
        // Never upscales.
        assertEquals(200 to 100, Wave2Logic.thumbTargetSize(200, 100))
        assertEquals(0 to 0, Wave2Logic.thumbTargetSize(0, 100))
    }

    // --- password reset ---------------------------------------------------

    @Test fun resetTokenParsing() {
        assertEquals("abc123token",
            Wave2Logic.parseResetToken("abc123token"))
        assertEquals("abc123token", Wave2Logic.parseResetToken(
            "https://example.com/reset?reset=abc123token"))
        assertEquals("abc123token", Wave2Logic.parseResetToken(
            "https://example.com/?x=1&reset=abc123token&y=2"))
        assertEquals("abc123token", Wave2Logic.parseResetToken(
            "  https://example.com/#reset=abc123token  "))
        // Percent-escapes decode.
        assertEquals("a+b/c=", Wave2Logic.parseResetToken(
            "https://example.com/?reset=a%2Bb%2Fc%3D"))
        // A bare URL without reset= is not a token.
        assertNull(Wave2Logic.parseResetToken(
            "https://example.com/reset"))
        assertNull(Wave2Logic.parseResetToken(""))
        assertNull(Wave2Logic.parseResetToken("two words here"))
        assertNull(Wave2Logic.parseResetToken("short"))
    }

    @Test fun resetFailureCopy() {
        assertTrue(Wave2Logic.resetRequestFailure(404, "Not found", null)
            .contains("updated server"))
        assertEquals("Reset email isn't set up.",
            Wave2Logic.resetRequestFailure(
                503, "Reset email isn't set up.", "reset_unavailable"))
        assertTrue(Wave2Logic.resetConfirmFailure(400, null)
            .contains("invalid or expired"))
        assertTrue(Wave2Logic.resetConfirmFailure(404, "Not found")
            .contains("updated server"))
        assertTrue(Wave2Logic.signOutAllFailure(404, "Not found")
            .contains("nothing changed"))
    }

    // --- CSV ----------------------------------------------------------------

    @Test fun csvTypesAndFilename() {
        assertEquals(
            listOf("doses", "checkins", "strains", "stash"),
            Wave2Logic.csvTypes.map { it.first })
        assertEquals("seshbud-doses-2026-12-31.csv",
            Wave2Logic.csvFilename("doses", "2026-12-31"))
        assertEquals("seshbud-checkins-2026-12-31.csv",
            Wave2Logic.csvFilename("checkins", "2026-12-31"))
        assertNull(Wave2Logic.csvFilename("memories", "2026-12-31"))
        assertEquals("Check-ins", Wave2Logic.csvLabel("checkins"))
    }

    // --- memory review --------------------------------------------------------

    @Test fun recentlyLearnedFilter() {
        val now = 1_800_000_000_000L
        val day = 24L * 60 * 60 * 1000
        val items = listOf(
            Wave2Logic.MemoryItem("a", "auto recent", "auto", now - day),
            Wave2Logic.MemoryItem("b", "auto old", "auto", now - 8 * day),
            Wave2Logic.MemoryItem("c", "manual recent", "manual", now - day),
            Wave2Logic.MemoryItem("d", "auto newest", "auto", now - 1000),
            Wave2Logic.MemoryItem("e", "auto no date", "auto", 0L),
            Wave2Logic.MemoryItem("f", "auto future", "auto", now + day))
        assertEquals(listOf("d", "a"),
            Wave2Logic.recentlyLearned(items, now).map { it.id })
        assertEquals(listOf("b", "c", "e", "f"),
            Wave2Logic.memoryRemainder(items, now).map { it.id })
    }

    @Test fun memoryParsingDefaultsManual() {
        // Live 2.1.0 shape: no source/created_at.
        val legacy = Wave2Logic.parseMemoriesMap(mapOf(
            "memories" to listOf(
                mapOf("id" to "1", "content" to "likes gelato")))) { 0L }
        assertEquals("manual", legacy[0].source)
        assertTrue(Wave2Logic.recentlyLearned(
            legacy, System.currentTimeMillis()).isEmpty())
        val fresh = Wave2Logic.parseMemoriesMap(mapOf(
            "memories" to listOf(mapOf(
                "id" to "2", "content" to "auto fact",
                "source" to "auto",
                "created_at" to "2026-12-31T15:00:00.000Z")))) { 42L }
        assertEquals("auto", fresh[0].source)
        assertEquals(42L, fresh[0].createdAtMs)
    }

    // --- 3D budget --------------------------------------------------------------

    @Test fun particlePlanConsolidatesLoungePasses() {
        val base = UltraLogic.particleCount("ultra", 0)
        assertTrue(base > 0)
        val lounge = Wave2Logic.particlePlan("ultra", 0, inLounge = true)
        assertEquals(2, lounge.loungePasses)
        assertEquals(0, lounge.orbPasses)
        assertEquals(base * 2, lounge.loungeCountPerPass)
        // Drawn density matches the old 4-pass total (2 lounge passes
        // at base + 2 orb passes at base, each drawing half).
        assertEquals(base * 2, lounge.drawnApprox)
        val orb = Wave2Logic.particlePlan("ultra", 0, inLounge = false)
        assertEquals(2, orb.orbPasses)
        assertEquals(base, orb.orbCountPerPass)
        assertEquals(base, orb.drawnApprox)
    }

    @Test fun particlePlanPerIntensityAndAdaptive() {
        for (intensity in listOf("subtle", "full", "ultra")) {
            for (level in 0..2) {
                val base = UltraLogic.particleCount(intensity, level)
                val lounge = Wave2Logic.particlePlan(
                    intensity, level, inLounge = true)
                assertEquals(
                    "drawn $intensity/$level",
                    base * 2, lounge.drawnApprox)
                assertEquals(2, lounge.loungePasses + lounge.orbPasses)
            }
        }
        // Off = no passes at all.
        val off = Wave2Logic.particlePlan("off", 0, inLounge = true)
        assertEquals(0, off.loungePasses + off.orbPasses)
        assertEquals(0, off.drawnApprox)
    }

    @Test fun idleFrameCap() {
        // Full quality: never capped.
        assertEquals(0L, Wave2Logic.idleFrameCapMs(0, false, false))
        // Stepped down + idle: capped.
        assertEquals(33L, Wave2Logic.idleFrameCapMs(1, false, false))
        assertEquals(66L, Wave2Logic.idleFrameCapMs(2, false, false))
        // Interaction or listening always wins over the cap.
        assertEquals(0L, Wave2Logic.idleFrameCapMs(2, true, false))
        assertEquals(0L, Wave2Logic.idleFrameCapMs(2, false, true))
        // Clock advance gate.
        assertTrue(Wave2Logic.shouldAdvanceClock(1000, 1066, 66))
        assertFalse(Wave2Logic.shouldAdvanceClock(1000, 1030, 66))
        assertTrue(Wave2Logic.shouldAdvanceClock(1000, 1001, 0))
        assertTrue(Wave2Logic.shouldAdvanceClock(-1, 1000, 66))
    }

    @Test fun smokeRenderScale() {
        assertEquals(1f, Wave2Logic.smokeRenderScale(0))
        assertEquals(1f, Wave2Logic.smokeRenderScale(1))
        assertEquals(0.5f, Wave2Logic.smokeRenderScale(2))
        assertEquals(540 to 1200,
            Wave2Logic.smokeTargetSize(1080, 2400, 2))
        assertEquals(1080 to 2400,
            Wave2Logic.smokeTargetSize(1080, 2400, 0))
        assertEquals(1 to 1, Wave2Logic.smokeTargetSize(1, 1, 2))
    }
}
