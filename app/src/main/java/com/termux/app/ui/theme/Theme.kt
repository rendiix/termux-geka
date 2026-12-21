package com.termux.app.ui.theme

import android.content.Context
import android.content.res.Configuration
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Composable
import com.termux.shared.ui.SharedExpressiveShapes
import com.termux.shared.ui.SharedTermuxTheme
import com.termux.shared.ui.isSharedDarkThemeActive
import com.termux.shared.ui.shouldUseSharedDarkTheme

// Crisp Obsidian Shapes
val TermuxExpressiveShapes: Shapes = SharedExpressiveShapes

fun isTermuxDarkThemeActive(configuration: Configuration, context: Context? = null): Boolean =
    isSharedDarkThemeActive(configuration, context)

@Composable
fun shouldUseTermuxDarkTheme(nightModeName: String? = null): Boolean =
    shouldUseSharedDarkTheme(nightModeName)

@Composable
fun TermuxTheme(
    darkTheme: Boolean = shouldUseTermuxDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    SharedTermuxTheme(
        darkTheme = darkTheme,
        dynamicColor = dynamicColor,
        content = content
    )
}
