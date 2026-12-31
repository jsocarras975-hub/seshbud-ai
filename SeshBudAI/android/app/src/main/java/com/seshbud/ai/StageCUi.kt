package com.seshbud.ai

/**
 * 2.9.0 Stage C tool pages: terpene fingerprint + menu ranking,
 * procedural soundscapes, QR-photo / PDF COA, plus the Settings
 * email-verification section.
 *
 * Honesty rules: terpene notes are anecdotal, sample sizes are
 * shown, nothing fetches until Juan confirms the destination,
 * QR reading is snap-or-pick a photo (no live preview — stated
 * plainly), and the live 2.1.0 server gaps degrade in plain words.
 * Palette: emerald/gold/amber/cream/red only, incl. emoji choices.
 */

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Pending verify-email deep-link token (consumed by MainActivity). */
internal object VerifyEmailBus {
    val pendingToken = mutableStateOf<String?>(null)
}

@Composable
private fun StageCPrimaryButton(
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
private fun StageCChip(
    label: String, selected: Boolean, accent: Color, onClick: () -> Unit
) {
    FilterChip(
        selected = selected, onClick = onClick,
        label = { Text(label, fontSize = 12.sp) },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = accent,
            selectedLabelColor = Color(0xFF07130B),
            containerColor = GlassPanel,
            labelColor = ConceptText),
        border = FilterChipDefaults.filterChipBorder(
            enabled = true, selected = selected,
            borderColor = GlassBorder, selectedBorderColor = accent))
}

@Composable
private fun StageCStatus(status: String, accent: Color) {
    if (status.isNotBlank()) {
        Text(status, color = accent, fontSize = 12.sp,
            fontWeight = FontWeight.Bold, lineHeight = 17.sp)
    }
}

// --- terpene fingerprint + menu ranking -----------------------------------

private fun strainSamplesFromJson(arr: JSONArray):
    List<StageCLogic.StrainSample> =
    (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        val terpRaw = o.opt("terpenes")
        val terpenes = when (terpRaw) {
            is JSONArray -> (0 until terpRaw.length())
                .map { terpRaw.optString(it) }
            null, JSONObject.NULL -> emptyList()
            else -> V2Logic.parseTerpenes(terpRaw.toString())
        }
        fun num(vararg keys: String): Double? {
            for (key in keys) {
                if (o.has(key) && !o.isNull(key)) {
                    val v = o.optDouble(key, Double.NaN)
                    if (!v.isNaN()) return v
                }
            }
            return null
        }
        StageCLogic.StrainSample(
            name = o.optString("strain").ifBlank { o.optString("strainName") },
            rating = o.optInt("rating", 0),
            effects = o.optString("effects"),
            terpenes = terpenes,
            thcPercent = num("thcPercent", "thc_percent"))
    }

