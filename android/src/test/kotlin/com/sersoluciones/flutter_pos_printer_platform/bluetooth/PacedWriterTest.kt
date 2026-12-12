package com.sersoluciones.flutter_pos_printer_platform.bluetooth

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class PacedWriterTest {
    private fun job(size: Int) = ByteArray(size) { (it * 7 + 3).toByte() }

    @Test
    fun job_arrives_whole_and_in_order_in_chunks() {
        val data = job(2500)
        val got = ByteArrayOutputStream()
        val sizes = mutableListOf<Int>()
        var t = 0L
        PacedWriter(1024, 9_000, { t }, { t += it }).write(data) { off, len -> sizes.add(len); got.write(data, off, len) }
        assertEquals(listOf(1024, 1024, 452), sizes)
        assertArrayEquals(data, got.toByteArray())
    }

    @Test
    fun never_runs_ahead_of_the_planned_rate() {
        val data = job(90_000)
        var t = 0L
        var sent = 0
        PacedWriter(1024, 9_000, { t }, { t += it }).write(data) { _, len ->
            // bytes already out before this chunk may not exceed rate * elapsed (+ one chunk)
            assertTrue("ahead at $t ms: $sent", sent <= t * 9 + 1024)
            sent += len
        }
        // 90 KB at 9 KB/s: last chunk starts just before 10 s
        assertTrue(t in 9_800L..10_000L)
    }

    @Test
    fun a_slow_link_is_not_slowed_further() {
        val data = job(4096)
        var t = 0L
        var slept = 0L
        PacedWriter(1024, 9_000, { t }, { slept += it; t += it }).write(data) { _, _ -> t += 500 }
        assertEquals(0L, slept)
    }
}
