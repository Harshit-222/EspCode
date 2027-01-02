package org.espcode.core.project

import kotlinx.serialization.Serializable

@Serializable
enum class PsramMode(val fqbnValue: String, val label: String) {
    DISABLED("disabled", "Disabled"),
    QIO("enabled", "QIO PSRAM"),
    OPI("opi", "OPI PSRAM (S3)")
}

@Serializable
enum class FlashSizeOption(val fqbnValue: String, val label: String) {
    MB_4("4M", "4 MB"),
    MB_8("8M", "8 MB"),
    MB_16("16M", "16 MB")
}

@Serializable
enum class PartitionSchemeOption(val fqbnValue: String, val label: String) {
    DEFAULT("default", "Default 4MB (OTA)"),
    HUGE_APP("huge_app", "Huge APP (3MB No OTA)"),
    MIN_SPIFFS("min_spiffs", "Minimal SPIFFS (1.9MB OTA)"),
    NO_OTA("no_ota", "No OTA (2MB APP / 2MB SPIFFS)")
}

@Serializable
enum class CpuFreqOption(val fqbnValue: String, val label: String) {
    MHZ_240("240", "240 MHz"),
    MHZ_160("160", "160 MHz"),
    MHZ_80("80", "80 MHz")
}

@Serializable
data class BoardConfigOptions(
    val psram: PsramMode = PsramMode.DISABLED,
    val flashSize: FlashSizeOption = FlashSizeOption.MB_4,
    val partitionScheme: PartitionSchemeOption = PartitionSchemeOption.DEFAULT,
    val cpuFreq: CpuFreqOption = CpuFreqOption.MHZ_240,
    val usbCdcOnBoot: Boolean = false
) {
    fun toFqbnParams(board: BoardProfile): List<String> {
        val params = mutableListOf<String>()
        if (psram != PsramMode.DISABLED && psram in board.psramOptions()) {
            params += "PSRAM=${psram.fqbnValue}"
        }
        if (flashSize != FlashSizeOption.MB_4) {
            params += "FlashSize=${flashSize.fqbnValue}"
        }
        if (partitionScheme != PartitionSchemeOption.DEFAULT) {
            params += "PartitionScheme=${partitionScheme.fqbnValue}"
        }
        if (cpuFreq != CpuFreqOption.MHZ_240 && cpuFreq in board.cpuFreqOptions()) {
            params += "CPUFreq=${cpuFreq.fqbnValue}"
        }
        if (board.hasNativeUsbSerialJtag && usbCdcOnBoot) {
            params += "CDCOnBoot=cdc"
        }
        return params
    }
}

/** PSRAM menu entries that this chip's arduino-esp32 board definition accepts. */
fun BoardProfile.psramOptions(): List<PsramMode> = when (chipFamily) {
    EspChipFamily.ESP32, EspChipFamily.ESP32_S2 -> listOf(PsramMode.DISABLED, PsramMode.QIO)
    EspChipFamily.ESP32_S3 -> PsramMode.entries
    else -> listOf(PsramMode.DISABLED)
}

/** Selectable CPU clocks; empty when the board default should simply be used. */
fun BoardProfile.cpuFreqOptions(): List<CpuFreqOption> = when (chipFamily) {
    EspChipFamily.ESP32_C3, EspChipFamily.ESP32_C6 -> listOf(CpuFreqOption.MHZ_160, CpuFreqOption.MHZ_80)
    EspChipFamily.ESP32_H2, EspChipFamily.ESP32_P4 -> emptyList()
    else -> CpuFreqOption.entries
}

fun BoardProfile.buildFqbn(options: BoardConfigOptions = BoardConfigOptions()): String {
    val params = options.toFqbnParams(this)
    return if (params.isEmpty()) fqbn else "$fqbn:${params.joinToString(",")}"
}
