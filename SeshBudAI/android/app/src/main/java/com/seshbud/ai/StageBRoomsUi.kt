package com.seshbud.ai

/**
 * 2.8.0 Stage B Rooms UI: ephemeral, code-joined group rooms.
 *
 * Entry: main menu -> Rooms (ToolkitLogic.mainMenu "rooms" ->
 * goTab("Rooms") -> showRooms in MainActivity).
 *
 * Privacy contract shown in the UI and kept by the code: only what
 * you post in a room is shared there. Doses, journal, and stash are
 * never auto-shared — this screen sends only title, the display
 * name you pick for rooms, and message bodies you type. Rooms
 * auto-delete at expiry; the room view polls every pollAfterMs
 * (5s) while open and stops on leave/background.
 *
 * Against the live older backend (2.1.0, no rooms routes) every
 * action degrades to one plain message (StageBLogic
 * .OLDER_SERVER_ROOMS_MESSAGE) instead of a raw failure.
 * Palette: emerald/gold/cream/amber/red only, text labels, no
 * blue/purple emoji.
 */

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

private fun roomFailure(
    action: StageBLogic.RoomAction, e: Exception
): String = when (e) {
    is ApiHttpException -> StageBLogic.roomErrorMessage(
        action, e.httpCode, e.errorCode, e.message)
    is SessionExpiredException -> e.message
        ?: "Your session expired. Sign in again, then retry."
    else -> StageBLogic.roomErrorMessage(action, 0, null, null)
}

