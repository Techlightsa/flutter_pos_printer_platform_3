package com.sersoluciones.flutter_pos_printer_platform.bluetooth

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class RasterBanderTest {
    private fun image(xb: Int, rows: Int): ByteArray {
        val head = byteArrayOf(0x1D, 0x76, 0x30, 0, xb.toByte(), (xb shr 8).toByte(), rows.toByte(), (rows shr 8).toByte())
        return head + ByteArray(xb * rows) { (it * 31 + 7).toByte() }
    }
    private val pre = byteArrayOf(0x1B, 0x61, 0x01)
    private val tail = byteArrayOf(0x1B, 0x64, 0x04, 0x1D, 0x56, 0x42, 0x00, 0x1B, 0x69)

    @Test
    fun a_short_image_is_left_alone() {
        val job = pre + image(48, 200) + tail
        assertSame(job, RasterBander.band(job, 256))
    }

    @Test
    fun the_receipt_image_is_cut_into_bands_with_the_same_pixels_and_the_tail_kept() {
        val img = image(48, 2808)
        val job = pre + img + tail
        val out = RasterBander.band(job, 256)
        // 2808 = 10 x 256 + 248 -> 11 bands, 8 header bytes more per extra band
        assertEquals(job.size + 10 * 8, out.size)
        assertArrayEquals(pre, out.copyOfRange(0, 3))
        assertArrayEquals(tail, out.copyOfRange(out.size - tail.size, out.size))
        // walk the bands: rebuild the pixels and check each header
        var i = 3
        val pixels = java.io.ByteArrayOutputStream()
        val heights = mutableListOf<Int>()
        while (i < out.size - tail.size) {
            assertEquals(0x1D.toByte(), out[i]); assertEquals(0x76.toByte(), out[i + 1]); assertEquals(0x30.toByte(), out[i + 2])
            assertEquals(48, (out[i + 4].toInt() and 0xFF) + 256 * (out[i + 5].toInt() and 0xFF))
            val rows = (out[i + 6].toInt() and 0xFF) + 256 * (out[i + 7].toInt() and 0xFF)
            heights.add(rows)
            pixels.write(out, i + 8, rows * 48)
            i += 8 + rows * 48
        }
        assertEquals(List(10) { 256 } + 248, heights)
        assertArrayEquals(img.copyOfRange(8, img.size), pixels.toByteArray())
    }

    @Test
    fun a_truncated_image_is_passed_through_unchanged() {
        val img = image(48, 600)
        val job = pre + img.copyOfRange(0, img.size - 100)
        assertSame(job, RasterBander.band(job, 256))
    }

    @Test
    fun two_tall_images_are_both_banded() {
        val job = image(10, 300) + tail + image(10, 520)
        val out = RasterBander.band(job, 256)
        assertEquals(job.size + (1 + 2) * 8, out.size)
    }
}
