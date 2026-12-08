package dev.mediagrab.data.convert

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume

/**
 * Media3-backed re-encode/remux: trims, downscales and strips video using the platform codecs,
 * so conversions work without native FFmpeg. Transformer insists on a Looper thread.
 */
@androidx.annotation.OptIn(UnstableApi::class)
class TransformerConverter(private val context: Context) {

    suspend fun transcode(
        source: File,
        destination: File,
        format: TargetFormat,
        spec: ConvertSpec,
        onProgress: (Int) -> Unit = {},
    ): ConvertResult = withContext(Dispatchers.Main) {
        val normalized = spec.normalized()

        // Clipping lives on MediaItem in Media3 1.11 (it moved out of EditedMediaItem).
        val clipBuilder = MediaItem.ClippingConfiguration.Builder()
        var needsClipping = false
        if (normalized.trimStartMs > 0L) {
            clipBuilder.setStartPositionMs(normalized.trimStartMs)
            needsClipping = true
        }
        normalized.trimEndMs?.let {
            clipBuilder.setEndPositionMs(it)
            needsClipping = true
        }

        val mediaItem = MediaItem.Builder()
            .setUri(Uri.fromFile(source))
            .apply { if (needsClipping) setClippingConfiguration(clipBuilder.build()) }
            .build()

        val editedMediaItem = EditedMediaItem.Builder(mediaItem)
            .apply {
                if (format.isAudioOnly) {
                    setRemoveVideo(true)
                } else {
                    format.maxWidth?.let { maxWidth ->
                        setEffects(
                            Effects(
                                emptyList(),
                                listOf(
                                    Presentation.createForWidthAndHeight(
                                        maxWidth,
                                        maxWidth,
                                        Presentation.LAYOUT_SCALE_TO_FIT,
                                    ),
                                ),
                            ),
                        )
                    }
                }
            }
            .build()

        val outputMimeType = if (format.isAudioOnly) MimeTypes.AUDIO_AAC else MimeTypes.VIDEO_H264
        destination.parentFile?.mkdirs()

        suspendCancellableCoroutine { continuation ->
            val handler = Handler(Looper.getMainLooper())
            val progressHolder = ProgressHolder()
            var transformer: Transformer? = null

            fun finish(result: ConvertResult) {
                handler.removeCallbacksAndMessages(null)
                if (continuation.isActive) continuation.resume(result)
            }

            val poller = object : Runnable {
                override fun run() {
                    val active = transformer ?: return
                    if (active.getProgress(progressHolder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                        onProgress(progressHolder.progress.coerceIn(0, 100))
                    }
                    handler.postDelayed(this, PROGRESS_POLL_MS)
                }
            }

            val listener = object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    val bytes = destination.length()
                    if (bytes <= 0L) {
                        finish(ConvertResult.Failure("Conversion produced an empty file."))
                        return
                    }
                    finish(ConvertResult.Success(destination, outputMimeType, "$bytes bytes"))
                }

                override fun onError(
                    composition: Composition,
                    exportResult: ExportResult,
                    exportException: ExportException,
                ) {
                    finish(ConvertResult.Failure(friendlyError(exportException)))
                }
            }

            try {
                transformer = Transformer.Builder(context)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .addListener(listener)
                    .build()
                transformer?.start(editedMediaItem, destination.absolutePath)
                handler.postDelayed(poller, PROGRESS_POLL_MS)
            } catch (error: Exception) {
                finish(ConvertResult.Failure(error.message ?: "Couldn't start the conversion."))
            }

            continuation.invokeOnCancellation {
                handler.removeCallbacksAndMessages(null)
                transformer?.cancel()
            }
        }
    }

    private fun friendlyError(error: ExportException): String {
        val raw = error.message ?: "Export failed"
        return when {
            raw.contains("decoder", true) -> "This device can't decode that file ($raw)."
            raw.contains("encoder", true) -> "No encoder is available for this format ($raw)."
            else -> raw
        }
    }

    private companion object {
        const val PROGRESS_POLL_MS = 250L
    }
}
