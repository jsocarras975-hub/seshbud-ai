package com.seshbud.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2.8.0 Stage B — Rooms parsing/validation/poll merge, older-server
 * error mapping, decoy-PIN separation decisions, decoy notes CRUD
 * logic, and discreet widget/tile labels. Map-based, pure JVM
 * (org.json is an Android stub in local unit tests), matching the
 * StageA pattern. Fixture values mirror contracts/room-*.json.
 */
class StageBLogicTest {

    private fun roomMap(
        role: String = "host", memberCount: Int = 1
    ): Map<String, Any?> = linkedMapOf(
        "id" to "5b8f2c1e-7a4d-4e6f-9c1a-2b3d4e5f6a7b",
        "code" to "K7M2PX",
        "title" to "Friday wind-down",
        "hostUserId" to "3f8a2c1e-7b4d-4e6f-9c1a-2b3d4e5f6a7b",
        "role" to role,
        "maxMembers" to 12,
        "memberCount" to memberCount,
        "createdAt" to "2026-12-31T15:00:00.000Z",
        "expiresAt" to "2026-12-31T21:00:00.000Z",
        "pollAfterMs" to 5000
    )

    private fun memberMap(
        userId: String, name: String, role: String, isSelf: Boolean
    ): Map<String, Any?> = linkedMapOf(
        "userId" to userId,
        "displayName" to name,
        "role" to role,
        "joinedAt" to "2026-12-31T15:00:00.000Z",
        "lastSeenAt" to "2026-12-31T15:04:00.000Z",
        "isSelf" to isSelf
    )

    private fun messageMap(
        id: String, body: String, createdAt: String, isSelf: Boolean = false
    ): Map<String, Any?> = linkedMapOf(
        "id" to id,
        "userId" to "3f8a2c1e-7b4d-4e6f-9c1a-2b3d4e5f6a7b",
        "displayName" to "Kar7oon",
        "body" to body,
        "createdAt" to createdAt,
        "isSelf" to isSelf
    )

    // --- parsing ------------------------------------------------------------

    @Test
    fun parsesCreateDetailFixture() {
        val detail = StageBLogic.parseRoomDetail(linkedMapOf(
            "room" to roomMap(),
            "members" to listOf(memberMap(
                "3f8a2c1e-7b4d-4e6f-9c1a-2b3d4e5f6a7b",
                "Kar7oon", "host", isSelf = true)),
            "messages" to emptyList<Map<String, Any?>>(),
            "nextCursor" to JsonNull,
            "pollAfterMs" to 5000
        ))
        assertNotNull(detail)
        detail!!
        assertEquals("K7M2PX", detail.room.code)
        assertEquals("Friday wind-down", detail.room.title)
        assertTrue(detail.room.isHost)
        assertEquals(12, detail.room.maxMembers)
        assertEquals(1, detail.room.memberCount)
        assertEquals(5_000L, detail.pollAfterMs)
        assertNull(detail.nextCursor)
        assertEquals(1, detail.members.size)
        assertTrue(detail.members[0].isSelf)
        assertTrue(detail.members[0].isHost)
        assertTrue(detail.messages.isEmpty())
        // 6h TTL from the fixture.
        assertEquals(
            6 * 3_600_000L,
            detail.room.expiresAtMs - detail.room.createdAtMs)
    }

    @Test
    fun parsesJoinDetailAndRoomList() {
        val detail = StageBLogic.parseRoomDetail(linkedMapOf(
            "room" to roomMap(role = "member", memberCount = 2),
            "members" to listOf(
                memberMap("u-host", "Kar7oon", "host", isSelf = false),
                memberMap("u-me", "BudFan", "member", isSelf = true)),
            "messages" to listOf(messageMap(
                "m1", "Welcome in", "2026-12-31T15:02:00.000Z")),
            "nextCursor" to "m1",
            "pollAfterMs" to 5000
        ))!!
        assertFalse(detail.room.isHost)
        assertEquals(2, detail.members.size)
        assertEquals("BudFan", detail.members[1].displayName)
        assertEquals(1, detail.messages.size)
        assertEquals("m1", detail.nextCursor)

        val list = StageBLogic.parseRoomList(linkedMapOf(
            "rooms" to listOf(roomMap(role = "member", memberCount = 2)),
            "pollAfterMs" to 5000
        ))
        assertEquals(1, list.rooms.size)
        assertEquals("K7M2PX", list.rooms[0].code)
        assertEquals(5_000L, list.pollAfterMs)
    }

