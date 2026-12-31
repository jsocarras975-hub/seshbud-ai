package com.seshbud.ai

/**
 * 2.8.0 Stage B pure logic: ephemeral Rooms parsing/validation/
 * polling merge, decoy-PIN surface decisions, and discreet widget/
 * tile labels shared with the next chunk.
 *
 * Everything here is map/string based and JVM-unit-testable (the
 * Android org.json stub cannot run in local unit tests), matching
 * the StageA/Wave2/Wave3/Hotfix241 pattern. Production code converts
 * JSONObject -> plain map via [toPlainMap] before calling in, and
 * builds request bodies from plain maps via [toJsonObject].
 *
 * Rooms privacy rule baked into the shapes: a room payload carries
 * only what members explicitly post (title, chosen display name,
 * message bodies) — never email, dose, health, journal, or stash
 * data. The parsers below read only those fields, so even a server
 * that sent more could not surface it in the Rooms UI.
 */

internal object StageBLogic {

    // --- room shapes --------------------------------------------------------

    data class RoomSummary(
        val id: String,
        val code: String,
        val title: String,
        val hostUserId: String,
        /** "host" or "member" (the signed-in user's role). */
        val role: String,
        val maxMembers: Int,
        val memberCount: Int,
        val createdAtMs: Long,
        val expiresAtMs: Long,
        val pollAfterMs: Long
    ) {
        val isHost: Boolean get() = role == "host"
    }

    data class RoomMember(
        val userId: String,
        val displayName: String,
        val role: String,
        val joinedAtMs: Long,
        val lastSeenAtMs: Long,
        val isSelf: Boolean
    ) {
        val isHost: Boolean get() = role == "host"
    }

    data class RoomMessage(
        val id: String,
        val userId: String,
        val displayName: String,
        val body: String,
        val createdAtMs: Long,
        val isSelf: Boolean
    )

    data class RoomDetail(
        val room: RoomSummary,
        val members: List<RoomMember>,
        val messages: List<RoomMessage>,
        /** Cursor for the next poll (?since=); null = no messages yet. */
        val nextCursor: String?,
        val pollAfterMs: Long
    )

    data class RoomListResult(
        val rooms: List<RoomSummary>,
        val pollAfterMs: Long
    )

    const val DEFAULT_POLL_AFTER_MS = 5_000L
    const val MAX_MESSAGE_CHARS = 500
    const val MAX_DISPLAY_NAME_CHARS = 32
    const val MAX_ROOM_TITLE_CHARS = 60

    /** ISO-8601 instant -> epoch ms; 0 when blank/unparseable. */
    fun parseIsoMs(iso: String?): Long = try {
        if (iso.isNullOrBlank()) 0L
        else java.time.Instant.parse(iso.trim()).toEpochMilli()
    } catch (_: Exception) { 0L }

    private fun Map<String, Any?>.str(key: String): String =
        (this[key] as? String)?.trim().orEmpty()

    private fun Map<String, Any?>.intOr(key: String, fallback: Int): Int =
        when (val v = this[key]) {
            is Number -> v.toInt()
            is String -> v.toIntOrNull() ?: fallback
            else -> fallback
        }

    private fun Map<String, Any?>.longOr(key: String, fallback: Long): Long =
        when (val v = this[key]) {
            is Number -> v.toLong()
            is String -> v.toLongOrNull() ?: fallback
            else -> fallback
        }

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.mapOrNull(key: String): Map<String, Any?>? =
        this[key] as? Map<String, Any?>

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.mapList(key: String): List<Map<String, Any?>> =
        (this[key] as? List<*>)?.filterIsInstance<Map<String, Any?>>()
            ?: emptyList()

    /** Clamp a server poll hint to something sane for a phone. */
    fun pollDelayMs(serverPollAfterMs: Long): Long =
        if (serverPollAfterMs <= 0L) DEFAULT_POLL_AFTER_MS
        else serverPollAfterMs.coerceIn(2_000L, 30_000L)

