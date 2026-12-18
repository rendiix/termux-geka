package com.termux.shared.termux.settings.preferences;

import android.content.Context;
import android.util.TypedValue;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.termux.shared.android.PackageUtils;
import com.termux.shared.settings.preferences.AppSharedPreferences;
import com.termux.shared.settings.preferences.SharedPreferenceUtils;
import com.termux.shared.termux.TermuxConstants;
import com.termux.shared.logger.Logger;
import com.termux.shared.data.DataUtils;
import com.termux.shared.termux.TermuxUtils;
import com.termux.shared.termux.settings.preferences.TermuxPreferenceConstants.TERMUX_APP;

public class TermuxAppSharedPreferences extends AppSharedPreferences {

    private int MIN_FONTSIZE;
    private int MAX_FONTSIZE;
    private int DEFAULT_FONTSIZE;

    private static final String LOG_TAG = "TermuxAppSharedPreferences";

    private TermuxAppSharedPreferences(@NonNull Context context) {
        super(context,
            SharedPreferenceUtils.getPrivateSharedPreferences(context,
                TermuxConstants.TERMUX_DEFAULT_PREFERENCES_FILE_BASENAME_WITHOUT_EXTENSION),
            SharedPreferenceUtils.getPrivateAndMultiProcessSharedPreferences(context,
                TermuxConstants.TERMUX_DEFAULT_PREFERENCES_FILE_BASENAME_WITHOUT_EXTENSION));

        setFontVariables(context);
    }

    /**
     * Get {@link TermuxAppSharedPreferences}.
     *
     * @param context The {@link Context} to use to get the {@link Context} of the
     *                {@link TermuxConstants#TERMUX_PACKAGE_NAME}.
     * @return Returns the {@link TermuxAppSharedPreferences}. This will {@code null} if an exception is raised.
     */
    @Nullable
    public static TermuxAppSharedPreferences build(@NonNull final Context context) {
        Context termuxPackageContext = PackageUtils.getContextForPackage(context, TermuxConstants.TERMUX_PACKAGE_NAME);
        if (termuxPackageContext == null)
            return null;
        else
            return new TermuxAppSharedPreferences(termuxPackageContext);
    }

    /**
     * Get {@link TermuxAppSharedPreferences}.
     *
     * @param context The {@link Context} to use to get the {@link Context} of the
     *                {@link TermuxConstants#TERMUX_PACKAGE_NAME}.
     * @param exitAppOnError If {@code true} and failed to get package context, then a dialog will
     *                       be shown which when dismissed will exit the app.
     * @return Returns the {@link TermuxAppSharedPreferences}. This will {@code null} if an exception is raised.
     */
    public static TermuxAppSharedPreferences build(@NonNull final Context context, final boolean exitAppOnError) {
        Context termuxPackageContext = TermuxUtils.getContextForPackageOrExitApp(context, TermuxConstants.TERMUX_PACKAGE_NAME, exitAppOnError);
        if (termuxPackageContext == null)
            return null;
        else
            return new TermuxAppSharedPreferences(termuxPackageContext);
    }



    public boolean shouldShowTerminalToolbar() {
        return SharedPreferenceUtils.getBoolean(mSharedPreferences, TERMUX_APP.KEY_SHOW_TERMINAL_TOOLBAR, TERMUX_APP.DEFAULT_VALUE_SHOW_TERMINAL_TOOLBAR);
    }

    public void setShowTerminalToolbar(boolean value) {
        SharedPreferenceUtils.setBoolean(mSharedPreferences, TERMUX_APP.KEY_SHOW_TERMINAL_TOOLBAR, value, false);
    }

    public boolean toogleShowTerminalToolbar() {
        boolean currentValue = shouldShowTerminalToolbar();
        setShowTerminalToolbar(!currentValue);
        return !currentValue;
    }



    public boolean isTerminalMarginAdjustmentEnabled() {
        return SharedPreferenceUtils.getBoolean(mSharedPreferences, TERMUX_APP.KEY_TERMINAL_MARGIN_ADJUSTMENT, TERMUX_APP.DEFAULT_TERMINAL_MARGIN_ADJUSTMENT);
    }

    public void setTerminalMarginAdjustment(boolean value) {
        SharedPreferenceUtils.setBoolean(mSharedPreferences, TERMUX_APP.KEY_TERMINAL_MARGIN_ADJUSTMENT, value, false);
    }



    public boolean isSoftKeyboardEnabled() {
        return SharedPreferenceUtils.getBoolean(mSharedPreferences, TERMUX_APP.KEY_SOFT_KEYBOARD_ENABLED, TERMUX_APP.DEFAULT_VALUE_KEY_SOFT_KEYBOARD_ENABLED);
    }

    public void setSoftKeyboardEnabled(boolean value) {
        SharedPreferenceUtils.setBoolean(mSharedPreferences, TERMUX_APP.KEY_SOFT_KEYBOARD_ENABLED, value, false);
    }

