package com.seshbud.ai

/**
 * 1.9.0 — settings model + searchable Settings hub + markdown renderer +
 * segmented control. Settings persist locally (prefs JSON) and sync to the
 * backend via PATCH /v1/me { settings: {...} } (debounced in MainActivity);
 * loaded from GET /v1/me user.settings at startup.
 */

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject

internal data class ContextSources(
    val stash: Boolean = true, val journal: Boolean = true,
    val sesh: Boolean = true, val checkins: Boolean = true,
    val memories: Boolean = true
)

internal data class SeshSettings(
    val customInstructions: String = "",
    val responseLength: String = "balanced",          // brief|balanced|detailed
    val contextSources: ContextSources = ContextSources(),
    val colorMode: String = "midnight",               // midnight|daylight|lounge|study|oled|system (dark/light migrate)
    val accentMode: String = "followVibe",            // followVibe|fixed
    val fixedAccent: String = "gold",
    val smokeMode: String = "full",                   // full|subtle|off
    val textScale: Float = 1f,
    val voiceName: String = "",
    val voiceSpeed: Float = 1f,
    val voicePitch: Float = 1f,
    val cleanMarkdownTts: Boolean = true,
    val handsFree: Boolean = false,
    val defaultMethod: String = "flower",
    val doseIncrementGrams: Double = 0.5,
    val doseIncrementMg: Double = 10.0,
    val autoDeductStash: Boolean = false,
    val edibleTimerMinutes: Int = 120,
    val checkinPromptHour: Int = 20,
    val hydrationReminders: Boolean = false,
    val windDownReminders: Boolean = false,
    val discreetMode: Boolean = false,
    // 2.0.0
    val voiceSilenceSeconds: Int = 2,
    val autoListenAfterTts: Boolean = true,
    val appLockEnabled: Boolean = false,
    val checkinReminders: Boolean = false,
    val windDownHour: Int = 22,
    val weeklyBudget: Double = 0.0,
    val seshCardTemplate: String = "Poster",
    val hideMgOnCard: Boolean = false,
    val hideStrainOnCard: Boolean = false,
    // 2.2.0 showcase persona picker ("" = classic / not picked yet).
    val budPersona: String = "",
    // 2.3.0 3D intensity off|subtle|full; 2.4.0 adds ultra (fresh
    // default Ultra; stored Full migrates to Ultra once, Off/Subtle
    // preserved — see DepthLogic.migrateIntensity).
    val depthIntensity: String = "ultra",
    val depthUltraMigrated: Boolean = true,
    // 2.4.1: hydration quiet hours (local), default 22:00-08:00.
    val hydrationQuietStartHour: Int = 22,
    val hydrationQuietEndHour: Int = 8,
    // 2.6.0 Wave 3 (shared spec). New keys ride the FULL payload
    // only — excluded from the live-2.1.0 safe subset.
    val autoLockTimeoutMinutes: Int = 5,
    val pauseAutoMemory: Boolean = false,
    val excludeJournalFromContext: Boolean = false,
    val excludeStashFromContext: Boolean = false,
    val unitsSystem: String = "metric",       // metric|imperial
    val currencyCode: String = "USD",
    val dailySoftCapMg: Double = 0.0,         // 0 = off, warning only
    val redoseBufferMinutes: Int = 90,
    val shaderBudget: String = "auto",        // auto|performance|quality
    val groundMeContactName: String = "",
    // LOCAL-ONLY: never in any sync payload (full or subset).
    // Persisted in its own local pref by saveLocalSettings.
    val groundMeContactPhone: String = ""
)

internal val settingsState = mutableStateOf(SeshSettings())

/** Fixed-accent choices (id, label, raw color). 3.0.2 brand palette;
 *  ids are preserved so stored settings keep working ("lime" is now
 *  the cream accent, "leaf"/"bud" the matte emeralds). */
internal val FixedAccents = listOf(
    Triple("leaf", "Emerald", Color(0xFF1B6B4A)),
    Triple("bud", "Deep Emerald", Color(0xFF14532D)),
    Triple("amberHaze", "Antique Gold", Color(0xFFB08D3E)),
    Triple("pistil", "Deep Antique", Color(0xFF8F6B2F)),
    Triple("gold", "Gold", Color(0xFFC9A227)),
    Triple("coral", "Muted Rust", Color(0xFFA85B3F)),
    Triple("lime", "Cream", Color(0xFFF3EAD3))
)
internal fun fixedAccentColor(id: String): Color =
    // Legacy ids from before the 2.0.3 no-purple retheme migrate gracefully.
    FixedAccents.firstOrNull { it.first == when (id) {
        "purpleHaze" -> "amberHaze"; "pink" -> "coral"; else -> id
    } }?.third ?: LeafGreenRaw

/**
 * Full settings payload (2.4.1: includes the device IANA timezone so
 * the backend can bucket "today" in local time, plus hydration
 * quiet hours). Map-based so contract tests run on the JVM.
 */
internal fun SeshSettings.toPayloadMap(
    timeZoneId: String = Hotfix241.deviceTimeZoneId()
): Map<String, Any?> = linkedMapOf(
    "customInstructions" to customInstructions,
    "responseLength" to responseLength,
    // 2.6.0: exclusions apply to the synced context sources too, so
    // journal/stash stay out of chat context even on the live backend.
    "contextSources" to linkedMapOf(
        "stash" to (contextSources.stash && !excludeStashFromContext),
        "journal" to (contextSources.journal && !excludeJournalFromContext),
        "sesh" to contextSources.sesh, "checkins" to contextSources.checkins,
        "memories" to contextSources.memories),
    "colorMode" to colorMode, "accentMode" to accentMode,
    "fixedAccent" to fixedAccent, "smokeMode" to smokeMode,
    "textScale" to textScale.toDouble(), "voiceName" to voiceName,
    "voiceSpeed" to voiceSpeed.toDouble(),
    "voicePitch" to voicePitch.toDouble(),
    "cleanMarkdownTts" to cleanMarkdownTts, "handsFree" to handsFree,
    "voice" to linkedMapOf(
        "autoSend" to handsFree,
        "silenceSec" to voiceSilenceSeconds,
        "autoListen" to autoListenAfterTts),
    "defaultMethod" to defaultMethod,
    "doseIncrementGrams" to doseIncrementGrams,
    "doseIncrementMg" to doseIncrementMg,
    "autoDeductStash" to autoDeductStash,
    "edibleTimerMinutes" to edibleTimerMinutes,
    "checkinPromptHour" to checkinPromptHour,
    "hydrationReminders" to hydrationReminders,
    "windDownReminders" to windDownReminders,
    "discreetMode" to discreetMode,
    "voiceSilenceSeconds" to voiceSilenceSeconds,
    "autoListenAfterTts" to autoListenAfterTts,
    "appLockEnabled" to appLockEnabled,
    "checkinReminders" to checkinReminders,
    "windDownHour" to windDownHour,
    "weeklyBudget" to weeklyBudget,
    "seshCardTemplate" to seshCardTemplate,
    "hideMgOnCard" to hideMgOnCard,
    "hideStrainOnCard" to hideStrainOnCard,
    "budPersona" to budPersona,
    "depthIntensity" to DepthLogic.normalizeIntensity(depthIntensity),
    "depthUltraMigrated" to depthUltraMigrated,
    // 2.6.0 Wave 3 — full payload only. groundMeContactPhone is
    // deliberately absent: it stays on this phone.
    "autoLockTimeoutMinutes" to
        Wave3Logic.normalizeAutoLockMinutes(autoLockTimeoutMinutes),
    "pauseAutoMemory" to pauseAutoMemory,
    "excludeJournalFromContext" to excludeJournalFromContext,
    "excludeStashFromContext" to excludeStashFromContext,
    "unitsSystem" to Wave3Logic.normalizeUnits(unitsSystem),
    "currencyCode" to Wave3Logic.normalizeCurrency(currencyCode),
    "dailySoftCapMg" to Wave3Logic.normalizeDailySoftCapMg(dailySoftCapMg),
    "redoseBufferMinutes" to
        Wave3Logic.normalizeRedoseBufferMinutes(redoseBufferMinutes),
    "shaderBudget" to Wave3Logic.normalizeShaderBudget(shaderBudget),
    "groundMeContactName" to
        Wave3Logic.normalizeContactName(groundMeContactName),
    // Hydration quiet hours are device-local only: they are not in
    // the shared settings contract, and a strict backend schema
    // must never reject the whole sync over them.
    "timezone" to timeZoneId)

internal fun SeshSettings.toJson(): JSONObject = toPayloadMap().toJsonObject()

