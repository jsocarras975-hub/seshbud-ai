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
import java.io.File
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
    // 2.7.0 Stage A: the queue lives in Room (LocalFirstStore) after
    // a verified migration; the SharedPreferences payload below is
    // the legacy store + migration backup + fallback. It is never
    // rewritten by the migration itself (downgrade caveat in
    // LocalFirstStore.kt).
    fun queuedDoses(context: Context): List<V2Logic.QueuedDose> =
        LocalFirstStore.queuedDoses(context)

    /** Raw legacy queue payload, verbatim (migration backup). */
    fun legacyQueueRaw(context: Context): String =
        prefs(context).getString("dose_queue", "") ?: ""

    fun legacyQueuedDoses(context: Context): List<V2Logic.QueuedDose> = try {
        val raw = prefs(context).getString("dose_queue", null)
            ?: return emptyList()
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            V2Logic.QueuedDose(
                o.optString("localId"), o.optString("body"),
                o.optLong("queuedAtMs", 0L),
                o.optString("idempotencyKey"))
        }.filter { it.localId.isNotBlank() && it.bodyJson.isNotBlank() }
    } catch (_: Exception) { emptyList() }

    private fun saveLegacyQueue(
        context: Context, queue: List<V2Logic.QueuedDose>
    ) {
        val arr = JSONArray()
        queue.forEach { item ->
            arr.put(JSONObject().put("localId", item.localId)
                .put("body", item.bodyJson)
                .put("queuedAtMs", item.queuedAtMs)
                .put("idempotencyKey", item.idempotencyKey))
        }
        prefs(context).edit().putString("dose_queue", arr.toString()).apply()
    }

    fun queueScope(context: Context): String =
        prefs(context).getString("queue_scope", "") ?: ""

    /**
     * Queue a dose offline. [idempotencyKey] is the UUID the online
     * attempt already used (so the queued retry dedupes against it);
     * a fresh one is minted when the caller has none. The key is
     * also stamped into the body so it survives every store.
     */
    fun enqueueDose(
        context: Context,
        body: JSONObject,
        token: String? = null,
        idempotencyKey: String = java.util.UUID.randomUUID().toString()
    ): Int {
        val scope = accountScope(token)
        if (scope.isNotBlank()) {
            prefs(context).edit().putString("queue_scope", scope).apply()
        }
        val key = body.optString("idempotencyKey")
            .takeIf { StageALogic.isUuidLike(it) } ?: idempotencyKey
        if (!body.has("idempotencyKey")) body.put("idempotencyKey", key)
        return LocalFirstStore.enqueueDose(
            context, body.toString(), scope, key)
    }

    /** Legacy-store enqueue (migration fallback only). */
    fun legacyEnqueueDose(
        context: Context, bodyJson: String,
        scope: String, idempotencyKey: String
    ): Int {
        if (scope.isNotBlank()) {
            prefs(context).edit().putString("queue_scope", scope).apply()
        }
        val item = V2Logic.QueuedDose(
            localId = "q" + System.currentTimeMillis() + "_" +
                (0..9999).random(),
            bodyJson = bodyJson,
            queuedAtMs = System.currentTimeMillis(),
            idempotencyKey = idempotencyKey)
        val merged = V2Logic.mergeQueue(
            legacyQueuedDoses(context), listOf(item))
        saveLegacyQueue(context, merged)
        return merged.size
    }

    fun removeQueued(context: Context, localId: String) =
        LocalFirstStore.removeQueued(context, localId)

    fun legacyRemoveQueued(context: Context, localId: String) {
        saveLegacyQueue(
            context,
            legacyQueuedDoses(context).filterNot { it.localId == localId })
    }

    fun clearAll(context: Context) {
        try { prefs(context).edit().clear().apply() } catch (_: Exception) {}
        // 2.7.0: sign-out wipe covers the Room queue too (parity).
        LocalFirstStore.clearQueue(context)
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
        prefs(context).edit().remove("pin_salt").remove("pin_hash")
            .remove("pin_fail_count").remove("pin_lockout_until_ms").apply()
    }

    // 2.4.1: fail count + lockout deadline persist across process
    // death / relaunch (wall-clock deadline, so reboot keeps it too).
    fun failCount(context: Context): Int =
        prefs(context).getInt("pin_fail_count", 0)

    fun lockoutUntilMs(context: Context): Long =
        prefs(context).getLong("pin_lockout_until_ms", 0L)

    /** Record a wrong PIN; returns (failCount, lockoutUntilMs). */
    fun recordPinFailure(context: Context, nowMs: Long): Pair<Int, Long> {
        val count = failCount(context) + 1
        val delay = Hotfix241.pinLockoutDelayMs(count)
        val until = if (delay > 0L) nowMs + delay else lockoutUntilMs(context)
        prefs(context).edit().putInt("pin_fail_count", count)
            .putLong("pin_lockout_until_ms", until).apply()
        return count to until
    }

    fun recordPinSuccess(context: Context) {
        prefs(context).edit().putInt("pin_fail_count", 0)
            .putLong("pin_lockout_until_ms", 0L).apply()
    }
}

/**
 * 2.4.1 account scoping for device-local data that used to be shared
 * by whoever signed in next: gallery files + meta, toolkit pins /
 * recents, munchie favorites, vibe playlists. Everything is keyed by
 * a hashed account scope; legacy unscoped data is claimed by exactly
 * one account (the first signed in after the update), copied — never
 * moved or deleted — and verified before it is relied on.
 */
internal object AccountScopeStore {
    private const val PREFS = "seshbud_prefs"
    private const val CLAIM_KEY = "legacy_unscoped_claimed_by"
    private const val CURRENT_KEY = "current_account_scope"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Scope for the signed-in account, "" when unknown / signed out. */
    fun currentScope(context: Context): String =
        prefs(context).getString(CURRENT_KEY, "") ?: ""

