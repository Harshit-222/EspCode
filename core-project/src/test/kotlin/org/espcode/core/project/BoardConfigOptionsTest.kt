package org.espcode.core.project

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class BoardConfigOptionsTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun defaultOptionsProduceBareFqbnAndCustomOptionsAppendExpectedMenuParams() {
        val s3 = BoardCatalog.ESP32_S3_DEV
        assertEquals("esp32:esp32:esp32s3", s3.buildFqbn(BoardConfigOptions()))

        val opts = BoardConfigOptions(
            psram = PsramMode.OPI,
            flashSize = FlashSizeOption.MB_16,
            partitionScheme = PartitionSchemeOption.HUGE_APP,
            cpuFreq = CpuFreqOption.MHZ_160,
            usbCdcOnBoot = true
        )
        assertEquals(
            "esp32:esp32:esp32s3:PSRAM=opi,FlashSize=16M,PartitionScheme=huge_app,CPUFreq=160,CDCOnBoot=cdc",
            s3.buildFqbn(opts)
        )
    }

    @Test
    fun usbCdcOnBootIsOmittedForOriginalEsp32WithoutNativeUsb() {
        val esp32 = BoardCatalog.ESP32_DEV
        val opts = BoardConfigOptions(usbCdcOnBoot = true)
        assertEquals("esp32:esp32:esp32", esp32.buildFqbn(opts))
    }

    @Test
    fun boardConfigPersistsInSketchMetadataAcrossRepositoryInstances() {
        val repo1 = SketchRepository(tempDir)
        repo1.createSketch("OtaBlink", boardId = "esp32s3")
        val custom = BoardConfigOptions(
            psram = PsramMode.OPI,
            flashSize = FlashSizeOption.MB_8,
            usbCdcOnBoot = true
        )
        repo1.setBoardConfig("OtaBlink", custom)

        val repo2 = SketchRepository(tempDir)
        val reloaded = repo2.openSketch("OtaBlink")
        assertEquals("esp32s3", reloaded.boardId)
        assertEquals(custom, reloaded.boardConfig)
    }

    @Test
    fun menuOptionsTheChipDoesNotHaveAreLeftOutOfTheFqbn() {
        val opts = BoardConfigOptions(psram = PsramMode.OPI, cpuFreq = CpuFreqOption.MHZ_160)
        assertEquals("esp32:esp32:esp32h2", BoardCatalog.ESP32_H2_DEV.buildFqbn(opts))
        assertEquals("esp32:esp32:esp32c3:CPUFreq=160", BoardCatalog.ESP32_C3_DEV.buildFqbn(opts))
    }
}
