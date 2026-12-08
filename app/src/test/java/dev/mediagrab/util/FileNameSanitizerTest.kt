package dev.mediagrab.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FileNameSanitizerTest {

    @Test
    fun `strips path separators and reserved characters`() {
        assertEquals("a_b_c_d_e_f_g_h", FileNameSanitizer.sanitize("a/b\\c:d*e|f\"g<h"))
    }

    @Test
    fun `drops query strings that were accidentally passed in`() {
        assertEquals("song name", FileNameSanitizer.sanitize("song name.mp3?x=1").substringBefore('.'))
        assertEquals("a_b_c", FileNameSanitizer.sanitize("a_b_c?garbage"))
    }

    @Test
    fun `collapses whitespace and trims dots`() {
        assertEquals("My Video", FileNameSanitizer.sanitize("   My    Video...  "))
    }

    @Test
    fun `falls back when nothing usable is left`() {
        assertEquals("media", FileNameSanitizer.sanitize(null))
        assertEquals("media", FileNameSanitizer.sanitize("   "))
        assertEquals("clip", FileNameSanitizer.sanitize("", fallback = "clip"))
    }

    fun `clips overly long titles`() {
        val long = "x".repeat(300)
        val result = FileNameSanitizer.sanitize(long)
        assertTrue(result.length <= 80)
    }

    @Test
    fun `splitExtension separates stem and lowercase extension`() {
        assertEquals("clip.final" to "mp4", FileNameSanitizer.splitExtension("clip.final.MP4"))
        assertEquals("noext" to "", FileNameSanitizer.splitExtension("noext"))
        assertEquals(".hidden" to "", FileNameSanitizer.splitExtension(".hidden"))
    }

    @Test
    fun `withExtension replaces an existing extension`() {
        assertEquals("clip.gif", FileNameSanitizer.withExtension("clip.mp4", "gif"))
        assertEquals("clip.gif", FileNameSanitizer.withExtension("clip", ".GIF"))
    }

    @Test
    fun `unique avoids collisions case insensitively`() {
        val taken = setOf("clip.mp4", "CLIP (1).MP4")
        assertEquals("clip (2).mp4", FileNameSanitizer.unique("clip.mp4", taken))
        assertEquals("other.mp4", FileNameSanitizer.unique("other.mp4", taken))
        assertFalse(FileNameSanitizer.unique("clip.mp4", taken) in taken)
    }
}
