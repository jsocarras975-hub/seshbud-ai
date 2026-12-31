package com.seshbud.ai

import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 2.0.0 pure logic (no Android APIs) so it unit-tests on the JVM:
 * proposed actions, edible guardrail, hands-free silence, onset
 * personalization, sweet-spot/spend formatting, offline queue merge,
 * PIN hashing, gallery filtering, reminder timing, discreet text.
 */

/** One backend-proposed action attached to an assistant reply. */
internal data class ProposedAction(
    val id: String,
    val type: String,
    val label: String,
    /** Raw JSON object string for the payload (parsed at execute time). */
    val payloadJson: String = "{}",
    val requiresConfirmation: Boolean = true
)

internal object V2Logic {

    // --- proposed actions ---------------------------------------------------

    /** Dedupe by id (falling back to type+label), keep first, cap the row. */
    fun dedupeActions(actions: List<ProposedAction>, max: Int = 4): List<ProposedAction> {
        val seen = mutableSetOf<String>()
        return actions.filter { action ->
            val key = action.id.ifBlank { action.type + "|" + action.label }
            action.label.isNotBlank() && seen.add(key)
        }.take(max)
    }

    fun isEdibleAction(action: ProposedAction): Boolean {
        val hay = (action.type + " " + action.label + " " + action.payloadJson).lowercase()
        return "edible" in hay || "gummy" in hay || "gummies" in hay
    }

    fun isDoseAction(action: ProposedAction): Boolean {
        val type = action.type.lowercase()
        return "dose" in type || "log" in type
    }

    // --- edible guardrail ---------------------------------------------------

    data class EdibleGuardrail(
        val warn: Boolean,
        val message: String,
        val suggestedWaitMinutes: Int
    )

    private val mgRegex = Regex("""(\d+(?:\.\d+)?)\s*mg""", RegexOption.IGNORE_CASE)
    private val edibleWords = listOf(
        "edible", "gummy", "gummies", "brownie", "cookie", "chocolate", "capsule", "tincture"
    )

    fun extractMg(text: String): Double? =
        mgRegex.find(text)?.groupValues?.getOrNull(1)?.toDoubleOrNull()

    fun mentionsEdible(text: String): Boolean {
        val lower = text.lowercase()
        return edibleWords.any { it in lower }
    }

    /**
     * Warn when a message/action implies an edible dose, especially a large
     * one or a second dose inside the wait window. Never blocks — advises.
     */
    fun edibleGuardrail(
        text: String,
        minutesSinceLastEdible: Long? = null,
        waitMinutes: Int = 120
    ): EdibleGuardrail {
        val mg = extractMg(text)
        val edible = mentionsEdible(text)
        val insideWindow = minutesSinceLastEdible != null &&
            minutesSinceLastEdible in 0 until waitMinutes.toLong()
        return when {
            edible && insideWindow -> EdibleGuardrail(
                true,
                "⚠️ You had an edible ${minutesSinceLastEdible}m ago. Edibles can take " +
                    "1–2 hours to peak — wait out the full ${waitMinutes}m before taking more.",
                waitMinutes
            )
            edible && mg != null && mg >= 50.0 -> EdibleGuardrail(
                true,
                "⚠️ That's a big edible dose (${formatMg(mg)}). Start low, go slow — " +
                    "give it at least ${waitMinutes}m before even thinking about more.",
                waitMinutes
            )
            edible && mg != null && mg >= 20.0 -> EdibleGuardrail(
                true,
                "🍬 Edible logged at ${formatMg(mg)}. It may not peak for 1–2 hours — " +
                    "want a wait timer so you don't stack doses?",
                waitMinutes
            )
            edible -> EdibleGuardrail(
                true,
                "🍬 Edibles sneak up slow. Give it ${waitMinutes}m before taking more — " +
                    "want a wait timer?",
                waitMinutes
            )
            else -> EdibleGuardrail(false, "", waitMinutes)
        }
    }

    fun formatMg(mg: Double): String =
        if (mg % 1.0 == 0.0) "${mg.toInt()}mg" else "${(mg * 10).roundToInt() / 10.0}mg"

