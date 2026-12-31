package com.seshbud.ai

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 2.2.0 — pure logic for the design-showcase merge (themes, Vibe Dial,
 * Bud personas, mood history, Study Pomodoro). No Android/Compose types
 * so every rule here is JVM unit-testable.
 *
 * Juan's hard rule applies to every token below: NO purple, NO blue.
 * The showcase's Midnight/Daylight lavender tokens were recolored into
 * the emerald/gold/cream/amber/lime family; Lounge and Study were
 * already compliant and keep their showcase values.
 */
internal object ShowcaseLogic {

    // --- Themes ---------------------------------------------------------

    data class ThemeTokens(
        val id: String,
        val label: String,
        val tagline: String,
        val bg: Long,
        val bgElevated: Long,
        val accent: Long,
        val accentInk: Long,
        val secondary: Long,
        val text: Long,
        val textMuted: Long,
        val serifDisplay: Boolean,
        val isLight: Boolean,
        /** Fixed-accent id applied when the theme is picked, so the
         *  switch is visible app-wide right away. */
        val fixedAccentId: String
    )

    val themes: List<ThemeTokens> = listOf(
        ThemeTokens(
            id = "midnight", label = "Midnight",
            tagline = "Emerald-black, electric lime, gold",
            // Showcase Midnight recolored: purple bg/lavender ->
            // emerald-black bg + gold secondary. Lime accent kept.
            bg = 0xFF07130BL, bgElevated = 0xFF12291AL,
            accent = 0xFFD4FF3AL, accentInk = 0xFFD4FF3AL,
            secondary = 0xFFF5C542L,
            text = 0xFFF5F3E8L, textMuted = 0xFFA8C3A0L,
            serifDisplay = false, isLight = false, fixedAccentId = "lime"
        ),
        ThemeTokens(
            id = "daylight", label = "Daylight",
            tagline = "Warm cream paper, lime + mustard",
            // Showcase Daylight recolored: lavender glows -> mustard.
            bg = 0xFFF7F4ECL, bgElevated = 0xFFFFFFFFL,
            accent = 0xFFA6E22EL, accentInk = 0xFF4E7A00L,
            secondary = 0xFFE8B04AL,
            text = 0xFF171A12L, textMuted = 0xFF6B6A55L,
            serifDisplay = false, isLight = true, fixedAccentId = "bud"
        ),
        ThemeTokens(
            id = "lounge", label = "Lounge",
            tagline = "Forest green, mustard gold, serif",
            // Showcase Lounge, unchanged (already compliant).
            bg = 0xFF14261CL, bgElevated = 0xFF1E3527L,
            accent = 0xFFE8B04AL, accentInk = 0xFFF0BD55L,
            secondary = 0xFFF3E6C8L,
            text = 0xFFF8EEDBL, textMuted = 0xFFBDB396L,
            serifDisplay = true, isLight = false, fixedAccentId = "gold"
        ),
        ThemeTokens(
            id = "study", label = "Study",
            tagline = "Near-black focus, electric lime",
            // Showcase Study, unchanged except neutrals warmed a touch
            // so no token leans blue.
            bg = 0xFF0A0A0AL, bgElevated = 0xFF151513L,
            accent = 0xFFD4FF3AL, accentInk = 0xFFD4FF3AL,
            secondary = 0xFFE8E8E0L,
            text = 0xFFF7F7F2L, textMuted = 0xFF8E8E84L,
            serifDisplay = false, isLight = false, fixedAccentId = "lime"
        )
    )

    fun themeById(id: String): ThemeTokens? = themes.firstOrNull { it.id == id }

    fun isShowcaseTheme(id: String): Boolean = themeById(id) != null

    /**
     * Graceful migration of pre-2.2 color modes. Dark -> Midnight and
     * Light -> Daylight (the showcase equivalents); OLED and System are
     * kept as classic extras; showcase ids pass through; anything else
     * falls back to Midnight.
     */
    fun migrateColorMode(raw: String): String = when (raw.trim().lowercase()) {
        "midnight", "daylight", "lounge", "study", "oled", "system" ->
            raw.trim().lowercase()
        "light" -> "daylight"
        else -> "midnight" // "dark" and unknown legacy values
    }

    /**
     * The deployed 2.1.0 backend only accepts dark|oled|light|system in
     * settings.colorMode (strict schema). Map showcase themes to their
     * nearest legacy value for the sync payload so a 2.2 client never
     * breaks settings sync against the live backend. The real theme
     * choice persists locally and in the updated backend schema.
     */
    fun legacyColorModeForSync(id: String): String = when (id) {
        "daylight", "light" -> "light"
        "oled" -> "oled"
        "system" -> "system"
        else -> "dark" // midnight, lounge, study, dark
    }

    // --- Palette audit (no purple / no blue) ----------------------------

