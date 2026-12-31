package com.seshbud.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.2.1 — Toolkit catalog / search / pins / recents / status logic. */
class ToolkitLogicTest {

    @Test
    fun catalogHasAllFifteenToolsExactlyOnce() {
        val ids = ToolkitLogic.catalog.map { it.id }
        assertEquals(15, ids.size)
        assertEquals(ids.size, ids.distinct().size)
        assertEquals(
            setOf("edible-timer", "box-breathing", "wind-down", "vibe-playlists",
                "munchie-roulette", "sesh-card", "daily-art", "strain-battle",
                "groundme", "onset", "cure", "vape",
                "terpene-menu", "soundscapes", "coa-qr"),
            ids.toSet())
    }

    @Test
    fun catalogCategoriesAreValidAndComplete() {
        ToolkitLogic.catalog.forEach { tool ->
            assertTrue(tool.id, tool.category in ToolkitLogic.categories)
            assertTrue(tool.id, tool.title.isNotBlank())
            assertTrue(tool.id, tool.description.isNotBlank())
            assertTrue(tool.id, tool.icon.isNotBlank())
            assertTrue(tool.id, tool.keywords.isNotEmpty())
        }
        // Every category has at least one tool; counts add up to the catalog.
        val counts = ToolkitLogic.categories.map {
            ToolkitLogic.toolsInCategory(it).size
        }
        assertTrue(counts.all { it >= 1 })
        assertEquals(ToolkitLogic.catalog.size, counts.sum())
        assertEquals(6, ToolkitLogic.toolsInCategory(ToolkitLogic.CAT_SESH).size)
        assertEquals(5, ToolkitLogic.toolsInCategory(ToolkitLogic.CAT_CHILL).size)
        assertEquals(1, ToolkitLogic.toolsInCategory(ToolkitLogic.CAT_MUNCHIES).size)
        assertEquals(2, ToolkitLogic.toolsInCategory(ToolkitLogic.CAT_CREATE).size)
        assertEquals(1, ToolkitLogic.toolsInCategory(ToolkitLogic.CAT_PLAY).size)
    }

    @Test
    fun searchFindsToolsByKeyword() {
        fun ids(query: String) =
            ToolkitLogic.filterTools(query, null).map { it.id }
        assertEquals(listOf("edible-timer", "vape", "soundscapes"), ids("timer"))
        assertEquals(listOf("munchie-roulette"), ids("food"))
        assertTrue("wind-down" in ids("sleep"))
        assertEquals(listOf("vibe-playlists"), ids("music"))
        assertTrue("sesh-card" in ids("share"))
        assertTrue("daily-art" in ids("share"))
        assertEquals(listOf("box-breathing"), ids("breathe"))
        assertEquals(listOf("strain-battle"), ids("vs"))
        // Case-insensitive, title and description are searchable too.
        assertEquals(listOf("edible-timer", "onset"), ids("EDIBLE"))
        assertTrue("munchie-roulette" in ids("snack"))
    }

    @Test
    fun searchMultiTokenAndNoMatch() {
        assertEquals(listOf("wind-down"),
            ToolkitLogic.filterTools("sleep dim", null).map { it.id })
        assertTrue(ToolkitLogic.filterTools("zzzznope", null).isEmpty())
        // Blank query = everything.
        assertEquals(15, ToolkitLogic.filterTools("", null).size)
        assertEquals(15, ToolkitLogic.filterTools("   ", "All").size)
    }

    @Test
    fun categoryAndSearchCombine() {
        assertEquals(
            listOf("box-breathing", "wind-down", "vibe-playlists", "groundme",
                "soundscapes"),
            ToolkitLogic.filterTools("", ToolkitLogic.CAT_CHILL).map { it.id })
        // Search inside a category only returns that category's matches.
        assertEquals(listOf("vibe-playlists"),
            ToolkitLogic.filterTools("music", ToolkitLogic.CAT_CHILL).map { it.id })
        assertTrue(ToolkitLogic.filterTools("music", ToolkitLogic.CAT_MUNCHIES)
            .isEmpty())
        assertEquals(listOf("sesh-card", "daily-art"),
            ToolkitLogic.filterTools("share", ToolkitLogic.CAT_CREATE).map { it.id })
    }

    @Test
    fun pinToggleOrderingAndPersistenceEncoding() {
        var pins = emptyList<String>()
        pins = ToolkitLogic.togglePin(pins, "daily-art")
        pins = ToolkitLogic.togglePin(pins, "edible-timer")
        assertEquals(listOf("daily-art", "edible-timer"), pins)
        // Pin order is preserved in the Pinned section.
        assertEquals(listOf("daily-art", "edible-timer"),
            ToolkitLogic.pinnedTools(pins).map { it.id })
        pins = ToolkitLogic.togglePin(pins, "daily-art")
        assertEquals(listOf("edible-timer"), pins)
        // Round-trip through the persisted encoding.
        val encoded = ToolkitLogic.encodeIds(pins)
        assertEquals(pins, ToolkitLogic.decodeIds(encoded))
        // Junk in storage is dropped, never crashes.
        assertEquals(listOf("edible-timer"),
            ToolkitLogic.decodeIds("edible-timer, bogus,,edible-timer"))
        assertEquals(emptyList<String>(), ToolkitLogic.decodeIds(null))
        assertEquals(emptyList<String>(), ToolkitLogic.decodeIds(""))
    }

