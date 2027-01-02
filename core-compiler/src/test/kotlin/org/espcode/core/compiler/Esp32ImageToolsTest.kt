package org.espcode.core.compiler

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

class Esp32ImageToolsTest {

    @Test
    fun partitionTableGeneratorProducesValidEspIdfBinaryWithMd5() {
        val csv = listOf(
            "# Name,   Type, SubType, Offset,  Size, Flags",
            "nvs,      data, nvs,     0x9000,  0x5000,",
            "otadata,  data, ota,     0xe000,  0x2000,",
            "app0,     app,  ota_0,   0x10000, 0x140000,",
            "spiffs,   data, spiffs,  0x150000,0x100000,"
        )

        val bin = Esp32PartitionTableGenerator.generateBytes(csv)
        assertEquals(0xC00, bin.size)

        // Entry 0: nvs at 0x9000, size 0x5000
        val buf = ByteBuffer.wrap(bin).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0xAA.toByte(), buf.get(0))
        assertEquals(0x50.toByte(), buf.get(1))
        assertEquals(0x01.toByte(), buf.get(2)) // data
        assertEquals(0x02.toByte(), buf.get(3)) // nvs
        assertEquals(0x9000, buf.getInt(4))
        assertEquals(0x5000, buf.getInt(8))

        // Entry 2: app0 (ota_0 = 0x10) at 0x10000
        assertEquals(0x00.toByte(), buf.get(64 + 2))
        assertEquals(0x10.toByte(), buf.get(64 + 3))
        assertEquals(0x10000, buf.getInt(64 + 4))

        // MD5 record at entry index 4 (offset 128)
        assertEquals(0xEB.toByte(), buf.get(128))
        assertEquals(0xEB.toByte(), buf.get(129))
        val expectedMd5 = MessageDigest.getInstance("MD5").digest(bin.copyOfRange(0, 128))
        assertArrayEquals(expectedMd5, bin.copyOfRange(128 + 16, 128 + 32))
    }

    @Test
    fun elf2ImageGeneratesValidEsp32S3ImageWithMmuAlignmentAndSha256() {
        // Construct a minimal valid ELF32 with 1 flash-mapped segment (0x3C020020) and 1 RAM segment (0x3FC88000)
        val flashData = byteArrayOf(0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, 0x88.toByte())
        val ramData = byteArrayOf(0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte(), 0xDD.toByte())
        val elf = buildSyntheticElf32(
            entryPoint = 0x40374000L,
            sections = listOf(
                0x3C020020L to flashData,
                0x3FC88000L to ramData
            )
        )

        val img = Esp32Elf2Image.convertBytes(
            elfBytes = elf,
            chipName = "esp32s3",
            flashMode = "dio",
            flashFreq = "80m",
            flashSize = "8MB"
        )

        val buf = ByteBuffer.wrap(img).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0xE9.toByte(), buf.get(0)) // magic
        assertEquals(2.toByte(), buf.get(2)) // DIO
        assertEquals(0x3F.toByte(), buf.get(3)) // 8MB (3 << 4) | 80MHz (0xF)
        assertEquals(0x40374000, buf.getInt(4)) // entry point
        assertEquals(9.toShort(), buf.getShort(12)) // ESP32-S3 chip_id = 9
        assertEquals(1.toByte(), buf.get(23)) // hash_appended = 1

        // Verify flash segment data starts at file offset % 0x10000 == 0x0020
        // Common + ext header is 24 bytes, segment header is 8 bytes -> 24 + 8 = 32 = 0x0020 (exact match!)
        assertEquals(0x3C020020, buf.getInt(24))
        assertEquals(8, buf.getInt(28))
        assertArrayEquals(flashData, img.copyOfRange(32, 40))

        // Verify appended SHA-256 matches body
        val body = img.copyOfRange(0, img.size - 32)
        val expectedSha = MessageDigest.getInstance("SHA-256").digest(body)
        assertArrayEquals(expectedSha, img.copyOfRange(img.size - 32, img.size))
    }

    private fun buildSyntheticElf32(
        entryPoint: Long,
        sections: List<Pair<Long, ByteArray>>
    ): ByteArray {
        val ehdrSize = 52
        val shEntSize = 40
        var dataOffset = ehdrSize
        val dataOffsets = mutableListOf<Int>()
        for ((_, data) in sections) {
            dataOffsets += dataOffset
            dataOffset += data.size
        }
        val shOff = dataOffset
        val totalSize = shOff + (sections.size + 1) * shEntSize
        val buf = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN)

        // ELF32 header
        buf.put(0, 0x7F.toByte())
        buf.put(1, 'E'.code.toByte())
        buf.put(2, 'L'.code.toByte())
        buf.put(3, 'F'.code.toByte())
        buf.put(4, 1.toByte()) // ELFCLASS32
        buf.put(5, 1.toByte()) // ELFDATA2LSB
        buf.put(6, 1.toByte()) // EV_CURRENT
        buf.putInt(24, entryPoint.toInt())
        buf.putInt(32, shOff)
        buf.putShort(40, ehdrSize.toShort())
        buf.putShort(46, shEntSize.toShort())
        buf.putShort(48, (sections.size + 1).toShort())

        // Write section data
        sections.forEachIndexed { idx, (_, data) ->
            buf.position(dataOffsets[idx])
            buf.put(data)
        }

        // Write section headers (index 0 = null section, 1..N = SHT_PROGBITS | SHF_ALLOC)
        sections.forEachIndexed { idx, (addr, data) ->
            val off = shOff + (idx + 1) * shEntSize
            buf.putInt(off + 4, 1) // SHT_PROGBITS
            buf.putInt(off + 8, 2) // SHF_ALLOC
            buf.putInt(off + 12, addr.toInt())
            buf.putInt(off + 16, dataOffsets[idx])
            buf.putInt(off + 20, data.size)
        }

        return buf.array()
    }
}
