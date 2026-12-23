package ie.semyon.franken

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Dark = darkColorScheme(
    primary = Color(0xFF3DBE7F),
    onPrimary = Color(0xFF00210F),
    primaryContainer = Color(0xFF1F5C3E),
    onPrimaryContainer = Color(0xFFBFF2D4),
    secondary = Color(0xFF9DD3B4),
    secondaryContainer = Color(0xFF214635),
    onSecondaryContainer = Color(0xFFC1F0D4),
    background = Color(0xFF121412),
    onBackground = Color(0xFFE6E8E4),
    surface = Color(0xFF1B1E1B),
    onSurface = Color(0xFFE6E8E4),
    surfaceVariant = Color(0xFF2A2E2A),
    onSurfaceVariant = Color(0xFFBFC5BE),
    surfaceContainer = Color(0xFF1F221F),
    surfaceContainerHigh = Color(0xFF262A26),
    surfaceContainerHighest = Color(0xFF303530),
    outline = Color(0xFF59605A),
    outlineVariant = Color(0xFF3A403B),
    error = Color(0xFFFF8A80),
)

private val Light = lightColorScheme(
    primary = Color(0xFF1F8A5B),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFC6EFD8),
    onPrimaryContainer = Color(0xFF00210F),
    secondary = Color(0xFF3F6B52),
    secondaryContainer = Color(0xFFDCEEE3),
    onSecondaryContainer = Color(0xFF174B31),
    background = Color(0xFFF7F7F5),
    onBackground = Color(0xFF1A1C1A),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1A1C1A),
    surfaceVariant = Color(0xFFECEEEA),
    onSurfaceVariant = Color(0xFF444944),
    surfaceContainer = Color(0xFFF1F2EF),
    surfaceContainerHigh = Color(0xFFEBECE9),
    surfaceContainerHighest = Color(0xFFE4E6E2),
    outline = Color(0xFF747A74),
    outlineVariant = Color(0xFFD5D9D3),
    error = Color(0xFFB3261E),
)

val PrivateTint = Color(0xFF7E57C2)

@Composable
fun FrankenTheme(mode: ThemeMode, content: @Composable (Boolean) -> Unit) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    MaterialTheme(colorScheme = if (dark) Dark else Light) { content(dark) }
}

// stable colour per site for monogram tiles, so no favicon request is ever made
fun siteColor(host: String): Color {
    val palette = listOf(0xFF1F8A5B, 0xFF2D6CDF, 0xFFB5462F, 0xFF8E44AD, 0xFFC27C0E, 0xFF0E8C8C, 0xFF5D6D7E, 0xFFAD1457)
    return Color(palette[(host.hashCode() and 0x7fffffff) % palette.size])
}
