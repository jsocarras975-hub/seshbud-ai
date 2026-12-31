package com.seshbud.ai.wear

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Wear protocol tests. The exact wire strings are pinned
 * identically in the phone module's StageBLogicTest so the two
 * APKs cannot drift silently.
 */
class WearProtocolTest {

    private val uuid = "5b8f2c1e-7a4d-4e6f-9c1a-2b3d4e5f6a7b"

    @Test
    fun dosePayloadWireFormatMatchesPhone() {
        val dose = WearProtocol.WearDose(
            uuid, "edible", "Edible · 10 mg", 10.0, 1_700_000_000_000L)
        assertEquals(
            "v1|$uuid|edible|Edible+%C2%B7+10+mg|10.0|1700000000000",
            WearProtocol.encodeDosePayload(dose))
        assertEquals(dose, WearProtocol.decodeDosePayload(
            WearProtocol.encodeDosePayload(dose)))
    }

    @Test
    fun malformedPayloadsRejected() {
        assertNull(WearProtocol.decodeDosePayload(null))
        assertNull(WearProtocol.decodeDosePayload("v1|nope|vape|Hit||1"))
        assertNull(WearProtocol.decodeDosePayload("v1|$uuid|smoke|Hit||1"))
        assertNull(WearProtocol.decodeDosePayload("v1|$uuid|vape|Hit|0|1"))
    }

    @Test
    fun queueDedupeOrderCapAndAck() {
        fun dose(id: String, at: Long) = WearProtocol.WearDose(
            id, "vape", "Vape · 1 hit", null, at)
        val a = dose(uuid, 300L)
        val b = dose("5b8f2c1e-7a4d-4e6f-9c1a-2b3d4e5f6a7c", 100L)
        assertEquals(
            listOf(b, a),
            WearProtocol.mergeWearQueue(listOf(a), listOf(b, a)))
        assertTrue(WearProtocol.applyAck(
            listOf(a), uuid, WearProtocol.ACK_QUEUED).isEmpty())
        assertEquals(listOf(a), WearProtocol.applyAck(
            listOf(a), uuid, WearProtocol.ACK_NEEDS_SIGNIN))
        assertEquals(
            uuid to WearProtocol.ACK_DUPLICATE,
            WearProtocol.decodeAck(WearProtocol.encodeAck(
                uuid, WearProtocol.ACK_DUPLICATE)))
    }

    @Test
    fun complicationAndConnectionLabels() {
        val active = WearProtocol.SeshStatus(true, 60_000L, "", 2L)
        assertEquals("42m" to "Timer",
            WearProtocol.complicationText(active, 43 * 60_000L))
        val shown = active.copy(detail = "Flower · Gelato")
        assertEquals("42m" to "Sesh",
            WearProtocol.complicationText(shown, 43 * 60_000L))
        val idle = WearProtocol.SeshStatus(false, 0L, "", 2L)
        assertEquals("—" to "No sesh",
            WearProtocol.complicationText(idle, 3L))
        assertEquals("Phone connected",
            WearProtocol.connectionLabel(true, 0))
        assertTrue(WearProtocol.connectionLabel(false, 2)
            .contains("2 queued"))
    }

    @Test
    fun presetsAreValid() {
        WearProtocol.DOSE_PRESETS.forEach { preset ->
            assertTrue(preset.method in WearProtocol.DOSE_METHODS)
            val dose = WearProtocol.WearDose(
                uuid, preset.method, preset.amountLabel,
                preset.mg, 1_700_000_000_000L)
            assertEquals(dose, WearProtocol.decodeDosePayload(
                WearProtocol.encodeDosePayload(dose)))
        }
    }
}