    @Test
    fun parsingToleratesGarbageAndDropsBadRows() {
        assertNull(StageBLogic.parseRoomDetail(null))
        assertNull(StageBLogic.parseRoomDetail(emptyMap()))
        assertNull(StageBLogic.parseRoomSummary(null))
        assertNull(StageBLogic.parseRoomSummary(
            linkedMapOf("title" to "no id")))
        val list = StageBLogic.parseRoomList(linkedMapOf(
            "rooms" to listOf(
                linkedMapOf("title" to "no id"),
                roomMap()),
            "pollAfterMs" to "bogus"
        ))
        assertEquals(1, list.rooms.size)
        assertEquals(5_000L, list.pollAfterMs)
        assertTrue(StageBLogic.parseRoomList(null).rooms.isEmpty())
        // Defaults: blank title, odd role, clamped sizes.
        val summary = StageBLogic.parseRoomSummary(linkedMapOf(
            "id" to "r1", "code" to "k7m-2px", "title" to "",
            "maxMembers" to 999, "memberCount" to -3))!!
        assertEquals("Sesh room", summary.title)
        assertEquals("K7M2PX", summary.code)
        assertEquals("member", summary.role)
        assertEquals(50, summary.maxMembers)
        assertEquals(0, summary.memberCount)
    }

    @Test
    fun pollDelayClampsServerHint() {
        assertEquals(5_000L, StageBLogic.pollDelayMs(0L))
        assertEquals(5_000L, StageBLogic.pollDelayMs(-1L))
        assertEquals(2_000L, StageBLogic.pollDelayMs(250L))
        assertEquals(5_000L, StageBLogic.pollDelayMs(5_000L))
        assertEquals(30_000L, StageBLogic.pollDelayMs(600_000L))
    }

    // --- codes + validation ---------------------------------------------------

    @Test
    fun roomCodeNormalizeAndValidate() {
        assertEquals("K7M2PX", StageBLogic.normalizeRoomCode("k7m-2px"))
        assertEquals("K7M2PX", StageBLogic.normalizeRoomCode(" k7 m2 px "))
        assertTrue(StageBLogic.isValidRoomCode("K7M2PX"))
        assertTrue(StageBLogic.isValidRoomCode("k7m-2px"))
        // Lookalikes are excluded from the alphabet.
        assertFalse(StageBLogic.isValidRoomCode("K7M20X"))
        assertFalse(StageBLogic.isValidRoomCode("K7M2OX"))
        assertFalse(StageBLogic.isValidRoomCode("K7M21X"))
        assertFalse(StageBLogic.isValidRoomCode("K7M2IX"))
        assertFalse(StageBLogic.isValidRoomCode("K7M2LX"))
        assertFalse(StageBLogic.isValidRoomCode(""))
        assertFalse(StageBLogic.isValidRoomCode("AB"))
        assertNull(StageBLogic.roomCodeError("k7m-2px"))
        assertTrue(StageBLogic.roomCodeError("")!!.contains("Enter"))
        assertTrue(StageBLogic.roomCodeError("K7M20X")!!
            .contains("doesn't look right"))
    }

    @Test
    fun displayNameMessageAndCreateValidation() {
        assertNull(StageBLogic.displayNameError("Kar7oon"))
        assertNotNull(StageBLogic.displayNameError("  "))
        assertNotNull(StageBLogic.displayNameError("x".repeat(33)))
        assertNull(StageBLogic.roomMessageError("Gelato run?"))
        assertNotNull(StageBLogic.roomMessageError("   "))
        assertTrue(StageBLogic.roomMessageError("x".repeat(501))!!
            .contains("500"))
        assertNull(StageBLogic.createRoomError(
            "Friday wind-down", "Kar7oon", 6, 12))
        assertNull(StageBLogic.createRoomError("", "Kar7oon", 1, 2))
        assertNotNull(StageBLogic.createRoomError(
            "x".repeat(61), "Kar7oon", 6, 12))
        assertNotNull(StageBLogic.createRoomError(
            "ok", "Kar7oon", 0, 12))
        assertNotNull(StageBLogic.createRoomError(
            "ok", "Kar7oon", 25, 12))
        assertNotNull(StageBLogic.createRoomError(
            "ok", "Kar7oon", 6, 51))
        assertNotNull(StageBLogic.createRoomError(
            "ok", "", 6, 12))
    }

