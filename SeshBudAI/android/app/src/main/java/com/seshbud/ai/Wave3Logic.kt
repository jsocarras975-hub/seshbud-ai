package com.seshbud.ai

import java.net.URI
import java.time.Instant
import java.time.ZoneId
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * 2.6.0 Wave 3 — pure logic, no Android/Compose types, JVM-tested.
 *
 * Health language rule for everything in this file: typical ranges
 * with uncertainty, "everyone's different", never a claim about where
 * a specific person is in an experience, no diagnosis or treatment.
 * Adults 21+ framing lives in the UI copy that uses these helpers.
 * Palette: no colors defined here.
 */
internal object Wave3Logic {

    // --- settings keys (shared spec with backend/web) -------------------

    /** New Wave 3 keys: full payload only, never the 2.1.0 safe subset. */
    val wave3SettingsKeys = setOf(
        "autoLockTimeoutMinutes", "pauseAutoMemory",
        "excludeJournalFromContext", "excludeStashFromContext",
        "unitsSystem", "currencyCode", "dailySoftCapMg",
        "redoseBufferMinutes", "shaderBudget", "groundMeContactName")

    /** Local-only: must never appear in any sync payload, full or subset. */
    const val GROUND_PHONE_KEY = "groundMeContactPhone"

    fun normalizeAutoLockMinutes(v: Int): Int = v.coerceIn(0, 120)
    fun normalizeUnits(v: String?): String =
        if (v?.trim()?.lowercase() == "imperial") "imperial" else "metric"
    fun normalizeCurrency(v: String?): String {
        val c = v?.trim()?.uppercase().orEmpty()
        return if (c.length == 3 && c.all { it in 'A'..'Z' }) c else "USD"
    }
    fun normalizeDailySoftCapMg(v: Double): Double =
        if (v.isNaN() || v <= 0.0) 0.0 else v.coerceIn(1.0, 2000.0)
    fun normalizeRedoseBufferMinutes(v: Int): Int = v.coerceIn(0, 720)
    fun normalizeShaderBudget(v: String?): String =
        when (v?.trim()?.lowercase()) {
            "performance" -> "performance"
            "quality" -> "quality"
            else -> "auto"
        }
    fun normalizeContactName(v: String?): String =
        v?.trim()?.take(60).orEmpty()

    /** Digits/+ only, 7–15 digits (E.164-ish length), else "". */
    fun normalizeContactPhone(v: String?): String {
        val raw = v?.trim().orEmpty()
        if (raw.isEmpty()) return ""
        val cleaned = raw.filter { it.isDigit() || it == '+' }
            .let { if (it.startsWith("+")) "+" + it.drop(1).filter { c -> c.isDigit() }
                   else it.filter { c -> c.isDigit() } }
        val digits = cleaned.count { it.isDigit() }
        return if (digits in 7..15) cleaned else ""
    }

    /**
     * Auto-lock enforcement: relock when background time exceeds the
     * timeout. 0 minutes = relock on any return from background.
     * Negative/unknown background stamps never relock.
     */
    fun shouldRelock(backgroundedMs: Long, timeoutMinutes: Int): Boolean {
        if (backgroundedMs < 0L) return false
        val timeout = normalizeAutoLockMinutes(timeoutMinutes)
        return if (timeout == 0) backgroundedMs > 0L
        else backgroundedMs > timeout * 60_000L
    }

    fun autoLockLabel(minutes: Int): String = when (
        val m = normalizeAutoLockMinutes(minutes)) {
        0 -> "Immediately"
        1 -> "1 minute"
        else -> "$m minutes"
    }

    // --- context / memory enforcement (client side) ---------------------

    data class EffectiveContext(
        val stash: Boolean, val journal: Boolean, val sesh: Boolean,
        val checkins: Boolean, val memories: Boolean,
        val autoMemory: Boolean
    )

    /**
     * What the client itself honors right now, even before the backend
     * update: excluded journal/stash are omitted from context hints the
     * client controls, and paused auto-memory means no auto-memory.
     */
    fun effectiveContext(
        stash: Boolean, journal: Boolean, sesh: Boolean,
        checkins: Boolean, memories: Boolean,
        excludeJournal: Boolean, excludeStash: Boolean,
        autoMemory: Boolean, pauseAutoMemory: Boolean
    ): EffectiveContext = EffectiveContext(
        stash = stash && !excludeStash,
        journal = journal && !excludeJournal,
        sesh = sesh, checkins = checkins, memories = memories,
        autoMemory = autoMemory && !pauseAutoMemory)

    // --- units / currency display ----------------------------------------

    fun currencySymbol(code: String?): String =
        when (normalizeCurrency(code)) {
            "USD", "CAD", "AUD", "NZD", "MXN" -> "$"
            "EUR" -> "€"
            "GBP" -> "£"
            "JPY", "CNY" -> "¥"
            "CHF" -> "CHF "
            "INR" -> "₹"
            "BRL" -> "R$"
            "ZAR" -> "R"
            else -> normalizeCurrency(code) + " "
        }

