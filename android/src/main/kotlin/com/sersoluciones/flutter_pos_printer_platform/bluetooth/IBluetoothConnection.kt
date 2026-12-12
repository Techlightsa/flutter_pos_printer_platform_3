package com.sersoluciones.flutter_pos_printer_platform.bluetooth
import io.flutter.plugin.common.MethodChannel.Result

interface IBluetoothConnection {
    fun connect(address: String, result: Result)
    fun stop()
    /** Sends [out]; true only when it really went out (classic: printer confirmed receipt or timeout; BLE: every slice written). */
    fun write(out: ByteArray?): Boolean
    var state: Int
}