package dev.mediagrab.data.download

import dev.mediagrab.util.MediaSniffer
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadGuardTest {

    @Test
    fun `a 37-byte response is a placeholder`() {
        val reason = DownloadGuard.rejectionReason(37, MediaSniffer.Sniff.IMAGE, expectAudioVideo = true)
        assertTrue(reason, reason!!.contains("placeholder"))
    }

    @Test
    fun `html is rejected with the login hint`() {
        val reason = DownloadGuard.rejectionReason(120_000, MediaSniffer.Sniff.WEB_PAGE, expectAudioVideo = true)
        assertTrue(reason, reason!!.contains("web page"))
    }

    @Test
    fun `json is rejected`() {
        val reason = DownloadGuard.rejectionReason(9_000, MediaSniffer.Sniff.JSON, expectAudioVideo = true)
        assertTrue(reason, reason!!.contains("API response"))
    }

    @Test
    fun `an image where video was expected is hotlink protection`() {
        val reason = DownloadGuard.rejectionReason(180_000, MediaSniffer.Sniff.IMAGE, expectAudioVideo = true)
        assertTrue(reason, reason!!.contains("hotlink"))
    }

    @Test
    fun `an image where an image was expected is fine`() {
        assertNull(DownloadGuard.rejectionReason(180_000, MediaSniffer.Sniff.IMAGE, expectAudioVideo = false))
    }

    @Test
    fun `real media passes`() {
        assertNull(DownloadGuard.rejectionReason(8_000_000, MediaSniffer.Sniff.MEDIA, expectAudioVideo = true))
        assertNull(DownloadGuard.rejectionReason(2_048, MediaSniffer.Sniff.MEDIA, expectAudioVideo = true))
    }
}
