package com.sersoluciones.flutter_pos_printer_platform.usb

/**
 * Writes a whole print job to a USB bulk-OUT endpoint without ever losing a byte silently.
 *
 * Why this exists: the old loop called `bulkTransfer` once per `maxPacketSize` slice and ignored
 * the return value. When one call failed (-1) or wrote fewer bytes than asked, that slice was
 * simply dropped. Inside an ESC/POS raster image (`GS v 0 xL xH yL yH` + N bytes) the printer
 * keeps counting N, so it swallows the start of whatever comes next and then prints the rest of
 * the image data as text: the receipt turns into random symbols, sometimes with part of the
 * header printed a second time, shifted sideways. The old loop also padded the last slice with
 * zeros up to `maxPacketSize`.
 *
 * Rules here:
 *  - every slice is sent from an offset; a short write continues from where it stopped;
 *  - a failed call (`<= 0`) is retried; a fast failure (error at once) backs off and the job
 *    fails after [maxFailures] of them IN A ROW; a slow one (timed out: the printer is paused)
 *    is only limited by [maxStallMs] without any progress;
 *  - nothing is padded: the last slice is exactly the remaining bytes.
 *
 * Pure logic (no Android types) so it is unit-tested on the JVM.
 */
class UsbBulkWriter(
    private val chunkSize: Int,
    private val maxFailures: Int = DEFAULT_MAX_FAILURES,
    private val maxStallMs: Long = DEFAULT_MAX_STALL_MS,
    private val backoffMs: Long = DEFAULT_BACKOFF_MS,
    private val slowCallMs: Long = DEFAULT_SLOW_CALL_MS,
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    /** Outcome of [write]: [sent] bytes reached the endpoint out of [total]. */
    data class Outcome(val sent: Int, val total: Int, val failures: Int, val lastCode: Int) {
        val ok: Boolean get() = sent == total
    }

    /**
     * Sends [data] through [transfer] (`transfer(buffer, offset, length) -> bytes written or <0`,
     * the shape of `UsbDeviceConnection.bulkTransfer(endpoint, buffer, offset, length, timeout)`).
     */
    fun write(data: ByteArray, transfer: (ByteArray, Int, Int) -> Int): Outcome {
        val slice = if (chunkSize > 0) chunkSize else DEFAULT_CHUNK
        var offset = 0
        var failuresInRow = 0
        var totalFailures = 0
        var lastCode = 0
        var lastProgressAt = nowMs()
        while (offset < data.size) {
            val length = minOf(slice, data.size - offset)
            val startedAt = nowMs()
            val code = try {
                transfer(data, offset, length)
            } catch (e: Exception) {
                -1
            }
            lastCode = code
            if (code > 0) {
                // A short write is progress too: continue exactly where it stopped.
                offset += minOf(code, length)
                failuresInRow = 0
                lastProgressAt = nowMs()
                continue
            }
            totalFailures++
            // A call that waited out its timeout means the printer is busy (cover open,
            // paper change, buffer full): only the stall budget limits that. Fast
            // failures (an error at once) count toward maxFailures.
            val slow = nowMs() - startedAt >= slowCallMs
            if (!slow) failuresInRow++
            if (failuresInRow >= maxFailures || nowMs() - lastProgressAt >= maxStallMs) {
                break
            }
            if (!slow) sleep(backoffMs * failuresInRow)
        }
        return Outcome(offset, data.size, totalFailures, lastCode)
    }

    companion object {
        /** Bytes per bulkTransfer call. The host controller still splits it into
         *  maxPacketSize packets, so the printer sees the same packet stream; fewer
         *  calls means fewer chances for one to fail. Below Android 9 one call must
         *  stay <= 16384 bytes. */
        const val DEFAULT_CHUNK = 4096
        const val DEFAULT_MAX_FAILURES = 8
        /** Long enough to cover a printer that pauses (cover open / paper change)
         *  while its buffer is full, like the old 100 s per-call timeout did. */
        const val DEFAULT_MAX_STALL_MS = 120_000L
        const val DEFAULT_BACKOFF_MS = 50L
        /** A failed call that took this long timed out (printer not taking data). */
        const val DEFAULT_SLOW_CALL_MS = 1_000L
        /** Per-call timeout for bulkTransfer. */
        const val TRANSFER_TIMEOUT_MS = 5_000
    }
}
