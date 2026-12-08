package dev.mediagrab.data.convert

import dev.mediagrab.data.convert.gif.GifWriter
import dev.mediagrab.data.convert.gif.MedianCut
import dev.mediagrab.data.convert.gif.PaletteMapper
import java.io.Closeable
import java.io.OutputStream

/**
 * Streaming animated-GIF encoder: frames are quantised against a shared palette and written
 * straight to [output], so memory stays flat no matter how long the clip is.
 *
 * Pixels are ARGB ints (`0xAARRGGBB`) — the same layout as `Bitmap.getPixels`.
 */
class GifEncoder(
    private val output: OutputStream,
    private val width: Int,
    private val height: Int,
    val fps: Int = 12,
    private val loop: Boolean = true,
    private val dither: Boolean = true,
) : Closeable {

    private var palette: IntArray? = null
    private var writer: GifWriter? = null
    private var mapper: PaletteMapper? = null
    private var closed = false

    var frameCount: Int = 0
        private set

    val frameDelayCentis: Int get() = (100.0 / fps.coerceIn(1, 50)).toInt().coerceAtLeast(2)

    /** Pre-compute the palette from representative frames (call before the first [addFrame]). */
    fun setPalette(colors: IntArray) {
        check(writer == null) { "Palette must be set before the first frame" }
        palette = colors.copyOf(minOf(colors.size, MAX_COLORS))
    }

    fun addFrame(argb: IntArray) {
        require(!closed) { "Encoder already finished" }
        require(argb.size == width * height) {
            "Frame has ${argb.size} pixels, expected ${width * height}"
        }
        if (writer == null) {
            if (palette == null) palette = MedianCut.buildPalette(samplePixels(argb), MAX_COLORS)
            begin()
        }
        val indices = ByteArray(width * height)
        mapper?.map(argb, indices, width)
        writer?.writeFrame(indices, frameDelayCentis)
        frameCount++
    }

    private fun begin() {
        val colors = palette ?: intArrayOf(0x000000)
        val newWriter = GifWriter(output, width, height, colors, loop)
        newWriter.writeHeader()
        writer = newWriter
        mapper = PaletteMapper(colors, dither)
    }

    override fun close() {
        finish()
    }

    fun finish() {
        if (closed) return
        closed = true
        val activeWriter = writer
        if (activeWriter == null) {
            // No frames were supplied — emit a single black frame so the file is still valid.
            val colors = palette ?: intArrayOf(0x000000)
            val fallbackWriter = GifWriter(output, width, height, colors, loop)
            fallbackWriter.writeHeader()
            fallbackWriter.writeFrame(ByteArray(width * height), frameDelayCentis)
            fallbackWriter.writeTrailer()
            frameCount = 1
            return
        }
        activeWriter.writeTrailer()
    }

    private fun samplePixels(frame: IntArray, budget: Int = 60_000): IntArray {
        if (frame.size <= budget) return frame
        val step = (frame.size / budget).coerceAtLeast(1)
        val sampled = ArrayList<Int>(budget)
        var index = 0
        while (index < frame.size) {
            sampled.add(frame[index])
            index += step
        }
        return sampled.toIntArray()
    }

    companion object {
        const val MAX_COLORS = 256

        /** Builds one palette from several frames so a clip doesn't shift colour half-way. */
        fun paletteFrom(frames: List<IntArray>, maxColors: Int = MAX_COLORS): IntArray {
            if (frames.isEmpty()) return intArrayOf(0x000000)
            val perFrameBudget = (120_000 / frames.size).coerceAtLeast(4_000)
            val samples = ArrayList<Int>(perFrameBudget * frames.size)
            for (frame in frames) {
                val step = (frame.size / perFrameBudget).coerceAtLeast(1)
                var index = 0
                while (index < frame.size) {
                    samples.add(frame[index])
                    index += step
                }
            }
            return MedianCut.buildPalette(samples.toIntArray(), maxColors)
        }

        private fun samplePixels(frame: IntArray, budget: Int = 60_000): IntArray {
            if (frame.size <= budget) return frame
            val step = (frame.size / budget).coerceAtLeast(1)
            val sampled = ArrayList<Int>(budget)
            var index = 0
            while (index < frame.size) {
                sampled.add(frame[index])
                index += step
            }
            return sampled.toIntArray()
        }
    }
}