    // --- poll merge + labels ----------------------------------------------------

    private fun msg(id: String, atMs: Long, body: String = id) =
        StageBLogic.RoomMessage(id, "u1", "Kar7oon", body, atMs, false)

    @Test
    fun mergeMessagesDedupesSortsAndCaps() {
        val existing = listOf(msg("m2", 2000), msg("m1", 1000))
        val incoming = listOf(
            msg("m2", 2000, "edited"), msg("m3", 3000))
        val merged = StageBLogic.mergeMessages(existing, incoming)
        assertEquals(listOf("m1", "m2", "m3"), merged.map { it.id })
        // Incoming copy wins for a duplicate id.
        assertEquals("edited", merged[1].body)
        // Re-polling the same page changes nothing.
        assertEquals(merged,
            StageBLogic.mergeMessages(merged, incoming))
        val capped = StageBLogic.mergeMessages(
            (1..10).map { msg("m$it", it * 1000L) }, emptyList(), max = 3)
        assertEquals(listOf("m8", "m9", "m10"), capped.map { it.id })
        assertTrue(StageBLogic.mergeMessages(
            listOf(msg("", 1)), emptyList()).isEmpty())
    }

    @Test
    fun endsInAndLastSeenLabels() {
        val now = 1_000_000_000L
        assertEquals("Ends in 5h 12m", StageBLogic.endsInLabel(
            now + (5 * 60 + 12) * 60_000L, now))
        assertEquals("Ends in 6h", StageBLogic.endsInLabel(
            now + 6 * 3_600_000L, now))
        assertEquals("Ends in 9m", StageBLogic.endsInLabel(
            now + 9 * 60_000L, now))
        assertEquals("Ended — this room has expired",
            StageBLogic.endsInLabel(now - 1, now))
        assertEquals("Ends soon", StageBLogic.endsInLabel(0L, now))
        assertEquals("here now",
            StageBLogic.lastSeenLabel(now - 30_000L, now))
        assertEquals("seen 5m ago",
            StageBLogic.lastSeenLabel(now - 5 * 60_000L, now))
        assertEquals("seen 2h ago",
            StageBLogic.lastSeenLabel(now - 2 * 3_600_000L, now))
        assertEquals("last seen unknown",
            StageBLogic.lastSeenLabel(0L, now))
    }

    // --- error mapping ------------------------------------------------------------

    @Test
    fun olderServerRoomsErrorIsPlain() {
        // Live 2.1.0: bare 404/405, no rooms error code.
        assertTrue(StageBLogic.isOlderServerRoomsError(404, null))
        assertTrue(StageBLogic.isOlderServerRoomsError(405, ""))
        assertFalse(StageBLogic.isOlderServerRoomsError(
            404, "room_not_found"))
        assertFalse(StageBLogic.isOlderServerRoomsError(500, null))
        for (action in StageBLogic.RoomAction.entries) {
            assertEquals(
                StageBLogic.OLDER_SERVER_ROOMS_MESSAGE,
                StageBLogic.roomErrorMessage(action, 404, null))
        }
        assertTrue(StageBLogic.OLDER_SERVER_ROOMS_MESSAGE
            .contains("not live yet"))
    }

    @Test
    fun knownRoomErrorsMapToPlainMessages() {
        fun msg(code: String, http: Int = 400) =
            StageBLogic.roomErrorMessage(
                StageBLogic.RoomAction.JOIN, http, code,
                "raw server text")
        assertTrue(msg("room_not_found", 404).contains("expired"))
        assertEquals("This room is full.", msg("room_full", 409))
        assertTrue(msg("room_kicked", 403).contains("removed"))
        assertEquals("You cannot join this room.",
            msg("room_unavailable", 403))
        assertTrue(msg("invalid_code").contains("isn't valid"))
        assertTrue(msg("invalid_display_name")
            .contains("isn't allowed"))
        assertTrue(StageBLogic.roomErrorMessage(
            StageBLogic.RoomAction.OPEN, 403, "not_member")
            .contains("not in this room"))
        assertTrue(StageBLogic.roomErrorMessage(
            StageBLogic.RoomAction.SEND, 429, null)
            .contains("Slow down"))
        assertTrue(StageBLogic.roomErrorMessage(
            StageBLogic.RoomAction.LIST, 401, null)
            .contains("session expired"))
        // Unknown failure still names the action, never silent.
        val unknown = StageBLogic.roomErrorMessage(
            StageBLogic.RoomAction.SEND, 500, null, null)
        assertTrue(unknown.contains("Message didn't send"))
        assertTrue(unknown.contains("try again"))
    }

