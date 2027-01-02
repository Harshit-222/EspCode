package org.espcode.core.compiler

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Path
import java.security.MessageDigest
import kotlin.io.path.readBytes
import kotlin.io.path.writeBytes

/**
 * Pure-Kotlin implementation of `esptool elf2image` for ESP32-family chips.
 * Converts a linked 32-bit little-endian ELF (app or bootloader) into a flashable
 * ESP-IDF extended binary image with 64KB MMU page alignment for flash-mapped segments,
 * XOR checksum, and appended SHA-256 digest.
 */
object Esp32Elf2Image {

    private const val IMAGE_MAGIC = 0xE9
    private const val SHT_PROGBITS = 1
    private const val SHF_ALLOC = 0x2L
    private const val PT_LOAD = 1
    private const val MMU_PAGE_SIZE = 0x10000 // 64 KiB
    private const val CHECKSUM_SEED = 0xEF

    data class ChipSpec(
        val chipId: Int,
        val flashRanges: List<LongRange>
    ) {
        fun isFlashMapped(addr: Long): Boolean = flashRanges.any { addr in it }
    }

    private val CHIP_SPECS = mapOf(
        "esp32" to ChipSpec(0, listOf(0x3F400000L..0x3F7FFFFFL, 0x400D0000L..0x40BFFFFFL)),
        "esp32s2" to ChipSpec(2, listOf(0x3F000000L..0x3F3FFFFFL, 0x40080000L..0x407FFFFFL)),
        "esp32c3" to ChipSpec(5, listOf(0x3C000000L..0x3C7FFFFFL, 0x42000000L..0x427FFFFFL)),
        "esp32s3" to ChipSpec(9, listOf(0x3C000000L..0x3DFFFFFFL, 0x42000000L..0x43FFFFFFL)),
        "esp32c6" to ChipSpec(13, listOf(0x42000000L..0x42FFFFFFL)),
        "esp32h2" to ChipSpec(16, listOf(0x42000000L..0x42FFFFFFL)),
        "esp32c2" to ChipSpec(12, listOf(0x3C000000L..0x3C3FFFFFL, 0x42000000L..0x423FFFFFL)),
        "esp32p4" to ChipSpec(18, listOf(0x40000000L..0x43FFFFFFL, 0x48000000L..0x4BFFFFFFL)),
        "esp32c61" to ChipSpec(20, listOf(0x42000000L..0x43FFFFFFL)),
        "esp32c5" to ChipSpec(23, listOf(0x42000000L..0x43FFFFFFL)),
        "esp32h21" to ChipSpec(25, listOf(0x42000000L..0x42FFFFFFL)),
        "esp32h4" to ChipSpec(28, listOf(0x42000000L..0x43FFFFFFL)),
        "esp32s31" to ChipSpec(29, listOf(0x42000000L..0x43FFFFFFL))
    )

    data class Segment(val addr: Long, val data: ByteArray)

    fun convert(
        elfPath: Path,
        outputBinPath: Path,
        chipName: String,
        flashMode: String = "dio",
        flashFreq: String = "80m",
        flashSize: String = "4MB"
    ) {
        val bin = convertBytes(
            elfBytes = elfPath.readBytes(),
            chipName = chipName,
            flashMode = flashMode,
            flashFreq = flashFreq,
            flashSize = flashSize
        )
        outputBinPath.writeBytes(bin)
    }