    /** Minutes left in the edible wait, or null when no wait is running. */
    fun edibleWaitLeftMinutes(lastEdibleAtMs: Long?, nowMs: Long, waitMinutes: Int): Long? {
        if (lastEdibleAtMs == null) return null
        val left = waitMinutes - (nowMs - lastEdibleAtMs) / 60_000L
        return if (left > 0) left else null
    }

    // --- hands-free voice ---------------------------------------------------

    /**
     * Auto-send when hands-free capture has a stable partial/final transcript
     * and silence has lasted at least [silenceSeconds]. Guards against
     * re-sending the same utterance.
     */
    fun shouldAutoSend(
        handsFree: Boolean,
        transcript: String,
        lastChangeMs: Long,
        nowMs: Long,
        silenceSeconds: Int,
        lastSentTranscript: String
    ): Boolean {
        if (!handsFree) return false
        val clean = transcript.trim()
        if (clean.length < 2) return false
        if (clean.equals(lastSentTranscript.trim(), ignoreCase = true)) return false
        return nowMs - lastChangeMs >= silenceSeconds.coerceIn(1, 10) * 1000L
    }

    fun shouldAutoListen(
        handsFree: Boolean,
        autoListenAfterTts: Boolean,
        sessionActive: Boolean,
        busy: Boolean,
        speaking: Boolean
    ): Boolean = handsFree && autoListenAfterTts && sessionActive && !busy && !speaking

    // --- onset personalization ----------------------------------------------

    /**
     * Learned peak minute for a method from observed "feeling it / peaking"
     * taps. Blends observations with the default window so one early tap
     * doesn't yank the curve; clamps to a sane range per method.
     */
    fun personalizedPeakMinutes(
        method: String,
        observedPeakMinutes: List<Int>,
        defaultPeakMinutes: Int
    ): Int {
        val clean = observedPeakMinutes.filter { it in 1..360 }
        if (clean.isEmpty()) return defaultPeakMinutes
        val observedAvg = clean.average()
        // Weight observations more as they accumulate (max ~80%).
        val weight = minOf(0.8, 0.35 + 0.15 * clean.size)
        val blended = defaultPeakMinutes * (1 - weight) + observedAvg * weight
        val (lo, hi) = when (method.lowercase()) {
            "edible" -> 30 to 240
            "dab" -> 3 to 45
            "vape" -> 4 to 60
            "flower" -> 5 to 75
            else -> 5 to 120
        }
        return blended.roundToInt().coerceIn(lo, hi)
    }

    /** Minutes between dose and a calibration tap, clamped for storage. */
    fun onsetObservationMinutes(doseAtMs: Long, tapAtMs: Long): Int? {
        if (doseAtMs <= 0L) return null
        val mins = ((tapAtMs - doseAtMs) / 60_000L).toInt()
        return if (mins in 1..360) mins else null
    }

    // --- sweet spot + spend ---------------------------------------------------

    fun sweetSpotHeadline(
        bestMethod: String?, minMg: Double?, maxMg: Double?, bestStrain: String?
    ): String {
        val parts = mutableListOf<String>()
        if (!bestMethod.isNullOrBlank()) parts += bestMethod.replaceFirstChar { it.uppercase() }
        if (minMg != null && maxMg != null && maxMg >= minMg) {
            parts += if (abs(maxMg - minMg) < 0.01) formatMg(minMg)
                else "${formatMg(minMg)}–${formatMg(maxMg)}"
        } else if (minMg != null) parts += "~${formatMg(minMg)}"
        if (!bestStrain.isNullOrBlank()) parts += bestStrain
        return if (parts.isEmpty()) "Log a few more seshes and check-ins and I'll find your sweet spot."
            else parts.joinToString(" · ")
    }

    /** Value of stash on hand: sum(grams * pricePerGram) where priced. */
    fun stashValue(items: List<Pair<Double, Double?>>): Double =
        items.sumOf { (grams, pricePerGram) ->
            if (pricePerGram == null || pricePerGram <= 0.0 || grams <= 0.0) 0.0
            else grams * pricePerGram
        }

    /**
     * 2.4.1: this was never "spend" — it is the value of priced stash
     * added in the last 7 days and still on hand (see
     * Hotfix241.weeklyAddedValue). Kept as a delegating alias so old
     * call sites stay honest about what the number is.
     */
    fun weeklySpend(
        items: List<Triple<Double, Double?, Long>>,
        nowMs: Long
    ): Double = Hotfix241.weeklyAddedValue(items, nowMs)

