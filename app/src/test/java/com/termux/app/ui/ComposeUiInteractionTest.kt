package com.termux.app.ui

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.termux.app.ui.drawer.SessionDrawerBridge
import com.termux.app.terminal.split.SplitLayoutPreset
import com.termux.app.ui.drawer.SessionDrawerItem
import com.termux.app.ui.drawer.TermuxSessionDrawer
import com.termux.app.ui.settings.TermuxCorePreferencesState
import com.termux.app.ui.settings.TermuxExpressiveSettingsScreen
import com.termux.app.ui.settings.TermuxSplitPanePreferencesState
import com.termux.app.ui.styling.TermuxExpressiveStylingScreen
import com.termux.app.ui.styling.TermuxStylingViewModel
import com.termux.app.ui.theme.TermuxTheme
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
class ComposeUiInteractionTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun settingsScreen_navigatesUnifiedGestureStyleSubScreensAndResets() {
        var corePrefs by mutableStateOf(TermuxCorePreferencesState())
        var aboutClicked = false
        var helpClicked = false
        var navigatedBack = false
        var resetAppearanceCalled = false
        var resetKeyboardCalled = false
        var resetDiagnosticsCalled = false

        composeRule.setContent {
            TermuxTheme(darkTheme = true, dynamicColor = false) {
                TermuxExpressiveSettingsScreen(
                    appVersion = "0.118.0",
                    corePrefs = corePrefs,
                    onToggleSoftKeyboard = { corePrefs = corePrefs.copy(softKeyboardEnabled = it) },
                    onToggleSoftKeyboardOnlyIfNoHardware = {
                        corePrefs = corePrefs.copy(softKeyboardOnlyIfNoHardware = it)
                    },
                    onToggleTerminalMarginAdjustment = {
                        corePrefs = corePrefs.copy(terminalMarginAdjustment = it)
                    },
                    onToggleKeepScreenOn = { corePrefs = corePrefs.copy(keepScreenOn = it) },
                    onSelectLogLevel = { corePrefs = corePrefs.copy(logLevel = it) },
                    onToggleTerminalViewKeyLogging = {
                        corePrefs = corePrefs.copy(terminalViewKeyLogging = it)
                    },
                    onTogglePluginErrorNotifications = {
                        corePrefs = corePrefs.copy(pluginErrorNotifications = it)
                    },
                    onToggleCrashReportNotifications = {
                        corePrefs = corePrefs.copy(crashReportNotifications = it)
                    },
                    onSelectCursorStyle = {
                        corePrefs = corePrefs.copy(properties = corePrefs.properties.copy(cursorStyle = it))
                    },
                    onToggleFullscreen = {
                        corePrefs = corePrefs.copy(properties = corePrefs.properties.copy(fullscreen = it))
                    },
                    onSelectBackKeyBehaviour = {
                        corePrefs = corePrefs.copy(properties = corePrefs.properties.copy(backKeyBehaviour = it))
                    },
                    onToggleDisableSessionChangeToast = {
                        corePrefs = corePrefs.copy(properties = corePrefs.properties.copy(disableSessionChangeToast = it))
                    },
                    onResetAppearanceDefaults = { resetAppearanceCalled = true },
                    onResetKeyboardDefaults = { resetKeyboardCalled = true },
                    onResetDiagnosticsDefaults = { resetDiagnosticsCalled = true },
                    onNavigateBack = { navigatedBack = true },
                    onOpenStyling = {},
                    onOpenHelp = { helpClicked = true },
                    onOpenAbout = { aboutClicked = true },
                    onOpenDonate = {},
                    onOpenReport = {}
                )
            }
        }

        // 1. Tampilan & Terminal route
        composeRule.onNodeWithText("Tampilan & Terminal").performClick()
        composeRule.waitForIdle()
        assertFalse(aboutClicked)
        composeRule.onNodeWithText("Gaya Kursor").assertIsDisplayed().performClick()
        composeRule.onNode(hasText("Blok (Block)") and hasAnyAncestor(isDialog())).assertIsDisplayed().performClick()
        assertEquals("block", corePrefs.properties.cursorStyle)