    // --- decoy separation -----------------------------------------------------------

    @Test
    fun unlockSurfaceDecisions() {
        // Biometrics always open the real app, never the decoy.
        assertEquals(StageBLogic.UnlockSurface.REAL,
            StageBLogic.decideUnlock(
                realPinMatches = false, decoyPinMatches = true,
                biometric = true))
        assertEquals(StageBLogic.UnlockSurface.REAL,
            StageBLogic.decideUnlock(false, false, biometric = true))
        // PIN routing.
        assertEquals(StageBLogic.UnlockSurface.REAL,
            StageBLogic.decideUnlock(true, false, biometric = false))
        assertEquals(StageBLogic.UnlockSurface.DECOY,
            StageBLogic.decideUnlock(false, true, biometric = false))
        assertEquals(StageBLogic.UnlockSurface.REJECTED,
            StageBLogic.decideUnlock(false, false, biometric = false))
        // Both matching is prevented at setup; if it ever happened,
        // real wins rather than trapping the owner in the decoy.
        assertEquals(StageBLogic.UnlockSurface.REAL,
            StageBLogic.decideUnlock(true, true, biometric = false))
    }

    @Test
    fun decoyAndRealPinSetupRules() {
        // Decoy needs a real PIN first.
        assertTrue(StageBLogic.decoyPinSetupError(
            hasRealPin = false, newPin = "1234",
            matchesRealPin = false)!!.contains("app-lock PIN"))
        // Must be a valid PIN.
        assertNotNull(StageBLogic.decoyPinSetupError(true, "12", false))
        assertNotNull(StageBLogic.decoyPinSetupError(true, "abcd", false))
        // Must differ from the real PIN.
        assertTrue(StageBLogic.decoyPinSetupError(
            true, "1234", matchesRealPin = true)!!
            .contains("must be different"))
        assertNull(StageBLogic.decoyPinSetupError(true, "9876", false))
        // And the real PIN must differ from an existing decoy PIN.
        assertTrue(StageBLogic.realPinSetupError(
            "9876", matchesDecoyPin = true)!!
            .contains("decoy PIN"))
        assertNull(StageBLogic.realPinSetupError("1234", false))
        assertNotNull(StageBLogic.realPinSetupError("1", false))
    }

    @Test
    fun decoyStoreKeysAreDisjointFromRealLock() {
        assertTrue(StageBLogic.decoyKeysDisjointFromReal())
        assertEquals("seshbud_decoy_notes", StageBLogic.DECOY_PREFS)
        assertFalse(StageBLogic.DECOY_PREFS ==
            StageBLogic.REAL_LOCK_PREFS)
        assertTrue(StageBLogic.decoyStoreKeys
            .intersect(StageBLogic.realLockStoreKeys).isEmpty())
        // No decoy key masquerades as a real lock key.
        StageBLogic.decoyStoreKeys.forEach { key ->
            assertTrue(key, key.startsWith("decoy_"))
        }
    }

    @Test
    fun decoyNotesCrudLogic() {
        val a = StageBLogic.DecoyNote("a", "Groceries", "milk", 1000)
        val b = StageBLogic.DecoyNote("b", "", "call the vet", 2000)
        var notes = StageBLogic.upsertDecoyNote(emptyList(), a)
        notes = StageBLogic.upsertDecoyNote(notes, b)
        // Newest first.
        assertEquals(listOf("b", "a"), notes.map { it.id })
        // Edit replaces in place by id and re-sorts.
        notes = StageBLogic.upsertDecoyNote(
            notes, a.copy(body = "milk, eggs", updatedAtMs = 3000))
        assertEquals(listOf("a", "b"), notes.map { it.id })
        assertEquals("milk, eggs", notes[0].body)
        notes = StageBLogic.deleteDecoyNote(notes, "a")
        assertEquals(listOf("b"), notes.map { it.id })
        // Title falls back to the first body line, then Untitled.
        assertEquals("call the vet", b.displayTitle)
        assertEquals("Untitled note",
            StageBLogic.DecoyNote("x", "", "", 0).displayTitle)
        // Validation: empty and oversized notes never save silently.
        assertNotNull(StageBLogic.decoyNoteError("", ""))
        assertNull(StageBLogic.decoyNoteError("t", ""))
        assertNull(StageBLogic.decoyNoteError("", "body"))
        assertNotNull(StageBLogic.decoyNoteError(
            "x".repeat(121), "body"))
        assertNotNull(StageBLogic.decoyNoteError(
            "t", "x".repeat(10_001)))
    }

