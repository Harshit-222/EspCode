package org.espcode.core.compiler

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import org.espcode.core.flasher.FlashImage
import org.espcode.core.project.BoardProfile
import org.espcode.core.project.SketchProject
import org.espcode.core.toolchain.ToolchainPaths
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists

class BuildEngine(
    private val toolchainPaths: ToolchainPaths
) {
    fun compile(sketch: SketchProject, board: BoardProfile): Flow<BuildEvent> = flow {
        if (!toolchainPaths.isCoreReady()) {
            emit(
                BuildEvent.Failed(
                    exitCode = -1,
                    summary = "Offline toolchain not installed yet. Install ${board.architecture.name} toolchain in Toolchain Manager first.",
                    diagnostics = emptyList()
                )
            )
            return@flow
        }

        val buildOutDir = sketch.directory.resolve(".build/${board.id}").apply { createDirectories() }
        val command = listOf(
            toolchainPaths.arduinoCliBinary.toAbsolutePath().toString(),
            "compile",
            "--fqbn", board.fqbn,
            "--output-dir", buildOutDir.toAbsolutePath().toString(),
            sketch.directory.toAbsolutePath().toString()
        )

        emit(BuildEvent.LogLine("Compiling ${sketch.name} for ${board.displayName} (${board.fqbn})..."))

        val pb = ProcessBuilder(command).apply {
            directory(sketch.directory.toFile())
            redirectErrorStream(true)
            val env = environment()
            env["ARDUINO_DIRECTORIES_DATA"] = toolchainPaths.dataDir.toAbsolutePath().toString()
            env["ARDUINO_DIRECTORIES_DOWNLOADS"] = toolchainPaths.downloadsDir.toAbsolutePath().toString()
            env["ARDUINO_DIRECTORIES_USER"] = toolchainPaths.userDir.toAbsolutePath().toString()
            env["TMPDIR"] = toolchainPaths.tmpDir.toAbsolutePath().toString()
            val existingPath = env["PATH"].orEmpty()
            env["PATH"] = "${toolchainPaths.binDir.toAbsolutePath()}:$existingPath"
        }

        val process = pb.start()
        val diagnostics = mutableListOf<CompilerDiagnostic>()

        try {
            process.inputStream.bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    val diag = DiagnosticParser.parseLine(line)
                    if (diag != null) {
                        diagnostics += diag
                        emit(BuildEvent.Diagnostic(diag))
                    }
                    emit(BuildEvent.LogLine(line, isError = diag?.severity == DiagnosticSeverity.ERROR))
                }
            }

            val exitCode = process.waitFor()
            if (exitCode != 0) {
                emit(BuildEvent.Failed(exitCode, "Compilation failed (exit code $exitCode).", diagnostics))
                return@flow
            }

            val images = collectFlashImages(sketch.name, board, buildOutDir)
            if (images.isEmpty()) {
                emit(
                    BuildEvent.Failed(
                        exitCode = -2,
                        summary = "Build succeeded but no flashable .bin artifacts were found in $buildOutDir.",
                        diagnostics = diagnostics
                    )
                )
                return@flow
            }

            emit(BuildEvent.Succeeded(CompiledFirmware(outputDir = buildOutDir, images = images)))
        } finally {
            if (process.isAlive) {
                process.destroyForcibly()
            }
        }
    }.flowOn(Dispatchers.IO)

    private fun collectFlashImages(
        sketchName: String,
        board: BoardProfile,
        buildOutDir: Path
    ): List<FlashImage> {
        val result = mutableListOf<FlashImage>()
        val bootloader = buildOutDir.resolve("$sketchName.ino.bootloader.bin")
        val partitions = buildOutDir.resolve("$sketchName.ino.partitions.bin")
        val appBin = buildOutDir.resolve("$sketchName.ino.bin")

        if (bootloader.exists()) {
            result += FlashImage("bootloader", board.bootloaderOffset, bootloader)
        }
        if (partitions.exists()) {
            result += FlashImage("partitions", PARTITIONS_OFFSET, partitions)
        }
        val bootApp0 = findBootApp0()
        if (bootApp0 != null && bootApp0.exists()) {
            result += FlashImage("boot_app0", BOOT_APP0_OFFSET, bootApp0)
        }
        if (appBin.exists()) {
            result += FlashImage("app", APP_OFFSET, appBin)
        }
        return result
    }

    private fun findBootApp0(): Path? {
        if (!toolchainPaths.dataDir.exists()) return null
        return Files.walk(toolchainPaths.dataDir).use { stream ->
            stream.filter { it.fileName.toString() == "boot_app0.bin" }.findFirst().orElse(null)
        }
    }

    companion object {
        const val PARTITIONS_OFFSET: Long = 0x8000L
        const val BOOT_APP0_OFFSET: Long = 0xE000L
        const val APP_OFFSET: Long = 0x10000L
    }
}
