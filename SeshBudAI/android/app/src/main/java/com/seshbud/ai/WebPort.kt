package com.seshbud.ai

/**
 * 1.7.0 — native port of the SeshBud Web experience (web/index.html):
 * vibes, toolkit (edible timer, munchie roulette deluxe, box breathing,
 * vibe playlists, strain battle, sesh card, daily themed art, sleepy
 * wind-down), stash tracker, onset curve, tolerance meter, T-break planner.
 * Palette is emerald/gold/amber/red only — no blue, no purple.
 */

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

internal val WpNight: Color get() = ConceptBg
internal val WpPanel: Color get() = GlassPanel
internal val WpMuted: Color get() = ConceptMuted
internal val WpGold = Color(0xFFF5C542)
internal val WpRed = Color(0xFFFF9C9C)

/** Accent color per vibe hue (emerald/gold/amber/red family). */
internal fun vibeColor(vibe: SeshBudLogic.Vibe): Color = when (vibe.name) {
    "Chill" -> LeafGreen
    "Creative" -> Color(0xFFFFC46B)
    "Munchies" -> PistilOrange
    "Sleepy" -> Color(0xFFE8A33D)
    "Social" -> Color(0xFFFF7A66)
    else -> LeafGreen
}

internal typealias WpApi = suspend (String, JSONObject?, String?, String) -> JSONObject

internal data class StashItem(
    val id: String, val strain: String, val grams: Double, val type: String, val notes: String,
    // 2.0.0 chemistry / budget fields (backend: thcPercent, cbdPercent,
    // terpenes, pricePerGram; snake_case tolerated).
    val thcPercent: Double? = null, val cbdPercent: Double? = null,
    val terpenes: String = "", val pricePerGram: Double? = null,
    val createdAtMs: Long = 0L
)

private fun JSONObject.optNullableDouble(vararg keys: String): Double? {
    for (key in keys) {
        if (has(key) && !isNull(key)) {
            val v = optDouble(key, Double.NaN)
            if (!v.isNaN()) return v
        }
    }
    return null
}

private fun JSONObject.optTerpenes(): String {
    val raw = opt("terpenes") ?: return ""
    return when (raw) {
        is JSONArray -> (0 until raw.length()).map { raw.optString(it) }
            .filter { it.isNotBlank() }.joinToString(", ")
        JSONObject.NULL -> ""
        else -> raw.toString().takeUnless { it == "null" } ?: ""
    }
}

private fun parseIsoMsWp(iso: String): Long = try {
    if (iso.isBlank()) 0L
    else try { java.time.Instant.parse(iso).toEpochMilli() }
    catch (_: Exception) {
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
            .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.parse(iso)?.time ?: 0L
    }
} catch (_: Exception) { 0L }

internal fun parseStashItems(result: JSONObject): List<StashItem> {
    val arr = result.optJSONArray("items") ?: JSONArray()
    return (0 until arr.length()).map { i ->
        val o = arr.getJSONObject(i)
        StashItem(
            o.optString("id"),
            o.optString("strain_name").ifBlank { o.optString("strainName") },
            o.optDouble("grams", 0.0),
            o.optString("type", "flower"), o.optString("notes"),
            thcPercent = o.optNullableDouble("thcPercent", "thc_percent"),
            cbdPercent = o.optNullableDouble("cbdPercent", "cbd_percent"),
            terpenes = o.optTerpenes(),
            pricePerGram = o.optNullableDouble("pricePerGram", "price_per_gram"),
            createdAtMs = parseIsoMsWp(
                o.optString("created_at").ifBlank { o.optString("createdAt") }))
    }
}

/** "THC 24% · CBD 1% · myrcene, limonene · $10/g" style chem summary. */
internal fun chemLabel(
    thcPercent: Double?, cbdPercent: Double?, terpenes: String,
    pricePerGram: Double?
): String {
    val parts = mutableListOf<String>()
    thcPercent?.let { parts += "THC ${trimNum(it)}%" }
    cbdPercent?.let { parts += "CBD ${trimNum(it)}%" }
    if (terpenes.isNotBlank()) parts += terpenes
    pricePerGram?.let { parts += "${V2Logic.formatMoney(it)}/g" }
    return parts.joinToString(" · ")
}

internal fun trimNum(v: Double): String =
    if (v % 1.0 == 0.0) v.toInt().toString()
    else "%.1f".format(Locale.US, v)

internal fun fmtClock(totalSec: Long): String {
    val s = maxOf(0, totalSec)
    return "%d:%02d:%02d".format(Locale.US, s / 3600, (s % 3600) / 60, s % 60)
}

internal fun fmtDuration(ms: Long): String {
    val mins = maxOf(0, ms / 60_000)
    return if (mins < 60) "${mins}m" else "${mins / 60}h ${mins % 60}m"
}

internal fun openUrl(context: Context, url: String) {
    try {
        val uri = Uri.parse(url.trim())
        val scheme = uri.scheme?.lowercase(Locale.US)
        if (scheme != "https" && scheme != "http") return
        context.startActivity(Intent(Intent.ACTION_VIEW, uri))
    } catch (_: Exception) { /* no browser/app for this link */ }
}

internal fun wpSaveBitmap(context: Context, bitmap: Bitmap, png: Boolean = false): String {
    val ext = if (png) "png" else "jpg"
    val mime = if (png) "image/png" else "image/jpeg"
    val format = if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
    val name = "seshbud_${System.currentTimeMillis()}.$ext"
    if (Build.VERSION.SDK_INT >= 29) {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, mime)
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/SeshBud")
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Couldn't save to phone gallery.")
        context.contentResolver.openOutputStream(uri)?.use { bitmap.compress(format, 92, it) }
            ?: throw IllegalStateException("Couldn't save to phone gallery.")
        return "Saved to Pictures/SeshBud 📸"
    }
    val dir = File(context.getExternalFilesDir(android.os.Environment.DIRECTORY_PICTURES), "SeshBud").apply { mkdirs() }
    File(dir, name).outputStream().use { bitmap.compress(format, 92, it) }
    return "Saved to Pictures/SeshBud 📸"
}

internal fun wpShareBitmap(context: Context, bitmap: Bitmap, png: Boolean = false) {
    val ext = if (png) "png" else "jpg"
    val shareDir = File(context.cacheDir, "share").apply { mkdirs() }
    val file = File(shareDir, "seshbud_share.$ext")
    file.outputStream().use {
        bitmap.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 92, it)
    }
    val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
    val share = Intent(Intent.ACTION_SEND).apply {
        type = if (png) "image/png" else "image/jpeg"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(share, "Share SeshBud image"))
}

internal fun notifyEdibleDone(context: Context) {
    try {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel("seshbud_timers", "SeshBud timers", NotificationManager.IMPORTANCE_DEFAULT)
                    .apply { description = "Edible wait and sesh timer alerts" })
        }
        val discreet = DiscreetMode.isDiscreet(context)
        val notification = NotificationCompat.Builder(context, "seshbud_timers")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(V2Logic.notificationTitle(discreet, "SeshBud 🍬"))
            .setContentText(V2Logic.notificationText(discreet,
                "Edible wait is up. Check in with yourself before taking more."))
            .setAutoCancel(true)
            .build()
        manager.notify(1701, notification)
    } catch (_: Exception) { /* notifications are best-effort */ }
}

