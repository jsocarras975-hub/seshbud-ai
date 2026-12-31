package com.seshbud.ai

import java.io.ByteArrayOutputStream
import java.util.zip.Inflater
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 2.9.0 Stage C — pure logic, no Android/Compose types:
 * terpene fingerprint + dispensary-menu ranking, procedural
 * soundscape synthesis, QR-content classification, on-device PDF
 * text extraction, and email-verification helpers.
 *
 * Health language: terpene/effect notes are anecdotal and typical
 * at best — nothing here promises an effect or makes a medical
 * claim. Sample sizes are always carried so the UI can be honest
 * about how thin the data is.
 */
internal object StageCLogic {

    // --- terpene fingerprint -------------------------------------------

    /** One logged strain, in the journal/stash shapes the app stores. */
    data class StrainSample(
        val name: String,
        val rating: Int = 0,               // 0 = unrated, 1..5 stars
        val effects: String = "",
        val terpenes: List<String> = emptyList(),
        val thcPercent: Double? = null
    )

    data class TerpeneWeight(
        val terpene: String,               // canonical display name
        val score: Double,                 // rating-weighted share 0..1
        val likedCount: Int                // liked strains listing it
    )

    data class Fingerprint(
        val totalLogged: Int,
        val ratedWithTerpenes: Int,
        val dominant: List<TerpeneWeight>,
        val effectTendencies: List<Pair<String, Int>>,
        val avgLikedThcPercent: Double?,
        val enoughData: Boolean,
        val honestyLabel: String
    )

    /** Minimum rated-with-terpenes strains before we rank by fit. */
    const val FINGERPRINT_MIN_SAMPLES = 3

    private val terpeneAliases = mapOf(
        "beta-caryophyllene" to "caryophyllene",
        "b-caryophyllene" to "caryophyllene",
        "alpha-pinene" to "pinene",
        "beta-pinene" to "pinene",
        "alpha-humulene" to "humulene",
        "alpha-bisabolol" to "bisabolol",
        "d-limonene" to "limonene",
        "trans-nerolidol" to "nerolidol",
        "beta-myrcene" to "myrcene",
        "beta-ocimene" to "ocimene"
    )

    /** Canonical terpene key, or "" when it isn't a known terpene. */
    fun canonicalTerpene(raw: String): String {
        val key = raw.trim().lowercase()
            .replace('_', '-').replace(Regex("\\s+"), " ")
            .trim('.', ',', ';', '%')
        if (key.isEmpty()) return ""
        val aliased = terpeneAliases[key] ?: key
        return if (aliased in Wave3Logic.knownTerpenes) aliased else ""
    }

    fun canonicalTerpenes(raw: Iterable<String>): List<String> =
        raw.map { canonicalTerpene(it) }.filter { it.isNotEmpty() }.distinct()

    /** Find known terpene names mentioned in free text. */
    fun terpenesInText(text: String): List<String> {
        val lower = " " + text.lowercase() + " "
        val found = mutableListOf<String>()
        // Longest names first so "beta-caryophyllene" wins its span.
        for (name in Wave3Logic.knownTerpenes.sortedByDescending { it.length }) {
            if (lower.contains(name)) {
                val canon = canonicalTerpene(name)
                if (canon.isNotEmpty() && canon !in found) found += canon
            }
        }
        return found
    }

    private val effectStopWords = setOf(
        "and", "the", "very", "really", "felt", "feel", "feels", "with",
        "but", "not", "too", "bit", "lot", "good", "great", "nice",
        "high", "effect", "effects", "strain", "smoke", "smoked"
    )

