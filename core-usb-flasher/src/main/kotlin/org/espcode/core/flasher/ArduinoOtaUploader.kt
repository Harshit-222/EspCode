package org.espcode.core.flasher

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import org.espcode.core.project.EspChipFamily
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.security.MessageDigest

data class OtaDeviceDescriptor(
    val serviceName: String,
    val host: String,
    val port: Int = 3232
)

/**
 * Wi-Fi ArduinoOTA uploader implementing the shared FirmwareUploader interface.
 * Protocol: UDP invitation on port 3232 (with optional MD5 challenge/response auth),
 * followed by TCP firmware streaming back to the ESP32.
 */
class ArduinoOtaUploader(
    private val host: String,
    private val port: Int = 3232,
    private val password: String? = null,
    private val timeoutMs: Int = 10_000
) : FirmwareUploader {

    override fun flash(
        images: List<FlashImage>,
        expectedChip: EspChipFamily,
        uploadBaud: Int
    ): Flow<FlashProgress> = flow {
        val appImage = images.firstOrNull { it.name == "app" } ?: images.lastOrNull()
            ?: throw IllegalArgumentException("At least one firmware image is required for OTA.")
        require(Files.isRegularFile(appImage.file)) { "OTA image not found: ${appImage.file}" }

        val firmwareBytes = Files.readAllBytes(appImage.file)
        val md5Hex = md5Hex(firmwareBytes)

        emit(FlashProgress(FlashPhase.CONNECTING, imageName = appImage.name, message = "Starting ArduinoOTA to $host:$port..."))

        ServerSocket(0).use { serverSocket ->
            serverSocket.soTimeout = timeoutMs
            val localTcpPort = serverSocket.localPort

            DatagramSocket().use { udp ->
                udp.soTimeout = timeoutMs
                val targetAddr = InetAddress.getByName(host)

                // Command 0 = U_FLASH
                val invite = "0 $localTcpPort ${firmwareBytes.size} $md5Hex\n".encodeToByteArray()
                udp.send(DatagramPacket(invite, invite.size, targetAddr, port))

                val replyBuf = ByteArray(256)
                val replyPacket = DatagramPacket(replyBuf, replyBuf.size)
                udp.receive(replyPacket)
                val reply = String(replyPacket.data, 0, replyPacket.length).trim()

                if (reply.startsWith("AUTH ")) {
                    val nonce = reply.removePrefix("AUTH ").trim()
                    if (password.isNullOrEmpty()) {
                        throw FlashException("ESP32 OTA requires a password (AUTH challenge received).")
                    }
                    val cnonce = md5Hex("${System.nanoTime()}:$localTcpPort".encodeToByteArray())
                    val passMd5 = md5Hex(password.encodeToByteArray())
                    val responseHash = md5Hex("$passMd5:$nonce:$cnonce".encodeToByteArray())
                    val authReply = "200 $cnonce $responseHash\n".encodeToByteArray()
                    udp.send(DatagramPacket(authReply, authReply.size, targetAddr, port))

                    val authPacket = DatagramPacket(replyBuf, replyBuf.size)
                    udp.receive(authPacket)
                    val authResult = String(authPacket.data, 0, authPacket.length).trim()
                    if (authResult != "OK") {
                        throw FlashException("ArduinoOTA authentication failed: $authResult")
                    }
                } else if (reply != "OK") {
                    throw FlashException("ArduinoOTA invitation rejected: $reply")
                }
            }

            emit(FlashProgress(FlashPhase.WRITING, imageName = appImage.name, bytesWritten = 0L, totalBytes = firmwareBytes.size.toLong(), message = "Streaming ${appImage.name} over Wi-Fi OTA..."))

            serverSocket.accept().use { client ->
                client.soTimeout = timeoutMs
                val out = client.getOutputStream()
                val reader = BufferedReader(InputStreamReader(client.getInputStream()))

                var offset = 0
                val chunkSize = 1460
                while (offset < firmwareBytes.size) {
                    val len = minOf(chunkSize, firmwareBytes.size - offset)
                    out.write(firmwareBytes, offset, len)
                    out.flush()
                    offset += len
                    emit(
                        FlashProgress(
                            phase = FlashPhase.WRITING,
                            imageName = appImage.name,
                            bytesWritten = offset.toLong(),
                            totalBytes = firmwareBytes.size.toLong(),
                            message = "OTA ${appImage.name}: $offset / ${firmwareBytes.size} bytes"
                        )
                    )
                }

                emit(FlashProgress(FlashPhase.VERIFYING, imageName = appImage.name, bytesWritten = firmwareBytes.size.toLong(), totalBytes = firmwareBytes.size.toLong(), message = "Waiting for ESP32 OTA verification..."))
                var finalAck = ""
                while (true) {
                    val line = reader.readLine() ?: break
                    finalAck = line.trim()
                    if (finalAck == "OK" || finalAck.startsWith("ERROR")) break
                }
                if (finalAck != "OK") {
                    throw FlashException("ArduinoOTA transfer failed: ${finalAck.ifBlank { "no OK acknowledgement" }}")
                }
            }
        }

        emit(FlashProgress(FlashPhase.COMPLETE, imageName = appImage.name, bytesWritten = firmwareBytes.size.toLong(), totalBytes = firmwareBytes.size.toLong(), message = "Wi-Fi OTA update complete!"))
    }.flowOn(Dispatchers.IO)

    companion object {
        fun md5Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("MD5").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
