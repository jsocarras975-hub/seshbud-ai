package com.seshbud.ai

/**
 * 2.8.0 Stage B decoy PIN + notes.
 *
 * Entering the decoy PIN on the app-lock screen opens [DecoyScreen]:
 * a plain, functional notes app with neutral styling and no SeshBud
 * branding, dose, gallery, toolkit, or notification content. The
 * decoy PIN hash and notes live in their own prefs file
 * ([StageBLogic.DECOY_PREFS]) under keys disjoint from the real
 * lock store, so decoy writes can never touch real lock state.
 *
 * Separation guarantees:
 * - Biometric/device-credential unlock always opens the real app,
 *   never the decoy (see StageBLogic.decideUnlock).
 * - The decoy surface has no biometric path and no route to real
 *   data; exiting it returns to the lock screen, still locked.
 * - A wrong PIN is indistinguishable whether or not a decoy PIN
 *   exists: same error, same persisted cooldown counting.
 * - While the decoy is active (until the next real unlock),
 *   [DecoyStore.isActive] makes notifications and the Quick-Log
 *   widget use generic discreet labels (checked in
 *   V2Notifications alongside discreet mode).
 *
 * Honest limits (also stated in Settings): this hides app content
 * behind a notes surface. It does not encrypt the device, does not
 * hide that the app exists, and cannot unsend notifications that
 * were already delivered.
 */

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.security.SecureRandom
import org.json.JSONArray
import org.json.JSONObject

internal object DecoyStore {

    private fun prefs(context: Context) = context.getSharedPreferences(
        StageBLogic.DECOY_PREFS, Context.MODE_PRIVATE)

    fun hasPin(context: Context): Boolean =
        !prefs(context).getString(StageBLogic.DECOY_PIN_HASH_KEY, null)
            .isNullOrBlank()

    /** Store a salted PBKDF2 hash only. False for an invalid PIN. */
    fun setPin(context: Context, pin: String): Boolean {
        if (!V2Logic.isValidPin(pin)) return false
        val saltBytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val salt = saltBytes.joinToString("") { "%02x".format(it) }
        prefs(context).edit()
            .putString(StageBLogic.DECOY_PIN_SALT_KEY, salt)
            .putString(
                StageBLogic.DECOY_PIN_HASH_KEY,
                V2Logic.hashPin(pin, salt))
            .apply()
        return true
    }

    fun verifyPin(context: Context, pin: String): Boolean {
        val salt = prefs(context)
            .getString(StageBLogic.DECOY_PIN_SALT_KEY, "") ?: ""
        val hash = prefs(context)
            .getString(StageBLogic.DECOY_PIN_HASH_KEY, "") ?: ""
        return hash.isNotBlank() && V2Logic.pinMatches(pin, salt, hash)
    }

    /** Remove the decoy PIN. Notes stay on the device (Settings says so). */
    fun clearPin(context: Context) {
        prefs(context).edit()
            .remove(StageBLogic.DECOY_PIN_SALT_KEY)
            .remove(StageBLogic.DECOY_PIN_HASH_KEY)
            .apply()
    }

    /**
     * True from entering the decoy surface until the next real
     * unlock. Persisted so notification/widget receivers (which may
     * run in a fresh process) still hide real content.
     */
    fun isActive(context: Context): Boolean = try {
        prefs(context).getBoolean(StageBLogic.DECOY_ACTIVE_KEY, false)
    } catch (_: Exception) { false }

    fun setActive(context: Context, active: Boolean) {
        try {
            prefs(context).edit()
                .putBoolean(StageBLogic.DECOY_ACTIVE_KEY, active).apply()
            // Refresh widgets/tiles/watch so labels go generic
            // (or come back) right away, like discreet mode.
            WidgetUpdater.refreshAll(context)
        } catch (_: Exception) { /* flag write above is what matters */ }
    }

