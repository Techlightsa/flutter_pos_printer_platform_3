package com.sersoluciones.flutter_pos_printer_platform.usb

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class UsbBulkWriterTest {

    /** A fake printer endpoint: replays [script] codes per call (null = accept everything
     *  asked), and records every byte it accepted, in order. */
    private class FakeEndpoint(private val script: List<Int?> = emptyList()) {
        val received = ByteArrayOutputStream()
        val lengths = mutableListOf<Int>()
        private var call = 0

        fun transfer(buffer: ByteArray, offset: Int, length: Int): Int {
            lengths.add(length)
            val code = if (call < script.size) script[call] else null
            call++
            val accepted = when {
                code == null -> length
                code <= 0 -> return code
                else -> minOf(code, length)
            }
            received.write(buffer, offset, accepted)
            return accepted
        }
    }

    private fun job(size: Int) = ByteArray(size) { (it * 31 + 7).toByte() }

    private fun writer(chunk: Int, maxFailures: Int = 8, sleeps: MutableList<Long> = mutableListOf()) =
        UsbBulkWriter(chunk, maxFailures = maxFailures, sleep = { sleeps.add(it) })

    @Test
    fun clean_job_arrives_whole_and_the_last_slice_is_not_padded() {
        val data = job(10_000)
        val ep = FakeEndpoint()
        val out = writer(4096).write(data, ep::transfer)
        assertTrue(out.ok)
        assertArrayEquals(data, ep.received.toByteArray())
        // 4096 + 4096 + 1808: the old loop sent 4096 for the last slice (zero padding).
        assertEquals(listOf(4096, 4096, 1808), ep.lengths)
    }

    @Test
    fun a_failed_call_is_retried_and_no_byte_is_lost() {
        // The exact failure behind the garbled receipt: call 2 fails once.
        val data = job(9_000)
        val ep = FakeEndpoint(listOf(null, -1, null, null))
        val sleeps = mutableListOf<Long>()
        val out = writer(4096, sleeps = sleeps).write(data, ep::transfer)
        assertTrue(out.ok)
        assertEquals(1, out.failures)
        assertEquals(listOf(50L), sleeps)
        assertArrayEquals(data, ep.received.toByteArray())
    }

    @Test
    fun a_short_write_continues_from_where_it_stopped() {
        val data = job(5_000)
        val ep = FakeEndpoint(listOf(1000, 0, 333))
        val out = writer(4096).write(data, ep::transfer)
        assertTrue(out.ok)
        assertArrayEquals(data, ep.received.toByteArray())
    }

    @Test
    fun an_exception_from_the_transfer_counts_as_a_failure_not_a_crash() {
        val data = job(100)
        var calls = 0
        val out = writer(64).write(data) { _, _, length ->
            calls++
            if (calls == 1) throw IllegalStateException("connection closed") else length
        }
        assertTrue(out.ok)
        assertEquals(1, out.failures)
    }

    @Test
    fun gives_up_after_max_failures_in_a_row_and_reports_how_much_was_sent() {
        val data = job(8192)
        val ep = FakeEndpoint(listOf(null) + List(10) { -1 })
        val out = writer(4096, maxFailures = 3).write(data, ep::transfer)
        assertFalse(out.ok)
        assertEquals(4096, out.sent)
        assertEquals(3, out.failures)
        assertEquals(-1, out.lastCode)
    }

    @Test
    fun failures_count_resets_after_progress() {
        // -1,-1 then ok, -1,-1 then ok: never 3 in a row -> succeeds with maxFailures 3.
        val data = job(3 * 64)
        val ep = FakeEndpoint(listOf(-1, -1, null, -1, -1, null, null))
        val out = writer(64, maxFailures = 3).write(data, ep::transfer)
        assertTrue(out.ok)
        assertEquals(4, out.failures)
        assertArrayEquals(data, ep.received.toByteArray())
    }

    @Test
    fun gives_up_when_nothing_moves_for_the_stall_budget() {
        var now = 0L
        val w = UsbBulkWriter(
            4096, maxFailures = 1000, maxStallMs = 10_000, backoffMs = 0,
            sleep = {}, nowMs = { now },
        )
        val out = w.write(job(100)) { _, _, _ -> now += 5_000; -1 }
        assertFalse(out.ok)
        assertEquals(0, out.sent)
        assertEquals(2, out.failures)
    }

    @Test
    fun empty_job_is_ok_without_any_call() {
        val ep = FakeEndpoint()
        val out = writer(4096).write(ByteArray(0), ep::transfer)
        assertTrue(out.ok)
        assertTrue(ep.lengths.isEmpty())
    }

    @Test
    fun timeouts_do_not_use_up_max_failures_only_the_stall_budget() {
        // Printer paused 60 s (12 timeouts of 5 s) then takes data again: the job must
        // finish whole, not be cut after maxFailures timeouts.
        var now = 0L
        var call = 0
        val data = job(8192)
        val received = ByteArrayOutputStream()
        val w = UsbBulkWriter(4096, maxFailures = 8, maxStallMs = 120_000, sleep = {}, nowMs = { now })
        val out = w.write(data) { buf, off, len ->
            call++
            if (call in 2..13) { now += 5_000; -1 } else { received.write(buf, off, len); len }
        }
        assertTrue(out.ok)
        assertEquals(12, out.failures)
        assertArrayEquals(data, received.toByteArray())
    }
}
