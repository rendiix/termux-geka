package com.termux.app.terminal;

import android.content.Context;
import android.graphics.Rect;
import android.inputmethodservice.InputMethodService;
import android.os.Build;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.view.WindowInsetsAnimation;
import android.view.inputmethod.EditorInfo;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.core.view.WindowInsetsCompat;

import com.termux.app.TermuxActivity;
import com.termux.shared.logger.Logger;
import com.termux.shared.view.ViewUtils;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;


/**
 * The {@link TermuxActivity} relies on {@link android.view.WindowManager.LayoutParams#SOFT_INPUT_ADJUST_RESIZE)}
 * set by {@link TermuxTerminalViewClient#setSoftKeyboardState(boolean, boolean)} to automatically
 * resize the view and push the terminal up when soft keyboard is opened. However, this does not
 * always work properly. When `enforce-char-based-input=true` is set in `termux.properties`
 * and {@link com.termux.view.TerminalView#onCreateInputConnection(EditorInfo)} sets the inputType
 * to `InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS`
 * instead of the default `InputType.TYPE_NULL` for termux, some keyboards may still show suggestions.
 * Gboard does too, but only when text is copied and clipboard suggestions **and** number keys row
 * toggles are enabled in its settings. When number keys row toggle is not enabled, Gboard will still
 * show the row but will switch it with suggestions if needed. If its enabled, then number keys row
 * is always shown and suggestions are shown in an additional row on top of it. This additional row is likely
 * part of the candidates view returned by the keyboard app in {@link InputMethodService#onCreateCandidatesView()}.
 *
 * With the above configuration, the additional clipboard suggestions row partially covers the
 * extra keys/terminal. Reopening the keyboard/activity does not fix the issue. This is either a bug
 * in the Android OS where it does not consider the candidate's view height in its calculation to push
 * up the view or because Gboard does not include the candidate's view height in the height reported
 * to android that should be used, hence causing an overlap.
 *
 * Gboard logs the following entry to `logcat` when its opened with or without the suggestions bar showing:
 * I/KeyboardViewUtil: KeyboardViewUtil.calculateMaxKeyboardBodyHeight():62 leave 500 height for app when screen height:2392, header height:176 and isFullscreenMode:false, so the max keyboard body height is:1716
 * where `keyboard_height = screen_height - height_for_app - header_height` (62 is a hardcoded value in Gboard source code and may be a version number)
 * So this may in fact be due to Gboard but https://stackoverflow.com/questions/57567272 suggests
 * otherwise. Another similar report https://stackoverflow.com/questions/66761661.
 * Also check https://github.com/termux/termux-app/issues/1539.
 *
 * This overlap may happen even without `enforce-char-based-input=true` for keyboards with extended layouts
 * like number row, etc.
 *
 * To fix these issues, `activity_termux.xml` has the constant 1sp transparent
 * `activity_termux_bottom_space_view` View at the bottom. This will appear as a line matching the
 * activity theme. When {@link TermuxActivity} {@link ViewTreeObserver.OnGlobalLayoutListener} is
 * called when any of the sub view layouts change,  like keyboard opening/closing keyboard,
 * extra keys/input view switched, etc, we check if the bottom space view is visible or not.
 * If its not, then we add a margin to the bottom of the root view, so that the keyboard does not
 * overlap the extra keys/terminal, since the margin will push up the view. By default the margin
 * added is equal to the height of the hidden part of extra keys/terminal. For Gboard's case, the
 * hidden part equals the `header_height`. The updates to margins may cause a jitter in some cases
 * when the view is redrawn if the margin is incorrect, but logic has been implemented to avoid that.
 */
public class TermuxActivityRootView extends LinearLayout implements ViewTreeObserver.OnGlobalLayoutListener {

    public TermuxActivity mActivity;
    public Integer marginBottom;
    public Integer lastMarginBottom;
    public long lastMarginBottomTime;
    public long lastMarginBottomExtraTime;

