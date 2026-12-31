package com.seshbud.ai

/**
 * 2.8.0 Stage B chunk 3 — pure logic for Glance widgets, Quick
 * Settings tiles, and the Wear OS companion sync protocol.
 *
 * Protocol (Wearable Data Layer, watch <-> phone only; the watch
 * never holds an auth token and never calls the API):
 *  - Message [PATH_DOSE_LOG]: watch -> phone, one dose preset tap.
 *    Payload is [encodeDosePayload]: "v1|uuid|method|amountLabel|mg|createdAtMs"
 *    with each field URL-encoded. The UUID is the idempotency key:
 *    it becomes the offline-queue / server idempotencyKey verbatim,
 *    so a retried send can never double-log.
 *  - Message [PATH_DOSE_ACK]: phone -> watch, "uuid|status" where
 *    status is queued / duplicate / needs_signin / invalid. The
 *    watch drops the queue entry only on queued/duplicate.
 *  - DataItem [PATH_SESH_STATUS]: phone -> watch, sesh status map
 *    (active, startedAtMs, detail, updatedAtMs). Detail is blank
 *    whenever discreet/decoy hides real content.
 *
 * The wear module carries an identical copy of the wire format in
 * WearProtocol.kt (separate APK, no shared module); the unit tests
 * on both sides pin the exact strings so the two cannot drift
 * silently.
 *
 * Everything here is string/number based and JVM-unit-testable,
 * matching the StageA/StageB pattern.
 */
internal object WearSyncLogic {

    const val PATH_DOSE_LOG = "/seshbud/dose-log"
    const val PATH_DOSE_ACK = "/seshbud/dose-ack"
    const val PATH_SESH_STATUS = "/seshbud/sesh-status"

    const val ACK_QUEUED = "queued"
    const val ACK_DUPLICATE = "duplicate"
    const val ACK_NEEDS_SIGNIN = "needs_signin"
    const val ACK_INVALID = "invalid"

    /** Methods the dose API already accepts (see dose logging UI). */
    val DOSE_METHODS = setOf("flower", "vape", "edible", "dab", "tincture")

    data class DosePreset(
        val id: String,
        val label: String,
        val method: String,
        val amountLabel: String,
        val mg: Double?
    )

    /** Watch quick-log presets. Labels are the amountLabel logged. */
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