    fun notes(context: Context): List<StageBLogic.DecoyNote> = try {
        val raw = prefs(context)
            .getString(StageBLogic.DECOY_NOTES_KEY, null)
            ?: return emptyList()
        val arr = JSONArray(raw)
        val maps = (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.toPlainMap()
        }
        StageBLogic.decoyNotesFromMaps(maps)
    } catch (_: Exception) { emptyList() }

    /** Persist notes; false (never silent) when the write fails. */
    fun saveNotes(
        context: Context, notes: List<StageBLogic.DecoyNote>
    ): Boolean = try {
        val arr = JSONArray()
        StageBLogic.decoyNotesToMaps(notes).forEach { map ->
            arr.put(JSONObject(map.mapValues { (_, v) -> v ?: JSONObject.NULL }))
        }
        prefs(context).edit()
            .putString(StageBLogic.DECOY_NOTES_KEY, arr.toString())
            .commit()
    } catch (_: Exception) { false }
}

// Neutral notes palette: warm cream/amber on dark, deliberately not
// the emerald SeshBud look. No blue/purple anywhere.
private val DecoyBg = Color(0xFF171410)
private val DecoyPanel = Color(0xFF241E16)
private val DecoyBorder = Color(0xFF4A3F2C)
private val DecoyText = Color(0xFFF3EAD8)
private val DecoyMuted = Color(0xFFB8A888)
private val DecoyAccent = Color(0xFFFFC46B)
private val DecoyDanger = Color(0xFFFF9C9C)

/**
 * The decoy surface: a plain notes app. List / add / edit / delete,
 * saved on this device only. No branding, no account, no network.
 * [onExit] returns to the lock screen (still locked) — there is no
 * path from here to real app data.
 */
@Composable
internal fun DecoyScreen(onExit: () -> Unit) {
    val context = LocalContext.current
    var notes by remember { mutableStateOf(DecoyStore.notes(context)) }
    var editing by remember { mutableStateOf<StageBLogic.DecoyNote?>(null) }
    var creating by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var confirmDelete by remember {
        mutableStateOf<StageBLogic.DecoyNote?>(null) }

    fun persist(next: List<StageBLogic.DecoyNote>, okMessage: String) {
        if (DecoyStore.saveNotes(context, next)) {
            notes = next
            status = okMessage
        } else {
            status = "Couldn't save on this device. " +
                "Your previous notes are unchanged."
        }
    }

    BackHandler {
        when {
            editing != null || creating -> {
                editing = null; creating = false
            }
            else -> onExit()
        }
    }

    Scaffold(
        containerColor = DecoyBg,
        bottomBar = {
            Column(Modifier.navigationBarsPadding()) {
                Row(
                    Modifier.fillMaxWidth().padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onExit, modifier = Modifier.weight(1f)
                    ) { Text("Lock", color = DecoyAccent) }
                    Button(
                        onClick = { creating = true; editing = null },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = DecoyAccent,
                            contentColor = Color(0xFF241A08))
                    ) { Text("New note") }
                }
            }
        }
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Notes", color = DecoyText, fontSize = 24.sp,
                fontWeight = FontWeight.Bold)
            Text("Saved on this device.", color = DecoyMuted,
                fontSize = 12.sp)
            if (status.isNotBlank()) {
                Text(status, color = DecoyAccent, fontSize = 12.sp)
            }

            val draft = editing
            if (creating || draft != null) {
                DecoyNoteEditor(
                    editorKey = draft?.id ?: "new",
                    initialTitle = draft?.title ?: "",
                    initialBody = draft?.body ?: "",
                    isNew = creating,
                    onCancel = { creating = false; editing = null },
                    onSave = { title, body ->
                        val error = StageBLogic.decoyNoteError(title, body)
                        if (error != null) {
                            status = error
                        } else {
                            val note = StageBLogic.DecoyNote(
                                id = draft?.id
                                    ?: "n" + System.currentTimeMillis() +
                                        "_" + (0..9999).random(),
                                title = title.trim(),
                                body = body,
                                updatedAtMs = System.currentTimeMillis())
                            persist(
                                StageBLogic.upsertDecoyNote(notes, note),
                                "Note saved.")
                            creating = false; editing = null
                        }
                    }
                )
            } else if (notes.isEmpty()) {
                Surface(
                    color = DecoyPanel, shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, DecoyBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text("No notes yet", color = DecoyText,
                            fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Tap New note to write your first one.",
                            color = DecoyMuted, fontSize = 13.sp)
                    }
                }
            } else {
                notes.forEach { note ->
                    Surface(
                        color = DecoyPanel,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, DecoyBorder),
                        modifier = Modifier.fillMaxWidth()
                            .clickable { editing = note; creating = false }
                    ) {
                        Column(Modifier.padding(14.dp)) {
                            Text(note.displayTitle, color = DecoyText,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                            if (note.body.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(note.body, color = DecoyMuted,
                                    fontSize = 13.sp, maxLines = 3,
                                    overflow = TextOverflow.Ellipsis)
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    decoyNoteDateLabel(note.updatedAtMs),
                                    color = DecoyMuted, fontSize = 11.sp,
                                    modifier = Modifier.weight(1f))
                                TextButton(onClick = {
                                    editing = note; creating = false
                                }) { Text("Edit", color = DecoyAccent) }
                                TextButton(onClick = {
                                    confirmDelete = note
                                }) { Text("Delete", color = DecoyDanger) }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }

    val toDelete = confirmDelete
    if (toDelete != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete this note?") },
            text = {
                Text("\"${toDelete.displayTitle}\" will be deleted " +
                    "from this device. This can't be undone.")
            },
            confirmButton = {
                TextButton(onClick = {
                    persist(
                        StageBLogic.deleteDecoyNote(notes, toDelete.id),
                        "Note deleted.")
                    if (editing?.id == toDelete.id) editing = null
                    confirmDelete = null
                }) { Text("Delete", color = DecoyDanger) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = null }) {
                    Text("Keep note", color = DecoyAccent)
                }
            }
        )
    }
}

