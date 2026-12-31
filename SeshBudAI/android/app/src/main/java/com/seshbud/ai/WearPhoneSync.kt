package com.seshbud.ai

/**
 * 2.8.0 Stage B chunk 3 — phone side of the Wear OS companion.
 *
 * The watch holds no auth token and never calls the API. It sends
 * dose taps to this phone over the Wearable Data Layer
 * ([WearSyncLogic.PATH_DOSE_LOG]); [WearListenerService] validates
 * the payload, queues it in the existing account-scoped offline
 * dose queue with the watch-minted UUID as the idempotency key
 * (so retries dedupe in Room and again on the server), and acks
 * the watch. The queued dose syncs through the normal app sync —
 * the ack says "queued", never "synced", because that is the truth
 * at ack time.
 *
 * Signed out (or token unreadable): nothing is queued under a
 * guessed account. The ack is needs_signin and the watch keeps
 * its copy until the phone can take it under a real account.
 *
 * [WearStatusPublisher] pushes the sesh status DataItem the watch
 * and its complication read. Detail (method/strain) is stripped
 * whenever discreet/decoy hides real content.
 */

import android.content.Context
import android.widget.Toast
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import org.json.JSONObject

/** Last wear-sync outcome, for an honest status line. */
internal object WearSyncStatus {
    private const val PREFS = "seshbud_wear_sync"
    private const val KEY_SEEN = "seen_dose_uuids"
    private const val KEY_LAST = "last_outcome"
    private const val KEY_LAST_AT = "last_outcome_at_ms"
    private const val MAX_SEEN = 200

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun seenUuids(context: Context): List<String> = try {
        (prefs(context).getString(KEY_SEEN, "") ?: "")
            .split(",").filter { it.isNotBlank() }
    } catch (_: Exception) { emptyList() }

    fun rememberUuid(context: Context, uuid: String) {
        try {
            val next = (seenUuids(context) + uuid).distinct()
                .takeLast(MAX_SEEN)
            prefs(context).edit()
                .putString(KEY_SEEN, next.joinToString(",")).apply()
        } catch (_: Exception) { /* queue unique index still dedupes */ }
    }

    fun recordOutcome(context: Context, outcome: String) {
        try {
            prefs(context).edit()
                .putString(KEY_LAST, outcome)
                .putLong(KEY_LAST_AT, System.currentTimeMillis())
                .apply()
        } catch (_: Exception) { /* status line is best-effort */ }
    }

    /** Plain status for Settings; never claims a watch is paired. */
    fun statusLine(context: Context): String {
        val last = try {
            prefs(context).getString(KEY_LAST, "") ?: ""
        } catch (_: Exception) { "" }
        return if (last.isBlank())
            "Watch: no dose received from a watch yet. " +
                "Pair a Wear OS watch with this phone, then " +
                "quick-log from the watch — doses queue here " +
                "and sync with the app. No sign-in lives on the watch."
        else "Watch: $last"
    }
}

internal object WearStatusPublisher {
    fun publish(context: Context) {
        val appContext = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val state = SurfaceStateReader.read(appContext)
                val prefs = appContext.getSharedPreferences(
                    "seshbud_prefs", Context.MODE_PRIVATE)
                val status = WearSyncLogic.publishableStatus(
                    active = state.seshActive,
                    startedAtMs = state.seshStartedAtMs,
                    method = prefs.getString("active_sesh_method", "")
                        ?: "",
                    strain = prefs.getString("active_sesh_strain", "")
                        ?: "",
                    hideRealContent = state.hideRealContent,
                    nowMs = System.currentTimeMillis())
                val request = PutDataMapRequest
                    .create(WearSyncLogic.PATH_SESH_STATUS).apply {
                        dataMap.putBoolean("active", status.active)
                        dataMap.putLong("startedAtMs", status.startedAtMs)
                        dataMap.putString("detail", status.detail)
                        dataMap.putLong("updatedAtMs", status.updatedAtMs)
                        // Data Layer only syncs changed items; the
                        // timestamp above guarantees a change.
                    }.asPutDataRequest().setUrgent()
                Wearable.getDataClient(appContext)
                    .putDataItem(request).await()
            } catch (e: Exception) {
                // No watch paired is the common case, not an error
                // to surface — but it is recorded, not swallowed.
                DiagnosticsLog.record(
                    appContext, "", "wear",
                    "Watch status publish skipped: ${e.message}")
            }
        }
    }

    /** Read-back shape shared with the watch (DataMap -> status). */
    fun statusFromDataMap(map: DataMap): WearSyncLogic.SeshStatus =
        WearSyncLogic.SeshStatus(
            active = map.getBoolean("active", false),
            startedAtMs = map.getLong("startedAtMs", 0L),
            detail = map.getString("detail", "") ?: "",
            updatedAtMs = map.getLong("updatedAtMs", 0L))
}

