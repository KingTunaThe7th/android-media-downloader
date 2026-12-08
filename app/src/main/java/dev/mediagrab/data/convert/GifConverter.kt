package dev.mediagrab.data.convert

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import dev.mediagrab.util.Formats
import java.io.File
import java.io.FileOutputStream

/**
 * Turns any video/stream the device can decode into an animated GIF.
 *
 * Frames come from [MediaMetadataRetriever], which is the only frame-accurate decoder that is
 * guaranteed to exist on every API 26+ device without shipping native code. The GIF writing
 * itself is pure Kotlin ([GifEncoder]).
 */
class GifConverter(private val context: Context) {

    fun convert(
        source: File,
        destination: File,
        spec: ConvertSpec,
        onProgress: (Int) -> Unit = {},
    ): ConvertResult {
        val normalized = spec.normalized()
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, Uri.fromFile(source))
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            val sourceWidth = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull() ?: 0
            val sourceHeight = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: 0
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                ?.toIntOrNull() ?: 0

            if (durationMs <= 0L || sourceWidth <= 0 || sourceHeight <= 0) {
                return ConvertResult.Failure("That file has no decodable video track.")
            }

            val startMs = normalized.trimStartMs.coerceIn(0L, (durationMs - 100L).coerceAtLeast(0L))
            val endMs = (normalized.trimEndMs ?: durationMs).coerceIn(startMs + 100L, durationMs)
            val rotated = rotation == 90 || rotation == 270
            val effectiveWidth = if (rotated) sourceHeight else sourceWidth
            val effectiveHeight = if (rotated) sourceWidth else sourceHeight

            val targetWidth = minOf(normalized.width, effectiveWidth).let { it - (it % 2) }.coerceAtLeast(96)
            val targetHeight = ((targetWidth.toDouble() * effectiveHeight) / effectiveWidth)
                .toInt().let { it - (it % 2) }.coerceAtLeast(2)

            val frameIntervalMs = 1000L / normalized.fps.coerceIn(5, 30)
            val frameCount = (((endMs - startMs) / frameIntervalMs).toInt() + 1).coerceIn(1, MAX_FRAMES)

            destination.parentFile?.mkdirs()

            FileOutputStream(destination).use { output ->
                GifEncoder(
                    output = output,
                    width = targetWidth,
                    height = targetHeight,
                    fps = normalized.fps,
                    loop = normalized.loop,
                    dither = normalized.dither,
                ).use { encoder ->
                    // Prime the palette from three spread-out frames for stable colour.
                    val paletteFrames = (0..2).mapNotNull { index ->
                        val position = startMs + ((endMs - startMs) * index) / 2
                        val frame = frameAt(retriever, position, targetWidth, targetHeight)
                            ?: return@mapNotNull null
                        IntArray(targetWidth * targetHeight).also { pixels ->
                            frame.getPixels(pixels, 0, targetWidth, 0, 0, targetWidth, targetHeight)
                            frame.recycle()
                        }
                    }
                    if (paletteFrames.isNotEmpty()) {
                        encoder.setPalette(GifEncoder.paletteFrom(paletteFrames))
                    }

                    for (index in 0 until frameCount) {
                        val position = startMs + index * frameIntervalMs
                        if (position > endMs) break
                        val frame = frameAt(retriever, position, targetWidth, targetHeight)
                            ?: continue
                        val pixels = IntArray(targetWidth * targetHeight)
                        frame.getPixels(pixels, 0, targetWidth, 0, 0, targetWidth, targetHeight)
                        if (!frame.isRecycled) frame.recycle()
                        encoder.addFrame(pixels)
                        onProgress(((index + 1) * 100) / frameCount)
                    }
                    encoder.finish()
                    if (encoder.frameCount == 0) {
                        return ConvertResult.Failure("Couldn't grab any frames from that video.")
                    }
                }
            }

            return ConvertResult.Success(
                file = destination,
                mimeType = "image/gif",
                description = "${Formats.size(destination.length())} GIF",
            )
        } catch (error: Exception) {
            return ConvertResult.Failure(error.message ?: "GIF conversion failed.")
        } finally {
            runCatching { retriever.release() }
        }
    }

    @Suppress("DEPRECATION")
    private fun frameAt(
        retriever: MediaMetadataRetriever,
        positionMs: Long,
        width: Int,
        height: Int,
    ): Bitmap? = runCatching {
        val frame = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
            retriever.getScaledFrameAtTime(
                positionMs * 1000L,
                MediaMetadataRetriever.OPTION_CLOSEST,
                width,
                height,
            )
        } else {
            retriever.getFrameAtTime(positionMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
                ?.let { if (it.width == width && it.height == height) it else Bitmap.createScaledBitmap(it, width, height, true) }
        }
        frame
    }.getOrNull()

    companion object {
        /** GIFs get huge fast; 450 frames is already 15s at 30fps. */
        const val MAX_FRAMES = 450
    }
}
