package org.espcode.core.flasher

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.espcode.core.project.EspChipFamily
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Socket
import java.nio.file.Files
import java.nio.file.Path
import kotlin.concurrent.thread

class ArduinoOtaUploaderTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun streamsFirmwareOverLoopbackUdpAndTcpWithPasswordAuth() = runBlocking {
        val bin = tempDir.resolve("Blink.ino.bin")
        val expectedBytes = ByteArray(4096) { (it * 7 % 251).toByte() }
        Files.write(bin, expectedBytes)
        val received = ByteArray(expectedBytes.size)

        val udpServer = DatagramSocket(0)
        val otaPort = udpServer.localPort
        val nonce = "abc123nonce"
        val password = "secret-ota-password"

        val mockEsp = thread {
            udpServer.use { sock ->
                sock.soTimeout = 5000
                val buf = ByteArray(256)
                val pkt = DatagramPacket(buf, buf.size)
                sock.receive(pkt)
                val invite = String(pkt.data, 0, pkt.length).trim().split(" ")
                val tcpPort = invite[1].toInt()
                val size = invite[2].toInt()
                assertEquals(expectedBytes.size, size)

                val challenge = "AUTH $nonce".encodeToByteArray()
                sock.send(DatagramPacket(challenge, challenge.size, pkt.address, pkt.port))

                val authPkt = DatagramPacket(buf, buf.size)
                sock.receive(authPkt)
                val authParts = String(authPkt.data, 0, authPkt.length).trim().split(" ")
                val cnonce = authParts[1]
                val expectedHash = ArduinoOtaUploader.md5Hex(
                    "${ArduinoOtaUploader.md5Hex(password.encodeToByteArray())}:$nonce:$cnonce".encodeToByteArray()
                )
                val reply = if (authParts[2] == expectedHash) "OK" else "FAIL"
                sock.send(DatagramPacket(reply.encodeToByteArray(), reply.length, authPkt.address, authPkt.port))

                if (reply == "OK") {
                    Socket("127.0.0.1", tcpPort).use { tcp ->
                        val inp = tcp.getInputStream()
                        var off = 0
                        while (off < received.size) {
                            val n = inp.read(received, off, received.size - off)
                            if (n <= 0) break
                            off += n
                        }
                        tcp.getOutputStream().write("OK\n".encodeToByteArray())
                        tcp.getOutputStream().flush()
                    }
                }
            }
        }

        val uploader = ArduinoOtaUploader(host = "127.0.0.1", port = otaPort, password = password, timeoutMs = 5000)
        val events = uploader.flash(
            images = listOf(FlashImage("app", 0x10000L, bin)),
            expectedChip = EspChipFamily.ESP32_S3
        ).toList()

        mockEsp.join(5000)
        assertEquals(FlashPhase.COMPLETE, events.last().phase)
        assertArrayEquals(expectedBytes, received)
    }

    @Test
    fun rejectsAuthChallengeWhenNoPasswordProvided() {
        val bin = tempDir.resolve("Blink.ino.bin")
        Files.write(bin, byteArrayOf(1, 2, 3, 4))

        val udpServer = DatagramSocket(0)
        val otaPort = udpServer.localPort
        val mockEsp = thread {
            udpServer.use { sock ->
                sock.soTimeout = 5000
                val pkt = DatagramPacket(ByteArray(256), 256)
                sock.receive(pkt)
                val challenge = "AUTH testnonce".encodeToByteArray()
                sock.send(DatagramPacket(challenge, challenge.size, pkt.address, pkt.port))
            }
        }

        val uploader = ArduinoOtaUploader(host = "127.0.0.1", port = otaPort, password = null, timeoutMs = 5000)
        val ex = assertThrows(FlashException::class.java) {
            runBlocking {
                uploader.flash(listOf(FlashImage("app", 0x10000L, bin)), EspChipFamily.ESP32).toList()
            }
        }
        mockEsp.join(5000)
        assertTrue(ex.message!!.contains("requires a password"))
    }

    @Test
    fun acceptsTheRealDeviceReplyOfByteCountsFollowedByOkWithoutNewlines() = runBlocking {
        val bin = tempDir.resolve("App.bin")
        Files.write(bin, ByteArray(4096))
        val udpServer = DatagramSocket(0)
        val mockEsp = thread {
            udpServer.use { sock ->
                sock.soTimeout = 5000
                val pkt = DatagramPacket(ByteArray(256), 256)
                sock.receive(pkt)
                val tcpPort = String(pkt.data, 0, pkt.length).split(" ")[1].toInt()
                sock.send(DatagramPacket("OK".encodeToByteArray(), 2, pkt.address, pkt.port))
                Socket("127.0.0.1", tcpPort).use { tcp ->
                    val chunk = ByteArray(1460)
                    var total = 0
                    while (total < 4096) {
                        val n = tcp.getInputStream().read(chunk)
                        if (n < 0) break
                        total += n
                        tcp.getOutputStream().write(n.toString().encodeToByteArray())
                    }
                    tcp.getOutputStream().write("OK".encodeToByteArray())
                }
            }
        }

        val events = ArduinoOtaUploader(host = "127.0.0.1", port = udpServer.localPort, timeoutMs = 5000)
            .flash(listOf(FlashImage("app", 0x10000L, bin)), EspChipFamily.ESP32)
            .toList()

        mockEsp.join(5000)
        assertEquals(FlashPhase.COMPLETE, events.last().phase)
    }
}
