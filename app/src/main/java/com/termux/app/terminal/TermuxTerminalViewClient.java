package com.termux.app.terminal;

import android.annotation.SuppressLint;
import android.content.Context;
import android.media.AudioManager;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.view.HapticFeedbackConstants;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.EditText;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.GravityCompat;
import androidx.drawerlayout.widget.DrawerLayout;

import com.termux.R;
import com.termux.app.TermuxActivity;
import com.termux.app.TermuxService;
import com.termux.app.ui.terminal.TerminalUiOverlayBridge;
import com.termux.view.TerminalView;
import com.termux.shared.file.FileUtils;
import com.termux.shared.interact.ShareUtils;
import com.termux.shared.shell.ShellUtils;
import com.termux.shared.termux.TermuxBootstrap;
import com.termux.shared.termux.terminal.TermuxTerminalViewClientBase;
import com.termux.shared.termux.extrakeys.SpecialButton;
import com.termux.shared.android.AndroidUtils;
import com.termux.shared.termux.TermuxConstants;
import com.termux.shared.activities.ReportActivity;
import com.termux.shared.models.ReportInfo;
import com.termux.app.models.UserAction;
import com.termux.app.terminal.io.KeyboardShortcut;
import com.termux.shared.termux.settings.preferences.TermuxAppSharedPreferences;
import com.termux.shared.termux.settings.preferences.TermuxPreferenceConstants.TERMUX_APP;
import com.termux.shared.termux.settings.properties.TermuxPropertyConstants;
import com.termux.shared.data.DataUtils;
import com.termux.shared.logger.Logger;
import com.termux.shared.markdown.MarkdownUtils;
import com.termux.shared.termux.TermuxUtils;
import com.termux.shared.termux.data.TermuxUrlUtils;
import com.termux.shared.view.KeyboardUtils;
import com.termux.shared.view.ViewUtils;
import com.termux.terminal.KeyHandler;
import com.termux.terminal.TerminalEmulator;
import com.termux.terminal.TerminalSession;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

public class TermuxTerminalViewClient extends TermuxTerminalViewClientBase {

    final TermuxActivity mActivity;

    final TermuxTerminalSessionActivityClient mTermuxTerminalSessionActivityClient;

    /** Keeping track of the special keys acting as Ctrl and Fn for the soft keyboard and other hardware keys. */
    boolean mVirtualControlKeyDown, mVirtualFnKeyDown;

    private Runnable mShowSoftKeyboardRunnable;
    private Runnable mPendingHideSoftKeyboardRunnable;
    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private View.OnFocusChangeListener mTerminalViewFocusChangeListener;
    private View mCachedOverlayView;
    private final int[] mTmpOverlayOffset = new int[2];
    private final int[] mTmpTvLoc = new int[2];
    private final int[] mTmpOvLoc = new int[2];

    private boolean mShowSoftKeyboardIgnoreOnce;
    private boolean mShowSoftKeyboardWithDelayOnce;

    private boolean mTerminalCursorBlinkerStateAlreadySet;

    private List<KeyboardShortcut> mSessionShortcuts;

    private String mSingleTapAction = TERMUX_APP.DEFAULT_VALUE_GESTURE_SINGLE_TAP_ACTION;
    private String mDoubleTapAction = TERMUX_APP.DEFAULT_VALUE_GESTURE_DOUBLE_TAP_ACTION;
    private String mTripleTapAction = TERMUX_APP.DEFAULT_VALUE_GESTURE_TRIPLE_TAP_ACTION;
    private String mTwoFingerTapAction = TERMUX_APP.DEFAULT_VALUE_GESTURE_TWO_FINGER_TAP_ACTION;
    private boolean mTouchMouseEnabled = TERMUX_APP.DEFAULT_VALUE_GESTURE_TOUCH_MOUSE_ENABLED;
    private String mMouseSingleTapAction = TERMUX_APP.DEFAULT_VALUE_GESTURE_MOUSE_SINGLE_TAP_ACTION;
    private String mMouseTwoFingerTapAction = TERMUX_APP.DEFAULT_VALUE_GESTURE_MOUSE_TWO_FINGER_TAP_ACTION;

    private static final String LOG_TAG = "TermuxTerminalViewClient";

    public TermuxTerminalViewClient(TermuxActivity activity, TermuxTerminalSessionActivityClient termuxTerminalSessionActivityClient) {
        this.mActivity = activity;
        this.mTermuxTerminalSessionActivityClient = termuxTerminalSessionActivityClient;
    }

    public TermuxActivity getActivity() {
        return mActivity;
    }

    @Override
    public boolean shouldSetSessionBackground() {
        if (mActivity.isVisible() || !mTermuxTerminalSessionActivityClient.isActivityActive()) {
            return false;
        }
        TermuxService service = mActivity.getTermuxService();
        return service == null || service.getTermuxTerminalSessionClient() == mTermuxTerminalSessionActivityClient;
    }

    /**
     * Should be called when mActivity.onCreate() is called
     */
    public void onCreate() {
        onReloadProperties();

        TermuxAppSharedPreferences prefs = mActivity.getPreferences();
        if (prefs != null) {
            int fontSize = prefs.getFontSize();
            boolean keepScreenOn = prefs.shouldKeepScreenOn();
            for (TerminalView terminalView : mActivity.getAllVisibleTerminalViews()) {
                terminalView.setTextSize(fontSize);
                terminalView.setKeepScreenOn(keepScreenOn);
            }
        }
        syncGesturePreferences();
    }

    /**
     * Should be called when mActivity.onStart() is called
     */
    public void onStart() {
        for (TerminalView terminalView : mActivity.getAllVisibleTerminalViews()) {
            terminalView.onActivityVisibilityChanged(true);
        }
        syncGesturePreferences();
        // Set {@link TerminalView#TERMINAL_VIEW_KEY_LOGGING_ENABLED} value
        // Also required if user changed the preference from {@link TermuxSettings} activity and returns
        if (mActivity.getPreferences() == null) return;
        boolean isTerminalViewKeyLoggingEnabled = mActivity.getPreferences().isTerminalViewKeyLoggingEnabled();
        for (TerminalView terminalView : mActivity.getAllVisibleTerminalViews()) {
            terminalView.setIsTerminalViewKeyLoggingEnabled(isTerminalViewKeyLoggingEnabled);
        }

        // Piggyback on the terminal view key logging toggle for now, should add a separate toggle in future
        if (mActivity.getTermuxActivityRootView() != null) {
            mActivity.getTermuxActivityRootView().setIsRootViewLoggingEnabled(isTerminalViewKeyLoggingEnabled);
        }
        ViewUtils.setIsViewUtilsLoggingEnabled(isTerminalViewKeyLoggingEnabled);
    }

    /**
     * Should be called when mActivity.onResume() is called
     */
    public void onResume() {
        // Show the soft keyboard if required
        setSoftKeyboardState(true, mActivity.isActivityRecreated());

        mTerminalCursorBlinkerStateAlreadySet = false;

        TerminalView terminalView = mActivity.getTerminalView();
        if (terminalView != null && terminalView.mEmulator != null) {
            // Start terminal cursor blinking if enabled
            // If emulator is already set, then start blinker now, otherwise wait for onEmulatorSet()
            // event to start it. This is needed since onEmulatorSet() may not be called after
            // TermuxActivity is started after device display timeout with double tap and not power button.
            setTerminalCursorBlinkerState(true);
            mTerminalCursorBlinkerStateAlreadySet = true;
        }
    }

