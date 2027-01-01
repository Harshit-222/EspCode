package org.espcode.ide.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.espcode.core.toolchain.ToolchainManager

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EspCodeApp(viewModel: EditorViewModel) {
    val state by viewModel.uiState.collectAsState()
    var boardMenuExpanded by remember { mutableStateOf(false) }
    var showNewFileDialog by remember { mutableStateOf(false) }
    var showToolchainDialog by remember { mutableStateOf(false) }
    var newFileName by remember { mutableStateOf("") }
    var manifestUrl by remember { mutableStateOf(ToolchainManager.DEFAULT_MANIFEST_URL) }
    var serialInput by remember { mutableStateOf("") }

    MaterialTheme(colorScheme = darkColorScheme()) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = state.activeSketch?.name ?: "EspCode",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = "${state.selectedBoard?.displayName ?: "No board"} • ${state.statusBanner}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    },
                    actions = {
                        Box {
                            OutlinedButton(onClick = { boardMenuExpanded = true }) {
                                Text(state.selectedBoard?.id?.uppercase() ?: "BOARD")
                            }
                            DropdownMenu(
                                expanded = boardMenuExpanded,
                                onDismissRequest = { boardMenuExpanded = false }
                            ) {
                                state.boards.forEach { board ->
                                    DropdownMenuItem(
                                        text = { Text("${board.displayName} (${board.architecture.name})") },
                                        onClick = {
                                            viewModel.selectBoard(board.id)
                                            boardMenuExpanded = false
                                        }
                                    )
                                }
                            }
                        }
                        IconButton(onClick = { showToolchainDialog = true }) {
                            Icon(Icons.Default.Download, contentDescription = "Toolchain Manager")
                        }
                        IconButton(onClick = { viewModel.saveActiveFile() }) {
                            Icon(Icons.Default.Save, contentDescription = "Save")
                        }
                        IconButton(
                            enabled = !state.isBusy,
                            onClick = { viewModel.compileActiveSketch(flashAfterCompile = false) }
                        ) {
                            Icon(Icons.Default.Build, contentDescription = "Compile")
                        }
                        IconButton(
                            enabled = !state.isBusy,
                            onClick = { viewModel.flashLastOrCompileAndFlash() }
                        ) {
                            Icon(Icons.Default.Usb, contentDescription = "Flash via USB OTG")
                        }
                    }
                )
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

                // File tabs + Add File button
                val files = state.activeSketch?.files.orEmpty()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    files.forEach { file ->
                        val selected = file.name == state.activeFileName
                        Surface(
                            color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.clickable { viewModel.selectFile(file.name) }
                        ) {
                            Text(
                                text = if (selected && state.isDirty) "${file.name} *" else file.name,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                    IconButton(onClick = { showNewFileDialog = true }) {
                        Icon(Icons.Default.Add, contentDescription = "Add source file")
                    }
                }

                // Error banner
                state.errorMessage?.let { error ->
                    Text(
                        text = error,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }

                // Code editor surface
                TextField(
                    value = state.codeContent,
                    onValueChange = { viewModel.onCodeChanged(it) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    textStyle = TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 14.sp
                    )
                )

                // Bottom pane: OUTPUT vs SERIAL MONITOR
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(210.dp)
                        .background(Color(0xFF101318))
                        .padding(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { viewModel.selectBottomTab(BottomPaneTab.OUTPUT) }) {
                                Text(
                                    text = "OUTPUT",
                                    color = if (state.activeBottomTab == BottomPaneTab.OUTPUT) Color(0xFF8AB4F8) else Color.Gray
                                )
                            }
                            TextButton(onClick = { viewModel.selectBottomTab(BottomPaneTab.SERIAL) }) {
                                Text(
                                    text = if (state.serialConnected) "SERIAL (ON)" else "SERIAL",
                                    color = if (state.activeBottomTab == BottomPaneTab.SERIAL) Color(0xFF81C995) else Color.Gray
                                )
                            }
                        }
                        if (state.activeBottomTab == BottomPaneTab.SERIAL) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(onClick = { viewModel.toggleSerialMonitor() }) {
                                    Text(if (state.serialConnected) "Disconnect" else "Connect (${state.serialBaudRate})")
                                }
                                IconButton(
                                    enabled = state.serialConnected,
                                    onClick = { viewModel.resetConnectedBoard() }
                                ) {
                                    Icon(Icons.Default.Refresh, contentDescription = "Reset ESP32")
                                }
                            }
                        }
                    }

                    if (state.activeBottomTab == BottomPaneTab.OUTPUT) {
                        LazyColumn(modifier = Modifier.fillMaxSize()) {
                            items(state.consoleOutput) { line ->
                                Text(
                                    text = line,
                                    color = Color(0xFFE0E0E0),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    } else {
                        LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            items(state.serialLines) { line ->
                                Text(
                                    text = line,
                                    color = Color(0xFFA8DAB5),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = serialInput,
                                onValueChange = { serialInput = it },
                                placeholder = { Text("Send serial command...") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(6.dp))
                            IconButton(
                                enabled = state.serialConnected && serialInput.isNotBlank(),
                                onClick = {
                                    viewModel.sendSerialLine(serialInput)
                                    serialInput = ""
                                }
                            ) {
                                Icon(Icons.Default.Send, contentDescription = "Send")
                            }
                        }
                    }
                }
            }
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
                    Button(
                        onClick = {
                            viewModel.addSourceFile(newFileName.trim())
                            newFileName = ""
                            showNewFileDialog = false
                        }
                    ) { Text("Add") }
                },
                dismissButton = {
                    TextButton(onClick = { showNewFileDialog = false }) { Text("Cancel") }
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
