package com.termux.app.activities

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import com.termux.app.extrakeys.ExtraKeysRepository
import com.termux.app.ui.extrakeys.ExtraKeysEditorScreen
import com.termux.app.ui.extrakeys.ExtraKeysEditorViewModel
import com.termux.app.ui.theme.TermuxTheme
import com.termux.app.ui.theme.isTermuxDarkThemeActive
import com.termux.app.ui.theme.shouldUseTermuxDarkTheme
import com.termux.shared.ui.ExpressiveToastHost

/**
 * Interactive Material 3 Expressive editor for customizing Termux Extra Keys
 * (drag-and-drop grid, keyboard catalog, and swipe-up macro editor).
 */
class ExtraKeysEditorActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val initialDark = isTermuxDarkThemeActive(resources.configuration)
        val initialStyle = if (initialDark) {
            SystemBarStyle.dark(Color.TRANSPARENT)
        } else {
            SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        }
        enableEdgeToEdge(statusBarStyle = initialStyle, navigationBarStyle = initialStyle)

        val repository = ExtraKeysRepository(applicationContext)

        setContent {
            val darkTheme = shouldUseTermuxDarkTheme()
            LaunchedEffect(darkTheme) {
                val style = if (darkTheme) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }

            val factory = remember(repository) { ExtraKeysEditorViewModel.Factory(repository) }
            val viewModel: ExtraKeysEditorViewModel = viewModel(factory = factory)
            TermuxTheme(darkTheme = darkTheme) {
                Box(modifier = Modifier.fillMaxSize()) {
                    ExtraKeysEditorScreen(
                        viewModel = viewModel,
                        onNavigateBack = { finish() }
                    )
                    ExpressiveToastHost()
                }
            }
        }
    }
}
