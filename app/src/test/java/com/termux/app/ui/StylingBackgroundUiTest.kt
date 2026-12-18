package com.termux.app.ui

import android.app.Application
import android.net.Uri
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import com.termux.app.activities.TermuxStylingActivity
import com.termux.app.styling.StylingTab
import com.termux.app.styling.TermuxBackgroundRepository
import com.termux.app.styling.TermuxStylingRepository
import com.termux.app.ui.settings.TermuxCorePreferencesState
import com.termux.app.ui.settings.TermuxExpressiveSettingsScreen
import com.termux.app.ui.settings.TermuxSettingsCallbacks
import com.termux.app.ui.settings.TermuxSettingsNavigationCallbacks
import com.termux.app.ui.settings.TermuxSettingsUiState
import com.termux.app.ui.styling.TermuxExpressiveStylingScreen
import com.termux.app.ui.styling.TermuxStylingViewModel
import com.termux.app.ui.theme.TermuxTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowLooper
import java.io.File

@RunWith(RobolectricTestRunner::class)
class StylingBackgroundUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun stylingScreen_backgroundTabOpacityAndPortraitLandscapeControlsWork() {
        val app: Application = RuntimeEnvironment.getApplication()
        val vm = TermuxStylingViewModel(app)
        val deadline = System.currentTimeMillis() + 5000L
        while (vm.uiState.value.isLoading && System.currentTimeMillis() < deadline) {
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            Thread.sleep(20)
        }
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()

        composeRule.setContent {
            TermuxTheme(darkTheme = true, dynamicColor = false) {
                TermuxExpressiveStylingScreen(
                    viewModel = vm,
                    onNavigateBack = {}
                )
            }
        }

        composeRule.waitForIdle()
        // Switch to Background tab
        composeRule.onNodeWithText("Background").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(StylingTab.BACKGROUND, vm.uiState.value.selectedTab)