/**
 * Settings payload the DEPLOYED 2.1.0 backend accepts (its schema is
 * strict and predates several fields). The full payload is tried
 * first; if the live backend rejects it, this subset still syncs
 * instead of failing silently. Full settings always persist locally.
 * Depth, persona, timezone and quiet-hours fields are deliberately
 * NOT in this subset (see Hotfix241.safeSubsetExcludedKeys) so the
 * live 2.1.0 backend never rejects the whole sync over them.
 */
internal fun SeshSettings.toSyncPayloadMap(): Map<String, Any?> = linkedMapOf(
    "customInstructions" to customInstructions,
    "responseLength" to ShowcaseLogic.normalizeReplyLength(responseLength),
    "contextSources" to linkedMapOf(
        "stash" to (contextSources.stash && !excludeStashFromContext),
        "journal" to (contextSources.journal && !excludeJournalFromContext),
        "sesh" to contextSources.sesh, "checkins" to contextSources.checkins,
        "memories" to contextSources.memories),
    "colorMode" to ShowcaseLogic.legacyColorModeForSync(colorMode),
    "accentMode" to accentMode,
    "fixedAccent" to fixedAccent, "smokeMode" to smokeMode,
    "textScale" to textScale.toDouble(), "voiceName" to voiceName,
    "voiceSpeed" to voiceSpeed.toDouble(),
    "voicePitch" to voicePitch.toDouble(),
    "cleanMarkdownTts" to cleanMarkdownTts, "handsFree" to handsFree,
    "defaultMethod" to defaultMethod,
    "doseIncrementGrams" to doseIncrementGrams,
    "doseIncrementMg" to doseIncrementMg,
    "autoDeductStash" to autoDeductStash,
    "edibleTimerMinutes" to edibleTimerMinutes.coerceIn(5, 240),
    "checkinPromptHour" to checkinPromptHour,
    "hydrationReminders" to hydrationReminders,
    "windDownReminders" to windDownReminders,
    "discreetMode" to discreetMode)

internal fun SeshSettings.toSyncJson(): JSONObject =
    toSyncPayloadMap().toJsonObject()

/** Tolerant parse: accepts camelCase or snake_case, missing = defaults. */
internal fun settingsFromJson(obj: JSONObject?, base: SeshSettings = SeshSettings()): SeshSettings {
    if (obj == null) return base
    fun str(camel: String, snake: String, fallback: String): String =
        obj.optString(camel, obj.optString(snake, fallback)).ifBlank { fallback }
    fun bool(camel: String, snake: String, fallback: Boolean): Boolean =
        if (obj.has(camel)) obj.optBoolean(camel, fallback)
        else if (obj.has(snake)) obj.optBoolean(snake, fallback) else fallback
    fun dbl(camel: String, snake: String, fallback: Double): Double =
        if (obj.has(camel)) obj.optDouble(camel, fallback)
        else if (obj.has(snake)) obj.optDouble(snake, fallback) else fallback
    fun int(camel: String, snake: String, fallback: Int): Int =
        if (obj.has(camel)) obj.optInt(camel, fallback)
        else if (obj.has(snake)) obj.optInt(snake, fallback) else fallback
    val cs = obj.optJSONObject("contextSources") ?: obj.optJSONObject("context_sources")
    return base.copy(
        customInstructions = obj.optString("customInstructions",
            obj.optString("custom_instructions", base.customInstructions))
            .takeUnless { it == "null" } ?: base.customInstructions,
        responseLength = str("responseLength", "response_length", base.responseLength),
        contextSources = if (cs == null) base.contextSources else ContextSources(
            stash = cs.optBoolean("stash", base.contextSources.stash),
            journal = cs.optBoolean("journal", base.contextSources.journal),
            sesh = cs.optBoolean("sesh", base.contextSources.sesh),
            checkins = cs.optBoolean("checkins", base.contextSources.checkins),
            memories = cs.optBoolean("memories", base.contextSources.memories)),
        colorMode = ShowcaseLogic.migrateColorMode(
            str("colorMode", "color_mode", base.colorMode)),
        accentMode = str("accentMode", "accent_mode", base.accentMode),
        fixedAccent = str("fixedAccent", "fixed_accent", base.fixedAccent),
        smokeMode = str("smokeMode", "smoke_mode", base.smokeMode),
        textScale = dbl("textScale", "text_scale", base.textScale.toDouble())
            .toFloat().coerceIn(0.85f, 1.3f),
        voiceName = obj.optString("voiceName", obj.optString("voice_name", base.voiceName))
            .takeUnless { it == "null" } ?: base.voiceName,
        voiceSpeed = dbl("voiceSpeed", "voice_speed", base.voiceSpeed.toDouble())
            .toFloat().coerceIn(0.5f, 1.5f),
        voicePitch = dbl("voicePitch", "voice_pitch", base.voicePitch.toDouble())
            .toFloat().coerceIn(0.5f, 1.5f),
        cleanMarkdownTts = bool("cleanMarkdownTts", "clean_markdown_tts", base.cleanMarkdownTts),
        handsFree = bool("handsFree", "hands_free", base.handsFree),
        defaultMethod = str("defaultMethod", "default_method", base.defaultMethod),
        doseIncrementGrams = dbl("doseIncrementGrams", "dose_increment_grams",
            base.doseIncrementGrams).coerceIn(0.1, 2.0),
        doseIncrementMg = dbl("doseIncrementMg", "dose_increment_mg",
            base.doseIncrementMg).coerceIn(1.0, 100.0),
        autoDeductStash = bool("autoDeductStash", "auto_deduct_stash", base.autoDeductStash),
        edibleTimerMinutes = int("edibleTimerMinutes", "edible_timer_minutes",
            base.edibleTimerMinutes).coerceIn(15, 360),
        checkinPromptHour = int("checkinPromptHour", "checkin_prompt_hour",
            base.checkinPromptHour).coerceIn(0, 23),
        hydrationReminders = bool("hydrationReminders", "hydration_reminders",
            base.hydrationReminders),
        windDownReminders = bool("windDownReminders", "wind_down_reminders",
            base.windDownReminders),
        discreetMode = bool("discreetMode", "discreet_mode", base.discreetMode),
        voiceSilenceSeconds = int("voiceSilenceSeconds", "voice_silence_seconds",
            base.voiceSilenceSeconds).coerceIn(1, 10),
        autoListenAfterTts = bool("autoListenAfterTts", "auto_listen_after_tts",
            base.autoListenAfterTts),
        appLockEnabled = bool("appLockEnabled", "app_lock_enabled", base.appLockEnabled),
        checkinReminders = bool("checkinReminders", "checkin_reminders",
            base.checkinReminders),
        windDownHour = int("windDownHour", "wind_down_hour", base.windDownHour)
            .coerceIn(0, 23),
        weeklyBudget = dbl("weeklyBudget", "weekly_budget", base.weeklyBudget)
            .coerceIn(0.0, 10000.0),
        seshCardTemplate = V2Logic.normalizeCardTemplate(
            str("seshCardTemplate", "sesh_card_template", base.seshCardTemplate)),
        hideMgOnCard = bool("hideMgOnCard", "hide_mg_on_card", base.hideMgOnCard),
        hideStrainOnCard = bool("hideStrainOnCard", "hide_strain_on_card",
            base.hideStrainOnCard),
        budPersona = str("budPersona", "bud_persona", base.budPersona)
            .takeIf { ShowcaseLogic.budPersonaById(it) != null } ?: "",
        depthIntensity = DepthLogic.migrateIntensity(
            stored = if (obj.has("depthIntensity"))
                obj.optString("depthIntensity")
            else if (obj.has("depth_intensity"))
                obj.optString("depth_intensity") else null,
            present = obj.has("depthIntensity") || obj.has("depth_intensity"),
            alreadyMigrated = bool("depthUltraMigrated",
                "depth_ultra_migrated", false)),
        depthUltraMigrated = true,
        hydrationQuietStartHour = int("hydrationQuietStartHour",
            "hydration_quiet_start_hour", base.hydrationQuietStartHour)
            .coerceIn(0, 23),
        hydrationQuietEndHour = int("hydrationQuietEndHour",
            "hydration_quiet_end_hour", base.hydrationQuietEndHour)
            .coerceIn(0, 23),
        // 2.6.0 Wave 3. Missing keys keep the local base value, so a
        // 2.1.0 server copy never wipes Wave 3 choices made on-device.
        autoLockTimeoutMinutes = Wave3Logic.normalizeAutoLockMinutes(
            int("autoLockTimeoutMinutes", "auto_lock_timeout_minutes",
                base.autoLockTimeoutMinutes)),
        pauseAutoMemory = bool("pauseAutoMemory", "pause_auto_memory",
            base.pauseAutoMemory),
        excludeJournalFromContext = bool("excludeJournalFromContext",
            "exclude_journal_from_context", base.excludeJournalFromContext),
        excludeStashFromContext = bool("excludeStashFromContext",
            "exclude_stash_from_context", base.excludeStashFromContext),
        unitsSystem = Wave3Logic.normalizeUnits(
            if (obj.has("unitsSystem") || obj.has("units_system"))
                str("unitsSystem", "units_system", base.unitsSystem)
            else base.unitsSystem),
        currencyCode = Wave3Logic.normalizeCurrency(
            if (obj.has("currencyCode") || obj.has("currency_code"))
                str("currencyCode", "currency_code", base.currencyCode)
            else base.currencyCode),
        dailySoftCapMg = Wave3Logic.normalizeDailySoftCapMg(
            dbl("dailySoftCapMg", "daily_soft_cap_mg", base.dailySoftCapMg)),
        redoseBufferMinutes = Wave3Logic.normalizeRedoseBufferMinutes(
            int("redoseBufferMinutes", "redose_buffer_minutes",
                base.redoseBufferMinutes)),
        shaderBudget = Wave3Logic.normalizeShaderBudget(
            if (obj.has("shaderBudget") || obj.has("shader_budget"))
                str("shaderBudget", "shader_budget", base.shaderBudget)
            else base.shaderBudget),
        groundMeContactName = Wave3Logic.normalizeContactName(
            if (obj.has("groundMeContactName") ||
                obj.has("ground_me_contact_name"))
                obj.optString("groundMeContactName",
                    obj.optString("ground_me_contact_name",
                        base.groundMeContactName))
            else base.groundMeContactName)
        // groundMeContactPhone is never parsed from a server payload:
        // base (local) value stands.
    )
}