    /**
     * Should be called when mActivity.onStop() is called
     */
    public void onStop() {
        // Stop terminal cursor blinking if enabled
        setTerminalCursorBlinkerState(false);

        if (mPendingHideSoftKeyboardRunnable != null) {
            mMainHandler.removeCallbacks(mPendingHideSoftKeyboardRunnable);
            mPendingHideSoftKeyboardRunnable = null;
        }
        for (TerminalView terminalView : mActivity.getAllPooledTerminalViews()) {
            terminalView.onActivityVisibilityChanged(false);
            if (mShowSoftKeyboardRunnable != null) {
                terminalView.removeCallbacks(mShowSoftKeyboardRunnable);
            }
        }
        dismissLinkActionMode();
    }

    /**
     * Should be called when mActivity.reloadProperties() is called
     */
    public void onReloadProperties() {
        setSessionShortcuts();
    }

    private static int mapMouseActionToCode(String action) {
        if (action == null) return TerminalView.TOUCH_MOUSE_ACTION_NONE;
        switch (action) {
            case TERMUX_APP.GESTURE_MOUSE_ACTION_LEFT_CLICK:
                return TerminalEmulator.MOUSE_LEFT_BUTTON;
            case TERMUX_APP.GESTURE_MOUSE_ACTION_MIDDLE_CLICK:
                return TerminalEmulator.MOUSE_MIDDLE_BUTTON;
            case TERMUX_APP.GESTURE_MOUSE_ACTION_RIGHT_CLICK:
                return TerminalEmulator.MOUSE_RIGHT_BUTTON;
            case TERMUX_APP.GESTURE_MOUSE_ACTION_SHELL_GESTURE:
                return TerminalView.TOUCH_MOUSE_ACTION_SHELL_GESTURE;
            case TERMUX_APP.GESTURE_MOUSE_ACTION_NONE:
            default:
                return TerminalView.TOUCH_MOUSE_ACTION_NONE;
        }
    }

    private static int mapTuiScrollModeToCode(String mode) {
        if (mode == null) return TerminalView.TUI_SCROLL_MODE_AUTO;
        switch (mode) {
            case TERMUX_APP.GESTURE_TUI_SCROLL_MODE_ARROWS:
                return TerminalView.TUI_SCROLL_MODE_ARROWS;
            case TERMUX_APP.GESTURE_TUI_SCROLL_MODE_PAGE:
                return TerminalView.TUI_SCROLL_MODE_PAGE;
            case TERMUX_APP.GESTURE_TUI_SCROLL_MODE_HISTORY:
                return TerminalView.TUI_SCROLL_MODE_HISTORY;
            case TERMUX_APP.GESTURE_TUI_SCROLL_MODE_AUTO:
            default:
                return TerminalView.TUI_SCROLL_MODE_AUTO;
        }
    }

    private static float mapTuiScrollSpeedToMultiplier(String speed) {
        if (TERMUX_APP.GESTURE_TUI_SCROLL_SPEED_SLOW.equals(speed)) {
            return 0.6f;
        }
        if (TERMUX_APP.GESTURE_TUI_SCROLL_SPEED_FAST.equals(speed)) {
            return 1.65f;
        }
        return 1.0f;
    }

    public void syncGesturePreferences() {
        TermuxAppSharedPreferences prefs = mActivity.getPreferences();
        if (prefs == null) return;

        mSingleTapAction = prefs.getGestureSingleTapAction();
        mDoubleTapAction = prefs.getGestureDoubleTapAction();
        mTripleTapAction = prefs.getGestureTripleTapAction();
        mTwoFingerTapAction = prefs.getGestureTwoFingerTapAction();
        mTouchMouseEnabled = prefs.isGestureTouchMouseEnabled();
        mMouseSingleTapAction = prefs.getGestureMouseSingleTapAction();
        mMouseTwoFingerTapAction = prefs.getGestureMouseTwoFingerTapAction();

        for (TerminalView terminalView : mActivity.getAllPooledTerminalViews()) {
            syncGesturePreferencesForView(terminalView);
        }
    }

    public void syncGesturePreferencesForView(@Nullable TerminalView terminalView) {
        TermuxAppSharedPreferences prefs = mActivity.getPreferences();
        if (prefs == null || terminalView == null) return;

        boolean primaryAnchor = TERMUX_APP.GESTURE_MOUSE_ANCHOR_PRIMARY_FINGER.equals(prefs.getGestureMouseTwoFingerAnchor());
        boolean instantTap = TERMUX_APP.GESTURE_TAP_RESPONSE_INSTANT.equals(prefs.getGestureTapResponseMode());
        boolean twoFingerTapEnabled = !TERMUX_APP.GESTURE_ACTION_NONE.equals(mTwoFingerTapAction)
            || (mTouchMouseEnabled && !TERMUX_APP.GESTURE_MOUSE_ACTION_NONE.equals(mMouseTwoFingerTapAction));
        terminalView.configureGestures(
            instantTap,
            !TERMUX_APP.GESTURE_ACTION_NONE.equals(mDoubleTapAction),
            !TERMUX_APP.GESTURE_ACTION_NONE.equals(mTripleTapAction),
            prefs.isGesturePinchZoomEnabled(),
            prefs.isGestureTwoFingerScrollEnabled(),
            twoFingerTapEnabled,
            prefs.isGestureHapticFeedbackEnabled()
        );
        terminalView.configureTouchMouseSimulation(
            mTouchMouseEnabled,
            mapMouseActionToCode(mMouseSingleTapAction),
            mapMouseActionToCode(mMouseTwoFingerTapAction),
            primaryAnchor
        );
        terminalView.configureTuiScroll(
            mapTuiScrollModeToCode(prefs.getGestureTuiScrollMode()),
            mapTuiScrollModeToCode(prefs.getGestureTuiTwoFingerScrollMode()),
            mapTuiScrollSpeedToMultiplier(prefs.getGestureTuiScrollSpeed()),
            prefs.isGestureTuiScrollInvert()
        );
    }

    /**
     * Should be called when mActivity.reloadActivityStyling() is called
     */
    public void onReloadActivityStyling() {
        syncGesturePreferences();

        // Show the soft keyboard if required
        setSoftKeyboardState(false, true);

        // Start terminal cursor blinking if enabled
        setTerminalCursorBlinkerState(true);
    }

    /**
     * Should be called when {@link com.termux.view.TerminalView#mEmulator} is set
     */
    @Override
    public void onEmulatorSet() {
        if (!mTerminalCursorBlinkerStateAlreadySet) {
            // Start terminal cursor blinking if enabled
            // We need to wait for the first session to be attached that's set in
            // TermuxActivity.onServiceConnected() and then the multiple calls to TerminalView.updateSize()
            // where the final one eventually sets the mEmulator when width/height is not 0. Otherwise
            // blinker will not start again if TermuxActivity is started again after exiting it with
            // double back press. Check TerminalView.setTerminalCursorBlinkerState().
            setTerminalCursorBlinkerState(true);
            mTerminalCursorBlinkerStateAlreadySet = true;
        }
    }



    private int mScalingFontSize = -1;

