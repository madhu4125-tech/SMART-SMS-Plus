package com.smartsmsplus.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.smartsmsplus.domain.model.ThemeMode

data class ExtraColors(
    val bubbleIn: Color,
    val bubbleOut: Color,
    val isDark: Boolean
)

val LocalExtraColors = staticCompositionLocalOf {
    ExtraColors(
        bubbleIn = SmartSmsColors.DarkBubbleIn,
        bubbleOut = SmartSmsColors.DarkBubbleOut,
        isDark = true
    )
}

private val AmoledDarkScheme = darkColorScheme(
    primary = SmartSmsColors.DarkPrimaryAccent,
    onPrimary = Color(0xFF001C3A),
    primaryContainer = Color(0xFF162E47),
    onPrimaryContainer = Color(0xFFD7E7FF),
    background = SmartSmsColors.DarkBackground,
    onBackground = SmartSmsColors.DarkTextPrimary,
    surface = SmartSmsColors.DarkBackground,
    onSurface = SmartSmsColors.DarkTextPrimary,
    surfaceVariant = SmartSmsColors.DarkSurfaceContainer,
    onSurfaceVariant = SmartSmsColors.DarkTextSecondary,
    surfaceContainer = SmartSmsColors.DarkSurfaceContainer,
    surfaceContainerHigh = SmartSmsColors.DarkBubbleIn,
    outlineVariant = SmartSmsColors.DarkOutlineSubtle
)

private val CleanLightScheme = lightColorScheme(
    primary = SmartSmsColors.LightPrimaryAccent,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCEBFF),
    onPrimaryContainer = Color(0xFF1456A8),
    background = SmartSmsColors.LightBackground,
    onBackground = SmartSmsColors.LightTextPrimary,
    surface = SmartSmsColors.LightBackground,
    onSurface = SmartSmsColors.LightTextPrimary,
    surfaceVariant = SmartSmsColors.LightSurfaceContainer,
    onSurfaceVariant = SmartSmsColors.LightTextSecondary,
    surfaceContainer = SmartSmsColors.LightSurfaceContainer,
    surfaceContainerHigh = SmartSmsColors.LightSurfaceContainer,
    outlineVariant = SmartSmsColors.LightOutlineSubtle
)

@Composable
fun SmartSmsTheme(
    themeMode: ThemeMode = ThemeMode.DARK,
    useDynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val isDark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
    }

    val context = LocalContext.current
    val colorScheme = when {
        useDynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (isDark) {
                // Keep pure AMOLED black background even when Material You accent is enabled.
                dynamicDarkColorScheme(context).copy(
                    background = SmartSmsColors.DarkBackground,
                    surface = SmartSmsColors.DarkBackground
                )
            } else {
                dynamicLightColorScheme(context)
            }
        }
        isDark -> AmoledDarkScheme
        else -> CleanLightScheme
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            window.statusBarColor = Color.Transparent.toArgb()
            window.navigationBarColor = Color.Transparent.toArgb()
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !isDark
            controller.isAppearanceLightNavigationBars = !isDark
        }
    }

    val extras = ExtraColors(
        bubbleIn = if (isDark) SmartSmsColors.DarkBubbleIn else SmartSmsColors.LightBubbleIn,
        bubbleOut = if (isDark) SmartSmsColors.DarkBubbleOut else SmartSmsColors.LightBubbleOut,
        isDark = isDark
    )

    CompositionLocalProvider(LocalExtraColors provides extras) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = SmartSmsTypography,
            content = content
        )
    }
}
