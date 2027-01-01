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
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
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
private val MintBase = ConceptGold // 3.0.2 brand accent (was neon leaf)
private val accentState = mutableStateOf(MintBase)
// Smoke intensity: "Full" / "Subtle" / "Off" (mirrors settings.smokeMode).
internal val smokeModeState = mutableStateOf("Full")
/** Dark text on accent-filled buttons, readable in every color mode. */
private val OnAccent = Color(0xFF141A15)
/** Accent, darkened in light mode so accent text stays readable. */
private val Mint: Color get() {
    val raw = accentState.value
    if (!paletteState.value.isLight) return raw
    return when (raw) {
        LeafGreenRaw, Color(0xFF14532D) -> Color(0xFF14532D)
        Color(0xFFB08D3E), ConceptGold -> Color(0xFF7A5C1E)
        Color(0xFF8F6B2F) -> Color(0xFF6E4F1A)
        Color(0xFFA85B3F) -> Color(0xFF8A4630)
        Color(0xFFF3EAD3) -> Color(0xFF7A5C1E) // cream accent -> dark antique on cream
        else -> raw
    }
}
private val Themes = linkedMapOf(
    "Mint" to LeafGreenRaw,
    "Amber Haze" to Color(0xFFB08D3E),
    "Sunset" to PistilOrange
)
private val Muted: Color get() = ConceptMuted
internal val http = OkHttpClient.Builder()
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
        // 2.6.0: re-lock after the user's auto-lock timeout in the
        // background (Settings, default 5 min, 0 = immediately).
        // Monotonic clock, so wall-clock changes can't dodge it.
        if (backgroundedAtMs > 0L &&
            Wave3Logic.shouldRelock(
                android.os.SystemClock.elapsedRealtime() - backgroundedAtMs,
                settingsState.value.autoLockTimeoutMinutes)) {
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
        // 2.9.0 Stage C: verify-email deep link (confirm in-app).
        StageCLogic.verifyTokenFromUri(intent.dataString)?.let {
            VerifyEmailBus.pendingToken.value = it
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
        StageCLogic.verifyTokenFromUri(intent?.dataString)?.let {
            VerifyEmailBus.pendingToken.value = it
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
        // 2.3.0 3D makeover: intensity from saved settings (default
        // Full); system reduced motion caps motion, never the look.
        depthIntensityState.value =
            DepthLogic.normalizeIntensity(settingsState.value.depthIntensity)
        shaderBudgetState.value =
            Wave3Logic.normalizeShaderBudget(settingsState.value.shaderBudget)
        reducedMotionState.value = try {
            Settings.Global.getFloat(contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        } catch (_: Exception) { false }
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
            // 2.4.0 adaptive quality guard (frame-time, never
            // touches the saved intensity setting).
            AdaptiveQualityEffect()
            // 2.5.0: one shared, idle-capped particle clock.
            UltraAnimClockEffect()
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
    // Every role is set explicitly (2.3.0 audit): untouched Material
    // baseline roles are purple/blue-leaning and would smuggle banned
    // colors into chips, switches, sliders and dialog buttons.
    val scheme = if (palette.isLight) {
        lightColorScheme(
            primary = Color(0xFF14532D), onPrimary = Color(0xFFF3EAD3),
            primaryContainer = Color(0xFFE8DCC0),
            onPrimaryContainer = Color(0xFF1E241B),
            secondary = Color(0xFF7A5C1E), onSecondary = Color(0xFFFFF8E8),
            secondaryContainer = Color(0xFFF3E2B8),
            onSecondaryContainer = Color(0xFF3A2A08),
            tertiary = Color(0xFFC23B2E), onTertiary = Color(0xFFFFF2EC),
            tertiaryContainer = Color(0xFFF6D2C4),
            onTertiaryContainer = Color(0xFF3A1408),
            error = Color(0xFFB3261E), onError = Color(0xFFFFF2EC),
            errorContainer = Color(0xFFF6D2C4),
            onErrorContainer = Color(0xFF3A1408),
            background = palette.bg, onBackground = palette.text,
            surface = palette.sheet, onSurface = palette.text,
            surfaceVariant = Color(0xFFE9E4D2),
            onSurfaceVariant = palette.muted,
            surfaceContainerLowest = Color(0xFFFFFFFF),
            surfaceContainerLow = Color(0xFFFDFBF4),
            surfaceContainer = Color(0xFFF3EAD3),
            surfaceContainerHigh = Color(0xFFF0EBDA),
            surfaceContainerHighest = Color(0xFFE9E4D2),
            outline = Color(0xFF7A7A5E), outlineVariant = Color(0xFFCFC9AE),
            inverseSurface = Color(0xFF1E241B),
            inverseOnSurface = Color(0xFFF3EAD3),
            inversePrimary = Color(0xFF1B6B4A),
            scrim = Color(0xFF1E241B))
    } else {
        darkColorScheme(
            primary = Mint, onPrimary = Color(0xFF141A15),
            primaryContainer = Color(0xFF14532D),
            onPrimaryContainer = Color(0xFFE8DCC0),
            secondary = palette.secondary, onSecondary = Color(0xFF241A02),
            secondaryContainer = Color(0xFF4A3808),
            onSecondaryContainer = Color(0xFFF3EAD3),
            tertiary = Color(0xFFC9A227), onTertiary = Color(0xFF2A1402),
            tertiaryContainer = Color(0xFF4A2A08),
            onTertiaryContainer = Color(0xFFFFE2C4),
            error = Color(0xFFD89A8A), onError = Color(0xFF2A0808),
            errorContainer = Color(0xFF4A1410),
            onErrorContainer = Color(0xFFF6D2C4),
            background = palette.bg, onBackground = palette.text,
            surface = palette.sheet, onSurface = palette.text,
            surfaceVariant = Color(0xFF1E241B),
            onSurfaceVariant = palette.muted,
            surfaceContainerLowest = Color(0xFF141A15),
            surfaceContainerLow = Color(0xFF1E241B),
            surfaceContainer = palette.sheet,
            surfaceContainerHigh = Color(0xFF14532D),
            surfaceContainerHighest = Color(0xFF14532D),
            outline = Color(0xFFB08D3E), outlineVariant = Color(0xFF14532D),
            inverseSurface = Color(0xFFF3EAD3),
            inverseOnSurface = Color(0xFF1E241B),
            inversePrimary = Color(0xFF14532D),
            scrim = Color(0xFF000000))
    }
    // 2.2.0: Lounge theme gets serif display type app-wide.
    val typography = if (palette.serifDisplay) {
        val base = Typography()
        base.copy(
            displayLarge = base.displayLarge.copy(
                fontFamily = androidx.compose.ui.text.font.FontFamily.Serif),
            headlineLarge = base.headlineLarge.copy(
                fontFamily = androidx.compose.ui.text.font.FontFamily.Serif),
            headlineMedium = base.headlineMedium.copy(
                fontFamily = androidx.compose.ui.text.font.FontFamily.Serif),
            titleLarge = base.titleLarge.copy(
                fontFamily = androidx.compose.ui.text.font.FontFamily.Serif),
            titleMedium = base.titleMedium.copy(
                fontFamily = androidx.compose.ui.text.font.FontFamily.Serif),
            bodyLarge = base.bodyLarge.copy(
                fontFamily = androidx.compose.ui.text.font.FontFamily.Serif),
            bodyMedium = base.bodyMedium.copy(
                fontFamily = androidx.compose.ui.text.font.FontFamily.Serif)
        )
    } else Typography()
    MaterialTheme(colorScheme = scheme, typography = typography) {
        Box(Modifier.fillMaxSize().background(palette.bg)) {
            // 2.3.0: one tilt feed for orb/smoke/cards; sensor is
            // registered only while resumed + intensity allows motion.
            DepthTiltEffect()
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
    // 2.4.1: discreet mode saves to a neutral folder/name.
    val discreet = DiscreetMode.isDiscreet(context)
    val name = Hotfix241.discreetSaveName(
        discreet, System.currentTimeMillis(), "jpg")
    if (Build.VERSION.SDK_INT >= 29) {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH,
                Hotfix241.discreetSaveFolder(discreet))
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Couldn't save to phone gallery.")
        context.contentResolver.openOutputStream(uri)?.use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            ?: throw IllegalStateException("Couldn't save to phone gallery.")
        return Hotfix241.discreetSaveLabel(discreet)
    }
    val dir = File(context.getExternalFilesDir(
        android.os.Environment.DIRECTORY_PICTURES),
        if (discreet) "Notes" else "SeshBud").apply { mkdirs() }
    File(dir, name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
    return Hotfix241.discreetSaveLabel(discreet)
}

private fun shareBitmap(context: Context, bitmap: Bitmap) {
    val shareDir = File(context.cacheDir, "share").apply { mkdirs() }
    val discreet = DiscreetMode.isDiscreet(context)
    val file = File(shareDir,
        if (discreet) "note_share.jpg" else "seshbud_share.jpg")
    file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
    val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
    val share = Intent(Intent.ACTION_SEND).apply {
        type = "image/jpeg"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(share,
        if (discreet) "Share image" else "Share SeshBud image"))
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
    val favorite: Boolean = false, val tags: List<String> = emptyList(),
    // 2.5.0: signed short-lived relative URLs; null on live 2.1.0.
    val thumbUrl: String? = null, val fullUrl: String? = null
)
internal fun apiUrl(path: String) = SeshBudLogic.buildApiUrl(BuildConfig.SESHBUD_API_BASE_URL, path)

internal class SessionExpiredException(message: String) : IllegalStateException(message)

/** 2.4.1: HTTP failures carry their status code (queue eviction).
 *  2.5.0: also the server error `code` (gallery_quota_exceeded,
 *  reset_unavailable, …) and gallery `usage` when present, so the UI
 *  can give plain, specific feedback instead of a raw failure. */
internal class ApiHttpException(
    val httpCode: Int, message: String,
    val errorCode: String? = null,
    val usage: Wave2Logic.GalleryUsage? = null
) : IllegalStateException(message)

/** Build an ApiHttpException from an error body, keeping code/usage. */
internal fun apiHttpException(code: Int, text: String): ApiHttpException {
    val obj = try { JSONObject(text) } catch (_: Exception) { null }
    val map = obj?.toPlainMap()
    return ApiHttpException(
        code,
        obj?.optString("error", "Request failed ($code)")
            ?.takeIf { it.isNotBlank() } ?: "Request failed ($code)",
        errorCode = obj?.optString("code")?.takeIf { it.isNotBlank() },
        usage = map?.let { Wave2Logic.parseUsageMap(it) })
}
internal val sessionExpiredBus = mutableStateOf(false)

internal suspend fun api(
    path: String, body: JSONObject?, token: String? = null,
    method: String = "POST", idempotencyKey: String? = null
): JSONObject =
    withContext(Dispatchers.IO) {
        val builder = Request.Builder().url(apiUrl(path))
        if (token != null) builder.addHeader("Authorization", "Bearer $token")
        // 2.7.0: Idempotency-Key header (ignored by the live 2.1.0
        // backend, deduped by the updated one).
        if (!idempotencyKey.isNullOrBlank()) {
            builder.addHeader("Idempotency-Key", idempotencyKey)
        }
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
            if (!response.isSuccessful) {
                throw apiHttpException(response.code, text)
            }
            if (text.isBlank()) JSONObject() else JSONObject(text)
        }
    }

/**
 * 2.7.0: POST /v1/doses with idempotency. Sends the Idempotency-Key
 * header plus the idempotencyKey field; if a strict older backend
 * rejects the field by name (400), resends exactly once header-only
 * with the SAME key, so the retry can never double-log the dose.
 */
internal suspend fun apiDose(
    body: JSONObject, token: String?, idempotencyKey: String
): JSONObject {
    val key = idempotencyKey.takeIf { StageALogic.isUuidLike(it) }
        ?: java.util.UUID.randomUUID().toString()
    val withField = JSONObject(body.toString())
        .put("idempotencyKey", key)
    return try {
        api("/v1/doses", withField, token, "POST", key)
    } catch (e: ApiHttpException) {
        when (StageALogic.idempotencyRetryDecision(
            e.httpCode, e.message, alreadyRetriedHeaderOnly = false)) {
            StageALogic.IdempotencyRetry.RETRY_HEADER_ONLY -> {
                val headerOnly = JSONObject(body.toString())
                headerOnly.remove("idempotencyKey")
                api("/v1/doses", headerOnly, token, "POST", key)
            }
            else -> throw e
        }
    }
}

/**
 * 2.5.0: binary GET (signed gallery thumb/full URLs, CSV export).
 * No Base64 anywhere on this path. Errors keep code/usage.
 */
internal suspend fun apiBytes(path: String, token: String? = null): ByteArray =
    withContext(Dispatchers.IO) {
        val builder = Request.Builder().url(apiUrl(path)).get()
        if (token != null) builder.addHeader("Authorization", "Bearer $token")
        http.newCall(builder.build()).execute().use { response ->
            val bytes = response.body?.bytes() ?: ByteArray(0)
            if (response.code == 401 && token != null &&
                !path.startsWith("/v1/auth/")
            ) {
                sessionExpiredBus.value = true
                throw SessionExpiredException("Session expired. Sign in again.")
            }
            if (!response.isSuccessful) {
                throw apiHttpException(
                    response.code, String(bytes, Charsets.UTF_8))
            }
            bytes
        }
    }

/**
 * 2.5.0: account-scoped on-disk gallery cache. Lives inside the
 * account's scoped gallery dir (cloud-cache/), so account deletion
 * removes it and another account never sees it. No scope = no disk
 * cache (never an unscoped shared folder).
 */
internal fun galleryCacheFile(
    context: Context, accountScope: String, imageId: String, variant: String
): File? {
    if (accountScope.isBlank()) return null
    val name = Wave2Logic.galleryCacheFileName(imageId, variant)
        ?: return null
    val dir = File(
        AccountScopeStore.galleryDir(context, accountScope), "cloud-cache")
    return File(dir, name)
}

/** Read cached gallery bytes, or null. Best-effort, never throws. */
internal fun readGalleryCache(file: File?): ByteArray? = try {
    if (file != null && file.isFile && file.length() > 0L) {
        file.readBytes()
    } else null
} catch (_: Exception) { null }

/** Write gallery bytes to the disk cache (temp file + rename). */
internal fun writeGalleryCache(file: File?, bytes: ByteArray) {
    if (file == null || bytes.isEmpty()) return
    try {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(file)) {
            file.writeBytes(bytes)
            tmp.delete()
        }
    } catch (_: Exception) { /* cache is best-effort */ }
}

/** Delete both cached variants of one cloud image. */
internal fun deleteGalleryCache(
    context: Context, accountScope: String, imageId: String
) {
    listOf("thumb", "full").forEach { variant ->
        try {
            galleryCacheFile(context, accountScope, imageId, variant)
                ?.delete()
        } catch (_: Exception) { /* best-effort */ }
    }
}

/** Decode bytes downsampled so the long edge is <= [maxEdge]. */
internal fun decodeBitmapSampled(bytes: ByteArray, maxEdge: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sample = 1
    val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
    while (maxEdge > 0 && maxDim / sample > maxEdge) sample *= 2
    return BitmapFactory.decodeByteArray(
        bytes, 0, bytes.size,
        BitmapFactory.Options().apply { inSampleSize = sample })
}

/**
 * 2.5.0: client-side JPEG thumbnail for gallery upload (~320px,
 * quality ~70, <=256KB). Call off the UI thread. Null on failure —
 * the upload still proceeds and the UI says so plainly.
 */
internal fun makeGalleryThumbBase64(source: File): String? { return try {
    val bytes = source.readBytes()
    val decoded = decodeBitmapSampled(bytes, Wave2Logic.THUMB_MAX_EDGE * 2)
        ?: return null
    val (targetW, targetH) =
        Wave2Logic.thumbTargetSize(decoded.width, decoded.height)
    if (targetW <= 0 || targetH <= 0) return null
    val scaled = if (targetW == decoded.width && targetH == decoded.height) {
        decoded
    } else {
        Bitmap.createScaledBitmap(decoded, targetW, targetH, true)
    }
    var quality = Wave2Logic.THUMB_JPEG_QUALITY
    var encoded: ByteArray
    while (true) {
        val out = java.io.ByteArrayOutputStream()
        if (!scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)) {
            return null
        }
        encoded = out.toByteArray()
        if (encoded.size <= Wave2Logic.THUMB_MAX_BYTES || quality <= 30) {
            break
        }
        quality -= 15
    }
    if (encoded.size > Wave2Logic.THUMB_MAX_BYTES) null
    else Base64.encodeToString(encoded, Base64.NO_WRAP)
} catch (_: Exception) { null } }

/**
 * 2.5.0: bytes for one cloud gallery image variant ("thumb"/"full").
 * Order: account-scoped disk cache -> signed binary URL (new server,
 * no Base64) -> legacy per-id Base64 (live 2.1.0), whose decoded
 * bytes are written to the disk cache and reused next time. A thumb
 * request with only a fullUrl fetches/caches the full image and the
 * caller downsamples it. Throws with a plain message on failure.
 */
private suspend fun loadGalleryBytes(
    context: Context, accountScope: String, token: String?,
    image: GalleryImage, variant: String
): ByteArray {
    val id = image.remoteId
        ?: throw IllegalStateException("Not a cloud image.")
    val cacheFile = galleryCacheFile(context, accountScope, id, variant)
    withContext(Dispatchers.IO) { readGalleryCache(cacheFile) }
        ?.let { return it }
    // A cached full image can serve a thumbnail (downsampled by caller).
    if (variant == "thumb") {
        val fullCache = galleryCacheFile(
            context, accountScope, id, "full")
        withContext(Dispatchers.IO) { readGalleryCache(fullCache) }
            ?.let { return it }
    }
    val url = if (variant == "thumb") image.thumbUrl else image.fullUrl
    if (!url.isNullOrBlank()) {
        val bytes = apiBytes(url, token)
        withContext(Dispatchers.IO) { writeGalleryCache(cacheFile, bytes) }
        return bytes
    }
    if (variant == "thumb" && !image.fullUrl.isNullOrBlank()) {
        val bytes = apiBytes(image.fullUrl, token)
        val fullCache = galleryCacheFile(
            context, accountScope, id, "full")
        withContext(Dispatchers.IO) { writeGalleryCache(fullCache, bytes) }
        return bytes
    }
    // Legacy live 2.1.0: per-id Base64. Decoded bytes go to the disk
    // cache so this slow path runs once per image, not every open.
    val remote = api("/v1/gallery/$id", null, token, "GET")
    val encoded = remote.optString("imageBase64")
    if (encoded.isBlank()) {
        throw IllegalStateException(
            "The server didn't return that image.")
    }
    val bytes = withContext(Dispatchers.IO) {
        Base64.decode(encoded, Base64.DEFAULT)
    }
    val fullCache = galleryCacheFile(context, accountScope, id, "full")
    withContext(Dispatchers.IO) { writeGalleryCache(fullCache, bytes) }
    return bytes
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
            throw apiHttpException(response.code, text)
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
    // 2.7.0 Stage A: session/auth + settings-sync state live in
    // ViewModels (StateFlow); delegates keep call sites unchanged.
    val sessionVm: SessionViewModel = viewModel()
    val settingsVm: SettingsViewModel = viewModel()
    remember { sessionVm.restoreInitialToken(initialToken); true }
    val sessionState by sessionVm.state.collectAsState()
    val settingsSyncState by settingsVm.state.collectAsState()
    @Suppress("UNUSED_EXPRESSION") sessionState
    @Suppress("UNUSED_EXPRESSION") settingsSyncState
    var token: String? by remember<StateFlowVar<String?>> {
        StateFlowVar(
            { sessionVm.state.value.token },
            { value ->
                if (value == null) sessionVm.onSignedOut()
                else sessionVm.onSignedIn(value)
            })
    }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var register by remember { mutableStateOf(false) }
    // 2.5.0 password reset (sign-in screen).
    var showReset by remember { mutableStateOf(false) }
    var resetStatus by remember { mutableStateOf("") }
    var resetCodeInput by remember { mutableStateOf("") }
    var resetNewPassword by remember { mutableStateOf("") }
    var showBioOffer by remember { mutableStateOf(false) }
    var bioOfferEmail by remember { mutableStateOf("") }
    var busy: Boolean by remember<StateFlowVar<Boolean>> {
        StateFlowVar(
            { sessionVm.state.value.busy },
            { sessionVm.setBusy(it) })
    }
    var error: String by remember<StateFlowVar<String>> {
        StateFlowVar(
            { sessionVm.state.value.error },
            { sessionVm.setError(it) })
    }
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
    // 2.2.2 pop-up menus + per-tool pages. The Toolkit host composable is
    // called unconditionally below so tool state survives navigation;
    // these flags only choose which surface (pop-up/index/tool page) shows.
    var showMainMenu by remember { mutableStateOf(false) }
    var showToolkitPopup by remember { mutableStateOf(false) }
    var showToolkitIndex by remember { mutableStateOf(false) }
    var toolRoute by remember {
        mutableStateOf<ToolkitLogic.ToolRoute?>(null) }
    var showVibeSheet by remember { mutableStateOf(false) }
    var settings by settingsState
    var diagnosticsText by remember { mutableStateOf("") }
    var voiceNames by remember { mutableStateOf(listOf<String>()) }
    var chatJob by remember { mutableStateOf<Job?>(null) }
    var chatStopped by remember { mutableStateOf(false) }
    var settingsSyncJob by remember { mutableStateOf<Job?>(null) }
    var settingsSyncStatus: String by remember<StateFlowVar<String>> {
        StateFlowVar(
            { settingsVm.state.value.syncStatus },
            { settingsVm.setSyncStatus(it) })
    }
    // 2.4.1: hashed account scope for gallery/toolkit local data.
    // 2.7.0: owned by SessionViewModel.
    var accountScope: String by remember<StateFlowVar<String>> {
        StateFlowVar(
            { sessionVm.state.value.accountScope },
            { sessionVm.setAccountScope(it) })
    }
    // 2.7.0 Stage A: passkeys/sessions section state.
    var passkeyBusy by remember { mutableStateOf(false) }
    var passkeyStatus by remember { mutableStateOf("") }
    var passkeys by remember {
        mutableStateOf(listOf<StageALogic.PasskeyInfo>()) }
    var sessions by remember {
        mutableStateOf(listOf<StageALogic.SessionInfo>()) }
    var passkeysLoaded by remember { mutableStateOf(false) }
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
    // 2.5.0 Wave 2 gallery: quota usage (null on live 2.1.0),
    // legacy-server note (dismissible, not nagging), profile line.
    var galleryUsage by remember {
        mutableStateOf<Wave2Logic.GalleryUsage?>(null) }
    var galleryLegacy by remember { mutableStateOf(false) }
    var galleryLegacyDismissed by remember { mutableStateOf(false) }
    var profileGalleryLine by remember { mutableStateOf("") }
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
    // 2.8.0 Stage B: ephemeral Rooms (main menu destination).
    var showRooms by rememberSaveable { mutableStateOf(false) }
    var displayName by remember { mutableStateOf("") }
    // 2.9.0 Stage C: null = server didn't report it (live 2.1.0).
    var emailVerified by remember { mutableStateOf<Boolean?>(null) }
    var verifyConfirmBusy by remember { mutableStateOf(false) }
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
    // 2.8.0 Stage B: decoy notes surface, entered only from the
    // lock screen with the decoy PIN. remember, NOT rememberSaveable:
    // a process-death restore must land back on the lock screen,
    // never inside either surface. While true, `unlocked` stays
    // false, so every real-data effect stays gated off.
    var decoyActive by remember { mutableStateOf(false) }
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
    // 2.2.0 showcase state
    var voiceModeActive by remember { mutableStateOf(false) }
    var checkinHistory by remember {
        mutableStateOf(listOf<Pair<String, Int>>()) }
    var conversationUpdated by remember {
        mutableStateOf(mapOf<String, String>()) }
    var historyMoodFilter by remember { mutableStateOf("All") }
    var lastPartialChangeMs by remember { mutableLongStateOf(0L) }
    var lastVoiceSent by remember { mutableStateOf("") }
    val context = LocalContext.current
    var ageConfirmed by remember {
        mutableStateOf(context.getSharedPreferences("seshbud_prefs", Context.MODE_PRIVATE)
            .getBoolean("age_confirmed_21", false))
    }
    var ageDeclined by remember { mutableStateOf(false) }
    var onboardingSeen by remember {
        mutableStateOf(context.getSharedPreferences("seshbud_prefs",
            Context.MODE_PRIVATE).getBoolean("onboarding_220_seen", false))
    }
    val haptics = LocalHapticFeedback.current
    fun tick() { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
    fun clearScreens() {
        showImageStudio = false; showGallery = false; showMemories = false
        showJournal = false; showSesh = false; showStash = false
        showHistory = false; showProfile = false; showRooms = false
    }
    fun closeToolkitSurfaces() {
        showToolkitPopup = false
        showToolkitIndex = false
        toolRoute = null
    }
    fun openToolkitPopup() {
        tick()
        showMainMenu = false
        showToolkitPopup = true
    }
    fun openToolkitIndex() {
        tick()
        showMainMenu = false
        showToolkitPopup = false
        toolRoute = null
        showToolkitIndex = true
    }
    fun openToolPage(id: String) {
        tick()
        showMainMenu = false
        showToolkitPopup = false
        toolRoute = ToolkitLogic.openToolRoute(
            toolRoute, id, fromIndex = showToolkitIndex)
    }
    fun closeToolPage() {
        val route = toolRoute
        toolRoute = null
        if (route?.returnTo == ToolkitLogic.ToolReturn.INDEX) {
            showToolkitIndex = true
        }
    }
    fun goTab(tab: String) {
        tick()
        when (tab) {
            // Toolkit entry points open the pop-up menu first (2.2.2).
            "Toolkit" -> {
                showMainMenu = false
                showToolkitPopup = true
            }
            "History" -> {
                closeToolkitSurfaces()
                showMainMenu = false
                showHistory = true
            }
            "Scanner" -> {
                closeToolkitSurfaces()
                showMainMenu = false
                showScanner = true
            }
            else -> {
                closeToolkitSurfaces()
                showMainMenu = false
                when (tab) {
                    "Chat" -> clearScreens()
                    "Sesh" -> { clearScreens(); showSesh = true }
                    // Studio = segmented Create|Vault; Stash&Journal = Stash|Journal.
                    "Studio", "Create" -> { clearScreens(); showImageStudio = true }
                    "Vault", "Gallery" -> { clearScreens(); showGallery = true }
                    "Stash&Journal", "Stash" -> { clearScreens(); showStash = true }
                    "Journal" -> { clearScreens(); showJournal = true }
                    "Memory" -> { clearScreens(); showMemories = true }
                    "Profile", "Settings" -> { clearScreens(); showProfile = true }
                    "Rooms" -> { clearScreens(); showRooms = true }
                }
            }
        }
    }
    /** Destination id for marking the current row in the main pop-up. */
    fun currentMenuDestId(): String = when {
        toolRoute != null || showToolkitIndex || showToolkitPopup -> "toolkit"
        showHistory -> "history"
        showScanner -> "scanner"
        showProfile -> "settings"
        showMemories -> "memory"
        showGallery -> "gallery"
        showImageStudio -> "studio"
        showJournal -> "journal"
        showRooms -> "rooms"
        showStash -> "stash"
        showSesh -> "sesh"
        else -> "chat"
    }
    // (emoji, goTab id, display label). Menu opens the main pop-up (2.2.2).
    val mainTabs = listOf(
        Triple("☰", "Menu", "Menu"),
        Triple("💬", "Chat", "Chat"),
        Triple("🌿", "Sesh", "Sesh"),
        Triple("🌸", "Stash&Journal", "Stash"),
        Triple("🎨", "Studio", "Studio"),
        Triple("🧰", "Toolkit", "Toolkit"))
    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    fun MainNavBar() {
        val active = when {
            showMainMenu -> "Menu"
            showToolkitPopup || showToolkitIndex || toolRoute != null -> "Toolkit"
            showSesh -> "Sesh"
            showImageStudio || showGallery -> "Studio"
            showStash || showJournal -> "Stash&Journal"
            else -> "Chat"
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
                // 2.4.0 floating 3D dock: raised glass, real shadow.
                .depthSurface(28.dp, elevation = 1.3f)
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
            mainTabs.forEach { (emoji, tabId, label) ->
                val selected = active == tabId
                Surface(
                    color = if (selected) Mint.copy(alpha = 0.30f) else Color.Transparent,
                    shape = RoundedCornerShape(22.dp),
                    border = if (selected) BorderStroke(1.dp, Mint.copy(alpha = 0.75f)) else null,
                    modifier = Modifier.weight(1f)
                        .heightIn(min = 52.dp)
                        // Active tab lifts out of the dock with glow.
                        .graphicsLayer {
                            val lift = if (selected)
                                depthMotionScale() else 0f
                            translationY = -5f * lift
                            scaleX = 1f + 0.05f * lift
                            scaleY = 1f + 0.05f * lift
                            shadowElevation = 14f * lift
                            shape = RoundedCornerShape(22.dp)
                            clip = false
                        }
                        .semantics {
                            contentDescription = when (tabId) {
                                "Menu" -> "Open main menu"
                                "Toolkit" -> "Open Toolkit menu"
                                else -> "Open $label"
                            }
                        }
                        .combinedClickable(onClick = {
                            if (tabId == "Menu") {
                                tick(); showMainMenu = true
                            } else goTab(tabId)
                        }, onLongClick = {})
                ) {
                    Column(
                        Modifier.padding(vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (selected && depthMotionScale() > 0f) {
                                Text(emoji, fontSize = 17.sp, maxLines = 1,
                                    modifier = Modifier.offset(y = 2.dp)
                                        .graphicsLayer { alpha = 0.35f })
                            }
                            Text(emoji, fontSize = 17.sp, maxLines = 1)
                        }
                        Text(label, color = if (selected) Mint else ConceptText,
                            fontSize = (9.5f * settings.textScale).sp, maxLines = 1,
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
                .depthSurface(20.dp).pressTilt3d()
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
    /** 2.2.2 — main pop-up menu: every destination, grouped. */
    @Composable
    fun MainMenuPopup() {
        var appeared by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { appeared = true }
        val menuProgress by animateFloatAsState(
            if (appeared) 1f else 0f, tween(240), label = "mainMenuRise")
        val currentId = currentMenuDestId()
        Dialog(
            onDismissRequest = { showMainMenu = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                color = SheetColor,
                border = BorderStroke(1.dp, GlassBorder),
                shape = RoundedCornerShape(28.dp),
                modifier = Modifier.fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .heightIn(max = 700.dp)
                    .popupRise(menuProgress)
                    .depthSurface(28.dp, elevation = 1.6f)
            ) {
                Column(
                    Modifier.verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("☰ Menu", color = ConceptText,
                                fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            Text("Everywhere in SeshBud, one tap away.",
                                color = Muted, fontSize = 12.sp)
                        }
                        TextButton(onClick = { showMainMenu = false },
                            modifier = Modifier.size(48.dp)
                                .semantics { contentDescription = "Close main menu" },
                            contentPadding = PaddingValues(0.dp)) {
                            Text("✕", color = Mint, fontSize = 18.sp)
                        }
                    }
                    ToolkitLogic.menuGroups.forEach { group ->
                        Text(group.uppercase(), color = Mint, fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(top = 6.dp))
                        ToolkitLogic.menuInGroup(group).forEach { dest ->
                            val isCurrent = dest.id == currentId
                            Surface(
                                color = if (isCurrent) Mint.copy(alpha = 0.22f)
                                    else GlassPanel,
                                border = BorderStroke(1.dp,
                                    if (isCurrent) Mint.copy(alpha = 0.85f)
                                    else GlassBorder),
                                shape = RoundedCornerShape(18.dp),
                                modifier = Modifier.fillMaxWidth()
                                    .heightIn(min = 56.dp)
                                    .depthSurface(18.dp, elevation = 0.7f)
                                    .pressTilt3d()
                                    .clickable {
                                        // Toolkit opens its own pop-up;
                                        // everything else navigates.
                                        if (dest.tab == "Toolkit") {
                                            openToolkitPopup()
                                        } else goTab(dest.tab)
                                    }
                                    .semantics {
                                        contentDescription = "Open ${dest.label}. " +
                                            dest.hint +
                                            if (isCurrent) ". Current screen." else ""
                                    }
                            ) {
                                Row(
                                    Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(dest.icon, fontSize = 20.sp, maxLines = 1)
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(dest.label, color = ConceptText,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis)
                                        Text(dest.hint, color = Muted, fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis)
                                    }
                                    if (isCurrent) {
                                        Text("✓ Here", color = Mint, fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold)
                                    } else {
                                        Text("›", color = Mint, fontSize = 22.sp,
                                            fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    var tts by remember { mutableStateOf<TextToSpeech?>(null) }
    var speaking by remember { mutableStateOf(false) }
    // 2.5.0: animation clocks never idle-cap while Bud is active.
    SideEffect {
        val activeNow = busy || listening || speaking
        if (budActiveState.value != activeNow) {
            budActiveState.value = activeNow
        }
    }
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
        voiceModeActive = false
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
    var memories by remember {
        mutableStateOf(listOf<Wave2Logic.MemoryItem>()) }
    var memoryStatus by remember { mutableStateOf("") }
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
        depthIntensityState.value =
            DepthLogic.normalizeIntensity(settings.depthIntensity)
        shaderBudgetState.value =
            Wave3Logic.normalizeShaderBudget(settings.shaderBudget)
        applyAccent()
        saveLocalSettings(context, settings)
        // 2.0: reminders follow settings immediately.
        ReminderScheduler.scheduleAll(context, settings)
    }
    fun scheduleSettingsSync() {
        val current = token ?: return
        // Snapshot now: the debounce must sync what the user just
        // changed, not whatever state exists 800ms later.
        val snapshot = settings
        val snapDisplayName = displayName
        val snapPersona = persona
        val snapSpeak = speakReplies
        // 2.6.0: paused auto-memory syncs as autoMemory=false, so
        // even the live backend stops learning right away.
        val snapAutoMemory = autoMemory && !snapshot.pauseAutoMemory
        val snapDeep = deepAnswers
        settingsSyncJob?.cancel()
        settingsVm.onSyncScheduled()
        settingsSyncJob = scope.launch {
            kotlinx.coroutines.delay(800)
            fun profilePayload(settingsJson: JSONObject) = JSONObject()
                .put("displayName", snapDisplayName)
                .put("preferredPersona", snapPersona)
                .put("voiceReplies", snapSpeak)
                .put("autoMemory", snapAutoMemory)
                .put("deepAnswers", snapDeep)
                .put("settings", settingsJson)
            var fullOk = false
            var subsetOk = false
            try {
                api("/v1/me", profilePayload(snapshot.toJson()),
                    current, "PATCH")
                fullOk = true
            } catch (_: Exception) {
                // Deployed 2.1.0 backend has a strict settings schema
                // that predates newer fields (depth/timezone/quiet
                // hours excluded): retry with the subset it accepts.
                try {
                    api("/v1/me", profilePayload(snapshot.toSyncJson()),
                        current, "PATCH")
                    subsetOk = true
                } catch (_: Exception) { /* handled below, plainly */ }
            }
            // 2.4.1: never swallow a double failure.
            when (Hotfix241.settingsSyncOutcome(fullOk, subsetOk)) {
                Hotfix241.SettingsSyncOutcome.LOCAL_ONLY -> {
                    settingsSyncStatus = settingsVm.onSyncFailedLocalOnly(
                        Hotfix241.SETTINGS_SYNC_FAILED_MESSAGE)
                    voiceStatus = settingsSyncStatus
                    SyncStatusStore.recordFailure(
                        context, accountScope,
                        "Settings sync failed (saved on this phone)")
                    context.getSharedPreferences(
                        "seshbud_prefs", Context.MODE_PRIVATE).edit()
                        .putBoolean("settings_sync_pending", true).apply()
                }
                else -> {
                    settingsVm.onSyncSucceeded(System.currentTimeMillis())
                    SyncStatusStore.recordSuccess(context, accountScope)
                    context.getSharedPreferences(
                        "seshbud_prefs", Context.MODE_PRIVATE).edit()
                        .putBoolean("settings_sync_pending", false).apply()
                }
            }
        }
    }
    fun onSettingsChanged(next: SeshSettings) {
        settings = next
        applySettingsSideEffects()
        if (activeSesh == null) seshMethod = next.defaultMethod
        scheduleSettingsSync()
    }
    fun savePrefs() = scheduleSettingsSync()
    // 2.2.0: one vibe-selection path for chips, dial and sheet.
    fun selectVibe(index: Int) {
        val vibe = SeshBudLogic.vibeAt(index)
        if (vibeIdx == index) {
            voiceStatus = "${vibe.emoji} ${vibe.name} vibe is already on."
            return
        }
        tick(); vibeIdx = index; persona = vibe.persona
        context.getSharedPreferences("seshbud_prefs", Context.MODE_PRIVATE)
            .edit().putInt("vibe_idx", index)
            .putBoolean("vibe_set", true).apply()
        settings = settings.copy(
            budPersona = ShowcaseLogic.budPersonaIdForBackend(vibe.persona))
        applySettingsSideEffects(); savePrefs()
        lines = lines + ChatLine(vibe.greeting, true)
        voiceStatus = "${vibe.emoji} ${vibe.name} vibe on."
    }
    // 2.2.0: Bud persona picker. Maps to a backend persona the live
    // 2.1.0 API already accepts, plus voice + reply-length presets
    // that genuinely apply (TTS rate/pitch, backend responseLength).
    fun applyBudPersona(bud: ShowcaseLogic.BudPersona) {
        tick()
        persona = bud.backendPersona
        onSettingsChanged(settings.copy(
            budPersona = bud.id,
            voiceSpeed = bud.voiceSpeed,
            voicePitch = bud.voicePitch,
            responseLength = bud.defaultReplyLength))
        voiceStatus = "${bud.label} on — ${bud.tagline.lowercase()}. " +
            "Voice ${"%.2f".format(bud.voiceSpeed)}x, " +
            "${bud.defaultReplyLength} replies."
    }
    // 2.2.0: showcase theme switch (visible app-wide immediately).
    fun applyShowcaseTheme(theme: ShowcaseLogic.ThemeTokens) {
        tick()
        onSettingsChanged(settings.copy(
            colorMode = theme.id,
            accentMode = "fixed",
            fixedAccent = theme.fixedAccentId))
        voiceStatus = "${theme.label} theme on — ${theme.tagline.lowercase()}."
    }
    fun finishOnboarding(status: String) {
        onboardingSeen = true
        context.getSharedPreferences("seshbud_prefs", Context.MODE_PRIVATE)
            .edit().putBoolean("onboarding_220_seen", true).apply()
        voiceStatus = status
    }
    fun wipeLocalUserData(wipeBiometric: Boolean, wipeGallery: Boolean) {
        val scopeAtWipe = accountScope
        OfflineStore.clearAll(context)
        context.getSharedPreferences("seshbud_onset_v2", Context.MODE_PRIVATE).edit().clear().apply()
        // 2.4.1: gallery meta is account-scoped. Sign-out keeps the
        // account's own scoped data (invisible to the next account);
        // account deletion removes only this account's entries.
        if (wipeGallery && scopeAtWipe.isNotBlank()) {
            val metaPrefs = context.getSharedPreferences(
                "seshbud_gallery_meta", Context.MODE_PRIVATE)
            val edit = metaPrefs.edit()
            metaPrefs.all.keys
                .filter { it.startsWith("$scopeAtWipe:") }
                .forEach { edit.remove(it) }
            edit.apply()
            listOf("toolkit_pins", "toolkit_recents", "toolkit_last_expanded",
                "munchie_favorites", "vibe_playlists").forEach { base ->
                context.getSharedPreferences(
                    "seshbud_prefs", Context.MODE_PRIVATE).edit()
                    .remove(Hotfix241.scopedPrefKey(base, scopeAtWipe)).apply()
            }
        }
        if (wipeGallery) {
            CureStore.clearScoped(context, scopeAtWipe)
        }
        // Ground Me phone is personal + local-only: clear on sign-out.
        context.getSharedPreferences("seshbud_prefs", Context.MODE_PRIVATE)
            .edit().remove("ground_me_contact_phone_local").apply()
        settings = settings.copy(groundMeContactPhone = "")
        AccountScopeStore.clearCurrent(context)
        accountScope = ""
        settingsVm.reset()
        passkeys = emptyList(); sessions = emptyList()
        passkeysLoaded = false; passkeyStatus = ""
        context.getSharedPreferences("seshbud_prefs", Context.MODE_PRIVATE).edit()
            .remove("settings_json")
            .remove("active_sesh_id").remove("active_sesh_method")
            .remove("active_sesh_strain").remove("active_sesh_started_ms")
            .remove("edible_wait_end_ms")
            .apply()
        try { File(context.cacheDir, "share").deleteRecursively() } catch (_: Exception) {}
        if (wipeGallery) {
            // Only this account's scoped gallery — never another
            // account's, and never the legacy backup wholesale.
            AccountScopeStore.deleteScopedGallery(context, scopeAtWipe)
        }
        if (wipeBiometric) BiometricLogin.disable(context)
        galleryThumbs.clear()
        galleryImages = emptyList()
        galleryUsage = null
        galleryLegacy = false
        profileGalleryLine = ""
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
        // 2.4.1: restore this token's account scope before /v1/me
        // answers so gallery/toolkit never fall back to unscoped.
        if (accountScope.isBlank() && token != null) {
            accountScope = AccountScopeStore.scopeForToken(context, token)
        }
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
                // 2.4.1: stable account scope (id, else email) for
                // gallery/toolkit local data + legacy migration.
                val accountId = user.optString("id")
                    .ifBlank { user.optString("email") }
                if (accountId.isNotBlank()) {
                    accountScope = AccountScopeStore.rememberAccount(
                        context, accountId, current)
                    val migration = withContext(Dispatchers.IO) {
                        AccountScopeStore.migrateLegacyGallery(
                            context, accountScope)
                    }
                    // 2.7.0 Stage A: verified legacy -> Room
                    // migration (queue/cure/gallery meta). Failure
                    // keeps the legacy stores and is named plainly.
                    val stageAStatus = withContext(Dispatchers.IO) {
                        LocalFirstStore.ensureQueueMigrated(context)
                        LocalFirstStore.ensureCureMigrated(
                            context, accountScope)
                        LocalFirstStore.ensureGalleryMetaMigrated(
                            context, accountScope)
                        LocalFirstStore.lastMigrationStatus(context)
                    }
                    queuedCount = OfflineStore.queuedDoses(context).size
                    if (stageAStatus.contains("didn't verify") ||
                        stageAStatus.contains("moved to the local store")) {
                        voiceStatus = stageAStatus
                    }
                    if (migration != null && migration.copied > 0) {
                        voiceStatus = if (migration.verified)
                            "Moved ${migration.copied} gallery image" +
                                (if (migration.copied == 1) "" else "s") +
                                " into your account's gallery ✓"
                        else "Gallery migration needs another look — " +
                            "your originals are untouched."
                    }
                }
                // Retry a settings sync that failed both ways. The
                // local copy is newer than the server's, so it wins
                // and is re-sent instead of being overwritten below.
                val settingsSyncPending =
                    prefs.getBoolean("settings_sync_pending", false)
                if (settingsSyncPending) {
                    settingsVm.onPendingRetryFound(
                        Hotfix241.SETTINGS_SYNC_FAILED_MESSAGE)
                    scheduleSettingsSync()
                }
                displayName = user.optString("display_name", "")
                emailVerified = if (user.has("emailVerified") &&
                    !user.isNull("emailVerified"))
                    user.optBoolean("emailVerified") else null
                persona = user.optString("preferred_persona", persona)
                speakReplies = user.optBoolean("voice_replies", speakReplies)
                autoMemory = user.optBoolean("auto_memory", autoMemory)
                deepAnswers = user.optBoolean("deep_answers", deepAnswers)
                val serverSettings = user.optJSONObject("settings")
                if (!settingsSyncPending && serverSettings != null &&
                    serverSettings.length() > 0) {
                    // 2.4.0: once Ultra migration ran locally, the local
                    // 3D choice wins over a stale server copy (the live
                    // backend may still hold pre-Ultra "full").
                    val localDepth = settings.depthIntensity
                    val localMigrated = settings.depthUltraMigrated
                    val localPhone = settings.groundMeContactPhone
                    settings = settingsFromJson(serverSettings, settings)
                    // Ground Me phone is local-only: server copy can
                    // never set or clear it.
                    settings = settings.copy(
                        groundMeContactPhone = localPhone)
                    if (localMigrated) settings = settings.copy(
                        depthIntensity = localDepth, depthUltraMigrated = true)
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
        appendUser: Boolean = true,
        regenerate: Boolean = false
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
                // 2.4.1: backend dedupes the resent user turn.
                if (regenerate) chatBody.put("regenerate", true)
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
        if (busy) {
            voiceStatus = "Still working on that reply — regenerate in a sec."
            return
        }
        val lastUserIdx = lines.indexOfLast { !it.fromBud }
        if (lastUserIdx < 0) {
            voiceStatus = "Nothing to regenerate yet."
            return
        }
        val lastUser = lines[lastUserIdx].text.removePrefix("📷 ")
        // Drop the old reply locally; the user turn is not duplicated
        // locally and the backend dedupes it via regenerate=true.
        lines = lines.take(lastUserIdx + 1)
        voiceStatus = "Regenerating…"
        sendChatMessage(lastUser, appendUser = false, regenerate = true)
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
                val zoneId = Hotfix241.deviceTimeZoneId()
                // 2.4.1: "today" is the device's local day, and dose
                // times render in local time — the live 2.1.0 backend
                // buckets by UTC, so an evening dose in Chicago must
                // not vanish / show tomorrow's clock time.
                dosesToday = Hotfix241.filterLocalToday(
                    (0 until doses.length()).map { i ->
                        val d = doses.getJSONObject(i)
                        val loggedMs = parseIsoMs(d.optString("logged_at"))
                        DoseLog(d.optString("id"), d.optString("method"),
                            d.optString("amount_label"),
                            if (d.isNull("mg")) "" else d.optString("mg"),
                            d.optString("strain_name"),
                            Hotfix241.localTimeLabel(loggedMs, zoneId),
                            loggedMs)
                    }, System.currentTimeMillis(), zoneId) { it.loggedAtMs }
                val stats = r.optJSONObject("stats")
                daysSinceDose = if (stats == null || stats.isNull("daysSinceLastDose")) null
                    else stats.optInt("daysSinceLastDose")
                sessionsThisWeek = stats?.optInt("sessionsThisWeek", 0) ?: 0
                val checkins = r.optJSONArray("checkins") ?: JSONArray()
                if (checkins.length() > 0) {
                    latestMood = checkins.getJSONObject(0).optInt("mood")
                    val latest = checkins.getJSONObject(0)
                    val today = Hotfix241.localDateString(
                        System.currentTimeMillis(),
                        Hotfix241.deviceTimeZoneId())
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

    /** Retry an end-sesh queued by the notification receiver. */
    fun retryPendingEndSesh() {
        val pendingId = PendingEndSesh.pending(context)
        val current = token ?: return
        if (pendingId.isBlank()) return
        scope.launch {
            try {
                api("/v1/sesh/$pendingId/end", JSONObject(), current)
                PendingEndSesh.clear(context)
                if (activeSesh?.id == pendingId) activeSesh = null
                cancelSeshNotification(context)
                voiceStatus = "Sesh ended. Hydrate 💧"
                refreshSesh()
            } catch (_: Exception) {
                voiceStatus = "Couldn't end that sesh yet — " +
                    "it stays on until the server confirms. " +
                    "Tap End sesh to retry."
            }
        }
    }
    // Retry once the account is known (launch / sign-in).
    LaunchedEffect(accountScope, token) {
        if (accountScope.isNotBlank() && token != null) {
            retryPendingEndSesh()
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
                // 2.7.0: dose actions carry an idempotency UUID in
                // the payload (contracts/idempotency-dose.json), so
                // a queued retry of this action dedupes server-side.
                if (V2Logic.isDoseAction(action) &&
                    !payload.has("idempotencyKey")) {
                    payload.put(
                        "idempotencyKey",
                        java.util.UUID.randomUUID().toString())
                }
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
                    if (!payload.has("idempotencyKey")) {
                        payload.put(
                            "idempotencyKey",
                            java.util.UUID.randomUUID().toString())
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
            val dropped = mutableListOf<String>()
            for (item in queued) {
                try {
                    apiDose(
                        JSONObject(item.bodyJson), current,
                        item.idempotencyKey.ifBlank {
                            StageALogic.legacyIdempotencyKey(item.localId)
                        })
                    OfflineStore.removeQueued(context, item.localId)
                    synced++
                } catch (e: Exception) {
                    val code = (e as? ApiHttpException)?.httpCode
                    LocalFirstStore.recordQueueAttempt(
                        context, item.localId,
                        e.message ?: "sync failed")
                    SyncStatusStore.recordFailure(
                        context, accountScope,
                        "Queued dose sync failed: " +
                            (e.message ?: "unknown error"))
                    if (Hotfix241.isPermanentQueueFailure(code)) {
                        // 2.4.1: permanent 4xx (not 401/429) can never
                        // succeed — evict it, name it, keep going so
                        // one bad dose never wedges the queue.
                        OfflineStore.removeQueued(context, item.localId)
                        dropped += Hotfix241.queueDropMessage(
                            item.bodyJson, code)
                    } else {
                        break // offline / 401 / 429 / 5xx: keep queued
                    }
                }
            }
            queuedCount = OfflineStore.queuedDoses(context).size
            queueSyncing = false
            if (synced > 0) {
                SyncStatusStore.recordSuccess(context, accountScope)
            }
            when {
                dropped.isNotEmpty() -> {
                    voiceStatus = dropped.joinToString(" ") +
                        if (synced > 0) " Synced $synced other dose" +
                            (if (synced == 1) "." else "s.") else ""
                    if (synced > 0) refreshSesh()
                }
                synced > 0 -> {
                    voiceStatus = "✓ Synced $synced queued dose" +
                        (if (synced == 1) "." else "s.")
                    refreshSesh()
                }
            }
        }
    }
    // --- 2.7.0 Stage A: passkeys/sessions, sync retry, diagnostics ---
    fun refreshPasskeysSessions() {
        val current = token ?: return
        passkeyBusy = true
        scope.launch {
            val (pk, pkGate) = PasskeyManager.listPasskeys(current)
            val (ss, ssGate) = PasskeyManager.listSessions(current)
            passkeys = pk; sessions = ss; passkeysLoaded = true
            passkeyStatus = listOfNotNull(pkGate, ssGate)
                .distinct().joinToString(" ")
                .ifBlank {
                    "Passkeys: ${pk.size} · Sessions: ${ss.size}"
                }
            if (pkGate != null || ssGate != null) {
                DiagnosticsLog.record(
                    context, accountScope, "passkey",
                    passkeyStatus)
            }
            passkeyBusy = false
        }
    }
    fun createPasskey() {
        val current = token ?: return
        val activity = context as? Activity
        if (activity == null) {
            passkeyStatus = "Couldn't open the passkey prompt here. " +
                "Your password sign-in is unchanged."
            return
        }
        passkeyBusy = true; passkeyStatus = ""
        scope.launch {
            val outcome = PasskeyManager.createPasskey(activity, current)
            passkeyStatus = outcome.message
            voiceStatus = outcome.message
            DiagnosticsLog.record(
                context, accountScope, "passkey",
                "Create passkey: ${outcome.message}")
            passkeyBusy = false
            if (outcome.ok) refreshPasskeysSessions()
        }
    }
    fun revokePasskey(passkey: StageALogic.PasskeyInfo) {
        val current = token ?: return
        passkeyBusy = true
        scope.launch {
            val outcome = PasskeyManager.revokePasskey(current, passkey.id)
            passkeyStatus = outcome.message
            voiceStatus = outcome.message
            passkeyBusy = false
            if (outcome.ok) refreshPasskeysSessions()
        }
    }
    fun revokeSession(session: StageALogic.SessionInfo) {
        val current = token ?: return
        passkeyBusy = true
        scope.launch {
            val outcome = PasskeyManager.revokeSession(current, session.id)
            passkeyStatus = outcome.message
            voiceStatus = outcome.message
            passkeyBusy = false
            if (outcome.ok) refreshPasskeysSessions()
        }
    }
    fun revokeOtherSessions() {
        val current = token ?: return
        passkeyBusy = true
        scope.launch {
            val outcome = PasskeyManager.revokeOtherSessions(current)
            passkeyStatus = outcome.message
            voiceStatus = outcome.message
            outcome.token?.let { fresh ->
                saveToken(fresh); token = fresh
            }
            passkeyBusy = false
            if (outcome.ok) refreshPasskeysSessions()
        }
    }
    fun retrySyncNow() {
        // Dose queue + pending settings, both named plainly after.
        syncQueuedDoses()
        if (settingsVm.state.value.syncPending ||
            context.getSharedPreferences(
                "seshbud_prefs", Context.MODE_PRIVATE)
                .getBoolean("settings_sync_pending", false)) {
            scheduleSettingsSync()
            voiceStatus = "Retrying sync…"
        } else if (queuedCount == 0) {
            voiceStatus = "Everything is already synced ✓"
        }
    }
    fun shareDiagnostics() {
        val entries = DiagnosticsLog.entries(context, accountScope)
        val text = StageALogic.diagnosticsShareText(
            appVersion = BuildConfig.VERSION_NAME +
                " (" + BuildConfig.VERSION_CODE + ")",
            device = listOf(Build.MANUFACTURER, Build.MODEL)
                .filter { it.isNotBlank() }.joinToString(" "),
            androidVersion = Build.VERSION.RELEASE +
                " (API " + Build.VERSION.SDK_INT + ")",
            entries = entries)
        try {
            val share = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "SeshBudAI diagnostics")
                putExtra(Intent.EXTRA_TEXT, text)
            }
            context.startActivity(
                Intent.createChooser(share, "Share diagnostics"))
        } catch (e: Exception) {
            error = "Couldn't open the share sheet: " +
                (e.message ?: "unknown error")
            voiceStatus = error
        }
    }
    fun quickLogDose() {
        val doseKey = java.util.UUID.randomUUID().toString()
        val body = JSONObject().put("method", settings.defaultMethod)
            .put("amountLabel", "Quick log").put("strainName", seshStrain.trim())
            .put("idempotencyKey", doseKey)
        activeSesh?.let { body.put("sessionId", it.id) }
        scope.launch {
            try {
                apiDose(body, token, doseKey)
                voiceStatus = "Dose logged 🌿"
                if (settings.defaultMethod == "edible") {
                    showEdibleNotification(context, settings.edibleTimerMinutes)
                }
                refreshSesh()
            } catch (e: Exception) {
                DiagnosticsLog.record(
                    context, accountScope, "dose",
                    "Quick-log dose queued offline: ${e.message}")
                queuedCount = OfflineStore.enqueueDose(
                    context, body, token, doseKey)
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
    // 2.2.0: recent seshes (Home/Lounge) + real check-in history
    // (mood strip / mood filters). Best-effort; empty states are honest.
    fun refreshShowcaseData() {
        val current = token ?: return
        scope.launch {
            try {
                val arr = api("/v1/conversations", null, current, "GET")
                    .optJSONArray("conversations") ?: JSONArray()
                conversations = (0 until arr.length()).map {
                    val item = arr.getJSONObject(it)
                    item.getString("id") to
                        item.optString("title", "Conversation")
                }
                conversationUpdated = (0 until arr.length()).associate {
                    val item = arr.getJSONObject(it)
                    item.getString("id") to item.optString("updated_at", "")
                }
            } catch (_: Exception) { /* Home shows its empty state */ }
            try {
                val arr = api("/v1/checkins?days=30", null, current, "GET")
                    .optJSONArray("checkins") ?: JSONArray()
                checkinHistory = (0 until arr.length()).map {
                    val item = arr.getJSONObject(it)
                    item.optString("day") to item.optInt("mood")
                }.filter { it.first.isNotBlank() && it.second in 1..5 }
            } catch (_: Exception) { /* mood strip shows honest gaps */ }
        }
    }
    LaunchedEffect(token, isAppLocked) {
        if (token != null && !isAppLocked) {
            refreshSesh()
            refreshShowcaseData()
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
            // Relock from the decoy returns to the lock screen,
            // never to the real app. The persisted decoy-active
            // flag stays set until a real unlock, so notifications
            // and widgets stay generic in the meantime.
            decoyActive = false
            AppLockBus.relock.value = false
        }
    }
    // The decoy surface exists only behind the lock gate. Any path
    // that leaves the locked state without the decoy PIN (real
    // unlock, sign-out, session expiry) must clear it, so a later
    // relock can never resurrect the decoy without its PIN.
    LaunchedEffect(isAppLocked) {
        if (!isAppLocked) decoyActive = false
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
            QuickActionBus.GROUND_ME -> openToolPage("groundme")
            QuickActionBus.OPEN_STASH -> { clearScreens(); showStash = true }
        }
    }
    // 2.9.0 Stage C: verify-email deep link — confirm before the
    // token is sent anywhere; held (not dropped) while signed out,
    // age gate pending, or app locked, with a plain note.
    val pendingVerifyToken by VerifyEmailBus.pendingToken
    LaunchedEffect(pendingVerifyToken, token, ageConfirmed, isAppLocked) {
        if (pendingVerifyToken != null &&
            (token == null || !ageConfirmed || isAppLocked)) {
            voiceStatus = "Verification link received — sign in " +
                "and unlock to finish verifying your email."
        }
    }
    if (pendingVerifyToken != null && token != null &&
        ageConfirmed && !isAppLocked) {
        AlertDialog(
            onDismissRequest = {
                if (!verifyConfirmBusy) {
                    VerifyEmailBus.pendingToken.value = null
                    voiceStatus = "Email verification cancelled — " +
                        "nothing was sent."
                }
            },
            title = { Text("Verify your email?") },
            text = {
                Text("This link came from your verification email. " +
                    "Confirm and SeshBud will send its token to " +
                    "the SeshBud server to mark your email " +
                    "verified. Nothing else changes.")
            },
            confirmButton = {
                TextButton(
                    enabled = !verifyConfirmBusy,
                    onClick = {
                        val verifyToken = pendingVerifyToken
                            ?: return@TextButton
                        verifyConfirmBusy = true
                        scope.launch {
                            voiceStatus = try {
                                val result = api(
                                    "/v1/auth/email-verification/confirm",
                                    JSONObject().put("token", verifyToken),
                                    token, "POST")
                                emailVerified = true
                                StageCLogic.emailVerificationResult(
                                    "confirm", 200,
                                    result.optString("message")
                                        .takeIf { it.isNotBlank() })
                            } catch (e: Exception) {
                                val http = e as? ApiHttpException
                                StageCLogic.emailVerificationResult(
                                    "confirm", http?.httpCode,
                                    e.message?.takeIf {
                                        http?.httpCode != null &&
                                            http.httpCode !in
                                                listOf(400, 404, 410, 429)
                                    })
                            }
                            verifyConfirmBusy = false
                            VerifyEmailBus.pendingToken.value = null
                        }
                    }) {
                    Text(if (verifyConfirmBusy) "Verifying…"
                        else "Verify email")
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !verifyConfirmBusy,
                    onClick = {
                        VerifyEmailBus.pendingToken.value = null
                        voiceStatus = "Email verification cancelled " +
                            "— nothing was sent."
                    }) { Text("Not now") }
            })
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
        val directory = AccountScopeStore.galleryDir(context, accountScope).apply { mkdirs() }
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
        if (decoyActive) {
            // Decoy notes only: no real data, no biometric path.
            // Exiting returns to the lock screen, still locked.
            DecoyScreen(onExit = { decoyActive = false })
        } else {
            AppLockScreen(
                Mint,
                onUnlocked = { unlocked = true },
                onDecoyUnlocked = { decoyActive = true })
        }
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
                    Text("Sorry — SeshBud AI is only for adults 21 and older.", color = Color(0xFFD89A8A))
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
                if (error.isNotBlank()) Text(error, color = Color(0xFFD89A8A), modifier = Modifier.padding(top = 8.dp))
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
                        } catch (e: Exception) {
                            error = e.message ?: "Couldn't connect to SeshBud"
                            DiagnosticsLog.record(
                                context, "", "auth",
                                "Sign-in failed: ${e.message}")
                        }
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
                if (!register) {
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(enabled = !busy, onClick = {
                        val activity = context as? Activity
                        if (activity == null) {
                            error = "Couldn't open the passkey prompt " +
                                "here. Your password sign-in is unchanged."
                        } else {
                            busy = true; error = ""
                            scope.launch {
                                val outcome = PasskeyManager
                                    .signInWithPasskey(activity, email)
                                val fresh = outcome.token
                                if (outcome.ok && !fresh.isNullOrBlank()) {
                                    unlocked = true
                                    token = fresh; saveToken(fresh)
                                    password = ""
                                    voiceStatus = outcome.message
                                } else {
                                    error = outcome.message
                                    DiagnosticsLog.record(
                                        context, "", "passkey",
                                        "Passkey sign-in: " +
                                            outcome.message)
                                }
                                busy = false
                            }
                        }
                    }, modifier = Modifier.fillMaxWidth()) {
                        Text("🔑 Sign in with passkey", color = Mint)
                    }
                }
                TextButton(onClick = { register = !register; error = "" }) {
                    Text(if (register) "Already have an account? Sign in" else "New here? Create an account", color = Mint)
                }
                if (!register) {
                    TextButton(onClick = {
                        showReset = !showReset; resetStatus = ""
                    }) {
                        Text("Forgot password?", color = Mint)
                    }
                }
                if (showReset && !register) {
                    Spacer(Modifier.height(6.dp))
                    Text("Reset your password", color = ConceptText,
                        fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text("Enter your account email and we'll send a " +
                        "reset link. Then paste the link or code below " +
                        "with a new password.",
                        color = Muted, fontSize = 12.sp)
                    Spacer(Modifier.height(8.dp))
                    Button(enabled = !busy && email.isNotBlank(),
                        onClick = {
                            busy = true; resetStatus = ""
                            scope.launch {
                                try {
                                    val result = api(
                                        "/v1/auth/password-reset/request",
                                        JSONObject().put(
                                            "email", email.trim()))
                                    resetStatus = result.optString(
                                        "message",
                                        "If that email has an account, " +
                                            "a reset link is on its way.")
                                } catch (e: Exception) {
                                    val httpErr = e as? ApiHttpException
                                    resetStatus =
                                        Wave2Logic.resetRequestFailure(
                                            httpErr?.httpCode, e.message,
                                            httpErr?.errorCode)
                                }
                                busy = false
                            }
                        }, modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Mint, contentColor = OnAccent)) {
                        Text(if (busy) "Sending…" else "Email me a reset link")
                    }
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(resetCodeInput,
                        { resetCodeInput = it },
                        Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("Have a reset code? Paste code or link") })
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(resetNewPassword,
                        { resetNewPassword = it },
                        Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("New password (10+ characters)") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password))
                    Spacer(Modifier.height(8.dp))
                    Button(enabled = !busy &&
                        resetCodeInput.isNotBlank() &&
                        resetNewPassword.length >= 10,
                        onClick = {
                            val resetToken =
                                Wave2Logic.parseResetToken(resetCodeInput)
                            if (resetToken == null) {
                                resetStatus = "That doesn't look like a " +
                                    "reset code or reset link. Paste " +
                                    "the whole link from the email, or " +
                                    "just the code."
                            } else {
                                busy = true; resetStatus = ""
                                scope.launch {
                                    try {
                                        val result = api(
                                            "/v1/auth/password-reset/confirm",
                                            JSONObject()
                                                .put("token", resetToken)
                                                .put("newPassword",
                                                    resetNewPassword))
                                        val fresh = result.optString("token")
                                        if (fresh.isBlank()) {
                                            resetStatus = "Password " +
                                                "reset, but no session " +
                                                "came back — sign in " +
                                                "with your new password."
                                        } else {
                                            resetCodeInput = ""
                                            resetNewPassword = ""
                                            password = ""
                                            showReset = false
                                            unlocked = true
                                            token = fresh
                                            saveToken(fresh)
                                            if (BiometricLogin
                                                    .isEnabled(context)) {
                                                bioOfferEmail =
                                                    BiometricLogin
                                                        .savedEmail(context)
                                                BiometricLogin
                                                    .disable(context)
                                                showBioOffer = true
                                            }
                                            voiceStatus = "Password " +
                                                "reset — you're signed in."
                                        }
                                    } catch (e: Exception) {
                                        val httpErr =
                                            e as? ApiHttpException
                                        resetStatus = Wave2Logic
                                            .resetConfirmFailure(
                                                httpErr?.httpCode,
                                                e.message)
                                    }
                                    busy = false
                                }
                            }
                        }, modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Mint, contentColor = OnAccent)) {
                        Text(if (busy) "Resetting…"
                            else "Set new password")
                    }
                    if (resetStatus.isNotBlank()) {
                        Text(resetStatus, color = Mint,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(top = 8.dp))
                    }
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
            showMainMenu -> showMainMenu = false
            showToolkitPopup -> showToolkitPopup = false
            toolRoute != null -> closeToolPage()
            showToolkitIndex -> showToolkitIndex = false
            showVibeSheet -> showVibeSheet = false
            showHistory -> showHistory = false
            showImageStudio || showGallery || showMemories || showJournal ||
                showSesh || showStash || showProfile || showRooms ->
                clearScreens()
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
                    closeToolkitSurfaces()
                    showMainMenu = false
                    clearScreens()
                    cancelSeshNotification(context)
                    cancelEdibleNotification(context)
                    // Keep BiometricLogin enrolled across normal sign-out so
                    // fingerprint login is reachable on the sign-in screen.
                    wipeLocalUserData(wipeBiometric = false, wipeGallery = false)
                    unlocked = true
                    token = null
                    clearToken()
                }) { Text("Sign out", color = Color(0xFFD89A8A)) }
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

    // 2.2.2: main pop-up + Toolkit host. Called unconditionally (before
    // every early-return screen) so tool state — timers, breathing,
    // wind-down, roulette, art — survives navigation. Surfaces render
    // as dialogs, so they layer above whichever screen is underneath.
    if (showMainMenu) MainMenuPopup()
    run {
        val runningSesh = activeSesh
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
            onBack = { showToolkitIndex = false },
            onChatVerdict = { prompt ->
                closeToolkitSurfaces()
                clearScreens()
                sendChatMessage(prompt)
            },
            onArtGenerated = { bitmap, note ->
                scope.launch {
                    try {
                        val files = withContext(Dispatchers.IO) {
                            val directory = AccountScopeStore.galleryDir(context, accountScope).apply { mkdirs() }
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
            onStatus = { voiceStatus = it },
            showPopup = showToolkitPopup,
            showIndex = showToolkitIndex,
            openToolId = toolRoute?.toolId,
            onOpenTool = { id -> openToolPage(id) },
            onOpenIndex = { openToolkitIndex() },
            onOpenPopup = { openToolkitPopup() },
            onDismissPopup = { showToolkitPopup = false },
            onCloseToolPage = { closeToolPage() },
            bottomBar = {
                Column(Modifier.navigationBarsPadding()) { MainNavBar() }
            },
            accountScope = accountScope,
            wave3Doses = dosesToday.map { dose ->
                Wave3Logic.DoseInput(
                    method = dose.method, atMs = dose.loggedAtMs,
                    mg = dose.mg.toDoubleOrNull(),
                    label = listOf(dose.strain, dose.amount)
                        .filter { it.isNotBlank() }.joinToString(" · "))
            },
            wave3Stash = stashForDose,
            wave3Settings = settings,
            onOpenSettings = { goTab("Settings") }
        )
    }

    if (showStash) {
        DepthEnterBox("stash", Modifier.fillMaxSize()) {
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
            unitsSystem = settings.unitsSystem,
            currencyCode = settings.currencyCode,
            accountScope = accountScope,
            quietStartHour = settings.hydrationQuietStartHour,
            quietEndHour = settings.hydrationQuietEndHour,
            bottomBar = { Column(Modifier.navigationBarsPadding()) { MainNavBar() } })
        }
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
                                    V2Logic.GalleryMeta(next.favorite, tags),
                                    accountScope)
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
            // Copy+verify legacy images into this account first.
            withContext(Dispatchers.IO) {
                AccountScopeStore.migrateLegacyGallery(context, accountScope)
            }
            val directory = AccountScopeStore.galleryDir(context, accountScope)
            val local = directory.listFiles()?.filter { it.isFile && it.extension.lowercase() in listOf("jpg","jpeg","png") }
                ?.sortedByDescending { it.lastModified() }?.map { file ->
                    val meta = localGalleryMeta(context, file.name, accountScope)
                    GalleryImage(file.name, file, favorite = meta.favorite,
                        tags = meta.tags)
                } ?: emptyList()
            galleryImages = local
            try {
                val listMap = api("/v1/gallery", null, token, "GET")
                    .toPlainMap()
                val parsed = Hotfix241.parseGalleryListMap(listMap)
                galleryUsage = Wave2Logic.parseUsageMap(listMap)
                galleryLegacy = Wave2Logic.isLegacyGallery(
                    parsed, galleryUsage)
                val cloud = parsed.map { item ->
                    GalleryImage("☁ " + item.fileName,
                        File(context.cacheDir, "cloud_${item.id}.jpg"),
                        item.id, favorite = item.favorite,
                        tags = item.tags,
                        thumbUrl = item.thumbUrl,
                        fullUrl = item.fullUrl)
                }
                val cloudNames = cloud.map { it.name.removePrefix("☁ ") }.toSet()
                galleryImages = local.filterNot { it.name in cloudNames } + cloud
                galleryStatus = if (cloud.isEmpty())
                    "Cloud vault is on — new creations auto-save here. Nothing saved yet."
                    else "☁ ${cloud.size} in your cloud vault. Tap one to view, edit, share, or set as wallpaper."
                var thumbFailures = 0
                for (item in cloud) {
                    val id = item.remoteId ?: continue
                    if (galleryThumbs.containsKey(id)) continue
                    try {
                        // 2.5.0: disk cache -> signed thumb URL ->
                        // legacy Base64 (cached after first fetch).
                        val bytes = loadGalleryBytes(
                            context, accountScope, token, item, "thumb")
                        val bmp = withContext(Dispatchers.IO) {
                            decodeBitmapSampled(bytes, 320)
                        }
                        if (bmp != null) galleryThumbs[id] = bmp
                        else thumbFailures++
                    } catch (_: Exception) { thumbFailures++ }
                }
                if (thumbFailures > 0) {
                    galleryStatus += " $thumbFailures thumbnail" +
                        (if (thumbFailures == 1) "" else "s") +
                        " couldn't load — tap Open on an image to retry."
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
                Wave2Logic.usageLine(galleryUsage,
                    galleryImages.count { it.remoteId != null }
                        .takeIf { it > 0 })
                    ?.let { line ->
                        Text(line, color = Muted, fontSize = 12.sp)
                    }
                if (galleryLegacy && !galleryLegacyDismissed) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(Wave2Logic.LEGACY_GALLERY_NOTE,
                            color = Color(0xFFB08D3E), fontSize = 12.sp,
                            modifier = Modifier.weight(1f))
                        TextButton(onClick = {
                            galleryLegacyDismissed = true
                        }) { Text("Got it", color = Mint, fontSize = 12.sp) }
                    }
                }
                Button(onClick = {
                    busy = true
                    galleryStatus = "Syncing device images to cloud…"
                    scope.launch {
                        var uploaded = 0
                        var thumbFailures = 0
                        try {
                            val directory = AccountScopeStore.galleryDir(context, accountScope)
                            val local = withContext(Dispatchers.IO) {
                                directory.listFiles()?.filter { it.isFile && it.extension.lowercase() in listOf("jpg","jpeg","png") } ?: emptyList()
                            }
                            val before = api("/v1/gallery", null, token, "GET").optJSONArray("images") ?: JSONArray()
                            val existingNames = (0 until before.length()).map { before.getJSONObject(it).optString("file_name") }.toSet()
                            for (file in local.filterNot { it.name in existingNames }) {
                                // 2.5.0: read + thumbnail off the UI
                                // thread. A failed thumbnail never
                                // blocks the upload; it is reported.
                                val payload = withContext(Dispatchers.Default) {
                                    val bytes = file.readBytes()
                                    val thumb = makeGalleryThumbBase64(file)
                                    Triple(
                                        Base64.encodeToString(
                                            bytes, Base64.NO_WRAP),
                                        thumb,
                                        if (file.extension.lowercase() ==
                                            "png") "image/png"
                                        else "image/jpeg")
                                }
                                if (payload.second == null) thumbFailures++
                                val body = JSONObject()
                                    .put("fileName", file.name)
                                    .put("mimeType", payload.third)
                                    .put("imageBase64", payload.first)
                                payload.second?.let {
                                    body.put("thumbBase64", it)
                                }
                                api("/v1/gallery", body, token)
                                uploaded++
                            }
                            val listMap = api("/v1/gallery", null, token, "GET")
                                .toPlainMap()
                            val parsed = Hotfix241.parseGalleryListMap(listMap)
                            galleryUsage = Wave2Logic.parseUsageMap(listMap)
                            galleryLegacy = Wave2Logic.isLegacyGallery(
                                parsed, galleryUsage)
                            val cloud = parsed.map { item ->
                                GalleryImage("☁ " + item.fileName,
                                    File(context.cacheDir,
                                        "cloud_${item.id}.jpg"),
                                    item.id, favorite = item.favorite,
                                    tags = item.tags,
                                    thumbUrl = item.thumbUrl,
                                    fullUrl = item.fullUrl)
                            }
                            val cloudNames = cloud.map { it.name.removePrefix("☁ ") }.toSet()
                            val locals = local.filterNot { it.name in cloudNames }.map { file ->
                                val meta = localGalleryMeta(context, file.name, accountScope)
                                GalleryImage(file.name, file,
                                    favorite = meta.favorite, tags = meta.tags)
                            }
                            galleryImages = locals + cloud
                            galleryStatus = "$uploaded new device " +
                                "image${if (uploaded == 1) "" else "s"} " +
                                "synced to cloud." +
                                if (thumbFailures > 0) {
                                    " $thumbFailures uploaded without " +
                                        "a thumbnail (thumbnail " +
                                        "generation failed) — the " +
                                        "images themselves are saved."
                                } else ""
                            voiceStatus = galleryStatus
                        } catch (e: Exception) {
                            val httpErr = e as? ApiHttpException
                            val quota = Wave2Logic.quotaMessage(
                                e.message, httpErr?.errorCode,
                                httpErr?.usage ?: galleryUsage)
                            if (httpErr?.usage != null) {
                                galleryUsage = httpErr.usage
                            }
                            galleryStatus = (quota
                                ?: ("Cloud sync failed: " +
                                    (e.message ?: "unknown error"))) +
                                if (uploaded > 0) {
                                    " $uploaded image" +
                                        (if (uploaded == 1) " was"
                                        else "s were") +
                                        " synced before that."
                                } else ""
                            error = galleryStatus
                        }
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
                                                    // 2.5.0: cache -> signed
                                                    // full URL -> legacy
                                                    // Base64 (then cached).
                                                    val bytes =
                                                        loadGalleryBytes(
                                                            context,
                                                            accountScope,
                                                            token, item,
                                                            "full")
                                                    selectedGalleryImage =
                                                        withContext(
                                                            Dispatchers.IO) {
                                                            BitmapFactory
                                                                .decodeByteArray(
                                                                    bytes, 0,
                                                                    bytes.size)
                                                        } ?: throw IllegalStateException(
                                                            "That image couldn't be decoded.")
                                                    showGallery = false; showImageStudio = true
                                                } catch (e: Exception) {
                                                    galleryStatus =
                                                        "Couldn't open that image: " +
                                                            (e.message ?: "download failed")
                                                    error = galleryStatus
                                                }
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
                                                    withContext(Dispatchers.IO) {
                                                        deleteGalleryCache(
                                                            context,
                                                            accountScope,
                                                            item.remoteId)
                                                    }
                                                } else {
                                                    withContext(Dispatchers.IO) { item.file.delete() }
                                                }
                                                galleryImages = galleryImages.filterNot { it == item }
                                                galleryStatus = "Deleted ${item.name.removePrefix("☁ ")}."
                                            } catch (e: Exception) { error = e.message ?: "Image delete failed" }
                                        }
                                    }) { Text("Delete", color = Color(0xFFD89A8A)) }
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
                                                            next.favorite, next.tags),
                                                        accountScope)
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
                                    val directory = AccountScopeStore.galleryDir(context, accountScope).apply { mkdirs() }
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
                                    val directory = AccountScopeStore.galleryDir(context, accountScope).apply { mkdirs() }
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
                if (error.isNotBlank()) Text(error, color = Color(0xFFD89A8A))
                Text("Creations auto-save to your cloud vault when it is connected, and always save on this device.",
                    color = Muted, fontSize = 11.sp)
            }
        }
        return
    }

    if (showProfile) {
        // 2.5.0: cloud gallery usage for Profile (count only on the
        // live 2.1.0 backend — never a made-up quota).
        LaunchedEffect(showProfile, token) {
            queuedCount = OfflineStore.queuedDoses(context).size
            try {
                val listMap = api("/v1/gallery", null, token, "GET")
                    .toPlainMap()
                val parsed = Hotfix241.parseGalleryListMap(listMap)
                galleryUsage = Wave2Logic.parseUsageMap(listMap)
                profileGalleryLine = Wave2Logic.usageLine(
                    galleryUsage, parsed.size) ?: ""
            } catch (e: Exception) {
                profileGalleryLine =
                    "usage unavailable (${e.message ?: "couldn't load"})"
            }
        }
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
            onCsvExport = { type ->
                busy = true; error = ""
                scope.launch {
                    try {
                        val label = Wave2Logic.csvLabel(type)
                        val dateKey = SimpleDateFormat(
                            "yyyy-MM-dd", Locale.US).format(Date())
                        val filename = Wave2Logic.csvFilename(type, dateKey)
                            ?: throw IllegalStateException(
                                "Unknown export type: $type")
                        val bytes = apiBytes(
                            "/v1/me/export/csv?type=$type", token)
                        if (bytes.isEmpty()) {
                            throw IllegalStateException(
                                "The server returned an empty $label CSV.")
                        }
                        val file = withContext(Dispatchers.IO) {
                            val dir = File(context.cacheDir, "share")
                                .apply { mkdirs() }
                            File(dir, filename).apply { writeBytes(bytes) }
                        }
                        val uri = FileProvider.getUriForFile(context,
                            context.packageName + ".fileprovider", file)
                        val share = Intent(Intent.ACTION_SEND).apply {
                            this.type = "text/csv"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            putExtra(Intent.EXTRA_SUBJECT,
                                "My SeshBud $label export")
                            addFlags(
                                Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(share,
                            "Save or share your $label CSV"))
                        voiceStatus = "$label CSV ready ($filename)"
                    } catch (e: Exception) {
                        val httpErr = e as? ApiHttpException
                        error = if (httpErr?.httpCode == 404) {
                            "${Wave2Logic.csvLabel(type)} CSV export " +
                                "needs the updated server, which " +
                                "isn't live yet."
                        } else {
                            "${Wave2Logic.csvLabel(type)} CSV export " +
                                "failed: " +
                                (e.message ?: "unknown error")
                        }
                        voiceStatus = error
                    }
                    busy = false
                }
            },
            onSignOutAll = {
                busy = true; error = ""
                scope.launch {
                    try {
                        val result = api(
                            "/v1/auth/sign-out-all", JSONObject(), token)
                        val fresh = result.optString("token")
                        if (fresh.isBlank()) {
                            error = "The server didn't return a fresh " +
                                "session, so nothing was changed. " +
                                "You're still signed in here."
                            voiceStatus = error
                        } else {
                            saveToken(fresh); token = fresh
                            if (BiometricLogin.isEnabled(context)) {
                                bioOfferEmail =
                                    BiometricLogin.savedEmail(context)
                                BiometricLogin.disable(context)
                                showBioOffer = true
                            }
                            voiceStatus = result.optString("message")
                                .takeIf { it.isNotBlank() }
                                ?: "Signed out all other devices. " +
                                "This phone stays signed in."
                        }
                    } catch (e: Exception) {
                        val httpErr = e as? ApiHttpException
                        error = Wave2Logic.signOutAllFailure(
                            httpErr?.httpCode, e.message)
                        voiceStatus = error
                    }
                    busy = false
                }
            },
            galleryUsageLine = profileGalleryLine,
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
            bottomBar = { MainNavBar() },
            stats = listOf(
                sessionsThisWeek.toString() to "seshes this week",
                dosesToday.size.toString() to "doses today",
                conversations.size.toString() to "conversations",
                strains.size.toString() to "journal strains",
                ("%.1fg".format(Hotfix241.runwayGrams(
                    stashForDose.map { it.type to it.grams }))) to
                    "in stash (excl. edibles)",
                (latestMood?.let { "$it/5" } ?: "—") to "latest mood"
            ),
            onShowcaseTheme = { applyShowcaseTheme(it) },
            onBudPersona = { applyBudPersona(it) },
            syncStatus = settingsSyncStatus,
            stageASyncLines = StageALogic.syncStatusLines(
                SyncStatusStore.snapshot(
                    context, accountScope, queuedCount,
                    settingsSyncState.syncPending ||
                        context.getSharedPreferences(
                            "seshbud_prefs", Context.MODE_PRIVATE)
                            .getBoolean("settings_sync_pending", false)),
                System.currentTimeMillis()),
            onRetrySync = { retrySyncNow() },
            stageAPasskeyBusy = passkeyBusy,
            stageAPasskeyStatus = passkeyStatus,
            stageAPasskeys = passkeys,
            stageASessions = sessions,
            stageAPasskeysLoaded = passkeysLoaded,
            onCreatePasskey = { createPasskey() },
            onRefreshPasskeysSessions = { refreshPasskeysSessions() },
            onRevokePasskey = { revokePasskey(it) },
            onRevokeSession = { revokeSession(it) },
            onRevokeOtherSessions = { revokeOtherSessions() },
            diagnosticsEntryCount =
                DiagnosticsLog.entries(context, accountScope).size,
            onShareDiagnostics = { shareDiagnostics() },
            emailToken = token,
            emailApi = { pth, bdy, tok, mth -> api(pth, bdy, tok, mth) },
            emailVerified = emailVerified
        )
        return
    }

    if (showRooms) {
        RoomsScreen(
            token = token,
            api = { pth, bdy, tok, mth -> api(pth, bdy, tok, mth) },
            accent = Mint,
            accountScope = accountScope,
            defaultDisplayName = displayName,
            onBack = { showRooms = false },
            bottomBar = {
                Column(Modifier.navigationBarsPadding()) { MainNavBar() }
            })
        return
    }

    if (showMemories) {
        var confirmDeleteAllMemories by remember { mutableStateOf(false) }
        LaunchedEffect(token) {
            try {
                val result = api("/v1/memories", null, token, "GET")
                // 2.5.0: source/created_at parsed; absent source on
                // the live 2.1.0 backend reads as manual, so the
                // review section is simply absent there.
                memories = Wave2Logic.parseMemoriesMap(
                    result.toPlainMap()) { parseIsoMs(it) }
            } catch (e: Exception) {
                error = e.message ?: "Couldn't load memories"
            }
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
                            try {
                                api("/v1/memories", null, token, "DELETE")
                                memories = emptyList()
                                memoryStatus = "All memories deleted."
                            } catch (e: Exception) {
                                error = e.message ?: "Delete failed"
                            }
                            busy = false
                        }
                    }) { Text("Delete all", color = Color(0xFFD89A8A)) }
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
                                memoryStatus = "Memory updated."
                            } else {
                                api("/v1/memories", JSONObject().put("content", memoryDraft).put("category", "other"), token)
                                memoryStatus = "Memory saved."
                            }
                            memoryDraft = ""
                            val r = api("/v1/memories", null, token, "GET")
                            memories = Wave2Logic.parseMemoriesMap(
                                r.toPlainMap()) { parseIsoMs(it) }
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
                    Text("Delete all memories", color = Color(0xFFD89A8A))
                }
                if (memoryStatus.isNotBlank()) {
                    Text(memoryStatus, color = Mint, fontSize = 12.sp)
                }
                if (error.isNotBlank()) Text(error, color = Color(0xFFD89A8A))
                val nowMs = System.currentTimeMillis()
                val recent = Wave2Logic.recentlyLearned(memories, nowMs)
                val rest = Wave2Logic.memoryRemainder(memories, nowMs)
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (recent.isNotEmpty()) {
                        item(key = "recent-header") {
                            Column {
                                Text("Recently learned",
                                    color = Mint, fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold)
                                Text("SeshBud picked these up from chat " +
                                    "in the last 7 days. Undo removes " +
                                    "one for good.",
                                    color = Muted, fontSize = 12.sp)
                            }
                        }
                        items(recent, key = { "recent-" + it.id }) { memory ->
                            Surface(color = Panel, border = BorderStroke(1.dp, GlassBorder), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                                Row(Modifier.padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(memory.content, Modifier.weight(1f), color = ConceptText)
                                    TextButton(enabled = !busy, onClick = {
                                        busy = true
                                        scope.launch {
                                            try {
                                                api("/v1/memories/${memory.id}", null, token, "DELETE")
                                                memories = memories.filterNot { it.id == memory.id }
                                                memoryStatus = "Undone — SeshBud forgot: ${memory.content}"
                                            } catch (e: Exception) {
                                                error = "Couldn't undo that memory: " + (e.message ?: "delete failed")
                                            }
                                            busy = false
                                        }
                                    }) { Text("Undo", color = Color(0xFFB08D3E)) }
                                }
                            }
                        }
                        item(key = "rest-header") {
                            Text("All memories", color = Mint,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold)
                        }
                    }
                    items(rest, key = { it.id }) { memory -> Surface(color = Panel, border = BorderStroke(1.dp, GlassBorder), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(memory.content, Modifier.weight(1f), color = ConceptText)
                            TextButton(onClick = {
                                editingMemoryId = memory.id
                                memoryDraft = memory.content
                            }) { Text("Edit", color = Mint) }
                            TextButton(onClick = {
                                scope.launch {
                                    try {
                                        api("/v1/memories/${memory.id}", null, token, "DELETE")
                                        memories = memories.filterNot { it.id == memory.id }
                                        memoryStatus = "Memory deleted."
                                    } catch (e: Exception) { error = e.message ?: "Delete failed" }
                                }
                            }) { Text("Delete", color = Color(0xFFD89A8A)) }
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
                            // 2.4.1: terpenes array + explicit nulls.
                            val strainBody = Hotfix241.strainPayloadMap(
                                strainName, strainEffects, strainRating,
                                strainNotes, strainThc, strainCbd,
                                strainTerpenes, strainPrice).toJsonObject()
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
                            voiceStatus = "Journal saved 📓"
                        } catch (e: Exception) {
                            error = "Save failed: " +
                                (e.message ?: "couldn't save. Try again.")
                            voiceStatus = error
                        }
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
                if (error.isNotBlank()) Text(error, color = Color(0xFFD89A8A))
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
                                }) { Text("Delete", color = Color(0xFFD89A8A)) }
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
                // 2.6.0: soft-cap / redose warnings (never block).
                val doseLogWarnings = Wave3Logic.doseWarnings(
                    Wave3Logic.DoseInput(seshMethod,
                        System.currentTimeMillis(),
                        doseMg.toDoubleOrNull()),
                    dosesToday.map { dose ->
                        Wave3Logic.DoseInput(dose.method, dose.loggedAtMs,
                            dose.mg.toDoubleOrNull())
                    },
                    settings.redoseBufferMinutes,
                    settings.dailySoftCapMg,
                    dosesToday.sumOf { it.mg.toDoubleOrNull() ?: 0.0 })
                doseLogWarnings.forEach { warning ->
                    Text("⚠️ $warning", color = ConceptGold,
                        fontSize = 12.sp, lineHeight = 17.sp)
                }
                Button(enabled = !busy, onClick = {
                    busy = true; error = ""
                    scope.launch {
                        val doseKey = java.util.UUID.randomUUID().toString()
                        try {
                            val body = JSONObject().put("method", seshMethod)
                                .put("amountLabel", doseAmount.trim())
                                .put("strainName", seshStrain.trim())
                                .put("idempotencyKey", doseKey)
                            doseMg.toDoubleOrNull()?.let { body.put("mg", it) }
                            activeSesh?.let { body.put("sessionId", it.id) }
                            val doseResult = apiDose(body, token, doseKey)
                            // Contract: deduped retry = original dose,
                            // no repeated side effects (skip deduction).
                            val deduped = doseResult.optBoolean("deduped")
                            val deduct = if (deduped) null
                                else stashForDose.firstOrNull {
                                    it.id == doseStashId }
                            if (deduct != null) {
                                try {
                                    val next = maxOf(0.0, Math.round((deduct.grams - settings.doseIncrementGrams) * 100) / 100.0)
                                    api("/v1/stash/${deduct.id}", JSONObject().put("grams", next), token, "PATCH")
                                } catch (_: Exception) { /* dose already logged; deduct is best-effort */ }
                            }
                            doseAmount = ""; doseMg = ""
                            voiceStatus = if (deduped) {
                                "That dose was already logged — " +
                                    "not counted twice ✓"
                            } else "Dose logged 🌿"
                            if (seshMethod == "edible" && !deduped) {
                                showEdibleNotification(
                                    context, settings.edibleTimerMinutes)
                                voiceStatus = "🍬 Edible logged — wait " +
                                    "${settings.edibleTimerMinutes}m before more. " +
                                    "Timer notification is on."
                            }
                            refreshSesh()
                        } catch (e: Exception) {
                            // Offline/failure: queue the dose with the
                            // SAME idempotency key, don't lose it and
                            // never double-log it on sync.
                            DiagnosticsLog.record(
                                context, accountScope, "dose",
                                "Dose queued offline: ${e.message}")
                            val queuedBody = JSONObject()
                                .put("method", seshMethod)
                                .put("amountLabel", doseAmount.trim())
                                .put("strainName", seshStrain.trim())
                                .put("idempotencyKey", doseKey)
                            doseMg.toDoubleOrNull()?.let { queuedBody.put("mg", it) }
                            activeSesh?.let { queuedBody.put("sessionId", it.id) }
                            queuedCount = OfflineStore.enqueueDose(
                                context, queuedBody, token, doseKey)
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
                                }) { Text("Delete", color = Color(0xFFD89A8A), fontSize = 11.sp) }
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
                            refreshShowcaseData()
                        } catch (e: Exception) { error = e.message ?: "Check-in failed" }
                        busy = false
                    }
                }, colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = OnAccent)) {
                    Text("Save check-in")
                }
                if (voiceStatus.isNotBlank()) Text(voiceStatus, color = Mint, fontSize = 12.sp)
                if (error.isNotBlank()) Text(error, color = Color(0xFFD89A8A), fontSize = 12.sp)
                Spacer(Modifier.height(24.dp))
            }
        }
        return
    }

    fun toggleVoice() {
        if (continuousVoice || listening || speaking) {
            stopVoiceSession("Voice stopped.")
        } else {
            voiceModeActive = true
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
    // 2.4.0 cube/depth screen transition (incoming rises/rotates;
    // Off = flat fade; never blocks input or Back).
    var screenEntered by remember { mutableStateOf(false) }
    LaunchedEffect(currentMenuDestId()) {
        screenEntered = false
        kotlinx.coroutines.delay(16)
        screenEntered = true
    }
    val screenProgress by animateFloatAsState(
        if (screenEntered) 1f else 0f, tween(320), label = "screenDepth")
    Scaffold(containerColor = Color.Transparent,
        modifier = Modifier.graphicsLayer {
            val t = UltraLogic.transitionTransform(
                screenProgress, incoming = true, depthMotionScale())
            alpha = t.alpha; rotationY = t.rotationYDeg
            scaleX = t.scale; scaleY = t.scale
            translationX = t.translationXFrac * size.width
            cameraDistance = 15f * density
        },
        bottomBar = {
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
                    border = BorderStroke(1.dp, Color(0xFFD89A8A).copy(alpha = 0.7f)),
                    modifier = Modifier.clickable {
                        stopVoiceSession("Voice stopped.")
                    }) {
                    Text("⏹ Stop voice", color = Color(0xFFD89A8A),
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
                    border = BorderStroke(1.dp, Color(0xFFD89A8A).copy(alpha = 0.7f)),
                    modifier = Modifier.clickable { stopGenerating() }) {
                    Text("⏹ Stop generating", color = Color(0xFFD89A8A),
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
                    "Social" -> "Sesh card time 🫂" to { openToolPage("sesh-card") }
                    else -> "What should I smoke? 🌿" to
                        { sendChatMessage("What should I smoke from my stash?") }
                },
                "Log a dose 🌿" to { goTab("Sesh") },
                if (!checkinSaved) "Check in ✓" to { goTab("Sesh") }
                else "How am I doing? 💚" to
                    { sendChatMessage("How am I doing based on my sesh, check-ins and journal?") },
                "Daily art 🎨" to { openToolPage("daily-art") }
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
        // 2.2.0 floating input capsule.
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(GlassPanel)
            .border(1.dp, Mint.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(draft, { draft = it }, Modifier.weight(1f), placeholder = { Text("Talk to your Bud…", color = Muted) },
                shape = RoundedCornerShape(999.dp), colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Mint, unfocusedBorderColor = GlassBorder,
                    focusedContainerColor = GlassPanel, unfocusedContainerColor = GlassPanel,
                    focusedTextColor = ConceptText, unfocusedTextColor = ConceptText))
            Spacer(Modifier.width(4.dp))
            IconButton(onClick = { toggleVoice() }, enabled = !busy,
                modifier = Modifier.semantics {
                    contentDescription =
                        if (continuousVoice || listening) "Stop voice input"
                        else "Start voice input"
                }) {
                Text(if (continuousVoice || listening) "■" else "🎙",
                    color = if (continuousVoice || listening) Color(0xFFD89A8A) else Mint)
            }
            Spacer(Modifier.width(2.dp))
            IconButton(onClick = { imagePicker.launch("image/*") }, enabled = !busy,
                modifier = Modifier.semantics {
                    contentDescription = "Attach a photo"
                }) {
                Text("＋", color = Mint, fontSize = 24.sp)
            }
            if (busy) {
                Button(onClick = { stopGenerating() },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFD89A8A), contentColor = OnAccent),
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
            // Single-row header: ☰ menu · logo · sesh pill · mute · avatar.
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlassPillButton("☰ Menu", Mint) { tick(); showMainMenu = true }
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
                    modifier = Modifier.size(48.dp)
                        .semantics { contentDescription = "Open settings" }
                        .clickable { goTab("Settings") }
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
            if (!freshChat) {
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
            if (error.isNotBlank()) Text(error, color = Color(0xFFD89A8A), fontSize = 11.sp)
            val clipboard = LocalClipboardManager.current
            var dotCount by remember { mutableIntStateOf(1) }
            LaunchedEffect(busy) {
                while (busy) { kotlinx.coroutines.delay(380); dotCount = dotCount % 3 + 1 }
            }
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 12.dp)) {
                if (freshChat) {
                    item(key = "showcase-home") {
                        Column(
                            Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            // 2.4.0: Bud's 3D lounge — orb center stage,
                            // drag to orbit, tap objects to navigate.
                            // Off intensity = flat orb hero (2.2.2 feel).
                            if (depthMotionScale() > 0f) {
                                BudLoungeScene(
                                    accent = accentState.value,
                                    busy = busy, listening = listening,
                                    speaking = speaking,
                                    expression = SeshBudLogic
                                        .vibeAt(vibeIdx).name,
                                    onOrbTap = { toggleVoice() },
                                    onObject = { obj ->
                                        tick()
                                        when (obj.destination) {
                                            "toolkit-popup" ->
                                                openToolkitPopup()
                                            "tool:vibe-playlists" ->
                                                openToolPage("vibe-playlists")
                                            "tool:daily-art" ->
                                                openToolPage("daily-art")
                                            else -> goTab(obj.destination)
                                        }
                                    })
                            } else {
                                BudOrb(138.dp, accentState.value,
                                    active = busy, listening = listening,
                                    speaking = speaking,
                                    expression = SeshBudLogic
                                        .vibeAt(vibeIdx).name,
                                    onTap = { toggleVoice() })
                            }
                            Text(orbStatus, color = Muted,
                                fontSize = (12f * settings.textScale).sp)
                            // 2.4.0 one-time lounge hint: dismissible,
                            // never over age gate/sign-in/lock (chat
                            // only), hidden at Off.
                            var depthHintSeen by remember {
                                mutableStateOf(context
                                    .getSharedPreferences("seshbud_prefs",
                                        Context.MODE_PRIVATE)
                                    .getBoolean("depth_hint_240_seen", false))
                            }
                            if (!depthHintSeen && depthMotionScale() > 0f) {
                                Surface(color = GlassPanel,
                                    shape = RoundedCornerShape(999.dp),
                                    border = BorderStroke(1.dp,
                                        Mint.copy(alpha = 0.55f)),
                                    modifier = Modifier.depthSurface(999.dp,
                                        elevation = 0.6f)
                                        .clickable {
                                            depthHintSeen = true
                                            context.getSharedPreferences(
                                                "seshbud_prefs",
                                                Context.MODE_PRIVATE).edit()
                                                .putBoolean(
                                                    "depth_hint_240_seen", true)
                                                .apply()
                                        }) {
                                    Text("✨ Drag to look around Bud's " +
                                        "lounge — tap the jar, vinyl, " +
                                        "easel. Tap to dismiss.",
                                        color = ConceptText, fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(
                                            horizontal = 14.dp, vertical = 8.dp))
                                }
                            }
                            Text("SPIN YOUR VIBE", color = Mint,
                                fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            VibeDial(
                                vibes = SeshBudLogic.vibes,
                                selectedIndex = vibeIdx,
                                accent = Mint,
                                onSelect = { selectVibe(it) })
                            Surface(color = GlassPanel,
                                shape = RoundedCornerShape(999.dp),
                                border = BorderStroke(1.dp,
                                    Mint.copy(alpha = 0.5f)),
                                modifier = Modifier.clickable {
                                    showVibeSheet = true }) {
                                Text(
                                    "🎭 Persona: " + (ShowcaseLogic
                                        .budPersonaById(settings.budPersona)
                                        ?.label ?: persona
                                        .replaceFirstChar { it.uppercase() }) +
                                        " ▾",
                                    color = Mint, fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(
                                        horizontal = 14.dp, vertical = 8.dp))
                            }
                            // 2.6.0: calm Ground Me pill on Home.
                            Surface(color = GlassPanel,
                                shape = RoundedCornerShape(999.dp),
                                border = BorderStroke(1.dp,
                                    Mint.copy(alpha = 0.65f)),
                                modifier = Modifier.clickable {
                                    openToolPage("groundme")
                                }.semantics {
                                    contentDescription =
                                        "Open Ground Me. Feeling too high?"
                                }) {
                                Text(
                                    "🧘 Ground Me — feeling too high?",
                                    color = ConceptText, fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(
                                        horizontal = 16.dp, vertical = 10.dp))
                            }
                        }
                    }
                    item(key = "showcase-home-cards") {
                        Column {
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
                                lowStash.joinToString { "${it.strain} ${Wave3Logic.weightLabel(it.grams, settings.unitsSystem)}" } +
                                " · ${Wave3Logic.weightLabel(stashTotal, settings.unitsSystem)} total"
                            else -> "${Wave3Logic.weightLabel(stashTotal, settings.unitsSystem)} across " +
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
                        openToolPage("daily-art")
                    }
                    HomeCard("📷", "Scan label",
                        "Snap a dispensary label — strain, THC, terpenes auto-fill.") {
                        showScanner = true
                    }
                    HomeCard("🕘", "Recent seshes",
                        conversations.firstOrNull()?.second
                            ?: "No chats yet. Say hi and your recent seshes land here.") {
                        showHistory = true
                    }
                    HomeCard("🎯", "Sweet Spot",
                        "Your best method, dose and strain from your own logs.") {
                        goTab("Sesh")
                    }
                }
                        }
                    }
                    if (settings.colorMode == "study") {
                        item(key = "showcase-study") {
                            PomodoroCard(accent = Mint) { voiceStatus = it }
                        }
                    }
                    if (settings.colorMode == "lounge") {
                        item(key = "showcase-lounge") {
                            LoungeHomeCards(
                                recentTitles = conversations.map { it.second },
                                accent = Mint,
                                onOpenToolkit = { openToolPage("vibe-playlists") },
                                onOpenHistory = { showHistory = true },
                                onChat = { sendChatMessage(it) })
                        }
                    }
                }
                itemsIndexed(lines) { index, line ->
                    if (line.text.isNotBlank()) {
                        var menuOpen by remember { mutableStateOf(false) }
                        var appeared by remember { mutableStateOf(false) }
                        LaunchedEffect(Unit) { appeared = true }
                        // 2.4.0 depth entry: scale/rotateX settle.
                        val msgProgress by animateFloatAsState(
                            if (appeared) 1f else 0f, tween(380),
                            label = "msgDepth")
                        // 2.2.0 timeline thread: dashed rail + Bud blob
                        // (or gold dot for Juan) beside frosted cards /
                        // gold-emerald user pills. No lavender anywhere.
                        Row(Modifier.fillMaxWidth()
                            .height(IntrinsicSize.Max)
                            .messageDepthEntry(msgProgress)) {
                        Column(
                            Modifier.width(38.dp).fillMaxHeight(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            if (line.fromBud) {
                                BudBlob(32.dp,
                                    if (busy && index == lines.lastIndex)
                                        BudState.Thinking else BudState.Idle,
                                    Mint)
                            } else {
                                Box(Modifier.size(32.dp),
                                    contentAlignment = Alignment.Center) {
                                    Box(Modifier.size(13.dp)
                                        .graphicsLayer {
                                            val d = depthMotionScale()
                                            shadowElevation = 8f * d
                                            scaleX = 1f + 0.12f * d
                                            scaleY = 1f + 0.12f * d
                                            shape = CircleShape; clip = false
                                        }
                                        .clip(CircleShape)
                                        .background(Brush.linearGradient(
                                            listOf(ConceptGold, Mint)))
                                        .border(1.dp, ConceptGold, CircleShape))
                                }
                            }
                            Canvas(Modifier.weight(1f).width(2.dp)) {
                                drawLine(
                                    color = Mint.copy(alpha = 0.45f),
                                    start = Offset(size.width / 2f, 4f),
                                    end = Offset(size.width / 2f,
                                        size.height - 4f),
                                    strokeWidth = 2.5f,
                                    pathEffect = PathEffect.dashPathEffect(
                                        floatArrayOf(7f, 7f)))
                            }
                        }
                        Column(Modifier.weight(1f),
                            horizontalAlignment = if (line.fromBud) Alignment.Start else Alignment.End) {
                            Box {
                            @OptIn(ExperimentalFoundationApi::class)
                            Surface(color = if (line.fromBud) Panel else Color.Transparent,
                                border = BorderStroke(1.dp,
                                    if (line.fromBud) GlassBorder else ConceptGold.copy(alpha = 0.65f)),
                                shape = RoundedCornerShape(20.dp),
                                modifier = Modifier.fillMaxWidth(0.96f).widthIn(max = 560.dp)
                                    .depthSurface(20.dp, elevation = 0.8f)
                                    .then(if (line.fromBud) Modifier else
                                        Modifier.background(
                                            Brush.linearGradient(listOf(
                                                ConceptGold.copy(alpha = 0.30f),
                                                Mint.copy(alpha = 0.28f))),
                                            RoundedCornerShape(20.dp)))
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
                            if (line.fromBud && !busy &&
                                index == lines.indexOfLast { it.fromBud } &&
                                lines.size > 1) {
                                Row(
                                    Modifier.horizontalScroll(
                                        rememberScrollState()),
                                    horizontalArrangement =
                                        Arrangement.spacedBy(6.dp)
                                ) {
                                    ShowcaseLogic.quickReactions
                                        .forEach { (label, message) ->
                                            Surface(
                                                color = GlassPanel,
                                                shape = RoundedCornerShape(999.dp),
                                                border = BorderStroke(1.dp,
                                                    Mint.copy(alpha = 0.45f)),
                                                modifier = Modifier.clickable {
                                                    tick()
                                                    sendChatMessage(message)
                                                }) {
                                                Text(label, color = ConceptText,
                                                    fontSize = 11.sp,
                                                    modifier = Modifier.padding(
                                                        horizontal = 10.dp,
                                                        vertical = 5.dp))
                                            }
                                        }
                                }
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
                }
                if (busy && (lines.lastOrNull()?.let { !it.fromBud || it.text.isBlank() } == true)) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            BudBlob(36.dp, BudState.Thinking, Mint)
                            Spacer(Modifier.width(6.dp))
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
                conversationUpdated = (0 until arr.length()).associate {
                    val item = arr.getJSONObject(it)
                    item.getString("id") to item.optString("updated_at", "")
                }
                try {
                    val checks = api("/v1/checkins?days=30", null, token, "GET")
                        .optJSONArray("checkins") ?: JSONArray()
                    checkinHistory = (0 until checks.length()).map {
                        val item = checks.getJSONObject(it)
                        item.optString("day") to item.optInt("mood")
                    }.filter { it.first.isNotBlank() && it.second in 1..5 }
                } catch (_: Exception) { /* strip shows honest gaps */ }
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
                    if (error.isNotBlank()) Text(error, color = Color(0xFFD89A8A),
                        fontSize = 12.sp)
                    val todayEpoch = ShowcaseLogic.epochDayOfIso(
                        SimpleDateFormat("yyyy-MM-dd", Locale.US)
                            .format(Date())) ?: 0L
                    MoodDotStrip(
                        ShowcaseLogic.moodStrip(checkinHistory, todayEpoch),
                        Mint)
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ShowcaseLogic.moodFilters.forEach { filter ->
                            FilterChip(
                                selected = historyMoodFilter == filter,
                                onClick = {
                                    historyMoodFilter = filter
                                    voiceStatus = if (filter == "All")
                                        "Showing all conversations."
                                    else "Showing chats from $filter " +
                                        "(by that day's check-in mood)."
                                },
                                label = { Text(filter, fontSize = 11.sp) })
                        }
                    }
                    val visibleConversations = conversations.filter { item ->
                        ShowcaseLogic.moodFilterMatches(
                            historyMoodFilter,
                            ShowcaseLogic.moodOnIsoDay(
                                conversationUpdated[item.first] ?: "",
                                checkinHistory))
                    }
                    if (conversations.isEmpty()) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            BudBlob(72.dp, BudState.Idle, Mint)
                            Text(
                                "No conversations yet. Say hi to your Bud 💬",
                                color = Muted, fontSize = 12.sp)
                        }
                    } else if (visibleConversations.isEmpty()) {
                        Text(
                            "No chats match that mood filter yet. " +
                                "Check in on the Sesh tab to light up " +
                                "your mood dots.",
                            color = Muted, fontSize = 12.sp)
                    }
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val grouped = visibleConversations.groupBy { item ->
                            ShowcaseLogic.historyGroup(
                                conversationUpdated[item.first] ?: "",
                                todayEpoch)
                        }
                        listOf("Today", "Yesterday", "This week", "Earlier")
                            .forEach { group ->
                                val groupItems = grouped[group].orEmpty()
                                if (groupItems.isNotEmpty()) {
                                    item(key = "history-$group") {
                                        Text(group.uppercase(), color = Mint,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold)
                                    }
                                    items(groupItems,
                                        key = { it.first }) { item ->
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
                                        Text("Delete", color = Color(0xFFD89A8A),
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
        }
    }

    // Vibe + persona bottom sheet (tap the vibe chip / Persona chip).
    if (showVibeSheet) {
        ModalBottomSheet(onDismissRequest = { showVibeSheet = false },
            containerColor = SheetColor, contentColor = ConceptText) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Vibe & Bud persona", color = ConceptText, fontSize = 18.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = showcaseFontFamily())
                Text("VIBE DIAL", color = Muted, fontSize = 10.sp,
                    fontWeight = FontWeight.Bold)
                Box(Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center) {
                    VibeDial(
                        vibes = SeshBudLogic.vibes,
                        selectedIndex = vibeIdx,
                        accent = Mint,
                        onSelect = { selectVibe(it) })
                }
                Text("BUD PERSONA", color = Muted, fontSize = 10.sp,
                    fontWeight = FontWeight.Bold)
                PersonaCarousel(
                    selectedId = settings.budPersona.ifBlank {
                        ShowcaseLogic.budPersonaIdForBackend(persona) },
                    accent = Mint,
                    onSelect = { applyBudPersona(it) })
                Text("REPLY LENGTH", color = Muted, fontSize = 10.sp,
                    fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("brief" to "Brief", "balanced" to "Balanced",
                        "detailed" to "Detailed").forEach { (id, label) ->
                        FilterChip(
                            selected = settings.responseLength == id,
                            onClick = {
                                onSettingsChanged(
                                    settings.copy(responseLength = id))
                                voiceStatus = "Reply length: $label."
                            },
                            label = { Text(label) })
                    }
                }
                Text("VOICE SPEED · ${"%.2f".format(settings.voiceSpeed)}x",
                    color = Muted, fontSize = 10.sp,
                    fontWeight = FontWeight.Bold)
                Slider(
                    value = settings.voiceSpeed,
                    onValueChange = {
                        onSettingsChanged(settings.copy(voiceSpeed = it))
                    },
                    valueRange = 0.5f..1.5f)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        speakText("Yo, it's Bud. This is how I'll sound.",
                            "seshbud-test-voice")
                        voiceStatus = "Playing voice test 🔊"
                    }) { Text("▶ Test voice", color = Mint) }
                    OutlinedButton(onClick = {
                        persona = "classic"
                        onSettingsChanged(settings.copy(budPersona = ""))
                        voiceStatus = "Classic Bud on."
                        savePrefs()
                    }) { Text("Classic Bud", color = Mint) }
                }
                if (voiceStatus.isNotBlank()) Text(voiceStatus, color = Mint,
                    fontSize = 12.sp)
                Text("Picking a vibe sets its matching persona; pick a " +
                    "Bud persona to override voice, pitch and reply " +
                    "length. Everything saves instantly.",
                    color = Muted, fontSize = 11.sp)
                Spacer(Modifier.height(14.dp))
            }
        }
    }

    // 2.2.0 onboarding welcome: once, after age gate + sign-in,
    // never blocking either, with a skip.
    if (ShowcaseLogic.shouldShowOnboarding(
            seen = onboardingSeen,
            ageConfirmed = ageConfirmed,
            signedIn = token != null,
            appLocked = isAppLocked)) {
        OnboardingOverlay(
            accent = Mint,
            displayName = displayName,
            onDone = {
                finishOnboarding("Welcome to the new SeshBud 🌿 " +
                    "Spin the Vibe Dial to set your vibe.")
            },
            onSkip = {
                finishOnboarding("No worries — the Vibe Dial and " +
                    "themes are waiting on Home and in Settings.")
            })
    }

    // 2.2.0 voice mode: pulsing organic rings + live transcript.
    if (voiceModeActive && token != null && !isAppLocked) {
        VoiceOverlay(
            state = when {
                listening -> BudState.Listening
                speaking -> BudState.Speaking
                busy -> BudState.Thinking
                else -> BudState.Idle
            },
            transcript = partialTranscript.ifBlank { draft },
            status = voiceStatus,
            accent = Mint,
            speakReplies = speakReplies,
            onStop = { stopVoiceSession("Voice stopped.") },
            onToggleMute = {
                speakReplies = !speakReplies
                if (!speakReplies) { tts?.stop(); speaking = false }
                voiceStatus = if (speakReplies) "Spoken replies on 🔊"
                    else "Spoken replies muted 🔇"
                savePrefs()
            },
            canUseText = !listening && !speaking && draft.isNotBlank(),
            onUseText = {
                voiceModeActive = false
                continuousVoice = false
                voiceStatus = "Voice captured. Hit Send when ready."
            })
    }

}
