package com.termux.app.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import com.termux.R
import com.termux.shared.logger.Logger

/**
 * Material 3 Expressive Settings screen for Termux adopting the Gesture & Sentuhan
 * Connected Inset Sheet design consistently across every configuration category.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TermuxExpressiveSettingsScreen(
    appVersion: String,
    uiState: TermuxSettingsUiState,
    callbacks: TermuxSettingsCallbacks,
    modifier: Modifier = Modifier,
    initialRouteName: String? = null
) {
    val startRoute = remember(initialRouteName) {
        if (initialRouteName == "split_pane") SettingsRoute.SPLIT_PANE else SettingsRoute.MAIN
    }
    var currentRoute by rememberSaveable(initialRouteName) { mutableStateOf(startRoute) }
    var showLogLevelDialog by remember { mutableStateOf(false) }
    var activeGestureTarget by remember { mutableStateOf<GestureActionTarget?>(null) }
    var showTapResponseDialog by remember { mutableStateOf(false) }
    var activeAppearanceTarget by remember { mutableStateOf<AppearancePickerTarget?>(null) }
    var activeKeyboardTarget by remember { mutableStateOf<KeyboardPickerTarget?>(null) }
    var activeMouseTarget by remember { mutableStateOf<MousePickerTarget?>(null) }
    var activeSplitPaneTarget by remember { mutableStateOf<SplitPanePickerTarget?>(null) }

    BackHandler(enabled = currentRoute != SettingsRoute.MAIN) {
        currentRoute = SettingsRoute.MAIN
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    val topTitle = when (currentRoute) {
                        SettingsRoute.MAIN -> stringResource(R.string.settings_title)
                        SettingsRoute.APPEARANCE_TERMINAL -> stringResource(R.string.settings_appearance_title)
                        SettingsRoute.KEYBOARD_INPUT -> stringResource(R.string.settings_keyboard_title)
                        SettingsRoute.SPLIT_PANE -> stringResource(R.string.settings_split_pane_title)
                        SettingsRoute.GESTURES -> stringResource(R.string.settings_gestures_title)
                        SettingsRoute.DIAGNOSTICS -> stringResource(R.string.settings_diagnostics_title)
                    }
                    Text(
                        text = topTitle,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (currentRoute != SettingsRoute.MAIN) {
                                currentRoute = SettingsRoute.MAIN
                            } else {
                                callbacks.navigation.onNavigateBack()
                            }
                        }
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.common_back)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
        modifier = modifier
    ) { innerPadding ->
        val contentModifier = Modifier
            .fillMaxSize()
            .padding(innerPadding)

        when (currentRoute) {
            SettingsRoute.MAIN -> MainSettingsContent(
                appVersion = appVersion,
                navigation = callbacks.navigation,
                onNavigateRoute = { currentRoute = it },
                modifier = contentModifier,
                corePrefs = uiState.corePrefs
            )
            SettingsRoute.APPEARANCE_TERMINAL -> TermuxAppearanceSettingsContent(
                corePrefs = uiState.corePrefs,
                callbacks = callbacks.core,
                onOpenStyling = callbacks.navigation.onOpenStyling,
                onOpenBackgroundStyling = callbacks.navigation.onOpenBackgroundStyling,
                onPickTarget = { activeAppearanceTarget = it },
                modifier = contentModifier
            )
            SettingsRoute.KEYBOARD_INPUT -> TermuxKeyboardSettingsContent(
                corePrefs = uiState.corePrefs,
                callbacks = callbacks.core,
                onPickTarget = { activeKeyboardTarget = it },
                modifier = contentModifier
            )
            SettingsRoute.SPLIT_PANE -> TermuxSplitPaneSettingsContent(
                splitPanePrefs = uiState.splitPanePrefs,
                callbacks = callbacks.splitPane,
                onPickTarget = { activeSplitPaneTarget = it },
                modifier = contentModifier
            )
            SettingsRoute.GESTURES -> TermuxGestureSettingsContent(
                gesturePrefs = uiState.gesturePrefs,
                callbacks = callbacks.gesture,
                onPickGestureAction = { activeGestureTarget = it },
                onPickTapResponseMode = { showTapResponseDialog = true },
                onPickMouseTarget = { activeMouseTarget = it },
                modifier = contentModifier
            )
            SettingsRoute.DIAGNOSTICS -> TermuxDiagnosticsSettingsContent(
                corePrefs = uiState.corePrefs,
                callbacks = callbacks.core,
                onOpenLogLevelPicker = { showLogLevelDialog = true },
                modifier = contentModifier
            )
        }
    }

    SettingsPickerDialogs(
        uiState = uiState,
        callbacks = callbacks,
        showLogLevelDialog = showLogLevelDialog,
        onDismissLogLevel = { showLogLevelDialog = false },
        activeGestureTarget = activeGestureTarget,
        onDismissGestureTarget = { activeGestureTarget = null },
        showTapResponseDialog = showTapResponseDialog,
        onDismissTapResponse = { showTapResponseDialog = false },
        activeAppearanceTarget = activeAppearanceTarget,
        onDismissAppearanceTarget = { activeAppearanceTarget = null },
        activeKeyboardTarget = activeKeyboardTarget,
        onDismissKeyboardTarget = { activeKeyboardTarget = null },
        activeMouseTarget = activeMouseTarget,
        onDismissMouseTarget = { activeMouseTarget = null },
        activeSplitPaneTarget = activeSplitPaneTarget,
        onDismissSplitPaneTarget = { activeSplitPaneTarget = null }
    )
}

@Composable
private fun SettingsPickerDialogs(
    uiState: TermuxSettingsUiState,
    callbacks: TermuxSettingsCallbacks,
    showLogLevelDialog: Boolean,
    onDismissLogLevel: () -> Unit,
    activeGestureTarget: GestureActionTarget?,
    onDismissGestureTarget: () -> Unit,
    showTapResponseDialog: Boolean,
    onDismissTapResponse: () -> Unit,
    activeAppearanceTarget: AppearancePickerTarget?,
    onDismissAppearanceTarget: () -> Unit,
    activeKeyboardTarget: KeyboardPickerTarget?,
    onDismissKeyboardTarget: () -> Unit,
    activeMouseTarget: MousePickerTarget?,
    onDismissMouseTarget: () -> Unit,
    activeSplitPaneTarget: SplitPanePickerTarget?,
    onDismissSplitPaneTarget: () -> Unit
) {
    val corePrefs = uiState.corePrefs
    val gesturePrefs = uiState.gesturePrefs
    val splitPanePrefs = uiState.splitPanePrefs

    if (showLogLevelDialog) {
        val context = LocalContext.current
        val levels = remember { Logger.getLogLevelsArray() }
        val labels = remember(context, levels) {
            Logger.getLogLevelLabelsArray(context, levels, true)
        }
        val logLevelOptions = levels.mapIndexedNotNull { idx, rawVal ->
            val levelInt = rawVal.toString().toIntOrNull() ?: return@mapIndexedNotNull null
            val label = labels.getOrNull(idx)?.toString() ?: rawVal.toString()
            SettingsPickerOption(levelInt, label, logLevelDescription(levelInt))
        }
        SettingsOptionPickerDialog(
            title = stringResource(R.string.settings_log_level_picker_title),
            options = logLevelOptions,
            selectedValue = corePrefs.logLevel,
            onDismiss = onDismissLogLevel,
            onSelect = { level ->
                callbacks.core.onSelectLogLevel(level)
                onDismissLogLevel()
            }
        )
    }

    activeGestureTarget?.let { target ->
        val currentAction = when (target) {
            GestureActionTarget.SINGLE_TAP -> gesturePrefs.singleTapAction
            GestureActionTarget.DOUBLE_TAP -> gesturePrefs.doubleTapAction
            GestureActionTarget.TRIPLE_TAP -> gesturePrefs.tripleTapAction
            GestureActionTarget.TWO_FINGER_TAP -> gesturePrefs.twoFingerTapAction
        }
        SettingsOptionPickerDialog(
            title = stringResource(target.titleRes),
            options = gestureActionOptions(),
            selectedValue = currentAction,
            onDismiss = onDismissGestureTarget,
            onSelect = { selected ->
                when (target) {
                    GestureActionTarget.SINGLE_TAP -> callbacks.gesture.onSelectSingleTapAction(selected)
                    GestureActionTarget.DOUBLE_TAP -> callbacks.gesture.onSelectDoubleTapAction(selected)
                    GestureActionTarget.TRIPLE_TAP -> callbacks.gesture.onSelectTripleTapAction(selected)
                    GestureActionTarget.TWO_FINGER_TAP -> callbacks.gesture.onSelectTwoFingerTapAction(selected)
                }
                onDismissGestureTarget()
            }
        )
    }

    if (showTapResponseDialog) {
        SettingsOptionPickerDialog(
            title = stringResource(R.string.settings_tap_response),
            options = tapResponseModeOptions(),
            selectedValue = gesturePrefs.tapResponseMode,
            onDismiss = onDismissTapResponse,
            onSelect = { selected ->
                callbacks.gesture.onSelectTapResponseMode(selected)
                onDismissTapResponse()
            }
        )
    }

    activeAppearanceTarget?.let { target ->
        val props = corePrefs.properties
        when (target) {
            AppearancePickerTarget.CURSOR_STYLE -> SettingsOptionPickerDialog(
                title = stringResource(R.string.settings_cursor_style),
                options = cursorStyleOptions(),
                selectedValue = props.cursorStyle,
                onDismiss = onDismissAppearanceTarget,
                onSelect = {
                    callbacks.core.onSelectCursorStyle(it)
                    onDismissAppearanceTarget()
                }
            )
            AppearancePickerTarget.CURSOR_BLINK_RATE -> SettingsOptionPickerDialog(
                title = stringResource(R.string.settings_cursor_blink),
                options = cursorBlinkRateOptions(),
                selectedValue = props.cursorBlinkRate,
                onDismiss = onDismissAppearanceTarget,
                onSelect = {
                    callbacks.core.onSelectCursorBlinkRate(it)
                    onDismissAppearanceTarget()
                }
            )
            AppearancePickerTarget.NIGHT_MODE -> SettingsOptionPickerDialog(
                title = stringResource(R.string.settings_app_theme),
                options = nightModeOptions(),
                selectedValue = props.nightMode,
                onDismiss = onDismissAppearanceTarget,
                onSelect = {
                    callbacks.core.onSelectNightMode(it)
                    onDismissAppearanceTarget()
                }
            )
            AppearancePickerTarget.BELL_BEHAVIOUR -> SettingsOptionPickerDialog(
                title = stringResource(R.string.settings_bell_behavior),
                options = bellBehaviourOptions(),
                selectedValue = props.bellBehaviour,
                onDismiss = onDismissAppearanceTarget,
                onSelect = {
                    callbacks.core.onSelectBellBehaviour(it)
                    onDismissAppearanceTarget()
                }
            )
            AppearancePickerTarget.TRANSCRIPT_ROWS -> SettingsOptionPickerDialog(
                title = stringResource(R.string.settings_transcript_rows),
                options = transcriptRowsOptions(),
                selectedValue = props.transcriptRows,
                onDismiss = onDismissAppearanceTarget,
                onSelect = {
                    callbacks.core.onSelectTranscriptRows(it)
                    onDismissAppearanceTarget()
                }
            )
            AppearancePickerTarget.LINE_SPACING -> SettingsOptionPickerDialog(
                title = stringResource(R.string.settings_line_spacing),
                options = lineSpacingOptions(),
                selectedValue = corePrefs.lineSpacingPercent,
                onDismiss = onDismissAppearanceTarget,
                onSelect = {
                    callbacks.core.onSelectLineSpacingPercent(it)
                    onDismissAppearanceTarget()
                }
            )
        }
    }

    activeKeyboardTarget?.let { target ->
        val props = corePrefs.properties
        when (target) {
            KeyboardPickerTarget.SOFT_KEYBOARD_TOGGLE -> SettingsOptionPickerDialog(
                title = stringResource(R.string.settings_keyboard_toggle_behavior),
                options = softKeyboardToggleOptions(),
                selectedValue = props.softKeyboardToggleBehaviour,
                onDismiss = onDismissKeyboardTarget,
                onSelect = {
                    callbacks.core.onSelectSoftKeyboardToggleBehaviour(it)
                    onDismissKeyboardTarget()
                }
            )
            KeyboardPickerTarget.BACK_KEY -> SettingsOptionPickerDialog(
                title = stringResource(R.string.settings_back_key),
                options = backKeyOptions(),
                selectedValue = props.backKeyBehaviour,
                onDismiss = onDismissKeyboardTarget,
                onSelect = {
                    callbacks.core.onSelectBackKeyBehaviour(it)
                    onDismissKeyboardTarget()
                }
            )
            KeyboardPickerTarget.VOLUME_KEYS -> SettingsOptionPickerDialog(
                title = stringResource(R.string.settings_volume_keys),
                options = volumeKeysOptions(),
                selectedValue = props.volumeKeysBehaviour,
                onDismiss = onDismissKeyboardTarget,
                onSelect = {
                    callbacks.core.onSelectVolumeKeysBehaviour(it)
                    onDismissKeyboardTarget()
                }
            )
        }
    }

    activeMouseTarget?.let { target ->
        when (target) {
            MousePickerTarget.MOUSE_SINGLE_TAP -> SettingsOptionPickerDialog(
                title = stringResource(R.string.settings_mouse_one_finger_tap),
                options = mouseClickActionOptions(),
                selectedValue = gesturePrefs.mouseSingleTapAction,
                onDismiss = onDismissMouseTarget,
                onSelect = {
                    callbacks.gesture.onSelectMouseSingleTapAction(it)
                    onDismissMouseTarget()
                }
            )
            MousePickerTarget.MOUSE_TWO_FINGER_TAP -> SettingsOptionPickerDialog(
                title = stringResource(R.string.settings_mouse_two_finger_tap),
                options = mouseClickActionOptions(),
                selectedValue = gesturePrefs.mouseTwoFingerTapAction,
                onDismiss = onDismissMouseTarget,
                onSelect = {
                    callbacks.gesture.onSelectMouseTwoFingerTapAction(it)
                    onDismissMouseTarget()
                }
            )
            MousePickerTarget.MOUSE_TWO_FINGER_ANCHOR -> SettingsOptionPickerDialog(
                title = stringResource(R.string.settings_mouse_two_finger_anchor),
                options = mouseTwoFingerAnchorOptions(),
                selectedValue = gesturePrefs.mouseTwoFingerAnchor,
                onDismiss = onDismissMouseTarget,
                onSelect = {
                    callbacks.gesture.onSelectMouseTwoFingerAnchor(it)
                    onDismissMouseTarget()
                }
            )
            MousePickerTarget.TUI_SCROLL_MODE -> SettingsOptionPickerDialog(
                title = stringResource(R.string.settings_tui_one_finger_scroll),
                options = tuiOneFingerScrollModeOptions(),
                selectedValue = gesturePrefs.tuiScrollMode,
                onDismiss = onDismissMouseTarget,
                onSelect = {
                    callbacks.gesture.onSelectTuiScrollMode(it)
                    onDismissMouseTarget()
                }
            )
            MousePickerTarget.TUI_TWO_FINGER_SCROLL_MODE -> SettingsOptionPickerDialog(
                title = stringResource(R.string.settings_tui_two_finger_scroll),
                options = tuiTwoFingerScrollModeOptions(),
                selectedValue = gesturePrefs.tuiTwoFingerScrollMode,
                onDismiss = onDismissMouseTarget,
                onSelect = {
                    callbacks.gesture.onSelectTuiTwoFingerScrollMode(it)
                    onDismissMouseTarget()
                }
            )
            MousePickerTarget.TUI_SCROLL_SPEED -> SettingsOptionPickerDialog(
                title = stringResource(R.string.settings_tui_scroll_speed),
                options = tuiScrollSpeedOptions(),
                selectedValue = gesturePrefs.tuiScrollSpeed,
                onDismiss = onDismissMouseTarget,
                onSelect = {
                    callbacks.gesture.onSelectTuiScrollSpeed(it)
                    onDismissMouseTarget()
                }
            )
        }
    }

    activeSplitPaneTarget?.let { target ->
        when (target) {
            SplitPanePickerTarget.TOOLBAR_VISIBILITY -> SettingsOptionPickerDialog(
                title = stringResource(R.string.settings_toolbar_visibility),
                options = splitToolbarVisibilityOptions(),
                selectedValue = splitPanePrefs.toolbarVisibility,
                onDismiss = onDismissSplitPaneTarget,
                onSelect = {
                    callbacks.splitPane.onSelectToolbarVisibility(it)
                    onDismissSplitPaneTarget()
                }
            )
            SplitPanePickerTarget.TOOLBAR_STYLE -> SettingsOptionPickerDialog(
                title = stringResource(R.string.settings_toolbar_style),
                options = splitToolbarStyleOptions(),
                selectedValue = splitPanePrefs.toolbarStyle,
                onDismiss = onDismissSplitPaneTarget,
                onSelect = {
                    callbacks.splitPane.onSelectToolbarStyle(it)
                    onDismissSplitPaneTarget()
                }
            )
        }
    }
}

/**
 * Legacy-compatible overload preserving existing positional/named parameter callers in tests.
 */