    /**
     * Remember which account this token belongs to (stable across
     * token refresh / re-login because it derives from the account
     * id, not the token). Returns the scope.
     */
    fun rememberAccount(context: Context, accountId: String, token: String?): String {
        val scope = Hotfix241.accountScopeFor(accountId)
        if (scope.isBlank()) return currentScope(context)
        val edit = prefs(context).edit().putString(CURRENT_KEY, scope)
        val tokenScope = OfflineStore.accountScope(token)
        if (tokenScope.isNotBlank()) {
            edit.putString("account_scope_for_$tokenScope", scope)
        }
        edit.apply()
        return scope
    }

    /** Restore scope for a stored token before /v1/me answers. */
    fun scopeForToken(context: Context, token: String?): String {
        val tokenScope = OfflineStore.accountScope(token)
        if (tokenScope.isBlank()) return ""
        return prefs(context).getString("account_scope_for_$tokenScope", "")
            ?: ""
    }

    fun clearCurrent(context: Context) {
        prefs(context).edit().remove(CURRENT_KEY).apply()
    }

    fun mayClaimLegacy(context: Context, scope: String): Boolean =
        Hotfix241.mayClaimLegacy(
            prefs(context).getString(CLAIM_KEY, "") ?: "", scope)

    /** Claim legacy data for [scope] if unclaimed; true if it owns it. */
    fun claimLegacy(context: Context, scope: String): Boolean {
        if (scope.isBlank()) return false
        val claimedBy = prefs(context).getString(CLAIM_KEY, "") ?: ""
        if (!Hotfix241.mayClaimLegacy(claimedBy, scope)) return false
        if (claimedBy.isBlank()) {
            prefs(context).edit().putString(CLAIM_KEY, scope).apply()
        }
        return true
    }

    fun legacyGalleryDir(context: Context): File =
        File(context.filesDir, "seshbud_gallery")

    /** Account-scoped gallery directory (never the legacy root). */
    fun galleryDir(context: Context, scope: String): File =
        if (scope.isBlank()) File(context.filesDir, "seshbud_gallery_pending")
        else File(legacyGalleryDir(context), scope)

    /**
     * Copy+verify legacy gallery files into [scope]'s directory.
     * Legacy files stay in place as the backup; a different account
     * later gets nothing. Returns null when this account does not
     * own the legacy data.
     */
    fun migrateLegacyGallery(
        context: Context, scope: String
    ): Hotfix241.GalleryMigration? {
        if (!claimLegacy(context, scope)) return null
        return try {
            Hotfix241.migrateGalleryFiles(
                legacyGalleryDir(context), galleryDir(context, scope))
        } catch (_: Exception) { null }
    }

    /**
     * Read a scoped string pref, migrating the legacy unscoped value
     * (copy, keep the legacy backup) the first time the owning
     * account asks. Other accounts see only their own value.
     */
    fun scopedString(context: Context, baseKey: String, scope: String): String? {
        if (scope.isBlank()) return null
        val key = Hotfix241.scopedPrefKey(baseKey, scope)
        prefs(context).getString(key, null)?.let { return it }
        if (claimLegacy(context, scope)) {
            val legacy = prefs(context).getString(baseKey, null)
            if (legacy != null) {
                prefs(context).edit().putString(key, legacy).apply()
                return legacy
            }
        }
        return null
    }

    fun putScopedString(
        context: Context, baseKey: String, scope: String, value: String
    ) {
        if (scope.isBlank()) return
        prefs(context).edit()
            .putString(Hotfix241.scopedPrefKey(baseKey, scope), value).apply()
    }

    /** Delete only this account's scoped gallery (account deletion). */
    fun deleteScopedGallery(context: Context, scope: String) {
        try {
            if (scope.isNotBlank()) galleryDir(context, scope).deleteRecursively()
        } catch (_: Exception) { /* best-effort */ }
    }
}

/**
 * 2.4.1: an end-sesh tap from the notification that could not reach
 * the server is queued here and retried on next launch / sign-in,
 * instead of clearing the local sesh and pretending it ended.
 */
internal object PendingEndSesh {
    private const val KEY = "pending_end_sesh_id"

    fun queue(context: Context, seshId: String) {
        if (seshId.isBlank()) return
        context.getSharedPreferences("seshbud_prefs", Context.MODE_PRIVATE)
            .edit().putString(KEY, seshId).apply()
    }

    fun pending(context: Context): String =
        context.getSharedPreferences("seshbud_prefs", Context.MODE_PRIVATE)
            .getString(KEY, "") ?: ""

    fun clear(context: Context) {
        context.getSharedPreferences("seshbud_prefs", Context.MODE_PRIVATE)
            .edit().remove(KEY).apply()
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
            // Refresh widgets/tiles/watch immediately so labels go
            // generic (or come back) with the launcher swap.
            WidgetUpdater.refreshAll(context)
        } catch (_: Exception) { /* launcher swap is best-effort */ }
    }
}

/** Pending quick action from the widget / notification (consumed by UI). */
internal object QuickActionBus {
    val pending = androidx.compose.runtime.mutableStateOf<String?>(null)
    const val LOG_DOSE = "quick_log_dose"
    const val OPEN_SESH = "open_sesh"
    const val SCAN_LABEL = "scan_label"
    const val GROUND_ME = "ground_me"
    const val OPEN_STASH = "open_stash"
}

/** Set by MainActivity after 2+ min in background; UI re-locks. */
internal object AppLockBus {
    val relock = androidx.compose.runtime.mutableStateOf(false)
}
