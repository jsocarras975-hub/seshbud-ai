package com.seshbud.ai

/**
 * 2.6.0 Wave 3 tool pages: Ground Me, Onset simulator, Cure tracker,
 * Vape & dab timer, plus the COA section used by the label scanner.
 *
 * State survival: [Wave3ToolState] is remembered by the Toolkit host
 * (which never leaves the composition), so planned doses, cure
 * entries and running timers survive leaving/returning and tab
 * switches. Per-account reset happens in the host on token change.
 *
 * Health language: typical ranges + uncertainty, everyone's
 * different, no diagnosis/treatment, emergency guidance in Ground
 * Me, adults 21+. Palette: emerald/gold/amber/cream/red only.
 */

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Host-held Wave 3 tool state (survives navigation, reset per account). */
internal class Wave3ToolState {
    // Ground Me
    var groundNote by mutableStateOf("")
    var groundStatus by mutableStateOf("")
    var groundHydrated by mutableStateOf(false)
    var groundSnack by mutableStateOf(false)
    var groundRested by mutableStateOf(false)
    // Onset simulator
    var plannedDoses by mutableStateOf(listOf<Wave3Logic.DoseInput>())
    var plannedMethod by mutableStateOf("edible")
    var plannedMg by mutableStateOf("10")
    var plannedOffsetMin by mutableStateOf("0")
    var onsetStatus by mutableStateOf("")
    // Cure tracker
    var cureEntries by mutableStateOf(listOf<Wave3Logic.CureEntry>())
    var cureLoadedForScope by mutableStateOf<String?>(null)
    var cureSyncStatus by mutableStateOf("")
    var cureStashId by mutableStateOf("")
    var cureIntervalHours by mutableStateOf("24")
    var cureHumidity by mutableStateOf("")
    var cureStatus by mutableStateOf("")
    var cureBusy by mutableStateOf(false)
    // Vape & dab
    var vapeSteps by mutableStateOf(Wave3Logic.defaultVapeStepsC)
    var vapeLoadedForScope by mutableStateOf<String?>(null)
    var vapeStepState by mutableStateOf(
        Wave3Logic.VapeStepState(0, 0L, 120, false))
    var vapeStepSeconds by mutableStateOf("120")
    var dabState by mutableStateOf(Wave3Logic.DabState())
    var dabHeatSeconds by mutableStateOf("45")
    var dabCoolSeconds by mutableStateOf("45")
    var vapeStatus by mutableStateOf("")
    var vapeSound by mutableStateOf(false)

    fun resetForAccount() {
        groundNote = ""; groundStatus = ""
        groundHydrated = false; groundSnack = false; groundRested = false
        plannedDoses = emptyList(); onsetStatus = ""
        cureEntries = emptyList(); cureLoadedForScope = null
        cureSyncStatus = ""; cureStashId = ""; cureStatus = ""
        cureBusy = false
        vapeSteps = Wave3Logic.defaultVapeStepsC
        vapeLoadedForScope = null
        vapeStepState = Wave3Logic.VapeStepState(0, 0L, 120, false)
        dabState = Wave3Logic.DabState()
        vapeStatus = ""
    }

    val vapeRunning: Boolean
        get() = vapeStepState.running ||
            dabState.phase == Wave3Logic.DabPhase.HEATING ||
            dabState.phase == Wave3Logic.DabPhase.COOLING

    fun vapeBadgeLabel(nowMs: Long): String = when {
        dabState.phase == Wave3Logic.DabPhase.HEATING ->
            "Heating ${Wave3Logic.dabRemainingSec(dabState, nowMs)}s"
        dabState.phase == Wave3Logic.DabPhase.COOLING ->
            "Cooling ${Wave3Logic.dabRemainingSec(dabState, nowMs)}s"
        dabState.phase == Wave3Logic.DabPhase.READY -> "Dab ready"
        vapeStepState.running ->
            "Step ${vapeStepState.stepIndex + 1} · " +
                ToolkitLogic.remainingLabel(
                    Wave3Logic.vapeStepRemainingSec(vapeStepState, nowMs))
        else -> ""
    }
}

@Composable
private fun Wave3PrimaryButton(
    text: String, accent: Color,
    modifier: Modifier = Modifier, enabled: Boolean = true,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick, enabled = enabled,
        modifier = modifier.heightIn(min = 52.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = accent, contentColor = Color(0xFF07130B))
    ) { Text(text, fontWeight = FontWeight.Bold, fontSize = 15.sp) }
}

@Composable
private fun Wave3Chip(
    label: String, selected: Boolean, accent: Color, onClick: () -> Unit
) {
    FilterChip(
        selected = selected, onClick = onClick,
        label = { Text(label, fontSize = 13.sp) },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = accent,
            selectedLabelColor = Color(0xFF07130B),
            containerColor = GlassPanel, labelColor = ConceptText),
        border = FilterChipDefaults.filterChipBorder(
            enabled = true, selected = selected,
            borderColor = GlassBorder, selectedBorderColor = accent))
}

private fun buzz(context: Context, ms: Long = 120L) {
    try {
        val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE)
            as? android.os.Vibrator ?: return
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            vibrator.vibrate(android.os.VibrationEffect.createOneShot(
                ms, android.os.VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            @Suppress("DEPRECATION") vibrator.vibrate(ms)
        }
    } catch (_: Exception) { /* haptics are best-effort */ }
}

private fun beep() {
    try {
        val tone = android.media.ToneGenerator(
            android.media.AudioManager.STREAM_NOTIFICATION, 60)
        tone.startTone(android.media.ToneGenerator.TONE_PROP_BEEP, 220)
        android.os.Handler(android.os.Looper.getMainLooper())
            .postDelayed({ try { tone.release() } catch (_: Exception) {} }, 400)
    } catch (_: Exception) { /* sound is optional */ }
}

/** Tick vape/dab timers from the always-composed Toolkit host. */
internal fun wave3TickTimers(
    state: Wave3ToolState, context: Context, nowMs: Long
) {
    val dabBefore = state.dabState.phase
    val dabAfter = Wave3Logic.dabTick(state.dabState, nowMs)
    if (dabAfter != state.dabState) {
        state.dabState = dabAfter
        buzz(context, if (dabAfter.phase == Wave3Logic.DabPhase.READY) 300L else 150L)
        if (state.vapeSound) beep()
        state.vapeStatus = when (dabAfter.phase) {
            Wave3Logic.DabPhase.COOLING ->
                "Heat done — cooling now. Patience pays."
            Wave3Logic.DabPhase.READY ->
                "Dab ready — go easy, start low."
            else -> state.vapeStatus
        }
        if (dabBefore == Wave3Logic.DabPhase.IDLE) Unit
    }
    if (state.vapeStepState.running) {
        val advanced = Wave3Logic.vapeStepAdvance(
            state.vapeStepState, state.vapeSteps.size, nowMs)
        if (advanced == null) {
            state.vapeStepState = state.vapeStepState.copy(running = false)
            buzz(context, 300L)
            if (state.vapeSound) beep()
            state.vapeStatus = "Temp steps complete. Nice and slow wins."
        } else if (advanced.stepIndex != state.vapeStepState.stepIndex) {
            state.vapeStepState = advanced
            buzz(context, 150L)
            if (state.vapeSound) beep()
            val temp = state.vapeSteps.getOrNull(advanced.stepIndex)
            state.vapeStatus = "Next step" +
                (temp?.let { ": $it°C" } ?: "") + " — bump the temp."
        }
    }
}

