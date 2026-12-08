package dev.mediagrab.util

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MediaSnifferTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun sniff(vararg bytes: Int) = MediaSniffer.sniff(ByteArray(bytes.size) { bytes[it].toByte() })

    private fun sniff(text: String) = MediaSniffer.sniff(text.toByteArray(Charsets.UTF_8))

    @Test
    fun `recognises html players and error pages`() {
        assertEquals(MediaSniffer.Sniff.WEB_PAGE, sniff("<!DOCTYPE html><html><body>nope</body></html>"))
        assertEquals(MediaSniffer.Sniff.WEB_PAGE, sniff("\n  <html lang=\"en\">"))
        assertEquals(MediaSniffer.Sniff.WEB_PAGE, sniff("<?xml version=\"1.0\"?><error/>"))
    }

    @Test
    fun `recognises json payloads`() {
        assertEquals(MediaSniffer.Sniff.JSON, sniff("""{"error":"login required"}"""))
        assertEquals(MediaSniffer.Sniff.JSON, sniff("[1,2,3]"))
    }

    @Test
    fun `recognises mp4 and m4a`() {
        assertEquals(
            MediaSniffer.Sniff.MEDIA,
            sniff(0x00, 0x00, 0x00, 0x18, 'f'.code, 't'.code, 'y'.code, 'p'.code, 'i'.code, 's'.code, 'o'.code, 'm'.code),
        )
    }

    @Test
    fun `recognises images separately from audio and video`() {
        assertEquals(MediaSniffer.Sniff.IMAGE, sniff("GIF89a....."))
        assertEquals(MediaSniffer.Sniff.IMAGE, sniff(0xFF, 0xD8, 0xFF, 0xE0, 0x00))
        assertEquals(MediaSniffer.Sniff.IMAGE, sniff(0x89, 'P'.code, 'N'.code, 'G'.code, 0x0D))
        assertEquals(MediaSniffer.Sniff.IMAGE, sniff("RIFF\u0000\u0000\u0000\u0000WEBPVP8 "))
        assertEquals(MediaSniffer.Sniff.MEDIA, sniff(0x1A, 0x45, 0xDF, 0xA3, 0x01))
    }

    @Test
    fun `recognises audio containers`() {
        assertEquals(MediaSniffer.Sniff.MEDIA, sniff("RIFF....WAVEfmt "))
        assertEquals(MediaSniffer.Sniff.MEDIA, sniff("ID3\u0004"))
        assertEquals(MediaSniffer.Sniff.MEDIA, sniff("OggS"))
        assertEquals(MediaSniffer.Sniff.MEDIA, sniff("fLaC"))
    }

    @Test
    fun `recognises mpeg transport streams`() {
        val bytes = ByteArray(189)
        bytes[0] = 0x47
        bytes[188] = 0x47
        assertEquals(MediaSniffer.Sniff.MEDIA, MediaSniffer.sniff(bytes))
    }

    @Test
    fun `random bytes stay unknown`() {
        assertEquals(MediaSniffer.Sniff.UNKNOWN, sniff(0x01, 0x02, 0x03, 0x04))
        assertEquals(MediaSniffer.Sniff.UNKNOWN, MediaSniffer.sniff(ByteArray(0)))
    }

    @Test
    fun `reads a real file and handles empty files`() {
        val media = temporaryFolder.newFile("clip.gif")
        media.writeBytes("GIF89a".toByteArray())
        assertEquals(MediaSniffer.Sniff.IMAGE, MediaSniffer.sniff(media))

        val video = temporaryFolder.newFile("clip.mp4")
        video.writeBytes(byteArrayOf(0, 0, 0, 0x18) + "ftypisom".toByteArray())
        assertEquals(MediaSniffer.Sniff.MEDIA, MediaSniffer.sniff(video))

        val page = temporaryFolder.newFile("page.bin")
        page.writeText("<!doctype html><html></html>")
        assertEquals(MediaSniffer.Sniff.WEB_PAGE, MediaSniffer.sniff(page))

        val empty: File = temporaryFolder.newFile("empty.bin")
        assertEquals(MediaSniffer.Sniff.UNKNOWN, MediaSniffer.sniff(empty))
    }
}
