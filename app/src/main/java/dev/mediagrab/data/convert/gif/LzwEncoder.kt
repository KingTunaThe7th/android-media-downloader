package dev.mediagrab.data.convert.gif

import java.io.OutputStream

/**
 * GIF LZW compression: LSB-first variable-width codes packed into 255-byte sub-blocks.
 * Written from the GIF89a spec; verified by decoding our own output with ImageIO in tests.
 */
internal class LzwEncoder(private val output: OutputStream, private val minCodeSize: Int = 8) {

    private val block = ByteArray(255)
    private var blockLength = 0
    private var bitBuffer = 0
    private var bitCount = 0

    fun encode(indices: ByteArray) {
        output.write(minCodeSize)

        var codeSize = minCodeSize + 1
        val clearCode = 1 shl minCodeSize
        val endCode = clearCode + 1
        var nextCode = endCode + 1
        var dictionary = HashMap<Int, Int>(1 shl 14)

        // The decoder builds its table one code behind the encoder, so the wider code width must
        // be applied *before* emitting the code that needs it.
        fun emit(code: Int) {
            if (nextCode > (1 shl codeSize) - 1 && codeSize < 12) codeSize++
            writeCode(code, codeSize)
        }

        emit(clearCode)

        if (indices.isEmpty()) {
            emit(endCode)
            flushBlocks()
            return
        }

        var prefix = indices[0].toInt() and 0xFF
        for (index in 1 until indices.size) {
            val next = indices[index].toInt() and 0xFF
            val key = (prefix shl 8) or next
            val existing = dictionary[key]
            if (existing != null) {
                prefix = existing
                continue
            }
            emit(prefix)
            if (nextCode < 4096) {
                dictionary[key] = nextCode
                nextCode++
            } else {
                emit(clearCode)
                dictionary = HashMap(1 shl 14)
                nextCode = endCode + 1
                codeSize = minCodeSize + 1
            }
            prefix = next
        }

        emit(prefix)
        emit(endCode)
        flushBlocks()
    }

    private fun writeCode(code: Int, size: Int) {
        bitBuffer = bitBuffer or (code shl bitCount)
        bitCount += size
        while (bitCount >= 8) {
            pushByte(bitBuffer and 0xFF)
            bitBuffer = bitBuffer ushr 8
            bitCount -= 8
        }
    }

    private fun pushByte(value: Int) {
        block[blockLength] = value.toByte()
        blockLength++
        if (blockLength == 255) flushBlock()
    }

    private fun flushBlock() {
        if (blockLength == 0) return
        output.write(blockLength)
        output.write(block, 0, blockLength)
        blockLength = 0
    }

    private fun flushBlocks() {
        if (bitCount > 0) {
            pushByte(bitBuffer and 0xFF)
            bitBuffer = 0
            bitCount = 0
        }
        flushBlock()
        output.write(0) // block terminator
    }
}
