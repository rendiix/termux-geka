package com.termux.app.ui.settings

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.res.stringResource
import com.termux.R
import com.termux.shared.termux.settings.preferences.TermuxPreferenceConstants.TERMUX_APP
import com.termux.shared.termux.settings.properties.TermuxPropertyConstants

@Immutable
internal data class SettingsPickerOption<T>(
    val value: T,
    val label: String,
    val description: String = ""
)

internal enum class SettingsRoute {
    MAIN,
    APPEARANCE_TERMINAL,
    KEYBOARD_INPUT,
    SPLIT_PANE,
    GESTURES,
    DIAGNOSTICS
}

internal enum class GestureActionTarget(@StringRes val titleRes: Int) {
    SINGLE_TAP(R.string.settings_single_tap),
    DOUBLE_TAP(R.string.settings_double_tap),
    TRIPLE_TAP(R.string.settings_triple_tap),
    TWO_FINGER_TAP(R.string.settings_two_finger_tap)
}

internal enum class AppearancePickerTarget {
    CURSOR_STYLE,
    CURSOR_BLINK_RATE,
    NIGHT_MODE,
    BELL_BEHAVIOUR,
    TRANSCRIPT_ROWS,
    LINE_SPACING
}

internal enum class KeyboardPickerTarget {
    SOFT_KEYBOARD_TOGGLE,
    BACK_KEY,
    VOLUME_KEYS
}

internal enum class MousePickerTarget {
    MOUSE_SINGLE_TAP,
    MOUSE_TWO_FINGER_TAP,
    MOUSE_TWO_FINGER_ANCHOR,
    TUI_SCROLL_MODE,
    TUI_TWO_FINGER_SCROLL_MODE,
    TUI_SCROLL_SPEED
}

internal enum class SplitPanePickerTarget {
    TOOLBAR_VISIBILITY,
    TOOLBAR_STYLE
}

@Composable
internal fun splitToolbarVisibilityOptions(): List<SettingsPickerOption<String>> = listOf(
    SettingsPickerOption(
        TERMUX_APP.SPLIT_PANE_TOOLBAR_VISIBILITY_ALWAYS,
        stringResource(R.string.opt_split_vis_always)
    ),
    SettingsPickerOption(
        TERMUX_APP.SPLIT_PANE_TOOLBAR_VISIBILITY_AUTO_HIDE,
        stringResource(R.string.opt_split_vis_auto_hide),
        stringResource(R.string.opt_split_vis_auto_hide_desc)
    ),
    SettingsPickerOption(
        TERMUX_APP.SPLIT_PANE_TOOLBAR_VISIBILITY_HIDDEN,
        stringResource(R.string.opt_split_vis_hidden),
        stringResource(R.string.opt_split_vis_hidden_desc)
    )
)

@Composable
internal fun splitToolbarStyleOptions(): List<SettingsPickerOption<String>> = listOf(
    SettingsPickerOption(
        TERMUX_APP.SPLIT_PANE_TOOLBAR_STYLE_SOLID,
        stringResource(R.string.opt_split_style_solid)
    ),
    SettingsPickerOption(
        TERMUX_APP.SPLIT_PANE_TOOLBAR_STYLE_COMPACT,
        stringResource(R.string.opt_split_style_compact),
        stringResource(R.string.opt_split_style_compact_desc)
    ),
    SettingsPickerOption(
        TERMUX_APP.SPLIT_PANE_TOOLBAR_STYLE_TRANSPARENT,
        stringResource(R.string.opt_split_style_transparent),
        stringResource(R.string.opt_split_style_transparent_desc)
    )
)

@Composable
internal fun splitToolbarVisibilityLabel(mode: String): String = when (mode) {
    TERMUX_APP.SPLIT_PANE_TOOLBAR_VISIBILITY_AUTO_HIDE -> stringResource(R.string.opt_split_vis_auto_hide)
    TERMUX_APP.SPLIT_PANE_TOOLBAR_VISIBILITY_HIDDEN -> stringResource(R.string.opt_split_vis_hidden)
    else -> stringResource(R.string.opt_split_vis_always)
}

