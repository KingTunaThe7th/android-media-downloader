package dev.mediagrab.util

import java.io.File

/**
 * Identifies what was actually downloaded by looking at the bytes, not at the URL or the
 * `Content-Type`. This is what stops "the server sent an HTML page" from reaching a decoder
 * (where it surfaces as an inscrutable `setDataSource failed: status = 0x80000000`).
 */
object MediaSniffer {

    enum class Sniff { MEDIA, IMAGE, WEB_PAGE, JSON, UNKNOWN }

    private const val HEADER_BYTES = 512

    fun sniff(file: File): Sniff {
        if (!file.exists() || file.length() == 0L) return Sniff.UNKNOWN
        val head = runCatching {
            file.inputStream().use { stream ->
                val buffer = ByteArray(HEADER_BYTES)
                val read = stream.read(buffer)
                if (read <= 0) ByteArray(0) else buffer.copyOf(read)
            }
        }.getOrNull() ?: return Sniff.UNKNOWN
        return sniff(head)
    }

    fun sniff(head: ByteArray): Sniff {
        if (head.isEmpty()) return Sniff.UNKNOWN

        if (matchesAscii(head, 4, "ftyp")) return Sniff.MEDIA // mp4 / m4a / mov
        if (matchesAscii(head, 0, "GIF87a") || matchesAscii(head, 0, "GIF89a")) return Sniff.IMAGE
        if (matchesAscii(head, 0, "OggS") || matchesAscii(head, 0, "fLaC") || matchesAscii(head, 0, "ID3")) {
            return Sniff.MEDIA
        }
        if (matchesAscii(head, 0, "RIFF")) {
            // webp is an image; wav/avi are media
            return if (matchesAscii(head, 8, "WEBP")) Sniff.IMAGE else Sniff.MEDIA
        }
        if (head.size >= 4 && head[0] == 0x1A.toByte() && head[1] == 0x45.toByte() &&
            head[2] == 0xDF.toByte() && head[3] == 0xA3.toByte()
        ) {
            return Sniff.MEDIA // matroska / webm
        }
        if (head.size >= 3 && head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte() && head[2] == 0xFF.toByte()) {
            return Sniff.IMAGE // jpeg
        }
        if (head.size >= 4 && head[0] == 0x89.toByte() && head[1] == 0x50.toByte() &&
            head[2] == 0x4E.toByte() && head[3] == 0x47.toByte()
        ) {
            return Sniff.IMAGE // png
        }
        if (head.size >= 2 && head[0] == 0xFF.toByte() && (head[1].toInt() and 0xE0) == 0xE0) {
            return Sniff.MEDIA // mpeg audio frame
        }
        if (head.size >= 189 && head[0] == 0x47.toByte() && head[188] == 0x47.toByte()) {
            return Sniff.MEDIA // mpeg transport stream
        }

        val text = String(head, Charsets.UTF_8).trimStart('\uFEFF', ' ', '\t', '\r', '\n').lowercase()
        if (text.startsWith("<!doctype") || text.startsWith("<html") || text.startsWith("<head") ||
            text.contains("<html") || text.startsWith("<?xml") || text.startsWith("<svg")
        ) {
            return Sniff.WEB_PAGE
        }
        if (text.startsWith("{") || text.startsWith("[")) return Sniff.JSON

        return Sniff.UNKNOWN
    }

    private fun matchesAscii(bytes: ByteArray, offset: Int, marker: String): Boolean {
        if (bytes.size < offset + marker.length) return false
        for (index in marker.indices) {
            if (bytes[offset + index].toInt().toChar() != marker[index]) return false
        }
        return true
    }
}