// --- Ground Me --------------------------------------------------------------

@Composable
internal fun GroundMePage(
    accent: Color,
    settings: SeshSettings,
    doses: List<Wave3Logic.DoseInput>,
    breathing: Boolean,
    breathPhaseLabel: String,
    breathCycles: Int,
    breathScale: Float,
    onToggleBreathing: () -> Unit,
    state: Wave3ToolState,
    accountScope: String,
    onExit: () -> Unit,
    onOpenSettings: () -> Unit,
    onStatus: (String) -> Unit
) {
    val context = LocalContext.current
    val nowMs = remember { System.currentTimeMillis() }
    var nowTick by remember { mutableLongStateOf(nowMs) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(30_000)
            nowTick = System.currentTimeMillis()
        }
    }
    val timeline = remember(doses, nowTick) {
        Wave3Logic.groundTimeline(doses, nowTick)
    }
    val contactName = settings.groundMeContactName.trim()
    val contactPhone = Wave3Logic.normalizeContactPhone(
        settings.groundMeContactPhone)

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("You're safe to slow down.", color = ConceptText,
            fontSize = 24.sp, fontWeight = FontWeight.Black, lineHeight = 30.sp)
        Text(Wave3Logic.GROUND_REASSURANCE, color = ConceptMuted,
            fontSize = 16.sp, lineHeight = 23.sp)

        // Breathing pacer (reuses the box-breathing host state).
        Column(
            Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                Modifier.size(110.dp)
                    .graphicsLayer(
                        scaleX = if (breathing) breathScale else 1f,
                        scaleY = if (breathing) breathScale else 1f)
                    .background(accent.copy(alpha = 0.85f), CircleShape)
                    .semantics {
                        contentDescription =
                            "Breathing orb. $breathPhaseLabel"
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(if (breathing) breathPhaseLabel else "Breathe",
                    color = Color(0xFF07130B), fontSize = 15.sp,
                    fontWeight = FontWeight.Bold)
            }
            Text(
                if (breathing)
                    "In 4 · hold 4 · out 4 · hold 4 — $breathCycles cycles"
                else "Slow breathing helps many people settle.",
                color = ConceptMuted, fontSize = 14.sp)
            Wave3PrimaryButton(
                if (breathing) "Stop breathing pacer"
                else "Start breathing pacer", accent,
                Modifier.fillMaxWidth()) { onToggleBreathing() }
        }

        // Comfort prompts (tap to check off — visible feedback).
        Text("Small comforts", color = ConceptText, fontSize = 18.sp,
            fontWeight = FontWeight.Bold)
        listOf(
            Triple("🥤 Sip some water", state.groundHydrated) {
                state.groundHydrated = !state.groundHydrated
                state.groundStatus = if (state.groundHydrated)
                    "Water done. Small sips are plenty." else ""
            },
            Triple("🍪 Small snack if you can", state.groundSnack) {
                state.groundSnack = !state.groundSnack
                state.groundStatus = if (state.groundSnack)
                    "Snack done. Something plain and easy is fine." else ""
            },
            Triple("🛋️ Sit or lie somewhere comfy", state.groundRested) {
                state.groundRested = !state.groundRested
                state.groundStatus = if (state.groundRested)
                    "Good. Stay put, no driving, let time do the work."
                else ""
            }
        ).forEach { (label, done, toggle) ->
            Surface(
                color = GlassPanel, shape = RoundedCornerShape(18.dp),
                border = androidx.compose.foundation.BorderStroke(
                    1.dp, if (done) accent else GlassBorder),
                modifier = Modifier.fillMaxWidth()
                    .clickable { toggle() }
                    .semantics {
                        contentDescription = label +
                            if (done) ". Done" else ". Tap when done"
                    }
            ) {
                Text((if (done) "✓ " else "") + label,
                    color = ConceptText, fontSize = 16.sp,
                    modifier = Modifier.padding(16.dp))
            }
        }

        // Real logged-dose timeline with typical windows.
        Text("What you logged today", color = ConceptText,
            fontSize = 18.sp, fontWeight = FontWeight.Bold)
        if (timeline.isEmpty()) {
            Text(
                "No doses logged today on this phone, so there's no " +
                    "timeline to show. That's fine — the breathing and " +
                    "comfort steps above still help, and you can log a " +
                    "dose later when you feel up to it.",
                color = ConceptMuted, fontSize = 15.sp, lineHeight = 21.sp)
        } else {
            timeline.forEach { entry ->
                Surface(
                    color = GlassPanel, shape = RoundedCornerShape(18.dp),
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp, GlassBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            "${entry.dose.method.replaceFirstChar { it.uppercase() }}" +
                                (entry.dose.mg?.let {
                                    " · ${Wave3Logic.trimMg(it)}mg" } ?: "") +
                                (if (entry.dose.label.isNotBlank())
                                    " · ${entry.dose.label}" else "") +
                                " · ${entry.elapsedMinutes} min ago",
                            color = ConceptText, fontSize = 16.sp,
                            fontWeight = FontWeight.Bold)
                        Text(entry.typicalNote, color = ConceptMuted,
                            fontSize = 14.sp, lineHeight = 20.sp)
                    }
                }
            }
            Text(
                "Typical ranges only — everyone's different, and " +
                    "food, tolerance and the product all matter. " +
                    "Adults 21+.",
                color = ConceptMuted, fontSize = 12.sp)
        }

        // Trusted contact: SMS/share only on tap, never auto-sent.
        Text("A person you trust", color = ConceptText, fontSize = 18.sp,
            fontWeight = FontWeight.Bold)
        if (contactPhone.isBlank()) {
            Text(
                "No trusted contact set yet. Add a name and number in " +
                    "Settings → Ground Me so it's one tap away here. " +
                    "The number stays on this phone.",
                color = ConceptMuted, fontSize = 15.sp, lineHeight = 21.sp)
            OutlinedButton(
                onClick = onOpenSettings,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
            ) { Text("Set my trusted contact", color = accent, fontSize = 15.sp) }
        } else {
            Text(
                (if (contactName.isNotBlank()) "$contactName · " else "") +
                    "one tap to text or share. Nothing sends until you tap.",
                color = ConceptMuted, fontSize = 14.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Wave3PrimaryButton(
                    "Text ${contactName.ifBlank { "them" }}", accent,
                    Modifier.weight(1f)) {
                    try {
                        val intent = Intent(
                            Intent.ACTION_SENDTO,
                            Uri.parse("smsto:$contactPhone")).apply {
                            putExtra("sms_body",
                                "Hey, I'm feeling too high and a bit " +
                                    "rough. Can you check in on me?")
                        }
                        context.startActivity(intent)
                        state.groundStatus =
                            "Messaging app opened — you choose whether to send."
                    } catch (_: Exception) {
                        state.groundStatus =
                            "Couldn't open messaging on this phone. " +
                                "Call $contactPhone instead."
                    }
                }
                OutlinedButton(
                    onClick = {
                        try {
                            val share = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT,
                                    "Hey, I'm feeling too high and a " +
                                        "bit rough. Can you check in on me?")
                            }
                            context.startActivity(Intent.createChooser(
                                share, "Share with someone you trust"))
                            state.groundStatus =
                                "Share sheet opened — you pick who gets it."
                        } catch (_: Exception) {
                            state.groundStatus =
                                "Couldn't open the share sheet on this phone."
                        }
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 52.dp)
                ) { Text("Share…", color = accent, fontSize = 15.sp) }
            }
        }

        // Emergency guidance — always visible, plain words.
        Surface(
            color = Color(0xFF3A1F1F), shape = RoundedCornerShape(18.dp),
            border = androidx.compose.foundation.BorderStroke(
                1.dp, Color(0xFFFF9C9C)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("⚠️ Get urgent help if…", color = Color(0xFFFFC9C9),
                    fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text(Wave3Logic.GROUND_EMERGENCY_GUIDANCE,
                    color = ConceptText, fontSize = 15.sp, lineHeight = 21.sp)
            }
        }

        if (state.groundStatus.isNotBlank()) {
            Text(state.groundStatus, color = accent, fontSize = 14.sp,
                fontWeight = FontWeight.Bold)
        }

        // Exit + optional note.
        OutlinedTextField(
            state.groundNote, { state.groundNote = it },
            Modifier.fillMaxWidth(), minLines = 2,
            label = { Text("Note for later (optional)") },
            placeholder = { Text("What helped? What was too much?") })
        Wave3PrimaryButton("I feel better", accent, Modifier.fillMaxWidth()) {
            val note = state.groundNote.trim()
            if (note.isNotBlank()) {
                val saved = GroundNoteStore.append(
                    context, accountScope, note)
                val message = if (saved)
                    "Glad you're feeling better. Note saved on this phone."
                else
                    "Glad you're feeling better. Note couldn't save " +
                        "until your account finishes loading."
                state.groundStatus = message
                onStatus(message)
                if (saved) state.groundNote = ""
            } else {
                onStatus("Glad you're feeling better. Take it easy.")
            }
            if (breathing) onToggleBreathing()
            onExit()
        }
    }
}

