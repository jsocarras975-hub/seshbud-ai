package com.seshbud.ai.wear

/**
 * 2.8.0 Stage B chunk 3 — Wear OS companion UI.
 *
 * Screens: home (sesh status + honest phone/queue state), quick-log
 * dose presets, Ground Me breathing pacer, sesh timer. The watch
 * holds no sign-in and never calls the API: dose taps queue here
 * (persisted), send to the phone over the Data Layer, and clear
 * only when the phone acks that it queued them under the account.
 *
 * Palette is explicit emerald/gold/cream — no blue, no purple.
 */

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.ColorScheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val WearBg = Color(0xFF141A15)
private val WearPanel = Color(0xFF1E241B)
private val WearCream = Color(0xFFF3EAD3)
private val WearMuted = Color(0xFFC9C2A8)
private val WearGold = Color(0xFFC9A227)
private val WearLeaf = Color(0xFF1B6B4A)
private val WearDeepText = Color(0xFF141A15)

private enum class WearScreen { HOME, LOG, BREATHE, SESH }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = ColorScheme(
                    primary = WearGold, onPrimary = WearDeepText,
                    secondary = WearLeaf, onSecondary = WearDeepText,
                    background = WearBg, onBackground = WearCream,
                    surfaceContainer = WearPanel, onSurface = WearCream)
            ) {
                WearApp()
            }
        }
    }
}

@Composable
private fun WearApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var screen by remember { mutableStateOf(WearScreen.HOME) }
    var status by remember { mutableStateOf(WearStore.status(context)) }
    var queued by remember {
        mutableStateOf(WearStore.queue(context).size)
    }
    var reachable by remember { mutableStateOf(false) }
    var lastAck by remember { mutableStateOf(WearStore.lastAckLabel(context)) }
    var notice by remember { mutableStateOf("") }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    // Keep status/queue/connection honest while the app is open:
    // flush queued doses, pull fresh sesh status, re-read cache.
    LaunchedEffect(Unit) {
        while (true) {
            WearSync.flushQueue(context)
            WearSync.refreshStatus(context)
            reachable = WearSync.phoneReachable(context)
            status = WearStore.status(context)
            queued = WearStore.queue(context).size
            lastAck = WearStore.lastAckLabel(context)
            nowMs = System.currentTimeMillis()
            delay(5_000L)
        }
    }

    Box(
        modifier = Modifier.fillMaxSize().background(WearBg),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 30.dp, vertical = 36.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            when (screen) {
                WearScreen.HOME -> {
                    Text(
                        "🌿 SeshBud", color = WearCream,
                        fontSize = 20.sp, fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (status.active)
                            "Sesh on · " + WearProtocol.elapsedLabel(
                                status.startedAtMs, nowMs) +
                                if (status.detail.isNotBlank())
                                    "\n${status.detail}" else ""
                        else "No active sesh",
                        color = if (status.active) WearLeaf else WearMuted,
                        fontSize = 15.sp, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        WearProtocol.connectionLabel(reachable, queued),
                        color = WearMuted, fontSize = 12.sp,
                        textAlign = TextAlign.Center)
                    if (notice.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            notice, color = WearGold, fontSize = 12.sp,
                            textAlign = TextAlign.Center)
                    } else if (lastAck.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            lastAck, color = WearMuted, fontSize = 12.sp,
                            textAlign = TextAlign.Center)
                    }
                    Spacer(Modifier.height(12.dp))
                    WearButton("＋ Log dose", gold = true) {
                        screen = WearScreen.LOG
                    }
                    Spacer(Modifier.height(8.dp))
                    WearButton("🫁 Ground Me", gold = false) {
                        screen = WearScreen.BREATHE
                    }
                    Spacer(Modifier.height(8.dp))
                    WearButton("⏱ Sesh timer", gold = false) {
                        screen = WearScreen.SESH
                    }
                }
                WearScreen.LOG -> {
                    Text(
                        "Log dose", color = WearCream,
                        fontSize = 18.sp, fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        WearProtocol.connectionLabel(reachable, queued),
                        color = WearMuted, fontSize = 12.sp,
                        textAlign = TextAlign.Center)
                    Spacer(Modifier.height(10.dp))
                    WearProtocol.DOSE_PRESETS.forEach { preset ->
                        WearButton(preset.label, gold = false) {
                            val dose = WearProtocol.WearDose(
                                uuid = java.util.UUID.randomUUID()
                                    .toString(),
                                method = preset.method,
                                amountLabel = preset.amountLabel,
                                mg = preset.mg,
                                createdAtMs = System.currentTimeMillis())
                            val size = WearStore.enqueue(context, dose)
                            queued = size
                            notice = if (reachable)
                                "${preset.amountLabel} sent to phone — " +
                                    "waiting for it to queue"
                            else
                                "${preset.amountLabel} queued on watch " +
                                    "($size) — sends when phone is back"
                            scope.launch {
                                WearSync.flushQueue(context)
                                queued = WearStore.queue(context).size
                            }
                            screen = WearScreen.HOME
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                    WearButton("Back", gold = false) {
                        screen = WearScreen.HOME
                    }
                }
                WearScreen.BREATHE -> BreathingPacer {
                    screen = WearScreen.HOME
                }
                WearScreen.SESH -> {
                    Text(
                        if (status.active) "🌿 Sesh on"
                        else "No active sesh",
                        color = WearCream, fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center)
                    Spacer(Modifier.height(8.dp))
                    if (status.active) {
                        Text(
                            WearProtocol.elapsedLabel(
                                status.startedAtMs, nowMs),
                            color = WearLeaf, fontSize = 34.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center)
                        if (status.detail.isNotBlank()) {
                            Text(
                                status.detail, color = WearMuted,
                                fontSize = 13.sp,
                                textAlign = TextAlign.Center)
                        }
                    } else {
                        Text(
                            "Start one in SeshBud on your phone — " +
                                "it will show up here.",
                            color = WearMuted, fontSize = 13.sp,
                            textAlign = TextAlign.Center)
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        when {
                            status.updatedAtMs <= 0L ->
                                "No status from phone yet"
                            reachable -> "Phone connected"
                            else -> "Last phone update " +
                                WearProtocol.elapsedLabel(
                                    status.updatedAtMs, nowMs) + " ago"
                        },
                        color = WearMuted, fontSize = 12.sp,
                        textAlign = TextAlign.Center)
                    Spacer(Modifier.height(12.dp))
                    WearButton("Back", gold = false) {
                        screen = WearScreen.HOME
                    }
                }
            }
        }
    }
}