    /** Log root view events. */
    private boolean ROOT_VIEW_LOGGING_ENABLED = false;

    private static final String LOG_TAG = "TermuxActivityRootView";

    private static final long MIN_MARGIN_UPDATE_INTERVAL_MS = 40L;
    private static int mStatusBarHeight;
    private Runnable mPendingMarginRunnable;
    private Runnable mPendingReconcileRunnable;
    @Nullable
    private Boolean mImeVisibleApi30 = null;
    private boolean mImeAnimationInProgress = false;
    private final Set<Object> mActiveImeAnimations = Collections.newSetFromMap(new IdentityHashMap<>());

    public TermuxActivityRootView(Context context) {
        super(context);
    }

    public TermuxActivityRootView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
    }

    public TermuxActivityRootView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public void setActivity(TermuxActivity activity) {
        mActivity = activity;
    }

    public static void setStatusBarHeight(int statusBarHeight) {
        mStatusBarHeight = statusBarHeight;
    }

    /**
     * Sets whether root view logging is enabled or not.
     *
     * @param value The boolean value that defines the state.
     */
    public void setIsRootViewLoggingEnabled(boolean value) {
        ROOT_VIEW_LOGGING_ENABLED = value;
    }

    /**
     * Computes the target bottom margin in pixels without oscillating between 0 and the hidden overlap.
     */
    public static int computeTargetBottomMargin(int currentMargin,
                                                int windowAvailableBottom,
                                                int bottomSpaceViewBottom,
                                                @Nullable Boolean imeVisibleApi30,
                                                boolean imeAnimationInProgress) {
        int safeCurrent = Math.max(0, currentMargin);
        if (Boolean.FALSE.equals(imeVisibleApi30)) {
            return 0;
        }
        if (imeAnimationInProgress) {
            return safeCurrent;
        }
        if (windowAvailableBottom <= 0 || bottomSpaceViewBottom <= 0) {
            return safeCurrent;
        }
        int rawHidden = bottomSpaceViewBottom - windowAvailableBottom;
        return Math.max(0, safeCurrent + rawHidden);
    }

    /**
     * Updates the API 30+ IME visibility state. When the IME is hidden, any pending non-zero
     * bottom margin adjustment is cancelled and any existing bottom margin is cleared immediately.
     */
    public void setImeVisible(boolean imeVisible) {
        mImeVisibleApi30 = imeVisible;
        if (!imeVisible) {
            cancelPendingMarginRunnable();
            cancelPendingReconcileRunnable();
            ViewGroup.LayoutParams rawParams = getLayoutParams();
            if (rawParams instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) rawParams;
                if (params.bottomMargin != 0) {
                    applyMarginBottomImmediate(params, 0);
                }
            }
            marginBottom = 0;
            lastMarginBottom = null;
        }
    }

    /**
     * Updates whether an IME inset animation is currently running. While animating, margin
     * adjustments are suppressed; once finished, one coalesced layout reconciliation is posted.
     */
    public void setImeAnimationInProgress(boolean inProgress) {
        mImeAnimationInProgress = inProgress;
        if (inProgress) {
            cancelPendingMarginRunnable();
            cancelPendingReconcileRunnable();
        } else {
            postReconcileBottomMargin();
        }
    }

    /**
     * Clears any transient IME animation tracking and pending margin/reconcile callbacks.
     */
    public void resetTransientImeAnimationState() {
        mActiveImeAnimations.clear();
        mImeAnimationInProgress = false;
        cancelPendingMarginRunnable();
        cancelPendingReconcileRunnable();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Api30ImeAnimationHelper.attach(this);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Api30ImeAnimationHelper.detach(this);
        }
        resetTransientImeAnimationState();
        super.onDetachedFromWindow();
    }

    private void cancelPendingMarginRunnable() {
        if (mPendingMarginRunnable != null) {
            removeCallbacks(mPendingMarginRunnable);
            mPendingMarginRunnable = null;
        }
    }

    private void cancelPendingReconcileRunnable() {
        if (mPendingReconcileRunnable != null) {
            removeCallbacks(mPendingReconcileRunnable);
            mPendingReconcileRunnable = null;
        }
    }

    private void postReconcileBottomMargin() {
        cancelPendingReconcileRunnable();
        mPendingReconcileRunnable = () -> {
            mPendingReconcileRunnable = null;
            if (!isAttachedToWindow() || mActivity == null || !mActivity.isVisible()) return;
            onGlobalLayout();
        };
        post(mPendingReconcileRunnable);
    }

    private void applyMarginBottomImmediate(ViewGroup.MarginLayoutParams params, int targetMargin) {
        if (params.bottomMargin != targetMargin) {
            if (ROOT_VIEW_LOGGING_ENABLED)
                Logger.logVerbose(LOG_TAG, "applyMarginBottomImmediate: Setting bottom margin to " + targetMargin);
            params.setMargins(0, 0, 0, targetMargin);
            setLayoutParams(params);
        }
    }

    private void postApplyMarginBottom(final int targetMargin) {
        cancelPendingMarginRunnable();
        mPendingMarginRunnable = () -> {
            mPendingMarginRunnable = null;
            if (!isAttachedToWindow() || mActivity == null || !mActivity.isVisible()) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && mActivity.isInMultiWindowMode()) return;
            if (mActivity.getProperties() != null && mActivity.getProperties().isUsingFullScreen()) return;
            if (targetMargin > 0 && (Boolean.FALSE.equals(mImeVisibleApi30) || mImeAnimationInProgress)) return;

            ViewGroup.LayoutParams rawParams = getLayoutParams();
            if (rawParams instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) rawParams;
                if (params.bottomMargin != targetMargin) {
                    if (ROOT_VIEW_LOGGING_ENABLED)
                        Logger.logVerbose(LOG_TAG, "postApplyMarginBottom: Setting bottom margin to " + targetMargin);
                    params.setMargins(0, 0, 0, targetMargin);
                    setLayoutParams(params);
                }
                marginBottom = targetMargin;
                lastMarginBottom = (targetMargin > 0) ? targetMargin : null;
            }
        };
        post(mPendingMarginRunnable);
    }

    @Override
    public void onGlobalLayout() {
        if (mActivity == null || !mActivity.isVisible()) return;

        View bottomSpaceView = mActivity.getTermuxActivityBottomSpaceView();
        if (bottomSpaceView == null) return;

        boolean root_view_logging_enabled = ROOT_VIEW_LOGGING_ENABLED;

        if (root_view_logging_enabled)
            Logger.logVerbose(LOG_TAG, ":\nonGlobalLayout:");

        ViewGroup.LayoutParams rawParams = getLayoutParams();
        if (!(rawParams instanceof ViewGroup.MarginLayoutParams)) return;
        ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) rawParams;

        // Skip in multi/floating window mode as the soft keyboard is detached from
        // the app window and wrong calculations may cause flicker.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
            mActivity.isInMultiWindowMode()) {
            cancelPendingMarginRunnable();
            if (params.bottomMargin != 0) {
                if (root_view_logging_enabled)
                    Logger.logVerbose(LOG_TAG, "Resetting bottom margin in multi-window mode");
                applyMarginBottomImmediate(params, 0);
            }
            marginBottom = null;
            lastMarginBottom = null;
            return;
        }

        // Fullscreen mode handles IME insets directly via WindowInsetsCompat.Type.ime()
        // without bottomMargin adjustments, preventing layout oscillation/flashing.
        if (mActivity.getProperties() != null && mActivity.getProperties().isUsingFullScreen()) {
            cancelPendingMarginRunnable();
            if (params.bottomMargin != 0) {
                applyMarginBottomImmediate(params, 0);
            }
            marginBottom = null;
            lastMarginBottom = null;
            return;
        }

        final int currentMargin = Math.max(0, params.bottomMargin);
        if (Boolean.FALSE.equals(mImeVisibleApi30)) {
            cancelPendingMarginRunnable();
            if (currentMargin != 0) {
                applyMarginBottomImmediate(params, 0);
            }
            marginBottom = 0;
            lastMarginBottom = null;
            return;
        }
        if (mImeAnimationInProgress) {
            cancelPendingMarginRunnable();
            return;
        }

        // Get the position Rects of the bottom space view and the main window holding it
        Rect[] windowAndViewRects = ViewUtils.getWindowAndViewRects(bottomSpaceView, mStatusBarHeight);
        if (windowAndViewRects == null)
            return;

        Rect windowAvailableRect = windowAndViewRects[0];
        Rect bottomSpaceViewRect = windowAndViewRects[1];

        int targetMargin = computeTargetBottomMargin(
            currentMargin,
            windowAvailableRect.bottom,
            bottomSpaceViewRect.bottom,
            mImeVisibleApi30,
            mImeAnimationInProgress
        );
        int maxReasonableMargin = Math.max(0, windowAvailableRect.height() - 1);
        if (targetMargin > maxReasonableMargin) {
            targetMargin = maxReasonableMargin;
        }

        if (root_view_logging_enabled) {
            Logger.logVerbose(LOG_TAG, "windowAvailableRect " + ViewUtils.toRectString(windowAvailableRect) + ", bottomSpaceViewRect " + ViewUtils.toRectString(bottomSpaceViewRect));
            Logger.logVerbose(LOG_TAG, "currentMargin " + currentMargin + ", targetMargin " + targetMargin);
        }

        if (targetMargin == currentMargin) {
            cancelPendingMarginRunnable();
            marginBottom = currentMargin;
            lastMarginBottom = currentMargin > 0 ? currentMargin : null;
            return;
        }

        if (targetMargin == 0) {
            cancelPendingMarginRunnable();
            applyMarginBottomImmediate(params, 0);
            lastMarginBottomTime = SystemClock.uptimeMillis();
            marginBottom = 0;
            lastMarginBottom = null;
        } else {
            lastMarginBottomTime = SystemClock.uptimeMillis();
            marginBottom = targetMargin;
            lastMarginBottom = targetMargin;
            postApplyMarginBottom(targetMargin);
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private static final class Api30ImeAnimationHelper {
        static void attach(TermuxActivityRootView rootView) {
            rootView.setWindowInsetsAnimationCallback(
                new WindowInsetsAnimation.Callback(WindowInsetsAnimation.Callback.DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
                    @Override
                    public void onPrepare(@NonNull WindowInsetsAnimation animation) {
                        if ((animation.getTypeMask() & WindowInsets.Type.ime()) != 0) {
                            rootView.mActiveImeAnimations.add(animation);
                            rootView.setImeAnimationInProgress(true);
                        }
                    }

                    @NonNull
                    @Override
                    public WindowInsets onProgress(@NonNull WindowInsets insets,
                                                   @NonNull List<WindowInsetsAnimation> runningAnimations) {
                        return insets;
                    }

                    @Override
                    public void onEnd(@NonNull WindowInsetsAnimation animation) {
                        if ((animation.getTypeMask() & WindowInsets.Type.ime()) != 0) {
                            rootView.mActiveImeAnimations.remove(animation);
                            if (rootView.mActiveImeAnimations.isEmpty()) {
                                rootView.setImeAnimationInProgress(false);
                            }
                        }
                    }
                }
            );
        }

        static void detach(TermuxActivityRootView rootView) {
            rootView.setWindowInsetsAnimationCallback(null);
        }
    }

    public static class WindowInsetsListener implements View.OnApplyWindowInsetsListener {
        @Override
        public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
            setStatusBarHeight(WindowInsetsCompat.toWindowInsetsCompat(insets).getInsets(WindowInsetsCompat.Type.statusBars()).top);
            // Let view window handle insets however it wants
            return v.onApplyWindowInsets(insets);
        }
    }

}