// --- Onset simulator ----------------------------------------------------------

@Composable
internal fun OnsetSimulatorPage(
    accent: Color,
    settings: SeshSettings,
    dosesToday: List<Wave3Logic.DoseInput>,
    state: Wave3ToolState,
    onStatus: (String) -> Unit
) {
    val nowMs = System.currentTimeMillis()
    val allDoses = dosesToday + state.plannedDoses
    val totalMgToday = dosesToday.sumOf { it.mg ?: 0.0 } +
        state.plannedDoses.sumOf { it.mg ?: 0.0 }
    val warnings = state.plannedDoses.flatMap { planned ->
        Wave3Logic.doseWarnings(
            planned, dosesToday + state.plannedDoses.filter { it !== planned },
            settings.redoseBufferMinutes, settings.dailySoftCapMg,
            dosesToday.sumOf { it.mg ?: 0.0 })
    }.distinct()

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            "Typical ranges — estimates. The shaded band is the " +
                "uncertainty: earliest-to-latest typical onset, " +
                "strongest window and tail per method. Everyone's " +
                "different; this never says where you personally are.",
            color = ConceptMuted, fontSize = 13.sp, lineHeight = 18.sp)

        if (dosesToday.isEmpty() && state.plannedDoses.isEmpty()) {
            Text(
                "No doses logged today yet. Add a planned dose below " +
                    "to sketch its typical range, or log a real dose " +
                    "in Sesh first.",
                color = ConceptMuted, fontSize = 14.sp, lineHeight = 20.sp)
        }

        // Stacked band chart.
        val fromMs = (allDoses.minOfOrNull { it.atMs } ?: nowMs)
            .coerceAtMost(nowMs)
        val toMs = maxOf(nowMs + 4 * 3_600_000L,
            (allDoses.maxOfOrNull { it.atMs } ?: nowMs) + 6 * 3_600_000L)
        val samples = remember(allDoses, fromMs, toMs) {
            Wave3Logic.sampleStack(allDoses, fromMs, toMs, stepMinutes = 10)
        }
        val maxLevel = maxOf(1.0, samples.maxOfOrNull { it.high } ?: 1.0)
        Canvas(
            Modifier.fillMaxWidth().height(190.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(GlassPanel)
                .border(1.dp, GlassBorder, RoundedCornerShape(16.dp))
                .semantics {
                    contentDescription = "Onset simulator chart. " +
                        "Shaded band shows typical-range uncertainty " +
                        "for ${allDoses.size} doses."
                }
        ) {
            val padL = 14f; val padR = 14f; val padT = 16f; val padB = 22f
            val w = size.width - padL - padR
            val h = size.height - padT - padB
            fun x(atMs: Long): Float =
                padL + w * ((atMs - fromMs).toFloat() /
                    maxOf(1L, toMs - fromMs).toFloat())
            fun y(level: Double): Float =
                padT + h * (1f - (level / maxLevel).toFloat())
            // Gridlines.
            for (i in 0..3) {
                val gy = padT + h * i / 3f
                drawLine(GlassBorder, Offset(padL, gy),
                    Offset(padL + w, gy), strokeWidth = 1f)
            }
            if (samples.size > 1) {
                val band = Path()
                samples.forEachIndexed { i, point ->
                    val px = x(point.atMs); val py = y(point.high)
                    if (i == 0) band.moveTo(px, py) else band.lineTo(px, py)
                }
                samples.asReversed().forEach { point ->
                    band.lineTo(x(point.atMs), y(point.low))
                }
                band.close()
                drawPath(band, accent.copy(alpha = 0.30f))
                val mid = Path()
                samples.forEachIndexed { i, point ->
                    val px = x(point.atMs); val py = y(point.mid)
                    if (i == 0) mid.moveTo(px, py) else mid.lineTo(px, py)
                }
                drawPath(mid, accent, style = Stroke(width = 3f))
            }
            // Now marker.
            if (nowMs in fromMs..toMs) {
                drawLine(WpGold, Offset(x(nowMs), padT),
                    Offset(x(nowMs), padT + h), strokeWidth = 2.5f)
            }
        }
        Row(Modifier.fillMaxWidth()) {
            Text(Hotfix241.localTimeLabel(fromMs,
                    Hotfix241.deviceTimeZoneId()),
                color = ConceptMuted, fontSize = 11.sp)
            Spacer(Modifier.weight(1f))
            Text("│ now", color = WpGold, fontSize = 11.sp,
                fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Text(Hotfix241.localTimeLabel(toMs,
                    Hotfix241.deviceTimeZoneId()),
                color = ConceptMuted, fontSize = 11.sp)
        }
        Text(
            "Relative level (not a blood level, not medical advice). " +
                "Gold line = now. Adults 21+.",
            color = ConceptMuted, fontSize = 11.sp)

        if (warnings.isNotEmpty()) {
            Surface(
                color = Color(0xFF3A2E14), shape = RoundedCornerShape(16.dp),
                border = androidx.compose.foundation.BorderStroke(
                    1.dp, WpGold),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("⚠️ Heads-up", color = WpGold, fontSize = 14.sp,
                        fontWeight = FontWeight.Bold)
                    warnings.forEach {
                        Text(it, color = ConceptText, fontSize = 13.sp,
                            lineHeight = 18.sp)
                    }
                }
            }
        }

        // Today's real doses.
        if (dosesToday.isNotEmpty()) {
            Text("Logged today", color = ConceptText, fontSize = 15.sp,
                fontWeight = FontWeight.Bold)
            dosesToday.sortedBy { it.atMs }.forEach { dose ->
                Text(
                    "• ${Hotfix241.localTimeLabel(dose.atMs,
                        Hotfix241.deviceTimeZoneId())} " +
                        dose.method +
                        (dose.mg?.let { " · ${Wave3Logic.trimMg(it)}mg" } ?: "") +
                        (if (dose.label.isNotBlank()) " · ${dose.label}" else ""),
                    color = ConceptMuted, fontSize = 13.sp)
            }
        }
        if (settings.dailySoftCapMg > 0.0) {
            Text(
                "Today so far: about ${Wave3Logic.trimMg(totalMgToday)}mg " +
                    "of your ${Wave3Logic.trimMg(settings.dailySoftCapMg)}mg " +
                    "soft cap (warning only, never blocks).",
                color = ConceptMuted, fontSize = 12.sp)
        }

        // Add a planned dose.
        Text("Plan a dose", color = ConceptText, fontSize = 15.sp,
            fontWeight = FontWeight.Bold)
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("edible", "smoke", "vape", "dab", "tincture")
                .forEach { method ->
                    Wave3Chip(
                        method.replaceFirstChar { it.uppercase() },
                        state.plannedMethod == method, accent
                    ) { state.plannedMethod = method }
                }
        }
        Text(Wave3Logic.bandFor(state.plannedMethod).describe(),
            color = ConceptMuted, fontSize = 12.sp, lineHeight = 17.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                state.plannedMg,
                { state.plannedMg = it.filter { c -> c.isDigit() || c == '.' } },
                Modifier.weight(1f), singleLine = true,
                label = { Text("mg (optional)") },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number))
            OutlinedTextField(
                state.plannedOffsetMin,
                { state.plannedOffsetMin = it.filter { c -> c.isDigit() } },
                Modifier.weight(1f), singleLine = true,
                label = { Text("In how many min?") },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number))
        }
        Wave3PrimaryButton("Add planned dose", accent, Modifier.fillMaxWidth()) {
            val offset = state.plannedOffsetMin.toLongOrNull()
            if (offset == null || offset !in 0..1440) {
                state.onsetStatus =
                    "Planned time must be 0–1440 minutes from now."
                return@Wave3PrimaryButton
            }
            val planned = Wave3Logic.DoseInput(
                method = state.plannedMethod,
                atMs = System.currentTimeMillis() + offset * 60_000L,
                mg = state.plannedMg.toDoubleOrNull(),
                label = "planned", planned = true)
            state.plannedDoses = state.plannedDoses + planned
            val newWarnings = Wave3Logic.doseWarnings(
                planned, dosesToday + state.plannedDoses.dropLast(1),
                settings.redoseBufferMinutes, settings.dailySoftCapMg,
                dosesToday.sumOf { it.mg ?: 0.0 })
            state.onsetStatus = if (newWarnings.isEmpty())
                "Planned ${planned.method} added to the sketch."
            else "Planned ${planned.method} added — see the heads-up above."
            onStatus(state.onsetStatus)
        }
        if (state.plannedDoses.isNotEmpty()) {
            state.plannedDoses.forEachIndexed { index, planned ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Planned: ${planned.method} at " +
                            Hotfix241.localTimeLabel(planned.atMs,
                                Hotfix241.deviceTimeZoneId()) +
                            (planned.mg?.let {
                                " · ${Wave3Logic.trimMg(it)}mg" } ?: ""),
                        color = ConceptText, fontSize = 13.sp,
                        modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        state.plannedDoses = state.plannedDoses
                            .filterIndexed { i, _ -> i != index }
                        state.onsetStatus = "Planned dose removed."
                    }) { Text("Remove", color = WpRed, fontSize = 12.sp) }
                }
            }
            OutlinedButton(
                onClick = {
                    state.plannedDoses = emptyList()
                    state.onsetStatus = "Planned doses cleared."
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text("Clear planned", color = accent) }
        }
        if (state.onsetStatus.isNotBlank()) {
            Text(state.onsetStatus, color = accent, fontSize = 13.sp,
                fontWeight = FontWeight.Bold)
        }
    }
}

