package com.seshbud.ai

/**
 * 2.2.1 — pure logic for the reorganized Toolkit: tool catalog,
 * search/category filtering, pins, recents, and live status badges.
 * No Android/Compose types here so every rule is unit-testable.
 * Palette note: icons are emoji, no colors are defined in this file.
 */
internal object ToolkitLogic {

    data class ToolDef(
        val id: String,
        val title: String,
        val icon: String,
        val description: String,
        val category: String,
        val keywords: List<String>,
        /** Short label for the pop-up grid; defaults to the full title. */
        val shortLabel: String = title
    )

    const val CAT_SESH = "Sesh tools"
    const val CAT_CHILL = "Chill & sleep"
    const val CAT_MUNCHIES = "Munchies"
    const val CAT_CREATE = "Create & share"
    const val CAT_PLAY = "Play"

    /** Category order as shown in the Toolkit when browsing All. */
    val categories: List<String> =
        listOf(CAT_SESH, CAT_CHILL, CAT_MUNCHIES, CAT_CREATE, CAT_PLAY)

    /** Every Toolkit tool exactly once (15 since 2.9.0 Stage C).
     * Order = catalog order within a category. */
    val catalog: List<ToolDef> = listOf(
        ToolDef(
            id = "edible-timer",
            title = "Edible wait timer",
            icon = "🍬",
            description = "Wait it out before taking more — we'll ping you.",
            category = CAT_SESH,
            keywords = listOf("timer", "edible", "wait", "countdown", "gummy",
                "dose", "onset", "alarm", "clock"),
            shortLabel = "Edible timer"
        ),
        ToolDef(
            id = "box-breathing",
            title = "Box breathing",
            icon = "🫁",
            description = "4 · 4 · 4 · 4 breathing with a pulsing orb.",
            category = CAT_CHILL,
            keywords = listOf("breathing", "breathe", "calm", "relax", "anxiety",
                "meditate", "focus", "chill"),
            shortLabel = "Breathing"
        ),
        ToolDef(
            id = "wind-down",
            title = "Sleepy wind-down",
            icon = "🌙",
            description = "Dims the screen and eases you down to sleep.",
            category = CAT_CHILL,
            keywords = listOf("sleep", "sleepy", "night", "dim", "bedtime",
                "wind down", "lights out", "relax"),
            shortLabel = "Wind-down"
        ),
        ToolDef(
            id = "vibe-playlists",
            title = "Vibe playlists",
            icon = "🎧",
            description = "A Spotify/YouTube link saved for every vibe.",
            category = CAT_CHILL,
            keywords = listOf("music", "playlist", "spotify", "youtube", "songs",
                "listen", "vibe", "tunes"),
            shortLabel = "Playlists"
        ),
        ToolDef(
            id = "munchie-roulette",
            title = "Munchie roulette deluxe",
            icon = "🎰",
            description = "Spin for a snack, then order it. No arguments.",
            category = CAT_MUNCHIES,
            keywords = listOf("food", "snack", "munchies", "hungry", "eat",
                "roulette", "spin", "order", "doordash", "uber eats"),
            shortLabel = "Roulette"
        ),
        ToolDef(
            id = "sesh-card",
            title = "Sesh card",
            icon = "🌿",
            description = "A shareable card with your strain, vibe and time.",
            category = CAT_CREATE,
            keywords = listOf("card", "share", "poster", "image", "png",
                "receipt", "terpene", "post")
        ),
        ToolDef(
            id = "daily-art",
            title = "Daily themed art",
            icon = "✨",
            description = "One-tap poster art from your vibe, saved to your vault.",
            category = CAT_CREATE,
            keywords = listOf("art", "image", "poster", "generate", "paint",
                "picture", "daily", "share", "wallpaper"),
            shortLabel = "Daily art"
        ),
        ToolDef(
            id = "strain-battle",
            title = "Strain battle",
            icon = "⚔️",
            description = "Two journal strains enter — SeshBud calls the winner.",
            category = CAT_PLAY,
            keywords = listOf("battle", "versus", "vs", "fight", "compare",
                "strain", "journal", "winner", "game")
        ),
        ToolDef(
            id = "groundme",
            title = "Ground Me",
            icon = "🧘",
            description = "Feeling too high? Calm steps, breathing and your dose timeline.",
            category = CAT_CHILL,
            keywords = listOf("ground", "grounding", "too high", "anxious",
                "anxiety", "panic", "calm", "help", "uncomfortable",
                "overwhelmed", "sober up", "emergency contact"),
            shortLabel = "Ground Me"
        ),
        ToolDef(
            id = "onset",
            title = "Onset simulator",
            icon = "📈",
            description = "Sketch typical onset ranges for today's doses plus a planned one.",
            category = CAT_SESH,
            keywords = listOf("onset", "simulator", "simulate", "curve",
                "peak", "edible", "stacking", "redose", "planned",
                "how long", "typical"),
            shortLabel = "Onset sim"
        ),
        ToolDef(
            id = "cure",
            title = "Cure tracker",
            icon = "🫙",
            description = "Burp schedule, jar humidity and freshness for curing flower.",
            category = CAT_SESH,
            keywords = listOf("cure", "curing", "burp", "jar", "humidity",
                "freshness", "flower", "storage", "rh"),
            shortLabel = "Cure"
        ),
        ToolDef(
            id = "vape",
            title = "Vape & dab timer",
            icon = "♨️",
            description = "Temperature steps for vaping, heat/cool countdown for dabs.",
            category = CAT_SESH,
            keywords = listOf("vape", "vaporizer", "dab", "temperature",
                "temp", "heat", "cool", "countdown", "steps", "celsius",
                "fahrenheit"),
            shortLabel = "Vape & dab"
        ),
        ToolDef(
            id = "terpene-menu",
            title = "Terpene fingerprint & menu",
            icon = "🍋",
            description = "Your rated-strain terpene pattern, plus paste-a-menu ranking by fit and value.",
            category = CAT_SESH,
            keywords = listOf("terpene", "fingerprint", "menu", "dispensary",
                "rank", "recommend", "strain", "fit", "value", "price"),
            shortLabel = "Terpene menu"
        ),
        ToolDef(
            id = "soundscapes",
            title = "Soundscapes",
            icon = "🌧️",
            description = "Generated rain, forest, campfire, crickets and lofi pad — offline, with a sleep timer.",
            category = CAT_CHILL,
            keywords = listOf("soundscape", "rain", "forest", "fire",
                "campfire", "crickets", "lofi", "sleep", "sound",
                "ambient", "noise", "timer"),
            shortLabel = "Soundscapes"
        ),
        ToolDef(
            id = "coa-qr",
            title = "COA QR & PDF",
            icon = "🧪",
            description = "Snap or pick a photo of the package QR, or pick the lab PDF — read on-device, confirm before saving.",
            category = CAT_SESH,
            keywords = listOf("coa", "qr", "lab", "pdf", "scan",
                "certificate", "analysis", "batch", "terpene"),
            shortLabel = "COA QR"
        )
    )