    /**
     * Build the fingerprint from logged strains. A 5-star strain
     * counts 3, 4-star counts 2, 3-star counts 1; 1–2 star strains
     * pull their terpenes down (weight -1 / -2, floored at 0 share).
     * Unrated strains don't count — no rating, no signal.
     */
    fun fingerprint(samples: List<StrainSample>): Fingerprint {
        val rated = samples.filter {
            it.rating in 1..5 && canonicalTerpenes(it.terpenes).isNotEmpty()
        }
        val weights = mutableMapOf<String, Double>()
        val likedCounts = mutableMapOf<String, Int>()
        for (sample in rated) {
            val w = when (sample.rating) {
                5 -> 3.0; 4 -> 2.0; 3 -> 1.0; 2 -> -1.0; else -> -2.0
            }
            for (terp in canonicalTerpenes(sample.terpenes)) {
                weights[terp] = (weights[terp] ?: 0.0) + w
                if (sample.rating >= 4) {
                    likedCounts[terp] = (likedCounts[terp] ?: 0) + 1
                }
            }
        }
        val positiveTotal = weights.values.filter { it > 0 }.sum()
        val dominant = if (positiveTotal <= 0.0) emptyList() else
            weights.entries.filter { it.value > 0 }
                .sortedByDescending { it.value }
                .take(6)
                .map { (terp, w) ->
                    TerpeneWeight(
                        terpene = terp.replaceFirstChar { it.uppercase() },
                        score = w / positiveTotal,
                        likedCount = likedCounts[terp] ?: 0)
                }
        val effectCounts = mutableMapOf<String, Int>()
        for (sample in samples.filter { it.rating >= 4 }) {
            val tokens = sample.effects.lowercase()
                .split(Regex("[^a-z\\-]+"))
                .filter { it.length >= 3 && it !in effectStopWords }
                .distinct()
            for (token in tokens) {
                effectCounts[token] = (effectCounts[token] ?: 0) + 1
            }
        }
        val tendencies = effectCounts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }
                .thenBy { it.key })
            .take(5).map { it.key to it.value }
        val likedThc = samples.filter {
            it.rating >= 4 && it.thcPercent != null
        }.mapNotNull { it.thcPercent }
        val enough = rated.size >= FINGERPRINT_MIN_SAMPLES &&
            dominant.isNotEmpty()
        val label = when {
            rated.isEmpty() ->
                "No rated strains with terpenes logged yet — log a " +
                    "few in your Journal (with terpenes from the label " +
                    "or COA) and your fingerprint shows up here."
            !enough ->
                "Only ${rated.size} rated strain" +
                    (if (rated.size == 1) "" else "s") +
                    " with terpenes so far — too thin to rank a menu " +
                    "by fit yet. Log ${FINGERPRINT_MIN_SAMPLES - rated.size} " +
                    "more rated strain" +
                    (if (FINGERPRINT_MIN_SAMPLES - rated.size == 1) "" else "s") +
                    " with terpenes."
            rated.size < 8 ->
                "Based on ${rated.size} rated strains with terpenes — " +
                    "a rough sketch, not a lab result. Terpene notes " +
                    "are anecdotal; your mileage will vary."
            else ->
                "Based on ${rated.size} rated strains with terpenes. " +
                    "Still anecdotal — terpenes are one part of how a " +
                    "strain feels, and everyone's different."
        }
        return Fingerprint(
            totalLogged = samples.size,
            ratedWithTerpenes = rated.size,
            dominant = dominant,
            effectTendencies = tendencies,
            avgLikedThcPercent = if (likedThc.isEmpty()) null
                else likedThc.average(),
            enoughData = enough,
            honestyLabel = label)
    }

    /**
     * Fit of a candidate terpene list against the fingerprint,
     * 0..100, or null when either side has nothing to compare.
     * Cosine-style overlap against the dominant weights.
     */
    fun similarity(
        fingerprint: Fingerprint,
        candidateTerpenes: List<String>
    ): Int? {
        if (!fingerprint.enoughData) return null
        val candidate = canonicalTerpenes(candidateTerpenes).toSet()
        if (candidate.isEmpty()) return null
        val weights = fingerprint.dominant.associate {
            it.terpene.lowercase() to it.score
        }
        var dot = 0.0
        for (terp in candidate) dot += weights[terp] ?: 0.0
        val fpNorm = sqrt(weights.values.sumOf { it * it })
        if (fpNorm <= 0.0) return null
        // Candidate vector: equal weight per listed terpene.
        val candNorm = sqrt(candidate.size.toDouble())
        val cosine = dot / (fpNorm * candNorm)
        return (cosine.coerceIn(0.0, 1.0) * 100).roundToInt()
    }

    // --- dispensary menu parsing + ranking ------------------------------

    data class MenuItem(
        val name: String,
        val thcPercent: Double? = null,
        val terpenes: List<String> = emptyList(),
        val price: Double? = null,
        val grams: Double? = null,
        val rawLine: String = ""
    ) {
        val pricePerGram: Double?
            get() = if (price != null && grams != null && grams > 0)
                price / grams else null
    }

    data class MenuParse(
        val items: List<MenuItem>,
        val skippedLines: List<String>
    )

    private val thcRegex = Regex(
        """(?i)(?:thc\s*[:\-]?\s*)?(\d+(?:\.\d+)?)\s*%\s*(?:thc)?""")
    private val priceRegex = Regex("""\$\s*(\d+(?:\.\d{1,2})?)""")
    private val gramsRegex = Regex(
        """(?i)(\d+(?:\.\d+)?)\s*(?:g|gram|grams)\b""")
    private val ozRegex = Regex(
        """(?i)(\d+(?:\.\d+)?)\s*(?:oz|ounce|ounces)\b""")

    private fun weightGrams(line: String): Double? {
        val lower = line.lowercase()
        gramsRegex.find(lower)?.groupValues?.getOrNull(1)
            ?.toDoubleOrNull()?.let { if (it in 0.1..1000.0) return it }
        ozRegex.find(lower)?.groupValues?.getOrNull(1)
            ?.toDoubleOrNull()?.let { if (it in 0.05..16.0) return it * 28.35 }
        return when {
            lower.contains("1/8") || lower.contains("eighth") -> 3.5
            lower.contains("1/4") || lower.contains("quarter") -> 7.0
            lower.contains("1/2") || lower.contains("half oz") ||
                lower.contains("half ounce") -> 14.0
            else -> null
        }
    }

    /**
     * Parse pasted menu text, one item per line, e.g.
     * "Blue Dream | THC 24% | myrcene, pinene | $35 / 3.5g".
     * Lines with no readable name are reported as skipped, never
     * silently dropped or invented.
     */
    fun parseMenu(text: String): MenuParse {
        val items = mutableListOf<MenuItem>()
        val skipped = mutableListOf<String>()
        for (raw in text.lines()) {
            val line = raw.trim().trim('-', '•', '*', ' ')
            if (line.isBlank()) continue
            val thc = thcRegex.find(line)?.groupValues?.getOrNull(1)
                ?.toDoubleOrNull()?.takeIf { it in 0.0..100.0 }
            val price = priceRegex.find(line)?.groupValues?.getOrNull(1)
                ?.toDoubleOrNull()?.takeIf { it > 0 }
            val grams = weightGrams(line)
            val terpenes = terpenesInText(line)
            // Name: first segment, cleaned of the fields we extracted.
            var name = line.split('|', '—', '–').first()
                .split(Regex("""\s+-\s+""")).first().trim()
            name = name
                .replace(priceRegex, " ")
                .replace(thcRegex, " ")
                .replace(gramsRegex, " ")
                .replace(ozRegex, " ")
                .replace(Regex("""(?i)\bthc\b"""), " ")
                .replace(Regex("""\s{2,}"""), " ")
                .trim(' ', ',', ';', ':', '/', '-')
            // A name that is only terpenes/numbers isn't a name.
            val nameWords = name.split(Regex("\\s+"))
                .filter { it.any { c -> c.isLetter() } }
            val onlyTerpenes = nameWords.isNotEmpty() && nameWords.all {
                canonicalTerpene(it.trim(',')) != ""
            }
            if (name.isBlank() || nameWords.isEmpty() || onlyTerpenes) {
                skipped += raw.trim()
                continue
            }
            items += MenuItem(
                name = name.take(80), thcPercent = thc,
                terpenes = terpenes, price = price, grams = grams,
                rawLine = raw.trim())
        }
        return MenuParse(items, skipped)
    }

    data class RankedMenuItem(
        val item: MenuItem,
        val fitScore: Int?,
        val valueScore: Int?,
        val totalScore: Int?,
        val why: List<String>
    )

    /**
     * Rank by terpene fit (70%) + price-per-gram value vs the menu
     * median (30%). Missing pieces renormalize instead of scoring
     * zero; items with neither fit nor value sort last, named as
     * unrankable. THC% is shown, never rewarded — stronger isn't
     * automatically better.
     */
    fun rankMenu(
        fingerprint: Fingerprint,
        items: List<MenuItem>
    ): List<RankedMenuItem> {
        val perGrams = items.mapNotNull { it.pricePerGram }.sorted()
        val median = if (perGrams.isEmpty()) null else
            perGrams[perGrams.size / 2]
        val ranked = items.map { item ->
            val fit = similarity(fingerprint, item.terpenes)
            val ppg = item.pricePerGram
            val value = if (ppg != null && median != null && median > 0) {
                // At median = 50; half the median price = 100.
                (50.0 + (median - ppg) / median * 100.0)
                    .coerceIn(0.0, 100.0).roundToInt()
            } else null
            val total = when {
                fit != null && value != null ->
                    (fit * 0.7 + value * 0.3).roundToInt()
                fit != null -> fit
                value != null -> value
                else -> null
            }
            val why = mutableListOf<String>()
            if (fit != null) {
                val shared = canonicalTerpenes(item.terpenes)
                    .filter { terp ->
                        fingerprint.dominant.any {
                            it.terpene.lowercase() == terp
                        }
                    }
                why += "Fit $fit/100 — shares " +
                    shared.joinToString(", ") {
                        it.replaceFirstChar { c -> c.uppercase() }
                    } + " with strains you rated highly (anecdotal)."
            } else if (item.terpenes.isEmpty()) {
                why += "No terpenes listed, so fit can't be scored."
            } else if (!fingerprint.enoughData) {
                why += "Not enough rated strains yet to score fit."
            } else {
                why += "Terpenes listed don't overlap your fingerprint."
            }
            if (ppg != null && median != null) {
                why += "Value ${value}/100 — \$${"%.2f".format(ppg)}/g " +
                    "vs menu median \$${"%.2f".format(median)}/g."
            } else if (item.price != null && item.grams == null) {
                why += "Price listed without a weight, so value " +
                    "can't be scored."
            } else if (item.price == null) {
                why += "No price listed, so value can't be scored."
            }
            item.thcPercent?.let {
                why += "THC ${trimPercent(it)}% as listed — shown for " +
                    "reference, not scored."
            }
            RankedMenuItem(item, fit, value, total, why)
        }
        return ranked.sortedWith(
            compareByDescending<RankedMenuItem> { it.totalScore ?: -1 }
                .thenByDescending { it.fitScore ?: -1 }
                .thenBy { it.item.name.lowercase() })
    }

    fun trimPercent(value: Double): String =
        if (value == value.roundToInt().toDouble())
            value.roundToInt().toString()
        else "%.1f".format(value)

    // --- procedural soundscapes -----------------------------------------

    enum class SoundscapeKind(
        val id: String, val label: String, val blurb: String
    ) {
        RAIN("rain", "Rain", "Soft filtered rainfall, no thunder."),
        FOREST("forest", "Forest", "Leafy hush with occasional bird chirps."),
        FIRE("fire", "Campfire", "Low rumble with random crackles and pops."),
        NIGHT("night", "Night crickets", "Gentle cricket pulses over quiet air."),
        LOFI("lofi", "Lofi pad", "Slow warm chords with a whisper of vinyl.")
    }

    fun soundscapeKind(id: String?): SoundscapeKind =
        SoundscapeKind.entries.firstOrNull { it.id == id }
            ?: SoundscapeKind.RAIN

    /**
     * Deterministic sample generator. Same kind + seed + call
     * sequence = same samples, so it's unit-testable and loops
     * without assets. Output is 16-bit mono PCM in [-1, 1] scaled
     * to Short; amplitude is bounded well under clipping.
     */
    class SoundscapeSynth(
        val kind: SoundscapeKind,
        val sampleRate: Int = 22050,
        seed: Long = 0x5EEDL
    ) {
        private var rngState: Long = seed or 1L
        private var sampleIndex: Long = 0
        private var lowpass1 = 0.0
        private var lowpass2 = 0.0
        private var crackleAmp = 0.0
        private var crackleDecay = 0.0

        private fun nextNoise(): Double {
            // xorshift64 — deterministic, no allocation.
            var x = rngState
            x = x xor (x shl 13)
            x = x xor (x ushr 7)
            x = x xor (x shl 17)
            rngState = x
            return ((x ushr 11).toDouble() / (1L shl 53).toDouble()) * 2.0 - 1.0
        }

        private fun lowpass(input: Double, coeff: Double): Double {
            lowpass1 += coeff * (input - lowpass1)
            lowpass2 += coeff * (lowpass1 - lowpass2)
            return lowpass2
        }

        /** Fill [count] samples; returns a fresh array each call. */
        fun nextBuffer(count: Int): ShortArray {
            val out = ShortArray(count)
            for (i in 0 until count) {
                val t = sampleIndex.toDouble() / sampleRate
                val noise = nextNoise()
                val sample = when (kind) {
                    SoundscapeKind.RAIN -> {
                        val body = lowpass(noise, 0.18)
                        val patter = if (abs(noise) > 0.985)
                            noise * 0.25 else 0.0
                        val swell = 0.85 + 0.15 * sin(2 * PI * 0.05 * t)
                        (body * 1.9 + patter) * swell
                    }
                    SoundscapeKind.FOREST -> {
                        val leaves = lowpass(noise, 0.05) * 1.4
                        // Chirp: 0.35s sine sweep every ~7s, offset
                        // so it doesn't land on a round second.
                        val cycle = (t + 2.3) % 7.0
                        val chirp = if (cycle < 0.35) {
                            val env = sin(PI * cycle / 0.35)
                            val freq = 3200.0 + 900.0 *
                                sin(2 * PI * cycle / 0.35)
                            sin(2 * PI * freq * t) * env * 0.10
                        } else 0.0
                        leaves + chirp
                    }
                    SoundscapeKind.FIRE -> {
                        val rumble = lowpass(noise, 0.03) * 1.6
                        if (abs(noise) > 0.9975) {
                            crackleAmp = 0.5 + abs(nextNoise()) * 0.5
                            crackleDecay = 0.90 + abs(nextNoise()) * 0.08
                        }
                        val crackle = crackleAmp * noise
                        crackleAmp *= crackleDecay
                        if (crackleAmp < 0.001) crackleAmp = 0.0
                        rumble + crackle * 0.8
                    }
                    SoundscapeKind.NIGHT -> {
                        val air = lowpass(noise, 0.02) * 0.7
                        // Cricket: 4.2kHz pulses, 18/s, in 1.6s
                        // phrases with a 0.9s rest, two voices.
                        fun cricket(phase: Double, freq: Double): Double {
                            val phrase = (t + phase) % 2.5
                            if (phrase > 1.6) return 0.0
                            val pulse = if ((t * 18.0 + phase) % 1.0 < 0.45)
                                1.0 else 0.0
                            val env = sin(PI * phrase / 1.6)
                            return sin(2 * PI * freq * t) * pulse * env
                        }
                        air + cricket(0.0, 4200.0) * 0.08 +
                            cricket(1.25, 4600.0) * 0.05
                    }
                    SoundscapeKind.LOFI -> {
                        // Am7 – Fmaj7 – Cmaj7 – G6, 8s per chord.
                        val chords = arrayOf(
                            doubleArrayOf(110.0, 164.81, 196.0, 261.63),
                            doubleArrayOf(87.31, 130.81, 164.81, 220.0),
                            doubleArrayOf(130.81, 196.0, 246.94, 329.63),
                            doubleArrayOf(98.0, 146.83, 196.0, 329.63)
                        )
                        val chordIdx = ((t / 8.0).toInt()) % chords.size
                        val chordT = t % 8.0
                        val crossfade = min(1.0, chordT / 1.5)
                        fun pad(idx: Int): Double {
                            var sum = 0.0
                            for (freq in chords[idx]) {
                                sum += sin(2 * PI * freq * t) * 0.16
                                sum += sin(2 * PI * freq * 2 * t) * 0.04
                            }
                            return sum
                        }
                        val prev = (chordIdx + chords.size - 1) % chords.size
                        val tremolo = 0.9 + 0.1 * sin(2 * PI * 0.12 * t)
                        val vinyl = if (abs(noise) > 0.9985)
                            noise * 0.12 else 0.0
                        (pad(chordIdx) * crossfade +
                            pad(prev) * (1.0 - crossfade)) * tremolo + vinyl
                    }
                }
                val clamped = sample.coerceIn(-0.92, 0.92)
                out[i] = (clamped * Short.MAX_VALUE).roundToInt()
                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    .toShort()
                sampleIndex++
            }
            return out
        }
    }

    /** Sleep-timer phases for the soundscape player. */
    enum class TimerPhase { PLAYING, FADING, DONE }

    /**
     * Fade-out gain 0..1: full volume until [fadeSeconds] before
     * the end, then a smooth (cosine) ramp to silence. No timer
     * (totalSeconds <= 0) always means full gain.
     */
    fun fadeGain(
        elapsedSeconds: Double,
        totalSeconds: Double,
        fadeSeconds: Double = 30.0
    ): Double {
        if (totalSeconds <= 0) return 1.0
        val remaining = totalSeconds - elapsedSeconds
        if (remaining <= 0) return 0.0
        val fade = min(fadeSeconds, totalSeconds).coerceAtLeast(0.001)
        if (remaining >= fade) return 1.0
        val progress = remaining / fade   // 1 -> 0 across the fade
        return 0.5 - 0.5 * cos(PI * progress)
    }

    fun timerPhase(
        elapsedSeconds: Double,
        totalSeconds: Double,
        fadeSeconds: Double = 30.0
    ): TimerPhase = when {
        totalSeconds <= 0 -> TimerPhase.PLAYING
        elapsedSeconds >= totalSeconds -> TimerPhase.DONE
        totalSeconds - elapsedSeconds <= min(fadeSeconds, totalSeconds) ->
            TimerPhase.FADING
        else -> TimerPhase.PLAYING
    }

    fun clampVolume(volume: Float): Float = volume.coerceIn(0f, 1f)

    // --- QR content ------------------------------------------------------

    sealed interface QrContent {
        data class Link(val url: String, val host: String) : QrContent
        data class PlainText(val text: String) : QrContent
        data class Unusable(val problem: String) : QrContent
    }

    /**
     * Classify decoded QR text. https links go through the existing
     * COA URL validation (confirm-before-fetch in the UI); anything
     * else is treated as plain COA text for the existing parser.
     */
    fun classifyQr(raw: String?): QrContent {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) {
            return QrContent.Unusable(
                "That QR code read as empty — try a closer, " +
                    "straighter photo with the whole code in frame.")
        }
        if (!text.contains(' ') && !text.contains('\n')) {
            val check = Wave3Logic.validateCoaUrl(text)
            if (check.ok) return QrContent.Link(check.url, check.host)
            if (text.startsWith("http://", ignoreCase = true) ||
                text.startsWith("https://", ignoreCase = true)) {
                return QrContent.Unusable(
                    check.problem + " Nothing was fetched or opened.")
            }
        }
        return QrContent.PlainText(text)
    }

    /**
     * COA extraction from a /v1/coa/fetch envelope, falling back to
     * parsing a server-extracted PDF text field when the structured
     * fields came back empty.
     */
    fun coaFromFetchResult(
        result: Map<String, Any?>
    ): Pair<Wave3Logic.CoaExtraction, Boolean> {
        val (extraction, manual) = Wave3Logic.coaFromMap(result)
        if (!extraction.isEmpty) return extraction to manual
        @Suppress("UNCHECKED_CAST")
        val nested = (result["extraction"] as? Map<String, Any?>)
            ?: (result["data"] as? Map<String, Any?>)
        val extractedText = listOf(
            result["extractedText"], result["extracted_text"],
            result["text"], nested?.get("extractedText"),
            nested?.get("extracted_text"), nested?.get("text")
        ).firstOrNull { it is String && it.isNotBlank() } as? String
        if (extractedText.isNullOrBlank()) return extraction to manual
        val parsed = Wave3Logic.parseCoaText(extractedText)
        return parsed to (manual || parsed.isEmpty)
    }

    // --- minimal PDF text extraction -------------------------------------

    data class PdfTextResult(
        val text: String,
        val streamsRead: Int,
        val problem: String
    ) {
        val hasText: Boolean get() = text.isNotBlank()
    }

    private const val PDF_MAX_BYTES = 12 * 1024 * 1024
    private const val PDF_MAX_STREAM_BYTES = 4 * 1024 * 1024
    private const val PDF_MAX_TEXT_CHARS = 200_000

    /**
     * Extract text from a PDF on-device: find content streams,
     * inflate FlateDecode ones, and pull Tj / TJ / ' / " strings
     * (literal + hex). This reads simple lab PDFs; scanned-image
     * PDFs have no text layer and honestly return empty — the UI
     * then points at manual entry instead of faking a read.
     */
    fun extractPdfText(bytes: ByteArray): PdfTextResult {
        if (bytes.isEmpty()) {
            return PdfTextResult("", 0, "That file was empty.")
        }
        if (bytes.size > PDF_MAX_BYTES) {
            return PdfTextResult("", 0,
                "That PDF is over 12 MB — too big to read on-device.")
        }
        val header = String(bytes, 0, min(1024, bytes.size),
            Charsets.ISO_8859_1)
        if (!header.contains("%PDF-")) {
            return PdfTextResult("", 0,
                "That file doesn't look like a PDF.")
        }
        val raw = String(bytes, Charsets.ISO_8859_1)
        val out = StringBuilder()
        var streams = 0
        var searchFrom = 0
        while (true) {
            val streamIdx = raw.indexOf("stream", searchFrom)
            if (streamIdx < 0) break
            // Skip the "stream" inside "endstream".
            if (streamIdx >= 3 && raw.substring(streamIdx - 3, streamIdx) == "end") {
                searchFrom = streamIdx + 6
                continue
            }
            var dataStart = streamIdx + 6
            if (dataStart < raw.length && raw[dataStart] == '\r') dataStart++
            if (dataStart < raw.length && raw[dataStart] == '\n') dataStart++
            val endIdx = raw.indexOf("endstream", dataStart)
            if (endIdx < 0) break
            var dataEnd = endIdx
            while (dataEnd > dataStart &&
                (raw[dataEnd - 1] == '\n' || raw[dataEnd - 1] == '\r')) {
                dataEnd--
            }
            val dictStart = max(0, streamIdx - 1024)
            val dict = raw.substring(dictStart, streamIdx)
            val streamBytes = raw.substring(dataStart, dataEnd)
                .toByteArray(Charsets.ISO_8859_1)
            val content: ByteArray? = when {
                dict.contains("FlateDecode") -> inflate(streamBytes)
                dict.contains("/Filter") -> null   // unsupported filter
                else -> streamBytes
            }
            if (content != null && content.isNotEmpty()) {
                streams++
                val text = pdfContentText(
                    String(content, Charsets.ISO_8859_1))
                if (text.isNotBlank()) {
                    if (out.isNotEmpty()) out.append('\n')
                    out.append(text)
                    if (out.length >= PDF_MAX_TEXT_CHARS) break
                }
            }
            searchFrom = endIdx + 9
        }
        val text = out.toString().trim().take(PDF_MAX_TEXT_CHARS)
        return PdfTextResult(
            text = text,
            streamsRead = streams,
            problem = if (text.isBlank())
                "No readable text layer in that PDF — it's probably " +
                    "a scanned image. Type the fields in manually " +
                    "below; nothing was guessed."
            else "")
    }

    private fun inflate(bytes: ByteArray): ByteArray? = try {
        val inflater = Inflater()
        inflater.setInput(bytes)
        val buffer = ByteArray(8192)
        val out = ByteArrayOutputStream()
        while (!inflater.finished()) {
            val read = inflater.inflate(buffer)
            if (read <= 0) {
                if (inflater.needsInput() || inflater.needsDictionary()) break
            } else {
                out.write(buffer, 0, read)
                if (out.size() > PDF_MAX_STREAM_BYTES) break
            }
        }
        inflater.end()
        out.toByteArray().takeIf { it.isNotEmpty() }
    } catch (_: Exception) {
        // Some producers emit raw DEFLATE without the zlib wrapper.
        try {
            val inflater = Inflater(true)
            inflater.setInput(bytes)
            val buffer = ByteArray(8192)
            val out = ByteArrayOutputStream()
            while (!inflater.finished()) {
                val read = inflater.inflate(buffer)
                if (read <= 0) break
                out.write(buffer, 0, read)
                if (out.size() > PDF_MAX_STREAM_BYTES) break
            }
            inflater.end()
            out.toByteArray().takeIf { it.isNotEmpty() }
        } catch (_: Exception) { null }
    }

    /** Pull shown strings out of one PDF content stream. */
    private fun pdfContentText(content: String): String {
        val out = StringBuilder()
        var i = 0
        var pendingString: String? = null
        var pendingArray: MutableList<String>? = null
        fun emit(text: String) {
            if (text.isEmpty()) return
            if (out.isNotEmpty() && !out.endsWith(' ') &&
                !out.endsWith('\n')) out.append(' ')
            out.append(text)
        }
        while (i < content.length) {
            when (val c = content[i]) {
                '(' -> {
                    val (value, next) = readPdfLiteral(content, i)
                    if (pendingArray != null) pendingArray!!.add(value)
                    else pendingString = value
                    i = next
                }
                '<' -> {
                    if (i + 1 < content.length && content[i + 1] == '<') {
                        i += 2   // dictionary start, not a hex string
                    } else {
                        val end = content.indexOf('>', i)
                        if (end < 0) break
                        val hex = content.substring(i + 1, end)
                            .filter { !it.isWhitespace() }
                        val value = decodePdfHex(hex)
                        if (pendingArray != null) pendingArray!!.add(value)
                        else pendingString = value
                        i = end + 1
                    }
                }
                '[' -> { pendingArray = mutableListOf(); i++ }
                ']' -> { i++ }
                else -> {
                    if (c.isLetter() || c == '\'' || c == '"') {
                        var j = i
                        while (j < content.length &&
                            (content[j].isLetter() || content[j] == '*' ||
                                content[j] == '\'' || content[j] == '"')) j++
                        when (content.substring(i, j)) {
                            "Tj", "'", "\"" -> {
                                pendingString?.let { emit(it) }
                                pendingString = null
                            }
                            "TJ" -> {
                                pendingArray?.forEach { emit(it) }
                                pendingArray = null
                            }
                            "Td", "TD", "T*", "ET" -> {
                                if (out.isNotEmpty() &&
                                    !out.endsWith('\n')) out.append('\n')
                            }
                        }
                        i = max(j, i + 1)
                    } else i++
                }
            }
        }
        return out.toString()
            .replace(Regex("[ \\t]{2,}"), " ")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }

    /** Read a (...) literal starting at [start]; returns value + next index. */
    private fun readPdfLiteral(content: String, start: Int): Pair<String, Int> {
        val out = StringBuilder()
        var depth = 1
        var i = start + 1
        while (i < content.length && depth > 0) {
            val c = content[i]
            when {
                c == '\\' && i + 1 < content.length -> {
                    val next = content[i + 1]
                    when {
                        next == 'n' -> { out.append('\n'); i += 2 }
                        next == 'r' -> { out.append('\r'); i += 2 }
                        next == 't' -> { out.append('\t'); i += 2 }
                        next == '(' || next == ')' || next == '\\' -> {
                            out.append(next); i += 2
                        }
                        next in '0'..'7' -> {
                            var octal = ""
                            var k = i + 1
                            while (k < content.length && octal.length < 3 &&
                                content[k] in '0'..'7') {
                                octal += content[k]; k++
                            }
                            out.append(octal.toInt(8).toChar())
                            i = k
                        }
                        next == '\n' -> i += 2   // line continuation
                        next == '\r' -> {
                            i += 2
                            if (i < content.length && content[i] == '\n') i++
                        }
                        else -> { out.append(next); i += 2 }
                    }
                }
                c == '(' -> { depth++; out.append(c); i++ }
                c == ')' -> {
                    depth--
                    if (depth > 0) out.append(c)
                    i++
                }
                else -> { out.append(c); i++ }
            }
        }
        return out.toString() to i
    }

    private fun decodePdfHex(hex: String): String {
        if (hex.isEmpty() || hex.any { it !in "0123456789abcdefABCDEF" }) {
            return ""
        }
        val padded = if (hex.length % 2 == 1) hex + "0" else hex
        val bytes = ByteArray(padded.length / 2) { idx ->
            padded.substring(idx * 2, idx * 2 + 2).toInt(16).toByte()
        }
        // UTF-16BE with BOM is common for embedded-font strings.
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() &&
            bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        }
        return String(bytes, Charsets.ISO_8859_1)
            .filter { it.code >= 32 || it == '\n' }
    }

    // --- email verification ----------------------------------------------

    /**
     * Pull the verification token out of a deep link. Backend
     * links carry ?verify=<token>; the app also accepts
     * seshbud://verify-email?token=… and
     * https://<host>/verify-email?token=… . Anything else returns
     * null — the link is ignored, never guessed at.
     */
    fun verifyTokenFromUri(uri: String?): String? {
        val raw = uri?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val isSeshbud = raw.startsWith("seshbud://verify-email",
            ignoreCase = true)
        val isHttps = raw.startsWith("https://", ignoreCase = true)
        if (!isSeshbud && !isHttps) return null
        val query = raw.substringAfter('?', "")
        if (query.isEmpty()) return null
        var verifyParam: String? = null
        var tokenParam: String? = null
        for (pair in query.split('&')) {
            val eq = pair.indexOf('=')
            if (eq <= 0) continue
            val key = pair.substring(0, eq)
            val value = percentDecode(pair.substring(eq + 1)).trim()
                .takeIf { it.length in 8..512 } ?: continue
            when {
                key.equals("verify", ignoreCase = true) ->
                    verifyParam = value
                key.equals("token", ignoreCase = true) ->
                    tokenParam = value
            }
        }
        // ?verify= is the backend's link shape on any https path;
        // ?token= only counts on an explicit verify-email path so
        // unrelated links carrying a token aren't hijacked.
        if (verifyParam != null) return verifyParam
        val verifyPath = isSeshbud || raw.substringBefore('?')
            .trimEnd('/').endsWith("/verify-email", ignoreCase = true)
        return if (verifyPath) tokenParam else null
    }

    /**
     * Plain note for a /v1/coa/fetch envelope that needs words
     * beyond the field count — e.g. a scanned PDF the server
     * couldn't read (code coa_pdf_no_text, manualEntry true).
     * Null when the generic coaStatus copy is enough.
     */
    fun coaFetchNote(result: Map<String, Any?>): String? {
        val code = (result["code"] as? String)
            ?: ((result["error"] as? Map<*, *>)?.get("code") as? String)
        val sourceKind = result["sourceKind"] as? String
        return when {
            code == "coa_pdf_no_text" ->
                "That COA is a scanned PDF with no readable text " +
                    "layer, so nothing could be pulled from it. " +
                    "Type the fields in below from the lab sheet — " +
                    "nothing was guessed."
            sourceKind == "pdf" ->
                "Read from the lab PDF the link pointed to — " +
                    "check every field against it before saving."
            else -> null
        }
    }

    private fun percentDecode(value: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c == '%' && i + 2 < value.length) {
                val hex = value.substring(i + 1, i + 3)
                val code = hex.toIntOrNull(16)
                if (code != null) {
                    out.append(code.toChar()); i += 3; continue
                }
            }
            out.append(if (c == '+') ' ' else c)
            i++
        }
        return out.toString()
    }

    /**
     * Plain status copy. [emailVerified] null means the server
     * didn't report it (live 2.1.0) — say so, never guess. No
     * lockout language: verification is optional housekeeping.
     */
    fun emailVerificationStatus(emailVerified: Boolean?): String =
        when (emailVerified) {
            true -> "Your email is verified ✓"
            false -> "Your email isn't verified yet. Verifying helps " +
                "with password recovery — everything keeps working " +
                "either way."
            null -> "Email verification activates after the server " +
                "update — the live server doesn't report it yet. " +
                "Nothing you need to do, and nothing is locked."
        }

    /** Plain result copy for resend/confirm calls. */
    fun emailVerificationResult(
        action: String, httpCode: Int?, serverMessage: String?
    ): String = when {
        httpCode == null || httpCode in 200..299 ->
            serverMessage?.takeIf { it.isNotBlank() }
                ?: if (action == "resend")
                    "Verification email sent — check your inbox " +
                        "(and spam, just in case)."
                else "Email verified ✓ You're all set."
        httpCode == 404 ->
            "Email verification activates after the server update, " +
                "which isn't live yet. Nothing is locked — try " +
                "again after the update."
        httpCode == 400 || httpCode == 410 ->
            "That verification link is invalid or expired. " +
                "Request a fresh one below."
        httpCode == 429 ->
            "Too many tries just now — wait a few minutes and " +
                "request a fresh link."
        else ->
            serverMessage?.takeIf { it.isNotBlank() }
                ?: "That didn't go through (server said $httpCode). " +
                    "Nothing changed — try again in a bit."
    }
}
