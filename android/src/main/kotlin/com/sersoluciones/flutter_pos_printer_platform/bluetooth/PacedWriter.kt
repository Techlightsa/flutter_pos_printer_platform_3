package com.sersoluciones.flutter_pos_printer_platform.bluetooth

/**
 * Sends a print job over Bluetooth SPP no faster than the printer can take it.
 *
 * Cheap Bluetooth printers put a serial module (UART, ~115200 baud ≈ 11 KB/s) between the
 * radio and the printer, often without flow control. Android's stack accepts a whole
 * receipt at once (device run 2026-12-12: 132 KB "written" in < 1 s) and pushes it over the
 * air faster than that UART drains: the module's buffer overflows, bytes vanish from the
 * MIDDLE of the raster image, and the printer prints the rest as symbols. Waiting longer
 * before disconnecting (tried: 20 s) does not help — the bytes are already gone.
 *
 * So the job goes out in [chunkSize] pieces, each one only when the running average stays at
 * or below [bytesPerSecond]. Pure logic, unit-tested on the JVM.
 */
class PacedWriter(
    private val chunkSize: Int = DEFAULT_CHUNK,
    private val bytesPerSecond: Long = DEFAULT_BYTES_PER_S,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
) {
    /** Writes [data] through [out] (offset, length); IOException from [out] propagates. */
    fun write(data: ByteArray, out: (offset: Int, length: Int) -> Unit) {
        val size = if (chunkSize > 0) chunkSize else DEFAULT_CHUNK
        val start = nowMs()
        var offset = 0
        while (offset < data.size) {
            // Earliest moment `offset` bytes may have left at the planned rate.
            val due = start + offset * 1000L / bytesPerSecond
            val wait = due - nowMs()
            if (wait > 0) sleep(wait)
            val len = minOf(size, data.size - offset)
            out(offset, len)
            offset += len
        }
    }

    /** How long a job of [bytes] takes at the planned rate (ms). */
    fun durationMs(bytes: Int): Long = bytes * 1000L / bytesPerSecond

    companion object {
        const val DEFAULT_CHUNK = 1024
        /** Device run 2026-12-12: TA-900UB clean + confirmed at 14 KB/s (MHT-P80F: big loss gone at 9 KB/s). Under a 115200-baud UART. */
        const val DEFAULT_BYTES_PER_S = 14_000L
    }
}
