package org.espcode.core.toolchain

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.json.Json
import org.espcode.core.project.ChipArchitecture
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText

class ToolchainInstallException(message: String, cause: Throwable? = null) : IOException(message, cause)

class ToolchainManager(
    private val toolchainsRoot: Path,
    val hostAbi: HostAbi
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun paths(): ToolchainPaths {
        val abiRoot = toolchainsRoot.resolve(hostAbi.androidAbiName)
        return ToolchainPaths(
            abiRoot = abiRoot,
            arduinoCliBinary = abiRoot.resolve("bin/arduino-cli"),
            binDir = abiRoot.resolve("bin"),
            dataDir = abiRoot.resolve("arduino-data"),
            downloadsDir = abiRoot.resolve("downloads"),
            userDir = abiRoot.resolve("user"),
            tmpDir = abiRoot.resolve("tmp")
        )
    }

    fun parseManifest(rawJson: String): ToolchainManifest =
        json.decodeFromString(ToolchainManifest.serializer(), rawJson)

    fun fetchManifest(manifestUrl: String): ToolchainManifest {
        val conn = (URL(manifestUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            requestMethod = "GET"
        }
        try {
            if (conn.responseCode !in 200..299) {
                throw ToolchainInstallException("Failed to fetch toolchain manifest (HTTP ${conn.responseCode}).")
            }
            return parseManifest(conn.inputStream.bufferedReader().use { it.readText() })
        } finally {
            conn.disconnect()
        }
    }

    fun resolveArtifactsFor(
        manifest: ToolchainManifest,
        architecture: ChipArchitecture
    ): List<ToolchainArtifact> {
        val needed = requiredComponentsFor(architecture)
        return needed.map { comp ->
            manifest.artifacts.firstOrNull {
                it.component == comp && (it.abi == hostAbi.androidAbiName || it.abi == "any")
            } ?: throw ToolchainInstallException(
                "Manifest ${manifest.releaseTag} missing component $comp for ABI ${hostAbi.androidAbiName}."
            )
        }
    }

    fun isInstalled(artifactId: String): Boolean {
        val marker = paths().abiRoot.resolve("installed/$artifactId.sha256")
        return marker.exists()
    }

    /**
     * Records that [artifact]'s component is installed. Also used to migrate installs made before
     * component markers existed (artifact marker present, component marker missing).
     */
    fun recordInstalledComponent(artifact: ToolchainArtifact) {
        val marker = paths().componentMarker(artifact.component)
        marker.parent?.createDirectories()
        marker.writeText(artifact.id)
    }

    fun installArtifact(artifact: ToolchainArtifact): Flow<InstallProgress> = flow {
        val p = paths()
        p.abiRoot.createDirectories()
        p.downloadsDir.createDirectories()
        p.dataDir.createDirectories()
        p.userDir.createDirectories()
        p.tmpDir.createDirectories()

        val downloadFile = p.downloadsDir.resolve("${artifact.id}.zip.part")
        Files.deleteIfExists(downloadFile)

        try {
            // 1. Download
            val conn = (URL(artifact.url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 60_000
            }
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: artifact.sizeBytes
            try {
                if (conn.responseCode !in 200..299) {
                    throw ToolchainInstallException("Download failed for ${artifact.id} (HTTP ${conn.responseCode}).")
                }
                conn.inputStream.use { input ->
                    Files.newOutputStream(downloadFile).use { out ->
                        val buf = ByteArray(16 * 1024)
                        var copied = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            copied += n
                            emit(InstallProgress(artifact.id, InstallStage.DOWNLOADING, copied, total))
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }

            // 2. Verify SHA-256 BEFORE extracting anything
            emit(InstallProgress(artifact.id, InstallStage.VERIFYING_SHA256, total, total))
            val actualSha = computeSha256(downloadFile)
            if (!actualSha.equals(artifact.sha256, ignoreCase = true)) {
                throw ToolchainInstallException(
                    "SHA-256 mismatch for ${artifact.id}: expected ${artifact.sha256}, got $actualSha"
                )
            }

            // 3. Extract zip safely (Zip-Slip protected)
            emit(InstallProgress(artifact.id, InstallStage.EXTRACTING, 0, total))
            extractZipSafely(downloadFile, p.abiRoot)

            // 4. Mark executable binaries under bin/ and toolchains
            emit(InstallProgress(artifact.id, InstallStage.SETTING_PERMISSIONS, total, total))
            markBinariesExecutable(p.abiRoot)

            val markerDir = p.abiRoot.resolve("installed").apply { createDirectories() }
            markerDir.resolve("${artifact.id}.sha256").writeText(actualSha)
            recordInstalledComponent(artifact)

            emit(InstallProgress(artifact.id, InstallStage.COMPLETE, total, total))
        } finally {
            Files.deleteIfExists(downloadFile)
        }
    }.flowOn(Dispatchers.IO)

    private fun computeSha256(file: Path): String {
        val digest = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(file).use { input ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun extractZipSafely(zipFile: Path, targetRoot: Path) {
        val normalizedRoot = targetRoot.toAbsolutePath().normalize()
        ZipInputStream(Files.newInputStream(zipFile)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                val outPath = normalizedRoot.resolve(entry.name).normalize()
                if (!outPath.startsWith(normalizedRoot)) {
                    throw ToolchainInstallException("Zip entry escapes target directory: ${entry.name}")
                }
                if (entry.isDirectory) {
                    outPath.createDirectories()
                } else {
                    outPath.parent?.createDirectories()
                    Files.newOutputStream(outPath).use { out ->
                        zis.copyTo(out)
                    }
                }
                zis.closeEntry()
            }
        }
    }

    /**
     * Marks every file that lives anywhere below a `bin` or `libexec` directory as executable.
     * GCC's real compiler programs (cc1, cc1plus, collect2, lto-wrapper) sit in
     * `libexec/gcc/<target>/<version>/`, so checking only the direct parent folder is not enough.
     */
    private fun markBinariesExecutable(abiRoot: Path) {
        if (!abiRoot.exists()) return
        Files.walk(abiRoot).use { stream ->
            stream.filter { Files.isRegularFile(it) }.forEach { file ->
                val rel = abiRoot.relativize(file)
                val segments = (0 until rel.nameCount).map { rel.getName(it).toString() }
                val top = segments.firstOrNull()
                if (top != null && top in SKIP_TOP_LEVEL_DIRS) return@forEach
                if (segments.dropLast(1).any { it == "bin" || it == "libexec" }) {
                    file.toFile().setExecutable(true, false)
                }
            }
        }
    }

    companion object {
        const val RELEASE_REPO = "Harshit-222/EspCode"

        private val SKIP_TOP_LEVEL_DIRS = setOf("downloads", "user", "tmp")

        /**
         * Manifest of a specific toolchain release. Prefer this over [DEFAULT_MANIFEST_URL]:
         * "latest" breaks as soon as the newest GitHub release is an app release without a manifest.
         */
        fun manifestUrlForTag(tag: String, repo: String = RELEASE_REPO): String =
            "https://github.com/$repo/releases/download/$tag/manifest.json"

        @Deprecated("Points at the newest release of any kind; use manifestUrlForTag(tag).")
        const val DEFAULT_MANIFEST_URL =
            "https://github.com/$RELEASE_REPO/releases/latest/download/manifest.json"
    }
}
