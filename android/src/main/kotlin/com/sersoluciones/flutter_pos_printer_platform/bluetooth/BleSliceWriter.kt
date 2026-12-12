package com.sersoluciones.flutter_pos_printer_platform.bluetooth

/**
 * Sends a print job over BLE in slices that fit the link, one at a time.
 *
 * The old code put the WHOLE receipt (~200 KB) into ONE characteristic write: a BLE write
 * carries at most MTU-3 bytes (20 by default), so the printer got a few bytes of a raster
 * image and then nothing. Android also allows one GATT operation at a time, so each slice
 * must wait for `onCharacteristicWrite` before the next.
 *
 *  - [start] begins one write and returns false when the stack is busy/refuses;
 *  - [awaitDone] waits for that write's callback: true = written OK, false = the stack said
 *    it failed (nothing written, safe to resend), null = no answer in time (the printer may
 *    already have it, so resending could print it twice: the job stops instead);
 *  - a refused or failed slice is retried after a short pause, up to [maxRetries] in a row.
 *
 * Pure logic, unit-tested on the JVM.
 */
class BleSliceWriter(
    private val sliceSize: Int,
    private val maxRetries: Int = 20,
    private val retryPauseMs: Long = 20,
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
) {
    data class Outcome(val sent: Int, val total: Int, val retries: Int) {
        val ok: Boolean get() = sent == total
    }

    fun write(data: ByteArray, start: (ByteArray) -> Boolean, awaitDone: () -> Boolean?): Outcome {
        val size = if (sliceSize > 0) sliceSize else 20
        var offset = 0
        var inRow = 0
        var retries = 0
        while (offset < data.size) {
            val slice = data.copyOfRange(offset, minOf(offset + size, data.size))
            val done: Boolean? = try {
                if (start(slice)) awaitDone() else false
            } catch (e: Exception) {
                false
            }
            if (done == null) break // unknown: never resend a slice that may have arrived
            if (done) {
                offset += slice.size
                inRow = 0
                continue
            }
            retries++
            if (++inRow > maxRetries) break
            sleep(retryPauseMs * inRow)
        }
        return Outcome(offset, data.size, retries)
    }
}
