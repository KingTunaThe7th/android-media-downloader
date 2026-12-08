package dev.mediagrab.data.download

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

/**
 * Muxes a video-only file and an audio-only file into one MP4 by copying samples — no
 * re-encoding, so it is fast and lossless. Reddit (and any DASH source) hands out exactly that
 * pair: video without sound plus a separate audio track.
 */
class MediaMerger {

    sealed interface Result {
        data class Success(val bytes: Long) : Result
        data class Failure(val message: String) : Result
    }

    fun merge(
        video: File,
        audio: File,
        output: File,
        onProgress: (Int) -> Unit = {},
    ): Result {
        val videoExtractor = MediaExtractor()
        val audioExtractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        return try {
            videoExtractor.setDataSource(video.absolutePath)
            audioExtractor.setDataSource(audio.absolutePath)

            val videoTrack = firstTrack(videoExtractor, "video/")
                ?: return Result.Failure("The downloaded video has no readable video track.")
            val audioTrack = firstTrack(audioExtractor, "audio/")
                ?: return Result.Failure("The downloaded audio has no readable audio track.")

            videoExtractor.selectTrack(videoTrack)
            audioExtractor.selectTrack(audioTrack)
            val videoFormat = videoExtractor.getTrackFormat(videoTrack)
            val audioFormat = audioExtractor.getTrackFormat(audioTrack)

            output.parentFile?.mkdirs()
            runCatching { if (output.exists()) output.delete() }
            val created = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = created
            val videoOut = created.addTrack(videoFormat)
            val audioOut = created.addTrack(audioFormat)
            created.start()

            copyTrack(videoExtractor, created, videoOut, videoFormat) { fraction ->
                onProgress((fraction * 0.7f).toInt().coerceIn(0, 70))
            }
            copyTrack(audioExtractor, created, audioOut, audioFormat) { fraction ->
                onProgress((70 + fraction * 0.3f).toInt().coerceIn(70, 99))
            }

            created.stop()
            onProgress(100)
            Result.Success(output.length())
        } catch (error: Exception) {
            runCatching { if (output.exists()) output.delete() }
            Result.Failure(error.message ?: "Merging the audio and video failed.")
        } finally {
            runCatching { muxer?.release() }
            runCatching { videoExtractor.release() }
            runCatching { audioExtractor.release() }
        }
    }

    private fun firstTrack(extractor: MediaExtractor, mimePrefix: String): Int? {
        for (index in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME).orEmpty()
            if (mime.startsWith(mimePrefix)) return index
        }
        return null
    }

    private fun copyTrack(
        extractor: MediaExtractor,
        muxer: MediaMuxer,
        trackIndex: Int,
        format: MediaFormat,
        onFraction: (Float) -> Unit,
    ) {
        val bufferSize = format.getIntOr(MediaFormat.KEY_MAX_INPUT_SIZE, DEFAULT_BUFFER_SIZE)
            .coerceAtLeast(DEFAULT_BUFFER_SIZE)
        val buffer = ByteBuffer.allocateDirect(bufferSize)
        val info = MediaCodec.BufferInfo()
        val durationUs = format.getLongOr(MediaFormat.KEY_DURATION, 0L)

        while (true) {
            val size = extractor.readSampleData(buffer, 0)
            if (size < 0) break
            info.offset = 0
            info.size = size
            info.presentationTimeUs = extractor.sampleTime
            // MediaExtractor reports SAMPLE_FLAG_SYNC; the muxer wants BUFFER_FLAG_KEY_FRAME.
            info.flags = if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) {
                MediaCodec.BUFFER_FLAG_KEY_FRAME
            } else {
                0
            }
            muxer.writeSampleData(trackIndex, buffer, info)
            if (durationUs > 0L && info.presentationTimeUs > 0L) {
                onFraction((info.presentationTimeUs.toFloat() / durationUs).coerceIn(0f, 1f))
            }
            if (!extractor.advance()) break
        }
    }

    private fun MediaFormat.getIntOr(key: String, fallback: Int): Int =
        if (containsKey(key)) runCatching { getInteger(key) }.getOrDefault(fallback) else fallback

    private fun MediaFormat.getLongOr(key: String, fallback: Long): Long =
        if (containsKey(key)) runCatching { getLong(key) }.getOrDefault(fallback) else fallback

    private companion object {
        const val DEFAULT_BUFFER_SIZE = 1024 * 1024
    }
}