@Composable
internal fun splitToolbarStyleLabel(style: String): String = when (style) {
    TERMUX_APP.SPLIT_PANE_TOOLBAR_STYLE_COMPACT -> stringResource(R.string.opt_split_style_compact)
    TERMUX_APP.SPLIT_PANE_TOOLBAR_STYLE_TRANSPARENT -> stringResource(R.string.opt_split_style_transparent)
    else -> stringResource(R.string.opt_split_style_solid)
}

@Composable
internal fun mouseClickActionOptions(): List<SettingsPickerOption<String>> = listOf(
    SettingsPickerOption(TERMUX_APP.GESTURE_MOUSE_ACTION_LEFT_CLICK, stringResource(R.string.opt_mouse_left_click)),
    SettingsPickerOption(TERMUX_APP.GESTURE_MOUSE_ACTION_RIGHT_CLICK, stringResource(R.string.opt_mouse_right_click)),
    SettingsPickerOption(TERMUX_APP.GESTURE_MOUSE_ACTION_MIDDLE_CLICK, stringResource(R.string.opt_mouse_middle_click)),
    SettingsPickerOption(TERMUX_APP.GESTURE_MOUSE_ACTION_SHELL_GESTURE, stringResource(R.string.opt_mouse_shell_gesture)),
    SettingsPickerOption(TERMUX_APP.GESTURE_MOUSE_ACTION_NONE, stringResource(R.string.opt_mouse_none))
)

@Composable
internal fun mouseTwoFingerAnchorOptions(): List<SettingsPickerOption<String>> = listOf(
    SettingsPickerOption(TERMUX_APP.GESTURE_MOUSE_ANCHOR_PRIMARY_FINGER, stringResource(R.string.opt_mouse_anchor_primary)),
    SettingsPickerOption(TERMUX_APP.GESTURE_MOUSE_ANCHOR_MIDPOINT, stringResource(R.string.opt_mouse_anchor_midpoint))
)

@Composable
internal fun mouseClickActionLabel(action: String): String = when (action) {
    TERMUX_APP.GESTURE_MOUSE_ACTION_LEFT_CLICK -> stringResource(R.string.opt_mouse_left_click)
    TERMUX_APP.GESTURE_MOUSE_ACTION_RIGHT_CLICK -> stringResource(R.string.opt_mouse_right_click)
    TERMUX_APP.GESTURE_MOUSE_ACTION_MIDDLE_CLICK -> stringResource(R.string.opt_mouse_middle_click)
    TERMUX_APP.GESTURE_MOUSE_ACTION_SHELL_GESTURE -> stringResource(R.string.opt_mouse_shell_gesture)
    else -> stringResource(R.string.opt_mouse_none)
}

@Composable
internal fun mouseTwoFingerAnchorLabel(anchor: String): String = when (anchor) {
    TERMUX_APP.GESTURE_MOUSE_ANCHOR_MIDPOINT -> stringResource(R.string.opt_mouse_anchor_midpoint)
    else -> stringResource(R.string.opt_mouse_anchor_primary)
}

@Composable
internal fun tuiOneFingerScrollModeOptions(): List<SettingsPickerOption<String>> = listOf(
    SettingsPickerOption(
        TERMUX_APP.GESTURE_TUI_SCROLL_MODE_AUTO,
        stringResource(R.string.opt_tui_1f_auto),
        stringResource(R.string.opt_tui_1f_auto_desc)
    ),
    SettingsPickerOption(
        TERMUX_APP.GESTURE_TUI_SCROLL_MODE_ARROWS,
        stringResource(R.string.opt_tui_1f_arrows),
        stringResource(R.string.opt_tui_1f_arrows_desc)
    ),
    SettingsPickerOption(
        TERMUX_APP.GESTURE_TUI_SCROLL_MODE_PAGE,
        stringResource(R.string.opt_tui_1f_page),
        stringResource(R.string.opt_tui_1f_page_desc)
    ),
    SettingsPickerOption(
        TERMUX_APP.GESTURE_TUI_SCROLL_MODE_HISTORY,
        stringResource(R.string.opt_tui_1f_history),
        stringResource(R.string.opt_tui_1f_history_desc)
    )
)

