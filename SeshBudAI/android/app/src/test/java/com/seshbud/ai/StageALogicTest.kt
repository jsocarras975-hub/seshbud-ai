package com.seshbud.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2.7.0 Stage A — ViewModel transitions, migration plan/hash/
 * dedupe, idempotency retry decision, passkey gating, diagnostics
 * redaction/ring buffer, sync-status wording.
 */
class StageALogicTest {

    // --- ViewModels --------------------------------------------------------

    @Test
    fun sessionViewModelOwnsAuthAndScope() {
        val vm = SessionViewModel()
        assertFalse(vm.state.value.signedIn)
        vm.restoreInitialToken("tok-1")
        assertEquals("tok-1", vm.state.value.token)
        // Restore is once-only: a later call never resurrects a token.
        vm.onSignedOut()
        vm.restoreInitialToken("tok-1")
        assertNull(vm.state.value.token)

        vm.onSignedIn("tok-2")
        vm.setAccountScope("scope-a")
        vm.setBusy(true)
        vm.setError("boom")
        assertTrue(vm.state.value.signedIn)
        assertEquals("scope-a", vm.state.value.accountScope)
        assertTrue(vm.state.value.busy)
        assertEquals("boom", vm.state.value.error)

        vm.onTokenRefreshed("tok-3")
        assertEquals("tok-3", vm.state.value.token)
        assertEquals("scope-a", vm.state.value.accountScope)

        vm.onSessionExpired()
        assertNull(vm.state.value.token)
        assertEquals("", vm.state.value.accountScope)
        assertFalse(vm.state.value.busy)
        assertTrue(vm.state.value.error.contains("Session expired"))
    }

    @Test
    fun settingsViewModelOwnsSyncStatusAndPending() {
        val vm = SettingsViewModel()
        vm.onSyncScheduled()
        assertTrue(vm.state.value.syncInFlight)

        val line = vm.onSyncFailedLocalOnly("saved locally")
        assertEquals("saved locally", line)
        assertEquals("saved locally", vm.state.value.syncStatus)
        assertTrue(vm.state.value.syncPending)
        assertFalse(vm.state.value.syncInFlight)
        assertEquals("saved locally", vm.state.value.lastFailure)

        vm.onSyncSucceeded(1234L)
        assertEquals("", vm.state.value.syncStatus)
        assertFalse(vm.state.value.syncPending)
        assertEquals(1234L, vm.state.value.lastSyncMs)

        vm.onPendingRetryFound("retry me")
        assertTrue(vm.state.value.syncPending)
        assertEquals("retry me", vm.state.value.syncStatus)

        vm.reset()
        assertEquals(SettingsViewModel.State(), vm.state.value)
    }

    @Test
    fun toolkitViewModelOwnsPinsRecentsSearchCategoryActive() {
        val vm = ToolkitViewModel()
        vm.loadForScope("scope-a", listOf("cure"), listOf("vape"))
        assertEquals(listOf("cure"), vm.state.value.pinnedIds)
        assertEquals(listOf("vape"), vm.state.value.recentIds)
        assertEquals("scope-a", vm.state.value.loadedForScope)
        assertTrue(vm.state.value.browsingAll)
        assertEquals(
            listOf("cure"), vm.pinnedVisible().map { it.id })

        val (pins, nowPinned) = vm.togglePin("cure")
        assertEquals(emptyList<String>(), pins)
        assertFalse(nowPinned)
        val (pins2, nowPinned2) = vm.togglePin("cure")
        assertEquals(listOf("cure"), pins2)
        assertTrue(nowPinned2)

        val recents = vm.recordRecent("cure")
        assertEquals(listOf("cure", "vape"), recents)
        assertEquals("cure", vm.state.value.activeToolId)
        // Unknown tools never enter recents (ToolkitLogic parity).
        assertEquals(recents, vm.recordRecent("nope"))

        vm.setQuery("cure")
        assertFalse(vm.state.value.browsingAll)
        assertTrue(vm.visibleTools().any { it.id == "cure" })
        assertTrue(vm.pinnedVisible().isEmpty())
        vm.setCategory(ToolkitLogic.CAT_SESH)
        vm.clearSearchAndCategory()
        assertEquals("", vm.state.value.query)
        assertNull(vm.state.value.category)

        vm.clearForSignedOut()
        assertTrue(vm.state.value.pinnedIds.isEmpty())
        assertTrue(vm.state.value.recentIds.isEmpty())
        assertNull(vm.state.value.activeToolId)
        assertNull(vm.state.value.loadedForScope)
    }

