package com.seshbud.ai

/**
 * 2.0.0 feature UI: inline action confirmation chips, label scanner,
 * Sweet Spot insights, edible guardrail card, biometric/PIN lock screen.
 * Cannabisy palette only (leaf/gold/amber), no blue/purple.
 */

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.fragment.app.FragmentActivity
import java.io.File
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

// --- proposed actions ---------------------------------------------------------

/** Parse an `actions` array (chat / stream-done / propose) tolerantly. */
internal fun parseProposedActions(container: JSONObject?): List<ProposedAction> =
    Hotfix241.parseProposedActionsMap(container?.toPlainMap())

/** Local edible guardrail action when the backend proposed nothing. */
internal fun localEdibleAction(userText: String, waitMinutes: Int): ProposedAction? {
    val guardrail = V2Logic.edibleGuardrail(userText, waitMinutes = waitMinutes)
    if (!guardrail.warn) return null
    return ProposedAction(
        id = "local-edible-timer",
        type = "edible_timer",
        label = "🍬 Start ${guardrail.suggestedWaitMinutes}m edible wait timer",
        payloadJson = JSONObject()
            .put("minutes", guardrail.suggestedWaitMinutes)
            .put("warning", guardrail.message).toString(),
        requiresConfirmation = true)
}

/**
 * Confirmation chips under an assistant reply. Confirm executes via the
 * callback (POST /v1/actions/execute, or locally for the edible timer);
 * Dismiss removes the chip. Edible actions carry the guardrail warning.
 */
@Composable
internal fun ActionChips(
    actions: List<ProposedAction>,
    accent: Color,
    states: Map<String, String>,
    onConfirm: (ProposedAction) -> Unit,
    onDismiss: (ProposedAction) -> Unit
) {
    val visible = actions.filter { states[it.id] != "dismissed" }
    if (visible.isEmpty()) return
    Column(
        Modifier.fillMaxWidth(0.88f).widthIn(max = 560.dp).padding(top = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        visible.forEach { action ->
            val state = states[action.id] ?: ""
            val warning = try {
                JSONObject(action.payloadJson).optString("warning", "")
            } catch (_: Exception) { "" }
            Surface(
                color = GlassPanel, shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp,
                    if (V2Logic.isEdibleAction(action)) ConceptGold.copy(alpha = 0.75f)
                    else accent.copy(alpha = 0.55f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(action.label, color = ConceptText, fontSize = 13.sp,
                        fontWeight = FontWeight.Bold)
                    if (warning.isNotBlank()) {
                        Text(warning, color = ConceptGold, fontSize = 11.sp)
                    } else if (V2Logic.isEdibleAction(action)) {
                        Text("🍬 Edibles peak slow — give it time before taking more.",
                            color = ConceptGold, fontSize = 11.sp)
                    }
                    when (state) {
                        "done" -> Text("✓ Done", color = accent, fontSize = 12.sp,
                            fontWeight = FontWeight.Bold)
                        "busy" -> Text("Working…", color = ConceptMuted, fontSize = 12.sp)
                        else -> {
                            if (state.startsWith("error:")) {
                                Text(state.removePrefix("error:"),
                                    color = Color(0xFFD89A8A), fontSize = 11.sp)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Button(
                                    onClick = { onConfirm(action) },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = accent,
                                        contentColor = Color(0xFF141A15)),
                                    contentPadding = PaddingValues(
                                        horizontal = 14.dp, vertical = 6.dp)
                                ) { Text("Confirm", fontSize = 12.sp) }
                                OutlinedButton(
                                    onClick = { onDismiss(action) },
                                    contentPadding = PaddingValues(
                                        horizontal = 14.dp, vertical = 6.dp)
                                ) { Text("Dismiss", color = ConceptMuted, fontSize = 12.sp) }
                            }
                        }
                    }
                }
            }
        }
    }
}

// --- edible guardrail card ------------------------------------------------------