    /**
     * Parse a watch dose payload. Null when anything is off: wrong
     * version, non-UUID idempotency key, unknown method, blank or
     * oversized label, out-of-range mg, or a missing timestamp.
     * The phone acks [ACK_INVALID] instead of guessing.
     */
    fun decodeDosePayload(raw: String?): WearDose? {
        if (raw.isNullOrBlank() || raw.length > 512) return null
        val parts = raw.split("|")
        if (parts.size != 6 || parts[0] != "v1") return null
        val uuid = dec(parts[1]).trim()
        if (!StageALogic.isUuidLike(uuid)) return null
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

    /** (uuid, status) or null when malformed. */
    fun decodeAck(raw: String?): Pair<String, String>? {
        if (raw.isNullOrBlank()) return null
        val parts = raw.split("|")
        if (parts.size != 2) return null
        val uuid = dec(parts[0]).trim()
        val status = dec(parts[1]).trim()
        if (!StageALogic.isUuidLike(uuid) || status.isBlank()) return null
        return uuid to status
    }

    /** Only these acks let the watch drop its queued copy. */
    fun ackClearsQueue(status: String): Boolean =
        status == ACK_QUEUED || status == ACK_DUPLICATE

    fun ackStatusLabel(status: String): String = when (status) {
        ACK_QUEUED -> "Logged via phone 🌿"
        ACK_DUPLICATE -> "Already logged 🌿"
        ACK_NEEDS_SIGNIN -> "Open SeshBud on your phone and sign in — dose stays queued on the watch"
        ACK_INVALID -> "That dose couldn't be read — it stays queued on the watch"
        else -> "Waiting for phone…"
    }

    /**
     * Merge a watch queue: dedupe by UUID (first copy wins — the
     * original tap time), oldest first so doses sync in tap order,
     * capped so a long offline stretch cannot grow without bound.
     */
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

    /** Queue after an ack: cleared only when [ackClearsQueue]. */
    fun applyAck(queue: List<WearDose>, uuid: String, status: String): List<WearDose> =
        if (ackClearsQueue(status)) queue.filterNot { it.uuid == uuid }
        else queue

    // --- sesh status / complication / tile mapping ---------------------------

    data class SeshStatus(
        val active: Boolean,
        val startedAtMs: Long,
        val detail: String,
        val updatedAtMs: Long
    )

    /**
     * Status the phone publishes to the watch. In hidden mode
     * (discreet or decoy) the method/strain detail never leaves
     * the phone; only "a timer is running" does.
     */
    fun publishableStatus(
        active: Boolean, startedAtMs: Long, method: String,
        strain: String, hideRealContent: Boolean, nowMs: Long
    ): SeshStatus {
        val detail = if (!active || hideRealContent) "" else {
            val m = method.trim().replaceFirstChar { it.uppercase() }
            val s = strain.trim()
            listOf(m, s).filter { it.isNotBlank() }.joinToString(" · ")
        }
        return SeshStatus(
            active = active,
            startedAtMs = if (active) startedAtMs else 0L,
            detail = detail,
            updatedAtMs = nowMs)
    }

    /** "12m", "1h 05m", "3h" — compact elapsed for watch/widget. */
    fun elapsedLabel(startedAtMs: Long, nowMs: Long): String {
        if (startedAtMs <= 0L || nowMs <= startedAtMs) return "0m"
        val totalMin = (nowMs - startedAtMs) / 60_000L
        if (totalMin < 60L) return "${totalMin}m"
        val hours = totalMin / 60L
        val mins = totalMin % 60L
        return if (mins == 0L) "${hours}h"
            else "${hours}h ${mins.toString().padStart(2, '0')}m"
    }

    /** Watch-face complication text (short) + title. */
    fun complicationText(
        status: SeshStatus, hideRealContent: Boolean, nowMs: Long
    ): Pair<String, String> = when {
        hideRealContent && status.active ->
            elapsedLabel(status.startedAtMs, nowMs) to "Timer"
        hideRealContent -> "Notes" to "Daily Notes"
        status.active ->
            elapsedLabel(status.startedAtMs, nowMs) to "Sesh"
        else -> "—" to "No sesh"
    }

    enum class TileTap { END_SESH, OPEN_SESH, OPEN_GROUND_ME }

    data class TileState(
        val label: String,
        val subtitle: String,
        /** TileService.STATE_ACTIVE / STATE_INACTIVE values. */
        val state: Int,
        val tap: TileTap
    )

    // TileService state constants, mirrored so this stays pure JVM.
    const val TILE_STATE_INACTIVE = 1
    const val TILE_STATE_ACTIVE = 2

    /**
     * Sesh tile: reflects the real active-sesh state. Ending goes
     * through the existing notification-action receiver (queued
     * honestly when offline); starting needs method/strain choices
     * that only the app can ask, so an inactive tap opens the sesh
     * screen instead of inventing a sesh.
     */
    fun seshTileState(
        seshActive: Boolean, hideRealContent: Boolean,
        startedAtMs: Long, nowMs: Long
    ): TileState = when {
        hideRealContent && seshActive -> TileState(
            label = "Daily Notes",
            subtitle = "Timer · ${elapsedLabel(startedAtMs, nowMs)} · tap to finish",
            state = TILE_STATE_ACTIVE, tap = TileTap.END_SESH)
        hideRealContent -> TileState(
            label = "Daily Notes", subtitle = "Tap to open",
            state = TILE_STATE_INACTIVE, tap = TileTap.OPEN_SESH)
        seshActive -> TileState(
            label = "Sesh on",
            subtitle = "${elapsedLabel(startedAtMs, nowMs)} · tap to end",
            state = TILE_STATE_ACTIVE, tap = TileTap.END_SESH)
        else -> TileState(
            label = "Sesh", subtitle = "Tap to start",
            state = TILE_STATE_INACTIVE, tap = TileTap.OPEN_SESH)
    }

    fun groundMeTileState(hideRealContent: Boolean): TileState =
        if (hideRealContent) TileState(
            label = "Daily Notes", subtitle = "Breathe",
            state = TILE_STATE_INACTIVE, tap = TileTap.OPEN_GROUND_ME)
        else TileState(
            label = "Ground Me", subtitle = "Breathe & settle",
            state = TILE_STATE_INACTIVE, tap = TileTap.OPEN_GROUND_ME)

    /**
     * Stash/burp widget line from locally stored cure jars. Stash
     * runway (grams/days) is computed server-side from dose logs
     * and is not stored on the phone, so the widget says so plainly
     * instead of inventing a number; the next burp IS local.
     */
    fun burpWidgetLabel(
        nextBurpDueMs: Long?, hideRealContent: Boolean, nowMs: Long
    ): String = when {
        hideRealContent -> "Daily Notes"
        nextBurpDueMs == null ->
            "No cure jars yet · runway lives in the app"
        nextBurpDueMs <= nowMs -> "🫙 Burp due now"
        else -> {
            val diffMin = (nextBurpDueMs - nowMs) / 60_000L
            when {
                diffMin < 60L -> "🫙 Burp in ${maxOf(1L, diffMin)} min"
                diffMin < 60L * 24L ->
                    "🫙 Burp in ${diffMin / 60L}h ${diffMin % 60L}m"
                else -> "🫙 Burp in ${diffMin / (60L * 24L)}d " +
                    "${(diffMin % (60L * 24L)) / 60L}h"
            }
        }
    }

    /** Earliest next-burp across jars, or null when there are none. */
    fun earliestBurpDueMs(dueTimesMs: List<Long>): Long? =
        dueTimesMs.filter { it > 0L }.minOrNull()
}
