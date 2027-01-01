package org.espcode.core.toolchain

import kotlinx.serialization.Serializable
import org.espcode.core.project.ChipArchitecture
import java.nio.file.Path

@Serializable
enum class HostAbi(val androidAbiName: String) {
    ARM64_V8A("arm64-v8a"),
    ARMEABI_V7A("armeabi-v7a");

    companion object {
        fun selectBest(supportedAbis: List<String>): HostAbi {
            if (supportedAbis.contains(ARM64_V8A.androidAbiName)) return ARM64_V8A
            if (supportedAbis.contains(ARMEABI_V7A.androidAbiName)) return ARMEABI_V7A
            throw IllegalStateException(
                "Unsupported device ABIs: $supportedAbis. EspCode requires arm64-v8a or armeabi-v7a."
            )
        }
    }
}

@Serializable
enum class ToolchainComponent {
    ARDUINO_CLI_AND_TOOLS,
    ARDUINO_ESP32_CORE,
    XTENSA_ESP_ELF,
    RISCV32_ESP_ELF
}

@Serializable
data class ToolchainArtifact(
    val id: String,
    val component: ToolchainComponent,
    val abi: String, // "arm64-v8a", "armeabi-v7a", or "any"
    val version: String,
    val url: String,
    val sha256: String,
    val sizeBytes: Long
)

@Serializable
data class ToolchainManifest(
    val schemaVersion: Int,
    val releaseTag: String,
    val artifacts: List<ToolchainArtifact>
)

enum class InstallStage {
    DOWNLOADING,
    VERIFYING_SHA256,
    EXTRACTING,
    SETTING_PERMISSIONS,
    COMPLETE
}

data class InstallProgress(
    val artifactId: String,
    val stage: InstallStage,
    val bytesProcessed: Long = 0L,
    val totalBytes: Long = 0L
)

data class ToolchainPaths(
    val abiRoot: Path,
    val arduinoCliBinary: Path,
    val binDir: Path,
    val dataDir: Path,
    val downloadsDir: Path,
    val userDir: Path,
    val tmpDir: Path
) {
    fun isCoreReady(): Boolean =
        arduinoCliBinary.toFile().isFile && arduinoCliBinary.toFile().canExecute()
}

fun requiredComponentsFor(architecture: ChipArchitecture): List<ToolchainComponent> = listOf(
    ToolchainComponent.ARDUINO_CLI_AND_TOOLS,
    ToolchainComponent.ARDUINO_ESP32_CORE,
    when (architecture) {
        ChipArchitecture.XTENSA -> ToolchainComponent.XTENSA_ESP_ELF
        ChipArchitecture.RISCV32 -> ToolchainComponent.RISCV32_ESP_ELF
    }
)
