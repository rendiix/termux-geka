package com.termux.app.activities

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import com.termux.app.styling.StylingTab
import com.termux.app.ui.styling.TermuxExpressiveStylingScreen
import com.termux.app.ui.styling.TermuxStylingViewModel
import com.termux.app.ui.theme.TermuxTheme
import com.termux.app.ui.theme.isTermuxDarkThemeActive
import com.termux.app.ui.theme.shouldUseTermuxDarkTheme
import com.termux.shared.ui.ExpressiveToastHost

class TermuxStylingActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val initialDark = isTermuxDarkThemeActive(resources.configuration)
        val initialStyle = if (initialDark) {
            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        } else {
            SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        }
        enableEdgeToEdge(statusBarStyle = initialStyle, navigationBarStyle = initialStyle)

        val initialTab = parseInitialTab(intent?.getStringExtra(EXTRA_INITIAL_TAB))

        setContent {
            val darkTheme = shouldUseTermuxDarkTheme()
            LaunchedEffect(darkTheme) {
                val style = if (darkTheme) {
                    SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }

            val viewModel: TermuxStylingViewModel = viewModel()
            LaunchedEffect(initialTab) {
                viewModel.applyInitialTabIfUnset(initialTab)
            }
            TermuxTheme(darkTheme = darkTheme) {
                Box(modifier = Modifier.fillMaxSize()) {
                    TermuxExpressiveStylingScreen(
                        viewModel = viewModel,
                        onNavigateBack = { finish() }
                    )
                    ExpressiveToastHost()
                }
            }
        }
    }

    companion object {
        const val EXTRA_INITIAL_TAB = "extra_initial_tab"
        const val TAB_COLORS = "colors"
        const val TAB_FONTS = "fonts"
        const val TAB_BACKGROUND = "background"

        @JvmStatic
        fun newIntent(context: Context, initialTab: StylingTab? = null): Intent =
            Intent(context, TermuxStylingActivity::class.java).apply {
                when (initialTab) {
                    StylingTab.COLORS -> putExtra(EXTRA_INITIAL_TAB, TAB_COLORS)
                    StylingTab.FONTS -> putExtra(EXTRA_INITIAL_TAB, TAB_FONTS)
                    StylingTab.BACKGROUND -> putExtra(EXTRA_INITIAL_TAB, TAB_BACKGROUND)
                    null -> Unit
                }
            }

        internal fun parseInitialTab(raw: String?): StylingTab? = when (raw) {
            TAB_COLORS -> StylingTab.COLORS
            TAB_FONTS -> StylingTab.FONTS
            TAB_BACKGROUND -> StylingTab.BACKGROUND
            else -> null
        }
    }
}