@Composable
internal fun tuiTwoFingerScrollModeOptions(): List<SettingsPickerOption<String>> = listOf(
    SettingsPickerOption(
        TERMUX_APP.GESTURE_TUI_SCROLL_MODE_AUTO,
        stringResource(R.string.opt_tui_2f_auto),
        stringResource(R.string.opt_tui_2f_auto_desc)
    ),
    SettingsPickerOption(
        TERMUX_APP.GESTURE_TUI_SCROLL_MODE_PAGE,
        stringResource(R.string.opt_tui_2f_page),
        stringResource(R.string.opt_tui_2f_page_desc)
    ),
    SettingsPickerOption(
        TERMUX_APP.GESTURE_TUI_SCROLL_MODE_ARROWS,
        stringResource(R.string.opt_tui_2f_arrows),
        stringResource(R.string.opt_tui_2f_arrows_desc)
    ),
    SettingsPickerOption(
        TERMUX_APP.GESTURE_TUI_SCROLL_MODE_HISTORY,
        stringResource(R.string.opt_tui_2f_history),
        stringResource(R.string.opt_tui_2f_history_desc)
    )
)

@Composable
internal fun tuiScrollSpeedOptions(): List<SettingsPickerOption<String>> = listOf(
    SettingsPickerOption(TERMUX_APP.GESTURE_TUI_SCROLL_SPEED_SLOW, stringResource(R.string.opt_tui_speed_slow)),
    SettingsPickerOption(TERMUX_APP.GESTURE_TUI_SCROLL_SPEED_NORMAL, stringResource(R.string.opt_tui_speed_normal)),
    SettingsPickerOption(TERMUX_APP.GESTURE_TUI_SCROLL_SPEED_FAST, stringResource(R.string.opt_tui_speed_fast))
)

@Composable
internal fun tuiOneFingerScrollModeLabel(mode: String): String = when (mode) {
    TERMUX_APP.GESTURE_TUI_SCROLL_MODE_ARROWS -> stringResource(R.string.opt_tui_1f_arrows)
    TERMUX_APP.GESTURE_TUI_SCROLL_MODE_PAGE -> stringResource(R.string.opt_tui_1f_page)
    TERMUX_APP.GESTURE_TUI_SCROLL_MODE_HISTORY -> stringResource(R.string.opt_tui_1f_history)
    else -> stringResource(R.string.opt_tui_1f_auto)
}

@Composable
internal fun tuiTwoFingerScrollModeLabel(mode: String): String = when (mode) {
    TERMUX_APP.GESTURE_TUI_SCROLL_MODE_PAGE -> stringResource(R.string.opt_tui_2f_page)
    TERMUX_APP.GESTURE_TUI_SCROLL_MODE_ARROWS -> stringResource(R.string.opt_tui_2f_arrows)
    TERMUX_APP.GESTURE_TUI_SCROLL_MODE_HISTORY -> stringResource(R.string.opt_tui_2f_history)
    else -> stringResource(R.string.opt_tui_2f_auto)
}

@Composable
internal fun tuiScrollSpeedLabel(speed: String): String = when (speed) {
    TERMUX_APP.GESTURE_TUI_SCROLL_SPEED_SLOW -> stringResource(R.string.opt_tui_speed_slow)
    TERMUX_APP.GESTURE_TUI_SCROLL_SPEED_FAST -> stringResource(R.string.opt_tui_speed_fast)
    else -> stringResource(R.string.opt_tui_speed_normal)
}

