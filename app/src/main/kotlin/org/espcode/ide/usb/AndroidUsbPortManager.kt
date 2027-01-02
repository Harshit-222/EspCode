package org.espcode.ide.usb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import com.hoho.android.usbserial.driver.CdcAcmSerialDriver
import com.hoho.android.usbserial.driver.ProbeTable
import com.hoho.android.usbserial.driver.UsbSerialDriver
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import org.espcode.core.flasher.FlashException
import org.espcode.core.flasher.SerialTransport
import org.espcode.core.flasher.UsbBridgeType
import org.espcode.core.flasher.UsbDeviceDescriptor
import org.espcode.core.flasher.UsbEspFlasher
import org.espcode.core.flasher.UsbPortManager
import kotlin.coroutines.resume

class AndroidUsbPortManager(
    private val context: Context
) : UsbPortManager {
    private val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
    private val prober: UsbSerialProber = buildProber()

    private var activeOwner: String? = null
    private var activeTransport: AndroidSerialTransport? = null

    override fun listDevices(): List<UsbDeviceDescriptor> {
        return prober.findAllDrivers(usbManager).map { driver ->
            toDescriptor(driver.device)
        }
    }

    @Synchronized
    override fun releaseExclusive(owner: String) {
        if (activeOwner == owner) {
            runCatching { activeTransport?.close() }
            activeTransport = null
            activeOwner = null
        }
    }

    override suspend fun acquireExclusive(owner: String, baudRate: Int): SerialTransport {
        synchronized(this) {
            if (activeOwner == UsbEspFlasher.OWNER_ID && owner != activeOwner) {
                throw FlashException("The USB port is busy flashing. Wait for it to finish.")
            }
            if (activeOwner != null) {
                runCatching { activeTransport?.close() }
                activeTransport = null
                activeOwner = null
            }
        }

        val drivers = prober.findAllDrivers(usbManager)
        val driver = drivers.firstOrNull()
            ?: throw FlashException("No supported ESP32 USB OTG device detected. Connect your board via USB OTG.")

        ensurePermission(driver.device)
        val transport = openDriver(driver, baudRate)
        synchronized(this) {
            activeOwner = owner
            activeTransport = transport
        }
        return transport
    }

    override suspend fun reconnectAfterReset(
        owner: String,
        baudRate: Int,
        timeoutMs: Long
    ): SerialTransport {
        releaseExclusive(owner)
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() <= deadline) {
            val driver = prober.findAllDrivers(usbManager).firstOrNull()
            if (driver != null) {
                try {
                    ensurePermission(driver.device)
                    val transport = openDriver(driver, baudRate)
                    synchronized(this) {
                        activeOwner = owner
                        activeTransport = transport
                    }
                    return transport
                } catch (_: Throwable) {
                    // Device may still be settling after USB-Serial-JTAG re-enumeration
                }
            }
            delay(150L)
        }
        throw FlashException("Timed out waiting for ESP32 USB-Serial-JTAG device to re-enumerate after reset.")
    }

    private fun openDriver(driver: UsbSerialDriver, baudRate: Int): AndroidSerialTransport {
        val connection = usbManager.openDevice(driver.device)
            ?: throw FlashException("Failed to open USB connection to ${driver.device.productName ?: "ESP32"}.")
        val port = driver.ports.firstOrNull()
            ?: throw FlashException("USB device exposes no serial ports.")
        try {
            port.open(connection)
            port.setParameters(baudRate, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
        } catch (e: Exception) {
            runCatching { port.close() }
            connection.close()
            throw e
        }
        return AndroidSerialTransport(toDescriptor(driver.device), port)
    }

    private suspend fun ensurePermission(device: UsbDevice) {
        if (usbManager.hasPermission(device)) return
        val granted = suspendCancellableCoroutine { cont ->
            val action = "${context.packageName}.USB_PERMISSION"
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    if (intent?.action != action) return
                    runCatching { context.unregisterReceiver(this) }
                    val ok = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    if (cont.isActive) cont.resume(ok)
                }
            }
            val filter = IntentFilter(action)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                context.registerReceiver(receiver, filter)
            }
            cont.invokeOnCancellation { runCatching { context.unregisterReceiver(receiver) } }

            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val pendingIntent = PendingIntent.getBroadcast(context, 0, Intent(action).setPackage(context.packageName), flags)
            usbManager.requestPermission(device, pendingIntent)
        }
        if (!granted) {
            throw FlashException("USB OTG permission denied by user.")
        }
    }

    private fun toDescriptor(device: UsbDevice): UsbDeviceDescriptor {
        val isEspNativeUsb = device.vendorId == ESPRESSIF_VID
        return UsbDeviceDescriptor(
            deviceId = device.deviceId,
            vendorId = device.vendorId,
            productId = device.productId,
            displayName = device.productName ?: "USB Serial (0x${device.vendorId.toString(16)})",
            bridgeType = if (isEspNativeUsb) UsbBridgeType.USB_SERIAL_JTAG else UsbBridgeType.UART_BRIDGE
        )
    }

    private fun buildProber(): UsbSerialProber {
        val customTable = UsbSerialProber.getDefaultProbeTable()
        // Espressif native USB-Serial-JTAG (ESP32-S3, C3, C5, C6, H2) and ROM USB-OTG
        customTable.addProduct(ESPRESSIF_VID, 0x1001, CdcAcmSerialDriver::class.java)
        customTable.addProduct(ESPRESSIF_VID, 0x0002, CdcAcmSerialDriver::class.java)
        customTable.addProduct(ESPRESSIF_VID, 0x0009, CdcAcmSerialDriver::class.java)
        return UsbSerialProber(customTable)
    }

    companion object {
        private const val ESPRESSIF_VID = 0x303A
    }
}

private class AndroidSerialTransport(
    override val descriptor: UsbDeviceDescriptor,
    private val port: UsbSerialPort
) : SerialTransport {
    override val isOpen: Boolean
        get() = port.isOpen

    override fun setParameters(baudRate: Int, dataBits: Int, stopBits: Int, parity: Int) {
        port.setParameters(baudRate, dataBits, stopBits, parity)
    }

    override fun setDtr(enabled: Boolean) {
        port.dtr = enabled
    }

    override fun setRts(enabled: Boolean) {
        port.rts = enabled
    }

    override fun purgeBuffers() {
        runCatching { port.purgeHwBuffers(true, true) }
    }

    override fun write(data: ByteArray, timeoutMs: Int) {
        port.write(data, timeoutMs)
    }

    override fun read(maxBytes: Int, timeoutMs: Int): ByteArray {
        val buf = ByteArray(maxBytes)
        val n = port.read(buf, timeoutMs)
        return if (n <= 0) ByteArray(0) else buf.copyOf(n)
    }

    override fun close() {
        runCatching { port.close() }
    }
}
