package dev.mediagrab.debug

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JsonTest {

    @Test
    fun `escapes quotes backslashes and newlines`() {
        assertEquals("\"a\\\"b\"", Json.quote("a\"b"))
        assertEquals("\"a\\\\b\"", Json.quote("a\\b"))
        assertEquals("\"line1\\nline2\"", Json.quote("line1\nline2"))
        assertEquals("\"tab\\there\"", Json.quote("tab\there"))
    }

    @Test
    fun `escapes control characters as unicode`() {
        assertEquals("\"\\u0001\"", Json.quote("\u0001"))
    }

    @Test
    fun `renders primitives and null`() {
        assertEquals("null", Json.valueOf(null))
        assertEquals("true", Json.valueOf(true))
        assertEquals("42", Json.valueOf(42))
        assertEquals("42", Json.valueOf(42L))
        assertEquals("\"text\"", Json.valueOf("text"))
        assertEquals("null", Json.valueOf(Double.NaN))
    }

    @Test
    fun `builds a flat object preserving key order`() {
        val json = Json.obj(linkedMapOf("b" to 1, "a" to "two"))
        assertEquals("{\"b\":1,\"a\":\"two\"}", json)
    }

    @Test
    fun `event serialises envelope plus fields`() {
        val event = AppEvent(
            name = "resolve_ok",
            timestamp = 1700000000000L,
            sessionId = "abc123",
            fields = mapOf("candidates" to 3),
        )
        val json = event.toJson()

        assertTrue(json.startsWith("{\"event\":\"resolve_ok\",\"ts\":1700000000000,\"session\":\"abc123\""))
        assertTrue(json.contains("\"candidates\":3"))
        assertTrue(json.endsWith("}"))
    }

    @Test
    fun `event with no fields is still valid`() {
        assertEquals(
            "{\"event\":\"app_start\",\"ts\":1,\"session\":\"s\"}",
            AppEvent("app_start", 1L, "s").toJson(),
        )
    }
}