@Composable
internal fun gestureActionOptions(): List<SettingsPickerOption<String>> = listOf(
    SettingsPickerOption(TERMUX_APP.GESTURE_ACTION_SHOW_KEYBOARD, stringResource(R.string.opt_gesture_show_keyboard)),
    SettingsPickerOption(TERMUX_APP.GESTURE_ACTION_SELECT_WORD, stringResource(R.string.opt_gesture_select_word)),
    SettingsPickerOption(TERMUX_APP.GESTURE_ACTION_SELECT_LINE, stringResource(R.string.opt_gesture_select_line)),
    SettingsPickerOption(TERMUX_APP.GESTURE_ACTION_PASTE, stringResource(R.string.opt_gesture_paste)),
    SettingsPickerOption(TERMUX_APP.GESTURE_ACTION_CONTEXT_MENU, stringResource(R.string.opt_gesture_context_menu)),
    SettingsPickerOption(TERMUX_APP.GESTURE_ACTION_TOGGLE_TOOLBAR, stringResource(R.string.opt_gesture_toggle_toolbar)),
    SettingsPickerOption(TERMUX_APP.GESTURE_ACTION_RESET_ZOOM, stringResource(R.string.opt_gesture_reset_zoom)),
    SettingsPickerOption(TERMUX_APP.GESTURE_ACTION_NONE, stringResource(R.string.opt_gesture_none))
)

@Composable
internal fun tapResponseModeOptions(): List<SettingsPickerOption<String>> = listOf(
    SettingsPickerOption(
        TERMUX_APP.GESTURE_TAP_RESPONSE_BALANCED,
        stringResource(R.string.opt_tap_balanced),
        stringResource(R.string.opt_tap_balanced_desc)
    ),
    SettingsPickerOption(
        TERMUX_APP.GESTURE_TAP_RESPONSE_INSTANT,
        stringResource(R.string.opt_tap_instant),
        stringResource(R.string.opt_tap_instant_desc)
    )
)

@Composable
internal fun cursorStyleOptions(): List<SettingsPickerOption<String>> = listOf(
    SettingsPickerOption(TermuxPropertyConstants.VALUE_TERMINAL_CURSOR_STYLE_BAR, stringResource(R.string.opt_cursor_bar)),
    SettingsPickerOption(TermuxPropertyConstants.VALUE_TERMINAL_CURSOR_STYLE_BLOCK, stringResource(R.string.opt_cursor_block)),
    SettingsPickerOption(TermuxPropertyConstants.VALUE_TERMINAL_CURSOR_STYLE_UNDERLINE, stringResource(R.string.opt_cursor_underline))
)

@Composable
internal fun cursorBlinkRateOptions(): List<SettingsPickerOption<Int>> = listOf(
    SettingsPickerOption(0, stringResource(R.string.opt_blink_off)),
    SettingsPickerOption(300, stringResource(R.string.opt_blink_fast)),
    SettingsPickerOption(500, stringResource(R.string.opt_blink_normal)),
    SettingsPickerOption(800, stringResource(R.string.opt_blink_slow))
)

@Composable
internal fun nightModeOptions(): List<SettingsPickerOption<String>> = listOf(
    SettingsPickerOption(TermuxPropertyConstants.IVALUE_NIGHT_MODE_SYSTEM, stringResource(R.string.opt_theme_system)),
    SettingsPickerOption(TermuxPropertyConstants.IVALUE_NIGHT_MODE_TRUE, stringResource(R.string.opt_theme_dark)),
    SettingsPickerOption(TermuxPropertyConstants.IVALUE_NIGHT_MODE_FALSE, stringResource(R.string.opt_theme_light))
)

@Composable
internal fun bellBehaviourOptions(): List<SettingsPickerOption<String>> = listOf(
    SettingsPickerOption(TermuxPropertyConstants.VALUE_BELL_BEHAVIOUR_VIBRATE, stringResource(R.string.opt_bell_vibrate)),
    SettingsPickerOption(TermuxPropertyConstants.VALUE_BELL_BEHAVIOUR_BEEP, stringResource(R.string.opt_bell_beep)),
    SettingsPickerOption(TermuxPropertyConstants.VALUE_BELL_BEHAVIOUR_IGNORE, stringResource(R.string.opt_bell_ignore))
)

@Composable
internal fun transcriptRowsOptions(): List<SettingsPickerOption<Int>> = listOf(
    SettingsPickerOption(2000, stringResource(R.string.opt_rows_2000)),
    SettingsPickerOption(5000, stringResource(R.string.opt_rows_5000)),
    SettingsPickerOption(10000, stringResource(R.string.opt_rows_10000)),
    SettingsPickerOption(25000, stringResource(R.string.opt_rows_25000)),
    SettingsPickerOption(50000, stringResource(R.string.opt_rows_50000))
)