/** Shown on the Sesh screen while an edible wait window is still running. */
@Composable
internal fun EdibleGuardrailCard(
    lastEdibleAtMs: Long?, waitMinutes: Int, accent: Color,
    onStartTimer: (Int) -> Unit
) {
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(lastEdibleAtMs) {
        while (true) {
            nowMs = System.currentTimeMillis()
            kotlinx.coroutines.delay(30_000)
        }
    }
    val left = V2Logic.edibleWaitLeftMinutes(lastEdibleAtMs, nowMs, waitMinutes)
        ?: return
    Surface(
        color = GlassPanel, shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, ConceptGold.copy(alpha = 0.75f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("🍬 Edible guardrail", color = ConceptGold, fontWeight = FontWeight.Bold)
            Text("Your last edible may not have peaked yet — about ${left}m left in " +
                "the ${waitMinutes}m wait. Hold off on more until it lands.",
                color = ConceptText, fontSize = 13.sp)
            OutlinedButton(onClick = { onStartTimer(left.toInt().coerceAtLeast(1)) }) {
                Text("⏰ Notify me in ${left}m", color = accent, fontSize = 12.sp)
            }
        }
    }
}

// --- Sweet Spot insights ----------------------------------------------------------

@Composable
internal fun SweetSpotCard(token: String?, api: WpApi, accent: Color) {
    var headline by remember { mutableStateOf("") }
    var detail by remember { mutableStateOf("") }
    var recommendations by remember { mutableStateOf(listOf<String>()) }
    var loaded by remember { mutableStateOf(false) }
    LaunchedEffect(token) {
        try {
            val r = api("/v1/insights/sweet-spot", null, token, "GET")
            val idealMg = if (r.has("idealDoseMg") && !r.isNull("idealDoseMg"))
                r.optDouble("idealDoseMg").takeIf { !it.isNaN() } else null
            val idealG = if (r.has("idealAmountGrams") && !r.isNull("idealAmountGrams"))
                r.optDouble("idealAmountGrams").takeIf { !it.isNaN() } else null
            val timing = r.optJSONObject("bestTiming")
            val hourBucket = timing?.optString("hourBucket", "")?.takeIf { it.isNotBlank() && it != "null" }
            val topStrainObj = r.optJSONArray("topStrains")?.optJSONObject(0)
            val topStrain = topStrainObj?.optString("strain", "")?.takeIf { it.isNotBlank() && it != "null" }
            val insightsArr = r.optJSONArray("insights") ?: JSONArray()
            val insights = (0 until insightsArr.length())
                .mapNotNull { i -> insightsArr.optString(i, "").takeIf { it.isNotBlank() && it != "null" } }

            val headParts = mutableListOf<String>()
            idealMg?.let { headParts += "${trimNum(it)}mg edible" }
            idealG?.let { headParts += "${trimNum(it)}g typical" }
            topStrain?.let { headParts += it }
            hourBucket?.let { headParts += it }
            headline = when {
                headParts.isNotEmpty() -> headParts.joinToString(" · ")
                insights.isNotEmpty() -> insights.first()
                else -> "Log a few doses, check-ins, and strain ratings to reveal your sweet spot."
            }

            val bits = mutableListOf<String>()
            r.optJSONObject("sampleCounts")?.let { sc ->
                val d = sc.optInt("doses", 0)
                val c = sc.optInt("checkins", 0)
                val s = sc.optInt("strainLogs", 0)
                if (d > 0 || c > 0 || s > 0) bits += "$d doses · $c check-ins · $s logs"
            }
            r.optJSONObject("stashRunway")?.let { sr ->
                val totalG = sr.optDouble("totalGrams", 0.0)
                val daysLeft = if (sr.has("estimatedDaysLeft") && !sr.isNull("estimatedDaysLeft"))
                    sr.optInt("estimatedDaysLeft") else null
                if (totalG > 0.0) bits += V2Logic.runwayLabel(totalG, daysLeft)
            }
            r.optJSONObject("wellnessAverages")?.let { wa ->
                val days = wa.optInt("days", 0)
                if (days >= 1 && !wa.isNull("mood") && !wa.isNull("sleep")) {
                    bits += "30d avg: mood ${trimNum(wa.optDouble("mood"))}/5 · sleep ${trimNum(wa.optDouble("sleep"))}/5"
                }
            }
            r.optJSONObject("weeklySpend")?.let { ws ->
                if (!ws.isNull("estimated")) {
                    bits += Hotfix241.valueConsumedLabel(ws.optDouble("estimated"))
                }
            }
            detail = bits.joinToString(" · ")
            recommendations = (if (headParts.isNotEmpty()) insights else insights.drop(1)).take(5)
        } catch (_: Exception) {
            headline = "Sweet Spot insights will appear once you've logged a few seshes."
        }
        loaded = true
    }
    WpCard {
        Text("🎯 Your Sweet Spot", color = ConceptText, fontWeight = FontWeight.Bold)
        if (!loaded) {
            Text("Crunching your sesh + check-in history…",
                color = ConceptMuted, fontSize = 12.sp)
        } else {
            Text(headline, color = accent, fontSize = 14.sp,
                fontWeight = FontWeight.Bold)
            if (detail.isNotBlank()) Text(detail, color = ConceptMuted, fontSize = 11.sp)
            recommendations.forEach { rec ->
                Text("• $rec", color = ConceptText, fontSize = 12.sp)
            }
            Text("Estimate from your own logs — not medical advice.",
                color = ConceptMuted, fontSize = 10.sp)
        }
    }
}