    fun convertBytes(
        elfBytes: ByteArray,
        chipName: String,
        flashMode: String = "dio",
        flashFreq: String = "80m",
        flashSize: String = "4MB"
    ): ByteArray {
        val spec = CHIP_SPECS[chipName.lowercase()]
            ?: error("Unsupported ESP32 chip for elf2image: $chipName")
        val (entryPoint, rawSegments) = parseElf32(elfBytes)
        require(rawSegments.isNotEmpty()) { "ELF contains no loadable segments." }

        val merged = mergeAdjacentSegments(rawSegments.sortedBy { it.addr })
        val flashSegs = merged.filter { spec.isFlashMapped(it.addr) }
        val ramSegs = merged.filterNot { spec.isFlashMapped(it.addr) }

        val spiModeByte = when (flashMode.lowercase()) {
            "qio" -> 0
            "qout" -> 1
            "dio" -> 2
            "dout" -> 3
            else -> 2
        }
        val spiFreqNibble = when (flashFreq.lowercase()) {
            "80m" -> 0xF
            "40m" -> 0x0
            "26m" -> 0x1
            "20m" -> 0x2
            "120m" -> 0xF
            "60m" -> 0xF
            "48m" -> 0xF
            else -> 0xF
        }
        val spiSizeNibble = when (flashSize.uppercase()) {
            "1MB" -> 0
            "2MB" -> 1
            "4MB" -> 2
            "8MB" -> 3
            "16MB" -> 4
            "32MB" -> 5
            "64MB" -> 6
            else -> 2
        }

        // Build ordered output segments with 64KB MMU page alignment for flash-mapped segments
        val finalSegments = mutableListOf<Segment>()
        var filePos = 24 // 8-byte common header + 16-byte extended header

        // Emit flash-mapped segments first (aligned to 64KB MMU pages), matching esptool order
        for (seg in flashSegs) {
            val padded = padTo4(seg.data)
            val dataOffset = filePos + 8
            val targetMod = (seg.addr and 0xFFFFL).toInt()
            val currentMod = dataOffset % MMU_PAGE_SIZE
            if (currentMod != targetMod) {
                var padLen = (targetMod - currentMod + MMU_PAGE_SIZE) % MMU_PAGE_SIZE
                // Account for the 8-byte header of the padding segment itself
                if (padLen < 8) {
                    padLen += MMU_PAGE_SIZE
                }
                val padPayloadLen = padLen - 8
                finalSegments += Segment(0L, ByteArray(padPayloadLen))
                filePos += 8 + padPayloadLen
            }
            finalSegments += Segment(seg.addr, padded)
            filePos += 8 + padded.size
        }

        for (seg in ramSegs) {
            val padded = padTo4(seg.data)
            finalSegments += Segment(seg.addr, padded)
            filePos += 8 + padded.size
        }

        val out = ByteArrayOutputStream()

        // 8-byte common ESP image header
        val header = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        header.put(IMAGE_MAGIC.toByte())
        header.put(finalSegments.size.toByte())
        header.put(spiModeByte.toByte())
        header.put(((spiSizeNibble shl 4) or spiFreqNibble).toByte())
        header.putInt(entryPoint.toInt())

        // 16-byte extended ESP32 header
        header.put(0xEE.toByte()) // wp_pin disabled
        header.put(0x00) // spi_pin_drv[0]
        header.put(0x00) // spi_pin_drv[1]
        header.put(0x00) // spi_pin_drv[2]
        header.putShort(spec.chipId.toShort())
        header.put(0x00) // min_chip_rev
        header.putShort(0x0000) // min_chip_rev_full
        header.putShort(0xFFFF.toShort()) // max_chip_rev_full
        header.putInt(0x00000000) // reserved[4]
        header.put(0x01) // hash_appended = 1
        out.write(header.array())

        var checksum = CHECKSUM_SEED
        val segHdr = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
        for (seg in finalSegments) {
            segHdr.clear()
            segHdr.putInt(seg.addr.toInt())
            segHdr.putInt(seg.data.size)
            out.write(segHdr.array())
            out.write(seg.data)
            for (b in seg.data) {
                checksum = checksum xor (b.toInt() and 0xFF)
            }
        }

        // Pad so (total_len_including_checksum) % 16 == 0, then write XOR checksum byte
        val padBytes = (15 - (out.size() % 16)) % 16
        repeat(padBytes) { out.write(0) }
        out.write(checksum and 0xFF)

        // Append 32-byte SHA-256 hash over entire image up to and including checksum byte
        val body = out.toByteArray()
        val sha256 = MessageDigest.getInstance("SHA-256").digest(body)
        out.write(sha256)

        return out.toByteArray()
    }