@Composable
internal fun softKeyboardToggleOptions(): List<SettingsPickerOption<String>> = listOf(
    SettingsPickerOption(
        TermuxPropertyConstants.IVALUE_SOFT_KEYBOARD_TOGGLE_BEHAVIOUR_SHOW_HIDE,
        stringResource(R.string.opt_kbd_toggle_show_hide),
        stringResource(R.string.opt_kbd_toggle_show_hide_desc)
    ),
    SettingsPickerOption(
        TermuxPropertyConstants.IVALUE_SOFT_KEYBOARD_TOGGLE_BEHAVIOUR_ENABLE_DISABLE,
        stringResource(R.string.opt_kbd_toggle_enable_disable),
        stringResource(R.string.opt_kbd_toggle_enable_disable_desc)
    )
)

@Composable
internal fun backKeyOptions(): List<SettingsPickerOption<String>> = listOf(
    SettingsPickerOption(
        TermuxPropertyConstants.IVALUE_BACK_KEY_BEHAVIOUR_BACK,
        stringResource(R.string.opt_back_close),
        stringResource(R.string.opt_back_close_desc)
    ),
    SettingsPickerOption(
        TermuxPropertyConstants.IVALUE_BACK_KEY_BEHAVIOUR_ESCAPE,
        stringResource(R.string.opt_back_escape),
        stringResource(R.string.opt_back_escape_desc)
    )
)

@Composable
internal fun volumeKeysOptions(): List<SettingsPickerOption<String>> = listOf(
    SettingsPickerOption(
        TermuxPropertyConstants.IVALUE_VOLUME_KEY_BEHAVIOUR_VIRTUAL,
        stringResource(R.string.opt_vol_virtual),
        stringResource(R.string.opt_vol_virtual_desc)
    ),
    SettingsPickerOption(
        TermuxPropertyConstants.IVALUE_VOLUME_KEY_BEHAVIOUR_VOLUME,
        stringResource(R.string.opt_vol_system),
        stringResource(R.string.opt_vol_system_desc)
    )
)

@Composable
internal fun gestureActionLabel(action: String): String = when (action) {
    TERMUX_APP.GESTURE_ACTION_SHOW_KEYBOARD -> stringResource(R.string.opt_gesture_show_keyboard)
    TERMUX_APP.GESTURE_ACTION_SELECT_WORD -> stringResource(R.string.opt_gesture_select_word)
    TERMUX_APP.GESTURE_ACTION_SELECT_LINE -> stringResource(R.string.opt_gesture_select_line)
    TERMUX_APP.GESTURE_ACTION_PASTE -> stringResource(R.string.opt_gesture_paste)
    TERMUX_APP.GESTURE_ACTION_CONTEXT_MENU -> stringResource(R.string.opt_gesture_context_menu)
    TERMUX_APP.GESTURE_ACTION_TOGGLE_TOOLBAR -> stringResource(R.string.opt_gesture_toggle_toolbar)
    TERMUX_APP.GESTURE_ACTION_RESET_ZOOM -> stringResource(R.string.opt_gesture_reset_zoom)
    else -> stringResource(R.string.opt_gesture_none)
}

@Composable
internal fun tapResponseModeLabel(mode: String): String = when (mode) {
    TERMUX_APP.GESTURE_TAP_RESPONSE_INSTANT -> stringResource(R.string.opt_tap_instant)
    else -> stringResource(R.string.opt_tap_balanced)
}

@Composable
internal fun cursorStyleLabel(style: String): String = when (style) {
    TermuxPropertyConstants.VALUE_TERMINAL_CURSOR_STYLE_BLOCK -> stringResource(R.string.opt_cursor_block)
    TermuxPropertyConstants.VALUE_TERMINAL_CURSOR_STYLE_UNDERLINE -> stringResource(R.string.opt_cursor_underline)
    else -> stringResource(R.string.opt_cursor_bar)
}