@Composable
internal fun TerpeneMenuPage(
    accent: Color,
    token: String?,
    api: WpApi,
    stashItems: List<StashItem>,
    onStatus: (String) -> Unit
) {
    val context = LocalContext.current
    var samples by remember { mutableStateOf<List<StageCLogic.StrainSample>?>(null) }
    var loadStatus by remember { mutableStateOf("Reading your journal…") }
    var menuText by remember { mutableStateOf("") }
    var ranked by remember {
        mutableStateOf<List<StageCLogic.RankedMenuItem>>(emptyList())
    }
    var menuStatus by remember { mutableStateOf("") }

    LaunchedEffect(token) {
        samples = null
        loadStatus = "Reading your journal…"
        val fromServer = try {
            val result = api("/v1/strains", null, token, "GET")
            strainSamplesFromJson(
                result.optJSONArray("strains") ?: JSONArray())
        } catch (_: Exception) { null }
        if (fromServer != null) {
            samples = fromServer
            loadStatus = ""
        } else {
            // Offline: the cached journal the Journal screen keeps.
            val cached = OfflineStore.cachedJson(
                context, "journal_" + OfflineStore.accountScope(token))
            val parsed = try {
                cached?.let {
                    strainSamplesFromJson(
                        JSONObject(it).optJSONArray("strains")
                            ?: JSONArray())
                }
            } catch (_: Exception) { null }
            samples = parsed ?: emptyList()
            loadStatus = if (parsed != null)
                "Offline — fingerprint from your cached journal."
            else
                "Couldn't read your journal (offline, no cache yet). " +
                    "Menu value ranking still works below."
        }
    }

    // Stash items carry terpenes but no rating — they can't vote,
    // so they're only named, never counted into the fingerprint.
    val fingerprint = remember(samples) {
        samples?.let { StageCLogic.fingerprint(it) }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            "Your terpene fingerprint comes from strains you rated " +
                "in your Journal, weighted by stars. Terpene notes " +
                "are anecdotal — a pattern in your own logs, not a " +
                "promise of effects. Adults 21+.",
            color = ConceptMuted, fontSize = 12.sp, lineHeight = 17.sp)
        StageCStatus(loadStatus, accent)
        val fp = fingerprint
        if (fp == null) {
            Text("Loading…", color = ConceptMuted, fontSize = 13.sp)
        } else {
            Surface(
                color = GlassPanel, shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, GlassBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("🍋 Your fingerprint",
                        color = ConceptText, fontSize = 15.sp,
                        fontWeight = FontWeight.Bold)
                    Text(fp.honestyLabel, color = ConceptMuted,
                        fontSize = 12.sp, lineHeight = 17.sp)
                    if (fp.dominant.isNotEmpty()) {
                        fp.dominant.forEach { weight ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(weight.terpene, color = ConceptText,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(1f))
                                Text(
                                    "${(weight.score * 100).toInt()}% · " +
                                        "in ${weight.likedCount} liked",
                                    color = accent, fontSize = 12.sp)
                            }
                            LinearProgressIndicator(
                                progress = { weight.score.toFloat() },
                                modifier = Modifier.fillMaxWidth()
                                    .height(6.dp),
                                color = accent,
                                trackColor = GlassBorder)
                        }
                    }
                    if (fp.effectTendencies.isNotEmpty()) {
                        Text(
                            "Effects you tend to write on 4–5★ strains: " +
                                fp.effectTendencies.joinToString(", ") {
                                    "${it.first} (${it.second}×)"
                                } + ". Your words, not a medical claim.",
                            color = ConceptMuted, fontSize = 12.sp,
                            lineHeight = 17.sp)
                    }
                    fp.avgLikedThcPercent?.let {
                        Text(
                            "THC on your liked strains averages about " +
                                "${StageCLogic.trimPercent(it)}% " +
                                "(as logged).",
                            color = ConceptMuted, fontSize = 12.sp)
                    }
                    if (stashItems.any { it.terpenes.isNotBlank() }) {
                        Text(
                            "Stash terpenes aren't counted — no rating, " +
                                "no vote. Rate strains in your Journal " +
                                "to sharpen this.",
                            color = ConceptMuted, fontSize = 11.sp,
                            lineHeight = 16.sp)
                    }
                }
            }

            Text("Rank a dispensary menu", color = ConceptText,
                fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text(
                "Paste the menu, one item per line — name, THC%, " +
                    "terpenes, price and weight where listed, e.g. " +
                    "\"Blue Dream | THC 24% | myrcene, pinene | " +
                    "\$35 / 3.5g\". Ranking is fit (70%) + " +
                    "price-per-gram value (30%). THC% is shown, " +
                    "never scored.",
                color = ConceptMuted, fontSize = 12.sp, lineHeight = 17.sp)
            OutlinedTextField(
                menuText, { menuText = it },
                Modifier.fillMaxWidth(), minLines = 4,
                label = { Text("Paste menu text") },
                placeholder = {
                    Text("Strain name | THC 22% | limonene | \$30 / 3.5g")
                })
            StageCPrimaryButton("Rank this menu", accent,
                modifier = Modifier.fillMaxWidth()) {
                if (menuText.isBlank()) {
                    menuStatus = "Paste a menu first — one item per line."
                    ranked = emptyList()
                    return@StageCPrimaryButton
                }
                val parse = StageCLogic.parseMenu(menuText)
                ranked = StageCLogic.rankMenu(fp, parse.items)
                menuStatus = buildString {
                    append("Ranked ${parse.items.size} item")
                    append(if (parse.items.size == 1) "" else "s")
                    append(".")
                    if (parse.skippedLines.isNotEmpty()) {
                        append(" Couldn't read ${parse.skippedLines.size} " +
                            "line(s): " +
                            parse.skippedLines.take(3)
                                .joinToString(" · ") { "\"$it\"" } +
                            " — check those by eye.")
                    }
                    if (!fp.enoughData) {
                        append(" Fit isn't scored yet (thin " +
                            "fingerprint) — this is value order only.")
                    }
                }
                onStatus(menuStatus)
            }
            StageCStatus(menuStatus, accent)
            ranked.forEachIndexed { index, entry ->
                Surface(
                    color = GlassPanel, shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(
                        1.dp,
                        if (index == 0 && entry.totalScore != null) accent
                        else GlassBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "${index + 1}. ${entry.item.name}",
                                color = ConceptText, fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f))
                            Text(
                                entry.totalScore?.let { "$it/100" }
                                    ?: "unranked",
                                color = accent, fontSize = 13.sp,
                                fontWeight = FontWeight.Bold)
                        }
                        val facts = listOfNotNull(
                            entry.item.thcPercent?.let {
                                "THC ${StageCLogic.trimPercent(it)}%"
                            },
                            entry.item.terpenes.takeIf { it.isNotEmpty() }
                                ?.joinToString(", ") {
                                    it.replaceFirstChar { c -> c.uppercase() }
                                },
                            if (entry.item.price != null) {
                                "\$${"%.2f".format(entry.item.price)}" +
                                    (entry.item.grams?.let {
                                        " / ${trimNum(it)}g"
                                    } ?: "")
                            } else null
                        )
                        if (facts.isNotEmpty()) {
                            Text(facts.joinToString(" · "),
                                color = ConceptMuted, fontSize = 12.sp)
                        }
                        entry.why.forEach { line ->
                            Text("• $line", color = ConceptMuted,
                                fontSize = 12.sp, lineHeight = 17.sp)
                        }
                    }
                }
            }
        }
    }
}