@Composable
internal fun WpSectionTitle(text: String, accent: Color) {
    Text(text, color = accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
}

@Composable
internal fun WpCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(color = WpPanel, border = androidx.compose.foundation.BorderStroke(1.dp, GlassBorder), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

/** Onset curve (estimate) from today's doses — same windows/formula as web. */
@Composable
internal fun OnsetCurveCard(
    doses: List<Pair<String, Long>>, accent: Color,
    peakOverrides: Map<String, Int> = emptyMap()
) {
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) { delay(30_000); nowMs = System.currentTimeMillis() }
    }
    WpCard {
        Text("Onset curve (estimate)", color = ConceptText, fontWeight = FontWeight.Bold)
        Canvas(Modifier.fillMaxWidth().height(130.dp)) {
            val start = nowMs - 3 * 3600_000L
            val end = nowMs + 2 * 3600_000L
            var maxLevel = 0.001
            var x = 0f
            while (x <= size.width) {
                val t = start + ((end - start) * (x / size.width)).toLong()
                maxLevel = maxOf(maxLevel, SeshBudLogic.onsetLevel(doses, t, peakOverrides))
                x += 4f
            }
            val baseline = size.height - 18f
            val path = Path()
            x = 0f
            var first = true
            while (x <= size.width) {
                val t = start + ((end - start) * (x / size.width)).toLong()
                val y = baseline - (SeshBudLogic.onsetLevel(doses, t, peakOverrides) / maxLevel).toFloat() * (size.height - 44f)
                if (first) { path.moveTo(x, y); first = false } else path.lineTo(x, y)
                x += 4f
            }
            val fill = Path().apply {
                addPath(path); lineTo(size.width, baseline); lineTo(0f, baseline); close()
            }
            drawPath(fill, accent.copy(alpha = 0.18f))
            drawPath(path, accent, style = Stroke(width = 4f))
            val nowX = ((nowMs - start).toFloat() / (end - start).toFloat()) * size.width
            drawLine(WpGold, Offset(nowX, 8f), Offset(nowX, baseline), strokeWidth = 3f)
            drawCircle(WpGold, radius = 5f, center = Offset(nowX, 12f))
        }
        Row(Modifier.fillMaxWidth()) {
            Text("−3h", color = WpMuted, fontSize = 10.sp)
            Spacer(Modifier.weight(1f))
            Text("now", color = WpGold, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Text("+2h", color = WpMuted, fontSize = 10.sp)
        }
        Text(SeshBudLogic.onsetPhase(doses, nowMs, peakOverrides),
            color = WpMuted, fontSize = 12.sp)
        if (peakOverrides.isNotEmpty()) {
            Text("🎯 Personalized from your Feeling-it / Peaking taps: " +
                peakOverrides.entries.joinToString { "${it.key} peaks ~${it.value}m" },
                color = WpMuted, fontSize = 10.sp)
        }
    }
}

/** Tolerance meter from /v1/doses?days=30 — same formula as web. */
@Composable
internal fun ToleranceCard(token: String?, api: WpApi, sessionsThisWeek: Int, accent: Color) {
    var pct by remember { mutableStateOf<Int?>(null) }
    var detail by remember { mutableStateOf("") }
    LaunchedEffect(token, sessionsThisWeek) {
        try {
            val data = api("/v1/doses?days=30", null, token, "GET")
            val arr = data.optJSONArray("doses") ?: JSONArray()
            val weekAgo = System.currentTimeMillis() - 7 * 86_400_000L
            var d7 = 0
            for (i in 0 until arr.length()) {
                val logged = arr.getJSONObject(i).optString("logged_at")
                val ms = parseIsoMsWp(logged)
                if (ms >= weekAgo) d7++
            }
            pct = SeshBudLogic.tolerancePct(d7, sessionsThisWeek)
            detail = "$d7 doses + $sessionsThisWeek sessions in the last 7 days · ${arr.length()} doses in 30 days."
        } catch (_: Exception) { /* meter is best-effort */ }
    }
    WpCard {
        Text("Tolerance meter", color = ConceptText, fontWeight = FontWeight.Bold)
        val value = pct
        if (value == null) {
            Text("Loading your last 30 days…", color = WpMuted, fontSize = 12.sp)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(SeshBudLogic.toleranceLabel(value), color = accent,
                    fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Spacer(Modifier.width(8.dp))
                Text("$value%", color = WpMuted, fontSize = 12.sp)
            }
            LinearProgressIndicator(
                progress = { value / 100f },
                modifier = Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)),
                color = accent, trackColor = GlassBorder
            )
            if (detail.isNotBlank()) Text(detail, color = WpMuted, fontSize = 11.sp)
        }
    }
}