// --- label scanner ------------------------------------------------------------------

// 2.4.1: ScanDraft + envelope parsing live in Hotfix241 (the backend
// returns {extraction:{...}, manualEntry:false}).
private typealias ScanDraft = Hotfix241.ScanDraft

/**
 * Pick or take a photo of a product label, send it to POST /v1/scan/label,
 * review/edit the extracted fields, then save to stash or journal.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LabelScannerSheet(
    token: String?, api: WpApi, accent: Color,
    onDismiss: () -> Unit, onStatus: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf<ScanDraft?>(null) }
    var cameraUriStr by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }

    fun sendScan(base64: String) {
        busy = true; status = "Reading the label… 🔎"
        scope.launch {
            try {
                val result = api("/v1/scan/label", JSONObject()
                    .put("imageData", base64).put("imageMime", "image/jpeg"),
                    token, "POST")
                val parse = Hotfix241.scanDraftFromMap(result.toPlainMap())
                draft = parse.draft
                status = Hotfix241.scanStatus(parse)
            } catch (e: Exception) {
                status = e.message ?: "Couldn't read that label. Try a clearer photo."
                // Still let the user type it in manually.
                if (draft == null) draft = ScanDraft()
            }
            busy = false
        }
    }

    fun processUri(uri: Uri, failMsg: String) {
        busy = true; status = "Preparing photo…"
        scope.launch {
            val base64Result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                try {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    context.contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, bounds)
                    } ?: throw IllegalStateException(failMsg)
                    var sample = 1
                    val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
                    while (maxDim / sample > 2560) sample *= 2
                    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                    val bitmap = context.contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, opts)
                    } ?: throw IllegalStateException("That image couldn't be opened.")
                    val ratio = minOf(1.0, 1280.0 / maxOf(bitmap.width, bitmap.height))
                    val resized = if (ratio < 1.0) Bitmap.createScaledBitmap(
                        bitmap, (bitmap.width * ratio).toInt().coerceAtLeast(1),
                        (bitmap.height * ratio).toInt().coerceAtLeast(1), true) else bitmap
                    val output = java.io.ByteArrayOutputStream()
                    resized.compress(Bitmap.CompressFormat.JPEG, 85, output)
                    if (resized !== bitmap) resized.recycle()
                    bitmap.recycle()
                    Result.success(Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP))
                } catch (e: Exception) {
                    Result.failure(e)
                }
            }
            base64Result.onSuccess { sendScan(it) }
                .onFailure { busy = false; status = it.message ?: failMsg }
        }
    }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) processUri(uri, "Couldn't read that image.")
    }
    val camera = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()) { success ->
        val uri = cameraUriStr?.let { Uri.parse(it) }
        if (success && uri != null) processUri(uri, "Couldn't read the photo.")
    }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = SheetColor,
        contentColor = ConceptText) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)
                .navigationBarsPadding().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("📷 Scan a label or COA", color = ConceptText, fontSize = 18.sp,
                fontWeight = FontWeight.Black)
            Text("Snap a dispensary label and SeshBud fills in strain, THC/CBD, " +
                "terpenes and price. Or use the COA section below with a " +
                "lab link / pasted lab text. You confirm before anything saves.",
                color = ConceptMuted, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !busy, onClick = {
                    try {
                        val shareDir = File(context.cacheDir, "share").apply { mkdirs() }
                        val file = File(shareDir,
                            "label_scan_${System.currentTimeMillis()}.jpg")
                        val uri = FileProvider.getUriForFile(
                            context, context.packageName + ".fileprovider", file)
                        cameraUriStr = uri.toString()
                        camera.launch(uri)
                    } catch (e: Exception) {
                        status = e.message ?: "Camera unavailable — pick a photo instead."
                    }
                }, colors = ButtonDefaults.buttonColors(
                    containerColor = accent, contentColor = Color(0xFF141A15))) {
                    Text("📸 Take photo")
                }
                OutlinedButton(enabled = !busy, onClick = { picker.launch("image/*") }) {
                    Text("Pick photo", color = accent)
                }
            }
            if (status.isNotBlank()) Text(status, color = accent, fontSize = 12.sp)
            val current = draft
            if (current != null) {
                // Editable confirm form; local copies so edits recompose.
                var strain by remember(current) { mutableStateOf(current.strain) }
                var type by remember(current) { mutableStateOf(current.type) }
                var grams by remember(current) { mutableStateOf(current.grams) }
                var thc by remember(current) { mutableStateOf(current.thcPercent) }
                var cbd by remember(current) { mutableStateOf(current.cbdPercent) }
                var terpenes by remember(current) { mutableStateOf(current.terpenes) }
                var pricePerGram by remember(current) {
                    mutableStateOf(current.pricePerGram) }
                var notes by remember(current) { mutableStateOf(current.notes) }
                var effects by remember(current) { mutableStateOf(current.effects) }

                OutlinedTextField(strain, { strain = it }, Modifier.fillMaxWidth(),
                    label = { Text("Strain / product name") }, singleLine = true)
                Row(Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("flower", "vape", "edible", "dab", "other").forEach { choice ->
                        FilterChip(selected = type == choice, onClick = { type = choice },
                            label = { Text(choice.replaceFirstChar { it.uppercase() }) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(grams,
                        { grams = it.filter { c -> c.isDigit() || c == '.' } },
                        Modifier.weight(1f), label = { Text("Grams") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    OutlinedTextField(pricePerGram,
                        { pricePerGram = it.filter { c -> c.isDigit() || c == '.' } },
                        Modifier.weight(1f), label = { Text("Price / gram ($)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(thc,
                        { thc = it.filter { c -> c.isDigit() || c == '.' } },
                        Modifier.weight(1f), label = { Text("THC %") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    OutlinedTextField(cbd,
                        { cbd = it.filter { c -> c.isDigit() || c == '.' } },
                        Modifier.weight(1f), label = { Text("CBD %") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                }
                OutlinedTextField(terpenes, { terpenes = it }, Modifier.fillMaxWidth(),
                    label = { Text("Terpenes (comma separated)") }, singleLine = true)
                OutlinedTextField(effects, { effects = it }, Modifier.fillMaxWidth(),
                    label = { Text("Effects (for journal)") }, singleLine = true)
                OutlinedTextField(notes, { notes = it }, Modifier.fillMaxWidth(),
                    label = { Text("Notes / brand") }, singleLine = true)

                // 2.4.1: terpenes as a JSON array; blank chem fields
                // as explicit null so clearing a field clears it.
                fun chemBody(): JSONObject = Hotfix241.chemPayloadMap(
                    thc, cbd, terpenes, pricePerGram).toJsonObject()
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = !busy && strain.isNotBlank(), onClick = {
                        busy = true
                        scope.launch {
                            try {
                                val body = chemBody()
                                    .put("strainName", strain.trim())
                                    .put("grams", grams.toDoubleOrNull() ?: 0.0)
                                    .put("type", type).put("notes", notes.trim())
                                api("/v1/stash", body, token, "POST")
                                onStatus("Saved ${strain.trim()} to your stash 🌿")
                                onDismiss()
                            } catch (e: Exception) {
                                status = "Save failed: " + (e.message ?: "couldn't save to stash. Try again.")
                            }
                            busy = false
                        }
                    }, colors = ButtonDefaults.buttonColors(
                        containerColor = accent, contentColor = Color(0xFF141A15))) {
                        Text("Save to stash")
                    }
                    OutlinedButton(enabled = !busy && strain.isNotBlank(), onClick = {
                        busy = true
                        scope.launch {
                            try {
                                val body = chemBody()
                                    .put("strain", strain.trim())
                                    .put("effects", effects.trim())
                                    .put("rating", 5)
                                    .put("notes", notes.trim())
                                api("/v1/strains", body, token, "POST")
                                onStatus("Saved ${strain.trim()} to your journal 📓")
                                onDismiss()
                            } catch (e: Exception) {
                                status = "Save failed: " + (e.message ?: "couldn't save to journal. Try again.")
                            }
                            busy = false
                        }
                    }) { Text("Save to journal", color = accent) }
                }
            }
            // 2.6.0 Wave 3: COA mode (link/text, confirm-before-save).
            CoaScannerSection(
                accent = accent, token = token, api = api,
                onStatus = onStatus, onSaved = onDismiss)
            Spacer(Modifier.height(16.dp))
        }
    }
}

// --- app lock ------------------------------------------------------------------------

internal fun biometricAvailable(context: Context): Boolean = try {
    BiometricManager.from(context).canAuthenticate(
        BiometricManager.Authenticators.BIOMETRIC_WEAK or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL
    ) == BiometricManager.BIOMETRIC_SUCCESS
} catch (_: Exception) { false }

internal fun promptBiometric(
    context: Context, onSuccess: () -> Unit, onError: (String) -> Unit
) {
    val activity = context as? FragmentActivity
    if (activity == null) {
        onError("Biometric unlock unavailable here — use your PIN.")
        return
    }
    try {
        val prompt = BiometricPrompt(
            activity, ContextCompat.getMainExecutor(context),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(
                    result: BiometricPrompt.AuthenticationResult
                ) { onSuccess() }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    if (errorCode != BiometricPrompt.ERROR_USER_CANCELED &&
                        errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON) {
                        onError(errString.toString())
                    }
                }
            })
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(if (StageBLogic.shouldHideRealContent(
                    DiscreetMode.isDiscreet(context),
                    DecoyStore.isActive(context)))
                    "Daily Notes" else "Unlock SeshBud")
            .setSubtitle("Confirm it's you")
            .setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_WEAK or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL)
            .build()
        prompt.authenticate(info)
    } catch (e: Exception) {
        onError(e.message ?: "Biometric unlock failed — use your PIN.")
    }
}

/**
 * Full-screen lock: biometric first, PIN fallback, never a dead end.
 * 2.8.0 Stage B: a PIN matching the decoy hash opens the decoy
 * notes surface via [onDecoyUnlocked] instead of the real app.
 * Biometrics always open the real app, never the decoy. A wrong
 * PIN looks and counts exactly the same whether or not a decoy
 * PIN exists (StageBLogic.decideUnlock).
 */
