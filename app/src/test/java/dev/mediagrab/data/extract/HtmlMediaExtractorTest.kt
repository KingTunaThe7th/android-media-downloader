package dev.mediagrab.data.extract

import dev.mediagrab.data.model.CandidateOrigin
import dev.mediagrab.data.model.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HtmlMediaExtractorTest {

    private val extractor = HtmlMediaExtractor()
    private val pageUrl = "https://site.test/watch/123"

    @Test
    fun `finds opengraph video with dimensions`() {
        val html = """
            <html><head>
              <meta property="og:title" content="Big Buck Bunny">
              <meta property="og:video:secure_url" content="https://cdn.test/bunny.mp4">
              <meta property="og:video:width" content="1280">
              <meta property="og:video:height" content="720">
              <meta property="og:image" content="https://cdn.test/bunny.jpg">
            </head><body></body></html>
        """.trimIndent()

        val page = extractor.extract(html, pageUrl)

        assertEquals("Big Buck Bunny", page.title)
        assertEquals("https://cdn.test/bunny.jpg", page.thumbnailUrl)
        // one video plus the OpenGraph poster image
        assertEquals(2, page.candidates.size)
        val candidate = page.candidates.first { it.kind == MediaKind.VIDEO }
        assertEquals("https://cdn.test/bunny.mp4", candidate.url)
        assertEquals(1280, candidate.width)
        assertEquals(720, candidate.height)
        assertEquals(CandidateOrigin.OG_VIDEO, candidate.origin)
    }

    @Test
    fun `reads video and source tags plus relative urls`() {
        val html = """
            <html><body>
              <video src="/media/clip.mp4" width="640" height="360"></video>
              <video><source src="/media/alt.webm" type="video/webm"></video>
              <audio src="sound.mp3"></audio>
            </body></html>
        """.trimIndent()

        val page = extractor.extract(html, pageUrl)
        val urls = page.candidates.map { it.url }

        assertTrue(urls.contains("https://site.test/media/clip.mp4"))
        assertTrue(urls.contains("https://site.test/media/alt.webm"))
        assertTrue(urls.contains("https://site.test/watch/sound.mp3"))
        assertEquals(MediaKind.AUDIO, page.candidates.first { it.url.endsWith(".mp3") }.kind)
    }

    @Test
    fun `sees json-ld contentUrl`() {
        val html = """
            <html><body>
              <script type="application/ld+json">
                {"@type":"VideoObject","name":"Trailer","contentUrl":"https://cdn.test/trailer.mp4"}
              </script>
            </body></html>
        """.trimIndent()

        val page = extractor.extract(html, pageUrl)
        assertEquals("https://cdn.test/trailer.mp4", page.candidates.single().url)
        assertEquals(CandidateOrigin.JSON_LD, page.candidates.single().origin)
    }

    @Test
    fun `scans inline scripts for hls manifests`() {
        val html = """
            <html><body>
              <script>
                var player = new Player({ src: "https://cdn.test/live/stream.m3u8?token=1" });
              </script>
            </body></html>
        """.trimIndent()

        val page = extractor.extract(html, pageUrl)
        val candidate = page.candidates.first { it.kind == MediaKind.STREAM }
        assertEquals("https://cdn.test/live/stream.m3u8?token=1", candidate.url)
    }

    @Test
    fun `deduplicates urls that differ only by query`() {
        val html = """
            <html><head>
              <meta property="og:video" content="https://cdn.test/v.mp4?utm=1">
            </head><body>
              <video src="https://cdn.test/v.mp4?utm=2"></video>
            </body></html>
        """.trimIndent()

        val page = extractor.extract(html, pageUrl)
        assertEquals(1, page.candidates.count { it.url.startsWith("https://cdn.test/v.mp4") })
    }

    @Test
    fun `ignores non media anchors and javascript`() {
        val html = """
            <html><body>
              <a href="/about">About</a>
              <a href="javascript:void(0)">Play</a>
              <a href="/downloads/clip.mkv">Download clip</a>
            </body></html>
        """.trimIndent()

        val page = extractor.extract(html, pageUrl)
        assertEquals(1, page.candidates.size)
        val candidate = page.candidates.single()
        assertEquals("https://site.test/downloads/clip.mkv", candidate.url)
        assertEquals("Download clip", candidate.label)
    }

    @Test
    fun `page without media yields no candidates`() {
        val page = extractor.extract("<html><body><p>Nothing here</p></body></html>", pageUrl)
        assertTrue(page.candidates.isEmpty())
    }

    @Test
    fun `falls back to document title`() {
        val page = extractor.extract("<html><head><title>Page title</title></head></html>", pageUrl)
        assertNotNull(page.title)
        assertEquals("Page title", page.title)
        assertFalse(page.candidates.isNotEmpty())
    }

    @Test
    fun `an embed player in og-video is not offered as media`() {
        // Real tags from https://youtu.be/FRBGNYhy3X8 (mobile UA).
        val html = """
            <html><head>
              <meta property="og:title" content="Some video - YouTube">
              <meta property="og:video:url" content="https://www.youtube.com/embed/FRBGNYhy3X8">
              <meta property="og:video:secure_url" content="https://www.youtube.com/embed/FRBGNYhy3X8">
              <meta property="og:video:type" content="text/html">
              <meta property="og:video:width" content="1280">
              <meta property="og:video:height" content="720">
              <meta name="twitter:player" content="https://www.youtube.com/embed/FRBGNYhy3X8">
            </head><body></body></html>
        """.trimIndent()

        val page = extractor.extract(html, pageUrl)

        assertEquals("Some video - YouTube", page.title)
        assertTrue("the embed page must not become a candidate", page.candidates.isEmpty())
        assertTrue(page.embedPlayerDetected)
    }

    @Test
    fun `og-video pointing at a real file keeps its declared mime`() {
        val html = """
            <html><head>
              <meta property="og:video:type" content="video/mp4">
              <meta property="og:video:secure_url" content="https://cdn.test/real.mp4">
            </head></html>
        """.trimIndent()

        val page = extractor.extract(html, pageUrl)

        val candidate = page.candidates.single()
        assertEquals("https://cdn.test/real.mp4", candidate.url)
        assertEquals("video/mp4", candidate.mimeType)
        assertFalse(page.embedPlayerDetected)
    }

    @Test
    fun `twitter player without a stream marks the page as an embed`() {
        val html = """
            <html><head>
              <meta name="twitter:player" content="https://player.test/embed/1">
              <meta property="og:image" content="https://cdn.test/poster.jpg">
            </head></html>
        """.trimIndent()

        val page = extractor.extract(html, pageUrl)

        assertTrue(page.embedPlayerDetected)
        assertTrue("only the poster may remain", page.candidates.none { it.kind == MediaKind.VIDEO })
    }
}
