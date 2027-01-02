package org.espcode.ide.ui

import org.espcode.ide.BuildConfig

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
import org.espcode.core.compiler.ArduinoLibraryInfo
import org.espcode.core.compiler.BuildEngine
import org.espcode.core.compiler.BuildEvent
import org.espcode.core.compiler.CompiledFirmware
import org.espcode.core.compiler.LibraryManager
import org.espcode.core.flasher.ArduinoOtaUploader
import org.espcode.core.flasher.FirmwareUploader
import org.espcode.core.flasher.FlashProgress
import org.espcode.core.flasher.OtaDeviceDescriptor
import org.espcode.core.flasher.UsbDeviceDescriptor
import org.espcode.core.flasher.UsbPortManager
import org.espcode.core.project.BoardCatalog
import org.espcode.core.project.BoardConfigOptions
import org.espcode.core.project.BoardProfile
import org.espcode.core.project.SketchProject
import org.espcode.core.project.SketchRepository
import org.espcode.core.project.SketchTemplate
import org.espcode.core.project.buildFqbn
import org.espcode.core.serial.LineEnding
import org.espcode.core.serial.SerialMonitorService
import org.espcode.core.toolchain.ToolchainManager
import org.espcode.ide.debug.DebugLogCollector
import org.espcode.ide.ota.OtaDiscoveryService
import org.espcode.ide.work.NoOpWorkGuard
import org.espcode.ide.work.WorkGuard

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
    val boardConfig: BoardConfigOptions = BoardConfigOptions(),
    val connectedDevices: List<UsbDeviceDescriptor> = emptyList(),
    val otaDevices: List<OtaDeviceDescriptor> = emptyList(),
    val installedLibraries: List<ArduinoLibraryInfo> = emptyList(),
    val searchedLibraries: List<ArduinoLibraryInfo> = emptyList(),
    val hostAbi: String = "",
    val toolchainReady: Boolean = false,
    val isBusy: Boolean = false,
    val statusBanner: String = "Ready",
    val flashProgress: FlashProgress? = null,
    val lastFirmware: CompiledFirmware? = null,
    val activeBottomTab: BottomPaneTab = BottomPaneTab.OUTPUT,
    val isBottomPaneExpanded: Boolean = false,
    val consoleOutput: List<String> = listOf("EspCode v${BuildConfig.VERSION_NAME} ready."),
    val serialLines: List<String> = emptyList(),
    val serialConnected: Boolean = false,
    val serialBaudRate: Int = 115200,
    val serialLineEnding: LineEnding = LineEnding.NL,
    val errorMessage: String? = null
)

