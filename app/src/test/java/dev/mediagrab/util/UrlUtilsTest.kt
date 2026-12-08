package dev.mediagrab.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlUtilsTest {

    @Test
    fun `normalize keeps a full https url`() {
        assertEquals(
            "https://example.com/watch?v=1",
            UrlUtils.normalize("https://example.com/watch?v=1"),
        )
    }

    @Test
    fun `normalize trims whitespace and adds a missing scheme`() {
        assertEquals("https://example.com/a", UrlUtils.normalize("  example.com/a \n"))
    }

    @Test
    fun `normalize upgrades protocol relative urls`() {
        assertEquals("https://cdn.example.com/a.mp4", UrlUtils.normalize("//cdn.example.com/a.mp4"))
    }

    @Test
    fun `normalize rejects non-http schemes and plain words`() {
        assertNull(UrlUtils.normalize("ftp://example.com/file.mp4"))
        assertNull(UrlUtils.normalize("just some words"))
        assertNull(UrlUtils.normalize(""))
        assertNull(UrlUtils.normalize(null))
    }

    @Test
    fun `pathExtension ignores query and fragment`() {
        assertEquals("mp4", UrlUtils.pathExtension("https://x.test/v/clip.MP4?token=abc#t=3"))
        assertEquals("m3u8", UrlUtils.pathExtension("https://x.test/live/index.m3u8"))
        assertNull(UrlUtils.pathExtension("https://x.test/no-extension"))
    }

    @Test
    fun `fileName decodes percent escapes`() {
        assertEquals("my clip.mp4", UrlUtils.fileName("https://x.test/v/my%20clip.mp4?x=1"))
        assertNull(UrlUtils.fileName("https://x.test/"))
    }

    @Test
    fun `resolveRelative handles relative absolute and protocol relative references`() {
        val base = "https://site.test/path/page.html"
        assertEquals("https://site.test/path/video.mp4", UrlUtils.resolveRelative(base, "video.mp4"))
        assertEquals("https://site.test/video.mp4", UrlUtils.resolveRelative(base, "/video.mp4"))
        assertEquals("https://cdn.test/v.mp4", UrlUtils.resolveRelative(base, "//cdn.test/v.mp4"))
        assertEquals("https://other.test/v.mp4", UrlUtils.resolveRelative(base, "https://other.test/v.mp4"))
    }

    @Test
    fun `resolveRelative refuses data and javascript urls`() {
        val base = "https://site.test/"
        assertNull(UrlUtils.resolveRelative(base, "data:video/mp4;base64,AAAA"))
        assertNull(UrlUtils.resolveRelative(base, "javascript:void(0)"))
    }

    @Test
    fun `playlist and media detection`() {
        assertTrue(UrlUtils.looksLikePlaylist("https://x.test/master.m3u8"))
        assertTrue(UrlUtils.looksLikePlaylist("https://x.test/manifest.mpd"))
        assertFalse(UrlUtils.looksLikePlaylist("https://x.test/clip.mp4"))
        assertTrue(UrlUtils.looksLikeMedia("https://x.test/clip.mp4"))
        assertFalse(UrlUtils.looksLikeMedia("https://x.test/page.html"))
    }

    @Test
    fun `sameResource ignores query strings`() {
        assertTrue(UrlUtils.sameResource("https://x.test/a.mp4?b=1", "https://x.test/a.mp4?b=2"))
        assertFalse(UrlUtils.sameResource("https://x.test/a.mp4", "https://x.test/b.mp4"))
    }
}