class WearListenerService : WearableListenerService() {

    override fun onMessageReceived(event: MessageEvent) {
        if (event.path != WearSyncLogic.PATH_DOSE_LOG) return
        val nodeId = event.sourceNodeId
        val raw = try {
            String(event.data, Charsets.UTF_8)
        } catch (_: Exception) { "" }
        CoroutineScope(Dispatchers.IO).launch {
            handleDose(nodeId, raw)
        }
    }

    private suspend fun handleDose(nodeId: String, raw: String) {
        val dose = WearSyncLogic.decodeDosePayload(raw)
        if (dose == null) {
            // Cannot ack a UUID we could not parse; the watch
            // keeps its copy and its UI says it is still queued.
            DiagnosticsLog.record(
                this, "", "wear",
                "Watch dose payload rejected as unreadable")
            WearSyncStatus.recordOutcome(
                this, "a watch dose couldn't be read and was not logged")
            return
        }
        val token = try { SecureTokenStore.get(this) }
            catch (_: Exception) { null }
        if (token.isNullOrBlank()) {
            WearSyncStatus.recordOutcome(
                this,
                "a watch dose is waiting — sign in here so it can " +
                    "queue under your account")
            ack(nodeId, dose.uuid, WearSyncLogic.ACK_NEEDS_SIGNIN)
            return
        }
        if (dose.uuid in WearSyncStatus.seenUuids(this)) {
            ack(nodeId, dose.uuid, WearSyncLogic.ACK_DUPLICATE)
            return
        }
        val prefs = getSharedPreferences(
            "seshbud_prefs", Context.MODE_PRIVATE)
        val seshId = prefs.getString("active_sesh_id", "") ?: ""
        val body = JSONObject()
            .put("method", dose.method)
            .put("amountLabel", dose.amountLabel)
            .put("strainName", "")
            .put("idempotencyKey", dose.uuid)
        dose.mg?.let { body.put("mg", it) }
        if (seshId.isNotBlank()) body.put("sessionId", seshId)
        // Existing account-scoped offline queue; the Room unique
        // index on (accountScope, idempotencyKey) makes a retried
        // send insert-or-ignore even if the seen-set was lost.
        OfflineStore.enqueueDose(this, body, token, dose.uuid)
        WearSyncStatus.rememberUuid(this, dose.uuid)
        val hide = StageBLogic.shouldHideRealContent(
            DiscreetMode.isDiscreet(this), DecoyStore.isActive(this))
        WearSyncStatus.recordOutcome(
            this,
            if (hide) "a dose from your watch is queued to sync"
            else "${dose.amountLabel} from your watch is queued " +
                "to sync")
        ack(nodeId, dose.uuid, WearSyncLogic.ACK_QUEUED)
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            Toast.makeText(
                this,
                if (hide) "Logged from watch — queued to sync"
                else "🌿 ${dose.amountLabel} from watch — queued to sync",
                Toast.LENGTH_SHORT).show()
        }
    }

    private suspend fun ack(nodeId: String, uuid: String, status: String) {
        try {
            Wearable.getMessageClient(this).sendMessage(
                nodeId, WearSyncLogic.PATH_DOSE_ACK,
                WearSyncLogic.encodeAck(uuid, status)
                    .toByteArray(Charsets.UTF_8)).await()
        } catch (e: Exception) {
            // Watch may have disconnected; it keeps the dose queued
            // and resends, and the UUID dedupe above absorbs it.
            DiagnosticsLog.record(
                this, "", "wear",
                "Watch ack failed ($status): ${e.message}")
        }
    }
}
