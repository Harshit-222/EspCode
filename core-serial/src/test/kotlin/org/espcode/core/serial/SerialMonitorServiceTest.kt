package org.espcode.core.serial

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.espcode.core.flasher.SerialTransport
import org.espcode.core.flasher.UsbBridgeType
import org.espcode.core.flasher.UsbDeviceDescriptor
import org.espcode.core.flasher.UsbPortManager
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SerialMonitorServiceTest {

    private class FakeTransport : SerialTransport {
        override val descriptor = UsbDeviceDescriptor(1, 0x303A, 0x1001, "ESP32-S3", UsbBridgeType.USB_SERIAL_JTAG)
        override var isOpen = true
        val written = mutableListOf<ByteArray>()
        override fun setParameters(baudRate: Int, dataBits: Int, stopBits: Int, parity: Int) = Unit
        override fun setDtr(enabled: Boolean) = Unit
        override fun setRts(enabled: Boolean) = Unit
        override fun purgeBuffers() = Unit
        override fun write(data: ByteArray, timeoutMs: Int) { written += data }
        override fun read(maxBytes: Int, timeoutMs: Int): ByteArray = ByteArray(0)
        override fun close() { isOpen = false }
    }

    private class FakePortManager(val transport: FakeTransport) : UsbPortManager {
        var activeOwner: String? = null
        override fun listDevices() = listOf(transport.descriptor)
        override suspend fun acquireExclusive(owner: String, baudRate: Int): SerialTransport {
            activeOwner = owner
            return transport
        }
        override fun releaseExclusive(owner: String) {
            if (activeOwner == owner) activeOwner = null
        }
        override suspend fun reconnectAfterReset(owner: String, baudRate: Int, timeoutMs: Long) = transport
    }

    @Test
    fun ringBufferEvictsOldestEntryExactlyAtCapacityBoundary() {
        val buf = LineRingBuffer(capacity = 3)
        buf.append("L1")
        buf.append("L2")
        buf.append("L3")
        assertEquals(listOf("L1", "L2", "L3"), buf.snapshot())

        buf.append("L4")
        assertEquals(listOf("L2", "L3", "L4"), buf.snapshot())
    }

    @Test
    fun sendLineEncodesConfiguredLineEndingsAndReleasesLeaseOnStop() = runBlocking {
        val transport = FakeTransport()
        val pm = FakePortManager(transport)
        val monitor = SerialMonitorService(pm, maxLines = 100)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        monitor.start(scope, 115200)
        assertTrue(monitor.connected.value)
        assertEquals(SerialMonitorService.OWNER_ID, pm.activeOwner)

        monitor.sendLine("AT", LineEnding.CRLF)
        monitor.sendLine("ping", LineEnding.NL)
        monitor.sendLine("raw", LineEnding.NONE)

        assertArrayEquals("AT\r\n".encodeToByteArray(), transport.written[0])
        assertArrayEquals("ping\n".encodeToByteArray(), transport.written[1])
        assertArrayEquals("raw".encodeToByteArray(), transport.written[2])

        monitor.ingestChunk("boot:0x13\r\nready\npartial")
        assertEquals(listOf("boot:0x13", "ready"), monitor.lines.value)

        monitor.stop()
        assertFalse(monitor.connected.value)
        assertEquals(null, pm.activeOwner)
        scope.cancel()
    }

    @Test
    fun decodesAUtf8CharacterSplitAcrossReads() {
        val monitor = SerialMonitorService(FakePortManager(FakeTransport()))
        val bytes = "25\u00B0C\n".encodeToByteArray()
        monitor.ingestBytes(bytes.copyOfRange(0, 3))
        monitor.ingestBytes(bytes.copyOfRange(3, bytes.size))
        assertEquals(listOf("25\u00B0C"), monitor.lines.value)
    }
}
