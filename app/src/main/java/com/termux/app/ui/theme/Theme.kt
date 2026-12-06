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

// OLED-friendly Material 3 Expressive Dark Palette for Termux
private val TermuxDarkColorScheme = darkColorScheme(
    primary = Color(0xFF80D4FF),
    onPrimary = Color(0xFF003548),
    primaryContainer = Color(0xFF004D67),
    onPrimaryContainer = Color(0xFFBAEAFF),
    secondary = Color(0xFF56D69F),
    onSecondary = Color(0xFF003822),
    secondaryContainer = Color(0xFF005234),
    onSecondaryContainer = Color(0xFF75F3BA),
    tertiary = Color(0xFFFFB74D),
    onTertiary = Color(0xFF452B00),
    background = Color(0xFF000000), // Pure OLED black for terminal backdrop
    surface = Color(0xFF0D1117),    // High-contrast container
    surfaceContainer = Color(0xFF161B22),
    surfaceContainerHigh = Color(0xFF21262D),
    onBackground = Color(0xFFE6EDF3),
    onSurface = Color(0xFFE6EDF3),
    outline = Color(0xFF30363D),
    outlineVariant = Color(0xFF21262D)
)

private val TermuxLightColorScheme = lightColorScheme(
    primary = Color(0xFF00678A),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFBAEAFF),
    onPrimaryContainer = Color(0xFF001F2B),
    secondary = Color(0xFF006C47),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFF75F3BA),
    onSecondaryContainer = Color(0xFF002113),
    background = Color(0xFFFAFAFA),
    surface = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFF0F2F5),
    onBackground = Color(0xFF1A1C1E),
    onSurface = Color(0xFF1A1C1E)
)

// Material 3 Expressive Shapes (Squircle & Pills)
val TermuxExpressiveShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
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
    dynamicColor: Boolean = true,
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
        content = content
    )
}
