package com.seshbud.ai.wear

/**
 * Watch-side persistence + Data Layer sync.
 *
 * The dose queue is persisted (one encoded payload per line) so a
 * tap with the phone absent — or the watch rebooting — never loses
 * the dose. Entries leave only on a queued/duplicate ack from the
 * phone; resends carry the same UUID, and the phone dedupes by it,
 * so reconnect storms cannot double-log.
 *
 * Sesh status is cached from the phone's DataItem so the timer
 * and complication keep working between syncs; the cache carries
 * its updatedAtMs and the UI shows how fresh it is.
 */

import android.content.ComponentName
import android.content.Context
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.tasks.await

internal object WearStore {
    private const val PREFS = "seshbud_wear"
    private const val KEY_QUEUE = "dose_queue_lines"
    private const val KEY_STATUS_ACTIVE = "status_active"
    private const val KEY_STATUS_STARTED = "status_started_ms"
    private const val KEY_STATUS_DETAIL = "status_detail"
    private const val KEY_STATUS_UPDATED = "status_updated_ms"
    private const val KEY_LAST_ACK = "last_ack_label"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun queue(context: Context): List<WearProtocol.WearDose> = try {
        (prefs(context).getString(KEY_QUEUE, "") ?: "")
            .lineSequence()
            .mapNotNull { WearProtocol.decodeDosePayload(it.trim()) }
            .toList()
    } catch (_: Exception) { emptyList() }

    private fun saveQueue(
        context: Context, queue: List<WearProtocol.WearDose>
    ) {
        prefs(context).edit().putString(
            KEY_QUEUE,
            queue.joinToString("\n") {
                WearProtocol.encodeDosePayload(it)
            }).apply()
    }

    /** Add a dose tap; returns the new queue size. */
    fun enqueue(context: Context, dose: WearProtocol.WearDose): Int {
        val merged = WearProtocol.mergeWearQueue(queue(context), listOf(dose))
        saveQueue(context, merged)
        return merged.size
    }

    /** Apply a phone ack; returns true when the entry cleared. */
    fun applyAck(context: Context, uuid: String, status: String): Boolean {
        val before = queue(context)
        val after = WearProtocol.applyAck(before, uuid, status)
        saveQueue(context, after)
        prefs(context).edit()
            .putString(KEY_LAST_ACK, WearProtocol.ackStatusLabel(status))
            .apply()
        return after.size < before.size
    }

    fun lastAckLabel(context: Context): String = try {
        prefs(context).getString(KEY_LAST_ACK, "") ?: ""
    } catch (_: Exception) { "" }

    fun saveStatus(context: Context, status: WearProtocol.SeshStatus) {
        prefs(context).edit()
            .putBoolean(KEY_STATUS_ACTIVE, status.active)
            .putLong(KEY_STATUS_STARTED, status.startedAtMs)
            .putString(KEY_STATUS_DETAIL, status.detail)
            .putLong(KEY_STATUS_UPDATED, status.updatedAtMs)
            .apply()
        requestComplicationUpdate(context)
    }

    fun status(context: Context): WearProtocol.SeshStatus {
        val p = prefs(context)
        return WearProtocol.SeshStatus(
            active = p.getBoolean(KEY_STATUS_ACTIVE, false),
            startedAtMs = p.getLong(KEY_STATUS_STARTED, 0L),
            detail = p.getString(KEY_STATUS_DETAIL, "") ?: "",
            updatedAtMs = p.getLong(KEY_STATUS_UPDATED, 0L))
    }

    fun statusFromDataMap(map: DataMap): WearProtocol.SeshStatus =
        WearProtocol.SeshStatus(
            active = map.getBoolean("active", false),
            startedAtMs = map.getLong("startedAtMs", 0L),
            detail = map.getString("detail", "") ?: "",
            updatedAtMs = map.getLong("updatedAtMs", 0L))

    fun requestComplicationUpdate(context: Context) {
        try {
            ComplicationDataSourceUpdateRequester.create(
                context,
                ComponentName(context, SeshComplicationService::class.java)
            ).requestUpdateAll()
        } catch (_: Exception) { /* complication refresh is best-effort */ }
    }
}

/**
 * Sends every queued dose to every reachable phone node (in
 * practice one). Returns how many sends the Data Layer accepted;
 * acceptance is NOT an ack — entries stay queued until the phone
 * acks, which is what the UI says.
 */
internal object WearSync {
    suspend fun phoneReachable(context: Context): Boolean = try {
        Wearable.getNodeClient(context).connectedNodes.await()
            .isNotEmpty()
    } catch (_: Exception) { false }

    suspend fun flushQueue(context: Context): Int {
        val queued = WearStore.queue(context)
        if (queued.isEmpty()) return 0
        val nodes = try {
            Wearable.getNodeClient(context).connectedNodes.await()
        } catch (_: Exception) { emptyList() }
        if (nodes.isEmpty()) return 0
        var accepted = 0
        for (dose in queued) {
            val payload = WearProtocol.encodeDosePayload(dose)
                .toByteArray(Charsets.UTF_8)
            for (node in nodes) {
                try {
                    Wearable.getMessageClient(context).sendMessage(
                        node.id, WearProtocol.PATH_DOSE_LOG, payload
                    ).await()
                    accepted++
                } catch (_: Exception) {
                    // Stays queued; next flush/ack cycle retries
                    // with the same UUID (phone dedupes).
                }
            }
        }
        return accepted
    }

    /** Pull the latest sesh-status DataItem into the local cache. */
    suspend fun refreshStatus(context: Context) {
        try {
            val items = Wearable.getDataClient(context)
                .getDataItems().await()
            try {
                for (item in items) {
                    if (item.uri.path == WearProtocol.PATH_SESH_STATUS) {
                        val map = com.google.android.gms.wearable
                            .DataMapItem.fromDataItem(item).dataMap
                        WearStore.saveStatus(
                            context, WearStore.statusFromDataMap(map))
                    }
                }
            } finally {
                items.release()
            }
        } catch (_: Exception) { /* cached status stays, labeled by age */ }
    }
}
