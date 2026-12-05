package com.orbit.productivity.ui.theme

import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp

val Accent = Color(0xFF8B5CF6)
val Completed = Color(0xFF22C55E)
val Danger = Color(0xFFEF4444)
val Border = Color(0xFF2A2A2A)
@Composable
fun OrbitTheme(oled: Boolean = false, content: @Composable () -> Unit) {
    val colors = darkColorScheme(
        primary = Accent, onPrimary = Color(0xFF050505), secondary = Accent,
        primaryContainer = Accent, onPrimaryContainer = Color(0xFF050505),
        secondaryContainer = Color(0xFF141414), onSecondaryContainer = Color.White,
        background = Color(if (oled) 0xFF000000 else 0xFF050505), onBackground = Color.White,
        surface = Color(if (oled) 0xFF080808 else 0xFF0D0D0D), onSurface = Color.White,
        surfaceVariant = Color(0xFF141414), onSurfaceVariant = Color(0xFFB8B8B8),
        surfaceContainer = Color(if (oled) 0xFF080808 else 0xFF0D0D0D),
        surfaceContainerLow = Color(if (oled) 0xFF080808 else 0xFF0D0D0D),
        surfaceContainerHigh = Color(0xFF141414), surfaceContainerHighest = Color(0xFF141414),
        surfaceContainerLowest = Color(if (oled) 0xFF000000 else 0xFF050505), surfaceTint = Color.Transparent,
        outline = Border, error = Danger
    )
    MaterialTheme(colorScheme = colors, typography = Typography(
        headlineLarge = TextStyle(fontSize = 28.sp), titleLarge = TextStyle(fontSize = 18.sp),
        titleMedium = TextStyle(fontSize = 18.sp),
        bodyLarge = TextStyle(fontSize = 16.sp), bodyMedium = TextStyle(fontSize = 14.sp)
    ), content = content)
}
