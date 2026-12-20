package com.seshbud.ai

import android.app.Activity
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import java.io.File
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.RecognitionListener
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import java.util.Locale
import androidx.activity.ComponentActivity
import androidx.fragment.app.FragmentActivity
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkRequest
import androidx.activity.compose.BackHandler
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import java.text.SimpleDateFormat
import java.util.Date
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.content.Context
import android.app.WallpaperManager
import android.content.ContentValues
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.FileProvider
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

// 1.9.0: surface tokens are palette-backed getters (Dark/OLED/Light/System).
private val Night: Color get() = ConceptBg
private val Panel: Color get() = GlassPanel
private val MintBase = LeafGreenRaw
private val accentState = mutableStateOf(MintBase)
// Smoke intensity: "Full" / "Subtle" / "Off" (mirrors settings.smokeMode).
internal val smokeModeState = mutableStateOf("Full")
/** Dark text on accent-filled buttons, readable in every color mode. */
private val OnAccent = Color(0xFF07130B)
/** Accent, darkened in light mode so accent text stays readable. */
private val Mint: Color get() {
    val raw = accentState.value
    if (!paletteState.value.isLight) return raw
    return when (raw) {
        LeafGreenRaw -> Color(0xFF1E7A3C)
        Color(0xFF2E9E57) -> Color(0xFF1E7A3C)
        Color(0xFFFFC46B) -> Color(0xFF9C5A00)
        Color(0xFFE8A33D) -> Color(0xFF8A4B08)
        PistilOrange -> Color(0xFFB85A0E)
        Color(0xFFFF7A66) -> Color(0xFFC23B2E)
        ConceptGold -> Color(0xFF8A6500)
        else -> raw
    }
}
private val Themes = linkedMapOf(
    "Mint" to LeafGreenRaw,
    "Amber Haze" to Color(0xFFFFC46B),
    "Sunset" to PistilOrange
)
private val Muted: Color get() = ConceptMuted
private val http = OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(120, TimeUnit.SECONDS)
    .writeTimeout(60, TimeUnit.SECONDS)
    .callTimeout(150, TimeUnit.SECONDS)
    .build()
private val jsonType = "application/json; charset=utf-8".toMediaType()

/**
 * Session-token storage backed directly by the Android Keystore
 * (AES-256-GCM, key never leaves the keystore). Replaces the deprecated
 * androidx.security EncryptedSharedPreferences alpha. Existing installs
 * sign in once more after upgrading; the old encrypted prefs are abandoned.
 */
internal object SecureTokenStore {
    private const val KEY_ALIAS = "seshbud_token_key"
    private const val PREFS = "seshbud_secure_v2"
    private const val ENTRY = "token"

    fun get(context: Context): String? = try {
        val stored = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(ENTRY, null)
        if (stored == null) null else {
            val (ivB64, cipherB64) = stored.split(":", limit = 2)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(ivB64, Base64.NO_WRAP)))
            String(cipher.doFinal(Base64.decode(cipherB64, Base64.NO_WRAP)), Charsets.UTF_8)
        }
    } catch (_: Exception) { null }

    fun put(context: Context, token: String?) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        if (token == null) {
            prefs.remove(ENTRY).apply()
            return
        }
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val iv = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
            val encrypted = Base64.encodeToString(cipher.doFinal(token.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
            prefs.putString(ENTRY, "$iv:$encrypted").apply()
        } catch (_: Exception) {
            // Never fall back to plaintext storage.
            prefs.remove(ENTRY).apply()
        }
    }

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }
}

class MainActivity : FragmentActivity() {
    private var backgroundedAtMs: Long = 0L

    override fun onStop() {
        super.onStop()
        backgroundedAtMs = android.os.SystemClock.elapsedRealtime()
    }

