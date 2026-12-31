package com.seshbud.ai

/**
 * 2.5.0 Wave 2 — pure logic for gallery thumbs/quota, password reset,
 * CSV export, memory review, and the 3D frame/particle budget.
 * Map-based (org.json cannot run in local unit tests), no Android APIs.
 * Palette note: no colors live here; UI copy avoids blue/purple emoji.
 */
internal object Wave2Logic {

    // --- Gallery list / usage / quota -----------------------------------

    data class GalleryUsage(
        val count: Long, val bytes: Long,
        val maxCount: Long, val maxBytes: Long
    )

    private fun longOf(value: Any?): Long? = when (value) {
        is Number -> value.toLong()
        is String -> value.trim().toLongOrNull()
        else -> null
    }

    /** Parse the `usage` object of GET /v1/gallery; null on the live
     *  2.1.0 backend (field absent) — callers must not invent a quota. */
    fun parseUsageMap(result: Map<String, Any?>): GalleryUsage? {
        @Suppress("UNCHECKED_CAST")
        val usage = result["usage"] as? Map<String, Any?> ?: return null
        val count = longOf(usage["count"]) ?: return null
        val bytes = longOf(usage["bytes"]) ?: return null
        val maxCount = longOf(usage["maxCount"]) ?: return null
        val maxBytes = longOf(usage["maxBytes"]) ?: return null
        if (count < 0 || bytes < 0 || maxCount <= 0 || maxBytes <= 0) {
            return null
        }
        return GalleryUsage(count, bytes, maxCount, maxBytes)
    }

    /** "245 KB" / "1.5 MB" / "2 GB" — one decimal, trimmed. */
    fun formatBytes(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        if (safe < 1024L) return "$safe B"
        val units = listOf("KB", "MB", "GB", "TB")
        var value = safe.toDouble()
        var unit = "B"
        for (u in units) {
            value /= 1024.0
            unit = u
            if (value < 1024.0) break
        }
        val rounded = Math.round(value * 10.0) / 10.0
        val text = if (rounded == Math.floor(rounded)) {
            rounded.toLong().toString()
        } else {
            rounded.toString()
        }
        return "$text $unit"
    }

    /** "12 of 1000 images · 3.4 MB of 2 GB". */
    fun formatUsage(usage: GalleryUsage): String =
        "${usage.count} of ${usage.maxCount} images · " +
            "${formatBytes(usage.bytes)} of ${formatBytes(usage.maxBytes)}"

    /** Usage line for Profile/gallery. With no usage object (live
     *  2.1.0) only the honest count is shown — no fake quota. */
    fun usageLine(usage: GalleryUsage?, cloudCount: Int?): String? = when {
        usage != null -> formatUsage(usage)
        cloudCount != null ->
            "$cloudCount cloud image${if (cloudCount == 1) "" else "s"}"
        else -> null
    }

    /**
     * Legacy = the server gave us cloud images but none of the new
     * signed-URL fields and no usage object (live 2.1.0). A new server
     * whose older images simply have no thumbnail still sends fullUrl
     * and usage, so that is NOT legacy.
     */
    fun isLegacyGallery(
        items: List<Hotfix241.GalleryListItem>,
        usage: GalleryUsage?
    ): Boolean = items.isNotEmpty() && usage == null &&
        items.none { !it.thumbUrl.isNullOrBlank() } &&
        items.none { !it.fullUrl.isNullOrBlank() }

    const val LEGACY_GALLERY_NOTE =
        "Older server — images load the slow way until it updates. " +
            "Everything still works."

    /** Plain quota message for a 413 gallery_quota_exceeded. */
    fun quotaMessage(
        serverError: String?,
        errorCode: String?,
        usage: GalleryUsage?
    ): String? {
        if (errorCode != "gallery_quota_exceeded") return null
        val base = serverError?.takeIf { it.isNotBlank() }
            ?: "Your cloud gallery is full."
        val detail = usage?.let { " (${formatUsage(it)})" } ?: ""
        return "$base$detail Delete some cloud images, then try again."
    }

    /** Account-scoped disk-cache file name, keyed by id + variant.
     *  Ids are sanitized so a hostile id can never escape the dir. */
    fun galleryCacheFileName(imageId: String, variant: String): String? {
        val cleanVariant = variant.trim().lowercase()
        if (cleanVariant != "thumb" && cleanVariant != "full") return null
        val cleanId = imageId.trim()
            .replace(Regex("[^A-Za-z0-9_-]"), "_")
            .trim('_', '-')
        if (cleanId.isBlank()) return null
        return "${cleanVariant}_$cleanId.jpg"
    }

    /** Thumbnail edge the client generates on upload (~320px). */
    const val THUMB_MAX_EDGE = 320
    const val THUMB_JPEG_QUALITY = 70
    /** Server cap for thumbBase64 payloads (decoded bytes). */
    const val THUMB_MAX_BYTES = 256 * 1024