    fun parseRoomSummary(map: Map<String, Any?>?): RoomSummary? {
        if (map == null) return null
        val id = map.str("id")
        if (id.isBlank()) return null
        return RoomSummary(
            id = id,
            code = normalizeRoomCode(map.str("code")),
            title = map.str("title").ifBlank { "Sesh room" },
            hostUserId = map.str("hostUserId"),
            role = map.str("role").lowercase()
                .ifBlank { "member" },
            maxMembers = map.intOr("maxMembers", 12).coerceIn(2, 50),
            memberCount = map.intOr("memberCount", 0).coerceAtLeast(0),
            createdAtMs = parseIsoMs(map.str("createdAt")),
            expiresAtMs = parseIsoMs(map.str("expiresAt")),
            pollAfterMs = pollDelayMs(
                map.longOr("pollAfterMs", DEFAULT_POLL_AFTER_MS))
        )
    }

    fun parseRoomMember(map: Map<String, Any?>): RoomMember? {
        val userId = map.str("userId")
        if (userId.isBlank()) return null
        return RoomMember(
            userId = userId,
            displayName = map.str("displayName").ifBlank { "Member" },
            role = map.str("role").lowercase().ifBlank { "member" },
            joinedAtMs = parseIsoMs(map.str("joinedAt")),
            lastSeenAtMs = parseIsoMs(map.str("lastSeenAt")),
            isSelf = map["isSelf"] == true
        )
    }

    fun parseRoomMessage(map: Map<String, Any?>): RoomMessage? {
        val id = map.str("id")
        if (id.isBlank()) return null
        return RoomMessage(
            id = id,
            userId = map.str("userId"),
            displayName = map.str("displayName").ifBlank { "Member" },
            body = (map["body"] as? String).orEmpty(),
            createdAtMs = parseIsoMs(map.str("createdAt")),
            isSelf = map["isSelf"] == true
        )
    }

    /** Detail shape from create/join/open/poll. Null when unusable. */
    fun parseRoomDetail(map: Map<String, Any?>?): RoomDetail? {
        if (map == null) return null
        val room = parseRoomSummary(map.mapOrNull("room")) ?: return null
        val poll = pollDelayMs(
            map.longOr("pollAfterMs", room.pollAfterMs))
        return RoomDetail(
            room = room.copy(pollAfterMs = poll),
            members = map.mapList("members")
                .mapNotNull { parseRoomMember(it) },
            messages = mergeMessages(
                emptyList(),
                map.mapList("messages")
                    .mapNotNull { parseRoomMessage(it) }),
            nextCursor = map.str("nextCursor").takeIf { it.isNotBlank() },
            pollAfterMs = poll
        )
    }

    /** GET /v1/rooms shape. Tolerates a missing/odd payload as empty. */
    fun parseRoomList(map: Map<String, Any?>?): RoomListResult {
        if (map == null) return RoomListResult(emptyList(), DEFAULT_POLL_AFTER_MS)
        return RoomListResult(
            rooms = map.mapList("rooms")
                .mapNotNull { parseRoomSummary(it) }
                .sortedBy { it.expiresAtMs },
            pollAfterMs = pollDelayMs(
                map.longOr("pollAfterMs", DEFAULT_POLL_AFTER_MS))
        )
    }

    // --- codes + input validation ------------------------------------------

    /**
     * Room codes are case-insensitive and ignore spaces/hyphens; the
     * alphabet excludes lookalikes 0/O/1/I/L (see room-join fixture).
     */
    fun normalizeRoomCode(raw: String): String =
        raw.uppercase().filter { it.isLetterOrDigit() }

    private val roomCodeAlphabet =
        ('A'..'Z').filter { it !in setOf('I', 'L', 'O') }.toSet() +
            ('2'..'9').toSet()

    fun isValidRoomCode(raw: String): Boolean {
        val code = normalizeRoomCode(raw)
        return code.length in 4..10 && code.all { it in roomCodeAlphabet }
    }