    public boolean isSoftKeyboardEnabledOnlyIfNoHardware() {
        return SharedPreferenceUtils.getBoolean(mSharedPreferences, TERMUX_APP.KEY_SOFT_KEYBOARD_ENABLED_ONLY_IF_NO_HARDWARE, TERMUX_APP.DEFAULT_VALUE_KEY_SOFT_KEYBOARD_ENABLED_ONLY_IF_NO_HARDWARE);
    }

    public void setSoftKeyboardEnabledOnlyIfNoHardware(boolean value) {
        SharedPreferenceUtils.setBoolean(mSharedPreferences, TERMUX_APP.KEY_SOFT_KEYBOARD_ENABLED_ONLY_IF_NO_HARDWARE, value, false);
    }



    public boolean shouldKeepScreenOn() {
        return SharedPreferenceUtils.getBoolean(mSharedPreferences, TERMUX_APP.KEY_KEEP_SCREEN_ON, TERMUX_APP.DEFAULT_VALUE_KEEP_SCREEN_ON);
    }

    public void setKeepScreenOn(boolean value) {
        SharedPreferenceUtils.setBoolean(mSharedPreferences, TERMUX_APP.KEY_KEEP_SCREEN_ON, value, false);
    }



    public static int[] getDefaultFontSizes(Context context) {
        float dipInPixels = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 1, context.getResources().getDisplayMetrics());

        int[] sizes = new int[3];

        // This is a bit arbitrary and sub-optimal. We want to give a sensible default for minimum font size
        // to prevent invisible text due to zoom be mistake:
        sizes[1] = (int) (4f * dipInPixels); // min

        // http://www.google.com/design/spec/style/typography.html#typography-line-height
        int defaultFontSize = Math.round(12 * dipInPixels);
        // Make it divisible by 2 since that is the minimal adjustment step:
        if (defaultFontSize % 2 == 1) defaultFontSize--;

        sizes[0] = defaultFontSize; // default

        sizes[2] = 256; // max