    fun toolById(id: String): ToolDef? = catalog.firstOrNull { it.id == id }

    fun toolsInCategory(category: String): List<ToolDef> =
        catalog.filter { it.category == category }

    /**
     * Search match: every whitespace-separated query token must appear
     * (case-insensitive) in the title, description, category or keywords.
     * Blank query matches everything.
     */
    fun matchesQuery(tool: ToolDef, query: String): Boolean {
        val tokens = query.trim().lowercase().split(Regex("\\s+"))
            .filter { it.isNotBlank() }
        if (tokens.isEmpty()) return true
        val haystack = buildString {
            append(tool.title.lowercase()).append(' ')
            append(tool.description.lowercase()).append(' ')
            append(tool.category.lowercase()).append(' ')
            append(tool.keywords.joinToString(" ").lowercase())
        }
        return tokens.all { haystack.contains(it) }
    }

    /**
     * Combined category + search filter. [category] null (or "All")
     * means every category. Result keeps catalog order.
     */
    fun filterTools(query: String, category: String?): List<ToolDef> =
        catalog.filter { tool ->
            (category == null || category == "All" || tool.category == category) &&
                matchesQuery(tool, query)
        }

    // --- pins -----------------------------------------------------------

    /** Toggle [id] in [pins]; pinned order = order pinned (newest last). */
    fun togglePin(pins: List<String>, id: String): List<String> =
        if (id in pins) pins - id else pins + id

    /** Pinned tools in pin order, ignoring unknown ids. */
    fun pinnedTools(pins: List<String>): List<ToolDef> =
        pins.mapNotNull { toolById(it) }

    fun encodeIds(ids: List<String>): String = ids.joinToString(",")

    /** Decode a persisted id list, dropping blanks/unknowns/dupes. */
    fun decodeIds(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.split(",").map { it.trim() }
            .filter { toolById(it) != null }
            .distinct()
    }

    // --- recents ----------------------------------------------------------

