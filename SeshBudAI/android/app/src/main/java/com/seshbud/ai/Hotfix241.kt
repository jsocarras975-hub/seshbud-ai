package com.seshbud.ai

/**
 * 2.4.1 Wave 1 hotfix logic. Pure / map-based wherever possible so the
 * production parsers and payload builders unit-test on the JVM (the
 * Android org.json stub cannot run in local unit tests). Production
 * code converts maps to JSONObject through [toJsonObject]; explicit
 * JSON nulls are carried as [JsonNull] so "clear this field" is never
 * confused with "field absent".
 */

import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import org.json.JSONArray
import org.json.JSONObject

/** Explicit JSON null in a payload map (JSONObject.NULL on the wire). */
internal object JsonNull {
    override fun toString(): String = "null"
}

internal fun Any?.toJsonValue(): Any = when (this) {
    null, JsonNull -> JSONObject.NULL
    is Map<*, *> -> JSONObject().also { obj ->
        for ((k, v) in this) obj.put(k.toString(), v.toJsonValue())
    }
    is List<*> -> JSONArray().also { arr -> forEach { arr.put(it.toJsonValue()) } }
    else -> this
}

internal fun Map<String, Any?>.toJsonObject(): JSONObject =
    toJsonValue() as JSONObject

internal fun JSONObject.toPlainMap(): Map<String, Any?> {
    val out = LinkedHashMap<String, Any?>()
    val keys = keys()
    while (keys.hasNext()) {
        val key = keys.next()
        out[key] = when (val v = opt(key)) {
            null, JSONObject.NULL -> JsonNull
            is JSONObject -> v.toPlainMap()
            is JSONArray -> v.toPlainList()
            else -> v
        }
    }
    return out
}

internal fun JSONArray.toPlainList(): List<Any?> = (0 until length()).map { i ->
    when (val v = opt(i)) {
        null, JSONObject.NULL -> JsonNull
        is JSONObject -> v.toPlainMap()
        is JSONArray -> v.toPlainList()
        else -> v
    }
}

/** Minimal JSON serializer for plain maps/lists (action payloads). */
internal fun plainJsonString(value: Any?): String = when (value) {
    null, JsonNull -> "null"
    is String -> "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"")
        .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t") + "\""
    is Boolean, is Number -> value.toString()
    is Map<*, *> -> value.entries.joinToString(",", "{", "}") {
        plainJsonString(it.key.toString()) + ":" + plainJsonString(it.value)
    }
    is List<*> -> value.joinToString(",", "[", "]") { plainJsonString(it) }
    else -> plainJsonString(value.toString())
}

internal object Hotfix241 {

    // --- 1. label scanner envelope -------------------------------------------

    data class ScanDraft(
        var strain: String = "", var type: String = "flower",
        var grams: String = "", var thcPercent: String = "",
        var cbdPercent: String = "", var terpenes: String = "",
        var pricePerGram: String = "", var notes: String = "",
        var effects: String = ""
    ) {
        val filledCount: Int get() = listOf(
            strain, grams, thcPercent, cbdPercent, terpenes,
            pricePerGram, notes, effects).count { it.isNotBlank() }
        val isEmpty: Boolean get() = filledCount == 0
    }

    data class ScanParse(val draft: ScanDraft, val manualEntry: Boolean)

