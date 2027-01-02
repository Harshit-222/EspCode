package org.espcode.ide.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import org.espcode.core.project.FlashSizeOption
import org.espcode.core.project.PartitionSchemeOption
import org.espcode.core.project.cpuFreqOptions
import org.espcode.core.project.psramOptions
import org.espcode.core.toolchain.ToolchainManager
import org.espcode.ide.ui.components.ConsolePane
import org.espcode.ide.ui.components.EditorPane
import org.espcode.ide.ui.components.IdeTopBar
import org.espcode.ide.ui.components.SerialPane
import org.espcode.ide.ui.theme.AppThemeMode
import org.espcode.ide.ui.theme.EspCodeSpacing
import org.espcode.ide.ui.theme.EspCodeTheme

enum class IdeWorkspaceTab {
    EDITOR,
    CONSOLE,
    SERIAL
}

@Composable
fun EspCodeApp(
    viewModel: EditorViewModel,
    initialThemeMode: AppThemeMode,
    onThemeModeChanged: (AppThemeMode) -> Unit,
    onExportDebugLog: () -> Unit
) {
    val state by viewModel.uiState.collectAsState()
    var themeMode by rememberSaveable { mutableStateOf(initialThemeMode) }
    var activeTab by rememberSaveable { mutableStateOf(IdeWorkspaceTab.EDITOR) }

    var showNewFileDialog by remember { mutableStateOf(false) }
    var showToolchainDialog by remember { mutableStateOf(false) }
    var showBoardConfigDialog by remember { mutableStateOf(false) }
    var showLibraryDialog by remember { mutableStateOf(false) }
    var showOtaDialog by remember { mutableStateOf(false) }
    var showThemeDialog by remember { mutableStateOf(false) }
    var showStorageDialog by remember { mutableStateOf(false) }
    var showSketchDialog by remember { mutableStateOf(false) }
    var confirmRemoveUnused by remember { mutableStateOf(false) }
    var sketchToDelete by remember { mutableStateOf<String?>(null) }
    var newSketchName by remember { mutableStateOf("") }

    var newFileName by remember { mutableStateOf("") }
    var manifestUrl by remember {
        mutableStateOf(ToolchainManager.manifestUrlForTag(org.espcode.ide.BuildConfig.TOOLCHAIN_RELEASE_TAG))
    }
    var libQuery by remember { mutableStateOf("") }
    var otaHost by remember { mutableStateOf("192.168.1.100") }
    var otaPortText by remember { mutableStateOf("3232") }
    var otaPassword by remember { mutableStateOf("") }

    EspCodeTheme(themeMode = themeMode) {
        Scaffold(
            topBar = {
                IdeTopBar(
                    state = state,
                    themeMode = themeMode,
                    onSelectBoard = { viewModel.selectBoard(it) },
                    onSave = { viewModel.saveActiveFile() },
                    onCompile = {
                        activeTab = IdeWorkspaceTab.CONSOLE
                        viewModel.compileActiveSketch(flashAfterCompile = false)
                    },
                    onFlashUsb = {
                        activeTab = IdeWorkspaceTab.CONSOLE
                        viewModel.flashLastOrCompileAndFlash()
                    },
                    onOpenBoardConfig = { showBoardConfigDialog = true },
                    onOpenLibraries = {
                        viewModel.refreshInstalledLibraries()
                        showLibraryDialog = true
                    },
                    onOpenToolchains = { showToolchainDialog = true },
                    onOpenOta = {
                        viewModel.startOtaDiscovery()
                        showOtaDialog = true
                    },
                    onOpenThemePicker = { showThemeDialog = true },
                    onOpenSketches = { showSketchDialog = true },
                    onOpenStorage = {
                        viewModel.refreshStorage()
                        showStorageDialog = true
                    },
                    onExportDebugLog = onExportDebugLog
                )
            },
            bottomBar = {
                NavigationBar {
                    NavigationBarItem(
                        selected = activeTab == IdeWorkspaceTab.EDITOR,
                        onClick = { activeTab = IdeWorkspaceTab.EDITOR },
                        icon = { Icon(Icons.Default.Code, contentDescription = null) },
                        label = { Text("Editor") }
                    )
                    NavigationBarItem(
                        selected = activeTab == IdeWorkspaceTab.CONSOLE,
                        onClick = { activeTab = IdeWorkspaceTab.CONSOLE },
                        icon = { Icon(Icons.Default.ViewAgenda, contentDescription = null) },
                        label = { Text("Console") }
                    )
                    NavigationBarItem(
                        selected = activeTab == IdeWorkspaceTab.SERIAL,
                        onClick = {
                            viewModel.refreshUsbDevices()
                            activeTab = IdeWorkspaceTab.SERIAL
                        },
                        icon = { Icon(Icons.Default.Terminal, contentDescription = null) },
                        label = { Text(if (state.serialConnected) "Serial (ON)" else "Serial") }
                    )
                }
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (state.isBusy) {
                    val progress = state.flashProgress
                    if (progress != null && progress.totalBytes > 0) {
                        LinearProgressIndicator(
                            progress = { progress.fraction },
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }

                when (activeTab) {
                    IdeWorkspaceTab.EDITOR -> EditorPane(
                        state = state,
                        onSelectFile = { viewModel.selectFile(it) },
                        onAddFileClick = { showNewFileDialog = true },
                        onCodeChanged = { viewModel.onCodeChanged(it) },
                        modifier = Modifier.weight(1f)
                    )
                    IdeWorkspaceTab.CONSOLE -> ConsolePane(
                        state = state,
                        onCompile = { viewModel.compileActiveSketch(flashAfterCompile = false) },
                        onFlashUsb = { viewModel.flashLastOrCompileAndFlash() },
                        onOpenOta = {
                            viewModel.startOtaDiscovery()
                            showOtaDialog = true
                        },
                        modifier = Modifier.weight(1f)
                    )
                    IdeWorkspaceTab.SERIAL -> SerialPane(
                        state = state,
                        onRescanUsb = { viewModel.refreshUsbDevices() },
                        onToggleConnect = { viewModel.toggleSerialMonitor() },
                        onSelectBaud = { viewModel.setSerialBaudRate(it) },
                        onSelectLineEnding = { viewModel.setSerialLineEnding(it) },
                        onClear = { viewModel.clearSerial() },
                        onResetBoard = { viewModel.resetConnectedBoard() },
                        onSendLine = { viewModel.sendSerialLine(it) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        if (showThemeDialog) {
            AlertDialog(
                onDismissRequest = { showThemeDialog = false },
                title = { Text("Theme") },
                text = {
                    Column {
                        AppThemeMode.entries.forEach { mode ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = themeMode == mode,
                                    onClick = {
                                        themeMode = mode
                                        onThemeModeChanged(mode)
                                        showThemeDialog = false
                                    }
                                )
                                Text(mode.label, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showThemeDialog = false }) { Text("Close") }
                }
            )
        }

        if (showStorageDialog) {
            AlertDialog(
                onDismissRequest = { showStorageDialog = false },
                title = { Text("Storage") },
                text = {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val usage = state.storageUsage
                        when {
                            usage == null -> Text("Measuring...")
                            usage.isEmpty() -> Text("No toolchain files installed.")
                            else -> usage.forEach { (label, bytes) ->
                                Row(modifier = Modifier.fillMaxWidth()) {
                                    Text(label, modifier = Modifier.weight(1f))
                                    Text("${bytes / (1024 * 1024)} MB")
                                }
                            }
                        }
                        HorizontalDivider()
                        OutlinedButton(
                            enabled = !state.isBusy,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { viewModel.clearBuildCache() }
                        ) { Text("Clear build cache") }
                        OutlinedButton(
                            enabled = !state.isBusy,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { confirmRemoveUnused = true }
                        ) { Text("Remove unused chips") }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showStorageDialog = false }) { Text("Close") }
                }
            )
        }

        if (confirmRemoveUnused) {
            val used = state.sketches.mapNotNull { sketch -> state.boards.firstOrNull { it.id == sketch.boardId } }
                .map { it.id }.distinct().joinToString()
            AlertDialog(
                onDismissRequest = { confirmRemoveUnused = false },
                title = { Text("Remove unused chips?") },
                text = {
                    Text("Keeps files for your sketches' boards ($used). Other chips must be downloaded again.")
                },
                confirmButton = {
                    Button(onClick = {
                        confirmRemoveUnused = false
                        viewModel.removeUnusedToolchainFiles()
                    }) { Text("Remove") }
                },
                dismissButton = {
                    TextButton(onClick = { confirmRemoveUnused = false }) { Text("Cancel") }
                }
            )
        }

        if (showSketchDialog) {
            AlertDialog(
                onDismissRequest = { showSketchDialog = false },
                title = { Text("Sketches") },
                text = {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        state.sketches.forEach { sketch ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        viewModel.openSketch(sketch.name)
                                        showSketchDialog = false
                                    }
                                ) { Text(sketch.name) }
                                TextButton(onClick = { sketchToDelete = sketch.name }) { Text("Delete") }
                            }
                        }
                        OutlinedTextField(
                            value = newSketchName,
                            onValueChange = { newSketchName = it },
                            label = { Text("New sketch name") },
                            singleLine = true
                        )
                    }
                },
                confirmButton = {
                    Button(
                        enabled = newSketchName.isNotBlank(),
                        onClick = {
                            viewModel.createSketch(newSketchName)
                            newSketchName = ""
                            showSketchDialog = false
                        }
                    ) { Text("Create") }
                },
                dismissButton = {
                    TextButton(onClick = { showSketchDialog = false }) { Text("Close") }
                }
            )
        }

        sketchToDelete?.let { name ->
            AlertDialog(
                onDismissRequest = { sketchToDelete = null },
                title = { Text("Delete $name?") },
                text = { Text("All files in this sketch are permanently deleted.") },
                confirmButton = {
                    Button(onClick = {
                        viewModel.deleteSketch(name)
                        sketchToDelete = null
                    }) { Text("Delete") }
                },
                dismissButton = {
                    TextButton(onClick = { sketchToDelete = null }) { Text("Cancel") }
                }
            )
        }

        if (showNewFileDialog) {
            AlertDialog(
                onDismissRequest = { showNewFileDialog = false },
                title = { Text("Add Source File") },
                text = {
                    OutlinedTextField(
                        value = newFileName,
                        onValueChange = { newFileName = it },
                        label = { Text("Filename (e.g. sensor.h or driver.cpp)") },
                        singleLine = true
                    )
                },
                confirmButton = {
                    Button(onClick = {
                        viewModel.addSourceFile(newFileName.trim())
                        newFileName = ""
                        showNewFileDialog = false
                    }) { Text("Add") }
                },
                dismissButton = {
                    TextButton(onClick = { showNewFileDialog = false }) { Text("Cancel") }
                }
            )
        }

        if (showBoardConfigDialog) {
            var draft by remember(state.boardConfig) { mutableStateOf(state.boardConfig) }
            AlertDialog(
                onDismissRequest = { showBoardConfigDialog = false },
                title = { Text("Board Config (${state.selectedBoard?.displayName ?: "ESP32"})") },
                text = {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(EspCodeSpacing.Sm)
                    ) {
                        Text("PSRAM", style = MaterialTheme.typography.labelLarge)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            state.selectedBoard?.psramOptions().orEmpty().forEach { mode ->
                                FilterChip(
                                    selected = draft.psram == mode,
                                    onClick = { draft = draft.copy(psram = mode) },
                                    label = { Text(mode.name) }
                                )
                            }
                        }
                        Text("Flash Size", style = MaterialTheme.typography.labelLarge)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FlashSizeOption.entries.forEach { fs ->
                                FilterChip(
                                    selected = draft.flashSize == fs,
                                    onClick = { draft = draft.copy(flashSize = fs) },
                                    label = { Text(fs.label) }
                                )
                            }
                        }
                        if (state.selectedBoard?.cpuFreqOptions()?.isNotEmpty() == true) {
                            Text("CPU Frequency", style = MaterialTheme.typography.labelLarge)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            state.selectedBoard?.cpuFreqOptions().orEmpty().forEach { freq ->
                                FilterChip(
                                    selected = draft.cpuFreq == freq,
                                    onClick = { draft = draft.copy(cpuFreq = freq) },
                                    label = { Text(freq.fqbnValue) }
                                )
                            }
                        }
                        Text("Partition Scheme", style = MaterialTheme.typography.labelLarge)
                        PartitionSchemeOption.entries.forEach { part ->
                            FilterChip(
                                selected = draft.partitionScheme == part,
                                onClick = { draft = draft.copy(partitionScheme = part) },
                                label = { Text(part.label) }
                            )
                        }
                        if (state.selectedBoard?.hasNativeUsbSerialJtag == true) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = draft.usbCdcOnBoot,
                                    onCheckedChange = { draft = draft.copy(usbCdcOnBoot = it) }
                                )
                                Text("USB CDC On Boot")
                            }
                        }
                    }
                },
                confirmButton = {
                    Button(onClick = {
                        viewModel.updateBoardConfig(draft)
                        showBoardConfigDialog = false
                    }) { Text("Apply") }
                },
                dismissButton = {
                    TextButton(onClick = { showBoardConfigDialog = false }) { Text("Cancel") }
                }
            )
        }

        if (showLibraryDialog) {
            AlertDialog(
                onDismissRequest = { showLibraryDialog = false },
                title = { Text("Arduino Library Manager") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = libQuery,
                                onValueChange = { libQuery = it },
                                label = { Text("Search libraries") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(6.dp))
                            Button(onClick = { viewModel.searchLibraries(libQuery) }) { Text("Go") }
                        }
                        HorizontalDivider()
                        LazyColumn(modifier = Modifier.heightIn(max = 260.dp)) {
                            if (state.searchedLibraries.isNotEmpty()) {
                                item { Text("Results", style = MaterialTheme.typography.labelLarge) }
                                items(state.searchedLibraries, key = { "search-${it.name}" }) { lib ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("${lib.name} (${lib.version})", style = MaterialTheme.typography.bodyMedium)
                                            Text(lib.sentence, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        TextButton(onClick = { viewModel.installLibrary(lib.name) }) { Text("Install") }
                                    }
                                }
                            }
                            item { Text("Installed (${state.installedLibraries.size})", style = MaterialTheme.typography.labelLarge) }
                            items(state.installedLibraries, key = { "inst-${it.name}" }) { lib ->
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("${lib.name} (${lib.version})", modifier = Modifier.weight(1f))
                                    TextButton(onClick = { viewModel.uninstallLibrary(lib.name) }) { Text("Remove") }
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showLibraryDialog = false }) { Text("Close") }
                }
            )
        }

        if (showOtaDialog) {
            AlertDialog(
                onDismissRequest = {
                    viewModel.stopOtaDiscovery()
                    showOtaDialog = false
                },
                title = { Text("Wi-Fi OTA Flash") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Discovered on Wi-Fi (${state.otaDevices.size})", style = MaterialTheme.typography.labelMedium)
                        state.otaDevices.forEach { dev ->
                            OutlinedButton(
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    otaHost = dev.host
                                    otaPortText = dev.port.toString()
                                }
                            ) { Text("${dev.serviceName} (${dev.host}:${dev.port})") }
                        }
                        OutlinedTextField(
                            value = otaHost,
                            onValueChange = { otaHost = it },
                            label = { Text("ESP32 IP / Hostname") },
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = otaPortText,
                            onValueChange = { otaPortText = it },
                            label = { Text("OTA Port (default 3232)") },
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = otaPassword,
                            onValueChange = { otaPassword = it },
                            label = { Text("OTA Password (optional)") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true
                        )
                    }
                },
                confirmButton = {
                    Button(
                        enabled = !state.isBusy && otaHost.isNotBlank(),
                        onClick = {
                            viewModel.stopOtaDiscovery()
                            activeTab = IdeWorkspaceTab.CONSOLE
                            val port = otaPortText.toIntOrNull() ?: 3232
                            viewModel.flashViaOta(otaHost.trim(), port, otaPassword)
                            showOtaDialog = false
                        }
                    ) { Text("Flash OTA") }
                },
                dismissButton = {
                    TextButton(onClick = {
                        viewModel.stopOtaDiscovery()
                        showOtaDialog = false
                    }) { Text("Cancel") }
                }
            )
        }

        if (showToolchainDialog) {
            AlertDialog(
                onDismissRequest = { showToolchainDialog = false },
                title = { Text("Offline Toolchain Manager") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Detected ABI: ${state.hostAbi}")
                        Text("Target Board: ${state.selectedBoard?.displayName ?: "None"} (${state.selectedBoard?.architecture?.name ?: "-"})")
                        Text("Status: ${if (state.toolchainReady) "Installed" else "Not installed"}")
                        OutlinedTextField(
                            value = manifestUrl,
                            onValueChange = { manifestUrl = it },
                            label = { Text("Manifest URL") },
                            singleLine = true
                        )
                    }
                },
                confirmButton = {
                    Button(
                        enabled = !state.isBusy,
                        onClick = {
                            activeTab = IdeWorkspaceTab.CONSOLE
                            viewModel.installToolchainForSelectedBoard(manifestUrl.trim())
                            showToolchainDialog = false
                        }
                    ) { Text("Install") }
                },
                dismissButton = {
                    TextButton(onClick = { showToolchainDialog = false }) { Text("Close") }
                }
            )
        }
    }
}
