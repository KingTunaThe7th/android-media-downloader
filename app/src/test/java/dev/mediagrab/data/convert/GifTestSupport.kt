package dev.mediagrab.data.convert

import java.io.ByteArrayOutputStream

/**
 * Test-only GIF reader helpers. `javax.imageio` is not on the Android unit-test classpath, so
 * the encoder is verified against a straightforward, spec-following LZW decoder instead.
 */
internal object GifTestSupport {

    fun readShort(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)

    fun indexOf(haystack: ByteArray, needle: ByteArray): Int {
        outer@ for (i in 0..haystack.size - needle.size) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }

    /** Walks a GIF sub-block chain starting at [start] and returns the index after the terminator. */
    fun skipSubBlocks(bytes: ByteArray, start: Int): Int {
        var index = start
        while (index < bytes.size) {
            val size = bytes[index].toInt() and 0xFF
            index += 1
            if (size == 0) return index
            index += size
        }
        return index
    }

    /**
     * Decodes the GIF with the JDK's own ImageIO decoder, reached by reflection because
     * `java.desktop` is not on the Android unit-test compile classpath (it *is* on the runtime
     * classpath, so this is a genuinely independent second opinion on our bit stream).
     */
    fun decodeWithJdk(bytes: ByteArray): DecodedGif {
        val imageIo = Class.forName("javax.imageio.ImageIO")
        val imageReaderIface = Class.forName("javax.imageio.ImageReader")

        val createStream = imageIo.methods.first { it.name == "createImageInputStream" && it.parameterCount == 1 }
        val inputStream = createStream.invoke(null, java.io.ByteArrayInputStream(bytes))
        val getReaders = imageIo.methods.first { it.name == "getImageReaders" && it.parameterCount == 1 }
        @Suppress("UNCHECKED_CAST")
        val readers = getReaders.invoke(null, inputStream) as java.util.Iterator<Any>
        check(readers.hasNext()) { "ImageIO found no reader for the GIF" }
        val reader = readers.next()

        // Call through the public interface: the concrete reader lives in a package that
        // java.desktop does not export, so its own methods are not reflectively accessible.
        imageReaderIface
            .getMethod("setInput", Any::class.java, java.lang.Boolean.TYPE, java.lang.Boolean.TYPE)
            .invoke(reader, inputStream, false, true)

        val frameCount = imageReaderIface.getMethod("getNumImages", java.lang.Boolean.TYPE).invoke(reader, true) as Int
        val image = imageReaderIface.getMethod("read", Integer.TYPE).invoke(reader, 0)!!
        val imageClass = image.javaClass
        val width = imageClass.getMethod("getWidth").invoke(image) as Int
        val height = imageClass.getMethod("getHeight").invoke(image) as Int
        val rgb = imageClass
            .getMethod("getRGB", Integer.TYPE, Integer.TYPE)
            .invoke(image, width / 2, height / 2) as Int

        runCatching { imageReaderIface.getMethod("dispose").invoke(reader) }
        return DecodedGif(
            frameCount = frameCount,
            width = width,
            height = height,
            firstFramePixel = Triple((rgb shr 16) and 0xFF, (rgb shr 8) and 0xFF, rgb and 0xFF),
        )
    }

    data class DecodedGif(
        val frameCount: Int,
        val width: Int,
        val height: Int,
        val firstFramePixel: Triple<Int, Int, Int>,
    )

    fun decodeLzw(data: ByteArray, minCodeSize: Int): ByteArray {
        require(data[0].toInt() and 0xFF == minCodeSize) { "unexpected min code size" }

        val payload = ByteArrayOutputStream()
        var index = 1
        while (index < data.size) {
            val size = data[index].toInt() and 0xFF
            index++
            if (size == 0) break
            payload.write(data, index, size)
            index += size
        }
        val bytes = payload.toByteArray()

        val clearCode = 1 shl minCodeSize
        val endCode = clearCode + 1
        var codeSize = minCodeSize + 1
        var table = ArrayList<IntArray>()
        var previous: IntArray? = null

        fun resetTable() {
            table = ArrayList(1 shl 12)
            for (code in 0 until clearCode) table.add(intArrayOf(code))
            table.add(intArrayOf())
            table.add(intArrayOf())
            codeSize = minCodeSize + 1
            previous = null
        }
        resetTable()

        var bitPos = 0
        val output = ByteArrayOutputStream()

        fun readCode(): Int {
            var value = 0
            for (bit in 0 until codeSize) {
                val byteIndex = bitPos shr 3
                if (byteIndex >= bytes.size) return -1
                val bitValue = (bytes[byteIndex].toInt() shr (bitPos and 7)) and 1
                value = value or (bitValue shl bit)
                bitPos++
            }
            return value
        }

        while (true) {
            val code = readCode()
            if (code < 0) break
            if (code == clearCode) {
                resetTable()
                continue
            }
            if (code == endCode) break

            val entry = when {
                code < table.size -> table[code]
                previous != null -> previous!! + previous!![0]
                else -> break
            }
            output.write(ByteArray(entry.size) { entry[it].toByte() })

            val prev = previous
            if (prev != null && table.size < 4096) {
                table.add(prev + entry[0])
                // The decoder's table trails the encoder's by one entry, so it must widen one
                // entry earlier: when the table is one short of the next power of two.
                if (table.size == (1 shl codeSize) - 1 && codeSize < 12) codeSize++
            }
            previous = entry
        }
        return output.toByteArray()
    }
}
