package dev.mediagrab.data.extract.site

import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FacebookResolverTest {

    private val resolver = FacebookResolver(OkHttpClient())

    @Test
    fun `extracts the video id from every share shape`() {
        assertEquals(
            "1499198605691754",
            resolver.videoId("https://www.facebook.com/reel/1499198605691754/"),
        )
        assertEquals(
            "1234567890",
            resolver.videoId("https://www.facebook.com/watch/?v=1234567890"),
        )
        assertEquals(
            "1234567890",
            resolver.videoId("https://www.facebook.com/video.php?v=1234567890"),
        )
        assertEquals(
            "9876543210",
            resolver.videoId("https://www.facebook.com/someone/videos/9876543210/"),
        )
        // /share/<type>/<shortId> carries no numeric id — it has to be redirected first.
        assertNull(resolver.videoId("https://www.facebook.com/share/v/1JHZPUHg8V/"))
        assertNull(resolver.videoId("https://fb.watch/abcDEF123/"))
    }

    @Test
    fun `reads the progressive mp4 urls out of the reel page`() {
        val html = """
            <html><script type="application/json">
            {"video":{"videoData":{"browser_native_hd_url":"https:\/\/video.fpnh11-1.fna.fbcdn.net\/o1\/v\/hd.mp4?oh=1\u0026oe=2","browser_native_sd_url":"https:\/\/video.fpnh11-1.fna.fbcdn.net\/o1\/v\/sd.mp4?oh=3"}}}
            </script></html>
        """.trimIndent()

        val labelled = resolver.nativeUrls(html)

        assertEquals(listOf("HD", "SD"), labelled.map { it.first })
        assertEquals("https://video.fpnh11-1.fna.fbcdn.net/o1/v/hd.mp4?oh=1&oe=2", labelled[0].second)
        assertEquals("https://video.fpnh11-1.fna.fbcdn.net/o1/v/sd.mp4?oh=3", labelled[1].second)
    }

    @Test
    fun `falls back to the legacy embed attributes`() {
        val html = """
            <script>{"hd_src":"https:\/\/video.xx.fbcdn.net\/o1\/hd.mp4?oh=9\u0026oe=8",
            "sd_src":"https:\/\/video.xx.fbcdn.net\/o1\/sd.mp4?oh=7"}</script>
        """.trimIndent()

        val labelled = resolver.embedUrls(html)

        assertEquals(listOf("HD", "SD"), labelled.map { it.first })
        assertEquals("https://video.xx.fbcdn.net/o1/hd.mp4?oh=9&oe=8", labelled[0].second)
    }

    @Test
    fun `markup without media yields nothing`() {
        assertTrue(resolver.nativeUrls("<html><body>login</body></html>").isEmpty())
        assertTrue(resolver.embedUrls("<html><body>login</body></html>").isEmpty())
    }
}