class EditorViewModel(
    private val sketchRepository: SketchRepository,
    private val boardCatalog: BoardCatalog,
    private val toolchainManager: ToolchainManager,
    private val buildEngine: BuildEngine,
    private val libraryManager: LibraryManager,
    private val usbPortManager: UsbPortManager,
    private val firmwareUploader: FirmwareUploader,
    private val serialMonitorService: SerialMonitorService,
    private val otaDiscoveryService: OtaDiscoveryService,
    private val debugLogCollector: DebugLogCollector,
    private val workGuard: WorkGuard = NoOpWorkGuard
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var activeJob: Job? = null

    /** Ready means the CLI plus everything the given board's chip architecture needs is installed. */
    private fun isToolchainReadyFor(board: BoardProfile?): Boolean {
        val paths = toolchainManager.paths()
        return if (board == null) paths.isCoreReady() else paths.isReadyFor(board.architecture)
    }

    private val _uiState = MutableStateFlow(
        EditorUiState(
            boards = boardCatalog.all(),
            hostAbi = toolchainManager.hostAbi.androidAbiName,
            toolchainReady = toolchainManager.paths().isCoreReady()
        )
    )
    val uiState: StateFlow<EditorUiState> = _uiState.asStateFlow()

    init {
        debugLogCollector.log("APP", "EspCode v${BuildConfig.VERSION_NAME} initialized (ABI=${toolchainManager.hostAbi.androidAbiName})")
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
        scope.launch {
            otaDiscoveryService.devices.collect { devices ->
                _uiState.update { it.copy(otaDevices = devices) }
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
        debugLogCollector.log("USB", "Scanned USB OTG devices: ${devices.size} found")
        _uiState.update { it.copy(connectedDevices = devices) }
    }

    fun startOtaDiscovery() = otaDiscoveryService.startDiscovery()
    fun stopOtaDiscovery() = otaDiscoveryService.stopDiscovery()

    fun openSketch(name: String) {
        val sketch = sketchRepository.openSketch(name)
        val content = sketchRepository.readFile(sketch.name, sketch.mainFile.name)
        val board = boardCatalog.findById(sketch.boardId) ?: boardCatalog.defaultBoard()
        debugLogCollector.log("PROJECT", "Opened sketch '${sketch.name}' (${board.buildFqbn(sketch.boardConfig)})")
        _uiState.update {
            it.copy(
                sketches = sketchRepository.listSketches(),
                activeSketch = sketch,
                activeFileName = sketch.mainFile.name,
                codeContent = content,
                isDirty = false,
                selectedBoard = board,
                boardConfig = sketch.boardConfig,
                toolchainReady = isToolchainReadyFor(board),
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
        appendConsole("Saved ${sketch.name}/$fileName", tag = "PROJECT")
        _uiState.update { it.copy(isDirty = false) }
    }

    fun selectBoard(boardId: String) {
        val sketch = _uiState.value.activeSketch ?: return
        val updated = sketchRepository.setSelectedBoard(sketch.name, boardId)
        val board = boardCatalog.findById(boardId) ?: boardCatalog.defaultBoard()
        appendConsole("Selected board: ${board.displayName} (${board.buildFqbn(updated.boardConfig)})", tag = "BOARD")
        _uiState.update {
            it.copy(
                activeSketch = updated,
                selectedBoard = board,
                boardConfig = updated.boardConfig,
                toolchainReady = isToolchainReadyFor(board),
                lastFirmware = null
            )
        }
    }

    fun updateBoardConfig(config: BoardConfigOptions) {
        val sketch = _uiState.value.activeSketch ?: return
        val board = _uiState.value.selectedBoard ?: return
        val updated = sketchRepository.setBoardConfig(sketch.name, config)
        appendConsole("Updated board config: ${board.buildFqbn(config)}", tag = "BOARD")
        _uiState.update {
            it.copy(
                activeSketch = updated,
                boardConfig = config,
                lastFirmware = null
            )
        }
    }

    fun selectBottomTab(tab: BottomPaneTab) {
        _uiState.update { it.copy(activeBottomTab = tab) }
    }

    fun toggleBottomPaneExpanded() {
        _uiState.update { it.copy(isBottomPaneExpanded = !it.isBottomPaneExpanded) }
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
                logError("PROJECT", err.message ?: "Failed to add file")
            }
    }

    fun compileActiveSketch(
        flashAfterCompile: Boolean = false,
        otaTarget: Triple<String, Int, String?>? = null
    ) {
        val sketch = _uiState.value.activeSketch ?: return
        val board = _uiState.value.selectedBoard ?: return
        if (!isToolchainReadyFor(board)) {
            _uiState.update { it.copy(toolchainReady = false, statusBanner = "Install the ${board.architecture.name} toolchain first") }
            logError("BUILD", "Toolchain for ${board.architecture.name} is not fully installed. Open Toolchains and install it.")
            return
        }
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
        workGuard.begin("Compiling ${sketch.name}…")
        val compileJob = scope.launch {
            var compiled: CompiledFirmware? = null
            buildEngine.compile(sketch, board).collect { event ->
                when (event) {
                    is BuildEvent.LogLine -> appendConsole(event.text, tag = "BUILD")
                    is BuildEvent.Diagnostic -> appendConsole(
                        "[${event.diagnostic.severity}] ${event.diagnostic.file}:${event.diagnostic.line}: ${event.diagnostic.message}",
                        tag = "DIAG"
                    )
                    is BuildEvent.Succeeded -> {
                        compiled = event.firmware
                        appendConsole("Build succeeded (${event.firmware.images.size} flash images).", tag = "BUILD")
                        _uiState.update {
                            it.copy(isBusy = false, statusBanner = "Build succeeded", lastFirmware = event.firmware)
                        }
                    }
                    is BuildEvent.Failed -> {
                        logError("BUILD", "BUILD FAILED: ${event.summary}")
                        _uiState.update { it.copy(isBusy = false, statusBanner = "Build failed") }
                    }
                }
            }
            val fw = compiled
            if (fw != null) {
                if (otaTarget != null) {
                    flashOverOta(fw, board, otaTarget.first, otaTarget.second, otaTarget.third)
                } else if (flashAfterCompile) {
                    flashCompiledFirmware(fw, board, firmwareUploader, isUsb = true)
                }
            }
        }
        compileJob.invokeOnCompletion { workGuard.end() }
        activeJob = compileJob
    }

    fun flashLastOrCompileAndFlash() {
        val board = _uiState.value.selectedBoard ?: return
        val fw = _uiState.value.lastFirmware
        if (fw != null && !_uiState.value.isDirty) {
            activeJob?.cancel()
            activeJob = scope.launch { flashCompiledFirmware(fw, board, firmwareUploader, isUsb = true) }
        } else {
            compileActiveSketch(flashAfterCompile = true)
        }
    }

    fun flashViaOta(host: String, port: Int = 3232, password: String? = null) {
        val board = _uiState.value.selectedBoard ?: return
        val fw = _uiState.value.lastFirmware
        if (fw != null && !_uiState.value.isDirty) {
            activeJob?.cancel()
            activeJob = scope.launch { flashOverOta(fw, board, host, port, password) }
        } else {
            compileActiveSketch(otaTarget = Triple(host, port, password))
        }
    }

    private suspend fun flashOverOta(
        firmware: CompiledFirmware,
        board: BoardProfile,
        host: String,
        port: Int,
        password: String?
    ) {
        val otaUploader = ArduinoOtaUploader(host = host.trim(), port = port, password = password?.ifBlank { null })
        flashCompiledFirmware(firmware, board, otaUploader, isUsb = false)
    }

    private suspend fun flashCompiledFirmware(
        firmware: CompiledFirmware,
        board: BoardProfile,
        uploader: FirmwareUploader,
        isUsb: Boolean
    ) {
        val wasMonitoring = isUsb && _uiState.value.serialConnected
        if (wasMonitoring) {
            serialMonitorService.stop()
            appendConsole("Paused Serial Monitor for USB OTG flashing.", tag = "USB")
        }
        _uiState.update {
            it.copy(
                isBusy = true,
                statusBanner = if (isUsb) "Flashing ${board.displayName} via USB..." else "Flashing ${board.displayName} via Wi-Fi OTA...",
                activeBottomTab = BottomPaneTab.OUTPUT,
                errorMessage = null
            )
        }
        runCatching {
            uploader.flash(firmware.images, board.chipFamily, board.defaultUploadBaud).collect { progress ->
                _uiState.update {
                    it.copy(flashProgress = progress, statusBanner = progress.message)
                }
                if (progress.message.isNotBlank()) {
                    appendConsole("[FLASH] ${progress.message}", tag = if (isUsb) "USB-FLASH" else "OTA-FLASH")
                }
            }
        }.onSuccess {
            _uiState.update { it.copy(isBusy = false, statusBanner = "Flash complete") }
            if (wasMonitoring) toggleSerialMonitor()
        }.onFailure { err ->
            logError(if (isUsb) "USB-FLASH" else "OTA-FLASH", "FLASH FAILED: ${err.message}")
            _uiState.update { it.copy(isBusy = false, flashProgress = null, statusBanner = "Flash failed") }
        }
    }

    fun refreshInstalledLibraries() {
        scope.launch {
            runCatching { libraryManager.listInstalled() }
                .onSuccess { libs ->
                    debugLogCollector.log("LIB", "Loaded ${libs.size} installed libraries")
                    _uiState.update { it.copy(installedLibraries = libs, errorMessage = null) }
                }
                .onFailure { err -> logError("LIB", err.message ?: "Failed to list libraries") }
        }
    }

    fun searchLibraries(query: String) {
        if (query.isBlank()) return
        scope.launch {
            _uiState.update { it.copy(isBusy = true, statusBanner = "Searching libraries...") }
            runCatching { libraryManager.search(query) }
                .onSuccess { libs ->
                    debugLogCollector.log("LIB", "Search '$query' returned ${libs.size} results")
                    _uiState.update { it.copy(isBusy = false, statusBanner = "Ready", searchedLibraries = libs) }
                }
                .onFailure { err ->
                    logError("LIB", err.message ?: "Library search failed")
                    _uiState.update { it.copy(isBusy = false, statusBanner = "Search failed") }
                }
        }
    }

    fun installLibrary(name: String) {
        scope.launch {
            _uiState.update { it.copy(isBusy = true, statusBanner = "Installing $name...") }
            runCatching { libraryManager.install(name) }
                .onSuccess { out ->
                    appendConsole("Installed library $name: ${out.trim()}", tag = "LIB")
                    _uiState.update { it.copy(isBusy = false, statusBanner = "Installed $name") }
                    refreshInstalledLibraries()
                }
                .onFailure { err ->
                    logError("LIB", err.message ?: "Failed to install $name")
                    _uiState.update { it.copy(isBusy = false, statusBanner = "Install failed") }
                }
        }
    }

    fun uninstallLibrary(name: String) {
        scope.launch {
            _uiState.update { it.copy(isBusy = true, statusBanner = "Removing $name...") }
            runCatching { libraryManager.uninstall(name) }
                .onSuccess {
                    appendConsole("Removed library $name", tag = "LIB")
                    _uiState.update { it.copy(isBusy = false, statusBanner = "Removed $name") }
                    refreshInstalledLibraries()
                }
                .onFailure { err ->
                    logError("LIB", err.message ?: "Failed to uninstall $name")
                    _uiState.update { it.copy(isBusy = false, statusBanner = "Uninstall failed") }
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
        workGuard.begin("Installing ${board.architecture.name} toolchain…")
        val installJob = scope.launch(Dispatchers.IO) {
            runCatching {
                debugLogCollector.log("TOOLCHAIN", "Fetching manifest: $manifestUrl")
                val manifest = toolchainManager.fetchManifest(manifestUrl)
                val artifacts = toolchainManager.resolveArtifactsFor(manifest, board.architecture)
                for (artifact in artifacts) {
                    if (toolchainManager.isInstalled(artifact.id)) {
                        toolchainManager.recordInstalledComponent(artifact)
                        appendConsole("Already installed: ${artifact.id}", tag = "TOOLCHAIN")
                        continue
                    }
                    toolchainManager.installArtifact(artifact).collect { progress ->
                        _uiState.update {
                            it.copy(statusBanner = "${progress.stage.name}: ${progress.artifactId}")
                        }
                    }
                    appendConsole("Installed ${artifact.id} (${artifact.version})", tag = "TOOLCHAIN")
                }
            }.onSuccess {
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        toolchainReady = toolchainManager.paths().isReadyFor(board.architecture),
                        statusBanner = "Toolchain ready (${board.architecture.name})"
                    )
                }
            }.onFailure { err ->
                logError("TOOLCHAIN", "TOOLCHAIN ERROR: ${err.message}")
                _uiState.update { it.copy(isBusy = false, statusBanner = "Toolchain install failed") }
            }
        }
        installJob.invokeOnCompletion { workGuard.end() }
        activeJob = installJob
    }

    fun toggleSerialMonitor() {
        if (_uiState.value.serialConnected) {
            serialMonitorService.stop()
            appendConsole("Serial Monitor disconnected.", tag = "SERIAL")
            return
        }
        scope.launch {
            runCatching {
                serialMonitorService.start(scope, _uiState.value.serialBaudRate)
            }.onSuccess {
                debugLogCollector.log("SERIAL", "Connected at ${_uiState.value.serialBaudRate} baud")
                _uiState.update { it.copy(activeBottomTab = BottomPaneTab.SERIAL, errorMessage = null) }
            }.onFailure { err ->
                logError("SERIAL", err.message ?: "Failed to open USB serial port")
            }
        }
    }

    fun setSerialBaudRate(baudRate: Int) {
        val wasConnected = _uiState.value.serialConnected
        _uiState.update { it.copy(serialBaudRate = baudRate) }
        if (wasConnected) {
            serialMonitorService.stop()
            toggleSerialMonitor()
        }
    }

    fun setSerialLineEnding(ending: LineEnding) {
        _uiState.update { it.copy(serialLineEnding = ending) }
    }

    fun sendSerialLine(text: String, lineEnding: LineEnding = _uiState.value.serialLineEnding) {
        runCatching {
            serialMonitorService.sendLine(text, lineEnding)
            debugLogCollector.log("SERIAL-TX", text)
        }.onFailure { err -> logError("SERIAL", err.message ?: "TX failed") }
    }

    fun resetConnectedBoard() {
        scope.launch {
            runCatching {
                serialMonitorService.resetBoard()
                debugLogCollector.log("SERIAL", "Triggered DTR/RTS board reset")
            }.onFailure { err -> logError("SERIAL", err.message ?: "Reset failed") }
        }
    }

    fun clearSerial() = serialMonitorService.clear()

    fun buildDebugLogReport(): String {
        val st = _uiState.value
        val boardSummary = st.selectedBoard?.buildFqbn(st.boardConfig) ?: "none"
        return debugLogCollector.buildReport(st.hostAbi, boardSummary, st.toolchainReady)
    }

    fun suggestedDebugLogFileName(): String = debugLogCollector.suggestedFileName()

    fun appendConsole(line: String, tag: String = "APP") {
        debugLogCollector.log(tag, line)
        _uiState.update { it.copy(consoleOutput = (it.consoleOutput + line).takeLast(500)) }
    }

    private fun logError(tag: String, message: String) {
        debugLogCollector.log("$tag-ERR", message)
        _uiState.update {
            it.copy(
                errorMessage = message,
                consoleOutput = (it.consoleOutput + message).takeLast(500)
            )
        }
    }

    fun dispose() {
        otaDiscoveryService.stopDiscovery()
        serialMonitorService.stop()
        scope.cancel()
    }
}