    @Override
    public float onScale(float scale) {
        if (Float.isNaN(scale) || Float.isInfinite(scale) || scale <= 0f) {
            return 1.0f;
        }
        TermuxAppSharedPreferences prefs = mActivity.getPreferences();
        if (prefs == null) return 1.0f;

        int currentSize = (mScalingFontSize > 0) ? mScalingFontSize : prefs.getFontSize();
        int desiredSize = Math.round(currentSize * scale);
        if (desiredSize == currentSize) {
            if (scale >= 1.045f) desiredSize = currentSize + 1;
            else if (scale <= 0.955f) desiredSize = currentSize - 1;
        }
        int clampedSize = prefs.clampFontSize(desiredSize);
        if (clampedSize != currentSize) {
            mScalingFontSize = clampedSize;
            for (TerminalView terminalView : mActivity.getAllVisibleTerminalViews()) {
                terminalView.setTextSize(clampedSize, true);
            }
            float residual = scale * ((float) currentSize / clampedSize);
            return Math.max(0.85f, Math.min(1.15f, residual));
        }
        if (desiredSize != currentSize) {
            // Hit min or max font size bound; avoid winding up scale factor.
            return 1.0f;
        }
        return scale;
    }

    @Override
    public void onScaleEnd() {
        if (mScalingFontSize > 0) {
            int finalSize = mScalingFontSize;
            for (TerminalView terminalView : mActivity.getAllPooledTerminalViews()) {
                if (terminalView.isAttachedToWindow()) {
                    terminalView.flushPendingTextSize();
                } else {
                    terminalView.setTextSize(finalSize, false);
                }
            }
            TermuxAppSharedPreferences prefs = mActivity.getPreferences();
            if (prefs != null) {
                prefs.setFontSize(finalSize);
            }
            mScalingFontSize = -1;
        }
    }



    @Override
    public boolean onShowContextMenu() {
        TerminalUiOverlayBridge bridge = mActivity.getTerminalUiOverlayBridge();
        if (bridge == null) return false;
        bridge.showContextSheet();
        return true;
    }

    private void computeOverlayOffset(@NonNull TerminalView terminalView, @NonNull int[] outOffset) {
        View overlayView = mCachedOverlayView;
        if (overlayView == null || !overlayView.isAttachedToWindow()) {
            overlayView = mActivity.findViewById(R.id.terminal_overlay_compose_view);
            mCachedOverlayView = overlayView;
        }
        View anchorView = (overlayView != null && overlayView.getVisibility() == View.VISIBLE)
            ? overlayView
            : (overlayView != null && overlayView.getParent() instanceof View ? (View) overlayView.getParent() : null);
        if (anchorView != null) {
            int[] tvLoc = mTmpTvLoc;
            int[] ovLoc = mTmpOvLoc;
            terminalView.getLocationInWindow(tvLoc);
            anchorView.getLocationInWindow(ovLoc);
            if (tvLoc[0] != 0 || tvLoc[1] != 0 || ovLoc[0] != 0 || ovLoc[1] != 0) {
                outOffset[0] = tvLoc[0] - ovLoc[0];
                outOffset[1] = tvLoc[1] - ovLoc[1];
                return;
            }
        }
        outOffset[0] = terminalView.getLeft();
        outOffset[1] = terminalView.getTop();
    }

    @Override
    public boolean onShowTextSelectionMenu(int left, int top, int right, int bottom, boolean isMultiLine, boolean isBlockMode) {
        TerminalUiOverlayBridge bridge = mActivity.getTerminalUiOverlayBridge();
        TerminalView terminalView = mActivity.getSelectingTerminalView();
        if (bridge == null || terminalView == null) return false;
        int[] offset = mTmpOverlayOffset;
        computeOverlayOffset(terminalView, offset);
        bridge.showSelectionPill(left + offset[0], top + offset[1], right + offset[0], bottom + offset[1], isMultiLine, isBlockMode);
        return true;
    }

    @Override
    public void onUpdateTextSelectionMenu(int left, int top, int right, int bottom, boolean isMultiLine, boolean isBlockMode, boolean hidden) {
        TerminalUiOverlayBridge bridge = mActivity.getTerminalUiOverlayBridge();
        TerminalView terminalView = mActivity.getSelectingTerminalView();
        if (bridge == null || terminalView == null) return;
        int[] offset = mTmpOverlayOffset;
        computeOverlayOffset(terminalView, offset);
        bridge.updateSelectionPill(left + offset[0], top + offset[1], right + offset[0], bottom + offset[1], isMultiLine, isBlockMode, hidden);
    }

    @Override
    public void onHideTextSelectionMenu() {
        TerminalUiOverlayBridge bridge = mActivity.getTerminalUiOverlayBridge();
        if (bridge != null) {
            bridge.hideSelectionPill();
        }
    }

    @Override
    public boolean hasLinkTargetPill() {
        TerminalUiOverlayBridge bridge = mActivity.getTerminalUiOverlayBridge();
        return bridge != null && bridge.hasLinkTargetPill();
    }

    @Override
    public void dismissLinkActionMode() {
        TerminalUiOverlayBridge bridge = mActivity.getTerminalUiOverlayBridge();
        if (bridge != null) {
            bridge.dismissLinkTargetPill();
        }
        for (TerminalView tv : mActivity.getAllVisibleTerminalViews()) {
            tv.clearLinkClickHighlight();
        }
    }

    private void showTargetFloatingMenu(MotionEvent e, TerminalEmulator.LinkTarget linkTarget, boolean includeSelectText) {
        showTargetFloatingMenu(mActivity.getTerminalView(), e, linkTarget, includeSelectText);
    }

    private void showTargetFloatingMenu(@Nullable TerminalView terminalView, MotionEvent e, TerminalEmulator.LinkTarget linkTarget, boolean includeSelectText) {
        TerminalUiOverlayBridge bridge = mActivity.getTerminalUiOverlayBridge();
        if (terminalView == null || bridge == null) return;
        terminalView.stopTextSelectionMode();
        terminalView.triggerLinkClickAnimation(linkTarget, e.getX(), true);

        final String targetValue = linkTarget.target;
        final boolean isUrl = linkTarget.kind == TerminalEmulator.LinkTarget.KIND_URL;
        final float tapX = e.getX();
        final float tapY = e.getY();
        final long downTime = e.getDownTime();
        final long eventTime = e.getEventTime();
        int[] offset = new int[2];
        computeOverlayOffset(terminalView, offset);
        final int anchorX = Math.round(tapX) + offset[0];
        final int anchorY = Math.round(tapY) + offset[1];

        Runnable selectTextAction = includeSelectText ? () -> {
            MotionEvent synthetic = MotionEvent.obtain(downTime, eventTime, MotionEvent.ACTION_UP, tapX, tapY, 0);
            try {
                terminalView.startTextSelectionMode(synthetic);
            } finally {
                synthetic.recycle();
            }
        } : null;

        bridge.showLinkTargetPill(targetValue, isUrl, includeSelectText, anchorX, anchorY, selectTextAction);
    }