internal fun loadLocalSettings(context: Context): SeshSettings? = try {
    val prefs = context.getSharedPreferences("seshbud_prefs", Context.MODE_PRIVATE)
    val raw = prefs.getString("settings_json", null)
    // Ground Me phone lives in its own local-only pref, never in
    // settings_json (which mirrors the sync payload).
    val phone = Wave3Logic.normalizeContactPhone(
        prefs.getString("ground_me_contact_phone_local", ""))
    if (raw.isNullOrBlank()) {
        if (phone.isBlank()) null
        else SeshSettings(groundMeContactPhone = phone)
    } else settingsFromJson(JSONObject(raw))
        .copy(groundMeContactPhone = phone)
} catch (_: Exception) { null }

internal fun saveLocalSettings(context: Context, settings: SeshSettings) {
    try {
        context.getSharedPreferences("seshbud_prefs", Context.MODE_PRIVATE).edit()
            .putString("settings_json", (settings.toPayloadMap() +
                mapOf(
                    "hydrationQuietStartHour" to
                        settings.hydrationQuietStartHour,
                    "hydrationQuietEndHour" to
                        settings.hydrationQuietEndHour))
                .toJsonObject().toString())
            .putString("smoke_mode", when (settings.smokeMode) {
                "subtle" -> "Subtle"; "off" -> "Off"; else -> "Full"
            })
            .putBoolean("discreet_mode", settings.discreetMode)
            // Local-only Ground Me phone: separate pref, never synced.
            .putString("ground_me_contact_phone_local",
                Wave3Logic.normalizeContactPhone(settings.groundMeContactPhone))
            .apply()
    } catch (_: Exception) { /* local persistence is best-effort */ }
}

// --- Segmented control (Stash|Journal, Create|Vault) ----------------------
@Composable
internal fun SegmentedRow(
    options: List<String>, selected: String, accent: Color,
    onSelect: (String) -> Unit
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp))
            .background(GlassPanel)
            .border(1.dp, GlassBorder, RoundedCornerShape(999.dp))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        options.forEach { option ->
            val isSelected = option == selected
            Surface(
                color = if (isSelected) accent.copy(alpha = 0.30f) else Color.Transparent,
                shape = RoundedCornerShape(999.dp),
                border = if (isSelected) BorderStroke(1.dp, accent.copy(alpha = 0.8f)) else null,
                modifier = Modifier.weight(1f).clickable { onSelect(option) }
            ) {
                Text(option, color = if (isSelected) accent else ConceptText,
                    fontSize = 13.sp, maxLines = 1,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                    modifier = Modifier.padding(vertical = 8.dp),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
    }
}

// --- Markdown rendering ----------------------------------------------------
/** Inline **bold**, *italic*, `code`, [text](url) -> AnnotatedString. */
private fun inlineMarkdown(
    raw: String,
    accent: Color,
    onUrl: (String) -> Unit
): AnnotatedString =
    buildAnnotatedString {
        var rest = raw
        while (rest.isNotEmpty()) {
            val boldAt = rest.indexOf("**")
            val codeAt = rest.indexOf('`')
            val linkAt = rest.indexOf('[')
            var italicAt = -1
            var scan = 0
            while (scan < rest.length) {
                val star = rest.indexOf('*', scan)
                if (star < 0) break
                if (star + 1 < rest.length && rest[star + 1] == '*') { scan = star + 2; continue }
                italicAt = star; break
            }
            val candidates = listOf(boldAt, codeAt, linkAt, italicAt).filter { it >= 0 }
            if (candidates.isEmpty()) { append(rest); break }
            val at = candidates.min()
            append(rest.substring(0, at))
            rest = rest.substring(at)
            when {
                rest.startsWith("**") -> {
                    val end = rest.indexOf("**", 2)
                    if (end < 0) { append(rest.replace("**", "")); break }
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                        append(inlineMarkdown(rest.substring(2, end), accent, onUrl))
                    }
                    rest = rest.substring(end + 2)
                }
                rest.startsWith("`") -> {
                    val end = rest.indexOf('`', 1)
                    if (end < 0) { append(rest.replace("`", "")); break }
                    withStyle(SpanStyle(fontFamily = FontFamily.Monospace,
                        background = accent.copy(alpha = 0.16f))) {
                        append(rest.substring(1, end))
                    }
                    rest = rest.substring(end + 1)
                }
                rest.startsWith("[") -> {
                    val close = rest.indexOf("](")
                    val endParen = if (close >= 0) rest.indexOf(')', close + 2) else -1
                    if (close < 0 || endParen < 0) { append("["); rest = rest.substring(1) }
                    else {
                        val label = rest.substring(1, close)
                        val url = rest.substring(close + 2, endParen)
                        val link = LinkAnnotation.Url(
                            url = url,
                            styles = TextLinkStyles(
                                SpanStyle(
                                    color = accent,
                                    textDecoration = TextDecoration.Underline
                                )
                            ),
                            linkInteractionListener = { onUrl(url) }
                        )
                        withLink(link) { append(label) }
                        rest = rest.substring(endParen + 1)
                    }
                }
                rest.startsWith("*") -> {
                    val end = rest.indexOf('*', 1)
                    if (end < 0) { append(rest.replace("*", "")); break }
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                        append(inlineMarkdown(rest.substring(1, end), accent, onUrl))
                    }
                    rest = rest.substring(end + 1)
                }
                else -> { append(rest.first().toString()); rest = rest.substring(1) }
            }
        }
    }

/**
 * Fuller markdown for chat bubbles: headings, bullets, numbered lists,
 * blockquotes, fenced code, tables (flattened), inline bold/italic/code/
 * clickable links.
 */
