package dev.mediagrab.util

import java.util.Locale
import kotlin.math.abs

/** Human friendly byte/duration formatting used across the UI and notifications. */
object Formats {

    fun size(bytes: Long?): String {
        val value = bytes ?: return "unknown size"
        if (value <= 0L) return "unknown size"
        if (value < 1024) return "$value B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var amount = value.toDouble() / 1024.0
        var unitIndex = 0
        while (amount >= 1024.0 && unitIndex < units.lastIndex) {
            amount /= 1024.0
            unitIndex++
        }
        return if (amount >= 100) {
            String.format(Locale.US, "%.0f %s", amount, units[unitIndex])
        } else {
            String.format(Locale.US, "%.1f %s", amount, units[unitIndex])
        }
    }

    fun shortSize(bytes: Long?): String {
        val value = bytes ?: return ""
        if (value <= 0L) return ""
        return size(value)
    }

    fun speed(bytesPerSecond: Long): String = "${size(bytesPerSecond)}/s"

    fun duration(millis: Long?): String {
        val total = (millis ?: 0L) / 1000L
        if (total <= 0L) return "0:00"
        val hours = total / 3600
        val minutes = (total % 3600) / 60
        val seconds = total % 60
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, seconds)
        }
    }

    fun eta(remainingBytes: Long?, bytesPerSecond: Long): String {
        if (remainingBytes == null || remainingBytes <= 0L || bytesPerSecond <= 0L) return ""
        val seconds = remainingBytes / bytesPerSecond
        return when {
            seconds < 60 -> "${seconds}s left"
            seconds < 3600 -> "${seconds / 60}m left"
            else -> "${seconds / 3600}h left"
        }
    }

    fun resolution(width: Int?, height: Int?): String? {
        if (width == null || height == null || width <= 0 || height <= 0) return null
        return "${width}×${height}"
    }

    fun percent(done: Long, total: Long?): Int {
        val t = total ?: return 0
        if (t <= 0L) return 0
        return ((done.coerceAtLeast(0L) * 100) / t).toInt().coerceIn(0, 100)
    }

    fun timeAgo(timestamp: Long, now: Long = System.currentTimeMillis()): String {
        val diff = abs(now - timestamp) / 1000L
        return when {
            diff < 60 -> "just now"
            diff < 3600 -> "${diff / 60}m ago"
            diff < 86_400 -> "${diff / 3600}h ago"
            diff < 604_800 -> "${diff / 86_400}d ago"
            else -> "${diff / 604_800}w ago"
        }
    }
}