@Composable
internal fun AppLockScreen(
    accent: Color,
    onUnlocked: () -> Unit,
    onDecoyUnlocked: () -> Unit = {}
) {
    val context = LocalContext.current
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    val hasPin = remember { AppLockStore.hasPin(context) }
    val hasDecoyPin = remember { DecoyStore.hasPin(context) }
    val canBiometric = remember { biometricAvailable(context) }
    var prompted by remember { mutableStateOf(false) }
    // 2.4.1: persisted in AppLockStore — relaunching the app no
    // longer resets the cooldown.
    var failCount by remember { mutableIntStateOf(AppLockStore.failCount(context)) }
    var lockoutUntilMs by remember {
        mutableLongStateOf(AppLockStore.lockoutUntilMs(context)) }
    var lockNowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(lockoutUntilMs) {
        while (lockoutUntilMs > System.currentTimeMillis()) {
            lockNowMs = System.currentTimeMillis()
            kotlinx.coroutines.delay(500)
        }
        lockNowMs = System.currentTimeMillis()
    }
    // While the decoy was last active, the lock screen itself stays
    // neutral (no Bud, no stash/journal wording) until a real unlock.
    val discreet = remember {
        StageBLogic.shouldHideRealContent(
            DiscreetMode.isDiscreet(context), DecoyStore.isActive(context))
    }
    // Biometric success is always a real unlock, never the decoy.
    val onBiometricUnlocked: () -> Unit = {
        DecoyStore.setActive(context, false)
        onUnlocked()
    }
    LaunchedEffect(Unit) {
        if (canBiometric && !prompted) {
            prompted = true
            promptBiometric(context, onBiometricUnlocked) { error = it }
        }
    }
    Scaffold(containerColor = Color.Transparent) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).imePadding()
                .verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (discreet) {
                Text("📓", fontSize = 64.sp)
                Text("Daily Notes", color = ConceptText, fontSize = 20.sp,
                    fontWeight = FontWeight.Bold)
            } else {
                BudOrb(130.dp, accent, active = false, listening = false, onTap = {})
            }
            Spacer(Modifier.height(16.dp))
            Text("🔒 Locked", color = ConceptText, fontSize = 22.sp,
                fontWeight = FontWeight.Black)
            Text(
                if (discreet) "Enter your PIN or use biometrics to continue."
                else "Your stash, journal and chats stay private.",
                color = ConceptMuted, fontSize = 13.sp)
            Spacer(Modifier.height(20.dp))
            if (canBiometric) {
                Button(onClick = {
                    promptBiometric(context, onBiometricUnlocked) { error = it }
                }, modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = accent, contentColor = Color(0xFF141A15))) {
                    Text("Unlock with biometrics")
                }
                Spacer(Modifier.height(12.dp))
            }
            if (hasPin || hasDecoyPin) {
                OutlinedTextField(pin, { pin = it.filter { c -> c.isDigit() }.take(8) },
                    Modifier.fillMaxWidth(), label = { Text("PIN") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    shape = RoundedCornerShape(999.dp))
                Spacer(Modifier.height(10.dp))
                val lockRemainingMs = Hotfix241.pinLockoutRemainingMs(
                    lockoutUntilMs, lockNowMs)
                if (lockRemainingMs > 0L) {
                    Text(Hotfix241.pinLockoutMessage(lockRemainingMs),
                        color = Color(0xFFB08D3E), fontSize = 13.sp,
                        fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(10.dp))
                }
                Button(enabled = pin.length >= 4 && lockRemainingMs <= 0L,
                    onClick = {
                    val now = System.currentTimeMillis()
                    val remaining = Hotfix241.pinLockoutRemainingMs(
                        lockoutUntilMs, now)
                    if (remaining > 0L) {
                        error = Hotfix241.pinLockoutMessage(remaining)
                        pin = ""
                        return@Button
                    }
                    // Verify both hashes (when a decoy exists) so
                    // timing and errors reveal nothing about it.
                    val realMatches = AppLockStore.verifyPin(context, pin)
                    val decoyMatches = DecoyStore.hasPin(context) &&
                        DecoyStore.verifyPin(context, pin)
                    when (StageBLogic.decideUnlock(
                        realMatches, decoyMatches, biometric = false)) {
                        StageBLogic.UnlockSurface.REAL -> {
                            AppLockStore.recordPinSuccess(context)
                            DecoyStore.setActive(context, false)
                            failCount = 0; lockoutUntilMs = 0L; pin = ""
                            onUnlocked()
                        }
                        StageBLogic.UnlockSurface.DECOY -> {
                            AppLockStore.recordPinSuccess(context)
                            DecoyStore.setActive(context, true)
                            failCount = 0; lockoutUntilMs = 0L; pin = ""
                            onDecoyUnlocked()
                        }
                        StageBLogic.UnlockSurface.REJECTED -> {
                        val (count, until) =
                            AppLockStore.recordPinFailure(context, now)
                        failCount = count; lockoutUntilMs = until
                        lockNowMs = now
                        pin = ""
                        error = if (until > now)
                            Hotfix241.pinLockoutMessage(until - now)
                        else "Wrong PIN. Try again (${5 - count} left before cooldown)."
                        }
                    }
                }, modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = GlassPanel, contentColor = accent)) {
                    Text("Unlock with PIN")
                }
            }
            if (!hasPin && !hasDecoyPin && !canBiometric) {
                // Lock was enabled on another device / biometrics removed:
                // never trap the user — let them in and point at Settings.
                Text("No PIN or biometrics set up on this device.",
                    color = ConceptMuted, fontSize = 12.sp)
                Spacer(Modifier.height(10.dp))
                Button(onClick = onBiometricUnlocked, modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = accent, contentColor = Color(0xFF141A15))) {
                    Text("Continue — set a PIN in Settings")
                }
            }
            if (error.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(error, color = Color(0xFFD89A8A), fontSize = 12.sp)
            }
        }
    }
}