    /** Plain error for a join code, or null when it can be sent. */
    fun roomCodeError(raw: String): String? = when {
        normalizeRoomCode(raw).isBlank() ->
            "Enter the room code your host shared."
        !isValidRoomCode(raw) ->
            "That code doesn't look right — codes are letters and " +
                "numbers, no 0, O, 1, I or L. Check it and try again."
        else -> null
    }

    /** Plain error for a chosen display name, or null when usable. */
    fun displayNameError(raw: String): String? {
        val name = raw.trim()
        return when {
            name.isBlank() ->
                "Pick a display name for rooms — it's the only name " +
                    "other members see."
            name.length > MAX_DISPLAY_NAME_CHARS ->
                "Display name is too long — keep it to " +
                    "$MAX_DISPLAY_NAME_CHARS characters or less."
            else -> null
        }
    }

    /** Plain error for a room message, or null when it can be sent. */
    fun roomMessageError(raw: String): String? {
        val body = raw.trim()
        return when {
            body.isBlank() -> "Write a message first."
            body.length > MAX_MESSAGE_CHARS ->
                "Messages are capped at $MAX_MESSAGE_CHARS characters " +
                    "— this one is ${body.length}."
            else -> null
        }
    }

    /** Plain error for create-room inputs, or null when sendable. */
    fun createRoomError(
        title: String, displayName: String, ttlHours: Int, maxMembers: Int
    ): String? = when {
        displayNameError(displayName) != null -> displayNameError(displayName)
        title.trim().length > MAX_ROOM_TITLE_CHARS ->
            "Room title is too long — keep it to " +
                "$MAX_ROOM_TITLE_CHARS characters or less."
        ttlHours !in 1..24 -> "Rooms last 1 to 24 hours."
        maxMembers !in 2..50 -> "Rooms hold 2 to 50 people."
        else -> null
    }

    // --- polling merge --------------------------------------------------------

    /**
     * Merge a poll page into what is already shown: dedupe by id
     * (incoming copy wins, so an edited isSelf/displayName refreshes),
     * oldest first, capped to the newest [max] so a long room cannot
     * grow the list without bound.
     */
    fun mergeMessages(
        existing: List<RoomMessage>,
        incoming: List<RoomMessage>,
        max: Int = 300
    ): List<RoomMessage> {
        val byId = LinkedHashMap<String, RoomMessage>()
        (existing + incoming).forEach { msg ->
            if (msg.id.isNotBlank()) byId[msg.id] = msg
        }
        return byId.values
            .sortedWith(compareBy({ it.createdAtMs }, { it.id }))
            .takeLast(max.coerceAtLeast(1))
    }

    /** "Ends in 5h 12m" / "Ends in 9m" / "Ended" for a room expiry. */
    fun endsInLabel(expiresAtMs: Long, nowMs: Long): String {
        if (expiresAtMs <= 0L) return "Ends soon"
        val leftMs = expiresAtMs - nowMs
        if (leftMs <= 0L) return "Ended — this room has expired"
        val totalMinutes = (leftMs + 59_999L) / 60_000L
        return when {
            totalMinutes < 1L -> "Ends in under a minute"
            totalMinutes < 60L ->
                "Ends in ${totalMinutes}m"
            else -> {
                val hours = totalMinutes / 60L
                val minutes = totalMinutes % 60L
                if (minutes == 0L) "Ends in ${hours}h"
                else "Ends in ${hours}h ${minutes}m"
            }
        }
    }

    /** Member presence line from lastSeenAt (poll updates it). */
    fun lastSeenLabel(lastSeenAtMs: Long, nowMs: Long): String {
        if (lastSeenAtMs <= 0L) return "last seen unknown"
        val agoMs = (nowMs - lastSeenAtMs).coerceAtLeast(0L)
        return when {
            agoMs < 90_000L -> "here now"
            agoMs < 3_600_000L -> "seen ${agoMs / 60_000L}m ago"
            agoMs < 86_400_000L -> "seen ${agoMs / 3_600_000L}h ago"
            else -> "seen a while ago"
        }
    }

