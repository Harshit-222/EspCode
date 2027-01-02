package org.espcode.core.flasher

import kotlinx.coroutines.flow.Flow
import org.espcode.core.project.EspChipFamily
import java.io.Closeable
import java.nio.file.Path

enum class UsbBridgeType {
    UART_BRIDGE,      // CP210x, CH340, FTDI, PL2303
    USB_SERIAL_JTAG   // Espressif native USB (0x303A:0x1001 on S3/C3/C5/C6)
}

data class UsbDeviceDescriptor(
    val deviceId: Int,
    val vendorId: Int,
    val productId: Int,
    val displayName: String,
    val bridgeType: UsbBridgeType
)

interface SerialTransport : Closeable {
    val descriptor: UsbDeviceDescriptor
    val isOpen: Boolean

    fun setParameters(baudRate: Int, dataBits: Int = 8, stopBits: Int = 1, parity: Int = 0)
    fun setDtr(enabled: Boolean)
    fun setRts(enabled: Boolean)
    fun purgeBuffers()
    fun write(data: ByteArray, timeoutMs: Int = 1000)
    fun read(maxBytes: Int, timeoutMs: Int = 1000): ByteArray
}

interface UsbPortManager {
    fun listDevices(): List<UsbDeviceDescriptor>
    suspend fun acquireExclusive(owner: String, baudRate: Int): SerialTransport
    fun releaseExclusive(owner: String)

    /**
     * Releases the current transport after a USB-Serial-JTAG bootloader reset,
     * waits for the USB device to re-enumerate on Android's host bus, and returns
     * the newly opened transport.
     */
    suspend fun reconnectAfterReset(
        owner: String,
        baudRate: Int,
        timeoutMs: Long = 5000L
    ): SerialTransport
}

data class FlashImage(
    val name: String,
    val offset: Long,
    val file: Path
)

enum class FlashPhase {
    CONNECTING,
    RESETTING_TO_BOOTLOADER,
    SYNCING,
    DETECTING_CHIP,
    ATTACHING_FLASH,
    WRITING,
    VERIFYING,
    RESETTING_TO_APP,
    COMPLETE
}

data class FlashProgress(
    val phase: FlashPhase,
    val imageName: String? = null,
    val bytesWritten: Long = 0L,
    val totalBytes: Long = 0L,
    val message: String = ""
) {
    val fraction: Float
        get() = if (totalBytes <= 0L) 0f else (bytesWritten.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
}

/**
 * Shared upload contract so v1 USB OTG (UsbEspFlasher) and v2 Wi-Fi OTA
 * (ArduinoOtaUploader) plug into :app interchangeably.
 */
interface FirmwareUploader {
    fun flash(
        images: List<FlashImage>,
        expectedChip: EspChipFamily,
        uploadBaud: Int = 460800
    ): Flow<FlashProgress>
}
