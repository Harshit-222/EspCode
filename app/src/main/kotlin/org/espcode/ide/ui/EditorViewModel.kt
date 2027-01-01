package org.espcode.ide.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.espcode.core.compiler.BuildEngine
import org.espcode.core.compiler.BuildEvent
import org.espcode.core.compiler.CompiledFirmware
import org.espcode.core.flasher.FirmwareUploader
import org.espcode.core.flasher.FlashProgress
import org.espcode.core.flasher.UsbDeviceDescriptor
import org.espcode.core.flasher.UsbPortManager
import org.espcode.core.project.BoardCatalog
import org.espcode.core.project.BoardProfile
import org.espcode.core.project.SketchProject
import org.espcode.core.project.SketchRepository
import org.espcode.core.project.SketchTemplate
import org.espcode.core.serial.LineEnding
import org.espcode.core.serial.SerialMonitorService
import org.espcode.core.toolchain.ToolchainManager

enum class BottomPaneTab {
    OUTPUT,
    SERIAL
}

data class EditorUiState(
    val sketches: List<SketchProject> = emptyList(),
    val activeSketch: SketchProject? = null,
    val activeFileName: String? = null,
    val codeContent: String = "",
    val isDirty: Boolean = false,
    val boards: List<BoardProfile> = emptyList(),
    val selectedBoard: BoardProfile? = null,
    val connectedDevices: List<UsbDeviceDescriptor> = emptyList(),
    val hostAbi: String = "",
    val toolchainReady: Boolean = false,
    val isBusy: Boolean = false,
    val statusBanner: String = "Ready",
    val flashProgress: FlashProgress? = null,
    val lastFirmware: CompiledFirmware? = null,
    val activeBottomTab: BottomPaneTab = BottomPaneTab.OUTPUT,
    val consoleOutput: List<String> = listOf("EspCode v0.1.0 ready."),
    val serialLines: List<String> = emptyList(),
    val serialConnected: Boolean = false,
    val serialBaudRate: Int = 115200,
    val errorMessage: String? = null
)