    // --- migration ---------------------------------------------------------

    @Test
    fun canonicalHashIsOrderIndependentAndKeyDeduped() {
        val a = listOf("k1" to "v1", "k2" to "v2")
        val b = listOf("k2" to "v2", "k1" to "v1")
        assertEquals(
            StageALogic.canonicalRowsHash(a),
            StageALogic.canonicalRowsHash(b))
        // Duplicate keys collapse to the last payload.
        val dup = listOf("k1" to "old", "k1" to "v1", "k2" to "v2")
        assertEquals(
            StageALogic.canonicalRowsHash(a),
            StageALogic.canonicalRowsHash(dup))
        assertFalse(
            StageALogic.canonicalRowsHash(a) ==
                StageALogic.canonicalRowsHash(listOf("k1" to "v1")))
    }

    @Test
    fun migrationDecisionCoversRunSkipAndEmpty() {
        assertEquals(
            StageALogic.MigrationDecision.RUN,
            StageALogic.migrationDecision(3, "hash-a", ""))
        assertEquals(
            StageALogic.MigrationDecision.SKIP_ALREADY_VERIFIED,
            StageALogic.migrationDecision(3, "hash-a", "hash-a"))
        assertEquals(
            StageALogic.MigrationDecision.RUN,
            StageALogic.migrationDecision(3, "hash-b", "hash-a"))
        assertEquals(
            StageALogic.MigrationDecision.MARK_EMPTY_DONE,
            StageALogic.migrationDecision(0, "hash-empty", ""))
    }

    @Test
    fun migrationPlanInsertsOnlyMissingKeysNoDupes() {
        val plan = StageALogic.migrationPlan(
            listOf("a", "b", "b", "c"), listOf("b"))
        assertEquals(listOf("a", "c"), plan.toInsert)
        assertEquals(listOf("b"), plan.alreadyPresent)
        // Re-run after a complete copy inserts nothing.
        val rerun = StageALogic.migrationPlan(
            listOf("a", "b", "c"), listOf("a", "b", "c"))
        assertTrue(rerun.toInsert.isEmpty())
        assertEquals(3, rerun.alreadyPresent.size)
    }

    @Test
    fun verifyMigrationChecksPresenceAndInsertedHash() {
        val source = listOf("a" to "1", "b" to "2")
        assertTrue(
            StageALogic.verifyMigration(
                source, listOf("b" to "2", "a" to "1"),
                insertedKeys = listOf("a", "b")))
        // Missing row fails.
        assertFalse(
            StageALogic.verifyMigration(
                source, listOf("a" to "1"),
                insertedKeys = listOf("a", "b")))
        // Corrupted inserted payload fails the hash check.
        assertFalse(
            StageALogic.verifyMigration(
                source, listOf("a" to "1", "b" to "CHANGED"),
                insertedKeys = listOf("a", "b")))
        // Already-present row edited in the new store is presence-
        // checked only (never clobbered, never blocks migration).
        assertTrue(
            StageALogic.verifyMigration(
                source, listOf("a" to "1", "b" to "edited"),
                insertedKeys = listOf("a")))
    }

    @Test
    fun migrationStatusLineIsPlain() {
        assertTrue(
            StageALogic.migrationStatusLine("Cure tracker", 2, true)
                .contains("2 items moved"))
        assertTrue(
            StageALogic.migrationStatusLine("Cure tracker", 1, true)
                .contains("1 item moved"))
        assertTrue(
            StageALogic.migrationStatusLine("Cure tracker", 0, false)
                .contains("nothing lost"))
    }

    // --- idempotency ---------------------------------------------------------

    @Test
    fun legacyIdempotencyKeyIsStableUuid() {
        val key = StageALogic.legacyIdempotencyKey("q123_4567")
        assertEquals(key, StageALogic.legacyIdempotencyKey("q123_4567"))
        assertTrue(StageALogic.isUuidLike(key))
        assertFalse(
            key == StageALogic.legacyIdempotencyKey("q123_4568"))
        assertFalse(StageALogic.isUuidLike("not-a-uuid"))
        assertFalse(StageALogic.isUuidLike(""))
    }

