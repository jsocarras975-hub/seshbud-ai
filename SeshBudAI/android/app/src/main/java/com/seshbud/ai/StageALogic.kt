package com.seshbud.ai

/**
 * 2.7.0 Stage A pure logic: local-first migration planning/verify,
 * dose idempotency decisions, passkey/session gating + parsing,
 * diagnostics redaction/ring buffer, and sync-status wording.
 *
 * Everything here is map/string based and JVM-unit-testable (the
 * Android org.json stub cannot run in local unit tests), matching
 * the Wave2/Wave3/Hotfix241 pattern. Android-bound wiring lives in
 * LocalFirstStore.kt, ArchitectureViewModels.kt and StageASections.kt.
 */

import java.security.MessageDigest

internal object StageALogic {

    // --- hashing ---------------------------------------------------------

    /** SHA-256 hex of [text] (migration read-back verification). */
    fun sha256Hex(text: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    /**
     * Canonical hash of a set of migrated rows: order-independent, so
     * a read-back in any order verifies against the source payload.
     * Each row is "key\u0001payload"; duplicate keys collapse to the
     * last payload (the store's unique-key semantics).
     */
    fun canonicalRowsHash(rows: List<Pair<String, String>>): String {
        val byKey = LinkedHashMap<String, String>()
        rows.forEach { (key, payload) -> byKey[key] = payload }
        val canonical = byKey.entries.sortedBy { it.key }
            .joinToString("\u0002") { "${it.key}\u0001${it.value}" }
        return sha256Hex(canonical)
    }

    // --- migration planning ----------------------------------------------

    enum class MigrationDecision {
        /** Nothing migrated yet (or source changed): run the copy. */
        RUN,

        /** Already migrated from this exact source payload: skip. */
        SKIP_ALREADY_VERIFIED,

        /** Source is empty and nothing was ever migrated: mark done. */
        MARK_EMPTY_DONE
    }

    /**
     * Decide whether a legacy->Room migration must run. [recordedHash]
     * is the source hash stored after the last verified migration
     * ("" when never migrated). A changed source re-runs; the copy
     * itself is insert-or-ignore on unique keys, so a re-run can
     * never duplicate rows.
     */
    fun migrationDecision(
        sourceCount: Int,
        sourceHash: String,
        recordedHash: String
    ): MigrationDecision = when {
        recordedHash.isNotBlank() && recordedHash == sourceHash ->
            MigrationDecision.SKIP_ALREADY_VERIFIED
        sourceCount == 0 && recordedHash.isBlank() ->
            MigrationDecision.MARK_EMPTY_DONE
        else -> MigrationDecision.RUN
    }

    data class MigrationPlan(
        /** Source keys not yet present in the new store. */
        val toInsert: List<String>,
        /** Source keys already present (kept as-is, never overwritten). */
        val alreadyPresent: List<String>
    )

    /**
     * Plan an idempotent copy: only missing unique keys are inserted,
     * so an interrupted migration re-runs with no duplicates and a
     * row the user already edited in the new store is never clobbered
     * by the stale legacy copy.
     */
    fun migrationPlan(
        sourceKeys: List<String>,
        existingKeys: Collection<String>
    ): MigrationPlan {
        val existing = existingKeys.toSet()
        val distinct = sourceKeys.distinct()
        return MigrationPlan(
            toInsert = distinct.filter { it !in existing },
            alreadyPresent = distinct.filter { it in existing })
    }

    /**
     * Read-back verification after the copy: every distinct source
     * key must be present in the new store, and the payloads of the
     * rows this run inserted must hash-match the source payloads.
     * Rows that were already present may legitimately differ (the
     * user edited them after an earlier partial migration), so they
     * are presence-checked only.
     */
    fun verifyMigration(
        sourceRows: List<Pair<String, String>>,
        readBackRows: List<Pair<String, String>>,
        insertedKeys: Collection<String>
    ): Boolean {
        val sourceByKey = LinkedHashMap<String, String>()
        sourceRows.forEach { (k, v) -> sourceByKey[k] = v }
        val readByKey = LinkedHashMap<String, String>()
        readBackRows.forEach { (k, v) -> readByKey[k] = v }
        if (!readByKey.keys.containsAll(sourceByKey.keys)) return false
        val inserted = insertedKeys.toSet()
        val insertedSource = sourceByKey.entries
            .filter { it.key in inserted }
            .map { it.key to it.value }
        val insertedRead = readByKey.entries
            .filter { it.key in inserted }
            .map { it.key to it.value }
        return canonicalRowsHash(insertedSource) ==
            canonicalRowsHash(insertedRead)
    }

    /** Plain status line for a finished migration (never silent). */
    fun migrationStatusLine(storeLabel: String, count: Int, verified: Boolean): String =
        if (verified) {
            if (count == 0) "$storeLabel: local store ready ✓"
            else "$storeLabel: $count item" +
                (if (count == 1) "" else "s") +
                " moved to the local store and verified ✓"
        } else {
            "$storeLabel: local-store move didn't verify — " +
                "still using your existing on-device data, nothing lost."
        }

    // --- dose idempotency --------------------------------------------------

    /**
     * Deterministic UUID for a legacy queued dose that predates
     * idempotency keys: derived from its local id so a migration
     * re-run (or a retry after process death) reuses the same key
     * instead of minting a fresh one the server can't dedupe.
     */
    fun legacyIdempotencyKey(localId: String): String {
        val hash = sha256Hex("seshbud-dose:$localId")
        // Shape the hash as a version-5-style UUID string.
        return buildString {
            append(hash.substring(0, 8)); append('-')
            append(hash.substring(8, 12)); append('-')
            append("5"); append(hash.substring(13, 16)); append('-')
            append("8"); append(hash.substring(17, 20)); append('-')
            append(hash.substring(20, 32))
        }
    }

    /** True when [value] looks like a UUID we may send as a key. */
    fun isUuidLike(value: String): Boolean =
        value.matches(
            Regex("(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-" +
                "[0-9a-f]{4}-[0-9a-f]{12}"))

    enum class IdempotencyRetry {
        /** Send as-is (header + field). */
        SEND_WITH_FIELD,

        /** Server rejected the field: resend header-only, same key. */
        RETRY_HEADER_ONLY,

        /** Not an idempotency-field rejection: do not resend. */
        DO_NOT_RETRY
    }

    /**
     * The live 2.1.0 backend validates dose payloads strictly and
     * predates the idempotencyKey field. We always send the
     * Idempotency-Key header (ignored by old servers) plus the field;
     * only a 400 whose message names the field earns exactly one
     * header-only resend with the SAME key, so the dose can never be
     * double-logged by the retry itself. Any other failure keeps the
     * existing queue/drop behavior.
     */
    fun idempotencyRetryDecision(
        httpCode: Int?,
        errorMessage: String?,
        alreadyRetriedHeaderOnly: Boolean
    ): IdempotencyRetry {
        if (alreadyRetriedHeaderOnly) return IdempotencyRetry.DO_NOT_RETRY
        if (httpCode != 400) return IdempotencyRetry.DO_NOT_RETRY
        val msg = (errorMessage ?: "").lowercase()
        val namesField = "idempotency" in msg ||
            ("unrecognized" in msg && "key" in msg) ||
            ("unknown" in msg && "field" in msg)
        return if (namesField) IdempotencyRetry.RETRY_HEADER_ONLY
        else IdempotencyRetry.DO_NOT_RETRY
    }

    // --- passkeys / sessions gating ----------------------------------------

    const val PASSKEY_NOT_LIVE_MESSAGE =
        "Passkeys activate after the server update and domain " +
            "verification. Your password sign-in is unchanged."

    const val SESSIONS_NOT_LIVE_MESSAGE =
        "Session list activates after the server update. " +
            "\"Sign out all other devices\" below still works."

    enum class PasskeyGate {
        /** Endpoint answered: proceed with Credential Manager. */
        READY,

        /** 404/501: route does not exist on the live server yet. */
        NOT_LIVE,

        /** 503 or a named not-configured code: server not ready. */
        NOT_CONFIGURED,

        /** Device/OS cannot do passkeys at all. */
        UNSUPPORTED_DEVICE,

        /** Anything else: plain failure, password path untouched. */
        FAILED
    }

    /**
     * Classify a passkey endpoint result. [httpCode] null means the
     * call never got an HTTP answer (offline etc.). Device support
     * is checked first so an old phone gets the honest device
     * message instead of a server one.
     */
    fun passkeyGate(
        httpCode: Int?,
        errorCode: String?,
        deviceSupported: Boolean
    ): PasskeyGate {
        if (!deviceSupported) return PasskeyGate.UNSUPPORTED_DEVICE
        val code = (errorCode ?: "").lowercase()
        return when {
            httpCode == null -> PasskeyGate.FAILED
            httpCode in 200..299 -> PasskeyGate.READY
            httpCode == 404 || httpCode == 501 -> PasskeyGate.NOT_LIVE
            httpCode == 503 || "not_configured" in code ||
                "passkey_unavailable" in code ||
                "passkeys_unavailable" in code ||
                "webauthn_unavailable" in code ->
                PasskeyGate.NOT_CONFIGURED
            else -> PasskeyGate.FAILED
        }
    }

    /** Plain user-facing line for a gate outcome (never fake success). */
    fun passkeyGateMessage(gate: PasskeyGate, detail: String? = null): String =
        when (gate) {
            PasskeyGate.READY -> ""
            PasskeyGate.NOT_LIVE, PasskeyGate.NOT_CONFIGURED ->
                PASSKEY_NOT_LIVE_MESSAGE
            PasskeyGate.UNSUPPORTED_DEVICE ->
                "This phone's Android version can't use passkeys. " +
                    "Your password sign-in is unchanged."
            PasskeyGate.FAILED ->
                "Passkey step failed" +
                    (if (detail.isNullOrBlank()) "." else ": $detail") +
                    " Your password sign-in is unchanged."
        }

    /** Passkeys need Android 9+ (API 28) via Credential Manager. */
    fun passkeyDeviceSupported(sdkInt: Int): Boolean = sdkInt >= 28

    data class PasskeyInfo(
        val id: String,
        val label: String,
        val createdAt: String,
        val lastUsedAt: String
    )

    /** Parse GET /v1/me/passkeys ({passkeys:[...]} or {items:[...]}). */
    fun parsePasskeys(result: Map<String, Any?>): List<PasskeyInfo> {
        val raw = (result["passkeys"] as? List<*>)
            ?: (result["items"] as? List<*>) ?: return emptyList()
        return raw.mapNotNull { item ->
            @Suppress("UNCHECKED_CAST")
            val m = item as? Map<String, Any?> ?: return@mapNotNull null
            val id = strField(m, "id", "credentialId", "credential_id")
            if (id.isBlank()) return@mapNotNull null
            PasskeyInfo(
                id = id,
                label = strField(m, "label", "name", "deviceName",
                    "device_name").ifBlank { "Passkey" },
                createdAt = strField(m, "createdAt", "created_at"),
                lastUsedAt = strField(m, "lastUsedAt", "last_used_at"))
        }
    }

    data class SessionInfo(
        val id: String,
        val label: String,
        val createdAt: String,
        val lastSeenAt: String,
        val current: Boolean
    )

    /** Parse GET /v1/me/sessions ({sessions:[...]} or {items:[...]}). */
    fun parseSessions(result: Map<String, Any?>): List<SessionInfo> {
        val raw = (result["sessions"] as? List<*>)
            ?: (result["items"] as? List<*>) ?: return emptyList()
        return raw.mapNotNull { item ->
            @Suppress("UNCHECKED_CAST")
            val m = item as? Map<String, Any?> ?: return@mapNotNull null
            val id = strField(m, "id", "sessionId", "session_id")
            if (id.isBlank()) return@mapNotNull null
            val device = strField(m, "device", "deviceName",
                "device_name", "userAgent", "user_agent", "label")
            SessionInfo(
                id = id,
                label = device.ifBlank { "Signed-in device" },
                createdAt = strField(m, "createdAt", "created_at",
                    "issuedAt", "issued_at"),
                lastSeenAt = strField(m, "lastSeenAt", "last_seen_at",
                    "lastUsedAt", "last_used_at",
                    "expiresAt", "expires_at"),
                current = boolField(m, "current", "isCurrent",
                    "is_current", "thisDevice", "this_device"))
        }
    }

    private fun strField(m: Map<String, Any?>, vararg keys: String): String {
        for (key in keys) {
            val v = m[key]
            if (v != null && v != JsonNull) {
                val s = v.toString().trim()
                if (s.isNotBlank() && s != "null") return s
            }
        }
        return ""
    }

    private fun boolField(m: Map<String, Any?>, vararg keys: String): Boolean {
        for (key in keys) {
            when (val v = m[key]) {
                is Boolean -> return v
                is String -> if (v.equals("true", true)) return true
                else -> Unit
            }
        }
        return false
    }

    /**
     * Extract the WebAuthn options JSON string from a server reply.
     * Accepted shapes: {options:{...}}, {publicKey:{...}}, or the
     * options object at the top level. Returns null when the reply
     * carries no usable challenge (caller shows the plain gate
     * message instead of handing Credential Manager garbage).
     */
    fun extractWebAuthnOptionsJson(
        result: Map<String, Any?>,
        serialize: (Map<String, Any?>) -> String
    ): String? {
        @Suppress("UNCHECKED_CAST")
        val nested = (result["options"] as? Map<String, Any?>)
            ?: (result["publicKey"] as? Map<String, Any?>)
            ?: (result["public_key"] as? Map<String, Any?>)
        val options = nested ?: result
        val challenge = options["challenge"]?.toString().orEmpty()
        if (challenge.isBlank() || challenge == "null") return null
        return serialize(options)
    }

    // --- sync status --------------------------------------------------------

    data class SyncSnapshot(
        val pendingDoses: Int = 0,
        val settingsPending: Boolean = false,
        val lastSyncMs: Long = 0L,
        val lastFailure: String = "",
        val migrationStatus: String = ""
    )

    /** "2m ago" / "just now" / "never" for the last successful sync. */
    fun lastSyncLabel(lastSyncMs: Long, nowMs: Long): String {
        if (lastSyncMs <= 0L) return "never on this phone"
        val diffMin = (nowMs - lastSyncMs) / 60_000L
        return when {
            diffMin < 1 -> "just now"
            diffMin < 60 -> "${diffMin}m ago"
            diffMin < 60 * 24 -> "${diffMin / 60}h ago"
            else -> "${diffMin / (60 * 24)}d ago"
        }
    }

    /** Plain multi-line sync status for Settings/Profile. */
    fun syncStatusLines(snapshot: SyncSnapshot, nowMs: Long): List<String> {
        val lines = mutableListOf<String>()
        lines += when {
            snapshot.pendingDoses == 0 ->
                "Offline dose queue: empty — everything is synced ✓"
            snapshot.pendingDoses == 1 ->
                "Offline dose queue: 1 dose waiting to sync"
            else ->
                "Offline dose queue: ${snapshot.pendingDoses} doses " +
                    "waiting to sync"
        }
        lines += "Settings sync: " +
            if (snapshot.settingsPending)
                "saved on this phone, waiting to sync"
            else "up to date ✓"
        lines += "Last successful sync: " +
            lastSyncLabel(snapshot.lastSyncMs, nowMs)
        if (snapshot.lastFailure.isNotBlank()) {
            lines += "Last sync problem: ${snapshot.lastFailure}"
        }
        if (snapshot.migrationStatus.isNotBlank()) {
            lines += snapshot.migrationStatus
        }
        return lines
    }

    // --- diagnostics ---------------------------------------------------------

    const val DIAGNOSTICS_CAP = 60
    const val DIAGNOSTICS_ENTRY_MAX_CHARS = 300

    /**
     * Redact secrets from a diagnostic line: bearer tokens, JWT-like
     * blobs, emails, password/token JSON fields, and URL query
     * strings (signed gallery URLs carry credentials there). The
     * result is safe to share through the user-initiated share sheet.
     */
    fun redactDiagnostic(raw: String): String {
        var s = raw
        // URL query strings first (signed URLs).
        s = s.replace(Regex("(https?://[^\\s?\"']+)\\?[^\\s\"']*"), "$1?[redacted]")
        // Bearer tokens.
        s = s.replace(Regex("(?i)bearer\\s+[A-Za-z0-9._~+/=-]+"), "Bearer [redacted]")
        // JWT-shaped blobs (three base64url segments).
        s = s.replace(
            Regex("\\beyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{4,}\\b"),
            "[redacted-token]")
        // JSON-ish secret fields: "password":"...", token=..., etc.
        s = s.replace(
            Regex("(?i)\"?(password|passwd|token|secret|api[_-]?key|authorization)\"?\\s*[:=]\\s*\"?[^\",\\s}]+\"?"),
            "$1=[redacted]")
        // Emails.
        s = s.replace(
            Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}"),
            "[redacted-email]")
        // Long opaque blobs (keys/hashes) that survived the above.
        s = s.replace(Regex("\\b[A-Za-z0-9_-]{40,}\\b"), "[redacted]")
        return s.take(DIAGNOSTICS_ENTRY_MAX_CHARS)
    }

    /** Append to the ring buffer, oldest dropped past [cap]. */
    fun ringAppend(
        existing: List<String>,
        entry: String,
        cap: Int = DIAGNOSTICS_CAP
    ): List<String> {
        val clean = redactDiagnostic(entry).trim()
        if (clean.isBlank()) return existing.takeLast(cap)
        return (existing + clean).takeLast(cap.coerceAtLeast(1))
    }

    /** Share-sheet body: version/device header + recent errors. */
    fun diagnosticsShareText(
        appVersion: String,
        device: String,
        androidVersion: String,
        entries: List<String>
    ): String = buildString {
        appendLine("SeshBudAI diagnostics")
        appendLine("App version: $appVersion")
        appendLine("Device: $device")
        appendLine("Android: $androidVersion")
        appendLine()
        if (entries.isEmpty()) {
            appendLine("Recent errors: none recorded on this phone.")
        } else {
            appendLine("Recent errors (newest last, secrets redacted):")
            entries.forEach { appendLine("- $it") }
        }
    }
}