    /** HSV hue in degrees [0,360), or -1 for achromatic colors. */
    fun hueDegrees(argb: Long): Double {
        val r = ((argb shr 16) and 0xFF).toDouble() / 255.0
        val g = ((argb shr 8) and 0xFF).toDouble() / 255.0
        val b = (argb and 0xFF).toDouble() / 255.0
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val delta = maxC - minC
        if (delta < 0.0001) return -1.0
        val hue = when (maxC) {
            r -> 60.0 * (((g - b) / delta) % 6.0)
            g -> 60.0 * ((b - r) / delta + 2.0)
            else -> 60.0 * ((r - g) / delta + 4.0)
        }
        return if (hue < 0) hue + 360.0 else hue
    }

    fun saturation(argb: Long): Double {
        val r = ((argb shr 16) and 0xFF).toDouble() / 255.0
        val g = ((argb shr 8) and 0xFF).toDouble() / 255.0
        val b = (argb and 0xFF).toDouble() / 255.0
        val maxC = max(r, max(g, b))
        if (maxC < 0.0001) return 0.0
        return (maxC - min(r, min(g, b))) / maxC
    }

    /**
     * True when a color reads as blue/purple: hue in the cyan->blue->
     * purple->magenta band with enough saturation to actually show.
     * Near-neutral creams/greys (low saturation) never count.
     */
    fun isPurpleOrBlue(argb: Long): Boolean {
        if (saturation(argb) < 0.12) return false
        val hue = hueDegrees(argb)
        return hue in 175.0..330.0
    }

    fun themeTokenColors(theme: ThemeTokens): List<Long> = listOf(
        theme.bg, theme.bgElevated, theme.accent, theme.accentInk,
        theme.secondary, theme.text, theme.textMuted
    )

    // --- Vibe Dial math ---------------------------------------------------

    fun normalizeDeg(deg: Float): Float {
        var d = deg % 360f
        if (d < 0f) d += 360f
        return d
    }

    /** Shortest signed delta from [from] to [to], in (-180, 180]. */
    fun shortestDeltaDeg(from: Float, to: Float): Float {
        var delta = normalizeDeg(to - from)
        if (delta > 180f) delta -= 360f
        return delta
    }

    /** Dial rotation (degrees) that centers detent [index] at the top. */
    fun detentRotationDeg(index: Int, count: Int): Float {
        require(count > 0)
        return normalizeDeg(index * 360f / count)
    }

    /** Nearest detent index for a dial rotation, wrapping around. */
    fun nearestDetent(rotationDeg: Float, count: Int): Int {
        require(count > 0)
        val step = 360f / count
        val idx = (normalizeDeg(rotationDeg) / step).roundToInt()
        return ((idx % count) + count) % count
    }

    /**
     * Rotation to animate to when selecting [index] from the current
     * rotation: the equivalent angle reached by the shortest path, so
     * the dial never spins the long way around (wrap animation).
     */
    fun rotationForSelection(currentDeg: Float, index: Int, count: Int): Float =
        currentDeg + shortestDeltaDeg(currentDeg, detentRotationDeg(index, count))

    /** Next/previous detent with wrap, for the accessible steppers. */
    fun steppedDetent(index: Int, step: Int, count: Int): Int {
        require(count > 0)
        return (((index + step) % count) + count) % count
    }

    // --- Bud personas -----------------------------------------------------

    data class BudPersona(
        val id: String,
        val label: String,
        val tagline: String,
        /** Persona value the deployed backend already accepts. */
        val backendPersona: String,
        val voiceSpeed: Float,
        val voicePitch: Float,
        val defaultReplyLength: String // brief|balanced|detailed
    )

    val budPersonas: List<BudPersona> = listOf(
        BudPersona(
            id = "chillBud", label = "Chill Bud",
            tagline = "Mellow, reassuring, zero lectures",
            backendPersona = "chill",
            voiceSpeed = 0.92f, voicePitch = 0.95f,
            defaultReplyLength = "balanced"
        ),
        BudPersona(
            id = "hypeBud", label = "Hype Bud",
            tagline = "Quick wit, big energy, playful roasts",
            backendPersona = "comedian",
            voiceSpeed = 1.08f, voicePitch = 1.08f,
            defaultReplyLength = "brief"
        ),
        BudPersona(
            id = "sageBud", label = "Sage Bud",
            tagline = "Calm coach energy, clear next steps",
            backendPersona = "coach",
            voiceSpeed = 0.98f, voicePitch = 0.90f,
            defaultReplyLength = "detailed"
        )
    )

    fun budPersonaById(id: String): BudPersona? =
        budPersonas.firstOrNull { it.id == id }

    /** Which Bud persona a backend persona corresponds to ("" = classic). */
    fun budPersonaIdForBackend(backendPersona: String): String = when (backendPersona) {
        "chill" -> "chillBud"
        "comedian" -> "hypeBud"
        "coach" -> "sageBud"
        else -> ""
    }

    fun normalizeReplyLength(raw: String): String = when (raw) {
        "brief", "detailed" -> raw
        else -> "balanced"
    }

    // --- Quick reactions ----------------------------------------------------

    /** label -> message actually sent when the chip is tapped. */
    val quickReactions: List<Pair<String, String>> = listOf(
        "🔥 That hits" to "🔥 That hits.",
        "😂" to "😂",
        "💚 Love that" to "💚 Love that.",
        "🤔 Tell me more" to "Tell me more about that."
    )

