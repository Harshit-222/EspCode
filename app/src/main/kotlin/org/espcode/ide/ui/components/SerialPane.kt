package org.espcode.ide.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.espcode.core.serial.LineEnding
import org.espcode.ide.ui.EditorUiState
import org.espcode.ide.ui.theme.EspCodeSpacing

private val BAUD_RATES = listOf(9600, 57600, 115200, 230400, 460800, 921600)

@Composable
fun SerialPane(
    state: EditorUiState,
    onRescanUsb: () -> Unit,
    onToggleConnect: () -> Unit,
    onSelectBaud: (Int) -> Unit,
    onSelectLineEnding: (LineEnding) -> Unit,
    onClear: () -> Unit,
    onResetBoard: () -> Unit,
    onSendLine: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    var baudMenuExpanded by remember { mutableStateOf(false) }
    var endingMenuExpanded by remember { mutableStateOf(false) }
    var serialInput by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(state.serialLines.size) {
        if (state.serialLines.isNotEmpty()) {
            listState.scrollToItem(state.serialLines.lastIndex)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .imePadding()
            .padding(EspCodeSpacing.Md),
        verticalArrangement = Arrangement.spacedBy(EspCodeSpacing.Md)
    ) {
        Surface(
            color = colors.surface,
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(1.dp, colors.outline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(EspCodeSpacing.Md),
                verticalArrangement = Arrangement.spacedBy(EspCodeSpacing.Sm)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val usbLabel = state.connectedDevices.firstOrNull()?.let { dev ->
                        "${dev.displayName} (0x${dev.vendorId.toString(16)}:0x${dev.productId.toString(16)})"
                    } ?: "No ESP32 USB OTG device detected"
                    Text(
                        text = usbLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (state.connectedDevices.isNotEmpty()) colors.secondary else colors.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(onClick = onRescanUsb) { Text("Scan") }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(EspCodeSpacing.Sm)
                ) {
                    Button(onClick = onToggleConnect) {
                        Text(if (state.serialConnected) "Disconnect" else "Connect")
                    }
                    Box {
                        OutlinedButton(onClick = { baudMenuExpanded = true }) { Text("${state.serialBaudRate}") }
                        DropdownMenu(expanded = baudMenuExpanded, onDismissRequest = { baudMenuExpanded = false }) {
                            BAUD_RATES.forEach { baud ->
                                DropdownMenuItem(
                                    text = { Text("$baud baud") },
                                    onClick = {
                                        onSelectBaud(baud)
                                        baudMenuExpanded = false
                                    }
                                )
                            }
                        }
                    }
                    Box {
                        OutlinedButton(onClick = { endingMenuExpanded = true }) { Text(state.serialLineEnding.name) }
                        DropdownMenu(expanded = endingMenuExpanded, onDismissRequest = { endingMenuExpanded = false }) {
                            LineEnding.entries.forEach { ending ->
                                DropdownMenuItem(
                                    text = { Text(ending.name) },
                                    onClick = {
                                        onSelectLineEnding(ending)
                                        endingMenuExpanded = false
                                    }
                                )
                            }
                        }
                    }
                    IconButton(onClick = onClear) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = "Clear terminal")
                    }
                    IconButton(enabled = state.serialConnected, onClick = onResetBoard) {
                        Icon(Icons.Default.Refresh, contentDescription = "Reset ESP32")
                    }
                }
            }
        }

        Surface(
            color = colors.surface,
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(1.dp, colors.outline),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            if (state.serialLines.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = if (state.serialConnected) "Listening at ${state.serialBaudRate} baud..." else "Connect your ESP32 via USB OTG and tap Connect.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(EspCodeSpacing.Md),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    itemsIndexed(state.serialLines, key = { idx, _ -> idx }) { _, line ->
                        Text(
                            text = line,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.secondary
                        )
                    }
                }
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
            Spacer(Modifier.width(EspCodeSpacing.Sm))
            FilledTonalIconButton(
                enabled = state.serialConnected && serialInput.isNotBlank(),
                onClick = {
                    onSendLine(serialInput)
                    serialInput = ""
                }
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
            }
        }
    }
}