        composeRule.onNodeWithText("Background Opacity").assertIsDisplayed()
        composeRule.onNodeWithText("Portrait Picture").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Landscape Picture").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Applies once across the full terminal canvas (not repeated per split pane)")
            .performScrollTo()
            .assertIsDisplayed()

        // Tap 50% opacity preset chip
        composeRule.onNodeWithText("50%").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(50, vm.uiState.value.backgroundState.opacityPercent)

        // Open Reset dialog -> Reset Background & Opacity option is present with clean 100% (not 100%%)
        composeRule.onNodeWithContentDescription("Reset to defaults").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Clear pictures & set 100% opacity").assertIsDisplayed()
        composeRule.onNodeWithText("Reset Background & Opacity").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        val resetDeadline = System.currentTimeMillis() + 3000L
        while (vm.uiState.value.backgroundState.opacityPercent != 100 && System.currentTimeMillis() < resetDeadline) {
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            Thread.sleep(20)
        }
        assertEquals(100, vm.uiState.value.backgroundState.opacityPercent)
    }

    @Test
    fun stylingScreen_searchingColorsDoesNotHideFontsOrImportAction() {
        val app: Application = RuntimeEnvironment.getApplication()
        val vm = TermuxStylingViewModel(app)
        val deadline = System.currentTimeMillis() + 5000L
        while (vm.uiState.value.isLoading && System.currentTimeMillis() < deadline) {
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            Thread.sleep(20)
        }
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()

        composeRule.setContent {
            TermuxTheme(darkTheme = true, dynamicColor = false) {
                TermuxExpressiveStylingScreen(
                    viewModel = vm,
                    onNavigateBack = {}
                )
            }
        }

        // Simulate searching for a color scheme that doesn't match the bundled JetBrains font
        vm.updateSearch("dracula")
        Thread.sleep(150)
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        composeRule.waitForIdle()

        // Switch to Fonts tab: default font (preview + list row) and Import Custom Font action must still be visible!
        vm.selectTab(StylingTab.FONTS)
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("Default (JetBrains Mono Nerd)").assertCountEquals(2)
        composeRule.onNodeWithText("Import Custom Font (.ttf / .otf)").assertIsDisplayed()

        // Initial tab guard must NOT override user's tab selection on simulated recreation
        vm.applyInitialTabIfUnset(StylingTab.BACKGROUND)
        assertEquals(StylingTab.FONTS, vm.uiState.value.selectedTab)
    }

    @Test
    fun appearanceSettings_exposesThemeFontAndBackgroundSummaryAndNavigation() {
        var openedStyling = false
        var openedBackground = false

        composeRule.setContent {
            TermuxTheme(darkTheme = true, dynamicColor = false) {
                TermuxExpressiveSettingsScreen(
                    appVersion = "0.118.0",
                    uiState = TermuxSettingsUiState(
                        corePrefs = TermuxCorePreferencesState(
                            backgroundOpacityPercent = 75,
                            hasPortraitBackground = true,
                            hasLandscapeBackground = true
                        )
                    ),
                    callbacks = TermuxSettingsCallbacks(
                        navigation = TermuxSettingsNavigationCallbacks(
                            onOpenStyling = { openedStyling = true },
                            onOpenBackgroundStyling = { openedBackground = true }
                        )
                    )
                )
            }
        }

        composeRule.onNodeWithText("Appearance & Terminal").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Theme, Font & Background").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("75% opacity • Portrait & Landscape").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Background Picture & Opacity").performScrollTo().performClick()
        assertTrue(openedBackground)

        composeRule.onNodeWithText("Theme & Font").performScrollTo().performClick()
        assertTrue(openedStyling)
    }

    @Test
    fun mainSettings_exposesDirectBackgroundShortcutWithSummary() {
        var openedBackground = false

        composeRule.setContent {
            TermuxTheme(darkTheme = true, dynamicColor = false) {
                TermuxExpressiveSettingsScreen(
                    appVersion = "0.118.0",
                    uiState = TermuxSettingsUiState(
                        corePrefs = TermuxCorePreferencesState(
                            backgroundOpacityPercent = 75,
                            hasPortraitBackground = true,
                            hasLandscapeBackground = true
                        )
                    ),
                    callbacks = TermuxSettingsCallbacks(
                        navigation = TermuxSettingsNavigationCallbacks(
                            onOpenBackgroundStyling = { openedBackground = true }
                        )
                    )
                )
            }
        }

        composeRule.onNodeWithText("75% opacity • Portrait & Landscape").assertIsDisplayed()
        composeRule.onNodeWithText("Background Picture & Opacity").assertIsDisplayed().performClick()
        assertTrue(openedBackground)
    }

    @Test
    fun stylingActivityIntent_parsesInitialTabs() {
        val ctx = RuntimeEnvironment.getApplication()
        val bgIntent = TermuxStylingActivity.newIntent(ctx, StylingTab.BACKGROUND)
        assertEquals(
            StylingTab.BACKGROUND,
            TermuxStylingActivity.parseInitialTab(bgIntent.getStringExtra(TermuxStylingActivity.EXTRA_INITIAL_TAB))
        )
        val fontIntent = TermuxStylingActivity.newIntent(ctx, StylingTab.FONTS)
        assertEquals(
            StylingTab.FONTS,
            TermuxStylingActivity.parseInitialTab(fontIntent.getStringExtra(TermuxStylingActivity.EXTRA_INITIAL_TAB))
        )
        assertEquals(null, TermuxStylingActivity.parseInitialTab("unknown"))
    }

    @Test
    fun stylingScreen_colorsTabShowsCustomActiveRowAndImportColorAction() {
        val app: Application = RuntimeEnvironment.getApplication()
        val termuxDir = tempFolder.newFolder("styling-custom-color-ui")
        val stylingRepo = TermuxStylingRepository(app, termuxDir)
        val bgRepo = TermuxBackgroundRepository(app, termuxDir)
        val customColorFile = File(tempFolder.root, "my-custom.properties").apply {
            writeText("background=#121314\nforeground=#E1E2E3\ncursor=#00FFAA\n")
        }
        val vm = TermuxStylingViewModel(app, stylingRepo, bgRepo)
        val deadline = System.currentTimeMillis() + 5000L
        while (vm.uiState.value.isLoading && System.currentTimeMillis() < deadline) {
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            Thread.sleep(20)
        }
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()

        vm.importCustomColorScheme(Uri.fromFile(customColorFile))
        val importDeadline = System.currentTimeMillis() + 5000L
        while (vm.uiState.value.activeColorId != com.termux.app.styling.STYLING_CUSTOM_ID
            && System.currentTimeMillis() < importDeadline
        ) {
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            Thread.sleep(20)
        }
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        assertEquals(com.termux.app.styling.STYLING_CUSTOM_ID, vm.uiState.value.activeColorId)

        // Filter down to a narrow match so the Import Color Theme action row is immediately visible in LazyColumn
        vm.updateSearch("dracula")
        val searchDeadline = System.currentTimeMillis() + 5000L
        while (vm.uiState.value.filteredColors.size > 3 && System.currentTimeMillis() < searchDeadline) {
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            Thread.sleep(20)
        }
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()

        composeRule.setContent {
            TermuxTheme(darkTheme = true, dynamicColor = false) {
                TermuxExpressiveStylingScreen(
                    viewModel = vm,
                    onNavigateBack = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText("Custom (colors.properties)").assertIsDisplayed()
        composeRule.onNode(hasScrollToIndexAction())
            .performScrollToNode(hasText("Import Color Theme (.properties)"))
        composeRule.onNodeWithText("Import Color Theme (.properties)").assertIsDisplayed()
    }
}
