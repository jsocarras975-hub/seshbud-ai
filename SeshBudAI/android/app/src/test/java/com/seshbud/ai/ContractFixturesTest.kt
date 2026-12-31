package com.seshbud.ai

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Shared contract fixtures (contracts dir at the repo root, owned
 * by the backend). Parsed with the production parsers / payload
 * builders. Resolution: ../../contracts relative to the android/app
 * module dir, else search upward from the working dir. Absent
 * fixtures fail loudly — never silently skipped.
 */
class ContractFixturesTest {

    private fun contractsDir(): File {
        val searched = mutableListOf<String>()
        val start = File(System.getProperty("user.dir") ?: ".")
            .absoluteFile
        val candidates = mutableListOf<File>()
        // android/app -> repo root/contracts
        candidates += File(start, "../../contracts")
        candidates += File(start, "contracts")
        var dir: File? = start
        repeat(7) {
            dir?.let { candidates += File(it, "contracts") }
            dir = dir?.parentFile
        }
        for (candidate in candidates) {
            val normalized = candidate.canonicalFile
            searched += normalized.path
            if (File(normalized, "scanner-envelope.json").isFile) {
                return normalized
            }
        }
        fail("contract fixtures not found. Searched: " +
            searched.distinct().joinToString(", "))
        throw AssertionError("unreachable")
    }

    @Suppress("UNCHECKED_CAST")
    private fun fixture(name: String): Map<String, Any?> {
        val file = File(contractsDir(), name)
        if (!file.isFile) fail("Missing contract fixture: ${file.path}")
        return MiniJson.parse(file.readText()) as Map<String, Any?>
    }

    @Test fun scannerEnvelopeContract() {
        val parse = Hotfix241.scanDraftFromMap(
            fixture("scanner-envelope.json"))
        assertFalse(parse.manualEntry)
        assertEquals("Gelato", parse.draft.strain)
        assertEquals("24.5", parse.draft.thcPercent)
        assertEquals("myrcene, limonene", parse.draft.terpenes)
        assertEquals("3.5", parse.draft.grams)
    }

    @Test fun stashTerpenePayloadContract() {
        val contract = fixture("stash-terpene-payload.json")
        val built = Hotfix241.chemPayloadMap(
            "", "", "Myrcene, Limonene, caryophyllene", "")
        assertEquals(contract.keys, built.keys)
        assertEquals(contract["terpenes"], built["terpenes"])
        assertEquals(JsonNull, built["thcPercent"])
        assertEquals(JsonNull, built["cbdPercent"])
        assertEquals(JsonNull, built["pricePerGram"])
    }

    @Test fun settingsPayloadContract() {
        val contract = fixture("settings-payload.json")
        val built = SeshSettings().toPayloadMap("America/Chicago")
        // Every contract key is produced by the client builder.
        for (key in contract.keys) {
            assertTrue("settings payload missing $key",
                built.containsKey(key))
        }
        assertEquals("America/Chicago", built["timezone"])
        assertEquals("ultra", built["depthIntensity"])
    }

    @Test fun settingsSafeSubsetContract() {
        val contract = fixture("settings-safe-subset.json")
        val built = SeshSettings().toSyncPayloadMap()
        assertEquals(contract.keys, built.keys)
        for (key in Hotfix241.safeSubsetExcludedKeys) {
            assertFalse(built.containsKey(key))
        }
    }

    @Test fun galleryListContract() {
        val contract = fixture("gallery-list.json")
        val items = Hotfix241.parseGalleryListMap(contract)
        assertEquals(1, items.size)
        assertEquals("seshbud_1735689600000.jpg", items[0].fileName)
        assertTrue(items[0].favorite)
        assertEquals(listOf("bud", "lounge"), items[0].tags)
        // 2.5.0 Wave 2 fields.
        assertTrue(items[0].hasThumb)
        assertTrue(items[0].thumbUrl!!.startsWith("/v1/gallery/"))
        assertTrue(items[0].thumbUrl!!.contains("/thumb?t="))
        assertTrue(items[0].fullUrl!!.contains("/content?t="))
        assertEquals("image/jpeg", items[0].mimeType)
        assertEquals(245760L, items[0].byteSize)
        val usage = Wave2Logic.parseUsageMap(contract)
        assertEquals(1L, usage!!.count)
        assertEquals(1000L, usage.maxCount)
        assertEquals(2147483648L, usage.maxBytes)
        assertFalse(Wave2Logic.isLegacyGallery(items, usage))
    }

    @Test fun galleryQuotaErrorContract() {
        val contract = fixture("gallery-quota-error.json")
        assertEquals("gallery_quota_exceeded", contract["code"])
        val usage = Wave2Logic.parseUsageMap(contract)
        val message = Wave2Logic.quotaMessage(
            contract["error"] as String,
            contract["code"] as String, usage)
        assertTrue(message!!.contains("Gallery full"))
        assertTrue(message.contains("1000 of 1000 images"))
        assertTrue(message.contains("2 GB of 2 GB"))
    }

    @Test fun passwordResetContract() {
        val contract = fixture("password-reset.json")
        @Suppress("UNCHECKED_CAST")
        val requestOk = contract["requestOk"] as Map<String, Any?>
        assertEquals(true, requestOk["ok"])
        assertTrue((requestOk["message"] as String).isNotBlank())
        @Suppress("UNCHECKED_CAST")
        val unavailable = contract["unavailable"] as Map<String, Any?>
        assertEquals("reset_unavailable", unavailable["code"])
        // The unavailable copy reaches the user verbatim-ish.
        assertEquals(
            unavailable["error"],
            Wave2Logic.resetRequestFailure(
                503, unavailable["error"] as String,
                unavailable["code"] as String))
        @Suppress("UNCHECKED_CAST")
        val confirmOk = contract["confirmOk"] as Map<String, Any?>
        assertTrue((confirmOk["token"] as String).isNotBlank())
        @Suppress("UNCHECKED_CAST")
        val user = confirmOk["user"] as Map<String, Any?>
        assertTrue((user["email"] as String).contains("@"))
    }