@Composable
private fun DecoyNoteEditor(
    editorKey: String,
    initialTitle: String,
    initialBody: String,
    isNew: Boolean,
    onCancel: () -> Unit,
    onSave: (String, String) -> Unit
) {
    var title by remember(editorKey, initialTitle, initialBody, isNew) {
        mutableStateOf(initialTitle) }
    var body by remember(editorKey, initialTitle, initialBody, isNew) {
        mutableStateOf(initialBody) }
    Surface(
        color = DecoyPanel, shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, DecoyBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(if (isNew) "New note" else "Edit note",
                color = DecoyText, fontSize = 16.sp,
                fontWeight = FontWeight.Bold)
            OutlinedTextField(
                title, { title = it.take(200) },
                Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("Title") })
            OutlinedTextField(
                body, { body = it },
                Modifier.fillMaxWidth().height(180.dp),
                label = { Text("Note") })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onCancel, modifier = Modifier.weight(1f)
                ) { Text("Cancel", color = DecoyAccent) }
                Button(
                    onClick = { onSave(title, body) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = DecoyAccent,
                        contentColor = Color(0xFF241A08))
                ) { Text("Save note") }
            }
        }
    }
}

private fun decoyNoteDateLabel(updatedAtMs: Long): String {
    if (updatedAtMs <= 0L) return ""
    val format = java.text.SimpleDateFormat(
        "MMM d, h:mm a", java.util.Locale.US)
    return format.format(java.util.Date(updatedAtMs))
}

/**
 * Settings block (behind real auth, inside the Privacy section):
 * set/change/remove the decoy PIN with honest limits copy.
 * [hasRealPin] is the live app-lock PIN state from Settings.
 */
