package com.seshbud.ai

import kotlin.math.exp
import kotlin.math.floor

/** Pure helpers kept free of Android APIs so they can be unit-tested on the JVM. */
internal object SeshBudLogic {
    val personas = listOf("classic", "comedian", "chill", "coach")

    fun buildApiUrl(baseUrl: String, path: String): String =
        baseUrl.trimEnd('/') + if (path.startsWith("/")) path else "/$path"

    fun isValidPassword(password: String): Boolean = password.length in 10..128

    fun isValidEmail(email: String): Boolean {
        val trimmed = email.trim()
        return trimmed.length in 3..254 && trimmed.count { it == '@' } == 1 &&
            trimmed.substringBefore('@').isNotBlank() &&
            trimmed.substringAfter('@').contains('.')
    }

    // --- 1.7.0 web port: vibes (mirrors web/index.html VIBES) -------------

    data class Vibe(val name: String, val emoji: String, val hue: Int, val persona: String, val greeting: String)

    val vibes = listOf(
        Vibe("Chill", "🌿", 140, "chill",
            "Easy does it. We're keeping this one mellow. What's the plan, friend?"),
        Vibe("Creative", "🎨", 45, "classic",
            "Ooh, creative mode. Let's chase some ideas. Music, art, or a wild shower thought?"),
        Vibe("Munchies", "🍕", 32, "comedian",
            "The munchies have entered the chat. Sweet, salty, or both? Be honest."),
        Vibe("Sleepy", "🌙", 18, "chill",
            "Winding down. Lights low, pace slow. Want the wind-down mode from the Toolkit?"),
        Vibe("Social", "🫂", 8, "comedian",
            "Party's on. Want game ideas, a vibe check for the group, or a host checklist?")
    )

    fun vibeAt(index: Int): Vibe = vibes[index.coerceIn(0, vibes.size - 1)]

    // --- onset curve estimate (same windows as web) ------------------------

    /** method -> (peak minutes after dose, sigma minutes) */
    val onsetWindows = mapOf(
        "flower" to (20 to 40),
        "vape" to (15 to 32),
        "dab" to (10 to 26),
        "edible" to (90 to 80),
        "other" to (30 to 50)
    )

    /**
     * Relative level at [atMs] from doses given as (method, loggedAtMs).
     * [peakOverrides] carries 2.0 personalized peak minutes per method,
     * learned from Feeling-it / Peaking calibration taps.
     */
    fun onsetLevel(
        doses: List<Pair<String, Long>>, atMs: Long,
        peakOverrides: Map<String, Int> = emptyMap()
    ): Double =
        doses.sumOf { (method, loggedAtMs) ->
            if (atMs < loggedAtMs) return@sumOf 0.0
            val (defaultPeakMin, sigmaMin) =
                onsetWindows[method] ?: onsetWindows.getValue("other")
            val peakMin = peakOverrides[method] ?: defaultPeakMin
            val peakMs = loggedAtMs + peakMin * 60_000L
            val x = (atMs - peakMs).toDouble() / (sigmaMin * 60_000.0)
            exp(-x * x)
        }

    fun onsetPhase(
        doses: List<Pair<String, Long>>, nowMs: Long,
        peakOverrides: Map<String, Int> = emptyMap()
    ): String {
        if (doses.isEmpty()) return "Log a dose and I'll sketch where you're at. Rough estimate only — your body, your call."
        val cur = onsetLevel(doses, nowMs, peakOverrides)
        val soon = onsetLevel(doses, nowMs + 15 * 60_000L, peakOverrides)
        val phase = when {
            cur < 0.08 -> "barely started — give it time"
            soon > cur * 1.05 -> "rising 📈"
            soon < cur * 0.92 -> "coming down 🌙"
            else -> "peaking ✨"
        }
        return "Estimate: you're $phase (from ${doses.size} dose${if (doses.size > 1) "s" else ""} today). Not medical advice."
    }

    // --- tolerance meter (same formula as web) -----------------------------

    fun tolerancePct(dosesLast7Days: Int, sessionsThisWeek: Int): Int =
        minOf(100, (dosesLast7Days * 8 + sessionsThisWeek * 6).coerceAtLeast(0))

    fun toleranceLabel(pct: Int): String = when {
        pct < 25 -> "🌱 Low"
        pct < 55 -> "🌿 Building"
        pct < 85 -> "🔥 High"
        else -> "🌶️ Spicy"
    }

    // --- T-break planner (same math as web) --------------------------------

    /** Returns (currentDay, daysLeft) or null when no T-break is planned. */
    fun tbreakProgress(targetDays: Int?, startedAtMs: Long?, nowMs: Long): Pair<Int, Int>? {
        if (targetDays == null || startedAtMs == null || targetDays < 1) return null
        val day = floor((nowMs - startedAtMs).toDouble() / 86_400_000.0).toInt() + 1
        val left = targetDays - day + 1
        return day to left
    }

    fun tbreakLabel(targetDays: Int?, startedAtMs: Long?, nowMs: Long): String {
        val (day, left) = tbreakProgress(targetDays, startedAtMs, nowMs)
            ?: return "No T-break planned."
        val target = targetDays!!
        return if (left > 0)
            "T-break day ${minOf(day, target)} of $target — $left day${if (left == 1) "" else "s"} to go. You got this. 💪"
        else
            "T-break complete ($target days)! First sesh back: start low. 🌿"
    }
}
