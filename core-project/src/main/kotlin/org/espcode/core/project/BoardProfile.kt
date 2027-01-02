package org.espcode.core.project

import kotlinx.serialization.Serializable

@Serializable
enum class ChipArchitecture {
    XTENSA,
    RISCV32
}

@Serializable
enum class EspChipFamily(
    val mcuName: String,
    val architecture: ChipArchitecture,
    val chipDetectMagics: Set<Long>
) {
    ESP32(mcuName = "esp32", architecture = ChipArchitecture.XTENSA, chipDetectMagics = setOf(0x00F01D83L)),
    ESP32_S2(mcuName = "esp32s2", architecture = ChipArchitecture.XTENSA, chipDetectMagics = setOf(0x000007C6L)),
    ESP32_S3(mcuName = "esp32s3", architecture = ChipArchitecture.XTENSA, chipDetectMagics = setOf(0x00000009L)),
    ESP32_C3(mcuName = "esp32c3", architecture = ChipArchitecture.RISCV32, chipDetectMagics = setOf(0x6921506FL, 0x1B31506FL)),
    ESP32_C5(mcuName = "esp32c5", architecture = ChipArchitecture.RISCV32, chipDetectMagics = setOf(0x1101406FL)),
    ESP32_C6(mcuName = "esp32c6", architecture = ChipArchitecture.RISCV32, chipDetectMagics = setOf(0x2CE0806FL)),
    ESP32_H2(mcuName = "esp32h2", architecture = ChipArchitecture.RISCV32, chipDetectMagics = setOf(0xD7B73E80L)),
    ESP32_P4(mcuName = "esp32p4", architecture = ChipArchitecture.RISCV32, chipDetectMagics = setOf(0x0ADDBAD0L, 0x90958083L));

    val primaryMagic: Long
        get() = chipDetectMagics.first()
}

@Serializable
data class BoardProfile(
    val id: String,
    val displayName: String,
    val fqbn: String,
    val chipFamily: EspChipFamily,
    val bootloaderOffset: Long,
    val defaultUploadBaud: Int = 460800,
    val hasNativeUsbSerialJtag: Boolean = false
) {
    val architecture: ChipArchitecture
        get() = chipFamily.architecture
}