    fun formatMoney(amount: Double): String =
        "$" + "%.2f".format(java.util.Locale.US, amount.coerceAtLeast(0.0))

    /**
     * Budget vs value ADDED this week (still on hand) — not money
     * spent and not value consumed, and the label says so.
     */
    fun budgetLabel(weeklyAddedValue: Double, weeklyBudget: Double): String = when {
        weeklyBudget <= 0.0 -> "No weekly budget set."
        weeklyAddedValue > weeklyBudget ->
            "⚠️ ${formatMoney(weeklyAddedValue)} of stash added this week — over your ${formatMoney(weeklyBudget)} budget."
        weeklyAddedValue >= weeklyBudget * 0.8 ->
            "${formatMoney(weeklyAddedValue)} of ${formatMoney(weeklyBudget)} added this week — getting close."
        else -> "${formatMoney(weeklyAddedValue)} of ${formatMoney(weeklyBudget)} added this week. On track 🌿"
    }

    fun runwayLabel(totalGrams: Double, estimatedDaysLeft: Int?): String = when {
        totalGrams <= 0.0 -> "Stash empty."
        estimatedDaysLeft == null -> "%.1fg in stash — log a few doses to estimate runway.".format(java.util.Locale.US, totalGrams)
        estimatedDaysLeft <= 0 -> "%.1fg left — running low.".format(java.util.Locale.US, totalGrams)
        else -> "%.1fg left (~%d day%s runway)".format(java.util.Locale.US, totalGrams, estimatedDaysLeft, if (estimatedDaysLeft == 1) "" else "s")
    }

    // --- offline queue --------------------------------------------------------

    // 2.7.0: idempotencyKey is the dose's UUID, sent as the
    // Idempotency-Key header (+ field) on sync so a retry can never
    // double-log. Blank on pre-2.7.0 rows until migration derives one.
    data class QueuedDose(
        val localId: String,
        val bodyJson: String,
        val queuedAtMs: Long,
        val idempotencyKey: String = ""
    )

    /** Merge queued doses, dedupe by localId, oldest first, capped. */
    fun mergeQueue(
        existing: List<QueuedDose>, incoming: List<QueuedDose>, max: Int = 100
    ): List<QueuedDose> {
        val byId = LinkedHashMap<String, QueuedDose>()
        (existing + incoming).forEach { item ->
            if (item.localId.isNotBlank() && item.bodyJson.isNotBlank()) {
                byId.putIfAbsent(item.localId, item)
            }
        }
        return byId.values.sortedBy { it.queuedAtMs }.takeLast(max)
    }

    fun queuedLabel(count: Int): String = when {
        count <= 0 -> ""
        count == 1 -> "⏳ 1 dose queued offline — will sync when you're back online."
        else -> "⏳ $count doses queued offline — will sync when you're back online."
    }

    // --- PIN lock ---------------------------------------------------------------

    private const val PBKDF2_ITERATIONS = 100_000

    fun isValidPin(pin: String): Boolean =
        pin.length in 4..8 && pin.all { it.isDigit() }