    /** 3.0.0 Stage D: EVERY fixture in contracts/ parses on the
     * Android client too (backend parses all via zod; web parses
     * all in web/test-stagec.mjs). A new fixture without client
     * coverage fails the count assertion until it is added here. */
    @Test fun everyContractFixtureParses() {
        val expected = setOf(
            "chat-action.json", "coa-extraction.json", "coa-pdf.json",
            "cure-entry.json", "email-verification.json",
            "gallery-list.json", "gallery-quota-error.json",
            "idempotency-dose.json", "menu-ranking.json",
            "passkey-options.json", "password-reset.json",
            "room-create.json", "room-join.json", "room-message.json",
            "scanner-envelope.json", "session-list.json",
            "settings-payload.json", "settings-safe-subset.json",
            "stash-terpene-payload.json")
        val onDisk = contractsDir().listFiles { f ->
            f.isFile && f.name.endsWith(".json")
        }!!.map { it.name }.toSet()
        assertEquals(expected, onDisk)
        for (name in expected) {
            assertTrue("$name must parse to a JSON object",
                fixture(name).isNotEmpty())
        }
        // Semantic spot checks for fixtures without a dedicated
        // production parser test above.
        val dose = fixture("idempotency-dose.json")
        @Suppress("UNCHECKED_CAST")
        val duplicate = dose["duplicate"] as Map<String, Any?>
        assertEquals(true, duplicate["deduped"])
        val rooms = fixture("room-message.json")
        assertTrue(rooms.containsKey("poll"))
        val passkeys = fixture("passkey-options.json")
        @Suppress("UNCHECKED_CAST")
        val unavailable = passkeys["unavailable"] as Map<String, Any?>
        assertEquals("passkeys_unavailable", unavailable["code"])
        val verify = fixture("email-verification.json")
        assertTrue(verify.containsKey("status"))
        val menu = fixture("menu-ranking.json")
        assertTrue(menu.containsKey("fingerprint"))
        assertTrue(menu.containsKey("items"))
    }

    @Test fun chatActionContract() {
        val actions = Hotfix241.parseProposedActionsMap(
            fixture("chat-action.json"))
        assertEquals(1, actions.size)
        assertEquals("log_dose", actions[0].type)
        assertTrue(actions[0].label.contains("10mg"))
        assertTrue(actions[0].requiresConfirmation)
        assertTrue(actions[0].payloadJson.contains("edible"))
    }
}

/** Minimal JSON parser for fixtures (org.json is an Android stub in
 * local unit tests). Produces Map/List/String/Double/Boolean/JsonNull. */
private object MiniJson {
    fun parse(text: String): Any? {
        val parser = Parser(text)
        val value = parser.value()
        parser.ws()
        require(parser.atEnd()) { "Trailing JSON content" }
        return value
    }

    private class Parser(private val text: String) {
        private var pos = 0
        fun atEnd(): Boolean = pos >= text.length
        fun ws() { while (pos < text.length && text[pos].isWhitespace()) pos++ }
        fun value(): Any? {
            ws()
            return when (val c = text[pos]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> string()
                't' -> { expect("true"); true }
                'f' -> { expect("false"); false }
                'n' -> { expect("null"); JsonNull }
                else -> number()
            }
        }
        private fun expect(literal: String) {
            require(text.startsWith(literal, pos)) { "Bad JSON at $pos" }
            pos += literal.length
        }
        private fun obj(): Map<String, Any?> {
            val out = LinkedHashMap<String, Any?>()
            pos++; ws()
            if (text[pos] == '}') { pos++; return out }
            while (true) {
                ws(); val key = string(); ws()
                require(text[pos] == ':'); pos++
                out[key] = value(); ws()
                when (text[pos]) {
                    ',' -> pos++
                    '}' -> { pos++; return out }
                    else -> error("Bad object at $pos")
                }
            }
        }
        private fun arr(): List<Any?> {
            val out = mutableListOf<Any?>()
            pos++; ws()
            if (text[pos] == ']') { pos++; return out }
            while (true) {
                out += value(); ws()
                when (text[pos]) {
                    ',' -> pos++
                    ']' -> { pos++; return out }
                    else -> error("Bad array at $pos")
                }
            }
        }
        private fun string(): String {
            require(text[pos] == '"'); pos++
            val sb = StringBuilder()
            while (text[pos] != '"') {
                val c = text[pos++]
                if (c == '\\') {
                    when (val e = text[pos++]) {
                        'n' -> sb.append('\n')
                        't' -> sb.append('\t')
                        'r' -> sb.append('\r')
                        'u' -> {
                            sb.append(text.substring(pos, pos + 4)
                                .toInt(16).toChar())
                            pos += 4
                        }
                        else -> sb.append(e)
                    }
                } else sb.append(c)
            }
            pos++
            return sb.toString()
        }
        private fun number(): Double {
            val start = pos
            while (pos < text.length &&
                text[pos] in "-+0123456789.eE") pos++
            return text.substring(start, pos).toDouble()
        }
    }
}