        composeRule.onNodeWithText("Mode Layar Penuh").performScrollTo().performClick()
        assertTrue(corePrefs.properties.fullscreen)

        composeRule.onNodeWithText("Penyesuaian Margin Terminal").performScrollTo().performClick()
        assertFalse(corePrefs.terminalMarginAdjustment)

        composeRule.onNodeWithText("Reset Tampilan & Terminal ke Default").performScrollTo().performClick()
        assertTrue(resetAppearanceCalled)

        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.onNodeWithText("Pengaturan").assertIsDisplayed()

        // 2. Keyboard & Tombol route
        composeRule.onNodeWithText("Keyboard & Tombol").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Aktifkan Soft Keyboard").performScrollTo().performClick()
        assertFalse(corePrefs.softKeyboardEnabled)

        composeRule.onNodeWithText("Fungsi Tombol Back").performScrollTo().performClick()
        composeRule.onNode(hasText("Kirim Escape") and hasAnyAncestor(isDialog())).assertIsDisplayed().performClick()
        assertEquals("escape", corePrefs.properties.backKeyBehaviour)

        composeRule.onNodeWithText("Reset Keyboard & Tombol ke Default").performScrollTo().performClick()
        assertTrue(resetKeyboardCalled)

        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.onNodeWithText("Pengaturan").assertIsDisplayed()

        // 3. Diagnostik & Notifikasi route
        composeRule.onNodeWithText("Diagnostik & Notifikasi").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Log Input Tombol Terminal").performScrollTo().performClick()
        assertTrue(corePrefs.terminalViewKeyLogging)

        composeRule.onNodeWithText("Sembunyikan Toast Ganti Sesi").performScrollTo().performClick()
        assertTrue(corePrefs.properties.disableSessionChangeToast)

        composeRule.onNodeWithText("Level Log").performScrollTo().performClick()
        composeRule.onNodeWithText("Pilih Level Log").assertIsDisplayed()
        composeRule.onNodeWithText("Tutup").performClick()

        composeRule.onNodeWithText("Reset Diagnostik & Notifikasi ke Default").performScrollTo().performClick()
        assertTrue(resetDiagnosticsCalled)

        // Back button returns to main settings route, then triggers onNavigateBack
        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.onNodeWithText("Pengaturan").assertIsDisplayed()
        composeRule.onNodeWithText("Bantuan & Dokumentasi").performScrollTo().performClick()
        assertTrue(helpClicked)
        assertFalse(navigatedBack)

