package org.espcode.core.compiler

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Path
import java.security.MessageDigest
import kotlin.io.path.readLines
import kotlin.io.path.writeBytes

/**
 * Pure-Kotlin implementation of Espressif's gen_esp32part.py.
 * Converts an ESP-IDF partitions.csv file into the 3072-byte (0xC00) binary
 * partition table expected by the ESP32 bootloader at flash offset 0x8000.
 */
object Esp32PartitionTableGenerator {

    private const val TABLE_SIZE = 0xC00 // 3072 bytes
    private const val ENTRY_SIZE = 32
    private const val DEFAULT_START_OFFSET = 0x9000L

    private val TYPE_MAP = mapOf(
        "app" to 0x00,
        "data" to 0x01
    )

    private val APP_SUBTYPE_MAP = mapOf(
        "factory" to 0x00,
        "test" to 0x20
    ) + (0..15).associate { "ota_$it" to (0x10 + it) }

    private val DATA_SUBTYPE_MAP = mapOf(
        "ota" to 0x00,
        "phy" to 0x01,
        "nvs" to 0x02,
        "coredump" to 0x03,
        "nvs_keys" to 0x04,
        "efuse" to 0x05,
        "undefined" to 0x06,
        "esphttpd" to 0x80,
        "fat" to 0x81,
        "spiffs" to 0x82,
        "littlefs" to 0x83
    )

    fun generate(csvPath: Path, outputBinPath: Path) {
        val bytes = generateBytes(csvPath.readLines())
        outputBinPath.writeBytes(bytes)
    }

    fun generateBytes(csvLines: List<String>): ByteArray {
        val entries = mutableListOf<ByteArray>()
        var nextOffset = DEFAULT_START_OFFSET

        for (rawLine in csvLines) {
            val line = rawLine.substringBefore('#').trim()
            if (line.isEmpty()) continue
            val cols = line.split(',').map { it.trim() }
            if (cols.size < 5) continue

            val name = cols[0]
            val typeStr = cols[1].lowercase()
            val subTypeStr = cols[2].lowercase()
            val offsetStr = cols[3]
            val sizeStr = cols[4]
            val flagsStr = cols.getOrNull(5).orEmpty().lowercase()

            val type = TYPE_MAP[typeStr] ?: parseNumber(typeStr).toInt()
            val subType = when (type) {
                0x00 -> APP_SUBTYPE_MAP[subTypeStr] ?: parseNumber(subTypeStr).toInt()
                0x01 -> DATA_SUBTYPE_MAP[subTypeStr] ?: parseNumber(subTypeStr).toInt()
                else -> parseNumber(subTypeStr).toInt()
            }

            val size = parseSize(sizeStr)
            val offset = if (offsetStr.isEmpty()) {
                val align = if (type == 0x00) 0x10000L else 0x1000L
                alignUp(nextOffset, align)
            } else {
                parseSize(offsetStr)
            }
            nextOffset = offset + size

            var flags = 0
            if (flagsStr.contains("encrypted")) flags = flags or 0x01
            if (flagsStr.contains("readonly")) flags = flags or 0x02

            val buf = ByteBuffer.allocate(ENTRY_SIZE).order(ByteOrder.LITTLE_ENDIAN)
            buf.put(0xAA.toByte())
            buf.put(0x50.toByte())
            buf.put(type.toByte())
            buf.put(subType.toByte())
            buf.putInt(offset.toInt())
            buf.putInt(size.toInt())

            val labelBytes = ByteArray(16)
            val nameBytes = name.toByteArray(Charsets.US_ASCII)
            nameBytes.copyInto(labelBytes, 0, 0, minOf(nameBytes.size, 15))
            buf.put(labelBytes)
            buf.putInt(flags)

            entries += buf.array()
        }

        require(entries.isNotEmpty()) { "Partition table CSV contained no valid entries." }

        val out = ByteArray(TABLE_SIZE) { 0xFF.toByte() }
        var pos = 0
        val md5 = MessageDigest.getInstance("MD5")
        for (entry in entries) {
            entry.copyInto(out, pos)
            md5.update(entry)
            pos += ENTRY_SIZE
        }

        // Append 32-byte MD5 checksum record (0xEB 0xEB + 14x 0xFF + 16-byte MD5)
        if (pos + ENTRY_SIZE <= TABLE_SIZE) {
            out[pos] = 0xEB.toByte()
            out[pos + 1] = 0xEB.toByte()
            md5.digest().copyInto(out, pos + 16)
        }

        return out
    }

    private fun alignUp(value: Long, alignment: Long): Long =
        ((value + alignment - 1) / alignment) * alignment

    private fun parseSize(raw: String): Long {
        val s = raw.trim().uppercase()
        return when {
            s.endsWith("M") -> parseNumber(s.dropLast(1)) * 1024L * 1024L
            s.endsWith("K") -> parseNumber(s.dropLast(1)) * 1024L
            else -> parseNumber(s)
        }
    }

    private fun parseNumber(raw: String): Long {
        val s = raw.trim()
        return if (s.startsWith("0x", ignoreCase = true)) {
            s.substring(2).toLong(16)
        } else {
            s.toLong()
        }
    }
}