// --- procedural soundscapes -------------------------------------------------

@Composable
internal fun SoundscapePage(
    accent: Color,
    onOpenTool: (String) -> Unit,
    onStatus: (String) -> Unit
) {
    val context = LocalContext.current
    val player by SoundscapePlayer.state
    var kind by remember { mutableStateOf(player.kind) }
    var timerMinutes by remember { mutableIntStateOf(player.timerMinutes) }
    var volume by remember { mutableFloatStateOf(player.volume) }
    val notifPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) {
            onStatus("Notifications are off — the soundscape still " +
                "plays, but its Stop button lives here in the app.")
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            "Generated live on your phone — no audio files, works " +
                "offline. It keeps playing with the screen off and " +
                "while you use breathing, wind-down or Ground Me. " +
                "Heads up: generated sound still uses battery, so " +
                "the sleep timer is your friend.",
            color = ConceptMuted, fontSize = 12.sp, lineHeight = 17.sp)
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            StageCLogic.SoundscapeKind.entries.forEach { option ->
                StageCChip(option.label, kind == option, accent) {
                    kind = option
                    if (player.playing) {
                        SoundscapePlayer.play(
                            context, option, volume, timerMinutes)
                        onStatus("Switched to ${option.label.lowercase()}.")
                    }
                }
            }
        }
        Text(kind.blurb, color = ConceptMuted, fontSize = 12.sp)
        Text("Sleep timer", color = ConceptMuted, fontSize = 12.sp,
            fontWeight = FontWeight.Bold)
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(0, 10, 20, 30, 45, 60).forEach { minutes ->
                StageCChip(
                    if (minutes == 0) "Off" else "$minutes min",
                    timerMinutes == minutes, accent) {
                    timerMinutes = minutes
                    if (player.playing) {
                        onStatus("Timer applies from the next Play — " +
                            "tap Play to restart with it now.")
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Volume", color = ConceptMuted, fontSize = 12.sp,
                fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(10.dp))
            Slider(
                value = volume,
                onValueChange = {
                    volume = StageCLogic.clampVolume(it)
                    SoundscapePlayer.setVolume(context, volume)
                },
                valueRange = 0f..1f,
                modifier = Modifier.weight(1f))
            Text("${(volume * 100).toInt()}%", color = accent,
                fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StageCPrimaryButton(
                when {
                    player.playing && player.paused -> "▶ Resume"
                    player.playing -> "↻ Restart"
                    else -> "▶ Play ${kind.label.lowercase()}"
                },
                accent, modifier = Modifier.weight(1f)) {
                if (player.playing && player.paused &&
                    player.kind == kind) {
                    SoundscapePlayer.resume(context)
                } else {
                    if (android.os.Build.VERSION.SDK_INT >= 33) {
                        notifPermission.launch(
                            android.Manifest.permission.POST_NOTIFICATIONS)
                    }
                    SoundscapePlayer.play(
                        context, kind, volume, timerMinutes)
                }
            }
            if (player.playing && !player.paused) {
                OutlinedButton(
                    onClick = { SoundscapePlayer.pause(context) },
                    modifier = Modifier.weight(1f).heightIn(min = 52.dp)
                ) { Text("⏸ Pause", color = accent) }
            }
            if (player.playing) {
                OutlinedButton(
                    onClick = { SoundscapePlayer.stop(context) },
                    modifier = Modifier.weight(1f).heightIn(min = 52.dp)
                ) { Text("⏹ Stop", color = accent) }
            }
        }
        StageCStatus(player.status, accent)
        player.remainingSeconds?.let { remaining ->
            if (player.playing) {
                Text(
                    "Fades out in ${ToolkitLogic.remainingLabel(remaining)}" +
                        if (player.paused) " (paused — timer held)" else "",
                    color = ConceptMuted, fontSize = 12.sp)
            }
        }
        Text("Mix it with", color = ConceptMuted, fontSize = 12.sp,
            fontWeight = FontWeight.Bold)
        Text(
            "Start a soundscape, then open one of these — the sound " +
                "keeps playing underneath.",
            color = ConceptMuted, fontSize = 12.sp, lineHeight = 17.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { onOpenTool("box-breathing") },
                modifier = Modifier.weight(1f).heightIn(min = 52.dp)
            ) { Text("🫁 Breathing", color = accent, fontSize = 12.sp) }
            OutlinedButton(
                onClick = { onOpenTool("wind-down") },
                modifier = Modifier.weight(1f).heightIn(min = 52.dp)
            ) { Text("🌙 Wind-down", color = accent, fontSize = 12.sp) }
            OutlinedButton(
                onClick = { onOpenTool("groundme") },
                modifier = Modifier.weight(1f).heightIn(min = 52.dp)
            ) { Text("🧘 Ground Me", color = accent, fontSize = 12.sp) }
        }
    }
}