    @Test
    fun decoyNotesMapRoundTrip() {
        val notes = listOf(
            StageBLogic.DecoyNote("a", "Groceries", "milk\neggs", 1000),
            StageBLogic.DecoyNote("b", "Ideas", "plant more", 2000))
        val restored = StageBLogic.decoyNotesFromMaps(
            StageBLogic.decoyNotesToMaps(notes))
        assertEquals(listOf("b", "a"), restored.map { it.id })
        assertEquals("milk\neggs", restored[1].body)
        // Malformed rows drop instead of crashing the notes surface.
        val messy = StageBLogic.decoyNotesFromMaps(listOf(
            linkedMapOf("title" to "no id"),
            linkedMapOf("id" to "c", "updatedAtMs" to "bogus")))
        assertEquals(listOf("c"), messy.map { it.id })
        assertEquals(0L, messy[0].updatedAtMs)
    }

    // --- discreet / widget labels ------------------------------------------------------

    @Test
    fun discreetAndDecoyHideRealContent() {
        assertFalse(StageBLogic.shouldHideRealContent(
            discreet = false, decoyActive = false))
        assertTrue(StageBLogic.shouldHideRealContent(true, false))
        assertTrue(StageBLogic.shouldHideRealContent(false, true))
        assertTrue(StageBLogic.shouldHideRealContent(true, true))

        val hidden = StageBLogic.discreetLabels(
            hideRealContent = true, seshActive = true)
        assertEquals("Daily Notes", hidden.title)
        assertEquals("＋ Log", hidden.logLabel)
        assertEquals("Open", hidden.openLabel)
        assertEquals("Timer running", hidden.statusLabel)
        val shown = StageBLogic.discreetLabels(
            hideRealContent = false, seshActive = false)
        assertEquals("＋ Log dose", shown.logLabel)
        assertEquals("Sesh", shown.openLabel)
        assertEquals("No active sesh", shown.statusLabel)
    }

    @Test
    fun seshStatusLabelDropsDetailWhenHidden() {
        assertEquals("Timer running", StageBLogic.seshStatusLabel(
            seshActive = true, hideRealContent = true,
            detail = "Gelato · flower"))
        assertEquals("Daily Notes", StageBLogic.seshStatusLabel(
            seshActive = false, hideRealContent = true,
            detail = "Gelato"))
        assertEquals("Sesh in progress · Gelato · flower",
            StageBLogic.seshStatusLabel(
                seshActive = true, hideRealContent = false,
                detail = "Gelato · flower"))
        assertEquals("No active sesh", StageBLogic.seshStatusLabel(
            seshActive = false, hideRealContent = false))
    }

    // --- 2.8.0 chunk 3: widgets / tiles / wear sync -------------------------

    private val wearUuid = "5b8f2c1e-7a4d-4e6f-9c1a-2b3d4e5f6a7b"

    @Test
    fun wearDosePayloadRoundTripsAndPinsWireFormat() {
        val dose = WearSyncLogic.WearDose(
            wearUuid, "edible", "Edible · 10 mg", 10.0, 1_700_000_000_000L)
        val encoded = WearSyncLogic.encodeDosePayload(dose)
        // Exact wire string, pinned identically in the wear module
        // tests so phone/watch cannot drift silently.
        assertEquals(
            "v1|$wearUuid|edible|Edible+%C2%B7+10+mg|10.0|1700000000000",
            encoded)
        assertEquals(dose, WearSyncLogic.decodeDosePayload(encoded))
        val noMg = dose.copy(method = "flower",
            amountLabel = "Smoke · 1 hit", mg = null)
        assertEquals(noMg, WearSyncLogic.decodeDosePayload(
            WearSyncLogic.encodeDosePayload(noMg)))
    }