@Composable
internal fun MarkdownText(raw: String, color: Color, accent: Color, fontSizeSp: Float = 14f) {
    val lines = remember(raw) { raw.lines() }
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()
            when {
                trimmed.isBlank() -> Spacer(Modifier.height(4.dp))
                trimmed.startsWith("```") -> {
                    val code = StringBuilder()
                    i++
                    while (i < lines.size && !lines[i].trim().startsWith("```")) {
                        code.appendLine(lines[i]); i++
                    }
                    Surface(color = GlassPanel, shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, GlassBorder),
                        modifier = Modifier.fillMaxWidth()) {
                        Text(code.toString().trimEnd(), color = color,
                            fontFamily = FontFamily.Monospace,
                            fontSize = (fontSizeSp - 1f).sp,
                            modifier = Modifier.padding(10.dp)
                                .horizontalScroll(rememberScrollState()))
                    }
                }
                trimmed.matches(Regex("\\|?[\\s:|-]+\\|?")) && trimmed.contains("-") -> Unit
                trimmed.startsWith("#") -> {
                    val level = trimmed.takeWhile { it == '#' }.length.coerceIn(1, 6)
                    val text = trimmed.drop(level).trim()
                    MarkdownLine(text, color, accent,
                        fontSizeSp + (4 - level).coerceAtLeast(0) * 1.5f, bold = true)
                }
                trimmed.startsWith("- ") || trimmed.startsWith("* ") ||
                    trimmed.startsWith("• ") -> {
                    Row {
                        Text("•  ", color = accent, fontSize = fontSizeSp.sp,
                            fontWeight = FontWeight.Bold)
                        MarkdownLine(trimmed.substring(2), color, accent, fontSizeSp,
                            modifier = Modifier.weight(1f))
                    }
                }
                trimmed.matches(Regex("^\\d+[.)]\\s+.*")) -> {
                    val marker = trimmed.substringBefore(' ')
                    Row {
                        Text("$marker ", color = accent, fontSize = fontSizeSp.sp,
                            fontWeight = FontWeight.Bold)
                        MarkdownLine(trimmed.substringAfter(' '), color, accent, fontSizeSp,
                            modifier = Modifier.weight(1f))
                    }
                }
                trimmed.startsWith("> ") -> {
                    Row {
                        Box(Modifier.width(3.dp).heightIn(min = 18.dp)
                            .background(accent.copy(alpha = 0.6f), RoundedCornerShape(2.dp)))
                        Spacer(Modifier.width(8.dp))
                        MarkdownLine(trimmed.substring(2), color, accent, fontSizeSp,
                            italic = true, modifier = Modifier.weight(1f))
                    }
                }
                trimmed == "---" || trimmed == "***" ->
                    HorizontalDivider(color = GlassBorder)
                trimmed.startsWith("|") -> {
                    val cells = trimmed.trim('|').split('|').map { it.trim() }
                        .filter { it.isNotBlank() }
                    MarkdownLine(cells.joinToString("  ·  "), color, accent, fontSizeSp)
                }
                else -> MarkdownLine(trimmed, color, accent, fontSizeSp)
            }
            i++
        }
    }
}

@Composable
private fun MarkdownLine(
    text: String, color: Color, accent: Color, fontSizeSp: Float,
    bold: Boolean = false, italic: Boolean = false,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val annotated = remember(text, accent) {
        inlineMarkdown(text, accent) { url -> openUrl(context, url) }
    }
    Text(
        modifier = modifier,
        text = annotated,
        style = TextStyle(color = color, fontSize = fontSizeSp.sp,
            lineHeight = (fontSizeSp * 1.45f).sp,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
            fontStyle = if (italic) FontStyle.Italic else FontStyle.Normal)
    )
}

// --- Settings hub ----------------------------------------------------------
@Composable
private fun SettingsSection(
    title: String, emoji: String, keywords: String, query: String,
    accent: Color, scale: Float, content: @Composable ColumnScope.() -> Unit
) {
    val q = query.trim().lowercase()
    if (q.isNotEmpty() && !title.lowercase().contains(q) &&
        !keywords.lowercase().contains(q)) return
    Surface(color = GlassPanel, shape = RoundedCornerShape(22.dp),
        border = BorderStroke(1.dp, GlassBorder),
        modifier = Modifier.fillMaxWidth().depthSurface(22.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("$emoji  $title", color = accent, fontSize = (15f * scale).sp,
                fontWeight = FontWeight.Black)
            content()
        }
    }
}

@Composable
private fun SwitchRow(
    label: String, desc: String, checked: Boolean, scale: Float,
    enabled: Boolean = true, onChange: (Boolean) -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, color = if (enabled) ConceptText else ConceptMuted,
                fontSize = (14f * scale).sp)
            if (desc.isNotBlank()) Text(desc, color = ConceptMuted,
                fontSize = (11f * scale).sp)
        }
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

@Composable
private fun ChipRow(
    label: String, options: List<Pair<String, String>>, selected: String,
    scale: Float, onSelect: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, color = ConceptMuted, fontSize = (12f * scale).sp,
            fontWeight = FontWeight.Bold)
        Row(Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEach { (value, text) ->
                FilterChip(selected = selected == value, onClick = { onSelect(value) },
                    label = { Text(text, fontSize = (12f * scale).sp) })
            }
        }
    }
}

