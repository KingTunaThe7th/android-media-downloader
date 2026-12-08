package dev.mediagrab.data.extract

import dev.mediagrab.data.model.MediaKind
import dev.mediagrab.data.model.ResolveOutcome
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MediaResolverTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun resolver() = MediaResolver(OkHttpProbe.defaultClient())

    private fun respond(html: String = "", contentType: String = "text/html; charset=utf-8", status: Int = 200) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                // A HEAD response must not carry a body, otherwise the next response on the
                // same keep-alive connection starts with leftover body bytes.
                val isHead = request.method.equals("HEAD", ignoreCase = true)
                return MockResponse()
                    .setResponseCode(status)
                    .setHeader("Content-Type", contentType)
                    .setHeader("Content-Length", html.toByteArray().size)
                    .apply { if (!isHead) setBody(html) }
            }
        }
    }

    @Test
    fun `a direct media url resolves without scraping`() = runBlocking {
        respond("", contentType = "video/mp4")

        val outcome = resolver().resolve(server.url("/movie.mp4").toString())

        assertTrue("expected Found but got $outcome", outcome is ResolveOutcome.Found)
        val resolution = (outcome as ResolveOutcome.Found).resolution
        assertTrue(resolution.direct)
        assertEquals(1, resolution.candidates.size)
        assertEquals(MediaKind.VIDEO, resolution.candidates.single().kind)
    }

    @Test
    fun `an html page is scraped and ranked`() = runBlocking {
        val html = """
            <html><head>
              <meta property="og:title" content="Great Clip">
              <meta property="og:image" content="/thumb.jpg">
            </head><body>
              <video src="/media/720.mp4" width="1280" height="720"></video>
              <video src="/media/360.mp4" width="640" height="360"></video>
              <img src="/thumb.jpg" width="800" height="450">
            </body></html>
        """.trimIndent()
        respond(html, contentType = "text/html")

        val outcome = resolver().resolve(server.url("/watch").toString())

        assertTrue("expected Found but got $outcome", outcome is ResolveOutcome.Found)
        val resolution = (outcome as ResolveOutcome.Found).resolution
        assertEquals("Great Clip", resolution.pageTitle)
        assertFalse(resolution.direct)
        assertTrue(resolution.candidates.size >= 2)
        assertTrue(resolution.candidates.first().url.endsWith("720.mp4"))
    }

    @Test
    fun `a page without media fails with a helpful message`() = runBlocking {
        respond("<html><body><p>Nothing to see</p></body></html>")

        val outcome = resolver().resolve(server.url("/empty").toString())

        assertTrue(outcome is ResolveOutcome.Failed)
        val failed = outcome as ResolveOutcome.Failed
        assertTrue("message was: ${failed.message}", failed.message.contains("No downloadable media"))
    }

    @Test
    fun `garbage input fails fast without network access`() = runBlocking {
        val outcome = resolver().resolve("not a link at all")

        assertTrue(outcome is ResolveOutcome.Failed)
        assertTrue((outcome as ResolveOutcome.Failed).message.contains("web link"))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `master playlists expand into variants`() = runBlocking {
        val master = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=900000,RESOLUTION=640x360
            low.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=4000000,RESOLUTION=1920x1080
            high.m3u8
        """.trimIndent()
        respond(master, contentType = "application/vnd.apple.mpegurl")

        val outcome = resolver().resolve(server.url("/live/master.m3u8").toString())

        assertTrue("expected Found but got $outcome", outcome is ResolveOutcome.Found)
        val resolution = (outcome as ResolveOutcome.Found).resolution
        assertEquals(2, resolution.candidates.size)
        assertEquals("1080p", resolution.candidates.first().label)
        assertEquals(MediaKind.STREAM, resolution.candidates.first().kind)
    }

    @Test
    fun `gone pages produce a specific error`() = runBlocking {
        respond("", contentType = "text/html", status = 404)

        val outcome = resolver().resolve(server.url("/missing").toString())

        assertTrue(outcome is ResolveOutcome.Failed)
        assertTrue((outcome as ResolveOutcome.Failed).message.contains("gone"))
    }
}