    @Test
    fun wearDosePayloadRejectsMalformed() {
        assertNull(WearSyncLogic.decodeDosePayload(null))
        assertNull(WearSyncLogic.decodeDosePayload(""))
        assertNull(WearSyncLogic.decodeDosePayload("v2|$wearUuid|vape|Hit||1"))
        assertNull(WearSyncLogic.decodeDosePayload("v1|not-a-uuid|vape|Hit||1"))
        assertNull(WearSyncLogic.decodeDosePayload("v1|$wearUuid|smoke|Hit||1"))
        assertNull(WearSyncLogic.decodeDosePayload("v1|$wearUuid|vape||5.0|1"))
        assertNull(WearSyncLogic.decodeDosePayload("v1|$wearUuid|vape|Hit|-3|1"))
        assertNull(WearSyncLogic.decodeDosePayload("v1|$wearUuid|vape|Hit|5000|1"))
        assertNull(WearSyncLogic.decodeDosePayload("v1|$wearUuid|vape|Hit||0"))
        assertNull(WearSyncLogic.decodeDosePayload("v1|$wearUuid|vape|Hit"))
    }

    @Test
    fun wearPresetsAreValidDoses() {
        assertTrue(WearSyncLogic.DOSE_PRESETS.isNotEmpty())
        WearSyncLogic.DOSE_PRESETS.forEach { preset ->
            assertTrue(preset.method in WearSyncLogic.DOSE_METHODS)
            val dose = WearSyncLogic.WearDose(
                wearUuid, preset.method, preset.amountLabel,
                preset.mg, 1_700_000_000_000L)
            assertEquals(dose, WearSyncLogic.decodeDosePayload(
                WearSyncLogic.encodeDosePayload(dose)))
        }
    }

    @Test
    fun wearQueueDedupesOrdersAndCaps() {
        fun dose(uuid: String, at: Long) = WearSyncLogic.WearDose(
            uuid, "vape", "Vape · 1 hit", null, at)
        val a = dose("5b8f2c1e-7a4d-4e6f-9c1a-2b3d4e5f6a7b", 300L)
        val b = dose("5b8f2c1e-7a4d-4e6f-9c1a-2b3d4e5f6a7c", 100L)
        val aRetry = a.copy(createdAtMs = 999L)
        val merged = WearSyncLogic.mergeWearQueue(
            listOf(a), listOf(b, aRetry))
        // Oldest first (tap order); the retry of a is dropped and
        // the original tap time wins.
        assertEquals(listOf(b, a), merged)
        val capped = WearSyncLogic.mergeWearQueue(
            (1..60).map {
                dose("5b8f2c1e-7a4d-4e6f-9c1a-2b3d4e5f6a" +
                    it.toString().padStart(2, '0'), it.toLong())
            }, emptyList())
        assertEquals(50, capped.size)
        assertEquals(11L, capped.first().createdAtMs)
    }

    @Test
    fun wearAckClearsQueueOnlyWhenQueuedOrDuplicate() {
        val dose = WearSyncLogic.WearDose(
            wearUuid, "flower", "Smoke · 1 hit", null, 100L)
        val queue = listOf(dose)
        assertTrue(WearSyncLogic.applyAck(
            queue, wearUuid, WearSyncLogic.ACK_QUEUED).isEmpty())
        assertTrue(WearSyncLogic.applyAck(
            queue, wearUuid, WearSyncLogic.ACK_DUPLICATE).isEmpty())
        assertEquals(queue, WearSyncLogic.applyAck(
            queue, wearUuid, WearSyncLogic.ACK_NEEDS_SIGNIN))
        assertEquals(queue, WearSyncLogic.applyAck(
            queue, wearUuid, WearSyncLogic.ACK_INVALID))
        // Ack wire format round-trips.
        val ack = WearSyncLogic.encodeAck(
            wearUuid, WearSyncLogic.ACK_QUEUED)
        assertEquals(wearUuid to WearSyncLogic.ACK_QUEUED,
            WearSyncLogic.decodeAck(ack))
        assertNull(WearSyncLogic.decodeAck("nope"))
    }

