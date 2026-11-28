package com.offlinelisten.booktts.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

private val LightScheme = lightColorScheme(
    primary = androidx.compose.ui.graphics.Color(0xFF1F6FEB),
    onPrimary = androidx.compose.ui.graphics.Color.White,
    secondary = androidx.compose.ui.graphics.Color(0xFF00A884),
    background = androidx.compose.ui.graphics.Color(0xFFF7F8FA),
    surface = androidx.compose.ui.graphics.Color.White
)

private val DarkScheme = darkColorScheme(
    primary = androidx.compose.ui.graphics.Color(0xFF6BA6FF),
    onPrimary = androidx.compose.ui.graphics.Color(0xFF06264F),
    secondary = androidx.compose.ui.graphics.Color(0xFF4FD1A5),
    background = androidx.compose.ui.graphics.Color(0xFF101216),
    surface = androidx.compose.ui.graphics.Color(0xFF1A1C22)
)

@Composable
fun OfflineListenTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkScheme else LightScheme,
        content = content
    )
}
