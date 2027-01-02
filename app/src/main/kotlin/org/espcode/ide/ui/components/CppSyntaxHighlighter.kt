package org.espcode.ide.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation

/**
 * Lightweight Arduino C/C++ syntax highlighter for Jetpack Compose BasicTextField.
 * Preserves 1:1 character offsets so cursor and selection remain exact.
 */
class CppSyntaxHighlighter : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        return TransformedText(highlight(text.text), OffsetMapping.Identity)
    }

    private fun highlight(src: String): AnnotatedString = buildAnnotatedString {
        append(src)
        // Very large files stay plain so typing remains responsive.
        if (src.isEmpty() || src.length > MAX_HIGHLIGHT_CHARS) return@buildAnnotatedString

        // Apply base rules first, then comments/strings last so they win precedence
        for (m in NUMBER_REGEX.findAll(src)) {
            addStyle(NUMBER_STYLE, m.range.first, m.range.last + 1)
        }
        for (m in WORD_REGEX.findAll(src)) {
            val w = m.value
            val style = when {
                w in KEYWORDS -> KEYWORD_STYLE
                w in TYPES -> TYPE_STYLE
                w in ARDUINO_API -> API_STYLE
                else -> null
            }
            if (style != null) {
                addStyle(style, m.range.first, m.range.last + 1)
            }
        }
        for (m in PREPROCESSOR_REGEX.findAll(src)) {
            addStyle(PREPROCESSOR_STYLE, m.range.first, m.range.last + 1)
        }
        // One pass for both, so "//" inside a string is not mistaken for a comment and vice versa.
        for (m in STRING_OR_COMMENT_REGEX.findAll(src)) {
            val style = if (m.value.startsWith("/")) COMMENT_STYLE else STRING_STYLE
            addStyle(style, m.range.first, m.range.last + 1)
        }
    }

    companion object {
        private val KEYWORD_STYLE = SpanStyle(color = Color(0xFFC084FC))      // Violet
        private val TYPE_STYLE = SpanStyle(color = Color(0xFF38BDF8))         // Cyan
        private val API_STYLE = SpanStyle(color = Color(0xFFFBBF24))          // Amber
        private val PREPROCESSOR_STYLE = SpanStyle(color = Color(0xFFF472B6)) // Pink
        private val STRING_STYLE = SpanStyle(color = Color(0xFF34D399))       // Emerald
        private val NUMBER_STYLE = SpanStyle(color = Color(0xFFFB923C))       // Orange
        private val COMMENT_STYLE = SpanStyle(color = Color(0xFF64748B))      // Muted slate

        private val KEYWORDS = setOf(
            "if", "else", "for", "while", "do", "switch", "case", "default", "break", "continue",
            "return", "static", "const", "constexpr", "volatile", "extern", "inline", "struct",
            "class", "enum", "namespace", "using", "public", "private", "protected", "true", "false",
            "nullptr", "NULL", "sizeof", "new", "delete", "auto", "typedef"
        )
        private val TYPES = setOf(
            "void", "bool", "char", "short", "int", "long", "float", "double", "unsigned", "signed",
            "uint8_t", "uint16_t", "uint32_t", "uint64_t", "int8_t", "int16_t", "int32_t", "int64_t",
            "size_t", "String", "byte"
        )
        private val ARDUINO_API = setOf(
            "setup", "loop", "Serial", "Serial1", "Serial2", "WiFi", "ESP", "ArduinoOTA",
            "pinMode", "digitalWrite", "digitalRead", "analogRead", "analogWrite", "rgbLedWrite",
            "delay", "delayMicroseconds", "millis", "micros", "HIGH", "LOW", "INPUT", "OUTPUT",
            "INPUT_PULLUP", "LED_BUILTIN", "RGB_BUILTIN"
        )

        private val WORD_REGEX = Regex("""\b[A-Za-z_][A-Za-z0-9_]*\b""")
        private val NUMBER_REGEX = Regex("""\b(0x[0-9A-Fa-f]+|\d+(\.\d+)?[uUlLfF]*)\b""")
        private val PREPROCESSOR_REGEX = Regex("""(?m)^\s*#\s*(include|define|ifdef|ifndef|endif|elif|else|if|pragma)\b.*$""")
        private val STRING_OR_COMMENT_REGEX =
            Regex("""//[^\n]*|/\*[\s\S]*?\*/|"([^"\\\n]|\\.)*"|'([^'\\\n]|\\.)*'""")
        private const val MAX_HIGHLIGHT_CHARS = 60_000
    }
}