    // --- Mood history -------------------------------------------------------

    /** Days since civil epoch (Howard Hinnant's algorithm), pure. */
    fun epochDay(year: Int, month: Int, day: Int): Long {
        val y = if (month <= 2) year - 1 else year
        val era = (if (y >= 0) y else y - 399) / 400
        val yoe = (y - era * 400).toLong()
        val mp = ((month + 9) % 12).toLong()
        val doy = (153 * mp + 2) / 5 + day - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146097L + doe - 719468L
    }

    /** Parse the yyyy-MM-dd prefix of an ISO date/datetime, or null. */
    fun epochDayOfIso(iso: String): Long? {
        if (iso.length < 10) return null
        val y = iso.substring(0, 4).toIntOrNull() ?: return null
        val m = iso.substring(5, 7).toIntOrNull() ?: return null
        val d = iso.substring(8, 10).toIntOrNull() ?: return null
        if (m !in 1..12 || d !in 1..31) return null
        return epochDay(y, m, d)
    }

    data class MoodDay(val epochDay: Long, val mood: Int?)

    /**
     * The last 7 days ending [todayEpochDay], oldest first, with the
     * real check-in mood for each day (null = no check-in that day).
     * [checkins] is (ISO day, mood 1..5); later entries win per day.
     */
    fun moodStrip(
        checkins: List<Pair<String, Int>>,
        todayEpochDay: Long
    ): List<MoodDay> {
        val byDay = mutableMapOf<Long, Int>()
        for ((iso, mood) in checkins) {
            val day = epochDayOfIso(iso) ?: continue
            if (mood in 1..5) byDay[day] = mood
        }
        return (6 downTo 0).map { back ->
            val day = todayEpochDay - back
            MoodDay(day, byDay[day])
        }
    }

    val moodFilters = listOf("All", "Low days", "Steady", "Great days")

    /**
     * Whether a conversation last touched on a day with [mood]
     * (null = no check-in that day) passes a mood filter chip.
     * Non-All filters only match days that actually have that mood,
     * so filtering never invents data.
     */
    fun moodFilterMatches(filter: String, mood: Int?): Boolean = when (filter) {
        "Low days" -> mood != null && mood <= 2
        "Steady" -> mood == 3
        "Great days" -> mood != null && mood >= 4
        else -> true // "All"
    }

    /** Mood recorded on the day an ISO timestamp falls on, if any. */
    fun moodOnIsoDay(
        iso: String,
        checkins: List<Pair<String, Int>>
    ): Int? {
        val day = epochDayOfIso(iso) ?: return null
        var found: Int? = null
        for ((checkinIso, mood) in checkins) {
            if (epochDayOfIso(checkinIso) == day && mood in 1..5) found = mood
        }
        return found
    }

    /** History section label for a conversation, by recency. */
    fun historyGroup(updatedIso: String, todayEpochDay: Long): String {
        val day = epochDayOfIso(updatedIso) ?: return "Earlier"
        return when (todayEpochDay - day) {
            0L -> "Today"
            1L -> "Yesterday"
            in 2L..7L -> "This week"
            else -> "Earlier"
        }
    }

    // --- Study Pomodoro -----------------------------------------------------

    data class Pomodoro(
        val totalSeconds: Int = 25 * 60,
        val remainingSeconds: Int = 25 * 60,
        val running: Boolean = false,
        val completed: Boolean = false
    ) {
        fun toggled(): Pomodoro = when {
            completed -> Pomodoro(totalSeconds, totalSeconds, running = true)
            remainingSeconds <= 0 -> Pomodoro(totalSeconds, totalSeconds, running = true)
            else -> copy(running = !running)
        }

        fun reset(): Pomodoro = Pomodoro(totalSeconds, totalSeconds)

        fun withDuration(minutes: Int): Pomodoro {
            val total = minutes.coerceIn(1, 180) * 60
            return Pomodoro(total, total)
        }

        /** Advance [seconds]; completion is a plain, explicit state. */
        fun ticked(seconds: Int = 1): Pomodoro {
            if (!running || completed || seconds <= 0) return this
            val left = remainingSeconds - seconds
            return if (left <= 0) copy(
                remainingSeconds = 0, running = false, completed = true
            ) else copy(remainingSeconds = left)
        }

        val progress: Float
            get() = if (totalSeconds <= 0) 0f
            else (1f - remainingSeconds.toFloat() / totalSeconds)
                .coerceIn(0f, 1f)

        val label: String
            get() = "%d:%02d".format(
                remainingSeconds / 60, abs(remainingSeconds % 60))
    }

    // --- Onboarding ---------------------------------------------------------

    /**
     * Welcome shows once (first run of 2.2.0 / new account), only after
     * the 21+ gate and sign-in, and never again once seen/skipped.
     */
    fun shouldShowOnboarding(
        seen: Boolean,
        ageConfirmed: Boolean,
        signedIn: Boolean,
        appLocked: Boolean
    ): Boolean = !seen && ageConfirmed && signedIn && !appLocked
}
