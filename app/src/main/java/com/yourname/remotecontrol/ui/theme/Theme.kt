package com.yourname.remotecontrol.ui.theme

import android.app.Activity
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

// Chỉ dùng Dark Theme hiện đại - accent đỏ YouTube
private val AppColorScheme = darkColorScheme(
    primary = PurplePrimary,
    onPrimary = WhiteText,
    primaryContainer = PurpleDark,
    onPrimaryContainer = PurpleLight,
    secondary = PurpleVariant,
    onSecondary = WhiteText,
    secondaryContainer = Color(0xFF4D0014),
    onSecondaryContainer = PurpleLight,
    tertiary = Color(0xFFFF6B8A),
    onTertiary = WhiteText,
    background = DarkBackground,
    onBackground = WhiteText,
    surface = DarkSurface,
    onSurface = WhiteText,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = WhiteTextSecondary,
    error = DangerColor,
    onError = WhiteText,
    outline = Color(0xFF3D3D42),
    outlineVariant = Color(0xFF2C2C31)
)

@Composable
fun RemoteControlTheme(
    content: @Composable () -> Unit
) {
    val colorScheme = AppColorScheme

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            window.statusBarColor = DarkBackground.toArgb()
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = false
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}