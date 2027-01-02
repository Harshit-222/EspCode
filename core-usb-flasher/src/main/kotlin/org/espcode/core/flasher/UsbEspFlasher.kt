package org.espcode.core.flasher

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import org.espcode.core.project.EspChipFamily
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.Deflater

class FlashException(message: String, cause: Throwable? = null) : IOException(message, cause)

class UsbEspFlasher(
    private val portManager: UsbPortManager,
    private val useCompression: Boolean = true,
    private val resetDelayMs: Long = 50L
) : FirmwareUploader {

    override fun flash(
        images: List<FlashImage>,
        expectedChip: EspChipFamily,
        uploadBaud: Int
    ): Flow<FlashProgress> = flow {
        require(images.isNotEmpty()) { "At least one FlashImage is required." }
        for (img in images) {
            require(Files.isRegularFile(img.file)) { "Flash image not found: ${img.file}" }
        }

        emit(FlashProgress(FlashPhase.CONNECTING, message = "Acquiring USB OTG serial port..."))
        var transport = portManager.acquireExclusive(OWNER_ID, ROM_DEFAULT_BAUD)
        try {
            emit(FlashProgress(FlashPhase.RESETTING_TO_BOOTLOADER, message = "Resetting ${expectedChip.mcuName} into ROM download mode..."))
            transport = enterBootloader(transport)

            emit(FlashProgress(FlashPhase.SYNCING, message = "Syncing with ESP ROM bootloader..."))
            val reader = SlipFrameReader()
            syncWithBootloader(transport, reader)

            emit(FlashProgress(FlashPhase.DETECTING_CHIP, message = "Verifying target chip (${expectedChip.mcuName})..."))
            val magic = readRegister(transport, reader, EspRomCommands.CHIP_DETECT_MAGIC_REG)
            if (magic !in expectedChip.chipDetectMagics) {
                throw FlashException(
                    "Target chip mismatch: expected ${expectedChip.mcuName} (0x${expectedChip.primaryMagic.toString(16)}), " +
                        "detected 0x${magic.toString(16)}. Aborting before flash erase."
                )
            }

            emit(FlashProgress(FlashPhase.ATTACHING_FLASH, message = "Attaching SPI flash..."))
            spiAttach(transport, reader)
            spiSetParams(transport, reader)

            for (image in images) {
                val rawBytes = Files.readAllBytes(image.file)
                flashSingleImage(transport, reader, expectedChip, image.name, image.offset, rawBytes) { written, total ->
                    emit(
                        FlashProgress(
                            phase = FlashPhase.WRITING,
                            imageName = image.name,
                            bytesWritten = written,
                            totalBytes = total,
                            message = "Flashing ${image.name} @ 0x${image.offset.toString(16)}"
                        )
                    )
                }

                // SPI_FLASH_MD5 is available in every ESP32-family ROM loader.
                emit(FlashProgress(FlashPhase.VERIFYING, imageName = image.name, message = "Verifying MD5 for ${image.name}..."))
                verifyFlashMd5(transport, reader, image.offset, rawBytes)
            }

            emit(FlashProgress(FlashPhase.RESETTING_TO_APP, message = "Rebooting ${expectedChip.mcuName}..."))
            if (useCompression) {
                sendCommand(transport, reader, EspRomCommands.CMD_FLASH_DEFL_END, EspRomCommands.buildUint32Payload(1L))
            } else {
                sendCommand(transport, reader, EspRomCommands.CMD_FLASH_END, EspRomCommands.buildUint32Payload(1L))
            }
            hardReset(transport)

            emit(FlashProgress(FlashPhase.COMPLETE, message = "Flashed ${images.size} image(s) successfully."))
        } finally {
            portManager.releaseExclusive(OWNER_ID)
        }
    }

    private suspend fun enterBootloader(transport: SerialTransport): SerialTransport {
        return when (transport.descriptor.bridgeType) {
            UsbBridgeType.USB_SERIAL_JTAG -> {
                // Native USB-Serial-JTAG sequence on ESP32-S3 / ESP32-C5
                transport.setRts(false)
                transport.setDtr(false)
                delay(resetDelayMs)
                transport.setDtr(true)
                transport.setRts(false)
                delay(resetDelayMs)
                transport.setRts(true)
                transport.setDtr(false)
                transport.setRts(true)
                delay(resetDelayMs)
                transport.setDtr(false)
                transport.setRts(false)
                // Native USB often drops and re-enumerates when entering ROM download mode
                portManager.reconnectAfterReset(OWNER_ID, ROM_DEFAULT_BAUD)
            }
            UsbBridgeType.UART_BRIDGE -> {
                // Classic CP210x / CH340 / FTDI auto-reset circuit (DTR=IO0, RTS=EN)
                transport.setDtr(false)
                transport.setRts(true)
                delay(resetDelayMs)
                transport.setDtr(true)
                transport.setRts(false)
                delay(resetDelayMs)
                transport.setDtr(false)
                transport.purgeBuffers()
                transport
            }
        }
    }

    private suspend fun hardReset(transport: SerialTransport) {
        transport.setDtr(false)
        transport.setRts(true)
        delay(resetDelayMs)
        transport.setRts(false)
    }

    private suspend fun syncWithBootloader(transport: SerialTransport, reader: SlipFrameReader) {
        val payload = EspRomCommands.buildSyncPayload()
        var lastError: Throwable? = null
        for (attempt in 1..SYNC_ATTEMPTS) {
            try {
                transport.purgeBuffers()
                reader.reset()
                sendCommand(transport, reader, EspRomCommands.CMD_SYNC, payload, timeoutMs = 400)
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                delay(resetDelayMs)
            }
        }
        throw FlashException("Failed to sync with ESP ROM bootloader after $SYNC_ATTEMPTS attempts.", lastError)
    }

    private fun readRegister(transport: SerialTransport, reader: SlipFrameReader, address: Long): Long {
        val resp = sendCommand(
            transport,
            reader,
            EspRomCommands.CMD_READ_REG,
            EspRomCommands.buildUint32Payload(address)
        )
        return resp.value
    }

    private fun spiAttach(transport: SerialTransport, reader: SlipFrameReader) {
        // Mandatory 8-byte SPI_ATTACH request on ESP ROM loader (hspi_config=0, legacy=0)
        sendCommand(
            transport,
            reader,
            EspRomCommands.CMD_SPI_ATTACH,
            EspRomCommands.buildUint32Payload(0L, 0L)
        )
    }

    private fun spiSetParams(transport: SerialTransport, reader: SlipFrameReader) {
        // id=0, total_size=4MB, block_size=64KB, sector_size=4KB, page_size=256B, status_mask=0xFFFF
        sendCommand(
            transport,
            reader,
            EspRomCommands.CMD_SPI_SET_PARAMS,
            EspRomCommands.buildUint32Payload(0L, 4L * 1024L * 1024L, 65536L, 4096L, 256L, 0xFFFFL)
        )
    }

    private suspend fun flashSingleImage(
        transport: SerialTransport,
        reader: SlipFrameReader,
        expectedChip: EspChipFamily,
        imageName: String,
        offset: Long,
        rawBytes: ByteArray,
        onProgress: suspend (Long, Long) -> Unit
    ) {
        val blockSize = EspRomCommands.FLASH_WRITE_BLOCK_SIZE
        if (useCompression) {
            val compressed = zlibCompress(rawBytes)
            val numBlocks = (compressed.size + blockSize - 1) / blockSize
            val roundedUncompressedSize = EspRomCommands.roundUpToFlashSector(rawBytes.size)
            val beginPayload = if (expectedChip == EspChipFamily.ESP32) {
                EspRomCommands.buildUint32Payload(
                    roundedUncompressedSize.toLong(),
                    numBlocks.toLong(),
                    blockSize.toLong(),
                    offset
                )
            } else {
                // ESP32-S2/S3/C3/C5/C6/H2/P4 ROM bootloaders require a 5th uint32 (encrypted = 0)
                EspRomCommands.buildUint32Payload(
                    roundedUncompressedSize.toLong(),
                    numBlocks.toLong(),
                    blockSize.toLong(),
                    offset,
                    0L
                )
            }
            sendCommand(transport, reader, EspRomCommands.CMD_FLASH_DEFL_BEGIN, beginPayload, timeoutMs = sizeScaledTimeout(rawBytes.size, 15_000))

            var written = 0L
            for (seq in 0 until numBlocks) {
                val start = seq * blockSize
                val end = minOf(start + blockSize, compressed.size)
                val block = compressed.copyOfRange(start, end)
                val dataPayload = EspRomCommands.buildFlashDataPayload(block, seq)
                val checksum = EspRomCommands.computeChecksum(block)
                sendCommand(transport, reader, EspRomCommands.CMD_FLASH_DEFL_DATA, dataPayload, checksum = checksum, timeoutMs = 3000)
                written += block.size
                onProgress(written, compressed.size.toLong())
            }
        } else {
            val numBlocks = (rawBytes.size + blockSize - 1) / blockSize
            val eraseSize = EspRomCommands.roundUpToFlashSector(rawBytes.size)
            val beginPayload = if (expectedChip == EspChipFamily.ESP32) {
                EspRomCommands.buildUint32Payload(
                    eraseSize.toLong(),
                    numBlocks.toLong(),
                    blockSize.toLong(),
                    offset
                )
            } else {
                EspRomCommands.buildUint32Payload(
                    eraseSize.toLong(),
                    numBlocks.toLong(),
                    blockSize.toLong(),
                    offset,
                    0L
                )
            }
            sendCommand(transport, reader, EspRomCommands.CMD_FLASH_BEGIN, beginPayload, timeoutMs = sizeScaledTimeout(rawBytes.size, 15_000))

            var written = 0L
            for (seq in 0 until numBlocks) {
                val start = seq * blockSize
                val end = minOf(start + blockSize, rawBytes.size)
                val block = ByteArray(blockSize) { 0xFF.toByte() }
                System.arraycopy(rawBytes, start, block, 0, end - start)
                val dataPayload = EspRomCommands.buildFlashDataPayload(block, seq)
                val checksum = EspRomCommands.computeChecksum(block)
                sendCommand(transport, reader, EspRomCommands.CMD_FLASH_DATA, dataPayload, checksum = checksum, timeoutMs = 3000)
                written += (end - start)
                onProgress(written, rawBytes.size.toLong())
            }
        }
    }

    private fun verifyFlashMd5(
        transport: SerialTransport,
        reader: SlipFrameReader,
        offset: Long,
        rawBytes: ByteArray
    ) {
        val resp = sendCommand(
            transport,
            reader,
            EspRomCommands.CMD_SPI_FLASH_MD5,
            EspRomCommands.buildUint32Payload(offset, rawBytes.size.toLong(), 0L, 0L),
            timeoutMs = sizeScaledTimeout(rawBytes.size, 5_000)
        )
        // ROM SPI_FLASH_MD5 returns 32 ASCII hex bytes
        val remoteMd5 = if (resp.body.size == 16) {
            resp.body.joinToString("") { "%02x".format(it) }
        } else {
            resp.body.decodeToString().trim().lowercase().take(32)
        }
        val localMd5 = MessageDigest.getInstance("MD5")
            .digest(rawBytes)
            .joinToString("") { "%02x".format(it) }
        if (remoteMd5 != localMd5) {
            throw FlashException("MD5 mismatch at 0x${offset.toString(16)}: expected $localMd5, device returned $remoteMd5")
        }
    }

    private fun sendCommand(
        transport: SerialTransport,
        reader: SlipFrameReader,
        command: Byte,
        payload: ByteArray,
        checksum: Int = 0,
        timeoutMs: Int = 1500
    ): EspRomResponse {
        val request = EspRomCommands.buildRequest(command, payload, checksum)
        transport.write(request, timeoutMs)

        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() <= deadline) {
            val chunk = transport.read(512, minOf(250, timeoutMs))
            if (chunk.isEmpty()) continue
            val frames = reader.feed(chunk)
            for (frame in frames) {
                val resp = EspRomResponseParser.parse(frame)
                if (resp.command != command) continue
                if (resp.statusFailed) {
                    throw FlashException(
                        "ROM command 0x${(command.toInt() and 0xFF).toString(16)} failed with error code 0x${resp.errorCode.toString(16)}"
                    )
                }
                return resp
            }
        }
        throw FlashException("Timed out waiting for ROM response to command 0x${(command.toInt() and 0xFF).toString(16)}")
    }

    /** Erase and MD5 take longer for bigger images: allow 30 s per MiB, never less than [minimumMs]. */
    private fun sizeScaledTimeout(bytes: Int, minimumMs: Int): Int =
        maxOf(minimumMs.toLong(), bytes * 30_000L / (1024 * 1024)).toInt()

    private fun zlibCompress(input: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.BEST_COMPRESSION)
        deflater.setInput(input)
        deflater.finish()
        val out = ByteArrayOutputStream(input.size)
        val buf = ByteArray(4096)
        while (!deflater.finished()) {
            val count = deflater.deflate(buf)
            if (count > 0) out.write(buf, 0, count)
        }
        deflater.end()
        return out.toByteArray()
    }

    companion object {
        const val OWNER_ID = "esp-flasher"
        const val ROM_DEFAULT_BAUD = 115200
        private const val SYNC_ATTEMPTS = 7
    }
}
