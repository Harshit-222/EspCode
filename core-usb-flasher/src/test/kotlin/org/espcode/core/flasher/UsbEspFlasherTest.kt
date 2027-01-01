package org.espcode.core.flasher

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.espcode.core.project.EspChipFamily
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest

class UsbEspFlasherTest {

    @TempDir
    lateinit var tempDir: Path

    private class FakeRomTransport(
        override val descriptor: UsbDeviceDescriptor,
        private val chipMagic: Long,
        private val md5Override: String? = null,
        private val failCommand: Byte? = null
    ) : SerialTransport {
        override var isOpen: Boolean = true
        val receivedCommands = mutableListOf<Byte>()
        var lastFlashDeflBeginUncompressedSize: Int = -1
        private val reader = SlipFrameReader()
        private val outQueue = ArrayDeque<ByteArray>()

        override fun setParameters(baudRate: Int, dataBits: Int, stopBits: Int, parity: Int) = Unit
        override fun setDtr(enabled: Boolean) = Unit
        override fun setRts(enabled: Boolean) = Unit
        override fun purgeBuffers() = Unit
        override fun close() { isOpen = false }

        override fun write(data: ByteArray, timeoutMs: Int) {
            for (frame in reader.feed(data)) {
                val buf = ByteBuffer.wrap(frame).order(ByteOrder.LITTLE_ENDIAN)
                buf.get() // direction
                val cmd = buf.get()
                val size = buf.short.toInt() and 0xFFFF
                buf.int // checksum
                val payload = ByteArray(size)
                buf.get(payload)
                receivedCommands += cmd

                if (failCommand != null && cmd == failCommand) {
                    outQueue.addLast(buildRomResponse(cmd, 0L, ByteArray(0), statusFailed = true, errorCode = 0x05))
                    continue
                }

                when (cmd) {
                    EspRomCommands.CMD_READ_REG -> {
                        outQueue.addLast(buildRomResponse(cmd, chipMagic, ByteArray(0)))
                    }
                    EspRomCommands.CMD_FLASH_DEFL_BEGIN -> {
                        val p = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
                        lastFlashDeflBeginUncompressedSize = p.int
                        outQueue.addLast(buildRomResponse(cmd, 0L, ByteArray(0)))
                    }
                    EspRomCommands.CMD_SPI_FLASH_MD5 -> {
                        val md5Bytes = (md5Override ?: "").encodeToByteArray()
                        outQueue.addLast(buildRomResponse(cmd, 0L, md5Bytes))
                    }
                    else -> {
                        outQueue.addLast(buildRomResponse(cmd, 0L, ByteArray(0)))
                    }
                }
            }
        }

        override fun read(maxBytes: Int, timeoutMs: Int): ByteArray =
            if (outQueue.isEmpty()) ByteArray(0) else outQueue.removeFirst()

        private fun buildRomResponse(
            cmd: Byte,
            value: Long,
            body: ByteArray,
            statusFailed: Boolean = false,
            errorCode: Int = 0
        ): ByteArray {
            val totalData = body.size + EspRomCommands.ROM_STATUS_BYTES
            val buf = ByteBuffer.allocate(8 + totalData).order(ByteOrder.LITTLE_ENDIAN)
            buf.put(EspRomCommands.DIR_RESPONSE)
            buf.put(cmd)
            buf.putShort(totalData.toShort())
            buf.putInt(value.toInt())
            buf.put(body)
            buf.put(if (statusFailed) 1 else 0)
            buf.put(errorCode.toByte())
            buf.put(0)
            buf.put(0)
            return SlipCodec.encode(buf.array())
        }
    }

    private class FakePortManager(
        private val transport: FakeRomTransport
    ) : UsbPortManager {
        var reconnectCalls = 0
        var releasedOwners = mutableListOf<String>()

        override fun listDevices(): List<UsbDeviceDescriptor> = listOf(transport.descriptor)
        override suspend fun acquireExclusive(owner: String, baudRate: Int): SerialTransport = transport
        override fun releaseExclusive(owner: String) { releasedOwners += owner }
        override suspend fun reconnectAfterReset(owner: String, baudRate: Int, timeoutMs: Long): SerialTransport {
            reconnectCalls++
            return transport
        }
    }