        return sizes;
    }

    public void setFontVariables(Context context) {
        int[] sizes = getDefaultFontSizes(context);

        DEFAULT_FONTSIZE = sizes[0];
        MIN_FONTSIZE = sizes[1];
        MAX_FONTSIZE = sizes[2];
    }

    public int getDefaultFontSize() {
        return DEFAULT_FONTSIZE;
    }

    public int getFontSize() {
        int fontSize = SharedPreferenceUtils.getIntStoredAsString(mSharedPreferences, TERMUX_APP.KEY_FONTSIZE, DEFAULT_FONTSIZE);
        return DataUtils.clamp(fontSize, MIN_FONTSIZE, MAX_FONTSIZE);
    }

    public int clampFontSize(int value) {
        return DataUtils.clamp(value, MIN_FONTSIZE, MAX_FONTSIZE);
    }

    public void setFontSize(int value) {
        SharedPreferenceUtils.setIntStoredAsString(mSharedPreferences, TERMUX_APP.KEY_FONTSIZE, value, false);
    }

    public void changeFontSize(boolean increase) {
        int fontSize = getFontSize();

        fontSize += (increase ? 1 : -1) * 2;
        fontSize = Math.max(MIN_FONTSIZE, Math.min(fontSize, MAX_FONTSIZE));

        setFontSize(fontSize);
    }



    public String getCurrentSession() {
        return SharedPreferenceUtils.getString(mSharedPreferences, TERMUX_APP.KEY_CURRENT_SESSION, null, true);
    }

    public void setCurrentSession(String value) {
        SharedPreferenceUtils.setString(mSharedPreferences, TERMUX_APP.KEY_CURRENT_SESSION, value, false);
    }



    public int getLogLevel() {
        return SharedPreferenceUtils.getInt(mSharedPreferences, TERMUX_APP.KEY_LOG_LEVEL, Logger.DEFAULT_LOG_LEVEL);
    }

    public void setLogLevel(Context context, int logLevel) {
        logLevel = Logger.setLogLevel(context, logLevel);
        SharedPreferenceUtils.setInt(mSharedPreferences, TERMUX_APP.KEY_LOG_LEVEL, logLevel, false);
    }



    public int getLastNotificationId() {
        return SharedPreferenceUtils.getInt(mSharedPreferences, TERMUX_APP.KEY_LAST_NOTIFICATION_ID, TERMUX_APP.DEFAULT_VALUE_KEY_LAST_NOTIFICATION_ID);
    }

    public void setLastNotificationId(int notificationId) {
        SharedPreferenceUtils.setInt(mSharedPreferences, TERMUX_APP.KEY_LAST_NOTIFICATION_ID, notificationId, false);
    }


    public synchronized int getAndIncrementAppShellNumberSinceBoot() {
        // Keep value at MAX_VALUE on integer overflow and not 0, since not first shell
        return SharedPreferenceUtils.getAndIncrementInt(mSharedPreferences, TERMUX_APP.KEY_APP_SHELL_NUMBER_SINCE_BOOT,
            TERMUX_APP.DEFAULT_VALUE_APP_SHELL_NUMBER_SINCE_BOOT, true, Integer.MAX_VALUE);
    }

    public synchronized void resetAppShellNumberSinceBoot() {
        SharedPreferenceUtils.setInt(mSharedPreferences, TERMUX_APP.KEY_APP_SHELL_NUMBER_SINCE_BOOT,
            TERMUX_APP.DEFAULT_VALUE_APP_SHELL_NUMBER_SINCE_BOOT, true);
    }

    public synchronized int getAndIncrementTerminalSessionNumberSinceBoot() {
        // Keep value at MAX_VALUE on integer overflow and not 0, since not first shell
        return SharedPreferenceUtils.getAndIncrementInt(mSharedPreferences, TERMUX_APP.KEY_TERMINAL_SESSION_NUMBER_SINCE_BOOT,
            TERMUX_APP.DEFAULT_VALUE_TERMINAL_SESSION_NUMBER_SINCE_BOOT, true, Integer.MAX_VALUE);
    }

    public synchronized void resetTerminalSessionNumberSinceBoot() {
        SharedPreferenceUtils.setInt(mSharedPreferences, TERMUX_APP.KEY_TERMINAL_SESSION_NUMBER_SINCE_BOOT,
            TERMUX_APP.DEFAULT_VALUE_TERMINAL_SESSION_NUMBER_SINCE_BOOT, true);
    }


    public boolean isTerminalViewKeyLoggingEnabled() {
        return SharedPreferenceUtils.getBoolean(mSharedPreferences, TERMUX_APP.KEY_TERMINAL_VIEW_KEY_LOGGING_ENABLED, TERMUX_APP.DEFAULT_VALUE_TERMINAL_VIEW_KEY_LOGGING_ENABLED);
    }

    public void setTerminalViewKeyLoggingEnabled(boolean value) {
        SharedPreferenceUtils.setBoolean(mSharedPreferences, TERMUX_APP.KEY_TERMINAL_VIEW_KEY_LOGGING_ENABLED, value, false);
    }



    public boolean arePluginErrorNotificationsEnabled(boolean readFromFile) {
        if (readFromFile)
            return SharedPreferenceUtils.getBoolean(mMultiProcessSharedPreferences, TERMUX_APP.KEY_PLUGIN_ERROR_NOTIFICATIONS_ENABLED, TERMUX_APP.DEFAULT_VALUE_PLUGIN_ERROR_NOTIFICATIONS_ENABLED);
        else
            return SharedPreferenceUtils.getBoolean(mSharedPreferences, TERMUX_APP.KEY_PLUGIN_ERROR_NOTIFICATIONS_ENABLED, TERMUX_APP.DEFAULT_VALUE_PLUGIN_ERROR_NOTIFICATIONS_ENABLED);
    }

    public void setPluginErrorNotificationsEnabled(boolean value) {
        SharedPreferenceUtils.setBoolean(mSharedPreferences, TERMUX_APP.KEY_PLUGIN_ERROR_NOTIFICATIONS_ENABLED, value, false);
    }



    public boolean areCrashReportNotificationsEnabled(boolean readFromFile) {
        if (readFromFile)
            return SharedPreferenceUtils.getBoolean(mMultiProcessSharedPreferences, TERMUX_APP.KEY_CRASH_REPORT_NOTIFICATIONS_ENABLED, TERMUX_APP.DEFAULT_VALUE_CRASH_REPORT_NOTIFICATIONS_ENABLED);
       else
            return SharedPreferenceUtils.getBoolean(mSharedPreferences, TERMUX_APP.KEY_CRASH_REPORT_NOTIFICATIONS_ENABLED, TERMUX_APP.DEFAULT_VALUE_CRASH_REPORT_NOTIFICATIONS_ENABLED);
    }

    public void setCrashReportNotificationsEnabled(boolean value) {
        SharedPreferenceUtils.setBoolean(mSharedPreferences, TERMUX_APP.KEY_CRASH_REPORT_NOTIFICATIONS_ENABLED, value, false);
    }


    private static String normalizeGestureAction(String value, String fallback) {
        if (value == null) return fallback;
        switch (value) {
            case TERMUX_APP.GESTURE_ACTION_NONE:
            case TERMUX_APP.GESTURE_ACTION_SHOW_KEYBOARD:
            case TERMUX_APP.GESTURE_ACTION_SELECT_WORD:
            case TERMUX_APP.GESTURE_ACTION_SELECT_LINE:
            case TERMUX_APP.GESTURE_ACTION_PASTE:
            case TERMUX_APP.GESTURE_ACTION_CONTEXT_MENU:
            case TERMUX_APP.GESTURE_ACTION_TOGGLE_TOOLBAR:
            case TERMUX_APP.GESTURE_ACTION_RESET_ZOOM:
                return value;
            default:
                return fallback;
        }
    }

    private static String normalizeGestureTapResponseMode(String value) {
        if (TERMUX_APP.GESTURE_TAP_RESPONSE_INSTANT.equals(value)) {
            return TERMUX_APP.GESTURE_TAP_RESPONSE_INSTANT;
        }
        return TERMUX_APP.GESTURE_TAP_RESPONSE_BALANCED;
    }

    private static String normalizeGestureMouseAction(String value, String fallback) {
        if (value == null) return fallback;
        switch (value) {
            case TERMUX_APP.GESTURE_MOUSE_ACTION_LEFT_CLICK:
            case TERMUX_APP.GESTURE_MOUSE_ACTION_RIGHT_CLICK:
            case TERMUX_APP.GESTURE_MOUSE_ACTION_MIDDLE_CLICK:
            case TERMUX_APP.GESTURE_MOUSE_ACTION_SHELL_GESTURE:
            case TERMUX_APP.GESTURE_MOUSE_ACTION_NONE:
                return value;
            default:
                return fallback;
        }
    }

    private static String normalizeGestureMouseAnchor(String value) {
        if (TERMUX_APP.GESTURE_MOUSE_ANCHOR_MIDPOINT.equals(value)) {
            return TERMUX_APP.GESTURE_MOUSE_ANCHOR_MIDPOINT;
        }
        return TERMUX_APP.GESTURE_MOUSE_ANCHOR_PRIMARY_FINGER;
    }

    private static String normalizeGestureTuiScrollMode(String value, String fallback) {
        if (value == null) return fallback;
        switch (value) {
            case TERMUX_APP.GESTURE_TUI_SCROLL_MODE_AUTO:
            case TERMUX_APP.GESTURE_TUI_SCROLL_MODE_ARROWS:
            case TERMUX_APP.GESTURE_TUI_SCROLL_MODE_PAGE:
            case TERMUX_APP.GESTURE_TUI_SCROLL_MODE_HISTORY:
                return value;
            default:
                return fallback;
        }
    }

    private static String normalizeGestureTuiScrollSpeed(String value) {
        if (value == null) return TERMUX_APP.DEFAULT_VALUE_GESTURE_TUI_SCROLL_SPEED;
        switch (value) {
            case TERMUX_APP.GESTURE_TUI_SCROLL_SPEED_SLOW:
            case TERMUX_APP.GESTURE_TUI_SCROLL_SPEED_NORMAL:
            case TERMUX_APP.GESTURE_TUI_SCROLL_SPEED_FAST:
                return value;
            default:
                return TERMUX_APP.DEFAULT_VALUE_GESTURE_TUI_SCROLL_SPEED;
        }
    }

    public String getGestureSingleTapAction() {
        return normalizeGestureAction(
            SharedPreferenceUtils.getString(mSharedPreferences, TERMUX_APP.KEY_GESTURE_SINGLE_TAP_ACTION, TERMUX_APP.DEFAULT_VALUE_GESTURE_SINGLE_TAP_ACTION, true),
            TERMUX_APP.DEFAULT_VALUE_GESTURE_SINGLE_TAP_ACTION
        );
    }

    public void setGestureSingleTapAction(String value) {
        SharedPreferenceUtils.setString(mSharedPreferences, TERMUX_APP.KEY_GESTURE_SINGLE_TAP_ACTION,
            normalizeGestureAction(value, TERMUX_APP.DEFAULT_VALUE_GESTURE_SINGLE_TAP_ACTION), false);
    }

    public String getGestureDoubleTapAction() {
        return normalizeGestureAction(
            SharedPreferenceUtils.getString(mSharedPreferences, TERMUX_APP.KEY_GESTURE_DOUBLE_TAP_ACTION, TERMUX_APP.DEFAULT_VALUE_GESTURE_DOUBLE_TAP_ACTION, true),
            TERMUX_APP.DEFAULT_VALUE_GESTURE_DOUBLE_TAP_ACTION
        );
    }

    public void setGestureDoubleTapAction(String value) {
        SharedPreferenceUtils.setString(mSharedPreferences, TERMUX_APP.KEY_GESTURE_DOUBLE_TAP_ACTION,
            normalizeGestureAction(value, TERMUX_APP.DEFAULT_VALUE_GESTURE_DOUBLE_TAP_ACTION), false);
    }

    public String getGestureTripleTapAction() {
        return normalizeGestureAction(
            SharedPreferenceUtils.getString(mSharedPreferences, TERMUX_APP.KEY_GESTURE_TRIPLE_TAP_ACTION, TERMUX_APP.DEFAULT_VALUE_GESTURE_TRIPLE_TAP_ACTION, true),
            TERMUX_APP.DEFAULT_VALUE_GESTURE_TRIPLE_TAP_ACTION
        );
    }

    public void setGestureTripleTapAction(String value) {
        SharedPreferenceUtils.setString(mSharedPreferences, TERMUX_APP.KEY_GESTURE_TRIPLE_TAP_ACTION,
            normalizeGestureAction(value, TERMUX_APP.DEFAULT_VALUE_GESTURE_TRIPLE_TAP_ACTION), false);
    }

    public String getGestureTwoFingerTapAction() {
        return normalizeGestureAction(
            SharedPreferenceUtils.getString(mSharedPreferences, TERMUX_APP.KEY_GESTURE_TWO_FINGER_TAP_ACTION, TERMUX_APP.DEFAULT_VALUE_GESTURE_TWO_FINGER_TAP_ACTION, true),
            TERMUX_APP.DEFAULT_VALUE_GESTURE_TWO_FINGER_TAP_ACTION
        );
    }

    public void setGestureTwoFingerTapAction(String value) {
        SharedPreferenceUtils.setString(mSharedPreferences, TERMUX_APP.KEY_GESTURE_TWO_FINGER_TAP_ACTION,
            normalizeGestureAction(value, TERMUX_APP.DEFAULT_VALUE_GESTURE_TWO_FINGER_TAP_ACTION), false);
    }

    public String getGestureTapResponseMode() {
        return normalizeGestureTapResponseMode(
            SharedPreferenceUtils.getString(mSharedPreferences, TERMUX_APP.KEY_GESTURE_TAP_RESPONSE_MODE, TERMUX_APP.DEFAULT_VALUE_GESTURE_TAP_RESPONSE_MODE, true)
        );
    }

    public void setGestureTapResponseMode(String value) {
        SharedPreferenceUtils.setString(mSharedPreferences, TERMUX_APP.KEY_GESTURE_TAP_RESPONSE_MODE,
            normalizeGestureTapResponseMode(value), false);
    }

    public boolean isGesturePinchZoomEnabled() {
        return SharedPreferenceUtils.getBoolean(mSharedPreferences, TERMUX_APP.KEY_GESTURE_PINCH_ZOOM_ENABLED, TERMUX_APP.DEFAULT_VALUE_GESTURE_PINCH_ZOOM_ENABLED);
    }

    public void setGesturePinchZoomEnabled(boolean value) {
        SharedPreferenceUtils.setBoolean(mSharedPreferences, TERMUX_APP.KEY_GESTURE_PINCH_ZOOM_ENABLED, value, false);
    }

    public boolean isGestureTwoFingerScrollEnabled() {
        return SharedPreferenceUtils.getBoolean(mSharedPreferences, TERMUX_APP.KEY_GESTURE_TWO_FINGER_SCROLL_ENABLED, TERMUX_APP.DEFAULT_VALUE_GESTURE_TWO_FINGER_SCROLL_ENABLED);
    }

    public void setGestureTwoFingerScrollEnabled(boolean value) {
        SharedPreferenceUtils.setBoolean(mSharedPreferences, TERMUX_APP.KEY_GESTURE_TWO_FINGER_SCROLL_ENABLED, value, false);
    }

    public boolean isGestureHapticFeedbackEnabled() {
        return SharedPreferenceUtils.getBoolean(mSharedPreferences, TERMUX_APP.KEY_GESTURE_HAPTIC_FEEDBACK_ENABLED, TERMUX_APP.DEFAULT_VALUE_GESTURE_HAPTIC_FEEDBACK_ENABLED);
    }

    public void setGestureHapticFeedbackEnabled(boolean value) {
        SharedPreferenceUtils.setBoolean(mSharedPreferences, TERMUX_APP.KEY_GESTURE_HAPTIC_FEEDBACK_ENABLED, value, false);
    }

    public boolean isGestureTouchMouseEnabled() {
        return SharedPreferenceUtils.getBoolean(mSharedPreferences, TERMUX_APP.KEY_GESTURE_TOUCH_MOUSE_ENABLED, TERMUX_APP.DEFAULT_VALUE_GESTURE_TOUCH_MOUSE_ENABLED);
    }

    public void setGestureTouchMouseEnabled(boolean value) {
        SharedPreferenceUtils.setBoolean(mSharedPreferences, TERMUX_APP.KEY_GESTURE_TOUCH_MOUSE_ENABLED, value, false);
    }

    public String getGestureMouseSingleTapAction() {
        return normalizeGestureMouseAction(
            SharedPreferenceUtils.getString(mSharedPreferences, TERMUX_APP.KEY_GESTURE_MOUSE_SINGLE_TAP_ACTION, TERMUX_APP.DEFAULT_VALUE_GESTURE_MOUSE_SINGLE_TAP_ACTION, true),
            TERMUX_APP.DEFAULT_VALUE_GESTURE_MOUSE_SINGLE_TAP_ACTION
        );
    }

    public void setGestureMouseSingleTapAction(String value) {
        SharedPreferenceUtils.setString(mSharedPreferences, TERMUX_APP.KEY_GESTURE_MOUSE_SINGLE_TAP_ACTION,
            normalizeGestureMouseAction(value, TERMUX_APP.DEFAULT_VALUE_GESTURE_MOUSE_SINGLE_TAP_ACTION), false);
    }

    public String getGestureMouseTwoFingerTapAction() {
        return normalizeGestureMouseAction(
            SharedPreferenceUtils.getString(mSharedPreferences, TERMUX_APP.KEY_GESTURE_MOUSE_TWO_FINGER_TAP_ACTION, TERMUX_APP.DEFAULT_VALUE_GESTURE_MOUSE_TWO_FINGER_TAP_ACTION, true),
            TERMUX_APP.DEFAULT_VALUE_GESTURE_MOUSE_TWO_FINGER_TAP_ACTION
        );
    }

    public void setGestureMouseTwoFingerTapAction(String value) {
        SharedPreferenceUtils.setString(mSharedPreferences, TERMUX_APP.KEY_GESTURE_MOUSE_TWO_FINGER_TAP_ACTION,
            normalizeGestureMouseAction(value, TERMUX_APP.DEFAULT_VALUE_GESTURE_MOUSE_TWO_FINGER_TAP_ACTION), false);
    }

    public String getGestureMouseTwoFingerAnchor() {
        return normalizeGestureMouseAnchor(
            SharedPreferenceUtils.getString(mSharedPreferences, TERMUX_APP.KEY_GESTURE_MOUSE_TWO_FINGER_ANCHOR, TERMUX_APP.DEFAULT_VALUE_GESTURE_MOUSE_TWO_FINGER_ANCHOR, true)
        );
    }

    public void setGestureMouseTwoFingerAnchor(String value) {
        SharedPreferenceUtils.setString(mSharedPreferences, TERMUX_APP.KEY_GESTURE_MOUSE_TWO_FINGER_ANCHOR,
            normalizeGestureMouseAnchor(value), false);
    }

    public String getGestureTuiScrollMode() {
        return normalizeGestureTuiScrollMode(
            SharedPreferenceUtils.getString(mSharedPreferences, TERMUX_APP.KEY_GESTURE_TUI_SCROLL_MODE, TERMUX_APP.DEFAULT_VALUE_GESTURE_TUI_SCROLL_MODE, true),
            TERMUX_APP.DEFAULT_VALUE_GESTURE_TUI_SCROLL_MODE
        );
    }

    public void setGestureTuiScrollMode(String value) {
        SharedPreferenceUtils.setString(mSharedPreferences, TERMUX_APP.KEY_GESTURE_TUI_SCROLL_MODE,
            normalizeGestureTuiScrollMode(value, TERMUX_APP.DEFAULT_VALUE_GESTURE_TUI_SCROLL_MODE), false);
    }

    public String getGestureTuiTwoFingerScrollMode() {
        return normalizeGestureTuiScrollMode(
            SharedPreferenceUtils.getString(mSharedPreferences, TERMUX_APP.KEY_GESTURE_TUI_TWO_FINGER_SCROLL_MODE, TERMUX_APP.DEFAULT_VALUE_GESTURE_TUI_TWO_FINGER_SCROLL_MODE, true),
            TERMUX_APP.DEFAULT_VALUE_GESTURE_TUI_TWO_FINGER_SCROLL_MODE
        );
    }

    public void setGestureTuiTwoFingerScrollMode(String value) {
        SharedPreferenceUtils.setString(mSharedPreferences, TERMUX_APP.KEY_GESTURE_TUI_TWO_FINGER_SCROLL_MODE,
            normalizeGestureTuiScrollMode(value, TERMUX_APP.DEFAULT_VALUE_GESTURE_TUI_TWO_FINGER_SCROLL_MODE), false);
    }

    public String getGestureTuiScrollSpeed() {
        return normalizeGestureTuiScrollSpeed(
            SharedPreferenceUtils.getString(mSharedPreferences, TERMUX_APP.KEY_GESTURE_TUI_SCROLL_SPEED, TERMUX_APP.DEFAULT_VALUE_GESTURE_TUI_SCROLL_SPEED, true)
        );
    }

    public void setGestureTuiScrollSpeed(String value) {
        SharedPreferenceUtils.setString(mSharedPreferences, TERMUX_APP.KEY_GESTURE_TUI_SCROLL_SPEED,
            normalizeGestureTuiScrollSpeed(value), false);
    }

    public boolean isGestureTuiScrollInvert() {
        return SharedPreferenceUtils.getBoolean(mSharedPreferences, TERMUX_APP.KEY_GESTURE_TUI_SCROLL_INVERT, TERMUX_APP.DEFAULT_VALUE_GESTURE_TUI_SCROLL_INVERT);
    }

    public void setGestureTuiScrollInvert(boolean value) {
        SharedPreferenceUtils.setBoolean(mSharedPreferences, TERMUX_APP.KEY_GESTURE_TUI_SCROLL_INVERT, value, false);
    }

    public void resetGesturePreferencesToDefault() {
        setGestureSingleTapAction(TERMUX_APP.DEFAULT_VALUE_GESTURE_SINGLE_TAP_ACTION);
        setGestureDoubleTapAction(TERMUX_APP.DEFAULT_VALUE_GESTURE_DOUBLE_TAP_ACTION);
        setGestureTripleTapAction(TERMUX_APP.DEFAULT_VALUE_GESTURE_TRIPLE_TAP_ACTION);
        setGestureTwoFingerTapAction(TERMUX_APP.DEFAULT_VALUE_GESTURE_TWO_FINGER_TAP_ACTION);
        setGestureTapResponseMode(TERMUX_APP.DEFAULT_VALUE_GESTURE_TAP_RESPONSE_MODE);
        setGesturePinchZoomEnabled(TERMUX_APP.DEFAULT_VALUE_GESTURE_PINCH_ZOOM_ENABLED);
        setGestureTwoFingerScrollEnabled(TERMUX_APP.DEFAULT_VALUE_GESTURE_TWO_FINGER_SCROLL_ENABLED);
        setGestureHapticFeedbackEnabled(TERMUX_APP.DEFAULT_VALUE_GESTURE_HAPTIC_FEEDBACK_ENABLED);
        setGestureTouchMouseEnabled(TERMUX_APP.DEFAULT_VALUE_GESTURE_TOUCH_MOUSE_ENABLED);
        setGestureMouseSingleTapAction(TERMUX_APP.DEFAULT_VALUE_GESTURE_MOUSE_SINGLE_TAP_ACTION);
        setGestureMouseTwoFingerTapAction(TERMUX_APP.DEFAULT_VALUE_GESTURE_MOUSE_TWO_FINGER_TAP_ACTION);
        setGestureMouseTwoFingerAnchor(TERMUX_APP.DEFAULT_VALUE_GESTURE_MOUSE_TWO_FINGER_ANCHOR);
        setGestureTuiScrollMode(TERMUX_APP.DEFAULT_VALUE_GESTURE_TUI_SCROLL_MODE);
        setGestureTuiTwoFingerScrollMode(TERMUX_APP.DEFAULT_VALUE_GESTURE_TUI_TWO_FINGER_SCROLL_MODE);
        setGestureTuiScrollSpeed(TERMUX_APP.DEFAULT_VALUE_GESTURE_TUI_SCROLL_SPEED);
        setGestureTuiScrollInvert(TERMUX_APP.DEFAULT_VALUE_GESTURE_TUI_SCROLL_INVERT);
    }

    private static String normalizeSplitPaneToolbarVisibility(String value) {
        if (TERMUX_APP.SPLIT_PANE_TOOLBAR_VISIBILITY_AUTO_HIDE.equals(value)
            || TERMUX_APP.SPLIT_PANE_TOOLBAR_VISIBILITY_HIDDEN.equals(value)
            || TERMUX_APP.SPLIT_PANE_TOOLBAR_VISIBILITY_ALWAYS.equals(value)) {
            return value;
        }
        return TERMUX_APP.DEFAULT_VALUE_SPLIT_PANE_TOOLBAR_VISIBILITY;
    }

    private static String normalizeSplitPaneToolbarStyle(String value) {
        if (TERMUX_APP.SPLIT_PANE_TOOLBAR_STYLE_COMPACT.equals(value)
            || TERMUX_APP.SPLIT_PANE_TOOLBAR_STYLE_TRANSPARENT.equals(value)
            || TERMUX_APP.SPLIT_PANE_TOOLBAR_STYLE_SOLID.equals(value)) {
            return value;
        }
        return TERMUX_APP.DEFAULT_VALUE_SPLIT_PANE_TOOLBAR_STYLE;
    }

    public String getSplitPaneEnabledPresetsCsv() {
        String raw = SharedPreferenceUtils.getString(
            mSharedPreferences,
            TERMUX_APP.KEY_SPLIT_PANE_ENABLED_PRESETS,
            TERMUX_APP.DEFAULT_VALUE_SPLIT_PANE_ENABLED_PRESETS,
            true
        );
        return (raw == null || raw.trim().isEmpty())
            ? TERMUX_APP.DEFAULT_VALUE_SPLIT_PANE_ENABLED_PRESETS
            : raw.trim();
    }

    public void setSplitPaneEnabledPresetsCsv(String csv) {
        String value = (csv == null || csv.trim().isEmpty())
            ? TERMUX_APP.DEFAULT_VALUE_SPLIT_PANE_ENABLED_PRESETS
            : csv.trim();
        SharedPreferenceUtils.setString(mSharedPreferences, TERMUX_APP.KEY_SPLIT_PANE_ENABLED_PRESETS, value, false);
    }

    public String getSplitPaneToolbarVisibility() {
        return normalizeSplitPaneToolbarVisibility(
            SharedPreferenceUtils.getString(
                mSharedPreferences,
                TERMUX_APP.KEY_SPLIT_PANE_TOOLBAR_VISIBILITY,
                TERMUX_APP.DEFAULT_VALUE_SPLIT_PANE_TOOLBAR_VISIBILITY,
                true
            )
        );
    }

    public void setSplitPaneToolbarVisibility(String value) {
        SharedPreferenceUtils.setString(
            mSharedPreferences,
            TERMUX_APP.KEY_SPLIT_PANE_TOOLBAR_VISIBILITY,
            normalizeSplitPaneToolbarVisibility(value),
            false
        );
    }

    public String getSplitPaneToolbarStyle() {
        return normalizeSplitPaneToolbarStyle(
            SharedPreferenceUtils.getString(
                mSharedPreferences,
                TERMUX_APP.KEY_SPLIT_PANE_TOOLBAR_STYLE,
                TERMUX_APP.DEFAULT_VALUE_SPLIT_PANE_TOOLBAR_STYLE,
                true
            )
        );
    }

    public void setSplitPaneToolbarStyle(String value) {
        SharedPreferenceUtils.setString(
            mSharedPreferences,
            TERMUX_APP.KEY_SPLIT_PANE_TOOLBAR_STYLE,
            normalizeSplitPaneToolbarStyle(value),
            false
        );
    }

    public boolean isSplitPaneDragSwapEnabled() {
        return SharedPreferenceUtils.getBoolean(
            mSharedPreferences,
            TERMUX_APP.KEY_SPLIT_PANE_DRAG_SWAP_ENABLED,
            TERMUX_APP.DEFAULT_VALUE_SPLIT_PANE_DRAG_SWAP_ENABLED
        );
    }

    public void setSplitPaneDragSwapEnabled(boolean value) {
        SharedPreferenceUtils.setBoolean(mSharedPreferences, TERMUX_APP.KEY_SPLIT_PANE_DRAG_SWAP_ENABLED, value, false);
    }

    @Nullable
    public String getSplitPaneState() {
        return SharedPreferenceUtils.getString(mSharedPreferences, TERMUX_APP.KEY_SPLIT_PANE_STATE, null, true);
    }

    public void setSplitPaneState(@Nullable String value) {
        setSplitPaneState(value, false);
    }

    public void setSplitPaneState(@Nullable String value, boolean commitToFile) {
        SharedPreferenceUtils.setString(mSharedPreferences, TERMUX_APP.KEY_SPLIT_PANE_STATE, value, commitToFile);
    }

    public void resetSplitPanePreferencesToDefaults() {
        setSplitPaneEnabledPresetsCsv(TERMUX_APP.DEFAULT_VALUE_SPLIT_PANE_ENABLED_PRESETS);
        setSplitPaneToolbarVisibility(TERMUX_APP.DEFAULT_VALUE_SPLIT_PANE_TOOLBAR_VISIBILITY);
        setSplitPaneToolbarStyle(TERMUX_APP.DEFAULT_VALUE_SPLIT_PANE_TOOLBAR_STYLE);
        setSplitPaneDragSwapEnabled(TERMUX_APP.DEFAULT_VALUE_SPLIT_PANE_DRAG_SWAP_ENABLED);
    }

    public boolean isTerminalBoldAsBrightEnabled() {
        return SharedPreferenceUtils.getBoolean(mSharedPreferences, TERMUX_APP.KEY_TERMINAL_BOLD_AS_BRIGHT, TERMUX_APP.DEFAULT_VALUE_TERMINAL_BOLD_AS_BRIGHT);
    }

    public void setTerminalBoldAsBrightEnabled(boolean value) {
        SharedPreferenceUtils.setBoolean(mSharedPreferences, TERMUX_APP.KEY_TERMINAL_BOLD_AS_BRIGHT, value, false);
    }

    public boolean isTerminalFontLigaturesEnabled() {
        return SharedPreferenceUtils.getBoolean(mSharedPreferences, TERMUX_APP.KEY_TERMINAL_FONT_LIGATURES, TERMUX_APP.DEFAULT_VALUE_TERMINAL_FONT_LIGATURES);
    }

    public void setTerminalFontLigaturesEnabled(boolean value) {
        SharedPreferenceUtils.setBoolean(mSharedPreferences, TERMUX_APP.KEY_TERMINAL_FONT_LIGATURES, value, false);
    }

    public int getTerminalLineSpacingPercent() {
        int val = SharedPreferenceUtils.getInt(mSharedPreferences, TERMUX_APP.KEY_TERMINAL_LINE_SPACING, TERMUX_APP.DEFAULT_VALUE_TERMINAL_LINE_SPACING);
        return DataUtils.clamp(val, 100, 150);
    }

    public void setTerminalLineSpacingPercent(int value) {
        SharedPreferenceUtils.setInt(mSharedPreferences, TERMUX_APP.KEY_TERMINAL_LINE_SPACING, DataUtils.clamp(value, 100, 150), false);
    }

    public int getTerminalBackgroundOpacityPercent() {
        int val = SharedPreferenceUtils.getInt(
            mSharedPreferences,
            TERMUX_APP.KEY_TERMINAL_BACKGROUND_OPACITY,
            TERMUX_APP.DEFAULT_VALUE_TERMINAL_BACKGROUND_OPACITY
        );
        return DataUtils.clamp(
            val,
            TERMUX_APP.MIN_TERMINAL_BACKGROUND_OPACITY,
            TERMUX_APP.MAX_TERMINAL_BACKGROUND_OPACITY
        );
    }

    public void setTerminalBackgroundOpacityPercent(int value) {
        SharedPreferenceUtils.setInt(
            mSharedPreferences,
            TERMUX_APP.KEY_TERMINAL_BACKGROUND_OPACITY,
            DataUtils.clamp(
                value,
                TERMUX_APP.MIN_TERMINAL_BACKGROUND_OPACITY,
                TERMUX_APP.MAX_TERMINAL_BACKGROUND_OPACITY
            ),
            false
        );
    }

}
