package com.seshbud.ai

/**
 * 2.0.0 device-local stores: offline cache + dose queue, PIN lock,
 * discreet-mode component swap, onset calibration observations.
 * Nothing here leaves the phone; the session token is never stored here
 * (only a short hash to scope the chat cache to the signed-in account).
 */

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import java.security.MessageDigest
import java.security.SecureRandom
import org.json.JSONArray
import org.json.JSONObject

internal object OfflineStore {
    private const val PREFS = "seshbud_offline_v2"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun accountScope(token: String?): String {
        if (token.isNullOrBlank()) return ""
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(token.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(16)
    }

    // --- JSON caches (chats / stash / journal) ------------------------------
    fun cacheJson(context: Context, key: String, json: String) {
        try {
            prefs(context).edit().putString("cache_$key", json)
                .putLong("cache_${key}_at", System.currentTimeMillis()).apply()
        } catch (_: Exception) { /* cache is best-effort */ }
    }

    fun cachedJson(context: Context, key: String): String? = try {
        prefs(context).getString("cache_$key", null)?.takeIf { it.isNotBlank() }
    } catch (_: Exception) { null }

    fun cacheChat(context: Context, token: String?, linesJson: String, conversationId: String?) {
        val scope = accountScope(token)
        if (scope.isBlank()) return
        cacheJson(context, "chat_$scope", JSONObject()
            .put("lines", JSONArray(linesJson))
            .put("conversationId", conversationId ?: "").toString())
    }

    fun cachedChat(context: Context, token: String?): JSONObject? {
        val scope = accountScope(token)
        if (scope.isBlank()) return null
        return try {
            cachedJson(context, "chat_$scope")?.let { JSONObject(it) }
        } catch (_: Exception) { null }
    }

    // --- offline dose queue ---------------------------------------------------
    fun queuedDoses(context: Context): List<V2Logic.QueuedDose> = try {
        val raw = prefs(context).getString("dose_queue", null) ?: return emptyList()
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            V2Logic.QueuedDose(
                o.optString("localId"), o.optString("body"),
                o.optLong("queuedAtMs", 0L))
        }.filter { it.localId.isNotBlank() && it.bodyJson.isNotBlank() }
    } catch (_: Exception) { emptyList() }

    private fun saveQueue(context: Context, queue: List<V2Logic.QueuedDose>) {
        val arr = JSONArray()
        queue.forEach { item ->
            arr.put(JSONObject().put("localId", item.localId)
                .put("body", item.bodyJson).put("queuedAtMs", item.queuedAtMs))
        }
        prefs(context).edit().putString("dose_queue", arr.toString()).apply()
    }

    fun queueScope(context: Context): String =
        prefs(context).getString("queue_scope", "") ?: ""

    fun enqueueDose(context: Context, body: JSONObject, token: String? = null): Int {
        val scope = accountScope(token)
        if (scope.isNotBlank()) {
            prefs(context).edit().putString("queue_scope", scope).apply()
        }
        val item = V2Logic.QueuedDose(
            localId = "q" + System.currentTimeMillis() + "_" +
                (0..9999).random(),
            bodyJson = body.toString(),
            queuedAtMs = System.currentTimeMillis())
        val merged = V2Logic.mergeQueue(queuedDoses(context), listOf(item))
        saveQueue(context, merged)
        return merged.size
    }

    fun removeQueued(context: Context, localId: String) {
        saveQueue(context, queuedDoses(context).filterNot { it.localId == localId })
    }

    fun clearAll(context: Context) {
        try { prefs(context).edit().clear().apply() } catch (_: Exception) {}
    }
}

internal object AppLockStore {
    private const val PREFS = "seshbud_lock_v2"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun hasPin(context: Context): Boolean =
        !prefs(context).getString("pin_hash", null).isNullOrBlank()

