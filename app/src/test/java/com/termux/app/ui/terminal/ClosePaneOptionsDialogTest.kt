package com.termux.app.ui.terminal

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.termux.app.ui.theme.TermuxTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ClosePaneOptionsDialogTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun closePaneOnly_invokesOnlyClosePaneCallbackAndDismiss() {
        var closePaneCount = 0
        var killSessionCount = 0
        var dismissCount = 0

        composeRule.setContent {
            TermuxTheme(darkTheme = true, dynamicColor = false) {
                ClosePaneOptionsDialog(
                    sessionIndex = 2,
                    sessionTitle = "zsh",
                    isRunning = true,
                    onClosePaneOnly = { closePaneCount++ },
                    onCloseAndKillSession = { killSessionCount++ },
                    onDismiss = { dismissCount++ }
                )
            }
        }

        composeRule.onNodeWithText("Close Pane").assertIsDisplayed()
        composeRule.onNodeWithText("Close Only").assertIsDisplayed()
        composeRule.onNodeWithText("Kill Session").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Cancel").assertIsDisplayed()
        composeRule.onAllNodesWithText("#2").assertCountEquals(0)
        composeRule.onAllNodesWithText("Keep session running in background").assertCountEquals(0)
        composeRule.onAllNodesWithText("Terminate process and remove session").assertCountEquals(0)

        composeRule.onNodeWithText("Close Only").performClick()

        assertEquals(1, closePaneCount)
        assertEquals(0, killSessionCount)
        assertEquals(1, dismissCount)
    }

    @Test
    fun closeAndKillSession_invokesKillCallbackAndDismiss() {
        var closePaneCount = 0
        var killSessionCount = 0
        var dismissCount = 0

        composeRule.setContent {
            TermuxTheme(darkTheme = true, dynamicColor = false) {
                ClosePaneOptionsDialog(
                    sessionIndex = 1,
                    sessionTitle = "done",
                    isRunning = false,
                    onClosePaneOnly = { closePaneCount++ },
                    onCloseAndKillSession = { killSessionCount++ },
                    onDismiss = { dismissCount++ }
                )
            }
        }

        composeRule.onNodeWithText("Remove Session").assertIsDisplayed()
        composeRule.onAllNodesWithText("Remove finished session").assertCountEquals(0)

        composeRule.onNodeWithText("Remove Session").performClick()

        assertEquals(0, closePaneCount)
        assertEquals(1, killSessionCount)
        assertEquals(1, dismissCount)
    }

    @Test
    @Config(sdk = [33], qualifiers = "in")
    fun indonesianLocale_rendersTranslatedClosePaneOptions() {
        var dismissCount = 0

        composeRule.setContent {
            TermuxTheme(darkTheme = true, dynamicColor = false) {
                ClosePaneOptionsDialog(
                    sessionIndex = 1,
                    sessionTitle = "Main",
                    isRunning = true,
                    onClosePaneOnly = {},
                    onCloseAndKillSession = {},
                    onDismiss = { dismissCount++ }
                )
            }
        }

        composeRule.onNodeWithText("Tutup Panel").assertIsDisplayed()
        composeRule.onNodeWithText("Tutup Saja").assertIsDisplayed()
        composeRule.onNodeWithText("Hentikan Sesi").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Batal").assertIsDisplayed().performClick()
        assertEquals(1, dismissCount)
        composeRule.onAllNodesWithText("Sesi tetap berjalan di latar belakang").assertCountEquals(0)
        composeRule.onAllNodesWithText("Hentikan proses dan hapus sesi").assertCountEquals(0)
    }
}