// --- Cure tracker -------------------------------------------------------------

@Composable
internal fun CureTrackerPage(
    accent: Color,
    token: String?,
    api: WpApi,
    accountScope: String,
    stashItems: List<StashItem>,
    settings: SeshSettings,
    state: Wave3ToolState,
    onStatus: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val nowMs = System.currentTimeMillis()

    // Local store is primary; load once per account scope.
    LaunchedEffect(accountScope) {
        if (accountScope.isNotBlank() &&
            state.cureLoadedForScope != accountScope) {
            state.cureEntries = CureStore.load(context, accountScope)
            state.cureLoadedForScope = accountScope
            if (state.cureEntries.isEmpty()) {
                state.cureSyncStatus =
                    "Cure jars save on this phone first."
            }
        }
    }

    fun persist(entries: List<Wave3Logic.CureEntry>): Boolean {
        state.cureEntries = entries
        val saved = CureStore.save(context, accountScope, entries)
        if (!saved) {
            state.cureStatus =
                "Couldn't save on this phone until your account " +
                    "finishes loading."
        }
        return saved
    }

    /** Best-effort sync; 404 on the live backend is plain, not silent. */
    fun syncEntry(entry: Wave3Logic.CureEntry) {
        val current = token ?: run {
            state.cureSyncStatus = "Saved on phone; sign in to sync."
            return
        }
        state.cureBusy = true
        scope.launch {
            try {
                val result = api("/v1/cure",
                    Wave3Logic.curePayloadMap(entry).toJsonObject(),
                    current, "POST")
                val serverId = result.optString("id")
                    .ifBlank {
                        result.optJSONObject("cure")?.optString("id")
                            .orEmpty()
                    }
                if (serverId.isNotBlank()) {
                    persist(state.cureEntries.map {
                        if (it.id == entry.id) it.copy(serverId = serverId)
                        else it
                    })
                }
                state.cureSyncStatus = "Saved on phone and synced ✓"
            } catch (e: Exception) {
                val http = e as? ApiHttpException
                state.cureSyncStatus = if (http?.httpCode == 404)
                    "Saved on phone; syncs after the backend update."
                else
                    "Saved on phone; sync failed (" +
                        (e.message ?: "network") + ") — will retry " +
                        "next change."
            }
            state.cureBusy = false
        }
    }

    fun refreshFromServer() {
        val current = token ?: run {
            state.cureSyncStatus = "Sign in to check synced cure jars."
            return
        }
        state.cureBusy = true
        scope.launch {
            try {
                val result = api("/v1/cure", null, current, "GET")
                val remote = Wave3Logic.cureListFromMap(result.toPlainMap())
                if (remote.isEmpty()) {
                    state.cureSyncStatus =
                        "Server has no cure jars yet — phone copies stand."
                } else {
                    val localIds = state.cureEntries.map { it.id }.toSet()
                    val merged = state.cureEntries + remote.filter {
                        it.id !in localIds &&
                            state.cureEntries.none { local ->
                                local.serverId.isNotBlank() &&
                                    local.serverId == it.id
                            }
                    }.map { it.copy(serverId = it.id) }
                    persist(merged)
                    state.cureSyncStatus =
                        "Synced — ${merged.size} cure jar" +
                            (if (merged.size == 1) "" else "s") + " total."
                }
            } catch (e: Exception) {
                val http = e as? ApiHttpException
                state.cureSyncStatus = if (http?.httpCode == 404)
                    "Saved on phone; syncs after the backend update."
                else "Sync check failed: " + (e.message ?: "network")
            }
            state.cureBusy = false
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            "Track curing jars: burp schedule (quiet-hours aware), " +
                "humidity log, freshness age. " +
                "${Wave3Logic.HUMIDITY_TARGET_MIN}–" +
                "${Wave3Logic.HUMIDITY_TARGET_MAX}% RH is the typical " +
                "target many growers aim for.",
            color = ConceptMuted, fontSize = 13.sp, lineHeight = 18.sp)
        if (state.cureSyncStatus.isNotBlank()) {
            Text(state.cureSyncStatus, color = accent, fontSize = 12.sp,
                fontWeight = FontWeight.Bold)
        }
        OutlinedButton(
            onClick = { refreshFromServer() }, enabled = !state.cureBusy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
        ) {
            Text(if (state.cureBusy) "Syncing…" else "Check server sync",
                color = accent)
        }

        // Start a cure from a stash item.
        Text("Start a cure", color = ConceptText, fontSize = 15.sp,
            fontWeight = FontWeight.Bold)
        if (stashItems.isEmpty()) {
            Text(
                "No stash items loaded yet. Add flower to your Stash " +
                    "first, then start its cure here.",
                color = ConceptMuted, fontSize = 13.sp, lineHeight = 18.sp)
        } else {
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                stashItems.forEach { item ->
                    Wave3Chip(
                        "${item.strain} (${Wave3Logic.weightLabel(
                            item.grams, settings.unitsSystem)})",
                        state.cureStashId == item.id, accent
                    ) { state.cureStashId = item.id }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                state.cureIntervalHours,
                { state.cureIntervalHours =
                    it.filter { c -> c.isDigit() } },
                Modifier.weight(1f), singleLine = true,
                label = { Text("Burp every (hours)") },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number))
            Wave3PrimaryButton(
                "Start cure today", accent, enabled = !state.cureBusy
            ) {
                val item = stashItems.firstOrNull {
                    it.id == state.cureStashId
                } ?: stashItems.firstOrNull()
                if (item == null) {
                    state.cureStatus =
                        "Add a stash item first, then start its cure."
                    return@Wave3PrimaryButton
                }
                val interval = state.cureIntervalHours.toIntOrNull()
                if (interval == null || interval !in 1..336) {
                    state.cureStatus =
                        "Burp interval must be 1–336 hours."
                    return@Wave3PrimaryButton
                }
                val entry = Wave3Logic.CureEntry(
                    id = "cure_" + System.currentTimeMillis(),
                    stashId = item.id, strain = item.strain,
                    startMs = System.currentTimeMillis(),
                    burpIntervalHours = interval)
                if (persist(listOf(entry) + state.cureEntries)) {
                    state.cureStatus =
                        "Cure started for ${item.strain} — burp every " +
                            "${interval}h, skipping quiet hours " +
                            "(${settings.hydrationQuietStartHour}:00–" +
                            "${settings.hydrationQuietEndHour}:00)."
                    onStatus(state.cureStatus)
                    syncEntry(entry)
                }
            }
        }

        // Existing jars.
        if (state.cureEntries.isEmpty()) {
            Text("No cure jars yet.", color = ConceptMuted, fontSize = 13.sp)
        }
        state.cureEntries.forEach { entry ->
            val due = Wave3Logic.burpDue(entry, nowMs,
                settings.hydrationQuietStartHour,
                settings.hydrationQuietEndHour)
            val dueLabel = Wave3Logic.burpDueLabel(entry, nowMs,
                settings.hydrationQuietStartHour,
                settings.hydrationQuietEndHour)
            val latestHumidity = entry.humidity.lastOrNull()?.percent
            Surface(
                color = GlassPanel, shape = RoundedCornerShape(18.dp),
                border = androidx.compose.foundation.BorderStroke(
                    1.dp, if (due) WpGold else GlassBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(entry.strain.ifBlank { "Cure jar" },
                                color = ConceptText, fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                Wave3Logic.freshnessLabel(
                                    entry.startMs, nowMs) +
                                    " · burp every " +
                                    "${entry.burpIntervalHours}h",
                                color = ConceptMuted, fontSize = 12.sp)
                        }
                        Surface(
                            color = (if (due) WpGold else accent)
                                .copy(alpha = 0.25f),
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Text(if (due) "🫙 Burp due" else dueLabel,
                                color = ConceptText, fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(
                                    horizontal = 10.dp, vertical = 5.dp))
                        }
                    }
                    Text(Wave3Logic.humidityStatus(latestHumidity),
                        color = ConceptMuted, fontSize = 12.sp,
                        lineHeight = 17.sp)
                    if (entry.humidity.isNotEmpty()) {
                        Text(
                            "Humidity log: " + entry.humidity.takeLast(5)
                                .joinToString(" · ") { "${it.percent}%" },
                            color = ConceptMuted, fontSize = 11.sp)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Wave3PrimaryButton("Burped it", accent) {
                            val updated = entry.copy(
                                lastBurpMs = System.currentTimeMillis())
                            if (persist(state.cureEntries.map {
                                    if (it.id == entry.id) updated else it
                                })) {
                                state.cureStatus =
                                    "Burp logged for ${entry.strain}. " +
                                        Wave3Logic.burpDueLabel(updated,
                                            System.currentTimeMillis(),
                                            settings.hydrationQuietStartHour,
                                            settings.hydrationQuietEndHour) +
                                        "."
                                onStatus(state.cureStatus)
                                syncEntry(updated)
                            }
                        }
                        OutlinedTextField(
                            state.cureHumidity,
                            { state.cureHumidity =
                                it.filter { c -> c.isDigit() } },
                            Modifier.width(110.dp), singleLine = true,
                            label = { Text("RH %") },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Number))
                        OutlinedButton(
                            onClick = {
                                val pct = state.cureHumidity.toIntOrNull()
                                if (pct == null || pct !in 0..100) {
                                    state.cureStatus =
                                        "Humidity must be 0–100% RH."
                                    return@OutlinedButton
                                }
                                val updated = entry.copy(
                                    humidity = entry.humidity +
                                        Wave3Logic.HumidityLog(
                                            System.currentTimeMillis(), pct))
                                if (persist(state.cureEntries.map {
                                        if (it.id == entry.id) updated
                                        else it
                                    })) {
                                    state.cureHumidity = ""
                                    state.cureStatus =
                                        Wave3Logic.humidityStatus(pct)
                                    syncEntry(updated)
                                }
                            },
                            modifier = Modifier.heightIn(min = 52.dp)
                        ) { Text("Log RH", color = accent) }
                    }
                    TextButton(onClick = {
                        val removed = entry
                        if (persist(state.cureEntries.filterNot {
                                it.id == entry.id
                            })) {
                            state.cureStatus =
                                "Removed cure jar for ${removed.strain} " +
                                    "from this phone."
                            val serverId = removed.serverId
                            val current = token
                            if (serverId.isNotBlank() && current != null) {
                                scope.launch {
                                    try {
                                        api("/v1/cure/$serverId", null,
                                            current, "DELETE")
                                        state.cureSyncStatus =
                                            "Removed on phone and server ✓"
                                    } catch (e: Exception) {
                                        val http = e as? ApiHttpException
                                        state.cureSyncStatus =
                                            if (http?.httpCode == 404)
                                                "Removed on phone; server " +
                                                    "copy clears after " +
                                                    "the backend update."
                                            else
                                                "Removed on phone; server " +
                                                    "delete failed (" +
                                                    (e.message ?: "network") +
                                                    ")."
                                    }
                                }
                            }
                        }
                    }) {
                        Text("Remove jar", color = WpRed, fontSize = 12.sp)
                    }
                }
            }
        }
        if (state.cureStatus.isNotBlank()) {
            Text(state.cureStatus, color = accent, fontSize = 13.sp,
                fontWeight = FontWeight.Bold)
        }
    }
}