@Composable
fun TermuxExpressiveSettingsScreen(
    appVersion: String,
    onNavigateBack: () -> Unit,
    onOpenStyling: () -> Unit,
    onOpenBackgroundStyling: () -> Unit = {},
    onOpenExtraKeysEditor: () -> Unit = {},
    onOpenHelp: () -> Unit = {},
    onOpenAbout: () -> Unit,
    onOpenReport: () -> Unit,
    modifier: Modifier = Modifier,
    corePrefs: TermuxCorePreferencesState = TermuxCorePreferencesState(),
    onToggleSoftKeyboard: (Boolean) -> Unit = {},
    onToggleSoftKeyboardOnlyIfNoHardware: (Boolean) -> Unit = {},
    onToggleTerminalMarginAdjustment: (Boolean) -> Unit = {},
    onToggleKeepScreenOn: (Boolean) -> Unit = {},
    onSelectLogLevel: (Int) -> Unit = {},
    onToggleTerminalViewKeyLogging: (Boolean) -> Unit = {},
    onTogglePluginErrorNotifications: (Boolean) -> Unit = {},
    onToggleCrashReportNotifications: (Boolean) -> Unit = {},
    onSelectCursorStyle: (String) -> Unit = {},
    onSelectCursorBlinkRate: (Int) -> Unit = {},
    onSelectNightMode: (String) -> Unit = {},
    onToggleFullscreen: (Boolean) -> Unit = {},
    onSelectBellBehaviour: (String) -> Unit = {},
    onSelectTranscriptRows: (Int) -> Unit = {},
    onToggleOnClickUrlOpen: (Boolean) -> Unit = {},
    onToggleHideSoftKeyboardOnStartup: (Boolean) -> Unit = {},
    onToggleEnforceCharBasedInput: (Boolean) -> Unit = {},
    onSelectSoftKeyboardToggleBehaviour: (String) -> Unit = {},
    onSelectBackKeyBehaviour: (String) -> Unit = {},
    onSelectVolumeKeysBehaviour: (String) -> Unit = {},
    onToggleDisableHardwareKeyboardShortcuts: (Boolean) -> Unit = {},
    onToggleCtrlSpaceWorkaround: (Boolean) -> Unit = {},
    onToggleDisableSessionChangeToast: (Boolean) -> Unit = {},
    onResetAppearanceDefaults: () -> Unit = {},
    onResetKeyboardDefaults: () -> Unit = {},
    onResetDiagnosticsDefaults: () -> Unit = {},
    @Suppress("unused") onOpenTermuxConfig: (() -> Unit)? = null,
    gesturePrefs: TermuxGesturePreferencesState = TermuxGesturePreferencesState(),
    onSelectSingleTapAction: (String) -> Unit = {},
    onSelectDoubleTapAction: (String) -> Unit = {},
    onSelectTripleTapAction: (String) -> Unit = {},
    onSelectTwoFingerTapAction: (String) -> Unit = {},
    onSelectTapResponseMode: (String) -> Unit = {},
    onTogglePinchZoom: (Boolean) -> Unit = {},
    onToggleTwoFingerScroll: (Boolean) -> Unit = {},
    onToggleGestureHaptics: (Boolean) -> Unit = {},
    onToggleTouchMouseEnabled: (Boolean) -> Unit = {},
    onSelectMouseSingleTapAction: (String) -> Unit = {},
    onSelectMouseTwoFingerTapAction: (String) -> Unit = {},
    onSelectMouseTwoFingerAnchor: (String) -> Unit = {},
    onSelectTuiScrollMode: (String) -> Unit = {},
    onSelectTuiTwoFingerScrollMode: (String) -> Unit = {},
    onSelectTuiScrollSpeed: (String) -> Unit = {},
    onToggleTuiScrollInvert: (Boolean) -> Unit = {},
    onResetGestureDefaults: () -> Unit = {},
    initialRouteName: String? = null,
    splitPanePrefs: TermuxSplitPanePreferencesState = TermuxSplitPanePreferencesState(),
    onSelectSplitToolbarVisibility: (String) -> Unit = {},
    onSelectSplitToolbarStyle: (String) -> Unit = {},
    onToggleSplitDragSwap: (Boolean) -> Unit = {},
    onUpdateSplitEnabledPresets: (List<String>) -> Unit = {},
    onResetSplitPaneDefaults: () -> Unit = {}
) {
    TermuxExpressiveSettingsScreen(
        appVersion = appVersion,
        uiState = TermuxSettingsUiState(
            corePrefs = corePrefs,
            gesturePrefs = gesturePrefs,
            splitPanePrefs = splitPanePrefs
        ),
        callbacks = TermuxSettingsCallbacks(
            core = TermuxCoreSettingsCallbacks(
                onToggleSoftKeyboard = onToggleSoftKeyboard,
                onToggleSoftKeyboardOnlyIfNoHardware = onToggleSoftKeyboardOnlyIfNoHardware,
                onToggleTerminalMarginAdjustment = onToggleTerminalMarginAdjustment,
                onToggleKeepScreenOn = onToggleKeepScreenOn,
                onSelectLogLevel = onSelectLogLevel,
                onToggleTerminalViewKeyLogging = onToggleTerminalViewKeyLogging,
                onTogglePluginErrorNotifications = onTogglePluginErrorNotifications,
                onToggleCrashReportNotifications = onToggleCrashReportNotifications,
                onSelectCursorStyle = onSelectCursorStyle,
                onSelectCursorBlinkRate = onSelectCursorBlinkRate,
                onSelectNightMode = onSelectNightMode,
                onToggleFullscreen = onToggleFullscreen,
                onSelectBellBehaviour = onSelectBellBehaviour,
                onSelectTranscriptRows = onSelectTranscriptRows,
                onToggleOnClickUrlOpen = onToggleOnClickUrlOpen,
                onToggleHideSoftKeyboardOnStartup = onToggleHideSoftKeyboardOnStartup,
                onToggleEnforceCharBasedInput = onToggleEnforceCharBasedInput,
                onSelectSoftKeyboardToggleBehaviour = onSelectSoftKeyboardToggleBehaviour,
                onSelectBackKeyBehaviour = onSelectBackKeyBehaviour,
                onSelectVolumeKeysBehaviour = onSelectVolumeKeysBehaviour,
                onToggleDisableHardwareKeyboardShortcuts = onToggleDisableHardwareKeyboardShortcuts,
                onToggleCtrlSpaceWorkaround = onToggleCtrlSpaceWorkaround,
                onToggleDisableSessionChangeToast = onToggleDisableSessionChangeToast,
                onResetAppearanceDefaults = onResetAppearanceDefaults,
                onResetKeyboardDefaults = onResetKeyboardDefaults,
                onResetDiagnosticsDefaults = onResetDiagnosticsDefaults
            ),
            gesture = TermuxGestureSettingsCallbacks(
                onSelectSingleTapAction = onSelectSingleTapAction,
                onSelectDoubleTapAction = onSelectDoubleTapAction,
                onSelectTripleTapAction = onSelectTripleTapAction,
                onSelectTwoFingerTapAction = onSelectTwoFingerTapAction,
                onSelectTapResponseMode = onSelectTapResponseMode,
                onTogglePinchZoom = onTogglePinchZoom,
                onToggleTwoFingerScroll = onToggleTwoFingerScroll,
                onToggleGestureHaptics = onToggleGestureHaptics,
                onToggleTouchMouseEnabled = onToggleTouchMouseEnabled,
                onSelectMouseSingleTapAction = onSelectMouseSingleTapAction,
                onSelectMouseTwoFingerTapAction = onSelectMouseTwoFingerTapAction,
                onSelectMouseTwoFingerAnchor = onSelectMouseTwoFingerAnchor,
                onSelectTuiScrollMode = onSelectTuiScrollMode,
                onSelectTuiTwoFingerScrollMode = onSelectTuiTwoFingerScrollMode,
                onSelectTuiScrollSpeed = onSelectTuiScrollSpeed,
                onToggleTuiScrollInvert = onToggleTuiScrollInvert,
                onResetDefaults = onResetGestureDefaults
            ),
            splitPane = TermuxSplitPaneSettingsCallbacks(
                onSelectToolbarVisibility = onSelectSplitToolbarVisibility,
                onSelectToolbarStyle = onSelectSplitToolbarStyle,
                onToggleDragSwap = onToggleSplitDragSwap,
                onUpdateEnabledPresets = onUpdateSplitEnabledPresets,
                onResetDefaults = onResetSplitPaneDefaults
            ),
            navigation = TermuxSettingsNavigationCallbacks(
                onNavigateBack = onNavigateBack,
                onOpenStyling = onOpenStyling,
                onOpenBackgroundStyling = onOpenBackgroundStyling,
                onOpenExtraKeysEditor = onOpenExtraKeysEditor,
                onOpenHelp = onOpenHelp,
                onOpenAbout = onOpenAbout,
                onOpenReport = onOpenReport
            )
        ),
        modifier = modifier,
        initialRouteName = initialRouteName
    )
}
