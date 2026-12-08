package dev.mediagrab.data.extract.site

import dev.mediagrab.data.model.MediaKind
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InstagramResolverTest {

    private val resolver = InstagramResolver(OkHttpClient())

    @Test
    fun `finds the shortcode in reel and post links`() {
        assertEquals(
            "DgkYGsXNVUh",
            resolver.shortcode(
                "https://www.instagram.com/reel/DgkYGsXNVUh/?utm_source=ig_web_copy_link&bqrl=x",
            ),
        )
        assertEquals("AbC-9_x", resolver.shortcode("https://www.instagram.com/p/AbC-9_x/"))
        assertNull(resolver.shortcode("https://www.instagram.com/"))
    }

    @Test
    fun `reads the media id from the oembed response`() {
        assertEquals(
            "4045464378352686369_73141297680",
            resolver.mediaIdFrom("""{"version":"1.0","title":"x","media_id":"4045464378352686369_73141297680"}"""),
        )
        assertNull(resolver.mediaIdFrom("""{"status":"fail"}"""))
    }

    @Test
    fun `picks the highest resolution video rendition`() {
        val json = """
            {"items":[{"video_versions":[
                {"url":"https://scontent.test/small.mp4","width":480,"height":854},
                {"url":"https://scontent.test/big.mp4","width":1080,"height":1920}],
              "image_versions2":{"candidates":[{"url":"https://scontent.test/poster.jpg"}]}}]}
        """.trimIndent()

        val candidate = resolver.candidateFrom(json)!!

        assertEquals("https://scontent.test/big.mp4", candidate.url)
        assertEquals(MediaKind.VIDEO, candidate.kind)
        assertEquals("1080x1920", candidate.label)
    }

    @Test
    fun `falls back to the image for photo posts`() {
        val json = """{"items":[{"image_versions2":{"candidates":[{"url":"https://scontent.test/p.jpg"}]}}]}"""

        val candidate = resolver.candidateFrom(json)!!

        assertEquals(MediaKind.IMAGE, candidate.kind)
        assertEquals("https://scontent.test/p.jpg", candidate.url)
    }

    @Test
    fun `a login wall yields nothing`() {
        val json = """{"message":"Please wait a few minutes before you try again.","require_login":true,"status":"fail"}"""
        assertNull(resolver.candidateFrom(json))
    }
}