    fun moneyLabel(amount: Double, currencyCode: String?): String {
        val symbol = currencySymbol(currencyCode)
        val rounded = Math.round(amount * 100.0) / 100.0
        val body = if (rounded % 1.0 == 0.0) rounded.toInt().toString()
            else "%.2f".format(java.util.Locale.US, rounded)
        return if (amount < 0) "-$symbol${body.removePrefix("-")}"
        else "$symbol$body"
    }

    /** Grams in metric, ounces in imperial. Display only. */
    fun weightLabel(grams: Double, unitsSystem: String?): String =
        if (normalizeUnits(unitsSystem) == "imperial") {
            val oz = grams / 28.349523125
            if (oz >= 0.1) "%.2f oz".format(java.util.Locale.US, oz)
            else "%.3f oz".format(java.util.Locale.US, oz)
        } else {
            if (grams % 1.0 == 0.0) "${grams.toInt()}g"
            else "%.1fg".format(java.util.Locale.US, grams)
        }

    fun tempLabel(celsius: Int, unitsSystem: String?): String =
        if (normalizeUnits(unitsSystem) == "imperial")
            "${Math.round(celsius * 9.0 / 5.0 + 32.0).toInt()}°F"
        else "$celsius°C"

    fun tempBothLabel(celsius: Int, unitsSystem: String?): String =
        if (normalizeUnits(unitsSystem) == "imperial")
            "${tempLabel(celsius, unitsSystem)} ($celsius°C)"
        else "$celsius°C (${tempLabel(celsius, "imperial")})"

    // --- shader budget ----------------------------------------------------

    /**
     * Effective adaptive level under the user's shader budget.
     * auto = guard unchanged; performance caps particles/smoke by
     * forcing the lightest level; quality raises the budget back to
     * full (the guard still runs, it just doesn't throttle display).
     */
    fun effectiveAdaptiveLevel(shaderBudget: String?, adaptiveLevel: Int): Int =
        when (normalizeShaderBudget(shaderBudget)) {
            "performance" -> 2
            "quality" -> 0
            else -> adaptiveLevel.coerceIn(0, 2)
        }

    fun particleCountWithBudget(
        intensity: String, adaptiveLevel: Int, shaderBudget: String?
    ): Int = UltraLogic.particleCount(
        intensity, effectiveAdaptiveLevel(shaderBudget, adaptiveLevel))

    fun shaderBudgetLabel(shaderBudget: String?): String =
        when (normalizeShaderBudget(shaderBudget)) {
            "performance" -> "Performance — fewer particles, lighter smoke"
            "quality" -> "Quality — full particles and smoke"
            else -> "Auto — eases off only if frames run long"
        }

    // --- onset bands -------------------------------------------------------

    /** Typical minute ranges after a dose. Ranges, never a promise. */
    data class OnsetBand(
        val method: String,
        val onsetStartMin: Int, val onsetEndMin: Int,
        val peakStartMin: Int, val peakEndMin: Int,
        val tailStartMin: Int, val tailEndMin: Int
    ) {
        fun describe(): String =
            "Typical ranges: often felt in $onsetStartMin–$onsetEndMin min, " +
                "strongest window often $peakStartMin–$peakEndMin min, " +
                "effects often linger $tailStartMin–$tailEndMin min. " +
                "Everyone's different — food, tolerance and the product " +
                "all change this."
    }

    val onsetBands: Map<String, OnsetBand> = linkedMapOf(
        "smoke" to OnsetBand("smoke", 1, 10, 15, 45, 120, 240),
        "vape" to OnsetBand("vape", 1, 10, 15, 45, 90, 210),
        "dab" to OnsetBand("dab", 1, 5, 10, 40, 90, 240),
        "edible" to OnsetBand("edible", 30, 120, 90, 240, 360, 720),
        "tincture" to OnsetBand("tincture", 15, 45, 45, 120, 240, 480)
    )

    /** App dose methods -> band method. Unknown stays a wide smoke-like band. */
    fun bandMethod(method: String?): String =
        when (method?.trim()?.lowercase()) {
            "edible", "gummy", "capsule" -> "edible"
            "vape", "cart", "cartridge" -> "vape"
            "dab", "concentrate", "wax", "shatter" -> "dab"
            "tincture", "oil", "sublingual", "drops" -> "tincture"
            else -> "smoke" // flower, smoke, other, blank
        }

    fun bandFor(method: String?): OnsetBand =
        onsetBands.getValue(bandMethod(method))

    data class DoseInput(
        val method: String,
        val atMs: Long,
        val mg: Double? = null,
        val label: String = "",
        val planned: Boolean = false
    )