    @Test
    fun flashesEsp32C5OverNativeUsbSerialJtagWithReconnectSpiAttachAndMd5() = runBlocking {
        val bin = tempDir.resolve("Blink.bin")
        val payload = ByteArray(2500) { (it % 251).toByte() }
        Files.write(bin, payload)
        val expectedMd5 = MessageDigest.getInstance("MD5").digest(payload).joinToString("") { "%02x".format(it) }

        val transport = FakeRomTransport(
            descriptor = UsbDeviceDescriptor(1, 0x303A, 0x1001, "ESP32-C5 USB-JTAG", UsbBridgeType.USB_SERIAL_JTAG),
            chipMagic = EspChipFamily.ESP32_C5.chipDetectMagic,
            md5Override = expectedMd5
        )
        val portManager = FakePortManager(transport)
        val flasher = UsbEspFlasher(portManager, useCompression = true, resetDelayMs = 1L)

        val events = flasher.flash(
            images = listOf(FlashImage("Blink.bin", 0x10000L, bin)),
            expectedChip = EspChipFamily.ESP32_C5
        ).toList()

        assertEquals(1, portManager.reconnectCalls)
        assertEquals(listOf(UsbEspFlasher.OWNER_ID), portManager.releasedOwners)
        assertEquals(FlashPhase.COMPLETE, events.last().phase)
        // Verify ROM-required command order: SYNC -> READ_REG -> SPI_ATTACH -> SPI_SET_PARAMS -> FLASH_DEFL_BEGIN
        assertEquals(EspRomCommands.CMD_SYNC, transport.receivedCommands[0])
        assertEquals(EspRomCommands.CMD_READ_REG, transport.receivedCommands[1])
        assertEquals(EspRomCommands.CMD_SPI_ATTACH, transport.receivedCommands[2])
        assertEquals(EspRomCommands.CMD_SPI_SET_PARAMS, transport.receivedCommands[3])
        assertEquals(EspRomCommands.CMD_FLASH_DEFL_BEGIN, transport.receivedCommands[4])
        assertEquals(4096, transport.lastFlashDeflBeginUncompressedSize)
    }

    @Test
    fun abortsBeforeSpiAttachOrEraseWhenDetectedChipDoesNotMatchExpectedChip() {
        val bin = tempDir.resolve("App.bin")
        Files.write(bin, ByteArray(128))

        val transport = FakeRomTransport(
            descriptor = UsbDeviceDescriptor(2, 0x10C4, 0xEA60, "CP2102", UsbBridgeType.UART_BRIDGE),
            chipMagic = EspChipFamily.ESP32.chipDetectMagic
        )
        val portManager = FakePortManager(transport)
        val flasher = UsbEspFlasher(portManager, resetDelayMs = 1L)

        val ex = assertThrows(FlashException::class.java) {
            runBlocking {
                flasher.flash(
                    images = listOf(FlashImage("App.bin", 0x10000L, bin)),
                    expectedChip = EspChipFamily.ESP32_S3
                ).toList()
            }
        }
        assertTrue(ex.message!!.contains("Target chip mismatch"))
        assertFalse(transport.receivedCommands.contains(EspRomCommands.CMD_SPI_ATTACH))
        assertFalse(transport.receivedCommands.contains(EspRomCommands.CMD_FLASH_DEFL_BEGIN))
        assertEquals(listOf(UsbEspFlasher.OWNER_ID), portManager.releasedOwners)
    }

    @Test
    fun failsWhenRomReturnsNonZeroStatusTrailer() {
        val bin = tempDir.resolve("App.bin")
        Files.write(bin, ByteArray(128))

        val transport = FakeRomTransport(
            descriptor = UsbDeviceDescriptor(3, 0x1A86, 0x7523, "CH340", UsbBridgeType.UART_BRIDGE),
            chipMagic = EspChipFamily.ESP32.chipDetectMagic,
            failCommand = EspRomCommands.CMD_SPI_ATTACH
        )
        val portManager = FakePortManager(transport)
        val flasher = UsbEspFlasher(portManager, resetDelayMs = 1L)

        val ex = assertThrows(FlashException::class.java) {
            runBlocking {
                flasher.flash(
                    images = listOf(FlashImage("App.bin", 0x10000L, bin)),
                    expectedChip = EspChipFamily.ESP32
                ).toList()
            }
        }
        assertTrue(ex.message!!.contains("0x5"))
    }
}
