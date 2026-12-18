package com.termux.app.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.KeyboardReturn
import androidx.compose.material.icons.automirrored.filled.Subject
import androidx.compose.material.icons.automirrored.filled.ViewQuilt
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AdsClick
import androidx.compose.material.icons.filled.BrightnessHigh
import androidx.compose.material.icons.filled.BrightnessMedium
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.DoNotDisturbOn
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.EditAttributes
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FormatBold
import androidx.compose.material.icons.filled.FormatLineSpacing
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardHide
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PanToolAlt
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.SwipeVertical
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.termux.R
import com.termux.app.terminal.split.SplitLayoutPreset
import com.termux.app.ui.components.StatusPill
import com.termux.app.ui.terminal.SnapLayoutWireframePreview
import com.termux.shared.logger.Logger

@Composable
internal fun MainSettingsContent(
    appVersion: String,
    navigation: TermuxSettingsNavigationCallbacks,
    onNavigateRoute: (SettingsRoute) -> Unit,
    modifier: Modifier = Modifier,
    corePrefs: TermuxCorePreferencesState = TermuxCorePreferencesState()
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        SettingsSectionHeader(title = stringResource(R.string.settings_section_terminal_controls))
        SettingsGroupCard {
            SettingsItemRow(
                icon = Icons.Default.Terminal,
                title = stringResource(R.string.settings_appearance_title),
                onClick = { onNavigateRoute(SettingsRoute.APPEARANCE_TERMINAL) }
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.Default.Palette,
                title = stringResource(R.string.settings_styling_title),
                onClick = navigation.onOpenStyling
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.Default.Wallpaper,
                title = stringResource(R.string.settings_background_title),
                subtitle = backgroundSettingsSummary(corePrefs),
                onClick = navigation.onOpenBackgroundStyling
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.Default.Keyboard,
                title = stringResource(R.string.settings_keyboard_title),
                onClick = { onNavigateRoute(SettingsRoute.KEYBOARD_INPUT) }
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.Default.Dialpad,
                title = stringResource(R.string.settings_extra_keys_title),
                onClick = navigation.onOpenExtraKeysEditor
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.AutoMirrored.Filled.ViewQuilt,
                title = stringResource(R.string.settings_split_pane_title),
                onClick = { onNavigateRoute(SettingsRoute.SPLIT_PANE) }
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.Default.TouchApp,
                title = stringResource(R.string.settings_gestures_title),
                onClick = { onNavigateRoute(SettingsRoute.GESTURES) }
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.Default.BugReport,
                title = stringResource(R.string.settings_diagnostics_title),
                onClick = { onNavigateRoute(SettingsRoute.DIAGNOSTICS) }
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        SettingsSectionHeader(title = stringResource(R.string.settings_section_backup_restore))
        SettingsGroupCard {
            SettingsItemRow(
                icon = Icons.Default.SaveAlt,
                title = stringResource(R.string.settings_backup_config),
                subtitle = stringResource(R.string.settings_backup_config_desc),
                onClick = navigation.onBackupConfig
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.Default.Download,
                title = stringResource(R.string.settings_restore_config),
                subtitle = stringResource(R.string.settings_restore_config_desc),
                onClick = navigation.onRestoreConfig
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        SettingsSectionHeader(title = stringResource(R.string.settings_section_info_help))
        SettingsGroupCard {
            SettingsItemRow(
                icon = Icons.AutoMirrored.Filled.HelpOutline,
                title = stringResource(R.string.settings_help_title),
                onClick = navigation.onOpenHelp
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.Default.Extension,
                title = stringResource(R.string.settings_system_report_title),
                onClick = navigation.onOpenReport
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.Default.Info,
                title = stringResource(R.string.settings_about_title),
                subtitle = stringResource(R.string.settings_about_version, appVersion),
                onClick = navigation.onOpenAbout
            )
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
internal fun TermuxAppearanceSettingsContent(
    corePrefs: TermuxCorePreferencesState,
    callbacks: TermuxCoreSettingsCallbacks,
    onPickTarget: (AppearancePickerTarget) -> Unit,
    modifier: Modifier = Modifier,
    onOpenStyling: () -> Unit = {},
    onOpenBackgroundStyling: () -> Unit = {}
) {
    val props = corePrefs.properties
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        SettingsSectionHeader(title = stringResource(R.string.settings_section_appearance_cursor))
        SettingsGroupCard {
            SettingsItemRow(
                icon = Icons.Default.EditAttributes,
                title = stringResource(R.string.settings_cursor_style),
                subtitle = cursorStyleLabel(props.cursorStyle),
                onClick = { onPickTarget(AppearancePickerTarget.CURSOR_STYLE) }
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.Default.Timer,
                title = stringResource(R.string.settings_cursor_blink),
                subtitle = cursorBlinkRateLabel(props.cursorBlinkRate),
                onClick = { onPickTarget(AppearancePickerTarget.CURSOR_BLINK_RATE) }
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.Default.BrightnessMedium,
                title = stringResource(R.string.settings_app_theme),
                subtitle = nightModeLabel(props.nightMode),
                onClick = { onPickTarget(AppearancePickerTarget.NIGHT_MODE) }
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                icon = Icons.Default.Fullscreen,
                title = stringResource(R.string.settings_fullscreen),
                checked = props.fullscreen,
                onCheckedChange = callbacks.onToggleFullscreen
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                icon = Icons.Default.BrightnessHigh,
                title = stringResource(R.string.settings_keep_screen_on),
                checked = corePrefs.keepScreenOn,
                onCheckedChange = callbacks.onToggleKeepScreenOn
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                icon = Icons.Default.Tune,
                title = stringResource(R.string.settings_margin_adjustment),
                subtitle = stringResource(R.string.settings_margin_adjustment_desc),
                checked = corePrefs.terminalMarginAdjustment,
                onCheckedChange = callbacks.onToggleTerminalMarginAdjustment
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        SettingsSectionHeader(title = stringResource(R.string.settings_section_theme_background))
        SettingsGroupCard {
            SettingsItemRow(
                icon = Icons.Default.Palette,
                title = stringResource(R.string.settings_styling_title),
                onClick = onOpenStyling
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.Default.Wallpaper,
                title = stringResource(R.string.settings_background_title),
                subtitle = backgroundSettingsSummary(corePrefs),
                onClick = onOpenBackgroundStyling
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        SettingsSectionHeader(title = stringResource(R.string.settings_section_terminal_behavior))
        SettingsGroupCard {
            SettingsItemRow(
                icon = Icons.Default.Vibration,
                title = stringResource(R.string.settings_bell_behavior),
                subtitle = bellBehaviourLabel(props.bellBehaviour),
                onClick = { onPickTarget(AppearancePickerTarget.BELL_BEHAVIOUR) }
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.Default.History,
                title = stringResource(R.string.settings_transcript_rows),
                subtitle = transcriptRowsLabel(props.transcriptRows),
                onClick = { onPickTarget(AppearancePickerTarget.TRANSCRIPT_ROWS) }
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                icon = Icons.Default.Link,
                title = stringResource(R.string.settings_open_url_on_tap),
                checked = props.onClickUrlOpen,
                onCheckedChange = callbacks.onToggleOnClickUrlOpen
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                icon = Icons.Default.FormatBold,
                title = stringResource(R.string.settings_bold_as_bright),
                subtitle = stringResource(R.string.settings_bold_as_bright_desc),
                checked = corePrefs.boldAsBright,
                onCheckedChange = callbacks.onToggleBoldAsBright
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                icon = Icons.Default.Code,
                title = stringResource(R.string.settings_font_ligatures),
                subtitle = stringResource(R.string.settings_font_ligatures_desc),
                checked = corePrefs.fontLigatures,
                onCheckedChange = callbacks.onToggleFontLigatures
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.Default.FormatLineSpacing,
                title = stringResource(R.string.settings_line_spacing),
                subtitle = lineSpacingLabel(corePrefs.lineSpacingPercent),
                onClick = { onPickTarget(AppearancePickerTarget.LINE_SPACING) }
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        SettingsSectionHeader(title = stringResource(R.string.settings_section_recovery))
        SettingsGroupCard {
            SettingsItemRow(
                icon = Icons.Default.RestartAlt,
                title = stringResource(R.string.settings_reset_appearance),
                onClick = callbacks.onResetAppearanceDefaults
            )
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
private fun backgroundSettingsSummary(corePrefs: TermuxCorePreferencesState): String = when {
    corePrefs.hasPortraitBackground && corePrefs.hasLandscapeBackground ->
        stringResource(R.string.settings_background_summary_both, corePrefs.backgroundOpacityPercent)
    corePrefs.hasPortraitBackground ->
        stringResource(R.string.settings_background_summary_portrait, corePrefs.backgroundOpacityPercent)
    corePrefs.hasLandscapeBackground ->
        stringResource(R.string.settings_background_summary_landscape, corePrefs.backgroundOpacityPercent)
    else ->
        stringResource(R.string.settings_background_summary_none, corePrefs.backgroundOpacityPercent)
}

@Composable
internal fun TermuxKeyboardSettingsContent(
    corePrefs: TermuxCorePreferencesState,
    callbacks: TermuxCoreSettingsCallbacks,
    onPickTarget: (KeyboardPickerTarget) -> Unit,
    modifier: Modifier = Modifier
) {
    val props = corePrefs.properties
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        SettingsSectionHeader(title = stringResource(R.string.settings_section_virtual_keyboard))
        SettingsGroupCard {
            SettingsSwitchRow(
                icon = Icons.Default.Keyboard,
                title = stringResource(R.string.settings_enable_soft_keyboard),
                checked = corePrefs.softKeyboardEnabled,
                onCheckedChange = callbacks.onToggleSoftKeyboard
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                icon = Icons.Default.Keyboard,
                title = stringResource(R.string.settings_only_without_hardware_keyboard),
                checked = corePrefs.softKeyboardOnlyIfNoHardware,
                onCheckedChange = callbacks.onToggleSoftKeyboardOnlyIfNoHardware
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                icon = Icons.Default.KeyboardHide,
                title = stringResource(R.string.settings_hide_keyboard_startup),
                checked = props.hideSoftKeyboardOnStartup,
                onCheckedChange = callbacks.onToggleHideSoftKeyboardOnStartup
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                icon = Icons.Default.Code,
                title = stringResource(R.string.settings_char_based_input),
                subtitle = stringResource(R.string.settings_char_based_input_desc),
                checked = props.enforceCharBasedInput,
                onCheckedChange = callbacks.onToggleEnforceCharBasedInput
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.Default.Tune,
                title = stringResource(R.string.settings_keyboard_toggle_behavior),
                subtitle = softKeyboardToggleLabel(props.softKeyboardToggleBehaviour),
                onClick = { onPickTarget(KeyboardPickerTarget.SOFT_KEYBOARD_TOGGLE) }
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        SettingsSectionHeader(title = stringResource(R.string.settings_section_hardware_shortcuts))
        SettingsGroupCard {
            SettingsItemRow(
                icon = Icons.AutoMirrored.Filled.KeyboardReturn,
                title = stringResource(R.string.settings_back_key),
                subtitle = backKeyLabel(props.backKeyBehaviour),
                onClick = { onPickTarget(KeyboardPickerTarget.BACK_KEY) }
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.AutoMirrored.Filled.VolumeUp,
                title = stringResource(R.string.settings_volume_keys),
                subtitle = volumeKeysLabel(props.volumeKeysBehaviour),
                onClick = { onPickTarget(KeyboardPickerTarget.VOLUME_KEYS) }
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                icon = Icons.Default.DoNotDisturbOn,
                title = stringResource(R.string.settings_disable_hw_shortcuts),
                subtitle = stringResource(R.string.settings_disable_hw_shortcuts_desc),
                checked = props.disableHardwareKeyboardShortcuts,
                onCheckedChange = callbacks.onToggleDisableHardwareKeyboardShortcuts
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                icon = Icons.Default.Terminal,
                title = stringResource(R.string.settings_ctrl_space_workaround),
                subtitle = stringResource(R.string.settings_ctrl_space_workaround_desc),
                checked = props.ctrlSpaceWorkaround,
                onCheckedChange = callbacks.onToggleCtrlSpaceWorkaround
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        SettingsSectionHeader(title = stringResource(R.string.settings_section_recovery))
        SettingsGroupCard {
            SettingsItemRow(
                icon = Icons.Default.RestartAlt,
                title = stringResource(R.string.settings_reset_keyboard),
                onClick = callbacks.onResetKeyboardDefaults
            )
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
internal fun TermuxGestureSettingsContent(
    gesturePrefs: TermuxGesturePreferencesState,
    callbacks: TermuxGestureSettingsCallbacks,
    onPickGestureAction: (GestureActionTarget) -> Unit,
    onPickTapResponseMode: () -> Unit,
    onPickMouseTarget: (MousePickerTarget) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        SettingsSectionHeader(title = stringResource(R.string.settings_section_tap_actions))
        SettingsGroupCard {
            SettingsItemRow(
                icon = Icons.Default.TouchApp,
                title = stringResource(R.string.settings_single_tap),
                subtitle = gestureActionLabel(gesturePrefs.singleTapAction),
                onClick = { onPickGestureAction(GestureActionTarget.SINGLE_TAP) }
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.Default.AdsClick,
                title = stringResource(R.string.settings_double_tap),
                subtitle = gestureActionLabel(gesturePrefs.doubleTapAction),
                onClick = { onPickGestureAction(GestureActionTarget.DOUBLE_TAP) }
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.AutoMirrored.Filled.Subject,
                title = stringResource(R.string.settings_triple_tap),
                subtitle = gestureActionLabel(gesturePrefs.tripleTapAction),
                onClick = { onPickGestureAction(GestureActionTarget.TRIPLE_TAP) }
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.Default.PanToolAlt,
                title = stringResource(R.string.settings_two_finger_tap),
                subtitle = gestureActionLabel(gesturePrefs.twoFingerTapAction),
                onClick = { onPickGestureAction(GestureActionTarget.TWO_FINGER_TAP) }
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        SettingsSectionHeader(title = stringResource(R.string.settings_section_response_nav))
        SettingsGroupCard {
            SettingsItemRow(
                icon = Icons.Default.Speed,
                title = stringResource(R.string.settings_tap_response),
                subtitle = tapResponseModeLabel(gesturePrefs.tapResponseMode),
                onClick = onPickTapResponseMode
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                icon = Icons.Default.ZoomIn,
                title = stringResource(R.string.settings_pinch_zoom),
                checked = gesturePrefs.pinchZoomEnabled,
                onCheckedChange = callbacks.onTogglePinchZoom
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                icon = Icons.Default.SwipeVertical,
                title = stringResource(R.string.settings_two_finger_scroll),
                checked = gesturePrefs.twoFingerScrollEnabled,
                onCheckedChange = callbacks.onToggleTwoFingerScroll
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                icon = Icons.Default.Vibration,
                title = stringResource(R.string.settings_gesture_haptics),
                checked = gesturePrefs.hapticFeedbackEnabled,
                onCheckedChange = callbacks.onToggleGestureHaptics
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        SettingsSectionHeader(title = stringResource(R.string.settings_section_mouse_sim))
        SettingsGroupCard {
            SettingsSwitchRow(
                icon = Icons.Default.Mouse,
                title = stringResource(R.string.settings_touch_mouse),
                subtitle = stringResource(R.string.settings_touch_mouse_desc),
                checked = gesturePrefs.touchMouseEnabled,
                onCheckedChange = callbacks.onToggleTouchMouseEnabled
            )
            if (gesturePrefs.touchMouseEnabled) {
                SettingsRowDivider()
                SettingsItemRow(
                    icon = Icons.Default.AdsClick,
                    title = stringResource(R.string.settings_mouse_one_finger_tap),
                    subtitle = mouseClickActionLabel(gesturePrefs.mouseSingleTapAction),
                    onClick = { onPickMouseTarget(MousePickerTarget.MOUSE_SINGLE_TAP) }
                )
                SettingsRowDivider()
                SettingsItemRow(
                    icon = Icons.Default.PanToolAlt,
                    title = stringResource(R.string.settings_mouse_two_finger_tap),
                    subtitle = mouseClickActionLabel(gesturePrefs.mouseTwoFingerTapAction),
                    onClick = { onPickMouseTarget(MousePickerTarget.MOUSE_TWO_FINGER_TAP) }
                )
                SettingsRowDivider()
                SettingsItemRow(
                    icon = Icons.Default.MyLocation,
                    title = stringResource(R.string.settings_mouse_two_finger_anchor),
                    subtitle = mouseTwoFingerAnchorLabel(gesturePrefs.mouseTwoFingerAnchor),
                    onClick = { onPickMouseTarget(MousePickerTarget.MOUSE_TWO_FINGER_ANCHOR) }
                )
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        SettingsSectionHeader(title = stringResource(R.string.settings_section_tui_scroll))
        SettingsGroupCard {
            SettingsItemRow(
                icon = Icons.Default.SwipeVertical,
                title = stringResource(R.string.settings_tui_one_finger_scroll),
                subtitle = tuiOneFingerScrollModeLabel(gesturePrefs.tuiScrollMode),
                onClick = { onPickMouseTarget(MousePickerTarget.TUI_SCROLL_MODE) }
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.Default.PanToolAlt,
                title = stringResource(R.string.settings_tui_two_finger_scroll),
                subtitle = tuiTwoFingerScrollModeLabel(gesturePrefs.tuiTwoFingerScrollMode),
                onClick = { onPickMouseTarget(MousePickerTarget.TUI_TWO_FINGER_SCROLL_MODE) }
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.Default.Speed,
                title = stringResource(R.string.settings_tui_scroll_speed),
                subtitle = tuiScrollSpeedLabel(gesturePrefs.tuiScrollSpeed),
                onClick = { onPickMouseTarget(MousePickerTarget.TUI_SCROLL_SPEED) }
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                icon = Icons.Default.Tune,
                title = stringResource(R.string.settings_tui_scroll_invert),
                checked = gesturePrefs.tuiScrollInvert,
                onCheckedChange = callbacks.onToggleTuiScrollInvert
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        SettingsSectionHeader(title = stringResource(R.string.settings_section_recovery))
        SettingsGroupCard {
            SettingsItemRow(
                icon = Icons.Default.RestartAlt,
                title = stringResource(R.string.settings_reset_gestures),
                onClick = callbacks.onResetDefaults
            )
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
internal fun TermuxDiagnosticsSettingsContent(
    corePrefs: TermuxCorePreferencesState,
    callbacks: TermuxCoreSettingsCallbacks,
    onOpenLogLevelPicker: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val logLevelLabel = remember(corePrefs.logLevel, context) {
        Logger.getLogLevelLabel(context, corePrefs.logLevel, true)
    }
    val props = corePrefs.properties

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        SettingsSectionHeader(title = stringResource(R.string.settings_section_logging))
        SettingsGroupCard {
            SettingsItemRow(
                icon = Icons.Default.BugReport,
                title = stringResource(R.string.settings_log_level),
                subtitle = logLevelLabel,
                onClick = onOpenLogLevelPicker
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                icon = Icons.Default.Code,
                title = stringResource(R.string.settings_key_logging),
                subtitle = stringResource(R.string.settings_key_logging_desc),
                checked = corePrefs.terminalViewKeyLogging,
                onCheckedChange = callbacks.onToggleTerminalViewKeyLogging
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        SettingsSectionHeader(title = stringResource(R.string.settings_section_notifications))
        SettingsGroupCard {
            SettingsSwitchRow(
                icon = Icons.Default.Notifications,
                title = stringResource(R.string.settings_plugin_error_notif),
                checked = corePrefs.pluginErrorNotifications,
                onCheckedChange = callbacks.onTogglePluginErrorNotifications
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                icon = Icons.Default.Notifications,
                title = stringResource(R.string.settings_crash_report_notif),
                checked = corePrefs.crashReportNotifications,
                onCheckedChange = callbacks.onToggleCrashReportNotifications
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                icon = Icons.Default.NotificationsOff,
                title = stringResource(R.string.settings_hide_session_toast),
                checked = props.disableSessionChangeToast,
                onCheckedChange = callbacks.onToggleDisableSessionChangeToast
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        SettingsSectionHeader(title = stringResource(R.string.settings_section_recovery))
        SettingsGroupCard {
            SettingsItemRow(
                icon = Icons.Default.RestartAlt,
                title = stringResource(R.string.settings_reset_diagnostics),
                onClick = callbacks.onResetDiagnosticsDefaults
            )
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
internal fun TermuxSplitPaneSettingsContent(
    splitPanePrefs: TermuxSplitPanePreferencesState,
    callbacks: TermuxSplitPaneSettingsCallbacks,
    onPickTarget: (SplitPanePickerTarget) -> Unit,
    modifier: Modifier = Modifier
) {
    val selectedIds = splitPanePrefs.enabledPresetIds
        .distinct()
        .take(SplitLayoutPreset.MAX_ENABLED_PRESETS)

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        SettingsSectionHeader(title = stringResource(R.string.settings_section_split_toolbar))
        SettingsGroupCard {
            SettingsItemRow(
                icon = Icons.Default.Tune,
                title = stringResource(R.string.settings_toolbar_visibility),
                subtitle = splitToolbarVisibilityLabel(splitPanePrefs.toolbarVisibility),
                onClick = { onPickTarget(SplitPanePickerTarget.TOOLBAR_VISIBILITY) }
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.Default.Palette,
                title = stringResource(R.string.settings_toolbar_style),
                subtitle = splitToolbarStyleLabel(splitPanePrefs.toolbarStyle),
                onClick = { onPickTarget(SplitPanePickerTarget.TOOLBAR_STYLE) }
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        SettingsSectionHeader(title = stringResource(R.string.settings_section_pane_interaction))
        SettingsGroupCard {
            SettingsSwitchRow(
                icon = Icons.Default.TouchApp,
                title = stringResource(R.string.settings_drag_swap),
                subtitle = stringResource(R.string.settings_drag_swap_desc),
                checked = splitPanePrefs.dragSwapEnabled,
                onCheckedChange = callbacks.onToggleDragSwap
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 6.dp)
        ) {
            Text(
                text = stringResource(R.string.settings_snap_picker_layouts),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            StatusPill(
                label = stringResource(
                    R.string.settings_snap_picker_count,
                    selectedIds.size,
                    SplitLayoutPreset.MAX_ENABLED_PRESETS
                ),
                badgeColor = if (selectedIds.size >= SplitLayoutPreset.MAX_ENABLED_PRESETS) {
                    MaterialTheme.colorScheme.secondary
                } else {
                    MaterialTheme.colorScheme.primary
                }
            )
        }

        SettingsGroupCard {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp)
            ) {
                val presetRows = remember { SplitLayoutPreset.entries.chunked(2) }
                presetRows.forEach { rowPresets ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        rowPresets.forEach { preset ->
                            val isSelected = preset.id in selectedIds
                            val canAdd = selectedIds.size < SplitLayoutPreset.MAX_ENABLED_PRESETS
                            val canRemove = selectedIds.size > 1
                            val presetLabel = stringResource(preset.labelRes)
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable {
                                        val next = if (isSelected) {
                                            if (canRemove) selectedIds.filter { it != preset.id } else selectedIds
                                        } else {
                                            if (canAdd) selectedIds + preset.id else selectedIds
                                        }
                                        if (next != selectedIds) {
                                            callbacks.onUpdateEnabledPresets(next)
                                        }
                                    }
                            ) {
                                SnapLayoutWireframePreview(
                                    preset = preset,
                                    isSelectedCard = isSelected,
                                    height = 68.dp
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = if (isSelected) "✓ $presetLabel" else presetLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontSize = 11.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (rowPresets.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        SettingsSectionHeader(title = stringResource(R.string.settings_section_recovery))
        SettingsGroupCard {
            SettingsItemRow(
                icon = Icons.Default.RestartAlt,
                title = stringResource(R.string.settings_reset_split_pane),
                onClick = callbacks.onResetDefaults
            )
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}