// --- QR-photo / PDF COA ------------------------------------------------------

/** Decode a QR code from a bitmap with ZXing (offline, no Play services). */
internal fun decodeQrBitmap(bitmap: Bitmap): String? {
    // Cap the working size for small phones; QR codes read fine here.
    val maxDim = 1600
    val scale = minOf(1f, maxDim.toFloat() /
        maxOf(bitmap.width, bitmap.height).coerceAtLeast(1))
    val working = if (scale < 1f) Bitmap.createScaledBitmap(
        bitmap,
        (bitmap.width * scale).toInt().coerceAtLeast(1),
        (bitmap.height * scale).toInt().coerceAtLeast(1), true)
    else bitmap
    val pixels = IntArray(working.width * working.height)
    working.getPixels(pixels, 0, working.width, 0, 0,
        working.width, working.height)
    val source = RGBLuminanceSource(working.width, working.height, pixels)
    val reader = MultiFormatReader()
    val hints = mapOf(
        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
        DecodeHintType.TRY_HARDER to true)
    fun attempt(src: LuminanceSource): String? = try {
        reader.decode(BinaryBitmap(HybridBinarizer(src)), hints).text
    } catch (_: Exception) { null } finally { reader.reset() }
    val result = attempt(source) ?: attempt(source.invert())
    if (working !== bitmap) working.recycle()
    return result?.takeIf { it.isNotBlank() }
}

private fun loadBitmapCapped(context: android.content.Context, uri: Uri):
    Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, bounds)
    } ?: return null
    var sample = 1
    val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
    while (maxDim / sample > 2400) sample *= 2
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    return context.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, opts)
    }
}

