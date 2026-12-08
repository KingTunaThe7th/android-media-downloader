package dev.mediagrab.debug

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RedactorTest {

    @Test
    fun `strips query strings that may carry tokens`() {
        assertEquals(
            "https://cdn.test/v/clip.mp4",
            Redactor.url("https://cdn.test/v/clip.mp4?token=s3cret&expires=99"),
        )
    }

    @Test
    fun `strips fragments`() {
        assertEquals("https://cdn.test/page", Redactor.url("https://cdn.test/page#t=30"))
    }

    @Test
    fun `keeps path but never the credentials`() {
        val redacted = Redactor.url("https://user:pass@cdn.test/a/b.m3u8?key=abc")
        assertEquals("https://cdn.test/a/b.m3u8", redacted)
    }

    @Test
    fun `survives malformed input`() {
        assertEquals("not a url", Redactor.url("not a url"))
        assertNull(Redactor.url(null))
        assertNull(Redactor.url("   "))
    }

    @Test
    fun `truncates very long urls`() {
        val long = "https://cdn.test/" + "a".repeat(400)
        val redacted = Redactor.url(long)!!
        assertEquals(120, redacted.length)
        assertTrue(redacted.endsWith("…"))
    }

    @Test
    fun `extracts host`() {
        assertEquals("cdn.test", Redactor.host("https://cdn.test:8443/a.mp4?x=1"))
        assertEquals("cdn.test", Redactor.host("cdn.test/a.mp4"))
        assertNull(Redactor.host(null))
    }

    @Test
    fun `messages are single line and bounded`() {
        val redacted = Redactor.message("line one\nline two\t\tthree")!!
        assertFalse(redacted.contains("\n"))
        assertEquals("line one line two three", redacted)

        val long = Redactor.message("x".repeat(500))!!
        assertEquals(200, long.length)
        assertNull(Redactor.message("   "))
    }
}
