package com.sersoluciones.flutter_pos_printer_platform.bluetooth

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrinterReplyWaiterTest {

    @Test
    fun a_reply_after_the_mark_returns_at_once() {
        val w = PrinterReplyWaiter()
        val mark = w.mark()
        Thread { Thread.sleep(50); w.onBytes(1) }.start()
        val started = System.currentTimeMillis()
        assertTrue(w.awaitAfter(mark, 2_000))
        assertTrue(System.currentTimeMillis() - started < 1_500)
    }

    @Test
    fun bytes_that_came_before_the_mark_do_not_count() {
        val w = PrinterReplyWaiter()
        w.onBytes(4) // e.g. an old status byte
        val mark = w.mark()
        assertFalse(w.awaitAfter(mark, 100))
    }

    @Test
    fun no_reply_gives_up_after_the_timeout() {
        val w = PrinterReplyWaiter()
        val started = System.currentTimeMillis()
        assertFalse(w.awaitAfter(w.mark(), 150))
        assertTrue(System.currentTimeMillis() - started >= 140)
    }

    @Test
    fun zero_or_negative_reads_are_not_a_reply() {
        val w = PrinterReplyWaiter()
        val mark = w.mark()
        w.onBytes(0)
        w.onBytes(-1)
        assertFalse(w.awaitAfter(mark, 50))
    }

    @Test
    fun status_request_is_dle_eot_1() {
        assertArrayEquals(byteArrayOf(0x10, 0x04, 0x01), PrinterReplyWaiter.STATUS_REQUEST)
    }
}
