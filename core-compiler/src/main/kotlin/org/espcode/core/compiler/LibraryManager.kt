package org.espcode.core.compiler

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.espcode.core.toolchain.ToolchainPaths
import java.io.IOException

data class ArduinoLibraryInfo(
    val name: String,
    val version: String,
    val author: String = "",
    val sentence: String = "",
    val installed: Boolean = false
)

class LibraryManager(
    private val toolchainPaths: ToolchainPaths
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun listInstalled(): List<ArduinoLibraryInfo> = withContext(Dispatchers.IO) {
        val output = runCli(listOf("lib", "list", "--format", "json"))
        parseInstalledJson(output)
    }

    suspend fun search(query: String): List<ArduinoLibraryInfo> = withContext(Dispatchers.IO) {
        require(query.isNotBlank()) { "Search query must not be blank." }
        val output = runCli(listOf("lib", "search", query.trim(), "--format", "json"))
        parseSearchJson(output)
    }

    suspend fun install(libraryName: String): String = withContext(Dispatchers.IO) {
        require(libraryName.isNotBlank()) { "Library name must not be blank." }
        runCli(listOf("lib", "install", libraryName.trim()))
    }

    suspend fun uninstall(libraryName: String): String = withContext(Dispatchers.IO) {
        require(libraryName.isNotBlank()) { "Library name must not be blank." }
        runCli(listOf("lib", "uninstall", libraryName.trim()))
    }

    internal fun parseInstalledJson(rawJson: String): List<ArduinoLibraryInfo> {
        val root = json.parseToJsonElement(rawJson).jsonObject
        val libs = root["installed_libraries"]?.jsonArray ?: return emptyList()
        return libs.mapNotNull { entry ->
            val lib = entry.jsonObject["library"]?.jsonObject ?: return@mapNotNull null
            ArduinoLibraryInfo(
                name = lib["name"]?.jsonPrimitive?.content ?: return@mapNotNull null,
                version = lib["version"]?.jsonPrimitive?.content.orEmpty(),
                author = lib["author"]?.jsonPrimitive?.content.orEmpty(),
                sentence = lib["sentence"]?.jsonPrimitive?.content.orEmpty(),
                installed = true
            )
        }
    }

    internal fun parseSearchJson(rawJson: String): List<ArduinoLibraryInfo> {
        val root = json.parseToJsonElement(rawJson).jsonObject
        val libs = root["libraries"]?.jsonArray ?: return emptyList()
        return libs.mapNotNull { entry ->
            val obj = entry.jsonObject
            val latest: JsonObject? = obj["latest"]?.jsonObject
            ArduinoLibraryInfo(
                name = obj["name"]?.jsonPrimitive?.content ?: return@mapNotNull null,
                version = latest?.get("version")?.jsonPrimitive?.content.orEmpty(),
                author = latest?.get("author")?.jsonPrimitive?.content.orEmpty(),
                sentence = latest?.get("sentence")?.jsonPrimitive?.content.orEmpty(),
                installed = false
            )
        }
    }

    private fun runCli(args: List<String>): String {
        if (!toolchainPaths.isCoreReady()) {
            throw IOException("Offline toolchain not installed. Install it in Toolchain Manager first.")
        }
        val cmd = listOf(toolchainPaths.arduinoCliBinary.toAbsolutePath().toString()) + args
        val pb = ProcessBuilder(cmd).apply {
            redirectErrorStream(true)
            val env = environment()
            env["ARDUINO_DIRECTORIES_DATA"] = toolchainPaths.dataDir.toAbsolutePath().toString()
            env["ARDUINO_DIRECTORIES_DOWNLOADS"] = toolchainPaths.downloadsDir.toAbsolutePath().toString()
            env["ARDUINO_DIRECTORIES_USER"] = toolchainPaths.userDir.toAbsolutePath().toString()
            env["TMPDIR"] = toolchainPaths.tmpDir.toAbsolutePath().toString()
            env["PATH"] = "${toolchainPaths.binDir.toAbsolutePath()}:${env["PATH"].orEmpty()}"
        }
        val proc = pb.start()
        val output = proc.inputStream.bufferedReader().use { it.readText() }
        val exitCode = proc.waitFor()
        if (exitCode != 0) {
            throw IOException("arduino-cli ${args.joinToString(" ")} failed (exit $exitCode): $output")
        }
        return output
    }
}
