package com.sersoluciones.flutter_pos_printer_platform.bluetooth

/**
 * Knows when every byte of a print job has really reached a Bluetooth printer.
 *
 * `OutputStream.write` on an RFCOMM socket returns once Android's Bluetooth stack has
 * QUEUED the bytes, not once the printer has them. The app disconnects right after the
 * last job, and closing the socket can drop what is still queued: the receipt's tail is
 * lost and the printer, still inside a raster image, prints the start of the NEXT
 * receipt as symbols.
 *
 * So after a job we send `DLE EOT 1` (ESC/POS real-time status request). The printer
 * answers it when it RECEIVES it, and bytes arrive in order, so an answer proves every
 * earlier byte arrived. A printer answers as soon as the job is through (no fixed sleep);
 * one that never answers costs at most [REPLY_TIMEOUT_MS].
 *
 * The read loop calls [onBytes]; the writer calls [mark] before the request and
 * [awaitAfter] after it. Pure JVM logic, unit-tested.
 */
class PrinterReplyWaiter(private val nowMs: () -> Long = { System.currentTimeMillis() }) {
    private val lock = Object()
    private var received = 0L

    fun onBytes(count: Int) {
        if (count <= 0) return
        synchronized(lock) {
            received += count
            lock.notifyAll()
        }
    }

    fun mark(): Long = synchronized(lock) { received }

    /** True as soon as any byte arrived after [mark]; false after [timeoutMs] without one. */
    fun awaitAfter(mark: Long, timeoutMs: Long): Boolean {
        synchronized(lock) {
            val end = nowMs() + timeoutMs
            while (received == mark) {
                val left = end - nowMs()
                if (left <= 0) return false
                lock.wait(left)
            }
            return true
        }
    }

    companion object {
        /** DLE EOT 1 — "transmit printer status", answered with one byte. */
        val STATUS_REQUEST = byteArrayOf(0x10, 0x04, 0x01)

        /** Wait for the DLE EOT answer. The job was already paced out (see PacedWriter), so only the
         *  stack's last chunks are queued: enough for a printer that never answers. */
        const val REPLY_TIMEOUT_MS = 3_000L
    }
}
