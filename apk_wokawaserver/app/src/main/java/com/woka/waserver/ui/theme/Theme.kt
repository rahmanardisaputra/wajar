package com.woka.waserver.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkColorScheme = darkColorScheme(
    primary = EmeraldPrimaryDark,
    onPrimary = Color(0xFF022C22),
    primaryContainer = EmeraldContainerDark,
    onPrimaryContainer = EmeraldOnContainerDark,
    secondary = EmeraldAccent,
    background = SurfaceDark,
    surface = CardDark,
    surfaceVariant = Color(0xFF1F2B28),
    onBackground = Color(0xFFE6F0ED),
    onSurface = Color(0xFFE6F0ED),
    onSurfaceVariant = Color(0xFF9EB3AD),
    error = Color(0xFFF87171)
)

private val LightColorScheme = lightColorScheme(
    primary = EmeraldPrimary,
    onPrimary = Color.White,
    primaryContainer = EmeraldContainerLight,
    onPrimaryContainer = EmeraldOnContainerLight,
    secondary = EmeraldSecondary,
    background = SurfaceLight,
    surface = CardLight,
    surfaceVariant = Color(0xFFEAF1EE),
    onBackground = Color(0xFF111C19),
    onSurface = Color(0xFF111C19),
    onSurfaceVariant = Color(0xFF4F645E),
    error = StatusRed
)

@Composable
fun WokaWaServerTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}
