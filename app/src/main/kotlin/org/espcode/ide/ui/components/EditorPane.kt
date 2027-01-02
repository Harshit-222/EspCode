package org.espcode.ide.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.espcode.ide.ui.EditorUiState
import org.espcode.ide.ui.theme.EspCodeSpacing

private val QUICK_SYMBOLS = listOf("{", "}", "(", ")", "[", "]", ";", "=", "\"", "//", "#", "  ")

@Composable
fun EditorPane(
    state: EditorUiState,
    onSelectFile: (String) -> Unit,
    onAddFileClick: () -> Unit,
    onCodeChanged: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val lineNumbersText = remember(state.codeContent) {
        val count = maxOf(1, state.codeContent.count { it == '\n' } + 1)
        (1..count).joinToString("\n")
    }
    val verticalScroll = rememberScrollState()
    val horizontalScroll = rememberScrollState()
    val colors = MaterialTheme.colorScheme
    val highlighter = remember { CppSyntaxHighlighter() }
    // The local value is the source of truth for cursor and selection until another file is loaded.
    var field by remember(state.documentId) { mutableStateOf(TextFieldValue(state.codeContent)) }
    fun update(value: TextFieldValue) {
        field = value
        onCodeChanged(value.text)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .imePadding()
    ) {
        // Clean file tab bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surface)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = EspCodeSpacing.Sm, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            state.activeSketch?.files.orEmpty().forEach { file ->
                val selected = file.name == state.activeFileName
                Surface(
                    color = if (selected) colors.primaryContainer else colors.surfaceVariant,
                    shape = RoundedCornerShape(6.dp),
                    border = BorderStroke(1.dp, if (selected) colors.primary else colors.outline),
                    modifier = Modifier.clickable { onSelectFile(file.name) }
                ) {
                    Text(
                        text = if (selected && state.isDirty) "${file.name} *" else file.name,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant
                    )
                }
            }
            IconButton(onClick = onAddFileClick) {
                Icon(Icons.Default.Add, contentDescription = "Add source file", tint = colors.primary)
            }
        }

        HorizontalDivider(color = colors.outline)

        state.errorMessage?.let { error ->
            Surface(color = colors.errorContainer, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = error,
                    color = colors.onErrorContainer,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = EspCodeSpacing.Md, vertical = 6.dp)
                )
            }
        }

        // Fast single-Text line gutter + zero-jank BasicTextField
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(verticalScroll)
                .padding(vertical = EspCodeSpacing.Sm)
        ) {
            Text(
                text = lineNumbersText,
                style = TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    color = colors.onSurfaceVariant,
                    textAlign = TextAlign.End
                ),
                modifier = Modifier
                    .width(42.dp)
                    .padding(end = EspCodeSpacing.Sm)
            )

            Box(
                modifier = Modifier
                    .width(1.dp)
                    .fillMaxHeight()
                    .background(colors.outline)
            )

            BasicTextField(
                value = field,
                onValueChange = ::update,
                visualTransformation = highlighter,
                textStyle = TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    color = colors.onBackground
                ),
                cursorBrush = SolidColor(colors.primary),
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(horizontalScroll)
                    .padding(horizontal = EspCodeSpacing.Md)
            )
        }

        HorizontalDivider(color = colors.outline)

        // Compact C++ symbol bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .background(colors.surface)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = EspCodeSpacing.Sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            QUICK_SYMBOLS.forEach { sym ->
                Surface(
                    color = colors.surfaceVariant,
                    shape = RoundedCornerShape(6.dp),
                    border = BorderStroke(1.dp, colors.outline),
                    modifier = Modifier.clickable {
                        val start = field.selection.min
                        update(
                            TextFieldValue(
                                text = field.text.replaceRange(start, field.selection.max, sym),
                                selection = TextRange(start + sym.length)
                            )
                        )
                    }
                ) {
                    Text(
                        text = if (sym == "  ") "TAB" else sym,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurface,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}