    /** Relative amplitude: mg scales gently (sqrt), unknown = 1. */
    fun doseAmplitude(mg: Double?): Double =
        if (mg == null || mg <= 0.0 || mg.isNaN()) 1.0
        else sqrt(mg / 10.0).coerceIn(0.3, 3.0)

    private fun smoothstep(x: Double): Double {
        val t = x.coerceIn(0.0, 1.0)
        return t * t * (3.0 - 2.0 * t)
    }

    /**
     * One dose's relative level [minutesAfter] using one edge of each
     * typical range. Rise onset->peak start, plateau through the
     * strongest window, ease down to zero at the tail end.
     */
    private fun levelAt(
        band: OnsetBand, minutesAfter: Double, amplitude: Double,
        onsetMin: Int, peakStartMin: Int, peakEndMin: Int, tailEndMin: Int
    ): Double {
        if (minutesAfter <= onsetMin) return 0.0
        if (minutesAfter >= tailEndMin) return 0.0
        val riseEnd = max(peakStartMin, onsetMin + 1)
        val level = when {
            minutesAfter < riseEnd ->
                smoothstep((minutesAfter - onsetMin) / (riseEnd - onsetMin))
            minutesAfter <= peakEndMin -> 1.0
            else -> 1.0 - smoothstep(
                (minutesAfter - peakEndMin) /
                    max(1, tailEndMin - peakEndMin).toDouble())
        }
        return level * amplitude
    }

    data class BandPoint(
        val atMs: Long, val low: Double, val high: Double
    ) {
        val mid: Double get() = (low + high) / 2.0
    }

    /**
     * Stacked uncertainty band at [atMs]: high edge uses the earliest
     * typical onset/peak and latest tail; low edge the latest onset
     * and earliest tail. Estimates only.
     */
    fun stackedBandAt(doses: List<DoseInput>, atMs: Long): BandPoint {
        var low = 0.0
        var high = 0.0
        for (dose in doses) {
            val band = bandFor(dose.method)
            val mins = (atMs - dose.atMs) / 60_000.0
            val amp = doseAmplitude(dose.mg)
            high += levelAt(band, mins, amp,
                band.onsetStartMin, band.peakStartMin,
                band.peakEndMin, band.tailEndMin)
            low += levelAt(band, mins, amp,
                band.onsetEndMin, band.peakEndMin,
                band.peakEndMin, band.tailStartMin)
        }
        return BandPoint(atMs, min(low, high), max(low, high))
    }

    /** Sample the stacked band every [stepMinutes] across a window. */
    fun sampleStack(
        doses: List<DoseInput>, fromMs: Long, toMs: Long,
        stepMinutes: Int = 10
    ): List<BandPoint> {
        if (toMs <= fromMs) return listOf(stackedBandAt(doses, fromMs))
        val step = max(1, stepMinutes) * 60_000L
        val out = mutableListOf<BandPoint>()
        var t = fromMs
        while (t <= toMs) {
            out += stackedBandAt(doses, t)
            t += step
        }
        if (out.last().atMs != toMs) out += stackedBandAt(doses, toMs)
        return out
    }

    // --- anti-double-dose + soft cap (warnings only, never blocks) -------

    /**
     * Warn when a planned edible lands before a prior edible's typical
     * strongest-window end plus the user's redose buffer. Returns a
     * plain warning or null. Never blocks logging.
     */
    fun antiDoubleDoseWarning(
        planned: DoseInput, priorDoses: List<DoseInput>,
        redoseBufferMinutes: Int
    ): String? {
        if (bandMethod(planned.method) != "edible") return null
        val buffer = normalizeRedoseBufferMinutes(redoseBufferMinutes)
        val band = bandFor("edible")
        val risky = priorDoses
            .filter { bandMethod(it.method) == "edible" && it.atMs <= planned.atMs }
            .maxByOrNull { it.atMs } ?: return null
        val typicalPeakEndMs = risky.atMs + band.peakEndMin * 60_000L
        val waitUntilMs = typicalPeakEndMs + buffer * 60_000L
        if (planned.atMs >= waitUntilMs) return null
        val minsLeft = max(1L, (waitUntilMs - planned.atMs + 59_999L) / 60_000L)
        return "Careful stacking edibles: the earlier edible may not " +
            "have reached its typical strongest window yet " +
            "(${band.peakStartMin}–${band.peakEndMin} min for many " +
            "people), and your redose buffer adds $buffer min. " +
            "Waiting about $minsLeft more min is the cautious move. " +
            "Everyone's different — this is a typical-range estimate, " +
            "not medical advice."
    }

