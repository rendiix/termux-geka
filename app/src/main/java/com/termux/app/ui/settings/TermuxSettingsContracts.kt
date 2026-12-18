package com.termux.app.ui.settings

import androidx.compose.runtime.Immutable
import com.termux.app.settings.TermuxRuntimePropertiesState
import com.termux.app.terminal.split.SplitLayoutPreset
import com.termux.shared.logger.Logger
import com.termux.shared.termux.settings.preferences.TermuxPreferenceConstants.TERMUX_APP

@Immutable
data class TermuxCorePreferencesState(
    val softKeyboardEnabled: Boolean = true,
    val softKeyboardOnlyIfNoHardware: Boolean = false,
    val terminalMarginAdjustment: Boolean = true,
    val keepScreenOn: Boolean = false,
    val logLevel: Int = Logger.DEFAULT_LOG_LEVEL,
    val terminalViewKeyLogging: Boolean = false,
    val pluginErrorNotifications: Boolean = true,
    val crashReportNotifications: Boolean = true,
    val boldAsBright: Boolean = TERMUX_APP.DEFAULT_VALUE_TERMINAL_BOLD_AS_BRIGHT,
    val fontLigatures: Boolean = TERMUX_APP.DEFAULT_VALUE_TERMINAL_FONT_LIGATURES,
    val lineSpacingPercent: Int = TERMUX_APP.DEFAULT_VALUE_TERMINAL_LINE_SPACING,
    val backgroundOpacityPercent: Int = TERMUX_APP.DEFAULT_VALUE_TERMINAL_BACKGROUND_OPACITY,
    val hasPortraitBackground: Boolean = false,
    val hasLandscapeBackground: Boolean = false,
    val properties: TermuxRuntimePropertiesState = TermuxRuntimePropertiesState()
)

@Immutable
data class TermuxGesturePreferencesState(
    val singleTapAction: String = TERMUX_APP.DEFAULT_VALUE_GESTURE_SINGLE_TAP_ACTION,
    val doubleTapAction: String = TERMUX_APP.DEFAULT_VALUE_GESTURE_DOUBLE_TAP_ACTION,
    val tripleTapAction: String = TERMUX_APP.DEFAULT_VALUE_GESTURE_TRIPLE_TAP_ACTION,
    val twoFingerTapAction: String = TERMUX_APP.DEFAULT_VALUE_GESTURE_TWO_FINGER_TAP_ACTION,
    val tapResponseMode: String = TERMUX_APP.DEFAULT_VALUE_GESTURE_TAP_RESPONSE_MODE,
    val pinchZoomEnabled: Boolean = TERMUX_APP.DEFAULT_VALUE_GESTURE_PINCH_ZOOM_ENABLED,
    val twoFingerScrollEnabled: Boolean = TERMUX_APP.DEFAULT_VALUE_GESTURE_TWO_FINGER_SCROLL_ENABLED,
    val hapticFeedbackEnabled: Boolean = TERMUX_APP.DEFAULT_VALUE_GESTURE_HAPTIC_FEEDBACK_ENABLED,
    val touchMouseEnabled: Boolean = TERMUX_APP.DEFAULT_VALUE_GESTURE_TOUCH_MOUSE_ENABLED,
    val mouseSingleTapAction: String = TERMUX_APP.DEFAULT_VALUE_GESTURE_MOUSE_SINGLE_TAP_ACTION,
    val mouseTwoFingerTapAction: String = TERMUX_APP.DEFAULT_VALUE_GESTURE_MOUSE_TWO_FINGER_TAP_ACTION,
    val mouseTwoFingerAnchor: String = TERMUX_APP.DEFAULT_VALUE_GESTURE_MOUSE_TWO_FINGER_ANCHOR,
    val tuiScrollMode: String = TERMUX_APP.DEFAULT_VALUE_GESTURE_TUI_SCROLL_MODE,
    val tuiTwoFingerScrollMode: String = TERMUX_APP.DEFAULT_VALUE_GESTURE_TUI_TWO_FINGER_SCROLL_MODE,
    val tuiScrollSpeed: String = TERMUX_APP.DEFAULT_VALUE_GESTURE_TUI_SCROLL_SPEED,
    val tuiScrollInvert: Boolean = TERMUX_APP.DEFAULT_VALUE_GESTURE_TUI_SCROLL_INVERT
)

@Immutable
data class TermuxSplitPanePreferencesState(
    val enabledPresetIds: List<String> = SplitLayoutPreset.DEFAULT_ENABLED_PRESETS.map { it.id },
    val toolbarVisibility: String = TERMUX_APP.DEFAULT_VALUE_SPLIT_PANE_TOOLBAR_VISIBILITY,
    val toolbarStyle: String = TERMUX_APP.DEFAULT_VALUE_SPLIT_PANE_TOOLBAR_STYLE,
    val dragSwapEnabled: Boolean = TERMUX_APP.DEFAULT_VALUE_SPLIT_PANE_DRAG_SWAP_ENABLED
)

@Immutable
data class TermuxSettingsUiState(
    val corePrefs: TermuxCorePreferencesState = TermuxCorePreferencesState(),
    val gesturePrefs: TermuxGesturePreferencesState = TermuxGesturePreferencesState(),
    val splitPanePrefs: TermuxSplitPanePreferencesState = TermuxSplitPanePreferencesState()
)