    fun memberCountLabel(summary: RoomSummary): String =
        "${summary.memberCount} of ${summary.maxMembers} in"

    // --- error mapping ---------------------------------------------------------

    enum class RoomAction {
        LIST, CREATE, JOIN, OPEN, SEND, LEAVE, CLOSE, KICK, BLOCK, REPORT
    }

    const val OLDER_SERVER_ROOMS_MESSAGE =
        "Rooms need the updated server — not live yet. " +
            "Everything else in SeshBud still works."

    /**
     * True when a failure looks like the live older backend (2.1.0)
     * not knowing the rooms routes at all: a bare 404/405 with no
     * rooms error code. A real rooms 404 always carries a code
     * (room_not_found), so it is never mistaken for the old server.
     */
    fun isOlderServerRoomsError(httpCode: Int, errorCode: String?): Boolean =
        (httpCode == 404 || httpCode == 405) &&
            errorCode.isNullOrBlank()

    /**
     * Plain, specific message for any rooms failure. Never returns a
     * raw server string for a known code, and never fails silently:
     * unknown failures still name the action that did not happen.
     */
    fun roomErrorMessage(
        action: RoomAction,
        httpCode: Int,
        errorCode: String?,
        serverMessage: String? = null
    ): String {
        if (isOlderServerRoomsError(httpCode, errorCode)) {
            return OLDER_SERVER_ROOMS_MESSAGE
        }
        return when (errorCode) {
            "room_not_found" ->
                "Room not found — it may have expired or been closed."
            "room_full" -> "This room is full."
            "room_kicked" ->
                "You were removed from this room and cannot rejoin it."
            "room_unavailable" -> "You cannot join this room."
            "invalid_code" ->
                "That room code isn't valid. Check it and try again."
            "invalid_display_name" ->
                "That display name isn't allowed — pick another one."
            "not_member" ->
                "You're not in this room anymore — it may have " +
                    "expired, closed, or you were removed."
            else -> when {
                httpCode == 401 ->
                    "Your session expired. Sign in again, then retry."
                httpCode == 429 ->
                    "Slow down a touch — too many room requests. " +
                        "Wait a few seconds and try again."
                httpCode == 403 && action == RoomAction.OPEN ->
                    "You're not in this room anymore — it may have " +
                        "expired, closed, or you were removed."
                else -> {
                    val what = when (action) {
                        RoomAction.LIST -> "Couldn't load your rooms"
                        RoomAction.CREATE -> "Couldn't create the room"
                        RoomAction.JOIN -> "Couldn't join that room"
                        RoomAction.OPEN -> "Couldn't open the room"
                        RoomAction.SEND -> "Message didn't send"
                        RoomAction.LEAVE -> "Couldn't leave the room"
                        RoomAction.CLOSE -> "Couldn't close the room"
                        RoomAction.KICK -> "Couldn't remove that member"
                        RoomAction.BLOCK -> "Couldn't block that member"
                        RoomAction.REPORT -> "Report didn't send"
                    }
                    val detail = serverMessage?.trim()
                        ?.takeIf { it.isNotBlank() }
                    if (detail != null) "$what: $detail"
                    else "$what. Check your connection and try again."
                }
            }
        }
    }

    // --- decoy PIN / notes -------------------------------------------------------

