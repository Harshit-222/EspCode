package org.espcode.core.flasher

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class SlipCodecTest {

    @Test
    fun encodeAndDecodeRoundTripsSpecialEndAndEscapeBytes() {
        val payload = byteArrayOf(0x00, 0xC0.toByte(), 0xDB.toByte(), 0xDC.toByte(), 0xDD.toByte(), 0xFF.toByte())
        val encoded = SlipCodec.encode(payload)

        assertEquals(SlipCodec.END, encoded.first())
        assertEquals(SlipCodec.END, encoded.last())

        val reader = SlipFrameReader()
        // Feed byte-by-byte to ensure chunk boundaries never break SLIP decoding
        val decoded = mutableListOf<ByteArray>()
        for (b in encoded) {
            decoded += reader.feed(byteArrayOf(b))
        }
        assertEquals(1, decoded.size)
        assertArrayEquals(payload, decoded.single())
    }

    @Test
    fun decodeRejectsInvalidEscapeSequence() {
        assertThrows(IllegalArgumentException::class.java) {
            SlipCodec.decodeFrame(byteArrayOf(0x01, SlipCodec.ESC, 0x42))
        }
    }

    @Test
    fun checksumMatchesExpectedXorWith0xEfSeed() {
        val data = byteArrayOf(0x10, 0x20, 0x30)
        val expected = 0xEF xor 0x10 xor 0x20 xor 0x30
        assertEquals(expected, EspRomCommands.computeChecksum(data))
    }

    @Test
    fun roundUpToFlashSectorAlignsUnalignedSizesTo4096() {
        assertEquals(4096, EspRomCommands.roundUpToFlashSector(1))
        assertEquals(4096, EspRomCommands.roundUpToFlashSector(4096))
        assertEquals(8192, EspRomCommands.roundUpToFlashSector(4097))
    }
}
