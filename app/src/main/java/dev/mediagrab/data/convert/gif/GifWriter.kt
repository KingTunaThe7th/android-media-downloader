package dev.mediagrab.data.convert.gif

import java.io.OutputStream

/**
 * Emits a GIF89a container: logical screen descriptor, global colour table, NETSCAPE loop
 * extension and per-frame blocks. Colour indices are compressed by [LzwEncoder].
 */
internal class GifWriter(
    private val output: OutputStream,
    private val width: Int,
    private val height: Int,
    palette: IntArray,
    private val loop: Boolean,
) {

    private val tableSize = 256

    private val palette: IntArray = IntArray(tableSize).also { table ->
        palette.copyInto(table, endIndex = minOf(palette.size, tableSize))
    }

    fun writeHeader() {
        writeAscii("GIF89a")
        writeShort(width)
        writeShort(height)
        output.write(0xF7) // global colour table, 8 bits/px, 256 entries
        output.write(0x00) // background colour index
        output.write(0x00) // pixel aspect ratio

        for (index in 0 until tableSize) {
            val color = palette[index]
            output.write((color shr 16) and 0xFF)
            output.write((color shr 8) and 0xFF)
            output.write(color and 0xFF)
        }

        if (loop) {
            output.write(0x21) // extension introducer
            output.write(0xFF) // application extension
            output.write(0x0B) // block size
            writeAscii("NETSCAPE2.0")
            output.write(0x03) // sub-block size
            output.write(0x01) // sub-block id
            writeShort(0) // loop forever
            output.write(0x00) // terminator
        }
    }

    /** [delayCentis] is in hundredths of a second, as GIF requires. */
    fun writeFrame(indices: ByteArray, delayCentis: Int) {
        output.write(0x21) // extension introducer
        output.write(0xF9) // graphic control extension
        output.write(0x04) // block size
        output.write(0x04) // disposal = "do not dispose"
        writeShort(delayCentis.coerceIn(1, 65_535))
        output.write(0x00) // transparent colour index (unused)
        output.write(0x00) // block terminator

        output.write(0x2C) // image separator
        writeShort(0)
        writeShort(0)
        writeShort(width)
        writeShort(height)
        output.write(0x00) // no local colour table, not interlaced

        LzwEncoder(output, minCodeSize = 8).encode(indices)
    }

    fun writeTrailer() {
        output.write(0x3B)
        output.flush()
    }

    private fun writeShort(value: Int) {
        output.write(value and 0xFF)
        output.write((value shr 8) and 0xFF)
    }

    private fun writeAscii(text: String) {
        for (character in text) output.write(character.code)
    }
}