    @Test
    fun idempotencyRetryOnlyForNamedFieldRejection() {
        assertEquals(
            StageALogic.IdempotencyRetry.RETRY_HEADER_ONLY,
            StageALogic.idempotencyRetryDecision(
                400, "Unrecognized key: idempotencyKey", false))
        assertEquals(
            StageALogic.IdempotencyRetry.RETRY_HEADER_ONLY,
            StageALogic.idempotencyRetryDecision(
                400, "unknown field idempotency_key", false))
        // Other 400s keep the existing queue/drop behavior.
        assertEquals(
            StageALogic.IdempotencyRetry.DO_NOT_RETRY,
            StageALogic.idempotencyRetryDecision(
                400, "method is required", false))
        // Non-400 never resends.
        assertEquals(
            StageALogic.IdempotencyRetry.DO_NOT_RETRY,
            StageALogic.idempotencyRetryDecision(
                500, "idempotency exploded", false))
        assertEquals(
            StageALogic.IdempotencyRetry.DO_NOT_RETRY,
            StageALogic.idempotencyRetryDecision(
                null, "idempotency", false))
        // Exactly one header-only resend.
        assertEquals(
            StageALogic.IdempotencyRetry.DO_NOT_RETRY,
            StageALogic.idempotencyRetryDecision(
                400, "idempotencyKey rejected",
                alreadyRetriedHeaderOnly = true))
    }

    // --- passkeys / sessions ---------------------------------------------------

    @Test
    fun passkeyGateClassifiesLiveServerAndDevice() {
        assertEquals(
            StageALogic.PasskeyGate.READY,
            StageALogic.passkeyGate(200, null, deviceSupported = true))
        // Live 2.1.0: route does not exist yet.
        assertEquals(
            StageALogic.PasskeyGate.NOT_LIVE,
            StageALogic.passkeyGate(404, null, deviceSupported = true))
        assertEquals(
            StageALogic.PasskeyGate.NOT_CONFIGURED,
            StageALogic.passkeyGate(503, null, deviceSupported = true))
        assertEquals(
            StageALogic.PasskeyGate.NOT_CONFIGURED,
            StageALogic.passkeyGate(
                400, "passkey_not_configured", deviceSupported = true))
        // Contract: 503 passkeys_unavailable when RP unset.
        assertEquals(
            StageALogic.PasskeyGate.NOT_CONFIGURED,
            StageALogic.passkeyGate(
                503, "passkeys_unavailable", deviceSupported = true))
        assertEquals(
            StageALogic.PasskeyGate.FAILED,
            StageALogic.passkeyGate(null, null, deviceSupported = true))
        // Device gate wins over server state.
        assertEquals(
            StageALogic.PasskeyGate.UNSUPPORTED_DEVICE,
            StageALogic.passkeyGate(200, null, deviceSupported = false))
        assertFalse(StageALogic.passkeyDeviceSupported(27))
        assertTrue(StageALogic.passkeyDeviceSupported(28))

        assertEquals(
            StageALogic.PASSKEY_NOT_LIVE_MESSAGE,
            StageALogic.passkeyGateMessage(
                StageALogic.PasskeyGate.NOT_LIVE))
        assertTrue(
            StageALogic.passkeyGateMessage(
                StageALogic.PasskeyGate.FAILED, "nope")
                .contains("password"))
    }

    @Test
    fun parsePasskeysAndSessionsTolerateShapes() {
        val passkeys = StageALogic.parsePasskeys(
            mapOf(
                "passkeys" to listOf(
                    mapOf(
                        "id" to "pk1", "label" to "Pixel",
                        "createdAt" to "2026-12-31",
                        "lastUsedAt" to "2027-01-01"),
                    mapOf("label" to "no id, dropped"))))
        assertEquals(1, passkeys.size)
        assertEquals("pk1", passkeys[0].id)
        assertEquals("Pixel", passkeys[0].label)

        val sessions = StageALogic.parseSessions(
            mapOf(
                "sessions" to listOf(
                    mapOf(
                        "id" to "s1", "device" to "moto g",
                        "current" to true),
                    mapOf(
                        "session_id" to "s2",
                        "user_agent" to "Chrome",
                        "is_current" to "false"))))
        assertEquals(2, sessions.size)
        assertTrue(sessions[0].current)
        assertFalse(sessions[1].current)
        assertEquals("Chrome", sessions[1].label)

        // Contract session-list shape (token-generation, current).
        val contractSessions = StageALogic.parseSessions(
            mapOf(
                "sessions" to listOf(
                    mapOf(
                        "id" to "current",
                        "kind" to "token-generation",
                        "current" to true,
                        "issuedAt" to "2026-12-31T15:00:00.000Z",
                        "expiresAt" to "2027-01-30T15:00:00.000Z"))))
        assertEquals(1, contractSessions.size)
        assertTrue(contractSessions[0].current)
        assertEquals(
            "2026-12-31T15:00:00.000Z", contractSessions[0].createdAt)

        assertTrue(StageALogic.parsePasskeys(emptyMap()).isEmpty())
        assertTrue(StageALogic.parseSessions(emptyMap()).isEmpty())
    }