    /** Daily soft cap: warning only, 0 = off. */
    fun softCapWarning(
        totalMgToday: Double, plannedMg: Double?, capMg: Double
    ): String? {
        val cap = normalizeDailySoftCapMg(capMg)
        if (cap <= 0.0) return null
        val planned = plannedMg?.takeIf { it > 0.0 } ?: 0.0
        val total = totalMgToday + planned
        if (total <= cap) return null
        return "That's about ${trimMg(total)}mg today, over your " +
            "${trimMg(cap)}mg soft cap. Just a heads-up — nothing is " +
            "blocked. Everyone's different; your call."
    }

    fun trimMg(v: Double): String =
        if (v % 1.0 == 0.0) v.toInt().toString()
        else "%.1f".format(java.util.Locale.US, v)

    /** All simulator/dose-log warnings for a planned dose. */
    fun doseWarnings(
        planned: DoseInput, priorDoses: List<DoseInput>,
        redoseBufferMinutes: Int, dailySoftCapMg: Double,
        totalMgToday: Double
    ): List<String> = listOfNotNull(
        antiDoubleDoseWarning(planned, priorDoses, redoseBufferMinutes),
        softCapWarning(totalMgToday, planned.mg, dailySoftCapMg))

    // --- Ground Me timeline -------------------------------------------------

    data class GroundTimelineEntry(
        val dose: DoseInput,
        val elapsedMinutes: Long,
        val typicalNote: String
    )

    /**
     * Real logged doses with typical-window notes. Wording never
     * states where this person is — only what is typical for many
     * people, with uncertainty.
     */
    fun groundTimeline(
        doses: List<DoseInput>, nowMs: Long
    ): List<GroundTimelineEntry> =
        doses.filter { it.atMs in 1..nowMs }
            .sortedByDescending { it.atMs }
            .map { dose ->
                val band = bandFor(dose.method)
                val elapsed = max(0L, (nowMs - dose.atMs) / 60_000L)
                val note = when {
                    elapsed < band.onsetStartMin ->
                        "Very recent. For many people a " +
                            "${band.method} takes ${band.onsetStartMin}–" +
                            "${band.onsetEndMin} min to be felt at all."
                    elapsed < band.onsetEndMin ->
                        "Still inside the typical onset window " +
                            "(${band.onsetStartMin}–${band.onsetEndMin} " +
                            "min) for many people — it may still be " +
                            "coming on. Everyone's different."
                    elapsed < band.peakEndMin ->
                        "Inside the window where effects are often " +
                            "strongest for many people " +
                            "(${band.peakStartMin}–${band.peakEndMin} " +
                            "min). That window does pass."
                    elapsed < band.tailEndMin ->
                        "Beyond the typical strongest window for many " +
                            "people; effects often linger " +
                            "${band.tailStartMin}–${band.tailEndMin} " +
                            "min total. Everyone's different."
                    else ->
                        "Beyond the typical window for many people " +
                            "(${band.tailStartMin}–${band.tailEndMin} " +
                            "min). If you still feel rough, rest, " +
                            "hydrate, and reach out to someone you trust."
                }
                GroundTimelineEntry(dose, elapsed, note)
            }

    const val GROUND_EMERGENCY_GUIDANCE =
        "Get urgent help right away — call your local emergency " +
            "number or a trusted person — if you have chest pain, " +
            "trouble breathing, fainting, or thoughts of harming " +
            "yourself. SeshBud can't diagnose or treat anything; " +
            "when in doubt, get a person involved. Adults 21+."

    const val GROUND_REASSURANCE =
        "You're okay to just sit with this for a bit. Feeling too " +
            "high is uncomfortable, and for most people it eases " +
            "with time. Sip water, have a small snack if you can, " +
            "get comfortable, and breathe slowly. Everyone's " +
            "different, so no clock here is a promise."

    // --- COA link validation + text parse -----------------------------------

    data class CoaUrlCheck(
        val ok: Boolean, val url: String, val host: String,
        val problem: String
    )

    /**
     * Validate a COA link before anything fetches or opens it.
     * https only, real-looking host, no embedded credentials.
     */
    fun validateCoaUrl(raw: String?): CoaUrlCheck {
        val url = raw?.trim().orEmpty()
        fun bad(problem: String) = CoaUrlCheck(false, url, "", problem)
        if (url.isEmpty()) return bad("Paste a COA link first.")
        if (url.length > 2048) return bad("That link is too long to be a COA link.")
        if (url.any { it.isWhitespace() }) return bad(
            "That link has spaces in it — copy the whole link and try again.")
        val uri = try { URI(url) } catch (_: Exception) {
            return bad("That doesn't look like a link.")
        }
        if (!uri.scheme.equals("https", ignoreCase = true)) return bad(
            "COA links must start with https:// so the lab page is " +
                "fetched securely.")
        if (uri.userInfo != null) return bad(
            "That link hides a username/password in it — don't open it.")
        val host = uri.host?.lowercase().orEmpty()
        if (host.isEmpty() || !host.contains('.')) return bad(
            "That link doesn't name a real lab website.")
        if (host == "localhost" || host.endsWith(".local") ||
            host.matches(Regex("""\d+\.\d+\.\d+\.\d+"""))) return bad(
            "That link points at a local/private address, not a lab site.")
        return CoaUrlCheck(true, url, host, "")
    }

