package com.geofield.maps.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

val ForestPrimary = Color(0xFF0F5132)
val ForestDark = Color(0xFF0A3622)
val ForestNightHeader = Color(0xFF071E14)
val ForestContainer = Color(0xFFD1EFE0)
val ForestBrightDark = Color(0xFF34D399)
val AmberAccent = Color(0xFFD97706)
val MapCanvasDark = Color(0xFF1A222D)
val MapCanvasNight = Color(0xFF080D16)

enum class AppThemeMode(val prefValue: String, val label: String) {
    SYSTEM("SYSTEM", "Otomatis (Sistem)"),
    LIGHT("LIGHT", "Mode Siang (Terang)"),
    DARK("DARK", "Mode Malam (Gelap)");

    companion object {
        fun fromPref(value: String?): AppThemeMode {
            return entries.firstOrNull { it.prefValue.equals(value, ignoreCase = true) } ?: SYSTEM
        }
    }
}

val LocalIsDarkTheme = staticCompositionLocalOf { false }

private val LightColors = lightColorScheme(
    primary = ForestPrimary,
    onPrimary = Color.White,
    primaryContainer = ForestContainer,
    onPrimaryContainer = ForestDark,
    secondary = Color(0xFF1D4ED8),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDBEAFE),
    onSecondaryContainer = Color(0xFF1E3A8A),
    tertiary = AmberAccent,
    onTertiary = Color.White,
    background = Color(0xFFF4F7F5),
    onBackground = Color(0xFF0F172A),
    surface = Color.White,
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFE7EFEA),
    onSurfaceVariant = Color(0xFF334155),
    outlineVariant = Color(0xFFCBD5E1),
    error = Color(0xFFDC2626),
    onError = Color.White
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF22C55E),
    onPrimary = Color(0xFF052E16),
    primaryContainer = Color(0xFF0B3B24),
    onPrimaryContainer = Color(0xFFA7F3D0),
    secondary = Color(0xFF60A5FA),
    onSecondary = Color(0xFF0F172A),
    secondaryContainer = Color(0xFF1E3A5F),
    onSecondaryContainer = Color(0xFFBFDBFE),
    tertiary = Color(0xFFF59E0B),
    onTertiary = Color(0xFF1F1202),
    background = Color(0xFF0B111A),
    onBackground = Color(0xFFF1F5F9),
    surface = Color(0xFF111827),
    onSurface = Color(0xFFF1F5F9),
    surfaceVariant = Color(0xFF1E293B),
    onSurfaceVariant = Color(0xFFCBD5E1),
    surfaceContainerHigh = Color(0xFF1B2433),
    surfaceContainerHighest = Color(0xFF243044),
    outline = Color(0xFF475569),
    outlineVariant = Color(0xFF334155),
    error = Color(0xFFF87171),
    onError = Color(0xFF450A0A)
)

@Composable
fun GeoFieldTheme(
    themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    content: @Composable () -> Unit
) {
    val isDark = when (themeMode) {
        AppThemeMode.DARK -> true
        AppThemeMode.LIGHT -> false
        AppThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    CompositionLocalProvider(LocalIsDarkTheme provides isDark) {
        MaterialTheme(
            colorScheme = if (isDark) DarkColors else LightColors,
            content = content
        )
    }
}
