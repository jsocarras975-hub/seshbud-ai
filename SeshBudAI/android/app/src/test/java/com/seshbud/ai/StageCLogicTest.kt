package com.seshbud.ai

import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.9.0 Stage C — fingerprint/menu, synth, PDF, QR, email verify. */
class StageCLogicTest {

    private fun sample(
        name: String, rating: Int, terpenes: List<String>,
        effects: String = "", thc: Double? = null
    ) = StageCLogic.StrainSample(name, rating, effects, terpenes, thc)

    private val liked = listOf(
        sample("A", 5, listOf("myrcene", "linalool"), "sleepy calm", 22.0),
        sample("B", 5, listOf("Myrcene", "caryophyllene"), "sleepy relaxed", 24.0),
        sample("C", 4, listOf("beta-caryophyllene", "linalool"), "calm", 20.0),
        sample("D", 2, listOf("limonene"), "jittery", 28.0)
    )

    @Test
    fun fingerprintWeightsByRatingAndNormalizesAliases() {
        val fp = StageCLogic.fingerprint(liked)
        assertTrue(fp.enoughData)
        assertEquals(4, fp.ratedWithTerpenes)
        // myrcene 3+3=6, linalool 3+2=5, caryophyllene 3+2=5,
        // limonene -1 (floored out of dominant).
        assertEquals("Myrcene", fp.dominant.first().terpene)
        assertEquals(2, fp.dominant.first().likedCount)
        assertTrue(fp.dominant.none { it.terpene == "Limonene" })
        assertTrue(fp.dominant.sumOf { it.score } <= 1.0001)
        assertTrue(fp.effectTendencies.take(2).map { it.first }
            .containsAll(listOf("sleepy", "calm")))
        assertEquals(22.0, fp.avgLikedThcPercent!!, 0.01)
        assertTrue(fp.honestyLabel.contains("anecdotal"))
    }

    @Test
    fun fingerprintHonestWhenThinOrEmpty() {
        val empty = StageCLogic.fingerprint(emptyList())
        assertFalse(empty.enoughData)
        assertTrue(empty.honestyLabel.contains("No rated strains"))
        val thin = StageCLogic.fingerprint(liked.take(2))
        assertFalse(thin.enoughData)
        assertTrue(thin.honestyLabel.contains("too thin"))
        // Unrated / terpene-less strains never vote.
        val unrated = StageCLogic.fingerprint(
            listOf(sample("X", 0, listOf("myrcene")),
                sample("Y", 5, emptyList())))
        assertEquals(0, unrated.ratedWithTerpenes)
    }

    @Test
    fun similarityScoresOverlapAndNullsHonestly() {
        val fp = StageCLogic.fingerprint(liked)
        val strong = StageCLogic.similarity(fp, listOf("myrcene", "linalool"))
        val none = StageCLogic.similarity(fp, listOf("terpinolene"))
        assertNotNull(strong)
        assertTrue(strong!! > 50)
        assertEquals(0, none)
        assertNull(StageCLogic.similarity(fp, emptyList()))
        assertNull(StageCLogic.similarity(
            StageCLogic.fingerprint(liked.take(1)), listOf("myrcene")))
    }

    @Test
    fun menuParserReadsNameThcTerpenesPriceWeight() {
        val parse = StageCLogic.parseMenu(
            """
            Blue Dream | THC 24% | myrcene, pinene | $35 / 3.5g
            Lemon Haze - 21.5% THC - limonene - $40 eighth
            Mystery Flower $60 / 7g
            | THC 20% |
            """.trimIndent())
        assertEquals(3, parse.items.size)
        assertEquals(1, parse.skippedLines.size)
        val blue = parse.items[0]
        assertEquals("Blue Dream", blue.name)
        assertEquals(24.0, blue.thcPercent!!, 0.01)
        assertEquals(listOf("myrcene", "pinene"), blue.terpenes)
        assertEquals(10.0, blue.pricePerGram!!, 0.01)
        assertEquals(3.5, parse.items[1].grams!!, 0.01)
        assertTrue(parse.items[2].terpenes.isEmpty())
    }

    @Test
    fun menuRankingExplainsFitValueAndUnranked() {
        val fp = StageCLogic.fingerprint(liked)
        val items = StageCLogic.parseMenu(
            """
            Sleepy Kush | THC 23% | myrcene, linalool | $28 / 3.5g
            Pricey Haze | THC 27% | terpinolene | $70 / 3.5g
            No Data Nug
            """.trimIndent()).items
        val ranked = StageCLogic.rankMenu(fp, items)
        assertEquals("Sleepy Kush", ranked.first().item.name)
        assertTrue(ranked.first().why.any { it.contains("anecdotal") })
        assertTrue(ranked.first().why.any { it.contains("Value") })
        assertTrue(ranked.first().why.any {
            it.contains("not scored") })
        val last = ranked.last()
        assertEquals("No Data Nug", last.item.name)
        assertNull(last.totalScore)
        assertTrue(last.why.any { it.contains("can't be scored") })
    }

