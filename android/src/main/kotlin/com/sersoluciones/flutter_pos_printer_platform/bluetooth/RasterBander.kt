package com.sersoluciones.flutter_pos_printer_platform.bluetooth

import java.io.ByteArrayOutputStream

/**
 * Cuts every tall `GS v 0` raster image in a job into bands of at most [maxRows] rows.
 *
 * The app sends a receipt as ONE raster image (device run 2026-12-12: 48 x 2808 rows,
 * 134 KB). ESC/POS limits one GS v 0 image (many models: 2303 rows, cheap printers less)
 * and the MHT-P80F printed a line of symbols under the QR code of every such receipt,
 * while a 507-row test page printed clean. Several stacked bands print as the same picture
 * on paper. Bytes outside images pass through unchanged; a truncated image (header
 * promises more bytes than the job has) is left as it is. Pure logic, unit-tested.
 */
object RasterBander {
    const val DEFAULT_MAX_ROWS = 256

    fun band(job: ByteArray, maxRows: Int = DEFAULT_MAX_ROWS): ByteArray {
        if (maxRows <= 0) return job
        val out = ByteArrayOutputStream(job.size + 64)
        var i = 0
        var copyFrom = 0
        var changed = false
        while (i + 7 < job.size) {
            if (job[i] == 0x1D.toByte() && job[i + 1] == 0x76.toByte() && job[i + 2] == 0x30.toByte()) {
                val m = job[i + 3]
                val xb = (job[i + 4].toInt() and 0xFF) + 256 * (job[i + 5].toInt() and 0xFF)
                val yb = (job[i + 6].toInt() and 0xFF) + 256 * (job[i + 7].toInt() and 0xFF)
                val dataStart = i + 8
                val dataEnd = dataStart.toLong() + xb.toLong() * yb
                if (dataEnd > job.size) break // truncated: leave the rest untouched
                if (yb > maxRows && xb > 0) {
                    out.write(job, copyFrom, i - copyFrom)
                    var row = 0
                    while (row < yb) {
                        val rows = minOf(maxRows, yb - row)
                        out.write(byteArrayOf(0x1D, 0x76, 0x30, m,
                            (xb and 0xFF).toByte(), (xb shr 8).toByte(),
                            (rows and 0xFF).toByte(), (rows shr 8).toByte()))
                        out.write(job, dataStart + row * xb, rows * xb)
                        row += rows
                    }
                    changed = true
                    copyFrom = dataEnd.toInt()
                }
                i = dataEnd.toInt()
                continue
            }
            i++
        }
        if (!changed) return job
        out.write(job, copyFrom, job.size - copyFrom)
        return out.toByteArray()
    }
}
