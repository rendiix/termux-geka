package com.termux.app.ui

import android.view.KeyEvent
import android.view.MotionEvent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.termux.app.ui.terminal.BootstrapErrorDialog
import com.termux.app.ui.terminal.BootstrapProgressDialog
import com.termux.app.ui.terminal.CreateNamedSessionDialog
import com.termux.app.ui.terminal.KillProcessConfirmDialog
import com.termux.app.ui.terminal.LinkPillUiState
import com.termux.app.ui.terminal.LinkTargetFloatingPill
import com.termux.app.ui.terminal.MaxSessionsReachedDialog
import com.termux.app.ui.terminal.ReportIssueConfirmDialog
import com.termux.app.ui.terminal.SelectionPillUiState
import com.termux.app.ui.terminal.TerminalContextBottomSheet
import com.termux.app.ui.terminal.TerminalContextSheetContent
import com.termux.app.ui.terminal.TerminalContextSheetState
import com.termux.app.ui.terminal.TextSelectionFloatingPill
import com.termux.app.ui.terminal.UrlSelectionDialog
import com.termux.app.ui.theme.TermuxTheme
import com.termux.shared.ui.ExpressiveToastHost
import com.termux.shared.ui.TermuxToastBus
import com.termux.shared.ui.ToastTone
import com.termux.terminal.TerminalSession
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class TerminalOverlayUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun textSelectionPill_displaysActionsAndTogglesBlockAndMore() {
        var selectionState by mutableStateOf(
            SelectionPillUiState(
                visible = true,
                hiddenForDrag = false,
                leftPx = 80,
                topPx = 180,
                rightPx = 280,
                bottomPx = 240,
                isMultiLine = false,
                isBlockMode = false
            )
        )
        var copyCount = 0
        var joinCount = 0
        var pasteCount = 0
        var selectLineCount = 0
        var moreCount = 0

        composeRule.setContent {
            TermuxTheme(darkTheme = true, dynamicColor = false) {
                Box(modifier = Modifier.width(420.dp).height(640.dp)) {
                    TextSelectionFloatingPill(
                        state = selectionState,
                        onCopy = { copyCount++ },
                        onCopyJoined = { joinCount++ },
                        onPaste = { pasteCount++ },
                        onSelectLine = { selectLineCount++ },
                        onToggleBlock = {
                            selectionState = selectionState.copy(isBlockMode = !selectionState.isBlockMode)
                        },
                        onMore = { moreCount++ }
                    )
                }
            }
        }

        composeRule.onNodeWithText("Copy").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("Paste").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("Line").assertIsDisplayed().performClick()
        composeRule.onAllNodesWithText("Join").assertCountEquals(0)
        assertEquals(1, copyCount)
        assertEquals(1, pasteCount)
        assertEquals(1, selectLineCount)

        // Toggle block mode & enable multiline
        composeRule.onNodeWithText("Block").performClick()
        selectionState = selectionState.copy(isMultiLine = true)
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Block ✓").assertIsDisplayed()
        composeRule.onNodeWithText("Join").assertIsDisplayed().performClick()
        composeRule.onNodeWithContentDescription("More").performClick()
        assertEquals(1, joinCount)
        assertEquals(1, moreCount)

        // Hidden while handle dragged
        selectionState = selectionState.copy(hiddenForDrag = true)
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("Copy").assertCountEquals(0)
    }

    @Test
    fun linkTargetPill_handlesUrlAndPathModes() {
        var linkState by mutableStateOf<LinkPillUiState?>(
            LinkPillUiState(
                target = "https://termux.dev/docs",
                isUrl = true,
                includeSelectText = true,
                anchorX = 160,
                anchorY = 260
            )
        )
        var openedUrl: String? = null
        var copiedTarget: String? = null
        var insertedPath: String? = null
        var selectTextClicks = 0

        composeRule.setContent {
            TermuxTheme(darkTheme = true, dynamicColor = false) {
                Box(modifier = Modifier.width(420.dp).height(640.dp)) {
                    LinkTargetFloatingPill(
                        state = linkState,
                        onOpenUrl = { openedUrl = it },
                        onCopyTarget = { copiedTarget = it },
                        onInsertPath = { insertedPath = it },
                        onSelectText = { selectTextClicks++ },
                        onShareTarget = { _, _ -> },
                        onDismiss = { linkState = null }
                    )
                }
            }
        }

        composeRule.onNodeWithText("URL").assertIsDisplayed()
        composeRule.onNodeWithText("Open").performClick()
        composeRule.onNodeWithText("Select Text").performClick()
        assertEquals("https://termux.dev/docs", openedUrl)
        assertEquals(1, selectTextClicks)

        // Switch to path mode
        linkState = LinkPillUiState(
            target = "/data/data/com.termux/files/home/test_font.sh",
            isUrl = false,
            includeSelectText = false,
            anchorX = 160,
            anchorY = 260
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithText("PATH").assertIsDisplayed()
        composeRule.onNodeWithText("Insert").performClick()
        composeRule.onNodeWithText("Copy Path").performClick()
        composeRule.onAllNodesWithText("Select Text").assertCountEquals(0)
        assertEquals("/data/data/com.termux/files/home/test_font.sh", insertedPath)
        assertEquals("/data/data/com.termux/files/home/test_font.sh", copiedTarget)
    }

    @Test
    fun terminalContextSheet_triggersActionsAndLiveKeepScreenOnToggle() {
        var sheetState by mutableStateOf(
            TerminalContextSheetState(
                sessionTitle = "Dev Shell",
                pid = 4321,
                isRunning = true,
                hasSelectedText = true,
                selectedTextPreview = "echo hello world",
                autoFillEnabled = false,
                keepScreenOn = false
            )
        )
        var selectUrlClicks = 0
        var resetClicks = 0
        var shareSelectedClicks = 0
        var settingsClicks = 0
        var killClicks = 0

        composeRule.setContent {
            TermuxTheme(darkTheme = true, dynamicColor = false) {
                TerminalContextSheetContent(
                    state = sheetState,
                    onSelectUrl = { selectUrlClicks++ },
                    onShareTranscript = {},
                    onShareSelectedText = { shareSelectedClicks++ },
                    onAutofillUsername = {},
                    onAutofillPassword = {},
                    onToggleKeepScreenOn = { enabled ->
                        sheetState = sheetState.copy(keepScreenOn = enabled)
                    },
                    onResetTerminal = { resetClicks++ },
                    onKillProcess = { killClicks++ },
                    onOpenSettings = { settingsClicks++ }
                )
            }
        }

        composeRule.onNodeWithText("PID 4321").assertIsDisplayed()
        // Duplicated app navigation items other than Settings icon must NOT appear as text rows in Context Sheet
        composeRule.onAllNodesWithText("Style").assertCountEquals(0)
        composeRule.onAllNodesWithText("Extra Keys").assertCountEquals(0)
        composeRule.onAllNodesWithText("Settings").assertCountEquals(0)
        composeRule.onAllNodesWithText("Help & Documentation").assertCountEquals(0)

        composeRule.onNodeWithText("URLs").performClick()
        composeRule.onNodeWithText("Reset").performClick()
        composeRule.onNodeWithText("Share Selected Text").performScrollTo().performClick()
        composeRule.onNodeWithText("Keep Screen On").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(sheetState.keepScreenOn)

        composeRule.onNodeWithContentDescription("Settings").performClick()
        assertEquals(1, settingsClicks)

        composeRule.onNodeWithText("Kill Process (PID 4321)").performScrollTo().performClick()
        assertEquals(1, selectUrlClicks)
        assertEquals(1, resetClicks)
        assertEquals(1, shareSelectedClicks)
        assertEquals(1, killClicks)

        // When session exited, kill action is disabled
        sheetState = sheetState.copy(isRunning = false, pid = 0)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("EXITED").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Kill Process").performScrollTo().performClick()
        assertEquals(1, killClicks)
    }

    @Test
    fun terminalContextBottomSheet_andSelectionPillAnchorOnHide_behaveSmoothlyInOverlay() {
        var sheetVisible by mutableStateOf(false)
        var selectionState by mutableStateOf(
            SelectionPillUiState(
                visible = true,
                hiddenForDrag = false,
                leftPx = 180,
                topPx = 380,
                rightPx = 320,
                bottomPx = 440,
                isMultiLine = false,
                isBlockMode = false
            )
        )
        val sheetState = TerminalContextSheetState(
            sessionTitle = "Main Shell",
            pid = 999,
            isRunning = true,
            hasSelectedText = false,
            selectedTextPreview = "",
            autoFillEnabled = false,
            keepScreenOn = false
        )

        composeRule.setContent {
            TermuxTheme(darkTheme = true, dynamicColor = false) {
                Box(modifier = Modifier.width(420.dp).height(640.dp)) {
                    TextSelectionFloatingPill(
                        state = selectionState,
                        onCopy = {},
                        onCopyJoined = {},
                        onPaste = {},
                        onSelectLine = {},
                        onToggleBlock = {},
                        onMore = {}
                    )
                    TerminalContextBottomSheet(
                        visible = sheetVisible,
                        state = sheetState,
                        onDismiss = { sheetVisible = false },
                        onSelectUrl = {},
                        onShareTranscript = {},
                        onShareSelectedText = {},
                        onAutofillUsername = {},
                        onAutofillPassword = {},
                        onToggleKeepScreenOn = {},
                        onResetTerminal = {},
                        onKillProcess = {}
                    )
                }
            }
        }

        val initialTop = composeRule.onNodeWithText("Copy").getUnclippedBoundsInRoot().top
        assertTrue("Expected pill anchored below top edge, got $initialTop", initialTop > 100.dp)

        // Hide selection pill while preserving anchor coordinates; must not jump to top (0.dp) mid-exit
        composeRule.mainClock.autoAdvance = false
        selectionState = selectionState.copy(visible = false)
        composeRule.mainClock.advanceTimeBy(16)
        val exitTop = composeRule.onNodeWithText("Copy").getUnclippedBoundsInRoot().top
        assertTrue("Pill jumped toward top during exit: $exitTop", exitTop > 100.dp)

        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("Copy").assertCountEquals(0)

        // In-overlay context sheet opens and dismisses without a Dialog window
        sheetVisible = true
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Main Shell").assertIsDisplayed()
        sheetVisible = false
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("Main Shell").assertCountEquals(0)
    }

    @Test
    fun urlSelectionAndExpressiveDialogs_handleEmptyPopulatedAndCallbacks() {
        var urls by mutableStateOf(emptyList<String>())
        var copiedUrl: String? = null
        var openedUrl: String? = null
        var normalSessionName: String? = null
        var failsafeSessionName: String? = null
        var killConfirmed = false
        var debugIncluded: Boolean? = null
        var maxDismissed = false

        var activeScreen by mutableStateOf("url")

        composeRule.setContent {
            TermuxTheme(darkTheme = true, dynamicColor = false) {
                when (activeScreen) {
                    "url" -> UrlSelectionDialog(
                        urls = urls,
                        onCopyUrl = { copiedUrl = it },
                        onOpenUrl = { openedUrl = it },
                        onShareUrl = {},
                        onDismiss = {}
                    )
                    "create" -> CreateNamedSessionDialog(
                        onConfirmNormal = { normalSessionName = it },
                        onConfirmFailsafe = { failsafeSessionName = it },
                        onDismiss = {}
                    )
                    "kill" -> KillProcessConfirmDialog(
                        pid = 9981,
                        sessionTitle = "Main",
                        onConfirm = { killConfirmed = true },
                        onDismiss = {}
                    )
                    "report" -> ReportIssueConfirmDialog(
                        onIncludeDebugInfo = { debugIncluded = it },
                        onDismiss = {}
                    )
                    "max" -> MaxSessionsReachedDialog(
                        maxSessions = 8,
                        onDismiss = { maxDismissed = true }
                    )
                }
            }
        }

        // Empty URL state
        composeRule.onNodeWithText("No URLs found in the current session transcript.")
            .assertIsDisplayed()

        // Populated URL state: tap copies, long press opens
        urls = listOf("https://termux.dev", "https://github.com/termux")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("https://termux.dev").performClick()
        assertEquals("https://termux.dev", copiedUrl)
        composeRule.onNodeWithText("https://github.com/termux").performTouchInput { longClick() }
        assertEquals("https://github.com/termux", openedUrl)

        // Create named session dialog
        activeScreen = "create"
        composeRule.waitForIdle()
        composeRule.onNode(hasSetTextAction()).performTextReplacement(" Build Env ")
        composeRule.onNodeWithText("Create").performClick()
        assertEquals("Build Env", normalSessionName)
        composeRule.onNode(hasSetTextAction()).performTextReplacement(" Safe ")
        composeRule.onNodeWithText("Failsafe").performClick()
        assertEquals("Safe", failsafeSessionName)

        // Kill process confirm dialog
        activeScreen = "kill"
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Main • PID 9981").assertIsDisplayed()
        composeRule.onNodeWithText("Kill").performClick()
        assertTrue(killConfirmed)

        // Report issue confirm dialog
        activeScreen = "report"
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Include").performClick()
        assertEquals(true, debugIncluded)

        // Max sessions dialog
        activeScreen = "max"
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Maximum 8 active sessions").assertIsDisplayed()
        composeRule.onNodeWithText("OK").performClick()
        assertTrue(maxDismissed)
    }

    @Test
    fun terminalView_showContextMenu_delegatesToTerminalViewClientHook() {
        val context = RuntimeEnvironment.getApplication()
        val view = TerminalView(context, null)
        var intercepted = 0
        view.setTerminalViewClient(object : TerminalViewClient {
            override fun onScale(scale: Float): Float = 1f
            override fun onSingleTapUp(e: MotionEvent) {}
            override fun shouldBackButtonBeMappedToEscape(): Boolean = false
            override fun shouldEnforceCharBasedInput(): Boolean = false
            override fun shouldUseCtrlSpaceWorkaround(): Boolean = false
            override fun isTerminalViewSelected(): Boolean = true
            override fun copyModeChanged(copyMode: Boolean) {}
            override fun onKeyDown(keyCode: Int, e: KeyEvent, session: TerminalSession): Boolean = false
            override fun onKeyUp(keyCode: Int, e: KeyEvent): Boolean = false
            override fun onLongPress(event: MotionEvent): Boolean = false
            override fun readControlKey(): Boolean = false
            override fun readAltKey(): Boolean = false
            override fun readShiftKey(): Boolean = false
            override fun readFnKey(): Boolean = false
            override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession): Boolean = false
            override fun onEmulatorSet() {}
            override fun logError(tag: String?, message: String?) {}
            override fun logWarn(tag: String?, message: String?) {}
            override fun logInfo(tag: String?, message: String?) {}
            override fun logDebug(tag: String?, message: String?) {}
            override fun logVerbose(tag: String?, message: String?) {}
            override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) {}
            override fun logStackTrace(tag: String?, e: Exception?) {}
            override fun onShowContextMenu(): Boolean {
                intercepted++
                return true
            }
        })

        assertTrue(view.showContextMenu())
        assertTrue(view.showContextMenu(10f, 20f))
        assertEquals(2, intercepted)
    }

    @Test
    fun expressiveToastHost_showsPillToastReplacesPreviousAndDismisses() {
        TermuxToastBus.dismiss()
        composeRule.setContent {
            TermuxTheme(darkTheme = true, dynamicColor = false) {
                Box(modifier = Modifier.width(420.dp).height(640.dp)) {
                    ExpressiveToastHost()
                }
            }
        }

        TermuxToastBus.show("First toast", longDuration = false, tone = ToastTone.INFO)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("First toast").assertIsDisplayed()

        TermuxToastBus.show("Second toast", longDuration = false, tone = ToastTone.SUCCESS)
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("First toast").assertCountEquals(0)
        composeRule.onNodeWithText("Second toast").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("Second toast").assertCountEquals(0)
    }

    @Test
    fun bootstrapProgressAndErrorDialogs_renderAndInvokeCallbacks() {
        var showProgress by mutableStateOf(true)
        var retried = false
        var aborted = false

        composeRule.setContent {
            TermuxTheme(darkTheme = true, dynamicColor = false) {
                if (showProgress) {
                    BootstrapProgressDialog(message = "Installing bootstrap...")
                } else {
                    BootstrapErrorDialog(
                        title = "Bootstrap Error",
                        message = "Extraction failed",
                        canRetry = true,
                        onRetry = { retried = true },
                        onDismissOrAbort = { aborted = true }
                    )
                }
            }
        }

        composeRule.onNodeWithText("Installing bootstrap...").assertIsDisplayed()

        showProgress = false
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Bootstrap Error").assertIsDisplayed()
        composeRule.onNodeWithText("Extraction failed").assertIsDisplayed()
        composeRule.onNodeWithText("Try again").performClick()
        assertTrue(retried)
        composeRule.onNodeWithText("Abort").performClick()
        assertTrue(aborted)
    }
}