@Composable
internal fun CoaQrPage(
    accent: Color,
    token: String?,
    api: WpApi,
    onStatus: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var decodedText by remember { mutableStateOf("") }
    var pendingLink by remember {
        mutableStateOf<StageCLogic.QrContent.Link?>(null)
    }
    var extraction by remember {
        mutableStateOf<Wave3Logic.CoaExtraction?>(null)
    }

    fun handleDecoded(raw: String, sourceLabel: String) {
        decodedText = raw
        when (val content = StageCLogic.classifyQr(raw)) {
            is StageCLogic.QrContent.Link -> {
                pendingLink = content
                status = "$sourceLabel read a link to ${content.host}. " +
                    "Nothing fetched yet — confirm below."
            }
            is StageCLogic.QrContent.PlainText -> {
                pendingLink = null
                val parsed = Wave3Logic.parseCoaText(content.text)
                extraction = parsed
                status = "$sourceLabel read plain text. " +
                    Wave3Logic.coaStatus(parsed, parsed.isEmpty)
            }
            is StageCLogic.QrContent.Unusable -> {
                pendingLink = null
                status = content.problem
            }
        }
        onStatus(status)
    }

    fun handleBitmap(bitmap: Bitmap?, sourceLabel: String) {
        if (bitmap == null) {
            status = "Couldn't open that image — try another photo."
            onStatus(status)
            return
        }
        busy = true
        status = "Reading the QR code on-device…"
        scope.launch {
            val decoded = withContext(Dispatchers.Default) {
                try { decodeQrBitmap(bitmap) } catch (_: Exception) { null }
            }
            busy = false
            if (decoded == null) {
                status = "No QR code found in that photo. Fill the " +
                    "frame with the code, keep it flat and well-lit, " +
                    "and try again — or paste the link/text below."
                onStatus(status)
            } else {
                handleDecoded(decoded, sourceLabel)
            }
        }
    }

    // Snap: the system camera app takes the photo, so SeshBud needs
    // no camera permission of its own. Pick: any image on the phone.
    val snapLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicturePreview()) { bitmap ->
        if (bitmap == null) {
            status = "Camera closed without a photo — nothing read."
            onStatus(status)
        } else handleBitmap(bitmap, "Camera")
    }
    val pickLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) {
            status = "No image picked — nothing read."
            onStatus(status)
            return@rememberLauncherForActivityResult
        }
        busy = true
        scope.launch {
            val bitmap = withContext(Dispatchers.IO) {
                try { loadBitmapCapped(context, uri) }
                catch (_: Exception) { null }
            }
            busy = false
            handleBitmap(bitmap, "Picked image")
        }
    }
    val pdfLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) {
            status = "No PDF picked — nothing read."
            onStatus(status)
            return@rememberLauncherForActivityResult
        }
        busy = true
        status = "Reading that PDF on-device…"
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    val bytes = context.contentResolver
                        .openInputStream(uri)?.use { input ->
                            val buffer = java.io.ByteArrayOutputStream()
                            val chunk = ByteArray(64 * 1024)
                            var total = 0
                            while (true) {
                                val read = input.read(chunk)
                                if (read < 0) break
                                total += read
                                if (total > 12 * 1024 * 1024) break
                                buffer.write(chunk, 0, read)
                            }
                            buffer.toByteArray()
                        } ?: ByteArray(0)
                    StageCLogic.extractPdfText(bytes)
                } catch (e: Exception) {
                    StageCLogic.PdfTextResult("", 0,
                        "Couldn't read that file: " +
                            (e.message ?: "unknown error"))
                }
            }
            busy = false
            if (result.hasText) {
                decodedText = result.text
                val parsed = Wave3Logic.parseCoaText(result.text)
                extraction = parsed
                status = "Read text from the PDF on-device. " +
                    Wave3Logic.coaStatus(parsed, parsed.isEmpty)
            } else {
                extraction = Wave3Logic.CoaExtraction()
                status = result.problem
            }
            onStatus(status)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            "Snap or pick a photo of the QR code on the package — " +
                "SeshBud reads it on your phone (no live camera " +
                "preview, and no camera permission needed: your " +
                "camera app takes the photo). Links are shown with " +
                "their destination and fetched only after you " +
                "confirm. You can also pick the lab PDF itself; " +
                "its text is read on-device. Terpene notes are " +
                "anecdotal. Adults 21+.",
            color = ConceptMuted, fontSize = 12.sp, lineHeight = 17.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StageCPrimaryButton("📷 Snap QR photo", accent,
                modifier = Modifier.weight(1f), enabled = !busy) {
                try {
                    snapLauncher.launch(null)
                } catch (e: Exception) {
                    status = "No camera app answered: " +
                        (e.message ?: "try picking an image instead.")
                    onStatus(status)
                }
            }
            OutlinedButton(
                onClick = { pickLauncher.launch("image/*") },
                enabled = !busy,
                modifier = Modifier.weight(1f).heightIn(min = 52.dp)
            ) { Text("🖼️ Pick image", color = accent) }
        }
        OutlinedButton(
            onClick = { pdfLauncher.launch(arrayOf("application/pdf")) },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
        ) { Text("🧪 Pick COA PDF", color = accent) }
        StageCStatus(status, accent)

        val link = pendingLink
        if (link != null) {
            Surface(
                color = GlassPanel, shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, WpGold),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("This QR link goes to ${link.host}:",
                        color = ConceptText, fontSize = 13.sp,
                        fontWeight = FontWeight.Bold)
                    Text(link.url, color = ConceptMuted, fontSize = 12.sp,
                        lineHeight = 17.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StageCPrimaryButton(
                            if (busy) "Fetching…" else "Fetch COA",
                            accent, modifier = Modifier.weight(1f),
                            enabled = !busy) {
                            busy = true
                            status = "Fetching COA from ${link.host}…"
                            scope.launch {
                                try {
                                    val result = api("/v1/coa/fetch",
                                        JSONObject().put("url", link.url),
                                        token, "POST")
                                    val plain = result.toPlainMap()
                                    val (parsed, manual) =
                                        StageCLogic.coaFromFetchResult(plain)
                                    extraction = parsed
                                    status = StageCLogic.coaFetchNote(plain)
                                        ?: Wave3Logic.coaStatus(
                                            parsed, manual)
                                } catch (e: Exception) {
                                    val http = e as? ApiHttpException
                                    status = if (http?.httpCode == 404)
                                        "COA fetch needs the updated " +
                                            "server, which isn't live " +
                                            "yet. Open the link to read " +
                                            "it, or type the fields " +
                                            "below — manual entry works " +
                                            "now."
                                    else
                                        "COA fetch failed: " +
                                            (e.message ?: "network") +
                                            ". Open the link or type " +
                                            "fields manually below."
                                    if (extraction == null) {
                                        extraction =
                                            Wave3Logic.CoaExtraction()
                                    }
                                }
                                busy = false
                                onStatus(status)
                            }
                        }
                        OutlinedButton(
                            onClick = {
                                openUrl(context, link.url)
                                status = "Opened ${link.host} in your " +
                                    "browser. Type the fields below " +
                                    "or paste the COA text."
                                onStatus(status)
                            },
                            enabled = !busy,
                            modifier = Modifier.weight(1f)
                                .heightIn(min = 52.dp)
                        ) { Text("Open link", color = accent) }
                    }
                    TextButton(onClick = {
                        pendingLink = null
                        status = "Cancelled — nothing fetched or opened."
                    }) {
                        Text("Cancel — don't fetch or open",
                            color = ConceptMuted, fontSize = 12.sp)
                    }
                }
            }
        }

        OutlinedTextField(
            decodedText, { decodedText = it },
            Modifier.fillMaxWidth(), minLines = 3,
            label = { Text("Decoded / pasted COA text or link") },
            placeholder = {
                Text("QR text lands here — or paste COA text")
            })
        OutlinedButton(
            onClick = {
                if (decodedText.isBlank()) {
                    status = "Nothing to read yet — snap/pick a QR, " +
                        "pick a PDF, or paste COA text."
                    return@OutlinedButton
                }
                handleDecoded(decodedText, "Pasted text")
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
        ) { Text("Read this text", color = accent) }

        val current = extraction
        if (current != null) {
            CoaConfirmSaveForm(
                accent = accent, token = token, api = api,
                initial = current,
                onStatus = { status = it; onStatus(it) })
        }
    }
}