// --- gallery meta (favorite/tags) -------------------------------------------

/** Parse favorite/tags from a gallery row (top-level or nested meta). */
internal fun galleryMetaFromJson(item: JSONObject): V2Logic.GalleryMeta {
    val meta = item.optJSONObject("meta") ?: item
    val favorite = meta.optBoolean("favorite", item.optBoolean("favorite", false))
    val rawTags = meta.opt("tags") ?: item.opt("tags")
    val tags = when (rawTags) {
        is JSONArray -> (0 until rawTags.length()).map { rawTags.optString(it) }
            .filter { it.isNotBlank() }
        null, JSONObject.NULL -> emptyList()
        else -> V2Logic.normalizeTags(rawTags.toString())
    }
    return V2Logic.GalleryMeta(favorite, tags)
}

/**
 * Device-only favorite/tags for local (non-cloud) gallery images,
 * namespaced by account scope (2.4.1). Legacy unscoped meta is
 * copied to the claiming account only; other accounts see nothing.
 */
internal fun localGalleryMeta(
    context: android.content.Context, name: String, scope: String
): V2Logic.GalleryMeta =
    // 2.7.0 Stage A: Room metadata cache after a verified
    // migration; legacy prefs are the backup + fallback.
    LocalFirstStore.galleryMeta(context, name, scope)
        ?: legacyLocalGalleryMeta(context, name, scope)

