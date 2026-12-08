package dev.mediagrab.data.convert.gif

import kotlin.math.abs

/**
 * Median-cut colour quantiser plus a memoised nearest-colour mapper.
 *
 * Everything here is plain Kotlin (no android.graphics) so the GIF pipeline can be exercised
 * in JVM tests.
 */
object MedianCut {

    /** Builds a palette of at most [maxColors] 0xRRGGBB entries from [samples]. */
    fun buildPalette(samples: IntArray, maxColors: Int = 256): IntArray {
        if (samples.isEmpty() || maxColors <= 0) return intArrayOf(0x000000)

        // Histogram on 5 bits per channel keeps memory bounded even for long videos.
        val histogram = HashMap<Int, Int>(1 shl 14)
        for (rgb in samples) {
            val key = quantise5(rgb)
            histogram[key] = (histogram[key] ?: 0) + 1
        }
        if (histogram.size <= maxColors) {
            return histogram.keys.map { expand5(it) }.toIntArray()
        }

        var boxes = listOf(Box(histogram.keys.toList(), histogram))
        while (boxes.size < maxColors) {
            val splittable = boxes.filter { it.colors.size > 1 }
            if (splittable.isEmpty()) break
            val target = splittable.maxByOrNull { it.weight } ?: break
            val (left, right) = target.split() ?: break
            boxes = boxes.filter { it !== target } + left + right
        }

        return boxes.map { it.averageColor() }.toIntArray().let { palette ->
            if (palette.isEmpty()) intArrayOf(0x000000) else palette
        }
    }

    fun quantise5(rgb: Int): Int {
        val r = (rgb shr 16) and 0xFF
        val g = (rgb shr 8) and 0xFF
        val b = rgb and 0xFF
        return ((r shr 3) shl 10) or ((g shr 3) shl 5) or (b shr 3)
    }

    fun expand5(key: Int): Int {
        val r = (key shr 10) and 0x1F
        val g = (key shr 5) and 0x1F
        val b = key and 0x1F
        return (channel8(r) shl 16) or (channel8(g) shl 8) or channel8(b)
    }

    private fun channel8(value: Int): Int = (value shl 3) or (value shr 2)

    private class Box(val colors: List<Int>, private val histogram: Map<Int, Int>) {

        val weight: Int = colors.sumOf { histogram[it] ?: 1 }

        fun channels(): Triple<Int, Int, Int> {
            var minR = 31
            var maxR = 0
            var minG = 31
            var maxG = 0
            var minB = 31
            var maxB = 0
            for (key in colors) {
                val r = (key shr 10) and 0x1F
                val g = (key shr 5) and 0x1F
                val b = key and 0x1F
                if (r < minR) minR = r
                if (r > maxR) maxR = r
                if (g < minG) minG = g
                if (g > maxG) maxG = g
                if (b < minB) minB = b
                if (b > maxB) maxB = b
            }
            return Triple(maxR - minR, maxG - minG, maxB - minB)
        }

        fun split(): Pair<Box, Box>? {
            if (colors.size < 2) return null
            val (spreadR, spreadG, spreadB) = channels()
            val widest = maxOf(spreadR, spreadG, spreadB)
            if (widest == 0) return null
            val selector: (Int) -> Int = when (widest) {
                spreadR -> { key -> (key shr 10) and 0x1F }
                spreadG -> { key -> (key shr 5) and 0x1F }
                else -> { key -> key and 0x1F }
            }
            val sorted = colors.sortedBy(selector)
            val half = weight / 2
            var running = 0
            var splitIndex = 1
            for (index in sorted.indices) {
                running += histogram[sorted[index]] ?: 1
                if (running >= half) {
                    splitIndex = (index + 1).coerceIn(1, sorted.size - 1)
                    break
                }
            }
            val left = sorted.subList(0, splitIndex)
            val right = sorted.subList(splitIndex, sorted.size)
            if (left.isEmpty() || right.isEmpty()) return null
            return Box(left.toList(), histogram) to Box(right.toList(), histogram)
        }

        fun averageColor(): Int {
            var sumR = 0.0
            var sumG = 0.0
            var sumB = 0.0
            var total = 0.0
            for (key in colors) {
                val count = (histogram[key] ?: 1).toDouble()
                sumR += ((key shr 10) and 0x1F) * count
                sumG += ((key shr 5) and 0x1F) * count
                sumB += (key and 0x1F) * count
                total += count
            }
            if (total <= 0.0) return 0
            val r = channel8((sumR / total).toInt().coerceIn(0, 31))
            val g = channel8((sumG / total).toInt().coerceIn(0, 31))
            val b = channel8((sumB / total).toInt().coerceIn(0, 31))
            return (r shl 16) or (g shl 8) or b
        }
    }
}
