package org.espcode.ide.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

enum class AppThemeMode(val label: String) {
    SYSTEM("System"),
    DARK("Dark"),
    OLED_BLACK("OLED Black"),
    LIGHT("Light")
}

object EspCodeSpacing {
    val Xs = 4.dp
    val Sm = 8.dp
    val Md = 12.dp
    val Lg = 16.dp
    val TouchMin = 48.dp
}

private val EspCodeDarkScheme = darkColorScheme(
    primary = Color(0xFF4F9CF9),
    onPrimary = Color(0xFF061B33),
    primaryContainer = Color(0xFF17365D),
    onPrimaryContainer = Color(0xFFD6E8FF),
    secondary = Color(0xFF34D399),
    onSecondary = Color(0xFF032A1D),
    secondaryContainer = Color(0xFF0D3D2E),
    onSecondaryContainer = Color(0xFFD1FAE5),
    tertiary = Color(0xFFF59E0B),
    background = Color(0xFF111317),
    onBackground = Color(0xFFE6E9EF),
    surface = Color(0xFF171A21),
    onSurface = Color(0xFFE6E9EF),
    surfaceVariant = Color(0xFF20242E),
    onSurfaceVariant = Color(0xFF9CA3AF),
    outline = Color(0xFF2D3340),
    error = Color(0xFFF87171),
    onError = Color(0xFF330A0A),
    errorContainer = Color(0xFF471515),
    onErrorContainer = Color(0xFFFEE2E2)
)

private val EspCodeOledBlackScheme = darkColorScheme(
    primary = Color(0xFF4F9CF9),
    onPrimary = Color(0xFF000000),
    primaryContainer = Color(0xFF102A4A),
    onPrimaryContainer = Color(0xFFD6E8FF),
    secondary = Color(0xFF34D399),
    onSecondary = Color(0xFF000000),
    secondaryContainer = Color(0xFF082E22),
    onSecondaryContainer = Color(0xFFD1FAE5),
    tertiary = Color(0xFFF59E0B),
    background = Color(0xFF000000),
    onBackground = Color(0xFFF2F2F2),
    surface = Color(0xFF000000),
    onSurface = Color(0xFFF2F2F2),
    surfaceVariant = Color(0xFF0D0D0D),
    onSurfaceVariant = Color(0xFF8E95A0),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF000000),
    surfaceContainer = Color(0xFF000000),
    surfaceContainerHigh = Color(0xFF0C0C0C),
    surfaceContainerHighest = Color(0xFF141414),
    outline = Color(0xFF1E1E1E),
    outlineVariant = Color(0xFF141414),
    error = Color(0xFFF87171),
    onError = Color(0xFF000000),
    errorContainer = Color(0xFF3B0D0D),
    onErrorContainer = Color(0xFFFEE2E2)
)

private val EspCodeLightScheme = lightColorScheme(
    primary = Color(0xFF1D4ED8),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDBEAFE),
    onPrimaryContainer = Color(0xFF1E3A8A),
    secondary = Color(0xFF047857),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD1FAE5),
    onSecondaryContainer = Color(0xFF064E3B),
    tertiary = Color(0xFFB45309),
    background = Color(0xFFF8FAFC),
    onBackground = Color(0xFF0F172A),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFF1F5F9),
    onSurfaceVariant = Color(0xFF475569),
    outline = Color(0xFFCBD5E1),
    error = Color(0xFFDC2626),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D)
)

private val EspCodeTypography = Typography(
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    labelLarge = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontSize = 12.sp,
        lineHeight = 18.sp
    )
)

@Composable
fun EspCodeTheme(
    themeMode: AppThemeMode = AppThemeMode.DARK,
    content: @Composable () -> Unit
) {
    val colorScheme = when (themeMode) {
        AppThemeMode.DARK -> EspCodeDarkScheme
        AppThemeMode.OLED_BLACK -> EspCodeOledBlackScheme
        AppThemeMode.LIGHT -> EspCodeLightScheme
        AppThemeMode.SYSTEM -> if (isSystemInDarkTheme()) EspCodeDarkScheme else EspCodeLightScheme
    }
    MaterialTheme(
        colorScheme = colorScheme,
        typography = EspCodeTypography,
        content = content
    )
}
