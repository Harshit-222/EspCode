package org.espcode.core.toolchain

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.espcode.core.project.ChipArchitecture
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ToolchainManagerTest {

    @TempDir
    lateinit var tempDir: Path

    private fun createZipBytes(entries: Map<String, ByteArray>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            for ((name, content) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(content)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    @Test
    fun hostAbiPrefersArm64OverArmv7AndRejectsUnsupportedAbis() {
        assertEquals(HostAbi.ARM64_V8A, HostAbi.selectBest(listOf("armeabi-v7a", "arm64-v8a")))
        assertEquals(HostAbi.ARMEABI_V7A, HostAbi.selectBest(listOf("armeabi-v7a")))
        assertThrows(IllegalStateException::class.java) {
            HostAbi.selectBest(listOf("x86_64"))
        }
    }

    @Test
    fun installArtifactDownloadsVerifiesSha256ExtractsAndSetsExecutablePermission() = runBlocking {
        val zipBytes = createZipBytes(
            mapOf("bin/arduino-cli" to "#!/bin/sh\necho arduino-cli-ok\n".encodeToByteArray())
        )
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/cli.zip") { exchange ->
            exchange.sendResponseHeaders(200, zipBytes.size.toLong())
            exchange.responseBody.use { it.write(zipBytes) }
        }
        server.start()
        try {
            val port = server.address.port
            val manager = ToolchainManager(tempDir, HostAbi.ARM64_V8A)
            val artifact = ToolchainArtifact(
                id = "arduino-cli-arm64",
                component = ToolchainComponent.ARDUINO_CLI_AND_TOOLS,
                abi = "arm64-v8a",
                version = "1.1.1",
                url = "http://127.0.0.1:$port/cli.zip",
                sha256 = sha256(zipBytes),
                sizeBytes = zipBytes.size.toLong()
            )

            val stages = manager.installArtifact(artifact).toList().map { it.stage }
            assertEquals(InstallStage.COMPLETE, stages.last())
            assertTrue(manager.isInstalled("arduino-cli-arm64"))
            assertTrue(manager.paths().isCoreReady())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun installArtifactRejectsCorruptedSha256WithoutExtractingFiles() {
        val zipBytes = createZipBytes(mapOf("bin/arduino-cli" to "fake".encodeToByteArray()))
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/bad.zip") { exchange ->
            exchange.sendResponseHeaders(200, zipBytes.size.toLong())
            exchange.responseBody.use { it.write(zipBytes) }
        }
        server.start()
        try {
            val port = server.address.port
            val manager = ToolchainManager(tempDir, HostAbi.ARMEABI_V7A)
            val artifact = ToolchainArtifact(
                id = "bad-cli",
                component = ToolchainComponent.ARDUINO_CLI_AND_TOOLS,
                abi = "armeabi-v7a",
                version = "1.1.1",
                url = "http://127.0.0.1:$port/bad.zip",
                sha256 = "0".repeat(64),
                sizeBytes = zipBytes.size.toLong()
            )

            val ex = assertThrows(ToolchainInstallException::class.java) {
                runBlocking { manager.installArtifact(artifact).toList() }
            }
            assertTrue(ex.message!!.contains("SHA-256 mismatch"))
            assertFalse(manager.isInstalled("bad-cli"))
            assertFalse(Files.exists(manager.paths().arduinoCliBinary))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun resolveArtifactsSelectsArchitectureSpecificCompilerAndSharedCore() {
        val manager = ToolchainManager(tempDir, HostAbi.ARM64_V8A)
        val manifest = ToolchainManifest(
            schemaVersion = 1,
            releaseTag = "v1.0.0",
            artifacts = listOf(
                ToolchainArtifact("cli-arm64", ToolchainComponent.ARDUINO_CLI_AND_TOOLS, "arm64-v8a", "1.1", "http://x/1", "a", 1),
                ToolchainArtifact("core", ToolchainComponent.ARDUINO_ESP32_CORE, "any", "3.2", "http://x/2", "b", 1),
                ToolchainArtifact("xtensa-arm64", ToolchainComponent.XTENSA_ESP_ELF, "arm64-v8a", "14.2", "http://x/3", "c", 1),
                ToolchainArtifact("riscv-arm64", ToolchainComponent.RISCV32_ESP_ELF, "arm64-v8a", "14.2", "http://x/4", "d", 1)
            )
        )
        assertEquals(
            listOf("cli-arm64", "core", "riscv-arm64"),
            manager.resolveArtifactsFor(manifest, ChipArchitecture.RISCV32).map { it.id }
        )
        assertEquals(
            listOf("cli-arm64", "core", "xtensa-arm64"),
            manager.resolveArtifactsFor(manifest, ChipArchitecture.XTENSA).map { it.id }
        )
    }
}
