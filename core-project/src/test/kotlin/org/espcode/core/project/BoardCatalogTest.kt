package org.espcode.core.project

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BoardCatalogTest {

    @Test
    fun defaultCatalogContainsAllEightOfficialEsp32SeriesBoards() {
        val catalog = BoardCatalog()
        val boards = catalog.all()
        assertEquals(8, boards.size)

        val esp32 = catalog.findById("esp32")!!
        assertEquals("esp32:esp32:esp32", esp32.fqbn)
        assertEquals(ChipArchitecture.XTENSA, esp32.architecture)
        assertEquals(0x1000L, esp32.bootloaderOffset)
        assertFalse(esp32.hasNativeUsbSerialJtag)

        val esp32s3 = catalog.findById("esp32s3")!!
        assertEquals("esp32:esp32:esp32s3", esp32s3.fqbn)
        assertEquals(ChipArchitecture.XTENSA, esp32s3.architecture)
        assertEquals(0x0L, esp32s3.bootloaderOffset)
        assertTrue(esp32s3.hasNativeUsbSerialJtag)

        val esp32c5 = catalog.findById("esp32c5")!!
        assertEquals("esp32:esp32:esp32c5", esp32c5.fqbn)
        assertEquals(ChipArchitecture.RISCV32, esp32c5.architecture)
        assertEquals(0x2000L, esp32c5.bootloaderOffset)
        assertTrue(esp32c5.hasNativeUsbSerialJtag)

        assertEquals(0x2000L, catalog.findById("esp32p4")!!.bootloaderOffset)
        assertEquals(0x0L, catalog.findById("esp32c3")!!.bootloaderOffset)
        assertEquals(0x0L, catalog.findById("esp32c6")!!.bootloaderOffset)
        assertEquals(0x0L, catalog.findById("esp32h2")!!.bootloaderOffset)
        assertEquals(0x1000L, catalog.findById("esp32s2")!!.bootloaderOffset)
    }

    @Test
    fun byArchitectureFiltersXtensaAndRiscv32Independently() {
        val catalog = BoardCatalog()
        assertEquals(listOf("esp32", "esp32s2", "esp32s3"), catalog.byArchitecture(ChipArchitecture.XTENSA).map { it.id })
        assertEquals(listOf("esp32c3", "esp32c5", "esp32c6", "esp32h2", "esp32p4"), catalog.byArchitecture(ChipArchitecture.RISCV32).map { it.id })
    }

    @Test
    fun findByFqbnDistinguishesSimilarPrefixesAndReturnsNullForUnknown() {
        val catalog = BoardCatalog()
        assertEquals("esp32s3", catalog.findByFqbn("esp32:esp32:esp32s3")?.id)
        assertEquals("esp32", catalog.findByFqbn("esp32:esp32:esp32")?.id)
        assertNull(catalog.findByFqbn("esp8266:esp8266:generic"))
    }

    @Test
    fun jsonRoundTripPreservesAllBoardProfiles() {
        val raw = BoardCatalog.toJson(BoardCatalog.DEFAULT_BOARDS)
        val reloaded = BoardCatalog.fromJson(raw)
        assertEquals(BoardCatalog.DEFAULT_BOARDS, reloaded.all())
    }

    @Test
    fun rejectsEmptyCatalogAndDuplicateBoardIds() {
        assertThrows(IllegalArgumentException::class.java) {
            BoardCatalog(emptyList())
        }
        assertThrows(IllegalArgumentException::class.java) {
            BoardCatalog(listOf(BoardCatalog.ESP32_DEV, BoardCatalog.ESP32_DEV.copy(displayName = "Duplicate")))
        }
    }
}
