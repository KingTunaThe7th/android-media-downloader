package dev.mediagrab.data.extract

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class M3u8ParserTest {

    @Test
    fun `detects master versus media playlists`() {
        val master = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=800000\nlow.m3u8"
        val media = "#EXTM3U\n#EXT-X-TARGETDURATION:4\n#EXTINF:4.0,\nseg1.ts"
        assertTrue(M3u8Parser.isMasterPlaylist(master))
        assertFalse(M3u8Parser.isMasterPlaylist(media))
        assertTrue(M3u8Parser.isMediaPlaylist(media))
    }

    @Test
    fun `parses variants sorted by resolution`() {
        val master = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080,CODECS="avc1.640028,mp4a.40.2"
            high/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360
            low/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2000000,RESOLUTION=1280x720
            mid/index.m3u8
        """.trimIndent()

        val variants = M3u8Parser.parseMaster(master, "https://cdn.test/hls/master.m3u8")

        assertEquals(3, variants.size)
        assertEquals("1080p", variants[0].label)
        assertEquals("https://cdn.test/hls/high/index.m3u8", variants[0].url)
        assertEquals(1920, variants[0].width)
        assertEquals(1080, variants[0].height)
        assertEquals(5_000_000L, variants[0].bandwidth)
        assertEquals("720p", variants[1].label)
        assertEquals("360p", variants[2].label)
    }

    @Test
    fun `attribute parsing respects quoted commas`() {
        val attributes = M3u8Parser.parseAttributes(
            """BANDWIDTH=1234,RESOLUTION=640x360,CODECS="avc1.4d401e,mp4a.40.2"""",
        )
        assertEquals("1234", attributes["BANDWIDTH"])
        assertEquals("640x360", attributes["RESOLUTION"])
        assertEquals("avc1.4d401e,mp4a.40.2", attributes["CODECS"])
    }

    @Test
    fun `collects and resolves segment urls`() {
        val media = """
            #EXTM3U
            #EXT-X-TARGETDURATION:6
            #EXTINF:6.0,
            seg-1.ts
            #EXTINF:6.0,
            https://other.test/seg-2.ts
            #EXTINF:6.0,
            /abs/seg-3.ts
        """.trimIndent()

        val segments = M3u8Parser.parseSegments(media, "https://cdn.test/hls/low/index.m3u8")

        assertEquals(
            listOf(
                "https://cdn.test/hls/low/seg-1.ts",
                "https://other.test/seg-2.ts",
                "https://cdn.test/abs/seg-3.ts",
            ),
            segments,
        )
    }

    @Test
    fun `detects encryption`() {
        val encrypted = """
            #EXTM3U
            #EXT-X-KEY:METHOD=AES-128,URI="key.bin"
            #EXTINF:6.0,
            seg-1.ts
        """.trimIndent()
        val clear = """
            #EXTM3U
            #EXT-X-KEY:METHOD=NONE
            #EXTINF:6.0,
            seg-1.ts
        """.trimIndent()

        assertTrue(M3u8Parser.isEncrypted(encrypted))
        assertFalse(M3u8Parser.isEncrypted(clear))
    }

    @Test
    fun `target duration and empty master`() {
        assertEquals(4L, M3u8Parser.targetDurationSeconds("#EXTM3U\n#EXT-X-TARGETDURATION:4"))
        assertNull(M3u8Parser.targetDurationSeconds("#EXTM3U"))
        assertTrue(M3u8Parser.parseMaster("#EXTM3U", "https://cdn.test/m.m3u8").isEmpty())
    }
}