    private fun parseElf32(bytes: ByteArray): Pair<Long, List<Segment>> {
        require(bytes.size >= 52 && bytes[0] == 0x7F.toByte() && bytes[1] == 'E'.code.toByte() &&
            bytes[2] == 'L'.code.toByte() && bytes[3] == 'F'.code.toByte()) {
            "Not a valid ELF binary."
        }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val entry = buf.getInt(24).toLong() and 0xFFFFFFFFL
        val phOff = buf.getInt(28)
        val shOff = buf.getInt(32)
        val phEntSize = buf.getShort(42).toInt() and 0xFFFF
        val phNum = buf.getShort(44).toInt() and 0xFFFF
        val shEntSize = buf.getShort(46).toInt() and 0xFFFF
        val shNum = buf.getShort(48).toInt() and 0xFFFF

        // Prefer SHT_PROGBITS + SHF_ALLOC sections (matches esptool.py); fall back to PT_LOAD
        val segments = mutableListOf<Segment>()
        if (shOff > 0 && shNum > 0 && shEntSize >= 40) {
            for (i in 0 until shNum) {
                val off = shOff + i * shEntSize
                if (off + 40 > bytes.size) break
                val shType = buf.getInt(off + 4)
                val shFlags = buf.getInt(off + 8).toLong() and 0xFFFFFFFFL
                val shAddr = buf.getInt(off + 12).toLong() and 0xFFFFFFFFL
                val shOffset = buf.getInt(off + 16)
                val shSize = buf.getInt(off + 20)
                if (shType == SHT_PROGBITS && (shFlags and SHF_ALLOC) != 0L && shSize > 0 &&
                    shOffset >= 0 && shOffset + shSize <= bytes.size
                ) {
                    segments += Segment(shAddr, bytes.copyOfRange(shOffset, shOffset + shSize))
                }
            }
        }

        if (segments.isEmpty() && phOff > 0 && phNum > 0 && phEntSize >= 32) {
            for (i in 0 until phNum) {
                val off = phOff + i * phEntSize
                if (off + 32 > bytes.size) break
                val pType = buf.getInt(off)
                val pOffset = buf.getInt(off + 4)
                val pVaddr = buf.getInt(off + 8).toLong() and 0xFFFFFFFFL
                val pFilesz = buf.getInt(off + 16)
                if (pType == PT_LOAD && pFilesz > 0 && pOffset >= 0 && pOffset + pFilesz <= bytes.size) {
                    segments += Segment(pVaddr, bytes.copyOfRange(pOffset, pOffset + pFilesz))
                }
            }
        }

        return entry to segments
    }

    private fun mergeAdjacentSegments(sorted: List<Segment>): List<Segment> {
        if (sorted.isEmpty()) return emptyList()
        val result = mutableListOf<Segment>()
        var currentAddr = sorted[0].addr
        var currentBuf = ByteArrayOutputStream().apply { write(sorted[0].data) }

        for (i in 1 until sorted.size) {
            val next = sorted[i]
            val currentEnd = currentAddr + currentBuf.size()
            if (next.addr == currentEnd) {
                currentBuf.write(next.data)
            } else {
                result += Segment(currentAddr, currentBuf.toByteArray())
                currentAddr = next.addr
                currentBuf = ByteArrayOutputStream().apply { write(next.data) }
            }
        }
        result += Segment(currentAddr, currentBuf.toByteArray())
        return result
    }

    private fun padTo4(data: ByteArray): ByteArray {
        val rem = data.size % 4
        if (rem == 0) return data
        return data.copyOf(data.size + (4 - rem))
    }
}