// --- Vape & dab timer -----------------------------------------------------------

@Composable
internal fun VapeDabPage(
    accent: Color,
    settings: SeshSettings,
    accountScope: String,
    state: Wave3ToolState,
    onStatus: (String) -> Unit
) {
    val context = LocalContext.current
    var nowTick by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state.vapeRunning) {
        while (state.vapeRunning) {
            nowTick = System.currentTimeMillis()
            kotlinx.coroutines.delay(250)
        }
        nowTick = System.currentTimeMillis()
    }
    LaunchedEffect(accountScope) {
        if (accountScope.isNotBlank() &&
            state.vapeLoadedForScope != accountScope) {
            state.vapeSteps = VapePresetStore.load(context, accountScope)
            state.vapeLoadedForScope = accountScope
        }
    }
    val units = settings.unitsSystem
    val intensity = depthIntensityState.value
    val dab = state.dabState
    val glow = Wave3Logic.dabHeatGlow(dab, nowTick)
    val currentTemp = state.vapeSteps.getOrNull(state.vapeStepState.stepIndex)
    val stepProgress = if (state.vapeStepState.running &&
        state.vapeStepState.stepSeconds > 0)
        1f - Wave3Logic.vapeStepRemainingSec(
            state.vapeStepState, nowTick).toFloat() /
            state.vapeStepState.stepSeconds
    else 0f

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Real-state hero: heat glow + temp arc from the live timers.
        Canvas(
            Modifier.fillMaxWidth().height(170.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(GlassPanel)
                .border(1.dp, GlassBorder, RoundedCornerShape(18.dp))
                .semantics {
                    contentDescription = "Vape and dab hero. " +
                        Wave3Logic.dabPhaseLabel(dab) +
                        (currentTemp?.let {
                            ". Current step " +
                                Wave3Logic.tempLabel(it, units)
                        } ?: "")
                }
        ) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val radius = minOf(size.width, size.height) * 0.36f
            val flat = DepthLogic.normalizeIntensity(intensity) == "off"
            // Layered glow (skipped at Off intensity).
            if (!flat && glow > 0f) {
                for (layer in 3 downTo 1) {
                    drawCircle(
                        color = Color(0xFFFF9E4F)
                            .copy(alpha = 0.10f * glow * layer),
                        radius = radius * (1f + 0.22f * layer),
                        center = Offset(cx, cy))
                }
            }
            drawCircle(
                color = Color(0xFF14301D),
                radius = radius, center = Offset(cx, cy))
            drawCircle(
                color = Color(0xFFFF9E4F).copy(alpha = 0.25f + 0.75f * glow),
                radius = radius * (0.45f + 0.30f * glow),
                center = Offset(cx, cy))
            // Temp-step arc: fraction of steps completed + step progress.
            val stepsTotal = maxOf(1, state.vapeSteps.size)
            val arcFrac = ((state.vapeStepState.stepIndex + stepProgress) /
                stepsTotal).coerceIn(0f, 1f)
            drawArc(
                color = accent, startAngle = -90f,
                sweepAngle = 360f * arcFrac, useCenter = false,
                topLeft = Offset(cx - radius - 12f, cy - radius - 12f),
                size = Size((radius + 12f) * 2, (radius + 12f) * 2),
                style = Stroke(width = 7f))
            drawArc(
                color = GlassBorder, startAngle = -90f + 360f * arcFrac,
                sweepAngle = 360f * (1f - arcFrac), useCenter = false,
                topLeft = Offset(cx - radius - 12f, cy - radius - 12f),
                size = Size((radius + 12f) * 2, (radius + 12f) * 2),
                style = Stroke(width = 7f))
        }
        Text(
            when {
                dab.phase != Wave3Logic.DabPhase.IDLE ->
                    Wave3Logic.dabPhaseLabel(dab) +
                        if (Wave3Logic.dabRemainingSec(dab, nowTick) > 0)
                            " · ${Wave3Logic.dabRemainingSec(dab, nowTick)}s"
                        else ""
                currentTemp != null ->
                    "Step ${state.vapeStepState.stepIndex + 1} of " +
                        "${state.vapeSteps.size} · " +
                        Wave3Logic.tempBothLabel(currentTemp, units) +
                        if (state.vapeStepState.running)
                            " · " + ToolkitLogic.remainingLabel(
                                Wave3Logic.vapeStepRemainingSec(
                                    state.vapeStepState, nowTick)) +
                                " left"
                        else ""
                else -> "Pick a temp step to start."
            },
            color = ConceptText, fontSize = 16.sp,
            fontWeight = FontWeight.Bold)

        // Temp steps (editable presets).
        Text("Vape temp steps", color = ConceptText, fontSize = 15.sp,
            fontWeight = FontWeight.Bold)
        Text(
            "Start low, step up slowly. Lower temps are often " +
                "described as more flavour-forward, higher temps as " +
                "heavier — anecdotal, everyone's different.",
            color = ConceptMuted, fontSize = 12.sp, lineHeight = 17.sp)
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            state.vapeSteps.forEachIndexed { index, tempC ->
                Wave3Chip(
                    Wave3Logic.tempLabel(tempC, units),
                    state.vapeStepState.stepIndex == index, accent
                ) {
                    state.vapeStepState = state.vapeStepState.copy(
                        stepIndex = index, running = false)
                    state.vapeStatus =
                        "Step ${index + 1}: " +
                            Wave3Logic.tempBothLabel(tempC, units) +
                            " selected."
                }
            }
        }
        var newTemp by remember { mutableStateOf("") }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                newTemp, { newTemp = it.filter { c -> c.isDigit() } },
                Modifier.width(130.dp), singleLine = true,
                label = { Text("Add step °C") },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number))
            OutlinedButton(
                onClick = {
                    val temp = newTemp.toIntOrNull()
                    if (temp == null ||
                        temp !in Wave3Logic.VAPE_TEMP_MIN_C..
                            Wave3Logic.VAPE_TEMP_MAX_C) {
                        state.vapeStatus = "Temp steps run " +
                            "${Wave3Logic.VAPE_TEMP_MIN_C}–" +
                            "${Wave3Logic.VAPE_TEMP_MAX_C}°C."
                        return@OutlinedButton
                    }
                    val next = Wave3Logic.normalizeVapeSteps(
                        state.vapeSteps + temp)
                    state.vapeSteps = next
                    newTemp = ""
                    val saved = VapePresetStore.save(
                        context, accountScope, next)
                    state.vapeStatus =
                        "Step ${Wave3Logic.tempBothLabel(temp, units)} " +
                            "added" +
                            if (saved) " and saved on this phone."
                            else " (saves once your account loads)."
                },
                modifier = Modifier.heightIn(min = 52.dp)
            ) { Text("Add", color = accent) }
            OutlinedButton(
                onClick = {
                    state.vapeSteps = Wave3Logic.defaultVapeStepsC
                    state.vapeStepState = Wave3Logic.VapeStepState(
                        0, 0L, state.vapeStepState.stepSeconds, false)
                    VapePresetStore.save(context, accountScope,
                        Wave3Logic.defaultVapeStepsC)
                    state.vapeStatus = "Temp steps reset to " +
                        Wave3Logic.defaultVapeStepsC.joinToString("/") +
                        "°C."
                },
                modifier = Modifier.heightIn(min = 52.dp)
            ) { Text("Reset steps", color = accent) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                state.vapeStepSeconds,
                { state.vapeStepSeconds = it.filter { c -> c.isDigit() } },
                Modifier.width(140.dp), singleLine = true,
                label = { Text("Seconds / step") },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number))
            Wave3PrimaryButton(
                if (state.vapeStepState.running) "Stop steps"
                else "Start steps", accent
            ) {
                if (state.vapeStepState.running) {
                    state.vapeStepState =
                        state.vapeStepState.copy(running = false)
                    state.vapeStatus = "Temp steps stopped."
                } else {
                    val seconds = state.vapeStepSeconds.toIntOrNull()
                    if (seconds == null || seconds !in 10..1800) {
                        state.vapeStatus =
                            "Step length must be 10–1800 seconds."
                        return@Wave3PrimaryButton
                    }
                    state.vapeStepState = Wave3Logic.VapeStepState(
                        stepIndex = state.vapeStepState.stepIndex
                            .coerceIn(0, state.vapeSteps.size - 1),
                        stepEndsAtMs = System.currentTimeMillis() +
                            seconds * 1000L,
                        stepSeconds = seconds, running = true)
                    state.vapeStatus = "Temp steps running — buzzes " +
                        "at each step. Leaving this page keeps it going."
                    onStatus(state.vapeStatus)
                }
            }
        }

        HorizontalDivider(color = GlassBorder)

        // Dab heat/cool countdown.
        Text("Dab heat / cool", color = ConceptText, fontSize = 15.sp,
            fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                state.dabHeatSeconds,
                { state.dabHeatSeconds = it.filter { c -> c.isDigit() } },
                Modifier.weight(1f), singleLine = true,
                label = { Text("Heat seconds") },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number))
            OutlinedTextField(
                state.dabCoolSeconds,
                { state.dabCoolSeconds = it.filter { c -> c.isDigit() } },
                Modifier.weight(1f), singleLine = true,
                label = { Text("Cool seconds") },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Wave3PrimaryButton(
                when (dab.phase) {
                    Wave3Logic.DabPhase.IDLE -> "Start heating"
                    Wave3Logic.DabPhase.READY -> "Heat again"
                    else -> "Restart heat"
                }, accent, Modifier.weight(1f)
            ) {
                val heat = state.dabHeatSeconds.toIntOrNull()
                val cool = state.dabCoolSeconds.toIntOrNull()
                if (heat == null || cool == null ||
                    heat !in 5..300 || cool !in 5..300) {
                    state.vapeStatus =
                        "Heat/cool times run 5–300 seconds each."
                    return@Wave3PrimaryButton
                }
                state.dabState = Wave3Logic.dabStartHeat(
                    Wave3Logic.DabState(
                        heatSeconds = heat, coolSeconds = cool),
                    System.currentTimeMillis())
                state.vapeStatus =
                    "Heating ${heat}s, then cooling ${cool}s. " +
                        "Buzzes at each change."
                onStatus(state.vapeStatus)
            }
            OutlinedButton(
                onClick = {
                    state.dabState = Wave3Logic.DabState(
                        heatSeconds = state.dabState.heatSeconds,
                        coolSeconds = state.dabState.coolSeconds)
                    state.vapeStatus = "Dab timer reset."
                },
                modifier = Modifier.weight(1f).heightIn(min = 52.dp)
            ) { Text("Reset dab", color = accent) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Sound at each change", color = ConceptText,
                    fontSize = 14.sp)
                Text("Haptics always buzz; sound is optional.",
                    color = ConceptMuted, fontSize = 11.sp)
            }
            Switch(checked = state.vapeSound, onCheckedChange = {
                state.vapeSound = it
                state.vapeStatus =
                    if (it) "Sound on for timer changes."
                    else "Sound off — haptics only."
            })
        }
        if (state.vapeStatus.isNotBlank()) {
            Text(state.vapeStatus, color = accent, fontSize = 13.sp,
                fontWeight = FontWeight.Bold)
        }
    }
}