@Composable
internal fun RoomsScreen(
    token: String?,
    api: WpApi,
    accent: Color,
    accountScope: String,
    defaultDisplayName: String,
    onBack: () -> Unit,
    bottomBar: @Composable () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var rooms by remember { mutableStateOf(listOf<StageBLogic.RoomSummary>()) }
    var listLoaded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    // Display name for rooms only, persisted account-scoped.
    var displayName by remember(accountScope) {
        mutableStateOf(
            AccountScopeStore.scopedString(
                context, "rooms_display_name", accountScope)
                ?.takeIf { it.isNotBlank() }
                ?: defaultDisplayName)
    }
    fun rememberDisplayName(name: String) {
        val clean = name.trim()
        if (clean.isNotBlank() && accountScope.isNotBlank()) {
            AccountScopeStore.putScopedString(
                context, "rooms_display_name", accountScope, clean)
        }
    }

    var createTitle by remember { mutableStateOf("") }
    var ttlHours by remember { mutableStateOf(6) }
    var maxMembers by remember { mutableStateOf(12) }
    var joinCode by remember { mutableStateOf("") }

    // Open-room state.
    var detail by remember { mutableStateOf<StageBLogic.RoomDetail?>(null) }
    var messages by remember {
        mutableStateOf(listOf<StageBLogic.RoomMessage>()) }
    var cursor by remember { mutableStateOf<String?>(null) }
    var draft by remember { mutableStateOf("") }
    var blockedIds by remember { mutableStateOf(setOf<String>()) }
    var confirmLeave by remember { mutableStateOf(false) }
    var confirmClose by remember { mutableStateOf(false) }
    var memberAction by remember {
        mutableStateOf<Pair<String, StageBLogic.RoomMember>?>(null) }
    var reportTarget by remember {
        mutableStateOf<StageBLogic.RoomMember?>(null) }
    var reportRoomOpen by remember { mutableStateOf(false) }
    var reportReason by remember { mutableStateOf("") }

    fun openDetail(next: StageBLogic.RoomDetail, message: String) {
        detail = next
        messages = next.messages
        cursor = next.nextCursor
        blockedIds = emptySet()
        draft = ""
        nowMs = System.currentTimeMillis()
        error = ""
        status = message
    }

    fun closeToList(message: String) {
        detail = null
        messages = emptyList()
        cursor = null
        draft = ""
        status = message
    }

    fun refreshList(showStatus: Boolean = false) {
        scope.launch {
            busy = true
            try {
                val result = StageBLogic.parseRoomList(
                    api("/v1/rooms", null, token, "GET").toPlainMap())
                rooms = result.rooms
                listLoaded = true
                nowMs = System.currentTimeMillis()
                error = ""
                if (showStatus) {
                    status = if (rooms.isEmpty())
                        "No rooms yet — create one or join with a code."
                    else "Rooms updated."
                }
            } catch (e: Exception) {
                listLoaded = true
                error = roomFailure(StageBLogic.RoomAction.LIST, e)
            }
            busy = false
        }
    }

    LaunchedEffect(token) { refreshList() }

    // Poll only while a room is open AND the app is in foreground.
    var resumed by remember { mutableStateOf(true) }
    DisposableEffect(context) {
        val owner = context as? androidx.lifecycle.LifecycleOwner
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            resumed = event == androidx.lifecycle.Lifecycle.Event.ON_RESUME ||
                event == androidx.lifecycle.Lifecycle.Event.ON_START
            if (event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE ||
                event == androidx.lifecycle.Lifecycle.Event.ON_STOP) {
                resumed = false
            }
        }
        owner?.lifecycle?.addObserver(observer)
        onDispose { owner?.lifecycle?.removeObserver(observer) }
    }
    val openRoomId = detail?.room?.id
    LaunchedEffect(openRoomId, resumed) {
        val roomId = openRoomId ?: return@LaunchedEffect
        if (!resumed) return@LaunchedEffect
        while (true) {
            delay(StageBLogic.pollDelayMs(detail?.pollAfterMs ?: 5_000L))
            if (detail?.room?.id != roomId) break
            try {
                val since = cursor
                val path = if (since.isNullOrBlank())
                    "/v1/rooms/$roomId"
                else "/v1/rooms/$roomId?since=" +
                    java.net.URLEncoder.encode(since, "UTF-8")
                val next = StageBLogic.parseRoomDetail(
                    api(path, null, token, "GET").toPlainMap())
                if (next == null) {
                    error = "The room update couldn't be read. " +
                        "Still showing the last good copy; retrying."
                } else if (detail?.room?.id == roomId) {
                    detail = next
                    messages = StageBLogic.mergeMessages(
                        messages, next.messages)
                    if (!next.nextCursor.isNullOrBlank()) {
                        cursor = next.nextCursor
                    }
                    nowMs = System.currentTimeMillis()
                    if (error.startsWith("The room update") ||
                        error.startsWith("Couldn't refresh")) {
                        error = ""
                    }
                }
            } catch (e: Exception) {
                val http = e as? ApiHttpException
                if (http != null && (http.errorCode == "not_member" ||
                        http.errorCode == "room_not_found")) {
                    closeToList(roomFailure(
                        StageBLogic.RoomAction.OPEN, e))
                    refreshList()
                    break
                }
                // Transient: keep the room open and say so plainly.
                error = "Couldn't refresh the room — retrying in " +
                    "a few seconds. " +
                    roomFailure(StageBLogic.RoomAction.OPEN, e)
            }
        }
    }

    Scaffold(
        containerColor = Color.Transparent,
        bottomBar = {
            Column(Modifier.navigationBarsPadding()) { bottomBar() }
        }
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = {
                    if (detail != null) {
                        closeToList("")
                        refreshList()
                    } else onBack()
                }) { Text("Back", color = accent) }
                Spacer(Modifier.width(4.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        detail?.room?.title ?: "Rooms",
                        color = ConceptText, fontSize = 20.sp,
                        fontWeight = FontWeight.Black, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                    Text(
                        if (detail == null)
                            "Ephemeral group sesh rooms, joined by code."
                        else "Updates every few seconds while open.",
                        color = ConceptMuted, fontSize = 12.sp)
                }
            }
            if (status.isNotBlank()) {
                Text(status, color = accent, fontSize = 13.sp)
            }
            if (error.isNotBlank()) {
                Text(error, color = Color(0xFFFF9C9C), fontSize = 13.sp)
            }

            val open = detail
            if (open == null) {
                RoomsRulesCard(accent)

                RoomSectionCard("Your display name", accent) {
                    Text(
                        "The only name other members see. Pick " +
                            "something you're fine sharing in a room.",
                        color = ConceptMuted, fontSize = 12.sp)
                    OutlinedTextField(
                        displayName, { displayName = it.take(48) },
                        Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("Display name for rooms") })
                }

                RoomSectionCard("Create a room", accent) {
                    OutlinedTextField(
                        createTitle, { createTitle = it.take(80) },
                        Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("Room title (optional)") },
                        placeholder = { Text("Sesh room") })
                    Text("Room lasts", color = ConceptMuted,
                        fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(1, 3, 6, 12, 24).forEach { hours ->
                            FilterChip(
                                selected = ttlHours == hours,
                                onClick = { ttlHours = hours },
                                label = { Text("${hours}h") })
                        }
                    }
                    Text("People it holds", color = ConceptMuted,
                        fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(4, 8, 12, 25, 50).forEach { count ->
                            FilterChip(
                                selected = maxMembers == count,
                                onClick = { maxMembers = count },
                                label = { Text("$count") })
                        }
                    }
                    Button(
                        enabled = !busy,
                        onClick = {
                            val invalid = StageBLogic.createRoomError(
                                createTitle, displayName,
                                ttlHours, maxMembers)
                            if (invalid != null) {
                                error = invalid
                            } else {
                                busy = true; error = ""
                                scope.launch {
                                    try {
                                        val body = JSONObject()
                                            .put("displayName",
                                                displayName.trim())
                                            .put("ttlHours", ttlHours)
                                            .put("maxMembers", maxMembers)
                                        if (createTitle.isNotBlank()) {
                                            body.put("title",
                                                createTitle.trim())
                                        }
                                        val created =
                                            StageBLogic.parseRoomDetail(
                                                api("/v1/rooms", body,
                                                    token, "POST")
                                                    .toPlainMap())
                                        if (created == null) {
                                            error = "The room was " +
                                                "created but its reply " +
                                                "couldn't be read. " +
                                                "Refresh your rooms " +
                                                "below to open it."
                                            refreshList()
                                        } else {
                                            rememberDisplayName(displayName)
                                            openDetail(created,
                                                "Room created. Share " +
                                                    "code " +
                                                    created.room.code +
                                                    " to invite people.")
                                        }
                                    } catch (e: Exception) {
                                        error = roomFailure(
                                            StageBLogic.RoomAction.CREATE,
                                            e)
                                    }
                                    busy = false
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = accent,
                            contentColor = Color(0xFF07130B))
                    ) { Text(if (busy) "Working…" else "Create room") }
                }

                RoomSectionCard("Join with a code", accent) {
                    OutlinedTextField(
                        joinCode, { joinCode = it.take(16) },
                        Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("Room code") },
                        placeholder = { Text("e.g. K7M2PX") })
                    Button(
                        enabled = !busy,
                        onClick = {
                            val invalid = StageBLogic.roomCodeError(joinCode)
                                ?: StageBLogic.displayNameError(displayName)
                            if (invalid != null) {
                                error = invalid
                            } else {
                                busy = true; error = ""
                                scope.launch {
                                    try {
                                        val joined =
                                            StageBLogic.parseRoomDetail(
                                                api("/v1/rooms/join",
                                                    JSONObject()
                                                        .put("code",
                                                            StageBLogic
                                                                .normalizeRoomCode(joinCode))
                                                        .put("displayName",
                                                            displayName.trim()),
                                                    token, "POST")
                                                    .toPlainMap())
                                        if (joined == null) {
                                            error = "You joined, but " +
                                                "the room reply " +
                                                "couldn't be read. " +
                                                "Refresh your rooms " +
                                                "below to open it."
                                            refreshList()
                                        } else {
                                            rememberDisplayName(displayName)
                                            joinCode = ""
                                            openDetail(joined,
                                                "You're in. Say hi.")
                                        }
                                    } catch (e: Exception) {
                                        error = roomFailure(
                                            StageBLogic.RoomAction.JOIN, e)
                                    }
                                    busy = false
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = GlassPanel,
                            contentColor = accent)
                    ) { Text("Join room") }
                }

                RoomSectionCard("Your rooms", accent) {
                    OutlinedButton(
                        enabled = !busy,
                        onClick = { refreshList(showStatus = true) }
                    ) { Text("Refresh rooms", color = accent) }
                    when {
                        !listLoaded ->
                            Text("Loading your rooms…",
                                color = ConceptMuted, fontSize = 13.sp)
                        rooms.isEmpty() ->
                            Text("No rooms yet. Create one above, " +
                                "or join with a code a host shared.",
                                color = ConceptMuted, fontSize = 13.sp)
                        else -> rooms.forEach { room ->
                            Surface(
                                color = GlassPanel,
                                shape = RoundedCornerShape(16.dp),
                                border = BorderStroke(1.dp, GlassBorder),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    Modifier.padding(14.dp),
                                    verticalArrangement =
                                        Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(room.title, color = ConceptText,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis)
                                    Text(
                                        "Code ${room.code} · " +
                                            StageBLogic.memberCountLabel(room) +
                                            " · " +
                                            StageBLogic.endsInLabel(
                                                room.expiresAtMs, nowMs) +
                                            if (room.isHost) " · you're host"
                                            else "",
                                        color = ConceptMuted, fontSize = 12.sp)
                                    Button(
                                        enabled = !busy,
                                        onClick = {
                                            busy = true; error = ""
                                            scope.launch {
                                                try {
                                                    val opened =
                                                        StageBLogic
                                                            .parseRoomDetail(
                                                                api("/v1/rooms/${room.id}",
                                                                    null, token,
                                                                    "GET")
                                                                    .toPlainMap())
                                                    if (opened == null) {
                                                        error = "That " +
                                                            "room reply " +
                                                            "couldn't be " +
                                                            "read. Try " +
                                                            "refreshing."
                                                    } else {
                                                        openDetail(opened, "")
                                                    }
                                                } catch (e: Exception) {
                                                    error = roomFailure(
                                                        StageBLogic
                                                            .RoomAction.OPEN,
                                                        e)
                                                }
                                                busy = false
                                            }
                                        },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = accent,
                                            contentColor =
                                                Color(0xFF07130B))
                                    ) { Text("Open room") }
                                }
                            }
                        }
                    }
                }
            } else {
                RoomDetailContent(
                    detail = open,
                    messages = messages.filterNot {
                        it.userId in blockedIds },
                    draft = draft,
                    onDraft = { draft = it },
                    busy = busy,
                    nowMs = nowMs,
                    accent = accent,
                    onCopyCode = {
                        val clipboard = context.getSystemService(
                            Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        if (clipboard == null) {
                            error = "Couldn't copy the code on this " +
                                "device — it is ${open.room.code}."
                        } else {
                            clipboard.setPrimaryClip(
                                ClipData.newPlainText(
                                    "Room code", open.room.code))
                            status = "Code ${open.room.code} copied."
                            error = ""
                        }
                    },
                    onShareCode = {
                        try {
                            val share = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT,
                                    "Join my SeshBud room " +
                                        "\"${open.room.title}\" with " +
                                        "code ${open.room.code}. " +
                                        StageBLogic.endsInLabel(
                                            open.room.expiresAtMs,
                                            System.currentTimeMillis()) +
                                        ". Adults 21+ only.")
                            }
                            context.startActivity(
                                Intent.createChooser(
                                    share, "Share room code"))
                        } catch (e: Exception) {
                            error = "Couldn't open sharing — the " +
                                "code is ${open.room.code}."
                        }
                    },
                    onSend = {
                        val invalid = StageBLogic.roomMessageError(draft)
                        if (invalid != null) {
                            error = invalid
                        } else {
                            val body = draft.trim()
                            busy = true; error = ""
                            scope.launch {
                                try {
                                    val reply = api(
                                        "/v1/rooms/${open.room.id}/messages",
                                        JSONObject().put("body", body),
                                        token, "POST").toPlainMap()
                                    val sent = (reply["message"] as?
                                        Map<*, *>)?.let { raw ->
                                        @Suppress("UNCHECKED_CAST")
                                        StageBLogic.parseRoomMessage(
                                            raw as Map<String, Any?>)
                                    }
                                    if (sent != null) {
                                        messages = StageBLogic
                                            .mergeMessages(
                                                messages, listOf(sent))
                                    }
                                    val nextCursor =
                                        (reply["nextCursor"] as? String)
                                            ?.takeIf { it.isNotBlank() }
                                    if (nextCursor != null) {
                                        cursor = nextCursor
                                    }
                                    draft = ""
                                    status = "Message sent."
                                } catch (e: Exception) {
                                    // Draft stays put — nothing is lost.
                                    error = roomFailure(
                                        StageBLogic.RoomAction.SEND, e)
                                }
                                busy = false
                            }
                        }
                    },
                    onMemberAction = { action, member ->
                        memberAction = action to member
                    },
                    onReportMember = { member ->
                        reportTarget = member
                        reportReason = ""
                    },
                    onReportRoom = {
                        reportRoomOpen = true
                        reportReason = ""
                    },
                    onLeave = { confirmLeave = true },
                    onClose = { confirmClose = true }
                )
            }
            Spacer(Modifier.height(8.dp))
        }
    }

    // --- confirm / report dialogs -------------------------------------------

    val open = detail
    if (confirmLeave && open != null) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text(if (open.room.isHost) "Close this room?"
                else "Leave this room?") },
            text = {
                Text(if (open.room.isHost)
                    "You're the host, so leaving closes the room " +
                        "for everyone and deletes its messages."
                else "You'll stop seeing this room. You can rejoin " +
                    "with the code while it is still open, unless " +
                    "the host removed or blocked you.")
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    confirmLeave = false
                    busy = true; error = ""
                    scope.launch {
                        try {
                            val reply = api(
                                "/v1/rooms/${open.room.id}/leave",
                                JSONObject(), token, "POST")
                            val message = reply.optString("message")
                                .takeIf { it.isNotBlank() }
                                ?: if (reply.optBoolean("closed"))
                                    "Room closed for everyone."
                                else "You left the room."
                            closeToList(message)
                            refreshList()
                        } catch (e: Exception) {
                            error = roomFailure(
                                StageBLogic.RoomAction.LEAVE, e)
                        }
                        busy = false
                    }
                }) {
                    Text(if (open.room.isHost) "Close room" else "Leave",
                        color = Color(0xFFFF9C9C))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmLeave = false }) {
                    Text("Stay", color = accent)
                }
            }
        )
    }
    if (confirmClose && open != null) {
        AlertDialog(
            onDismissRequest = { confirmClose = false },
            title = { Text("Close this room for everyone?") },
            text = {
                Text("The room and its messages are deleted now, " +
                    "for every member. This can't be undone.")
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    confirmClose = false
                    busy = true; error = ""
                    scope.launch {
                        try {
                            val reply = api(
                                "/v1/rooms/${open.room.id}",
                                null, token, "DELETE")
                            val message = reply.optString("message")
                                .takeIf { it.isNotBlank() }
                                ?: "Room closed for everyone."
                            closeToList(message)
                            refreshList()
                        } catch (e: Exception) {
                            error = roomFailure(
                                StageBLogic.RoomAction.CLOSE, e)
                        }
                        busy = false
                    }
                }) { Text("Close room", color = Color(0xFFFF9C9C)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClose = false }) {
                    Text("Keep open", color = accent)
                }
            }
        )
    }
    val pendingMemberAction = memberAction
    if (pendingMemberAction != null && open != null) {
        val (action, member) = pendingMemberAction
        val isKick = action == "kick"
        AlertDialog(
            onDismissRequest = { memberAction = null },
            title = {
                Text(if (isKick) "Remove ${member.displayName}?"
                    else "Block ${member.displayName}?")
            },
            text = {
                Text(if (isKick)
                    "They are removed from this room and cannot " +
                        "rejoin it."
                else "You will not see their messages, and they " +
                        "cannot join rooms you host.")
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    memberAction = null
                    busy = true; error = ""
                    scope.launch {
                        try {
                            val reply = api(
                                "/v1/rooms/${open.room.id}/$action",
                                JSONObject().put("userId", member.userId),
                                token, "POST")
                            status = reply.optString("message")
                                .takeIf { it.isNotBlank() }
                                ?: if (isKick)
                                    "Member removed from the room."
                                else "Blocked."
                            if (isKick) {
                                detail = open.copy(
                                    members = open.members.filterNot {
                                        it.userId == member.userId },
                                    room = open.room.copy(
                                        memberCount = (open.room
                                            .memberCount - 1)
                                            .coerceAtLeast(0)))
                            } else {
                                blockedIds = blockedIds + member.userId
                            }
                        } catch (e: Exception) {
                            error = roomFailure(
                                if (isKick) StageBLogic.RoomAction.KICK
                                else StageBLogic.RoomAction.BLOCK, e)
                        }
                        busy = false
                    }
                }) {
                    Text(if (isKick) "Remove" else "Block",
                        color = Color(0xFFFF9C9C))
                }
            },
            dismissButton = {
                TextButton(onClick = { memberAction = null }) {
                    Text("Cancel", color = accent)
                }
            }
        )
    }
    val reportingMember = reportTarget
    if ((reportingMember != null || reportRoomOpen) && open != null) {
        AlertDialog(
            onDismissRequest = {
                reportTarget = null; reportRoomOpen = false
            },
            title = {
                Text(if (reportingMember != null)
                    "Report ${reportingMember.displayName}?"
                else "Report this room?")
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Tell us what happened. The report goes to " +
                            "SeshBud moderation; the room keeps " +
                            "running unless a host closes it.",
                        fontSize = 13.sp)
                    OutlinedTextField(
                        reportReason, { reportReason = it.take(300) },
                        Modifier.fillMaxWidth(),
                        label = { Text("Reason (optional)") })
                }
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    val target = reportingMember
                    reportTarget = null; reportRoomOpen = false
                    busy = true; error = ""
                    scope.launch {
                        try {
                            val body = JSONObject()
                            if (target != null) {
                                body.put("userId", target.userId)
                            }
                            if (reportReason.isNotBlank()) {
                                body.put("reason", reportReason.trim())
                            }
                            val reply = api(
                                "/v1/rooms/${open.room.id}/report",
                                body, token, "POST")
                            status = reply.optString("message")
                                .takeIf { it.isNotBlank() }
                                ?: "Report sent — thanks for flagging it."
                            reportReason = ""
                        } catch (e: Exception) {
                            error = roomFailure(
                                StageBLogic.RoomAction.REPORT, e)
                        }
                        busy = false
                    }
                }) { Text("Send report", color = accent) }
            },
            dismissButton = {
                TextButton(onClick = {
                    reportTarget = null; reportRoomOpen = false
                }) { Text("Cancel", color = accent) }
            }
        )
    }
}