    /** Store a salted hash only. Returns false for an invalid PIN. */
    fun setPin(context: Context, pin: String): Boolean {
        if (!V2Logic.isValidPin(pin)) return false
        val saltBytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val salt = saltBytes.joinToString("") { "%02x".format(it) }
        prefs(context).edit()
            .putString("pin_salt", salt)
            .putString("pin_hash", V2Logic.hashPin(pin, salt))
            .apply()
        return true
    }

    fun verifyPin(context: Context, pin: String): Boolean {
        val salt = prefs(context).getString("pin_salt", "") ?: ""
        val hash = prefs(context).getString("pin_hash", "") ?: ""
        return V2Logic.pinMatches(pin, salt, hash)
    }

    fun clearPin(context: Context) {
        prefs(context).edit().remove("pin_salt").remove("pin_hash").apply()
    }
}

/** Learned onset peaks per method, from Feeling-it / Peaking taps. */
internal object OnsetCalibration {
    private const val PREFS = "seshbud_onset_v2"

    fun record(context: Context, method: String, observedPeakMinutes: Int) {
        try {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val key = "peaks_" + method.lowercase()
            val existing = observations(context, method)
            val next = (existing + observedPeakMinutes).takeLast(12)
            prefs.edit().putString(key, JSONArray(next).toString()).apply()
        } catch (_: Exception) { /* calibration is best-effort */ }
    }

    fun observations(context: Context, method: String): List<Int> = try {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("peaks_" + method.lowercase(), null) ?: return emptyList()
        val arr = JSONArray(raw)
        (0 until arr.length()).map { arr.optInt(it) }.filter { it in 1..360 }
    } catch (_: Exception) { emptyList() }

    /** method -> personalized peak minute, only where observations exist. */
    fun peakOverrides(context: Context): Map<String, Int> {
        val out = mutableMapOf<String, Int>()
        SeshBudLogic.onsetWindows.forEach { (method, window) ->
            val seen = observations(context, method)
            if (seen.isNotEmpty()) {
                out[method] = V2Logic.personalizedPeakMinutes(method, seen, window.first)
            }
        }
        return out
    }
}

internal object DiscreetMode {
    private const val MAIN = "com.seshbud.ai.MainActivity"
    private const val ALIAS = "com.seshbud.ai.DiscreetAlias"

    fun isDiscreet(context: Context): Boolean = try {
        context.getSharedPreferences("seshbud_prefs", Context.MODE_PRIVATE)
            .getBoolean("discreet_mode", false)
    } catch (_: Exception) { false }

    /**
     * Swap the launcher entry to the neutral "Daily Notes" alias (or back).
     * The new component is enabled before the old one is disabled so the
     * app never loses its launcher icon mid-swap. Takes effect on the
     * launcher shortly after; the running app is unaffected.
     */
    fun apply(context: Context, discreet: Boolean) {
        try {
            val pm = context.packageManager
            val main = ComponentName(context.packageName, MAIN)
            val alias = ComponentName(context.packageName, ALIAS)
            val enable = PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            val disable = PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            val flags = PackageManager.DONT_KILL_APP
            if (discreet) {
                pm.setComponentEnabledSetting(alias, enable, flags)
                pm.setComponentEnabledSetting(main, disable, flags)
            } else {
                pm.setComponentEnabledSetting(main, enable, flags)
                pm.setComponentEnabledSetting(alias, disable, flags)
            }
            context.getSharedPreferences("seshbud_prefs", Context.MODE_PRIVATE)
                .edit().putBoolean("discreet_mode", discreet).apply()
        } catch (_: Exception) { /* launcher swap is best-effort */ }
    }
}

/** Pending quick action from the widget / notification (consumed by UI). */
internal object QuickActionBus {
    val pending = androidx.compose.runtime.mutableStateOf<String?>(null)
    const val LOG_DOSE = "quick_log_dose"
    const val OPEN_SESH = "open_sesh"
    const val SCAN_LABEL = "scan_label"
}

/** Set by MainActivity after 2+ min in background; UI re-locks. */
internal object AppLockBus {
    val relock = androidx.compose.runtime.mutableStateOf(false)
}