    @Override
    public void onSingleTapUp(MotionEvent e) {
        dismissLinkActionMode();

        TerminalSession currentSession = mActivity.getCurrentSession();
        if (currentSession == null) return;
        TerminalEmulator term = currentSession.getEmulator();
        if (term == null) return;

        boolean singleTapInterceptedByMouse = term.isMouseTrackingActive()
            && mTouchMouseEnabled
            && !TERMUX_APP.GESTURE_MOUSE_ACTION_SHELL_GESTURE.equals(mMouseSingleTapAction);

        if (!singleTapInterceptedByMouse) {
            TerminalView terminalView = mActivity.getTerminalView();
            if (terminalView != null) {
                int[] columnAndRow = terminalView.getColumnAndRow(e, true);
                TerminalEmulator.LinkTarget target = term.detectLinkOrPathAt(columnAndRow[0], columnAndRow[1]);
                if (target != null) {
                    if (target.kind == TerminalEmulator.LinkTarget.KIND_URL
                        && mActivity.getProperties() != null
                        && mActivity.getProperties().shouldOpenTerminalTranscriptURLOnClick()) {
                        terminalView.triggerLinkClickAnimation(target, e.getX(), false);
                        ShareUtils.openUrl(mActivity, target.target);
                        return;
                    }
                    showTargetFloatingMenu(e, target, false);
                    return;
                }
            }
        }

        if (!singleTapInterceptedByMouse && !e.isFromSource(InputDevice.SOURCE_MOUSE)) {
            executeGestureAction(mSingleTapAction, e, false);
        }
    }

    @Override
    public boolean onDoubleTap(MotionEvent e) {
        TerminalSession currentSession = mActivity.getCurrentSession();
        if (currentSession == null) return false;
        TerminalEmulator term = currentSession.getEmulator();
        boolean interceptedByMouse = term != null && term.isMouseTrackingActive()
            && mTouchMouseEnabled
            && !TERMUX_APP.GESTURE_MOUSE_ACTION_SHELL_GESTURE.equals(mMouseSingleTapAction);
        if (term == null || interceptedByMouse || e.isFromSource(InputDevice.SOURCE_MOUSE)) {
            return false;
        }
        return executeGestureAction(
            mDoubleTapAction,
            e,
            TERMUX_APP.GESTURE_ACTION_SELECT_WORD.equals(mDoubleTapAction)
        );
    }

    @Override
    public boolean onTripleTap(MotionEvent e) {
        TerminalSession currentSession = mActivity.getCurrentSession();
        if (currentSession == null) return false;
        TerminalEmulator term = currentSession.getEmulator();
        boolean interceptedByMouse = term != null && term.isMouseTrackingActive()
            && mTouchMouseEnabled
            && !TERMUX_APP.GESTURE_MOUSE_ACTION_SHELL_GESTURE.equals(mMouseSingleTapAction);
        if (term == null || interceptedByMouse || e.isFromSource(InputDevice.SOURCE_MOUSE)) {
            return false;
        }
        return executeGestureAction(mTripleTapAction, e, false);
    }

    @Override
    public boolean onTwoFingerTap(MotionEvent e) {
        TerminalSession currentSession = mActivity.getCurrentSession();
        if (currentSession == null) return false;
        TerminalEmulator term = currentSession.getEmulator();
        boolean interceptedByMouse = term != null && term.isMouseTrackingActive()
            && mTouchMouseEnabled
            && !TERMUX_APP.GESTURE_MOUSE_ACTION_SHELL_GESTURE.equals(mMouseTwoFingerTapAction);
        if (term == null || interceptedByMouse || e.isFromSource(InputDevice.SOURCE_MOUSE)) {
            return false;
        }
        return executeGestureAction(mTwoFingerTapAction, e, false);
    }

    private void showSoftKeyboardFromGesture() {
        if (!KeyboardUtils.areDisableSoftKeyboardFlagsSet(mActivity)) {
            View targetView = mActivity.getActiveSoftInputTargetView();
            if (targetView instanceof TerminalView && !((TerminalView) targetView).isInputEnabled()) {
                return;
            }
            if (targetView != null) {
                if (!targetView.hasFocus()) targetView.requestFocus();
                KeyboardUtils.showSoftKeyboard(mActivity, targetView);
            }
        } else {
            Logger.logVerbose(LOG_TAG, "Not showing soft keyboard from gesture since its disabled");
        }
    }

    private boolean executeGestureAction(String action, MotionEvent e, boolean fallbackKeyboardOnBlankSelection) {
        if (action == null) return false;
        TerminalView terminalView = mActivity.getTerminalView();
        switch (action) {
            case TERMUX_APP.GESTURE_ACTION_SHOW_KEYBOARD:
                showSoftKeyboardFromGesture();
                return true;
            case TERMUX_APP.GESTURE_ACTION_SELECT_WORD: {
                boolean selected = terminalView != null && terminalView.selectWordAt(e);
                if (!selected && fallbackKeyboardOnBlankSelection) {
                    showSoftKeyboardFromGesture();
                }
                return selected || fallbackKeyboardOnBlankSelection;
            }
            case TERMUX_APP.GESTURE_ACTION_SELECT_LINE:
                return terminalView != null && terminalView.selectLogicalLineAt(e);
            case TERMUX_APP.GESTURE_ACTION_PASTE:
                doPaste();
                return true;
            case TERMUX_APP.GESTURE_ACTION_CONTEXT_MENU: {
                TerminalUiOverlayBridge overlayBridge = mActivity.getTerminalUiOverlayBridge();
                if (overlayBridge != null) {
                    overlayBridge.showContextSheet();
                    return true;
                }
                return false;
            }
            case TERMUX_APP.GESTURE_ACTION_TOGGLE_TOOLBAR:
                mActivity.toggleTerminalToolbar();
                return true;
            case TERMUX_APP.GESTURE_ACTION_RESET_ZOOM: {
                TermuxAppSharedPreferences prefs = mActivity.getPreferences();
                if (prefs != null) {
                    int defaultSize = prefs.getDefaultFontSize();
                    if (defaultSize > 0) {
                        prefs.setFontSize(defaultSize);
                        for (TerminalView view : mActivity.getAllPooledTerminalViews()) {
                            view.setTextSize(defaultSize);
                        }
                    }
                }
                return true;
            }
            case TERMUX_APP.GESTURE_ACTION_NONE:
            default:
                return false;
        }
    }

    @Override
    public boolean shouldBackButtonBeMappedToEscape() {
        return mActivity.getProperties().isBackKeyTheEscapeKey();
    }

    @Override
    public boolean shouldEnforceCharBasedInput() {
        return mActivity.getProperties().isEnforcingCharBasedInput();
    }

    @Override
    public boolean shouldUseCtrlSpaceWorkaround() {
        return mActivity.getProperties().isUsingCtrlSpaceWorkaround();
    }

    @Override
    public boolean isTerminalViewSelected() {
        TerminalView terminalView = mActivity.getTerminalView();
        return mActivity.getTerminalToolbarViewPager() == null || mActivity.isTerminalViewSelected() || (terminalView != null && terminalView.hasFocus());
    }



    @Override
    public void copyModeChanged(boolean copyMode) {
        // Disable drawer while copying.
        DrawerLayout drawer = mActivity.getDrawer();
        if (drawer != null) {
            drawer.setDrawerLockMode(copyMode ? DrawerLayout.LOCK_MODE_LOCKED_CLOSED : DrawerLayout.LOCK_MODE_UNLOCKED);
        }
    }



    @SuppressLint("RtlHardcoded")
    @Override
    public boolean onKeyDown(int keyCode, KeyEvent e, TerminalSession currentSession) {
        TerminalUiOverlayBridge bridge = mActivity.getTerminalUiOverlayBridge();
        if (bridge != null && bridge.hasLinkTargetPill()) {
            bridge.dismissLinkTargetPill();
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                return true;
            }
        }

        if (handleVirtualKeys(keyCode, e, true)) return true;

