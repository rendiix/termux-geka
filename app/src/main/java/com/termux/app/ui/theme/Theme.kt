package com.termux.app.ui.theme

import android.content.res.Configuration
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.termux.shared.theme.NightMode
import com.termux.shared.ui.ObsidianTypography

// Dark Obsidian Material 3 Palette for Termux
private val TermuxDarkColorScheme = darkColorScheme(
    primary = Color(0xFFFAFAFA),
    onPrimary = Color(0xFF09090B),
    primaryContainer = Color(0xFF27272A),
    onPrimaryContainer = Color(0xFFFAFAFA),
    secondary = Color(0xFF22C55E),
    onSecondary = Color(0xFF052E16),
    secondaryContainer = Color(0xFF18181B),
    onSecondaryContainer = Color(0xFFE4E4E7),
    tertiary = Color(0xFFF59E0B),
    onTertiary = Color(0xFF1C1917),
    tertiaryContainer = Color(0xFF272013),
    onTertiaryContainer = Color(0xFFFDE68A),
    error = Color(0xFFEF4444),
    onError = Color(0xFFFAFAFA),
    errorContainer = Color(0xFF2A1215),
    onErrorContainer = Color(0xFFFCA5A5),
    background = Color(0xFF000000),
    onBackground = Color(0xFFFAFAFA),
    surface = Color(0xFF0C0C0F),
    onSurface = Color(0xFFFAFAFA),
    surfaceVariant = Color(0xFF18181B),
    onSurfaceVariant = Color(0xFFA1A1AA),
    surfaceDim = Color(0xFF0C0C0F),
    surfaceBright = Color(0xFF27272A),
    surfaceContainerLowest = Color(0xFF050507),
    surfaceContainerLow = Color(0xFF0C0C0F),
    surfaceContainer = Color(0xFF121215),
    surfaceContainerHigh = Color(0xFF18181B),
    surfaceContainerHighest = Color(0xFF27272A),
    outline = Color(0xFF3F3F46),
    outlineVariant = Color(0xFF27272A),
    inverseSurface = Color(0xFFFAFAFA),
    inverseOnSurface = Color(0xFF09090B),
    inversePrimary = Color(0xFF18181B),
    scrim = Color(0xFF000000)
)

private val TermuxLightColorScheme = lightColorScheme(
    primary = Color(0xFF09090B),
    onPrimary = Color(0xFFFAFAFA),
    primaryContainer = Color(0xFFE4E4E7),
    onPrimaryContainer = Color(0xFF09090B),
    secondary = Color(0xFF16A34A),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFF4F4F5),
    onSecondaryContainer = Color(0xFF18181B),
    background = Color(0xFFFAFAFA),
    onBackground = Color(0xFF09090B),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF09090B),
    surfaceVariant = Color(0xFFF4F4F5),
    onSurfaceVariant = Color(0xFF52525B),
    surfaceContainer = Color(0xFFF4F4F5),
    surfaceContainerHigh = Color(0xFFE4E4E7),
    outline = Color(0xFFA1A1AA),
    outlineVariant = Color(0xFFE4E4E7)
)

// Crisp Obsidian Shapes
val TermuxExpressiveShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(16.dp)
)

fun isTermuxDarkThemeActive(configuration: Configuration): Boolean {
    return when (NightMode.getAppNightMode()) {
        NightMode.TRUE -> true
        NightMode.FALSE -> false
        NightMode.SYSTEM -> (configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }
}

@Composable
fun shouldUseTermuxDarkTheme(): Boolean {
    return when (NightMode.getAppNightMode()) {
        NightMode.TRUE -> true
        NightMode.FALSE -> false
        NightMode.SYSTEM -> isSystemInDarkTheme()
    }
}

@Composable
fun TermuxTheme(
    darkTheme: Boolean = shouldUseTermuxDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            androidx.compose.runtime.remember(context, darkTheme) {
                if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            }
        }
        darkTheme -> TermuxDarkColorScheme
        else -> TermuxLightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        shapes = TermuxExpressiveShapes,
        typography = ObsidianTypography,
        content = content
    )
}
