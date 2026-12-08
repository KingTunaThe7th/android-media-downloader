package dev.mediagrab.data.convert

import dev.mediagrab.data.convert.gif.LzwEncoder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class GifEncoderTest {

    private fun solid(width: Int, height: Int, color: Int) = IntArray(width * height) { color }

    private fun gradient(width: Int, height: Int, shift: Int) = IntArray(width * height) { index ->
        val x = index % width
        val y = index / width
        val r = (x * 255 / width + shift) % 256
        val g = y * 255 / height
        val b = (x + y) * 255 / (width + height)
        (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    @Test
    fun `writes a gif89a header, global colour table and trailer`() {
        val out = ByteArrayOutputStream()
        GifEncoder(out, 8, 4, fps = 10).use { encoder ->
            encoder.addFrame(solid(8, 4, 0xFF3366CC.toInt()))
            encoder.finish()
        }
        val bytes = out.toByteArray()

        assertEquals("GIF89a", String(bytes.copyOfRange(0, 6), Charsets.US_ASCII))
        assertEquals(8, GifTestSupport.readShort(bytes, 6))
        assertEquals(4, GifTestSupport.readShort(bytes, 8))
        assertEquals(0xF7, bytes[10].toInt() and 0xFF) // global colour table, 256 entries
        assertEquals(0x3B, bytes.last().toInt() and 0xFF)
        assertTrue(bytes.size > 13 + 768)
    }

    @Test
    fun `emits loop block and one graphic control block per frame`() {
        val out = ByteArrayOutputStream()
        GifEncoder(out, 4, 4, fps = 12, loop = true).use { encoder ->
            repeat(3) { encoder.addFrame(solid(4, 4, 0xFF00FF00.toInt())) }
            encoder.finish()
        }
        val bytes = out.toByteArray()

        val netscape = GifTestSupport.indexOf(bytes, "NETSCAPE2.0".toByteArray(Charsets.US_ASCII))
        assertTrue("missing NETSCAPE loop extension", netscape > 0)

        var extensions = 0
        var images = 0
        var index = 13 + 768
        while (index < bytes.size) {
            when (bytes[index].toInt() and 0xFF) {
                0x21 -> {
                    extensions++
                    val label = bytes[index + 1].toInt() and 0xFF
                    if (label == 0xF9) {
                        assertEquals(
                            "12fps should be 8 centiseconds per frame",
                            8,
                            GifTestSupport.readShort(bytes, index + 4),
                        )
                    }
                    index = GifTestSupport.skipSubBlocks(bytes, index + 2)
                }

                0x2C -> {
                    images++
                    assertEquals(4, GifTestSupport.readShort(bytes, index + 5))
                    assertEquals(4, GifTestSupport.readShort(bytes, index + 7))
                    // descriptor (10 bytes) + LZW min-code-size byte, then the sub-block chain
                    index = GifTestSupport.skipSubBlocks(bytes, index + 11)
                }

                0x3B -> break

                else -> index++
            }
        }
        assertEquals(3, images)
        assertTrue("expected loop + graphic control blocks, got $extensions", extensions >= 4)
    }

    @Test
    fun `lzw stream round trips through a spec decoder`() {
        val indices = ByteArray(64 * 64) { ((it * 7) % 256).toByte() }
        val out = ByteArrayOutputStream()
        LzwEncoder(out, minCodeSize = 8).encode(indices)
        assertArrayEquals(indices, GifTestSupport.decodeLzw(out.toByteArray(), 8))
    }

    @Test
    fun `the jdk gif decoder reads our frames back`() {
        val out = ByteArrayOutputStream()
        GifEncoder(out, 16, 8, fps = 8, dither = false).use { encoder ->
            encoder.addFrame(solid(16, 8, 0xFFCC2200.toInt()))
            encoder.addFrame(solid(16, 8, 0xFF0022CC.toInt()))
            encoder.finish()
        }

        val gif = GifTestSupport.decodeWithJdk(out.toByteArray())
        assertEquals(2, gif.frameCount)
        assertEquals(16, gif.width)
        assertEquals(8, gif.height)
        // Palette quantisation is lossy, but the first frame must still read back as #CC2200.
        val (r, g, b) = gif.firstFramePixel
        assertTrue("expected reddish pixel, got ($r,$g,$b)", r in 190..220 && g in 20..50 && b < 30)
    }

    @Test
    fun `lzw compresses repetitive data`() {
        val indices = ByteArray(1000) { 5 }
        val out = ByteArrayOutputStream()
        LzwEncoder(out, minCodeSize = 8).encode(indices)
        assertArrayEquals(indices, GifTestSupport.decodeLzw(out.toByteArray(), 8))
        assertTrue("expected compression, got ${out.size()}", out.size() < 300)
    }

    @Test
    fun `encoder counts frames and frame delay follows fps`() {
        val out = ByteArrayOutputStream()
        GifEncoder(out, 4, 4, fps = 10).use { encoder ->
            encoder.addFrame(solid(4, 4, 0xFF000000.toInt()))
            encoder.addFrame(solid(4, 4, 0xFFFFFFFF.toInt()))
            assertEquals(2, encoder.frameCount)
        }
        assertEquals(10, GifEncoder(ByteArrayOutputStream(), 4, 4, fps = 10).frameDelayCentis)
        assertEquals(8, GifEncoder(ByteArrayOutputStream(), 4, 4, fps = 12).frameDelayCentis)
        assertEquals(2, GifEncoder(ByteArrayOutputStream(), 4, 4, fps = 60).frameDelayCentis)
    }

    @Test
    fun `paletteFrom keeps both source colours`() {
        val palette = GifEncoder.paletteFrom(
            listOf(
                solid(32, 32, 0xFF102030.toInt()),
                solid(32, 32, 0xFFF0E0D0.toInt()),
            ),
        )
        assertTrue(palette.isNotEmpty())
        assertTrue(palette.size <= GifEncoder.MAX_COLORS)
        assertTrue(palette.any { ((it shr 16) and 0xFF) in 10..40 })
        assertTrue(palette.any { ((it shr 16) and 0xFF) > 200 })
    }

    @Test
    fun `gradient frame keeps many distinct palette entries`() {
        val palette = GifEncoder.paletteFrom(listOf(gradient(32, 32, 0)))
        val distinct = palette.toHashSet().size
        assertTrue("expected a rich palette, got $distinct entries", distinct > 8)
        assertTrue(distinct <= GifEncoder.MAX_COLORS)
    }

    @Test
    fun `finishing without frames yields a valid header and trailer`() {
        val out = ByteArrayOutputStream()
        GifEncoder(out, 4, 4).use { it.finish() }
        val bytes = out.toByteArray()
        assertEquals("GIF89a", String(bytes.copyOfRange(0, 6), Charsets.US_ASCII))
        assertEquals(0x3B, bytes.last().toInt() and 0xFF)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects frames with the wrong pixel count`() {
        ByteArrayOutputStream().use { out ->
            GifEncoder(out, 8, 8).use { encoder -> encoder.addFrame(IntArray(10)) }
        }
    }
}
