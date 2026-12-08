package dev.mediagrab.util

import dev.mediagrab.data.model.MediaKind
import dev.mediagrab.data.model.kindFromMime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MimeTypesTest {

    @Test
    fun `maps common extensions`() {
        assertEquals("video/mp4", MimeTypes.fromExtension("MP4"))
        assertEquals("audio/mpeg", MimeTypes.fromExtension(".mp3"))
        assertEquals("image/gif", MimeTypes.fromExtension("gif"))
        assertNull(MimeTypes.fromExtension("unknown"))
        assertNull(MimeTypes.fromExtension(null))
    }

    @Test
    fun `maps mime types back to extensions and strips parameters`() {
        assertEquals("mp4", MimeTypes.extensionFor("video/mp4; codecs=avc1"))
        assertEquals("m4a", MimeTypes.extensionFor("audio/mp4"))
        assertEquals("wav", MimeTypes.extensionFor("audio/x-wav"))
        assertNull(MimeTypes.extensionFor("application/octet-stream"))
        assertNull(MimeTypes.extensionFor(null))
    }

    @Test
    fun `wildcard mime types get a sensible default extension`() {
        assertEquals("mp4", MimeTypes.extensionFor("video/*"))
        assertEquals("m4a", MimeTypes.extensionFor("audio/*"))
    }

    @Test
    fun `recognises families`() {
        assertTrue(MimeTypes.isVideo("video/webm"))
        assertFalse(MimeTypes.isVideo("audio/webm"))
        assertTrue(MimeTypes.isAudio("audio/ogg"))
        assertTrue(MimeTypes.isImage("image/png"))
        assertTrue(MimeTypes.isStream("application/vnd.apple.mpegurl"))
        assertTrue(MimeTypes.isStream("application/dash+xml;charset=utf-8"))
        assertFalse(MimeTypes.isStream("video/mp4"))
    }

    @Test
    fun `isMediaExtension covers playlists but not html`() {
        assertTrue(MimeTypes.isMediaExtension("m3u8"))
        assertTrue(MimeTypes.isMediaExtension("FLAC"))
        assertFalse(MimeTypes.isMediaExtension("html"))
        assertFalse(MimeTypes.isMediaExtension(null))
    }

    @Test
    fun `kindFromMime prefers mime then extension`() {
        assertEquals(MediaKind.VIDEO, kindFromMime("video/mp4"))
        assertEquals(MediaKind.AUDIO, kindFromMime("audio/mpeg"))
        assertEquals(MediaKind.IMAGE, kindFromMime("image/jpeg"))
        assertEquals(MediaKind.STREAM, kindFromMime("application/vnd.apple.mpegurl"))
        assertEquals(MediaKind.VIDEO, kindFromMime(null, "mkv"))
        assertEquals(MediaKind.STREAM, kindFromMime(null, "m3u8"))
        assertEquals(MediaKind.DOCUMENT, kindFromMime(null, "pdf"))
        assertEquals(MediaKind.UNKNOWN, kindFromMime(null, null))
    }
}
