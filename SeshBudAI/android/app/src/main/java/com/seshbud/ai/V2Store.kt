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
        val ok = V2Logic.pinMatches(pin, salt, hash)
        if (ok && !hash.startsWith("pbkdf2$")) {
            // Legacy unsalted-iteration SHA-256 hash verified: upgrade it
            // in place to PBKDF2 (same salt) so the weak hash does not
            // survive past this successful unlock.
            try {
                prefs(context).edit()
                    .putString("pin_hash", V2Logic.hashPin(pin, salt))
                    .apply()
            } catch (_: Exception) { /* rehash is best-effort */ }
        }
        return ok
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
    private const val MAIN_ACTIVITY = "com.seshbud.ai.MainActivity"
    private const val DEFAULT_ALIAS = "com.seshbud.ai.DefaultLauncherAlias"
    private const val DISCREET_ALIAS = "com.seshbud.ai.DiscreetAlias"

    /**
     * 2.1.0 migration: pre-wave builds disabled MainActivity itself in
     * discreet mode; the alias-only scheme would leave discreet upgraders
     * with a disabled target activity (bricked / both icons leaking).
     * On launch, force MainActivity back to enabled (it has no launcher
     * intent-filter and is not exported, so this exposes no icon) and
     * reconcile the two launcher aliases from the discreet_mode pref:
     * exactly one alias enabled, matching the pref.
     */
    fun reconcileOnLaunch(context: Context) {
        try {
            val pm = context.packageManager
            val main = ComponentName(context.packageName, MAIN_ACTIVITY)
            val defaultAlias = ComponentName(context.packageName, DEFAULT_ALIAS)
            val discreetAlias = ComponentName(context.packageName, DISCREET_ALIAS)
            val enable = PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            val disable = PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            val flags = PackageManager.DONT_KILL_APP
            // Enable the wanted alias first so an icon always exists.
            if (isDiscreet(context)) {
                pm.setComponentEnabledSetting(discreetAlias, enable, flags)
                pm.setComponentEnabledSetting(main, enable, flags)
                pm.setComponentEnabledSetting(defaultAlias, disable, flags)
            } else {
                pm.setComponentEnabledSetting(defaultAlias, enable, flags)
                pm.setComponentEnabledSetting(main, enable, flags)
                pm.setComponentEnabledSetting(discreetAlias, disable, flags)
            }
        } catch (_: Exception) { /* migration is best-effort; app still runs */ }
    }

    fun isDiscreet(context: Context): Boolean = try {
        context.getSharedPreferences("seshbud_prefs", Context.MODE_PRIVATE)
            .getBoolean("discreet_mode", false)
    } catch (_: Exception) { false }

    /**
     * Swap the launcher entry between DefaultLauncherAlias and the neutral
     * "Daily Notes" DiscreetAlias while keeping MainActivity always enabled.
     * The new component is enabled before the old one is disabled so the
     * app never loses its launcher icon mid-swap. Also refreshes widgets.
     */
    fun apply(context: Context, discreet: Boolean) {
        try {
            val pm = context.packageManager
            val main = ComponentName(context.packageName, MAIN_ACTIVITY)
            val defaultAlias = ComponentName(context.packageName, DEFAULT_ALIAS)
            val discreetAlias = ComponentName(context.packageName, DISCREET_ALIAS)
            val enable = PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            val disable = PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            val flags = PackageManager.DONT_KILL_APP
            // MainActivity itself must never be disabled (see reconcileOnLaunch).
            pm.setComponentEnabledSetting(main, enable, flags)
            if (discreet) {
                pm.setComponentEnabledSetting(discreetAlias, enable, flags)
                pm.setComponentEnabledSetting(defaultAlias, disable, flags)
            } else {
                pm.setComponentEnabledSetting(defaultAlias, enable, flags)
                pm.setComponentEnabledSetting(discreetAlias, disable, flags)
            }
            context.getSharedPreferences("seshbud_prefs", Context.MODE_PRIVATE)
                .edit().putBoolean("discreet_mode", discreet).apply()
            // Refresh any placed Quick-Log widgets immediately.
            val mgr = android.appwidget.AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(
                ComponentName(context, QuickLogWidgetProvider::class.java))
            if (ids.isNotEmpty()) {
                val update = android.content.Intent(context, QuickLogWidgetProvider::class.java).apply {
                    action = android.appwidget.AppWidgetManager.ACTION_APPWIDGET_UPDATE
                    putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
                }
                context.sendBroadcast(update)
            }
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
