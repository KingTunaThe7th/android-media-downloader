package dev.mediagrab.data.convert.gif

/**
 * Maps ARGB pixels onto palette indices through a memoised 15-bit lookup table.
 * Optional 4x4 ordered (Bayer) dithering hides the banding that flat quantisation produces.
 */
internal class PaletteMapper(private val palette: IntArray, private val dither: Boolean) {

    private val lut = ShortArray(1 shl 15) { UNMAPPED }

    private val paletteR = IntArray(palette.size) { (palette[it] shr 16) and 0xFF }
    private val paletteG = IntArray(palette.size) { (palette[it] shr 8) and 0xFF }
    private val paletteB = IntArray(palette.size) { palette[it] and 0xFF }

    fun map(pixels: IntArray, outIndices: ByteArray, width: Int) {
        val offsets = if (dither) DITHER_OFFSETS else null
        for (index in pixels.indices) {
            val pixel = pixels[index]
            var r = (pixel shr 16) and 0xFF
            var g = (pixel shr 8) and 0xFF
            var b = pixel and 0xFF
            if (offsets != null) {
                val offset = offsets[((index / width) and 3) * 4 + (index % width and 3)]
                r = (r + offset).coerceIn(0, 255)
                g = (g + offset).coerceIn(0, 255)
                b = (b + offset).coerceIn(0, 255)
            }
            outIndices[index] = nearestIndex(r, g, b).toByte()
        }
    }

    fun nearestIndex(r: Int, g: Int, b: Int): Int {
        val bucket = ((r shr 3) shl 10) or ((g shr 3) shl 5) or (b shr 3)
        val cached = lut[bucket]
        if (cached != UNMAPPED) return cached.toInt()

        var best = 0
        var bestDistance = Int.MAX_VALUE
        for (index in paletteR.indices) {
            val dr = r - paletteR[index]
            val dg = g - paletteG[index]
            val db = b - paletteB[index]
            // Luma-weighted distance looks better than plain RGB to the eye.
            val distance = dr * dr * 3 + dg * dg * 6 + db * db * 1
            if (distance < bestDistance) {
                bestDistance = distance
                best = index
                if (distance == 0) break
            }
        }
        lut[bucket] = best.toShort()
        return best
    }

    private companion object {
        const val UNMAPPED: Short = -1

        private val BAYER_4X4 = intArrayOf(
            0, 8, 2, 10,
            12, 4, 14, 6,
            3, 11, 1, 9,
            15, 7, 13, 5,
        )

        val DITHER_OFFSETS: IntArray = IntArray(16) { index ->
            ((BAYER_4X4[index] - 7.5) * 1.9).toInt()
        }
    }
}
