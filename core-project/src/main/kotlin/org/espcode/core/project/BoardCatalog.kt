package org.espcode.core.project

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

class BoardCatalog(
    private val boards: List<BoardProfile> = DEFAULT_BOARDS
) {
    init {
        require(boards.isNotEmpty()) { "BoardCatalog must contain at least one board." }
        val duplicateIds = boards.groupBy { it.id }.filterValues { it.size > 1 }.keys
        require(duplicateIds.isEmpty()) { "Duplicate board IDs in catalog: $duplicateIds" }
    }

    fun all(): List<BoardProfile> = boards

    fun findById(id: String): BoardProfile? = boards.firstOrNull { it.id == id }

    fun findByFqbn(fqbn: String): BoardProfile? = boards.firstOrNull { it.fqbn == fqbn }

    fun byArchitecture(architecture: ChipArchitecture): List<BoardProfile> =
        boards.filter { it.architecture == architecture }

    fun defaultBoard(): BoardProfile = boards.first()

    companion object {
        private val json = Json {
            ignoreUnknownKeys = true
            prettyPrint = true
        }

        val ESP32_DEV = BoardProfile(
            id = "esp32",
            displayName = "ESP32 Dev Module",
            fqbn = "esp32:esp32:esp32",
            chipFamily = EspChipFamily.ESP32,
            bootloaderOffset = 0x1000L,
            defaultUploadBaud = 460800,
            hasNativeUsbSerialJtag = false
        )

        val ESP32_S2_DEV = BoardProfile(
            id = "esp32s2",
            displayName = "ESP32-S2 Dev Module",
            fqbn = "esp32:esp32:esp32s2",
            chipFamily = EspChipFamily.ESP32_S2,
            bootloaderOffset = 0x1000L,
            defaultUploadBaud = 460800,
            hasNativeUsbSerialJtag = true
        )

        val ESP32_S3_DEV = BoardProfile(
            id = "esp32s3",
            displayName = "ESP32-S3 Dev Module",
            fqbn = "esp32:esp32:esp32s3",
            chipFamily = EspChipFamily.ESP32_S3,
            bootloaderOffset = 0x0L,
            defaultUploadBaud = 460800,
            hasNativeUsbSerialJtag = true
        )

        val ESP32_C3_DEV = BoardProfile(
            id = "esp32c3",
            displayName = "ESP32-C3 Dev Module",
            fqbn = "esp32:esp32:esp32c3",
            chipFamily = EspChipFamily.ESP32_C3,
            bootloaderOffset = 0x0L,
            defaultUploadBaud = 460800,
            hasNativeUsbSerialJtag = true
        )

        val ESP32_C5_DEV = BoardProfile(
            id = "esp32c5",
            displayName = "ESP32-C5 Dev Module",
            fqbn = "esp32:esp32:esp32c5",
            chipFamily = EspChipFamily.ESP32_C5,
            bootloaderOffset = 0x2000L,
            defaultUploadBaud = 460800,
            hasNativeUsbSerialJtag = true
        )

        val ESP32_C6_DEV = BoardProfile(
            id = "esp32c6",
            displayName = "ESP32-C6 Dev Module",
            fqbn = "esp32:esp32:esp32c6",
            chipFamily = EspChipFamily.ESP32_C6,
            bootloaderOffset = 0x0L,
            defaultUploadBaud = 460800,
            hasNativeUsbSerialJtag = true
        )

        val ESP32_H2_DEV = BoardProfile(
            id = "esp32h2",
            displayName = "ESP32-H2 Dev Module",
            fqbn = "esp32:esp32:esp32h2",
            chipFamily = EspChipFamily.ESP32_H2,
            bootloaderOffset = 0x0L,
            defaultUploadBaud = 460800,
            hasNativeUsbSerialJtag = true
        )

        val ESP32_P4_DEV = BoardProfile(
            id = "esp32p4",
            displayName = "ESP32-P4 Dev Module",
            fqbn = "esp32:esp32:esp32p4",
            chipFamily = EspChipFamily.ESP32_P4,
            bootloaderOffset = 0x2000L,
            defaultUploadBaud = 460800,
            hasNativeUsbSerialJtag = true
        )

        val DEFAULT_BOARDS: List<BoardProfile> = listOf(
            ESP32_DEV,
            ESP32_S2_DEV,
            ESP32_S3_DEV,
            ESP32_C3_DEV,
            ESP32_C5_DEV,
            ESP32_C6_DEV,
            ESP32_H2_DEV,
            ESP32_P4_DEV
        )

        fun fromJson(rawJson: String): BoardCatalog {
            val parsed = json.decodeFromString(ListSerializer(BoardProfile.serializer()), rawJson)
            return BoardCatalog(parsed)
        }

        fun toJson(boards: List<BoardProfile>): String =
            json.encodeToString(ListSerializer(BoardProfile.serializer()), boards)
    }
}