    /**
     * Backend returns {extraction:{...}, manualEntry:false}. Older /
     * tolerant envelopes (label/scan/result/data, or fields at top
     * level) still parse. Nested envelopes are unwrapped repeatedly.
     */
    fun scanDraftFromMap(result: Map<String, Any?>): ScanParse {
        var manual = result["manualEntry"] == true ||
            result["manual_entry"] == true
        var o: Map<String, Any?> = result
        repeat(4) {
            val nested = listOf("extraction", "label", "scan", "result", "data")
                .firstNotNullOfOrNull { key ->
                    @Suppress("UNCHECKED_CAST")
                    o[key] as? Map<String, Any?>
                } ?: return@repeat
            if (nested["manualEntry"] == true) manual = true
            o = nested
        }
        fun str(vararg keys: String): String {
            for (key in keys) {
                when (val v = o[key]) {
                    null, JsonNull -> Unit
                    is List<*> -> {
                        val s = v.map { it?.toString().orEmpty() }
                            .filter { it.isNotBlank() && it != "null" }
                            .joinToString(", ")
                        if (s.isNotBlank()) return s
                    }
                    else -> {
                        val s = v.toString()
                        if (s.isNotBlank() && s != "null") return s
                    }
                }
            }
            return ""
        }
        fun numText(vararg keys: String): String {
            val parsed = V2Logic.parseScannedNumber(str(*keys))
            return parsed?.let {
                if (it % 1.0 == 0.0) it.toInt().toString() else it.toString()
            } ?: ""
        }
        val draft = ScanDraft(
            strain = str("strain", "strainName", "strain_name", "name",
                "productName", "product_name"),
            type = V2Logic.normalizeScanType(str("type", "method", "category")),
            grams = numText("grams", "weightGrams", "weight_grams", "weight",
                "netWeight", "net_weight"),
            thcPercent = numText("thcPercent", "thc_percent", "thc"),
            cbdPercent = numText("cbdPercent", "cbd_percent", "cbd"),
            terpenes = str("terpenes", "terpeneProfile", "terpene_profile"),
            pricePerGram = numText("pricePerGram", "price_per_gram"),
            notes = str("notes", "brand", "dispensary"),
            effects = str("effects", "effect"))
        return ScanParse(draft, manual || draft.isEmpty)
    }

    fun scanStatus(parse: ScanParse): String = when {
        parse.draft.isEmpty ->
            "Couldn't read fields from that label — type them in below, " +
                "then save."
        parse.manualEntry ->
            "Only part of that label read cleanly — check every field, " +
                "fix anything, then save."
        else -> "Read ${parse.draft.filledCount} field" +
            (if (parse.draft.filledCount == 1) "" else "s") +
            " from the label — check the details, fix anything, then save."
    }

    // --- 2. terpene / chemistry payloads --------------------------------------

    /**
     * Every chemistry save sends terpenes as a JSON array, and blank
     * THC/CBD/price/terpenes as explicit null so clearing a field in
     * the form actually clears it on the server.
     */
    fun chemPayloadMap(
        thcText: String, cbdText: String, terpenesText: String,
        priceText: String
    ): Map<String, Any?> {
        val terpenes = V2Logic.parseTerpenes(terpenesText)
        return linkedMapOf(
            "thcPercent" to (thcText.trim().toDoubleOrNull() ?: JsonNull),
            "cbdPercent" to (cbdText.trim().toDoubleOrNull() ?: JsonNull),
            "terpenes" to if (terpenes.isEmpty()) JsonNull else terpenes,
            "pricePerGram" to (priceText.trim().toDoubleOrNull() ?: JsonNull))
    }

    fun stashPayloadMap(
        strainName: String, gramsText: String, type: String, notes: String,
        thcText: String, cbdText: String, terpenesText: String,
        priceText: String
    ): Map<String, Any?> = linkedMapOf<String, Any?>(
        "strainName" to strainName.trim(),
        "grams" to (gramsText.trim().toDoubleOrNull() ?: 0.0),
        "type" to type,
        "notes" to notes.trim()) + chemPayloadMap(
        thcText, cbdText, terpenesText, priceText)

    fun strainPayloadMap(
        strain: String, effects: String, rating: Int, notes: String,
        thcText: String, cbdText: String, terpenesText: String,
        priceText: String
    ): Map<String, Any?> = linkedMapOf<String, Any?>(
        "strain" to strain.trim(),
        "effects" to effects.trim(),
        "rating" to rating,
        "notes" to notes.trim()) + chemPayloadMap(
        thcText, cbdText, terpenesText, priceText)

    // --- 3. timezone / local day ----------------------------------------------

    fun deviceTimeZoneId(): String = ZoneId.systemDefault().id