@Immutable
data class TermuxCoreSettingsCallbacks(
    val onToggleSoftKeyboard: (Boolean) -> Unit = {},
    val onToggleSoftKeyboardOnlyIfNoHardware: (Boolean) -> Unit = {},
    val onToggleTerminalMarginAdjustment: (Boolean) -> Unit = {},
    val onToggleKeepScreenOn: (Boolean) -> Unit = {},
    val onSelectLogLevel: (Int) -> Unit = {},
    val onToggleTerminalViewKeyLogging: (Boolean) -> Unit = {},
    val onTogglePluginErrorNotifications: (Boolean) -> Unit = {},
    val onToggleCrashReportNotifications: (Boolean) -> Unit = {},
    val onSelectCursorStyle: (String) -> Unit = {},
    val onSelectCursorBlinkRate: (Int) -> Unit = {},
    val onSelectNightMode: (String) -> Unit = {},
    val onToggleFullscreen: (Boolean) -> Unit = {},
    val onSelectBellBehaviour: (String) -> Unit = {},
    val onSelectTranscriptRows: (Int) -> Unit = {},
    val onToggleOnClickUrlOpen: (Boolean) -> Unit = {},
    val onToggleHideSoftKeyboardOnStartup: (Boolean) -> Unit = {},
    val onToggleEnforceCharBasedInput: (Boolean) -> Unit = {},
    val onSelectSoftKeyboardToggleBehaviour: (String) -> Unit = {},
    val onSelectBackKeyBehaviour: (String) -> Unit = {},
    val onSelectVolumeKeysBehaviour: (String) -> Unit = {},
    val onToggleDisableHardwareKeyboardShortcuts: (Boolean) -> Unit = {},
    val onToggleCtrlSpaceWorkaround: (Boolean) -> Unit = {},
    val onToggleDisableSessionChangeToast: (Boolean) -> Unit = {},
    val onToggleBoldAsBright: (Boolean) -> Unit = {},
    val onToggleFontLigatures: (Boolean) -> Unit = {},
    val onSelectLineSpacingPercent: (Int) -> Unit = {},
    val onResetAppearanceDefaults: () -> Unit = {},
    val onResetKeyboardDefaults: () -> Unit = {},
    val onResetDiagnosticsDefaults: () -> Unit = {}
)

@Immutable
data class TermuxGestureSettingsCallbacks(
    val onSelectSingleTapAction: (String) -> Unit = {},
    val onSelectDoubleTapAction: (String) -> Unit = {},
    val onSelectTripleTapAction: (String) -> Unit = {},
    val onSelectTwoFingerTapAction: (String) -> Unit = {},
    val onSelectTapResponseMode: (String) -> Unit = {},
    val onTogglePinchZoom: (Boolean) -> Unit = {},
    val onToggleTwoFingerScroll: (Boolean) -> Unit = {},
    val onToggleGestureHaptics: (Boolean) -> Unit = {},
    val onToggleTouchMouseEnabled: (Boolean) -> Unit = {},
    val onSelectMouseSingleTapAction: (String) -> Unit = {},
    val onSelectMouseTwoFingerTapAction: (String) -> Unit = {},
    val onSelectMouseTwoFingerAnchor: (String) -> Unit = {},
    val onSelectTuiScrollMode: (String) -> Unit = {},
    val onSelectTuiTwoFingerScrollMode: (String) -> Unit = {},
    val onSelectTuiScrollSpeed: (String) -> Unit = {},
    val onToggleTuiScrollInvert: (Boolean) -> Unit = {},
    val onResetDefaults: () -> Unit = {}
)

@Immutable
data class TermuxSplitPaneSettingsCallbacks(
    val onSelectToolbarVisibility: (String) -> Unit = {},
    val onSelectToolbarStyle: (String) -> Unit = {},
    val onToggleDragSwap: (Boolean) -> Unit = {},
    val onUpdateEnabledPresets: (List<String>) -> Unit = {},
    val onResetDefaults: () -> Unit = {}
)

@Immutable
data class TermuxSettingsNavigationCallbacks(
    val onNavigateBack: () -> Unit = {},
    val onOpenStyling: () -> Unit = {},
    val onOpenBackgroundStyling: () -> Unit = {},
    val onOpenExtraKeysEditor: () -> Unit = {},
    val onBackupConfig: () -> Unit = {},
    val onRestoreConfig: () -> Unit = {},
    val onOpenHelp: () -> Unit = {},
    val onOpenAbout: () -> Unit = {},
    val onOpenReport: () -> Unit = {}
)

@Immutable
data class TermuxSettingsCallbacks(
    val core: TermuxCoreSettingsCallbacks = TermuxCoreSettingsCallbacks(),
    val gesture: TermuxGestureSettingsCallbacks = TermuxGestureSettingsCallbacks(),
    val splitPane: TermuxSplitPaneSettingsCallbacks = TermuxSplitPaneSettingsCallbacks(),
    val navigation: TermuxSettingsNavigationCallbacks = TermuxSettingsNavigationCallbacks()
)
