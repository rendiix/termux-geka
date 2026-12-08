package com.termux.app.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import com.termux.app.extrakeys.ExtraKeysRepository
import com.termux.app.ui.extrakeys.ExtraKeysEditorScreen
import com.termux.app.ui.extrakeys.ExtraKeysEditorViewModel
import com.termux.app.ui.theme.TermuxTheme
import com.termux.shared.termux.extrakeys.ExtraKeysConstants
import com.termux.shared.termux.extrakeys.ExtraKeysInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.nio.charset.StandardCharsets

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class ExtraKeysEditorUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun catalogAddF12_editSwipeUpMacro_dragReorder_andSave() {
        val propsFile = tempFolder.newFile("termux.properties")
        propsFile.writeText(
            """extra-keys = [["ESC","TAB","CTRL"]]""" + "\n",
            StandardCharsets.UTF_8
        )

        val repo = ExtraKeysRepository(
            context = null,
            primaryPropertiesFile = propsFile,
            candidatePropertiesFiles = listOf(propsFile.absolutePath)
        )
        val viewModel = ExtraKeysEditorViewModel(repo)
        var navigatedBack = false

        composeRule.setContent {
            TermuxTheme(darkTheme = true, dynamicColor = false) {
                ExtraKeysEditorScreen(
                    viewModel = viewModel,
                    onNavigateBack = { navigatedBack = true }
                )
            }
        }

        // Default active category shows F1..F12
        composeRule.onNodeWithTag("catalog_key_F1").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("catalog_key_F12").performScrollTo().assertIsDisplayed()

        // Tap F12 in catalog -> adds to row 0 (now ESC, TAB, CTRL, F12)
        composeRule.onNodeWithTag("catalog_key_F12").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("ESC", "TAB", "CTRL", "F12"), viewModel.uiState.value.rows[0].map { it.tap.value })

        // Drag F12 (grid_key_0_3) after long press past ESC's left edge to move it to index 0
        composeRule.onNodeWithTag("grid_key_0_3").performScrollTo()
        composeRule.waitForIdle()
        val escBounds = composeRule.onNodeWithTag("grid_key_0_0").fetchSemanticsNode().boundsInRoot
        val f12Bounds = composeRule.onNodeWithTag("grid_key_0_3").fetchSemanticsNode().boundsInRoot
        val totalDx = escBounds.left - f12Bounds.center.x
        composeRule.onNodeWithTag("grid_key_0_3").performTouchInput {
            down(center)
            move(delayMillis = viewConfiguration.longPressTimeoutMillis + 150L)
            val steps = 8
            repeat(steps) {
                moveBy(Offset(totalDx / steps, 0f), delayMillis = 16L)
            }
            up()
        }
        composeRule.waitForIdle()
        val reordered = viewModel.uiState.value.rows[0].map { it.tap.value }
        assertEquals("Expected F12 at index 0, got $reordered", "F12", reordered.first())

        // Open macro editor for currently selected key (F12), enable swipe-up macro via preset
        composeRule.onNodeWithTag("edit_macro_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("swipe_enable_switch").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("swipe_preset_Tmux Detach").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("macro_apply_button").performClick()
        composeRule.waitForIdle()

        // Verify category switching works cleanly before saving & navigating back
        composeRule.onNodeWithTag("category_SYMBOLS").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Pipe").performScrollTo().assertIsDisplayed()

        // Save to disk & verify persisted properties + ExtraKeysInfo validity
        composeRule.onNodeWithTag("save_extra_keys").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            ShadowLooper.idleMainLooper()
            navigatedBack
        }
        composeRule.waitForIdle()

        assertTrue(navigatedBack)
        val reloaded = repo.loadConfig()
        val f12 = reloaded.rows.flatten().first { it.tap.value == "F12" }
        assertEquals("CTRL b d", f12.popup?.value)
        assertTrue(f12.popup?.isMacro == true)
        assertEquals("detach", f12.popup?.display)

        val savedProps = propsFile.readText(StandardCharsets.UTF_8)
        assertTrue(savedProps.contains("extra-keys ="))
        // Confirm runtime parser parses what was saved
        val rawJson = com.termux.app.extrakeys.ExtraKeysConfigSerializer.toJson(viewModel.uiState.value.rows)
        val info = ExtraKeysInfo(rawJson, "default", ExtraKeysConstants.CONTROL_CHARS_ALIASES)
        assertTrue(info.matrix[0].any { it.key == "F12" && it.popup?.key == "CTRL b d" })
    }

    @Test
    fun customMacroDialog_chainsTermuxActionAndFunctionKeys_andAppliesTapPreset() {
        val propsFile = tempFolder.newFile("termux.properties")
        propsFile.writeText(
            """extra-keys = [["ESC","TAB"]]""" + "\n",
            StandardCharsets.UTF_8
        )

        val repo = ExtraKeysRepository(
            context = null,
            primaryPropertiesFile = propsFile,
            candidatePropertiesFiles = listOf(propsFile.absolutePath)
        )
        val viewModel = ExtraKeysEditorViewModel(repo)

        composeRule.setContent {
            TermuxTheme(darkTheme = true, dynamicColor = false) {
                ExtraKeysEditorScreen(
                    viewModel = viewModel,
                    onNavigateBack = {}
                )
            }
        }

        // Open custom macro dialog (opens on KEYS tab) and chain Termux action (PASTE) + ENTER
        composeRule.onNodeWithTag("custom_key_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("builder_group_TERMUX").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("builder_key_PASTE").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("builder_group_MODIFIERS").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("builder_key_ENTER").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("macro_token_0").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("macro_token_1").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("source_tab_manual").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tap_value_input").performScrollTo().assertTextContains("PASTE ENTER")
        composeRule.onNodeWithTag("macro_apply_button").performClick()
        composeRule.waitForIdle()

        val pastedEnterKey = viewModel.uiState.value.rows[0].last()
        assertEquals("PASTE ENTER", pastedEnterKey.tap.value)
        assertTrue(pastedEnterKey.tap.isMacro)

        // Open custom macro dialog again, chain CTRL + F5, then test Tap preset
        composeRule.onNodeWithTag("custom_key_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("builder_group_MODIFIERS").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("builder_key_CTRL").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("builder_group_FUNCTION").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("builder_key_F5").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("macro_token_0").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("macro_token_1").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("macro_apply_button").performClick()
        composeRule.waitForIdle()

        val ctrlF5Key = viewModel.uiState.value.rows[0].last()
        assertEquals("CTRL F5", ctrlF5Key.tap.value)
        assertTrue(ctrlF5Key.tap.isMacro)

        // Edit existing key via Tap preset
        composeRule.onNodeWithTag("edit_macro_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tap_preset_Ctrl+C (^C)").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("macro_apply_button").performClick()
        composeRule.waitForIdle()

        val updatedKey = viewModel.uiState.value.rows[0].last()
        assertEquals("CTRL c", updatedKey.tap.value)
        assertEquals("^C", updatedKey.tap.display)
        assertTrue(updatedKey.tap.isMacro)

        // Verify main catalog MACROS category tab displays ready-to-use multi-key presets
        composeRule.onNodeWithTag("category_MACROS").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("catalog_key_PASTE ENTER").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("catalog_key_PASTE ENTER").performClick()
        composeRule.waitForIdle()

        val addedFromCatalog = viewModel.uiState.value.rows[0].last()
        assertEquals("PASTE ENTER", addedFromCatalog.tap.value)
        assertTrue(addedFromCatalog.tap.isMacro)
        assertFalse(viewModel.uiState.value.rows[0].isEmpty())
    }
}