    const val RECENT_CAP = 4

    /** Most-recent-first, deduped, capped. Unknown ids are ignored. */
    fun recordRecent(recents: List<String>, id: String, cap: Int = RECENT_CAP): List<String> {
        if (toolById(id) == null) return recents
        return (listOf(id) + recents.filter { it != id }).take(cap)
    }

    fun recentTools(recents: List<String>): List<ToolDef> =
        recents.mapNotNull { toolById(it) }

    // --- live status ------------------------------------------------------

    /** "1:05:09" / "12:34" style remaining-time label, never negative. */
    fun remainingLabel(totalSec: Long): String {
        val s = maxOf(0L, totalSec)
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec)
        else "%d:%02d".format(m, sec)
    }

    data class ActiveTool(val id: String, val label: String)

    /**
     * Tools running right now, for the "Active now" banner. Wind-down
     * also runs breathing, so breathing is only listed on its own when
     * wind-down isn't the thing driving it.
     */
    fun activeTools(
        edibleRunning: Boolean,
        edibleLeftSec: Long,
        breathing: Boolean,
        breathCycles: Int,
        windRunning: Boolean,
        windLeftMs: Long,
        cureBurpDue: Boolean = false,
        vapeRunning: Boolean = false,
        vapeLabel: String = "",
        soundscapePlaying: Boolean = false,
        soundscapeLabel: String = ""
    ): List<ActiveTool> {
        val out = mutableListOf<ActiveTool>()
        if (edibleRunning) {
            out += ActiveTool("edible-timer",
                "🍬 Edible wait · ${remainingLabel(edibleLeftSec)} left")
        }
        if (windRunning) {
            out += ActiveTool("wind-down",
                "🌙 Wind-down · ${remainingLabel(windLeftMs / 1000)} left")
        } else if (breathing) {
            out += ActiveTool("box-breathing",
                "🫁 Box breathing · $breathCycles cycles")
        }
        if (cureBurpDue) {
            out += ActiveTool("cure", "🫙 Cure jar burp due")
        }
        if (vapeRunning) {
            out += ActiveTool("vape",
                "♨️ Vape & dab" +
                    if (vapeLabel.isNotBlank()) " · $vapeLabel" else "")
        }
        if (soundscapePlaying) {
            out += ActiveTool("soundscapes",
                "🎧 Soundscape" +
                    if (soundscapeLabel.isNotBlank())
                        " · $soundscapeLabel" else "")
        }
        return out
    }

    /**
     * Short live badge for a collapsed card header, or null when the
     * tool has nothing live to report.
     */
    fun statusBadge(
        id: String,
        edibleRunning: Boolean,
        edibleLeftSec: Long,
        breathing: Boolean,
        breathCycles: Int,
        windRunning: Boolean,
        windLeftMs: Long,
        roulettePick: String?,
        cardReady: Boolean,
        artReady: Boolean,
        artBusy: Boolean,
        // 2.6.0 Wave 3 live badges (defaulted: older callers unchanged).
        cureBurpDue: Boolean = false,
        cureBurpLabel: String = "",
        onsetWarning: Boolean = false,
        vapeRunning: Boolean = false,
        vapeLabel: String = "",
        soundscapePlaying: Boolean = false,
        soundscapeLabel: String = ""
    ): String? = when (id) {
        "edible-timer" ->
            if (edibleRunning) "⏳ ${remainingLabel(edibleLeftSec)} left" else null
        "box-breathing" ->
            if (breathing) "🫁 $breathCycles cycles" else null
        "wind-down" ->
            if (windRunning) "🌙 ${remainingLabel(windLeftMs / 1000)} left" else null
        "munchie-roulette" ->
            roulettePick?.let { "🎰 $it" }
        "sesh-card" ->
            if (cardReady) "🌿 Card ready" else null
        "daily-art" -> when {
            artBusy -> "🎨 Painting…"
            artReady -> "✨ Art ready"
            else -> null
        }
        "cure" -> when {
            cureBurpDue -> "🫙 Burp due"
            cureBurpLabel.isNotBlank() -> "🫙 $cureBurpLabel"
            else -> null
        }
        "onset" ->
            if (onsetWarning) "📈 Stacking heads-up" else null
        "vape" ->
            if (vapeRunning && vapeLabel.isNotBlank()) "♨️ $vapeLabel"
            else null
        "soundscapes" ->
            if (soundscapePlaying) "🎧 " +
                soundscapeLabel.ifBlank { "Playing" }
            else null
        else -> null
    }

    // --- 2.2.2 pop-up menu ordering ---------------------------------------

    data class PopupSections(
        val pinned: List<ToolDef>,
        val recent: List<ToolDef>,
        val all: List<ToolDef>
    )

    /**
     * Toolkit pop-up sections: pinned first (pin order), then recents
     * (most-recent-first, deduped against pinned so a tool never shows
     * twice in the quick rows), then the full catalog grid — the grid
     * always lists every tool so nothing is ever hidden.
     */
    fun popupSections(pins: List<String>, recents: List<String>): PopupSections {
        val pinned = pinnedTools(pins)
        val pinnedIdSet = pinned.map { it.id }.toSet()
        val recent = recentTools(recents).filter { it.id !in pinnedIdSet }
        return PopupSections(pinned = pinned, recent = recent, all = catalog)
    }

    // --- 2.2.2 tool-page routing / return stack ---------------------------

    /** Where Back from a tool page lands. */
    enum class ToolReturn { INDEX, UNDERLYING }

    data class ToolRoute(val toolId: String, val returnTo: ToolReturn)

    /**
     * Open [toolId]. From the Toolkit index, Back returns to the index;
     * from the pop-up over any other screen, Back returns to that screen
     * (the underlying tab is untouched). Switching tools from the pop-up
     * while already on a tool page keeps the original return target, so
     * Back never strands Juan on a tool he already left.
     */
    fun openToolRoute(
        current: ToolRoute?,
        toolId: String,
        fromIndex: Boolean
    ): ToolRoute? {
        if (toolById(toolId) == null) return current
        val returnTo = when {
            fromIndex -> ToolReturn.INDEX
            current != null -> current.returnTo
            else -> ToolReturn.UNDERLYING
        }
        return ToolRoute(toolId, returnTo)
    }

    /** Back from a tool page: the return target, or null if no page is open. */
    fun backFromTool(route: ToolRoute?): ToolReturn? = route?.returnTo

    // --- 2.2.2 main pop-up menu catalog -----------------------------------

    data class MenuDest(
        val id: String,
        val label: String,
        val icon: String,
        val hint: String,
        val group: String,
        /** goTab() destination, or a special action id ("Toolkit"/"Scanner"). */
        val tab: String
    )

    const val MENU_MAIN = "Main"
    const val MENU_CREATE = "Create"
    const val MENU_TOOLS = "Tools"
    const val MENU_YOU = "You"

    val menuGroups: List<String> =
        listOf(MENU_MAIN, MENU_CREATE, MENU_TOOLS, MENU_YOU)

    /**
     * Every real app destination, exactly once. Mirrors MainActivity's
     * goTab() destinations (Chat/Sesh/Stash/Journal/Rooms/Studio/Gallery/
     * Toolkit/Memory/History/Settings) plus the label scanner sheet.
     */
    val mainMenu: List<MenuDest> = listOf(
        MenuDest("chat", "Chat", "🌿", "Talk to SeshBud", MENU_MAIN, "Chat"),
        MenuDest("sesh", "Sesh", "🌿", "Session, doses & check-in", MENU_MAIN, "Sesh"),
        MenuDest("stash", "Stash", "🌸", "What you're holding", MENU_MAIN, "Stash"),
        MenuDest("journal", "Journal", "📓", "Strains you've logged", MENU_MAIN, "Journal"),
        MenuDest("rooms", "Rooms", "◎", "Ephemeral group rooms by code", MENU_MAIN, "Rooms"),
        MenuDest("studio", "Studio", "🎨", "Make & edit art", MENU_CREATE, "Studio"),
        MenuDest("gallery", "Gallery / Vault", "🖼️", "Your saved images", MENU_CREATE, "Gallery"),
        MenuDest("toolkit", "Toolkit", "🧰", "Timers, roulette & more", MENU_TOOLS, "Toolkit"),
        MenuDest("history", "History", "🕘", "Past conversations", MENU_TOOLS, "History"),
        MenuDest("scanner", "Scan label", "📷", "Snap a dispensary label", MENU_TOOLS, "Scanner"),
        MenuDest("memory", "Memory", "🧠", "What SeshBud remembers", MENU_YOU, "Memory"),
        MenuDest("settings", "Profile & Settings", "👤", "Themes, persona & prefs", MENU_YOU, "Settings")
    )

    fun menuInGroup(group: String): List<MenuDest> =
        mainMenu.filter { it.group == group }

    fun menuDestById(id: String): MenuDest? = mainMenu.firstOrNull { it.id == id }
}
