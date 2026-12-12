package com.sersoluciones.flutter_pos_printer_platform.bluetooth

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class BleSliceWriterTest {
    private fun job(size: Int) = ByteArray(size) { (it * 13 + 5).toByte() }

    @Test
    fun job_is_cut_into_mtu_slices_and_arrives_whole_in_order() {
        val data = job(1000)
        val got = ByteArrayOutputStream()
        val sizes = mutableListOf<Int>()
        val out = BleSliceWriter(244, sleep = {}).write(data, { s -> sizes.add(s.size); got.write(s); true }, { true })
        assertTrue(out.ok)
        assertEquals(listOf(244, 244, 244, 244, 24), sizes)
        assertArrayEquals(data, got.toByteArray())
    }

    @Test
    fun a_busy_stack_is_retried_without_losing_or_repeating_bytes() {
        val data = job(100)
        val got = ByteArrayOutputStream()
        var calls = 0
        val out = BleSliceWriter(20, sleep = {}).write(data, { s ->
            calls++
            if (calls % 3 == 0) false else { got.write(s); true }
        }, { true })
        assertTrue(out.ok)
        assertTrue(out.retries > 0)
        assertArrayEquals(data, got.toByteArray())
    }

    @Test
    fun a_failed_callback_resends_the_same_slice() {
        val data = job(60)
        val got = ByteArrayOutputStream()
        var pending: ByteArray? = null
        var done = 0
        val out = BleSliceWriter(20, sleep = {}).write(data, { s -> pending = s; true }, {
            done++
            if (done == 2) false else { got.write(pending!!); true }
        })
        assertTrue(out.ok)
        assertEquals(1, out.retries)
        assertArrayEquals(data, got.toByteArray())
    }

    @Test
    fun gives_up_after_max_retries_in_a_row() {
        val out = BleSliceWriter(20, maxRetries = 3, sleep = {}).write(job(50), { false }, { true })
        assertFalse(out.ok)
        assertEquals(0, out.sent)
        assertEquals(4, out.retries)
    }

    @Test
    fun an_unanswered_slice_stops_the_job_and_is_never_resent() {
        val data = job(60)
        val starts = mutableListOf<Int>()
        var done = 0
        val out = BleSliceWriter(20, sleep = {}).write(data, { s -> starts.add(s.size); true }, {
            done++
            if (done == 2) null else true
        })
        assertFalse(out.ok)
        assertEquals(20, out.sent)
        assertEquals(2, starts.size)
    }
}