@Composable
internal fun StageBDecoySettingsSection(
    accent: Color,
    scale: Float,
    hasRealPin: Boolean
) {
    val context = LocalContext.current
    // Keyed on hasRealPin: removing the real PIN also removes the
    // decoy PIN (Settings), and this must re-read when it returns.
    var hasDecoyPin by remember(hasRealPin) {
        mutableStateOf(DecoyStore.hasPin(context)) }
    var decoyDraft by remember { mutableStateOf("") }
    var decoyStatus by remember { mutableStateOf("") }
    var confirmRemove by remember { mutableStateOf(false) }

    HorizontalDivider(color = GlassBorder)
    Text("Decoy PIN & notes", color = ConceptText,
        fontSize = (14f * scale).sp, fontWeight = FontWeight.Bold)
    Text(
        "A second PIN for the lock screen. Your real PIN (or " +
            "biometrics) opens SeshBud as usual; the decoy PIN opens " +
            "a plain notes app instead — no doses, journal, stash, " +
            "gallery, or chats. Exiting the notes returns to the " +
            "lock screen, still locked. While the notes are open, " +
            "notifications and widgets use generic \"Daily Notes\" " +
            "labels.",
        color = ConceptMuted, fontSize = (11f * scale).sp)
    Text(
        "Honest limits: this hides app content behind a notes " +
            "surface. It does not encrypt your phone, does not hide " +
            "that the app exists, and cannot unsend notifications " +
            "already delivered. Anyone with your real PIN or your " +
            "fingerprint/face still gets the real app.",
        color = ConceptMuted, fontSize = (11f * scale).sp)
    if (!hasRealPin) {
        Text(
            "Set your app-lock PIN above first — the decoy PIN is a " +
                "second PIN for the same lock screen. Turn App lock " +
                "on too, or neither PIN is ever asked for.",
            color = Color(0xFFFFC46B), fontSize = (11f * scale).sp,
            fontWeight = FontWeight.Bold)
    } else {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                decoyDraft,
                { decoyDraft = it.filter { c -> c.isDigit() }.take(8) },
                Modifier.weight(1f), singleLine = true,
                label = {
                    Text(if (hasDecoyPin) "Change decoy PIN (4–8 digits)"
                        else "Set decoy PIN (4–8 digits)")
                },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.NumberPassword))
            Spacer(Modifier.width(2.dp))
            Button(
                enabled = V2Logic.isValidPin(decoyDraft),
                onClick = {
                    val error = StageBLogic.decoyPinSetupError(
                        hasRealPin = true,
                        newPin = decoyDraft,
                        matchesRealPin =
                            AppLockStore.verifyPin(context, decoyDraft))
                    when {
                        error != null -> decoyStatus = error
                        DecoyStore.setPin(context, decoyDraft) -> {
                            hasDecoyPin = true
                            decoyDraft = ""
                            decoyStatus = "Decoy PIN saved (stored " +
                                "hashed, on this device only). Try it " +
                                "from the lock screen."
                        }
                        else -> decoyStatus =
                            "Couldn't save the decoy PIN. Try again."
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = accent,
                    contentColor = Color(0xFF07130B))
            ) { Text("Save decoy PIN") }
        }
        if (hasDecoyPin) {
            OutlinedButton(onClick = { confirmRemove = true }) {
                Text("Remove decoy PIN", color = Color(0xFFFF9C9C))
            }
        }
    }
    if (decoyStatus.isNotBlank()) {
        Text(decoyStatus, color = accent, fontSize = (11f * scale).sp)
    }
    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Remove decoy PIN?") },
            text = {
                Text("The lock screen will stop accepting the decoy " +
                    "PIN. Your decoy notes stay on this device and " +
                    "come back if you set a decoy PIN again.")
            },
            confirmButton = {
                TextButton(onClick = {
                    DecoyStore.clearPin(context)
                    hasDecoyPin = false
                    decoyDraft = ""
                    confirmRemove = false
                    decoyStatus = "Decoy PIN removed. Notes kept " +
                        "on this device."
                }) { Text("Remove", color = Color(0xFFFF9C9C)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmRemove = false }) {
                    Text("Keep it", color = accent)
                }
            }
        )
    }
}
