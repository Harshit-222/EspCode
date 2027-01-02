package org.espcode.core.compiler

import org.espcode.core.toolchain.HostAbi
import org.espcode.core.toolchain.ToolchainManager
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class LibraryManagerTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun parsesInstalledAndSearchJsonResponsesFromArduinoCli() {
        val manager = LibraryManager(ToolchainManager(tempDir, HostAbi.ARM64_V8A).paths())

        val installedJson = """
            {
              "installed_libraries": [
                {
                  "library": {
                    "name": "Adafruit NeoPixel",
                    "version": "1.12.3",
                    "author": "Adafruit",
                    "sentence": "Arduino library for controlling single-wire LED pixels"
                  }
                }
              ]
            }
        """.trimIndent()

        val installed = manager.parseInstalledJson(installedJson)
        assertEquals(1, installed.size)
        assertEquals("Adafruit NeoPixel", installed[0].name)
        assertEquals("1.12.3", installed[0].version)
        assertTrue(installed[0].installed)

        val searchJson = """
            {
              "libraries": [
                {
                  "name": "PubSubClient",
                  "latest": {
                    "version": "2.8.0",
                    "author": "Nick O'Leary",
                    "sentence": "A client library for MQTT messaging."
                  }
                }
              ]
            }
        """.trimIndent()

        val results = manager.parseSearchJson(searchJson)
        assertEquals(1, results.size)
        assertEquals("PubSubClient", results[0].name)
        assertEquals("2.8.0", results[0].version)
    }
}
