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
    private static final long IME_ANIMATION_STUCK_TIMEOUT_MS = 1000L;
    private static int mStatusBarHeight;
    private Runnable mPendingMarginRunnable;
    private Runnable mPendingReconcileRunnable;
    @Nullable
    private Boolean mImeVisibleApi30 = null;
    private int mImeBottomInsetPx = 0;
    private boolean mImeAnimationInProgress = false;
    private long mImeAnimationStartUptimeMs = 0L;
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
     * Computes root-view padding (left, top, right, bottom) in true edge-to-edge fullscreen mode:
     * zero padding on all edges for cutouts and system bars, reserving bottom padding only for the
     * active soft keyboard (IME).
     */
    @NonNull
    public static Rect computeFullscreenPadding(int imeBottom) {
        return FullscreenInsetsPolicy.computeFullscreenPadding(imeBottom);
    }

    /**
     * Computes physical display overflow in pixels when an OEM shifts the fullscreen container
     * past {@code displayBottom} (e.g., notch window shift), minus any space already reserved
     * by {@code rootPaddingBottom} so padding and bottom margin are never double-counted.
     */
    public static int computePhysicalDisplayOverflow(int containerBottomOnScreen,
                                                     int displayBottom,
                                                     int rootPaddingBottom) {
        if (displayBottom <= 0 || containerBottomOnScreen <= displayBottom) {
            return 0;
        }
        int safePaddingBottom = Math.max(0, rootPaddingBottom);
        return Math.max(0, (containerBottomOnScreen - displayBottom) - safePaddingBottom);
    }

    /**
     * Computes the portion of {@code rootPaddingBottom} not occupied by the active IME inset.
     * IME bottom padding sits behind the soft keyboard and does not cancel physical window shift
     * overflow (e.g., OEM notch shift pushing content past the bottom of the screen/keyboard).
     */
    public static int computeEffectiveNonImePaddingBottom(int rootPaddingBottom, int imeBottomInsetPx) {
        return Math.max(0, Math.max(0, rootPaddingBottom) - Math.max(0, imeBottomInsetPx));
    }

    /**
     * Computes the target bottom margin in pixels without oscillating between 0 and the hidden overlap.
     */
    public static int computeTargetBottomMargin(int currentMargin,
                                                int windowAvailableBottom,
                                                int bottomSpaceViewBottom,
                                                @Nullable Boolean imeVisibleApi30,
                                                boolean imeAnimationInProgress) {
        return computeTargetBottomMargin(
            currentMargin, windowAvailableBottom, bottomSpaceViewBottom,
            0, 0, 0, imeVisibleApi30, imeAnimationInProgress
        );
    }

    /**
     * Computes the target bottom margin in pixels without oscillating between 0 and the hidden overlap.
     * When {@code imeVisibleApi30} is {@code Boolean.FALSE}, transient IME-dismissal frame lag is
     * ignored, except for physical overflow of {@code containerBottomOnScreen} past {@code displayBottom}
     * (e.g., an OEM display-cutout window shift pushing the lower Extra Keys row off the bottom of the screen).
     */
    public static int computeTargetBottomMargin(int currentMargin,
                                                int windowAvailableBottom,
                                                int bottomSpaceViewBottom,
                                                int containerBottomOnScreen,
                                                int displayBottom,
                                                @Nullable Boolean imeVisibleApi30,
                                                boolean imeAnimationInProgress) {
        return computeTargetBottomMargin(
            currentMargin, windowAvailableBottom, bottomSpaceViewBottom,
            containerBottomOnScreen, displayBottom, 0, imeVisibleApi30, imeAnimationInProgress
        );
    }

    /**
     * Computes the target bottom margin in pixels without oscillating between 0 and the hidden overlap,
     * accounting for {@code rootPaddingBottom} when mitigating physical display overflow so bottom
     * padding (e.g., visible nav bar or bottom cutout) and bottom margin are never double-counted.
     */
    public static int computeTargetBottomMargin(int currentMargin,
                                                int windowAvailableBottom,
                                                int bottomSpaceViewBottom,
                                                int containerBottomOnScreen,
                                                int displayBottom,
                                                int rootPaddingBottom,
                                                @Nullable Boolean imeVisibleApi30,
                                                boolean imeAnimationInProgress) {
        int safeCurrent = Math.max(0, currentMargin);
        int physicalOverflow = computePhysicalDisplayOverflow(containerBottomOnScreen, displayBottom, rootPaddingBottom);
        if (imeAnimationInProgress) {
            return Boolean.FALSE.equals(imeVisibleApi30) ? physicalOverflow : safeCurrent;
        }
        if (Boolean.FALSE.equals(imeVisibleApi30)) {
            return physicalOverflow;
        }
        if (windowAvailableBottom <= 0 || bottomSpaceViewBottom <= 0) {
            return safeCurrent;
        }
        int rawHidden = bottomSpaceViewBottom - windowAvailableBottom;
        return Math.max(physicalOverflow, Math.max(0, safeCurrent + rawHidden));
    }

    /**
     * Updates the API 30+ IME visibility state. When the IME is hidden, any pending IME-induced
     * bottom margin adjustment is cancelled and the margin is reconciled immediately to the
     * baseline physical display overflow (0 on normal devices, or the unpadded notch-shift overflow).
     */
    public void setImeVisible(boolean imeVisible) {
        setImeInsets(imeVisible, imeVisible ? mImeBottomInsetPx : 0);
    }

    /**
     * Updates the IME visibility state and active IME bottom inset in pixels.
     * When the IME is hidden, any pending IME-induced bottom margin adjustment is cancelled and
     * the margin is reconciled immediately to the baseline physical display overflow.
     * When the IME is visible, any uncompensated physical display overflow is still preserved
     * without shrinking a larger adjustment (e.g. Gboard suggestion bar overlap).
     */
    public void setImeInsets(boolean imeVisible, int imeBottomPx) {
        mImeBottomInsetPx = imeVisible ? Math.max(0, imeBottomPx) : 0;
        mImeVisibleApi30 = imeVisible;
        recoverStuckImeAnimationIfTimedOut();
        if (!imeVisible) {
            cancelPendingMarginRunnable();
            cancelPendingReconcileRunnable();
            int baselineMargin = computePhysicalDisplayOverflowMargin();
            ViewGroup.LayoutParams rawParams = getLayoutParams();
            if (rawParams instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) rawParams;
                if (params.bottomMargin != baselineMargin) {
                    applyMarginBottomImmediate(params, baselineMargin);
                }
            }
            marginBottom = baselineMargin;
            lastMarginBottom = baselineMargin > 0 ? baselineMargin : null;
            postReconcileBottomMargin();
        } else if (!mImeAnimationInProgress) {
            int baselineMargin = computePhysicalDisplayOverflowMargin();
            if (baselineMargin > 0) {
                ViewGroup.LayoutParams rawParams = getLayoutParams();
                if (rawParams instanceof ViewGroup.MarginLayoutParams) {
                    ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) rawParams;
                    if (params.bottomMargin < baselineMargin) {
                        applyMarginBottomImmediate(params, baselineMargin);
                        marginBottom = baselineMargin;
                        lastMarginBottom = baselineMargin;
                    }
                }
            }
        }
    }

    /**
     * Clears the cached IME visibility state (used when leaving fullscreen on API < 30).
     */
    public void clearImeVisibleState() {
        mImeVisibleApi30 = null;
        mImeBottomInsetPx = 0;
    }

    /**
     * Returns whether an IME inset animation is currently in progress.
     */
    public boolean isImeAnimationInProgress() {
        return mImeAnimationInProgress;
    }

    /**
     * Updates whether an IME inset animation is currently running. While animating, margin
     * adjustments are suppressed; once finished, one coalesced layout reconciliation is posted.
     */
    public void setImeAnimationInProgress(boolean inProgress) {
        boolean changed = (mImeAnimationInProgress != inProgress);
        mImeAnimationInProgress = inProgress;
        if (inProgress) {
            mImeAnimationStartUptimeMs = SystemClock.uptimeMillis();
            cancelPendingMarginRunnable();
            cancelPendingReconcileRunnable();
        } else {
            mImeAnimationStartUptimeMs = 0L;
            postReconcileBottomMargin();
        }
        if (changed && mActivity != null) {
            mActivity.onFullscreenImeAnimationStateChanged(inProgress);
        }
    }

    /**
     * Clears any transient IME animation tracking and pending margin/reconcile callbacks.
     */
    public void resetTransientImeAnimationState() {
        mActiveImeAnimations.clear();
        mImeAnimationInProgress = false;
        mImeAnimationStartUptimeMs = 0L;
        cancelPendingMarginRunnable();
        cancelPendingReconcileRunnable();
    }

    private void recoverStuckImeAnimationIfTimedOut() {
        if (mImeAnimationInProgress && mImeAnimationStartUptimeMs > 0L
            && (SystemClock.uptimeMillis() - mImeAnimationStartUptimeMs) > IME_ANIMATION_STUCK_TIMEOUT_MS) {
            mActiveImeAnimations.clear();
            mImeAnimationInProgress = false;
            mImeAnimationStartUptimeMs = 0L;
            if (mActivity != null) {
                mActivity.onFullscreenImeAnimationStateChanged(false);
            }
        }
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

    private int computeContainerBottomOnScreen() {
        if (getParent() instanceof View) {
            View parentView = (View) getParent();
            if (parentView.getHeight() > 0) {
                int[] parentLoc = new int[2];
                parentView.getLocationOnScreen(parentLoc);
                return parentLoc[1] + parentView.getHeight();
            }
        }
        return 0;
    }

    private int computeMaxDisplayBottom() {
        if (mActivity == null) return 0;
        try {
            android.graphics.Point displaySize = ViewUtils.getDisplaySize(mActivity, false);
            if (displaySize != null && displaySize.y > 0) {
                return displaySize.y;
            }
        } catch (Throwable ignored) {
            return 0;
        }
        return 0;
    }

    private int computePhysicalDisplayOverflowMargin() {
        if (mActivity == null) return 0;
        if (mActivity.isInMultiWindowMode()) return 0;
        final int nonImePaddingBottom = computeEffectiveNonImePaddingBottom(getPaddingBottom(), mImeBottomInsetPx);
        return computePhysicalDisplayOverflow(
            computeContainerBottomOnScreen(),
            computeMaxDisplayBottom(),
            nonImePaddingBottom
        );
    }

    public void postReconcileBottomMargin() {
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
        postApplyMarginBottom(targetMargin, false);
    }

    private void postApplyMarginBottom(final int targetMargin, final boolean allowWhenImeHidden) {
        cancelPendingMarginRunnable();
        mPendingMarginRunnable = () -> {
            mPendingMarginRunnable = null;
            if (!isAttachedToWindow() || mActivity == null || !mActivity.isVisible()) return;
            if (mActivity.isInMultiWindowMode()) return;
            if (!allowWhenImeHidden && targetMargin > 0 && (Boolean.FALSE.equals(mImeVisibleApi30) || mImeAnimationInProgress)) return;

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

    private void applyBaselineMarginImmediately(ViewGroup.MarginLayoutParams params, int baselineMargin) {
        int safeBaseline = Math.max(0, baselineMargin);
        cancelPendingMarginRunnable();
        if (params.bottomMargin != safeBaseline) {
            applyMarginBottomImmediate(params, safeBaseline);
        }
        marginBottom = safeBaseline;
        lastMarginBottom = safeBaseline > 0 ? safeBaseline : null;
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
        if (mActivity.isInMultiWindowMode()) {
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

        // Recover if an OEM / OS dropped WindowInsetsAnimation.Callback.onEnd().
        recoverStuckImeAnimationIfTimedOut();

        final boolean isFullScreen = mActivity.getProperties() != null && mActivity.getProperties().isUsingFullScreen();
        final Boolean effectiveImeVisible = (isFullScreen && mImeVisibleApi30 == null)
            ? Boolean.FALSE
            : mImeVisibleApi30;

        final int containerBottomOnScreen = computeContainerBottomOnScreen();
        final int maxDisplayBottom = computeMaxDisplayBottom();
        final int nonImePaddingBottom = computeEffectiveNonImePaddingBottom(getPaddingBottom(), mImeBottomInsetPx);
        final int physicalOverflow = computePhysicalDisplayOverflow(
            containerBottomOnScreen, maxDisplayBottom, nonImePaddingBottom
        );

        final int currentMargin = Math.max(0, params.bottomMargin);
        if (mImeAnimationInProgress) {
            if (Boolean.FALSE.equals(effectiveImeVisible)) {
                applyBaselineMarginImmediately(params, physicalOverflow);
            } else {
                cancelPendingMarginRunnable();
            }
            return;
        }

        // Get the position Rects of the bottom space view and the main window holding it
        Rect[] windowAndViewRects = ViewUtils.getWindowAndViewRects(bottomSpaceView, mStatusBarHeight);
        if (windowAndViewRects == null) {
            if (Boolean.FALSE.equals(effectiveImeVisible) || (isFullScreen && effectiveImeVisible == null)) {
                applyBaselineMarginImmediately(params, physicalOverflow);
            }
            return;
        }

        Rect windowAvailableRect = windowAndViewRects[0];
        Rect bottomSpaceViewRect = windowAndViewRects[1];

        if ((windowAvailableRect.bottom <= 0 || bottomSpaceViewRect.bottom <= 0)
            && (Boolean.FALSE.equals(effectiveImeVisible) || (isFullScreen && effectiveImeVisible == null))) {
            applyBaselineMarginImmediately(params, physicalOverflow);
            return;
        }

        int targetMargin = computeTargetBottomMargin(
            currentMargin,
            windowAvailableRect.bottom,
            bottomSpaceViewRect.bottom,
            containerBottomOnScreen,
            maxDisplayBottom,
            nonImePaddingBottom,
            effectiveImeVisible,
            mImeAnimationInProgress
        );
        int maxReasonableMargin = Math.max(0, windowAvailableRect.height() - 1);
        if (targetMargin > maxReasonableMargin) {
            targetMargin = maxReasonableMargin;
        }

        if (root_view_logging_enabled) {
            Logger.logVerbose(LOG_TAG, "windowAvailableRect " + ViewUtils.toRectString(windowAvailableRect) + ", bottomSpaceViewRect " + ViewUtils.toRectString(bottomSpaceViewRect));
            Logger.logVerbose(LOG_TAG, "currentMargin " + currentMargin + ", targetMargin " + targetMargin + ", maxDisplayBottom " + maxDisplayBottom);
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
            boolean allowWhenImeHidden = Boolean.FALSE.equals(effectiveImeVisible);
            postApplyMarginBottom(targetMargin, allowWhenImeHidden);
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
