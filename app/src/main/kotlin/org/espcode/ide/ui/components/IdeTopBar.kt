package org.espcode.ide.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.espcode.core.project.BoardProfile
import org.espcode.ide.ui.EditorUiState
import org.espcode.ide.ui.theme.AppThemeMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IdeTopBar(
    state: EditorUiState,
    themeMode: AppThemeMode,
    onSelectBoard: (String) -> Unit,
    onSave: () -> Unit,
    onCompile: () -> Unit,
    onFlashUsb: () -> Unit,
    onOpenBoardConfig: () -> Unit,
    onOpenLibraries: () -> Unit,
    onOpenToolchains: () -> Unit,
    onOpenOta: () -> Unit,
    onOpenThemePicker: () -> Unit,
    onOpenSketches: () -> Unit,
    onOpenStorage: () -> Unit,
    onExportDebugLog: () -> Unit
) {
    var boardMenuExpanded by remember { mutableStateOf(false) }
    var toolsMenuExpanded by remember { mutableStateOf(false) }

    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface,
            titleContentColor = MaterialTheme.colorScheme.onSurface
        ),
        title = {
            Column(verticalArrangement = Arrangement.Center) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = state.activeSketch?.name ?: "EspCode",
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (state.isDirty) {
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "*",
                            color = MaterialTheme.colorScheme.tertiary,
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                }
                Text(
                    text = state.statusBanner,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        actions = {
            Box {
                OutlinedButton(
                    onClick = { boardMenuExpanded = true },
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.height(34.dp)
                ) {
                    Text(
                        text = state.selectedBoard?.id?.uppercase() ?: "BOARD",
                        style = MaterialTheme.typography.labelLarge
                    )
                    Icon(
                        imageVector = Icons.Default.KeyboardArrowDown,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                }
                DropdownMenu(
                    expanded = boardMenuExpanded,
                    onDismissRequest = { boardMenuExpanded = false }
                ) {
                    state.boards.forEach { board: BoardProfile ->
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(board.displayName, style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        text = "${board.architecture.name} • 0x${board.bootloaderOffset.toString(16)}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            },
                            onClick = {
                                onSelectBoard(board.id)
                                boardMenuExpanded = false
                            }
                        )
                    }
                }
            }

            IconButton(enabled = !state.isBusy, onClick = onCompile) {
                Icon(Icons.Default.Build, contentDescription = "Compile")
            }

            IconButton(enabled = !state.isBusy, onClick = onFlashUsb) {
                Icon(Icons.Default.Usb, contentDescription = "Flash via USB OTG")
            }

            Box {
                IconButton(onClick = { toolsMenuExpanded = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = "Menu")
                }
                DropdownMenu(
                    expanded = toolsMenuExpanded,
                    onDismissRequest = { toolsMenuExpanded = false }
                ) {
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Default.Folder, contentDescription = null) },
                        text = { Text("Sketches") },
                        enabled = !state.isBusy,
                        onClick = {
                            toolsMenuExpanded = false
                            onOpenSketches()
                        }
                    )
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Default.Save, contentDescription = null) },
                        text = { Text("Save file") },
                        onClick = {
                            toolsMenuExpanded = false
                            onSave()
                        }
                    )
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Default.Wifi, contentDescription = null) },
                        text = { Text("Flash via Wi-Fi OTA") },
                        enabled = !state.isBusy,
                        onClick = {
                            toolsMenuExpanded = false
                            onOpenOta()
                        }
                    )
                    HorizontalDivider()
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Default.Tune, contentDescription = null) },
                        text = { Text("Board Config") },
                        onClick = {
                            toolsMenuExpanded = false
                            onOpenBoardConfig()
                        }
                    )
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.LibraryBooks, contentDescription = null) },
                        text = { Text("Libraries") },
                        onClick = {
                            toolsMenuExpanded = false
                            onOpenLibraries()
                        }
                    )
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Default.Download, contentDescription = null) },
                        text = { Text(if (state.toolchainReady) "Toolchains (Ready)" else "Install Toolchain") },
                        onClick = {
                            toolsMenuExpanded = false
                            onOpenToolchains()
                        }
                    )
                    HorizontalDivider()
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Default.DarkMode, contentDescription = null) },
                        text = { Text("Theme (${themeMode.label})") },
                        onClick = {
                            toolsMenuExpanded = false
                            onOpenThemePicker()
                        }
                    )
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Default.Storage, contentDescription = null) },
                        text = { Text("Storage") },
                        onClick = {
                            toolsMenuExpanded = false
                            onOpenStorage()
                        }
                    )
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Default.BugReport, contentDescription = null) },
                        text = { Text("Save Debug Log") },
                        onClick = {
                            toolsMenuExpanded = false
                            onExportDebugLog()
                        }
                    )
                }
            }
        }
    )
}