// --- COA section (inside the label scanner sheet) -------------------------------

/**
 * COA mode for the scanner: paste a lab link or COA text (QR codes
 * usually hold a link — no QR library in this app, so paste is the
 * honest path, plus photo via the label scan above). The destination
 * host is shown and confirmed before any fetch or open. Confirm-
 * before-save form feeds stash/journal with the Wave 1 terpene
 * JSONArray contract.
 */
@Composable
internal fun CoaScannerSection(
    accent: Color,
    token: String?,
    api: WpApi,
    onStatus: (String) -> Unit,
    onSaved: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var link by remember { mutableStateOf("") }
    var pastedText by remember { mutableStateOf("") }
    var pendingHost by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var extraction by remember {
        mutableStateOf<Wave3Logic.CoaExtraction?>(null)
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        HorizontalDivider(color = GlassBorder)
        Text("🧪 COA (lab report)", color = ConceptText, fontSize = 16.sp,
            fontWeight = FontWeight.Bold)
        Text(
            "Paste the lab link from a QR code or package, or paste " +
                "COA text. You'll confirm the destination and every " +
                "field before anything saves. Terpene notes are " +
                "anecdotal, not a promise of effects. Adults 21+.",
            color = ConceptMuted, fontSize = 12.sp, lineHeight = 17.sp)
        OutlinedTextField(
            link, { link = it; pendingHost = null },
            Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("COA link (https://…)") })
        val check = Wave3Logic.validateCoaUrl(link)
        if (link.isNotBlank() && !check.ok) {
            Text(check.problem, color = WpRed, fontSize = 12.sp)
        }
        if (check.ok && pendingHost == null) {
            OutlinedButton(
                onClick = { pendingHost = check.host },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) {
                Text("Continue — destination: ${check.host}",
                    color = accent)
            }
        }
        if (pendingHost != null && check.ok) {
            Surface(
                color = GlassPanel, shape = RoundedCornerShape(16.dp),
                border = androidx.compose.foundation.BorderStroke(
                    1.dp, WpGold),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "This link goes to ${check.host}. Fetch the COA " +
                            "through SeshBud, or open it in your browser?",
                        color = ConceptText, fontSize = 13.sp,
                        lineHeight = 18.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Wave3PrimaryButton(
                            if (busy) "Fetching…" else "Fetch COA",
                            accent, enabled = !busy,
                            modifier = Modifier.weight(1f)
                        ) {
                            busy = true
                            status = "Fetching COA from ${check.host}…"
                            scope.launch {
                                try {
                                    val result = api("/v1/coa/fetch",
                                        JSONObject().put("url", check.url),
                                        token, "POST")
                                    val (parsed, manual) =
                                        Wave3Logic.coaFromMap(
                                            result.toPlainMap())
                                    extraction = parsed
                                    status = Wave3Logic.coaStatus(
                                        parsed, manual)
                                } catch (e: Exception) {
                                    val http = e as? ApiHttpException
                                    status = if (http?.httpCode == 404)
                                        "COA fetch needs the updated " +
                                            "server, which isn't live " +
                                            "yet. Open the link to read " +
                                            "it, or paste the COA text " +
                                            "below — manual entry works " +
                                            "now."
                                    else
                                        "COA fetch failed: " +
                                            (e.message ?: "network") +
                                            ". Paste the COA text or " +
                                            "type fields manually below."
                                    if (extraction == null) {
                                        extraction =
                                            Wave3Logic.CoaExtraction()
                                    }
                                }
                                busy = false
                            }
                        }
                        OutlinedButton(
                            onClick = {
                                openUrl(context, check.url)
                                status = "Opened ${check.host} in your " +
                                    "browser. Paste the COA text below " +
                                    "or type fields manually."
                            },
                            enabled = !busy,
                            modifier = Modifier.weight(1f)
                                .heightIn(min = 52.dp)
                        ) { Text("Open link", color = accent) }
                    }
                    TextButton(onClick = { pendingHost = null }) {
                        Text("Cancel — don't fetch or open",
                            color = ConceptMuted, fontSize = 12.sp)
                    }
                }
            }
        }
        OutlinedTextField(
            pastedText, { pastedText = it },
            Modifier.fillMaxWidth(), minLines = 3,
            label = { Text("Or paste COA text") },
            placeholder = {
                Text("Strain: …  THC 24.1%  CBD 0.8%  Batch: …")
            })
        OutlinedButton(
            onClick = {
                if (pastedText.isBlank()) {
                    status = "Paste COA text first, or use a link above."
                    return@OutlinedButton
                }
                // A pasted link goes through the same confirm path.
                val asUrl = Wave3Logic.validateCoaUrl(pastedText.trim())
                if (asUrl.ok && !pastedText.contains(' ')) {
                    link = asUrl.url
                    pendingHost = asUrl.host
                    status = "That paste is a link to ${asUrl.host} — " +
                        "confirm above before fetching."
                    return@OutlinedButton
                }
                val parsed = Wave3Logic.parseCoaText(pastedText)
                extraction = parsed
                status = Wave3Logic.coaStatus(parsed, parsed.isEmpty)
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
        ) { Text("Read pasted COA text", color = accent) }
        if (status.isNotBlank()) {
            Text(status, color = accent, fontSize = 12.sp,
                fontWeight = FontWeight.Bold)
        }

        val current = extraction
        if (current != null) {
            var strain by remember(current) { mutableStateOf(current.strain) }
            var thc by remember(current) {
                mutableStateOf(current.thcPercent?.let { trimNum(it) } ?: "")
            }
            var cbd by remember(current) {
                mutableStateOf(current.cbdPercent?.let { trimNum(it) } ?: "")
            }
            var terpenes by remember(current) {
                mutableStateOf(current.terpenes.joinToString(", "))
            }
            var batch by remember(current) { mutableStateOf(current.batch) }
            var lab by remember(current) { mutableStateOf(current.labName) }
            var testDate by remember(current) {
                mutableStateOf(current.testDate)
            }
            var grams by remember(current) { mutableStateOf("") }
            Text("Confirm before saving", color = ConceptText,
                fontSize = 14.sp, fontWeight = FontWeight.Bold)
            OutlinedTextField(strain, { strain = it },
                Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("Strain / product name") })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(thc,
                    { thc = it.filter { c -> c.isDigit() || c == '.' } },
                    Modifier.weight(1f), singleLine = true,
                    label = { Text("THC %") },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number))
                OutlinedTextField(cbd,
                    { cbd = it.filter { c -> c.isDigit() || c == '.' } },
                    Modifier.weight(1f), singleLine = true,
                    label = { Text("CBD %") },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number))
                OutlinedTextField(grams,
                    { grams = it.filter { c -> c.isDigit() || c == '.' } },
                    Modifier.weight(1f), singleLine = true,
                    label = { Text("Grams") },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number))
            }
            OutlinedTextField(terpenes, { terpenes = it },
                Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("Terpenes (comma separated)") })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(batch, { batch = it },
                    Modifier.weight(1f), singleLine = true,
                    label = { Text("Batch / lot") })
                OutlinedTextField(testDate, { testDate = it },
                    Modifier.weight(1f), singleLine = true,
                    label = { Text("Test date") })
            }
            OutlinedTextField(lab, { lab = it },
                Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("Lab name") })
            fun coaNotes(): String = listOf(
                batch.takeIf { it.isNotBlank() }?.let { "Batch $it" },
                lab.takeIf { it.isNotBlank() }?.let { "Lab $it" },
                testDate.takeIf { it.isNotBlank() }
                    ?.let { "Tested $it" },
                "COA confirmed in app"
            ).filterNotNull().joinToString(" · ")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Wave3PrimaryButton(
                    "Save COA to stash", accent,
                    enabled = !busy && strain.isNotBlank(),
                    modifier = Modifier.weight(1f)
                ) {
                    busy = true
                    scope.launch {
                        try {
                            // Wave 1 contract: terpenes JSONArray,
                            // blank chem fields explicit null.
                            val body = Hotfix241.chemPayloadMap(
                                thc, cbd, terpenes, "").toJsonObject()
                                .put("strainName", strain.trim())
                                .put("grams", grams.toDoubleOrNull() ?: 0.0)
                                .put("type", "flower")
                                .put("notes", coaNotes())
                            api("/v1/stash", body, token, "POST")
                            onStatus("Saved ${strain.trim()} COA to stash 🌿")
                            onSaved()
                        } catch (e: Exception) {
                            status = "Save failed: " +
                                (e.message ?: "couldn't save to stash.")
                        }
                        busy = false
                    }
                }
                OutlinedButton(
                    onClick = {
                        busy = true
                        scope.launch {
                            try {
                                val body = Hotfix241.chemPayloadMap(
                                    thc, cbd, terpenes, "").toJsonObject()
                                    .put("strain", strain.trim())
                                    .put("effects", "")
                                    .put("rating", 5)
                                    .put("notes", coaNotes())
                                api("/v1/strains", body, token, "POST")
                                onStatus(
                                    "Saved ${strain.trim()} COA to journal 📓")
                                onSaved()
                            } catch (e: Exception) {
                                status = "Save failed: " +
                                    (e.message
                                        ?: "couldn't save to journal.")
                            }
                            busy = false
                        }
                    },
                    enabled = !busy && strain.isNotBlank(),
                    modifier = Modifier.weight(1f).heightIn(min = 52.dp)
                ) { Text("Save to journal", color = accent) }
            }
            if (strain.isBlank()) {
                Text("Add the strain name to save.",
                    color = ConceptMuted, fontSize = 11.sp)
            }
        }
    }
}
