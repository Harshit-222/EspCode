package org.espcode.core.project

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class SketchRepositoryTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun createAndListSketchesReturnsSortedProjectsIgnoringNonSketchDirectories() {
        val repo = SketchRepository(tempDir)
        Files.createDirectories(tempDir.resolve("random_folder"))

        repo.createSketch("ZebraBlink", SketchTemplate.BLINK, "esp32c5")
        repo.createSketch("AlphaSerial", SketchTemplate.SERIAL_HELLO, "esp32s3")

        val sketches = repo.listSketches()
        assertEquals(listOf("AlphaSerial", "ZebraBlink"), sketches.map { it.name })
        assertEquals("esp32s3", sketches[0].boardId)
        assertEquals("esp32c5", sketches[1].boardId)
        assertTrue(repo.readFile("AlphaSerial", "AlphaSerial.ino").contains("Hello from EspCode!"))
    }

    @Test
    fun multiFileCrudKeepsMainSketchFirstAndProtectsMainSketchFromDeletion() {
        val repo = SketchRepository(tempDir)
        repo.createSketch("WifiSensor")

        repo.addFile("WifiSensor", "sensor.h", "#pragma once\nint readTemp();\n")
        repo.addFile("WifiSensor", "sensor.cpp", "#include \"sensor.h\"\nint readTemp() { return 25; }\n")

        val project = repo.openSketch("WifiSensor")
        assertEquals(listOf("WifiSensor.ino", "sensor.cpp", "sensor.h"), project.files.map { it.name })
        assertTrue(project.files.first().isMainSketch)
        assertFalse(project.files[1].isMainSketch)

        repo.writeFile("WifiSensor", "sensor.h", "#pragma once\nint readTemp(int pin);\n")
        assertEquals("#pragma once\nint readTemp(int pin);\n", repo.readFile("WifiSensor", "sensor.h"))

        assertThrows(IllegalArgumentException::class.java) {
            repo.deleteFile("WifiSensor", "WifiSensor.ino")
        }

        repo.deleteFile("WifiSensor", "sensor.cpp")
        assertEquals(listOf("WifiSensor.ino", "sensor.h"), repo.openSketch("WifiSensor").files.map { it.name })
    }

    @Test
    fun setSelectedBoardPersistsAcrossRepositoryInstancesAndRejectsUnknownBoard() {
        val repo1 = SketchRepository(tempDir)
        repo1.createSketch("BoardSwitch", boardId = "esp32")
        repo1.setSelectedBoard("BoardSwitch", "esp32c5")

        val repo2 = SketchRepository(tempDir)
        assertEquals("esp32c5", repo2.openSketch("BoardSwitch").boardId)

        assertThrows(IllegalArgumentException::class.java) {
            repo2.setSelectedBoard("BoardSwitch", "nonexistent_board")
        }
    }

    @Test
    fun rejectsSingleRuleInvalidSketchNamesAndPathTraversalFilenames() {
        val repo = SketchRepository(tempDir)
        // Valid control
        repo.createSketch("Valid_Sketch-1")

        // Single-rule invalid sketch names: leading digit, space, traversal
        assertThrows(IllegalArgumentException::class.java) { repo.createSketch("1LeadingDigit") }
        assertThrows(IllegalArgumentException::class.java) { repo.createSketch("Has Space") }
        assertThrows(IllegalArgumentException::class.java) { repo.createSketch("../Escape") }

        // Single-rule invalid source filenames: unsupported extension, slash, parent traversal
        assertThrows(IllegalArgumentException::class.java) { repo.addFile("Valid_Sketch-1", "notes.txt") }
        assertThrows(IllegalArgumentException::class.java) { repo.addFile("Valid_Sketch-1", "sub/a.h") }
        assertThrows(IllegalArgumentException::class.java) { repo.addFile("Valid_Sketch-1", "../escape.h") }

        // Verify nothing leaked outside the sketch folder
        assertFalse(Files.exists(tempDir.resolve("escape.h")))
    }

    @Test
    fun deleteSketchRemovesDirectoryCompletely() {
        val repo = SketchRepository(tempDir)
        val project = repo.createSketch("TempSketch")
        repo.addFile("TempSketch", "helper.h", "// test")

        repo.deleteSketch("TempSketch")
        assertFalse(Files.exists(project.directory))
        assertTrue(repo.listSketches().isEmpty())
    }
}