/** T-break planner — PATCHes tbreak fields on /v1/me like web. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TbreakCard(
    token: String?, api: WpApi, accent: Color,
    targetDays: Int?, startedAtMs: Long?,
    onChanged: (Int?, Long?) -> Unit, onStatus: (String) -> Unit
) {
    var daysInput by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    WpCard {
        Text("T-break planner 💪", color = ConceptText, fontWeight = FontWeight.Bold)
        Text(SeshBudLogic.tbreakLabel(targetDays, startedAtMs, System.currentTimeMillis()),
            color = WpMuted, fontSize = 12.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(daysInput, { daysInput = it.filter { c -> c.isDigit() } },
                Modifier.weight(1f), label = { Text("Target days") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            Button(enabled = !busy && (daysInput.toIntOrNull() ?: 0) in 1..365, onClick = {
                val days = daysInput.toInt()
                busy = true
                scope.launch {
                    try {
                        val startedIso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
                            .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(Date())
                        api("/v1/me", JSONObject().put("tbreakTargetDays", days)
                            .put("tbreakStartedAt", startedIso), token, "PATCH")
                        onChanged(days, System.currentTimeMillis())
                        onStatus("T-break started — day 1 of $days 💪")
                    } catch (e: Exception) { onStatus(e.message ?: "Couldn't start T-break") }
                    busy = false
                }
            }, colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF07130B))) {
                Text("Start", maxLines = 1)
            }
            if (targetDays != null) {
                OutlinedButton(enabled = !busy, onClick = {
                    busy = true
                    scope.launch {
                        try {
                            api("/v1/me", JSONObject()
                                .put("tbreakTargetDays", JSONObject.NULL)
                                .put("tbreakStartedAt", JSONObject.NULL), token, "PATCH")
                            onChanged(null, null)
                            onStatus("T-break cleared.")
                        } catch (e: Exception) { onStatus(e.message ?: "Couldn't clear T-break") }
                        busy = false
                    }
                }) { Text("Clear", color = accent, maxLines = 1) }
            }
        }
    }
}

/** Stash tracker screen — /v1/stash CRUD with ±0.5g controls, like web. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StashScreen(
    token: String?, api: WpApi, accent: Color,
    onBack: () -> Unit, onStatus: (String) -> Unit,
    segmented: @Composable () -> Unit = {},
    doseIncrementGrams: Double = 0.5,
    weeklyBudget: Double = 0.0,
    bottomBar: @Composable () -> Unit = {}
) {
    val context = LocalContext.current
    var items by remember { mutableStateOf(listOf<StashItem>()) }
    var name by remember { mutableStateOf("") }
    var grams by remember { mutableStateOf("") }
    var type by remember { mutableStateOf("flower") }
    var notes by remember { mutableStateOf("") }
    var thc by remember { mutableStateOf("") }
    var cbd by remember { mutableStateOf("") }
    var terpenes by remember { mutableStateOf("") }
    var pricePerGram by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<StashItem?>(null) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var showScanner by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun refresh() {
        scope.launch {
            try {
                val result = api("/v1/stash", null, token, "GET")
                OfflineStore.cacheJson(context, "stash_" + OfflineStore.accountScope(token), result.toString())
                items = parseStashItems(result)
            } catch (e: Exception) {
                // Offline: fall back to the last cached stash.
                val cached = OfflineStore.cachedJson(context, "stash_" + OfflineStore.accountScope(token))
                if (cached != null) {
                    try {
                        items = parseStashItems(JSONObject(cached))
                        status = "📴 Offline — showing your cached stash."
                    } catch (_: Exception) {
                        status = e.message ?: "Couldn't load stash"
                    }
                } else status = e.message ?: "Couldn't load stash"
            }
        }
    }
    LaunchedEffect(token) { refresh() }

    Scaffold(containerColor = Color.Transparent, bottomBar = bottomBar, topBar = {
        TopAppBar(title = { Text("Stash Tracker 🌿", color = ConceptText) },
            navigationIcon = { TextButton(onClick = onBack) { Text("Back", color = accent) } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = WpNight))
    }) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).padding(18.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            segmented()
            WpSectionTitle("WHAT YOU HAVE ON HAND", accent)
            Text("SeshBud sees your stash in chat and suggests from what you actually have.",
                color = WpMuted, fontSize = 12.sp)
            OutlinedButton(onClick = { showScanner = true }) {
                Text("📷 Scan a product label", color = accent)
            }
            if (items.isNotEmpty()) {
                val value = V2Logic.stashValue(items.map { it.grams to it.pricePerGram })
                val spent = V2Logic.weeklySpend(
                    items.map { Triple(it.grams, it.pricePerGram, it.createdAtMs) },
                    System.currentTimeMillis())
                WpCard {
                    Text("💰 Stash value & budget", color = ConceptText,
                        fontWeight = FontWeight.Bold)
                    Text("On hand: ${V2Logic.formatMoney(value)} " +
                        "(${items.count { it.pricePerGram != null }} of ${items.size} priced)",
                        color = WpMuted, fontSize = 12.sp)
                    Text("Added this week: ${V2Logic.formatMoney(spent)}",
                        color = WpMuted, fontSize = 12.sp)
                    Text(V2Logic.budgetLabel(spent, weeklyBudget),
                        color = accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    if (weeklyBudget > 0.0) {
                        LinearProgressIndicator(
                            progress = {
                                (spent / weeklyBudget).toFloat().coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(8.dp)
                                .clip(RoundedCornerShape(4.dp)),
                            color = accent, trackColor = GlassBorder)
                    }
                }
            }
            if (items.isEmpty()) Text("Stash is empty. Add what you have on hand.", color = WpMuted)
            items.forEach { item ->
                Surface(color = WpPanel, border = androidx.compose.foundation.BorderStroke(1.dp, GlassBorder), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(item.strain, color = ConceptText, fontWeight = FontWeight.Bold)
                                Text(item.type + if (item.notes.isNotBlank()) " · ${item.notes}" else "",
                                    color = WpMuted, fontSize = 11.sp)
                                val chem = chemLabel(item.thcPercent, item.cbdPercent,
                                    item.terpenes, item.pricePerGram)
                                if (chem.isNotBlank()) Text(chem, color = accent,
                                    fontSize = 11.sp)
                            }
                            Text("%.1fg".format(Locale.US, item.grams), color = accent,
                                fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            OutlinedButton(enabled = !busy, onClick = {
                                busy = true
                                scope.launch {
                                    try {
                                        val next = maxOf(0.0, ((item.grams - doseIncrementGrams) * 100).roundToInt() / 100.0)
                                        api("/v1/stash/${item.id}", JSONObject().put("grams", next), token, "PATCH")
                                        refresh()
                                    } catch (e: Exception) { status = e.message ?: "Update failed" }
                                    busy = false
                                }
                            }, contentPadding = PaddingValues(horizontal = 10.dp)) {
                                Text("−${"%.1f".format(Locale.US, doseIncrementGrams)}g", color = accent, fontSize = 12.sp)
                            }
                            OutlinedButton(enabled = !busy, onClick = {
                                busy = true
                                scope.launch {
                                    try {
                                        val next = ((item.grams + doseIncrementGrams) * 100).roundToInt() / 100.0
                                        api("/v1/stash/${item.id}", JSONObject().put("grams", next), token, "PATCH")
                                        refresh()
                                    } catch (e: Exception) { status = e.message ?: "Update failed" }
                                    busy = false
                                }
                            }, contentPadding = PaddingValues(horizontal = 10.dp)) {
                                Text("+${"%.1f".format(Locale.US, doseIncrementGrams)}g", color = accent, fontSize = 12.sp)
                            }
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = {
                                editing = item; name = item.strain
                                grams = if (item.grams % 1.0 == 0.0) item.grams.toInt().toString() else item.grams.toString()
                                type = item.type; notes = item.notes
                                thc = item.thcPercent?.let { trimNum(it) } ?: ""
                                cbd = item.cbdPercent?.let { trimNum(it) } ?: ""
                                terpenes = item.terpenes
                                pricePerGram = item.pricePerGram?.let { trimNum(it) } ?: ""
                            }) { Text("Edit", color = accent, fontSize = 12.sp) }
                            TextButton(enabled = !busy, onClick = {
                                busy = true
                                scope.launch {
                                    try {
                                        api("/v1/stash/${item.id}", null, token, "DELETE")
                                        items = items.filterNot { it.id == item.id }
                                        status = "Removed ${item.strain}."
                                    } catch (e: Exception) { status = e.message ?: "Delete failed" }
                                    busy = false
                                }
                            }) { Text("Delete", color = WpRed, fontSize = 12.sp) }
                        }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(if (editing != null) "Edit stash item" else "Add to stash",
                color = ConceptText, fontWeight = FontWeight.Bold)
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(),
                label = { Text("Strain name") }, singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(grams, { grams = it.filter { c -> c.isDigit() || c == '.' } },
                    Modifier.width(120.dp), label = { Text("Grams") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                Row(Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("flower", "vape", "edible", "dab", "other").forEach { choice ->
                        FilterChip(selected = type == choice, onClick = { type = choice },
                            label = { Text(choice.replaceFirstChar { it.uppercase() }) })
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(thc, { thc = it.filter { c -> c.isDigit() || c == '.' } },
                    Modifier.weight(1f), label = { Text("THC %") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                OutlinedTextField(cbd, { cbd = it.filter { c -> c.isDigit() || c == '.' } },
                    Modifier.weight(1f), label = { Text("CBD %") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                OutlinedTextField(pricePerGram,
                    { pricePerGram = it.filter { c -> c.isDigit() || c == '.' } },
                    Modifier.weight(1f), label = { Text("$/gram") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            }
            OutlinedTextField(terpenes, { terpenes = it }, Modifier.fillMaxWidth(),
                label = { Text("Terpenes (myrcene, limonene…)") }, singleLine = true)
            OutlinedTextField(notes, { notes = it }, Modifier.fillMaxWidth(),
                label = { Text("Notes (optional)") }, singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !busy && name.isNotBlank(), onClick = {
                    busy = true
                    scope.launch {
                        try {
                            val body = JSONObject().put("strainName", name.trim())
                                .put("grams", grams.toDoubleOrNull() ?: 0.0)
                                .put("type", type).put("notes", notes.trim())
                            thc.toDoubleOrNull()?.let { body.put("thcPercent", it) }
                            cbd.toDoubleOrNull()?.let { body.put("cbdPercent", it) }
                            if (terpenes.isNotBlank()) {
                                body.put("terpenes", terpenes.trim())
                            }
                            pricePerGram.toDoubleOrNull()?.let {
                                body.put("pricePerGram", it) }
                            val current = editing
                            if (current != null) api("/v1/stash/${current.id}", body, token, "PATCH")
                            else api("/v1/stash", body, token, "POST")
                            status = if (current != null) "Stash updated 🌿" else "Stashed 🌿"
                            onStatus(status)
                            editing = null; name = ""; grams = ""; notes = ""
                            thc = ""; cbd = ""; terpenes = ""; pricePerGram = ""
                            refresh()
                        } catch (e: Exception) { status = e.message ?: "Save failed" }
                        busy = false
                    }
                }, colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF07130B))) {
                    Text(if (editing != null) "Save changes" else "Add to stash")
                }
                if (editing != null) {
                    OutlinedButton(onClick = {
                        editing = null; name = ""; grams = ""; notes = ""
                        thc = ""; cbd = ""; terpenes = ""; pricePerGram = ""
                    }) {
                        Text("Cancel edit", color = accent)
                    }
                }
            }
            if (status.isNotBlank()) Text(status, color = accent, fontSize = 12.sp)
            Spacer(Modifier.height(24.dp))
        }
    }
    if (showScanner) {
        LabelScannerSheet(token, api, accent,
            onDismiss = { showScanner = false; refresh() },
            onStatus = { status = it; onStatus(it) })
    }
}

private val DefaultSnacks = listOf(
    "Nachos 🧀", "Cereal bowl 🥣", "Grilled cheese 🥪", "Ice cream 🍨",
    "Pizza rolls 🍕", "Popcorn 🍿", "Gummy worms 🐛", "PB&J 🥜",
    "Quesadilla 🌮", "Milkshake 🥤", "Fruit + Tajín 🍉", "Ramen upgrade 🍜"
)

/** Renders the shareable sesh card PNG (1080x1350), mirroring web. */
internal fun renderSeshCard(
    vibe: SeshBudLogic.Vibe, strain: String, durationLabel: String
): Bitmap {
    val w = 1080; val h = 1350
    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val cx = android.graphics.Canvas(bitmap)
    val accentInt = android.graphics.Color.HSVToColor(floatArrayOf(vibe.hue.toFloat(), 0.65f, 0.35f))
    val amberInt = android.graphics.Color.HSVToColor(floatArrayOf(38f, 0.60f, 0.35f))
    val goldDarkInt = android.graphics.Color.HSVToColor(floatArrayOf(42f, 0.70f, 0.35f))
    val bgPaint = android.graphics.Paint().apply {
        shader = android.graphics.LinearGradient(
            0f, 0f, w.toFloat(), h.toFloat(),
            intArrayOf(accentInt, amberInt, goldDarkInt),
            floatArrayOf(0f, 0.55f, 1f), android.graphics.Shader.TileMode.CLAMP)
    }
    cx.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bgPaint)
    val rnd = java.util.Random(42)
    val dotPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    repeat(60) {
        dotPaint.color = android.graphics.Color.HSVToColor(
            128, floatArrayOf(floatArrayOf(140f, 42f, 18f, 8f)[rnd.nextInt(4)], 0.85f, 0.85f))
        cx.drawCircle(rnd.nextFloat() * w, rnd.nextFloat() * h, 2f + rnd.nextFloat() * 5f, dotPaint)
    }
    val orbPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        shader = android.graphics.RadialGradient(
            540f, 520f, 330f,
            intArrayOf(
                android.graphics.Color.HSVToColor(242, floatArrayOf(vibe.hue.toFloat(), 0.90f, 0.90f)),
                android.graphics.Color.HSVToColor(204, floatArrayOf(42f, 0.85f, 0.70f)),
                android.graphics.Color.HSVToColor(0, floatArrayOf(38f, 0.80f, 0.55f))),
            floatArrayOf(0f, 0.6f, 1f), android.graphics.Shader.TileMode.CLAMP)
    }
    cx.drawCircle(540f, 520f, 330f, orbPaint)
    val textPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = android.graphics.Paint.Align.CENTER
    }
    textPaint.color = android.graphics.Color.rgb(245, 197, 66)
    textPaint.typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
    textPaint.textSize = 92f
    cx.drawText("SeshBud", 540f, 210f, textPaint)
    textPaint.color = android.graphics.Color.rgb(238, 245, 239)
    textPaint.textSize = 44f
    cx.drawText("${vibe.emoji} ${vibe.name} vibe", 540f, 285f, textPaint)
    textPaint.textSize = 84f
    cx.drawText(strain.take(22), 540f, 940f, textPaint)
    textPaint.typeface = android.graphics.Typeface.DEFAULT
    textPaint.textSize = 44f
    textPaint.color = android.graphics.Color.rgb(207, 230, 210)
    cx.drawText(durationLabel, 540f, 1020f, textPaint)
    val dateLabel = SimpleDateFormat("EEEE, MMMM d", Locale.US).format(Date())
    cx.drawText(dateLabel, 540f, 1090f, textPaint)
    textPaint.color = android.graphics.Color.rgb(245, 197, 66)
    textPaint.typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
    textPaint.textSize = 38f
    cx.drawText("🌿 SeshBud AI", 540f, 1240f, textPaint)
    return bitmap
}


