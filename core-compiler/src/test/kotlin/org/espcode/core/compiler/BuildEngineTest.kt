package org.espcode.core.compiler

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.espcode.core.project.BoardCatalog
import org.espcode.core.project.SketchRepository
import org.espcode.core.toolchain.HostAbi
import org.espcode.core.toolchain.ToolchainManager
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.readText
import kotlin.io.path.writeText

class BuildEngineTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun diagnosticParserExtractsFileLineColumnSeverityAndMessage() {
        val diag = DiagnosticParser.parseLine("/sketches/Blink/Blink.ino:12:9: error: 'LED' was not declared in this scope")!!
        assertEquals("/sketches/Blink/Blink.ino", diag.file)
        assertEquals(12, diag.line)
        assertEquals(9, diag.column)
        assertEquals(DiagnosticSeverity.ERROR, diag.severity)
        assertEquals("'LED' was not declared in this scope", diag.message)
    }

    @Test
    fun compileProducesOrderedFlashImagesWithBoardSpecificBootloaderOffset() = runBlocking {
        val tcManager = ToolchainManager(tempDir.resolve("toolchains"), HostAbi.ARM64_V8A)
        val paths = tcManager.paths()
        paths.binDir.createDirectories()
        paths.dataDir.resolve("tools/partitions").createDirectories()
        paths.dataDir.resolve("tools/partitions/boot_app0.bin").writeText("boot0")

        // Fake executable arduino-cli that writes expected output .bin files
        val fakeCli = paths.arduinoCliBinary
        fakeCli.writeText(
            """
            #!/bin/sh
            OUT_DIR=""
            while [ "$#" -gt 0 ]; do
              if [ "$1" = "--output-dir" ]; then
                OUT_DIR="$2"
                shift 2
              else
                shift
              fi
            done
            echo "Sketch uses 240000 bytes (18%) of program storage space."
            printf "boot" > "${'$'}OUT_DIR/Blink.ino.bootloader.bin"
            printf "part" > "${'$'}OUT_DIR/Blink.ino.partitions.bin"
            printf "app"  > "${'$'}OUT_DIR/Blink.ino.bin"
            exit 0
            """.trimIndent() + "\n"
        )
        fakeCli.toFile().setExecutable(true)

        val repo = SketchRepository(tempDir.resolve("sketches"))
        val sketch = repo.createSketch("Blink", boardId = "esp32c5")
        val board = BoardCatalog.ESP32_C5_DEV

        val events = BuildEngine(paths).compile(sketch, board).toList()
        val succeeded = events.filterIsInstance<BuildEvent.Succeeded>().single()
        assertEquals(
            listOf(
                "bootloader" to 0x2000L,
                "partitions" to 0x8000L,
                "boot_app0" to 0xE000L,
                "app" to 0x10000L
            ),
            succeeded.firmware.images.map { it.name to it.offset }
        )
    }

    @Test
    fun compileStreamsGccDiagnosticsAndReturnsFailedOnNonZeroExit() = runBlocking {
        val tcManager = ToolchainManager(tempDir.resolve("toolchains"), HostAbi.ARM64_V8A)
        val paths = tcManager.paths()
        paths.binDir.createDirectories()

        val fakeCli = paths.arduinoCliBinary
        fakeCli.writeText(
            """
            #!/bin/sh
            echo "Blink.ino:7:3: error: expected ';' before '}' token" >&2
            exit 1
            """.trimIndent() + "\n"
        )
        fakeCli.toFile().setExecutable(true)

        val repo = SketchRepository(tempDir.resolve("sketches"))
        val sketch = repo.createSketch("Blink")
        val events = BuildEngine(paths).compile(sketch, BoardCatalog.ESP32_DEV).toList()

        val failed = events.filterIsInstance<BuildEvent.Failed>().single()
        assertEquals(1, failed.exitCode)
        assertEquals(1, failed.diagnostics.size)
        assertEquals(7, failed.diagnostics.single().line)
        assertTrue(failed.diagnostics.single().message.contains("expected ';'"))
    }

    @Test
    fun prepareAndroidEnvironmentRewritesAllUsrBinEnvHooksAndPatchesScripts() {
        val tcManager = ToolchainManager(tempDir.resolve("toolchains"), HostAbi.ARM64_V8A)
        val paths = tcManager.paths()
        val coreDir = paths.dataDir.resolve("packages/esp32/hardware/esp32/3.2.0").apply { createDirectories() }
        val toolsDir = coreDir.resolve("tools").apply { createDirectories() }
        val xtensaDir = paths.dataDir.resolve("packages/esp32/tools/esp-x32/2411").apply { createDirectories() }
        xtensaDir.resolve("bin").createDirectories()
        xtensaDir.resolve("bin/xtensa-esp-elf-gcc").writeText("fake gcc")

        coreDir.resolve("platform.txt").writeText(
            """
            # Sample arduino-esp32 3.2.0 hooks
            recipe.hooks.prebuild.1.pattern=/usr/bin/env bash -c "[ ! -f partitions.csv ] || cp partitions.csv out/"
            recipe.hooks.prebuild.1.pattern.windows=cmd /c copy partitions.csv out\
            recipe.hooks.objcopy.postobjcopy.4.pattern=/usr/bin/env bash -c "echo done"
            tools.configure_link_libs.cmd=/usr/bin/env bash "{runtime.platform.path}/tools/configure_link_libs.sh"
            """.trimIndent() + "\n"
        )
        val script = toolsDir.resolve("configure_link_libs.sh")
        script.writeText("#!/usr/bin/env bash\necho ok\n")

        BuildEngine(paths).prepareAndroidArduinoEnvironment()

        val localTxt = coreDir.resolve("platform.local.txt").readText()
        assertTrue(localTxt.contains("recipe.hooks.prebuild.1.pattern=/system/bin/sh -c"))
        assertTrue(localTxt.contains("recipe.hooks.objcopy.postobjcopy.4.pattern=/system/bin/sh -c"))
        assertTrue(localTxt.contains("tools.configure_link_libs.cmd=/system/bin/sh"))
        assertTrue(localTxt.contains("tools.xtensa-esp-elf-gcc.path=${xtensaDir.toAbsolutePath()}"))
        assertTrue(localTxt.contains("tools.esp-x32.path=${xtensaDir.toAbsolutePath()}"))
        assertFalse(localTxt.contains(".windows="))
        assertFalse(localTxt.contains("/usr/bin/env"))
        assertTrue(script.readText().startsWith("#!/system/bin/sh\n"))
    }

    @Test
    fun bootloaderIsTakenFromTheExactChipFolderOfTheSdkLibsTool() = runBlocking {
        val tcManager = ToolchainManager(tempDir.resolve("toolchains"), HostAbi.ARM64_V8A)
        val paths = tcManager.paths()
        paths.binDir.createDirectories()

        // esp32-arduino-libs layout: <version>/<chip>/bin/bootloader_*.bin (all chips side by side)
        val libsRoot = paths.dataDir.resolve("packages/esp32/tools/esp32-arduino-libs/3.2.0-test")
        for ((chip, marker) in listOf("esp32c3" to "bad-c3", "esp32s3" to "bad-s3", "esp32" to "good")) {
            val bin = libsRoot.resolve("$chip/bin").apply { createDirectories() }
            bin.resolve("bootloader_dio_80m.bin").writeText(marker)
        }

        // Fake arduino-cli: produces app + partitions but NO bootloader, like the stubbed esptool hooks.
        val fakeCli = paths.arduinoCliBinary
        fakeCli.writeText(
            """
            #!/bin/sh
            OUT_DIR=""
            while [ "$#" -gt 0 ]; do
              if [ "$1" = "--output-dir" ]; then
                OUT_DIR="$2"
                shift 2
              else
                shift
              fi
            done
            printf "part" > "${'$'}OUT_DIR/Blink.ino.partitions.bin"
            printf "app"  > "${'$'}OUT_DIR/Blink.ino.bin"
            exit 0
            """.trimIndent() + "\n"
        )
        fakeCli.toFile().setExecutable(true)

        val repo = SketchRepository(tempDir.resolve("sketches"))
        val sketch = repo.createSketch("Blink")
        val events = BuildEngine(paths).compile(sketch, BoardCatalog.ESP32_DEV).toList()

        val succeeded = events.filterIsInstance<BuildEvent.Succeeded>().single()
        val bootloader = succeeded.firmware.images.first { it.name == "bootloader" }
        assertEquals(0x1000L, bootloader.offset)
        assertEquals("good", bootloader.file.readText())
    }
}
