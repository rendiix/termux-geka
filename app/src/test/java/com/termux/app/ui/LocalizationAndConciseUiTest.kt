package com.termux.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.termux.app.ui.drawer.SessionOptionsDialog
import com.termux.app.ui.drawer.SessionRenameDialog
import com.termux.app.ui.settings.TermuxExpressiveSettingsScreen
import com.termux.app.ui.terminal.TerminalContextSheetContent
import com.termux.app.ui.terminal.TerminalContextSheetState
import com.termux.app.ui.theme.TermuxTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class LocalizationAndConciseUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun defaultLocale_rendersEnglishAndOmitsRedundantSubtitles() {
        composeRule.setContent {
            TermuxTheme(darkTheme = true, dynamicColor = false) {
                SessionOptionsDialog(
                    sessionIndex = 1,
                    title = "Main",
                    isRunning = true,
                    onDismiss = {},
                    onRenameClick = {},
                    onCloseClick = {}
                )
            }
        }

        composeRule.onNodeWithText("Rename Session").assertIsDisplayed()
        composeRule.onNodeWithText("Close Session").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Close").assertIsDisplayed()
        composeRule.onAllNodesWithText("Beri nama kustom untuk sesi ini").assertCountEquals(0)
        composeRule.onAllNodesWithText("Hentikan proses & tutup sesi").assertCountEquals(0)
    }

    @Test
    @Config(sdk = [33], qualifiers = "in")
    fun indonesianLocale_rendersFormalIndonesianWithoutOverExplanation() {
        composeRule.setContent {
            TermuxTheme(darkTheme = true, dynamicColor = false) {
                TermuxExpressiveSettingsScreen(
                    appVersion = "0.118.0",
                    onNavigateBack = {},
                    onOpenStyling = {},
                    onOpenAbout = {},
                    onOpenReport = {}
                )
            }
        }

        composeRule.onNodeWithText("Pengaturan").assertIsDisplayed()
        composeRule.onNodeWithText("Tampilan & Terminal").assertIsDisplayed()
        composeRule.onNodeWithText("Gambar Latar & Opasitas").assertIsDisplayed()
        composeRule.onNodeWithText("Versi 0.118.0").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Tampilan & Terminal").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Mode Layar Penuh").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Setel Ulang Tampilan & Terminal").performScrollTo().assertIsDisplayed()
        composeRule.onAllNodesWithText("Sembunyikan bilah status saat terminal aktif").assertCountEquals(0)
    }

    @Test
    @Config(sdk = [33], qualifiers = "in")
    fun indonesianLocale_sessionDialogsAndContextSheetAreFormalAndConcise() {
        var showRename by mutableStateOf(true)

        composeRule.setContent {
            TermuxTheme(darkTheme = true, dynamicColor = false) {
                if (showRename) {
                    SessionRenameDialog(
                        sessionHandle = "h1",
                        initialName = "Alpha",
                        onDismiss = {},
                        onConfirm = {}
                    )
                } else {
                    TerminalContextSheetContent(
                        state = TerminalContextSheetState(
                            sessionTitle = "Main",
                            pid = 123,
                            isRunning = true,
                            hasSelectedText = false,
                            selectedTextPreview = "",
                            autoFillEnabled = true,
                            keepScreenOn = false
                        ),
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

        composeRule.onNodeWithText("Ubah Nama Sesi").assertIsDisplayed()
        composeRule.onNodeWithText("Simpan").assertIsDisplayed()
        composeRule.onNodeWithText("Batal").assertIsDisplayed()
        composeRule.onAllNodesWithText("Beri nama baru untuk sesi ini").assertCountEquals(0)

        showRename = false
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Pengaturan").assertIsDisplayed()
        composeRule.onAllNodesWithText("Pengaturan").assertCountEquals(0)
        composeRule.onNodeWithText("Isi Otomatis Nama Pengguna").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Layar Tetap Menyala").performScrollTo().assertIsDisplayed()
        composeRule.onAllNodesWithText("Aktif — layar tidak mati otomatis").assertCountEquals(0)
        composeRule.onAllNodesWithText("Nonaktif — ikuti waktu tidur sistem").assertCountEquals(0)
    }
}
