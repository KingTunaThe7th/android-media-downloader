package dev.mediagrab.data.convert

import android.content.Context
import java.io.File

/**
 * Single entry point for "I have these bytes, the user wants that format". Routes to the
 * cheapest tool that can do the job: platform decoders, Media3 or our own GIF encoder.
 */
class MediaConverter(
    private val gifConverter: GifConverter,
    private val imageConverter: ImageConverter,
    private val transformerConverter: TransformerConverter,
    private val wavConverter: WavConverter = WavConverter(),
) {

    constructor(context: Context) : this(
        gifConverter = GifConverter(context),
        imageConverter = ImageConverter(context),
        transformerConverter = TransformerConverter(context),
    )

    suspend fun convert(
        source: File,
        destination: File,
        format: TargetFormat,
        spec: ConvertSpec,
        onProgress: (Int) -> Unit = {},
    ): ConvertResult = when {
        format == TargetFormat.GIF -> gifConverter.convert(source, destination, spec, onProgress)
        format.isImageOutput -> imageConverter.convert(source, destination, format, spec)
        format == TargetFormat.WAV -> wavConverter.convert(source, destination, spec)
        format.isVideoOutput || format == TargetFormat.M4A ->
            transformerConverter.transcode(source, destination, format, spec, onProgress)
        format.requiresFfmpeg && !dev.mediagrab.BuildConfig.FFMPEG_ENABLED ->
            ConvertResult.Failure(
                "Saving as ${format.label} needs the optional FFmpeg build " +
                    "(./gradlew assembleDebug -PwithFfmpeg=true).",
            )
        else -> ConvertResult.Failure("MediaGrab can't produce ${format.label} from this source.")
    }

    fun defaultExtension(format: TargetFormat): String = format.extension
}
