package com.seshbud.ai

import android.os.Bundle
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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import java.util.Locale
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import java.text.SimpleDateFormat
import java.util.Date
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.background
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

private val Night = Color(0xFF101713)
private val Panel = Color(0xFF19241E)
private val MintBase = Color(0xFF8BF0B0)
private val accentState = mutableStateOf(MintBase)
private val Mint: Color get() = accentState.value
private val Themes = linkedMapOf(
    "Mint" to Color(0xFF8BF0B0),
    "Purple Haze" to Color(0xFFC4A6FF),
    "Sunset" to Color(0xFFFFB27A)
)
private val Muted = Color(0xFF9EAEA4)
private val http = OkHttpClient.Builder().callTimeout(150, TimeUnit.SECONDS).build()
private val jsonType = "application/json; charset=utf-8".toMediaType()

/**
 * Session-token storage backed directly by the Android Keystore
 * (AES-256-GCM, key never leaves the keystore). Replaces the deprecated
 * androidx.security EncryptedSharedPreferences alpha. Existing installs
 * sign in once more after upgrading; the old encrypted prefs are abandoned.
 */
private object SecureTokenStore {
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

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val activity = this
        setContent { SeshBudTheme { SeshBudApp(SecureTokenStore.get(activity), { token ->
            SecureTokenStore.put(activity, token)
        }, { SecureTokenStore.put(activity, null) }) } }
    }
}

@Composable
private fun SeshBudTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = darkColorScheme(background = Night, surface = Panel, primary = Mint,
        onBackground = Color(0xFFEAF4ED), onSurface = Color(0xFFEAF4ED), secondary = Color(0xFFB9A0FF)), content = content)
}

private fun nowTime(): String = SimpleDateFormat("HH:mm", Locale.US).format(Date())

private data class ChatLine(
    val text: String,
    val fromBud: Boolean,
    val time: String = nowTime(),
    val note: String = ""
)

private data class StrainLog(val id: String, val strain: String, val effects: String, val rating: Int, val notes: String)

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

/** Strip markdown syntax the model emits so bubbles read as plain text. */
private fun cleanMarkdown(raw: String): String =
    raw.lines()
        .filterNot { it.trim().matches(Regex("\\|?[\\s:|-]+\\|?")) && it.contains("-") }
        .joinToString("\n") { line ->
            line.trim()
                .removePrefix("|").removeSuffix("|")
                .replace(" | ", ": ")
                .replace("**", "")
                .replace("__", "")
                .replace(Regex("^#{1,6}\\s+"), "")
        }
        .trim()
private data class GalleryImage(val name: String, val file: File, val remoteId: String? = null)
private fun apiUrl(path: String) = SeshBudLogic.buildApiUrl(BuildConfig.SESHBUD_API_BASE_URL, path)

private suspend fun api(path: String, body: JSONObject?, token: String? = null, method: String = "POST"): JSONObject =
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
            if (!response.isSuccessful) throw IllegalStateException(
                try { JSONObject(text).optString("error", "Request failed (${response.code})") }
                catch (_: Exception) { "Request failed (${response.code})" })
            if (text.isBlank()) JSONObject() else JSONObject(text)
        }
    }