    data class CoaExtraction(
        val strain: String = "",
        val thcPercent: Double? = null,
        val cbdPercent: Double? = null,
        val terpenes: List<String> = emptyList(),
        val batch: String = "",
        val labName: String = "",
        val testDate: String = "",
        val confidence: Double? = null
    ) {
        val filledCount: Int get() = listOf(
            strain.isNotBlank(), thcPercent != null, cbdPercent != null,
            terpenes.isNotEmpty(), batch.isNotBlank(),
            labName.isNotBlank(), testDate.isNotBlank()).count { it }
        val isEmpty: Boolean get() = filledCount == 0
    }

    /** Known terpene names for client-side COA text parsing. */
    val knownTerpenes = listOf(
        "myrcene", "limonene", "caryophyllene", "beta-caryophyllene",
        "pinene", "alpha-pinene", "beta-pinene", "linalool", "humulene",
        "terpinolene", "ocimene", "bisabolol", "nerolidol", "guaiol",
        "eucalyptol", "camphene", "valencene", "geraniol", "farnesene",
        "caryophyllene oxide", "isopulegol", "pulegone", "sabinene")

    /**
     * Parse pasted COA text (or QR-code text) on-device. Anecdotal
     * terpene info only — this reads numbers off a lab sheet, it
     * doesn't promise effects.
     */
    fun parseCoaText(raw: String?): CoaExtraction {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return CoaExtraction()
        fun percent(label: String): Double? {
            val patterns = listOf(
                Regex("""(?i)\b$label\b[^0-9%]{0,24}?(\d+(?:\.\d+)?)\s*%"""),
                Regex("""(?i)(\d+(?:\.\d+)?)\s*%\s*$label\b"""))
            for (pattern in patterns) {
                pattern.find(text)?.groupValues?.getOrNull(1)
                    ?.toDoubleOrNull()?.let {
                        if (it in 0.0..100.0) return it
                    }
            }
            return null
        }
        fun field(vararg labels: String): String {
            for (label in labels) {
                val match = Regex(
                    """(?im)^\s*$label\s*[:\-]\s*(.+)$""").find(text)
                val value = match?.groupValues?.getOrNull(1)?.trim()
                    ?.trim(',', ';')?.take(80).orEmpty()
                if (value.isNotBlank()) return value
            }
            return ""
        }
        val lower = text.lowercase()
        val terpenes = knownTerpenes
            .filter { lower.contains(it) }
            .map { it.replaceFirstChar { c -> c.uppercase() } }
            .distinctBy { it.lowercase().removePrefix("beta-")
                .removePrefix("alpha-") }
        val date = Regex(
            """\b(20\d{2}-\d{2}-\d{2}|\d{1,2}/\d{1,2}/20\d{2})\b""")
            .find(text)?.groupValues?.getOrNull(1).orEmpty()
        return CoaExtraction(
            strain = field("strain", "product", "product name", "sample",
                "sample name", "cultivar"),
            thcPercent = percent("THC"),
            cbdPercent = percent("CBD"),
            terpenes = terpenes,
            batch = field("batch", "lot", "batch id", "lot id",
                "batch number", "lot number"),
            labName = field("lab", "laboratory", "tested by", "lab name"),
            testDate = field("test date", "tested", "date tested",
                "analysis date").ifBlank { date })
    }

    /** Parse the /v1/coa/fetch envelope (map form, JVM-testable). */
    fun coaFromMap(result: Map<String, Any?>): Pair<CoaExtraction, Boolean> {
        var manual = result["manualEntry"] == true ||
            result["manual_entry"] == true
        @Suppress("UNCHECKED_CAST")
        val nested = (result["extraction"] as? Map<String, Any?>)
            ?: (result["data"] as? Map<String, Any?>)
        val o: Map<String, Any?> = nested ?: result
        if (o["manualEntry"] == true) manual = true
        fun str(vararg keys: String): String {
            for (key in keys) {
                val v = o[key]
                if (v != null && v != JsonNull) {
                    val s = v.toString().trim()
                    if (s.isNotBlank() && s != "null") return s
                }
            }
            return ""
        }
        fun num(vararg keys: String): Double? {
            for (key in keys) {
                when (val v = o[key]) {
                    is Number -> return v.toDouble()
                    is String -> v.trim().removeSuffix("%")
                        .toDoubleOrNull()?.let { return it }
                    else -> Unit
                }
            }
            return null
        }
        val terpenes = when (val v = o["terpenes"]) {
            is List<*> -> v.map { it?.toString().orEmpty().trim() }
                .filter { it.isNotBlank() && it != "null" }
            is String -> V2Logic.parseTerpenes(v)
            else -> emptyList()
        }
        val extraction = CoaExtraction(
            strain = str("strain", "strainName", "name", "productName"),
            thcPercent = num("thcPercent", "thc_percent", "thc"),
            cbdPercent = num("cbdPercent", "cbd_percent", "cbd"),
            terpenes = terpenes,
            batch = str("batch", "batchId", "lot"),
            labName = str("labName", "lab_name", "lab"),
            testDate = str("testDate", "test_date", "date"),
            confidence = num("confidence"))
        return extraction to (manual || extraction.isEmpty)
    }