    override fun onStart() {
        super.onStart()
        // Re-lock after 2+ minutes in the background (quick photo-picker /
        // camera trips don't trigger it). Uses monotonic clock.
        if (backgroundedAtMs > 0L &&
            android.os.SystemClock.elapsedRealtime() - backgroundedAtMs > 120_000L) {
            AppLockBus.relock.value = true
        }
        backgroundedAtMs = 0L
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra("quick_action")?.let {
            QuickActionBus.pending.value = it
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 2.1.0: heal discreet-mode component states from pre-wave builds
        // (MainActivity disabled itself) before anything else runs.
        DiscreetMode.reconcileOnLaunch(this)
        enableEdgeToEdge()
        // Smoke default: honor the saved choice; if none was ever made and
        // battery saver or reduced-motion (animator scale 0) is on, start
        // Subtle instead of Full. An explicit Profile choice always wins.
        // 2.0: local settings first so app lock / discreet / theme apply
        // on the very first frame.
        loadLocalSettings(this)?.let { settingsState.value = it }
        intent?.getStringExtra("quick_action")?.let {
            QuickActionBus.pending.value = it
        }
        val prefs = getSharedPreferences("seshbud_prefs", Context.MODE_PRIVATE)
        val savedSmoke = prefs.getString("smoke_mode", null)
        smokeModeState.value = savedSmoke ?: run {
            val powerSave = (getSystemService(Context.POWER_SERVICE) as? PowerManager)
                ?.isPowerSaveMode == true
            val reducedMotion = try {
                Settings.Global.getFloat(contentResolver,
                    Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
            } catch (_: Exception) { false }
            if (powerSave || reducedMotion) "Subtle" else "Full"
        }
        settingsState.value = settingsState.value.copy(
            smokeMode = when (smokeModeState.value) {
                "Subtle" -> "subtle"; "Off" -> "off"; else -> "full"
            })
        val initialToken = SecureTokenStore.get(this)
        val activity = this
        setContent {
            val s by settingsState
            LaunchedEffect(s.discreetMode, s.appLockEnabled) {
                if (s.discreetMode || s.appLockEnabled) {
                    activity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    activity.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
                }
            }
            SeshBudTheme(activity) { SeshBudApp(initialToken, { token ->
                SecureTokenStore.put(activity, token)
            }, { SecureTokenStore.put(activity, null) }) }
        }
    }
}

@Composable
private fun SeshBudTheme(activity: FragmentActivity, content: @Composable () -> Unit) {
    val settings by settingsState
    val systemDark = isSystemInDarkTheme()
    val palette = paletteFor(settings.colorMode, systemDark)
    SideEffect { if (paletteState.value != palette) paletteState.value = palette }
    DisposableEffect(palette.isLight) {
        val style = if (palette.isLight) {
            androidx.activity.SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        } else {
            androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        }
        activity.enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
        onDispose {}
    }
    val scheme = if (palette.isLight) {
        lightColorScheme(background = palette.bg, surface = palette.sheet,
            primary = Mint, onBackground = palette.text, onSurface = palette.text,
            secondary = Color(0xFF9C5A00))
    } else {
        darkColorScheme(background = palette.bg, surface = palette.sheet,
            primary = Mint, onBackground = palette.text, onSurface = palette.text,
            secondary = Color(0xFFFFD28A))
    }
    MaterialTheme(colorScheme = scheme) {
        Box(Modifier.fillMaxSize().background(palette.bg)) {
            SmokeBackground(accentState.value, smokeModeState.value)
            Box(Modifier.fillMaxSize().statusBarsPadding()) { content() }
        }
    }
}

private fun nowTime(): String = SimpleDateFormat("HH:mm", Locale.US).format(Date())

private data class ChatLine(
    val text: String,
    val fromBud: Boolean,
    val time: String = nowTime(),
    val note: String = "",
    val id: String = java.util.UUID.randomUUID().toString(),
    val actions: List<ProposedAction> = emptyList()
)

private data class StrainLog(
    val id: String, val strain: String, val effects: String, val rating: Int,
    val notes: String,
    val thcPercent: Double? = null, val cbdPercent: Double? = null,
    val terpenes: String = "", val pricePerGram: Double? = null
)

/** Parse a strain journal row incl. 2.0 chemistry fields. */
private fun parseStrainLog(o: JSONObject): StrainLog {
    fun num(vararg keys: String): Double? {
        for (key in keys) {
            if (o.has(key) && !o.isNull(key)) {
                val v = o.optDouble(key, Double.NaN)
                if (!v.isNaN()) return v
            }
        }
        return null
    }
    val terpRaw = o.opt("terpenes")
    val terpenes = when (terpRaw) {
        is JSONArray -> (0 until terpRaw.length())
            .map { terpRaw.optString(it) }.filter { it.isNotBlank() }
            .joinToString(", ")
        null, JSONObject.NULL -> ""
        else -> terpRaw.toString().takeUnless { it == "null" } ?: ""
    }
    return StrainLog(
        o.optString("id"), o.optString("strain"), o.optString("effects"),
        o.optInt("rating", 0), o.optString("notes"),
        thcPercent = num("thcPercent", "thc_percent"),
        cbdPercent = num("cbdPercent", "cbd_percent"),
        terpenes = terpenes,
        pricePerGram = num("pricePerGram", "price_per_gram"))
}
private data class DoseLog(val id: String, val method: String, val amount: String, val mg: String, val strain: String, val time: String, val loggedAtMs: Long = 0L)
private data class ActiveSesh(val id: String, val method: String, val strain: String, val startedAtMs: Long)

private fun parseIsoMs(iso: String): Long = try {
    if (iso.isBlank()) 0L
    else try { java.time.Instant.parse(iso).toEpochMilli() }
    catch (_: Exception) {
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
            .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.parse(iso)?.time ?: 0L
    }
} catch (_: Exception) { 0L }

private fun saveBitmapToPhone(context: Context, bitmap: Bitmap): String {
    val name = "seshbud_${System.currentTimeMillis()}.jpg"
    if (Build.VERSION.SDK_INT >= 29) {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/SeshBud")
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Couldn't save to phone gallery.")
        context.contentResolver.openOutputStream(uri)?.use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            ?: throw IllegalStateException("Couldn't save to phone gallery.")
        return "Saved to Pictures/SeshBud 📸"
    }
    val dir = File(context.getExternalFilesDir(android.os.Environment.DIRECTORY_PICTURES), "SeshBud").apply { mkdirs() }
    File(dir, name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
    return "Saved to Pictures/SeshBud 📸"
}

private fun shareBitmap(context: Context, bitmap: Bitmap) {
    val shareDir = File(context.cacheDir, "share").apply { mkdirs() }
    val file = File(shareDir, "seshbud_share.jpg")
    file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
    val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
    val share = Intent(Intent.ACTION_SEND).apply {
        type = "image/jpeg"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(share, "Share SeshBud image"))
}

private fun setWallpaper(context: Context, bitmap: Bitmap) {
    WallpaperManager.getInstance(context).setBitmap(bitmap)
}

/** Cloudflare FLUX.2 edit inputs must be under 512x512. */
private fun downscaleForEdit(bitmap: Bitmap): Bitmap {
    val maxSide = maxOf(bitmap.width, bitmap.height)
    if (maxSide <= 511) return bitmap
    val ratio = 511.0 / maxSide
    return Bitmap.createScaledBitmap(bitmap,
        maxOf(1, (bitmap.width * ratio).toInt()),
        maxOf(1, (bitmap.height * ratio).toInt()), true)
}

/** Like cleanMarkdown, but **bold** renders as actual bold and bullets as •. */
private fun richText(raw: String): AnnotatedString {
    val cleaned = raw.lines()
        .filterNot { it.trim().matches(Regex("\\|?[\\s:|-]+\\|?")) && it.contains("-") }
        .joinToString("\n") { line ->
            var s = line.trim()
                .removePrefix("|").removeSuffix("|")
                .replace(" | ", ": ")
                .replace("__", "")
                .replace(Regex("^#{1,6}\\s+"), "")
            if (s.startsWith("- ") || s.startsWith("* ")) s = "• " + s.substring(2)
            s
        }
        .trim()
    return buildAnnotatedString {
        var rest = cleaned
        while (true) {
            val start = rest.indexOf("**")
            if (start < 0) { append(rest); break }
            val end = rest.indexOf("**", start + 2)
            if (end < 0) { append(rest.replace("**", "")); break }
            append(rest.substring(0, start))
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(rest.substring(start + 2, end)) }
            rest = rest.substring(end + 2)
        }
    }
}

/** Strip markdown syntax the model emits so bubbles/TTS read as plain text. */
private fun cleanMarkdown(raw: String): String =
    raw.replace(Regex("```[a-zA-Z]*"), "")
        .replace(Regex("\\[([^\\]]+)\\]\\([^)]*\\)"), "$1")
        .lines()
        .filterNot { it.trim().matches(Regex("\\|?[\\s:|-]+\\|?")) && it.contains("-") }
        .joinToString("\n") { line ->
            line.trim()
                .removePrefix("|").removeSuffix("|")
                .replace(" | ", ": ")
                .replace("**", "")
                .replace("__", "")
                .replace("`", "")
                .replace(Regex("^#{1,6}\\s+"), "")
                .replace(Regex("^>\\s?"), "")
                .replace(Regex("^[-*]\\s+"), "• ")
        }
        .replace(Regex("(?<!\\w)\\*([^*]+)\\*(?!\\w)"), "$1")
        .trim()
private data class GalleryImage(
    val name: String, val file: File, val remoteId: String? = null,
    val favorite: Boolean = false, val tags: List<String> = emptyList()
)
private fun apiUrl(path: String) = SeshBudLogic.buildApiUrl(BuildConfig.SESHBUD_API_BASE_URL, path)

internal class SessionExpiredException(message: String) : IllegalStateException(message)
internal val sessionExpiredBus = mutableStateOf(false)

internal suspend fun api(path: String, body: JSONObject?, token: String? = null, method: String = "POST"): JSONObject =
    withContext(Dispatchers.IO) {
        val builder = Request.Builder().url(apiUrl(path))
        if (token != null) builder.addHeader("Authorization", "Bearer $token")
        if (method == "GET") builder.get()
        else if (method == "DELETE") {
            if (body == null) builder.delete() else builder.delete(body.toString().toRequestBody(jsonType))
        } else if (method == "PATCH") builder.patch((body ?: JSONObject()).toString().toRequestBody(jsonType))
        else builder.post((body ?: JSONObject()).toString().toRequestBody(jsonType))
        http.newCall(builder.build()).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (response.code == 401 && token != null && !path.startsWith("/v1/auth/") && !path.startsWith("/v1/me/password")) {
                sessionExpiredBus.value = true
                throw SessionExpiredException("Session expired. Sign in again.")
            }
            if (!response.isSuccessful) throw IllegalStateException(
                try { JSONObject(text).optString("error", "Request failed (${response.code})") }
                catch (_: Exception) { "Request failed (${response.code})" })
            if (text.isBlank()) JSONObject() else JSONObject(text)
        }
    }

/** POST /v1/chat/stream; onDelta per chunk. Returns learned facts + actions. */
private var activeStreamCall: Call? = null

private suspend fun streamChat(
    body: JSONObject, token: String?, onDelta: (String) -> Unit
): Pair<List<String>, List<ProposedAction>> = withContext(Dispatchers.IO) {
    val builder = Request.Builder().url(apiUrl("/v1/chat/stream"))
        .addHeader("Accept", "text/event-stream")
        .post(body.toString().toRequestBody(jsonType))
    if (token != null) builder.addHeader("Authorization", "Bearer $token")
    val call = http.newCall(builder.build())
    activeStreamCall = call
    try {
    call.execute().use { response ->
        if (!response.isSuccessful) {
            val text = response.body?.string().orEmpty()
            throw IllegalStateException(
                try { JSONObject(text).optString("error", "Request failed (${response.code})") }
                catch (_: Exception) { "Request failed (${response.code})" })
        }
        val source = response.body?.source() ?: throw IllegalStateException("Empty stream")
        var learned = listOf<String>()
        var actions = listOf<ProposedAction>()
        var sawDone = false
        while (true) {
            val line = source.readUtf8Line() ?: break
            val trimmed = line.trim()
            if (!trimmed.startsWith("data:")) continue
            val payload = trimmed.removePrefix("data:").trim()
            if (payload.isBlank() || payload == "[DONE]") continue
            val obj = try { JSONObject(payload) } catch (_: Exception) { continue }
            val delta = obj.optString("delta", "")
            if (delta.isNotEmpty()) withContext(Dispatchers.Main) { onDelta(delta) }
            val chunkActions = parseProposedActions(obj)
            if (chunkActions.isNotEmpty()) actions = chunkActions
            if (obj.optBoolean("done")) {
                sawDone = true
                val arr = obj.optJSONArray("learned") ?: JSONArray()
                learned = (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
            }
        }
        if (!sawDone) throw IllegalStateException("Stream ended early")
        learned to actions
    }
    } finally {
        if (activeStreamCall === call) activeStreamCall = null
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun SeshBudApp(initialToken: String?, saveToken: (String) -> Unit, clearToken: () -> Unit) {
    var token by remember { mutableStateOf(initialToken) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var register by remember { mutableStateOf(false) }
    var showBioOffer by remember { mutableStateOf(false) }
    var bioOfferEmail by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var draft by rememberSaveable { mutableStateOf("") }
    var attachedImageBase64 by remember { mutableStateOf<String?>(null) }
    var attachedImageMime by remember { mutableStateOf("image/jpeg") }
    var generatedImage by remember { mutableStateOf<Bitmap?>(null) }
    var imagePrompt by rememberSaveable { mutableStateOf("") }
    var showImageStudio by rememberSaveable { mutableStateOf(false) }
    var showGallery by rememberSaveable { mutableStateOf(false) }
    var galleryImages by remember { mutableStateOf(listOf<GalleryImage>()) }
    var selectedGalleryImage by remember { mutableStateOf<Bitmap?>(null) }
    var imageEditPrompt by remember { mutableStateOf("") }
    var persona by remember { mutableStateOf("classic") }
    var showMemories by rememberSaveable { mutableStateOf(false) }
    var showJournal by rememberSaveable { mutableStateOf(false) }
    var showSesh by rememberSaveable { mutableStateOf(false) }
    var showToolkit by remember { mutableStateOf(false) }
    var showVibeSheet by remember { mutableStateOf(false) }
    var settings by settingsState
    var diagnosticsText by remember { mutableStateOf("") }
    var voiceNames by remember { mutableStateOf(listOf<String>()) }
    var chatJob by remember { mutableStateOf<Job?>(null) }
    var chatStopped by remember { mutableStateOf(false) }
    var settingsSyncJob by remember { mutableStateOf<Job?>(null) }
    var editingMemoryId by remember { mutableStateOf<String?>(null) }
    var editingStrainId by remember { mutableStateOf<String?>(null) }
    var showStash by rememberSaveable { mutableStateOf(false) }
    var vibeIdx by remember { mutableIntStateOf(0) }
    var tbreakTargetDays by remember { mutableStateOf<Int?>(null) }
    var tbreakStartedMs by remember { mutableStateOf<Long?>(null) }
    var latestMood by remember { mutableStateOf<Int?>(null) }
    var stashForDose by remember { mutableStateOf(listOf<StashItem>()) }
    var doseStashId by remember { mutableStateOf("") }
    var activeSesh by remember { mutableStateOf<ActiveSesh?>(null) }
    var seshMethod by remember { mutableStateOf("flower") }
    var seshStrain by remember { mutableStateOf("") }
    var doseAmount by remember { mutableStateOf("") }
    var doseMg by remember { mutableStateOf("") }
    var dosesToday by remember { mutableStateOf(listOf<DoseLog>()) }
    var daysSinceDose by remember { mutableStateOf<Int?>(null) }
    var sessionsThisWeek by remember { mutableIntStateOf(0) }
    var checkMood by remember { mutableIntStateOf(3) }
    var checkSleep by remember { mutableIntStateOf(3) }
    var checkPain by remember { mutableIntStateOf(3) }
    var checkNote by remember { mutableStateOf("") }
    var checkinSaved by remember { mutableStateOf(false) }
    var onsetDismissedFor by remember { mutableStateOf("") }
    val galleryThumbs = remember { mutableStateMapOf<String, Bitmap>() }
    var galleryStatus by remember { mutableStateOf("") }
    var strains by remember { mutableStateOf(listOf<StrainLog>()) }
    var strainName by remember { mutableStateOf("") }
    var strainEffects by remember { mutableStateOf("") }
    var strainNotes by remember { mutableStateOf("") }
    var strainRating by remember { mutableIntStateOf(5) }
    var autoMemory by remember { mutableStateOf(true) }
    var deepAnswers by remember { mutableStateOf(false) }
    var themeName by remember { mutableStateOf("Mint") }
    var showHistory by rememberSaveable { mutableStateOf(false) }
    var historySearch by remember { mutableStateOf("") }
    var showProfile by rememberSaveable { mutableStateOf(false) }
    var displayName by remember { mutableStateOf("") }
    var confirmSignOut by remember { mutableStateOf(false) }
    var lastBackMs by rememberSaveable { mutableLongStateOf(0L) }
    var speakReplies by remember { mutableStateOf(true) }
    var voiceStyle by remember { mutableStateOf("Warm") }
    var listening by remember { mutableStateOf(false) }
    var continuousVoice by remember { mutableStateOf(false) }
    var speechRecognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }
    var voiceStatus by remember { mutableStateOf("") }
    // 2.0.0 state
    var actionStates by remember { mutableStateOf(mapOf<String, String>()) }
    var queuedCount by remember { mutableIntStateOf(0) }
    var queueSyncing by remember { mutableStateOf(false) }
    var showScanner by remember { mutableStateOf(false) }
    // Locked only when the lock was already on at cold start; turning it
    // on in Settings doesn't lock you out mid-session.
    // remember, NOT rememberSaveable: a saved-state restore (process death /
    // task restore) must never resurrect an unlocked session past app lock.
    var unlocked by remember {
        mutableStateOf(!settingsState.value.appLockEnabled) }
    var peakOverrides by remember { mutableStateOf(mapOf<String, Int>()) }
    var galleryFilter by remember { mutableStateOf("All") }
    var galleryQuery by remember { mutableStateOf("") }
    var tagEditItem by remember { mutableStateOf<GalleryImage?>(null) }
    var tagEditText by remember { mutableStateOf("") }
    var journalReload by remember { mutableIntStateOf(0) }
    var strainThc by remember { mutableStateOf("") }
    var strainCbd by remember { mutableStateOf("") }
    var strainTerpenes by remember { mutableStateOf("") }
    var strainPrice by remember { mutableStateOf("") }
    var cacheLoadedFor by remember { mutableStateOf("") }
    var partialTranscript by remember { mutableStateOf("") }
    var lastPartialChangeMs by remember { mutableLongStateOf(0L) }
    var lastVoiceSent by remember { mutableStateOf("") }
    val context = LocalContext.current
    var ageConfirmed by remember {
        mutableStateOf(context.getSharedPreferences("seshbud_prefs", Context.MODE_PRIVATE)
            .getBoolean("age_confirmed_21", false))
    }
    var ageDeclined by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    fun tick() { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
    fun clearScreens() {
        showImageStudio = false; showGallery = false; showMemories = false
        showJournal = false; showSesh = false; showStash = false
        showHistory = false; showProfile = false
    }
    fun goTab(tab: String) {
        tick()
        when (tab) {
            "Chat" -> clearScreens()
            "Sesh" -> { clearScreens(); showSesh = true }
            // Studio = segmented Create|Vault; Stash&Journal = Stash|Journal.
            "Studio", "Create" -> { clearScreens(); showImageStudio = true }
            "Vault", "Gallery" -> { clearScreens(); showGallery = true }
            "Stash&Journal", "Stash" -> { clearScreens(); showStash = true }
            "Journal" -> { clearScreens(); showJournal = true }
            "Toolkit" -> showToolkit = true
            "Memory" -> { clearScreens(); showMemories = true }
            "History" -> showHistory = true
            "Profile", "Settings" -> { clearScreens(); showProfile = true }
        }
    }
    val mainTabs = listOf("💬" to "Chat", "🌿" to "Sesh",
        "🌸" to "Stash&Journal", "🎨" to "Studio", "🧰" to "Toolkit")
    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    fun MainNavBar() {
        val active = when {
            showToolkit -> "Toolkit"
            showSesh -> "Sesh"
            showImageStudio || showGallery -> "Studio"
            showStash || showJournal -> "Stash&Journal"
            else -> "Chat"
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(GlassPanel)
                .border(1.dp, GlassBorder, RoundedCornerShape(28.dp))
                .padding(horizontal = 6.dp, vertical = 6.dp)
                .pointerInput(active) {
                    var total = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { total = 0f },
                        onDragEnd = {
                            val order = listOf("Chat", "Sesh", "Stash&Journal", "Studio", "Toolkit")
                            val idx = order.indexOf(active)
                            if (idx >= 0 && total < -90f && idx < order.size - 1) goTab(order[idx + 1])
                            else if (idx > 0 && total > 90f) goTab(order[idx - 1])
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            total += dragAmount; change.consume()
                        }
                    )
                },
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            mainTabs.forEach { (emoji, label) ->
                val selected = active == label
                Surface(
                    color = if (selected) Mint.copy(alpha = 0.30f) else Color.Transparent,
                    shape = RoundedCornerShape(22.dp),
                    border = if (selected) BorderStroke(1.dp, Mint.copy(alpha = 0.75f)) else null,
                    modifier = Modifier.weight(1f)
                        .combinedClickable(onClick = { goTab(label) }, onLongClick = {})
                ) {
                    Column(
                        Modifier.padding(vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(emoji, fontSize = 17.sp, maxLines = 1)
                        Text(label, color = if (selected) Mint else ConceptText,
                            fontSize = (if (label.length > 7) 8.5f else 10f)
                                .times(settings.textScale).sp, maxLines = 1,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
        }
    }
    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    fun HomeCard(emoji: String, title: String, body: String, warn: Boolean = false,
                 onClick: () -> Unit) {
        Surface(
            color = GlassPanel, shape = RoundedCornerShape(20.dp),
            border = BorderStroke(1.dp,
                if (warn) ConceptGold.copy(alpha = 0.7f) else GlassBorder),
            modifier = Modifier.width(156.dp).height(96.dp)
                .combinedClickable(onClick = { tick(); onClick() }, onLongClick = {})
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("$emoji $title", color = if (warn) ConceptGold else Mint,
                    fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                Text(body, color = ConceptText, fontSize = 12.sp, lineHeight = 16.sp,
                    maxLines = 3)
            }
        }
    }
    var tts by remember { mutableStateOf<TextToSpeech?>(null) }
    var speaking by remember { mutableStateOf(false) }
    val onTtsDoneState = remember { mutableStateOf<(() -> Unit)?>(null) }
    val autoSendVoiceState = remember { mutableStateOf<((String) -> Unit)?>(null) }
    val voiceHandler = remember {
        android.os.Handler(android.os.Looper.getMainLooper()) }
    DisposableEffect(context) {
        var engine: TextToSpeech? = null
        engine = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                engine?.language = Locale.US
                voiceNames = try {
                    engine?.voices?.map { it.name }?.sorted() ?: emptyList()
                } catch (_: Exception) { emptyList() }
            }
        }
        // Drives the orb's speaking mouth (1.8.2 glass smoke orb).
        engine?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) { voiceHandler.post { speaking = true } }
            override fun onDone(utteranceId: String?) {
                voiceHandler.post {
                    speaking = false
                    // Hands-free: re-open the mic after the reply (2.0).
                    onTtsDoneState.value?.invoke()
                }
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { voiceHandler.post { speaking = false } }
            override fun onError(utteranceId: String?, errorCode: Int) { voiceHandler.post { speaking = false } }
        })
        tts = engine
        onDispose { engine?.stop(); engine?.shutdown(); tts = null; speaking = false }
    }
    /** Speak with the settings voice/speed/pitch (+ markdown cleaning). */
    fun speakText(raw: String, utteranceId: String = "seshbud-reply") {
        val engine = tts ?: return
        try {
            if (settings.voiceName.isNotBlank()) {
                engine.voices?.firstOrNull { it.name == settings.voiceName }
                    ?.let { engine.voice = it }
            }
        } catch (_: Exception) { /* keep current voice */ }
        engine.setSpeechRate(settings.voiceSpeed)
        engine.setPitch(settings.voicePitch)
        engine.speak(if (settings.cleanMarkdownTts) cleanMarkdown(raw) else raw,
            TextToSpeech.QUEUE_FLUSH, null, utteranceId)
    }
    // Declared before the permission launcher so its callback can call it;
    // a local fun declared later is not visible inside the launcher lambda.
    lateinit var startListening: () -> Unit
    val notifPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()) { /* best-effort */ }
    val speechPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            voiceStatus = "Microphone ready."
            if (continuousVoice) startListening()
        }
        else voiceStatus = "Microphone permission was not granted."
    }
    fun stopVoiceSession(status: String = "Voice stopped.") {
        continuousVoice = false
        listening = false
        partialTranscript = ""
        voiceHandler.removeCallbacksAndMessages(null)
        try { speechRecognizer?.cancel() } catch (_: Exception) {}
        try { speechRecognizer?.destroy() } catch (_: Exception) {}
        speechRecognizer = null
        try { tts?.stop() } catch (_: Exception) {}
        speaking = false
        voiceStatus = status
    }
    fun scheduleSilenceAutoSend() {
        voiceHandler.removeCallbacksAndMessages("silence")
        val silenceMs = settings.voiceSilenceSeconds.coerceIn(1, 10) * 1000L
        voiceHandler.postAtTime({
            if (V2Logic.shouldAutoSend(
                    settings.handsFree && continuousVoice, partialTranscript,
                    lastPartialChangeMs, System.currentTimeMillis(),
                    settings.voiceSilenceSeconds, lastVoiceSent)) {
                val spoken = partialTranscript.trim()
                lastVoiceSent = spoken
                partialTranscript = ""
                draft = ""
                listening = false
                try { speechRecognizer?.cancel() } catch (_: Exception) {}
                try { speechRecognizer?.destroy() } catch (_: Exception) {}
                speechRecognizer = null
                voiceStatus = "Heard you — sending… 🎙"
                autoSendVoiceState.value?.invoke(spoken)
            }
        }, "silence", android.os.SystemClock.uptimeMillis() + silenceMs + 150L)
    }
    startListening = startListening@{
        if (busy || speaking) return@startListening
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            speechPermission.launch(Manifest.permission.RECORD_AUDIO)
            return@startListening
        }
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            voiceStatus = "Speech recognition is unavailable on this device."
            continuousVoice = false
            return@startListening
        }
        try {
            try { speechRecognizer?.destroy() } catch (_: Exception) {}
            val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
            speechRecognizer = recognizer
            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    listening = true
                    voiceStatus = if (continuousVoice)
                        "Hands-free listening… just talk, pause to send."
                    else "Listening…"
                }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {
                    listening = false
                    if (!continuousVoice) voiceStatus = "Processing your words…"
                }
                override fun onError(error: Int) {
                    listening = false
                    try { recognizer.destroy() } catch (_: Exception) {}
                    if (speechRecognizer === recognizer) speechRecognizer = null
                    val fatal = error == SpeechRecognizer.ERROR_CLIENT ||
                        error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS
                    if (continuousVoice && !fatal && !busy && !speaking) {
                        voiceStatus = "Listening again…"
                        voiceHandler.postDelayed({ startListening() }, 700)
                    } else {
                        if (fatal) continuousVoice = false
                        if (!continuousVoice) voiceStatus = "Didn't catch that. Try again."
                    }
                }
                override fun onResults(results: Bundle?) {
                    listening = false
                    voiceHandler.removeCallbacksAndMessages("silence")
                    val spoken = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()?.trim().orEmpty()
                    try { recognizer.destroy() } catch (_: Exception) {}
                    if (speechRecognizer === recognizer) speechRecognizer = null
                    if (continuousVoice && settings.handsFree) {
                        // Hands-free: final result auto-sends (silence path
                        // may have beaten it — dedupe via lastVoiceSent).
                        partialTranscript = ""
                        if (spoken.isNotBlank() &&
                            !spoken.equals(lastVoiceSent, ignoreCase = true)) {
                            lastVoiceSent = spoken
                            draft = ""
                            voiceStatus = "Heard you — sending… 🎙"
                            autoSendVoiceState.value?.invoke(spoken)
                        } else if (!busy && !speaking) {
                            voiceHandler.postDelayed({ startListening() }, 400)
                        }
                    } else {
                        if (spoken.isNotBlank()) draft = (draft + " " + spoken).trim()
                        voiceStatus = if (spoken.isBlank()) "No speech detected."
                            else "Voice captured. Hit Send when ready."
                    }
                }
                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()?.trim().orEmpty()
                    if (partial.isNotBlank() && partial != partialTranscript) {
                        partialTranscript = partial
                        lastPartialChangeMs = System.currentTimeMillis()
                        if (continuousVoice && settings.handsFree) {
                            draft = partial
                            scheduleSilenceAutoSend()
                        }
                    }
                }
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            val silenceMs = settings.voiceSilenceSeconds.coerceIn(1, 10) * 1000L
            recognizer.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, silenceMs)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, silenceMs)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 800L)
            })
        } catch (_: Exception) {
            listening = false
            voiceStatus = "Could not start voice input."
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            voiceHandler.removeCallbacksAndMessages(null)
            speechRecognizer?.cancel()
            speechRecognizer?.destroy()
            speechRecognizer = null
        }
    }
    var conversationId by remember { mutableStateOf<String?>(null) }
    var conversations by remember { mutableStateOf(listOf<Pair<String,String>>()) }
    var memoryDraft by rememberSaveable { mutableStateOf("") }
    var memories by remember { mutableStateOf(listOf<Pair<String,String>>()) }
    var lines by remember { mutableStateOf(listOf(ChatLine("Yo. I'm SeshBud. Fresh brain, fresh start. What's good?", true))) }
    val scope = rememberCoroutineScope()
    // Settings persist locally at once and sync to PATCH /v1/me (debounced);
    // loaded from GET /v1/me user.settings at startup (local copy first so
    // theme/smoke apply instantly, server copy wins when it answers).
    fun applyAccent() {
        accentState.value = if (settings.accentMode == "fixed")
            fixedAccentColor(settings.fixedAccent)
        else vibeColor(SeshBudLogic.vibeAt(vibeIdx))
    }
    fun applySettingsSideEffects() {
        smokeModeState.value = when (settings.smokeMode) {
            "subtle" -> "Subtle"; "off" -> "Off"; else -> "Full"
        }
        applyAccent()
        saveLocalSettings(context, settings)
        // 2.0: reminders follow settings immediately.
        ReminderScheduler.scheduleAll(context, settings)
    }
    fun scheduleSettingsSync() {
        val current = token ?: return
        settingsSyncJob?.cancel()
        settingsSyncJob = scope.launch {
            kotlinx.coroutines.delay(800)
            try {
                api("/v1/me", JSONObject()
                    .put("displayName", displayName)
                    .put("preferredPersona", persona)
                    .put("voiceReplies", speakReplies)
                    .put("autoMemory", autoMemory)
                    .put("deepAnswers", deepAnswers)
                    .put("settings", settings.toJson()), current, "PATCH")
            } catch (_: Exception) { /* local copy still applies */ }
        }
    }
    fun onSettingsChanged(next: SeshSettings) {
        settings = next
        applySettingsSideEffects()
        if (activeSesh == null) seshMethod = next.defaultMethod
        scheduleSettingsSync()
    }
    fun savePrefs() = scheduleSettingsSync()
    fun wipeLocalUserData(wipeBiometric: Boolean, wipeGallery: Boolean) {
        OfflineStore.clearAll(context)
        context.getSharedPreferences("seshbud_onset_v2", Context.MODE_PRIVATE).edit().clear().apply()
        context.getSharedPreferences("seshbud_gallery_meta", Context.MODE_PRIVATE).edit().clear().apply()
        context.getSharedPreferences("seshbud_prefs", Context.MODE_PRIVATE).edit()
            .remove("settings_json")
            .remove("active_sesh_id").remove("active_sesh_method")
            .remove("active_sesh_strain").remove("active_sesh_started_ms")
            .remove("edible_wait_end_ms")
            .apply()
        try { File(context.cacheDir, "share").deleteRecursively() } catch (_: Exception) {}
        if (wipeGallery) {
            try { File(context.filesDir, "seshbud_gallery").deleteRecursively() } catch (_: Exception) {}
        }
        if (wipeBiometric) BiometricLogin.disable(context)
        galleryThumbs.clear()
        galleryImages = emptyList()
        lines = listOf(ChatLine("Yo. I'm SeshBud. Fresh brain, fresh start. What's good?", true))
        conversationId = null
        conversations = emptyList()
        memories = emptyList()
        activeSesh = null
        queuedCount = 0
        cacheLoadedFor = ""
    }
    val sessionExpired by sessionExpiredBus
    LaunchedEffect(sessionExpired) {
        if (sessionExpired) {
            sessionExpiredBus.value = false
            clearScreens()
            cancelSeshNotification(context)
            cancelEdibleNotification(context)
            wipeLocalUserData(wipeBiometric = false, wipeGallery = false)
            unlocked = true
            token = null
            clearToken()
            error = "Session expired — sign in again."
        }
    }
    val isAppLocked = token != null && settings.appLockEnabled && !unlocked
    LaunchedEffect(token, isAppLocked) {
        val prefs = context.getSharedPreferences("seshbud_prefs", Context.MODE_PRIVATE)
        voiceStyle = prefs.getString("voice_style", "Warm") ?: "Warm"
        themeName = prefs.getString("theme", "Mint") ?: "Mint"
        vibeIdx = prefs.getInt("vibe_idx", 0)
        val local = loadLocalSettings(context)
        if (local != null) {
            settings = local
        } else {
            // Migrate 1.8.x prefs: voice style -> speed/pitch, theme -> fixed accent.
            settings = settings.copy(
                voiceSpeed = when (voiceStyle) { "Bright" -> 1.04f; "Slow" -> 0.82f; else -> 0.94f },
                voicePitch = when (voiceStyle) { "Bright" -> 1.12f; "Slow" -> 0.92f; else -> 0.98f },
                accentMode = if (prefs.getBoolean("vibe_set", false)) "followVibe" else "fixed",
                fixedAccent = when (themeName) {
                    "Purple Haze", "Amber Haze" -> "amberHaze"; "Sunset" -> "pistil"; else -> "leaf"
                })
        }
        applySettingsSideEffects()
        seshMethod = settings.defaultMethod
        if (isAppLocked) return@LaunchedEffect
        val current = token ?: return@LaunchedEffect
        try {
            val user = api("/v1/me", null, current, "GET").optJSONObject("user")
            if (user != null) {
                displayName = user.optString("display_name", "")
                persona = user.optString("preferred_persona", persona)
                speakReplies = user.optBoolean("voice_replies", speakReplies)
                autoMemory = user.optBoolean("auto_memory", autoMemory)
                deepAnswers = user.optBoolean("deep_answers", deepAnswers)
                val serverSettings = user.optJSONObject("settings")
                if (serverSettings != null && serverSettings.length() > 0) {
                    settings = settingsFromJson(serverSettings, settings)
                    applySettingsSideEffects()
                    if (activeSesh == null) seshMethod = settings.defaultMethod
                }
                tbreakTargetDays = if (user.isNull("tbreak_target_days")) null
                    else user.optInt("tbreak_target_days")
                tbreakStartedMs = if (user.isNull("tbreak_started_at")) null
                    else parseIsoMs(user.optString("tbreak_started_at"))
            }
        } catch (_: Exception) { /* defaults stand until the API answers */ }
    }
    /**
     * Unified chat send (text, image, remember-shortcut, regenerate).
     * Stop Generating cancels the job + OkHttp stream call and keeps the
     * partial reply.
     */
    fun sendChatMessage(
        msg: String,
        imageBase64: String? = null,
        imageMime: String = "image/jpeg",
        appendUser: Boolean = true
    ) {
        if (busy || msg.isBlank()) return
        val userLine = ChatLine(if (imageBase64 != null) "📷 $msg" else msg, false)
        val baseLines = if (appendUser) lines + userLine else lines
        lines = baseLines; busy = true; error = ""; chatStopped = false
        chatJob = scope.launch {
            var placeholderAdded = false
            try {
                if (imageBase64 == null && msg.lowercase().startsWith("remember ")) {
                    val fact = msg.substring(9).trim().removePrefix("that ").trim()
                    if (fact.isNotBlank()) {
                        api("/v1/memories", JSONObject().put("content", fact)
                            .put("category", "preference"), token)
                        lines = baseLines + ChatLine("Locked in. I'll remember: $fact", true)
                        busy = false
                        return@launch
                    }
                }
                val history = JSONArray()
                baseLines.takeLast(20).forEach {
                    history.put(JSONObject()
                        .put("role", if (it.fromBud) "assistant" else "user")
                        .put("content", it.text.removePrefix("📷 ")))
                }
                if (conversationId == null) {
                    val created = api("/v1/conversations",
                        JSONObject().put("title", msg.take(80)), token)
                    conversationId = created.getJSONObject("conversation").getString("id")
                }
                val chatBody = JSONObject().put("persona", persona)
                    .put("conversationId", conversationId).put("messages", history)
                if (imageBase64 != null) {
                    chatBody.put("imageData", imageBase64).put("imageMime", imageMime)
                }
                var replyText: String
                var learned = listOf<String>()
                var replyActions = listOf<ProposedAction>()
                if (imageBase64 != null) {
                    val result = api("/v1/chat", chatBody, token)
                    replyText = result.optString("reply",
                        "My brain returned an empty snack wrapper. Try again.")
                    replyActions = parseProposedActions(result)
                    val arr = result.optJSONArray("learned") ?: JSONArray()
                    learned = (0 until arr.length()).map { arr.optString(it) }
                        .filter { it.isNotBlank() }
                    val note = if (learned.isNotEmpty())
                        "🧠 Remembered: " + learned.joinToString("; ") else ""
                    lines = baseLines + ChatLine(replyText, true, note = note,
                        actions = replyActions.ifEmpty {
                            listOfNotNull(localEdibleAction(
                                msg, settings.edibleTimerMinutes)) })
                } else {
                    lines = baseLines + ChatLine("", true)
                    placeholderAdded = true
                    val streamed = StringBuilder()
                    try {
                        var lastStreamUiMs = 0L
                        val streamedResult = streamChat(chatBody, token) { delta ->
                            streamed.append(delta)
                            val nowMs = System.currentTimeMillis()
                            if (nowMs - lastStreamUiMs >= 60) {
                                lastStreamUiMs = nowMs
                                lines = baseLines + ChatLine(streamed.toString(), true)
                            }
                        }
                        learned = streamedResult.first
                        replyActions = streamedResult.second
                        replyText = streamed.toString()
                            .ifBlank { "My brain returned an empty snack wrapper. Try again." }
                    } catch (streamError: Exception) {
                        if (chatStopped) {
                            val partial = streamed.toString()
                            lines = if (partial.isBlank()) baseLines
                                else baseLines + ChatLine(partial, true, note = "⏹ Stopped")
                            busy = false
                            return@launch
                        }
                        if (streamed.isNotEmpty()) throw streamError
                        val result = api("/v1/chat", chatBody, token)
                        replyText = result.optString("reply",
                            "My brain returned an empty snack wrapper. Try again.")
                        replyActions = parseProposedActions(result)
                        val arr = result.optJSONArray("learned") ?: JSONArray()
                        learned = (0 until arr.length()).map { arr.optString(it) }
                            .filter { it.isNotBlank() }
                    }
                    val note = if (learned.isNotEmpty())
                        "🧠 Remembered: " + learned.joinToString("; ") else ""
                    lines = baseLines + ChatLine(replyText, true, note = note,
                        actions = replyActions.ifEmpty {
                            listOfNotNull(localEdibleAction(
                                msg, settings.edibleTimerMinutes)) })
                }
                // 2.0 fallback: ask the backend to propose actions for the
                // user message when chat/stream returned none.
                if (replyActions.isEmpty() && token != null) {
                    val replyLineId = lines.lastOrNull()?.id
                    val currentToken = token
                    scope.launch {
                        try {
                            val proposed = parseProposedActions(api(
                                "/v1/actions/propose", JSONObject()
                                    .put("message", msg).put("text", msg)
                                    .put("conversationId", conversationId ?: ""),
                                currentToken))
                            if (proposed.isNotEmpty() && replyLineId != null) {
                                lines = lines.map { line ->
                                    if (line.id == replyLineId) line.copy(
                                        actions = V2Logic.dedupeActions(
                                            proposed + line.actions))
                                    else line
                                }
                            }
                        } catch (_: Exception) { /* chips are optional */ }
                    }
                }
                if (speakReplies) speakText(replyText)
                else if (continuousVoice && settings.handsFree) {
                    // No TTS to wait for: listen again right away.
                    voiceHandler.postDelayed({ startListening() }, 500)
                }
            } catch (e: CancellationException) {
                // Stopped by user: keep whatever partial is already shown.
                if (placeholderAdded && lines.lastOrNull()?.text.isNullOrBlank()) {
                    lines = baseLines
                }
            } catch (e: Exception) {
                if (chatStopped) {
                    if (placeholderAdded && lines.lastOrNull()?.text.isNullOrBlank()) {
                        lines = baseLines
                    }
                } else {
                    error = e.message ?: "Connection failed"
                    lines = baseLines + ChatLine(
                        "I couldn't reach my brain cloud. Check the API connection and try again.",
                        true)
                }
            }
            busy = false
        }
    }
    fun stopGenerating() {
        chatStopped = true
        try { activeStreamCall?.cancel() } catch (_: Exception) {}
        chatJob?.cancel()
        // busy clears when the send coroutine unwinds (partial kept), so a
        // new send can't be clobbered by the stopped one.
        voiceStatus = "Stopped."
    }
    // Hands-free wiring (assigned here because sendChatMessage is now known).
    autoSendVoiceState.value = { spoken ->
        if (busy) {
            draft = spoken
            voiceStatus = "Heard you — tap Send when this reply lands."
        } else sendChatMessage(spoken)
    }
    onTtsDoneState.value = {
        if (V2Logic.shouldAutoListen(settings.handsFree,
                settings.autoListenAfterTts, continuousVoice, busy, speaking)) {
            voiceStatus = "Your turn — listening… 🎙"
            voiceHandler.postDelayed({ startListening() }, 350)
        }
    }
    fun regenerateLast() {
        if (busy) return
        val lastUserIdx = lines.indexOfLast { !it.fromBud }
        if (lastUserIdx < 0) return
        val lastUser = lines[lastUserIdx].text.removePrefix("📷 ")
        lines = lines.take(lastUserIdx + 1)
        sendChatMessage(lastUser, appendUser = false)
    }
    fun refreshSesh() {
        scope.launch {
            try {
                val r = api("/v1/sesh", null, token, "GET")
                val active = r.optJSONObject("active")
                activeSesh = if (active == null || r.isNull("active")) null else ActiveSesh(
                    active.optString("id"), active.optString("method", "flower"),
                    active.optString("strain_name"), parseIsoMs(active.optString("started_at")))
                if (activeSesh != null) {
                    seshMethod = activeSesh!!.method
                    if (seshStrain.isBlank()) seshStrain = activeSesh!!.strain
                }
                val doses = r.optJSONArray("dosesToday") ?: JSONArray()
                dosesToday = (0 until doses.length()).map { i ->
                    val d = doses.getJSONObject(i)
                    DoseLog(d.optString("id"), d.optString("method"), d.optString("amount_label"),
                        if (d.isNull("mg")) "" else d.optString("mg"), d.optString("strain_name"),
                        d.optString("logged_at").substringAfter("T").take(5),
                        parseIsoMs(d.optString("logged_at")))
                }
                val stats = r.optJSONObject("stats")
                daysSinceDose = if (stats == null || stats.isNull("daysSinceLastDose")) null
                    else stats.optInt("daysSinceLastDose")
                sessionsThisWeek = stats?.optInt("sessionsThisWeek", 0) ?: 0
                val checkins = r.optJSONArray("checkins") ?: JSONArray()
                if (checkins.length() > 0) {
                    latestMood = checkins.getJSONObject(0).optInt("mood")
                    val latest = checkins.getJSONObject(0)
                    val today = SimpleDateFormat("yyyy-MM-dd", Locale.US)
                        .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(Date())
                    if (latest.optString("day").startsWith(today)) {
                        checkMood = latest.optInt("mood", checkMood)
                        checkSleep = latest.optInt("sleep", checkSleep)
                        checkPain = latest.optInt("pain", checkPain)
                        checkNote = latest.optString("note")
                        checkinSaved = true
                    }
                }
                try {
                    stashForDose = parseStashItems(api("/v1/stash", null, token, "GET"))
                        .filter { it.grams > 0 }
                    if (doseStashId.isNotBlank() && stashForDose.none { it.id == doseStashId }) doseStashId = ""
                    if (settings.autoDeductStash && doseStashId.isBlank() &&
                        stashForDose.isNotEmpty()) doseStashId = stashForDose[0].id
                } catch (_: Exception) { /* stash deduct picker is optional */ }
                try {
                    val strainsArr = api("/v1/strains", null, token, "GET").optJSONArray("strains") ?: JSONArray()
                    strains = (0 until strainsArr.length()).map { i ->
                        parseStrainLog(strainsArr.getJSONObject(i))
                    }
                    if (seshStrain.isBlank() && strains.isNotEmpty()) seshStrain = strains[0].strain
                } catch (_: Exception) { /* journal prefill is optional */ }
            } catch (e: Exception) { error = e.message ?: "Couldn't load your sesh" }
        }
    }

    // --- 2.0.0: actions, offline queue, quick log, onset calibration -----
    fun setActionState(lineId: String, actionId: String, state: String) {
        actionStates = actionStates + ("$lineId:$actionId" to state)
    }
    fun executeAction(lineId: String, action: ProposedAction) {
        setActionState(lineId, action.id, "busy")
        scope.launch {
            try {
                if (action.type == "edible_timer") {
                    val minutes = try {
                        JSONObject(action.payloadJson).optInt(
                            "minutes", settings.edibleTimerMinutes)
                    } catch (_: Exception) { settings.edibleTimerMinutes }
                    showEdibleNotification(context, minutes)
                    voiceStatus = "🍬 Edible wait timer set for ${minutes}m. " +
                        "I'll nudge you when it's up."
                    setActionState(lineId, action.id, "done")
                    return@launch
                }
                val payload = try { JSONObject(action.payloadJson) }
                    catch (_: Exception) { JSONObject() }
                val result = api("/v1/actions/execute", JSONObject()
                    .put("actionId", action.id).put("id", action.id)
                    .put("type", action.type).put("payload", payload)
                    .put("requiresConfirmation", action.requiresConfirmation),
                    token)
                setActionState(lineId, action.id, "done")
                voiceStatus = result.optString("message", "")
                    .ifBlank { "✓ ${action.label} — done." }
                if (V2Logic.isEdibleAction(action)) {
                    showEdibleNotification(context, settings.edibleTimerMinutes,
                        action.label)
                }
                refreshSesh()
            } catch (e: Exception) {
                // Dose actions queue offline instead of being lost.
                if (V2Logic.isDoseAction(action)) {
                    val payload = try { JSONObject(action.payloadJson) }
                        catch (_: Exception) { JSONObject() }
                    if (!payload.has("method")) {
                        payload.put("method", settings.defaultMethod)
                    }
                    if (!payload.has("amountLabel") && !payload.has("amount_label")) {
                        payload.put("amountLabel", action.label)
                    }
                    queuedCount = OfflineStore.enqueueDose(context, payload, token)
                    setActionState(lineId, action.id, "done")
                    voiceStatus = V2Logic.queuedLabel(queuedCount)
                } else {
                    setActionState(lineId, action.id,
                        "error:" + (e.message ?: "Couldn't do that. Try again."))
                }
            }
        }
    }
    fun syncQueuedDoses() {
        val current = token ?: return
        if (queueSyncing) return
        val queueScope = OfflineStore.queueScope(context)
        if (queueScope.isNotBlank() &&
            queueScope != OfflineStore.accountScope(current)) {
            // Queued under a different account: never sync into this one.
            queuedCount = OfflineStore.queuedDoses(context).size
            return
        }
        val queued = OfflineStore.queuedDoses(context)
        queuedCount = queued.size
        if (queued.isEmpty()) return
        queueSyncing = true
        scope.launch {
            var synced = 0
            for (item in queued) {
                try {
                    api("/v1/doses", JSONObject(item.bodyJson), current)
                    OfflineStore.removeQueued(context, item.localId)
                    synced++
                } catch (_: Exception) {
                    break // still offline / server down: keep the rest queued
                }
            }
            queuedCount = OfflineStore.queuedDoses(context).size
            queueSyncing = false
            if (synced > 0) {
                voiceStatus = "✓ Synced $synced queued dose" +
                    (if (synced == 1) "." else "s.")
                refreshSesh()
            }
        }
    }
    fun quickLogDose() {
        val body = JSONObject().put("method", settings.defaultMethod)
            .put("amountLabel", "Quick log").put("strainName", seshStrain.trim())
        activeSesh?.let { body.put("sessionId", it.id) }
        scope.launch {
            try {
                api("/v1/doses", body, token)
                voiceStatus = "Dose logged 🌿"
                if (settings.defaultMethod == "edible") {
                    showEdibleNotification(context, settings.edibleTimerMinutes)
                }
                refreshSesh()
            } catch (_: Exception) {
                queuedCount = OfflineStore.enqueueDose(context, body, token)
                voiceStatus = V2Logic.queuedLabel(queuedCount)
            }
        }
    }
    fun recordOnset(dose: DoseLog, event: String) {
        val nowMs = System.currentTimeMillis()
        val mins = V2Logic.onsetObservationMinutes(dose.loggedAtMs, nowMs)
        // Local personalization first (works offline).
        if (mins != null) {
            val sigma = SeshBudLogic.onsetWindows[dose.method]?.second ?: 50
            when (event) {
                "peaking" -> {
                    OnsetCalibration.record(context, dose.method, mins)
                    OnsetCalibration.record(context, dose.method, mins)
                }
                else -> OnsetCalibration.record(
                    context, dose.method, mins + sigma / 2)
            }
            peakOverrides = OnsetCalibration.peakOverrides(context)
        }
        if (dose.id.isBlank()) {
            voiceStatus = "Noted on this device — curve updated locally."
            return
        }
        scope.launch {
            try {
                val atIso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
                    .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
                    .format(Date(nowMs))
                api("/v1/doses/${dose.id}/onset", JSONObject()
                    .put("event", event).put("at", atIso)
                    .put("minutesSinceDose", mins ?: 0), token, "PATCH")
                voiceStatus = if (event == "peaking")
                    "✨ Peak noted — your curve is learning your timing."
                else "🌿 Feeling-it noted — curve updated."
            } catch (_: Exception) {
                voiceStatus = "Noted on this device — curve updated locally."
            }
        }
    }
    LaunchedEffect(token, isAppLocked) {
        if (token != null && !isAppLocked) {
            refreshSesh()
            syncQueuedDoses()
            peakOverrides = OnsetCalibration.peakOverrides(context)
            queuedCount = OfflineStore.queuedDoses(context).size
        }
    }
    // Offline cache: restore last chat for this account, then keep it fresh.
    LaunchedEffect(token, isAppLocked) {
        if (isAppLocked) return@LaunchedEffect
        val current = token ?: return@LaunchedEffect
        val scopeKey = OfflineStore.accountScope(current)
        if (cacheLoadedFor == scopeKey) return@LaunchedEffect
        cacheLoadedFor = scopeKey
        if (lines.size <= 1) {
            OfflineStore.cachedChat(context, current)?.let { cached ->
                try {
                    val arr = cached.optJSONArray("lines") ?: JSONArray()
                    val restored = (0 until arr.length()).mapNotNull { i ->
                        val o = arr.optJSONObject(i) ?: return@mapNotNull null
                        ChatLine(o.optString("text"), o.optBoolean("fromBud"),
                            note = o.optString("note"))
                    }.filter { it.text.isNotBlank() }
                    if (restored.isNotEmpty()) {
                        lines = restored
                        conversationId = cached.optString("conversationId")
                            .ifBlank { null }
                        voiceStatus = "📴 Restored your last chat from this device."
                    }
                } catch (_: Exception) { /* cache is best-effort */ }
            }
        }
    }
    LaunchedEffect(lines, conversationId, token, busy, isAppLocked) {
        if (isAppLocked) return@LaunchedEffect
        val current = token ?: return@LaunchedEffect
        if (lines.isEmpty() || busy) return@LaunchedEffect
        val arr = JSONArray()
        lines.takeLast(60).forEach { line ->
            arr.put(JSONObject().put("text", line.text)
                .put("fromBud", line.fromBud).put("note", line.note))
        }
        OfflineStore.cacheChat(context, current, arr.toString(), conversationId)
    }
    // Sync the dose queue when connectivity returns (marshaled onto main thread).
    DisposableEffect(token, isAppLocked) {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE)
            as? ConnectivityManager
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                voiceHandler.post { if (!isAppLocked) syncQueuedDoses() }
            }
        }
        try {
            manager?.registerNetworkCallback(NetworkRequest.Builder().build(), callback)
        } catch (_: Exception) { /* app-start sync still applies */ }
        onDispose {
            try { manager?.unregisterNetworkCallback(callback) }
            catch (_: Exception) {}
        }
    }
    // Persistent sesh notification follows the active sesh (+ discreet mode).
    LaunchedEffect(activeSesh?.id, settings.discreetMode, isAppLocked) {
        if (isAppLocked) return@LaunchedEffect
        val running = activeSesh
        if (running != null) {
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(
                    context, Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED) {
                notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            showSeshNotification(context, running.id, running.method,
                running.strain, running.startedAtMs)
        }
    }
    // Re-lock after long backgrounding.
    val relock by AppLockBus.relock
    LaunchedEffect(relock) {
        if (relock) {
            unlocked = false
            AppLockBus.relock.value = false
        }
    }
    // Widget / notification quick actions (gated on lock & never silently mutating).
    val pendingQuick by QuickActionBus.pending
    LaunchedEffect(pendingQuick, token, ageConfirmed, isAppLocked) {
        val action = pendingQuick ?: return@LaunchedEffect
        if (token == null || !ageConfirmed || isAppLocked) return@LaunchedEffect
        QuickActionBus.pending.value = null
        when (action) {
            QuickActionBus.LOG_DOSE -> { clearScreens(); showSesh = true }
            QuickActionBus.OPEN_SESH -> { clearScreens(); showSesh = true }
            QuickActionBus.SCAN_LABEL -> showScanner = true
        }
    }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            voiceStatus = "Attaching image…"
            scope.launch {
                val res = withContext(Dispatchers.IO) {
                    try {
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        context.contentResolver.openInputStream(uri)?.use {
                            BitmapFactory.decodeStream(it, null, bounds)
                        } ?: throw IllegalStateException("Couldn't read that image.")
                        var sample = 1
                        val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
                        while (maxDim / sample > 2560) sample *= 2
                        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                        val decoded = context.contentResolver.openInputStream(uri)?.use {
                            BitmapFactory.decodeStream(it, null, opts)
                        } ?: throw IllegalStateException("That image format couldn't be opened.")
                        val ratio = minOf(1.0, 1280.0 / maxOf(decoded.width, decoded.height))
                        val resized = if (ratio < 1.0) Bitmap.createScaledBitmap(
                            decoded, (decoded.width * ratio).toInt().coerceAtLeast(1),
                            (decoded.height * ratio).toInt().coerceAtLeast(1), true
                        ) else decoded
                        val output = java.io.ByteArrayOutputStream()
                        resized.compress(Bitmap.CompressFormat.JPEG, 82, output)
                        val b64 = Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP)
                        if (resized !== decoded) resized.recycle()
                        decoded.recycle()
                        Result.success(b64)
                    } catch (e: Exception) { Result.failure(e) }
                }
                res.onSuccess {
                    attachedImageBase64 = it
                    attachedImageMime = "image/jpeg"
                    voiceStatus = "Image attached. Ask SeshBud about it."
                }.onFailure { error = it.message ?: "Couldn't attach image" }
            }
        }
    }

    fun saveImageToGallery(bitmap: Bitmap): File {
        val directory = File(context.filesDir, "seshbud_gallery").apply { mkdirs() }
        val file = File(directory, "seshbud_${System.currentTimeMillis()}.jpg")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        galleryImages = directory.listFiles()?.filter { it.isFile && it.extension.lowercase() in listOf("jpg","jpeg","png") }
            ?.sortedByDescending { it.lastModified() }?.map { GalleryImage(it.name, it) } ?: emptyList()
        return file
    }

    fun bitmapToBase64(bitmap: Bitmap): String {
        val output = java.io.ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 88, output)
        return Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP)
    }

    // 2.0 app lock (biometric/PIN) gates everything on cold start and
    // after long backgrounding (only when signed in).
    if (isAppLocked) {
        AppLockScreen(Mint) { unlocked = true }
        return
    }

    if (!ageConfirmed) {
        Scaffold(containerColor = Color.Transparent) { pad ->
            Column(Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally) {
                BudOrb(150.dp, accentState.value, active = false, listening = false, onTap = {})
                Text("vibing", color = Muted, fontSize = 12.sp)
                Spacer(Modifier.height(14.dp))
                GradientLogo(accentState.value, 34)
                Text("ADULTS ONLY", color = Mint, fontSize = 10.sp, letterSpacing = 1.5.sp)
                Spacer(Modifier.height(28.dp))
                Text("You must be 21 or older to use SeshBud AI.", color = ConceptText,
                    fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
                Text("By continuing you agree to the Terms of Use and Privacy Policy. " +
                    "SeshBud is an AI companion, not a medical professional, and never encourages " +
                    "impaired driving or illegal activity.",
                    color = Muted, fontSize = 13.sp)
                if (ageDeclined) {
                    Spacer(Modifier.height(14.dp))
                    Text("Sorry — SeshBud AI is only for adults 21 and older.", color = Color(0xFFFF9C9C))
                }
                Spacer(Modifier.height(22.dp))
                Button(onClick = {
                    context.getSharedPreferences("seshbud_prefs", Context.MODE_PRIVATE)
                        .edit().putBoolean("age_confirmed_21", true).apply()
                    ageConfirmed = true
                }, modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = OnAccent)) {
                    Text("I'm 21 or older")
                }
                TextButton(onClick = { ageDeclined = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("I'm under 21", color = Muted)
                }
            }
        }
        return
    }

    if (token == null) {
        Scaffold(containerColor = Color.Transparent) { pad ->
            Column(Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally) {
                BudOrb(150.dp, accentState.value, active = busy, listening = false, onTap = {})
                Text(if (busy) "thinking…" else "vibing", color = Muted, fontSize = 12.sp)
                Spacer(Modifier.height(14.dp))
                GradientLogo(accentState.value, 34)
                Text("YOUR POCKET-SIZED AI SIDEKICK", color = Mint, fontSize = 10.sp, letterSpacing = 1.5.sp)
                Spacer(Modifier.height(28.dp))
                Text(if (register) "Create your account" else "Welcome back", color = ConceptText, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(12.dp))
                LaunchedEffect(Unit) {
                    if (email.isBlank() && BiometricLogin.isEnabled(context)) {
                        email = BiometricLogin.savedEmail(context)
                    }
                }
                OutlinedTextField(email, { email = it }, Modifier.fillMaxWidth(), label = { Text("Email") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(), label = { Text("Password (10+ characters)") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                if (error.isNotBlank()) Text(error, color = Color(0xFFFF9C9C), modifier = Modifier.padding(top = 8.dp))
                Spacer(Modifier.height(16.dp))
                Button(enabled = !busy, onClick = {
                    busy = true; error = ""
                    scope.launch {
                        try {
                            val result = api(if (register) "/v1/auth/register" else "/v1/auth/login",
                                JSONObject().put("email", email.trim()).put("password", password))
                            password = ""
                            unlocked = true
                            token = result.getString("token"); saveToken(token!!)
                            if (BiometricLogin.canUse(context) &&
                                !BiometricLogin.isEnabled(context) &&
                                !BiometricLogin.wasDeclined(context)) {
                                bioOfferEmail = email.trim()
                                showBioOffer = true
                            }
                        } catch (e: Exception) { error = e.message ?: "Couldn't connect to SeshBud" }
                        busy = false
                    }
                }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = OnAccent)) {
                    Text(if (busy) "Connecting…" else if (register) "Create account" else "Sign in")
                }
                if (!register && BiometricLogin.isEnabled(context) &&
                    BiometricLogin.canUse(context)) {
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(enabled = !busy, onClick = {
                        error = ""
                        BiometricLogin.login(context, onToken = { saved ->
                            unlocked = true; token = saved; saveToken(saved); password = ""
                        }, onError = { error = it })
                    }, modifier = Modifier.fillMaxWidth()) {
                        Text("👆 Use fingerprint", color = Mint)
                    }
                }
                TextButton(onClick = { register = !register; error = "" }) {
                    Text(if (register) "Already have an account? Sign in" else "New here? Create an account", color = Mint)
                }
                Text("Your account and saved memories are private to your account. Use a deployed HTTPS API.", color = Muted, fontSize = 11.sp)
            }
        }
        return
    }

    // 1.8.2: system Back closes sheets / returns to Chat instead of
    // exiting the app; on Chat itself, double-back exits.
    BackHandler {
        when {
            showToolkit -> showToolkit = false
            showVibeSheet -> showVibeSheet = false
            showHistory -> showHistory = false
            showImageStudio || showGallery || showMemories || showJournal ||
                showSesh || showStash || showProfile -> clearScreens()
            else -> {
                val nowMs = System.currentTimeMillis()
                if (nowMs - lastBackMs < 2_000) {
                    (context as? Activity)?.finish()
                } else {
                    lastBackMs = nowMs
                    Toast.makeText(context, "Press Back again to exit",
                        Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
    if (showBioOffer && token != null) {
        AlertDialog(
            onDismissRequest = { showBioOffer = false },
            title = { Text("👆 Fingerprint login?") },
            text = { Text("Sign in with your fingerprint or face next time " +
                "instead of typing your password. Your password still works " +
                "as a backup, and you can turn this off in Settings.") },
            confirmButton = {
                TextButton(onClick = {
                    showBioOffer = false
                    val current = token
                    if (current != null) {
                        BiometricLogin.enroll(context, current,
                            bioOfferEmail.ifBlank {
                                BiometricLogin.savedEmail(context) },
                            onDone = { voiceStatus =
                                "Fingerprint login on 👆" },
                            onError = { error = it })
                    }
                }) { Text("Enable", color = Mint) }
            },
            dismissButton = {
                TextButton(onClick = {
                    showBioOffer = false
                    BiometricLogin.markDeclined(context)
                }) { Text("Not now") }
            }
        )
    }
    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            title = { Text("Sign out?") },
            text = { Text("You'll need your email and password (or fingerprint login if enabled) to sign back in. " +
                "Your account, memories, journal and stash stay saved.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmSignOut = false
                    clearScreens()
                    cancelSeshNotification(context)
                    cancelEdibleNotification(context)
                    // Keep BiometricLogin enrolled across normal sign-out so
                    // fingerprint login is reachable on the sign-in screen.
                    wipeLocalUserData(wipeBiometric = false, wipeGallery = false)
                    unlocked = true
                    token = null
                    clearToken()
                }) { Text("Sign out", color = Color(0xFFFF9C9C)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmSignOut = false }) { Text("Stay") }
            }
        )
    }

    if (showScanner) {
        LabelScannerSheet(token, { pth, bdy, tok, mth -> api(pth, bdy, tok, mth) },
            Mint,
            onDismiss = { showScanner = false; refreshSesh(); journalReload++ },
            onStatus = { voiceStatus = it })
    }

    if (showToolkit) {
        val runningSesh = activeSesh
        val sheetHeight = (LocalConfiguration.current.screenHeightDp * 0.92f).dp
        ModalBottomSheet(onDismissRequest = { showToolkit = false },
            containerColor = SheetColor, contentColor = ConceptText) {
            Box(Modifier.fillMaxWidth().height(sheetHeight)) {
                ToolkitScreen(
                    token, { pth, bdy, tok, mth -> api(pth, bdy, tok, mth) }, Mint,
                    SeshBudLogic.vibeAt(vibeIdx),
                    activeStrain = runningSesh?.strain ?: seshStrain,
                    seshDurationLabel = if (runningSesh != null)
                        fmtDuration(System.currentTimeMillis() - runningSesh.startedAtMs) + " and counting"
                        else "good vibes only",
                    latestMood = latestMood,
                    edibleDefaultMinutes = settings.edibleTimerMinutes,
                    cardTemplate = settings.seshCardTemplate,
                    hideMgOnCard = settings.hideMgOnCard,
                    hideStrainOnCard = settings.hideStrainOnCard,
                    doseMgLabel = dosesToday.lastOrNull { it.mg.isNotBlank() }
                        ?.let { "${it.mg}mg" } ?: "",
                    cardTerpenes = stashForDose.firstOrNull {
                        it.terpenes.isNotBlank() }?.terpenes
                        ?: strains.firstOrNull { it.terpenes.isNotBlank() }
                            ?.terpenes ?: "",
                    onCardPrefs = { template, hideMg, hideStrain ->
                        onSettingsChanged(settings.copy(
                            seshCardTemplate = template, hideMgOnCard = hideMg,
                            hideStrainOnCard = hideStrain))
                    },
                    onBack = { showToolkit = false },
                    onChatVerdict = { prompt ->
                        showToolkit = false
                        clearScreens()
                        sendChatMessage(prompt)
                    },
                    onArtGenerated = { bitmap, note ->
                        scope.launch {
                            try {
                                val files = withContext(Dispatchers.IO) {
                                    val directory = File(context.filesDir, "seshbud_gallery").apply { mkdirs() }
                                    val file = File(directory, "seshbud_${System.currentTimeMillis()}.jpg")
                                    file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                                    directory.listFiles()?.filter { it.isFile && it.extension.lowercase() in listOf("jpg","jpeg","png") }
                                        ?.sortedByDescending { it.lastModified() }?.map { GalleryImage(it.name, it) } ?: emptyList()
                                }
                                galleryImages = files
                                voiceStatus = note
                            } catch (e: Exception) {
                                error = e.message ?: "Couldn't save image"
                            }
                        }
                    },
                    onStatus = { voiceStatus = it }
                )
            }
        }
    }

    if (showStash) {
        StashScreen(token, { pth, bdy, tok, mth -> api(pth, bdy, tok, mth) }, Mint,
            onBack = { showStash = false; refreshSesh() },
            onStatus = { voiceStatus = it },
            segmented = {
                SegmentedRow(listOf("Stash", "Journal"), "Stash", Mint) {
                    if (it == "Journal") goTab("Journal")
                }
            },
            doseIncrementGrams = settings.doseIncrementGrams,
            weeklyBudget = settings.weeklyBudget,
            bottomBar = { Column(Modifier.navigationBarsPadding()) { MainNavBar() } })
        return
    }

    val editingTagsFor = tagEditItem
    if (editingTagsFor != null) {
        AlertDialog(
            onDismissRequest = { tagEditItem = null },
            title = { Text("Tags") },
            text = {
                Column {
                    Text(editingTagsFor.name, color = Muted, fontSize = 12.sp)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(tagEditText, { tagEditText = it },
                        label = { Text("Tags (comma separated)") }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val tags = V2Logic.normalizeTags(tagEditText)
                    val next = editingTagsFor.copy(tags = tags)
                    galleryImages = galleryImages.map {
                        if (it == editingTagsFor) next else it }
                    tagEditItem = null
                    scope.launch {
                        try {
                            if (next.remoteId != null) {
                                api("/v1/gallery/${next.remoteId}/meta",
                                    JSONObject().put("favorite", next.favorite)
                                        .put("tags", JSONArray(tags)),
                                    token, "PATCH")
                            } else {
                                saveLocalGalleryMeta(context, next.name,
                                    V2Logic.GalleryMeta(next.favorite, tags))
                            }
                            galleryStatus = "Tags saved 🏷"
                        } catch (e: Exception) {
                            error = e.message ?: "Tag save failed"
                        }
                    }
                }) { Text("Save tags", color = Mint) }
            },
            dismissButton = {
                TextButton(onClick = { tagEditItem = null }) { Text("Cancel") }
            }
        )
    }


    if (showGallery) {
        LaunchedEffect(showGallery) {
            val directory = File(context.filesDir, "seshbud_gallery")
            val local = directory.listFiles()?.filter { it.isFile && it.extension.lowercase() in listOf("jpg","jpeg","png") }
                ?.sortedByDescending { it.lastModified() }?.map { file ->
                    val meta = localGalleryMeta(context, file.name)
                    GalleryImage(file.name, file, favorite = meta.favorite,
                        tags = meta.tags)
                } ?: emptyList()
            galleryImages = local
            try {
                val remote = api("/v1/gallery", null, token, "GET").optJSONArray("images") ?: JSONArray()
                val cloud = (0 until remote.length()).map { index ->
                    val item = remote.getJSONObject(index)
                    val meta = galleryMetaFromJson(item)
                    GalleryImage("☁ " + item.optString("file_name"),
                        File(context.cacheDir, "cloud_${item.getString("id")}.jpg"),
                        item.getString("id"), favorite = meta.favorite, tags = meta.tags)
                }
                val cloudNames = cloud.map { it.name.removePrefix("☁ ") }.toSet()
                galleryImages = local.filterNot { it.name in cloudNames } + cloud
                galleryStatus = if (cloud.isEmpty())
                    "Cloud vault is on — new creations auto-save here. Nothing saved yet."
                    else "☁ ${cloud.size} in your cloud vault. Tap one to view, edit, share, or set as wallpaper."
                for (item in cloud) {
                    val id = item.remoteId ?: continue
                    if (galleryThumbs.containsKey(id)) continue
                    try {
                        val remote = api("/v1/gallery/$id", null, token, "GET")
                        val bmp = withContext(Dispatchers.IO) {
                            val bytes = Base64.decode(remote.getString("imageBase64"), Base64.DEFAULT)
                            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                            var sample = 1
                            val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
                            while (maxDim / sample > 320) sample *= 2
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
                                BitmapFactory.Options().apply { inSampleSize = sample })
                        }
                        bmp?.let { galleryThumbs[id] = it }
                    } catch (_: Exception) { /* thumbnail is best-effort */ }
                }
            } catch (_: Exception) {
                galleryStatus = "Cloud vault isn't connected yet — showing device images. Creations still save on this phone."
            }
        }
        Scaffold(containerColor = Color.Transparent, bottomBar = { Column(Modifier.navigationBarsPadding()) { MainNavBar() } }, topBar = {
            TopAppBar(title = { Text("Studio · Vault", color = ConceptText) },
                navigationIcon = { TextButton(onClick = { showGallery = false }) { Text("Back", color = Mint) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Night))
        }) { pad ->
            Column(Modifier.fillMaxSize().padding(pad).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SegmentedRow(listOf("Create", "Vault"), "Vault", Mint) {
                    if (it == "Create") goTab("Studio")
                }
                Text("DEVICE + CLOUD GALLERY", color = Mint, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                if (galleryStatus.isNotBlank()) Text(galleryStatus, color = Muted, fontSize = 12.sp)
                Button(onClick = {
                    busy = true
                    scope.launch {
                        try {
                            val directory = File(context.filesDir, "seshbud_gallery")
                            val local = directory.listFiles()?.filter { it.isFile && it.extension.lowercase() in listOf("jpg","jpeg","png") } ?: emptyList()
                            val before = api("/v1/gallery", null, token, "GET").optJSONArray("images") ?: JSONArray()
                            val existingNames = (0 until before.length()).map { before.getJSONObject(it).optString("file_name") }.toSet()
                            var uploaded = 0
                            for (file in local.filterNot { it.name in existingNames }) {
                                val bytes = file.readBytes()
                                val encoded = Base64.encodeToString(bytes, Base64.NO_WRAP)
                                api("/v1/gallery", JSONObject().put("fileName", file.name)
                                    .put("mimeType", "image/jpeg").put("imageBase64", encoded), token)
                                uploaded++
                            }
                            voiceStatus = "$uploaded new device images synced to cloud."
                            val refresh = api("/v1/gallery", null, token, "GET").optJSONArray("images") ?: JSONArray()
                            val cloud = (0 until refresh.length()).map { idx ->
                                val item = refresh.getJSONObject(idx)
                                val meta = galleryMetaFromJson(item)
                    GalleryImage("☁ " + item.optString("file_name"),
                        File(context.cacheDir, "cloud_${item.getString("id")}.jpg"),
                        item.getString("id"), favorite = meta.favorite, tags = meta.tags)
                            }
                            val cloudNames = cloud.map { it.name.removePrefix("☁ ") }.toSet()
                            val locals = local.filterNot { it.name in cloudNames }.map { file ->
                                val meta = localGalleryMeta(context, file.name)
                                GalleryImage(file.name, file,
                                    favorite = meta.favorite, tags = meta.tags)
                            }
                            galleryImages = locals + cloud
                        } catch (e: Exception) { error = e.message ?: "Cloud sync failed" }
                        busy = false
                    }
                }, enabled = !busy, colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = OnAccent)) {
                    Text(if (busy) "Syncing…" else "Sync device images to cloud")
                }
                OutlinedTextField(galleryQuery, { galleryQuery = it },
                    Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("🔎 Search name or tag") },
                    shape = RoundedCornerShape(999.dp))
                val allTags = galleryImages.flatMap { it.tags }.distinct().sorted()
                Row(Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (listOf("All", "Favorites") + allTags).forEach { filter ->
                        FilterChip(selected = galleryFilter == filter,
                            onClick = { galleryFilter = filter },
                            label = { Text(
                                if (filter == "Favorites") "★ Favorites" else filter,
                                fontSize = 11.sp) })
                    }
                }
                val visibleGallery = galleryImages.filter { item ->
                    V2Logic.galleryMatches(item.name,
                        V2Logic.GalleryMeta(item.favorite, item.tags),
                        galleryFilter, galleryQuery)
                }
                if (galleryImages.isEmpty()) Text("Your gallery is empty. Create an image in Image Studio to get started.", color = Muted)
                else if (visibleGallery.isEmpty()) Text(
                    "Nothing matches that filter yet.", color = Muted)
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(visibleGallery, key = { it.remoteId ?: it.file.absolutePath }) { item ->
                        val itemBitmap by produceState<Bitmap?>(
                            initialValue = item.remoteId?.let { galleryThumbs[it] },
                            key1 = item.file.absolutePath,
                            key2 = item.remoteId,
                            key3 = item.remoteId?.let { galleryThumbs[it] }
                        ) {
                            if (item.remoteId != null) {
                                value = galleryThumbs[item.remoteId]
                            } else {
                                value = withContext(Dispatchers.IO) {
                                    try {
                                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                        BitmapFactory.decodeFile(item.file.absolutePath, bounds)
                                        var sample = 1
                                        val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
                                        while (maxDim / sample > 256) sample *= 2
                                        BitmapFactory.decodeFile(item.file.absolutePath,
                                            BitmapFactory.Options().apply { inSampleSize = sample })
                                    } catch (_: Exception) { null }
                                }
                            }
                        }
                        Surface(color = Panel, border = BorderStroke(1.dp, GlassBorder), shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.fillMaxWidth()) {
                                Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    val thumb = itemBitmap
                                    if (thumb != null) {
                                        Image(thumb.asImageBitmap(), contentDescription = item.name,
                                            modifier = Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)),
                                            contentScale = ContentScale.Crop)
                                        Spacer(Modifier.width(10.dp))
                                    }
                                    Text(item.name, color = ConceptText, modifier = Modifier.weight(1f), fontSize = 12.sp)
                                    TextButton(onClick = {
                                        if (item.remoteId == null) {
                                            scope.launch {
                                                selectedGalleryImage = withContext(Dispatchers.IO) {
                                                    BitmapFactory.decodeFile(item.file.absolutePath)
                                                }
                                                showGallery = false
                                                showImageStudio = true
                                            }
                                        } else {
                                            busy = true
                                            scope.launch {
                                                try {
                                                    val remote = api("/v1/gallery/${item.remoteId}", null, token, "GET")
                                                    selectedGalleryImage = withContext(Dispatchers.IO) {
                                                        val bytes = Base64.decode(remote.getString("imageBase64"), Base64.DEFAULT)
                                                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                                                    }
                                                    showGallery = false; showImageStudio = true
                                                } catch (e: Exception) { error = e.message ?: "Cloud image download failed" }
                                                busy = false
                                            }
                                        }
                                    }) { Text("Open", color = Mint) }
                                    TextButton(onClick = {
                                        scope.launch {
                                            try {
                                                if (item.remoteId != null) {
                                                    api("/v1/gallery/${item.remoteId}", null, token, "DELETE")
                                                    galleryThumbs.remove(item.remoteId)
                                                } else {
                                                    withContext(Dispatchers.IO) { item.file.delete() }
                                                }
                                                galleryImages = galleryImages.filterNot { it == item }
                                            } catch (e: Exception) { error = e.message ?: "Image delete failed" }
                                        }
                                    }) { Text("Delete", color = Color(0xFFFF9C9C)) }
                                }
                                if (itemBitmap != null) {
                                    val bmp = itemBitmap!!
                                    Row(Modifier.padding(start = 10.dp, bottom = 6.dp)) {
                                        TextButton(onClick = {
                                            scope.launch {
                                                try { galleryStatus = withContext(Dispatchers.IO) { saveBitmapToPhone(context, bmp) } }
                                                catch (e: Exception) { error = e.message ?: "Save failed" }
                                            }
                                        }) { Text("Save", color = Mint, fontSize = 11.sp) }
                                        TextButton(onClick = {
                                            scope.launch {
                                                try { withContext(Dispatchers.IO) { shareBitmap(context, bmp) } }
                                                catch (e: Exception) { error = e.message ?: "Share failed" }
                                            }
                                        }) { Text("Share", color = Mint, fontSize = 11.sp) }
                                        TextButton(onClick = {
                                            scope.launch {
                                                try {
                                                    withContext(Dispatchers.IO) { setWallpaper(context, bmp) }
                                                    galleryStatus = "Wallpaper set 🖼️"
                                                } catch (e: Exception) { error = e.message ?: "Wallpaper failed" }
                                            }
                                        }) { Text("Wallpaper", color = Mint, fontSize = 11.sp) }
                                        TextButton(onClick = {
                                            // Remix-to-edit: open in Studio prefilled.
                                            selectedGalleryImage = bmp
                                            imageEditPrompt = "Remix this image: "
                                            showGallery = false
                                            showImageStudio = true
                                        }) { Text("🎨 Remix", color = Mint, fontSize = 11.sp) }
                                    }
                                }
                                Row(Modifier.padding(start = 10.dp, bottom = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    TextButton(onClick = {
                                        val next = item.copy(favorite = !item.favorite)
                                        galleryImages = galleryImages.map {
                                            if (it == item) next else it }
                                        scope.launch {
                                            try {
                                                if (item.remoteId != null) {
                                                    api("/v1/gallery/${item.remoteId}/meta",
                                                        JSONObject()
                                                            .put("favorite", next.favorite)
                                                            .put("tags", JSONArray(next.tags)),
                                                        token, "PATCH")
                                                } else {
                                                    saveLocalGalleryMeta(context, item.name,
                                                        V2Logic.GalleryMeta(
                                                            next.favorite, next.tags))
                                                }
                                            } catch (e: Exception) {
                                                error = e.message ?: "Favorite failed"
                                            }
                                        }
                                    }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                                        Text(if (item.favorite) "★ Favorite" else "☆ Favorite",
                                            color = if (item.favorite) ConceptGold else Muted,
                                            fontSize = 11.sp)
                                    }
                                    if (item.tags.isNotEmpty()) {
                                        Text(item.tags.joinToString(" ") { "#$it" },
                                            color = Mint, fontSize = 11.sp,
                                            modifier = Modifier.weight(1f))
                                    } else Spacer(Modifier.weight(1f))
                                    TextButton(onClick = {
                                        tagEditItem = item
                                        tagEditText = item.tags.joinToString(", ")
                                    }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                                        Text("🏷 Tags", color = Mint, fontSize = 11.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        return
    }

    if (showImageStudio) {
        Scaffold(containerColor = Color.Transparent, bottomBar = { Column(Modifier.navigationBarsPadding()) { MainNavBar() } }, topBar = {
            TopAppBar(title = { Text("Studio · Create", color = ConceptText) },
                navigationIcon = { TextButton(onClick = { showImageStudio = false; selectedGalleryImage = null }) { Text("Back", color = Mint) } },
                actions = { TextButton(onClick = { showGallery = true; showImageStudio = false }) { Text("Gallery", color = Mint) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Night))
        }) { pad ->
            Column(Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SegmentedRow(listOf("Create", "Vault"), "Create", Mint) {
                    if (it == "Vault") goTab("Vault")
                }
                Text("CREATE SOMETHING ORIGINAL", color = Mint, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                OutlinedTextField(imagePrompt, { imagePrompt = it }, Modifier.fillMaxWidth(),
                    label = { Text("Describe the image you want") }, minLines = 2)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        busy = true; error = ""; generatedImage = null
                        scope.launch {
                            try {
                                val result = api("/v1/images/generate", JSONObject().put("prompt", imagePrompt), token)
                                val (decoded, files) = withContext(Dispatchers.IO) {
                                    val bytes = Base64.decode(result.getString("imageBase64"), Base64.DEFAULT)
                                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                                        ?: throw IllegalStateException("The generated image could not be decoded.")
                                    val directory = File(context.filesDir, "seshbud_gallery").apply { mkdirs() }
                                    val file = File(directory, "seshbud_${System.currentTimeMillis()}.jpg")
                                    file.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                                    val list = directory.listFiles()?.filter { it.isFile && it.extension.lowercase() in listOf("jpg","jpeg","png") }
                                        ?.sortedByDescending { it.lastModified() }?.map { GalleryImage(it.name, it) } ?: emptyList()
                                    bmp to list
                                }
                                generatedImage = decoded
                                galleryImages = files
                                selectedGalleryImage = null
                                voiceStatus = if ((!result.isNull("galleryId") && result.optString("galleryId").isNotBlank()))
                                    "Saved to your cloud vault ☁" else "Saved on this device."
                            } catch (e: Exception) { error = e.message ?: "Image generation failed" }
                            busy = false
                        }
                    }, enabled = !busy && imagePrompt.trim().length >= 3,
                        colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = OnAccent)) {
                        Text(if (busy) "Creating…" else "Generate")
                    }
                    OutlinedButton(onClick = { showGallery = true; showImageStudio = false }) { Text("My gallery") }
                }
                val preview = selectedGalleryImage ?: generatedImage
                preview?.let { bitmap ->
                    Image(bitmap.asImageBitmap(), contentDescription = "Image preview",
                        modifier = Modifier.fillMaxWidth().weight(1f))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            scope.launch {
                                try { voiceStatus = withContext(Dispatchers.IO) { saveBitmapToPhone(context, bitmap) } }
                                catch (e: Exception) { error = e.message ?: "Save failed" }
                            }
                        }) { Text("Save to phone", color = Mint, fontSize = 11.sp) }
                        OutlinedButton(onClick = {
                            scope.launch {
                                try { withContext(Dispatchers.IO) { shareBitmap(context, bitmap) } }
                                catch (e: Exception) { error = e.message ?: "Share failed" }
                            }
                        }) { Text("Share", color = Mint, fontSize = 11.sp) }
                        OutlinedButton(onClick = {
                            scope.launch {
                                try {
                                    withContext(Dispatchers.IO) { setWallpaper(context, bitmap) }
                                    voiceStatus = "Wallpaper set 🖼️"
                                } catch (e: Exception) { error = e.message ?: "Wallpaper failed" }
                            }
                        }) { Text("Wallpaper", color = Mint, fontSize = 11.sp) }
                    }
                    if (voiceStatus.isNotBlank()) Text(voiceStatus, color = Mint, fontSize = 11.sp)
                    Text("EDIT THIS IMAGE", color = Mint, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    OutlinedTextField(imageEditPrompt, { imageEditPrompt = it }, Modifier.fillMaxWidth(),
                        label = { Text("What should change?") }, minLines = 2)
                    Button(onClick = {
                        busy = true; error = ""
                        scope.launch {
                            try {
                                val encoded = withContext(Dispatchers.IO) { bitmapToBase64(downscaleForEdit(bitmap)) }
                                val result = api("/v1/images/edit", JSONObject()
                                    .put("prompt", imageEditPrompt)
                                    .put("imageData", encoded)
                                    .put("imageMime", "image/jpeg"), token)
                                val (edited, files) = withContext(Dispatchers.IO) {
                                    val bytes = Base64.decode(result.getString("imageBase64"), Base64.DEFAULT)
                                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                                        ?: throw IllegalStateException("The edited image could not be decoded.")
                                    val directory = File(context.filesDir, "seshbud_gallery").apply { mkdirs() }
                                    val file = File(directory, "seshbud_${System.currentTimeMillis()}.jpg")
                                    file.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                                    val list = directory.listFiles()?.filter { it.isFile && it.extension.lowercase() in listOf("jpg","jpeg","png") }
                                        ?.sortedByDescending { it.lastModified() }?.map { GalleryImage(it.name, it) } ?: emptyList()
                                    bmp to list
                                }
                                generatedImage = edited
                                galleryImages = files
                                selectedGalleryImage = null
                                voiceStatus = if ((!result.isNull("galleryId") && result.optString("galleryId").isNotBlank()))
                                    "Edit saved to your cloud vault ☁" else "Edit saved on this device."
                                imageEditPrompt = ""
                            } catch (e: Exception) { error = e.message ?: "Image editing failed" }
                            busy = false
                        }
                    }, enabled = !busy && imageEditPrompt.trim().length >= 3,
                        colors = ButtonDefaults.buttonColors(containerColor = Panel, contentColor = Mint)) {
                        Text(if (busy) "Editing…" else "Edit image")
                    }
                }
                if (error.isNotBlank()) Text(error, color = Color(0xFFFF9C9C))
                Text("Creations auto-save to your cloud vault when it is connected, and always save on this device.",
                    color = Muted, fontSize = 11.sp)
            }
        }
        return
    }

    if (showProfile) {
        SettingsScreen(
            accent = Mint,
            settings = settings, onSettings = { onSettingsChanged(it) },
            persona = persona, onPersona = { persona = it; scheduleSettingsSync() },
            deepAnswers = deepAnswers,
            onDeepAnswers = { deepAnswers = it; scheduleSettingsSync() },
            autoMemory = autoMemory,
            onAutoMemory = { autoMemory = it; scheduleSettingsSync() },
            speakReplies = speakReplies,
            onSpeakReplies = {
                speakReplies = it
                if (!it) { tts?.stop(); speaking = false }
                scheduleSettingsSync()
            },
            displayName = displayName,
            onDisplayName = { displayName = it; scheduleSettingsSync() },
            voiceNames = voiceNames,
            onTestVoice = {
                speakText("Yo, it's SeshBud. This is how I'll sound. " +
                    "Pretty chill, right?", "seshbud-test-voice")
            },
            onManageMemories = { showProfile = false; showMemories = true },
            onExport = {
                busy = true; error = ""
                scope.launch {
                    try {
                        val result = api("/v1/me/export", null, token, "GET")
                        val file = withContext(Dispatchers.IO) {
                            val dir = File(context.cacheDir, "share").apply { mkdirs() }
                            File(dir, "seshbud-export.json").apply { writeText(result.toString(2)) }
                        }
                        val uri = FileProvider.getUriForFile(context,
                            context.packageName + ".fileprovider", file)
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "application/json"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            putExtra(Intent.EXTRA_SUBJECT, "My SeshBud data export")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(share,
                            "Save or share your SeshBud export"))
                        voiceStatus = "Export ready 📦"
                    } catch (e: Exception) { error = e.message ?: "Export failed" }
                    busy = false
                }
            },
            onChangePassword = { current, new ->
                busy = true; error = ""
                scope.launch {
                    try {
                        val result = api("/v1/me/password",
                            JSONObject().put("currentPassword", current)
                                .put("newPassword", new), token, "PATCH")
                        val freshToken = result.optString("token")
                        if (freshToken.isNotBlank()) {
                            saveToken(freshToken); token = freshToken
                            if (BiometricLogin.isEnabled(context)) {
                                // Old saved token is revoked server-side.
                                bioOfferEmail =
                                    BiometricLogin.savedEmail(context)
                                BiometricLogin.disable(context)
                                showBioOffer = true
                            }
                        }
                        voiceStatus = "Password updated. Other sessions signed out."
                    } catch (e: Exception) {
                        error = e.message ?: "Password update failed"
                    }
                    busy = false
                }
            },
            onSignOut = { confirmSignOut = true },
            onEnableBiometricLogin = { onResult ->
                val current = token
                if (current != null) {
                    BiometricLogin.enroll(context, current,
                        email.trim().ifBlank {
                            BiometricLogin.savedEmail(context) },
                        onDone = {
                            voiceStatus = "Fingerprint login on 👆"
                            onResult(true)
                        },
                        onError = {
                            error = it
                            onResult(false)
                        })
                } else {
                    onResult(false)
                }
            },
            onDeleteAccount = { deletePassword ->
                busy = true; error = ""
                scope.launch {
                    try {
                        api("/v1/me", JSONObject().put("password", deletePassword),
                            token, "DELETE")
                        // Same notification teardown as sign-out: no sesh /
                        // edible notification may outlive the deleted account.
                        cancelSeshNotification(context)
                        cancelEdibleNotification(context)
                        wipeLocalUserData(wipeBiometric = true, wipeGallery = true)
                        unlocked = true
                        clearToken(); token = null; clearScreens()
                    } catch (e: Exception) {
                        error = e.message ?: "Account deletion failed"
                    }
                    busy = false
                }
            },
            diagnostics = diagnosticsText,
            onDiagnostics = {
                busy = true
                scope.launch {
                    diagnosticsText = try {
                        api("/ready", null, token, "GET").toString(2)
                    } catch (e: Exception) {
                        "Couldn't reach /ready: ${e.message ?: "unknown error"}"
                    }
                    busy = false
                }
            },
            busy = busy, status = voiceStatus, error = error,
            onBack = { showProfile = false },
            bottomBar = { MainNavBar() }
        )
        return
    }

    if (showMemories) {
        var confirmDeleteAllMemories by remember { mutableStateOf(false) }
        LaunchedEffect(token) {
            try {
                val result = api("/v1/memories", null, token, "GET")
                val arr = result.optJSONArray("memories") ?: JSONArray()
                memories = (0 until arr.length()).map { val m = arr.getJSONObject(it); m.optString("id") to m.optString("content") }
            } catch (e: Exception) { error = e.message ?: "Couldn't load memories" }
        }
        if (confirmDeleteAllMemories) {
            AlertDialog(
                onDismissRequest = { confirmDeleteAllMemories = false },
                title = { Text("Delete all memories?") },
                text = { Text("This permanently removes every saved memory from your account.") },
                confirmButton = {
                    TextButton(enabled = !busy, onClick = {
                        confirmDeleteAllMemories = false
                        busy = true
                        scope.launch {
                            try { api("/v1/memories", null, token, "DELETE"); memories = emptyList() }
                            catch (e: Exception) { error = e.message ?: "Delete failed" }
                            busy = false
                        }
                    }) { Text("Delete all", color = Color(0xFFFF9C9C)) }
                },
                dismissButton = {
                    TextButton(onClick = { confirmDeleteAllMemories = false }) { Text("Cancel") }
                }
            )
        }
        Scaffold(containerColor = Color.Transparent, bottomBar = { Column(Modifier.navigationBarsPadding()) { MainNavBar() } }, topBar = {
            TopAppBar(title = { Text("Your Bud's Memory", color = ConceptText) },
                navigationIcon = { TextButton(onClick = { showMemories = false }) { Text("Back", color = Mint) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Night))
        }) { pad ->
            Column(Modifier.fillMaxSize().padding(pad).padding(18.dp)) {
                Text("Only save details you want SeshBud to use. You can delete them anytime.", color = Muted, fontSize = 12.sp)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(memoryDraft, { memoryDraft = it }, Modifier.fillMaxWidth(), label = { Text(if (editingMemoryId != null) "Edit memory" else "Add a memory") })
                Button(enabled = memoryDraft.isNotBlank() && !busy, onClick = {
                    busy = true
                    scope.launch {
                        try {
                            val editId = editingMemoryId
                            if (editId != null) {
                                api("/v1/memories/$editId",
                                    JSONObject().put("content", memoryDraft.trim()),
                                    token, "PATCH")
                                editingMemoryId = null
                            } else {
                                api("/v1/memories", JSONObject().put("content", memoryDraft).put("category", "other"), token)
                            }
                            memoryDraft = ""
                            val r = api("/v1/memories", null, token, "GET")
                            val a = r.optJSONArray("memories") ?: JSONArray()
                            memories = (0 until a.length()).map { val m = a.getJSONObject(it); m.optString("id") to m.optString("content") }
                        } catch (e: Exception) { error = e.message ?: "Save failed" }
                        busy = false
                    }
                }, colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = OnAccent)) {
                    Text(if (editingMemoryId != null) "Save changes" else "Save memory")
                }
                if (editingMemoryId != null) {
                    TextButton(onClick = { editingMemoryId = null; memoryDraft = "" }) {
                        Text("Cancel edit", color = Muted)
                    }
                }
                TextButton(enabled = memories.isNotEmpty() && !busy,
                    onClick = { confirmDeleteAllMemories = true }) {
                    Text("Delete all memories", color = Color(0xFFFF9C9C))
                }
                if (error.isNotBlank()) Text(error, color = Color(0xFFFF9C9C))
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(memories, key = { it.first }) { memory -> Surface(color = Panel, border = BorderStroke(1.dp, GlassBorder), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(memory.second, Modifier.weight(1f), color = ConceptText)
                            TextButton(onClick = {
                                editingMemoryId = memory.first
                                memoryDraft = memory.second
                            }) { Text("Edit", color = Mint) }
                            TextButton(onClick = {
                                scope.launch {
                                    try {
                                        api("/v1/memories/${memory.first}", null, token, "DELETE")
                                        memories = memories.filterNot { it.first == memory.first }
                                    } catch (e: Exception) { error = e.message ?: "Delete failed" }
                                }
                            }) { Text("Delete", color = Color(0xFFFF9C9C)) }
                        }
                    } }
                }
            }
        }
        return
    }

    if (showJournal) {
        LaunchedEffect(token, journalReload) {
            try {
                val result = api("/v1/strains", null, token, "GET")
                OfflineStore.cacheJson(context, "journal_" + OfflineStore.accountScope(token), result.toString())
                val arr = result.optJSONArray("strains") ?: JSONArray()
                strains = (0 until arr.length()).map {
                    parseStrainLog(arr.getJSONObject(it)) }
            } catch (e: Exception) {
                val cached = OfflineStore.cachedJson(context, "journal_" + OfflineStore.accountScope(token))
                if (cached != null) {
                    try {
                        val arr = JSONObject(cached).optJSONArray("strains")
                            ?: JSONArray()
                        strains = (0 until arr.length()).map {
                            parseStrainLog(arr.getJSONObject(it)) }
                        voiceStatus = "📴 Offline — showing your cached journal."
                    } catch (_: Exception) {
                        error = e.message ?: "Couldn't load journal"
                    }
                } else error = e.message ?: "Couldn't load journal"
            }
        }
        Scaffold(containerColor = Color.Transparent, bottomBar = { Column(Modifier.navigationBarsPadding()) { MainNavBar() } }, topBar = {
            TopAppBar(title = { Text("Strain Journal", color = ConceptText) },
                navigationIcon = { TextButton(onClick = { showJournal = false }) { Text("Back", color = Mint) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Night))
        }) { pad ->
            Column(Modifier.fillMaxSize().padding(pad).padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SegmentedRow(listOf("Stash", "Journal"), "Journal", Mint) {
                    if (it == "Stash") goTab("Stash")
                }
                Text("Log what you tried — SeshBud uses your journal when recommending strains.",
                    color = Muted, fontSize = 12.sp)
                OutlinedButton(onClick = { showScanner = true }) {
                    Text("📷 Scan a product label", color = Mint)
                }
                OutlinedTextField(strainName, { strainName = it }, Modifier.fillMaxWidth(),
                    label = { Text("Strain name") }, singleLine = true)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Rating", color = Muted)
                    Spacer(Modifier.width(8.dp))
                    (1..5).forEach { star ->
                        TextButton(onClick = { strainRating = star },
                            contentPadding = PaddingValues(horizontal = 2.dp)) {
                            Text(if (star <= strainRating) "★" else "☆",
                                color = if (star <= strainRating) Mint else Muted, fontSize = 22.sp)
                        }
                    }
                }
                OutlinedTextField(strainEffects, { strainEffects = it }, Modifier.fillMaxWidth(),
                    label = { Text("Effects (e.g. sleepy, giggly, pain relief)") })
                OutlinedTextField(strainNotes, { strainNotes = it }, Modifier.fillMaxWidth(),
                    label = { Text("Notes") })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(strainThc,
                        { strainThc = it.filter { c -> c.isDigit() || c == '.' } },
                        Modifier.weight(1f), label = { Text("THC %") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number))
                    OutlinedTextField(strainCbd,
                        { strainCbd = it.filter { c -> c.isDigit() || c == '.' } },
                        Modifier.weight(1f), label = { Text("CBD %") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number))
                    OutlinedTextField(strainPrice,
                        { strainPrice = it.filter { c -> c.isDigit() || c == '.' } },
                        Modifier.weight(1f), label = { Text("$/gram") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number))
                }
                OutlinedTextField(strainTerpenes, { strainTerpenes = it },
                    Modifier.fillMaxWidth(),
                    label = { Text("Terpenes (myrcene, limonene…)") },
                    singleLine = true)
                Button(enabled = strainName.isNotBlank() && !busy, onClick = {
                    busy = true
                    scope.launch {
                        try {
                            val strainBody = JSONObject().put("strain", strainName.trim())
                                .put("effects", strainEffects.trim()).put("rating", strainRating)
                                .put("notes", strainNotes.trim())
                            strainThc.toDoubleOrNull()?.let {
                                strainBody.put("thcPercent", it) }
                            strainCbd.toDoubleOrNull()?.let {
                                strainBody.put("cbdPercent", it) }
                            if (strainTerpenes.isNotBlank()) {
                                strainBody.put("terpenes", strainTerpenes.trim())
                            }
                            strainPrice.toDoubleOrNull()?.let {
                                strainBody.put("pricePerGram", it) }
                            val editStrainId = editingStrainId
                            if (editStrainId != null) {
                                api("/v1/strains/$editStrainId", strainBody, token, "PATCH")
                                editingStrainId = null
                            } else api("/v1/strains", strainBody, token)
                            strainName = ""; strainEffects = ""; strainNotes = ""; strainRating = 5
                            strainThc = ""; strainCbd = ""; strainTerpenes = ""
                            strainPrice = ""
                            val result = api("/v1/strains", null, token, "GET")
                            OfflineStore.cacheJson(context, "journal_" + OfflineStore.accountScope(token), result.toString())
                            val arr = result.optJSONArray("strains") ?: JSONArray()
                            strains = (0 until arr.length()).map {
                                parseStrainLog(arr.getJSONObject(it)) }
                        } catch (e: Exception) { error = e.message ?: "Save failed" }
                        busy = false
                    }
                }, colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = OnAccent)) {
                    Text(if (editingStrainId != null) "Save changes" else "Log strain")
                }
                if (editingStrainId != null) {
                    TextButton(onClick = {
                        editingStrainId = null; strainName = ""; strainEffects = ""
                        strainNotes = ""; strainRating = 5
                        strainThc = ""; strainCbd = ""; strainTerpenes = ""
                        strainPrice = ""
                    }) { Text("Cancel edit", color = Muted) }
                }
                if (error.isNotBlank()) Text(error, color = Color(0xFFFF9C9C))
                if (strains.isEmpty()) Text("Nothing logged yet. Your first entry teaches SeshBud your taste.", color = Muted)
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(strains, key = { it.id }) { log ->
                        Surface(color = Panel, border = BorderStroke(1.dp, GlassBorder), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(log.strain, color = ConceptText, fontWeight = FontWeight.Bold)
                                    Text("★".repeat(log.rating) + "☆".repeat(5 - log.rating), color = Mint, fontSize = 13.sp)
                                    if (log.effects.isNotBlank()) Text(log.effects, color = Muted, fontSize = 12.sp)
                                    val chem = chemLabel(log.thcPercent, log.cbdPercent,
                                        log.terpenes, log.pricePerGram)
                                    if (chem.isNotBlank()) Text(chem, color = Mint, fontSize = 11.sp)
                                    if (log.notes.isNotBlank()) Text(log.notes, color = Muted, fontSize = 12.sp)
                                }
                                TextButton(onClick = {
                                    editingStrainId = log.id; strainName = log.strain
                                    strainEffects = log.effects; strainNotes = log.notes
                                    strainRating = log.rating.coerceIn(1, 5)
                                    strainThc = log.thcPercent?.let { trimNum(it) } ?: ""
                                    strainCbd = log.cbdPercent?.let { trimNum(it) } ?: ""
                                    strainTerpenes = log.terpenes
                                    strainPrice = log.pricePerGram?.let { trimNum(it) } ?: ""
                                }) { Text("Edit", color = Mint) }
                                TextButton(onClick = {
                                    scope.launch {
                                        try {
                                            api("/v1/strains/${log.id}", null, token, "DELETE")
                                            strains = strains.filterNot { it.id == log.id }
                                        } catch (e: Exception) { error = e.message ?: "Delete failed" }
                                    }
                                }) { Text("Delete", color = Color(0xFFFF9C9C)) }
                            }
                        }
                    }
                }
            }
        }
        return
    }

    if (showSesh) {
        LaunchedEffect(showSesh) {
            refreshSesh()
            if (activeSesh == null) seshMethod = settings.defaultMethod
            if (doseMg.isBlank()) doseMg = settings.doseIncrementMg.toInt().toString()
            if (doseAmount.isBlank())
                doseAmount = "%.1fg".format(settings.doseIncrementGrams)
        }
        var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
        LaunchedEffect(activeSesh?.id) {
            while (activeSesh != null) {
                nowMs = System.currentTimeMillis()
                kotlinx.coroutines.delay(1000)
            }
        }
        Scaffold(containerColor = Color.Transparent, bottomBar = { Column(Modifier.navigationBarsPadding()) { MainNavBar() } }, topBar = {
            TopAppBar(title = { Text("Sesh Companion", color = ConceptText) },
                navigationIcon = { TextButton(onClick = { showSesh = false }) { Text("Back", color = Mint) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Night))
        }) { pad ->
            Column(
                Modifier.fillMaxSize().padding(pad).padding(18.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("SESSION + DOSE + CHECK-IN", color = Mint, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                // Streak / T-break card
                Surface(color = Panel, border = BorderStroke(1.dp, GlassBorder), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp)) {
                        val days = daysSinceDose
                        Text(when {
                            days == null -> "🌱 No doses logged yet — your streak starts with your first log."
                            days == 0 -> "🌿 Dosed today · ${dosesToday.size} dose${if (dosesToday.size == 1) "" else "s"} · $sessionsThisWeek sesh${if (sessionsThisWeek == 1) "" else "es"} this week"
                            else -> "💪 T-break day $days · $sessionsThisWeek sesh${if (sessionsThisWeek == 1) "" else "es"} this week"
                        }, color = ConceptText, fontSize = 13.sp)
                        Text("SeshBud sees this in chat, so he can pace with you — never lecture you.",
                            color = Muted, fontSize = 11.sp)
                    }
                }
                if (queuedCount > 0) {
                    Surface(color = Panel, border = BorderStroke(1.dp,
                        ConceptGold.copy(alpha = 0.7f)),
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(V2Logic.queuedLabel(queuedCount),
                                color = ConceptText, fontSize = 13.sp,
                                modifier = Modifier.weight(1f))
                            TextButton(onClick = { syncQueuedDoses() },
                                enabled = !queueSyncing) {
                                Text(if (queueSyncing) "Syncing…" else "Sync now",
                                    color = Mint, fontSize = 12.sp)
                            }
                        }
                    }
                }
                EdibleGuardrailCard(
                    dosesToday.filter { it.method == "edible" }
                        .maxOfOrNull { it.loggedAtMs },
                    settings.edibleTimerMinutes, Mint,
                    onStartTimer = { minutes ->
                        showEdibleNotification(context, minutes)
                        voiceStatus = "🍬 Edible wait notification set."
                    })
                OnsetCurveCard(dosesToday.map { it.method to it.loggedAtMs }, Mint,
                    peakOverrides)
                SweetSpotCard(token,
                    { pth, bdy, tok, mth -> api(pth, bdy, tok, mth) }, Mint)
                ToleranceCard(token, { pth, bdy, tok, mth -> api(pth, bdy, tok, mth) },
                    sessionsThisWeek, Mint)
                TbreakCard(token, { pth, bdy, tok, mth -> api(pth, bdy, tok, mth) }, Mint,
                    tbreakTargetDays, tbreakStartedMs,
                    onChanged = { days, started -> tbreakTargetDays = days; tbreakStartedMs = started },
                    onStatus = { voiceStatus = it })
                // Active / start sesh
                val running = activeSesh
                if (running != null) {
                    val elapsedSec = maxOf(0, (nowMs - running.startedAtMs) / 1000)
                    val elapsed = "%d:%02d:%02d".format(elapsedSec / 3600, (elapsedSec % 3600) / 60, elapsedSec % 60)
                    Surface(color = Panel, border = BorderStroke(1.dp, GlassBorder), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("🔥 Sesh in progress", color = Mint, fontWeight = FontWeight.Bold)
                            Text(elapsed, color = ConceptText, fontSize = 34.sp, fontWeight = FontWeight.Black)
                            Text("${running.method.replaceFirstChar { it.uppercase() }}${if (running.strain.isNotBlank()) " · ${running.strain}" else ""}",
                                color = Muted, fontSize = 12.sp)
                            if (elapsedSec > 20 * 60 && onsetDismissedFor != running.id) {
                                Text("🌿 Feeling it yet?", color = ConceptText, fontSize = 13.sp)
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf("Oh yeah, feeling it 😌", "Not yet", "Too much 😬").forEach { reply ->
                                        OutlinedButton(onClick = {
                                            onsetDismissedFor = running.id
                                            showSesh = false
                                            sendChatMessage(reply)
                                        }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                                            Text(reply, color = Mint, fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                            Button(enabled = !busy, onClick = {
                                busy = true
                                scope.launch {
                                    try {
                                        api("/v1/sesh/${running.id}/end", JSONObject(), token)
                                        activeSesh = null
                                        cancelSeshNotification(context)
                                        voiceStatus = "Sesh ended. Hydrate 💧"
                                        refreshSesh()
                                    } catch (e: Exception) { error = e.message ?: "Couldn't end sesh" }
                                    busy = false
                                }
                            }, colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = OnAccent)) {
                                Text("End sesh")
                            }
                        }
                    }
                } else {
                    Text("Start a sesh", color = ConceptText, fontWeight = FontWeight.Bold)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("flower", "vape", "edible", "dab", "other").forEach { method ->
                            FilterChip(selected = seshMethod == method, onClick = { seshMethod = method },
                                label = { Text(method.replaceFirstChar { it.uppercase() }) })
                        }
                    }
                    OutlinedTextField(seshStrain, { seshStrain = it }, Modifier.fillMaxWidth(),
                        label = { Text("Strain (optional)") }, singleLine = true)
                    Button(enabled = !busy, onClick = {
                        busy = true; error = ""
                        scope.launch {
                            try {
                                val r = api("/v1/sesh/start", JSONObject()
                                    .put("method", seshMethod).put("strainName", seshStrain.trim()), token)
                                val s = r.getJSONObject("session")
                                activeSesh = ActiveSesh(s.optString("id"), s.optString("method", seshMethod),
                                    s.optString("strain_name"), parseIsoMs(s.optString("started_at")))
                                onsetDismissedFor = ""
                                voiceStatus = "Sesh started 🌿"
                                refreshSesh()
                            } catch (e: Exception) { error = e.message ?: "Couldn't start sesh" }
                            busy = false
                        }
                    }, colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = OnAccent)) {
                        Text("Start sesh")
                    }
                }
                // Dose log
                Text("Log a dose", color = ConceptText, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(doseAmount, { doseAmount = it }, Modifier.weight(1f),
                        label = { Text("Amount (1 bowl, 2 hits…)") }, singleLine = true)
                    OutlinedTextField(doseMg, { doseMg = it.filter { c -> c.isDigit() || c == '.' } },
                        Modifier.width(110.dp), label = { Text("mg (opt.)") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                }
                if (stashForDose.isNotEmpty()) {
                    Text("Take from stash (−${"%.1f".format(settings.doseIncrementGrams)}g)", color = Muted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Row(Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = doseStashId.isBlank(), onClick = { doseStashId = "" },
                            label = { Text("No deduction", fontSize = 11.sp) })
                        stashForDose.forEach { item ->
                            FilterChip(selected = doseStashId == item.id,
                                onClick = { doseStashId = item.id },
                                label = { Text("${item.strain} (${"%.1f".format(item.grams)}g)", fontSize = 11.sp) })
                        }
                    }
                }
                Button(enabled = !busy, onClick = {
                    busy = true; error = ""
                    scope.launch {
                        try {
                            val body = JSONObject().put("method", seshMethod)
                                .put("amountLabel", doseAmount.trim())
                                .put("strainName", seshStrain.trim())
                            doseMg.toDoubleOrNull()?.let { body.put("mg", it) }
                            activeSesh?.let { body.put("sessionId", it.id) }
                            api("/v1/doses", body, token)
                            val deduct = stashForDose.firstOrNull { it.id == doseStashId }
                            if (deduct != null) {
                                try {
                                    val next = maxOf(0.0, Math.round((deduct.grams - settings.doseIncrementGrams) * 100) / 100.0)
                                    api("/v1/stash/${deduct.id}", JSONObject().put("grams", next), token, "PATCH")
                                } catch (_: Exception) { /* dose already logged; deduct is best-effort */ }
                            }
                            doseAmount = ""; doseMg = ""
                            voiceStatus = "Dose logged 🌿"
                            if (seshMethod == "edible") {
                                showEdibleNotification(
                                    context, settings.edibleTimerMinutes)
                                voiceStatus = "🍬 Edible logged — wait " +
                                    "${settings.edibleTimerMinutes}m before more. " +
                                    "Timer notification is on."
                            }
                            refreshSesh()
                        } catch (e: Exception) {
                            // Offline/failure: queue the dose, don't lose it.
                            val queuedBody = JSONObject()
                                .put("method", seshMethod)
                                .put("amountLabel", doseAmount.trim())
                                .put("strainName", seshStrain.trim())
                            doseMg.toDoubleOrNull()?.let { queuedBody.put("mg", it) }
                            activeSesh?.let { queuedBody.put("sessionId", it.id) }
                            queuedCount = OfflineStore.enqueueDose(
                                context, queuedBody, token)
                            voiceStatus = V2Logic.queuedLabel(queuedCount)
                            doseAmount = ""; doseMg = ""
                        }
                        busy = false
                    }
                }, colors = ButtonDefaults.buttonColors(containerColor = Panel, contentColor = Mint)) {
                    Text("Log dose")
                }
                if (dosesToday.isNotEmpty()) {
                    Text("Today's doses", color = Muted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    dosesToday.forEach { dose ->
                        Surface(color = Panel, border = BorderStroke(1.dp, GlassBorder), shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                            Column {
                            Row(Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text("${dose.time} · ${dose.method}" +
                                    (if (dose.amount.isNotBlank()) " · ${dose.amount}" else "") +
                                    (if (dose.mg.isNotBlank()) " · ${dose.mg}mg" else "") +
                                    (if (dose.strain.isNotBlank()) " · ${dose.strain}" else ""),
                                    color = ConceptText, fontSize = 12.sp, modifier = Modifier.weight(1f))
                                TextButton(onClick = {
                                    scope.launch {
                                        try {
                                            api("/v1/doses/${dose.id}", null, token, "DELETE")
                                            dosesToday = dosesToday.filterNot { it.id == dose.id }
                                            refreshSesh()
                                        } catch (e: Exception) { error = e.message ?: "Delete failed" }
                                    }
                                }) { Text("Delete", color = Color(0xFFFF9C9C), fontSize = 11.sp) }
                            }
                            Row(Modifier.padding(start = 12.dp, bottom = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedButton(
                                    onClick = { recordOnset(dose, "feeling_it") },
                                    contentPadding = PaddingValues(horizontal = 10.dp)) {
                                    Text("🌿 Feeling it now", color = Mint,
                                        fontSize = 11.sp)
                                }
                                OutlinedButton(
                                    onClick = { recordOnset(dose, "peaking") },
                                    contentPadding = PaddingValues(horizontal = 10.dp)) {
                                    Text("✨ Peaking", color = ConceptGold,
                                        fontSize = 11.sp)
                                }
                            }
                            }
                        }
                    }
                }
                // Daily check-in
                Text("Daily check-in", color = ConceptText, fontWeight = FontWeight.Bold)
                if (checkinSaved) Text("✓ Checked in today — update anytime.", color = Mint, fontSize = 11.sp)
                listOf(
                    Triple("Mood", checkMood) { v: Int -> checkMood = v },
                    Triple("Sleep", checkSleep) { v: Int -> checkSleep = v },
                    Triple("Pain", checkPain) { v: Int -> checkPain = v }
                ).forEach { (label, value, set) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(label, color = Muted, modifier = Modifier.width(52.dp), fontSize = 12.sp)
                        (1..5).forEach { n ->
                            FilterChip(selected = value == n, onClick = { set(n) },
                                label = { Text("$n") },
                                modifier = Modifier.padding(end = 4.dp))
                        }
                    }
                }
                OutlinedTextField(checkNote, { checkNote = it }, Modifier.fillMaxWidth(),
                    label = { Text("Note (optional)") })
                Button(enabled = !busy, onClick = {
                    busy = true; error = ""
                    scope.launch {
                        try {
                            api("/v1/checkins", JSONObject().put("mood", checkMood)
                                .put("sleep", checkSleep).put("pain", checkPain)
                                .put("note", checkNote.trim()), token)
                            checkinSaved = true
                            voiceStatus = "Check-in saved ✓"
                        } catch (e: Exception) { error = e.message ?: "Check-in failed" }
                        busy = false
                    }
                }, colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = OnAccent)) {
                    Text("Save check-in")
                }
                if (voiceStatus.isNotBlank()) Text(voiceStatus, color = Mint, fontSize = 12.sp)
                if (error.isNotBlank()) Text(error, color = Color(0xFFFF9C9C), fontSize = 12.sp)
                Spacer(Modifier.height(24.dp))
            }
        }
        return
    }

    fun toggleVoice() {
        if (continuousVoice || listening || speaking) {
            stopVoiceSession("Voice stopped.")
        } else {
            continuousVoice = settings.handsFree
            lastVoiceSent = ""
            partialTranscript = ""
            voiceStatus = if (settings.handsFree)
                "Hands-free on — talk, pause to send. Tap orb to stop."
            else "Listening…"
            startListening()
        }
    }
    var headerNowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(activeSesh) {
        while (activeSesh != null) {
            headerNowMs = System.currentTimeMillis()
            kotlinx.coroutines.delay(1000)
        }
    }
    Scaffold(containerColor = Color.Transparent, bottomBar = {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
        MainNavBar()
        if (continuousVoice || listening || speaking) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically) {
                Text(when {
                    speaking -> "🔊 Speaking…"
                    listening -> "🎙 Listening… pause to send"
                    else -> "🎙 Hands-free on"
                }, color = Mint, fontSize = 12.sp)
                Spacer(Modifier.width(10.dp))
                Surface(color = GlassPanel, shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, Color(0xFFFF9C9C).copy(alpha = 0.7f)),
                    modifier = Modifier.clickable {
                        stopVoiceSession("Voice stopped.")
                    }) {
                    Text("⏹ Stop voice", color = Color(0xFFFF9C9C),
                        fontSize = 12.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
                }
            }
        }
        // Suggestion chips on a fresh chat; Stop Generating while streaming.
        if (busy) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.Center) {
                Surface(color = GlassPanel, shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, Color(0xFFFF9C9C).copy(alpha = 0.7f)),
                    modifier = Modifier.clickable { stopGenerating() }) {
                    Text("⏹ Stop generating", color = Color(0xFFFF9C9C),
                        fontSize = 13.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                }
            }
        } else if (lines.size <= 2) {
            val vibeNow = SeshBudLogic.vibeAt(vibeIdx)
            val chips: List<Pair<String, () -> Unit>> = listOf(
                when (vibeNow.name) {
                    "Munchies" -> "Munchie ideas 🍕" to { sendChatMessage("Give me munchie ideas.") }
                    "Sleepy" -> "Wind me down 🌙" to { sendChatMessage("Wind me down for sleep.") }
                    "Creative" -> "Spark an idea 🎨" to { sendChatMessage("Spark a creative idea for me.") }
                    "Social" -> "Sesh card time 🫂" to { goTab("Toolkit") }
                    else -> "What should I smoke? 🌿" to
                        { sendChatMessage("What should I smoke from my stash?") }
                },
                "Log a dose 🌿" to { goTab("Sesh") },
                if (!checkinSaved) "Check in ✓" to { goTab("Sesh") }
                else "How am I doing? 💚" to
                    { sendChatMessage("How am I doing based on my sesh, check-ins and journal?") },
                "Daily art 🎨" to { goTab("Toolkit") }
            )
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                chips.forEach { (label, action) ->
                    Surface(color = GlassPanel, shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(1.dp, Mint.copy(alpha = 0.45f)),
                        modifier = Modifier.combinedClickable(
                            onClick = { tick(); action() }, onLongClick = {})) {
                        Text(label, color = ConceptText,
                            fontSize = (12f * settings.textScale).sp,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp))
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(draft, { draft = it }, Modifier.weight(1f), placeholder = { Text("Talk to your Bud…", color = Muted) },
                shape = RoundedCornerShape(999.dp), colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Mint, unfocusedBorderColor = GlassBorder,
                    focusedContainerColor = GlassPanel, unfocusedContainerColor = GlassPanel,
                    focusedTextColor = ConceptText, unfocusedTextColor = ConceptText))
            Spacer(Modifier.width(4.dp))
            IconButton(onClick = { toggleVoice() }, enabled = !busy) {
                Text(if (continuousVoice || listening) "■" else "🎙",
                    color = if (continuousVoice || listening) Color(0xFFFF9C9C) else Mint)
            }
            Spacer(Modifier.width(2.dp))
            IconButton(onClick = { imagePicker.launch("image/*") }, enabled = !busy) {
                Text("＋", color = Mint, fontSize = 24.sp)
            }
            if (busy) {
                Button(onClick = { stopGenerating() },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFFF9C9C), contentColor = OnAccent),
                    shape = RoundedCornerShape(999.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
                    Text("⏹ Stop", maxLines = 1, fontWeight = FontWeight.Bold)
                }
            } else {
                Button(enabled = draft.isNotBlank() || attachedImageBase64 != null,
                    onClick = {
                        val msg = draft.trim().ifBlank { "Please describe this image." }
                        val imagePayload = attachedImageBase64
                        val imageMimePayload = attachedImageMime
                        draft = ""; attachedImageBase64 = null
                        sendChatMessage(msg, imagePayload, imageMimePayload)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.Transparent, contentColor = OnAccent),
                    shape = RoundedCornerShape(999.dp),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
                    modifier = Modifier.clip(RoundedCornerShape(999.dp))
                        .background(Brush.linearGradient(
                            listOf(LeafGreen, Mint, accentPartner(accentState.value))))) {
                    Text("Send", maxLines = 1, fontWeight = FontWeight.Bold)
                }
            }
        }
        }
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 18.dp)
            .pointerInput(Unit) {
                var total = 0f
                var startX = 0f
                detectHorizontalDragGestures(
                    onDragStart = { offset -> total = 0f; startX = offset.x },
                    onDragEnd = {
                        // Edge-swipe only, so vibe/card rows keep their scroll.
                        if (total < -120f && startX > size.width * 0.82f) goTab("Sesh")
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        total += dragAmount; change.consume()
                    }
                )
            }) {
            Spacer(Modifier.height(10.dp))
            // Single-row header: ☰ history · logo · sesh pill · mute · avatar.
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlassPillButton("☰", Mint) { showHistory = true }
                Spacer(Modifier.width(8.dp))
                GradientLogo(accentState.value, 21)
                Spacer(Modifier.weight(1f))
                SeshClockPill(activeSesh?.startedAtMs, headerNowMs, Mint) { showSesh = true }
                Spacer(Modifier.width(6.dp))
                GlassPillButton(if (speakReplies) "🔊" else "🔇", Mint) {
                    speakReplies = !speakReplies
                    if (!speakReplies) { tts?.stop(); speaking = false }
                    voiceStatus = if (speakReplies) "Spoken replies on 🔊"
                        else "Spoken replies muted 🔇"
                    savePrefs()
                }
                Spacer(Modifier.width(6.dp))
                Surface(
                    color = Mint.copy(alpha = 0.30f), shape = CircleShape,
                    border = BorderStroke(1.dp, Mint.copy(alpha = 0.8f)),
                    modifier = Modifier.size(38.dp).clickable { goTab("Settings") }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(displayName.trim().firstOrNull()?.uppercase() ?: "👤",
                            color = ConceptText, fontSize = 15.sp,
                            fontWeight = FontWeight.Bold)
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            val freshChat = lines.size <= 2
            val orbStatus = when {
                listening && continuousVoice ->
                    "hands-free listening… pause to send, tap orb to stop"
                listening -> "listening… tap the orb to stop"
                speaking -> "speaking…"
                busy -> "thinking…"
                else -> SeshBudLogic.vibeAt(vibeIdx).name.lowercase() + " vibes · " +
                    persona.replaceFirstChar { it.uppercase() }
            }
            if (freshChat) {
                // Hero orb on a fresh chat.
                Column(Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    BudOrb(150.dp, accentState.value, active = busy,
                        listening = listening, speaking = speaking,
                        expression = SeshBudLogic.vibeAt(vibeIdx).name,
                        onTap = { toggleVoice() })
                    Text(orbStatus, color = Muted,
                        fontSize = (12f * settings.textScale).sp)
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SeshBudLogic.vibes.forEachIndexed { index, vibe ->
                        val selected = vibeIdx == index
                        Surface(
                            color = Color.Transparent,
                            shape = RoundedCornerShape(999.dp),
                            border = BorderStroke(1.dp,
                                if (selected) vibeColor(vibe) else GlassBorder),
                            shadowElevation = if (selected) 10.dp else 0.dp,
                            modifier = Modifier.clip(RoundedCornerShape(999.dp))
                                .background(
                                    if (selected) Brush.linearGradient(
                                        listOf(vibeColor(vibe),
                                            accentPartner(vibeColor(vibe))))
                                    else Brush.linearGradient(listOf(GlassPanel, GlassPanel))
                                )
                                .combinedClickable(onClick = {
                                    if (vibeIdx != index) {
                                        tick(); vibeIdx = index; persona = vibe.persona
                                        context.getSharedPreferences("seshbud_prefs",
                                            Context.MODE_PRIVATE).edit()
                                            .putInt("vibe_idx", index)
                                            .putBoolean("vibe_set", true).apply()
                                        applyAccent(); savePrefs()
                                        lines = lines + ChatLine(vibe.greeting, true)
                                    }
                                }, onLongClick = { showVibeSheet = true })
                        ) {
                            Text("${vibe.emoji} ${vibe.name}",
                                color = if (selected) OnAccent else ConceptText,
                                fontSize = 13.sp,
                                fontWeight = if (selected) FontWeight.Bold
                                    else FontWeight.Normal,
                                modifier = Modifier.padding(horizontal = 14.dp,
                                    vertical = 8.dp))
                        }
                    }
                    Surface(color = GlassPanel, shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(1.dp, Mint.copy(alpha = 0.5f)),
                        modifier = Modifier.clickable { showVibeSheet = true }) {
                        Text("🎭 Persona", color = Mint, fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
                    }
                }
            } else {
                // Compact orb + status once the conversation is going;
                // tap the vibe chip for vibe/persona sheet.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BudOrb(58.dp, accentState.value, active = busy,
                        listening = listening, speaking = speaking,
                        expression = SeshBudLogic.vibeAt(vibeIdx).name,
                        onTap = { toggleVoice() })
                    Spacer(Modifier.width(6.dp))
                    Column(Modifier.weight(1f)) {
                        Text(orbStatus, color = ConceptText,
                            fontSize = (13f * settings.textScale).sp,
                            fontWeight = FontWeight.Bold, maxLines = 1)
                        Text(if (busy) "THINKING…" else "● CONNECTED",
                            color = if (busy) Muted else Mint, fontSize = 9.sp)
                    }
                    val vibeNow = SeshBudLogic.vibeAt(vibeIdx)
                    Surface(color = GlassPanel, shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(1.dp, vibeColor(vibeNow).copy(alpha = 0.7f)),
                        modifier = Modifier.clickable { showVibeSheet = true }) {
                        Text("${vibeNow.emoji} ${vibeNow.name} ▾", color = ConceptText,
                            fontSize = 12.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp))
                    }
                }
            }
            if (lines.size <= 2) {
                Spacer(Modifier.height(10.dp))
                val stashTotal = stashForDose.sumOf { it.grams }
                val lowStash = stashForDose.filter { it.grams < 1.0 }
                val lastStrain = strains.firstOrNull()
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HomeCard("🌿", "Today's sesh",
                        if (activeSesh != null)
                            "${activeSesh!!.strain.ifBlank { activeSesh!!.method }} · " +
                            fmtDuration(System.currentTimeMillis() - activeSesh!!.startedAtMs) +
                            " · ${dosesToday.size} dose${if (dosesToday.size == 1) "" else "s"} today"
                        else "No sesh running. Tap to start one.") { goTab("Sesh") }
                    HomeCard("🌸", "Stash",
                        when {
                            stashForDose.isEmpty() -> "Nothing tracked yet. Tap to add what you have."
                            lowStash.isNotEmpty() -> "⚠️ Low: " +
                                lowStash.joinToString { "${it.strain} ${"%.1f".format(it.grams)}g" } +
                                " · ${"%.1f".format(stashTotal)}g total"
                            else -> "${"%.1f".format(stashTotal)}g across " +
                                "${stashForDose.size} strain${if (stashForDose.size == 1) "" else "s"}"
                        }, warn = lowStash.isNotEmpty()) { goTab("Stash") }
                    HomeCard("💚", "Check-in",
                        if (checkinSaved) "✓ Checked in today" +
                            (latestMood?.let { " · mood $it/5" } ?: "")
                        else "How are you feeling? Tap to check in.") { goTab("Sesh") }
                    HomeCard("📓", "Last strain",
                        when {
                            lastStrain != null -> "${lastStrain.strain}" +
                                (if (lastStrain.rating > 0) " · ${"★".repeat(lastStrain.rating)}" else "") +
                                (if (lastStrain.effects.isNotBlank()) "\n${lastStrain.effects}" else "")
                            seshStrain.isNotBlank() -> seshStrain
                            else -> "No journal entries yet. Tap to log one."
                        }) { goTab("Journal") }
                    HomeCard("🎨", "Daily art",
                        "Make today's ${SeshBudLogic.vibeAt(vibeIdx).name} vibe art.") {
                        goTab("Toolkit")
                    }
                    HomeCard("📷", "Scan label",
                        "Snap a dispensary label — strain, THC, terpenes auto-fill.") {
                        showScanner = true
                    }
                    HomeCard("🎯", "Sweet Spot",
                        "Your best method, dose and strain from your own logs.") {
                        goTab("Sesh")
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            val onsetSesh = activeSesh
            if (onsetSesh != null && onsetDismissedFor != onsetSesh.id &&
                System.currentTimeMillis() - onsetSesh.startedAtMs > 20 * 60_000) {
                Surface(color = Panel, border = BorderStroke(1.dp, GlassBorder), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text("🌿 Feeling it yet? You're ${((System.currentTimeMillis() - onsetSesh.startedAtMs) / 60_000)} min into your sesh.",
                            color = ConceptText, fontSize = 13.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("Oh yeah, feeling it 😌", "Not yet", "Too much 😬").forEach { reply ->
                                OutlinedButton(onClick = {
                                    onsetDismissedFor = onsetSesh.id
                                    sendChatMessage(reply)
                                }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                                    Text(reply, color = Mint, fontSize = 11.sp)
                                }
                            }
                            TextButton(onClick = { onsetDismissedFor = onsetSesh.id }) {
                                Text("Dismiss", color = Muted, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
            if (queuedCount > 0) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(V2Logic.queuedLabel(queuedCount), color = ConceptGold,
                        fontSize = 11.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = { syncQueuedDoses() },
                        enabled = !queueSyncing,
                        contentPadding = PaddingValues(horizontal = 6.dp)) {
                        Text(if (queueSyncing) "Syncing…" else "Sync now",
                            color = Mint, fontSize = 11.sp)
                    }
                }
            }
            if (attachedImageBase64 != null) Text("📷 Image attached. Add a question or tap Send.", color = Mint, fontSize = 10.sp)
            if (voiceStatus.isNotBlank()) Text(voiceStatus, color = Mint, fontSize = 10.sp)
            if (error.isNotBlank()) Text(error, color = Color(0xFFFF9C9C), fontSize = 11.sp)
            val clipboard = LocalClipboardManager.current
            var dotCount by remember { mutableIntStateOf(1) }
            LaunchedEffect(busy) {
                while (busy) { kotlinx.coroutines.delay(380); dotCount = dotCount % 3 + 1 }
            }
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 12.dp)) {
                itemsIndexed(lines) { index, line ->
                    if (line.text.isNotBlank()) {
                        var menuOpen by remember { mutableStateOf(false) }
                        var appeared by remember { mutableStateOf(false) }
                        LaunchedEffect(Unit) { appeared = true }
                        val msgAlpha by animateFloatAsState(
                            if (appeared) 1f else 0f, tween(350), label = "msgAlpha")
                        val msgOffset by animateFloatAsState(
                            if (appeared) 0f else 28f, tween(350), label = "msgOffset")
                        Column(Modifier.fillMaxWidth()
                            .graphicsLayer(alpha = msgAlpha, translationY = msgOffset),
                            horizontalAlignment = if (line.fromBud) Alignment.Start else Alignment.End) {
                            Box {
                            @OptIn(ExperimentalFoundationApi::class)
                            Surface(color = if (line.fromBud) Panel else Mint.copy(alpha = 0.22f),
                                border = BorderStroke(1.dp,
                                    if (line.fromBud) GlassBorder else Mint.copy(alpha = 0.45f)),
                                shape = RoundedCornerShape(20.dp),
                                modifier = Modifier.fillMaxWidth(0.88f).widthIn(max = 560.dp)
                                    .combinedClickable(onClick = {}, onLongClick = { menuOpen = true })) {
                                Box(Modifier.padding(14.dp)) {
                                    MarkdownText(line.text, ConceptText, Mint,
                                        14f * settings.textScale)
                                }
                            }
                            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                DropdownMenuItem(text = { Text("Copy") }, onClick = {
                                    menuOpen = false
                                    clipboard.setText(AnnotatedString(cleanMarkdown(line.text)))
                                    voiceStatus = "Copied."
                                })
                                DropdownMenuItem(text = { Text("Share") }, onClick = {
                                    menuOpen = false
                                    val share = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_TEXT, cleanMarkdown(line.text))
                                    }
                                    context.startActivity(Intent.createChooser(share, "Share message"))
                                })
                                DropdownMenuItem(text = { Text("Speak") }, onClick = {
                                    menuOpen = false
                                    speakText(line.text, "seshbud-msg")
                                })
                                DropdownMenuItem(text = { Text("Remember this") }, onClick = {
                                    menuOpen = false
                                    val current = token
                                    if (current != null) scope.launch {
                                        try {
                                            api("/v1/memories", JSONObject()
                                                .put("content", cleanMarkdown(line.text).take(500))
                                                .put("category", "other"), current)
                                            voiceStatus = "🧠 Saved to memory."
                                        } catch (e: Exception) {
                                            voiceStatus = "Couldn't save that memory."
                                        }
                                    }
                                })
                                if (!line.fromBud) {
                                    DropdownMenuItem(text = { Text("Edit & resend") }, onClick = {
                                        menuOpen = false
                                        draft = cleanMarkdown(line.text).removePrefix("📷 ")
                                    })
                                }
                                DropdownMenuItem(text = { Text("Delete") }, onClick = {
                                    menuOpen = false
                                    lines = lines.filterIndexed { i, _ -> i != index }
                                })
                            }
                            }
                            if (line.note.isNotBlank()) {
                                Text(line.note, color = Mint, fontSize = 11.sp,
                                    modifier = Modifier.padding(start = 6.dp, top = 3.dp))
                            }
                            if (line.fromBud && line.actions.isNotEmpty()) {
                                ActionChips(
                                    actions = line.actions,
                                    accent = Mint,
                                    states = line.actions.associate { action ->
                                        action.id to
                                            (actionStates["${line.id}:${action.id}"] ?: "")
                                    },
                                    onConfirm = { action ->
                                        executeAction(line.id, action)
                                    },
                                    onDismiss = { action ->
                                        setActionState(line.id, action.id, "dismissed")
                                    })
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(line.time, color = Muted, fontSize = 10.sp,
                                    modifier = Modifier.padding(horizontal = 6.dp))
                                if (line.fromBud) {
                                    val isLastBud = index == lines.indexOfLast { it.fromBud }
                                    TextButton(onClick = {
                                        clipboard.setText(
                                            AnnotatedString(cleanMarkdown(line.text)))
                                        voiceStatus = "Copied."
                                    }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                                        Text("⧉ Copy", color = Muted, fontSize = 10.sp)
                                    }
                                    if (isLastBud) {
                                        TextButton(onClick = { regenerateLast() },
                                            enabled = !busy,
                                            contentPadding = PaddingValues(horizontal = 4.dp)) {
                                            Text("↻ Regenerate", color = Muted, fontSize = 10.sp)
                                        }
                                    }
                                    TextButton(onClick = {
                                        speakText(line.text, "seshbud-msg")
                                    }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                                        Text("🔊 Speak", color = Muted, fontSize = 10.sp)
                                    }
                                    TextButton(onClick = {
                                        val current = token
                                        if (current != null) scope.launch {
                                            try {
                                                api("/v1/memories", JSONObject()
                                                    .put("content",
                                                        cleanMarkdown(line.text).take(500))
                                                    .put("category", "other"), current)
                                                voiceStatus = "🧠 Saved to memory."
                                            } catch (e: Exception) {
                                                voiceStatus = "Couldn't save that memory."
                                            }
                                        }
                                    }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                                        Text("🧠 Save", color = Muted, fontSize = 10.sp)
                                    }
                                }
                            }
                        }
                    }
                }
                if (busy && (lines.lastOrNull()?.let { !it.fromBud || it.text.isBlank() } == true)) {
                    item {
                        Surface(color = Panel, border = BorderStroke(1.dp, GlassBorder), shape = RoundedCornerShape(20.dp)) {
                            Text("SeshBud is thinking" + ".".repeat(dotCount),
                                Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                color = Muted, fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }
    // History drawer: slide-over from the chat header ☰.
    if (showHistory) {
        LaunchedEffect(token, historySearch) {
            kotlinx.coroutines.delay(250)
            try {
                val result = api("/v1/conversations" + if (historySearch.isBlank()) ""
                    else "?q=" + java.net.URLEncoder.encode(historySearch, "UTF-8"),
                    null, token, "GET")
                val arr = result.optJSONArray("conversations") ?: JSONArray()
                conversations = (0 until arr.length()).map {
                    val item = arr.getJSONObject(it)
                    item.getString("id") to item.optString("title", "Conversation")
                }
            } catch (e: Exception) { error = e.message ?: "Couldn't load conversations" }
        }
        var drawerIn by remember { mutableStateOf(false) }
        var renamingConv by remember { mutableStateOf<Pair<String, String>?>(null) }
        var renameDraft by remember { mutableStateOf("") }
        LaunchedEffect(Unit) { drawerIn = true }
        val drawerOffset by animateDpAsState(
            targetValue = if (drawerIn) 0.dp else (-340).dp,
            animationSpec = tween(280), label = "drawerOffset")
        if (renamingConv != null) {
            val target = renamingConv!!
            AlertDialog(
                onDismissRequest = { renamingConv = null },
                title = { Text("Rename conversation") },
                text = {
                    OutlinedTextField(
                        value = renameDraft,
                        onValueChange = { if (it.length <= 120) renameDraft = it },
                        singleLine = true,
                        label = { Text("Title") },
                        modifier = Modifier.fillMaxWidth()
                    )
                },
                confirmButton = {
                    TextButton(enabled = renameDraft.trim().isNotEmpty() && !busy, onClick = {
                        val nextTitle = renameDraft.trim()
                        renamingConv = null
                        scope.launch {
                            try {
                                api("/v1/conversations/${target.first}",
                                    JSONObject().put("title", nextTitle), token, "PATCH")
                                conversations = conversations.map {
                                    if (it.first == target.first) it.first to nextTitle else it
                                }
                            } catch (e: Exception) {
                                error = e.message ?: "Rename failed"
                            }
                        }
                    }) { Text("Save", color = Mint) }
                },
                dismissButton = {
                    TextButton(onClick = { renamingConv = null }) { Text("Cancel") }
                }
            )
        }
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f))
                .clickable { showHistory = false })
            Surface(
                color = SheetColor, shape = RoundedCornerShape(topEnd = 24.dp,
                    bottomEnd = 24.dp),
                border = BorderStroke(1.dp, GlassBorder),
                modifier = Modifier.fillMaxHeight().fillMaxWidth(0.86f)
                    .widthIn(max = 340.dp)
                    .offset { IntOffset(drawerOffset.roundToPx(), 0) }
            ) {
                Column(Modifier.fillMaxSize().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("🕘 History", color = ConceptText, fontSize = 18.sp,
                            fontWeight = FontWeight.Black, modifier = Modifier.weight(1f))
                        TextButton(onClick = { showHistory = false }) {
                            Text("✕", color = Mint, fontSize = 16.sp)
                        }
                    }
                    OutlinedTextField(historySearch, { historySearch = it },
                        Modifier.fillMaxWidth(),
                        label = { Text("Search chats and messages") }, singleLine = true)
                    Button(onClick = {
                        conversationId = null
                        lines = listOf(ChatLine("Fresh page. What's on your mind?", true))
                        showHistory = false
                    }, colors = ButtonDefaults.buttonColors(containerColor = Mint,
                        contentColor = OnAccent)) { Text("＋ New conversation") }
                    if (error.isNotBlank()) Text(error, color = Color(0xFFFF9C9C),
                        fontSize = 12.sp)
                    if (conversations.isEmpty()) Text(
                        "No conversations yet. Say hi to your Bud 💬",
                        color = Muted, fontSize = 12.sp)
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(conversations, key = { it.first }) { item ->
                            Surface(color = Panel,
                                border = BorderStroke(1.dp, GlassBorder),
                                shape = RoundedCornerShape(18.dp),
                                modifier = Modifier.fillMaxWidth()
                                    .clickable {
                                        busy = true
                                        scope.launch {
                                            try {
                                                val r = api(
                                                    "/v1/conversations/${item.first}/messages",
                                                    null, token, "GET")
                                                val a = r.optJSONArray("messages")
                                                    ?: JSONArray()
                                                lines = (0 until a.length()).map { idx ->
                                                    val m = a.getJSONObject(idx)
                                                    ChatLine(m.optString("content"),
                                                        m.optString("role") == "assistant")
                                                }
                                                conversationId = item.first
                                                showHistory = false
                                            } catch (e: Exception) {
                                                error = e.message
                                                    ?: "Couldn't open conversation"
                                            }
                                            busy = false
                                        }
                                    }) {
                                Row(Modifier.padding(start = 12.dp, end = 4.dp,
                                    top = 6.dp, bottom = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Text(item.second, color = ConceptText,
                                        modifier = Modifier.weight(1f), maxLines = 2,
                                        fontSize = (13f * settings.textScale).sp)
                                    TextButton(onClick = {
                                        renameDraft = item.second
                                        renamingConv = item
                                    }) {
                                        Text("✎", color = Mint, fontSize = 13.sp)
                                    }
                                    TextButton(onClick = {
                                        scope.launch {
                                            try {
                                                api("/v1/conversations/${item.first}",
                                                    null, token, "DELETE")
                                                conversations = conversations
                                                    .filterNot { it.first == item.first }
                                                if (conversationId == item.first)
                                                    conversationId = null
                                            } catch (e: Exception) {
                                                error = e.message ?: "Delete failed"
                                            }
                                        }
                                    }) {
                                        Text("Delete", color = Color(0xFFFF9C9C),
                                            fontSize = 11.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Vibe + persona bottom sheet (tap the vibe chip / Persona chip).
    if (showVibeSheet) {
        ModalBottomSheet(onDismissRequest = { showVibeSheet = false },
            containerColor = SheetColor, contentColor = ConceptText) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)
                .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Vibe & personality", color = ConceptText, fontSize = 18.sp,
                    fontWeight = FontWeight.Black)
                Text("VIBE", color = Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                SeshBudLogic.vibes.forEachIndexed { index, vibe ->
                    val selected = vibeIdx == index
                    Surface(color = if (selected) vibeColor(vibe).copy(alpha = 0.25f)
                        else GlassPanel,
                        shape = RoundedCornerShape(18.dp),
                        border = BorderStroke(1.dp,
                            if (selected) vibeColor(vibe) else GlassBorder),
                        modifier = Modifier.fillMaxWidth().clickable {
                            if (vibeIdx != index) {
                                tick(); vibeIdx = index; persona = vibe.persona
                                context.getSharedPreferences("seshbud_prefs",
                                    Context.MODE_PRIVATE).edit()
                                    .putInt("vibe_idx", index)
                                    .putBoolean("vibe_set", true).apply()
                                applyAccent(); savePrefs()
                                lines = lines + ChatLine(vibe.greeting, true)
                            }
                            showVibeSheet = false
                        }) {
                        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text("${vibe.emoji} ${vibe.name}", color = ConceptText,
                                fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            if (selected) Text("●", color = vibeColor(vibe))
                        }
                    }
                }
                Text("PERSONALITY OVERRIDE", color = Muted, fontSize = 10.sp,
                    fontWeight = FontWeight.Bold)
                Row(Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("classic", "comedian", "chill", "coach").forEach { choice ->
                        FilterChip(selected = persona == choice, onClick = {
                            persona = choice; savePrefs()
                        }, label = {
                            Text(choice.replaceFirstChar { it.uppercase() })
                        })
                    }
                }
                Text("Picking a vibe sets its matching personality; override it " +
                    "anytime here or in Settings → AI & Brain.",
                    color = Muted, fontSize = 11.sp)
                Spacer(Modifier.height(14.dp))
            }
        }
    }


}