@Composable
private fun SliderRow(
    label: String, valueLabel: String, value: Float, range: ClosedFloatingPointRange<Float>,
    scale: Float, steps: Int = 0, onChange: (Float) -> Unit
) {
    Column {
        Row {
            Text(label, color = ConceptText, fontSize = (14f * scale).sp,
                modifier = Modifier.weight(1f))
            Text(valueLabel, color = ConceptMuted, fontSize = (12f * scale).sp)
        }
        Slider(value = value, onValueChange = onChange, valueRange = range, steps = steps)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsScreen(
    accent: Color,
    settings: SeshSettings, onSettings: (SeshSettings) -> Unit,
    persona: String, onPersona: (String) -> Unit,
    deepAnswers: Boolean, onDeepAnswers: (Boolean) -> Unit,
    autoMemory: Boolean, onAutoMemory: (Boolean) -> Unit,
    speakReplies: Boolean, onSpeakReplies: (Boolean) -> Unit,
    displayName: String, onDisplayName: (String) -> Unit,
    voiceNames: List<String>, onTestVoice: () -> Unit,
    onManageMemories: () -> Unit,
    onExport: () -> Unit,
    onChangePassword: (String, String) -> Unit,
    onSignOut: () -> Unit,
    onEnableBiometricLogin: ((Boolean) -> Unit) -> Unit = { _ -> },
    onDeleteAccount: (String) -> Unit,
    diagnostics: String, onDiagnostics: () -> Unit,
    busy: Boolean, status: String, error: String,
    onBack: () -> Unit,
    bottomBar: @Composable () -> Unit,
    // 2.2.0 showcase: profile stats, theme swatches, Bud personas.
    stats: List<Pair<String, String>> = emptyList(),
    onShowcaseTheme: (ShowcaseLogic.ThemeTokens) -> Unit = {},
    onBudPersona: (ShowcaseLogic.BudPersona) -> Unit = {},
    // 2.4.1: plain sync-failure feedback where the change was made.
    syncStatus: String = "",
    // 2.5.0 Wave 2: CSV export, sign-out-all, gallery usage line.
    onCsvExport: (String) -> Unit = {},
    onSignOutAll: () -> Unit = {},
    galleryUsageLine: String = "",
    // 2.7.0 Stage A: sync status, passkeys/sessions, diagnostics share.
    stageASyncLines: List<String> = emptyList(),
    onRetrySync: () -> Unit = {},
    stageAPasskeyBusy: Boolean = false,
    stageAPasskeyStatus: String = "",
    stageAPasskeys: List<StageALogic.PasskeyInfo> = emptyList(),
    stageASessions: List<StageALogic.SessionInfo> = emptyList(),
    stageAPasskeysLoaded: Boolean = false,
    onCreatePasskey: () -> Unit = {},
    onRefreshPasskeysSessions: () -> Unit = {},
    onRevokePasskey: (StageALogic.PasskeyInfo) -> Unit = {},
    onRevokeSession: (StageALogic.SessionInfo) -> Unit = {},
    onRevokeOtherSessions: () -> Unit = {},
    diagnosticsEntryCount: Int = 0,
    onShareDiagnostics: () -> Unit = {},
    // 2.9.0 Stage C: email verification (status from /me
    // emailVerified + GET .../status; plain degrade on 2.1.0).
    emailToken: String? = null,
    emailApi: WpApi? = null,
    emailVerified: Boolean? = null
) {
    val scale = settings.textScale
    var query by remember { mutableStateOf("") }
    var currentPassword by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmSignOutAll by remember { mutableStateOf(false) }
    var deletePassword by remember { mutableStateOf("") }
    var showPrivacy by remember { mutableStateOf(false) }
    var voiceMenuOpen by remember { mutableStateOf(false) }
    val settingsContext = LocalContext.current
    var depthFeedback by remember { mutableStateOf("") }
    var wave3Feedback by remember { mutableStateOf("") }
    var pinDraft by remember { mutableStateOf("") }
    var pinStatus by remember { mutableStateOf("") }
    var hasPin by remember { mutableStateOf(AppLockStore.hasPin(settingsContext)) }
    var bioLoginOn by remember {
        mutableStateOf(BiometricLogin.isEnabled(settingsContext)) }
    Scaffold(containerColor = Color.Transparent,
        bottomBar = { Column(Modifier.navigationBarsPadding()) { bottomBar() } },
        topBar = {
            TopAppBar(title = { Text("Settings", color = ConceptText) },
                navigationIcon = {
                    TextButton(onClick = onBack) { Text("Back", color = accent) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = ConceptBg))
        }) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BudBlob(54.dp, BudState.Idle, accent)
                Spacer(Modifier.width(8.dp))
                Column {
                    Text(
                        if (displayName.isBlank()) "Your Bud profile"
                        else displayName,
                        color = ConceptText, fontSize = 18.sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = showcaseFontFamily())
                    Text("MAKE YOUR BUD YOURS", color = accent,
                        fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }
            if (stats.isNotEmpty()) StatsTiles(stats, accent)
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(),
                label = { Text("🔎 Search settings") }, singleLine = true,
                shape = RoundedCornerShape(999.dp))
            if (syncStatus.isNotBlank()) Text(syncStatus,
                color = Color(0xFFB08D3E), fontSize = (12f * scale).sp,
                fontWeight = FontWeight.Bold)
            if (status.isNotBlank()) Text(status, color = accent,
                fontSize = (12f * scale).sp)
            if (error.isNotBlank()) Text(error, color = Color(0xFFD89A8A),
                fontSize = (12f * scale).sp)

            SettingsSection("AI & Brain", "🧠",
                "persona personality chill bud hype sage custom instructions response length deep answers " +
                    "auto memory memories context stash journal sesh checkins display name",
                query, accent, scale) {
                OutlinedTextField(displayName, onDisplayName, Modifier.fillMaxWidth(),
                    label = { Text("Display name") }, singleLine = true)
                Text("Bud persona", color = ConceptMuted,
                    fontSize = (12f * scale).sp, fontWeight = FontWeight.Bold)
                PersonaCarousel(
                    selectedId = settings.budPersona.ifBlank {
                        ShowcaseLogic.budPersonaIdForBackend(persona) },
                    accent = accent,
                    onSelect = onBudPersona)
                ChipRow("Personality (classic set)",
                    listOf("classic" to "Classic", "comedian" to "Comedian",
                        "chill" to "Chill", "coach" to "Coach"),
                    persona, scale, onPersona)
                OutlinedTextField(settings.customInstructions,
                    { onSettings(settings.copy(customInstructions = it.take(1000))) },
                    Modifier.fillMaxWidth(), minLines = 2,
                    label = { Text("Custom instructions for SeshBud") },
                    placeholder = { Text("e.g. Keep it short, call me boss, no lectures") })
                ChipRow("Response length",
                    listOf("brief" to "Brief", "balanced" to "Balanced",
                        "detailed" to "Detailed"),
                    settings.responseLength, scale) {
                    onSettings(settings.copy(responseLength = it))
                }
                SwitchRow("Deep answers", "Bigger brain, slower replies.",
                    deepAnswers, scale) { onDeepAnswers(it) }
                SwitchRow("Auto-memory",
                    "SeshBud learns preferences from chat. Review them anytime.",
                    autoMemory, scale) { onAutoMemory(it) }
                OutlinedButton(onClick = onManageMemories) {
                    Text("🧠 Manage memories", color = accent)
                }
                Text("What SeshBud can see in chat", color = ConceptMuted,
                    fontSize = (12f * scale).sp, fontWeight = FontWeight.Bold)
                val cs = settings.contextSources
                SwitchRow("Stash", "", cs.stash, scale) {
                    onSettings(settings.copy(contextSources = cs.copy(stash = it))) }
                SwitchRow("Strain journal", "", cs.journal, scale) {
                    onSettings(settings.copy(contextSources = cs.copy(journal = it))) }
                SwitchRow("Sesh & doses", "", cs.sesh, scale) {
                    onSettings(settings.copy(contextSources = cs.copy(sesh = it))) }
                SwitchRow("Check-ins", "", cs.checkins, scale) {
                    onSettings(settings.copy(contextSources = cs.copy(checkins = it))) }
                SwitchRow("Memories", "", cs.memories, scale) {
                    onSettings(settings.copy(contextSources = cs.copy(memories = it))) }
            }

            SettingsSection("Voice & Audio", "🔊",
                "voice spoken replies tts speed pitch hands free silence auto listen clean markdown test",
                query, accent, scale) {
                SwitchRow("Spoken replies", "SeshBud reads replies out loud.",
                    speakReplies, scale) { onSpeakReplies(it) }
                SwitchRow("Clean markdown for speech",
                    "Strip **, #, links etc. before speaking.",
                    settings.cleanMarkdownTts, scale) {
                    onSettings(settings.copy(cleanMarkdownTts = it)) }
                if (voiceNames.isNotEmpty()) {
                    Text("Voice", color = ConceptMuted, fontSize = (12f * scale).sp,
                        fontWeight = FontWeight.Bold)
                    Box {
                        OutlinedButton(onClick = { voiceMenuOpen = true }) {
                            Text(settings.voiceName.ifBlank { "System default" },
                                color = accent, maxLines = 1)
                        }
                        DropdownMenu(voiceMenuOpen, { voiceMenuOpen = false }) {
                            DropdownMenuItem(text = { Text("System default") },
                                onClick = {
                                    voiceMenuOpen = false
                                    onSettings(settings.copy(voiceName = ""))
                                })
                            voiceNames.take(60).forEach { name ->
                                DropdownMenuItem(text = { Text(name) }, onClick = {
                                    voiceMenuOpen = false
                                    onSettings(settings.copy(voiceName = name))
                                })
                            }
                        }
                    }
                } else {
                    OutlinedTextField(settings.voiceName,
                        { onSettings(settings.copy(voiceName = it)) },
                        Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("Voice name (blank = system default)") })
                }
                SliderRow("Speech speed", "%.2fx".format(settings.voiceSpeed),
                    settings.voiceSpeed, 0.5f..1.5f, scale) {
                    onSettings(settings.copy(voiceSpeed = it)) }
                SliderRow("Voice pitch", "%.2fx".format(settings.voicePitch),
                    settings.voicePitch, 0.5f..1.5f, scale) {
                    onSettings(settings.copy(voicePitch = it)) }
                OutlinedButton(onClick = onTestVoice) {
                    Text("▶ Test voice", color = accent)
                }
                SwitchRow("Hands-free",
                    "Talk, pause, and SeshBud sends + replies by voice, then " +
                        "listens again. Tap the orb (or Stop) to end.",
                    settings.handsFree, scale) {
                    onSettings(settings.copy(handsFree = it)) }
                ChipRow("Auto-send after silence",
                    listOf(1, 2, 3, 5).map { it.toString() to "${it}s" },
                    settings.voiceSilenceSeconds.toString(), scale) {
                    onSettings(settings.copy(
                        voiceSilenceSeconds = it.toIntOrNull() ?: 2)) }
                SwitchRow("Listen again after reply",
                    "In hands-free mode, re-open the mic when SeshBud " +
                        "finishes speaking.",
                    settings.autoListenAfterTts, scale) {
                    onSettings(settings.copy(autoListenAfterTts = it)) }
            }

            SettingsSection("Appearance & Motion", "🎨",
                "color mode dark oled light system accent smoke text size theme motion midnight daylight lounge study swatch 3d depth tilt parallax intensity ultra orbit lounge adaptive",
                query, accent, scale) {
                Text("Theme", color = ConceptMuted,
                    fontSize = (12f * scale).sp, fontWeight = FontWeight.Bold)
                ThemeSwatchRow(
                    selectedId = settings.colorMode,
                    onSelect = onShowcaseTheme)
                Text("Midnight, Daylight, Lounge and Study switch " +
                    "live and stick after restart. Lounge brings " +
                    "serif type and vinyl home cards; Study brings " +
                    "the focus timer.",
                    color = ConceptMuted, fontSize = (11f * scale).sp)
                ChipRow("Classic modes",
                    listOf("oled" to "⚫ OLED", "system" to "📱 System"),
                    settings.colorMode, scale) {
                    onSettings(settings.copy(colorMode = it)) }
                ChipRow("Accent",
                    listOf("followVibe" to "Follow vibe", "fixed" to "Fixed"),
                    settings.accentMode, scale) {
                    onSettings(settings.copy(accentMode = it)) }
                if (settings.accentMode == "fixed") {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.horizontalScroll(
                            rememberScrollState())) {
                        FixedAccents.forEach { (id, label, color) ->
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(
                                    Modifier.size(48.dp).clip(CircleShape)
                                        .semantics {
                                            role = Role.Button
                                            contentDescription =
                                                label + " accent" +
                                                if (settings.fixedAccent == id)
                                                    ", selected" else ""
                                        }
                                        .background(color)
                                        .border(
                                            if (settings.fixedAccent == id) 3.dp else 1.dp,
                                            if (settings.fixedAccent == id) ConceptText
                                            else GlassBorder, CircleShape)
                                        .clickable {
                                            onSettings(settings.copy(fixedAccent = id))
                                        })
                                Text(label, color = ConceptMuted, fontSize = 9.sp,
                                    maxLines = 1)
                            }
                        }
                    }
                }
                ChipRow("Smoke background",
                    listOf("full" to "Full", "subtle" to "Subtle", "off" to "Off"),
                    settings.smokeMode, scale) {
                    onSettings(settings.copy(smokeMode = it)) }
                Text("Real wispy smoke, drifting up like someone's smoking. " +
                    "Subtle is gentler on battery.",
                    color = ConceptMuted, fontSize = (11f * scale).sp)
                ChipRow("3D depth",
                    listOf("off" to "Off", "subtle" to "Subtle",
                        "full" to "Full", "ultra" to "Ultra"),
                    DepthLogic.normalizeIntensity(settings.depthIntensity), scale) {
                    onSettings(settings.copy(depthIntensity = it,
                        depthUltraMigrated = true))
                    depthFeedback = when (it) {
                        "off" -> "3D depth off — flat look, static shading only."
                        "subtle" -> "3D depth subtle — gentle tilt and parallax."
                        "full" -> "3D depth full — tilt your phone or drag Bud."
                        else -> "Ultra 3D on — drag to orbit Bud's lounge."
                    }
                }
                Text("Adaptive quality: " +
                    UltraLogic.adaptiveLabel(adaptiveLevelState.intValue) +
                    ". If frames run long, particles ease off on their " +
                    "own — your setting above never changes.",
                    color = ConceptMuted, fontSize = (11f * scale).sp)
                if (depthFeedback.isNotBlank()) Text(depthFeedback,
                    color = accent, fontSize = (12f * scale).sp,
                    fontWeight = FontWeight.Bold)
                Text("Ultra orbits Bud's lounge scene, spins the " +
                    "roulette wheel and gives every tool a 3D hero. " +
                    "Off keeps the flat look; Subtle is gentler on " +
                    "battery. Applies right away, sticks after restart.",
                    color = ConceptMuted, fontSize = (11f * scale).sp)
                SliderRow("Text size", "${(settings.textScale * 100).toInt()}%",
                    settings.textScale, 0.85f..1.3f, scale) {
                    onSettings(settings.copy(textScale = it)) }
            }

            SettingsSection("Sesh, Stash & Alerts", "🌿",
                "default method dose increment auto deduct edible timer checkin " +
                    "hydration wind down reminders alerts budget sesh card template privacy",
                query, accent, scale) {
                ChipRow("Default method",
                    listOf("flower", "vape", "edible", "dab", "other")
                        .map { it to it.replaceFirstChar { c -> c.uppercase() } },
                    settings.defaultMethod, scale) {
                    onSettings(settings.copy(defaultMethod = it)) }
                SliderRow("Dose increment (grams)",
                    "%.1fg".format(settings.doseIncrementGrams),
                    settings.doseIncrementGrams.toFloat(), 0.1f..2.0f, scale, steps = 18) {
                    onSettings(settings.copy(
                        doseIncrementGrams = (it * 10).toInt() / 10.0)) }
                SliderRow("Dose increment (mg)",
                    "${settings.doseIncrementMg.toInt()}mg",
                    settings.doseIncrementMg.toFloat(), 1f..50f, scale, steps = 48) {
                    onSettings(settings.copy(doseIncrementMg = it.toInt().toDouble())) }
                SwitchRow("Auto-deduct from stash",
                    "Pre-select a stash item when logging a dose so grams come off it.",
                    settings.autoDeductStash, scale) {
                    onSettings(settings.copy(autoDeductStash = it)) }
                SliderRow("Edible wait timer default",
                    "${settings.edibleTimerMinutes} min",
                    settings.edibleTimerMinutes.toFloat(), 15f..360f, scale, steps = 22) {
                    onSettings(settings.copy(edibleTimerMinutes = it.toInt())) }
                SliderRow("Daily check-in prompt hour",
                    "%02d:00".format(settings.checkinPromptHour),
                    settings.checkinPromptHour.toFloat(), 0f..23f, scale, steps = 22) {
                    onSettings(settings.copy(checkinPromptHour = it.toInt())) }
                SwitchRow("Hydration reminders",
                    "During an active sesh only, every couple of hours — " +
                        "never in quiet hours.",
                    settings.hydrationReminders, scale) {
                    onSettings(settings.copy(hydrationReminders = it)) }
                SliderRow("Hydration quiet hours start",
                    "%02d:00".format(settings.hydrationQuietStartHour),
                    settings.hydrationQuietStartHour.toFloat(), 0f..23f,
                    scale, steps = 22) {
                    onSettings(settings.copy(
                        hydrationQuietStartHour = it.toInt())) }
                SliderRow("Hydration quiet hours end",
                    "%02d:00".format(settings.hydrationQuietEndHour),
                    settings.hydrationQuietEndHour.toFloat(), 0f..23f,
                    scale, steps = 22) {
                    onSettings(settings.copy(
                        hydrationQuietEndHour = it.toInt())) }
                SwitchRow("Wind-down reminders",
                    "Nightly nudge to dim the lights and breathe.",
                    settings.windDownReminders, scale) {
                    onSettings(settings.copy(windDownReminders = it)) }
                SliderRow("Wind-down hour",
                    "%02d:00".format(settings.windDownHour),
                    settings.windDownHour.toFloat(), 0f..23f, scale, steps = 22) {
                    onSettings(settings.copy(windDownHour = it.toInt())) }
                SwitchRow("Check-in reminders",
                    "Daily nudge at your check-in prompt hour.",
                    settings.checkinReminders, scale) {
                    onSettings(settings.copy(checkinReminders = it)) }
                SliderRow("Weekly budget",
                    if (settings.weeklyBudget <= 0.0) "Off"
                    else Wave3Logic.moneyLabel(settings.weeklyBudget, settings.currencyCode),
                    settings.weeklyBudget.toFloat(), 0f..300f, scale, steps = 59) {
                    onSettings(settings.copy(
                        weeklyBudget = (it / 5).toInt() * 5.0)) }
                Text("Sesh card", color = ConceptMuted,
                    fontSize = (12f * scale).sp, fontWeight = FontWeight.Bold)
                ChipRow("Template",
                    V2Logic.seshCardTemplates.map { it to it },
                    settings.seshCardTemplate, scale) {
                    onSettings(settings.copy(seshCardTemplate = it)) }
                SwitchRow("Hide mg on sesh card", "Privacy for shared cards.",
                    settings.hideMgOnCard, scale) {
                    onSettings(settings.copy(hideMgOnCard = it)) }
                SwitchRow("Hide strain on sesh card", "Privacy for shared cards.",
                    settings.hideStrainOnCard, scale) {
                    onSettings(settings.copy(hideStrainOnCard = it)) }
            }


            SettingsSection("Ground Me, Units & Safety", "🧘",
                "ground me trusted contact phone auto lock timeout pause auto memory " +
                    "exclude journal stash context units imperial metric currency " +
                    "daily soft cap mg redose buffer shader budget performance quality " +
                    "emergency calm too high",
                query, accent, scale) {
                Text("Ground Me trusted contact", color = ConceptMuted,
                    fontSize = (12f * scale).sp, fontWeight = FontWeight.Bold)
                OutlinedTextField(settings.groundMeContactName,
                    { onSettings(settings.copy(groundMeContactName = it))
                      wave3Feedback = "Contact name saved." },
                    Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Contact name") },
                    placeholder = { Text("e.g. RJ") })
                OutlinedTextField(settings.groundMeContactPhone,
                    { onSettings(settings.copy(groundMeContactPhone = it))
                      wave3Feedback = when {
                          it.isBlank() -> "Contact phone cleared."
                          Wave3Logic.normalizeContactPhone(it).isNotBlank() ->
                              "Contact phone saved — stays on this phone, never synced."
                          else -> "That phone number doesn't look complete yet."
                      } },
                    Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Contact phone — stays on this phone") },
                    placeholder = { Text("+1 555 010 1234") },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Phone))
                Text("Ground Me only opens your messaging/share app when " +
                    "you tap — nothing ever sends automatically.",
                    color = ConceptMuted, fontSize = (11f * scale).sp)
                HorizontalDivider(color = GlassBorder)
                ChipRow("Auto-lock after background",
                    listOf(0, 1, 5, 15, 30, 60, 120).map {
                        it.toString() to Wave3Logic.autoLockLabel(it) },
                    settings.autoLockTimeoutMinutes.toString(), scale) {
                    val mins = it.toIntOrNull() ?: 5
                    onSettings(settings.copy(autoLockTimeoutMinutes = mins))
                    wave3Feedback = "Auto-lock: relocks after " +
                        Wave3Logic.autoLockLabel(mins).lowercase() +
                        " in the background (app lock itself is under " +
                        "Privacy, Security & Data below)."
                }
                SwitchRow("Pause auto-memory",
                    "SeshBud stops learning new memories until you " +
                        "unpause. Existing memories stay reviewable.",
                    settings.pauseAutoMemory, scale) {
                    onSettings(settings.copy(pauseAutoMemory = it))
                    wave3Feedback = if (it)
                        "Auto-memory paused — chat won't learn new memories."
                    else "Auto-memory resumed."
                }
                SwitchRow("Exclude journal from chat context",
                    "Strain journal stays out of what SeshBud sees in chat.",
                    settings.excludeJournalFromContext, scale) {
                    onSettings(settings.copy(
                        excludeJournalFromContext = it))
                    wave3Feedback = if (it)
                        "Journal excluded from chat context."
                    else "Journal included in chat context again."
                }
                SwitchRow("Exclude stash from chat context",
                    "Stash stays out of what SeshBud sees in chat.",
                    settings.excludeStashFromContext, scale) {
                    onSettings(settings.copy(
                        excludeStashFromContext = it))
                    wave3Feedback = if (it)
                        "Stash excluded from chat context."
                    else "Stash included in chat context again."
                }
                HorizontalDivider(color = GlassBorder)
                ChipRow("Units",
                    listOf("metric" to "Metric (g, °C)",
                        "imperial" to "Imperial (oz, °F)"),
                    Wave3Logic.normalizeUnits(settings.unitsSystem), scale) {
                    onSettings(settings.copy(unitsSystem = it))
                    wave3Feedback = if (it == "imperial")
                        "Imperial units on — stash shows oz, vape shows °F."
                    else "Metric units on — stash shows grams, vape shows °C."
                }
                ChipRow("Currency",
                    listOf("USD", "EUR", "GBP", "CAD", "AUD", "MXN")
                        .map { it to "$it ${Wave3Logic.currencySymbol(it)}" },
                    Wave3Logic.normalizeCurrency(settings.currencyCode),
                    scale) {
                    onSettings(settings.copy(currencyCode = it))
                    wave3Feedback = "Currency set to $it (" +
                        Wave3Logic.currencySymbol(it) +
                        ") for spend labels."
                }
                SliderRow("Daily soft cap (mg)",
                    if (settings.dailySoftCapMg <= 0.0) "Off"
                    else "${Wave3Logic.trimMg(settings.dailySoftCapMg)}mg",
                    settings.dailySoftCapMg.toFloat(), 0f..200f, scale,
                    steps = 39) {
                    val cap = (it / 5).toInt() * 5.0
                    onSettings(settings.copy(dailySoftCapMg = cap))
                    wave3Feedback = if (cap <= 0.0)
                        "Daily soft cap off."
                    else "Daily soft cap ${Wave3Logic.trimMg(cap)}mg — " +
                        "warning only, never blocks logging."
                }
                SliderRow("Edible redose buffer",
                    "${settings.redoseBufferMinutes} min",
                    settings.redoseBufferMinutes.toFloat(), 0f..360f,
                    scale, steps = 23) {
                    val buffer = (it / 15).toInt() * 15
                    onSettings(settings.copy(redoseBufferMinutes = buffer))
                    wave3Feedback = "Redose buffer ${buffer} min past " +
                        "the typical strongest window before the " +
                        "simulator stops warning."
                }
                ChipRow("Shader budget",
                    listOf("auto" to "Auto",
                        "performance" to "Performance",
                        "quality" to "Quality"),
                    Wave3Logic.normalizeShaderBudget(settings.shaderBudget),
                    scale) {
                    onSettings(settings.copy(shaderBudget = it))
                    wave3Feedback = Wave3Logic.shaderBudgetLabel(it) + "."
                }
                Text("Adaptive quality right now: " +
                    UltraLogic.adaptiveLabel(
                        Wave3Logic.effectiveAdaptiveLevel(
                            settings.shaderBudget,
                            adaptiveLevelState.intValue)) +
                    ". Quiet hours and weekly budget live under " +
                    "Sesh, Stash & Alerts above; voice under Voice & " +
                    "Audio; discreet mode and app lock under Privacy " +
                    "below.",
                    color = ConceptMuted, fontSize = (11f * scale).sp)
                if (wave3Feedback.isNotBlank()) Text(wave3Feedback,
                    color = accent, fontSize = (12f * scale).sp,
                    fontWeight = FontWeight.Bold)
            }

            SettingsSection("Privacy, Security & Data", "🔒",
                "export data csv password sign out delete account diagnostics privacy " +
                    "terms legal biometric discreet security gallery storage quota devices " +
                    "passkey passkeys sessions sync offline queue share errors " +
                    "pin lock decoy notes rooms email verify verification",
                query, accent, scale) {
                Text("Email verification", color = ConceptText,
                    fontSize = (14f * scale).sp, fontWeight = FontWeight.Bold)
                EmailVerificationSection(
                    accent = accent, token = emailToken, api = emailApi,
                    emailVerified = emailVerified, scale = scale)
                HorizontalDivider(color = GlassBorder)
                OutlinedButton(onClick = onExport, enabled = !busy) {
                    Text("⬇ Export my data (JSON)", color = accent)
                }
                Text("Downloads everything on your account and opens the share sheet.",
                    color = ConceptMuted, fontSize = (11f * scale).sp)
                Text("Export a spreadsheet (CSV)", color = ConceptText,
                    fontSize = (14f * scale).sp, fontWeight = FontWeight.Bold)
                Text("One file per type; opens the share sheet so you " +
                    "can save it where you like.",
                    color = ConceptMuted, fontSize = (11f * scale).sp)
                Wave2Logic.csvTypes.chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()) {
                        pair.forEach { (type, label) ->
                            OutlinedButton(
                                onClick = { onCsvExport(type) },
                                enabled = !busy,
                                modifier = Modifier.weight(1f)) {
                                Text("$label CSV", color = accent,
                                    fontSize = (12f * scale).sp)
                            }
                        }
                    }
                }
                if (galleryUsageLine.isNotBlank()) {
                    Text("Cloud gallery: $galleryUsageLine",
                        color = ConceptMuted,
                        fontSize = (11f * scale).sp)
                }
                HorizontalDivider(color = GlassBorder)
                Text("Change password", color = ConceptText,
                    fontSize = (14f * scale).sp, fontWeight = FontWeight.Bold)
                Text("Changing your password also signs out your other sessions.",
                    color = ConceptMuted, fontSize = (11f * scale).sp)
                OutlinedTextField(currentPassword, { currentPassword = it },
                    Modifier.fillMaxWidth(), label = { Text("Current password") },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                OutlinedTextField(newPassword, { newPassword = it },
                    Modifier.fillMaxWidth(),
                    label = { Text("New password, 10+ characters") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                Button(onClick = {
                    onChangePassword(currentPassword, newPassword)
                    currentPassword = ""; newPassword = ""
                }, enabled = !busy && currentPassword.isNotBlank() &&
                    newPassword.length >= 10,
                    colors = ButtonDefaults.buttonColors(containerColor = accent,
                        contentColor = Color(0xFF141A15))) {
                    Text("Update password (signs out other sessions)")
                }
                HorizontalDivider(color = GlassBorder)
                SwitchRow("Fingerprint login",
                    if (BiometricLogin.canUse(settingsContext))
                        "Sign in with fingerprint/face instead of your " +
                            "password. Stays available across sign-out; removed " +
                            "when turned off, changing your password, or deleting your account."
                    else "No strong fingerprint/face enrolled on this phone.",
                    bioLoginOn, scale) { enabled ->
                    if (enabled) {
                        if (BiometricLogin.canUse(settingsContext)) {
                            onEnableBiometricLogin { ok -> bioLoginOn = ok }
                        }
                    } else {
                        BiometricLogin.disable(settingsContext)
                        bioLoginOn = false
                    }
                }
                SwitchRow("App lock (biometric / PIN)",
                    if (biometricAvailable(settingsContext))
                        "Fingerprint/face or device credential, PIN fallback."
                    else "PIN unlock (no biometrics on this device).",
                    settings.appLockEnabled, scale) { enabled ->
                    if (enabled && !hasPin && !biometricAvailable(settingsContext)) {
                        pinStatus = "Set a PIN below first, then turn the lock on."
                    } else {
                        onSettings(settings.copy(appLockEnabled = enabled))
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(pinDraft,
                        { pinDraft = it.filter { c -> c.isDigit() }.take(8) },
                        Modifier.weight(1f), singleLine = true,
                        label = { Text(if (hasPin) "Change PIN (4–8 digits)"
                            else "Set PIN (4–8 digits)") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.NumberPassword))
                    Button(enabled = V2Logic.isValidPin(pinDraft), onClick = {
                        // 2.8.0 Stage B: real and decoy PINs must
                        // differ, whichever is set second.
                        val pinError = StageBLogic.realPinSetupError(
                            pinDraft,
                            DecoyStore.hasPin(settingsContext) &&
                                DecoyStore.verifyPin(
                                    settingsContext, pinDraft))
                        if (pinError != null) {
                            pinStatus = pinError
                        } else if (AppLockStore.setPin(
                                settingsContext, pinDraft)) {
                            hasPin = true; pinDraft = ""
                            pinStatus = "PIN saved (stored hashed, on this device only)."
                        } else pinStatus = "PIN must be 4–8 digits."
                    }, colors = ButtonDefaults.buttonColors(
                        containerColor = accent, contentColor = Color(0xFF141A15))) {
                        Text("Save PIN")
                    }
                }
                if (hasPin) {
                    OutlinedButton(onClick = {
                        AppLockStore.clearPin(settingsContext)
                        // The decoy PIN only exists behind a real
                        // PIN; removing the real one removes it too
                        // (decoy notes stay on the device).
                        DecoyStore.clearPin(settingsContext)
                        hasPin = false
                        if (!biometricAvailable(settingsContext)) {
                            onSettings(settings.copy(appLockEnabled = false))
                        }
                        pinStatus = "PIN removed."
                    }) { Text("Remove PIN", color = Color(0xFFD89A8A)) }
                }
                if (pinStatus.isNotBlank()) Text(pinStatus, color = accent,
                    fontSize = (11f * scale).sp)
                // 2.8.0 Stage B: decoy PIN + notes (behind real auth).
                StageBDecoySettingsSection(
                    accent = accent, scale = scale, hasRealPin = hasPin)
                SwitchRow("Discreet mode",
                    "Neutral \"Daily Notes\" icon + generic notifications. " +
                        "Launcher icon swaps shortly after toggling.",
                    settings.discreetMode, scale) { enabled ->
                    DiscreetMode.apply(settingsContext, enabled)
                    onSettings(settings.copy(discreetMode = enabled))
                }
                // 2.8.0 chunk 3: Wear OS companion status (honest:
                // last dose received, or how pairing works). The
                // watch holds no sign-in; doses queue on this phone.
                Text(WearSyncStatus.statusLine(settingsContext),
                    color = accent, fontSize = (11f * scale).sp)
                // 2.7.0 Stage A: sync status + retry, passkeys &
                // sessions, diagnostics share (user-initiated only).
                if (stageASyncLines.isNotEmpty()) {
                    StageASyncStatusSection(
                        accent = accent, scale = scale,
                        lines = stageASyncLines,
                        retryEnabled = !busy,
                        onRetrySync = onRetrySync)
                }
                StageAPasskeysSessionsSection(
                    accent = accent, scale = scale,
                    busy = stageAPasskeyBusy,
                    status = stageAPasskeyStatus,
                    passkeys = stageAPasskeys,
                    sessions = stageASessions,
                    loaded = stageAPasskeysLoaded,
                    onCreatePasskey = onCreatePasskey,
                    onRefresh = onRefreshPasskeysSessions,
                    onRevokePasskey = onRevokePasskey,
                    onRevokeSession = onRevokeSession,
                    onRevokeOtherSessions = onRevokeOtherSessions)
                StageADiagnosticsShareSection(
                    accent = accent, scale = scale,
                    entryCount = diagnosticsEntryCount,
                    onShare = onShareDiagnostics)
                OutlinedButton(onClick = onDiagnostics, enabled = !busy) {
                    Text("🩺 Diagnostics (/ready)", color = accent)
                }
                if (diagnostics.isNotBlank()) {
                    Surface(color = GlassPanel, shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, GlassBorder),
                        modifier = Modifier.fillMaxWidth()) {
                        Text(diagnostics, color = ConceptMuted,
                            fontFamily = FontFamily.Monospace, fontSize = 11.sp,
                            modifier = Modifier.padding(10.dp))
                    }
                }
                Text("About SeshBudAI " + BuildConfig.VERSION_NAME,
                    color = accent, fontSize = (14f * scale).sp,
                    fontWeight = FontWeight.Bold)
                Text("What's new in 3.0.2: the N3xUs brand retheme — " +
                    "matte emerald, antique gold, cream, and " +
                    "charcoal-green everywhere; the neon lime is " +
                    "gone, the smoke and Bud orb keep their look. " +
                    "3.0.1 was the haptics fix. " +
                    "3.0.0 was the final consolidation of " +
                    "Waves 1-3 and Stages A-C — contract and " +
                    "correctness fixes, hardening and privacy, " +
                    "Ground Me / onset simulator / cure log / COA, " +
                    "Room local-first store with dose idempotency, " +
                    "passkeys and session manager, ephemeral sesh " +
                    "rooms, decoy PIN, widgets, Quick Settings " +
                    "tiles, Wear OS companion, terpene fingerprint " +
                    "and menu ranking, soundscapes, QR/PDF COA, " +
                    "email verification, and full Web parity. " +
                    "Server-backed features activate after the " +
                    "server update; the app says so plainly until " +
                    "then and everything local keeps working.",
                    color = ConceptMuted, fontSize = (12f * scale).sp)
                OutlinedButton(onClick = { showPrivacy = true }) {
                    Text("Read privacy & terms summary", color = accent)
                }
                OutlinedButton(
                    onClick = { confirmSignOutAll = true },
                    enabled = !busy) {
                    Text("Sign out all other devices", color = accent)
                }
                Text("Keeps this phone signed in; every other " +
                    "session has to sign in again.",
                    color = ConceptMuted, fontSize = (11f * scale).sp)
                OutlinedButton(onClick = onSignOut, enabled = !busy,
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = Color(0xFFD89A8A))) {
                    Text("🚪 Sign out")
                }
                HorizontalDivider(color = Color(0xFF704747))
                Text("Delete account", color = Color(0xFFD89A8A),
                    fontSize = (14f * scale).sp, fontWeight = FontWeight.Bold)
                Text("Permanently deletes your account, conversations, memories, " +
                    "journal, sesh logs and stash. This cannot be undone.",
                    color = ConceptMuted, fontSize = (12f * scale).sp)
                OutlinedButton(onClick = { confirmDelete = true }, enabled = !busy,
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = Color(0xFFD89A8A))) {
                    Text("Delete my account")
                }
            }
            Spacer(Modifier.height(28.dp))
        }
    }
    if (showPrivacy) {
        AlertDialog(
            onDismissRequest = { showPrivacy = false },
            title = { Text("Privacy & Terms") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("SeshBud AI is for adults 21 and older.\n\n" +
                        "What we store: your email, a hashed password, profile and " +
                        "settings preferences, conversations, memories (including " +
                        "auto-memory, which you can switch off), strain journal, sesh " +
                        "sessions, dose logs, check-ins, stash entries, T-break plans, " +
                        "cure logs, and cloud gallery images. Passkey public keys " +
                        "and email-verification status are stored if you use them; " +
                        "sesh rooms store only the display name you choose and " +
                        "messages you explicitly post, and expire within 24 " +
                        "hours. Decoy notes and your Ground Me contact phone " +
                        "stay on this device only; the Wear OS companion holds " +
                        "no account token and syncs through this phone.\n\n" +
                        "What we never do: sell your data or ship AI provider keys in " +
                        "the app.\n\n" +
                        "AI replies are generated by third-party models through our " +
                        "server and may be wrong. SeshBud is not a medical, legal, or " +
                        "financial professional. Never drive impaired.\n\n" +
                        "Export everything above from Settings, or delete individual " +
                        "memories, all memories, cloud images, or your entire account " +
                        "at any time.")
                }
            },
            confirmButton = {
                TextButton(onClick = { showPrivacy = false }) { Text("Close") }
            }
        )
    }
    if (confirmSignOutAll) {
        AlertDialog(
            onDismissRequest = { confirmSignOutAll = false },
            title = { Text("Sign out all other devices?") },
            text = {
                Text("Every other phone, tablet and browser signed " +
                    "in to your account will be signed out. This " +
                    "phone stays signed in.")
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmSignOutAll = false
                    onSignOutAll()
                }, enabled = !busy) {
                    Text("Sign out others", color = accent)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmSignOutAll = false }) {
                    Text("Cancel")
                }
            }
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false; deletePassword = "" },
            title = { Text("Permanently delete account?") },
            text = {
                Column {
                    Text("This permanently erases your account, chat history, and " +
                        "saved memories.")
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(deletePassword, { deletePassword = it },
                        label = { Text("Enter your password to confirm") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    onDeleteAccount(deletePassword)
                    deletePassword = ""
                }, enabled = !busy && deletePassword.isNotBlank()) {
                    Text("Delete permanently", color = Color(0xFFC97A6B))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false; deletePassword = "" }) {
                    Text("Cancel")
                }
            }
        )
    }
}