    fun coaStatus(extraction: CoaExtraction, manualEntry: Boolean): String =
        when {
            extraction.isEmpty ->
                "Couldn't read COA fields from that — type them in " +
                    "below, then save. Nothing saves until you confirm."
            manualEntry ->
                "Only part of that COA read cleanly — check every " +
                    "field against the lab sheet, fix anything, then save."
            else ->
                "Read ${extraction.filledCount} field" +
                    (if (extraction.filledCount == 1) "" else "s") +
                    " from the COA — check them against the lab sheet " +
                    "before saving. Terpene notes are anecdotal, not " +
                    "a promise of effects."
        }

    // --- cure tracker --------------------------------------------------------

    data class HumidityLog(val atMs: Long, val percent: Int)

    data class CureEntry(
        val id: String,
        val stashId: String = "",
        val strain: String = "",
        val startMs: Long,
        val burpIntervalHours: Int = 24,
        val lastBurpMs: Long = 0L,
        val humidity: List<HumidityLog> = emptyList(),
        val notes: String = "",
        val serverId: String = ""
    )

    fun normalizeBurpIntervalHours(v: Int): Int = v.coerceIn(1, 24 * 14)

    /** True when [hour] falls in quiet hours [startHour, endHour). */
    fun inQuietHours(hour: Int, startHour: Int, endHour: Int): Boolean {
        val h = ((hour % 24) + 24) % 24
        val start = ((startHour % 24) + 24) % 24
        val end = ((endHour % 24) + 24) % 24
        if (start == end) return false
        return if (start < end) h in start until end
        else h >= start || h < end
    }

    /**
     * Next burp due time. A due time inside quiet hours slides to
     * the end of quiet hours (local time) instead of nagging at 3am.
     */
    fun nextBurpDueMs(
        entry: CureEntry, quietStartHour: Int, quietEndHour: Int,
        zoneId: String = Hotfix241.deviceTimeZoneId()
    ): Long {
        val intervalMs =
            normalizeBurpIntervalHours(entry.burpIntervalHours) * 3_600_000L
        var due = max(entry.startMs, entry.lastBurpMs) + intervalMs
        try {
            val zone = ZoneId.of(zoneId)
            var guard = 0
            while (guard < 48) {
                val zoned = Instant.ofEpochMilli(due).atZone(zone)
                if (!inQuietHours(zoned.hour, quietStartHour, quietEndHour)) break
                // Slide to the next quiet-end hour boundary.
                var candidate = zoned.withMinute(0).withSecond(0).withNano(0)
                do {
                    candidate = candidate.plusHours(1)
                } while (inQuietHours(candidate.hour, quietStartHour,
                        quietEndHour))
                due = candidate.toInstant().toEpochMilli()
                guard++
            }
        } catch (_: Exception) { /* keep the unshifted due time */ }
        return due
    }

    fun burpDue(
        entry: CureEntry, nowMs: Long,
        quietStartHour: Int, quietEndHour: Int,
        zoneId: String = Hotfix241.deviceTimeZoneId()
    ): Boolean = nowMs >= nextBurpDueMs(entry, quietStartHour, quietEndHour, zoneId)

    fun burpDueLabel(
        entry: CureEntry, nowMs: Long,
        quietStartHour: Int, quietEndHour: Int,
        zoneId: String = Hotfix241.deviceTimeZoneId()
    ): String {
        val due = nextBurpDueMs(entry, quietStartHour, quietEndHour, zoneId)
        val diffMin = (due - nowMs) / 60_000L
        return when {
            diffMin <= 0 -> "Burp due now"
            diffMin < 60 -> "Burp in ${max(1L, diffMin)} min"
            diffMin < 60 * 24 -> "Burp in ${diffMin / 60}h ${diffMin % 60}m"
            else -> "Burp in ${diffMin / (60 * 24)}d " +
                "${(diffMin % (60 * 24)) / 60}h"
        }
    }

    /** Typical jar humidity target while curing. */
    const val HUMIDITY_TARGET_MIN = 58
    const val HUMIDITY_TARGET_MAX = 62