    /** Downscale target keeping aspect; never upscales. */
    fun thumbTargetSize(width: Int, height: Int): Pair<Int, Int> {
        if (width <= 0 || height <= 0) return 0 to 0
        val maxEdge = maxOf(width, height)
        if (maxEdge <= THUMB_MAX_EDGE) return width to height
        val ratio = THUMB_MAX_EDGE.toDouble() / maxEdge
        return maxOf(1, Math.round(width * ratio).toInt()) to
            maxOf(1, Math.round(height * ratio).toInt())
    }

    // --- Password reset ---------------------------------------------------

    /**
     * Accept a pasted reset token, or a link carrying ?reset=… (also
     * &reset=… / #reset=…). Percent-escapes are decoded; a URL without
     * a reset parameter is rejected instead of being sent as a token.
     */
    fun parseResetToken(input: String): String? {
        val raw = input.trim()
        if (raw.isBlank()) return null
        val marker = listOf("?reset=", "&reset=", "#reset=")
            .map { raw.indexOf(it) to it }
            .filter { it.first >= 0 }
            .minByOrNull { it.first }
        if (marker != null) {
            val rest = raw.substring(marker.first + marker.second.length)
            val token = rest.takeWhile {
                it != '&' && it != '#' && !it.isWhitespace()
            }
            return percentDecode(token).takeIf { it.isNotBlank() }
        }
        if (raw.contains("://") || raw.contains('?') ||
            raw.any { it.isWhitespace() }
        ) {
            return null
        }
        return raw.takeIf { it.length >= 8 }
    }

