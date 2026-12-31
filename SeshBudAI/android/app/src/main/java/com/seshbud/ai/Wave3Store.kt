package com.seshbud.ai

/**
 * 2.6.0 Wave 3 device-local stores.
 *
 * Cure entries are primary on this phone (the live 2.1.0 backend has
 * no /v1/cure yet) and account-scoped with the Wave 1 privacy
 * pattern: keyed by hashed account scope, invisible to the next
 * account, removed on account deletion via [clearScoped]. Best-effort
 * server sync lives in the UI; this file only persists locally.
 */

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

internal object CureStore {
    private const val BASE_KEY = "cure_entries_v1"

    /**
     * 2.7.0 Stage A: cure logs live in Room after a verified
     * migration; the scoped pref below is the legacy store +
     * backup + fallback (see LocalFirstStore.kt).
     */
    fun load(context: Context, accountScope: String): List<Wave3Logic.CureEntry> {
        if (accountScope.isBlank()) return emptyList()
        return LocalFirstStore.loadCure(context, accountScope)
            ?: legacyLoad(context, accountScope)
    }

    /** Raw legacy payload, verbatim (migration backup). */
    fun legacyRaw(context: Context, accountScope: String): String =
        AccountScopeStore.scopedString(context, BASE_KEY, accountScope)
            ?: ""

    fun legacyLoad(
        context: Context, accountScope: String
    ): List<Wave3Logic.CureEntry> {
        if (accountScope.isBlank()) return emptyList()
        return try {
            val raw = AccountScopeStore.scopedString(
                context, BASE_KEY, accountScope) ?: return emptyList()
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.toPlainMap()
                    ?.let { Wave3Logic.cureFromMap(it) }
            }.sortedByDescending { it.startMs }
        } catch (_: Exception) { emptyList() }
    }

    /** Returns false (plainly, to the caller) when nothing was saved. */
    fun save(
        context: Context, accountScope: String,
        entries: List<Wave3Logic.CureEntry>
    ): Boolean {
        if (accountScope.isBlank()) return false
        if (LocalFirstStore.saveCure(context, accountScope, entries)) {
            return true
        }
        // Room unavailable / migration unverified: legacy store,
        // named in diagnostics — never a silent loss.
        DiagnosticsLog.record(
            context, accountScope, "cure",
            "Cure save used the legacy on-device store")
        return legacySave(context, accountScope, entries)
    }

    fun legacySave(
        context: Context, accountScope: String,
        entries: List<Wave3Logic.CureEntry>
    ): Boolean {
        if (accountScope.isBlank()) return false
        return try {
            val arr = JSONArray()
            entries.forEach { entry ->
                val map = Wave3Logic.curePayloadMap(entry) + mapOf(
                    "id" to entry.id, "serverId" to entry.serverId)
                arr.put(map.toJsonObject())
            }
            AccountScopeStore.putScopedString(
                context, BASE_KEY, accountScope, arr.toString())
            true
        } catch (_: Exception) { false }
    }

    fun clearScoped(context: Context, accountScope: String) {
        if (accountScope.isBlank()) return
        LocalFirstStore.clearCureScoped(context, accountScope)
        LocalFirstStore.clearGalleryMetaScoped(context, accountScope)
        DiagnosticsLog.clearScoped(context, accountScope)
        try {
            context.getSharedPreferences("seshbud_prefs", Context.MODE_PRIVATE)
                .edit().remove(Hotfix241.scopedPrefKey(BASE_KEY, accountScope))
                .remove(Hotfix241.scopedPrefKey(
                    VapePresetStore.BASE_KEY, accountScope))
                .remove(Hotfix241.scopedPrefKey(
                    GroundNoteStore.BASE_KEY, accountScope))
                .apply()
        } catch (_: Exception) { /* best-effort */ }
    }
}

/** Editable vape temp-step presets, account-scoped, local only. */
internal object VapePresetStore {
    const val BASE_KEY = "vape_steps_c_v1"

    fun load(context: Context, accountScope: String): List<Int> {
        if (accountScope.isBlank()) return Wave3Logic.defaultVapeStepsC
        return try {
            val raw = AccountScopeStore.scopedString(
                context, BASE_KEY, accountScope)
                ?: return Wave3Logic.defaultVapeStepsC
            val arr = JSONArray(raw)
            Wave3Logic.normalizeVapeSteps(
                (0 until arr.length()).map { arr.optInt(it) })
        } catch (_: Exception) { Wave3Logic.defaultVapeStepsC }
    }

    fun save(context: Context, accountScope: String, steps: List<Int>): Boolean {
        if (accountScope.isBlank()) return false
        return try {
            AccountScopeStore.putScopedString(
                context, BASE_KEY, accountScope,
                JSONArray(Wave3Logic.normalizeVapeSteps(steps)).toString())
            true
        } catch (_: Exception) { false }
    }
}

/**
 * Optional "I feel better" note from Ground Me. Saved to the strain
 * journal when the caller can; this local copy is the plain-status
 * fallback so a note is never silently lost offline.
 */
internal object GroundNoteStore {
    const val BASE_KEY = "ground_me_notes_v1"

    fun append(context: Context, accountScope: String, note: String): Boolean {
        if (accountScope.isBlank() || note.isBlank()) return false
        return try {
            val existing = AccountScopeStore.scopedString(
                context, BASE_KEY, accountScope)
            val arr = if (existing.isNullOrBlank()) JSONArray()
                else JSONArray(existing)
            arr.put(JSONObject()
                .put("atMs", System.currentTimeMillis())
                .put("note", note.take(500)))
            // Keep the last 20 notes only.
            val trimmed = JSONArray()
            val from = maxOf(0, arr.length() - 20)
            for (i in from until arr.length()) trimmed.put(arr.get(i))
            AccountScopeStore.putScopedString(
                context, BASE_KEY, accountScope, trimmed.toString())
            true
        } catch (_: Exception) { false }
    }
}