    fun humidityStatus(percent: Int?): String = when {
        percent == null ->
            "No humidity logged yet. $HUMIDITY_TARGET_MIN–" +
                "$HUMIDITY_TARGET_MAX% RH is the typical target range " +
                "many growers aim for."
        percent < HUMIDITY_TARGET_MIN ->
            "$percent% RH — below the typical " +
                "$HUMIDITY_TARGET_MIN–$HUMIDITY_TARGET_MAX% target. " +
                "Many growers burp less often and check the seal."
        percent > HUMIDITY_TARGET_MAX ->
            "$percent% RH — above the typical " +
                "$HUMIDITY_TARGET_MIN–$HUMIDITY_TARGET_MAX% target. " +
                "Many growers burp and check for excess moisture."
        else ->
            "$percent% RH — inside the typical " +
                "$HUMIDITY_TARGET_MIN–$HUMIDITY_TARGET_MAX% target range."
    }

    fun cureAgeDays(startMs: Long, nowMs: Long): Long =
        if (startMs <= 0L || nowMs < startMs) 0L
        else (nowMs - startMs) / 86_400_000L

    fun freshnessLabel(startMs: Long, nowMs: Long): String {
        if (startMs <= 0L) return ""
        val days = cureAgeDays(startMs, nowMs)
        return when {
            days <= 0L -> "Curing · started today"
            days == 1L -> "Curing · day 1"
            days < 14L -> "Curing · day $days"
            days < 60L -> "Cured ${days / 7}w ${days % 7}d"
            else -> "Cured ${days / 30}mo ${days % 30}d — check aroma " +
                "and moisture; older flower often fades"
        }
    }

    /** Cure entry as a sync payload map (POST /v1/cure). */
    fun curePayloadMap(entry: CureEntry): Map<String, Any?> = linkedMapOf(
        "stashId" to entry.stashId.ifBlank { JsonNull },
        "strain" to entry.strain,
        "startMs" to entry.startMs,
        "burpIntervalHours" to normalizeBurpIntervalHours(entry.burpIntervalHours),
        "lastBurpMs" to entry.lastBurpMs,
        "humidity" to entry.humidity.map {
            linkedMapOf<String, Any?>("atMs" to it.atMs, "percent" to it.percent)
        },
        "notes" to entry.notes)

    /** Parse a cure entry from a plain map (local store or server). */
    fun cureFromMap(o: Map<String, Any?>): CureEntry? {
        fun str(vararg keys: String): String {
            for (key in keys) {
                val v = o[key]
                if (v != null && v != JsonNull) {
                    val s = v.toString().trim()
                    if (s.isNotBlank() && s != "null") return s
                }
            }
            return ""
        }
        fun long(vararg keys: String): Long {
            for (key in keys) {
                when (val v = o[key]) {
                    is Number -> return v.toLong()
                    is String -> v.toLongOrNull()?.let { return it }
                    else -> Unit
                }
            }
            return 0L
        }
        val startMs = long("startMs", "start_ms", "startedAtMs")
        val id = str("id", "localId")
        if (startMs <= 0L && id.isBlank()) return null
        val humidity = (o["humidity"] as? List<*>)?.mapNotNull { item ->
            @Suppress("UNCHECKED_CAST")
            val m = item as? Map<String, Any?> ?: return@mapNotNull null
            val at = (m["atMs"] as? Number)?.toLong()
                ?: (m["atMs"] as? String)?.toLongOrNull() ?: 0L
            val pct = (m["percent"] as? Number)?.toInt()
                ?: (m["percent"] as? String)?.toIntOrNull() ?: -1
            if (at > 0L && pct in 0..100) HumidityLog(at, pct) else null
        } ?: emptyList()
        return CureEntry(
            id = id.ifBlank { "cure_$startMs" },
            stashId = str("stashId", "stash_id"),
            strain = str("strain", "strainName"),
            startMs = if (startMs > 0L) startMs else System.currentTimeMillis(),
            burpIntervalHours = normalizeBurpIntervalHours(
                long("burpIntervalHours", "burp_interval_hours")
                    .toInt().takeIf { it > 0 } ?: 24),
            lastBurpMs = long("lastBurpMs", "last_burp_ms"),
            humidity = humidity.sortedBy { it.atMs },
            notes = str("notes"),
            serverId = str("serverId", "server_id"))
    }

    fun cureListFromMap(result: Map<String, Any?>): List<CureEntry> {
        val raw = (result["items"] as? List<*>) ?: (result["cure"] as? List<*>)
            ?: (result["entries"] as? List<*>) ?: return emptyList()
        return raw.mapNotNull { item ->
            @Suppress("UNCHECKED_CAST")
            (item as? Map<String, Any?>)?.let { cureFromMap(it) }
        }
    }

    // --- vape temp steps + dab timer -----------------------------------------

    val defaultVapeStepsC = listOf(170, 185, 200, 215)
    const val VAPE_TEMP_MIN_C = 120
    const val VAPE_TEMP_MAX_C = 230

