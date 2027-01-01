package org.espcode.core.flasher

import java.nio.ByteBuffer
import java.nio.ByteOrder

object EspRomCommands {
    const val DIR_REQUEST: Byte = 0x00
    const val DIR_RESPONSE: Byte = 0x01

    const val CMD_FLASH_BEGIN: Byte = 0x02
    const val CMD_FLASH_DATA: Byte = 0x03
    const val CMD_FLASH_END: Byte = 0x04
    const val CMD_SYNC: Byte = 0x08
    const val CMD_READ_REG: Byte = 0x0A
    const val CMD_SPI_SET_PARAMS: Byte = 0x0B
    const val CMD_SPI_ATTACH: Byte = 0x0D
    const val CMD_CHANGE_BAUDRATE: Byte = 0x0F
    const val CMD_FLASH_DEFL_BEGIN: Byte = 0x10
    const val CMD_FLASH_DEFL_DATA: Byte = 0x11
    const val CMD_FLASH_DEFL_END: Byte = 0x12
    const val CMD_SPI_FLASH_MD5: Byte = 0x13

    const val CHIP_DETECT_MAGIC_REG: Long = 0x40001000L
    const val CHECKSUM_MAGIC: Int = 0xEF
    const val FLASH_SECTOR_SIZE: Int = 0x1000
    const val FLASH_WRITE_BLOCK_SIZE: Int = 0x400
    const val ROM_STATUS_BYTES: Int = 4

    fun computeChecksum(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): Int {
        var acc = CHECKSUM_MAGIC
        for (i in offset until (offset + length)) {
            acc = acc xor (data[i].toInt() and 0xFF)
        }
        return acc and 0xFF
    }

    fun buildRequest(command: Byte, payload: ByteArray, checksum: Int = 0): ByteArray {
        val buf = ByteBuffer.allocate(8 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(DIR_REQUEST)
        buf.put(command)
        buf.putShort(payload.size.toShort())
        buf.putInt(checksum)
        buf.put(payload)
        return SlipCodec.encode(buf.array())
    }

    fun buildSyncPayload(): ByteArray {
        val payload = ByteArray(36)
        payload[0] = 0x07
        payload[1] = 0x07
        payload[2] = 0x12
        payload[3] = 0x20
        for (i in 4 until 36) {
            payload[i] = 0x55
        }
        return payload
    }

    fun buildUint32Payload(vararg values: Long): ByteArray {
        val buf = ByteBuffer.allocate(values.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (v in values) {
            buf.putInt(v.toInt())
        }
        return buf.array()
    }

    /**
     * ROM FLASH_DEFL_BEGIN requires the uncompressed size rounded up to erase block size (4096 bytes).
     */
    fun roundUpToFlashSector(size: Int): Int {
        if (size <= 0) return FLASH_SECTOR_SIZE
        val remainder = size % FLASH_SECTOR_SIZE
        return if (remainder == 0) size else size + (FLASH_SECTOR_SIZE - remainder)
    }

    fun buildFlashDataPayload(blockData: ByteArray, sequence: Int): ByteArray {
        val buf = ByteBuffer.allocate(16 + blockData.size).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(blockData.size)
        buf.putInt(sequence)
        buf.putInt(0)
        buf.putInt(0)
        buf.put(blockData)
        return buf.array()
    }
}

data class EspRomResponse(
    val command: Byte,
    val value: Long,
    val body: ByteArray,
    val statusFailed: Boolean,
    val errorCode: Int
)

object EspRomResponseParser {
    fun parse(frame: ByteArray): EspRomResponse {
        require(frame.size >= 8 + EspRomCommands.ROM_STATUS_BYTES) {
            "ESP ROM response too short (${frame.size} bytes)."
        }
        val buf = ByteBuffer.wrap(frame).order(ByteOrder.LITTLE_ENDIAN)
        val direction = buf.get()
        require(direction == EspRomCommands.DIR_RESPONSE) {
            "Unexpected response direction: 0x${(direction.toInt() and 0xFF).toString(16)}"
        }
        val command = buf.get()
        val dataSize = buf.short.toInt() and 0xFFFF
        val value = buf.int.toLong() and 0xFFFFFFFFL
        require(frame.size >= 8 + dataSize) {
            "ESP ROM response truncated: declared $dataSize payload bytes, got ${frame.size - 8}."
        }
        require(dataSize >= EspRomCommands.ROM_STATUS_BYTES) {
            "ESP ROM response missing 4-byte status trailer (dataSize=$dataSize)."
        }

        val bodyLen = dataSize - EspRomCommands.ROM_STATUS_BYTES
        val body = ByteArray(bodyLen)
        if (bodyLen > 0) {
            buf.get(body)
        }
        // ROM status trailer is 4 bytes: [statusFlag, errorCode, 0, 0]
        val statusFlag = buf.get().toInt() and 0xFF
        val errorCode = buf.get().toInt() and 0xFF

        return EspRomResponse(
            command = command,
            value = value,
            body = body,
            statusFailed = statusFlag != 0,
            errorCode = errorCode
        )
    }
}