    @Test
    fun recentsOrderDedupAndCap() {
        var recents = emptyList<String>()
        recents = ToolkitLogic.recordRecent(recents, "sesh-card")
        recents = ToolkitLogic.recordRecent(recents, "daily-art")
        recents = ToolkitLogic.recordRecent(recents, "sesh-card")
        // Most recent first, no duplicates.
        assertEquals(listOf("sesh-card", "daily-art"), recents)
        listOf("edible-timer", "wind-down", "strain-battle", "box-breathing")
            .forEach { recents = ToolkitLogic.recordRecent(recents, it) }
        assertEquals(ToolkitLogic.RECENT_CAP, recents.size)
        assertEquals("box-breathing", recents.first())
        assertFalse("daily-art" in recents)
        // Unknown ids never enter the list.
        assertEquals(recents, ToolkitLogic.recordRecent(recents, "nope"))
        // Persistence round-trip.
        assertEquals(recents,
            ToolkitLogic.decodeIds(ToolkitLogic.encodeIds(recents)))
    }

    @Test
    fun remainingLabelFormats() {
        assertEquals("0:00", ToolkitLogic.remainingLabel(0))
        assertEquals("0:09", ToolkitLogic.remainingLabel(9))
        assertEquals("12:34", ToolkitLogic.remainingLabel(12 * 60 + 34))
        assertEquals("1:05:09", ToolkitLogic.remainingLabel(3909))
        assertEquals("0:00", ToolkitLogic.remainingLabel(-50))
    }

    @Test
    fun activeToolsBannerLogic() {
        assertTrue(ToolkitLogic.activeTools(
            edibleRunning = false, edibleLeftSec = 0,
            breathing = false, breathCycles = 0,
            windRunning = false, windLeftMs = 0).isEmpty())
        val edible = ToolkitLogic.activeTools(
            edibleRunning = true, edibleLeftSec = 754,
            breathing = false, breathCycles = 0,
            windRunning = false, windLeftMs = 0)
        assertEquals(listOf("edible-timer"), edible.map { it.id })
        assertTrue(edible.single().label.contains("12:34"))
        // Wind-down drives breathing: listed once, as wind-down.
        val wind = ToolkitLogic.activeTools(
            edibleRunning = false, edibleLeftSec = 0,
            breathing = true, breathCycles = 3,
            windRunning = true, windLeftMs = 600_000)
        assertEquals(listOf("wind-down"), wind.map { it.id })
        assertTrue(wind.single().label.contains("10:00"))
        // Breathing alone is listed with its cycle count.
        val breath = ToolkitLogic.activeTools(
            edibleRunning = false, edibleLeftSec = 0,
            breathing = true, breathCycles = 5,
            windRunning = false, windLeftMs = 0)
        assertEquals(listOf("box-breathing"), breath.map { it.id })
        assertTrue(breath.single().label.contains("5 cycles"))
        // Edible + wind-down can both be active.
        assertEquals(2, ToolkitLogic.activeTools(
            edibleRunning = true, edibleLeftSec = 60,
            breathing = true, breathCycles = 1,
            windRunning = true, windLeftMs = 60_000).size)
    }

    @Test
    fun statusBadgeLogic() {
        fun badge(id: String) = ToolkitLogic.statusBadge(
            id = id,
            edibleRunning = true, edibleLeftSec = 754,
            breathing = true, breathCycles = 4,
            windRunning = true, windLeftMs = 300_000,
            roulettePick = "Nachos 🧀",
            cardReady = true, artReady = true, artBusy = false)
        assertEquals("⏳ 12:34 left", badge("edible-timer"))
        assertEquals("🫁 4 cycles", badge("box-breathing"))
        assertEquals("🌙 5:00 left", badge("wind-down"))
        assertEquals("🎰 Nachos 🧀", badge("munchie-roulette"))
        assertEquals("🌿 Card ready", badge("sesh-card"))
        assertEquals("✨ Art ready", badge("daily-art"))
        assertNull(badge("vibe-playlists"))
        assertNull(badge("strain-battle"))
        // Idle tools report nothing.
        fun idle(id: String) = ToolkitLogic.statusBadge(
            id = id,
            edibleRunning = false, edibleLeftSec = 0,
            breathing = false, breathCycles = 0,
            windRunning = false, windLeftMs = 0,
            roulettePick = null,
            cardReady = false, artReady = false, artBusy = false)
        ToolkitLogic.catalog.forEach { assertNull(it.id, idle(it.id)) }
        // Painting beats ready.
        assertEquals("🎨 Painting…", ToolkitLogic.statusBadge(
            id = "daily-art",
            edibleRunning = false, edibleLeftSec = 0,
            breathing = false, breathCycles = 0,
            windRunning = false, windLeftMs = 0,
            roulettePick = null,
            cardReady = false, artReady = true, artBusy = true))
    }


    // --- 2.2.2 pop-up menus + tool pages --------------------------------

