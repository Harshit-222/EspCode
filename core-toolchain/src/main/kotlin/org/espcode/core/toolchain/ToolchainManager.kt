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
import java.nio.file.LinkOption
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

    /**
     * Downloads, verifies and unpacks [artifact]. With [chip] set, the SDK library pack is unpacked
     * only for that chip (other chips already on disk are left alone), which saves most of its size.
     */
    fun installArtifact(artifact: ToolchainArtifact, chip: String? = null): Flow<InstallProgress> = flow {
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
            val onlyChip = chip.takeIf { artifact.component == ToolchainComponent.ESP32_ARDUINO_LIBS }
            extractZipSafely(downloadFile, p.abiRoot, onlyChip)
            if (onlyChip != null && !p.hasChipLibs(onlyChip)) {
                throw ToolchainInstallException(
                    "The SDK library pack ${artifact.version} has no libraries for $onlyChip; " +
                        "this chip needs a newer toolchain release."
                )
            }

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

    private fun extractZipSafely(zipFile: Path, targetRoot: Path, onlyChip: String?) {
        val normalizedRoot = targetRoot.toAbsolutePath().normalize()
        ZipInputStream(Files.newInputStream(zipFile)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                val outPath = normalizedRoot.resolve(entry.name).normalize()
                if (!outPath.startsWith(normalizedRoot)) {
                    throw ToolchainInstallException("Zip entry escapes target directory: ${entry.name}")
                }
                if (onlyChip != null && isOtherChipEntry(normalizedRoot.relativize(outPath), onlyChip)) {
                    continue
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

    private fun isOtherChipEntry(relative: Path, keep: String): Boolean {
        // arduino-data/packages/esp32/tools/esp32-arduino-libs/<version>/<chip>/...
        if (relative.nameCount <= LIBS_CHIP_DEPTH || relative.getName(4).toString() != "esp32-arduino-libs") return false
        return isOtherChipDir(relative.getName(LIBS_CHIP_DEPTH).toString(), setOf(keep))
    }

    private fun isOtherChipDir(name: String, keep: Set<String>): Boolean =
        CHIP_DIR.matches(name) && keep.none { name == it || name.startsWith("${it}_") }

    /** Bytes used by each part of the installation, largest first. */
    fun storageUsage(): List<Pair<String, Long>> {
        val p = paths()
        val tools = p.dataDir.resolve("packages/esp32/tools")
        val parts = mutableListOf<Pair<String, Path>>()
        p.libsRoot.toFile().listFiles().orEmpty().filter { it.isDirectory }.forEach { version ->
            version.listFiles().orEmpty().filter { CHIP_DIR.matches(it.name) }.forEach {
                parts += "SDK libraries: ${it.name}" to it.toPath()
            }
        }
        tools.toFile().listFiles().orEmpty()
            .filter { it.isDirectory && it.name != "esp32-arduino-libs" }
            .forEach { parts += "Compiler: ${it.name}" to it.toPath() }
        parts += "Arduino core" to p.dataDir.resolve("packages/esp32/hardware")
        parts += "Your libraries" to p.userDir
        parts += "Build cache" to p.tmpDir
        parts += "Downloads" to p.downloadsDir
        return parts.map { (label, path) -> label to sizeOf(path) }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
    }

    /** Deletes temporary build and download files. Returns the bytes freed. */
    fun clearBuildCache(extraDirs: List<Path> = emptyList()): Long {
        val p = paths()
        return (listOf(p.tmpDir, p.downloadsDir) + extraDirs).sumOf { deleteTree(it) }
            .also { p.tmpDir.createDirectories() }
    }

    /**
     * Removes SDK libraries of chips not in [keepChips], and compilers for architectures not in
     * [keepArchitectures]. They are downloaded again if needed later. Returns the bytes freed.
     */
    fun removeUnused(keepChips: Set<String>, keepArchitectures: Set<ChipArchitecture>): Long {
        require(keepChips.isNotEmpty() && keepArchitectures.isNotEmpty()) { "Nothing selected to keep." }
        val p = paths()
        var freed = 0L
        p.libsRoot.toFile().listFiles().orEmpty().filter { it.isDirectory }.forEach { version ->
            version.listFiles().orEmpty()
                .filter { it.isDirectory && isOtherChipDir(it.name, keepChips) }
                .forEach { freed += deleteTree(it.toPath()) }
        }
        val unused = mapOf(
            ChipArchitecture.XTENSA to (ToolchainComponent.XTENSA_ESP_ELF to "xtensa-esp-elf"),
            ChipArchitecture.RISCV32 to (ToolchainComponent.RISCV32_ESP_ELF to "riscv32-esp-elf")
        ).filterKeys { it !in keepArchitectures }.values
        for ((component, prefix) in unused) {
            p.dataDir.resolve("packages/esp32/tools").toFile().listFiles().orEmpty()
                .filter { tool -> tool.listFiles().orEmpty().any { it.resolve("bin/$prefix-gcc").exists() } }
                .forEach { freed += deleteTree(it.toPath()) }
            Files.deleteIfExists(p.componentMarker(component))
            p.abiRoot.resolve("installed").toFile().listFiles().orEmpty()
                .filter { it.name.startsWith("espcode-$prefix-") }
                .forEach { it.delete() }
        }
        return freed
    }

    // Files.walk does not follow symbolic links, so nothing outside [root] is counted or deleted.
    private fun sizeOf(root: Path): Long {
        if (!Files.exists(root)) return 0L
        return Files.walk(root).use { stream ->
            var total = 0L
            stream.forEach { if (Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS)) total += Files.size(it) }
            total
        }
    }

    private fun deleteTree(root: Path): Long {
        if (!Files.exists(root)) return 0L
        val size = sizeOf(root)
        Files.walk(root).use { stream ->
            stream.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
        }
        return size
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

        private const val LIBS_CHIP_DEPTH = 6
        private val CHIP_DIR = Regex("""esp32([a-z]\d+)?(_[a-z0-9]+)?""")

        private val SKIP_TOP_LEVEL_DIRS = setOf("downloads", "user", "tmp")

        /**
         * Manifest of a specific toolchain release. Pinned on purpose:
         * "releases/latest" breaks as soon as the newest GitHub release is an app release without a manifest.
         */
        fun manifestUrlForTag(tag: String, repo: String = RELEASE_REPO): String =
            "https://github.com/$repo/releases/download/$tag/manifest.json"
    }
}
