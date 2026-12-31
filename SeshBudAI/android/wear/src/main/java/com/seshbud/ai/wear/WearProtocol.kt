package com.seshbud.ai.wear

/**
 * 2.8.0 Stage B chunk 3 — Wear OS companion wire protocol.
 *
 * IDENTICAL wire format to the phone's WearSyncLogic.kt (separate
 * APK, no shared module). Unit tests on both sides pin the exact
 * strings; change one side and both test suites must change.
 *
 * The watch holds no auth token and never calls the API. Dose
 * taps go to the phone over the Wearable Data Layer; the phone
 * queues them under the signed-in account with the watch-minted
 * UUID as the idempotency key and acks back. A dose leaves the
 * watch queue only on a queued/duplicate ack.
 */
internal object WearProtocol {

    const val PATH_DOSE_LOG = "/seshbud/dose-log"
    const val PATH_DOSE_ACK = "/seshbud/dose-ack"
    const val PATH_SESH_STATUS = "/seshbud/sesh-status"

    const val ACK_QUEUED = "queued"
    const val ACK_DUPLICATE = "duplicate"
    const val ACK_NEEDS_SIGNIN = "needs_signin"
    const val ACK_INVALID = "invalid"

    val DOSE_METHODS = setOf("flower", "vape", "edible", "dab", "tincture")

    data class DosePreset(
        val id: String,
        val label: String,
        val method: String,
        val amountLabel: String,
        val mg: Double?
    )

    val DOSE_PRESETS: List<DosePreset> = listOf(
        DosePreset("smoke-hit", "🌿 Smoke · 1 hit", "flower", "Smoke · 1 hit", null),
        DosePreset("vape-hit", "💨 Vape · 1 hit", "vape", "Vape · 1 hit", null),
        DosePreset("edible-5", "🍬 Edible · 5 mg", "edible", "Edible · 5 mg", 5.0),
        DosePreset("edible-10", "🍬 Edible · 10 mg", "edible", "Edible · 10 mg", 10.0),
        DosePreset("dab-hit", "🔥 Dab · 1 hit", "dab", "Dab · 1 hit", null)
    )

    data class WearDose(
        val uuid: String,
        val method: String,
        val amountLabel: String,
        val mg: Double?,
        val createdAtMs: Long
    )

    fun isUuidLike(value: String): Boolean =
        value.matches(
            Regex("(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-" +
                "[0-9a-f]{4}-[0-9a-f]{12}"))

    private fun enc(value: String): String =
        java.net.URLEncoder.encode(value, "UTF-8")

    private fun dec(value: String): String = try {
        java.net.URLDecoder.decode(value, "UTF-8")
    } catch (_: Exception) { "" }

    fun encodeDosePayload(dose: WearDose): String = listOf(
        "v1",
        enc(dose.uuid.trim()),
        enc(dose.method.trim().lowercase()),
        enc(dose.amountLabel.trim()),
        dose.mg?.toString().orEmpty(),
        dose.createdAtMs.toString()
    ).joinToString("|")

    fun decodeDosePayload(raw: String?): WearDose? {
        if (raw.isNullOrBlank() || raw.length > 512) return null
        val parts = raw.split("|")
        if (parts.size != 6 || parts[0] != "v1") return null
        val uuid = dec(parts[1]).trim()
        if (!isUuidLike(uuid)) return null
        val method = dec(parts[2]).trim().lowercase()
        if (method !in DOSE_METHODS) return null
        val label = dec(parts[3]).trim()
        if (label.isBlank() || label.length > 80) return null
        val mg = if (parts[4].isBlank()) null
            else parts[4].toDoubleOrNull() ?: return null
        if (mg != null && (mg <= 0.0 || mg > 1000.0)) return null
        val createdAtMs = parts[5].toLongOrNull() ?: return null
        if (createdAtMs <= 0L) return null
        return WearDose(uuid, method, label, mg, createdAtMs)
    }

    fun encodeAck(uuid: String, status: String): String =
        "${enc(uuid.trim())}|${enc(status.trim())}"

    fun decodeAck(raw: String?): Pair<String, String>? {
        if (raw.isNullOrBlank()) return null
        val parts = raw.split("|")
        if (parts.size != 2) return null
        val uuid = dec(parts[0]).trim()
        val status = dec(parts[1]).trim()
        if (!isUuidLike(uuid) || status.isBlank()) return null
        return uuid to status
    }

    fun ackClearsQueue(status: String): Boolean =
        status == ACK_QUEUED || status == ACK_DUPLICATE

    fun ackStatusLabel(status: String): String = when (status) {
        ACK_QUEUED -> "Logged via phone 🌿"
        ACK_DUPLICATE -> "Already logged 🌿"
        ACK_NEEDS_SIGNIN -> "Open SeshBud on your phone and sign in — dose stays queued on the watch"
        ACK_INVALID -> "That dose couldn't be read — it stays queued on the watch"
        else -> "Waiting for phone…"
    }

    /** Dedupe by UUID (first wins), oldest first, capped. */
    fun mergeWearQueue(
        existing: List<WearDose>, incoming: List<WearDose>,
        cap: Int = 50
    ): List<WearDose> {
        val seen = HashSet<String>()
        return (existing + incoming)
            .filter { it.uuid.isNotBlank() && seen.add(it.uuid) }
            .sortedBy { it.createdAtMs }
            .takeLast(cap.coerceAtLeast(1))
    }

    fun applyAck(
        queue: List<WearDose>, uuid: String, status: String
    ): List<WearDose> =
        if (ackClearsQueue(status)) queue.filterNot { it.uuid == uuid }
        else queue

    data class SeshStatus(
        val active: Boolean,
        val startedAtMs: Long,
        val detail: String,
        val updatedAtMs: Long
    )

    fun elapsedLabel(startedAtMs: Long, nowMs: Long): String {
        if (startedAtMs <= 0L || nowMs <= startedAtMs) return "0m"
        val totalMin = (nowMs - startedAtMs) / 60_000L
        if (totalMin < 60L) return "${totalMin}m"
        val hours = totalMin / 60L
        val mins = totalMin % 60L
        return if (mins == 0L) "${hours}h"
            else "${hours}h ${mins.toString().padStart(2, '0')}m"
    }

    /** Complication (text, title). Detail arrives pre-stripped
     *  from the phone in discreet/decoy mode; an empty detail with
     *  an active timer therefore reads as the generic "Timer". */
    fun complicationText(
        status: SeshStatus, nowMs: Long
    ): Pair<String, String> = when {
        status.active && status.detail.isBlank() ->
            elapsedLabel(status.startedAtMs, nowMs) to "Timer"
        status.active ->
            elapsedLabel(status.startedAtMs, nowMs) to "Sesh"
        else -> "—" to "No sesh"
    }

    /** Honest connection line for the watch home screen. */
    fun connectionLabel(phoneReachable: Boolean, queuedCount: Int): String =
        when {
            phoneReachable && queuedCount == 0 -> "Phone connected"
            phoneReachable ->
                "Phone connected · $queuedCount queued to send"
            queuedCount == 0 ->
                "Phone not reachable — doses queue on the watch"
            else ->
                "Phone not reachable · $queuedCount queued on watch"
        }
}