/** POST /v1/chat/stream; onDelta fires per token chunk. Returns learned facts. */
private suspend fun streamChat(
    body: JSONObject, token: String?, onDelta: (String) -> Unit
): List<String> = withContext(Dispatchers.IO) {
    val builder = Request.Builder().url(apiUrl("/v1/chat/stream"))
        .addHeader("Accept", "text/event-stream")
        .post(body.toString().toRequestBody(jsonType))
    if (token != null) builder.addHeader("Authorization", "Bearer $token")
    http.newCall(builder.build()).execute().use { response ->
        if (!response.isSuccessful) {
            val text = response.body?.string().orEmpty()
            throw IllegalStateException(
                try { JSONObject(text).optString("error", "Request failed (${response.code})") }
                catch (_: Exception) { "Request failed (${response.code})" })
        }
        val source = response.body?.source() ?: throw IllegalStateException("Empty stream")
        var learned = listOf<String>()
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
            if (obj.optBoolean("done")) {
                sawDone = true
                val arr = obj.optJSONArray("learned") ?: JSONArray()
                learned = (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
            }
        }
        if (!sawDone) throw IllegalStateException("Stream ended early")
        learned
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SeshBudApp(initialToken: String?, saveToken: (String) -> Unit, clearToken: () -> Unit) {
    var token by remember { mutableStateOf(initialToken) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var register by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf("") }
    var attachedImageBase64 by remember { mutableStateOf<String?>(null) }
    var attachedImageMime by remember { mutableStateOf("image/jpeg") }
    var generatedImage by remember { mutableStateOf<Bitmap?>(null) }
    var imagePrompt by remember { mutableStateOf("") }
    var showImageStudio by remember { mutableStateOf(false) }
    var showGallery by remember { mutableStateOf(false) }
    var galleryImages by remember { mutableStateOf(listOf<GalleryImage>()) }
    var selectedGalleryImage by remember { mutableStateOf<Bitmap?>(null) }
    var imageEditPrompt by remember { mutableStateOf("") }
    var persona by remember { mutableStateOf("classic") }
    var showMemories by remember { mutableStateOf(false) }
    var showJournal by remember { mutableStateOf(false) }
    var strains by remember { mutableStateOf(listOf<StrainLog>()) }
    var strainName by remember { mutableStateOf("") }
    var strainEffects by remember { mutableStateOf("") }
    var strainNotes by remember { mutableStateOf("") }
    var strainRating by remember { mutableStateOf(5) }
    var autoMemory by remember { mutableStateOf(true) }
    var deepAnswers by remember { mutableStateOf(false) }
    var themeName by remember { mutableStateOf("Mint") }
    var showHistory by remember { mutableStateOf(false) }
    var historySearch by remember { mutableStateOf("") }
    var showProfile by remember { mutableStateOf(false) }
    var showPrivacy by remember { mutableStateOf(false) }
    var displayName by remember { mutableStateOf("") }
    var currentPassword by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var deletePassword by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf(false) }
    var speakReplies by remember { mutableStateOf(true) }
    var voiceStyle by remember { mutableStateOf("Warm") }
    var listening by remember { mutableStateOf(false) }
    var continuousVoice by remember { mutableStateOf(false) }
    var speechRecognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }
    var voiceStatus by remember { mutableStateOf("") }
    val context = LocalContext.current
    var ageConfirmed by remember {
        mutableStateOf(context.getSharedPreferences("seshbud_prefs", Context.MODE_PRIVATE)
            .getBoolean("age_confirmed_21", false))
    }
    var ageDeclined by remember { mutableStateOf(false) }
    var tts by remember { mutableStateOf<TextToSpeech?>(null) }
    DisposableEffect(context) {
        var engine: TextToSpeech? = null
        engine = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) engine?.language = Locale.US
        }
        tts = engine
        onDispose { engine?.stop(); engine?.shutdown(); tts = null }
    }
    // Declared before the permission launcher so its callback can call it;
    // a local fun declared later is not visible inside the launcher lambda.
    lateinit var startListening: () -> Unit
    val speechPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            voiceStatus = "Microphone ready."
            if (continuousVoice) startListening()
        }
        else voiceStatus = "Microphone permission was not granted."
    }
    startListening = startListening@{
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            speechPermission.launch(Manifest.permission.RECORD_AUDIO)
            return@startListening
        }
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            voiceStatus = "Speech recognition is unavailable on this device."
            return@startListening
        }
        try {
            val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
            speechRecognizer = recognizer
            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) { listening = true; voiceStatus = "Listening…" }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() { listening = false; voiceStatus = "Processing your words…" }
                override fun onError(error: Int) {
                    listening = false; recognizer.destroy(); speechRecognizer = null
                    if (continuousVoice && error != SpeechRecognizer.ERROR_CLIENT) {
                        voiceStatus = "Listening again…"
                        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ startListening() }, 700)
                    } else voiceStatus = "Didn't catch that. Try again."
                }
                override fun onResults(results: Bundle?) {
                    listening = false
                    val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (!spoken.isNullOrBlank()) draft = (draft + " " + spoken).trim()
                    voiceStatus = if (spoken.isNullOrBlank()) "No speech detected." else if (continuousVoice) "Captured. Keep talking or tap Voice to stop." else "Voice captured. Hit Send when ready."
                    recognizer.destroy(); speechRecognizer = null
                    if (continuousVoice) {
                        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ startListening() }, 350)
                    }
                }
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            recognizer.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            })
        } catch (_: Exception) { listening = false; voiceStatus = "Could not start voice input." }
    }
    DisposableEffect(Unit) {
        onDispose {
            speechRecognizer?.cancel()
            speechRecognizer?.destroy()
            speechRecognizer = null
        }
    }
    var conversationId by remember { mutableStateOf<String?>(null) }
    var conversations by remember { mutableStateOf(listOf<Pair<String,String>>()) }
    var memoryDraft by remember { mutableStateOf("") }
    var memories by remember { mutableStateOf(listOf<Pair<String,String>>()) }
    var lines by remember { mutableStateOf(listOf(ChatLine("Yo. I'm SeshBud. Fresh brain, fresh start. What's good?", true))) }
    val scope = rememberCoroutineScope()
    // Personality + voice choices persist: persona/voice-replies on the server
    // profile, voice style on-device. Loaded at startup so SeshBud comes back
    // as the same Bud every session.
    fun savePrefs() {
        val current = token ?: return
        scope.launch {
            try {
                api("/v1/me", JSONObject().put("preferredPersona", persona)
                    .put("voiceReplies", speakReplies), current, "PATCH")
            } catch (_: Exception) { /* local state still applies this session */ }
        }
    }
    LaunchedEffect(token) {
        val prefs = context.getSharedPreferences("seshbud_prefs", Context.MODE_PRIVATE)
        voiceStyle = prefs.getString("voice_style", "Warm") ?: "Warm"
        themeName = prefs.getString("theme", "Mint") ?: "Mint"
        accentState.value = Themes[themeName] ?: MintBase
        val current = token ?: return@LaunchedEffect
        try {
            val user = api("/v1/me", null, current, "GET").optJSONObject("user")
            if (user != null) {
                displayName = user.optString("display_name", "")
                persona = user.optString("preferred_persona", persona)
                speakReplies = user.optBoolean("voice_replies", speakReplies)
                autoMemory = user.optBoolean("auto_memory", autoMemory)
                deepAnswers = user.optBoolean("deep_answers", deepAnswers)
            }
        } catch (_: Exception) { /* defaults stand until the API answers */ }
    }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            try {
                val raw = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw IllegalStateException("Couldn't read that image.")
                val decoded = BitmapFactory.decodeByteArray(raw, 0, raw.size)
                    ?: throw IllegalStateException("That image format couldn't be opened.")
                val ratio = minOf(1.0, 1280.0 / maxOf(decoded.width, decoded.height))
                val resized = if (ratio < 1.0) Bitmap.createScaledBitmap(
                    decoded, (decoded.width * ratio).toInt(), (decoded.height * ratio).toInt(), true
                ) else decoded
                val output = java.io.ByteArrayOutputStream()
                resized.compress(Bitmap.CompressFormat.JPEG, 82, output)
                attachedImageBase64 = Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP)
                attachedImageMime = "image/jpeg"
                if (resized !== decoded) resized.recycle()
                if (decoded !== resized) decoded.recycle()
                voiceStatus = "Image attached. Ask SeshBud about it."
            } catch (e: Exception) { error = e.message ?: "Couldn't attach image" }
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

    if (!ageConfirmed) {
        Scaffold(containerColor = Night) { pad ->
            Column(Modifier.fillMaxSize().padding(pad).padding(24.dp), verticalArrangement = Arrangement.Center) {
                Text("SeshBud AI", color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.Black)
                Text("ADULTS ONLY", color = Mint, fontSize = 10.sp, letterSpacing = 1.5.sp)
                Spacer(Modifier.height(28.dp))
                Text("You must be 21 or older to use SeshBud AI.", color = Color.White,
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
                    colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = Night)) {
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
        Scaffold(containerColor = Night) { pad ->
            Column(Modifier.fillMaxSize().padding(pad).padding(24.dp), verticalArrangement = Arrangement.Center) {
                Text("SeshBud AI", color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.Black)
                Text("YOUR POCKET-SIZED AI SIDEKICK", color = Mint, fontSize = 10.sp, letterSpacing = 1.5.sp)
                Spacer(Modifier.height(28.dp))
                Text(if (register) "Create your account" else "Welcome back", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(12.dp))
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
                            token = result.getString("token"); saveToken(token!!)
                        } catch (e: Exception) { error = e.message ?: "Couldn't connect to SeshBud" }
                        busy = false
                    }
                }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = Night)) {
                    Text(if (busy) "Connecting…" else if (register) "Create account" else "Sign in")
                }
                TextButton(onClick = { register = !register; error = "" }) {
                    Text(if (register) "Already have an account? Sign in" else "New here? Create an account", color = Mint)
                }
                Text("Your account and saved memories are private to your account. Use a deployed HTTPS API.", color = Muted, fontSize = 11.sp)
            }
        }
        return
    }

    if (showGallery) {
        LaunchedEffect(showGallery) {
            val directory = File(context.filesDir, "seshbud_gallery")
            val local = directory.listFiles()?.filter { it.isFile && it.extension.lowercase() in listOf("jpg","jpeg","png") }
                ?.sortedByDescending { it.lastModified() }?.map { GalleryImage(it.name, it) } ?: emptyList()
            galleryImages = local
            try {
                val remote = api("/v1/gallery", null, token, "GET").optJSONArray("images") ?: JSONArray()
                val cloud = (0 until remote.length()).map { index ->
                    val item = remote.getJSONObject(index)
                    GalleryImage("☁ " + item.optString("file_name"), File(context.cacheDir, "cloud_${item.getString("id")}.jpg"), item.getString("id"))
                }
                val cloudNames = cloud.map { it.name.removePrefix("☁ ") }.toSet()
                galleryImages = local.filterNot { it.name in cloudNames } + cloud
            } catch (_: Exception) { voiceStatus = "Cloud gallery unavailable. Showing device images." }
        }
        Scaffold(containerColor = Night, topBar = {
            TopAppBar(title = { Text("Your Image Gallery", color = Color.White) },
                navigationIcon = { TextButton(onClick = { showGallery = false }) { Text("Back", color = Mint) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Night))
        }) { pad ->
            Column(Modifier.fillMaxSize().padding(pad).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("DEVICE + CLOUD GALLERY", color = Mint, fontSize = 10.sp, fontWeight = FontWeight.Bold)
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
                                GalleryImage("☁ " + item.optString("file_name"), File(context.cacheDir, "cloud_${item.getString("id")}.jpg"), item.getString("id"))
                            }
                            val cloudNames = cloud.map { it.name.removePrefix("☁ ") }.toSet()
                            val locals = local.filterNot { it.name in cloudNames }.map { GalleryImage(it.name, it) }
                            galleryImages = locals + cloud
                        } catch (e: Exception) { error = e.message ?: "Cloud sync failed" }
                        busy = false
                    }
                }, enabled = !busy, colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = Night)) {
                    Text(if (busy) "Syncing…" else "Sync device images to cloud")
                }
                if (galleryImages.isEmpty()) Text("Your gallery is empty. Create an image in Image Studio to get started.", color = Muted)
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(galleryImages) { item ->
                        Surface(color = Panel, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(item.name, color = Color.White, modifier = Modifier.weight(1f), fontSize = 12.sp)
                                TextButton(onClick = {
                                    if (item.remoteId == null) {
                                        selectedGalleryImage = BitmapFactory.decodeFile(item.file.absolutePath)
                                        showGallery = false
                                        showImageStudio = true
                                    } else {
                                        busy = true
                                        scope.launch {
                                            try {
                                                val remote = api("/v1/gallery/${item.remoteId}", null, token, "GET")
                                                val bytes = Base64.decode(remote.getString("imageBase64"), Base64.DEFAULT)
                                                selectedGalleryImage = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                                                showGallery = false; showImageStudio = true
                                            } catch (e: Exception) { error = e.message ?: "Cloud image download failed" }
                                            busy = false
                                        }
                                    }
                                }) { Text("Open", color = Mint) }
                                TextButton(onClick = {
                                    scope.launch {
                                        try {
                                            if (item.remoteId != null) api("/v1/gallery/${item.remoteId}", null, token, "DELETE")
                                            else item.file.delete()
                                            galleryImages = galleryImages.filterNot { it == item }
                                        } catch (e: Exception) { error = e.message ?: "Image delete failed" }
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

    if (showImageStudio) {
        Scaffold(containerColor = Night, topBar = {
            TopAppBar(title = { Text("SeshBud Image Studio", color = Color.White) },
                navigationIcon = { TextButton(onClick = { showImageStudio = false; selectedGalleryImage = null }) { Text("Back", color = Mint) } },
                actions = { TextButton(onClick = { showGallery = true; showImageStudio = false }) { Text("Gallery", color = Mint) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Night))
        }) { pad ->
            Column(Modifier.fillMaxSize().padding(pad).padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("CREATE SOMETHING ORIGINAL", color = Mint, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                OutlinedTextField(imagePrompt, { imagePrompt = it }, Modifier.fillMaxWidth(),
                    label = { Text("Describe the image you want") }, minLines = 2)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        busy = true; error = ""; generatedImage = null
                        scope.launch {
                            try {
                                val result = api("/v1/images/generate", JSONObject().put("prompt", imagePrompt), token)
                                val bytes = Base64.decode(result.getString("imageBase64"), Base64.DEFAULT)
                                generatedImage = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                                    ?: throw IllegalStateException("The generated image could not be decoded.")
                                saveImageToGallery(generatedImage!!)
                                selectedGalleryImage = null
                            } catch (e: Exception) { error = e.message ?: "Image generation failed" }
                            busy = false
                        }
                    }, enabled = !busy && imagePrompt.trim().length >= 3,
                        colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = Night)) {
                        Text(if (busy) "Creating…" else "Generate")
                    }
                    OutlinedButton(onClick = { showGallery = true; showImageStudio = false }) { Text("My gallery") }
                }
                val preview = selectedGalleryImage ?: generatedImage
                preview?.let { bitmap ->
                    Image(bitmap.asImageBitmap(), contentDescription = "Image preview",
                        modifier = Modifier.fillMaxWidth().weight(1f))
                    Text("EDIT THIS IMAGE", color = Mint, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    OutlinedTextField(imageEditPrompt, { imageEditPrompt = it }, Modifier.fillMaxWidth(),
                        label = { Text("What should change?") }, minLines = 2)
                    Button(onClick = {
                        busy = true; error = ""
                        scope.launch {
                            try {
                                val result = api("/v1/images/edit", JSONObject()
                                    .put("prompt", imageEditPrompt)
                                    .put("imageData", bitmapToBase64(bitmap))
                                    .put("imageMime", "image/jpeg"), token)
                                val bytes = Base64.decode(result.getString("imageBase64"), Base64.DEFAULT)
                                val edited = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                                    ?: throw IllegalStateException("The edited image could not be decoded.")
                                generatedImage = edited
                                selectedGalleryImage = null
                                saveImageToGallery(edited)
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
                Text("Images are saved privately in this app on this device. Image generation and editing require OPENAI_API_KEY on your backend.",
                    color = Muted, fontSize = 11.sp)
            }
        }
        return
    }

    if (showHistory) {
        LaunchedEffect(token, historySearch) {
            kotlinx.coroutines.delay(250)
            try {
                val result = api("/v1/conversations" + if (historySearch.isBlank()) "" else "?q=" + java.net.URLEncoder.encode(historySearch, "UTF-8"), null, token, "GET")
                val arr = result.optJSONArray("conversations") ?: JSONArray()
                conversations = (0 until arr.length()).map {
                    val item = arr.getJSONObject(it)
                    item.getString("id") to item.optString("title", "Conversation")
                }
            } catch (e: Exception) { error = e.message ?: "Couldn't load conversations" }
        }
        Scaffold(containerColor = Night, topBar = {
            TopAppBar(title = { Text("Conversation History", color = Color.White) },
                navigationIcon = { TextButton(onClick = { showHistory = false }) { Text("Back", color = Mint) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Night))
        }) { pad ->
            Column(Modifier.fillMaxSize().padding(pad).padding(18.dp)) {
                OutlinedTextField(historySearch, { historySearch = it }, Modifier.fillMaxWidth(),
                    label = { Text("Search chats and messages") }, singleLine = true)
                Button(onClick = {
                    conversationId = null
                    lines = listOf(ChatLine("Fresh page. What's on your mind?", true))
                    showHistory = false
                }, colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = Night)) { Text("New conversation") }
                if (error.isNotBlank()) Text(error, color = Color(0xFFFF9C9C))
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(conversations) { item ->
                        Surface(color = Panel, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(item.second, color = Color.White, modifier = Modifier.weight(1f))
                                TextButton(onClick = {
                                    busy = true
                                    scope.launch {
                                        try {
                                            val r = api("/v1/conversations/${item.first}/messages", null, token, "GET")
                                            val a = r.optJSONArray("messages") ?: JSONArray()
                                            lines = (0 until a.length()).map { idx ->
                                                val m = a.getJSONObject(idx)
                                                ChatLine(m.optString("content"), m.optString("role") == "assistant")
                                            }
                                            conversationId = item.first
                                            showHistory = false
                                        } catch (e: Exception) { error = e.message ?: "Couldn't open conversation" }
                                        busy = false
                                    }
                                }) { Text("Open", color = Mint) }
                                TextButton(onClick = {
                                    scope.launch {
                                        try {
                                            api("/v1/conversations/${item.first}", null, token, "DELETE")
                                            conversations = conversations.filterNot { it.first == item.first }
                                            if (conversationId == item.first) conversationId = null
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

    if (showProfile) {
        LaunchedEffect(token) {
            try {
                val result = api("/v1/me", null, token, "GET")
                val user = result.optJSONObject("user")
                displayName = user?.optString("display_name", "").orEmpty()
                persona = user?.optString("preferred_persona", persona) ?: persona
                speakReplies = user?.optBoolean("voice_replies", speakReplies) ?: speakReplies
                autoMemory = user?.optBoolean("auto_memory", autoMemory) ?: autoMemory
                deepAnswers = user?.optBoolean("deep_answers", deepAnswers) ?: deepAnswers
            } catch (e: Exception) { error = e.message ?: "Couldn't load profile" }
        }
        Scaffold(containerColor = Night, topBar = {
            TopAppBar(title = { Text("Your Profile", color = Color.White) },
                navigationIcon = { TextButton(onClick = { showProfile = false }) { Text("Back", color = Mint) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Night))
        }) { pad ->
            Column(Modifier.fillMaxSize().padding(pad).padding(20.dp)) {
                Text("MAKE YOUR BUD YOURS", color = Mint, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(displayName, { displayName = it }, Modifier.fillMaxWidth(), label = { Text("Display name") }, singleLine = true)
                Spacer(Modifier.height(10.dp))
                Text("Default personality", color = Muted)
                listOf("classic","comedian","chill","coach").forEach { choice ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = persona == choice, onClick = { persona = choice })
                        Text(choice.replaceFirstChar { it.uppercase() }, color = Color.White)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Spoken replies", color = Color.White, modifier = Modifier.weight(1f))
                    Switch(checked = speakReplies, onCheckedChange = { speakReplies = it })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Auto-memory", color = Color.White)
                        Text("SeshBud learns preferences from chat. Review or delete them in Memory.",
                            color = Muted, fontSize = 11.sp)
                    }
                    Switch(checked = autoMemory, onCheckedChange = { autoMemory = it })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Deep answers", color = Color.White)
                        Text("Bigger brain, slower replies.", color = Muted, fontSize = 11.sp)
                    }
                    Switch(checked = deepAnswers, onCheckedChange = { deepAnswers = it })
                }
                Spacer(Modifier.height(8.dp))
                Text("Theme", color = Muted)
                Themes.forEach { (name, color) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = themeName == name, onClick = {
                            themeName = name
                            accentState.value = color
                            context.getSharedPreferences("seshbud_prefs", Context.MODE_PRIVATE)
                                .edit().putString("theme", name).apply()
                        })
                        Box(Modifier.size(16.dp).background(color, CircleShape))
                        Spacer(Modifier.width(8.dp))
                        Text(name, color = Color.White)
                    }
                }
                Button(onClick = {
                    busy = true
                    scope.launch {
                        try {
                            api("/v1/me", JSONObject().put("displayName", displayName)
                                .put("preferredPersona", persona).put("voiceReplies", speakReplies)
                                .put("autoMemory", autoMemory).put("deepAnswers", deepAnswers), token, "PATCH")
                            voiceStatus = "Profile saved."
                            showProfile = false
                        } catch (e: Exception) { error = e.message ?: "Profile save failed" }
                        busy = false
                    }
                }, enabled = !busy, colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = Night)) { Text("Save profile") }
                Spacer(Modifier.height(22.dp))
                Divider(color = Muted.copy(alpha = 0.25f))
                Spacer(Modifier.height(14.dp))
                Text("CHANGE PASSWORD", color = Mint, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                OutlinedTextField(currentPassword, { currentPassword = it }, Modifier.fillMaxWidth(),
                    label = { Text("Current password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                OutlinedTextField(newPassword, { newPassword = it }, Modifier.fillMaxWidth(),
                    label = { Text("New password, 10+ characters") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                Button(onClick = {
                    busy = true
                    scope.launch {
                        try {
                            val result = api("/v1/me/password", JSONObject().put("currentPassword", currentPassword)
                                .put("newPassword", newPassword), token, "PATCH")
                            val freshToken = result.optString("token")
                            if (freshToken.isNotBlank()) { saveToken(freshToken); token = freshToken }
                            currentPassword = ""; newPassword = ""; error = "Password updated. Other sessions signed out."
                        } catch (e: Exception) { error = e.message ?: "Password update failed" }
                        busy = false
                    }
                }, enabled = !busy && currentPassword.isNotBlank() && newPassword.length >= 10,
                    colors = ButtonDefaults.buttonColors(containerColor = Panel, contentColor = Mint)) { Text("Update password") }
                Spacer(Modifier.height(22.dp))
                Divider(color = Muted.copy(alpha = 0.25f))
                Spacer(Modifier.height(14.dp))
                Text("PRIVACY & TERMS", color = Mint, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Text("Your conversations and saved memories are private to your account. " +
                    "Auto-memory learns preferences from chat (switch it off above); you can review, " +
                    "delete memories, or delete your whole account at any time.",
                    color = Muted, fontSize = 12.sp)
                OutlinedButton(onClick = { showPrivacy = true }, enabled = !busy,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Mint)) {
                    Text("Read privacy summary")
                }
                if (showPrivacy) {
                    AlertDialog(
                        onDismissRequest = { showPrivacy = false },
                        title = { Text("Privacy & Terms") },
                        text = {
                            Column(Modifier.verticalScroll(rememberScrollState())) {
                                Text("SeshBud AI is for adults 21 and older.\n\n" +
                                    "What we store: your email, a hashed password, profile preferences, " +
                                    "conversations you have with SeshBud, memories you explicitly save, and " +
                                    "images you choose to sync to the cloud gallery.\n\n" +
                                    "What we never do: sell your data or ship AI provider keys in the app. " +
                                    "Auto-memory (on unless you switch it off in Profile) saves durable " +
                                    "preferences from your messages; every saved memory is visible and " +
                                    "deletable in the Memory screen.\n\n" +
                                    "AI replies are generated by third-party models through our server and may " +
                                    "be wrong. SeshBud is not a medical, legal, or financial professional. " +
                                    "Never drive impaired.\n\n" +
                                    "You can delete individual memories, all memories, cloud images, or your " +
                                    "entire account from this profile screen. Account deletion removes your " +
                                    "conversations and memories and queues cloud images for permanent deletion.")
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = { showPrivacy = false }) { Text("Close") }
                        }
                    )
                }
                Spacer(Modifier.height(22.dp))
                Divider(color = Color(0xFF704747))
                Spacer(Modifier.height(12.dp))
                Text("DELETE ACCOUNT", color = Color(0xFFFF9C9C), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Text("Permanently deletes your account, conversations, and saved memories. This cannot be undone.",
                    color = Muted, fontSize = 12.sp)
                OutlinedButton(onClick = { confirmDelete = true }, enabled = !busy,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFFF9C9C))) { Text("Delete my account") }
                if (confirmDelete) {
                    AlertDialog(
                        onDismissRequest = { confirmDelete = false; deletePassword = "" },
                        title = { Text("Permanently delete account?") },
                        text = {
                            Column {
                                Text("This permanently erases your account, chat history, and saved memories.")
                                Spacer(Modifier.height(10.dp))
                                OutlinedTextField(deletePassword, { deletePassword = it },
                                    label = { Text("Enter your password to confirm") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                busy = true
                                scope.launch {
                                    try {
                                        api("/v1/me", JSONObject().put("password", deletePassword), token, "DELETE")
                                        clearToken(); token = null; confirmDelete = false
                                    } catch (e: Exception) { error = e.message ?: "Account deletion failed" }
                                    busy = false
                                }
                            }, enabled = !busy && deletePassword.isNotBlank()) { Text("Delete permanently", color = Color(0xFFFF7777)) }
                        },
                        dismissButton = { TextButton(onClick = { confirmDelete = false; deletePassword = "" }) { Text("Cancel") } }
                    )
                }
                if (error.isNotBlank()) Text(error, color = Color(0xFFFF9C9C))
            }
        }
        return
    }

    if (showMemories) {
        LaunchedEffect(token) {
            try {
                val result = api("/v1/memories", null, token, "GET")
                val arr = result.optJSONArray("memories") ?: JSONArray()
                memories = (0 until arr.length()).map { val m = arr.getJSONObject(it); m.optString("id") to m.optString("content") }
            } catch (e: Exception) { error = e.message ?: "Couldn't load memories" }
        }
        Scaffold(containerColor = Night, topBar = {
            TopAppBar(title = { Text("Your Bud's Memory", color = Color.White) },
                navigationIcon = { TextButton(onClick = { showMemories = false }) { Text("Back", color = Mint) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Night))
        }) { pad ->
            Column(Modifier.fillMaxSize().padding(pad).padding(18.dp)) {
                Text("Only save details you want SeshBud to use. You can delete them anytime.", color = Muted, fontSize = 12.sp)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(memoryDraft, { memoryDraft = it }, Modifier.fillMaxWidth(), label = { Text("Add a memory") })
                Button(enabled = memoryDraft.isNotBlank() && !busy, onClick = {
                    busy = true
                    scope.launch {
                        try {
                            api("/v1/memories", JSONObject().put("content", memoryDraft).put("category", "other"), token)
                            memoryDraft = ""
                            val r = api("/v1/memories", null, token, "GET")
                            val a = r.optJSONArray("memories") ?: JSONArray()
                            memories = (0 until a.length()).map { val m = a.getJSONObject(it); m.optString("id") to m.optString("content") }
                        } catch (e: Exception) { error = e.message ?: "Save failed" }
                        busy = false
                    }
                }, colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = Night)) { Text("Save memory") }
                TextButton(onClick = {
                    busy = true
                    scope.launch { try { api("/v1/memories", null, token, "DELETE"); memories = emptyList() }
                        catch (e: Exception) { error = e.message ?: "Delete failed" }; busy = false }
                }) { Text("Delete all memories", color = Color(0xFFFF9C9C)) }
                if (error.isNotBlank()) Text(error, color = Color(0xFFFF9C9C))
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(memories) { memory -> Surface(color = Panel, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(memory.second, Modifier.weight(1f), color = Color.White)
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
        LaunchedEffect(token) {
            try {
                val arr = api("/v1/strains", null, token, "GET").optJSONArray("strains") ?: JSONArray()
                strains = (0 until arr.length()).map { val s = arr.getJSONObject(it)
                    StrainLog(s.optString("id"), s.optString("strain"), s.optString("effects"),
                        s.optInt("rating", 0), s.optString("notes")) }
            } catch (e: Exception) { error = e.message ?: "Couldn't load journal" }
        }
        Scaffold(containerColor = Night, topBar = {
            TopAppBar(title = { Text("Strain Journal", color = Color.White) },
                navigationIcon = { TextButton(onClick = { showJournal = false }) { Text("Back", color = Mint) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Night))
        }) { pad ->
            Column(Modifier.fillMaxSize().padding(pad).padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Log what you tried — SeshBud uses your journal when recommending strains.",
                    color = Muted, fontSize = 12.sp)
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
                Button(enabled = strainName.isNotBlank() && !busy, onClick = {
                    busy = true
                    scope.launch {
                        try {
                            api("/v1/strains", JSONObject().put("strain", strainName.trim())
                                .put("effects", strainEffects.trim()).put("rating", strainRating)
                                .put("notes", strainNotes.trim()), token)
                            strainName = ""; strainEffects = ""; strainNotes = ""; strainRating = 5
                            val arr = api("/v1/strains", null, token, "GET").optJSONArray("strains") ?: JSONArray()
                            strains = (0 until arr.length()).map { val s = arr.getJSONObject(it)
                                StrainLog(s.optString("id"), s.optString("strain"), s.optString("effects"),
                                    s.optInt("rating", 0), s.optString("notes")) }
                        } catch (e: Exception) { error = e.message ?: "Save failed" }
                        busy = false
                    }
                }, colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = Night)) { Text("Log strain") }
                if (error.isNotBlank()) Text(error, color = Color(0xFFFF9C9C))
                if (strains.isEmpty()) Text("Nothing logged yet. Your first entry teaches SeshBud your taste.", color = Muted)
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(strains) { log ->
                        Surface(color = Panel, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(log.strain, color = Color.White, fontWeight = FontWeight.Bold)
                                    Text("★".repeat(log.rating) + "☆".repeat(5 - log.rating), color = Mint, fontSize = 13.sp)
                                    if (log.effects.isNotBlank()) Text(log.effects, color = Muted, fontSize = 12.sp)
                                    if (log.notes.isNotBlank()) Text(log.notes, color = Muted, fontSize = 12.sp)
                                }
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

    Scaffold(containerColor = Night, bottomBar = {
        Row(Modifier.fillMaxWidth().background(Panel).navigationBarsPadding().imePadding().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(draft, { draft = it }, Modifier.weight(1f), placeholder = { Text("Talk to your Bud…", color = Muted) },
                shape = RoundedCornerShape(24.dp), colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Mint, unfocusedBorderColor = Color(0xFF34443A)))
            Spacer(Modifier.width(4.dp))
            IconButton(onClick = {
                if (continuousVoice || listening) {
                    continuousVoice = false
                    listening = false
                    speechRecognizer?.cancel()
                    speechRecognizer?.destroy()
                    speechRecognizer = null
                    voiceStatus = "Voice capture stopped."
                } else {
                    continuousVoice = true
                    startListening()
                }
            }, enabled = !busy) {
                Text(if (continuousVoice || listening) "■" else "🎙",
                    color = if (continuousVoice || listening) Color(0xFFFF9C9C) else Mint)
            }
            Spacer(Modifier.width(2.dp))
            IconButton(onClick = { imagePicker.launch("image/*") }, enabled = !busy) {
                Text("＋", color = Mint, fontSize = 24.sp)
            }
            Button(enabled = (draft.isNotBlank() || attachedImageBase64 != null) && !busy, onClick = {
                val msg = draft.trim().ifBlank { "Please describe this image." }
                val imagePayload = attachedImageBase64
                val imageMimePayload = attachedImageMime
                draft = ""; attachedImageBase64 = null
                lines = lines + ChatLine(if (imagePayload != null) "📷 $msg" else msg, false); busy = true; error = ""
                scope.launch {
                    try {
                        if (imagePayload == null && msg.lowercase().startsWith("remember ")) {
                            val fact = msg.substring(9).trim().removePrefix("that ").trim()
                            if (fact.isNotBlank()) {
                                api("/v1/memories", JSONObject().put("content", fact)
                                    .put("category", "preference"), token)
                                lines = lines + ChatLine("Locked in. I'll remember: $fact", true)
                                busy = false
                                return@launch
                            }
                        }
                        val history = JSONArray()
                        lines.takeLast(20).forEach { history.put(JSONObject().put("role", if (it.fromBud) "assistant" else "user").put("content", it.text)) }
                        if (conversationId == null) {
                            val created = api("/v1/conversations", JSONObject().put("title", msg.take(80)), token)
                            conversationId = created.getJSONObject("conversation").getString("id")
                        }
                        val chatBody = JSONObject().put("persona", persona)
                            .put("conversationId", conversationId).put("messages", history)
                        if (imagePayload != null) {
                            chatBody.put("imageData", imagePayload).put("imageMime", imageMimePayload)
                        }
                        var replyText: String
                        var learned = listOf<String>()
                        if (imagePayload != null) {
                            val result = api("/v1/chat", chatBody, token)
                            replyText = result.optString("reply", "My brain returned an empty snack wrapper. Try again.")
                            lines = lines + ChatLine(replyText, true)
                        } else {
                            // Stream tokens into a placeholder bubble live; if the
                            // stream dies before any text, fall back to /v1/chat.
                            lines = lines + ChatLine("", true)
                            val streamed = StringBuilder()
                            try {
                                learned = streamChat(chatBody, token) { delta ->
                                    streamed.append(delta)
                                    lines = lines.dropLast(1) + ChatLine(streamed.toString(), true)
                                }
                                replyText = streamed.toString()
                                    .ifBlank { "My brain returned an empty snack wrapper. Try again." }
                            } catch (streamError: Exception) {
                                if (streamed.isNotEmpty()) throw streamError
                                val result = api("/v1/chat", chatBody, token)
                                replyText = result.optString("reply", "My brain returned an empty snack wrapper. Try again.")
                                val arr = result.optJSONArray("learned") ?: JSONArray()
                                learned = (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
                            }
                            val note = if (learned.isNotEmpty())
                                "🧠 Remembered: " + learned.joinToString("; ") else ""
                            lines = lines.dropLast(1) + ChatLine(replyText, true, note = note)
                        }
                        if (speakReplies) {
                            val rate = when (voiceStyle) { "Bright" -> 1.04f; "Slow" -> 0.82f; else -> 0.94f }
                            val pitch = when (voiceStyle) { "Bright" -> 1.12f; "Slow" -> 0.92f; else -> 0.98f }
                            tts?.setSpeechRate(rate)
                            tts?.setPitch(pitch)
                            tts?.speak(replyText, TextToSpeech.QUEUE_FLUSH, null, "seshbud-reply")
                        }
                    } catch (e: Exception) { error = e.message ?: "Connection failed"; lines = lines + ChatLine("I couldn't reach my brain cloud. Check the API connection and try again.", true) }
                    busy = false
                }
            }, colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = Night), shape = RoundedCornerShape(24.dp), contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp)) { Text("Send", maxLines = 1) }
        }
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 18.dp)) {
            Spacer(Modifier.height(18.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                val mascotTransition = rememberInfiniteTransition(label = "mascot")
                val mascotScale by mascotTransition.animateFloat(
                    initialValue = 1f,
                    targetValue = if (busy || listening) 1.14f else 1.035f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(if (busy || listening) 420 else 1600),
                        repeatMode = RepeatMode.Reverse
                    ), label = "mascotScale"
                )
                Image(painterResource(R.drawable.logo), contentDescription = "SeshBud logo",
                    modifier = Modifier.size(48.dp).graphicsLayer(scaleX = mascotScale, scaleY = mascotScale).clip(CircleShape),
                    contentScale = ContentScale.Crop)
                Spacer(Modifier.width(10.dp))
                Column { Text("SeshBud AI", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold); Text("YOUR POCKET-SIZED AI SIDEKICK", color = Mint, fontSize = 9.sp, letterSpacing = 1.sp) }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { token = null; clearToken() }) { Text("Exit", color = Muted) }
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = { showImageStudio = true }) { Text("Create", color = Mint, maxLines = 1) }
                TextButton(onClick = { showGallery = true }) { Text("Gallery", color = Mint, maxLines = 1) }
                TextButton(onClick = { showProfile = true }) { Text("Profile", color = Mint, maxLines = 1) }
                TextButton(onClick = { showHistory = true }) { Text("History", color = Mint, maxLines = 1) }
                TextButton(onClick = { showMemories = true }) { Text("Memory", color = Mint, maxLines = 1) }
                TextButton(onClick = { showJournal = true }) { Text("Journal", color = Mint, maxLines = 1) }
            }
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("PERSONALITY", color = Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(8.dp))
                var expanded by remember { mutableStateOf(false) }
                Box {
                    TextButton(onClick = { expanded = true }) { Text(persona.replaceFirstChar { it.uppercase() }, color = Mint) }
                    DropdownMenu(expanded, { expanded = false }) {
                        listOf("classic","comedian","chill","coach").forEach { choice ->
                            DropdownMenuItem(text = { Text(choice.replaceFirstChar { it.uppercase() }) }, onClick = { persona = choice; expanded = false; savePrefs() })
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                Text(if (busy) "THINKING…" else "● CONNECTED", color = if (busy) Muted else Mint, fontSize = 9.sp)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("VOICE REPLIES", color = Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                Switch(checked = speakReplies, onCheckedChange = {
                    speakReplies = it
                    if (!it) tts?.stop()
                    savePrefs()
                })
                TextButton(onClick = { tts?.stop() }) { Text("Stop", color = Muted, fontSize = 10.sp) }
                Text("Style", color = Muted, fontSize = 10.sp)
                listOf("Warm", "Bright", "Slow").forEach { style ->
                    TextButton(onClick = {
                        voiceStyle = style
                        context.getSharedPreferences("seshbud_prefs", Context.MODE_PRIVATE)
                            .edit().putString("voice_style", style).apply()
                    }) {
                        Text(style, color = if (voiceStyle == style) Mint else Muted, fontSize = 10.sp)
                    }
                }
            }
            if (attachedImageBase64 != null) Text("📷 Image attached. Add a question or tap Send.", color = Mint, fontSize = 10.sp)
            if (voiceStatus.isNotBlank()) Text(voiceStatus, color = Mint, fontSize = 10.sp)
            if (error.isNotBlank()) Text(error, color = Color(0xFFFF9C9C), fontSize = 11.sp)
            val clipboard = LocalClipboardManager.current
            var dotCount by remember { mutableStateOf(1) }
            LaunchedEffect(busy) {
                while (busy) { kotlinx.coroutines.delay(380); dotCount = dotCount % 3 + 1 }
            }
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 12.dp)) {
                itemsIndexed(lines) { index, line ->
                    if (line.text.isNotBlank()) {
                        var menuOpen by remember { mutableStateOf(false) }
                        Column(Modifier.fillMaxWidth(),
                            horizontalAlignment = if (line.fromBud) Alignment.Start else Alignment.End) {
                            Box {
                            @OptIn(ExperimentalFoundationApi::class)
                            Surface(color = if (line.fromBud) Panel else Mint.copy(alpha = 0.22f),
                                shape = RoundedCornerShape(18.dp),
                                modifier = Modifier.fillMaxWidth(0.88f).widthIn(max = 560.dp)
                                    .combinedClickable(onClick = {}, onLongClick = { menuOpen = true })) {
                                Text(richText(line.text), Modifier.padding(14.dp),
                                    color = Color(0xFFEAF4ED), fontSize = 14.sp, lineHeight = 20.sp)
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
                                    tts?.speak(cleanMarkdown(line.text), TextToSpeech.QUEUE_FLUSH, null, "seshbud-msg")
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
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(line.time, color = Muted, fontSize = 10.sp,
                                    modifier = Modifier.padding(horizontal = 6.dp))
                                if (line.fromBud) {
                                    TextButton(onClick = {
                                        clipboard.setText(AnnotatedString(cleanMarkdown(line.text)))
                                        voiceStatus = "Copied."
                                    }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                                        Text("Copy", color = Muted, fontSize = 10.sp)
                                    }
                                    TextButton(onClick = {
                                        val share = Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_TEXT, cleanMarkdown(line.text))
                                        }
                                        context.startActivity(Intent.createChooser(share, "Share SeshBud's reply"))
                                    }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                                        Text("Share", color = Muted, fontSize = 10.sp)
                                    }
                                }
                            }
                        }
                    }
                }
                if (busy && (lines.lastOrNull()?.let { !it.fromBud || it.text.isBlank() } == true)) {
                    item {
                        Surface(color = Panel, shape = RoundedCornerShape(18.dp)) {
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
