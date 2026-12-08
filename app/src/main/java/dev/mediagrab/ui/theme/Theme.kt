package dev.mediagrab.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Teal = Color(0xFF2F6D5F)
private val TealLight = Color(0xFF7FD8C4)
private val Sand = Color(0xFFF4A261)
private val Ink = Color(0xFF17211F)

private val LightColors = lightColorScheme(
    primary = Teal,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD3F0E7),
    onPrimaryContainer = Color(0xFF08201B),
    secondary = Sand,
    onSecondary = Color(0xFF2A1400),
    secondaryContainer = Color(0xFFFFE0C2),
    onSecondaryContainer = Color(0xFF2A1400),
    surface = Color(0xFFFBFDFB),
    onSurface = Ink,
    surfaceVariant = Color(0xFFE3EAE7),
    onSurfaceVariant = Color(0xFF43514D),
    error = Color(0xFFB3261E),
)

private val DarkColors = darkColorScheme(
    primary = TealLight,
    onPrimary = Color(0xFF00382E),
    primaryContainer = Color(0xFF17530F),
    onPrimaryContainer = Color(0xFFA9F2DF),
    secondary = Color(0xFFFFB77C),
    onSecondary = Color(0xFF472A00),
    surface = Color(0xFF0F1514),
    onSurface = Color(0xFFE1E3E0),
    surfaceVariant = Color(0xFF3F4945),
    onSurfaceVariant = Color(0xFFBEC9C4),
)

@Composable
fun MediaGrabTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = MaterialTheme.typography,
        content = content,
    )
}
