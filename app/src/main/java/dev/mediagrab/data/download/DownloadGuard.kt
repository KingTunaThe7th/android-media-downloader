package dev.mediagrab.data.download

import dev.mediagrab.util.MediaSniffer

/**
 * Last check before bytes reach a decoder or the gallery. Catches the three ways a "download"
 * goes wrong on the wild internet: a placeholder/denied response, an HTML error page, and a
 * hotlink-protection image served in place of the video.
 */
object DownloadGuard {

    /** Real media is never this small; hotlink blockers answer with a 37-byte GIF. */
    const val MIN_PLAUSIBLE_BYTES = 2_048L

    fun rejectionReason(
        sizeBytes: Long,
        sniff: MediaSniffer.Sniff,
        expectAudioVideo: Boolean,
    ): String? = when {
        sizeBytes < MIN_PLAUSIBLE_BYTES ->
            "The server sent only $sizeBytes bytes — a placeholder or a blocked response, " +
                "not the file. Try again, or use Record."

        sniff == MediaSniffer.Sniff.WEB_PAGE ->
            "That link returned a web page instead of a media file. The site probably needs " +
                "JavaScript or a login — try a direct link, or use Record."

        sniff == MediaSniffer.Sniff.JSON ->
            "That link returned an API response instead of a media file."

        expectAudioVideo && sniff == MediaSniffer.Sniff.IMAGE ->
            "The server sent an image where a video/audio file was expected (hotlink protection)."

        else -> null
    }
}