        composeRule.onNodeWithContentDescription("Back").performClick()
        assertTrue(navigatedBack)
    }

    @Test
    fun sessionDrawer_autoDismissesCloseConfirmWhenSessionExitsAndResetsRenameState() {
        val client = StubSessionClient()
        val s1 = TerminalSession("/bin/sh", "/", emptyArray(), emptyArray(), 100, client).apply {
            mSessionName = "Alpha"
        }
        val s2 = TerminalSession("/bin/sh", "/", emptyArray(), emptyArray(), 100, client).apply {
            mSessionName = "Beta"
        }

        var items by mutableStateOf(
            listOf(
                SessionDrawerItem(s1.mHandle, 1, "Alpha", "Alpha", isRunning = true, exitStatus = 0, isSelected = true),
                SessionDrawerItem(s2.mHandle, 2, "Beta", "Beta", isRunning = true, exitStatus = 0, isSelected = false)
            )
        )
        var renamedTo: String? = null
        var snappedPreset: SplitLayoutPreset? = null
        var snappedSlot: Int? = null
        var snappedHandle: String? = null

        composeRule.setContent {
            TermuxTheme(darkTheme = true, dynamicColor = false) {
                TermuxSessionDrawer(
                    items = items,
                    onSessionClick = {},
                    onRenameSession = { _, newName -> renamedTo = newName },
                    onCloseSession = {},
                    onApplySnapLayout = { handle, preset, slot ->
                        snappedHandle = handle
                        snappedPreset = preset
                        snappedSlot = slot
                    },
                    onNewSessionClick = {},
                    onNewSessionLongClick = {},
                    onToggleKeyboardClick = {},
                    onSettingsClick = {}
                )
            }
        }

        // Drawer header keeps only Settings button (no duplicate Extra Keys / Styling icons)
        composeRule.onNodeWithContentDescription("Settings").assertIsDisplayed()
        composeRule.onAllNodesWithContentDescription("Extra Keys Editor").assertCountEquals(0)
        composeRule.onAllNodesWithContentDescription("Styling").assertCountEquals(0)

        // 3-dot menu on Alpha -> SessionOptionsDialog -> Tutup Sesi -> SessionCloseConfirmDialog
        composeRule.onNodeWithContentDescription("Opsi sesi Alpha").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("Tutup Sesi").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("Tutup Sesi Ini?").assertIsDisplayed()

        // Simulate Alpha exiting with code 1 (stays in list as EXITED) -> confirm dialog must auto-dismiss
        items = listOf(
            items[0].copy(isRunning = false, exitStatus = 1),
            items[1]
        )
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("Tutup Sesi Ini?").assertCountEquals(0)
        composeRule.onNodeWithText("err 1").assertIsDisplayed()

        // Rename Beta via 3-dot menu -> confirm trimmed name
        composeRule.onNodeWithContentDescription("Opsi sesi Beta").performClick()
        composeRule.onNodeWithText("Ubah Nama Sesi").performClick()
        composeRule.onNodeWithText("Simpan").assertIsDisplayed()
        composeRule.onNode(hasSetTextAction()).performTextReplacement(" Gamma ")
        composeRule.onNodeWithText("Simpan").performClick()
        assertEquals("Gamma", renamedTo)

        // Long-click Beta -> Windows 11 Snap Layout Picker -> tap zone 2 of 4-grid
        composeRule.onNodeWithText("Beta").performTouchInput { longClick() }
        composeRule.onNodeWithText("Atur Split Window").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Zona split_4_grid 2").performClick()
        assertEquals(s2.mHandle, snappedHandle)
        assertEquals(SplitLayoutPreset.SPLIT_4_GRID, snappedPreset)
        assertEquals(1, snappedSlot)
    }

    @Test
    fun splitPaneSettings_configuresToolbarStylesDragAndMaxSixPresets() {
        var splitPrefs by mutableStateOf(TermuxSplitPanePreferencesState())
        var resetCalled = false

        composeRule.setContent {
            TermuxTheme(darkTheme = true, dynamicColor = false) {
                TermuxExpressiveSettingsScreen(
                    appVersion = "0.118.0",
                    splitPanePrefs = splitPrefs,
                    onSelectSplitToolbarVisibility = { splitPrefs = splitPrefs.copy(toolbarVisibility = it) },
                    onSelectSplitToolbarStyle = { splitPrefs = splitPrefs.copy(toolbarStyle = it) },
                    onToggleSplitDragSwap = { splitPrefs = splitPrefs.copy(dragSwapEnabled = it) },
                    onUpdateSplitEnabledPresets = { splitPrefs = splitPrefs.copy(enabledPresetIds = it) },
                    onResetSplitPaneDefaults = { resetCalled = true },
                    onNavigateBack = {},
                    onOpenStyling = {},
                    onOpenAbout = {},
                    onOpenDonate = {},
                    onOpenReport = {}
                )
            }
        }

        composeRule.onNodeWithText("Multi-Window & Pane").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("6 / 6 dipilih").performScrollTo().assertIsDisplayed()

        // Selecting a 7th preset while at 6/6 must be ignored (max 6 cap)
        composeRule.onNodeWithText("3 Baris Rata").performScrollTo().performClick()
        assertEquals(6, splitPrefs.enabledPresetIds.size)

        // Deselect 1 preset -> 5/6, then select 3 Baris Rata -> 6/6
        composeRule.onNodeWithText("✓ 2 Atas-Bawah").performScrollTo().performClick()
        assertEquals(5, splitPrefs.enabledPresetIds.size)
        composeRule.onNodeWithText("3 Baris Rata").performScrollTo().performClick()
        assertEquals(6, splitPrefs.enabledPresetIds.size)
        assertTrue("split_3_rows" in splitPrefs.enabledPresetIds)

        // Change toolbar visibility -> Auto-Hide, toolbar style -> Transparan (Floating)
        composeRule.onNodeWithText("Tampilan Toolbar").performScrollTo().performClick()
        composeRule.onNodeWithText("Auto-Hide (2,5 detik)").performClick()
        assertEquals("auto_hide", splitPrefs.toolbarVisibility)

        composeRule.onNodeWithText("Gaya Toolbar").performScrollTo().performClick()
        composeRule.onNodeWithText("Transparan (Floating)").performClick()
        assertEquals("transparent", splitPrefs.toolbarStyle)

        // Toggle drag & drop swap off
        composeRule.onNodeWithText("Drag & Drop Tukar Posisi").performScrollTo().performClick()
        assertFalse(splitPrefs.dragSwapEnabled)

        // Reset defaults
        composeRule.onNodeWithText("Reset Pengaturan Pane ke Default").performScrollTo().performClick()
        assertTrue(resetCalled)
    }

    @Test
    fun stylingScreen_compactAndUltraCompactHeightsKeepListAccessible() {
        val app: Application = RuntimeEnvironment.getApplication()
        val vm = TermuxStylingViewModel(app)
        val deadline = System.currentTimeMillis() + 5000L
        while (vm.uiState.value.isLoading && System.currentTimeMillis() < deadline) {
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            Thread.sleep(20)
        }
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()

        var containerHeight by mutableStateOf(420.dp)
        composeRule.setContent {
            TermuxTheme(darkTheme = true, dynamicColor = false) {
                Box(modifier = Modifier.width(360.dp).height(containerHeight)) {
                    TermuxExpressiveStylingScreen(
                        viewModel = vm,
                        onNavigateBack = {}
                    )
                }
            }
        }

        composeRule.waitForIdle()
        // At 420dp total height (< 460dp inner), compact bar is shown and list is displayed (2 nodes: preview + row)
        composeRule.onNodeWithText("$ ls -la").assertIsDisplayed()
        composeRule.onAllNodesWithText("Default (OLED Black)").assertCountEquals(2)

        // At 260dp total height (landscape + IME), preview bar hides so only list row remains visible
        containerHeight = 260.dp
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("$ ls -la").assertCountEquals(0)
        composeRule.onNodeWithText("Default (OLED Black)").assertIsDisplayed()
    }

    private class StubSessionClient : TerminalSessionClient {
        override fun onTextChanged(changedSession: TerminalSession) {}
        override fun onTitleChanged(updatedSession: TerminalSession) {}
        override fun onSessionFinished(finishedSession: TerminalSession) {}
        override fun onCopyTextToClipboard(session: TerminalSession, text: String?) {}
        override fun onPasteTextFromClipboard(session: TerminalSession?) {}
        override fun onBell(session: TerminalSession) {}
        override fun onColorsChanged(changedSession: TerminalSession) {}
        override fun onTerminalCursorStateChange(cursorVisible: Boolean) {}
        override fun setTerminalShellPid(session: TerminalSession, pid: Int) {}
        override fun getTerminalCursorStyle(): Int = 0
        override fun logError(tag: String?, message: String?) {}
        override fun logWarn(tag: String?, message: String?) {}
        override fun logInfo(tag: String?, message: String?) {}
        override fun logDebug(tag: String?, message: String?) {}
        override fun logVerbose(tag: String?, message: String?) {}
        override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) {}
        override fun logStackTrace(tag: String?, e: Exception?) {}
    }
}
