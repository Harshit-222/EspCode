package org.espcode.core.compiler

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import org.espcode.core.flasher.FlashImage
import org.espcode.core.project.BoardProfile
import org.espcode.core.project.SketchProject
import org.espcode.core.project.buildFqbn
import org.espcode.core.toolchain.ToolchainPaths
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readLines
import kotlin.io.path.readText
import kotlin.io.path.writeText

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

        // Ensure Android builtin ctags & platform.local.txt overrides are provisioned before compiling
        prepareAndroidArduinoEnvironment()

        val fqbn = board.buildFqbn(sketch.boardConfig)
        val buildOutDir = sketch.directory.resolve(".build/${board.id}").apply { createDirectories() }
        val command = listOf(
            toolchainPaths.arduinoCliBinary.toAbsolutePath().toString(),
            "compile",
            "--no-color",
            "--fqbn", fqbn,
            "--output-dir", buildOutDir.toAbsolutePath().toString(),
            sketch.directory.toAbsolutePath().toString()
        )

        emit(BuildEvent.LogLine("Compiling ${sketch.name} for ${board.displayName} ($fqbn)..."))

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
                lines.forEach { rawLine ->
                    val line = ANSI_REGEX.replace(rawLine, "")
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

            // Generate flashable .bin artifacts natively in Kotlin when desktop esptool/gen_esp32part hooks were stubbed
            generateAndroidPostBuildArtifacts(sketch, board, buildOutDir) { msg ->
                emit(BuildEvent.LogLine(msg))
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

    /**
     * Bridges desktop arduino-cli / arduino-esp32 expectations to Android:
     * 1. Places our Android-compiled ctags into packages/builtin/tools/ctags/5.8-arduino12/
     * 2. Scans each installed esp32 core's platform.txt and rewrites:
     *    - Desktop esptool / gen_esp32part recipe hooks -> /system/bin/sh -c "true"
     *      (handled natively in Kotlin after GCC links the .elf)
     *    - All /usr/bin/env bash/sh and /bin/bash hooks -> /system/bin/sh
     *    - Explicit xtensa-esp-elf / riscv32-esp-elf GCC paths
     * 3. Patches any .sh helper scripts under core/tools/ that use #!/usr/bin/env bash.
     */
    internal fun prepareAndroidArduinoEnvironment() {
        val builtinTools = toolchainPaths.dataDir.resolve("packages/builtin/tools")
        builtinTools.createDirectories()

        val bundledCtags = toolchainPaths.binDir.resolve("ctags")
        if (bundledCtags.exists()) {
            for (ver in listOf("5.8-arduino11", "5.8-arduino12")) {
                val targetDir = builtinTools.resolve("ctags/$ver").apply { createDirectories() }
                val targetCtags = targetDir.resolve("ctags")
                if (!targetCtags.exists()) {
                    Files.copy(bundledCtags, targetCtags, StandardCopyOption.REPLACE_EXISTING)
                    targetCtags.toFile().setExecutable(true, false)
                }
            }
        }

        val espHardwareRoot = toolchainPaths.dataDir.resolve("packages/esp32/hardware/esp32")
        if (espHardwareRoot.exists() && espHardwareRoot.isDirectory()) {
            // Tool folder names differ between arduino-esp32 releases (e.g. esp-x32 vs
            // xtensa-esp-elf-gcc), so find the compilers by what is inside instead of by name.
            val toolchainOverrides = linkedMapOf<String, String>()
            for ((gccBinary, legacyKey) in listOf(
                "xtensa-esp-elf-gcc" to "tools.xtensa-esp-elf-gcc.path",
                "riscv32-esp-elf-gcc" to "tools.riscv32-esp-elf-gcc.path"
            )) {
                val dir = findToolDirs(gccBinary).maxByOrNull { it.fileName.toString() } ?: continue
                val absolute = dir.toAbsolutePath().toString()
                toolchainOverrides[legacyKey] = absolute
                val toolName = dir.parent?.fileName?.toString()
                if (toolName != null) {
                    toolchainOverrides["tools.$toolName.path"] = absolute
                }
            }

            espHardwareRoot.listDirectoryEntries()
                .filter { it.isDirectory() }
                .forEach { coreVerDir ->
                    val overrides = linkedMapOf<String, String>()
                    val platformTxt = coreVerDir.resolve("platform.txt")
                    if (platformTxt.exists() && platformTxt.isRegularFile()) {
                        for (line in platformTxt.readLines()) {
                            val trimmed = line.trim()
                            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
                            val eqIdx = trimmed.indexOf('=')
                            if (eqIdx <= 0) continue
                            val key = trimmed.substring(0, eqIdx).trim()
                            if (key.endsWith(".windows") || key.endsWith(".macosx")) continue
                            val value = trimmed.substring(eqIdx + 1)

                            if (key.startsWith("recipe.") && usesDesktopPythonOrEsptool(value)) {
                                overrides[key] = "/system/bin/sh -c \"true\""
                                continue
                            }

                            val rewritten = rewriteDesktopShellCommand(value)
                            if (rewritten != value) {
                                overrides[key] = rewritten
                            }
                        }
                    }

                    overrides.putAll(toolchainOverrides)

                    val localContent = buildString {
                        appendLine("# Auto-generated by EspCode for Android execution")
                        for ((k, v) in overrides) {
                            appendLine("$k=$v")
                        }
                    }
                    coreVerDir.resolve("platform.local.txt").writeText(localContent)

                    // Patch shebangs in core/tools/*.sh so nested script calls work without /usr/bin/env
                    val toolsDir = coreVerDir.resolve("tools")
                    if (toolsDir.exists() && toolsDir.isDirectory()) {
                        toolsDir.listDirectoryEntries()
                            .filter { it.isRegularFile() && it.fileName.toString().endsWith(".sh") }
                            .forEach { script ->
                                val text = script.readText()
                                val patched = when {
                                    text.startsWith("#!/usr/bin/env bash") ->
                                        "#!/system/bin/sh" + text.removePrefix("#!/usr/bin/env bash")
                                    text.startsWith("#!/usr/bin/env sh") ->
                                        "#!/system/bin/sh" + text.removePrefix("#!/usr/bin/env sh")
                                    text.startsWith("#!/bin/bash") ->
                                        "#!/system/bin/sh" + text.removePrefix("#!/bin/bash")
                                    text.startsWith("#!/bin/sh") ->
                                        "#!/system/bin/sh" + text.removePrefix("#!/bin/sh")
                                    else -> text
                                }
                                if (patched != text) {
                                    script.writeText(patched)
                                }
                                script.toFile().setExecutable(true, false)
                            }
                    }
                }
        }
    }

    /** Tool version folders (packages/esp32/tools/<name>/<version>) that contain bin/[gccBinary]. */
    private fun findToolDirs(gccBinary: String): List<Path> {
        val toolsRoot = toolchainPaths.dataDir.resolve("packages/esp32/tools")
        if (!toolsRoot.exists() || !toolsRoot.isDirectory()) return emptyList()
        return toolsRoot.listDirectoryEntries()
            .filter { it.isDirectory() }
            .flatMap { toolDir ->
                toolDir.listDirectoryEntries()
                    .filter { it.isDirectory() && it.resolve("bin/$gccBinary").exists() }
            }
    }

    private fun usesDesktopPythonOrEsptool(value: String): Boolean =
        value.contains("esptool_py") ||
            value.contains("gen_esp32part") ||
            value.contains("esptool") ||
            value.contains("python3")

    private fun rewriteDesktopShellCommand(value: String): String {
        var out = value
        out = out.replace("/usr/bin/env bash", "/system/bin/sh")
        out = out.replace("/usr/bin/env sh", "/system/bin/sh")
        out = out.replace("/usr/bin/env ", "")
        if (out.startsWith("/bin/bash ")) {
            out = "/system/bin/sh " + out.removePrefix("/bin/bash ")
        } else if (out.startsWith("bash ")) {
            out = "/system/bin/sh " + out.removePrefix("bash ")
        } else if (out.startsWith("/bin/sh ")) {
            out = "/system/bin/sh " + out.removePrefix("/bin/sh ")
        }
        return out
    }

    private suspend fun generateAndroidPostBuildArtifacts(
        sketch: SketchProject,
        board: BoardProfile,
        buildOutDir: Path,
        log: suspend (String) -> Unit
    ) {
        val flashSize = "${sketch.boardConfig.flashSize.fqbnValue}B"
        val flashFreq = flashFreqFor(board.id)
        val appElf = buildOutDir.resolve("${sketch.name}.ino.elf")
        val appBin = buildOutDir.resolve("${sketch.name}.ino.bin")
        if (!appBin.exists() && appElf.exists()) {
            log("Packaging ${sketch.name}.ino.bin from ELF (${board.id}, $flashSize)...")
            Esp32Elf2Image.convert(
                elfPath = appElf,
                outputBinPath = appBin,
                chipName = board.id,
                flashMode = "dio",
                flashFreq = flashFreq,
                flashSize = flashSize
            )
        }

        val partBin = buildOutDir.resolve("${sketch.name}.ino.partitions.bin")
        if (!partBin.exists()) {
            val csv = findPartitionCsv(sketch, buildOutDir)
            if (csv != null && csv.exists()) {
                log("Generating ${sketch.name}.ino.partitions.bin from ${csv.fileName}...")
                Esp32PartitionTableGenerator.generate(csv, partBin)
            }
        }

        val bootBin = buildOutDir.resolve("${sketch.name}.ino.bootloader.bin")
        if (!bootBin.exists()) {
            val prebuiltBootBin = findCoreFile(board.id, "bootloader_dio_$flashFreq.bin")
                ?: findCoreFile(board.id, "bootloader_qio_$flashFreq.bin")
            if (prebuiltBootBin != null && prebuiltBootBin.exists()) {
                Files.copy(prebuiltBootBin, bootBin, StandardCopyOption.REPLACE_EXISTING)
            } else {
                val bootElf = findCoreFile(board.id, "bootloader_dio_$flashFreq.elf")
                    ?: findCoreFile(board.id, "bootloader_qio_$flashFreq.elf")
                if (bootElf != null && bootElf.exists()) {
                    log("Packaging ${sketch.name}.ino.bootloader.bin from ${bootElf.fileName}...")
                    Esp32Elf2Image.convert(
                        elfPath = bootElf,
                        outputBinPath = bootBin,
                        chipName = board.id,
                        flashMode = "dio",
                        flashFreq = flashFreq,
                        flashSize = flashSize
                    )
                }
            }
        }
    }

    /** Default flash clock used by the arduino-esp32 bootloaders: H2 runs at 48 MHz, C2 at 60 MHz. */
    private fun flashFreqFor(chipId: String): String = when (chipId.lowercase()) {
        "esp32h2" -> "48m"
        "esp32c2" -> "60m"
        else -> "80m"
    }

    private fun findPartitionCsv(sketch: SketchProject, buildOutDir: Path): Path? {
        val sketchCsv = sketch.directory.resolve("partitions.csv")
        if (sketchCsv.exists()) return sketchCsv
        val buildCsv = buildOutDir.resolve("partitions.csv")
        if (buildCsv.exists()) return buildCsv

        val scheme = sketch.boardConfig.partitionScheme.fqbnValue
        val espHardwareRoot = toolchainPaths.dataDir.resolve("packages/esp32/hardware/esp32")
        if (espHardwareRoot.exists() && espHardwareRoot.isDirectory()) {
            espHardwareRoot.listDirectoryEntries()
                .filter { it.isDirectory() }
                .forEach { coreVerDir ->
                    val candidate = coreVerDir.resolve("tools/partitions/$scheme.csv")
                    if (candidate.exists()) return candidate
                    val fallback = coreVerDir.resolve("tools/partitions/default.csv")
                    if (fallback.exists()) return fallback
                }
        }
        return null
    }

    /**
     * Looks for [fileName] inside a folder named exactly [chipId] (e.g. esp32s3/bin/...), first in the
     * esp32-arduino-libs tool (where 3.x keeps bootloader_*.elf) and then in the core itself.
     * Matching a whole path segment matters: a plain substring test for "/esp32/" matches every file
     * below packages/esp32/ and could return another chip's bootloader.
     */
    private fun findCoreFile(chipId: String, fileName: String): Path? {
        val roots = listOf(
            toolchainPaths.dataDir.resolve("packages/esp32/tools/esp32-arduino-libs"),
            toolchainPaths.dataDir.resolve("packages/esp32/hardware/esp32")
        )
        for (root in roots) {
            if (!root.exists()) continue
            val hit: Path? = Files.walk(root).use { stream ->
                stream.filter { path ->
                    path.isRegularFile() &&
                        path.fileName.toString() == fileName &&
                        root.relativize(path).any { it.toString() == chipId }
                }.findFirst().orElse(null)
            }
            if (hit != null) return hit
        }
        return null
    }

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
        private val ANSI_REGEX = Regex("""\u001B\[[0-9;]*[A-Za-z]""")
        const val PARTITIONS_OFFSET: Long = 0x8000L
        const val BOOT_APP0_OFFSET: Long = 0xE000L
        const val APP_OFFSET: Long = 0x10000L
    }
}
