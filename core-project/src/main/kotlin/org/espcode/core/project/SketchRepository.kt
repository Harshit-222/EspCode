package org.espcode.core.project

import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteExisting
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.io.path.writeText

class SketchRepository(
    private val workspaceRoot: Path,
    private val boardCatalog: BoardCatalog = BoardCatalog()
) {
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
    }

    init {
        workspaceRoot.createDirectories()
    }

    fun listSketches(): List<SketchProject> {
        if (!workspaceRoot.exists()) return emptyList()
        return workspaceRoot.listDirectoryEntries()
            .filter { it.isDirectory() && isValidSketchDir(it) }
            .sortedBy { it.name.lowercase() }
            .map { loadSketchFromDir(it) }
    }

    fun createSketch(
        name: String,
        template: SketchTemplate = SketchTemplate.BLINK,
        boardId: String = boardCatalog.defaultBoard().id
    ): SketchProject {
        SketchNameValidator.validateSketchName(name)
        require(boardCatalog.findById(boardId) != null) { "Unknown boardId '$boardId'." }

        val dir = resolveInside(workspaceRoot, name)
        require(!dir.exists()) { "Sketch '$name' already exists." }

        dir.createDirectories()
        val mainFilePath = resolveInside(dir, "$name.ino")
        mainFilePath.writeText(template.defaultCode)
        writeMetadata(dir, SketchMetadata(boardId = boardId))
        return loadSketchFromDir(dir)
    }

    fun openSketch(name: String): SketchProject {
        SketchNameValidator.validateSketchName(name)
        val dir = resolveInside(workspaceRoot, name)
        require(dir.exists() && isValidSketchDir(dir)) { "Sketch '$name' does not exist." }
        return loadSketchFromDir(dir)
    }

    fun readFile(sketchName: String, fileName: String): String {
        val filePath = resolveSketchFile(sketchName, fileName)
        require(filePath.exists() && filePath.isRegularFile()) {
            "File '$fileName' not found in sketch '$sketchName'."
        }
        return filePath.readText()
    }

    fun writeFile(sketchName: String, fileName: String, content: String) {
        val filePath = resolveSketchFile(sketchName, fileName)
        require(filePath.exists() && filePath.isRegularFile()) {
            "File '$fileName' not found in sketch '$sketchName'."
        }
        filePath.writeText(content)
    }

    fun addFile(sketchName: String, fileName: String, initialContent: String = ""): SketchFile {
        val filePath = resolveSketchFile(sketchName, fileName)
        require(!filePath.exists()) { "File '$fileName' already exists in sketch '$sketchName'." }
        filePath.writeText(initialContent)
        return SketchFile(
            name = fileName,
            path = filePath,
            isMainSketch = fileName == "$sketchName.ino"
        )
    }

    fun deleteFile(sketchName: String, fileName: String) {
        require(fileName != "$sketchName.ino") {
            "Cannot delete the main sketch file '$fileName'."
        }
        val filePath = resolveSketchFile(sketchName, fileName)
        require(filePath.exists() && filePath.isRegularFile()) {
            "File '$fileName' not found in sketch '$sketchName'."
        }
        filePath.deleteExisting()
    }

    fun deleteSketch(sketchName: String) {
        SketchNameValidator.validateSketchName(sketchName)
        val dir = resolveInside(workspaceRoot, sketchName)
        require(dir.exists() && dir.isDirectory()) { "Sketch '$sketchName' does not exist." }
        Files.walk(dir)
            .sorted(Comparator.reverseOrder())
            .forEach { Files.deleteIfExists(it) }
    }

    fun setSelectedBoard(sketchName: String, boardId: String): SketchProject {
        SketchNameValidator.validateSketchName(sketchName)
        require(boardCatalog.findById(boardId) != null) { "Unknown boardId '$boardId'." }
        val dir = resolveInside(workspaceRoot, sketchName)
        require(dir.exists() && isValidSketchDir(dir)) { "Sketch '$sketchName' does not exist." }
        val existingConfig = readMetadata(dir)?.boardConfig ?: BoardConfigOptions()
        writeMetadata(dir, SketchMetadata(boardId = boardId, boardConfig = existingConfig))
        return loadSketchFromDir(dir)
    }

    fun setBoardConfig(sketchName: String, config: BoardConfigOptions): SketchProject {
        SketchNameValidator.validateSketchName(sketchName)
        val dir = resolveInside(workspaceRoot, sketchName)
        require(dir.exists() && isValidSketchDir(dir)) { "Sketch '$sketchName' does not exist." }
        val existingBoard = readMetadata(dir)?.boardId ?: boardCatalog.defaultBoard().id
        writeMetadata(dir, SketchMetadata(boardId = existingBoard, boardConfig = config))
        return loadSketchFromDir(dir)
    }

    private fun resolveSketchFile(sketchName: String, fileName: String): Path {
        SketchNameValidator.validateSketchName(sketchName)
        SketchNameValidator.validateSourceFileName(fileName)
        val dir = resolveInside(workspaceRoot, sketchName)
        require(dir.exists() && isValidSketchDir(dir)) { "Sketch '$sketchName' does not exist." }
        return resolveInside(dir, fileName)
    }

    private fun isValidSketchDir(dir: Path): Boolean {
        val mainIno = dir.resolve("${dir.name}.ino")
        return mainIno.exists() && mainIno.isRegularFile()
    }

    private fun loadSketchFromDir(dir: Path): SketchProject {
        val sketchName = dir.name
        val mainFileName = "$sketchName.ino"
        val sourceFiles = dir.listDirectoryEntries()
            .filter { it.isRegularFile() && isSupportedSource(it.name) }
            .sortedWith(compareByDescending<Path> { it.name == mainFileName }.thenBy { it.name.lowercase() })
            .map { path ->
                SketchFile(
                    name = path.name,
                    path = path,
                    isMainSketch = path.name == mainFileName
                )
            }

        val mainFile = sourceFiles.first { it.isMainSketch }
        val meta = readMetadata(dir)
        val boardId = meta?.boardId
            ?.takeIf { boardCatalog.findById(it) != null }
            ?: boardCatalog.defaultBoard().id

        return SketchProject(
            name = sketchName,
            directory = dir,
            mainFile = mainFile,
            files = sourceFiles,
            boardId = boardId,
            boardConfig = meta?.boardConfig ?: BoardConfigOptions()
        )
    }

    private fun isSupportedSource(fileName: String): Boolean =
        runCatching { SketchNameValidator.validateSourceFileName(fileName) }.isSuccess

    private fun readMetadata(dir: Path): SketchMetadata? {
        val metaFile = dir.resolve(METADATA_FILE)
        if (!metaFile.exists() || !metaFile.isRegularFile()) return null
        return runCatching { json.decodeFromString(SketchMetadata.serializer(), metaFile.readText()) }.getOrNull()
    }

    private fun writeMetadata(dir: Path, metadata: SketchMetadata) {
        val metaFile = resolveInside(dir, METADATA_FILE)
        metaFile.writeText(json.encodeToString(SketchMetadata.serializer(), metadata))
    }

    private fun resolveInside(parent: Path, child: String): Path {
        val normalizedParent = parent.toAbsolutePath().normalize()
        val resolved = normalizedParent.resolve(child).normalize()
        require(resolved.startsWith(normalizedParent) && resolved != normalizedParent) {
            "Path '$child' escapes directory '$normalizedParent'."
        }
        return resolved
    }

    companion object {
        private const val METADATA_FILE = ".espcode.json"
    }
}