    @Test
    fun synthIsDeterministicBoundedAndKindDistinct() {
        for (kind in StageCLogic.SoundscapeKind.entries) {
            val a = StageCLogic.SoundscapeSynth(kind, seed = 42)
                .nextBuffer(2205)
            val b = StageCLogic.SoundscapeSynth(kind, seed = 42)
                .nextBuffer(2205)
            assertTrue(kind.id, a.contentEquals(b))
            assertTrue(kind.id, a.any { it.toInt() != 0 })
            assertTrue(kind.id,
                a.all { kotlin.math.abs(it.toInt()) <=
                    (Short.MAX_VALUE * 0.93).toInt() })
        }
        val rain = StageCLogic.SoundscapeSynth(
            StageCLogic.SoundscapeKind.RAIN, seed = 7).nextBuffer(512)
        val lofi = StageCLogic.SoundscapeSynth(
            StageCLogic.SoundscapeKind.LOFI, seed = 7).nextBuffer(512)
        assertFalse(rain.contentEquals(lofi))
        // Sequence matters: second buffer differs from first.
        val synth = StageCLogic.SoundscapeSynth(
            StageCLogic.SoundscapeKind.FIRE, seed = 3)
        assertFalse(synth.nextBuffer(512)
            .contentEquals(synth.nextBuffer(512)))
    }

    @Test
    fun fadeMathAndTimerPhases() {
        assertEquals(1.0, StageCLogic.fadeGain(0.0, 0.0), 0.001)
        assertEquals(1.0, StageCLogic.fadeGain(100.0, 600.0), 0.001)
        val mid = StageCLogic.fadeGain(585.0, 600.0, 30.0)
        assertTrue(mid in 0.4..0.6)
        assertEquals(0.0, StageCLogic.fadeGain(600.0, 600.0), 0.001)
        assertEquals(StageCLogic.TimerPhase.PLAYING,
            StageCLogic.timerPhase(10.0, 600.0))
        assertEquals(StageCLogic.TimerPhase.FADING,
            StageCLogic.timerPhase(590.0, 600.0))
        assertEquals(StageCLogic.TimerPhase.DONE,
            StageCLogic.timerPhase(600.0, 600.0))
        assertEquals(StageCLogic.TimerPhase.PLAYING,
            StageCLogic.timerPhase(9999.0, 0.0))
        assertEquals(1f, StageCLogic.clampVolume(2f))
        assertEquals(0f, StageCLogic.clampVolume(-1f))
    }

    private fun pdfWithStream(content: String, flate: Boolean): ByteArray {
        val contentBytes = content.toByteArray(Charsets.ISO_8859_1)
        val streamBytes = if (!flate) contentBytes else {
            val deflater = Deflater()
            deflater.setInput(contentBytes)
            deflater.finish()
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(1024)
            while (!deflater.finished()) {
                val read = deflater.deflate(buffer)
                out.write(buffer, 0, read)
            }
            deflater.end()
            out.toByteArray()
        }
        val header = "%PDF-1.4\n1 0 obj\n<< /Length ${streamBytes.size}" +
            (if (flate) " /Filter /FlateDecode" else "") +
            " >>\nstream\n"
        val footer = "\nendstream\nendobj\n%%EOF"
        return header.toByteArray(Charsets.ISO_8859_1) + streamBytes +
            footer.toByteArray(Charsets.ISO_8859_1)
    }

    @Test
    fun pdfExtractorReadsFlateAndPlainText() {
        val content = "BT /F1 12 Tf (Strain: Blue Dream) Tj " +
            "(THC 24.1%) Tj [(Myrcene) 120 (Limonene)] TJ ET"
        for (flate in listOf(true, false)) {
            val result = StageCLogic.extractPdfText(
                pdfWithStream(content, flate))
            assertTrue("flate=$flate: ${result.problem}", result.hasText)
            assertTrue(result.text.contains("Blue Dream"))
            assertTrue(result.text.contains("24.1"))
            assertTrue(result.text.contains("Myrcene"))
            val parsed = Wave3Logic.parseCoaText(result.text)
            assertEquals(24.1, parsed.thcPercent!!, 0.01)
        }
    }

