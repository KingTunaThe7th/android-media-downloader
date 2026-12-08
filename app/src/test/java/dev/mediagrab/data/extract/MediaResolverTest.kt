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

        // The media URLs must answer as media: the resolver probes them and now discards
        // anything that comes back as a web page.
        route { request ->
            when (request.path) {
                "/media/720.mp4", "/media/360.mp4" -> responseFor(request, "", "video/mp4")
                "/thumb.jpg" -> responseFor(request, "", "image/jpeg")
                else -> responseFor(request, html, "text/html")
            }
        }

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

    // --- regressions from real-device logs (YouTube embed, Facebook HEAD rejection) ---------

    private fun route(handler: (RecordedRequest) -> MockResponse) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = handler(request)
        }
    }

    private fun responseFor(
        request: RecordedRequest,
        body: String,
        contentType: String,
        status: Int = 200,
    ): MockResponse {
        val isHead = request.method.equals("HEAD", ignoreCase = true)
        return MockResponse()
            .setResponseCode(status)
            .setHeader("Content-Type", contentType)
            .setHeader("Content-Length", body.toByteArray().size)
            .apply { if (!isHead) setBody(body) }
    }

    @Test
    fun `a candidate that answers with html is discarded`() = runBlocking {
        val page = """
            <html><head>
              <meta property="og:video:type" content="video/mp4">
              <meta property="og:video" content="/fake.mp4">
            </head></html>
        """.trimIndent()

        route { request ->
            when (request.path) {
                "/fake.mp4" -> responseFor(request, "<html>not found</html>", "text/html")
                else -> responseFor(request, page, "text/html")
            }
        }

        val outcome = resolver().resolve(server.url("/watch").toString())

        assertTrue("expected Failed but got $outcome", outcome is ResolveOutcome.Failed)
    }

    @Test
    fun `an embed-only page reports the embed reason`() = runBlocking {
        val page = """
            <html><head>
              <meta property="og:video:url" content="https://www.youtube.com/embed/FRBGNYhy3X8">
              <meta property="og:video:type" content="text/html">
              <meta name="twitter:player" content="https://www.youtube.com/embed/FRBGNYhy3X8">
              <meta property="og:image" content="/thumb.jpg">
            </head></html>
        """.trimIndent()

        route { request ->
            // The poster image answers as an image, so it survives filtering: the rule under
            // test is "embed player + only images left" -> refuse, don't offer the thumbnail.
            when (request.path) {
                "/thumb.jpg" -> responseFor(request, "", "image/jpeg")
                else -> responseFor(request, page, "text/html")
            }
        }

        val outcome = resolver().resolve(server.url("/watch").toString())

        assertTrue(outcome is ResolveOutcome.Failed)
        val message = (outcome as ResolveOutcome.Failed).message
        assertTrue("unhelpful message: $message", message.contains("embeds a player") || message.contains("YouTube"))
    }

    @Test
    fun `retries with a desktop user agent when the mobile page is empty`() = runBlocking {
        val empty = "<html><body><p>Log in to continue</p></body></html>"
        val rich = """
            <html><head>
              <meta property="og:video:type" content="video/mp4">
              <meta property="og:video" content="/v/clip.mp4">
            </head></html>
        """.trimIndent()

        route { request ->
            val desktop = request.getHeader("User-Agent")?.contains("Windows NT") == true
            when (request.path) {
                "/v/clip.mp4" -> responseFor(request, "", "video/mp4")
                else -> responseFor(request, if (desktop) rich else empty, "text/html")
            }
        }

        val outcome = resolver().resolve(server.url("/p/abc").toString())

        assertTrue("expected Found but got $outcome", outcome is ResolveOutcome.Found)
        val resolution = (outcome as ResolveOutcome.Found).resolution
        assertEquals(1, resolution.candidates.size)
        assertTrue(resolution.candidates.first().url.endsWith("/v/clip.mp4"))
    }

    @Test
    fun `falls back to a range GET when the site rejects HEAD`() = runBlocking {
        val page = """<html><head><meta property="og:video" content="/v/ok.mp4"></head></html>"""

        route { request ->
            val isHead = request.method.equals("HEAD", ignoreCase = true)
            when {
                request.path == "/blocked" && isHead -> MockResponse().setResponseCode(400)
                request.path == "/blocked" -> responseFor(request, page, "text/html")
                request.path == "/v/ok.mp4" -> responseFor(request, "", "video/mp4")
                else -> MockResponse().setResponseCode(404)
            }
        }

        val outcome = resolver().resolve(server.url("/blocked").toString())

        assertTrue("expected Found but got $outcome", outcome is ResolveOutcome.Found)
    }

    @Test
    fun `tries a crawler user agent when mobile and desktop get nothing`() = runBlocking {
        val empty = "<html><body><p>Log in</p></body></html>"
        val rich = """<html><head><meta property="og:video" content="/v/clip.mp4"></head></html>"""

        route { request ->
            val agent = request.getHeader("User-Agent").orEmpty()
            when {
                request.path == "/v/clip.mp4" -> responseFor(request, "", "video/mp4")
                agent.contains("facebookexternalhit") -> responseFor(request, rich, "text/html")
                else -> responseFor(request, empty, "text/html")
            }
        }

        val outcome = resolver().resolve(server.url("/reel/1").toString())

        assertTrue("expected Found but got $outcome", outcome is ResolveOutcome.Found)
        val resolution = (outcome as ResolveOutcome.Found).resolution
        assertTrue(resolution.candidates.first().url.endsWith("/v/clip.mp4"))
    }

    @Test
    fun `an ordinary page offering only an image still resolves`() = runBlocking {
        val page = """<html><head><meta property="og:image" content="/photo.jpg"></head></html>"""

        route { request ->
            when (request.path) {
                "/photo.jpg" -> responseFor(request, "", "image/jpeg")
                else -> responseFor(request, page, "text/html")
            }
        }

        val outcome = resolver().resolve(server.url("/gallery/1").toString())

        assertTrue("expected Found but got $outcome", outcome is ResolveOutcome.Found)
        val resolution = (outcome as ResolveOutcome.Found).resolution
        assertTrue(resolution.candidates.all { it.kind == MediaKind.IMAGE })
    }

    @Test
    fun `a video url answering with an image is treated as a placeholder`() = runBlocking {
        val page = """
            <html><head>
              <meta property="og:video:type" content="video/mp4">
              <meta property="og:video" content="/premium.mp4">
            </head><body>
              <video src="/real.mp4"></video>
            </body></html>
        """.trimIndent()

        route { request ->
            when (request.path) {
                // Premium-only originals answer with a hotlink gif.
                "/premium.mp4" -> responseFor(request, "", "image/gif")
                "/real.mp4" -> responseFor(request, "", "video/mp4")
                else -> responseFor(request, page, "text/html")
            }
        }

        val outcome = resolver().resolve(server.url("/watch").toString())

        assertTrue("expected Found but got $outcome", outcome is ResolveOutcome.Found)
        val candidates = (outcome as ResolveOutcome.Found).resolution.candidates
        assertTrue("placeholder should be dropped: $candidates", candidates.none { it.url.endsWith("/premium.mp4") })
        assertTrue("real file should survive: $candidates", candidates.any { it.url.endsWith("/real.mp4") })
    }
}
