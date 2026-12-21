package com.termux.shared.ui

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.util.concurrent.atomic.AtomicBoolean
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.termux.shared.R
import com.termux.shared.theme.NightMode
import com.termux.shared.theme.ThemeUtils

val ObsidianFontFamily = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold)
)

val ObsidianTypography = Typography(
    titleLarge = TextStyle(
        fontFamily = ObsidianFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        letterSpacing = (-0.4).sp
    ),
    titleMedium = TextStyle(
        fontFamily = ObsidianFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 17.sp,
        lineHeight = 23.sp,
        letterSpacing = (-0.3).sp
    ),
    titleSmall = TextStyle(
        fontFamily = ObsidianFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        letterSpacing = (-0.2).sp
    ),
    bodyLarge = TextStyle(
        fontFamily = ObsidianFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp,
        letterSpacing = (-0.15).sp
    ),
    bodyMedium = TextStyle(
        fontFamily = ObsidianFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 21.sp,
        letterSpacing = (-0.1).sp
    ),
    bodySmall = TextStyle(
        fontFamily = ObsidianFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 12.5.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.sp
    ),
    labelLarge = TextStyle(
        fontFamily = ObsidianFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 18.sp,
        letterSpacing = (-0.1).sp
    ),
    labelMedium = TextStyle(
        fontFamily = ObsidianFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.sp
    ),
    labelSmall = TextStyle(
        fontFamily = ObsidianFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.1.sp
    )
)

val SharedDarkColorScheme = darkColorScheme(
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

val SharedLightColorScheme = lightColorScheme(
    primary = Color(0xFF09090B),
    onPrimary = Color(0xFFFAFAFA),
    primaryContainer = Color(0xFFE4E4E7),
    onPrimaryContainer = Color(0xFF09090B),
    secondary = Color(0xFF15803D),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE6E6EA),
    onSecondaryContainer = Color(0xFF18181B),
    tertiary = Color(0xFFB45309),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFEF3C7),
    onTertiaryContainer = Color(0xFF78350F),
    background = Color(0xFFFAFAFA),
    onBackground = Color(0xFF09090B),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF09090B),
    surfaceVariant = Color(0xFFEEEEF1),
    onSurfaceVariant = Color(0xFF52525B),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF3F3F5),
    surfaceContainer = Color(0xFFEEEEF1),
    surfaceContainerHigh = Color(0xFFE4E4E7),
    surfaceContainerHighest = Color(0xFFD8D8DC),
    outline = Color(0xFFA1A1AA),
    outlineVariant = Color(0xFFD4D4D8)
)

val SharedExpressiveShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(16.dp)
)

fun isSharedDarkThemeActive(configuration: Configuration, context: Context? = null): Boolean {
    return when (NightMode.getAppNightMode()) {
        NightMode.TRUE -> true
        NightMode.FALSE -> false
        NightMode.SYSTEM -> ThemeUtils.resolveSystemDarkTheme(configuration, context)
    }
}

@Composable
fun rememberObservedAppNightMode(): NightMode {
    var mode by remember { mutableStateOf(NightMode.getAppNightMode()) }
    DisposableEffect(Unit) {
        val disposed = AtomicBoolean(false)
        val mainLooper = Looper.getMainLooper()
        val mainHandler = Handler(mainLooper)
        val update = Runnable {
            if (!disposed.get()) {
                mode = NightMode.getAppNightMode()
            }
        }
        val listener = Runnable {
            if (Looper.myLooper() == mainLooper) {
                update.run()
            } else {
                mainHandler.post(update)
            }
        }
        NightMode.addAppNightModeListener(listener)
        mode = NightMode.getAppNightMode()
        onDispose {
            disposed.set(true)
            mainHandler.removeCallbacks(update)
            NightMode.removeAppNightModeListener(listener)
        }
    }
    return mode
}

@Composable
fun shouldUseSharedDarkTheme(nightModeName: String? = null): Boolean {
    val effectiveMode = if (nightModeName != null) {
        NightMode.modeOf(nightModeName, NightMode.SYSTEM)
    } else {
        rememberObservedAppNightMode()
    }
    return when (effectiveMode) {
        NightMode.TRUE -> true
        NightMode.FALSE -> false
        NightMode.SYSTEM -> ThemeUtils.resolveSystemDarkTheme(
            LocalConfiguration.current,
            LocalContext.current
        )
    }
}

@Composable
fun SharedTermuxTheme(
    darkTheme: Boolean = shouldUseSharedDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            remember(context, darkTheme) {
                if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            }
        }
        darkTheme -> SharedDarkColorScheme
        else -> SharedLightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        shapes = SharedExpressiveShapes,
        typography = ObsidianTypography,
        content = content
    )
}