    @Test
    fun extractWebAuthnOptionsNeedsChallenge() {
        val serialize: (Map<String, Any?>) -> String = { plainJsonString(it) }
        val nested = StageALogic.extractWebAuthnOptionsJson(
            mapOf("options" to mapOf("challenge" to "abc")), serialize)
        assertTrue(nested!!.contains("abc"))
        val top = StageALogic.extractWebAuthnOptionsJson(
            mapOf("challenge" to "xyz", "rp" to mapOf("id" to "x")),
            serialize)
        assertTrue(top!!.contains("xyz"))
        assertNull(
            StageALogic.extractWebAuthnOptionsJson(
                mapOf("options" to mapOf("rp" to "x")), serialize))
        assertNull(
            StageALogic.extractWebAuthnOptionsJson(emptyMap(), serialize))
    }

    // --- diagnostics ---------------------------------------------------------

    @Test
    fun redactionStripsSecretsEmailsAndQueryStrings() {
        val jwt = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0" +
            ".SflKxwRJSMeKKF2QT4fwpMeJf36POk6yJV_adQssw5c"
        val line = "auth failed for juan@example.com Bearer $jwt " +
            "{\"password\":\"hunter2\",\"token\":\"abc123\"} " +
            "GET https://seshbud-api.vercel.app/v1/gallery/1/thumb" +
            "?t=signed-secret-value"
        val redacted = StageALogic.redactDiagnostic(line)
        assertFalse(redacted.contains("juan@example.com"))
        assertFalse(redacted.contains(jwt))
        assertFalse(redacted.contains("hunter2"))
        assertFalse(redacted.contains("abc123"))
        assertFalse(redacted.contains("signed-secret-value"))
        assertTrue(redacted.contains("[redacted"))
        // Plain context survives.
        assertTrue(redacted.contains("auth failed"))
        assertTrue(redacted.contains("/v1/gallery/1/thumb"))
    }

    @Test
    fun ringBufferCapsAndRedacts() {
        var entries = emptyList<String>()
        repeat(StageALogic.DIAGNOSTICS_CAP + 5) { i ->
            entries = StageALogic.ringAppend(entries, "error $i")
        }
        assertEquals(StageALogic.DIAGNOSTICS_CAP, entries.size)
        assertEquals(
            "error ${StageALogic.DIAGNOSTICS_CAP + 4}", entries.last())
        val withSecret = StageALogic.ringAppend(
            entries, "mail me at a@b.co please")
        assertFalse(withSecret.last().contains("a@b.co"))
        // Blank entries are ignored.
        assertEquals(entries, StageALogic.ringAppend(entries, "  "))
    }

    @Test
    fun diagnosticsShareTextHasHeaderAndEntries() {
        val text = StageALogic.diagnosticsShareText(
            "2.7.0 (33)", "motorola moto g", "15 (API 35)",
            listOf("[sync] failed once"))
        assertTrue(text.contains("2.7.0 (33)"))
        assertTrue(text.contains("moto g"))
        assertTrue(text.contains("API 35"))
        assertTrue(text.contains("[sync] failed once"))
        assertTrue(
            StageALogic.diagnosticsShareText("v", "d", "a", emptyList())
                .contains("none recorded"))
    }

    // --- sync status ---------------------------------------------------------

    @Test
    fun syncStatusLinesNamePendingFailureAndLastSync() {
        val now = 1_000_000_000L
        val lines = StageALogic.syncStatusLines(
            StageALogic.SyncSnapshot(
                pendingDoses = 2,
                settingsPending = true,
                lastSyncMs = now - 5 * 60_000L,
                lastFailure = "Queued dose sync failed: offline",
                migrationStatus = "Cure tracker: 1 item moved"),
            now)
        assertTrue(lines[0].contains("2 doses waiting"))
        assertTrue(lines[1].contains("waiting to sync"))
        assertTrue(lines[2].contains("5m ago"))
        assertTrue(lines[3].contains("offline"))
        assertTrue(lines[4].contains("Cure tracker"))

        val clean = StageALogic.syncStatusLines(
            StageALogic.SyncSnapshot(), now)
        assertTrue(clean[0].contains("empty"))
        assertTrue(clean[1].contains("up to date"))
        assertTrue(clean[2].contains("never"))
        assertEquals(3, clean.size)
    }
}