    /**
     * Store separation contract. The decoy PIN hash and notes live in
     * their own prefs file under their own keys; the real lock hash
     * lives in [REAL_LOCK_PREFS]. The two key sets must stay disjoint
     * so no decoy write can ever touch real lock state (and the
     * reverse), which [decoyKeysDisjointFromReal] pins in tests.
     */
    const val DECOY_PREFS = "seshbud_decoy_notes"
    const val REAL_LOCK_PREFS = "seshbud_lock_v2"
    const val DECOY_PIN_SALT_KEY = "decoy_pin_salt"
    const val DECOY_PIN_HASH_KEY = "decoy_pin_hash"
    const val DECOY_NOTES_KEY = "decoy_notes_json"
    const val DECOY_ACTIVE_KEY = "decoy_active"
    val decoyStoreKeys: Set<String> = setOf(
        DECOY_PIN_SALT_KEY, DECOY_PIN_HASH_KEY,
        DECOY_NOTES_KEY, DECOY_ACTIVE_KEY)
    val realLockStoreKeys: Set<String> = setOf(
        "pin_salt", "pin_hash", "pin_fail_count", "pin_lockout_until_ms")

    fun decoyKeysDisjointFromReal(): Boolean =
        DECOY_PREFS != REAL_LOCK_PREFS &&
            decoyStoreKeys.intersect(realLockStoreKeys).isEmpty()

    enum class UnlockSurface { REAL, DECOY, REJECTED }

    /**
     * Which surface a lock-screen attempt opens.
     *
     * - Biometrics/device credential ALWAYS open the real app, never
     *   the decoy, whatever PIN state exists.
     * - A PIN matching the real hash opens the real app; a PIN
     *   matching only the decoy hash opens the decoy notes surface.
     *   Setup enforces the two PINs differ, so both matching should
     *   be impossible; if it ever happened, real wins.
     * - Anything else is rejected and counts toward the same
     *   cooldown as a wrong real PIN, so probing cannot tell whether
     *   a decoy PIN exists.
     */
    fun decideUnlock(
        realPinMatches: Boolean,
        decoyPinMatches: Boolean,
        biometric: Boolean
    ): UnlockSurface = when {
        biometric -> UnlockSurface.REAL
        realPinMatches -> UnlockSurface.REAL
        decoyPinMatches -> UnlockSurface.DECOY
        else -> UnlockSurface.REJECTED
    }

    /**
     * Plain error when setting/changing the decoy PIN, or null when
     * it can be saved. The real app-lock PIN must exist first (the
     * decoy only makes sense behind a real lock), and the decoy PIN
     * must differ from the real one.
     */
    fun decoyPinSetupError(
        hasRealPin: Boolean,
        newPin: String,
        matchesRealPin: Boolean
    ): String? = when {
        !hasRealPin ->
            "Set your app-lock PIN above first — the decoy PIN is a " +
                "second PIN for the same lock screen."
        !V2Logic.isValidPin(newPin) -> "PIN must be 4–8 digits."
        matchesRealPin ->
            "That is your real PIN. The decoy PIN must be different, " +
                "or it would just open the real app."
        else -> null
    }

    /** Plain error when setting/changing the REAL PIN vs the decoy. */
    fun realPinSetupError(
        newPin: String,
        matchesDecoyPin: Boolean
    ): String? = when {
        !V2Logic.isValidPin(newPin) -> "PIN must be 4–8 digits."
        matchesDecoyPin ->
            "That is your decoy PIN. Your real PIN must be different " +
                "— change the decoy PIN first, or pick another real PIN."
        else -> null
    }

    data class DecoyNote(
        val id: String,
        val title: String,
        val body: String,
        val updatedAtMs: Long
    ) {
        val displayTitle: String
            get() = title.trim().ifBlank {
                body.trim().lineSequence().firstOrNull()
                    ?.take(60)?.ifBlank { "Untitled note" }
                    ?: "Untitled note"
            }
    }

    const val MAX_DECOY_NOTE_TITLE_CHARS = 120
    const val MAX_DECOY_NOTE_BODY_CHARS = 10_000
    const val MAX_DECOY_NOTES = 200

