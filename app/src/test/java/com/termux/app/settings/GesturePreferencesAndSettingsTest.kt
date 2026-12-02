package com.termux.app.settings

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.termux.app.ui.settings.TermuxExpressiveSettingsScreen
import com.termux.app.ui.settings.TermuxGesturePreferencesState
import com.termux.app.ui.theme.TermuxTheme
import com.termux.shared.termux.settings.preferences.TermuxAppSharedPreferences
import com.termux.shared.termux.settings.preferences.TermuxPreferenceConstants.TERMUX_APP
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class GesturePreferencesAndSettingsTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
    }

    @Test
    fun sharedPreferences_gestureDefaultsPersistNormalizeAndReset() {
        val prefs = TermuxAppSharedPreferences.build(app, false)!!
        prefs.resetGesturePreferencesToDefault()

        assertEquals(TERMUX_APP.GESTURE_ACTION_SHOW_KEYBOARD, prefs.gestureSingleTapAction)
        assertEquals(TERMUX_APP.GESTURE_ACTION_SELECT_WORD, prefs.gestureDoubleTapAction)
        assertEquals(TERMUX_APP.GESTURE_ACTION_SELECT_LINE, prefs.gestureTripleTapAction)
        assertEquals(TERMUX_APP.GESTURE_ACTION_PASTE, prefs.gestureTwoFingerTapAction)
        assertEquals(TERMUX_APP.GESTURE_TAP_RESPONSE_BALANCED, prefs.gestureTapResponseMode)
        assertTrue(prefs.isGesturePinchZoomEnabled)
        assertTrue(prefs.isGestureTwoFingerScrollEnabled)
        assertTrue(prefs.isGestureHapticFeedbackEnabled)
        assertTrue(prefs.isGestureTouchMouseEnabled)
        assertEquals(TERMUX_APP.GESTURE_MOUSE_ACTION_LEFT_CLICK, prefs.gestureMouseSingleTapAction)
        assertEquals(TERMUX_APP.GESTURE_MOUSE_ACTION_RIGHT_CLICK, prefs.gestureMouseTwoFingerTapAction)
        assertEquals(TERMUX_APP.GESTURE_MOUSE_ANCHOR_PRIMARY_FINGER, prefs.gestureMouseTwoFingerAnchor)
        assertEquals(TERMUX_APP.GESTURE_TUI_SCROLL_MODE_AUTO, prefs.gestureTuiScrollMode)
        assertEquals(TERMUX_APP.GESTURE_TUI_SCROLL_MODE_AUTO, prefs.gestureTuiTwoFingerScrollMode)
        assertEquals(TERMUX_APP.GESTURE_TUI_SCROLL_SPEED_NORMAL, prefs.gestureTuiScrollSpeed)
        assertFalse(prefs.isGestureTuiScrollInvert)

        prefs.gestureSingleTapAction = TERMUX_APP.GESTURE_ACTION_CONTEXT_MENU
        prefs.gestureDoubleTapAction = TERMUX_APP.GESTURE_ACTION_RESET_ZOOM
        prefs.gestureTripleTapAction = TERMUX_APP.GESTURE_ACTION_NONE
        prefs.gestureTwoFingerTapAction = TERMUX_APP.GESTURE_ACTION_TOGGLE_TOOLBAR
        prefs.gestureTapResponseMode = TERMUX_APP.GESTURE_TAP_RESPONSE_INSTANT
        prefs.isGesturePinchZoomEnabled = false
        prefs.isGestureTwoFingerScrollEnabled = false
        prefs.isGestureHapticFeedbackEnabled = false
        prefs.isGestureTouchMouseEnabled = false
        prefs.gestureMouseSingleTapAction = TERMUX_APP.GESTURE_MOUSE_ACTION_MIDDLE_CLICK
        prefs.gestureMouseTwoFingerTapAction = TERMUX_APP.GESTURE_MOUSE_ACTION_SHELL_GESTURE
        prefs.gestureMouseTwoFingerAnchor = TERMUX_APP.GESTURE_MOUSE_ANCHOR_MIDPOINT
        prefs.gestureTuiScrollMode = TERMUX_APP.GESTURE_TUI_SCROLL_MODE_PAGE
        prefs.gestureTuiTwoFingerScrollMode = TERMUX_APP.GESTURE_TUI_SCROLL_MODE_ARROWS
        prefs.gestureTuiScrollSpeed = TERMUX_APP.GESTURE_TUI_SCROLL_SPEED_FAST
        prefs.isGestureTuiScrollInvert = true

        assertEquals(TERMUX_APP.GESTURE_ACTION_CONTEXT_MENU, prefs.gestureSingleTapAction)
        assertEquals(TERMUX_APP.GESTURE_ACTION_RESET_ZOOM, prefs.gestureDoubleTapAction)
        assertEquals(TERMUX_APP.GESTURE_ACTION_NONE, prefs.gestureTripleTapAction)
        assertEquals(TERMUX_APP.GESTURE_ACTION_TOGGLE_TOOLBAR, prefs.gestureTwoFingerTapAction)
        assertEquals(TERMUX_APP.GESTURE_TAP_RESPONSE_INSTANT, prefs.gestureTapResponseMode)
        assertFalse(prefs.isGesturePinchZoomEnabled)
        assertFalse(prefs.isGestureTwoFingerScrollEnabled)
        assertFalse(prefs.isGestureHapticFeedbackEnabled)
        assertFalse(prefs.isGestureTouchMouseEnabled)
        assertEquals(TERMUX_APP.GESTURE_MOUSE_ACTION_MIDDLE_CLICK, prefs.gestureMouseSingleTapAction)
        assertEquals(TERMUX_APP.GESTURE_MOUSE_ACTION_SHELL_GESTURE, prefs.gestureMouseTwoFingerTapAction)
        assertEquals(TERMUX_APP.GESTURE_MOUSE_ANCHOR_MIDPOINT, prefs.gestureMouseTwoFingerAnchor)
        assertEquals(TERMUX_APP.GESTURE_TUI_SCROLL_MODE_PAGE, prefs.gestureTuiScrollMode)
        assertEquals(TERMUX_APP.GESTURE_TUI_SCROLL_MODE_ARROWS, prefs.gestureTuiTwoFingerScrollMode)
        assertEquals(TERMUX_APP.GESTURE_TUI_SCROLL_SPEED_FAST, prefs.gestureTuiScrollSpeed)
        assertTrue(prefs.isGestureTuiScrollInvert)

        // Unknown values fall back to safe defaults
        prefs.gestureDoubleTapAction = "bogus_action"
        prefs.gestureTapResponseMode = "bogus_mode"
        prefs.gestureMouseSingleTapAction = "bogus_mouse"
        prefs.gestureMouseTwoFingerTapAction = "bogus_mouse_2"
        prefs.gestureMouseTwoFingerAnchor = "bogus_anchor"
        prefs.gestureTuiScrollMode = "bogus_tui_scroll"
        prefs.gestureTuiTwoFingerScrollMode = "bogus_tui_2f_scroll"
        prefs.gestureTuiScrollSpeed = "bogus_speed"
        assertEquals(TERMUX_APP.GESTURE_ACTION_SELECT_WORD, prefs.gestureDoubleTapAction)
        assertEquals(TERMUX_APP.GESTURE_TAP_RESPONSE_BALANCED, prefs.gestureTapResponseMode)
        assertEquals(TERMUX_APP.GESTURE_MOUSE_ACTION_LEFT_CLICK, prefs.gestureMouseSingleTapAction)
        assertEquals(TERMUX_APP.GESTURE_MOUSE_ACTION_RIGHT_CLICK, prefs.gestureMouseTwoFingerTapAction)
        assertEquals(TERMUX_APP.GESTURE_MOUSE_ANCHOR_PRIMARY_FINGER, prefs.gestureMouseTwoFingerAnchor)
        assertEquals(TERMUX_APP.GESTURE_TUI_SCROLL_MODE_AUTO, prefs.gestureTuiScrollMode)
        assertEquals(TERMUX_APP.GESTURE_TUI_SCROLL_MODE_AUTO, prefs.gestureTuiTwoFingerScrollMode)
        assertEquals(TERMUX_APP.GESTURE_TUI_SCROLL_SPEED_NORMAL, prefs.gestureTuiScrollSpeed)

        prefs.resetGesturePreferencesToDefault()
        assertEquals(TERMUX_APP.GESTURE_ACTION_SELECT_WORD, prefs.gestureDoubleTapAction)
        assertEquals(TERMUX_APP.GESTURE_TAP_RESPONSE_BALANCED, prefs.gestureTapResponseMode)
        assertTrue(prefs.isGesturePinchZoomEnabled)
        assertTrue(prefs.isGestureTouchMouseEnabled)
        assertEquals(TERMUX_APP.GESTURE_MOUSE_ACTION_LEFT_CLICK, prefs.gestureMouseSingleTapAction)
        assertEquals(TERMUX_APP.GESTURE_MOUSE_ACTION_RIGHT_CLICK, prefs.gestureMouseTwoFingerTapAction)
        assertEquals(TERMUX_APP.GESTURE_MOUSE_ANCHOR_PRIMARY_FINGER, prefs.gestureMouseTwoFingerAnchor)
        assertEquals(TERMUX_APP.GESTURE_TUI_SCROLL_MODE_AUTO, prefs.gestureTuiScrollMode)
        assertEquals(TERMUX_APP.GESTURE_TUI_SCROLL_MODE_AUTO, prefs.gestureTuiTwoFingerScrollMode)
        assertEquals(TERMUX_APP.GESTURE_TUI_SCROLL_SPEED_NORMAL, prefs.gestureTuiScrollSpeed)
        assertFalse(prefs.isGestureTuiScrollInvert)
    }

    @Test
    fun settingsScreen_gestureRouteUpdatesActionsResponseAndReset() {
        var selectedDoubleTap: String? = null
        var selectedResponse: String? = null
        var toggledPinch: Boolean? = null
        var toggledTouchMouse: Boolean? = null
        var selectedMouseSingleTap: String? = null
        var selectedMouseTwoFingerTap: String? = null
        var selectedMouseAnchor: String? = null
        var selectedTuiScrollMode: String? = null
        var selectedTuiTwoFingerScrollMode: String? = null
        var selectedTuiScrollSpeed: String? = null
        var toggledTuiScrollInvert: Boolean? = null
        var resetCalled = false

        composeRule.setContent {
            TermuxTheme(darkTheme = true, dynamicColor = false) {
                TermuxExpressiveSettingsScreen(
                    appVersion = "1.0-test",
                    onNavigateBack = {},
                    onOpenStyling = {},
                    onOpenAbout = {},
                    onOpenDonate = {},
                    onOpenReport = {},
                    gesturePrefs = TermuxGesturePreferencesState(),
                    onSelectDoubleTapAction = { selectedDoubleTap = it },
                    onSelectTapResponseMode = { selectedResponse = it },
                    onTogglePinchZoom = { toggledPinch = it },
                    onToggleTouchMouseEnabled = { toggledTouchMouse = it },
                    onSelectMouseSingleTapAction = { selectedMouseSingleTap = it },
                    onSelectMouseTwoFingerTapAction = { selectedMouseTwoFingerTap = it },
                    onSelectMouseTwoFingerAnchor = { selectedMouseAnchor = it },
                    onSelectTuiScrollMode = { selectedTuiScrollMode = it },
                    onSelectTuiTwoFingerScrollMode = { selectedTuiTwoFingerScrollMode = it },
                    onSelectTuiScrollSpeed = { selectedTuiScrollSpeed = it },
                    onToggleTuiScrollInvert = { toggledTuiScrollInvert = it },
                    onResetGestureDefaults = { resetCalled = true }
                )
            }
        }

        composeRule.onNodeWithText("Gesture & Sentuhan").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithText("Double Tap (2x Ketuk)").assertIsDisplayed().performClick()
        composeRule.onNode(hasText("Tempel Clipboard (Paste)") and hasAnyAncestor(isDialog())).assertIsDisplayed().performClick()
        assertEquals(TERMUX_APP.GESTURE_ACTION_PASTE, selectedDoubleTap)

        composeRule.onNodeWithText("Responsivitas Ketukan").performScrollTo().performClick()
        composeRule.onNodeWithText("Instan (0ms)").assertIsDisplayed().performClick()
        assertEquals(TERMUX_APP.GESTURE_TAP_RESPONSE_INSTANT, selectedResponse)

        composeRule.onNodeWithText("Pinch-to-Zoom").performScrollTo().performClick()
        assertEquals(false, toggledPinch)

        composeRule.onNodeWithText("Tap 1 Jari (Mode Mouse)").performScrollTo().performClick()
        composeRule.onNode(hasText("Klik Tengah Mouse") and hasAnyAncestor(isDialog())).assertIsDisplayed().performClick()
        assertEquals(TERMUX_APP.GESTURE_MOUSE_ACTION_MIDDLE_CLICK, selectedMouseSingleTap)

        composeRule.onNodeWithText("Ketuk 2 Jari (Mode Mouse)").performScrollTo().performClick()
        composeRule.onNode(hasText("Ikuti Gestur Shell Biasa") and hasAnyAncestor(isDialog())).assertIsDisplayed().performClick()
        assertEquals(TERMUX_APP.GESTURE_MOUSE_ACTION_SHELL_GESTURE, selectedMouseTwoFingerTap)

        composeRule.onNodeWithText("Titik Klik 2 Jari").performScrollTo().performClick()
        composeRule.onNode(hasText("Titik Tengah 2 Jari") and hasAnyAncestor(isDialog())).assertIsDisplayed().performClick()
        assertEquals(TERMUX_APP.GESTURE_MOUSE_ANCHOR_MIDPOINT, selectedMouseAnchor)

        composeRule.onNodeWithText("Aktifkan Simulasi Mouse Sentuh").performScrollTo().performClick()
        assertEquals(false, toggledTouchMouse)

        composeRule.onNodeWithText("Scroll 1 Jari (TUI)").performScrollTo().performClick()
        composeRule.onNode(hasText("Halaman (PageUp / PageDown)") and hasAnyAncestor(isDialog())).assertIsDisplayed().performClick()
        assertEquals(TERMUX_APP.GESTURE_TUI_SCROLL_MODE_PAGE, selectedTuiScrollMode)

        composeRule.onNodeWithText("Scroll 2 Jari (TUI)").performScrollTo().performClick()
        composeRule.onNode(hasText("Panah Atas/Bawah") and hasAnyAncestor(isDialog())).assertIsDisplayed().performClick()
        assertEquals(TERMUX_APP.GESTURE_TUI_SCROLL_MODE_ARROWS, selectedTuiTwoFingerScrollMode)

        composeRule.onNodeWithText("Kecepatan Scroll TUI").performScrollTo().performClick()
        composeRule.onNode(hasText("Cepat") and hasAnyAncestor(isDialog())).assertIsDisplayed().performClick()
        assertEquals(TERMUX_APP.GESTURE_TUI_SCROLL_SPEED_FAST, selectedTuiScrollSpeed)

        composeRule.onNodeWithText("Balik Arah Scroll TUI").performScrollTo().performClick()
        assertEquals(true, toggledTuiScrollInvert)

        composeRule.onNodeWithText("Reset Gesture ke Default").performScrollTo().performClick()
        assertTrue(resetCalled)
    }
}