class EditorViewModel(
    private val sketchRepository: SketchRepository,
    private val boardCatalog: BoardCatalog,
    private val toolchainManager: ToolchainManager,
    private val buildEngine: BuildEngine,
    private val usbPortManager: UsbPortManager,
    private val firmwareUploader: FirmwareUploader,
    private val serialMonitorService: SerialMonitorService
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var activeJob: Job? = null

    private val _uiState = MutableStateFlow(
        EditorUiState(
            boards = boardCatalog.all(),
            hostAbi = toolchainManager.hostAbi.androidAbiName,
            toolchainReady = toolchainManager.paths().isCoreReady()
        )
    )
    val uiState: StateFlow<EditorUiState> = _uiState.asStateFlow()

    init {
        loadOrCreateInitialSketch()
        refreshUsbDevices()
        scope.launch {
            serialMonitorService.lines.collect { lines ->
                _uiState.update { it.copy(serialLines = lines) }
            }
        }
        scope.launch {
            serialMonitorService.connected.collect { connected ->
                _uiState.update { it.copy(serialConnected = connected) }
            }
        }
    }

    private fun loadOrCreateInitialSketch() {
        val existing = sketchRepository.listSketches()
        val initial = if (existing.isEmpty()) {
            sketchRepository.createSketch(
                name = "Blink",
                template = SketchTemplate.BLINK,
                boardId = boardCatalog.defaultBoard().id
            )
        } else {
            existing.first()
        }
        openSketch(initial.name)
    }

    fun refreshUsbDevices() {
        val devices = runCatching { usbPortManager.listDevices() }.getOrDefault(emptyList())
        _uiState.update { it.copy(connectedDevices = devices) }
    }

    fun openSketch(name: String) {
        val sketch = sketchRepository.openSketch(name)
        val content = sketchRepository.readFile(sketch.name, sketch.mainFile.name)
        val board = boardCatalog.findById(sketch.boardId) ?: boardCatalog.defaultBoard()
        _uiState.update {
            it.copy(
                sketches = sketchRepository.listSketches(),
                activeSketch = sketch,
                activeFileName = sketch.mainFile.name,
                codeContent = content,
                isDirty = false,
                selectedBoard = board,
                lastFirmware = null,
                errorMessage = null
            )
        }
    }

    fun selectFile(fileName: String) {
        val sketch = _uiState.value.activeSketch ?: return
        if (_uiState.value.isDirty) saveActiveFile()
        val content = sketchRepository.readFile(sketch.name, fileName)
        _uiState.update {
            it.copy(activeFileName = fileName, codeContent = content, isDirty = false, errorMessage = null)
        }
    }

    fun onCodeChanged(newCode: String) {
        _uiState.update { it.copy(codeContent = newCode, isDirty = true) }
    }

    fun saveActiveFile() {
        val state = _uiState.value
        val sketch = state.activeSketch ?: return
        val fileName = state.activeFileName ?: return
        sketchRepository.writeFile(sketch.name, fileName, state.codeContent)
        _uiState.update {
            it.copy(
                isDirty = false,
                consoleOutput = it.consoleOutput + "Saved ${sketch.name}/$fileName"
            )
        }
    }

    fun selectBoard(boardId: String) {
        val sketch = _uiState.value.activeSketch ?: return
        val updated = sketchRepository.setSelectedBoard(sketch.name, boardId)
        val board = boardCatalog.findById(boardId) ?: boardCatalog.defaultBoard()
        _uiState.update {
            it.copy(
                activeSketch = updated,
                selectedBoard = board,
                lastFirmware = null,
                consoleOutput = it.consoleOutput + "Selected board: ${board.displayName} (${board.fqbn})"
            )
        }
    }

    fun selectBottomTab(tab: BottomPaneTab) {
        _uiState.update { it.copy(activeBottomTab = tab) }
    }

    fun createNewSketch(name: String, template: SketchTemplate = SketchTemplate.BLINK) {
        runCatching {
            val boardId = _uiState.value.selectedBoard?.id ?: boardCatalog.defaultBoard().id
            sketchRepository.createSketch(name = name, template = template, boardId = boardId)
        }.onSuccess { created ->
            openSketch(created.name)
            appendConsole("Created sketch '${created.name}'")
        }.onFailure { err ->
            _uiState.update { it.copy(errorMessage = err.message ?: "Failed to create sketch") }
        }
    }

    fun addSourceFile(fileName: String) {
        val sketch = _uiState.value.activeSketch ?: return
        runCatching { sketchRepository.addFile(sketch.name, fileName) }
            .onSuccess {
                val reloaded = sketchRepository.openSketch(sketch.name)
                _uiState.update { it.copy(activeSketch = reloaded, errorMessage = null) }
                selectFile(fileName)
            }
            .onFailure { err ->
                _uiState.update { it.copy(errorMessage = err.message ?: "Failed to add file") }
            }
    }

    fun compileActiveSketch(flashAfterCompile: Boolean = false) {
        val sketch = _uiState.value.activeSketch ?: return
        val board = _uiState.value.selectedBoard ?: return
        saveActiveFile()
        activeJob?.cancel()
        _uiState.update {
            it.copy(
                isBusy = true,
                statusBanner = "Compiling ${sketch.name}...",
                activeBottomTab = BottomPaneTab.OUTPUT,
                errorMessage = null
            )
        }
        activeJob = scope.launch {
            var compiled: CompiledFirmware? = null
            buildEngine.compile(sketch, board).collect { event ->
                when (event) {
                    is BuildEvent.LogLine -> appendConsole(event.text)
                    is BuildEvent.Diagnostic -> appendConsole("[${event.diagnostic.severity}] ${event.diagnostic.file}:${event.diagnostic.line}: ${event.diagnostic.message}")
                    is BuildEvent.Succeeded -> {
                        compiled = event.firmware
                        appendConsole("Build succeeded (${event.firmware.images.size} flash images).")
                        _uiState.update {
                            it.copy(
                                isBusy = false,
                                statusBanner = "Build succeeded",
                                lastFirmware = event.firmware
                            )
                        }
                    }
                    is BuildEvent.Failed -> {
                        appendConsole("BUILD FAILED: ${event.summary}")
                        _uiState.update {
                            it.copy(
                                isBusy = false,
                                statusBanner = "Build failed",
                                errorMessage = event.summary
                            )
                        }
                    }
                }
            }
            val fw = compiled
            if (flashAfterCompile && fw != null) {
                flashCompiledFirmware(fw, board)
            }
        }
    }

    fun flashLastOrCompileAndFlash() {
        val board = _uiState.value.selectedBoard ?: return
        val fw = _uiState.value.lastFirmware
        if (fw != null && !_uiState.value.isDirty) {
            activeJob?.cancel()
            activeJob = scope.launch { flashCompiledFirmware(fw, board) }
        } else {
            compileActiveSketch(flashAfterCompile = true)
        }
    }

    private suspend fun flashCompiledFirmware(firmware: CompiledFirmware, board: BoardProfile) {
        val wasMonitoring = _uiState.value.serialConnected
        if (wasMonitoring) {
            serialMonitorService.stop()
            appendConsole("Paused Serial Monitor for USB OTG flashing.")
        }
        _uiState.update {
            it.copy(
                isBusy = true,
                statusBanner = "Flashing ${board.displayName}...",
                activeBottomTab = BottomPaneTab.OUTPUT,
                errorMessage = null
            )
        }
        runCatching {
            firmwareUploader.flash(firmware.images, board.chipFamily, board.defaultUploadBaud)
                .collect { progress ->
                    _uiState.update {
                        it.copy(
                            flashProgress = progress,
                            statusBanner = progress.message
                        )
                    }
                    if (progress.message.isNotBlank()) {
                        appendConsole("[FLASH] ${progress.message}")
                    }
                }
        }.onSuccess {
            _uiState.update { it.copy(isBusy = false, statusBanner = "Flash complete") }
            if (wasMonitoring) toggleSerialMonitor()
        }.onFailure { err ->
            appendConsole("FLASH FAILED: ${err.message}")
            _uiState.update {
                it.copy(
                    isBusy = false,
                    flashProgress = null,
                    statusBanner = "Flash failed",
                    errorMessage = err.message ?: "USB OTG flash failed"
                )
            }
        }
    }

    fun installToolchainForSelectedBoard(manifestUrl: String = ToolchainManager.DEFAULT_MANIFEST_URL) {
        val board = _uiState.value.selectedBoard ?: return
        activeJob?.cancel()
        _uiState.update {
            it.copy(
                isBusy = true,
                statusBanner = "Downloading ${board.architecture.name} toolchain...",
                activeBottomTab = BottomPaneTab.OUTPUT,
                errorMessage = null
            )
        }
        activeJob = scope.launch(Dispatchers.IO) {
            runCatching {
                val manifest = toolchainManager.fetchManifest(manifestUrl)
                val artifacts = toolchainManager.resolveArtifactsFor(manifest, board.architecture)
                for (artifact in artifacts) {
                    if (toolchainManager.isInstalled(artifact.id)) {
                        appendConsole("Already installed: ${artifact.id}")
                        continue
                    }
                    toolchainManager.installArtifact(artifact).collect { progress ->
                        _uiState.update {
                            it.copy(statusBanner = "${progress.stage.name}: ${progress.artifactId}")
                        }
                    }
                    appendConsole("Installed ${artifact.id} (${artifact.version})")
                }
            }.onSuccess {
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        toolchainReady = toolchainManager.paths().isCoreReady(),
                        statusBanner = "Toolchain ready (${board.architecture.name})"
                    )
                }
            }.onFailure { err ->
                appendConsole("TOOLCHAIN ERROR: ${err.message}")
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        statusBanner = "Toolchain install failed",
                        errorMessage = err.message ?: "Failed to install toolchain"
                    )
                }
            }
        }
    }

    fun toggleSerialMonitor() {
        if (_uiState.value.serialConnected) {
            serialMonitorService.stop()
            appendConsole("Serial Monitor disconnected.")
            return
        }
        scope.launch {
            runCatching {
                serialMonitorService.start(scope, _uiState.value.serialBaudRate)
            }.onSuccess {
                _uiState.update { it.copy(activeBottomTab = BottomPaneTab.SERIAL, errorMessage = null) }
            }.onFailure { err ->
                _uiState.update { it.copy(errorMessage = err.message ?: "Failed to open USB serial port") }
            }
        }
    }

    fun sendSerialLine(text: String, lineEnding: LineEnding = LineEnding.NL) {
        runCatching { serialMonitorService.sendLine(text, lineEnding) }
            .onFailure { err -> _uiState.update { it.copy(errorMessage = err.message) } }
    }

    fun resetConnectedBoard() {
        scope.launch {
            runCatching { serialMonitorService.resetBoard() }
                .onFailure { err -> _uiState.update { it.copy(errorMessage = err.message) } }
        }
    }

    fun clearSerial() = serialMonitorService.clear()

    fun appendConsole(line: String) {
        _uiState.update { it.copy(consoleOutput = (it.consoleOutput + line).takeLast(500)) }
    }

    fun dispose() {
        serialMonitorService.stop()
        scope.cancel()
    }
}