    private fun pbkdf2Hex(pin: String, salt: String, iterations: Int): String {
        val spec = javax.crypto.spec.PBEKeySpec(
            pin.toCharArray(), salt.toByteArray(Charsets.UTF_8), iterations, 256
        )
        val bytes = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(spec).encoded
        spec.clearPassword()
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun legacySha256Hex(pin: String, salt: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$salt:$pin".toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    /** Salted PBKDF2WithHmacSHA256 hash. The raw PIN is never stored. */
    fun hashPin(pin: String, salt: String): String =
        "pbkdf2$$PBKDF2_ITERATIONS$${pbkdf2Hex(pin, salt, PBKDF2_ITERATIONS)}"

    fun pinMatches(pin: String, salt: String, expectedHash: String): Boolean {
        if (expectedHash.isBlank()) return false
        val actual = if (expectedHash.startsWith("pbkdf2$")) {
            val parts = expectedHash.split('$')
            val iterations = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(1_000, 1_000_000)
                ?: return false
            "pbkdf2$$iterations$${pbkdf2Hex(pin, salt, iterations)}"
        } else {
            legacySha256Hex(pin, salt)
        }
        // Constant-time-ish comparison.
        if (actual.length != expectedHash.length) return false
        var diff = 0
        for (i in actual.indices) diff = diff or (actual[i].code xor expectedHash[i].code)
        return diff == 0
    }

    // --- gallery ----------------------------------------------------------------

    data class GalleryMeta(val favorite: Boolean, val tags: List<String>)

    fun normalizeTags(raw: String): List<String> =
        raw.split(',', ';', '#').map { it.trim().lowercase() }
            .filter { it.isNotBlank() }.distinct().take(12)

    fun galleryMatches(
        name: String, meta: GalleryMeta, filter: String, query: String
    ): Boolean {
        val q = query.trim().lowercase()
        val filterOk = when {
            filter.equals("Favorites", ignoreCase = true) -> meta.favorite
            filter.equals("All", ignoreCase = true) || filter.isBlank() -> true
            else -> meta.tags.any { it.equals(filter, ignoreCase = true) }
        }
        if (!filterOk) return false
        if (q.isBlank()) return true
        return name.lowercase().contains(q) ||
            meta.tags.any { it.contains(q) }
    }

    // --- sesh card ----------------------------------------------------------------

    val seshCardTemplates = listOf("Poster", "Minimal Glass", "Receipt", "Terpene Radar")

    fun normalizeCardTemplate(raw: String): String =
        seshCardTemplates.firstOrNull { it.equals(raw.trim(), ignoreCase = true) } ?: "Poster"

    /** Card lines honoring privacy toggles. */
    fun seshCardLines(
        strain: String, mgLabel: String, durationLabel: String,
        hideStrain: Boolean, hideMg: Boolean
    ): List<String> {
        val lines = mutableListOf<String>()
        lines += if (hideStrain || strain.isBlank()) "A good sesh" else strain
        if (!hideMg && mgLabel.isNotBlank()) lines += mgLabel
        if (durationLabel.isNotBlank()) lines += durationLabel
        return lines
    }

    /** Deterministic 0..1 radar value per terpene name (stable per strain). */
    fun terpeneRadarValue(terpene: String, strain: String): Float {
        var hash = 0
        for (c in (strain.lowercase() + "|" + terpene.lowercase())) {
            hash = (hash * 31 + c.code) and 0x7fffffff
        }
        return 0.35f + (hash % 60) / 100f
    }

    fun parseTerpenes(raw: String): List<String> =
        raw.split(',', ';', '/').map { it.trim() }.filter { it.isNotBlank() }
            .distinctBy { it.lowercase() }.take(8)

    // --- reminders ------------------------------------------------------------------

    /**
     * Next daily trigger (epoch ms) for [hour]:00 local, given the local
     * day start and current time-of-day. Pure so it can be tested without
     * Calendar: caller supplies local midnight + now.
     */
    fun nextDailyTriggerMs(localMidnightMs: Long, nowMs: Long, hour: Int): Long {
        val today = localMidnightMs + hour.coerceIn(0, 23) * 3_600_000L
        return if (today > nowMs + 60_000L) today else today + 86_400_000L
    }

    // --- discreet mode ----------------------------------------------------------------

    fun notificationTitle(discreet: Boolean, normal: String): String =
        if (discreet) "Daily Notes" else normal

    fun notificationText(discreet: Boolean, normal: String): String =
        if (discreet) "You have a reminder." else normal

    // --- label scan ---------------------------------------------------------------------

    /** Tidy a scanned numeric field: strips %, $, commas; null when absent. */
    fun parseScannedNumber(raw: String?): Double? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw.replace("%", "").replace("$", "").replace(",", "")
            .replace(Regex("[^0-9.]"), "").trim('.')
        return cleaned.toDoubleOrNull()
    }

    fun normalizeScanType(raw: String?): String = when (raw?.trim()?.lowercase()) {
        "vape", "cartridge", "cart", "disposable" -> "vape"
        "edible", "gummy", "gummies", "chocolate", "beverage" -> "edible"
        "dab", "concentrate", "wax", "rosin", "resin", "hash" -> "dab"
        "flower", "bud", "pre-roll", "preroll", "joint" -> "flower"
        else -> "flower"
    }
}
