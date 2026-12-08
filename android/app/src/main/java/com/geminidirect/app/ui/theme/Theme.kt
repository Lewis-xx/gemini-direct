package com.geminidirect.app.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

val GeminiGradientColors = listOf(
    Color(0xFF4285F4),
    Color(0xFF9B72CB),
    Color(0xFFD96570)
)

val GeminiSparkleColors = listOf(
    Color(0xFF1BA1E3),
    Color(0xFF4285F4),
    Color(0xFF8B6CE8),
    Color(0xFFD96570)
)

val GeminiGreetingBrush = Brush.linearGradient(GeminiGradientColors)

data class GeminiExtraColors(
    val isDark: Boolean,
    val composerBackground: Color,
    val userBubbleBackground: Color,
    val chipBackground: Color,
    val chipSelectedBackground: Color,
    val chipSelectedContent: Color,
    val codeBackground: Color,
    val codeHeaderBackground: Color,
    val drawerBackground: Color,
    val subtleBorder: Color,
    val mutedText: Color
)

private val DarkExtraColors = GeminiExtraColors(
    isDark = true,
    composerBackground = Color(0xFF1E1F20),
    userBubbleBackground = Color(0xFF282A2C),
    chipBackground = Color(0xFF1E1F20),
    chipSelectedBackground = Color(0xFF004A77),
    chipSelectedContent = Color(0xFFC2E7FF),
    codeBackground = Color(0xFF1E1F20),
    codeHeaderBackground = Color(0xFF282A2C),
    drawerBackground = Color(0xFF1E1F20),
    subtleBorder = Color(0xFF333537),
    mutedText = Color(0xFF9AA0A6)
)

private val LightExtraColors = GeminiExtraColors(
    isDark = false,
    composerBackground = Color(0xFFF0F4F9),
    userBubbleBackground = Color(0xFFE9EEF6),
    chipBackground = Color(0xFFF0F4F9),
    chipSelectedBackground = Color(0xFFD3E3FD),
    chipSelectedContent = Color(0xFF041E49),
    codeBackground = Color(0xFFF0F4F9),
    codeHeaderBackground = Color(0xFFE1E8F2),
    drawerBackground = Color(0xFFF0F4F9),
    subtleBorder = Color(0xFFDDE3EA),
    mutedText = Color(0xFF5F6368)
)

val LocalGeminiColors = staticCompositionLocalOf { DarkExtraColors }

private val GeminiDarkColorScheme = darkColorScheme(
    primary = Color(0xFFA8C7FA),
    onPrimary = Color(0xFF062E6F),
    primaryContainer = Color(0xFF004A77),
    onPrimaryContainer = Color(0xFFC2E7FF),
    secondary = Color(0xFFC2E7FF),
    secondaryContainer = Color(0xFF282A2C),
    onSecondaryContainer = Color(0xFFE3E3E3),
    background = Color(0xFF131314),
    surface = Color(0xFF131314),
    surfaceVariant = Color(0xFF1E1F20),
    surfaceContainerHigh = Color(0xFF282A2C),
    onBackground = Color(0xFFE3E3E3),
    onSurface = Color(0xFFE3E3E3),
    onSurfaceVariant = Color(0xFFC4C7C5),
    outline = Color(0xFF333537),
    error = Color(0xFFF2B8B5),
    errorContainer = Color(0xFF8C1D18),
    onErrorContainer = Color(0xFFF9DEDC)
)

private val GeminiLightColorScheme = lightColorScheme(
    primary = Color(0xFF1A73E8),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD3E3FD),
    onPrimaryContainer = Color(0xFF041E49),
    secondary = Color(0xFF4285F4),
    secondaryContainer = Color(0xFFE9EEF6),
    onSecondaryContainer = Color(0xFF1F1F1F),
    background = Color(0xFFFFFFFF),
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFF0F4F9),
    surfaceContainerHigh = Color(0xFFE9EEF6),
    onBackground = Color(0xFF1F1F1F),
    onSurface = Color(0xFF1F1F1F),
    onSurfaceVariant = Color(0xFF444746),
    outline = Color(0xFFDDE3EA)
)

@Composable
fun GeminiDirectTheme(
    darkModeSetting: String = "system",
    content: @Composable () -> Unit
) {
    val darkTheme = when (darkModeSetting) {
        "dark" -> true
        "light" -> false
        else -> isSystemInDarkTheme()
    }
    val colorScheme = if (darkTheme) GeminiDarkColorScheme else GeminiLightColorScheme
    val extraColors = if (darkTheme) DarkExtraColors else LightExtraColors

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !darkTheme
                controller.isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    CompositionLocalProvider(LocalGeminiColors provides extraColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content
        )
    }
}
