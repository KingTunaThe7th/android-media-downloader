package dev.mediagrab.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FormatsTest {

    @Test
    fun `size formatting picks sensible units`() {
        assertEquals("512 B", Formats.size(512))
        assertEquals("1.0 KB", Formats.size(1024))
        assertEquals("1.5 MB", Formats.size(1024L * 1024 + 512 * 1024))
        assertEquals("2.0 GB", Formats.size(2L * 1024 * 1024 * 1024))
        assertEquals("unknown size", Formats.size(null))
        assertEquals("unknown size", Formats.size(0))
    }

    @Test
    fun `duration formatting`() {
        assertEquals("0:00", Formats.duration(0))
        assertEquals("0:05", Formats.duration(5_000))
        assertEquals("1:05", Formats.duration(65_000))
        assertEquals("1:01:01", Formats.duration(3_661_000))
    }

    @Test
    fun `percent clamps and handles unknown totals`() {
        assertEquals(0, Formats.percent(50, null))
        assertEquals(50, Formats.percent(50, 100))
        assertEquals(100, Formats.percent(500, 100))
        assertEquals(0, Formats.percent(-5, 100))
    }

    @Test
    fun `resolution string`() {
        assertEquals("1920×1080", Formats.resolution(1920, 1080))
        assertEquals(null, Formats.resolution(null, 1080))
        assertEquals(null, Formats.resolution(0, 0))
    }

    @Test
    fun `eta is blank without a total`() {
        assertTrue(Formats.eta(null, 1000).isEmpty())
        assertTrue(Formats.eta(0, 1000).isEmpty())
        assertEquals("10s left", Formats.eta(10_000, 1000))
        assertEquals("3m left", Formats.eta(180_000, 1000))
    }

    @Test
    fun `timeAgo buckets`() {
        val now = 1_000_000_000L
        assertEquals("just now", Formats.timeAgo(now - 5_000, now))
        assertEquals("5m ago", Formats.timeAgo(now - 5 * 60_000, now))
        assertEquals("3h ago", Formats.timeAgo(now - 3 * 3_600_000, now))
    }
}
