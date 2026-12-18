package com.seshbud.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SeshBudLogicTest {
    @Test fun buildApiUrlTrimsTrailingSlash() {
        assertEquals("https://api.example/v1/me", SeshBudLogic.buildApiUrl("https://api.example/", "/v1/me"))
        assertEquals("https://api.example/v1/me", SeshBudLogic.buildApiUrl("https://api.example", "/v1/me"))
        assertEquals("https://api.example/v1/me", SeshBudLogic.buildApiUrl("https://api.example///", "v1/me"))
    }

    @Test fun passwordLengthRules() {
        assertFalse(SeshBudLogic.isValidPassword("short"))
        assertTrue(SeshBudLogic.isValidPassword("1234567890"))
        assertFalse(SeshBudLogic.isValidPassword("x".repeat(129)))
    }

    @Test fun emailShapeRules() {
        assertTrue(SeshBudLogic.isValidEmail(" juan@example.com "))
        assertFalse(SeshBudLogic.isValidEmail("not-an-email"))
        assertFalse(SeshBudLogic.isValidEmail("a@b"))
        assertFalse(SeshBudLogic.isValidEmail("a@@example.com"))
    }

    @Test fun personasMatchBackendContract() {
        assertEquals(listOf("classic", "comedian", "chill", "coach"), SeshBudLogic.personas)
    }
}