@Composable
internal fun cursorBlinkRateLabel(rate: Int): String = when (rate) {
    0 -> stringResource(R.string.opt_blink_off)
    300 -> stringResource(R.string.opt_blink_fast)
    500 -> stringResource(R.string.opt_blink_normal)
    800 -> stringResource(R.string.opt_blink_slow)
    else -> stringResource(R.string.opt_blink_custom, rate)
}

@Composable
internal fun nightModeLabel(mode: String): String = when (mode) {
    TermuxPropertyConstants.IVALUE_NIGHT_MODE_TRUE -> stringResource(R.string.opt_theme_dark)
    TermuxPropertyConstants.IVALUE_NIGHT_MODE_FALSE -> stringResource(R.string.opt_theme_light)
    else -> stringResource(R.string.opt_theme_system)
}

@Composable
internal fun bellBehaviourLabel(bell: String): String = when (bell) {
    TermuxPropertyConstants.VALUE_BELL_BEHAVIOUR_BEEP -> stringResource(R.string.opt_bell_beep)
    TermuxPropertyConstants.VALUE_BELL_BEHAVIOUR_IGNORE -> stringResource(R.string.opt_bell_ignore)
    else -> stringResource(R.string.opt_bell_vibrate)
}

@Composable
internal fun transcriptRowsLabel(rows: Int): String = when (rows) {
    2000 -> stringResource(R.string.opt_rows_2000)
    5000 -> stringResource(R.string.opt_rows_5000)
    10000 -> stringResource(R.string.opt_rows_10000)
    25000 -> stringResource(R.string.opt_rows_25000)
    50000 -> stringResource(R.string.opt_rows_50000)
    else -> stringResource(R.string.opt_rows_custom, rows)
}

@Composable
internal fun lineSpacingOptions(): List<SettingsPickerOption<Int>> = listOf(
    SettingsPickerOption(100, stringResource(R.string.opt_line_spacing_100)),
    SettingsPickerOption(110, stringResource(R.string.opt_line_spacing_110)),
    SettingsPickerOption(120, stringResource(R.string.opt_line_spacing_120)),
    SettingsPickerOption(130, stringResource(R.string.opt_line_spacing_130))
)

@Composable
internal fun lineSpacingLabel(percent: Int): String = when (percent) {
    110 -> stringResource(R.string.opt_line_spacing_110)
    120 -> stringResource(R.string.opt_line_spacing_120)
    130 -> stringResource(R.string.opt_line_spacing_130)
    else -> stringResource(R.string.opt_line_spacing_100)
}

@Composable
internal fun softKeyboardToggleLabel(mode: String): String = when (mode) {
    TermuxPropertyConstants.IVALUE_SOFT_KEYBOARD_TOGGLE_BEHAVIOUR_ENABLE_DISABLE ->
        stringResource(R.string.opt_kbd_toggle_enable_disable)
    else -> stringResource(R.string.opt_kbd_toggle_show_hide)
}

@Composable
internal fun backKeyLabel(mode: String): String = when (mode) {
    TermuxPropertyConstants.IVALUE_BACK_KEY_BEHAVIOUR_ESCAPE -> stringResource(R.string.opt_back_escape)
    else -> stringResource(R.string.opt_back_close)
}

@Composable
internal fun volumeKeysLabel(mode: String): String = when (mode) {
    TermuxPropertyConstants.IVALUE_VOLUME_KEY_BEHAVIOUR_VOLUME -> stringResource(R.string.opt_vol_system)
    else -> stringResource(R.string.opt_vol_virtual)
}

@Composable
internal fun logLevelDescription(levelInt: Int): String = when (levelInt) {
    0 -> stringResource(R.string.opt_log_desc_0)
    1 -> stringResource(R.string.opt_log_desc_1)
    2 -> stringResource(R.string.opt_log_desc_2)
    3 -> stringResource(R.string.opt_log_desc_3)
    4 -> stringResource(R.string.opt_log_desc_4)
    else -> stringResource(R.string.opt_log_desc_5)
}