    fun localDateString(epochMs: Long, zoneId: String): String = try {
        Instant.ofEpochMilli(epochMs).atZone(ZoneId.of(zoneId))
            .toLocalDate().toString()
    } catch (_: Exception) {
        Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault())
            .toLocalDate().toString()
    }

    fun isLocalToday(epochMs: Long, nowMs: Long, zoneId: String): Boolean =
        epochMs > 0L && localDateString(epochMs, zoneId) ==
            localDateString(nowMs, zoneId)

    /** Keep only entries logged on the device's local calendar day. */
    fun <T> filterLocalToday(
        items: List<T>, nowMs: Long, zoneId: String, loggedAtMs: (T) -> Long
    ): List<T> = items.filter { isLocalToday(loggedAtMs(it), nowMs, zoneId) }

    fun localTimeLabel(epochMs: Long, zoneId: String): String = try {
        val t = Instant.ofEpochMilli(epochMs).atZone(ZoneId.of(zoneId))
            .toLocalTime()
        "%02d:%02d".format(java.util.Locale.US, t.hour, t.minute)
    } catch (_: Exception) { "" }

    // --- 4. settings sync -------------------------------------------------------

    /** Fields that must never ride the live-2.1.0 safe subset. */
    val safeSubsetExcludedKeys = setOf(
        "depthIntensity", "depthUltraMigrated", "budPersona", "timezone",
        "timeZone", "hydrationQuietStartHour", "hydrationQuietEndHour",
        // 2.6.0 Wave 3: full payload only, never the 2.1.0 subset.
        // groundMeContactPhone is excluded from EVERY payload.
        "autoLockTimeoutMinutes", "pauseAutoMemory",
        "excludeJournalFromContext", "excludeStashFromContext",
        "unitsSystem", "currencyCode", "dailySoftCapMg",
        "redoseBufferMinutes", "shaderBudget", "groundMeContactName",
        "groundMeContactPhone")

    enum class SettingsSyncOutcome { SYNCED, SYNCED_SUBSET, LOCAL_ONLY }

    fun settingsSyncOutcome(
        fullOk: Boolean, subsetOk: Boolean
    ): SettingsSyncOutcome = when {
        fullOk -> SettingsSyncOutcome.SYNCED
        subsetOk -> SettingsSyncOutcome.SYNCED_SUBSET
        else -> SettingsSyncOutcome.LOCAL_ONLY
    }

    const val SETTINGS_SYNC_FAILED_MESSAGE =
        "Saved on this phone, sync failed — will retry on the next " +
            "change or when you reopen the app."

    // --- 5. orbit clock -----------------------------------------------------------

    const val ORBIT_IDLE_SPRING_MS = 2_600L

    /**
     * Idle spring-back decision. [frameMs] (withFrameMillis) and
     * [lastInteractMs] must share one clock domain — uptime millis.
     * Mixing epoch millis into lastInteractMs made the idle gap
     * permanently negative, so spring-back never fired.
     */
    fun shouldOrbitSpringBack(
        frameMs: Long, lastInteractMs: Long, dragging: Boolean,
        velYaw: Float, velPitch: Float, yaw: Float, pitch: Float
    ): Boolean = !dragging && velYaw == 0f && velPitch == 0f &&
        frameMs - lastInteractMs > ORBIT_IDLE_SPRING_MS &&
        (yaw != 0f || pitch != 0f)

    // --- 6. offline queue eviction ------------------------------------------------

    /**
     * Permanent client errors will never succeed on retry and must not
     * wedge the queue. 401 (sign in again) and 429 (rate limited) are
     * retryable, as are 5xx / network failures (null code).
     */
    fun isPermanentQueueFailure(httpCode: Int?): Boolean =
        httpCode != null && httpCode in 400..499 &&
            httpCode != 401 && httpCode != 429

    /** Human name for a queued dose body, for drop feedback. */
    fun queuedDoseLabel(bodyJson: String): String {
        fun field(key: String): String =
            Regex("\"$key\"\\s*:\\s*\"([^\"]*)\"").find(bodyJson)
                ?.groupValues?.getOrNull(1)?.trim().orEmpty()
        val strain = field("strainName").ifBlank { field("strain_name") }
        val amount = field("amountLabel").ifBlank { field("amount_label") }
        val method = field("method")
        val parts = listOf(strain, amount, method).filter { it.isNotBlank() }
            .distinct()
        return if (parts.isEmpty()) "a queued dose"
            else "queued dose (${parts.joinToString(" · ")})"
    }

    fun queueDropMessage(bodyJson: String, httpCode: Int?): String =
        "Dropped ${queuedDoseLabel(bodyJson)} — the server rejected it" +
            (if (httpCode != null) " ($httpCode)" else "") +
            " and retrying won't fix it. Log it again if you still want it."

    // --- 7. account scoping ---------------------------------------------------------

    /** Stable, non-identifying scope for an account id / email. */
    fun accountScopeFor(accountId: String): String {
        val clean = accountId.trim().lowercase()
        if (clean.isBlank()) return ""
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(clean.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(16)
    }

    fun scopedPrefKey(baseKey: String, scope: String): String =
        if (scope.isBlank()) baseKey else "${baseKey}_$scope"

    fun scopedMetaKey(name: String, scope: String): String =
        if (scope.isBlank()) name else "$scope:$name"

    /**
     * Legacy (unscoped) data may be claimed by exactly one account:
     * the first signed-in account after the update. A later account
     * on the same phone never inherits it.
     */
    fun mayClaimLegacy(claimedBy: String, scope: String): Boolean =
        scope.isNotBlank() && (claimedBy.isBlank() || claimedBy == scope)

    data class GalleryMigration(
        val copied: Int, val alreadyPresent: Int, val verified: Boolean,
        val legacyCount: Int, val scopedCount: Int
    )

    /**
     * Copy legacy gallery files into the account-scoped directory.
     * Never deletes or overwrites: legacy stays as the backup, an
     * existing scoped file with different bytes is kept and the
     * legacy copy lands beside it with a .migrated suffix. Re-runs
     * are idempotent. Verified = every legacy file has a same-size
     * copy in the scoped directory.
     */
    fun migrateGalleryFiles(legacyDir: File, scopedDir: File): GalleryMigration {
        val legacy = legacyDir.listFiles()
            ?.filter { it.isFile && it.extension.lowercase() in
                listOf("jpg", "jpeg", "png") }
            ?: emptyList()
        if (legacy.isEmpty()) {
            val scopedCount = scopedDir.listFiles()?.count { it.isFile } ?: 0
            return GalleryMigration(0, 0, true, 0, scopedCount)
        }
        scopedDir.mkdirs()
        var copied = 0
        var already = 0
        for (file in legacy) {
            val dest = File(scopedDir, file.name)
            when {
                dest.isFile && dest.length() == file.length() -> already++
                dest.isFile -> {
                    val alt = File(scopedDir,
                        file.nameWithoutExtension + ".migrated." +
                            file.extension)
                    if (alt.isFile && alt.length() == file.length()) already++
                    else {
                        file.inputStream().use { input ->
                            alt.outputStream().use { input.copyTo(it) }
                        }
                        if (alt.length() == file.length()) copied++
                    }
                }
                else -> {
                    file.inputStream().use { input ->
                        dest.outputStream().use { input.copyTo(it) }
                    }
                    // Preserve ordering by original capture time.
                    dest.setLastModified(file.lastModified())
                    if (dest.length() == file.length()) copied++
                }
            }
        }
        val verified = legacy.all { file ->
            val dest = File(scopedDir, file.name)
            val alt = File(scopedDir,
                file.nameWithoutExtension + ".migrated." + file.extension)
            (dest.isFile && dest.length() == file.length()) ||
                (alt.isFile && alt.length() == file.length())
        }
        val scopedCount = scopedDir.listFiles()?.count { it.isFile } ?: 0
        return GalleryMigration(copied, already, verified,
            legacy.size, scopedCount)
    }

    // --- 8. PIN lockout ----------------------------------------------------------------

    fun pinLockoutDelayMs(failCount: Int): Long {
        if (failCount < 5) return 0L
        val mult = 1L shl (failCount - 5).coerceAtMost(4)
        return (30_000L * mult).coerceAtMost(300_000L)
    }

    fun pinLockoutRemainingMs(lockoutUntilMs: Long, nowMs: Long): Long =
        (lockoutUntilMs - nowMs).coerceAtLeast(0L)

    fun pinLockoutMessage(remainingMs: Long): String {
        val secs = ((remainingMs + 999L) / 1000L).coerceAtLeast(1L)
        return "Too many attempts. Try again in ${secs}s."
    }

    // --- 9. sesh card + discreet labels --------------------------------------------------

    /** Back-of-card lines honoring the same hide toggles as the front. */
    fun seshCardBackLines(
        strain: String, vibeName: String, durationLabel: String,
        template: String, mgLabel: String,
        hideStrain: Boolean, hideMg: Boolean
    ): List<String> = listOf(
        "Strain: " + if (hideStrain) "hidden"
            else strain.ifBlank { "Mystery strain" },
        "Vibe: $vibeName",
        "Sesh: $durationLabel",
        "Template: $template",
        if (hideMg) "mg hidden" else "mg: ${mgLabel.ifBlank { "—" }}")

    fun discreetSaveFolder(discreet: Boolean): String =
        if (discreet) "Pictures/Notes" else "Pictures/SeshBud"

    fun discreetSaveName(discreet: Boolean, nowMs: Long, ext: String): String =
        if (discreet) "note_$nowMs.$ext" else "seshbud_$nowMs.$ext"

    fun discreetSaveLabel(discreet: Boolean): String =
        if (discreet) "Saved to Pictures/Notes"
        else "Saved to Pictures/SeshBud 📸"

    // --- 10. spend / runway -----------------------------------------------------------------

    /**
     * Value of priced stash ADDED in the last 7 days that is still on
     * hand. This is not money spent and not value consumed — the
     * client has no purchase/consumption ledger, so labels say so.
     * Future-dated and undated items are excluded.
     */
    fun weeklyAddedValue(
        items: List<Triple<Double, Double?, Long>>, nowMs: Long
    ): Double {
        val cutoff = nowMs - 7 * 86_400_000L
        return items.filter { it.third in cutoff..nowMs }
            .sumOf { (grams, pricePerGram, _) ->
                if (pricePerGram == null || pricePerGram <= 0.0 ||
                    grams <= 0.0) 0.0 else grams * pricePerGram
            }
    }

    fun valueConsumedLabel(amount: Double): String =
        "7d value consumed (est.): ${V2Logic.formatMoney(amount)}"

    /**
     * Grams that count toward a gram-based runway. Edibles are dosed
     * in mg, so their product weight must not inflate (or be burned
     * down by) a flower/vape/dab gram runway; their value still
     * counts in stash value / added value.
     */
    fun runwayGrams(items: List<Pair<String, Double>>): Double =
        items.filter { it.first.lowercase() != "edible" }
            .sumOf { it.second.coerceAtLeast(0.0) }

    fun estimatedRunwayDays(totalGrams: Double, gramsPerDay: Double): Int? =
        if (totalGrams <= 0.0 || gramsPerDay <= 0.0) null
        else kotlin.math.floor(totalGrams / gramsPerDay).toInt()

    // --- 12. reminders / timers --------------------------------------------------------------

    /** Quiet hours wrap midnight: 22:00–08:00 by default. */
    fun isQuietHour(hour: Int, startHour: Int = 22, endHour: Int = 8): Boolean {
        val h = ((hour % 24) + 24) % 24
        val start = ((startHour % 24) + 24) % 24
        val end = ((endHour % 24) + 24) % 24
        return if (start == end) false
        else if (start < end) h in start until end
        else h >= start || h < end
    }

    fun shouldShowHydration(
        enabled: Boolean, activeSesh: Boolean, localHour: Int,
        quietStartHour: Int = 22, quietEndHour: Int = 8
    ): Boolean = enabled && activeSesh &&
        !isQuietHour(localHour, quietStartHour, quietEndHour)

    /** Wind-down state at [nowMs]; reaching 0:00 is a completion. */
    fun windDownComplete(endMs: Long?, nowMs: Long): Boolean =
        endMs != null && nowMs >= endMs

    /**
     * Pomodoro remaining after leaving the card: a running timer is
     * anchored to its end time, a paused one to its stored remaining.
     * Returns (remainingSeconds, completed).
     */
    fun pomodoroRestore(
        running: Boolean, endMs: Long, storedRemainingSec: Int, nowMs: Long
    ): Pair<Int, Boolean> {
        if (!running) return storedRemainingSec.coerceAtLeast(0) to
            (storedRemainingSec <= 0)
        val leftMs = endMs - nowMs
        return if (leftMs <= 0L) 0 to true
        else ((leftMs + 999L) / 1000L).toInt() to false
    }

    // --- contract parsers (gallery list / chat actions) ---------------------------------------

    data class GalleryListItem(
        val id: String, val fileName: String,
        val favorite: Boolean, val tags: List<String>,
        // 2.5.0 Wave 2: signed short-lived relative URLs + metadata.
        // Absent/null on the live 2.1.0 backend (legacy Base64 path).
        val thumbUrl: String? = null,
        val fullUrl: String? = null,
        val hasThumb: Boolean = false,
        val mimeType: String = "",
        val byteSize: Long = 0L,
        val createdAt: String = ""
    )

    fun parseGalleryListMap(result: Map<String, Any?>): List<GalleryListItem> {
        val arr = (result["images"] as? List<*>) ?: return emptyList()
        return arr.mapNotNull { entry ->
            @Suppress("UNCHECKED_CAST")
            val item = entry as? Map<String, Any?> ?: return@mapNotNull null
            val id = item["id"]?.toString()?.takeIf { it.isNotBlank() && it != "null" }
                ?: return@mapNotNull null
            @Suppress("UNCHECKED_CAST")
            val meta = item["meta"] as? Map<String, Any?> ?: item
            val rawTags = meta["tags"] ?: item["tags"]
            val tags = when (rawTags) {
                is List<*> -> rawTags.map { it?.toString().orEmpty() }
                    .filter { it.isNotBlank() }
                null, JsonNull -> emptyList()
                else -> V2Logic.normalizeTags(rawTags.toString())
            }
            fun str(key: String): String? = item[key]?.toString()
                ?.takeIf { it.isNotBlank() && it != "null" }
            GalleryListItem(
                id = id,
                fileName = (item["file_name"] ?: item["fileName"])
                    ?.toString()?.takeUnless { it == "null" } ?: "",
                favorite = meta["favorite"] == true || item["favorite"] == true,
                tags = tags,
                thumbUrl = str("thumbUrl"),
                fullUrl = str("fullUrl"),
                hasThumb = item["hasThumb"] == true,
                mimeType = str("mime_type") ?: str("mimeType") ?: "",
                byteSize = (item["byte_size"] as? Number)?.toLong()
                    ?: (item["byteSize"] as? Number)?.toLong() ?: 0L,
                createdAt = str("created_at") ?: str("createdAt") ?: "")
        }
    }

    fun parseProposedActionsMap(
        container: Map<String, Any?>?
    ): List<ProposedAction> {
        if (container == null) return emptyList()
        @Suppress("UNCHECKED_CAST")
        val nested = container["proposedActions"] as? Map<String, Any?>
        val arr = (container["actions"] as? List<*>)
            ?: (nested?.get("actions") as? List<*>)
            ?: (container["action"] as? Map<*, *>)?.let { listOf(it) }
            // A bare action object (contracts/chat-action.json).
            ?: if (container.containsKey("type") &&
                container.containsKey("label")) listOf(container)
            else return emptyList()
        val out = mutableListOf<ProposedAction>()
        for (entry in arr) {
            @Suppress("UNCHECKED_CAST")
            val o = entry as? Map<String, Any?> ?: continue
            fun s(key: String): String =
                o[key]?.toString()?.takeUnless { it == "null" } ?: ""
            val type = s("type").ifBlank { s("kind") }.ifBlank { "action" }
            val label = s("label").ifBlank { s("title") }
                .ifBlank { type.replace('_', ' ')
                    .replaceFirstChar { it.uppercase() } }
            val payload = o["payload"] ?: o["params"] ?: emptyMap<String, Any?>()
            out += ProposedAction(
                id = s("id").ifBlank { s("actionId") },
                type = type,
                label = label,
                payloadJson = plainJsonString(payload),
                requiresConfirmation =
                    (o["requiresConfirmation"] as? Boolean)
                        ?: (o["requires_confirmation"] as? Boolean) ?: true)
        }
        return V2Logic.dedupeActions(out)
    }
}