    @Test
    fun popupSectionsOrderAndDedupe() {
        val sections = ToolkitLogic.popupSections(
            pins = listOf("daily-art", "edible-timer"),
            recents = listOf("edible-timer", "sesh-card", "daily-art", "wind-down"))
        // Pinned first, in pin order.
        assertEquals(listOf("daily-art", "edible-timer"),
            sections.pinned.map { it.id })
        // Recents keep most-recent-first order, deduped against pinned.
        assertEquals(listOf("sesh-card", "wind-down"),
            sections.recent.map { it.id })
        // The grid always lists all 15 tools exactly once.
        assertEquals(15, sections.all.size)
        assertEquals(ToolkitLogic.catalog.map { it.id },
            sections.all.map { it.id })
        // No pins/recents: quick rows empty, grid complete.
        val empty = ToolkitLogic.popupSections(emptyList(), emptyList())
        assertTrue(empty.pinned.isEmpty())
        assertTrue(empty.recent.isEmpty())
        assertEquals(15, empty.all.size)
        // Unknown ids in storage never reach the pop-up.
        val junk = ToolkitLogic.popupSections(
            listOf("bogus"), listOf("bogus", "sesh-card"))
        assertTrue(junk.pinned.isEmpty())
        assertEquals(listOf("sesh-card"), junk.recent.map { it.id })
    }

    @Test
    fun everyToolHasShortLabelForPopupGrid() {
        ToolkitLogic.catalog.forEach { tool ->
            assertTrue(tool.id, tool.shortLabel.isNotBlank())
            assertTrue(tool.id, tool.shortLabel.length <= 14)
        }
    }

    @Test
    fun mainMenuCatalogIsCompleteAndUnique() {
        val ids = ToolkitLogic.mainMenu.map { it.id }
        assertEquals(ids.size, ids.distinct().size)
        // Every goTab destination plus the scanner is reachable.
        assertEquals(
            setOf("chat", "sesh", "stash", "journal", "rooms", "studio",
                "gallery", "toolkit", "history", "scanner", "memory",
                "settings"),
            ids.toSet())
        assertEquals(
            setOf("Chat", "Sesh", "Stash", "Journal", "Rooms", "Studio",
                "Gallery", "Toolkit", "History", "Scanner", "Memory",
                "Settings"),
            ToolkitLogic.mainMenu.map { it.tab }.toSet())
        ToolkitLogic.mainMenu.forEach { dest ->
            assertTrue(dest.id, dest.label.isNotBlank())
            assertTrue(dest.id, dest.icon.isNotBlank())
            assertTrue(dest.id, dest.hint.isNotBlank())
            assertTrue(dest.id, dest.group in ToolkitLogic.menuGroups)
        }
        // Groups are non-empty and cover the whole menu.
        val counts = ToolkitLogic.menuGroups.map {
            ToolkitLogic.menuInGroup(it).size
        }
        assertTrue(counts.all { it >= 1 })
        assertEquals(ToolkitLogic.mainMenu.size, counts.sum())
        assertEquals("Toolkit",
            ToolkitLogic.menuDestById("toolkit")?.tab)
        assertNull(ToolkitLogic.menuDestById("bogus"))
    }

    @Test
    fun toolPageRoutingAndReturnStack() {
        // From the pop-up over chat: Back returns to the underlying screen.
        val fromPopup = ToolkitLogic.openToolRoute(null, "daily-art", fromIndex = false)
        assertEquals("daily-art", fromPopup?.toolId)
        assertEquals(ToolkitLogic.ToolReturn.UNDERLYING,
            ToolkitLogic.backFromTool(fromPopup))
        // From the index: Back returns to the index.
        val fromIndex = ToolkitLogic.openToolRoute(null, "daily-art", fromIndex = true)
        assertEquals(ToolkitLogic.ToolReturn.INDEX,
            ToolkitLogic.backFromTool(fromIndex))
        // Switching tools via the pop-up keeps the original return target.
        val switched = ToolkitLogic.openToolRoute(fromIndex, "sesh-card", fromIndex = false)
        assertEquals("sesh-card", switched?.toolId)
        assertEquals(ToolkitLogic.ToolReturn.INDEX,
            ToolkitLogic.backFromTool(switched))
        val switchedUnder = ToolkitLogic.openToolRoute(
            fromPopup, "sesh-card", fromIndex = false)
        assertEquals(ToolkitLogic.ToolReturn.UNDERLYING,
            ToolkitLogic.backFromTool(switchedUnder))
        // Every catalog tool is routable to its own page.
        ToolkitLogic.catalog.forEach { tool ->
            assertEquals(tool.id,
                ToolkitLogic.openToolRoute(null, tool.id, fromIndex = false)?.toolId)
        }
        // Unknown tool ids never open a page and never clobber the route.
        assertNull(ToolkitLogic.openToolRoute(null, "bogus", fromIndex = false))
        assertEquals(fromPopup,
            ToolkitLogic.openToolRoute(fromPopup, "bogus", fromIndex = true))
        // Back with no page open is a no-op.
        assertNull(ToolkitLogic.backFromTool(null))
    }
}
