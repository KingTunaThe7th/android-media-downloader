package dev.mediagrab.data.convert

import dev.mediagrab.data.model.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FormatCatalogTest {

    @Test
    fun `video sources can become gifs and mp4s`() {
        val formats = FormatCatalog.formatsFor(MediaKind.VIDEO)
        assertTrue(formats.contains(TargetFormat.ORIGINAL))
        assertTrue(formats.contains(TargetFormat.GIF))
        assertTrue(formats.contains(TargetFormat.MP4_720))
        assertTrue(formats.contains(TargetFormat.M4A))
    }

    @Test
    fun `audio and image sources get their own catalogues`() {
        assertTrue(FormatCatalog.formatsFor(MediaKind.AUDIO).contains(TargetFormat.M4A))
        assertFalse(FormatCatalog.formatsFor(MediaKind.AUDIO).contains(TargetFormat.GIF))
        assertTrue(FormatCatalog.formatsFor(MediaKind.IMAGE).contains(TargetFormat.PNG))
        assertFalse(FormatCatalog.formatsFor(MediaKind.IMAGE).contains(TargetFormat.MP4_1080))
    }

    @Test
    fun `ffmpeg-only formats are hidden without the optional build`() {
        val formats = FormatCatalog.formatsFor(MediaKind.VIDEO)
        if (!dev.mediagrab.BuildConfig.FFMPEG_ENABLED) {
            assertFalse(formats.contains(TargetFormat.MP3))
            assertFalse(formats.contains(TargetFormat.WEBM))
        }
    }

    @Test
    fun `extension for original follows the source`() {
        assertEquals("mp4", FormatCatalog.extensionFor(TargetFormat.ORIGINAL, "https://x.test/a.mp4", null))
        assertEquals("m4a", FormatCatalog.extensionFor(TargetFormat.ORIGINAL, "https://x.test/stream", "audio/mp4"))
        assertEquals("bin", FormatCatalog.extensionFor(TargetFormat.ORIGINAL, "https://x.test/stream", null))
        assertEquals("gif", FormatCatalog.extensionFor(TargetFormat.GIF, "https://x.test/a.mp4", "video/mp4"))
    }

    @Test
    fun `gif estimate scales with duration and frame rate`() {
        val short = FormatCatalog.estimateBytes(TargetFormat.GIF, null, 2_000, ConvertSpec(fps = 12, width = 320))
        val long = FormatCatalog.estimateBytes(TargetFormat.GIF, null, 8_000, ConvertSpec(fps = 12, width = 320))
        assertTrue(short != null && long != null && long > short!!)

        val lowFps = FormatCatalog.estimateBytes(TargetFormat.GIF, null, 8_000, ConvertSpec(fps = 6, width = 320))
        assertTrue(lowFps!! < long!!)
    }

    @Test
    fun `estimate is null when duration is unknown and original passes through`() {
        assertNull(FormatCatalog.estimateBytes(TargetFormat.GIF, 1024, null))
        assertEquals(1024L, FormatCatalog.estimateBytes(TargetFormat.ORIGINAL, 1024, null))
        // M4A is a re-encode, not a pass-through: 16 KB/s * 10s.
        assertEquals(160_000L, FormatCatalog.estimateBytes(TargetFormat.M4A, 2048, 10_000))
    }

    @Test
    fun `spec normalization clamps values`() {
        val spec = ConvertSpec(fps = 99, width = 5000, jpegQuality = 500, trimStartMs = -5).normalized()
        assertEquals(30, spec.fps)
        assertEquals(1920, spec.width)
        assertEquals(100, spec.jpegQuality)
        assertEquals(0L, spec.trimStartMs)
    }

    @Test
    fun `format ids round trip`() {
        TargetFormat.entries.forEach { format ->
            assertEquals(format, TargetFormat.byId(format.id))
        }
        assertNull(TargetFormat.byId("nope"))
    }

    @Test
    fun `format capabilities stay consistent`() {
        assertTrue(TargetFormat.GIF.needsConversion)
        assertFalse(TargetFormat.ORIGINAL.needsConversion)
        assertTrue(TargetFormat.M4A.isAudioOnly)
        assertTrue(TargetFormat.MP4_480.isVideoOutput)
        assertTrue(TargetFormat.WEBP.isImageOutput)
    }
}
