package dev.mediagrab.data.convert

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.net.Uri
import java.io.File
import java.io.FileOutputStream

/** Image → JPG/PNG/WEBP, plus "still image → one-frame GIF" for consistency with video output. */
class ImageConverter(private val context: Context) {

    fun convert(
        source: File,
        destination: File,
        format: TargetFormat,
        spec: ConvertSpec,
    ): ConvertResult = try {
        when (format) {
            TargetFormat.GIF -> writeSingleFrameGif(source, destination, spec)
            TargetFormat.JPG, TargetFormat.PNG, TargetFormat.WEBP -> compress(source, destination, format, spec)
            else -> ConvertResult.Failure("${format.label} isn't an image format.")
        }
    } catch (error: Exception) {
        ConvertResult.Failure(error.message ?: "Image conversion failed.")
    }

    private fun compress(source: File, destination: File, format: TargetFormat, spec: ConvertSpec): ConvertResult {
        val bitmap = decodeScaled(source, spec.width)
            ?: return ConvertResult.Failure("Couldn't decode that image.")

        val compressFormat = when (format) {
            TargetFormat.JPG -> Bitmap.CompressFormat.JPEG
            TargetFormat.PNG -> Bitmap.CompressFormat.PNG
            else -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.WEBP
            }
        }

        destination.parentFile?.mkdirs()
        FileOutputStream(destination).use { output ->
            bitmap.compress(compressFormat, spec.normalized().jpegQuality, output)
        }
        bitmap.recycle()

        val bytes = destination.length()
        if (bytes <= 0L) return ConvertResult.Failure("The encoder produced an empty image.")
        return ConvertResult.Success(destination, format.mimeType, "$bytes bytes")
    }

    private fun writeSingleFrameGif(source: File, destination: File, spec: ConvertSpec): ConvertResult {
        val bitmap = decodeScaled(source, spec.width)
            ?: return ConvertResult.Failure("Couldn't decode that image.")
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        bitmap.recycle()

        destination.parentFile?.mkdirs()
        FileOutputStream(destination).use { output ->
            GifEncoder(
                output = output,
                width = width,
                height = height,
                fps = 1,
                loop = false,
                dither = spec.dither,
            ).use { encoder ->
                encoder.addFrame(pixels)
                encoder.finish()
            }
        }
        return ConvertResult.Success(destination, "image/gif", "${destination.length()} bytes")
    }

    private fun decodeScaled(source: File, maxWidth: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(source.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        while (bounds.outWidth / (sampleSize * 2) >= maxWidth.coerceAtLeast(1)) {
            sampleSize *= 2
        }

        val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val decoded = BitmapFactory.decodeFile(source.absolutePath, options) ?: return null
        if (decoded.width <= maxWidth) return decoded

        val ratio = maxWidth.toFloat() / decoded.width
        val scaled = Bitmap.createScaledBitmap(
            decoded,
            maxWidth,
            (decoded.height * ratio).toInt().coerceAtLeast(1),
            true,
        )
        if (scaled !== decoded) decoded.recycle()
        return scaled
    }

    @Suppress("unused")
    private fun uriOf(source: File): Uri = Uri.fromFile(source)
}