    fun normalizeVapeSteps(steps: List<Int>): List<Int> =
        steps.map { it.coerceIn(VAPE_TEMP_MIN_C, VAPE_TEMP_MAX_C) }
            .distinct().sorted()
            .ifEmpty { defaultVapeStepsC }
            .take(8)

    data class VapeStepState(
        val stepIndex: Int, val stepEndsAtMs: Long,
        val stepSeconds: Int, val running: Boolean
    )

    fun vapeStepRemainingSec(state: VapeStepState, nowMs: Long): Long =
        if (!state.running) state.stepSeconds.toLong()
        else max(0L, (state.stepEndsAtMs - nowMs + 999L) / 1000L)

    /** Advance when a step timer finishes; null = session complete. */
    fun vapeStepAdvance(
        state: VapeStepState, stepCount: Int, nowMs: Long
    ): VapeStepState? {
        if (!state.running || nowMs < state.stepEndsAtMs) return state
        val next = state.stepIndex + 1
        if (next >= max(1, stepCount)) return null
        return state.copy(stepIndex = next,
            stepEndsAtMs = nowMs + state.stepSeconds * 1000L)
    }

    enum class DabPhase { IDLE, HEATING, COOLING, READY }

    data class DabState(
        val phase: DabPhase = DabPhase.IDLE,
        val phaseEndsAtMs: Long = 0L,
        val heatSeconds: Int = 45,
        val coolSeconds: Int = 45
    )

    fun normalizeDabSeconds(v: Int): Int = v.coerceIn(5, 300)

    fun dabStartHeat(state: DabState, nowMs: Long): DabState = state.copy(
        phase = DabPhase.HEATING,
        phaseEndsAtMs = nowMs + normalizeDabSeconds(state.heatSeconds) * 1000L)

    /** Tick the dab state machine; READY is sticky until reset. */
    fun dabTick(state: DabState, nowMs: Long): DabState = when {
        state.phase == DabPhase.HEATING && nowMs >= state.phaseEndsAtMs ->
            state.copy(phase = DabPhase.COOLING,
                phaseEndsAtMs = nowMs +
                    normalizeDabSeconds(state.coolSeconds) * 1000L)
        state.phase == DabPhase.COOLING && nowMs >= state.phaseEndsAtMs ->
            state.copy(phase = DabPhase.READY, phaseEndsAtMs = 0L)
        else -> state
    }

    fun dabRemainingSec(state: DabState, nowMs: Long): Long =
        if (state.phase == DabPhase.HEATING ||
            state.phase == DabPhase.COOLING)
            max(0L, (state.phaseEndsAtMs - nowMs + 999L) / 1000L)
        else 0L

    fun dabPhaseLabel(state: DabState): String = when (state.phase) {
        DabPhase.IDLE -> "Ready when you are"
        DabPhase.HEATING -> "Heating…"
        DabPhase.COOLING -> "Cooling — patience pays"
        DabPhase.READY -> "Ready — go easy, start low"
    }

    /** Heat glow 0..1 for the hero: ramps up heating, eases cooling. */
    fun dabHeatGlow(state: DabState, nowMs: Long): Float = when (state.phase) {
        DabPhase.IDLE -> 0f
        DabPhase.READY -> 0.55f
        DabPhase.HEATING -> {
            val total = normalizeDabSeconds(state.heatSeconds) * 1000L
            val left = max(0L, state.phaseEndsAtMs - nowMs)
            (1f - left.toFloat() / total).coerceIn(0f, 1f)
        }
        DabPhase.COOLING -> {
            val total = normalizeDabSeconds(state.coolSeconds) * 1000L
            val left = max(0L, state.phaseEndsAtMs - nowMs)
            (0.55f + 0.45f * (left.toFloat() / total)).coerceIn(0f, 1f)
        }
    }

    // --- toolkit completeness -------------------------------------------------

    val wave3ToolIds = listOf("groundme", "onset", "cure", "vape")

    /** Catalog problems (empty = complete). Guards the 12-tool catalog. */
    fun catalogProblems(
        catalog: List<ToolkitLogic.ToolDef>,
        categories: List<String>
    ): List<String> {
        val problems = mutableListOf<String>()
        val ids = catalog.map { it.id }
        if (ids.size != ids.distinct().size) problems += "duplicate tool ids"
        for (id in wave3ToolIds) {
            if (id !in ids) problems += "missing Wave 3 tool: $id"
        }
        for (tool in catalog) {
            if (tool.category !in categories)
                problems += "${tool.id}: unknown category ${tool.category}"
            if (tool.title.isBlank() || tool.description.isBlank() ||
                tool.keywords.isEmpty())
                problems += "${tool.id}: incomplete catalog entry"
        }
        for (category in categories) {
            if (catalog.none { it.category == category })
                problems += "empty category: $category"
        }
        return problems
    }
}