@Composable
private fun WearButton(label: String, gold: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (gold) WearGold else WearPanel,
            contentColor = if (gold) WearDeepText else WearCream)
    ) {
        Text(
            label, fontSize = 14.sp, fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth())
    }
}

/**
 * Ground Me box-breathing pacer: in 4 · hold 4 · out 4 · hold 4,
 * with a gold progress ring and a leaf disc that grows/shrinks
 * with the breath. Runs until Back — no silent auto-stop.
 */
@Composable
private fun BreathingPacer(onBack: () -> Unit) {
    var running by remember { mutableStateOf(false) }
    var phaseIndex by remember { mutableStateOf(0) }
    var phaseProgress by remember { mutableStateOf(0f) }
    val phases = listOf("Breathe in", "Hold", "Breathe out", "Hold")

    LaunchedEffect(running) {
        if (!running) {
            phaseIndex = 0
            phaseProgress = 0f
            return@LaunchedEffect
        }
        while (true) {
            val start = System.currentTimeMillis()
            while (System.currentTimeMillis() - start < 4_000L) {
                phaseProgress =
                    ((System.currentTimeMillis() - start) / 4_000f)
                        .coerceIn(0f, 1f)
                delay(50L)
            }
            phaseIndex = (phaseIndex + 1) % phases.size
            phaseProgress = 0f
        }
    }

    val breathScale = when (phaseIndex) {
        0 -> 0.45f + 0.55f * phaseProgress       // in: grow
        1 -> 1f                                   // hold full
        2 -> 1f - 0.55f * phaseProgress           // out: shrink
        else -> 0.45f                             // hold empty
    }

    Text(
        "🫁 Ground Me", color = WearCream, fontSize = 18.sp,
        fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    Spacer(Modifier.height(10.dp))
    Box(contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(120.dp)) {
            val stroke = 8.dp.toPx()
            drawArc(
                color = WearPanel, startAngle = -90f, sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(stroke / 2, stroke / 2),
                size = Size(size.width - stroke, size.height - stroke),
                style = Stroke(width = stroke, cap = StrokeCap.Round))
            drawArc(
                color = WearGold, startAngle = -90f,
                sweepAngle = 360f * phaseProgress,
                useCenter = false,
                topLeft = Offset(stroke / 2, stroke / 2),
                size = Size(size.width - stroke, size.height - stroke),
                style = Stroke(width = stroke, cap = StrokeCap.Round))
            drawCircle(
                color = WearLeaf,
                radius = (size.minDimension / 2f - stroke) * breathScale,
                center = center)
        }
        Text(
            if (running) phases[phaseIndex] else "Ready?",
            color = WearDeepText, fontSize = 14.sp,
            fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    }
    Spacer(Modifier.height(6.dp))
    Text(
        "Box breathing · 4-4-4-4\nFeet on the floor. You're okay.",
        color = WearMuted, fontSize = 12.sp,
        textAlign = TextAlign.Center)
    Spacer(Modifier.height(12.dp))
    WearButton(if (running) "Stop" else "Start breathing", gold = true) {
        running = !running
    }
    Spacer(Modifier.height(8.dp))
    WearButton("Back", gold = false) { onBack() }
}