    @Test
    fun publishableStatusStripsDetailWhenHidden() {
        val shown = WearSyncLogic.publishableStatus(
            active = true, startedAtMs = 1_000L, method = "flower",
            strain = "Gelato", hideRealContent = false, nowMs = 2_000L)
        assertEquals("Flower · Gelato", shown.detail)
        val hidden = WearSyncLogic.publishableStatus(
            active = true, startedAtMs = 1_000L, method = "flower",
            strain = "Gelato", hideRealContent = true, nowMs = 2_000L)
        assertEquals("", hidden.detail)
        assertTrue(hidden.active)
        val idle = WearSyncLogic.publishableStatus(
            active = false, startedAtMs = 1_000L, method = "flower",
            strain = "Gelato", hideRealContent = false, nowMs = 2_000L)
        assertEquals(0L, idle.startedAtMs)
        assertEquals("", idle.detail)
    }

    @Test
    fun elapsedAndComplicationMapping() {
        assertEquals("0m", WearSyncLogic.elapsedLabel(0L, 60_000L))
        assertEquals("12m", WearSyncLogic.elapsedLabel(60_000L, 13 * 60_000L))
        assertEquals("1h", WearSyncLogic.elapsedLabel(60_000L, 61 * 60_000L))
        assertEquals("1h 05m",
            WearSyncLogic.elapsedLabel(60_000L, 66 * 60_000L))
        val active = WearSyncLogic.SeshStatus(
            true, 60_000L, "Flower · Gelato", 2L)
        assertEquals("42m" to "Sesh", WearSyncLogic.complicationText(
            active, hideRealContent = false, nowMs = 43 * 60_000L))
        assertEquals("42m" to "Timer", WearSyncLogic.complicationText(
            active, hideRealContent = true, nowMs = 43 * 60_000L))
        val idle = WearSyncLogic.SeshStatus(false, 0L, "", 2L)
        assertEquals("—" to "No sesh", WearSyncLogic.complicationText(
            idle, hideRealContent = false, nowMs = 3L))
        assertEquals("Notes" to "Daily Notes",
            WearSyncLogic.complicationText(
                idle, hideRealContent = true, nowMs = 3L))
    }

    @Test
    fun tileStateMapping() {
        val on = WearSyncLogic.seshTileState(
            seshActive = true, hideRealContent = false,
            startedAtMs = 60_000L, nowMs = 31 * 60_000L)
        assertEquals(WearSyncLogic.TILE_STATE_ACTIVE, on.state)
        assertEquals(WearSyncLogic.TileTap.END_SESH, on.tap)
        assertTrue(on.subtitle.contains("30m"))
        val off = WearSyncLogic.seshTileState(
            seshActive = false, hideRealContent = false,
            startedAtMs = 0L, nowMs = 1L)
        assertEquals(WearSyncLogic.TILE_STATE_INACTIVE, off.state)
        assertEquals(WearSyncLogic.TileTap.OPEN_SESH, off.tap)
        val hiddenOn = WearSyncLogic.seshTileState(
            seshActive = true, hideRealContent = true,
            startedAtMs = 60_000L, nowMs = 31 * 60_000L)
        assertEquals("Daily Notes", hiddenOn.label)
        assertEquals(WearSyncLogic.TileTap.END_SESH, hiddenOn.tap)
        val ground = WearSyncLogic.groundMeTileState(
            hideRealContent = true)
        assertEquals("Daily Notes", ground.label)
        assertEquals(WearSyncLogic.TileTap.OPEN_GROUND_ME, ground.tap)
        assertEquals("Ground Me",
            WearSyncLogic.groundMeTileState(false).label)
    }

    @Test
    fun burpWidgetLabelIsHonestAboutRunway() {
        val now = 1_700_000_000_000L
        assertEquals("Daily Notes", WearSyncLogic.burpWidgetLabel(
            now, hideRealContent = true, nowMs = now))
        assertTrue(WearSyncLogic.burpWidgetLabel(
            null, hideRealContent = false, nowMs = now)
            .contains("runway lives in the app"))
        assertEquals("🫙 Burp due now", WearSyncLogic.burpWidgetLabel(
            now - 1L, hideRealContent = false, nowMs = now))
        assertEquals("🫙 Burp in 2h 0m", WearSyncLogic.burpWidgetLabel(
            now + 2 * 3_600_000L, hideRealContent = false, nowMs = now))
        assertNull(WearSyncLogic.earliestBurpDueMs(emptyList()))
        assertEquals(5L, WearSyncLogic.earliestBurpDueMs(
            listOf(9L, 0L, 5L)))
    }
}