/**
 * 2.0.0 sesh card templates: Poster (original), Minimal Glass, Receipt,
 * Terpene Radar — with privacy toggles to hide mg / strain.
 */
internal fun renderSeshCardV2(
    vibe: SeshBudLogic.Vibe, strain: String, durationLabel: String,
    template: String = "Poster", mgLabel: String = "",
    terpenes: List<String> = emptyList(),
    hideMg: Boolean = false, hideStrain: Boolean = false
): Bitmap {
    val kind = V2Logic.normalizeCardTemplate(template)
    if (kind == "Poster" && !hideStrain && mgLabel.isBlank()) {
        return renderSeshCard(vibe, strain, durationLabel)
    }
    val w = 1080; val h = 1350
    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val cx = android.graphics.Canvas(bitmap)
    val lines = V2Logic.seshCardLines(strain, mgLabel, durationLabel, hideStrain, hideMg)
    val dateLabel = SimpleDateFormat("EEEE, MMMM d", Locale.US).format(Date())
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = android.graphics.Paint.Align.CENTER
    }
    fun bold(size: Float, color: Int) {
        paint.typeface = android.graphics.Typeface.create(
            android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
        paint.textSize = size; paint.color = color
    }
    fun regular(size: Float, color: Int) {
        paint.typeface = android.graphics.Typeface.DEFAULT
        paint.textSize = size; paint.color = color
    }
    val gold = android.graphics.Color.rgb(245, 197, 66)
    val cream = android.graphics.Color.rgb(238, 245, 239)
    val mint = android.graphics.Color.rgb(124, 242, 154)
    when (kind) {
        "Receipt" -> {
            cx.drawColor(android.graphics.Color.rgb(244, 238, 222))
            paint.typeface = android.graphics.Typeface.MONOSPACE
            paint.color = android.graphics.Color.rgb(38, 46, 38)
            paint.textSize = 64f
            cx.drawText("SESHBUD", 540f, 170f, paint)
            paint.textSize = 36f
            cx.drawText("*** sesh receipt ***", 540f, 240f, paint)
            val dash = android.graphics.Paint().apply {
                color = android.graphics.Color.rgb(120, 130, 115)
                strokeWidth = 4f
                pathEffect = android.graphics.DashPathEffect(floatArrayOf(18f, 14f), 0f)
            }
            cx.drawLine(90f, 300f, 990f, 300f, dash)
            var y = 410f
            paint.textAlign = android.graphics.Paint.Align.LEFT
            paint.textSize = 44f
            val rows = listOf(
                "VIBE" to "${vibe.emoji} ${vibe.name}",
                "ITEM" to lines.getOrElse(0) { "A good sesh" },
                "DOSE" to if (hideMg) "—" else mgLabel.ifBlank { "—" },
                "TIME" to durationLabel.ifBlank { "good vibes only" },
                "DATE" to dateLabel
            )
            rows.forEach { (label, value) ->
                cx.drawText(label, 110f, y, paint)
                paint.textAlign = android.graphics.Paint.Align.RIGHT
                cx.drawText(value.take(26), 970f, y, paint)
                paint.textAlign = android.graphics.Paint.Align.LEFT
                y += 92f
            }
            if (terpenes.isNotEmpty()) {
                paint.textSize = 36f
                cx.drawText("TERPENES", 110f, y + 20f, paint)
                cx.drawText(terpenes.joinToString(", ").take(38), 110f, y + 84f, paint)
            }
            cx.drawLine(90f, 1120f, 990f, 1120f, dash)
            paint.textAlign = android.graphics.Paint.Align.CENTER
            paint.textSize = 40f
            cx.drawText("THANK YOU · HYDRATE 💧", 540f, 1210f, paint)
            cx.drawText("🌿 SeshBud AI", 540f, 1280f, paint)
        }
        "Terpene Radar" -> {
            val bgPaint = android.graphics.Paint().apply {
                shader = android.graphics.LinearGradient(
                    0f, 0f, 0f, h.toFloat(),
                    intArrayOf(
                        android.graphics.Color.rgb(10, 26, 16),
                        android.graphics.Color.rgb(16, 36, 18)),
                    null, android.graphics.Shader.TileMode.CLAMP)
            }
            cx.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bgPaint)
            bold(88f, gold); cx.drawText("SeshBud", 540f, 170f, paint)
            regular(42f, cream)
            cx.drawText("${vibe.emoji} ${vibe.name} vibe · terpene radar", 540f, 240f, paint)
            val axes = terpenes.ifEmpty {
                listOf("Myrcene", "Limonene", "Caryophyllene", "Pinene", "Linalool")
            }.take(6)
            val centerX = 540f; val centerY = 650f; val radius = 330f
            val grid = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                style = android.graphics.Paint.Style.STROKE
                color = android.graphics.Color.argb(110, 124, 242, 154)
                strokeWidth = 3f
            }
            fun point(index: Int, scale: Float): Pair<Float, Float> {
                val angle = -Math.PI / 2 + index * 2 * Math.PI / axes.size
                return (centerX + kotlin.math.cos(angle).toFloat() * radius * scale) to
                    (centerY + kotlin.math.sin(angle).toFloat() * radius * scale)
            }
            listOf(0.33f, 0.66f, 1f).forEach { ring ->
                val path = android.graphics.Path()
                axes.indices.forEach { i ->
                    val (x, y) = point(i, ring)
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close(); cx.drawPath(path, grid)
            }
            axes.indices.forEach { i ->
                val (x, y) = point(i, 1f)
                cx.drawLine(centerX, centerY, x, y, grid)
                val (lx, ly) = point(i, 1.18f)
                regular(36f, mint)
                cx.drawText(axes[i].take(14), lx, ly + 12f, paint)
            }
            val shape = android.graphics.Path()
            axes.forEachIndexed { i, terpene ->
                val (x, y) = point(i, V2Logic.terpeneRadarValue(terpene, strain))
                if (i == 0) shape.moveTo(x, y) else shape.lineTo(x, y)
            }
            shape.close()
            cx.drawPath(shape, android.graphics.Paint(
                android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.argb(120, 245, 197, 66)
                style = android.graphics.Paint.Style.FILL
            })
            cx.drawPath(shape, android.graphics.Paint(
                android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = gold; style = android.graphics.Paint.Style.STROKE
                strokeWidth = 6f
            })
            bold(76f, cream)
            cx.drawText(lines.getOrElse(0) { "A good sesh" }.take(22), 540f, 1140f, paint)
            regular(42f, mint)
            cx.drawText(lines.drop(1).joinToString(" · ").ifBlank { dateLabel },
                540f, 1215f, paint)
            bold(36f, gold); cx.drawText("🌿 SeshBud AI", 540f, 1295f, paint)
        }
        "Minimal Glass" -> {
            val bgPaint = android.graphics.Paint().apply {
                shader = android.graphics.LinearGradient(
                    0f, 0f, w.toFloat(), h.toFloat(),
                    intArrayOf(
                        android.graphics.Color.rgb(7, 19, 11),
                        android.graphics.Color.rgb(18, 32, 16)),
                    null, android.graphics.Shader.TileMode.CLAMP)
            }
            cx.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bgPaint)
            val glass = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.argb(38, 220, 255, 230)
            }
            cx.drawRoundRect(110f, 250f, 970f, 1100f, 64f, 64f, glass)
            val rim = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                style = android.graphics.Paint.Style.STROKE
                color = android.graphics.Color.argb(140, 124, 242, 154)
                strokeWidth = 3f
            }
            cx.drawRoundRect(110f, 250f, 970f, 1100f, 64f, 64f, rim)
            bold(72f, gold); cx.drawText("SeshBud", 540f, 430f, paint)
            regular(40f, mint)
            cx.drawText("${vibe.emoji} ${vibe.name} vibe", 540f, 510f, paint)
            bold(84f, cream)
            cx.drawText(lines.getOrElse(0) { "A good sesh" }.take(20), 540f, 680f, paint)
            regular(44f, cream)
            var y = 770f
            lines.drop(1).forEach { line -> cx.drawText(line, 540f, y, paint); y += 70f }
            if (terpenes.isNotEmpty()) {
                regular(36f, mint)
                cx.drawText(terpenes.joinToString(" · ").take(40), 540f, y + 10f, paint)
            }
            regular(38f, android.graphics.Color.rgb(170, 200, 175))
            cx.drawText(dateLabel, 540f, 1020f, paint)
            bold(36f, gold); cx.drawText("🌿 SeshBud AI", 540f, 1240f, paint)
        }
        else -> {
            // Poster with privacy lines applied.
            val base = renderSeshCard(
                vibe, lines.getOrElse(0) { "A good sesh" },
                lines.drop(1).joinToString(" · ").ifBlank { durationLabel })
            cx.drawBitmap(base, 0f, 0f, null)
        }
    }
    return bitmap
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ToolkitScreen(
    token: String?, api: WpApi, accent: Color, vibe: SeshBudLogic.Vibe,
    activeStrain: String, seshDurationLabel: String, latestMood: Int?,
    edibleDefaultMinutes: Int = 120,
    cardTemplate: String = "Poster", hideMgOnCard: Boolean = false,
    hideStrainOnCard: Boolean = false, doseMgLabel: String = "",
    cardTerpenes: String = "",
    onCardPrefs: (String, Boolean, Boolean) -> Unit = { _, _, _ -> },
    onBack: () -> Unit,
    onChatVerdict: (String) -> Unit,
    onArtGenerated: (Bitmap, String) -> Unit,
    onStatus: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("seshbud_prefs", Context.MODE_PRIVATE) }
    var status by remember { mutableStateOf("") }

    // --- edible timer ---
    var edibleMinutes by remember(edibleDefaultMinutes) {
        mutableStateOf(edibleDefaultMinutes.toString())
    }
    var edibleEndMs by remember { mutableStateOf<Long?>(null) }
    var edibleLeftSec by remember(edibleDefaultMinutes) {
        mutableStateOf(edibleDefaultMinutes * 60L)
    }
    val notifPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()) { /* best-effort */ }
    LaunchedEffect(edibleEndMs) {
        val end = edibleEndMs ?: return@LaunchedEffect
        while (true) {
            val left = maxOf(0L, (end - System.currentTimeMillis()) / 1000)
            edibleLeftSec = left
            if (left <= 0L) {
                edibleEndMs = null
                status = "🍬 Edible wait complete — check in with yourself before taking more."
                onStatus(status)
                break
            }
            delay(1000)
        }
    }

    // --- munchie roulette deluxe ---
    var favorites by remember {
        mutableStateOf(
            try {
                val raw = prefs.getString("munchie_favorites", null)
                if (raw == null) DefaultSnacks else {
                    val arr = JSONArray(raw)
                    (0 until arr.length()).map { arr.getString(it) }
                }
            } catch (_: Exception) { DefaultSnacks }
        )
    }
    fun saveFavorites(list: List<String>) {
        favorites = list
        prefs.edit().putString("munchie_favorites", JSONArray(list).toString()).apply()
    }
    var favInput by remember { mutableStateOf("") }
    var rouletteOut by remember { mutableStateOf("🎰") }
    var roulettePick by remember { mutableStateOf<String?>(null) }
    var spinning by remember { mutableStateOf(false) }

    // --- box breathing (shared with wind-down) ---
    var breathing by remember { mutableStateOf(false) }
    var breathPhaseIdx by remember { mutableIntStateOf(0) }
    var breathCycles by remember { mutableIntStateOf(0) }
    val breathPhases = listOf("Breathe in…", "Hold…", "Breathe out…", "Hold…")
    LaunchedEffect(breathing) {
        if (!breathing) return@LaunchedEffect
        var i = 0
        while (true) {
            breathPhaseIdx = i % 4
            if (i > 0 && i % 4 == 0) breathCycles++
            i++
            delay(4000)
        }
    }
    val breathScale by animateFloatAsState(
        targetValue = if (breathing && (breathPhaseIdx == 0 || breathPhaseIdx == 1)) 1.7f else 1f,
        animationSpec = tween(3800), label = "breathScale")

    // --- vibe playlists ---
    var playlists by remember {
        mutableStateOf(
            try {
                val obj = JSONObject(prefs.getString("vibe_playlists", "{}") ?: "{}")
                SeshBudLogic.vibes.associate { it.name to obj.optString(it.name) }
            } catch (_: Exception) { SeshBudLogic.vibes.associate { it.name to "" } }
        )
    }
    fun savePlaylist(vibeName: String, url: String) {
        playlists = playlists + (vibeName to url)
        prefs.edit().putString("vibe_playlists", JSONObject(playlists).toString()).apply()
    }

    // --- sesh card (2.0 templates + privacy) ---
    var cardBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var cardTemplateState by remember(cardTemplate) {
        mutableStateOf(V2Logic.normalizeCardTemplate(cardTemplate)) }
    var hideMgState by remember(hideMgOnCard) { mutableStateOf(hideMgOnCard) }
    var hideStrainState by remember(hideStrainOnCard) {
        mutableStateOf(hideStrainOnCard) }

    // --- strain battle ---
    var journal by remember { mutableStateOf(listOf<Triple<String, Int, String>>()) }
    var battleA by remember { mutableIntStateOf(0) }
    var battleB by remember { mutableIntStateOf(1) }
    LaunchedEffect(token) {
        try {
            val arr = api("/v1/strains", null, token, "GET").optJSONArray("strains") ?: JSONArray()
            journal = (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Triple(o.optString("strain"), o.optInt("rating", 0), o.optString("effects"))
            }
            if (journal.size > 1) battleB = 1
        } catch (_: Exception) { /* battle needs journal */ }
    }

    // --- daily themed art ---
    var artBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var artBusy by remember { mutableStateOf(false) }
    var stashStrain by remember { mutableStateOf("") }
    LaunchedEffect(token) {
        try {
            val items = parseStashItems(api("/v1/stash", null, token, "GET"))
            stashStrain = items.firstOrNull()?.strain ?: ""
        } catch (_: Exception) { /* optional */ }
    }

    // --- sleepy wind-down ---
    var windMinutes by remember { mutableIntStateOf(20) }
    var windEndMs by remember { mutableStateOf<Long?>(null) }
    var windLeftMs by remember { mutableLongStateOf(0L) }
    LaunchedEffect(windEndMs) {
        val end = windEndMs ?: return@LaunchedEffect
        breathing = true
        while (true) {
            val left = maxOf(0L, end - System.currentTimeMillis())
            windLeftMs = left
            if (left <= 0L) {
                breathing = false
                status = "Lights out. Sleep well. 🌙"
                break
            }
            delay(1000)
        }
    }
    val windProgress = if (windEndMs == null) 0f
        else (1f - windLeftMs.toFloat() / (windMinutes * 60_000f)).coerceIn(0f, 1f)

    Box(Modifier.fillMaxSize()) {
        Scaffold(containerColor = Color.Transparent, topBar = {
            TopAppBar(title = { Text("Toolkit 🧰", color = ConceptText) },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back", color = accent) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = WpNight))
        }) { pad ->
            Column(
                Modifier.fillMaxSize().padding(pad).padding(18.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                WpSectionTitle("SESH TOOLS · ${vibe.emoji} ${vibe.name.uppercase()} VIBE", accent)
                if (status.isNotBlank()) Text(status, color = accent, fontSize = 12.sp)

                // Edible wait timer
                WpCard {
                    Text("Edible wait timer 🍬", color = ConceptText, fontWeight = FontWeight.Bold)
                    Text(fmtClock(edibleLeftSec), color = accent, fontSize = 36.sp, fontWeight = FontWeight.Black)
                    if (edibleEndMs != null) {
                        val total = (edibleMinutes.toLongOrNull() ?: edibleDefaultMinutes.toLong()) * 60
                        LinearProgressIndicator(
                            progress = { if (total > 0) 1f - edibleLeftSec.toFloat() / total else 0f },
                            modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                            color = accent, trackColor = GlassBorder)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(edibleMinutes,
                            { edibleMinutes = it.filter { c -> c.isDigit() } },
                            Modifier.width(120.dp), label = { Text("Wait minutes") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                        Button(onClick = {
                            if (edibleEndMs != null) {
                                edibleEndMs = null
                                cancelEdibleNotification(context)
                                edibleLeftSec = (edibleMinutes.toLongOrNull() ?: edibleDefaultMinutes.toLong()) * 60
                            } else {
                                val mins = (edibleMinutes.toLongOrNull() ?: edibleDefaultMinutes.toLong()).coerceIn(1, 720)
                                edibleMinutes = mins.toString()
                                if (Build.VERSION.SDK_INT >= 33 &&
                                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                                        != PackageManager.PERMISSION_GRANTED) {
                                    notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                                edibleLeftSec = mins * 60
                                edibleEndMs = System.currentTimeMillis() + mins * 60_000
                                showEdibleNotification(context, mins.toInt())
                            }
                        }, colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF07130B))) {
                            Text(if (edibleEndMs != null) "Cancel" else "Start wait")
                        }
                    }
                    Text("You'll get a notification when the wait is up. Start low, go slow.",
                        color = WpMuted, fontSize = 11.sp)
                }

                // Munchie roulette deluxe
                WpCard {
                    Text("Munchie roulette deluxe 🎰", color = ConceptText, fontWeight = FontWeight.Bold)
                    Text(rouletteOut, color = accent, fontSize = 26.sp, fontWeight = FontWeight.Black)
                    Button(enabled = !spinning, onClick = {
                        val pool = favorites.ifEmpty { DefaultSnacks }
                        spinning = true; roulettePick = null
                        scope.launch {
                            repeat(17) {
                                rouletteOut = pool.random()
                                delay(80)
                            }
                            roulettePick = rouletteOut
                            spinning = false
                            status = "Roulette says: $rouletteOut. No arguments. 🍽️"
                        }
                    }, colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF07130B))) {
                        Text(if (spinning) "Spinning…" else "Spin")
                    }
                    val pick = roulettePick
                    if (pick != null) {
                        val query = URLEncoder.encode(
                            pick.replace(Regex("[^\\p{L}\\p{N} ]"), "").trim(), "UTF-8")
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(onClick = { openUrl(context, "https://www.doordash.com/search/store/$query") },
                                contentPadding = PaddingValues(horizontal = 8.dp)) {
                                Text("DoorDash", color = accent, fontSize = 11.sp)
                            }
                            OutlinedButton(onClick = { openUrl(context, "https://www.ubereats.com/search?q=$query") },
                                contentPadding = PaddingValues(horizontal = 8.dp)) {
                                Text("Uber Eats", color = accent, fontSize = 11.sp)
                            }
                            OutlinedButton(onClick = { openUrl(context, "https://www.google.com/maps/search/$query+near+me") },
                                contentPadding = PaddingValues(horizontal = 8.dp)) {
                                Text("Maps", color = accent, fontSize = 11.sp)
                            }
                        }
                    }
                    Text("Your favorites", color = WpMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    favorites.forEachIndexed { index, fav ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(fav, color = ConceptText, fontSize = 13.sp, modifier = Modifier.weight(1f))
                            TextButton(onClick = {
                                saveFavorites(favorites.filterIndexed { i, _ -> i != index })
                            }) { Text("✕", color = WpRed, fontSize = 12.sp) }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(favInput, { favInput = it }, Modifier.weight(1f),
                            label = { Text("Add a favorite") }, singleLine = true)
                        Button(enabled = favInput.isNotBlank(), onClick = {
                            saveFavorites(favorites + favInput.trim())
                            favInput = ""
                        }, colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF07130B))) {
                            Text("Add")
                        }
                    }
                }

                // Box breathing
                WpCard {
                    Text("Box breathing 🫁", color = ConceptText, fontWeight = FontWeight.Bold)
                    Box(Modifier.fillMaxWidth().height(150.dp), contentAlignment = Alignment.Center) {
                        Box(
                            Modifier.size(72.dp)
                                .graphicsLayer(scaleX = breathScale, scaleY = breathScale)
                                .background(accent.copy(alpha = 0.85f), CircleShape)
                        )
                    }
                    Text(if (breathing) breathPhases[breathPhaseIdx] else "4 · 4 · 4 · 4 — tap start",
                        color = ConceptText, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Text("Cycles: $breathCycles", color = WpMuted, fontSize = 11.sp)
                    Button(onClick = { breathing = !breathing },
                        colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF07130B))) {
                        Text(if (breathing) "Stop breathing" else "Start breathing")
                    }
                }

                // Sleepy wind-down
                WpCard {
                    Text("Sleepy wind-down 🌙", color = ConceptText, fontWeight = FontWeight.Bold)
                    Text("Dims the screen slowly, starts box breathing, counts down to lights out. Best with the Sleepy vibe.",
                        color = WpMuted, fontSize = 11.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(10, 20, 30, 45).forEach { mins ->
                            FilterChip(selected = windMinutes == mins, onClick = { windMinutes = mins },
                                label = { Text("${mins}m") })
                        }
                    }
                    Button(onClick = {
                        windLeftMs = windMinutes * 60_000L
                        windEndMs = System.currentTimeMillis() + windMinutes * 60_000L
                        status = "Wind-down started 🌙"
                    }, colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF07130B))) {
                        Text("Start wind-down")
                    }
                }

                // Vibe playlists
                WpCard {
                    Text("Vibe playlists 🎧", color = ConceptText, fontWeight = FontWeight.Bold)
                    Text(when {
                        latestMood != null && latestMood <= 2 ->
                            "Mood's been low ($latestMood/5) — a mellow playlist might help. Paste a Spotify/YouTube link per vibe."
                        latestMood != null && latestMood >= 4 ->
                            "Mood's up ($latestMood/5) — match it with something bright. Paste a Spotify/YouTube link per vibe."
                        else -> "Paste a Spotify or YouTube playlist link per vibe — saved on this device."
                    }, color = WpMuted, fontSize = 11.sp)
                    SeshBudLogic.vibes.forEach { v ->
                        var field by remember(v.name, playlists[v.name]) {
                            mutableStateOf(playlists[v.name] ?: "")
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("${v.emoji} ${v.name}", color = ConceptText, fontSize = 13.sp,
                                fontWeight = if (v.name == vibe.name) FontWeight.Bold else FontWeight.Normal)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(field, { field = it }, Modifier.weight(1f),
                                    label = { Text("Spotify/YouTube URL") }, singleLine = true)
                                Button(enabled = field.isNotBlank(), onClick = {
                                    val url = field.trim()
                                    if (!url.startsWith("https://")) {
                                        status = "Playlist link must start with https://"
                                    } else {
                                        savePlaylist(v.name, url)
                                        status = "${v.name} playlist saved 🎧"
                                    }
                                }, colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF07130B)),
                                    contentPadding = PaddingValues(horizontal = 10.dp)) {
                                    Text("Save", fontSize = 12.sp)
                                }
                                OutlinedButton(enabled = (playlists[v.name] ?: "").isNotBlank(),
                                    onClick = { openUrl(context, playlists[v.name] ?: "") },
                                    contentPadding = PaddingValues(horizontal = 10.dp)) {
                                    Text("Open", color = accent, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }

                // Sesh card
                WpCard {
                    Text("Sesh card 🌿", color = ConceptText, fontWeight = FontWeight.Bold)
                    Text("A shareable card with your strain, vibe and sesh time. " +
                        "Pick a template; hide mg/strain for privacy.",
                        color = WpMuted, fontSize = 11.sp)
                    Row(Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        V2Logic.seshCardTemplates.forEach { template ->
                            FilterChip(selected = cardTemplateState == template,
                                onClick = {
                                    cardTemplateState = template
                                    onCardPrefs(template, hideMgState, hideStrainState)
                                }, label = { Text(template, fontSize = 11.sp) })
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = hideMgState, onClick = {
                            hideMgState = !hideMgState
                            onCardPrefs(cardTemplateState, hideMgState, hideStrainState)
                        }, label = { Text("Hide mg", fontSize = 11.sp) })
                        FilterChip(selected = hideStrainState, onClick = {
                            hideStrainState = !hideStrainState
                            onCardPrefs(cardTemplateState, hideMgState, hideStrainState)
                        }, label = { Text("Hide strain", fontSize = 11.sp) })
                    }
                    Button(onClick = {
                        val strain = activeStrain.ifBlank { stashStrain }.ifBlank { "Mystery strain" }
                        cardBitmap = renderSeshCardV2(
                            vibe, strain, seshDurationLabel,
                            template = cardTemplateState, mgLabel = doseMgLabel,
                            terpenes = V2Logic.parseTerpenes(cardTerpenes),
                            hideMg = hideMgState, hideStrain = hideStrainState)
                    }, colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF07130B))) {
                        Text("Make my sesh card")
                    }
                    cardBitmap?.let { bitmap ->
                        Image(bitmap.asImageBitmap(), contentDescription = "Your sesh card",
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)),
                            contentScale = ContentScale.FillWidth)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = {
                                try { status = wpSaveBitmap(context, bitmap, png = true) }
                                catch (e: Exception) { status = e.message ?: "Save failed" }
                            }) { Text("Save PNG", color = accent, fontSize = 12.sp) }
                            OutlinedButton(onClick = {
                                try { wpShareBitmap(context, bitmap, png = true) }
                                catch (e: Exception) { status = e.message ?: "Share failed" }
                            }) { Text("Share", color = accent, fontSize = 12.sp) }
                        }
                    }
                }

                // Strain battle
                WpCard {
                    Text("Strain battle ⚔️", color = ConceptText, fontWeight = FontWeight.Bold)
                    if (journal.size < 2) {
                        Text("Log at least two strains in your Journal to battle them here.",
                            color = WpMuted, fontSize = 12.sp)
                    } else {
                        val a = journal[battleA.coerceIn(0, journal.size - 1)]
                        val b = journal[battleB.coerceIn(0, journal.size - 1)]
                        listOf("A" to battleA, "B" to battleB).forEach { (label, selected) ->
                            Text("Fighter $label", color = WpMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            Row(Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                journal.forEachIndexed { index, entry ->
                                    FilterChip(selected = selected == index, onClick = {
                                        if (label == "A") battleA = index else battleB = index
                                    }, label = { Text("${entry.first} (${entry.second}/5)", fontSize = 11.sp) })
                                }
                            }
                        }
                        Text("${a.first}: ${a.second}/5${if (a.third.isNotBlank()) " — ${a.third}" else ""}  ⚔️  " +
                            "${b.first}: ${b.second}/5${if (b.third.isNotBlank()) " — ${b.third}" else ""}",
                            color = ConceptText, fontSize = 12.sp)
                        Button(onClick = {
                            onChatVerdict(
                                "Strain battle! ${a.first} (I rated it ${a.second}/5" +
                                    (if (a.third.isNotBlank()) ", effects: ${a.third}" else "") +
                                    ") vs ${b.first} (${b.second}/5" +
                                    (if (b.third.isNotBlank()) ", effects: ${b.third}" else "") +
                                    "). For a ${vibe.name.lowercase()} vibe tonight, who wins and why? Keep it fun.")
                        }, colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF07130B))) {
                            Text("Ask SeshBud for the verdict")
                        }
                    }
                }

                // Daily themed art
                WpCard {
                    Text("Daily themed art ✨", color = ConceptText, fontWeight = FontWeight.Bold)
                    Text("One tap: poster art from your ${vibe.name.lowercase()} vibe" +
                        (if (activeStrain.isNotBlank() || stashStrain.isNotBlank())
                            " + ${activeStrain.ifBlank { stashStrain }}" else "") +
                        ", auto-saved to your cloud vault.",
                        color = WpMuted, fontSize = 11.sp)
                    Button(enabled = !artBusy, onClick = {
                        artBusy = true
                        scope.launch {
                            try {
                                val strain = activeStrain.ifBlank { stashStrain }.ifBlank { "cosmic bud" }
                                val day = SimpleDateFormat("EEEE", Locale.US).format(Date())
                                val prompt = "Maximalist poster art: a cannabis bud mascot with gold headphones, " +
                                    "${vibe.name.lowercase()} mood, inspired by $strain, neon green amber and gold, " +
                                    "smoke swirls, $day energy, rich detail, no text"
                                val result = api("/v1/images/generate", JSONObject().put("prompt", prompt), token, "POST")
                                val bytes = Base64.decode(result.getString("imageBase64"), Base64.DEFAULT)
                                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                                    ?: throw IllegalStateException("The generated image could not be decoded.")
                                artBitmap = bitmap
                                val note = if (!result.isNull("galleryId") &&
                                    result.optString("galleryId").isNotBlank())
                                    "Daily art saved to your cloud vault ☁" else "Daily art saved on this device."
                                onArtGenerated(bitmap, note)
                                status = note
                            } catch (e: Exception) { status = e.message ?: "Art generation failed" }
                            artBusy = false
                        }
                    }, colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF07130B))) {
                        Text(if (artBusy) "Painting… 🎨" else "✨ Make today's art")
                    }
                    artBitmap?.let { bitmap ->
                        Image(bitmap.asImageBitmap(), contentDescription = "Daily themed art",
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)),
                            contentScale = ContentScale.FillWidth)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = {
                                try { status = wpSaveBitmap(context, bitmap) }
                                catch (e: Exception) { status = e.message ?: "Save failed" }
                            }) { Text("Save to phone", color = accent, fontSize = 12.sp) }
                            OutlinedButton(onClick = {
                                try { wpShareBitmap(context, bitmap) }
                                catch (e: Exception) { status = e.message ?: "Share failed" }
                            }) { Text("Share", color = accent, fontSize = 12.sp) }
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }

        // Sleepy wind-down overlay: progressive dim + breathing + countdown.
        if (windEndMs != null) {
            Box(
                Modifier.fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.25f + windProgress * 0.70f)),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Box(
                        Modifier.size(84.dp)
                            .graphicsLayer(scaleX = breathScale, scaleY = breathScale)
                            .background(accent.copy(alpha = 0.9f), CircleShape)
                    )
                    Text(if (windLeftMs <= 0) "Lights out. Sleep well. 🌙"
                        else breathPhases[breathPhaseIdx],
                        color = ConceptText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text(fmtClock(windLeftMs / 1000), color = WpGold,
                        fontSize = 34.sp, fontWeight = FontWeight.Black)
                    Text("Dimming slowly… breathe with the orb.", color = WpMuted, fontSize = 12.sp)
                    OutlinedButton(onClick = {
                        windEndMs = null
                        breathing = false
                        status = "Wind-down cancelled."
                    }) { Text("Cancel wind-down", color = accent) }
                }
            }
        }
    }
}
