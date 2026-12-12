package com.sersoluciones.flutter_pos_printer_platform.usb

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.*
import android.os.Handler
import android.util.Base64
import android.util.Log
import android.widget.Toast
import com.sersoluciones.flutter_pos_printer_platform.R
import java.nio.charset.Charset
import java.util.*
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class USBPrinterService private constructor(private var mHandler: Handler?) {
    private var mContext: Context? = null
    private var mUSBManager: UsbManager? = null
    private var mPermissionIndent: PendingIntent? = null
    private var mUsbDevice: UsbDevice? = null
    private var mUsbDeviceConnection: UsbDeviceConnection? = null
    private var mUsbInterface: UsbInterface? = null
    private var mEndPoint: UsbEndpoint? = null
    var state: Int = STATE_USB_NONE

    fun setHandler(handler: Handler?) {
        mHandler = handler
    }

    private val mUsbDeviceReceiver: BroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val action = intent.action            
            if ((ACTION_USB_PERMISSION == action)) {               
                synchronized(this) {
                    val usbDevice: UsbDevice? = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                    if (intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) {
                        Log.i(
                            LOG_TAG,
                            "Success get permission for device ${usbDevice?.deviceId}, vendor_id: ${usbDevice?.vendorId} product_id: ${usbDevice?.productId}"
                        )
                        mUsbDevice = usbDevice
                        state = STATE_USB_CONNECTED
                        mHandler?.obtainMessage(STATE_USB_CONNECTED)?.sendToTarget()
                    } else {
                        val deviceName = usbDevice?.deviceName ?: "Unknown device"
                        val userRefuseMessage = mContext?.getString(R.string.user_refuse_perm) ?: "User refused permission"
                        Toast.makeText(context, "$userRefuseMessage: $deviceName", Toast.LENGTH_LONG).show()
                        state = STATE_USB_NONE
                        mHandler?.obtainMessage(STATE_USB_NONE)?.sendToTarget()
                    }
                }
            } else if ((UsbManager.ACTION_USB_DEVICE_DETACHED == action)) {                
                if (mUsbDevice != null) {
                    Toast.makeText(context, mContext?.getString(R.string.device_off), Toast.LENGTH_LONG).show()
                    closeConnectionIfExists()
                    state = STATE_USB_NONE
                    mHandler?.obtainMessage(STATE_USB_NONE)?.sendToTarget()
                }

            } else if ((UsbManager.ACTION_USB_DEVICE_ATTACHED == action)) {
//                if (mUsbDevice != null) {
//                    Toast.makeText(context, "USB device has been turned off", Toast.LENGTH_LONG).show()
//                    closeConnectionIfExists()
//                }
            }
        }
    }

    @SuppressLint("MutableImplicitPendingIntent", "UnspecifiedImmutableFlag",
        "UnspecifiedRegisterReceiverFlag"
    )
    fun init(reactContext: Context?) {
        mContext = reactContext
        mUSBManager = mContext!!.getSystemService(Context.USB_SERVICE) as? UsbManager
        mPermissionIndent = if (android.os.Build.VERSION.SDK_INT > android.os.Build.VERSION_CODES.TIRAMISU) {
            PendingIntent.getBroadcast(
                mContext,
                0,
                Intent(ACTION_USB_PERMISSION).apply {
                    setPackage(mContext?.packageName)
                },
                PendingIntent.FLAG_MUTABLE
            )
        } else if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            PendingIntent.getBroadcast(mContext, 0, Intent(ACTION_USB_PERMISSION), PendingIntent.FLAG_MUTABLE)
        } else {
            PendingIntent.getBroadcast(mContext, 0, Intent(ACTION_USB_PERMISSION), 0)
        }

        val filter = IntentFilter(ACTION_USB_PERMISSION)
        filter.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        if (android.os.Build.VERSION.SDK_INT > android.os.Build.VERSION_CODES.TIRAMISU) {
            mContext!!.registerReceiver(mUsbDeviceReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            mContext!!.registerReceiver(mUsbDeviceReceiver, filter);
        }
        Log.v(LOG_TAG, "ESC/POS Printer initialized")
    }

    fun closeConnectionIfExists() {
        if (mUsbDeviceConnection != null) {
            mUsbDeviceConnection!!.releaseInterface(mUsbInterface)
            mUsbDeviceConnection!!.close()
            mUsbInterface = null
            mEndPoint = null
            mUsbDevice = null
            mUsbDeviceConnection = null
        }
    }

    val deviceList: List<UsbDevice>
        get() {
            if (mUSBManager == null) {
                Toast.makeText(mContext, mContext?.getString(R.string.not_usb_manager), Toast.LENGTH_LONG).show()
                return emptyList()
            }
            return ArrayList(mUSBManager!!.deviceList.values)
        }

    fun selectDevice(vendorId: Int, productId: Int): Boolean {
//        Log.v(LOG_TAG, " status usb ______ $state")
        if ((mUsbDevice == null) || (mUsbDevice!!.vendorId != vendorId) || (mUsbDevice!!.productId != productId)) {
            // Switching to another USB printer closes the current connection: let the
            // jobs already queued for the current one finish first (bounded wait).
            drainPrintQueue()
            synchronized(printLock) {
                closeConnectionIfExists()
                val usbDevices: List<UsbDevice> = deviceList
                for (usbDevice: UsbDevice in usbDevices) {
                    if ((usbDevice.vendorId == vendorId) && (usbDevice.productId == productId)) {
                        Log.v(LOG_TAG, "Request for device: vendor_id: " + usbDevice.vendorId + ", product_id: " + usbDevice.productId)
                        closeConnectionIfExists()
                        mUSBManager!!.requestPermission(usbDevice, mPermissionIndent)
                        state = STATE_USB_CONNECTING
                        mHandler?.obtainMessage(STATE_USB_CONNECTING)?.sendToTarget()
                        return true
                    }
                }
                return false
            }
        } else {
            mHandler?.obtainMessage(state)?.sendToTarget()
        }

        return true
    }

    private fun openConnection(): Boolean {
        if (mUsbDevice == null) {
            Log.e(LOG_TAG, "USB Device is not initialized")
            return false
        }
        if (mUSBManager == null) {
            Log.e(LOG_TAG, "USB Manager is not initialized")
            return false
        }
        if (mUsbDeviceConnection != null) {
            Log.i(LOG_TAG, "USB Connection already connected")
            return true
        }
        val usbInterface = mUsbDevice!!.getInterface(0)
        for (i in 0 until usbInterface.endpointCount) {
            val ep = usbInterface.getEndpoint(i)
            if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                if (ep.direction == UsbConstants.USB_DIR_OUT) {
                    val usbDeviceConnection = mUSBManager!!.openDevice(mUsbDevice)
                    if (usbDeviceConnection == null) {
                        Log.e(LOG_TAG, "Failed to open USB Connection")
                        return false
                    }
                    Toast.makeText(mContext, mContext?.getString(R.string.connected_device), Toast.LENGTH_SHORT).show()
                    return if (usbDeviceConnection.claimInterface(usbInterface, true)) {
                        mEndPoint = ep
                        mUsbInterface = usbInterface
                        mUsbDeviceConnection = usbDeviceConnection
                        true
                    } else {
                        usbDeviceConnection.close()
                        Log.e(LOG_TAG, "Failed to retrieve usb connection")
                        false
                    }
                }
            }
        }
        return true
    }

    fun printText(text: String): Boolean {
        Log.v(LOG_TAG, "Printing text")
        return enqueue(text.toByteArray(Charset.forName("UTF-8")))
    }

    fun printRawData(data: String): Boolean {
        Log.v(LOG_TAG, "Printing raw data")
        return enqueue(Base64.decode(data, Base64.DEFAULT))
    }

    fun printBytes(bytes: ArrayList<Int>): Boolean {
        Log.v(LOG_TAG, "Printing bytes")
        val data = ByteArray(bytes.size)
        for (i in bytes.indices) {
            data[i] = bytes[i].toByte()
        }
        return enqueue(data)
    }

    fun printBytes(bytes: ByteArray): Boolean {
        Log.v(LOG_TAG, "Printing bytes")
        return enqueue(bytes)
    }

    /**
     * Opens the connection (on the caller's thread, as before, so a missing device
     * still answers false at once) and queues the job on ONE writer thread. One
     * thread = jobs reach the printer whole and in the order they were sent; the
     * old code started a new Thread per job, so two jobs could race for the lock
     * and print in the wrong order.
     */
    private fun enqueue(data: ByteArray): Boolean {
        if (!openConnection()) {
            Log.v(LOG_TAG, "Failed to connect to device")
            return false
        }
        Log.v(LOG_TAG, "Connected to device, queued ${data.size} bytes")
        printExecutor.execute { writeJob(data) }
        return true
    }

    private fun drainPrintQueue() {
        try {
            printExecutor.submit {}.get(DRAIN_WAIT_SECONDS, TimeUnit.SECONDS)
        } catch (e: Exception) {
            Log.w(LOG_TAG, "USB print queue still busy after ${DRAIN_WAIT_SECONDS}s: $e")
        }
    }

    private fun writeJob(data: ByteArray) {
        synchronized(printLock) {
            // Read the connection once: a detach on the main thread may null the
            // fields mid-job; the local copies then just fail and are reported.
            val connection = mUsbDeviceConnection
            val endpoint = mEndPoint
            if (connection == null || endpoint == null) {
                Log.e(LOG_TAG, "USB print dropped: no connection (${data.size} bytes)")
                return
            }
            val outcome = UsbBulkWriter(UsbBulkWriter.DEFAULT_CHUNK).write(data) { buffer, offset, length ->
                connection.bulkTransfer(endpoint, buffer, offset, length, UsbBulkWriter.TRANSFER_TIMEOUT_MS)
            }
            if (outcome.ok) {
                Log.i(LOG_TAG, "USB print ok: ${outcome.total} bytes, retries ${outcome.failures}")
            } else {
                Log.e(
                    LOG_TAG,
                    "USB print FAILED: sent ${outcome.sent}/${outcome.total} bytes, " +
                        "failures ${outcome.failures}, last code ${outcome.lastCode}"
                )
            }
        }
    }

    companion object {
        @SuppressLint("StaticFieldLeak")
        private var mInstance: USBPrinterService? = null
        private const val LOG_TAG = "ESC POS Printer"
        private const val ACTION_USB_PERMISSION = "com.flutter_pos_printer.USB_PERMISSION"

        // Constants that indicate the current connection state
        const val STATE_USB_NONE = 0 // we're doing nothing
        const val STATE_USB_CONNECTING = 2 // now initiating an outgoing connection
        const val STATE_USB_CONNECTED = 3 // now connected to a remote device

        private val printLock = Any()

        /** Single writer thread: USB jobs are sent one after another, in order. */
        private val printExecutor: ExecutorService = Executors.newSingleThreadExecutor()
        private const val DRAIN_WAIT_SECONDS = 10L

        fun getInstance(handler: Handler): USBPrinterService {
            if (mInstance == null) {
                mInstance = USBPrinterService(handler)
            }
            return mInstance!!
        }
    }
}