    /** Plain error for a decoy note, or null when it can be saved. */
    fun decoyNoteError(title: String, body: String): String? = when {
        title.isBlank() && body.isBlank() ->
            "Write something first — an empty note won't save."
        title.trim().length > MAX_DECOY_NOTE_TITLE_CHARS ->
            "Title is too long — keep it to " +
                "$MAX_DECOY_NOTE_TITLE_CHARS characters or less."
        body.length > MAX_DECOY_NOTE_BODY_CHARS ->
            "Note is too long — keep it to " +
                "$MAX_DECOY_NOTE_BODY_CHARS characters or less."
        else -> null
    }

    /** Newest first; stable for equal timestamps. */
    fun sortDecoyNotes(notes: List<DecoyNote>): List<DecoyNote> =
        notes.filter { it.id.isNotBlank() }
            .sortedWith(
                compareByDescending<DecoyNote> { it.updatedAtMs }
                    .thenBy { it.id })
            .take(MAX_DECOY_NOTES)

    /** Insert or replace by id, newest first, capped. */
    fun upsertDecoyNote(
        notes: List<DecoyNote>, note: DecoyNote
    ): List<DecoyNote> =
        sortDecoyNotes(notes.filterNot { it.id == note.id } + note)

    fun deleteDecoyNote(
        notes: List<DecoyNote>, id: String
    ): List<DecoyNote> = sortDecoyNotes(notes.filterNot { it.id == id })

    /** Notes -> plain maps for the store (no org.json on this path). */
    fun decoyNotesToMaps(notes: List<DecoyNote>): List<Map<String, Any?>> =
        sortDecoyNotes(notes).map { note ->
            linkedMapOf<String, Any?>(
                "id" to note.id,
                "title" to note.title,
                "body" to note.body,
                "updatedAtMs" to note.updatedAtMs)
        }

    /** Plain maps -> notes; malformed rows are dropped, never crash. */
    fun decoyNotesFromMaps(raw: List<Map<String, Any?>>): List<DecoyNote> =
        sortDecoyNotes(raw.mapNotNull { map ->
            val id = map.str("id")
            if (id.isBlank()) null
            else DecoyNote(
                id = id,
                title = (map["title"] as? String).orEmpty(),
                body = (map["body"] as? String).orEmpty(),
                updatedAtMs = map.longOr("updatedAtMs", 0L))
        })

    // --- discreet / widget / tile labels (shared with next chunk) ---------------

    /**
     * Real content must be hidden when discreet mode is on OR the
     * decoy surface is (or was last) active. The decoy flag stays set
     * from entering the decoy until a real unlock, so notifications
     * and widgets stay generic while the phone is in decoy hands.
     */
    fun shouldHideRealContent(discreet: Boolean, decoyActive: Boolean): Boolean =
        discreet || decoyActive

    data class DiscreetLabels(
        val title: String,
        val logLabel: String,
        val openLabel: String,
        val statusLabel: String
    )

    /** Widget/tile labels; hidden mode reveals nothing about SeshBud. */
    fun discreetLabels(hideRealContent: Boolean, seshActive: Boolean): DiscreetLabels =
        if (hideRealContent) DiscreetLabels(
            title = "Daily Notes",
            logLabel = "＋ Log",
            openLabel = "Open",
            statusLabel = if (seshActive) "Timer running" else "Daily Notes"
        ) else DiscreetLabels(
            title = "🌿 SeshBud",
            logLabel = "＋ Log dose",
            openLabel = "Sesh",
            statusLabel = if (seshActive) "Sesh in progress" else "No active sesh"
        )

    /**
     * One-line sesh status for widgets/tiles. In hidden mode the
     * strain/method detail is dropped entirely, never abbreviated.
     */
    fun seshStatusLabel(
        seshActive: Boolean,
        hideRealContent: Boolean,
        detail: String = ""
    ): String = when {
        hideRealContent && seshActive -> "Timer running"
        hideRealContent -> "Daily Notes"
        seshActive && detail.isNotBlank() -> "Sesh in progress · $detail"
        seshActive -> "Sesh in progress"
        else -> "No active sesh"
    }
}