    private fun percentDecode(value: String): String {
        if (!value.contains('%')) return value
        val bytes = mutableListOf<Byte>()
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c == '%' && i + 2 < value.length) {
                val hex = value.substring(i + 1, i + 3)
                val decoded = hex.toIntOrNull(16)
                if (decoded != null) {
                    bytes += decoded.toByte()
                    i += 3
                    continue
                }
            }
            bytes += c.code.toByte()
            i++
        }
        return String(bytes.toByteArray(), Charsets.UTF_8)
    }

    /** Plain copy for reset failures, incl. the live-2.1.0 404 case. */
    fun resetRequestFailure(
        httpCode: Int?, serverError: String?, errorCode: String?
    ): String = when {
        errorCode == "reset_unavailable" ->
            serverError?.takeIf { it.isNotBlank() }
                ?: "Password reset isn't available right now. " +
                "Try again later."
        httpCode == 404 ->
            "Password reset needs the updated server, which isn't " +
                "live yet. Your password is unchanged."
        else -> serverError?.takeIf { it.isNotBlank() }
            ?: "Couldn't send the reset email. Try again."
    }

    fun resetConfirmFailure(httpCode: Int?, serverError: String?): String =
        when {
            httpCode == 404 ->
                "Password reset needs the updated server, which " +
                    "isn't live yet. Your password is unchanged."
            httpCode == 400 ->
                serverError?.takeIf { it.isNotBlank() }
                    ?: "That reset code is invalid or expired. " +
                    "Request a fresh one."
            else -> serverError?.takeIf { it.isNotBlank() }
                ?: "Couldn't reset your password. Try again."
        }

    fun signOutAllFailure(httpCode: Int?, serverError: String?): String =
        if (httpCode == 404) {
            "Signing out other devices needs the updated server, " +
                "which isn't live yet. You're still signed in here, " +
                "and nothing changed."
        } else {
            serverError?.takeIf { it.isNotBlank() }
                ?: "Couldn't sign out other devices. Nothing changed."
        }

    // --- CSV export ---------------------------------------------------------

    /** Exact type values of GET /v1/me/export/csv?type=… (backend
     *  app.ts enum + web buttons). Label order matches the task. */
    val csvTypes: List<Pair<String, String>> = listOf(
        "doses" to "Doses",
        "checkins" to "Check-ins",
        "strains" to "Strains",
        "stash" to "Stash"
    )

    fun isValidCsvType(type: String): Boolean =
        csvTypes.any { it.first == type }

    fun csvLabel(type: String): String =
        csvTypes.firstOrNull { it.first == type }?.second ?: type

    /** seshbud-<type>-<yyyy-MM-dd>.csv; null for an unknown type. */
    fun csvFilename(type: String, dateKey: String): String? {
        if (!isValidCsvType(type)) return null
        val cleanDate = dateKey.trim()
            .replace(Regex("[^0-9-]"), "")
        if (cleanDate.isBlank()) return null
        return "seshbud-$type-$cleanDate.csv"
    }

    // --- Memory review ------------------------------------------------------

    data class MemoryItem(
        val id: String,
        val content: String,
        /** "manual" | "auto"; absent on live 2.1.0 = manual. */
        val source: String = "manual",
        val createdAtMs: Long = 0L
    )

    fun parseMemoriesMap(
        result: Map<String, Any?>,
        parseIsoMs: (String) -> Long
    ): List<MemoryItem> {
        val arr = result["memories"] as? List<*> ?: return emptyList()
        return arr.mapNotNull { entry ->
            @Suppress("UNCHECKED_CAST")
            val item = entry as? Map<String, Any?>
                ?: return@mapNotNull null
            val id = item["id"]?.toString()
                ?.takeIf { it.isNotBlank() && it != "null" }
                ?: return@mapNotNull null
            val source = item["source"]?.toString()
                ?.takeIf { it == "auto" } ?: "manual"
            val created = (item["created_at"] ?: item["createdAt"])
                ?.toString()?.takeUnless { it == "null" } ?: ""
            MemoryItem(
                id = id,
                content = item["content"]?.toString()
                    ?.takeUnless { it == "null" } ?: "",
                source = source,
                createdAtMs = parseIsoMs(created))
        }
    }

    const val RECENT_MEMORY_WINDOW_MS = 7L * 24 * 60 * 60 * 1000

    /** Auto-learned in the last 7 days, newest first. Against the
     *  live backend (no source field) this is simply empty. */
    fun recentlyLearned(
        items: List<MemoryItem>, nowMs: Long
    ): List<MemoryItem> = items
        .filter {
            it.source == "auto" && it.createdAtMs > 0L &&
                it.createdAtMs <= nowMs &&
                nowMs - it.createdAtMs <= RECENT_MEMORY_WINDOW_MS
        }
        .sortedByDescending { it.createdAtMs }

    /** Everything not in the review section, original order kept. */
    fun memoryRemainder(
        items: List<MemoryItem>, nowMs: Long
    ): List<MemoryItem> {
        val recentIds = recentlyLearned(items, nowMs)
            .map { it.id }.toSet()
        return items.filterNot { it.id in recentIds }
    }

    // --- 3D budget ------------------------------------------------------------

    /**
     * Consolidated particle passes. Before 2.5.0 the lounge drew
     * back+front passes AND the BudOrb inside it drew its own
     * back+front passes (4 passes, each generating the full count and
     * drawing half). Now the lounge's two passes carry double count —
     * same drawn density at Ultra, half the passes/transitions — and
     * the orb inside the lounge draws none. A standalone hero orb
     * keeps its own two passes at the normal count.
     */
    data class ParticlePlan(
        val loungePasses: Int,
        val orbPasses: Int,
        val loungeCountPerPass: Int,
        val orbCountPerPass: Int
    ) {
        /** Points actually drawn per frame (each pass draws ~half). */
        val drawnApprox: Int
            get() = (loungePasses * loungeCountPerPass +
                orbPasses * orbCountPerPass) / 2
    }

    fun particlePlan(
        intensity: String, adaptiveLevel: Int, inLounge: Boolean
    ): ParticlePlan {
        val base = UltraLogic.particleCount(intensity, adaptiveLevel)
        if (base <= 0) return ParticlePlan(0, 0, 0, 0)
        return if (inLounge) {
            ParticlePlan(
                loungePasses = 2, orbPasses = 0,
                loungeCountPerPass = base * 2, orbCountPerPass = 0)
        } else {
            ParticlePlan(
                loungePasses = 0, orbPasses = 2,
                loungeCountPerPass = 0, orbCountPerPass = base)
        }
    }

    /**
     * Idle frame cap for animation clocks. No cap while the user is
     * interacting or Bud is listening/active, and no cap at full
     * quality; once the adaptive guard has stepped down, idle clocks
     * update at ~30fps (level 1) / ~15fps (level 2) instead of
     * every display frame. Returns 0 = uncapped.
     */
    fun idleFrameCapMs(
        adaptiveLevel: Int, interacting: Boolean, activeOrListening: Boolean
    ): Long {
        if (interacting || activeOrListening) return 0L
        return when (adaptiveLevel.coerceIn(0, 2)) {
            1 -> 33L
            2 -> 66L
            else -> 0L
        }
    }

    /** True when a capped clock may advance at [nowMs]. */
    fun shouldAdvanceClock(
        lastAdvanceMs: Long, nowMs: Long, capMs: Long
    ): Boolean = capMs <= 0L || lastAdvanceMs < 0L ||
        nowMs - lastAdvanceMs >= capMs

    /**
     * Smoke render-target scale. Full resolution until the adaptive
     * guard reaches its lowest step, then the smoke shader renders
     * into a half-size target (quarter of the pixels) and is scaled
     * up — smoke is soft, so the look holds.
     */
    fun smokeRenderScale(adaptiveLevel: Int): Float =
        if (adaptiveLevel.coerceIn(0, 2) >= 2) 0.5f else 1f

    /** Pixel size of the smoke target for a surface of w×h. */
    fun smokeTargetSize(
        widthPx: Int, heightPx: Int, adaptiveLevel: Int
    ): Pair<Int, Int> {
        val scale = smokeRenderScale(adaptiveLevel)
        return maxOf(1, Math.round(widthPx * scale)) to
            maxOf(1, Math.round(heightPx * scale))
    }
}