/** Confirm-before-save form shared by QR/PDF COA reads. */
@Composable
private fun CoaConfirmSaveForm(
    accent: Color,
    token: String?,
    api: WpApi,
    initial: Wave3Logic.CoaExtraction,
    onStatus: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var strain by remember(initial) { mutableStateOf(initial.strain) }
    var thc by remember(initial) {
        mutableStateOf(initial.thcPercent?.let { trimNum(it) } ?: "")
    }
    var cbd by remember(initial) {
        mutableStateOf(initial.cbdPercent?.let { trimNum(it) } ?: "")
    }
    var terpenes by remember(initial) {
        mutableStateOf(initial.terpenes.joinToString(", "))
    }
    var batch by remember(initial) { mutableStateOf(initial.batch) }
    var lab by remember(initial) { mutableStateOf(initial.labName) }
    var testDate by remember(initial) { mutableStateOf(initial.testDate) }
    var grams by remember(initial) { mutableStateOf("") }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Confirm before saving", color = ConceptText,
            fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Text(
            "Check every field against the lab sheet — nothing " +
                "saves until you tap save.",
            color = ConceptMuted, fontSize = 12.sp)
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
            testDate.takeIf { it.isNotBlank() }?.let { "Tested $it" },
            "COA confirmed in app (QR/PDF)"
        ).filterNotNull().joinToString(" · ")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StageCPrimaryButton(
                "Save COA to stash", accent,
                modifier = Modifier.weight(1f),
                enabled = !busy && strain.isNotBlank()) {
                busy = true
                scope.launch {
                    try {
                        val body = Hotfix241.chemPayloadMap(
                            thc, cbd, terpenes, "").toJsonObject()
                            .put("strainName", strain.trim())
                            .put("grams", grams.toDoubleOrNull() ?: 0.0)
                            .put("type", "flower")
                            .put("notes", coaNotes())
                        api("/v1/stash", body, token, "POST")
                        onStatus("Saved ${strain.trim()} COA to stash 🌿")
                    } catch (e: Exception) {
                        onStatus("Save failed: " +
                            (e.message ?: "couldn't save to stash."))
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
                        } catch (e: Exception) {
                            onStatus("Save failed: " +
                                (e.message ?: "couldn't save to journal."))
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

// --- email verification (Settings) -------------------------------------------

@Composable
internal fun EmailVerificationSection(
    accent: Color,
    token: String?,
    api: WpApi?,
    emailVerified: Boolean?,
    scale: Float = 1f
) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    // Live status from GET .../status when the server has it;
    // falls back to the /me emailVerified flag (null on 2.1.0).
    var liveVerified by remember(emailVerified) {
        mutableStateOf(emailVerified)
    }
    LaunchedEffect(token) {
        if (api == null || token == null) return@LaunchedEffect
        try {
            val result = api(
                "/v1/auth/email-verification/status", null, token, "GET")
            val reported = when {
                result.has("emailVerified") &&
                    !result.isNull("emailVerified") ->
                    result.optBoolean("emailVerified")
                result.optJSONObject("user")?.has("emailVerified") == true ->
                    result.optJSONObject("user")
                        ?.optBoolean("emailVerified")
                else -> null
            }
            if (reported != null) liveVerified = reported
        } catch (_: Exception) {
            // 404 on the live 2.1.0 server: keep the /me-based copy.
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            StageCLogic.emailVerificationStatus(liveVerified),
            color = ConceptMuted, fontSize = (12f * scale).sp,
            lineHeight = 17.sp)
        if (liveVerified != true) {
            OutlinedButton(
                onClick = {
                    if (api == null || token == null) {
                        status = "Sign in first, then resend from here."
                        return@OutlinedButton
                    }
                    busy = true
                    status = "Asking the server to send a fresh link…"
                    scope.launch {
                        status = try {
                            val result = api(
                                "/v1/auth/email-verification/request",
                                JSONObject(), token, "POST")
                            StageCLogic.emailVerificationResult(
                                "resend", 200,
                                result.optString("message")
                                    .takeIf { it.isNotBlank() })
                        } catch (e: Exception) {
                            val http = e as? ApiHttpException
                            StageCLogic.emailVerificationResult(
                                "resend", http?.httpCode,
                                e.message?.takeIf {
                                    http?.httpCode != null &&
                                        http.httpCode !in listOf(404, 429)
                                })
                        }
                        busy = false
                    }
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
            ) {
                Text(
                    if (busy) "Sending…" else "✉️ Resend verification email",
                    color = accent)
            }
            Text(
                "The email link opens SeshBud to finish. If it opens " +
                    "in your browser instead, that's fine too — " +
                    "nothing is locked either way.",
                color = ConceptMuted, fontSize = (11f * scale).sp,
                lineHeight = 16.sp)
        }
        StageCStatus(status, accent)
    }
}