@Composable
private fun RoomSectionCard(
    title: String, accent: Color,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit
) {
    Surface(
        color = GlassPanel, shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, GlassBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(title, color = accent, fontSize = 15.sp,
                fontWeight = FontWeight.Black)
            content()
        }
    }
}

@Composable
private fun RoomsRulesCard(accent: Color) {
    RoomSectionCard("Rooms, plainly", accent) {
        Text(
            "Adults 21+ only. Be decent: no harassment, no spam, " +
                "no selling, no sharing anyone's private info. " +
                "Hosts can remove people; anyone can block and " +
                "report.",
            color = ConceptText, fontSize = 13.sp)
        Text(
            "Only what you post here is shared. Your doses, " +
                "journal, and stash are never auto-shared with a " +
                "room — members see your chosen display name and " +
                "the messages you type, nothing else.",
            color = ConceptMuted, fontSize = 12.sp)
        Text(
            "Rooms auto-delete at expiry, messages and all. " +
                "While a room is open it updates every few " +
                "seconds; there are no push notifications for rooms.",
            color = ConceptMuted, fontSize = 12.sp)
    }
}

@Composable
private fun RoomDetailContent(
    detail: StageBLogic.RoomDetail,
    messages: List<StageBLogic.RoomMessage>,
    draft: String,
    onDraft: (String) -> Unit,
    busy: Boolean,
    nowMs: Long,
    accent: Color,
    onCopyCode: () -> Unit,
    onShareCode: () -> Unit,
    onSend: () -> Unit,
    onMemberAction: (String, StageBLogic.RoomMember) -> Unit,
    onReportMember: (StageBLogic.RoomMember) -> Unit,
    onReportRoom: () -> Unit,
    onLeave: () -> Unit,
    onClose: () -> Unit
) {
    val room = detail.room
    RoomSectionCard("Invite", accent) {
        Text("Code ${room.code}", color = ConceptText, fontSize = 20.sp,
            fontWeight = FontWeight.Black)
        Text(
            StageBLogic.endsInLabel(room.expiresAtMs, nowMs) +
                " · " + StageBLogic.memberCountLabel(room) +
                if (room.isHost) " · you're host" else "",
            color = ConceptMuted, fontSize = 12.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onCopyCode,
                modifier = Modifier.weight(1f)) {
                Text("Copy code", color = accent)
            }
            OutlinedButton(onClick = onShareCode,
                modifier = Modifier.weight(1f)) {
                Text("Share code", color = accent)
            }
        }
        Text(
            "Anyone with the code can join until the room fills " +
                "or expires — share it like a house key. Adults " +
                "21+ only; only what you post here is shared, " +
                "and the room auto-deletes at expiry.",
            color = ConceptMuted, fontSize = 11.sp)
    }

    RoomSectionCard("Members", accent) {
        if (detail.members.isEmpty()) {
            Text("Member list is still loading — it refreshes " +
                "every few seconds.",
                color = ConceptMuted, fontSize = 12.sp)
        }
        detail.members.forEach { member ->
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    member.displayName +
                        if (member.isSelf) " (you)" else "" +
                        if (member.isHost) " · host" else "",
                    color = ConceptText, fontSize = 14.sp,
                    fontWeight = FontWeight.Bold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
                Text(
                    StageBLogic.lastSeenLabel(member.lastSeenAtMs, nowMs),
                    color = ConceptMuted, fontSize = 11.sp)
                if (!member.isSelf) {
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (room.isHost) {
                            TextButton(enabled = !busy, onClick = {
                                onMemberAction("kick", member)
                            }) {
                                Text("Remove",
                                    color = Color(0xFFFF9C9C),
                                    fontSize = 12.sp)
                            }
                        }
                        TextButton(enabled = !busy, onClick = {
                            onMemberAction("block", member)
                        }) {
                            Text("Block", color = Color(0xFFFFC46B),
                                fontSize = 12.sp)
                        }
                        TextButton(enabled = !busy, onClick = {
                            onReportMember(member)
                        }) {
                            Text("Report", color = accent, fontSize = 12.sp)
                        }
                    }
                }
            }
            HorizontalDivider(color = GlassBorder)
        }
    }

    RoomSectionCard("Messages", accent) {
        if (messages.isEmpty()) {
            Text("No messages yet. Say hi — what is everyone " +
                "seshing tonight?",
                color = ConceptMuted, fontSize = 13.sp)
        }
        messages.forEach { message ->
            Surface(
                color = if (message.isSelf)
                    accent.copy(alpha = 0.18f) else GlassPanel,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, GlassBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(10.dp)) {
                    Text(
                        message.displayName +
                            if (message.isSelf) " (you)" else "" +
                            " · " + roomMessageTimeLabel(
                                message.createdAtMs),
                        color = accent, fontSize = 11.sp,
                        fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(2.dp))
                    Text(message.body, color = ConceptText,
                        fontSize = 14.sp)
                }
            }
        }
        OutlinedTextField(
            draft, { onDraft(it.take(600)) },
            Modifier.fillMaxWidth(),
            label = { Text("Message (500 characters max)") },
            placeholder = { Text("Keep it kind, keep it 21+.") })
        Text("${draft.trim().length}/500", color = ConceptMuted,
            fontSize = 11.sp)
        Button(
            enabled = !busy && draft.isNotBlank(),
            onClick = onSend,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(
                containerColor = accent,
                contentColor = Color(0xFF07130B))
        ) { Text(if (busy) "Working…" else "Send message") }
    }

    RoomSectionCard("Room actions", accent) {
        OutlinedButton(enabled = !busy, onClick = onReportRoom,
            modifier = Modifier.fillMaxWidth()) {
            Text("Report room", color = accent)
        }
        OutlinedButton(enabled = !busy, onClick = onLeave,
            modifier = Modifier.fillMaxWidth()) {
            Text(if (room.isHost) "Leave (closes the room)"
                else "Leave room", color = Color(0xFFFF9C9C))
        }
        if (room.isHost) {
            OutlinedButton(enabled = !busy, onClick = onClose,
                modifier = Modifier.fillMaxWidth()) {
                Text("Close room for everyone",
                    color = Color(0xFFFF9C9C))
            }
        }
    }
}

private fun roomMessageTimeLabel(createdAtMs: Long): String {
    if (createdAtMs <= 0L) return ""
    val format = java.text.SimpleDateFormat(
        "h:mm a", java.util.Locale.US)
    return format.format(java.util.Date(createdAtMs))
}