        if (keyCode == KeyEvent.KEYCODE_ENTER && currentSession != null && !currentSession.isRunning()) {
            mTermuxTerminalSessionActivityClient.removeFinishedSession(currentSession);
            return true;
        } else if (!mActivity.getProperties().areHardwareKeyboardShortcutsDisabled() &&
            e.isCtrlPressed() && e.isShiftPressed() && !e.isAltPressed()) {
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                TerminalView terminalView = mActivity.getTerminalView();
                if (terminalView != null && terminalView.jumpToPrompt(keyCode == KeyEvent.KEYCODE_DPAD_UP ? -1 : 1)) {
                    return true;
                }
            } else if (keyCode == KeyEvent.KEYCODE_P && bridge != null) {
                bridge.showCommandPalette();
                return true;
            }
        } else if (!mActivity.getProperties().areHardwareKeyboardShortcutsDisabled() &&
            e.isCtrlPressed() && e.isAltPressed()) {
            // Get the unmodified code point:
            int unicodeChar = e.getUnicodeChar(0);

            if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN || unicodeChar == 'n'/* next */) {
                mTermuxTerminalSessionActivityClient.switchToSession(true);
            } else if (keyCode == KeyEvent.KEYCODE_DPAD_UP || unicodeChar == 'p' /* previous */) {
                mTermuxTerminalSessionActivityClient.switchToSession(false);
            } else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                DrawerLayout drawer = mActivity.getDrawer();
                if (drawer != null) drawer.openDrawer(GravityCompat.START);
            } else if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                DrawerLayout drawer = mActivity.getDrawer();
                if (drawer != null) drawer.closeDrawers();
            } else if (unicodeChar == 'k'/* keyboard */) {
                onToggleSoftKeyboardRequest();
            } else if (unicodeChar == 'm'/* menu */) {
                if (bridge != null) bridge.showContextSheet();
            } else if (unicodeChar == 'r'/* rename */) {
                mTermuxTerminalSessionActivityClient.renameSession(currentSession);
            } else if (unicodeChar == 'c'/* create */) {
                mTermuxTerminalSessionActivityClient.addNewSession(false, null);
            } else if (unicodeChar == 'u' /* urls */) {
                showUrlSelection();
            } else if (unicodeChar == 'v') {
                doPaste();
            } else if (unicodeChar == 'f' /* find */) {
                if (bridge != null) bridge.showSearchBar();
            } else if (unicodeChar == 'z' /* zoom pane */) {
                mActivity.togglePaneZoom(mActivity.getActiveSplitSlotIndex());
            } else if (unicodeChar == 'h' /* horizontal split or cycle */) {
                if (mActivity.isSplitModeActive()) {
                    mActivity.cycleSplitPane(true);
                } else if (currentSession != null && currentSession.mHandle != null) {
                    mActivity.applySplitLayout(currentSession.mHandle, com.termux.app.terminal.split.SplitLayoutPreset.SPLIT_2_HORIZONTAL, 0);
                }
            } else if (unicodeChar == 's' /* vertical split or cycle */) {
                if (mActivity.isSplitModeActive()) {
                    mActivity.cycleSplitPane(true);
                } else if (currentSession != null && currentSession.mHandle != null) {
                    mActivity.applySplitLayout(currentSession.mHandle, com.termux.app.terminal.split.SplitLayoutPreset.SPLIT_2_VERTICAL, 0);
                }
            } else if (unicodeChar == 'w' /* close active split pane */) {
                if (mActivity.isSplitModeActive()) {
                    mActivity.requestCloseSplitPane(mActivity.getActiveSplitSlotIndex());
                }
            } else if (unicodeChar == 'b' /* toggle broadcast input across split panes */) {
                mActivity.toggleBroadcastInput();
            } else if (unicodeChar == ']' || keyCode == KeyEvent.KEYCODE_TAB) {
                mActivity.cycleSplitPane(true);
            } else if (unicodeChar == '[') {
                mActivity.cycleSplitPane(false);
            } else if (unicodeChar == '+' || e.getUnicodeChar(KeyEvent.META_SHIFT_ON) == '+') {
                // We also check for the shifted char here since shift may be required to produce '+',
                // see https://github.com/termux/termux-api/issues/2
                changeFontSize(true);
            } else if (unicodeChar == '-') {
                changeFontSize(false);
            } else if (unicodeChar >= '1' && unicodeChar <= '9') {
                int index = unicodeChar - '1';
                mTermuxTerminalSessionActivityClient.switchToSession(index);
            }
            return true;
        }

        return false;

    }



    @Override
    public boolean onKeyUp(int keyCode, KeyEvent e) {
        // If emulator is not set, like if bootstrap installation failed and user dismissed the error
        // dialog, then just exit the activity, otherwise they will be stuck in a broken state.
        TerminalView terminalView = mActivity.getTerminalView();
        if (keyCode == KeyEvent.KEYCODE_BACK && (terminalView == null || terminalView.mEmulator == null)) {
            mActivity.finishActivityIfNotFinishing();
            return true;
        }

        return handleVirtualKeys(keyCode, e, false);
    }

    /** Handle dedicated volume buttons as virtual keys if applicable. */
    private boolean handleVirtualKeys(int keyCode, KeyEvent event, boolean down) {
        InputDevice inputDevice = event.getDevice();
        if (mActivity.getProperties().areVirtualVolumeKeysDisabled()) {
            return false;
        } else if (inputDevice != null && inputDevice.getKeyboardType() == InputDevice.KEYBOARD_TYPE_ALPHABETIC) {
            // Do not steal dedicated buttons from a full external keyboard.
            return false;
        } else if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            mVirtualControlKeyDown = down;
            return true;
        } else if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
            mVirtualFnKeyDown = down;
            return true;
        }
        return false;
    }



    @Override
    public boolean readControlKey() {
        return readExtraKeysSpecialButton(SpecialButton.CTRL) || mVirtualControlKeyDown;
    }

    @Override
    public boolean readAltKey() {
        return readExtraKeysSpecialButton(SpecialButton.ALT);
    }

    @Override
    public boolean readShiftKey() {
        return readExtraKeysSpecialButton(SpecialButton.SHIFT);
    }

    @Override
    public boolean readFnKey() {
        return readExtraKeysSpecialButton(SpecialButton.FN);
    }

    public boolean readExtraKeysSpecialButton(SpecialButton specialButton) {
        if (mActivity.getExtraKeysView() == null) return false;
        Boolean state = mActivity.getExtraKeysView().readSpecialButton(specialButton, true);
        if (state == null) {
            Logger.logError(LOG_TAG,"Failed to read an unregistered " + specialButton + " special button value from extra keys.");
            return false;
        }
        return state;
    }

    @Override
    public boolean onLongPress(MotionEvent event) {
        return onLongPress(mActivity.getTerminalView(), event);
    }

    @Override
    public boolean onLongPress(TerminalView view, MotionEvent event) {
        TerminalView terminalView = view != null ? view : mActivity.getTerminalView();
        TerminalSession targetSession = terminalView != null ? terminalView.getCurrentSession() : mActivity.getCurrentSession();
        if (targetSession == null || terminalView == null) return false;
        TerminalEmulator term = targetSession.getEmulator();
        if (term != null && term.isMouseTrackingActive()) {
            int[] colRow = terminalView.getColumnAndRow(event, true);
            TerminalEmulator.LinkTarget target = term.detectLinkOrPathAt(colRow[0], colRow[1]);
            if (target != null) {
                if (terminalView.isGestureHapticEnabled()) {
                    terminalView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                }
                showTargetFloatingMenu(terminalView, event, target, true);
                return true;
            }
        }
        return false;
    }



    @Override
    public boolean onCodePoint(final int codePoint, boolean ctrlDown, TerminalSession session) {
        if (mVirtualFnKeyDown) {
            int resultingKeyCode = -1;
            int resultingCodePoint = -1;
            boolean altDown = false;
            int lowerCase = Character.toLowerCase(codePoint);
            switch (lowerCase) {
                // Arrow keys.
                case 'w':
                    resultingKeyCode = KeyEvent.KEYCODE_DPAD_UP;
                    break;
                case 'a':
                    resultingKeyCode = KeyEvent.KEYCODE_DPAD_LEFT;
                    break;
                case 's':
                    resultingKeyCode = KeyEvent.KEYCODE_DPAD_DOWN;
                    break;
                case 'd':
                    resultingKeyCode = KeyEvent.KEYCODE_DPAD_RIGHT;
                    break;

                // Page up and down.
                case 'p':
                    resultingKeyCode = KeyEvent.KEYCODE_PAGE_UP;
                    break;
                case 'n':
                    resultingKeyCode = KeyEvent.KEYCODE_PAGE_DOWN;
                    break;

                // Some special keys:
                case 't':
                    resultingKeyCode = KeyEvent.KEYCODE_TAB;
                    break;
                case 'i':
                    resultingKeyCode = KeyEvent.KEYCODE_INSERT;
                    break;
                case 'h':
                    resultingCodePoint = '~';
                    break;

                // Special characters to input.
                case 'u':
                    resultingCodePoint = '_';
                    break;
                case 'l':
                    resultingCodePoint = '|';
                    break;

                // Function keys.
                case '1':
                case '2':
                case '3':
                case '4':
                case '5':
                case '6':
                case '7':
                case '8':
                case '9':
                    resultingKeyCode = (codePoint - '1') + KeyEvent.KEYCODE_F1;
                    break;
                case '0':
                    resultingKeyCode = KeyEvent.KEYCODE_F10;
                    break;

                // Other special keys.
                case 'e':
                    resultingCodePoint = /*Escape*/ 27;
                    break;
                case '.':
                    resultingCodePoint = /*^.*/ 28;
                    break;

                case 'b': // alt+b, jumping backward in readline.
                case 'f': // alf+f, jumping forward in readline.
                case 'x': // alt+x, common in emacs.
                    resultingCodePoint = lowerCase;
                    altDown = true;
                    break;

                // Volume control.
                case 'v':
                    resultingCodePoint = -1;
                    AudioManager audio = (AudioManager) mActivity.getSystemService(Context.AUDIO_SERVICE);
                    if (audio != null) {
                        audio.adjustSuggestedStreamVolume(AudioManager.ADJUST_SAME, AudioManager.USE_DEFAULT_STREAM_TYPE, AudioManager.FLAG_SHOW_UI);
                    }
                    break;

                // Writing mode:
                case 'q':
                case 'k':
                    mActivity.toggleTerminalToolbar();
                    mVirtualFnKeyDown=false; // force disable fn key down to restore keyboard input into terminal view, fixes termux/termux-app#1420
                    break;
            }

            if (resultingKeyCode != -1) {
                TerminalEmulator term = session.getEmulator();
                if (term != null) {
                    String code = KeyHandler.getCode(resultingKeyCode, 0, term.isCursorKeysApplicationMode(), term.isKeypadApplicationMode());
                    if (code != null) {
                        session.write(code);
                    }
                }
            } else if (resultingCodePoint != -1) {
                session.writeCodePoint(altDown, resultingCodePoint);
            }
            return true;
        } else if (ctrlDown) {
            if ((codePoint == 106 /* Ctrl+j or \n */ || codePoint == 109 /* Ctrl+m or \r */) && !session.isRunning()) {
                mTermuxTerminalSessionActivityClient.removeFinishedSession(session);
                return true;
            }

            List<KeyboardShortcut> shortcuts = mSessionShortcuts;
            if (shortcuts != null && !shortcuts.isEmpty()) {
                int codePointLowerCase = Character.toLowerCase(codePoint);
                for (int i = shortcuts.size() - 1; i >= 0; i--) {
                    KeyboardShortcut shortcut = shortcuts.get(i);
                    if (codePointLowerCase == shortcut.codePoint) {
                        switch (shortcut.shortcutAction) {
                            case TermuxPropertyConstants.ACTION_SHORTCUT_CREATE_SESSION:
                                mTermuxTerminalSessionActivityClient.addNewSession(false, null);
                                return true;
                            case TermuxPropertyConstants.ACTION_SHORTCUT_NEXT_SESSION:
                                mTermuxTerminalSessionActivityClient.switchToSession(true);
                                return true;
                            case TermuxPropertyConstants.ACTION_SHORTCUT_PREVIOUS_SESSION:
                                mTermuxTerminalSessionActivityClient.switchToSession(false);
                                return true;
                            case TermuxPropertyConstants.ACTION_SHORTCUT_RENAME_SESSION:
                                mTermuxTerminalSessionActivityClient.renameSession(mActivity.getCurrentSession());
                                return true;
                        }
                    }
                }
            }
        }

        return false;
    }

    /**
     * Set the terminal sessions shortcuts.
     */
    private void setSessionShortcuts() {
        mSessionShortcuts = new ArrayList<>();

        // The {@link TermuxPropertyConstants#MAP_SESSION_SHORTCUTS} stores the session shortcut key and action pair
        for (Map.Entry<String, Integer> entry : TermuxPropertyConstants.MAP_SESSION_SHORTCUTS.entrySet()) {
            // The mMap stores the code points for the session shortcuts while loading properties
            Integer codePoint = (Integer) mActivity.getProperties().getInternalPropertyValue(entry.getKey(), true);
            // If codePoint is null, then session shortcut did not exist in properties or was invalid
            // as parsed by {@link #getCodePointForSessionShortcuts(String,String)}
            // If codePoint is not null, then get the action for the MAP_SESSION_SHORTCUTS key and
            // add the code point to sessionShortcuts
            if (codePoint != null)
                mSessionShortcuts.add(new KeyboardShortcut(codePoint, entry.getValue()));
        }
    }





    public void changeFontSize(boolean increase) {
        mScalingFontSize = -1;
        TermuxAppSharedPreferences prefs = mActivity.getPreferences();
        if (prefs == null) return;
        prefs.changeFontSize(increase);
        int newSize = prefs.getFontSize();
        for (TerminalView terminalView : mActivity.getAllPooledTerminalViews()) {
            terminalView.setTextSize(newSize);
        }
    }



    /**
     * Called when user requests the soft keyboard to be toggled via "KEYBOARD" toggle button in
     * drawer or extra keys, or with ctrl+alt+k hardware keyboard shortcut.
     */
    public void onToggleSoftKeyboardRequest() {
        // If soft keyboard toggle behaviour is enable/disabled
        if (mActivity.getProperties().shouldEnableDisableSoftKeyboardOnToggle()) {
            // If soft keyboard is visible
            if (!KeyboardUtils.areDisableSoftKeyboardFlagsSet(mActivity)) {
                Logger.logVerbose(LOG_TAG, "Disabling soft keyboard on toggle");
                mActivity.getPreferences().setSoftKeyboardEnabled(false);
                KeyboardUtils.disableSoftKeyboard(mActivity, mActivity.getTerminalView());
            } else {
                // Show with a delay, otherwise pressing keyboard toggle won't show the keyboard after
                // switching back from another app if keyboard was previously disabled by user.
                // Also request focus, since it wouldn't have been requested at startup by
                // setSoftKeyboardState if keyboard was disabled. #2112
                Logger.logVerbose(LOG_TAG, "Enabling soft keyboard on toggle");
                mActivity.getPreferences().setSoftKeyboardEnabled(true);
                KeyboardUtils.clearDisableSoftKeyboardFlags(mActivity);
                if (mShowSoftKeyboardWithDelayOnce) {
                    mShowSoftKeyboardWithDelayOnce = false;
                    TerminalView tv = mActivity.getTerminalView();
                    if (tv != null) {
                        tv.postDelayed(getShowSoftKeyboardRunnable(), 500);
                    }
                    View targetView = mActivity.getActiveSoftInputTargetView();
                    if (targetView != null) targetView.requestFocus();
                } else {
                    KeyboardUtils.showSoftKeyboard(mActivity, mActivity.getActiveSoftInputTargetView());
                }
            }
        }
        // If soft keyboard toggle behaviour is show/hide
        else {
            // If soft keyboard is disabled by user for Termux
            if (!mActivity.getPreferences().isSoftKeyboardEnabled()) {
                Logger.logVerbose(LOG_TAG, "Maintaining disabled soft keyboard on toggle");
                KeyboardUtils.disableSoftKeyboard(mActivity, mActivity.getTerminalView());
            } else {
                Logger.logVerbose(LOG_TAG, "Showing/Hiding soft keyboard on toggle");
                KeyboardUtils.clearDisableSoftKeyboardFlags(mActivity);
                KeyboardUtils.toggleSoftKeyboard(mActivity, mActivity.getActiveSoftInputTargetView());
            }
        }
    }

    public void setSoftKeyboardState(boolean isStartup, boolean isReloadTermuxProperties) {
        boolean noShowKeyboard = false;

        // Requesting terminal view focus is necessary regardless of if soft keyboard is to be
        // disabled or hidden at startup, otherwise if hardware keyboard is attached and user
        // starts typing on hardware keyboard without tapping on the terminal first, then a colour
        // tint will be added to the terminal as highlight for the focussed view. Test with a light
        // theme. For android 8.+, the "defaultFocusHighlightEnabled" attribute is also set to false
        // in TerminalView layout to fix the issue.

        // If soft keyboard is disabled by user for Termux (check function docs for Termux behaviour info)
        if (KeyboardUtils.shouldSoftKeyboardBeDisabled(mActivity,
            mActivity.getPreferences().isSoftKeyboardEnabled(),
            mActivity.getPreferences().isSoftKeyboardEnabledOnlyIfNoHardware())) {
            Logger.logVerbose(LOG_TAG, "Maintaining disabled soft keyboard");
            TerminalView tv = mActivity.getTerminalView();
            KeyboardUtils.disableSoftKeyboard(mActivity, tv);
            if (tv != null) tv.requestFocus();
            noShowKeyboard = true;
            // Delay is only required if onCreate() is called like when Termux app is exited with
            // double back press, not when Termux app is switched back from another app and keyboard
            // toggle is pressed to enable keyboard
            if (isStartup && mActivity.isOnResumeAfterOnCreate())
                mShowSoftKeyboardWithDelayOnce = true;
        } else {
            // Set flag to automatically push up TerminalView when keyboard is opened instead of showing over it
            KeyboardUtils.setSoftInputModeAdjustResize(mActivity);

            // Clear any previous flags to disable soft keyboard in case setting updated
            KeyboardUtils.clearDisableSoftKeyboardFlags(mActivity);

            // If soft keyboard is to be hidden on startup
            if (isStartup && mActivity.getProperties().shouldSoftKeyboardBeHiddenOnStartup()) {
                Logger.logVerbose(LOG_TAG, "Hiding soft keyboard on startup");
                // Required to keep keyboard hidden when Termux app is switched back from another app
                KeyboardUtils.setSoftKeyboardAlwaysHiddenFlags(mActivity);

                TerminalView tv = mActivity.getTerminalView();
                KeyboardUtils.hideSoftKeyboard(mActivity, tv);
                if (tv != null) tv.requestFocus();
                noShowKeyboard = true;
                // Required to keep keyboard hidden on app startup
                mShowSoftKeyboardIgnoreOnce = true;
            }
        }

        if (mTerminalViewFocusChangeListener == null) {
            mTerminalViewFocusChangeListener = new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View view, boolean hasFocus) {
                    if (mPendingHideSoftKeyboardRunnable != null) {
                        mMainHandler.removeCallbacks(mPendingHideSoftKeyboardRunnable);
                        mPendingHideSoftKeyboardRunnable = null;
                    }
                    // Force show soft keyboard if TerminalView or toolbar text input view has
                    // focus and close it if they don't
                    boolean textInputViewHasFocus = false;
                    final EditText textInputView = mActivity.findViewById(R.id.terminal_toolbar_text_input);
                    if (textInputView != null) textInputViewHasFocus = textInputView.hasFocus();
                    boolean anyPaneHasFocus = hasFocus || mActivity.hasAnyTerminalPaneFocus();

                    if (anyPaneHasFocus || textInputViewHasFocus) {
                        TerminalView terminalView = mActivity.getTerminalView();
                        if (terminalView != null && terminalView.isSelectingText()) {
                            return;
                        }
                        if (mShowSoftKeyboardIgnoreOnce) {
                            mShowSoftKeyboardIgnoreOnce = false; return;
                        }
                        Logger.logVerbose(LOG_TAG, "Showing soft keyboard on focus change");
                        KeyboardUtils.setSoftKeyboardVisibility(getShowSoftKeyboardRunnable(), mActivity, mActivity.getTerminalView(), true);
                    } else {
                        // Defer hide across pane focus handoffs so switching split panes does not bounce the IME.
                        mPendingHideSoftKeyboardRunnable = () -> {
                            mPendingHideSoftKeyboardRunnable = null;
                            if (mActivity.isFinishing() || mActivity.isDestroyed()) return;
                            final EditText input = mActivity.findViewById(R.id.terminal_toolbar_text_input);
                            boolean inputFocused = input != null && input.hasFocus();
                            if (!mActivity.hasAnyTerminalPaneFocus() && !inputFocused) {
                                Logger.logVerbose(LOG_TAG, "Hiding soft keyboard on focus change");
                                KeyboardUtils.setSoftKeyboardVisibility(getShowSoftKeyboardRunnable(), mActivity, mActivity.getTerminalView(), false);
                            }
                        };
                        mMainHandler.post(mPendingHideSoftKeyboardRunnable);
                    }
                }
            };
            for (TerminalView terminalView : mActivity.getAllPooledTerminalViews()) {
                terminalView.setOnFocusChangeListener(mTerminalViewFocusChangeListener);
            }
        }

        // Do not force show soft keyboard if termux-reload-settings command was run with hardware keyboard
        // or soft keyboard is to be hidden or is disabled
        if (!isReloadTermuxProperties && !noShowKeyboard) {
            // Request focus for TerminalView
            // Also show the keyboard, since onFocusChange will not be called if TerminalView already
            // had focus on startup to show the keyboard, like when opening url with context menu
            // "Select URL" long press and returning to Termux app with back button. This
            // will also show keyboard even if it was closed before opening url. #2111
            Logger.logVerbose(LOG_TAG, "Requesting TerminalView focus and showing soft keyboard");
            TerminalView tv = mActivity.getTerminalView();
            if (tv != null) {
                tv.requestFocus();
                tv.postDelayed(getShowSoftKeyboardRunnable(), 300);
            }
        }
    }

    private Runnable getShowSoftKeyboardRunnable() {
        if (mShowSoftKeyboardRunnable == null) {
            mShowSoftKeyboardRunnable = () -> {
                if (!mActivity.isVisible() || mActivity.isFinishing() || mActivity.isDestroyed()) return;
                TerminalView terminalView = mActivity.getTerminalView();
                if (terminalView != null && terminalView.isSelectingText()) return;
                View targetView = mActivity.getActiveSoftInputTargetView();
                if (targetView instanceof TerminalView && !((TerminalView) targetView).isInputEnabled()) {
                    return;
                }
                if (targetView != null) {
                    KeyboardUtils.showSoftKeyboard(mActivity, targetView);
                    mActivity.reapplyFullscreenSystemBarsIfNeeded(true);
                }
            };
        }
        return mShowSoftKeyboardRunnable;
    }



    @Nullable
    public View.OnFocusChangeListener getTerminalViewFocusChangeListener() {
        return mTerminalViewFocusChangeListener;
    }

    public void setTerminalCursorBlinkerState(boolean start) {
        TerminalView activeView = mActivity.getTerminalView();
        for (TerminalView view : mActivity.getAllVisibleTerminalViews()) {
            if (!start || view != activeView) {
                view.setTerminalCursorBlinkerState(false, true);
            }
        }
        if (start && activeView != null) {
            // If set/update the cursor blinking rate is successful, then enable cursor blinker
            if (mActivity.getProperties() != null && activeView.setTerminalCursorBlinkerRate(mActivity.getProperties().getTerminalCursorBlinkRate()))
                activeView.setTerminalCursorBlinkerState(true, true);
            else
                Logger.logError(LOG_TAG,"Failed to start cursor blinker");
        }
    }



    public void shareSessionTranscript() {
        TerminalSession session = mActivity.getCurrentSession();
        if (session == null) return;

        String transcriptText = ShellUtils.getTerminalSessionTranscriptText(session, false, true);
        if (transcriptText == null) return;

        // See https://github.com/termux/termux-app/issues/1166.
        transcriptText = DataUtils.getTruncatedCommandOutput(transcriptText, DataUtils.TRANSACTION_SIZE_LIMIT_IN_BYTES, false, true, false).trim();
        ShareUtils.shareText(mActivity, mActivity.getString(R.string.title_share_transcript),
            transcriptText, mActivity.getString(R.string.title_share_transcript_with));
    }

    public void shareSelectedText() {
        TerminalView terminalView = mActivity.getSelectingTerminalView();
        if (terminalView == null) return;
        String selectedText = terminalView.getStoredSelectedText();
        if (DataUtils.isNullOrEmpty(selectedText)) return;
        ShareUtils.shareText(mActivity, mActivity.getString(R.string.title_share_selected_text),
            selectedText, mActivity.getString(R.string.title_share_selected_text_with));
    }

    public void showUrlSelection() {
        if (mActivity.isFinishing() || mActivity.isDestroyed()) return;
        TerminalSession session = mActivity.getCurrentSession();
        if (session == null) return;

        String text = ShellUtils.getTerminalSessionTranscriptText(session, true, true);

        LinkedHashSet<CharSequence> urlSet = TermuxUrlUtils.extractUrls(text);
        List<String> urls = new ArrayList<>(urlSet.size());
        for (CharSequence cs : urlSet) {
            if (cs != null) urls.add(cs.toString());
        }
        Collections.reverse(urls); // Latest first.

        TerminalUiOverlayBridge bridge = mActivity.getTerminalUiOverlayBridge();
        if (bridge != null) {
            bridge.showUrlSelectionDialog(urls);
        }
    }

    public void reportIssueFromTranscript() {
        if (mActivity.isFinishing() || mActivity.isDestroyed()) return;
        TerminalSession session = mActivity.getCurrentSession();
        if (session == null) return;

        final String transcriptText = ShellUtils.getTerminalSessionTranscriptText(session, false, true);
        if (transcriptText == null) return;

        TerminalUiOverlayBridge bridge = mActivity.getTerminalUiOverlayBridge();
        if (bridge != null) {
            bridge.showReportIssueDialog(includeDebugInfo -> reportIssueFromTranscript(transcriptText, includeDebugInfo));
        }
    }

    private void reportIssueFromTranscript(String transcriptText, boolean addTermuxDebugInfo) {
        Logger.showToast(mActivity, mActivity.getString(R.string.msg_generating_report), true);

        new Thread() {
            @Override
            public void run() {
                StringBuilder reportString = new StringBuilder();

                String title = TermuxConstants.TERMUX_APP_NAME + " Report Issue";

                reportString.append("## Transcript\n");
                reportString.append("\n").append(MarkdownUtils.getMarkdownCodeForString(transcriptText, true));
                reportString.append("\n##\n");

                if (addTermuxDebugInfo) {
                    reportString.append("\n\n").append(TermuxUtils.getAppInfoMarkdownString(mActivity, TermuxUtils.AppInfoMode.TERMUX_AND_PLUGIN_PACKAGES));
                } else {
                    reportString.append("\n\n").append(TermuxUtils.getAppInfoMarkdownString(mActivity, TermuxUtils.AppInfoMode.TERMUX_PACKAGE));
                }

                reportString.append("\n\n").append(AndroidUtils.getDeviceInfoMarkdownString(mActivity, true));

                if (TermuxBootstrap.isAppPackageManagerAPT()) {
                    String termuxAptInfo = TermuxUtils.geAPTInfoMarkdownString(mActivity);
                    if (termuxAptInfo != null)
                        reportString.append("\n\n").append(termuxAptInfo);
                }

                if (addTermuxDebugInfo) {
                    String termuxDebugInfo = TermuxUtils.getTermuxDebugMarkdownString(mActivity);
                    if (termuxDebugInfo != null)
                        reportString.append("\n\n").append(termuxDebugInfo);
                }

                String userActionName = UserAction.REPORT_ISSUE_FROM_TRANSCRIPT.getName();

                ReportInfo reportInfo = new ReportInfo(userActionName,
                    TermuxConstants.TERMUX_APP.TERMUX_ACTIVITY_NAME, title);
                reportInfo.setReportString(reportString.toString());
                reportInfo.setReportStringSuffix("\n\n" + TermuxUtils.getReportIssueMarkdownString(mActivity));
                reportInfo.setReportSaveFileLabelAndPath(userActionName,
                    Environment.getExternalStorageDirectory() + "/" +
                        FileUtils.sanitizeFileName(TermuxConstants.TERMUX_APP_NAME + "-" + userActionName + ".log", true, true));

                if (!mActivity.isFinishing() && !mActivity.isDestroyed()) {
                    ReportActivity.startReportActivity(mActivity, reportInfo);
                }
            }
        }.start();
    }

    public void doPaste() {
        TerminalSession session = mActivity.getCurrentSession();
        if (session == null || !session.isRunning() || session.getEmulator() == null
                || !session.isInputEnabled() || session.isHeadlessMode()) {
            return;
        }

        String text = ShareUtils.getTextStringFromClipboardIfSet(mActivity, true);
        if (text != null) {
            session.getEmulator().paste(text);
        } else {
            TermuxClipboardImageHelper.pasteClipboardImageAsync(mActivity, session.getEmulator());
        }
    }

}