    @Test
    fun pdfExtractorEscapesHexAndHonestEmpty() {
        val content = "BT (Batch \\(A-1\\)) Tj <4C6162> Tj ET"
        val result = StageCLogic.extractPdfText(
            pdfWithStream(content, flate = true))
        assertTrue(result.text.contains("Batch (A-1)"))
        assertTrue(result.text.contains("Lab"))
        // Scanned-image style: stream with no text operators.
        val scanned = StageCLogic.extractPdfText(
            pdfWithStream("q 612 0 0 792 0 0 cm /Im1 Do Q", flate = true))
        assertFalse(scanned.hasText)
        assertTrue(scanned.problem.contains("scanned"))
        assertFalse(StageCLogic.extractPdfText(
            "not a pdf".toByteArray()).hasText)
        assertFalse(StageCLogic.extractPdfText(ByteArray(0)).hasText)
    }

    @Test
    fun qrClassificationConfirmsLinksAndParsesText() {
        val link = StageCLogic.classifyQr(
            "https://lab.example.com/coa/123")
        assertTrue(link is StageCLogic.QrContent.Link)
        assertEquals("lab.example.com",
            (link as StageCLogic.QrContent.Link).host)
        val text = StageCLogic.classifyQr(
            "Strain: Kush\nTHC 22%")
        assertTrue(text is StageCLogic.QrContent.PlainText)
        assertTrue(StageCLogic.classifyQr(
            "http://lab.example.com/coa")
            is StageCLogic.QrContent.Unusable)
        assertTrue(StageCLogic.classifyQr("  ")
            is StageCLogic.QrContent.Unusable)
        assertTrue(StageCLogic.classifyQr(
            "https://192.168.1.5/coa")
            is StageCLogic.QrContent.Unusable)
    }

    @Test
    fun coaFetchFallsBackToExtractedTextAndNotesScannedPdf() {
        val (parsed, _) = StageCLogic.coaFromFetchResult(mapOf(
            "manualEntry" to true,
            "sourceKind" to "pdf",
            "extractedText" to "Strain: Gelato\nTHC 25% Myrcene"))
        assertEquals("Gelato", parsed.strain)
        assertEquals(25.0, parsed.thcPercent!!, 0.01)
        val note = StageCLogic.coaFetchNote(mapOf(
            "code" to "coa_pdf_no_text", "manualEntry" to true))
        assertNotNull(note)
        assertTrue(note!!.contains("scanned PDF"))
        assertNull(StageCLogic.coaFetchNote(mapOf("sourceKind" to "html")))
    }

    @Test
    fun verifyTokenParsingMatchesBackendLinks() {
        assertEquals("abc123token",
            StageCLogic.verifyTokenFromUri(
                "https://seshbud-api.vercel.app/?verify=abc123token"))
        assertEquals("abc123token",
            StageCLogic.verifyTokenFromUri(
                "seshbud://verify-email?token=abc123token"))
        assertEquals("abc123token",
            StageCLogic.verifyTokenFromUri(
                "https://example.com/verify-email?token=abc123token"))
        // Unrelated links aren't hijacked.
        assertNull(StageCLogic.verifyTokenFromUri(
            "https://example.com/other?token=abc123token"))
        assertNull(StageCLogic.verifyTokenFromUri(
            "https://example.com/?verify=short"))
        assertNull(StageCLogic.verifyTokenFromUri(null))
        assertNull(StageCLogic.verifyTokenFromUri("seshbud://home"))
    }

    @Test
    fun emailVerificationCopyDegradesPlainly() {
        assertTrue(StageCLogic.emailVerificationStatus(null)
            .contains("activates after the server update"))
        assertTrue(StageCLogic.emailVerificationStatus(false)
            .contains("everything keeps working"))
        assertTrue(StageCLogic.emailVerificationStatus(true)
            .contains("verified"))
        assertTrue(StageCLogic.emailVerificationResult(
            "resend", 404, null).contains("isn't live yet"))
        assertTrue(StageCLogic.emailVerificationResult(
            "confirm", 410, null).contains("expired"))
        assertTrue(StageCLogic.emailVerificationResult(
            "confirm", 200, null).contains("verified"))
    }

    @Test
    fun catalogHasStageCTools() {
        assertEquals(15, ToolkitLogic.catalog.size)
        for (id in listOf("terpene-menu", "soundscapes", "coa-qr")) {
            assertNotNull(id, ToolkitLogic.toolById(id))
        }
        val active = ToolkitLogic.activeTools(
            edibleRunning = false, edibleLeftSec = 0,
            breathing = false, breathCycles = 0,
            windRunning = false, windLeftMs = 0,
            soundscapePlaying = true, soundscapeLabel = "Rain")
        assertEquals("soundscapes", active.single().id)
    }
}