internal fun legacyLocalGalleryMeta(
    context: android.content.Context, name: String, scope: String
): V2Logic.GalleryMeta = try {
    if (scope.isBlank()) V2Logic.GalleryMeta(false, emptyList())
    else {
        val prefs = context.getSharedPreferences("seshbud_gallery_meta",
            android.content.Context.MODE_PRIVATE)
        val scopedKey = Hotfix241.scopedMetaKey(name, scope)
        var raw = prefs.getString(scopedKey, null)
        if (raw == null && AccountScopeStore.claimLegacy(context, scope)) {
            raw = prefs.getString(name, null)
            if (raw != null) prefs.edit().putString(scopedKey, raw).apply()
        }
        if (raw == null) V2Logic.GalleryMeta(false, emptyList())
        else galleryMetaFromJson(JSONObject(raw))
    }
} catch (_: Exception) { V2Logic.GalleryMeta(false, emptyList()) }

internal fun saveLocalGalleryMeta(
    context: android.content.Context, name: String,
    meta: V2Logic.GalleryMeta, scope: String
) {
    if (scope.isBlank()) return
    if (LocalFirstStore.saveGalleryMeta(context, name, meta, scope)) {
        return
    }
    DiagnosticsLog.record(
        context, scope, "gallery-meta",
        "Gallery meta save used the legacy on-device store")
    try {
        context.getSharedPreferences("seshbud_gallery_meta",
            android.content.Context.MODE_PRIVATE).edit()
            .putString(Hotfix241.scopedMetaKey(name, scope),
                JSONObject().put("favorite", meta.favorite)
                    .put("tags", JSONArray(meta.tags)).toString())
            .apply()
    } catch (_: Exception) { /* best-effort */ }
}
