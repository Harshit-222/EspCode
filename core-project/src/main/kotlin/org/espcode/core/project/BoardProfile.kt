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
    val chipDetectMagic: Long
) {
    ESP32(mcuName = "esp32", architecture = ChipArchitecture.XTENSA, chipDetectMagic = 0x00F01D83L),
    ESP32_S3(mcuName = "esp32s3", architecture = ChipArchitecture.XTENSA, chipDetectMagic = 0x00000009L),
    ESP32_C5(mcuName = "esp32c5", architecture = ChipArchitecture.RISCV32, chipDetectMagic = 0x1101406FL)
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
