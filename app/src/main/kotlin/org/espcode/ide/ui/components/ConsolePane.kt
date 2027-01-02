package org.espcode.ide.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.espcode.core.flasher.FlashPhase
import org.espcode.core.project.buildFqbn
import org.espcode.ide.ui.EditorUiState
import org.espcode.ide.ui.theme.EspCodeSpacing

@Composable
fun ConsolePane(
    state: EditorUiState,
    onCompile: () -> Unit,
    onFlashUsb: () -> Unit,
    onOpenOta: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    val listState = rememberLazyListState()
    LaunchedEffect(state.consoleOutput.size) {
        if (state.consoleOutput.isNotEmpty()) {
            listState.scrollToItem(state.consoleOutput.lastIndex)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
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
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = state.selectedBoard?.displayName ?: "No Board",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Surface(
                        color = if (state.toolchainReady) colors.secondaryContainer else colors.errorContainer,
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = if (state.toolchainReady) "Ready" else "No Toolchain",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (state.toolchainReady) colors.onSecondaryContainer else colors.onErrorContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
                Text(
                    text = state.selectedBoard?.buildFqbn(state.boardConfig) ?: "",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(EspCodeSpacing.Sm)
                ) {
                    FilledTonalButton(
                        enabled = !state.isBusy,
                        onClick = onCompile,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Build, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Compile")
                    }
                    Button(
                        enabled = !state.isBusy,
                        onClick = onFlashUsb,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Usb, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Flash")
                    }
                    OutlinedButton(enabled = !state.isBusy, onClick = onOpenOta) {
                        Icon(Icons.Default.Wifi, contentDescription = "Wi-Fi OTA")
                    }
                }
                val fp = state.flashProgress
                if (fp != null && fp.phase == FlashPhase.WRITING && fp.totalBytes > 0) {
                    val ratio = (fp.bytesWritten.toFloat() / fp.totalBytes.toFloat()).coerceIn(0f, 1f)
                    LinearProgressIndicator(
                        progress = { ratio },
                        modifier = Modifier.fillMaxWidth()
                    )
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
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(EspCodeSpacing.Md),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                itemsIndexed(state.consoleOutput, key = { idx, _ -> idx }) { _, line ->
                    val color = when {
                        line.contains("FAILED", ignoreCase = true) || line.contains("[ERROR]") -> colors.error
                        line.contains("succeeded", ignoreCase = true) || line.contains("complete", ignoreCase = true) -> colors.secondary
                        line.startsWith("[FLASH]") -> colors.primary
                        else -> colors.onSurface
                    }
                    Text(
                        text = line,
                        style = MaterialTheme.typography.bodySmall,
                        color = color
                    )
                }
            }
        }
    }
}
