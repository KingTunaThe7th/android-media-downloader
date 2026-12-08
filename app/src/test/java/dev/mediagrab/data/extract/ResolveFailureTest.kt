package dev.mediagrab.data.extract

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResolveFailureTest {

    @Test
    fun `youtube explains the signature and points at Record`() {
        val message = ResolveFailure.message("https://www.youtube.com/watch?v=FRBGNYhy3X8")
        assertTrue(message, message.contains("signature"))
        assertTrue(message, message.contains("Record"))
    }

    @Test
    fun `short youtube links are recognised too`() {
        assertTrue(ResolveFailure.isYouTube("youtu.be"))
        assertTrue(ResolveFailure.isYouTube("m.youtube.com"))
        assertFalse(ResolveFailure.isYouTube("vimeo.com"))
    }

    @Test
    fun `reddit explains the split audio and video streams`() {
        val message = ResolveFailure.message("https://www.reddit.com/r/aww/comments/abc/x/")
        assertTrue(message, message.contains("separate streams"))
        assertTrue(message, message.contains("Record"))
    }

    @Test
    fun `login walled sites get their own wording`() {
        val hosts = listOf(
            "https://www.instagram.com/reel/abc/",
            "https://www.facebook.com/watch/?v=1",
            "https://www.tiktok.com/@a/video/1",
            "https://x.com/a/status/1",
        )
        hosts.forEach { url ->
            val message = ResolveFailure.message(url)
            assertTrue("unexpected message for $url: $message", message.contains("logged-in browser"))
        }
    }

    @Test
    fun `embed pages are described as embeds`() {
        val message = ResolveFailure.message("https://example.com/watch", embedPlayer = true)
        assertTrue(message, message.contains("embeds a player"))
        assertTrue(message, message.contains("Record"))
    }

    @Test
    fun `blocked responses mention the status code`() {
        val message = ResolveFailure.message("https://example.com/x", blocked = true, statusCode = 403)
        assertTrue(message, message.contains("403"))
    }

    @Test
    fun `everything else falls back to the generic hint`() {
        val message = ResolveFailure.message("https://example.com/x")
        assertTrue(message, message.contains("No downloadable media"))
    }

    @Test
    fun `wrapper sites are recognised by host`() {
        assertTrue(ResolveFailure.isWrapperSite("www.youtube.com"))
        assertTrue(ResolveFailure.isWrapperSite("youtu.be"))
        assertTrue(ResolveFailure.isWrapperSite("www.instagram.com"))
        assertTrue(ResolveFailure.isWrapperSite("www.reddit.com"))
        assertTrue(ResolveFailure.isWrapperSite("www.facebook.com"))
        assertFalse(ResolveFailure.isWrapperSite("rule34video.com"))
        assertFalse(ResolveFailure.isWrapperSite("example.com"))
    }
}
