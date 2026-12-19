package com.termux.view;

import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputType;
import android.text.Selection;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.view.ActionMode;
import android.view.Display;
import android.view.HapticFeedbackConstants;
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewTreeObserver;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityManager;
import android.view.autofill.AutofillManager;
import android.view.autofill.AutofillValue;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.widget.EdgeEffect;
import android.widget.OverScroller;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import com.termux.terminal.KeyHandler;
import com.termux.terminal.TerminalEmulator;
import com.termux.terminal.TerminalOutput;
import com.termux.terminal.TerminalSession;
import com.termux.view.textselection.TextSelectionCursorController;

/** View displaying and interacting with a {@link TerminalSession}. */
public final class TerminalView extends View {

    /** Log terminal view key and IME events. */
    static boolean TERMINAL_VIEW_KEY_LOGGING_ENABLED = false;

    /** The currently displayed terminal session, whose emulator is {@link #mEmulator}. */
    public TerminalSession mTermSession;
    /** Our terminal emulator whose session is {@link #mTermSession}. */
    public TerminalEmulator mEmulator;

    public TerminalRenderer mRenderer;

    public TerminalViewClient mClient;

    private TextSelectionCursorController mTextSelectionCursorController;

    private Handler mTerminalCursorBlinkerHandler;
    private TerminalCursorBlinkerRunnable mTerminalCursorBlinkerRunnable;
    private int mTerminalCursorBlinkerRate;
    private volatile boolean mCursorBlinkerRunning = false;
    public static final int TERMINAL_CURSOR_BLINK_RATE_MIN = 100;
    public static final int TERMINAL_CURSOR_BLINK_RATE_MAX = 2000;

    /** The top row of text to display. Ranges from -activeTranscriptRows to 0. */
    int mTopRow;
    int[] mDefaultSelectors = new int[]{-1,-1,-1,-1};

    float mScaleFactor = 1.f;
    final GestureAndScaleRecognizer mGestureRecognizer;

    /** Keep track of where mouse touch event started which we report as mouse scroll. */
    private int mMouseScrollStartX = -1, mMouseScrollStartY = -1;
    /** Keep track of the time when a touch event leading to sending mouse scroll events started. */
    private long mMouseStartDownTime = -1;
    private final int[] mTouchColRowScratch = new int[2];

    final OverScroller mScroller;
    final TerminalFlingRunnable mFlingRunnable = new TerminalFlingRunnable(this);
    private final Paint mProgressBarPaint = new Paint();
    private float mLineSpacingMultiplier = 1.0f;
    private boolean mFontLigaturesEnabled = true;
    private int mBackgroundAlpha = 255;

    /** What was left in from scrolling movement. */
    float mScrollRemainder;
    float mTwoFingerScrollRemainder = 0f;

    private TerminalInputConnection mActiveInputConnection;
    boolean mInputEnabled = true;
    private boolean mIgnoreFloatingToolbarTouchUntilUp = false;
    private boolean mFloatingToolbarHidden = false;
    private float mSelectionTouchDownRawX = 0f;
    private float mSelectionTouchDownRawY = 0f;

    /** If non-zero, this is the last unicode code point received if that was a combining character. */
    int mCombiningAccent;

    /**
     * The current AutoFill type returned for {@link View#getAutofillType()} by {@link #getAutofillType()}.
     *
     * The default is {@link #AUTOFILL_TYPE_NONE} so that AutoFill UI, like toolbar above keyboard
     * is not shown automatically, like on Activity starts/View create. This value should be updated
     * to required value, like {@link #AUTOFILL_TYPE_TEXT} before calling
     * {@link AutofillManager#requestAutofill(View)} so that AutoFill UI shows. The updated value
     * set will automatically be restored to {@link #AUTOFILL_TYPE_NONE} in
     * {@link #autofill(AutofillValue)} so that AutoFill UI isn't shown anymore by calling
     * {@link #resetAutoFill()}.
     */
    @RequiresApi(api = Build.VERSION_CODES.O)
    private int mAutoFillType = AUTOFILL_TYPE_NONE;

    /**
     * The current AutoFill type returned for {@link View#getImportantForAutofill()} by
     * {@link #getImportantForAutofill()}.
     *
     * The default is {@link #IMPORTANT_FOR_AUTOFILL_NO} so that view is not considered important
     * for AutoFill. This value should be updated to required value, like
     * {@link #IMPORTANT_FOR_AUTOFILL_YES} before calling {@link AutofillManager#requestAutofill(View)}
     * so that Android and apps consider the view as important for AutoFill to process the request.
     * The updated value set will automatically be restored to {@link #IMPORTANT_FOR_AUTOFILL_NO} in
     * {@link #autofill(AutofillValue)} by calling {@link #resetAutoFill()}.
     */
    @RequiresApi(api = Build.VERSION_CODES.O)
    private int mAutoFillImportance = IMPORTANT_FOR_AUTOFILL_NO;

    /**
     * The current AutoFill hints returned for {@link View#getAutofillHints()} ()} by {@link #getAutofillHints()} ()}.
     *
     * The default is an empty `string[]`. This value should be updated to required value. The
     * updated value set will automatically be restored an empty `string[]` in
     * {@link #autofill(AutofillValue)} by calling {@link #resetAutoFill()}.
     */
    private String[] mAutoFillHints = new String[0];

    private final boolean mAccessibilityEnabled;
    private long mLastAccessibilityUpdateTime = 0;
    private boolean mSuppressMousePrimaryUntilUp = false;

    /** The {@link KeyEvent} is generated from a virtual keyboard, like manually with the {@link KeyEvent#KeyEvent(int, int)} constructor. */
    public final static int KEY_EVENT_SOURCE_VIRTUAL_KEYBOARD = KeyCharacterMap.VIRTUAL_KEYBOARD; // -1

    /** The {@link KeyEvent} is generated from a non-physical device, like if 0 value is returned by {@link KeyEvent#getDeviceId()}. */
    public final static int KEY_EVENT_SOURCE_SOFT_KEYBOARD = 0;

    static final String LOG_TAG = "TerminalView";

    private static final long RAPID_TEXT_BLINK_INTERVAL_MS = 180L;
    private static final long SLOW_TEXT_BLINK_INTERVAL_MS = 540L;
    static final long CURSOR_BLINK_IDLE_TIMEOUT_MS = 30_000L;
    private boolean mTextBlinkerScheduled = false;
    private boolean mTextBlinkerActive = false;
    private long mScheduledBlinkIntervalMs = 0L;
    private int mTextBlinkTick = 0;
    private boolean mCursorBlinkCallbackPending = false;
    private final Runnable mTextBlinkRunnable = new Runnable() {
        @Override
        public void run() {
            mTextBlinkerScheduled = false;
            mScheduledBlinkIntervalMs = 0L;
            if (mRenderer == null || mPowerSaveMode || !isAttachedToWindow() || !hasWindowFocus()
                    || !isShown() || getWindowVisibility() != View.VISIBLE
                    || shouldPauseCursorBlinkForIdle(mLastCursorActivityUptimeMs, SystemClock.uptimeMillis(), CURSOR_BLINK_IDLE_TIMEOUT_MS)) {
                stopTextBlinker();
                return;
            }
            if (mRenderer.hasVisibleBlinkCells()) {
                mTextBlinkerActive = true;
                if (mRenderer.hasVisibleRapidBlinkCells()) {
                    mTextBlinkTick++;
                    mRenderer.toggleRapidTextBlinkVisible();
                    if (mRenderer.hasVisibleSlowBlinkCells()) {
                        if ((mTextBlinkTick % 3) == 0) {
                            mRenderer.toggleSlowTextBlinkVisible();
                        }
                    } else {
                        mRenderer.setSlowTextBlinkVisible(true);
                    }
                } else {
                    mRenderer.setRapidTextBlinkVisible(true);
                    mRenderer.toggleSlowTextBlinkVisible();
                }
            } else {
                stopTextBlinker();
                return;
            }
            invalidate();
            updateTextBlinkerSchedule();
        }
    };
    private static final long RESIZE_DEBOUNCE_MS = 50L;
    private long mDisplayFrameIntervalMs = 16L;
    private boolean mDisplayRefreshSynced = false;
    private DisplayManager mDisplayManager;
    private DisplayManager.DisplayListener mDisplayListener;
    private Handler mMainHandler;
    private PowerManager mPowerManager;
    private BroadcastReceiver mPowerSaveReceiver;
    private Object mThermalStatusListener;
    private boolean mPowerSaveMode = false;
    private volatile int mThermalStatus = 0;
    private float mLastRequestedFrameRateCategory = Float.NaN;
    private long mLastCursorActivityUptimeMs = 0L;
    private boolean mCursorBlinkPausedForIdle = false;
    private final Runnable mDeferredResizeRunnable = this::updateSize;
    private int mPendingTextSize = -1;
    private boolean mScaleFrameScheduled = false;
    boolean mHasDeferredPtyResize = false;
    private long mLastScaleApplyTimeMs = 0L;
    int mTopRowAtTouchDown = 0;
    long mTouchDownUptimeMs = 0L;
    private final Runnable mApplyPendingTextSizeRunnable = this::applyPendingTextSizeNow;

    static final int SCROLL_AXIS_NONE = 0;
    static final int SCROLL_AXIS_VERTICAL = 1;
    static final int SCROLL_AXIS_HORIZONTAL = 2;

    public static final int TOUCH_MOUSE_ACTION_SHELL_GESTURE = -1;
    public static final int TOUCH_MOUSE_ACTION_NONE = -2;

    public static final int TUI_SCROLL_MODE_AUTO = 0;
    public static final int TUI_SCROLL_MODE_ARROWS = 1;
    public static final int TUI_SCROLL_MODE_PAGE = 2;
    public static final int TUI_SCROLL_MODE_HISTORY = 3;

    final int mTouchSlop;
    private boolean mInstantTapMode = false;
    boolean mGestureHapticEnabled = true;
    boolean mTouchMouseSimulationEnabled = true;
    int mTouchMouseSingleTapButton = TerminalEmulator.MOUSE_LEFT_BUTTON;
    int mTouchMouseTwoFingerTapButton = TerminalEmulator.MOUSE_RIGHT_BUTTON;
    boolean mTouchMouseTwoFingerPrimaryAnchor = true;
    int mTuiScrollMode = TUI_SCROLL_MODE_AUTO;
    int mTuiTwoFingerScrollMode = TUI_SCROLL_MODE_AUTO;
    float mTuiScrollSpeedMultiplier = 1.0f;
    private boolean mInvertTuiScroll = false;
    boolean mDownAbortedFling = false;
    boolean mDownDismissedLinkPill = false;
    int mScrollAxisLock = SCROLL_AXIS_NONE;
    float mScrollAccumX = 0f;
    float mScrollAccumY = 0f;
    int mLastZoomHapticTextSize = -1;
    final EdgeEffect mTopEdgeEffect;
    final EdgeEffect mBottomEdgeEffect;
    boolean mHitTopBoundaryInGesture = false;
    boolean mHitBottomBoundaryInGesture = false;
    boolean mTwoFingerScrollHapticFired = false;
    private long mLastScrollHapticUptimeMs = 0L;
    private static final long SCROLL_HAPTIC_THROTTLE_MS = 120L;

    private boolean mDraggingScrollbar = false;
    private boolean mDraggingAltEdgeScroll = false;
    private boolean mScrollbarPending = false;
    private boolean mScrollbarPendingAlt = false;
    private float mScrollbarDownX = 0f;
    private float mScrollbarDownY = 0f;
    private float mAltEdgeLastY = 0f;
    private float mAltEdgeScrollRemainder = 0f;
    private float mAltEdgeThumbY = 0f;
    private final float mScrollbarTouchWidthPx;
    private final float mScrollbarThumbWidthPx;
    private final float mScrollbarMarginPx;
    private final Paint mScrollbarPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF mScrollbarRect = new RectF();
    private static final float SCROLLBAR_BASE_ALPHA = 0.65f;
    private static final long SCROLLBAR_FADE_DURATION_MS = 250L;
    private float mScrollbarAlpha = 0f;
    private long mScrollbarFadeStartUptimeMs = 0L;
    private long mLastScrollbarAwakenUptimeMs = 0L;
    private final Runnable mScrollbarFadeStepRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isAttachedToWindow() || !isShown()) {
                mScrollbarAlpha = 0f;
                return;
            }
            if (mDraggingScrollbar || mDraggingAltEdgeScroll) {
                mScrollbarAlpha = SCROLLBAR_BASE_ALPHA;
                return;
            }
            long elapsed = SystemClock.uptimeMillis() - mScrollbarFadeStartUptimeMs;
            float t = Math.min(1f, Math.max(0f, elapsed / (float) SCROLLBAR_FADE_DURATION_MS));
            float eased = 1f - (1f - t) * (1f - t);
            mScrollbarAlpha = SCROLLBAR_BASE_ALPHA * (1f - eased);
            invalidate();
            if (t < 1f) {
                postOnAnimation(this);
            } else {
                mScrollbarAlpha = 0f;
                updateRequestedFrameRateHint();
            }
        }
    };
    private final Runnable mScrollbarFadeRunnable = () -> {
        if (!mDraggingScrollbar && !mDraggingAltEdgeScroll && mScrollbarAlpha > 0f) {
            mScrollbarFadeStartUptimeMs = SystemClock.uptimeMillis();
            removeCallbacks(mScrollbarFadeStepRunnable);
            postOnAnimation(mScrollbarFadeStepRunnable);
        }
    };

    private static final long LINK_RIPPLE_EXPAND_MS = 220L;
    private static final long LINK_RIPPLE_FADE_MS = 180L;
    private static final long LINK_DISMISS_FADE_MS = 140L;
    private final Paint mLinkHighlightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mLinkGlowUnderlinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF mLinkHighlightRect = new RectF();
    private boolean mLinkAnimActive = false;
    private boolean mLinkAnimHold = false;
    private boolean mLinkAnimFadingOut = false;
    private boolean mLinkAnimIsUrl = true;
    private int mLinkAnimStartCol = 0;
    private int mLinkAnimStartRow = 0;
    private int mLinkAnimEndCol = 0;
    private int mLinkAnimEndRow = 0;
    private float mLinkAnimTapX = 0f;
    private long mLinkAnimStartUptimeMs = 0L;
    private long mLinkAnimFadeStartUptimeMs = 0L;
    private float mLinkAnimProgress = 0f;
    private float mLinkAnimAlpha = 0f;
    private final Runnable mLinkHighlightAnimRunnable = new Runnable() {
        @Override
        public void run() {
            if (!mLinkAnimActive) return;
            if (!isAttachedToWindow() || !isShown()) {
                stopLinkClickHighlightImmediately();
                return;
            }
            long now = SystemClock.uptimeMillis();
            if (!mLinkAnimFadingOut) {
                float t = Math.min(1f, Math.max(0f, (now - mLinkAnimStartUptimeMs) / (float) LINK_RIPPLE_EXPAND_MS));
                float inv = 1f - t;
                mLinkAnimProgress = 1f - inv * inv * inv;
                mLinkAnimAlpha = (t < 0.45f)
                    ? (0.34f * (t / 0.45f))
                    : (0.34f - 0.16f * ((t - 0.45f) / 0.55f));
                invalidate();
                if (t < 1f) {
                    postOnAnimation(this);
                } else {
                    mLinkAnimProgress = 1f;
                    if (mLinkAnimHold) {
                        mLinkAnimAlpha = 0.18f;
                        updateRequestedFrameRateHint();
                    } else {
                        mLinkAnimFadingOut = true;
                        mLinkAnimFadeStartUptimeMs = now;
                        postOnAnimation(this);
                    }
                }
            } else {
                long dur = mLinkAnimHold ? LINK_DISMISS_FADE_MS : LINK_RIPPLE_FADE_MS;
                float t = Math.min(1f, Math.max(0f, (now - mLinkAnimFadeStartUptimeMs) / (float) dur));
                mLinkAnimAlpha = 0.18f * (1f - t * t);
                if (t < 1f) {
                    invalidate();
                    postOnAnimation(this);
                } else {
                    mLinkAnimActive = false;
                    mLinkAnimFadingOut = false;
                    mLinkAnimAlpha = 0f;
                    updateRequestedFrameRateHint();
                    invalidate();
                }
            }
        }
    };

    public int mTerminalPaddingLeft = 0;
    public int mTerminalPaddingTop = 0;
    public int mTerminalPaddingRight = 0;
    public int mTerminalPaddingBottom = 0;

    public TerminalView(Context context, AttributeSet attributes) { // NO_UCD (unused code)
        super(context, attributes);
        mTopEdgeEffect = new EdgeEffect(context);
        mBottomEdgeEffect = new EdgeEffect(context);
        mTouchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        float density = context.getResources().getDisplayMetrics().density;
        mScrollbarTouchWidthPx = 22f * density;
        mScrollbarThumbWidthPx = 5f * density;
        mScrollbarMarginPx = 3f * density;

        mGestureRecognizer = new GestureAndScaleRecognizer(context, new TerminalViewGestureListener(this));
        mScroller = new OverScroller(context);
        mScroller.setFriction(0.02f);
        AccessibilityManager am = (AccessibilityManager) context.getSystemService(Context.ACCESSIBILITY_SERVICE);
        mAccessibilityEnabled = am != null && am.isTouchExplorationEnabled();
    }



    /**
     * @param client The {@link TerminalViewClient} interface implementation to allow
     *                           for communication between {@link TerminalView} and its client.
     */
    public void setTerminalViewClient(TerminalViewClient client) {
        this.mClient = client;
    }

    public void configureGestures(boolean instantTap,
                                  boolean doubleTapEnabled,
                                  boolean tripleTapEnabled,
                                  boolean pinchZoomEnabled,
                                  boolean twoFingerScrollEnabled,
                                  boolean twoFingerTapEnabled,
                                  boolean hapticFeedbackEnabled) {
        mInstantTapMode = instantTap;
        mGestureHapticEnabled = hapticFeedbackEnabled;
        mGestureRecognizer.setDoubleTapEnabled(doubleTapEnabled);
        mGestureRecognizer.setTripleTapEnabled(tripleTapEnabled);
        mGestureRecognizer.setPinchZoomEnabled(pinchZoomEnabled);
        mGestureRecognizer.setTwoFingerScrollEnabled(twoFingerScrollEnabled);
        mGestureRecognizer.setTwoFingerTapEnabled(twoFingerTapEnabled);
        updateEffectiveTapDelay();
    }

    public void configureTouchMouseSimulation(boolean enabled,
                                            int singleTapAction,
                                            int twoFingerTapAction,
                                            boolean usePrimaryFingerAnchor) {
        mTouchMouseSimulationEnabled = enabled;
        mTouchMouseSingleTapButton = singleTapAction;
        mTouchMouseTwoFingerTapButton = twoFingerTapAction;
        mTouchMouseTwoFingerPrimaryAnchor = usePrimaryFingerAnchor;
        updateEffectiveTapDelay();
    }

    public void configureTuiScroll(int tuiScrollMode,
                                   int tuiTwoFingerScrollMode,
                                   float speedMultiplier,
                                   boolean invertDirection) {
        mTuiScrollMode = (tuiScrollMode >= TUI_SCROLL_MODE_AUTO && tuiScrollMode <= TUI_SCROLL_MODE_HISTORY)
            ? tuiScrollMode
            : TUI_SCROLL_MODE_AUTO;
        mTuiTwoFingerScrollMode = (tuiTwoFingerScrollMode >= TUI_SCROLL_MODE_AUTO && tuiTwoFingerScrollMode <= TUI_SCROLL_MODE_HISTORY)
            ? tuiTwoFingerScrollMode
            : TUI_SCROLL_MODE_AUTO;
        mTuiScrollSpeedMultiplier = Float.isFinite(speedMultiplier)
            ? Math.max(0.25f, Math.min(3.0f, speedMultiplier))
            : 1.0f;
        mInvertTuiScroll = invertDirection;
    }

    boolean isTuiScrollTarget() {
        return mEmulator != null
            && (mEmulator.isAlternateBufferActive()
                || (mEmulator.isMouseTrackingActive() && mTouchMouseSimulationEnabled));
    }

    private void updateEffectiveTapDelay() {
        boolean mouseActive = mEmulator != null && mEmulator.isMouseTrackingActive();
        boolean fastMouseTap = mouseActive
            && mTouchMouseSimulationEnabled
            && mTouchMouseSingleTapButton != TOUCH_MOUSE_ACTION_SHELL_GESTURE;
        long delayMs = (mInstantTapMode || fastMouseTap) ? 0L : GestureAndScaleRecognizer.DEFAULT_TAP_CONFIRMATION_DELAY_MS;
        mGestureRecognizer.setTapConfirmationDelayMs(delayMs);
    }

    private void resetTransientTouchState() {
        mDraggingScrollbar = false;
        mDraggingAltEdgeScroll = false;
        mScrollbarPending = false;
        mScrollbarPendingAlt = false;
        mScrollAxisLock = SCROLL_AXIS_NONE;
        mScrollAccumX = 0f;
        mScrollAccumY = 0f;
        mHitTopBoundaryInGesture = false;
        mHitBottomBoundaryInGesture = false;
        mTwoFingerScrollHapticFired = false;
        mDownAbortedFling = false;
        mDownDismissedLinkPill = false;
        mAltEdgeScrollRemainder = 0f;
        mScrollRemainder = 0f;
        mTwoFingerScrollRemainder = 0f;
        mScroller.abortAnimation();
        mFlingRunnable.stop();
        releaseEdgeEffects();
        mGestureRecognizer.cancelPendingCallbacks();
    }

    void performSelectionHaptic() {
        if (mGestureHapticEnabled) {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        }
    }

    void performScrollBoundaryHaptic() {
        if (!mGestureHapticEnabled) return;
        long now = SystemClock.uptimeMillis();
        if (now - mLastScrollHapticUptimeMs < SCROLL_HAPTIC_THROTTLE_MS) return;
        mLastScrollHapticUptimeMs = now;
        int constant = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
            ? HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE
            : HapticFeedbackConstants.CLOCK_TICK;
        performHapticFeedback(constant);
    }

    static float pullEdgeEffect(EdgeEffect edge, float deltaDistance, float displacement) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return edge.onPullDistance(deltaDistance, displacement);
        }
        edge.onPull(deltaDistance, displacement);
        return deltaDistance;
    }

    static float getEdgeEffectDistance(EdgeEffect edge) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return edge.getDistance();
        }
        return 0f;
    }

    void releaseEdgeEffects() {
        boolean invalidateNeeded = false;
        if (!mTopEdgeEffect.isFinished()) {
            mTopEdgeEffect.onRelease();
            invalidateNeeded = true;
        }
        if (!mBottomEdgeEffect.isFinished()) {
            mBottomEdgeEffect.onRelease();
            invalidateNeeded = true;
        }
        if (invalidateNeeded) {
            postInvalidateOnAnimation();
        }
    }

    private void drawOscProgressBar(Canvas canvas) {
        if (mEmulator == null) return;
        int state = mEmulator.getProgressState();
        if (state == 0) return;
        int width = getWidth();
        if (width <= 0) return;

        float barHeight = Math.max(4f, 2.5f * getResources().getDisplayMetrics().density);
        int color;
        switch (state) {
            case 2: // error
                color = 0xFFEF5350;
                break;
            case 4: // paused / warning
                color = 0xFFFFB74D;
                break;
            case 1: // normal
            case 3: // indeterminate
            default:
                color = 0xFF4FC3F7;
                break;
        }
        mProgressBarPaint.setColor(color);
        if (state == 3) {
            float segWidth = width * 0.30f;
            float phase = (SystemClock.uptimeMillis() % 1200L) / 1200f;
            float left = -segWidth + (width + segWidth) * phase;
            canvas.drawRect(Math.max(0f, left), 0f, Math.min((float) width, left + segWidth), barHeight, mProgressBarPaint);
            postInvalidateOnAnimation();
        } else {
            int val = Math.max(0, Math.min(100, mEmulator.getProgressValue()));
            float right = (state == 2 && val == 0) ? (float) width : (width * (val / 100f));
            if (right > 0f) {
                canvas.drawRect(0f, 0f, right, barHeight, mProgressBarPaint);
            }
        }
    }

    private void drawEdgeEffects(Canvas canvas) {
        int width = getWidth();
        int height = getHeight();
        if (width <= 0 || height <= 0) return;

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && mEmulator != null) {
            int fg = mEmulator.mColors.mCurrentColors[com.termux.terminal.TextStyle.COLOR_INDEX_FOREGROUND];
            int glowColor = (fg & 0x00FFFFFF) | 0x66000000;
            mTopEdgeEffect.setColor(glowColor);
            mBottomEdgeEffect.setColor(glowColor);
        }

        boolean needsMoreFrames = false;
        if (!mTopEdgeEffect.isFinished()) {
            int save = canvas.save();
            mTopEdgeEffect.setSize(width, height);
            if (mTopEdgeEffect.draw(canvas)) {
                needsMoreFrames = true;
            }
            canvas.restoreToCount(save);
        }
        if (!mBottomEdgeEffect.isFinished()) {
            int save = canvas.save();
            canvas.translate(-width, height);
            canvas.rotate(180f, width, 0f);
            mBottomEdgeEffect.setSize(width, height);
            if (mBottomEdgeEffect.draw(canvas)) {
                needsMoreFrames = true;
            }
            canvas.restoreToCount(save);
        }
        if (needsMoreFrames) {
            postInvalidateOnAnimation();
        }
    }

    /**
     * Sets whether terminal view key logging is enabled or not.
     *
     * @param value The boolean value that defines the state.
     */
    public void setIsTerminalViewKeyLoggingEnabled(boolean value) {
        TERMINAL_VIEW_KEY_LOGGING_ENABLED = value;
    }



    public boolean isInputEnabled() {
        return mInputEnabled;
    }

    public void setInputEnabled(boolean enabled) {
        mInputEnabled = enabled;
        setFocusable(enabled);
        setFocusableInTouchMode(enabled);
        if (!enabled) {
            flushComposingText(false, false);
            mActiveInputConnection = null;
            if (hasFocus()) {
                clearFocus();
            }
        }
    }

    /**
     * Attach a {@link TerminalSession} to this view.
     *
     * @param session The {@link TerminalSession} this view will be displaying.
     */
    public boolean attachSession(TerminalSession session) {
        setInputEnabled(session == null || session.isInputEnabled());
        if (session == mTermSession) return false;
        if (mHasDeferredPtyResize) {
            updateSize(true);
            mHasDeferredPtyResize = false;
        }
        if (mTermSession != null) {
            mTermSession.setForeground(false);
        }
        flushComposingText(false, true);
        stopTextSelectionMode();
        stopTerminalCursorBlinker();
        stopTextBlinker();
        removeCallbacks(mDeferredResizeRunnable);
        removeCallbacks(mApplyPendingTextSizeRunnable);
        removeCallbacks(mScrollbarFadeRunnable);
        removeCallbacks(mScrollbarFadeStepRunnable);
        stopLinkClickHighlightImmediately();
        if (mRenderer != null) {
            mRenderer.clearGraphicsDecoderState();
        }
        resetTransientTouchState();

        mTermSession = session;
        if (session != null && isShown() && getWindowVisibility() == View.VISIBLE) {
            session.setForeground(true);
        }
        mEmulator = null;
        mCombiningAccent = 0;

        // The emulator's cached value will be read in `updateSize()` when emulator is set.
        setTopRow(0, false);

        mHasDeferredPtyResize = false;
        updateSize(true);

        setVerticalScrollBarEnabled(false);
        invalidate();

        return true;
    }

    /**
     * Flush or discard any pending IME composing text and notify {@link InputMethodManager}
     * without needlessly tearing down the active InputConnection mid-typing.
     */
    public void flushComposingText(boolean commitPending) {
        flushComposingText(commitPending, false);
    }

    private void flushComposingText(boolean commitPending, boolean restartIme) {
        TerminalInputConnection ic = mActiveInputConnection;
        if (ic == null) return;
        Editable editable = ic.getEditable();
        boolean hasTrackedState = (editable != null && editable.length() > 0) || ic.hasSyncedText();
        if (!hasTrackedState) return;

        if (commitPending) {
            ic.finishComposingText();
        } else {
            if (editable != null) {
                BaseInputConnection.removeComposingSpans(editable);
                editable.clear();
                Selection.setSelection(editable, 0);
            }
            ic.resetComposingTracking();
        }
        InputMethodManager imm = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            if (restartIme) {
                imm.restartInput(this);
            } else {
                imm.updateSelection(this, 0, 0, -1, -1);
            }
        }
    }

    @Override
    public InputConnection onCreateInputConnection(EditorInfo outAttrs) {
        if (!mInputEnabled) {
            mActiveInputConnection = null;
            return null;
        }
        // Ensure that inputType is only set if TerminalView is selected view with the keyboard and
        // an alternate view is not selected, like an EditText. This is necessary if an activity is
        // initially started with the alternate view or if activity is returned to from another app
        // and the alternate view was the one selected the last time.
        if (mClient == null || mClient.isTerminalViewSelected()) {
            if (mClient != null && mClient.shouldEnforceCharBasedInput()) {
                // Some keyboards seem do not reset the internal state on TYPE_NULL.
                // Affects mostly Samsung stock keyboard.
                // https://github.com/termux/termux-app/issues/686
                outAttrs.inputType = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
            } else {
                // Using InputType.NULL is the most correct input type and avoids issues with other hacks.
                //
                // Previous keyboard issues:
                // https://github.com/termux/termux-packages/issues/25
                // https://github.com/termux/termux-app/issues/87.
                // https://github.com/termux/termux-app/issues/126.
                // https://github.com/termux/termux-app/issues/137 (japanese chars and TYPE_NULL).
                outAttrs.inputType = InputType.TYPE_NULL;
            }
        } else {
            // Corresponds to android:inputType="text"
            outAttrs.inputType = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_NORMAL;
        }

        // Note that IME_ACTION_NONE cannot be used as that makes it impossible to input newlines using the on-screen
        // keyboard on Android TV (see https://github.com/termux/termux-app/issues/221).
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN;

        mActiveInputConnection = new TerminalInputConnection(this);
        return mActiveInputConnection;
    }

    @Override
    protected int computeVerticalScrollRange() {
        return mEmulator == null ? 1 : mEmulator.getActiveRows();
    }

    @Override
    protected int computeVerticalScrollExtent() {
        return mEmulator == null ? 1 : mEmulator.mRows;
    }

    @Override
    protected int computeVerticalScrollOffset() {
        return mEmulator == null ? 1 : mEmulator.getActiveRows() + mTopRow - mEmulator.mRows;
    }

    public void onScreenUpdated() {
        onScreenUpdated(false);
    }

    public void onScreenUpdated(boolean skipScrolling) {
        if (mEmulator == null) return;

        final boolean altScreen = mEmulator.isAlternateBufferActive();
        final int cachedScroll = altScreen ? 0 : mEmulator.getCachedScrollCounter();

        int prevTopRow = mTopRow;
        int rowsInHistory = mEmulator.getActiveTranscriptRows();
        if (prevTopRow < -rowsInHistory) prevTopRow = -rowsInHistory;

        if (altScreen) {
            if (isSelectingText() && mTextSelectionCursorController != null
                    && mTextSelectionCursorController.isSelectionOutOfHistory(0)) {
                stopTextSelectionMode();
            }
            if (mTopRow != 0) {
                setTopRow(0);
            }
            skipScrolling = true;
        } else if (isSelectingText() || prevTopRow < 0 || mEmulator.isAutoScrollDisabled()) {
            int rowShift = cachedScroll;
            if (-prevTopRow + rowShift > rowsInHistory) {
                if (isSelectingText())
                    stopTextSelectionMode();

                setTopRow(-rowsInHistory);
                skipScrolling = true;
            } else {
                skipScrolling = true;
                setTopRow(prevTopRow - rowShift);
                if (isSelectingText()) {
                    decrementYTextSelectionCursors(rowShift);
                    if (mTextSelectionCursorController != null
                            && mTextSelectionCursorController.isSelectionOutOfHistory(rowsInHistory)) {
                        stopTextSelectionMode();
                    }
                }
            }
        }

        if (!skipScrolling && mTopRow != 0) {
            if (mTopRow < -3) {
                awakenCustomScrollbar();
            }
            setTopRow(0);
        } else if (mTopRow < 0) {
            awakenCustomScrollbar();
        }

        if (!altScreen && cachedScroll != 0) {
            mEmulator.clearScrollCounter();
        }

        if (mEmulator.isCursorEnabled()) {
            resetCursorBlinker();
        } else {
            markCursorActivity();
        }
        if (isShown()) {
            invalidate();
        }
        if (mAccessibilityEnabled) {
            long now = System.currentTimeMillis();
            if (now - mLastAccessibilityUpdateTime > 200) {
                mLastAccessibilityUpdateTime = now;
                setContentDescription(getText());
            }
        }
    }

    /** This must be called by the hosting activity in {@link Activity#onContextMenuClosed(Menu)}
     * when context menu for the {@link TerminalView} is started by
     * {@link TextSelectionCursorController#ACTION_MORE} is closed. */
    public void onContextMenuClosed(Menu menu) {
        // Unset the stored text since it shouldn't be used anymore and should be cleared from memory
        unsetStoredSelectedText();
    }

    @Override
    public boolean showContextMenu() {
        if (mClient != null && mClient.onShowContextMenu()) {
            return true;
        }
        return super.showContextMenu();
    }

    @Override
    public boolean showContextMenu(float x, float y) {
        if (mClient != null && mClient.onShowContextMenu()) {
            return true;
        }
        return super.showContextMenu(x, y);
    }

    /**
     * Sets the text size, which in turn sets the number of rows and columns.
     *
     * @param textSize the new font size, in density-independent pixels.
     */
    public void setTextSize(int textSize) {
        setTextSize(textSize, false);
    }

    public void setTextSize(int textSize, boolean throttleDuringZoom) {
        if (textSize <= 0) return;
        if ((throttleDuringZoom || mGestureRecognizer.isInProgress()) && isAttachedToWindow()) {
            mPendingTextSize = textSize;
            if (!mScaleFrameScheduled) {
                mScaleFrameScheduled = true;
                boolean altScreen = mEmulator != null && mEmulator.isAlternateBufferActive();
                long normalZoomIntervalMs = Math.max(16L, mDisplayFrameIntervalMs);
                long altZoomIntervalMs = Math.max(48L, mDisplayFrameIntervalMs * 4L);
                long intervalMs = altScreen ? altZoomIntervalMs : normalZoomIntervalMs;
                long elapsed = SystemClock.uptimeMillis() - mLastScaleApplyTimeMs;
                if (elapsed >= intervalMs) {
                    postOnAnimation(mApplyPendingTextSizeRunnable);
                } else {
                    postDelayed(mApplyPendingTextSizeRunnable, intervalMs - elapsed);
                }
            }
            return;
        }
        removeCallbacks(mApplyPendingTextSizeRunnable);
        mScaleFrameScheduled = false;
        mPendingTextSize = -1;
        applyTextSizeInternal(textSize, true);
    }

    private void applyPendingTextSizeNow() {
        mScaleFrameScheduled = false;
        int size = mPendingTextSize;
        if (size > 0) {
            mPendingTextSize = -1;
            mLastScaleApplyTimeMs = SystemClock.uptimeMillis();
            applyTextSizeInternal(size, false);
        }
    }

    public void flushPendingTextSize() {
        removeCallbacks(mApplyPendingTextSizeRunnable);
        mScaleFrameScheduled = false;
        int size = mPendingTextSize;
        mPendingTextSize = -1;
        if (size > 0) {
            mLastScaleApplyTimeMs = SystemClock.uptimeMillis();
            applyTextSizeInternal(size, true);
        } else if (mHasDeferredPtyResize) {
            updateSize(true);
        }
        updateRequestedFrameRateHint();
    }

    private void applyTextSizeInternal(int textSize, boolean notifyPty) {
        if (textSize <= 0) return;
        TerminalRenderer oldRenderer = mRenderer;
        if (oldRenderer != null && oldRenderer.mTextSize == textSize && mPendingTextSize < 0) {
            if (notifyPty && mHasDeferredPtyResize) {
                updateSize(true);
            }
            return;
        }
        if (oldRenderer != null) {
            oldRenderer.invalidateRowCache();
            oldRenderer.setGraphicsInvalidator(null);
        }
        if (oldRenderer == null) {
            mRenderer = new TerminalRenderer(textSize, Typeface.MONOSPACE, null, null, null, null,
                mLineSpacingMultiplier, mFontLigaturesEnabled);
        } else {
            mRenderer = new TerminalRenderer(textSize,
                oldRenderer.mTypefaceRegular,
                oldRenderer.mTypefaceBold,
                oldRenderer.mTypefaceItalic,
                oldRenderer.mTypefaceBoldItalic,
                oldRenderer.mTypefaceThin,
                mLineSpacingMultiplier,
                mFontLigaturesEnabled);
            mRenderer.transferGraphicsFrom(oldRenderer);
        }
        mRenderer.setBackgroundAlpha(mBackgroundAlpha);
        mRenderer.setGraphicsInvalidator(this::postInvalidate);
        removeCallbacks(mDeferredResizeRunnable);
        // Resize grid synchronously with the new renderer so glyphs and columns stay aligned on every frame.
        updateSize(notifyPty);
        if (mGestureRecognizer.isInProgress() && mGestureHapticEnabled && textSize != mLastZoomHapticTextSize) {
            mLastZoomHapticTextSize = textSize;
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        }
        invalidate();
    }

    public void setTypeface(Typeface newTypeface) {
        setTypefaces(newTypeface, null, null, null, null);
    }

    public void setTypefaces(Typeface regular, Typeface bold, Typeface italic, Typeface boldItalic) {
        setTypefaces(regular, bold, italic, boldItalic, null);
    }

    public void setTypefaces(Typeface regular, Typeface bold, Typeface italic, Typeface boldItalic, Typeface thin) {
        TerminalRenderer oldRenderer = mRenderer;
        int textSize = (oldRenderer == null) ? 14 : oldRenderer.mTextSize;
        if (oldRenderer != null) {
            oldRenderer.clearGraphicsDecoderState();
            oldRenderer.setGraphicsInvalidator(null);
        }
        mRenderer = new TerminalRenderer(textSize, regular, bold, italic, boldItalic, thin,
            mLineSpacingMultiplier, mFontLigaturesEnabled);
        mRenderer.setBackgroundAlpha(mBackgroundAlpha);
        mRenderer.setGraphicsInvalidator(this::postInvalidate);
        updateSize();
        invalidate();
    }

    public void setBackgroundOpacityPercent(int opacityPercent) {
        int clamped = Math.max(0, Math.min(100, opacityPercent));
        setBackgroundAlpha(Math.round(clamped * 255f / 100f));
    }

    public void setBackgroundAlpha(int alpha) {
        int clamped = Math.max(0, Math.min(255, alpha));
        boolean changed = (mBackgroundAlpha != clamped);
        mBackgroundAlpha = clamped;
        if (mRenderer != null) {
            if (mRenderer.getBackgroundAlpha() != clamped) {
                changed = true;
            }
            mRenderer.setBackgroundAlpha(clamped);
        }
        if (changed) {
            invalidate();
        }
    }

    public int getBackgroundAlpha() {
        return mBackgroundAlpha;
    }

    public void setTypographyOptions(float lineSpacingMultiplier, boolean fontLigaturesEnabled) {
        float clampedSpacing = (Float.isFinite(lineSpacingMultiplier) && lineSpacingMultiplier >= 1.0f)
            ? Math.min(2.0f, lineSpacingMultiplier) : 1.0f;
        if (Math.abs(clampedSpacing - mLineSpacingMultiplier) < 0.001f && fontLigaturesEnabled == mFontLigaturesEnabled) {
            return;
        }
        mLineSpacingMultiplier = clampedSpacing;
        mFontLigaturesEnabled = fontLigaturesEnabled;
        TerminalRenderer oldRenderer = mRenderer;
        if (oldRenderer != null) {
            setTypefaces(
                oldRenderer.mTypefaceRegular,
                oldRenderer.mTypefaceBold,
                oldRenderer.mTypefaceItalic,
                oldRenderer.mTypefaceBoldItalic,
                oldRenderer.mTypefaceThin
            );
        }
    }

    @Override
    public boolean onCheckIsTextEditor() {
        return mInputEnabled;
    }

    @Override
    public boolean isOpaque() {
        return mBackgroundAlpha >= 255;
    }

    /**
     * Get the zero indexed column and row of the terminal view for the
     * position of the event.
     *
     * @param event The event with the position to get the column and row for.
     * @param relativeToScroll If true the column number will take the scroll
     * position into account. E.g. if scrolled 3 lines up and the event
     * position is in the top left, column will be -3 if relativeToScroll is
     * true and 0 if relativeToScroll is false.
     * @return Array with the column and row.
     */
    public int[] getColumnAndRow(MotionEvent event, boolean relativeToScroll) {
        int[] out = new int[2];
        getColumnAndRow(event.getX(), event.getY(), relativeToScroll, out);
        return out;
    }

    public int[] getColumnAndRow(float xPx, float yPx, boolean relativeToScroll) {
        int[] out = new int[2];
        getColumnAndRow(xPx, yPx, relativeToScroll, out);
        return out;
    }

    public void getColumnAndRow(MotionEvent event, boolean relativeToScroll, int[] out2) {
        getColumnAndRow(event.getX(), event.getY(), relativeToScroll, out2);
    }

    public void getColumnAndRow(float xPx, float yPx, boolean relativeToScroll, int[] out2) {
        if (mRenderer == null || mRenderer.mFontWidth <= 0f || mRenderer.mFontLineSpacing <= 0) {
            out2[0] = 0;
            out2[1] = 0;
            return;
        }
        int column = (int) Math.floor((xPx - mTerminalPaddingLeft) / mRenderer.mFontWidth);
        int row = (int) Math.floor((yPx - mTerminalPaddingTop) / mRenderer.mFontLineSpacing);
        if (mEmulator != null) {
            column = Math.max(0, Math.min(mEmulator.mColumns - 1, column));
            if (!relativeToScroll) {
                row = Math.max(0, Math.min(mEmulator.mRows - 1, row));
            }
        }
        if (relativeToScroll) {
            row += mTopRow;
        }
        out2[0] = column;
        out2[1] = row;
    }

    private boolean canSendTerminalInput() {
        return mInputEnabled && (mTermSession == null || (mTermSession.isInputEnabled() && !mTermSession.isHeadlessMode()));
    }

    /** Send a simulated mouse press + release click at view-local pixel coordinates. */
    public void sendMouseClickAt(float xPx, float yPx, int button) {
        if (mEmulator == null || mRenderer == null || button < 0 || !canSendTerminalInput()) return;
        int[] columnAndRow = getColumnAndRow(xPx, yPx, false);
        int x = Math.max(1, Math.min(mEmulator.mColumns, columnAndRow[0] + 1));
        int y = Math.max(1, Math.min(mEmulator.mRows, columnAndRow[1] + 1));
        mEmulator.sendMouseEvent(button, x, y, true);
        mEmulator.sendMouseEvent(button, x, y, false);
        if (button == TerminalEmulator.MOUSE_RIGHT_BUTTON || button == TerminalEmulator.MOUSE_MIDDLE_BUTTON) {
            performSelectionHaptic();
        }
    }

    /** Send a single mouse event code to the terminal. */
    public void sendMouseEventCode(MotionEvent e, int button, boolean pressed) {
        sendMouseEventCodeRepeated(e, button, pressed, 1);
    }

    /** Send one or more identical mouse event codes in a single native PTY write. */
    public void sendMouseEventCodeRepeated(MotionEvent e, int button, boolean pressed, int count) {
        if (mEmulator == null || count <= 0 || !canSendTerminalInput()) return;
        getColumnAndRow(e, false, mTouchColRowScratch);
        int x = Math.max(1, Math.min(mEmulator.mColumns, mTouchColRowScratch[0] + 1));
        int y = Math.max(1, Math.min(mEmulator.mRows, mTouchColRowScratch[1] + 1));
        if (pressed && (button == TerminalEmulator.MOUSE_WHEELDOWN_BUTTON || button == TerminalEmulator.MOUSE_WHEELUP_BUTTON)) {
            if (mMouseStartDownTime == e.getDownTime()) {
                x = mMouseScrollStartX;
                y = mMouseScrollStartY;
            } else {
                mMouseStartDownTime = e.getDownTime();
                mMouseScrollStartX = x;
                mMouseScrollStartY = y;
            }
        }
        if (count == 1) {
            mEmulator.sendMouseEvent(button, x, y, pressed);
        } else {
            mEmulator.sendMouseEventRepeated(button, x, y, pressed, count);
        }
    }

    private void sendRepeatedKeyCode(int keyCode, int keyMod, int count) {
        if (mEmulator == null || count <= 0) return;
        TerminalOutput output = (mTermSession != null) ? mTermSession : mEmulator.getOutput();
        if (output == null) return;
        mEmulator.setCursorBlinkState(true);
        String code = KeyHandler.getCode(keyCode, keyMod,
            mEmulator.isCursorKeysApplicationMode(), mEmulator.isKeypadApplicationMode(), mEmulator.getKittyKeyboardFlags());
        if (code == null) return;
        int n = Math.min(count, 64);
        if (n == 1) {
            output.write(code);
        } else {
            StringBuilder sb = new StringBuilder(code.length() * n);
            for (int i = 0; i < n; i++) {
                sb.append(code);
            }
            output.write(sb.toString());
        }
    }

    void scrollTranscriptBy(int rowsDown) {
        if (rowsDown == 0 || mEmulator == null) return;
        int newTopRow = Math.min(0, Math.max(-(mEmulator.getActiveTranscriptRows()), mTopRow + rowsDown));
        if (newTopRow != mTopRow) {
            setTopRow(newTopRow);
            awakenCustomScrollbar();
            if (mScroller.isFinished() && mEmulator.isCursorEnabled()) {
                resetCursorBlinker();
            }
            if (isShown()) {
                invalidate();
            }
        }
    }

    public void setSearchMatches(@Nullable int[] packedTriples, int activeMatchIndex) {
        if (mRenderer != null) {
            mRenderer.setSearchMatches(packedTriples, activeMatchIndex);
        }
        invalidate();
    }

    public void scrollToRow(int absRow) {
        if (mEmulator == null) return;
        int targetTop = Math.min(0, Math.max(-mEmulator.getActiveTranscriptRows(), absRow - Math.max(1, mEmulator.mRows / 3)));
        setTopRow(targetTop);
        awakenCustomScrollbar();
        if (isShown()) {
            invalidate();
        }
    }

    public boolean jumpToPrompt(int direction) {
        if (mEmulator == null) return false;
        int targetTopRow = mEmulator.jumpToPrompt(mTopRow, direction);
        if (targetTopRow == Integer.MIN_VALUE) {
            return false;
        }
        int clamped = Math.min(0, Math.max(-mEmulator.getActiveTranscriptRows(), targetTopRow));
        setTopRow(clamped);
        awakenCustomScrollbar();
        if (isShown()) {
            invalidate();
        }
        return true;
    }

    void onFlingStopped() {
        if (mEmulator != null && mEmulator.isCursorEnabled() && hasWindowFocus() && isShown()) {
            resetCursorBlinker();
        }
        updateRequestedFrameRateHint();
    }

    /** Perform a scroll, either from dragging the screen or by scrolling a mouse wheel. */
    void doScroll(MotionEvent event, int rowsDown) {
        if (rowsDown == 0 || mEmulator == null) return;
        boolean isHardwareMouse = event != null && event.isFromSource(InputDevice.SOURCE_MOUSE);
        boolean altScreen = mEmulator.isAlternateBufferActive();
        boolean rawMouseTracking = mEmulator.isMouseTrackingActive();
        int route = TerminalInputUtils.resolveScrollRoute(
            isSelectingText(),
            altScreen,
            rawMouseTracking,
            isHardwareMouse,
            mTouchMouseSimulationEnabled,
            mTuiScrollMode);
        if (route == TerminalInputUtils.SCROLL_ROUTE_NONE) {
            return;
        }
        if (route == TerminalInputUtils.SCROLL_ROUTE_LOCAL_HISTORY) {
            scrollTranscriptBy(rowsDown);
            return;
        }

        if (isHardwareMouse) {
            boolean up = rowsDown < 0;
            int amount = Math.abs(rowsDown);
            if (rawMouseTracking) {
                sendMouseEventCodeRepeated(event,
                    up ? TerminalEmulator.MOUSE_WHEELUP_BUTTON : TerminalEmulator.MOUSE_WHEELDOWN_BUTTON,
                    true, amount);
            } else {
                sendRepeatedKeyCode(up ? KeyEvent.KEYCODE_DPAD_UP : KeyEvent.KEYCODE_DPAD_DOWN, 0, amount);
            }
            return;
        }

        boolean mouseTracking = rawMouseTracking && mTouchMouseSimulationEnabled;
        int effectiveRows = mInvertTuiScroll ? -rowsDown : rowsDown;
        boolean up = effectiveRows < 0;
        int amount = Math.abs(effectiveRows);
        switch (mTuiScrollMode) {
            case TUI_SCROLL_MODE_ARROWS:
                sendRepeatedKeyCode(up ? KeyEvent.KEYCODE_DPAD_UP : KeyEvent.KEYCODE_DPAD_DOWN, 0, amount);
                break;
            case TUI_SCROLL_MODE_PAGE:
                sendRepeatedKeyCode(up ? KeyEvent.KEYCODE_PAGE_UP : KeyEvent.KEYCODE_PAGE_DOWN, 0, Math.max(1, (amount + 2) / 3));
                break;
            case TUI_SCROLL_MODE_HISTORY:
                // Alt screen has no transcript history; fall back to Up/Down arrows
                sendRepeatedKeyCode(up ? KeyEvent.KEYCODE_DPAD_UP : KeyEvent.KEYCODE_DPAD_DOWN, 0, amount);
                break;
            case TUI_SCROLL_MODE_AUTO:
            default:
                if (mouseTracking) {
                    sendMouseEventCodeRepeated(event,
                        up ? TerminalEmulator.MOUSE_WHEELUP_BUTTON : TerminalEmulator.MOUSE_WHEELDOWN_BUTTON,
                        true, amount);
                } else {
                    sendRepeatedKeyCode(up ? KeyEvent.KEYCODE_DPAD_UP : KeyEvent.KEYCODE_DPAD_DOWN, 0, amount);
                }
                break;
        }
    }

    void doAltViewportScroll(float xPx, float yPx, boolean up, int steps) {
        if (mEmulator == null || steps <= 0 || isSelectingText()) return;
        boolean effectiveUp = mInvertTuiScroll ? !up : up;
        switch (mTuiTwoFingerScrollMode) {
            case TUI_SCROLL_MODE_ARROWS:
                sendRepeatedKeyCode(effectiveUp ? KeyEvent.KEYCODE_DPAD_UP : KeyEvent.KEYCODE_DPAD_DOWN, 0, steps);
                break;
            case TUI_SCROLL_MODE_PAGE:
                sendRepeatedKeyCode(effectiveUp ? KeyEvent.KEYCODE_PAGE_UP : KeyEvent.KEYCODE_PAGE_DOWN, 0, steps);
                break;
            case TUI_SCROLL_MODE_HISTORY:
                if (!mEmulator.isAlternateBufferActive()) {
                    scrollTranscriptBy(up ? -steps : steps);
                } else {
                    sendRepeatedKeyCode(effectiveUp ? KeyEvent.KEYCODE_PAGE_UP : KeyEvent.KEYCODE_PAGE_DOWN, 0, steps);
                }
                break;
            case TUI_SCROLL_MODE_AUTO:
            default:
                if (mEmulator.isMouseTrackingActive() && mTouchMouseSimulationEnabled) {
                    getColumnAndRow(xPx, yPx, false, mTouchColRowScratch);
                    int col = Math.max(1, Math.min(mEmulator.mColumns, mTouchColRowScratch[0] + 1));
                    int row = Math.max(1, Math.min(mEmulator.mRows, mTouchColRowScratch[1] + 1));
                    int button = effectiveUp ? TerminalEmulator.MOUSE_WHEELUP_BUTTON : TerminalEmulator.MOUSE_WHEELDOWN_BUTTON;
                    mEmulator.sendMouseEventRepeated(button, col, row, true, steps);
                } else {
                    int keyCode = effectiveUp ? KeyEvent.KEYCODE_PAGE_UP : KeyEvent.KEYCODE_PAGE_DOWN;
                    sendRepeatedKeyCode(keyCode, 0, steps);
                }
                break;
        }
    }

    private void awakenCustomScrollbar() {
        long now = SystemClock.uptimeMillis();
        boolean alreadyAwake = mScrollbarAlpha >= SCROLLBAR_BASE_ALPHA - 0.01f;
        mScrollbarAlpha = SCROLLBAR_BASE_ALPHA;
        if (alreadyAwake && !mDraggingScrollbar && !mDraggingAltEdgeScroll
                && (now - mLastScrollbarAwakenUptimeMs) < 150L) {
            return;
        }
        mLastScrollbarAwakenUptimeMs = now;
        removeCallbacks(mScrollbarFadeRunnable);
        removeCallbacks(mScrollbarFadeStepRunnable);
        stopLinkClickHighlightImmediately();
        if (!mDraggingScrollbar && !mDraggingAltEdgeScroll) {
            postDelayed(mScrollbarFadeRunnable, 1200L);
        }
    }

    private void scrubScrollbarToY(float touchY) {
        if (mEmulator == null) return;
        int histRows = mEmulator.getActiveTranscriptRows();
        if (histRows <= 0) return;
        int trackTop = mTerminalPaddingTop;
        int trackBottom = Math.max(trackTop + 1, getHeight() - mTerminalPaddingBottom);
        float frac = (touchY - trackTop) / (float) (trackBottom - trackTop);
        frac = Math.max(0f, Math.min(1f, frac));
        int targetTopRow = -Math.round((1f - frac) * histRows);
        targetTopRow = Math.max(-histRows, Math.min(0, targetTopRow));
        int prevTopRow = mTopRow;
        if (targetTopRow != prevTopRow) {
            setTopRow(targetTopRow);
            if ((prevTopRow > -histRows && targetTopRow <= -histRows) || (prevTopRow < 0 && targetTopRow >= 0)) {
                performScrollBoundaryHaptic();
            }
            invalidate();
        }
    }

    /** Overriding {@link View#onGenericMotionEvent(MotionEvent)}. */
    @Override
    public boolean onGenericMotionEvent(MotionEvent event) {
        if (mEmulator != null && event.isFromSource(InputDevice.SOURCE_MOUSE) && event.getAction() == MotionEvent.ACTION_SCROLL) {
            // Handle mouse wheel scrolling.
            boolean up = event.getAxisValue(MotionEvent.AXIS_VSCROLL) > 0.0f;
            doScroll(event, up ? -3 : 3);
            return true;
        }
        return false;
    }

    private void sendSyntheticCancelToGestureRecognizer(MotionEvent source) {
        MotionEvent cancelEvent = MotionEvent.obtain(source);
        cancelEvent.setAction(MotionEvent.ACTION_CANCEL);
        try {
            mGestureRecognizer.onTouchEvent(cancelEvent);
        } finally {
            cancelEvent.recycle();
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    @TargetApi(23)
    public boolean onTouchEvent(MotionEvent event) {
        if (mEmulator == null) return true;
        final int action = event.getActionMasked();

        if (action == MotionEvent.ACTION_DOWN) {
            markCursorActivity();
            mDownDismissedLinkPill = !isSelectingText() && mClient != null && mClient.hasLinkTargetPill();
            if (!isSelectingText() && mClient != null) {
                mClient.dismissLinkActionMode();
            }
        }

        if (mDraggingScrollbar && (mEmulator.isAlternateBufferActive() || mEmulator.getActiveTranscriptRows() <= 0 || isSelectingText())) {
            mDraggingScrollbar = false;
            awakenCustomScrollbar();
        }
        if (mDraggingAltEdgeScroll && (!mEmulator.isAlternateBufferActive() || isSelectingText())) {
            mDraggingAltEdgeScroll = false;
            mAltEdgeScrollRemainder = 0f;
            awakenCustomScrollbar();
        }

        if (isSelectingText()) {
            mScrollbarPending = false;
            mScrollbarPendingAlt = false;
            if (mIgnoreFloatingToolbarTouchUntilUp) {
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    mIgnoreFloatingToolbarTouchUntilUp = false;
                    mGestureRecognizer.onTouchEvent(event);
                }
                return true;
            }
            updateFloatingToolbarVisibility(event);
            mGestureRecognizer.onTouchEvent(event);
            return true;
        } else if (!event.isFromSource(InputDevice.SOURCE_MOUSE)) {
            if (action == MotionEvent.ACTION_DOWN) {
                mScrollbarPending = false;
                mScrollbarPendingAlt = false;
            }
            if (!mEmulator.isAlternateBufferActive() && mEmulator.getActiveTranscriptRows() > 0) {
                mScrollbarPendingAlt = false;
                if (handleScrollbarTouchEvent(event, action)) {
                    return true;
                }
            } else if (mEmulator.isAlternateBufferActive()) {
                mScrollbarPending = false;
                if (handleAltEdgeScrollTouchEvent(event, action)) {
                    return true;
                }
            } else {
                mScrollbarPending = false;
                mScrollbarPendingAlt = false;
            }
        }
        if (event.isFromSource(InputDevice.SOURCE_MOUSE)) {
            if (action == MotionEvent.ACTION_DOWN) {
                mSuppressMousePrimaryUntilUp = false;
            }
            if (event.isButtonPressed(MotionEvent.BUTTON_SECONDARY)) {
                mSuppressMousePrimaryUntilUp = true;
                if (action == MotionEvent.ACTION_DOWN) showContextMenu();
                return true;
            } else if (event.isButtonPressed(MotionEvent.BUTTON_TERTIARY)) {
                mSuppressMousePrimaryUntilUp = true;
                if (action == MotionEvent.ACTION_DOWN && canSendTerminalInput()) {
                    ClipboardManager clipboardManager = (ClipboardManager) getContext().getSystemService(Context.CLIPBOARD_SERVICE);
                    if (clipboardManager != null) {
                        ClipData clipData = clipboardManager.getPrimaryClip();
                        if (clipData != null && clipData.getItemCount() > 0) {
                            ClipData.Item clipItem = clipData.getItemAt(0);
                            if (clipItem != null) {
                                CharSequence text = clipItem.coerceToText(getContext());
                                if (!TextUtils.isEmpty(text)) mEmulator.paste(text.toString());
                            }
                        }
                    }
                }
                return true;
            } else if (mSuppressMousePrimaryUntilUp) {
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    mSuppressMousePrimaryUntilUp = false;
                }
                return true;
            } else if (mEmulator.isMouseTrackingActive()) { // BUTTON_PRIMARY.
                switch (action) {
                    case MotionEvent.ACTION_DOWN:
                    case MotionEvent.ACTION_UP:
                        sendMouseEventCode(event, TerminalEmulator.MOUSE_LEFT_BUTTON, action == MotionEvent.ACTION_DOWN);
                        break;
                    case MotionEvent.ACTION_MOVE:
                        sendMouseEventCode(event, TerminalEmulator.MOUSE_LEFT_BUTTON_MOVED, true);
                        break;
                }
            }
        }

        updateEffectiveTapDelay();
        mGestureRecognizer.onTouchEvent(event);
        return true;
    }

    private boolean handleScrollbarTouchEvent(MotionEvent event, int action) {
        if (action == MotionEvent.ACTION_DOWN && event.getX() >= getWidth() - mScrollbarTouchWidthPx) {
            boolean hitVisibleThumb = mScrollbarAlpha > 0f
                && mScrollbarRect.height() > 0f
                && event.getY() >= (mScrollbarRect.top - mScrollbarTouchWidthPx * 0.35f)
                && event.getY() <= (mScrollbarRect.bottom + mScrollbarTouchWidthPx * 0.35f);
            if (hitVisibleThumb) {
                if (!mScroller.isFinished()) {
                    mScroller.abortAnimation();
                }
                mFlingRunnable.stop();
                mDraggingScrollbar = true;
                mScrollbarPending = false;
                performSelectionHaptic();
                scrubScrollbarToY(event.getY());
                awakenCustomScrollbar();
                return true;
            }
            mScrollbarPending = true;
            mScrollbarDownX = event.getX();
            mScrollbarDownY = event.getY();
        } else if (mScrollbarPending) {
            if (action == MotionEvent.ACTION_MOVE) {
                if (event.getPointerCount() > 1 || mGestureRecognizer.isScalingOrJustScaled()) {
                    mScrollbarPending = false;
                } else {
                    float dx = Math.abs(event.getX() - mScrollbarDownX);
                    float dy = Math.abs(event.getY() - mScrollbarDownY);
                    if (dy > mTouchSlop && dy > dx) {
                        mScrollbarPending = false;
                        mDraggingScrollbar = true;
                        performSelectionHaptic();
                        sendSyntheticCancelToGestureRecognizer(event);
                        scrubScrollbarToY(event.getY());
                        awakenCustomScrollbar();
                        return true;
                    } else if (dx > mTouchSlop) {
                        mScrollbarPending = false;
                    }
                }
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_POINTER_DOWN) {
                mScrollbarPending = false;
            }
        }
        if (mDraggingScrollbar) {
            if (action == MotionEvent.ACTION_MOVE) {
                scrubScrollbarToY(event.getY());
                awakenCustomScrollbar();
            } else {
                mDraggingScrollbar = false;
                awakenCustomScrollbar();
            }
            return true;
        }
        return false;
    }

    private boolean handleAltEdgeScrollTouchEvent(MotionEvent event, int action) {
        if (action == MotionEvent.ACTION_DOWN && event.getX() >= getWidth() - mScrollbarTouchWidthPx) {
            mScrollbarPendingAlt = true;
            mScrollbarDownX = event.getX();
            mScrollbarDownY = event.getY();
        } else if (mScrollbarPendingAlt) {
            if (action == MotionEvent.ACTION_MOVE) {
                if (event.getPointerCount() > 1 || mGestureRecognizer.isScalingOrJustScaled()) {
                    mScrollbarPendingAlt = false;
                } else {
                    float dx = Math.abs(event.getX() - mScrollbarDownX);
                    float dy = Math.abs(event.getY() - mScrollbarDownY);
                    if (dy > mTouchSlop && dy > dx) {
                        mScrollbarPendingAlt = false;
                        mDraggingAltEdgeScroll = true;
                        performSelectionHaptic();
                        mAltEdgeLastY = event.getY();
                        mAltEdgeThumbY = event.getY();
                        mAltEdgeScrollRemainder = 0f;
                        mScrollbarAlpha = 0.75f;
                        removeCallbacks(mScrollbarFadeRunnable);
                        removeCallbacks(mScrollbarFadeStepRunnable);
                        sendSyntheticCancelToGestureRecognizer(event);
                        invalidate();
                        return true;
                    } else if (dx > mTouchSlop) {
                        mScrollbarPendingAlt = false;
                    }
                }
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_POINTER_DOWN) {
                mScrollbarPendingAlt = false;
            }
        }
        if (mDraggingAltEdgeScroll) {
            if (action == MotionEvent.ACTION_MOVE) {
                float y = event.getY();
                float dy = mAltEdgeLastY - y;
                mAltEdgeLastY = y;
                mAltEdgeThumbY = y;
                mAltEdgeScrollRemainder += dy;
                if (mRenderer != null) {
                    float stepPx = mEmulator.isMouseTrackingActive()
                        ? mRenderer.mFontLineSpacing * 1.2f
                        : mRenderer.mFontLineSpacing * 2.5f;
                    int steps = (int) (mAltEdgeScrollRemainder / stepPx);
                    if (steps != 0) {
                        mAltEdgeScrollRemainder -= steps * stepPx;
                        doAltViewportScroll(event.getX(), event.getY(), steps < 0, Math.abs(steps));
                    }
                }
                invalidate();
            } else {
                mDraggingAltEdgeScroll = false;
                mAltEdgeScrollRemainder = 0f;
                awakenCustomScrollbar();
                invalidate();
            }
            return true;
        }
        return false;
    }

    @Override
    public boolean onKeyPreIme(int keyCode, KeyEvent event) {
        if (!mInputEnabled) return false;
        if (TERMINAL_VIEW_KEY_LOGGING_ENABLED && mClient != null)
            mClient.logInfo(LOG_TAG, "onKeyPreIme(keyCode=" + keyCode + ", event=" + event + ")");
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            cancelRequestAutoFill();
            if (isSelectingText()) {
                stopTextSelectionMode();
                return true;
            } else if (mClient != null && mClient.shouldBackButtonBeMappedToEscape()) {
                // Intercept back button to treat it as escape:
                switch (event.getAction()) {
                    case KeyEvent.ACTION_DOWN:
                        return onKeyDown(keyCode, event);
                    case KeyEvent.ACTION_UP:
                        return onKeyUp(keyCode, event);
                }
            }
        } else if (mClient != null && mClient.shouldUseCtrlSpaceWorkaround() &&
                   keyCode == KeyEvent.KEYCODE_SPACE && event.isCtrlPressed()) {
            /* ctrl+space does not work on some ROMs without this workaround.
               However, this breaks it on devices where it works out of the box. */
            switch (event.getAction()) {
                case KeyEvent.ACTION_DOWN:
                    return onKeyDown(keyCode, event);
                case KeyEvent.ACTION_UP:
                    return onKeyUp(keyCode, event);
            }
        }
        return super.onKeyPreIme(keyCode, event);
    }

    /**
     * Key presses in software keyboards will generally NOT trigger this listener, although some
     * may elect to do so in some situations. Do not rely on this to catch software key presses.
     * Gboard calls this when shouldEnforceCharBasedInput() is disabled (InputType.TYPE_NULL) instead
     * of calling commitText(), with deviceId=-1. However, Hacker's Keyboard, OpenBoard, LG Keyboard
     * call commitText().
     *
     * This function may also be called directly without android calling it, like by
     * `TerminalExtraKeys` which generates a KeyEvent manually which uses {@link KeyCharacterMap#VIRTUAL_KEYBOARD}
     * as the device (deviceId=-1), as does Gboard. That would normally use mappings defined in
     * `/system/usr/keychars/Virtual.kcm`. You can run `dumpsys input` to find the `KeyCharacterMapFile`
     * used by virtual keyboard or hardware keyboard. Note that virtual keyboard device is not the
     * same as software keyboard, like Gboard, etc. Its a fake device used for generating events and
     * for testing.
     *
     * We handle shift key in `commitText()` to convert codepoint to uppercase case there with a
     * call to {@link Character#toUpperCase(int)}, but here we instead rely on getUnicodeChar() for
     * conversion of keyCode, for both hardware keyboard shift key (via effectiveMetaState) and
     * `mClient.readShiftKey()`, based on value in kcm files.
     * This may result in different behaviour depending on keyboard and android kcm files set for the
     * InputDevice for the event passed to this function. This will likely be an issue for non-english
     * languages since `Virtual.kcm` in english only by default or at least in AOSP. For both hardware
     * shift key (via effectiveMetaState) and `mClient.readShiftKey()`, `getUnicodeChar()` is used
     * for shift specific behaviour which usually is to uppercase.
     *
     * For fn key on hardware keyboard, android checks kcm files for hardware keyboards, which is
     * `Generic.kcm` by default, unless a vendor specific one is defined. The event passed will have
     * {@link KeyEvent#META_FUNCTION_ON} set. If the kcm file only defines a single character or unicode
     * code point `\\uxxxx`, then only one event is passed with that value. However, if kcm defines
     * a `fallback` key for fn or others, like `key DPAD_UP { ... fn: fallback PAGE_UP }`, then
     * android will first pass an event with original key `DPAD_UP` and {@link KeyEvent#META_FUNCTION_ON}
     * set. But this function will not consume it and android will pass another event with `PAGE_UP`
     * and {@link KeyEvent#META_FUNCTION_ON} not set, which will be consumed.
     *
     * Now there are some other issues as well, firstly ctrl and alt flags are not passed to
     * `getUnicodeChar()`, so modified key values in kcm are not used. Secondly, if the kcm file
     * for other modifiers like shift or fn define a non-alphabet, like { fn: '\u0015' } to act as
     * DPAD_LEFT, the `getUnicodeChar()` will correctly return `21` as the code point but action will
     * not happen because the `handleKeyCode()` function that transforms DPAD_LEFT to `\033[D`
     * escape sequence for the terminal to perform the left action would not be called since its
     * called before `getUnicodeChar()` and terminal will instead get `21 0x15 Negative Acknowledgement`.
     * The solution to such issues is calling `getUnicodeChar()` before the call to `handleKeyCode()`
     * if user has defined a custom kcm file, like done in POC mentioned in #2237. Note that
     * Hacker's Keyboard calls `commitText()` so don't test fn/shift with it for this function.
     * https://github.com/termux/termux-app/pull/2237
     * https://github.com/agnostic-apollo/termux-app/blob/terminal-code-point-custom-mapping/terminal-view/src/main/java/com/termux/view/TerminalView.java
     *
     * Key Character Map (kcm) and Key Layout (kl) files info:
     * https://source.android.com/devices/input/key-character-map-files
     * https://source.android.com/devices/input/key-layout-files
     * https://source.android.com/devices/input/keyboard-devices
     * AOSP kcm and kl files:
     * https://cs.android.com/android/platform/superproject/+/android-11.0.0_r40:frameworks/base/data/keyboards
     * https://cs.android.com/android/platform/superproject/+/android-11.0.0_r40:frameworks/base/packages/InputDevices/res/raw
     *
     * KeyCodes:
     * https://cs.android.com/android/platform/superproject/+/android-11.0.0_r40:frameworks/base/core/java/android/view/KeyEvent.java
     * https://cs.android.com/android/platform/superproject/+/master:frameworks/native/include/android/keycodes.h
     *
     * `dumpsys input`:
     * https://cs.android.com/android/platform/superproject/+/android-11.0.0_r40:frameworks/native/services/inputflinger/reader/EventHub.cpp;l=1917
     *
     * Loading of keymap:
     * https://cs.android.com/android/platform/superproject/+/android-11.0.0_r40:frameworks/native/services/inputflinger/reader/EventHub.cpp;l=1644
     * https://cs.android.com/android/platform/superproject/+/android-11.0.0_r40:frameworks/native/libs/input/Keyboard.cpp;l=41
     * https://cs.android.com/android/platform/superproject/+/android-11.0.0_r40:frameworks/native/libs/input/InputDevice.cpp
     * OVERLAY keymaps for hardware keyboards may be combined as well:
     * https://cs.android.com/android/platform/superproject/+/android-11.0.0_r40:frameworks/native/libs/input/KeyCharacterMap.cpp;l=165
     * https://cs.android.com/android/platform/superproject/+/android-11.0.0_r40:frameworks/native/libs/input/KeyCharacterMap.cpp;l=831
     *
     * Parse kcm file:
     * https://cs.android.com/android/platform/superproject/+/android-11.0.0_r40:frameworks/native/libs/input/KeyCharacterMap.cpp;l=727
     * Parse key value:
     * https://cs.android.com/android/platform/superproject/+/android-11.0.0_r40:frameworks/native/libs/input/KeyCharacterMap.cpp;l=981
     *
     * `KeyEvent.getUnicodeChar()`
     * https://cs.android.com/android/platform/superproject/+/android-11.0.0_r40:frameworks/base/core/java/android/view/KeyEvent.java;l=2716
     * https://cs.android.com/android/platform/superproject/+/master:frameworks/base/core/java/android/view/KeyCharacterMap.java;l=368
     * https://cs.android.com/android/platform/superproject/+/android-11.0.0_r40:frameworks/base/core/jni/android_view_KeyCharacterMap.cpp;l=117
     * https://cs.android.com/android/platform/superproject/+/android-11.0.0_r40:frameworks/native/libs/input/KeyCharacterMap.cpp;l=231
     *
     * Keyboard layouts advertised by applications, like for hardware keyboards via #ACTION_QUERY_KEYBOARD_LAYOUTS
     * Config is stored in `/data/system/input-manager-state.xml`
     * https://github.com/ris58h/custom-keyboard-layout
     * Loading from apps:
     * https://cs.android.com/android/platform/superproject/+/master:frameworks/base/services/core/java/com/android/server/input/InputManagerService.java;l=1221
     * Set:
     * https://cs.android.com/android/platform/superproject/+/android-11.0.0_r40:frameworks/base/core/java/android/hardware/input/InputManager.java;l=89
     * https://cs.android.com/android/platform/superproject/+/android-11.0.0_r40:frameworks/base/core/java/android/hardware/input/InputManager.java;l=543
     * https://cs.android.com/android/platform/superproject/+/android-11.0.0_r40:packages/apps/Settings/src/com/android/settings/inputmethod/KeyboardLayoutDialogFragment.java;l=167
     * https://cs.android.com/android/platform/superproject/+/master:frameworks/base/services/core/java/com/android/server/input/InputManagerService.java;l=1385
     * https://cs.android.com/android/platform/superproject/+/master:frameworks/base/services/core/java/com/android/server/input/PersistentDataStore.java
     * Get overlay keyboard layout
     * https://cs.android.com/android/platform/superproject/+/master:frameworks/base/services/core/java/com/android/server/input/InputManagerService.java;l=2158
     * https://cs.android.com/android/platform/superproject/+/android-11.0.0_r40:frameworks/base/services/core/jni/com_android_server_input_InputManagerService.cpp;l=616
     */
    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (!mInputEnabled) {
            return super.onKeyDown(keyCode, event);
        }
        markCursorActivity();
        resetCursorBlinker();
        if (TERMINAL_VIEW_KEY_LOGGING_ENABLED && mClient != null)
            mClient.logInfo(LOG_TAG, "onKeyDown(keyCode=" + keyCode + ", isSystem()=" + event.isSystem() + ", event=" + event + ")");
        if (mEmulator == null) return true;
        if (isSelectingText()) {
            stopTextSelectionMode();
        }

        if (mClient != null && mClient.onKeyDown(keyCode, event, mTermSession)) {
            invalidate();
            return true;
        } else if (event.isSystem() && (mClient == null || !mClient.shouldBackButtonBeMappedToEscape() || keyCode != KeyEvent.KEYCODE_BACK)) {
            return super.onKeyDown(keyCode, event);
        } else if (event.getAction() == KeyEvent.ACTION_MULTIPLE && keyCode == KeyEvent.KEYCODE_UNKNOWN) {
            String chars = event.getCharacters();
            if (chars != null && !chars.isEmpty() && mTermSession != null) {
                if (mClient != null) mClient.dismissLinkActionMode();
                scrollToBottomIfScrolled();
                writeToSessionAndMirror(chars);
            }
            return true;
        } else if (keyCode == KeyEvent.KEYCODE_LANGUAGE_SWITCH) {
            return super.onKeyDown(keyCode, event);
        }

        if (KeyEvent.isModifierKey(keyCode) || keyCode == KeyEvent.KEYCODE_CAPS_LOCK
                || keyCode == KeyEvent.KEYCODE_NUM_LOCK || keyCode == KeyEvent.KEYCODE_SCROLL_LOCK) {
            return super.onKeyDown(keyCode, event);
        }
        flushComposingText(true);

        final int metaState = event.getMetaState();
        final boolean controlDown = event.isCtrlPressed() || (mClient != null && mClient.readControlKey());
        final boolean leftAltDown = (metaState & KeyEvent.META_ALT_LEFT_ON) != 0 || (mClient != null && mClient.readAltKey());
        final boolean shiftDown = event.isShiftPressed() || (mClient != null && mClient.readShiftKey());
        final boolean rightAltDownFromEvent = (metaState & KeyEvent.META_ALT_RIGHT_ON) != 0;

        int keyMod = 0;
        if (controlDown) keyMod |= KeyHandler.KEYMOD_CTRL;
        if (event.isAltPressed() || leftAltDown) keyMod |= KeyHandler.KEYMOD_ALT;
        if (shiftDown) keyMod |= KeyHandler.KEYMOD_SHIFT;
        if (event.isNumLockOn()) keyMod |= KeyHandler.KEYMOD_NUM_LOCK;
        // https://github.com/termux/termux-app/issues/731
        if (!event.isFunctionPressed() && handleKeyCode(keyCode, keyMod)) {
            if (TERMINAL_VIEW_KEY_LOGGING_ENABLED && mClient != null) mClient.logInfo(LOG_TAG, "handleKeyCode() took key event");
            if (mCombiningAccent != 0) {
                mCombiningAccent = 0;
                invalidate();
            }
            if ((keyMod & KeyHandler.KEYMOD_SHIFT) == 0) {
                scrollToBottomIfScrolled();
            }
            return true;
        }

        // Clear Ctrl since we handle that ourselves:
        int bitsToClear = KeyEvent.META_CTRL_MASK;
        if (rightAltDownFromEvent) {
            // Let right Alt/Alt Gr be used to compose characters.
        } else {
            // Use left alt to send to terminal (e.g. Left Alt+B to jump back a word), so remove:
            bitsToClear |= KeyEvent.META_ALT_ON | KeyEvent.META_ALT_LEFT_ON;
        }
        int effectiveMetaState = event.getMetaState() & ~bitsToClear;

        if (shiftDown) effectiveMetaState |= KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON;
        if (mClient != null && mClient.readFnKey()) effectiveMetaState |= KeyEvent.META_FUNCTION_ON;

        int result = event.getUnicodeChar(effectiveMetaState);
        if (TERMINAL_VIEW_KEY_LOGGING_ENABLED && mClient != null)
            mClient.logInfo(LOG_TAG, "KeyEvent#getUnicodeChar(" + effectiveMetaState + ") returned: " + result);
        if (result == 0) {
            return false;
        }

        int oldCombiningAccent = mCombiningAccent;
        if ((result & KeyCharacterMap.COMBINING_ACCENT) != 0) {
            // If entered combining accent previously, write it out:
            if (mCombiningAccent != 0)
                inputCodePoint(event.getDeviceId(), mCombiningAccent, controlDown, leftAltDown);
            mCombiningAccent = result & KeyCharacterMap.COMBINING_ACCENT_MASK;
        } else {
            if (mCombiningAccent != 0) {
                int pendingAccent = mCombiningAccent;
                mCombiningAccent = 0;
                int combinedChar = KeyCharacterMap.getDeadChar(pendingAccent, result);
                if (combinedChar > 0) {
                    result = combinedChar;
                } else {
                    inputCodePoint(event.getDeviceId(), pendingAccent, controlDown, leftAltDown);
                }
            }
            int baseResult = 0;
            if (shiftDown && (controlDown || leftAltDown)) {
                baseResult = event.getUnicodeChar(effectiveMetaState & ~KeyEvent.META_SHIFT_MASK);
                if ((baseResult & KeyCharacterMap.COMBINING_ACCENT) != 0) {
                    baseResult = 0;
                }
            }
            inputCodePoint(event.getDeviceId(), result, controlDown, leftAltDown, shiftDown, baseResult);
        }

        if (mCombiningAccent != oldCombiningAccent) invalidate();

        return true;
    }

    public void inputCodePoint(int eventSource, int codePoint, boolean controlDownFromEvent, boolean leftAltDownFromEvent) {
        inputCodePoint(eventSource, codePoint, controlDownFromEvent, leftAltDownFromEvent, false, 0);
    }

    public void inputCodePoint(int eventSource, int codePoint, boolean controlDownFromEvent, boolean leftAltDownFromEvent, boolean shiftDownFromEvent) {
        inputCodePoint(eventSource, codePoint, controlDownFromEvent, leftAltDownFromEvent, shiftDownFromEvent, 0);
    }

    public void inputCodePoint(int eventSource, int codePoint, boolean controlDownFromEvent, boolean leftAltDownFromEvent, boolean shiftDownFromEvent, int baseCodePoint) {
        if (!mInputEnabled) return;
        if (TERMINAL_VIEW_KEY_LOGGING_ENABLED && mClient != null) {
            mClient.logInfo(LOG_TAG, "inputCodePoint(eventSource=" + eventSource + ", codePoint=" + codePoint + ", controlDownFromEvent=" + controlDownFromEvent + ", leftAltDownFromEvent="
                + leftAltDownFromEvent + ")");
        }

        if (mTermSession == null) return;

        if (mClient != null) mClient.dismissLinkActionMode();

        // Ensure cursor is shown when a key is pressed down like long hold on (arrow) keys
        if (mEmulator != null)
            mEmulator.setCursorBlinkState(true);

        scrollToBottomIfScrolled();

        final boolean controlDown = controlDownFromEvent || (mClient != null && mClient.readControlKey());
        final boolean altDown = leftAltDownFromEvent || (mClient != null && mClient.readAltKey());
        final boolean shiftDown = shiftDownFromEvent || (mClient != null && mClient.readShiftKey());

        if (mClient != null && mClient.onCodePoint(codePoint, controlDown, mTermSession)) return;

        if (mEmulator != null) {
            int kittyFlags = mEmulator.getKittyKeyboardFlags();
            if (kittyFlags != 0) {
                String kittySeq = KeyHandler.getKittyCodePoint(codePoint, baseCodePoint, controlDown, altDown, shiftDown, kittyFlags);
                if (kittySeq != null) {
                    writeToSessionAndMirror(kittySeq);
                    return;
                }
            }
        }

        if (controlDown) {
            if (codePoint >= 'a' && codePoint <= 'z') {
                codePoint = codePoint - 'a' + 1;
            } else if (codePoint >= 'A' && codePoint <= 'Z') {
                codePoint = codePoint - 'A' + 1;
            } else if (codePoint == ' ' || codePoint == '2') {
                codePoint = 0;
            } else if (codePoint == '[' || codePoint == '3') {
                codePoint = 27; // ^[ (Esc)
            } else if (codePoint == '\\' || codePoint == '4') {
                codePoint = 28;
            } else if (codePoint == ']' || codePoint == '5') {
                codePoint = 29;
            } else if (codePoint == '^' || codePoint == '6') {
                codePoint = 30; // control-^
            } else if (codePoint == '_' || codePoint == '7' || codePoint == '/') {
                // "Ctrl-/ sends 0x1f which is equivalent of Ctrl-_ since the days of VT102"
                // - http://apple.stackexchange.com/questions/24261/how-do-i-send-c-that-is-control-slash-to-the-terminal
                codePoint = 31;
            } else if (codePoint == '8') {
                codePoint = 127; // DEL
            }
        }

        if (codePoint > -1) {
            // If not virtual or soft keyboard.
            if (eventSource > KEY_EVENT_SOURCE_SOFT_KEYBOARD) {
                // Work around bluetooth keyboards sending funny unicode characters instead
                // of the more normal ones from ASCII that terminal programs expect - the
                // desire to input the original characters should be low.
                switch (codePoint) {
                    case 0x02DC: // SMALL TILDE.
                        codePoint = 0x007E; // TILDE (~).
                        break;
                    case 0x02CB: // MODIFIER LETTER GRAVE ACCENT.
                        codePoint = 0x0060; // GRAVE ACCENT (`).
                        break;
                    case 0x02C6: // MODIFIER LETTER CIRCUMFLEX ACCENT.
                        codePoint = 0x005E; // CIRCUMFLEX ACCENT (^).
                        break;
                }
            }

            // If left alt, send escape before the code point to make e.g. Alt+B and Alt+F work in readline:
            writeCodePointToSessionAndMirror(altDown, codePoint);
        }
    }

    public interface InputMirror {
        void onMirrorWrite(TerminalSession source, String data);
        void onMirrorCodePoint(TerminalSession source, boolean altDown, int codePoint);
    }

    private InputMirror mInputMirror;

    public void setInputMirror(InputMirror mirror) {
        mInputMirror = mirror;
    }

    void writeToSessionAndMirror(String data) {
        mTermSession.write(data);
        InputMirror mirror = mInputMirror;
        if (mirror != null && data != null) {
            mirror.onMirrorWrite(mTermSession, data);
        }
    }

    private void writeCodePointToSessionAndMirror(boolean altDown, int codePoint) {
        mTermSession.writeCodePoint(altDown, codePoint);
        InputMirror mirror = mInputMirror;
        if (mirror != null) {
            mirror.onMirrorCodePoint(mTermSession, altDown, codePoint);
        }
    }

    /** Input the specified keyCode if applicable and return if the input was consumed. */
    public boolean handleKeyCode(int keyCode, int keyMod) {
        // Ensure cursor is shown when a key is pressed down like long hold on (arrow) keys
        if (mEmulator != null)
            mEmulator.setCursorBlinkState(true);

        if (handleKeyCodeAction(keyCode, keyMod))
            return true;

        if (mTermSession == null) return false;
        TerminalEmulator term = mTermSession.getEmulator();
        if (term == null) return false;
        String code = KeyHandler.getCode(keyCode, keyMod, term.isCursorKeysApplicationMode(), term.isKeypadApplicationMode(), term.getKittyKeyboardFlags());
        if (code == null) return false;
        writeToSessionAndMirror(code);
        return true;
    }

    public boolean handleKeyCodeAction(int keyCode, int keyMod) {
        boolean shiftDown = (keyMod & KeyHandler.KEYMOD_SHIFT) != 0;

        switch (keyCode) {
            case KeyEvent.KEYCODE_PAGE_UP:
            case KeyEvent.KEYCODE_PAGE_DOWN:
                // shift+page_up and shift+page_down should scroll scrollback history instead of
                // scrolling command history or changing pages
                if (shiftDown && mEmulator != null) {
                    long time = SystemClock.uptimeMillis();
                    MotionEvent motionEvent = MotionEvent.obtain(time, time, MotionEvent.ACTION_DOWN, 0, 0, 0);
                    doScroll(motionEvent, keyCode == KeyEvent.KEYCODE_PAGE_UP ? -mEmulator.mRows : mEmulator.mRows);
                    motionEvent.recycle();
                    return true;
                }
        }

       return false;
    }

    /**
     * Called when a key is released in the view.
     *
     * @param keyCode The keycode of the key which was released.
     * @param event   A {@link KeyEvent} describing the event.
     * @return Whether the event was handled.
     */
    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (!mInputEnabled) {
            return super.onKeyUp(keyCode, event);
        }
        if (TERMINAL_VIEW_KEY_LOGGING_ENABLED && mClient != null)
            mClient.logInfo(LOG_TAG, "onKeyUp(keyCode=" + keyCode + ", event=" + event + ")");

        // Do not return for KEYCODE_BACK and send it to the client since user may be trying
        // to exit the activity.
        if (mEmulator == null && keyCode != KeyEvent.KEYCODE_BACK) return true;

        if (mClient != null && mClient.onKeyUp(keyCode, event)) {
            invalidate();
            return true;
        } else if (event.isSystem()) {
            // Let system key events through.
            return super.onKeyUp(keyCode, event);
        }

        return true;
    }

    /**
     * This is called during layout when the size of this view has changed. If you were just added to the view
     * hierarchy, you're called with the old values of 0.
     */
    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        removeCallbacks(mDeferredResizeRunnable);
        if (mEmulator == null || oldw == 0 || oldh == 0 || w != oldw) {
            updateSize();
        } else {
            postDelayed(mDeferredResizeRunnable, RESIZE_DEBOUNCE_MS);
        }
    }

    /** Check if the terminal size in rows and columns should be updated. */
    public void updateSize() {
        updateSize(!mGestureRecognizer.isInProgress());
    }

    private void updateSize(boolean notifyPty) {
        removeCallbacks(mDeferredResizeRunnable);
        int viewWidth = getWidth();
        int viewHeight = getHeight();
        if (viewWidth == 0 || viewHeight == 0 || mTermSession == null
                || mRenderer == null || mRenderer.mFontWidth <= 0f || mRenderer.mFontLineSpacing <= 0) {
            return;
        }

        // Set to 80 and 24 if you want to enable vttest.
        int[] dims = TerminalInputUtils.computeTerminalGridDimensions(
            viewWidth, viewHeight,
            mTerminalPaddingLeft, mTerminalPaddingRight,
            mTerminalPaddingTop, mTerminalPaddingBottom,
            mRenderer.mFontWidth, mRenderer.mFontLineSpacing);
        int newColumns = dims[0];
        int newRows = dims[1];
        int cellWidthPx = dims[2];
        int cellHeightPx = dims[3];

        boolean emulatorNull = (mEmulator == null);
        int oldColumns = emulatorNull ? 0 : mEmulator.mColumns;
        int oldRows = emulatorNull ? 0 : mEmulator.mRows;
        int oldCellWidthPx = emulatorNull ? 0 : mEmulator.getCellWidthPixels();
        int oldCellHeightPx = emulatorNull ? 0 : mEmulator.getCellHeightPixels();
        boolean dimsChanged = emulatorNull || newColumns != oldColumns || newRows != oldRows;
        boolean needsSizeUpdate = TerminalInputUtils.shouldUpdateTerminalSize(
            emulatorNull,
            newColumns, oldColumns,
            newRows, oldRows,
            cellWidthPx, oldCellWidthPx,
            cellHeightPx, oldCellHeightPx);
        boolean effectiveNotifyPty = emulatorNull || notifyPty;

        if (needsSizeUpdate || (effectiveNotifyPty && mHasDeferredPtyResize)) {
            mTermSession.updateSize(newColumns, newRows, cellWidthPx, cellHeightPx, effectiveNotifyPty);
            mHasDeferredPtyResize = !effectiveNotifyPty;
            mEmulator = mTermSession.getEmulator();
            updateEffectiveTapDelay();
            if (dimsChanged) {
                if (mClient != null) mClient.onEmulatorSet();

                if (mTerminalCursorBlinkerRunnable != null)
                    mTerminalCursorBlinkerRunnable.setEmulator(mEmulator);

                int topRow = 0;
                if (mEmulator != null && !mEmulator.isAlternateBufferActive()) {
                    int rowsInHistory = mEmulator.getActiveTranscriptRows();
                    int cachedTopRow = mEmulator.getTopRow();
                    topRow = Math.max(-rowsInHistory, Math.min(0, cachedTopRow));
                }
                setTopRow(topRow);

                scrollTo(0, 0);
            }
            invalidate();
        }
    }

    /** Called by the hosting activity client on lifecycle start/stop to refresh blinkers and redraw. */
    public void onActivityVisibilityChanged(boolean visible) {
        if (visible) {
            syncPowerStateSnapshot();
            markCursorActivity();
            updateDisplayRefreshRate();
            invalidate();
            updateTextBlinkerSchedule();
        } else {
            pauseTransientAnimationsAndTimers();
            trimMemoryOnBackground(true);
        }
    }

    public void trimMemoryOnBackground() {
        trimMemoryOnBackground(false);
    }

    public void trimMemoryOnBackground(boolean aggressive) {
        if (mRenderer != null) {
            mRenderer.trimMemoryOnBackground(aggressive);
        }
        if (aggressive && mEmulator != null) {
            mEmulator.trimMemory(true);
        }
    }

    private void updateTextBlinkerSchedule() {
        if (mRenderer != null && mRenderer.hasVisibleBlinkCells()
                && !mPowerSaveMode
                && isAttachedToWindow()
                && hasWindowFocus()
                && isShown()
                && getWindowVisibility() == View.VISIBLE
                && !shouldPauseCursorBlinkForIdle(mLastCursorActivityUptimeMs, SystemClock.uptimeMillis(), CURSOR_BLINK_IDLE_TIMEOUT_MS)) {
            long desiredIntervalMs = mRenderer.hasVisibleRapidBlinkCells()
                ? RAPID_TEXT_BLINK_INTERVAL_MS
                : SLOW_TEXT_BLINK_INTERVAL_MS;
            if (!mTextBlinkerScheduled || desiredIntervalMs < mScheduledBlinkIntervalMs) {
                if (mTextBlinkerScheduled) {
                    removeCallbacks(mTextBlinkRunnable);
                }
                mTextBlinkerScheduled = true;
                mTextBlinkerActive = true;
                mScheduledBlinkIntervalMs = desiredIntervalMs;
                postDelayed(mTextBlinkRunnable, desiredIntervalMs);
            }
        } else {
            stopTextBlinker();
        }
    }

    private void stopTextBlinker() {
        if (!mTextBlinkerActive && !mTextBlinkerScheduled && mScheduledBlinkIntervalMs == 0L && mTextBlinkTick == 0) {
            return;
        }
        mTextBlinkerScheduled = false;
        mTextBlinkerActive = false;
        mScheduledBlinkIntervalMs = 0L;
        mTextBlinkTick = 0;
        removeCallbacks(mTextBlinkRunnable);
        if (mRenderer != null) {
            mRenderer.setSlowTextBlinkVisible(true);
            mRenderer.setRapidTextBlinkVisible(true);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (mEmulator == null) {
            stopTextBlinker();
            if (mBackgroundAlpha >= 255) {
                canvas.drawColor(0XFF000000);
            } else if (mBackgroundAlpha > 0) {
                canvas.drawColor(mBackgroundAlpha << 24, PorterDuff.Mode.SRC_OVER);
            }
        } else {
            int[] sel = mDefaultSelectors;
            boolean blockSelection = false;
            if (mTextSelectionCursorController != null) {
                mTextSelectionCursorController.getSelectors(sel);
                blockSelection = mTextSelectionCursorController.isBlockSelectionMode();
            }

            if (mRenderer != null) {
                if (mTerminalPaddingLeft != 0 || mTerminalPaddingTop != 0) {
                    canvas.save();
                    canvas.translate(mTerminalPaddingLeft, mTerminalPaddingTop);
                    mRenderer.render(mEmulator, canvas, mTopRow, sel[0], sel[1], sel[2], sel[3], false, blockSelection);
                    drawLinkClickHighlight(canvas);
                    mRenderer.renderCursor(mEmulator, canvas, mTopRow, sel[0], sel[1], sel[2], sel[3]);
                    canvas.restore();
                } else {
                    mRenderer.render(mEmulator, canvas, mTopRow, sel[0], sel[1], sel[2], sel[3], false, blockSelection);
                    drawLinkClickHighlight(canvas);
                    mRenderer.renderCursor(mEmulator, canvas, mTopRow, sel[0], sel[1], sel[2], sel[3]);
                }
            } else {
                if (mBackgroundAlpha >= 255) {
                    canvas.drawColor(0XFF000000);
                } else if (mBackgroundAlpha > 0) {
                    canvas.drawColor(mBackgroundAlpha << 24, PorterDuff.Mode.SRC_OVER);
                }
            }

            renderTextSelection();
            drawCustomScrollbar(canvas);
            drawEdgeEffects(canvas);
            drawOscProgressBar(canvas);
            updateTextBlinkerSchedule();
            updateRequestedFrameRateHint();
        }
    }

    static long computeFrameIntervalMs(float refreshRateHz) {
        if (!Float.isFinite(refreshRateHz) || refreshRateHz < 24f || refreshRateHz > 360f) {
            return 16L;
        }
        return Math.max(4L, Math.min(33L, (long) Math.floor(1000.0 / refreshRateHz)));
    }

    static long computeEffectiveFrameIntervalMs(float refreshRateHz, boolean powerSaveMode, int thermalStatus) {
        long displayMs = computeFrameIntervalMs(refreshRateHz);
        // Cap bulk PTY output bursts at <=60 FPS on high-Hz panels; interactive typing & scrolling keep full responsiveness.
        long intervalMs = Math.max(16L, displayMs);
        if (thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE) {
            intervalMs = Math.max(intervalMs, 50L);
        } else if (powerSaveMode || thermalStatus >= PowerManager.THERMAL_STATUS_MODERATE) {
            intervalMs = Math.max(intervalMs, 33L);
        }
        return Math.max(4L, Math.min(100L, intervalMs));
    }

    static boolean shouldPauseCursorBlinkForIdle(long lastActivityUptimeMs, long nowUptimeMs, long timeoutMs) {
        return lastActivityUptimeMs > 0L && (nowUptimeMs - lastActivityUptimeMs) >= timeoutMs;
    }

    private Handler getMainHandler() {
        if (mMainHandler == null) {
            mMainHandler = new Handler(Looper.getMainLooper());
        }
        return mMainHandler;
    }

    private void syncPowerStateSnapshot() {
        if (mPowerManager == null) {
            mPowerManager = (PowerManager) getContext().getSystemService(Context.POWER_SERVICE);
        }
        if (mPowerManager == null) return;
        try {
            mPowerSaveMode = mPowerManager.isPowerSaveMode();
        } catch (RuntimeException ignored) {
            mPowerSaveMode = false;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            mThermalStatus = Api29ThermalHelper.getCurrentThermalStatus(mPowerManager);
        }
    }

    private void onPowerStateChanged() {
        updateDisplayRefreshRate();
        updateRequestedFrameRateHint();
        if (mPowerSaveMode) {
            stopTerminalCursorBlinker();
            stopTextBlinker();
            if (mEmulator != null) {
                mEmulator.setCursorBlinkingEnabled(false);
                mEmulator.setCursorBlinkState(true);
            }
            invalidate();
        } else {
            if (canRunCursorBlinker()) {
                markCursorActivity();
                setTerminalCursorBlinkerState(true, true);
            }
            updateTextBlinkerSchedule();
        }
    }

    private void registerPowerStateListeners() {
        syncPowerStateSnapshot();
        Context ctx = getContext();
        if (mPowerSaveReceiver == null && ctx != null) {
            mPowerSaveReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    if (PowerManager.ACTION_POWER_SAVE_MODE_CHANGED.equals(intent != null ? intent.getAction() : null)) {
                        boolean prev = mPowerSaveMode;
                        syncPowerStateSnapshot();
                        if (prev != mPowerSaveMode) {
                            onPowerStateChanged();
                        }
                    }
                }
            };
            IntentFilter filter = new IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED);
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    ctx.registerReceiver(mPowerSaveReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
                } else {
                    ctx.registerReceiver(mPowerSaveReceiver, filter);
                }
            } catch (RuntimeException ignored) {
                mPowerSaveReceiver = null;
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && mPowerManager != null && mThermalStatusListener == null) {
            mThermalStatusListener = Api29ThermalHelper.registerListener(mPowerManager, status -> {
                if (status != mThermalStatus) {
                    mThermalStatus = status;
                    getMainHandler().post(() -> {
                        updateDisplayRefreshRate();
                        updateRequestedFrameRateHint();
                    });
                }
            });
        }
    }

    private void unregisterPowerStateListeners() {
        Context ctx = getContext();
        if (mPowerSaveReceiver != null && ctx != null) {
            try {
                ctx.unregisterReceiver(mPowerSaveReceiver);
            } catch (IllegalArgumentException ignored) {
            }
            mPowerSaveReceiver = null;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && mPowerManager != null && mThermalStatusListener != null) {
            Api29ThermalHelper.unregisterListener(mPowerManager, mThermalStatusListener);
            mThermalStatusListener = null;
        }
    }

    private void updateRequestedFrameRateHint() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            return;
        }
        boolean linkAnimating = mLinkAnimActive && (mLinkAnimProgress < 1f || mLinkAnimFadingOut);
        boolean highMotion = !mScroller.isFinished()
            || mDraggingScrollbar
            || mDraggingAltEdgeScroll
            || linkAnimating
            || mScaleFrameScheduled
            || !mTopEdgeEffect.isFinished()
            || !mBottomEdgeEffect.isFinished();
        float target = Api35FrameRateHelper.resolveCategory(mPowerSaveMode, highMotion);
        if (Float.compare(target, mLastRequestedFrameRateCategory) != 0) {
            mLastRequestedFrameRateCategory = target;
            Api35FrameRateHelper.apply(this, target);
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private static final class Api29ThermalHelper {
        interface StatusCallback {
            void onChanged(int status);
        }

        static int getCurrentThermalStatus(PowerManager pm) {
            try {
                return pm.getCurrentThermalStatus();
            } catch (RuntimeException ignored) {
                return 0;
            }
        }

        static Object registerListener(PowerManager pm, StatusCallback callback) {
            PowerManager.OnThermalStatusChangedListener listener = callback::onChanged;
            try {
                pm.addThermalStatusListener(listener);
                return listener;
            } catch (RuntimeException ignored) {
                return null;
            }
        }

        static void unregisterListener(PowerManager pm, Object listenerObj) {
            if (listenerObj instanceof PowerManager.OnThermalStatusChangedListener) {
                try {
                    pm.removeThermalStatusListener((PowerManager.OnThermalStatusChangedListener) listenerObj);
                } catch (RuntimeException ignored) {
                }
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    static final class Api35FrameRateHelper {
        static float resolveCategory(boolean powerSaveMode, boolean highMotion) {
            if (highMotion) {
                return powerSaveMode
                    ? View.REQUESTED_FRAME_RATE_CATEGORY_NORMAL
                    : View.REQUESTED_FRAME_RATE_CATEGORY_HIGH;
            }
            return View.REQUESTED_FRAME_RATE_CATEGORY_DEFAULT;
        }

        static void apply(View view, float category) {
            view.setRequestedFrameRate(category);
        }
    }

    @SuppressWarnings("deprecation")
    private void updateDisplayRefreshRate() {
        Display display = getDisplay();
        if (display == null) {
            WindowManager wm = (WindowManager) getContext().getSystemService(Context.WINDOW_SERVICE);
            if (wm != null) {
                display = wm.getDefaultDisplay();
            }
        }
        if (display == null) return;
        long frameMs = computeEffectiveFrameIntervalMs(display.getRefreshRate(), mPowerSaveMode, mThermalStatus);
        if (frameMs != mDisplayFrameIntervalMs || !mDisplayRefreshSynced) {
            mDisplayRefreshSynced = true;
            mDisplayFrameIntervalMs = frameMs;
            TerminalEmulator.setDisplayFrameIntervalMs((int) frameMs);
        }
    }

    private void registerDisplayRefreshListener() {
        if (mDisplayListener != null) return;
        DisplayManager dm = (DisplayManager) getContext().getSystemService(Context.DISPLAY_SERVICE);
        if (dm == null) return;
        mDisplayManager = dm;
        mDisplayListener = new DisplayManager.DisplayListener() {
            @Override
            public void onDisplayAdded(int displayId) {}

            @Override
            public void onDisplayRemoved(int displayId) {}

            @Override
            public void onDisplayChanged(int displayId) {
                Display d = getDisplay();
                if (d == null || d.getDisplayId() == displayId) {
                    updateDisplayRefreshRate();
                }
            }
        };
        dm.registerDisplayListener(mDisplayListener, getMainHandler());
    }

    private void unregisterDisplayRefreshListener() {
        if (mDisplayManager != null && mDisplayListener != null) {
            mDisplayManager.unregisterDisplayListener(mDisplayListener);
        }
        mDisplayListener = null;
        mDisplayManager = null;
    }

    public void triggerLinkClickAnimation(@Nullable TerminalEmulator.LinkTarget target, float tapX, boolean holdWhileMenuOpen) {
        if (target == null) return;
        removeCallbacks(mLinkHighlightAnimRunnable);
        mLinkAnimIsUrl = (target.kind == TerminalEmulator.LinkTarget.KIND_URL);
        mLinkAnimStartCol = target.startCol;
        mLinkAnimStartRow = target.startRow;
        mLinkAnimEndCol = target.endCol;
        mLinkAnimEndRow = target.endRow;
        mLinkAnimTapX = Math.max(0f, tapX - mTerminalPaddingLeft);
        mLinkAnimActive = true;
        mLinkAnimHold = holdWhileMenuOpen;
        mLinkAnimFadingOut = false;
        mLinkAnimStartUptimeMs = SystemClock.uptimeMillis();
        mLinkAnimProgress = 0.08f;
        mLinkAnimAlpha = 0.12f;
        if (mGestureHapticEnabled) {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        }
        invalidate();
        postOnAnimation(mLinkHighlightAnimRunnable);
    }

    public void clearLinkClickHighlight() {
        if (!mLinkAnimActive || mLinkAnimFadingOut) return;
        mLinkAnimFadingOut = true;
        mLinkAnimProgress = 1f;
        mLinkAnimFadeStartUptimeMs = SystemClock.uptimeMillis();
        removeCallbacks(mLinkHighlightAnimRunnable);
        postOnAnimation(mLinkHighlightAnimRunnable);
    }

    private void stopLinkClickHighlightImmediately() {
        removeCallbacks(mLinkHighlightAnimRunnable);
        mLinkAnimActive = false;
        mLinkAnimHold = false;
        mLinkAnimFadingOut = false;
        mLinkAnimAlpha = 0f;
        mLinkAnimProgress = 0f;
    }

    private void drawLinkClickHighlight(Canvas canvas) {
        if (!mLinkAnimActive || mLinkAnimAlpha <= 0.001f || mEmulator == null || mRenderer == null) return;
        int columns = mEmulator.mColumns;
        int rows = mEmulator.mRows;
        if (columns <= 0 || rows <= 0 || mRenderer.mFontWidth <= 0f || mRenderer.mFontLineSpacing <= 0) return;

        int firstVisible = Math.max(mTopRow, mLinkAnimStartRow);
        int lastVisible = Math.min(mTopRow + rows - 1, mLinkAnimEndRow);
        if (firstVisible > lastVisible) return;

        int[] palette = mEmulator.mColors.mCurrentColors;
        int bg = palette[com.termux.terminal.TextStyle.COLOR_INDEX_BACKGROUND];
        int accent;
        if (mLinkAnimIsUrl) {
            accent = TerminalRenderer.resolveLinkColor(bg, palette);
        } else {
            accent = (palette.length >= 15) ? (palette[14] | 0xFF000000) : 0xFF39C5CF;
        }
        int rgb = accent & 0x00FFFFFF;
        int fillAlpha = Math.max(0, Math.min(255, Math.round(255f * mLinkAnimAlpha)));
        int underlineAlpha = Math.max(0, Math.min(255, Math.round(255f * Math.min(0.9f, mLinkAnimAlpha * 3.5f))));
        mLinkHighlightPaint.setStyle(Paint.Style.FILL);
        mLinkHighlightPaint.setColor(rgb | (fillAlpha << 24));
        mLinkGlowUnderlinePaint.setStyle(Paint.Style.FILL);
        mLinkGlowUnderlinePaint.setColor(rgb | (underlineAlpha << 24));

        float padX = mRenderer.mFontWidth * 0.15f;
        float radius = Math.max(4f, mRenderer.mFontLineSpacing * 0.18f);
        float underlineH = Math.max(2f, mRenderer.mFontLineSpacing * 0.09f);

        for (int row = firstVisible; row <= lastVisible; row++) {
            int rowStartCol = (row == mLinkAnimStartRow) ? Math.max(0, mLinkAnimStartCol) : 0;
            int rowEndCol = (row == mLinkAnimEndRow) ? Math.min(columns - 1, mLinkAnimEndCol) : (columns - 1);
            if (rowEndCol < rowStartCol) continue;

            float spanLeft = Math.max(0f, rowStartCol * mRenderer.mFontWidth - padX);
            float spanRight = (rowEndCol + 1) * mRenderer.mFontWidth + padX;
            float spanWidth = spanRight - spanLeft;
            if (spanWidth <= 0f) continue;

            float originX = (mLinkAnimTapX >= spanLeft && mLinkAnimTapX <= spanRight)
                ? mLinkAnimTapX
                : (spanLeft + spanWidth * 0.5f);
            float curLeft = originX - (originX - spanLeft) * mLinkAnimProgress;
            float curRight = originX + (spanRight - originX) * mLinkAnimProgress;
            float cellTop = (row - mTopRow) * mRenderer.mFontLineSpacing;
            float cellBottom = cellTop + mRenderer.mFontLineSpacing;

            mLinkHighlightRect.set(curLeft, cellTop, curRight, cellBottom);
            canvas.drawRoundRect(mLinkHighlightRect, radius, radius, mLinkHighlightPaint);
            canvas.drawRect(curLeft, cellBottom - underlineH, curRight, cellBottom, mLinkGlowUnderlinePaint);
        }
    }

    private void drawCustomScrollbar(Canvas canvas) {
        if (mEmulator == null || mScrollbarAlpha <= 0f) return;

        int trackTop = mTerminalPaddingTop;
        int trackBottom = getHeight() - mTerminalPaddingBottom;
        int trackHeight = trackBottom - trackTop;
        if (trackHeight <= 0) return;

        float thumbTop;
        float thumbH;
        boolean dragging = mDraggingScrollbar || mDraggingAltEdgeScroll;
        if (mEmulator.isAlternateBufferActive()) {
            if (!mDraggingAltEdgeScroll) return;
            thumbH = Math.min(trackHeight, Math.max(mScrollbarThumbWidthPx * 8f, trackHeight * 0.12f));
            thumbTop = Math.max(trackTop, Math.min(trackBottom - thumbH, mAltEdgeThumbY - thumbH * 0.5f));
        } else {
            int histRows = mEmulator.getActiveTranscriptRows();
            if (histRows <= 0) return;
            int totalRows = histRows + mEmulator.mRows;
            thumbH = Math.max(mScrollbarThumbWidthPx * 6f, trackHeight * ((float) mEmulator.mRows / Math.max(1, totalRows)));
            thumbH = Math.min(trackHeight, thumbH);
            float frac = 1f - ((float) (-mTopRow) / histRows);
            frac = Math.max(0f, Math.min(1f, frac));
            thumbTop = trackTop + frac * (trackHeight - thumbH);
        }

        float right = getWidth() - mScrollbarMarginPx;
        float left = right - (dragging ? mScrollbarThumbWidthPx * 1.4f : mScrollbarThumbWidthPx);

        int fg = mEmulator.mColors.mCurrentColors[com.termux.terminal.TextStyle.COLOR_INDEX_FOREGROUND];
        int alphaInt = Math.round(255f * (dragging ? 0.85f : mScrollbarAlpha));
        mScrollbarPaint.setColor((fg & 0x00FFFFFF) | (alphaInt << 24));
        mScrollbarRect.set(left, thumbTop, right, thumbTop + thumbH);
        float radius = (right - left) * 0.5f;
        canvas.drawRoundRect(mScrollbarRect, radius, radius, mScrollbarPaint);
    }

    public TerminalSession getCurrentSession() {
        return mTermSession;
    }

    private CharSequence getText() {
        if (mEmulator == null) return "";
        return mEmulator.getSelectedText(0, mTopRow, mEmulator.mColumns - 1, mTopRow + mEmulator.mRows - 1);
    }

    public int getCursorX(float x) {
        if (mRenderer == null || mRenderer.mFontWidth <= 0f) return 0;
        int col = (int) Math.floor((x - mTerminalPaddingLeft) / mRenderer.mFontWidth);
        if (mEmulator != null) {
            col = Math.max(0, Math.min(mEmulator.mColumns - 1, col));
        }
        return col;
    }

    public int getCursorY(float y) {
        if (mRenderer == null || mRenderer.mFontLineSpacing <= 0) return mTopRow;
        return (int) Math.floor((y - mTerminalPaddingTop) / mRenderer.mFontLineSpacing) + mTopRow;
    }

    public int getPointX(int cx) {
        if (mEmulator != null && cx > mEmulator.mColumns) {
            cx = mEmulator.mColumns;
        }
        float fontWidth = (mRenderer != null) ? mRenderer.mFontWidth : 0f;
        return Math.round(cx * fontWidth) + mTerminalPaddingLeft;
    }

    public int getPointY(int cy) {
        int lineSpacing = (mRenderer != null) ? mRenderer.mFontLineSpacing : 0;
        return Math.round((cy - mTopRow) * lineSpacing) + mTerminalPaddingTop;
    }

    public int getTopRow() {
        return mTopRow;
    }

    public void setTopRow(int topRow) {
        setTopRow(topRow, true);
    }

    public void setTopRow(int topRow, boolean updateEmulator) {
        if (updateEmulator && mEmulator != null) {
            mEmulator.setTopRow(topRow);
            mTopRow = mEmulator.getCachedTopRow();
        } else {
            mTopRow = topRow;
        }
    }



    /**
     * Define functions required for AutoFill API
     */
    @RequiresApi(api = Build.VERSION_CODES.O)
    @Override
    public void autofill(AutofillValue value) {
        if (value != null && value.isText() && mTermSession != null) {
            mTermSession.write(value.getTextValue().toString());
        }

        resetAutoFill();
    }

    @RequiresApi(api = Build.VERSION_CODES.O)
    @Override
    public int getAutofillType() {
        return mAutoFillType;
    }

    @RequiresApi(api = Build.VERSION_CODES.O)
    @Override
    public String[] getAutofillHints() {
        return mAutoFillHints;
    }

    @RequiresApi(api = Build.VERSION_CODES.O)
    @Override
    public AutofillValue getAutofillValue() {
        return AutofillValue.forText("");
    }

    @RequiresApi(api = Build.VERSION_CODES.O)
    @Override
    public int getImportantForAutofill() {
        return mAutoFillImportance;
    }

    @RequiresApi(api = Build.VERSION_CODES.O)
    private synchronized void resetAutoFill() {
        // Restore none type so that AutoFill UI isn't shown anymore.
        mAutoFillType = AUTOFILL_TYPE_NONE;
        mAutoFillImportance = IMPORTANT_FOR_AUTOFILL_NO;
        mAutoFillHints = new String[0];
    }

    public AutofillManager getAutoFillManagerService() {
        try {
            Context context = getContext();
            if (context == null) return null;
            return context.getSystemService(AutofillManager.class);
        } catch (Exception e) {
            if (mClient != null) mClient.logStackTraceWithMessage(LOG_TAG, "Failed to get AutofillManager service", e);
            return null;
        }
    }

    public boolean isAutoFillEnabled() {
        try {
            AutofillManager autofillManager = getAutoFillManagerService();
            return autofillManager != null && autofillManager.isEnabled();
        } catch (Exception e) {
            if (mClient != null) mClient.logStackTraceWithMessage(LOG_TAG, "Failed to check if Autofill is enabled", e);
            return false;
        }
    }

    public synchronized void requestAutoFillUsername() {
        requestAutoFill(new String[]{View.AUTOFILL_HINT_USERNAME});
    }

    public synchronized void requestAutoFillPassword() {
        requestAutoFill(new String[]{View.AUTOFILL_HINT_PASSWORD});
    }

    public synchronized void requestAutoFill(String[] autoFillHints) {
        if (autoFillHints == null || autoFillHints.length < 1) return;

        try {
            AutofillManager autofillManager = getAutoFillManagerService();
            if (autofillManager != null && autofillManager.isEnabled()) {
                // Update type that will be returned by `getAutofillType()` so that AutoFill UI is shown.
                mAutoFillType = AUTOFILL_TYPE_TEXT;
                // Update importance that will be returned by `getImportantForAutofill()` so that
                // AutoFill considers the view as important.
                mAutoFillImportance = IMPORTANT_FOR_AUTOFILL_YES;
                // Update hints that will be returned by `getAutofillHints()` for which to show AutoFill UI.
                mAutoFillHints = autoFillHints;
                autofillManager.requestAutofill(this);
            }
        } catch (Exception e) {
            if (mClient != null) mClient.logStackTraceWithMessage(LOG_TAG, "Failed to request Autofill", e);
        }
    }

    public synchronized void cancelRequestAutoFill() {
        if (mAutoFillType == AUTOFILL_TYPE_NONE) return;

        try {
            AutofillManager autofillManager = getAutoFillManagerService();
            if (autofillManager != null && autofillManager.isEnabled()) {
                resetAutoFill();
                autofillManager.cancel();
            }
        } catch (Exception e) {
            if (mClient != null) mClient.logStackTraceWithMessage(LOG_TAG, "Failed to cancel Autofill request", e);
        }
    }





    /**
     * Set terminal cursor blinker rate. It must be between {@link #TERMINAL_CURSOR_BLINK_RATE_MIN}
     * and {@link #TERMINAL_CURSOR_BLINK_RATE_MAX}, otherwise it will be disabled.
     *
     * The {@link #setTerminalCursorBlinkerState(boolean, boolean)} must be called after this
     * for changes to take effect if not disabling.
     *
     * @param blinkRate The value to set.
     * @return Returns {@code true} if setting blinker rate was successfully set, otherwise [@code false}.
     */
    public synchronized boolean setTerminalCursorBlinkerRate(int blinkRate) {
        boolean result;

        // If cursor blinking rate is not valid
        if (blinkRate != 0 && (blinkRate < TERMINAL_CURSOR_BLINK_RATE_MIN || blinkRate > TERMINAL_CURSOR_BLINK_RATE_MAX)) {
            if (mClient != null) mClient.logError(LOG_TAG, "The cursor blink rate must be in between " + TERMINAL_CURSOR_BLINK_RATE_MIN + "-" + TERMINAL_CURSOR_BLINK_RATE_MAX + ": " + blinkRate);
            mTerminalCursorBlinkerRate = 0;
            result = false;
        } else {
            if (mClient != null) mClient.logVerbose(LOG_TAG, "Setting cursor blinker rate to " + blinkRate);
            mTerminalCursorBlinkerRate = blinkRate;
            result = true;
        }

        if (mTerminalCursorBlinkerRate == 0) {
            if (mClient != null) mClient.logVerbose(LOG_TAG, "Cursor blinker disabled");
            stopTerminalCursorBlinker();
            if (mEmulator != null) {
                mEmulator.setCursorBlinkingEnabled(false);
                mEmulator.setCursorBlinkState(true);
            }
            invalidate();
        }

        return result;
    }

    /**
     * Sets whether cursor blinker should be started or stopped. Cursor blinker will only be
     * started if {@link #mTerminalCursorBlinkerRate} does not equal 0 and is between
     * {@link #TERMINAL_CURSOR_BLINK_RATE_MIN} and {@link #TERMINAL_CURSOR_BLINK_RATE_MAX}.
     *
     * This should be called when the view holding this activity is resumed or stopped so that
     * cursor blinker does not run when activity is not visible. If you call this on onResume()
     * to start cursor blinking, then ensure that {@link #mEmulator} is set, otherwise wait for the
     * {@link TerminalViewClient#onEmulatorSet()} event after calling {@link #attachSession(TerminalSession)}
     * for the first session added in the activity since blinking will not start if {@link #mEmulator}
     * is not set, like if activity is started again after exiting it with double back press. Do not
     * call this directly after {@link #attachSession(TerminalSession)} since {@link #updateSize()}
     * may return without setting {@link #mEmulator} since width/height may be 0. Its called again in
     * {@link #onSizeChanged(int, int, int, int)}. Calling on onResume() if emulator is already set
     * is necessary, since onEmulatorSet() may not be called after activity is started after device
     * display timeout with double tap and not power button.
     *
     * It should also be called on the
     * {@link com.termux.terminal.TerminalSessionClient#onTerminalCursorStateChange(boolean)}
     * callback when cursor is enabled or disabled so that blinker is disabled if cursor is not
     * to be shown. It should also be checked if activity is visible if blinker is to be started
     * before calling this.
     *
     * It should also be called after terminal is reset with {@link TerminalSession#reset()} in case
     * cursor blinker was disabled before reset due to call to
     * {@link com.termux.terminal.TerminalSessionClient#onTerminalCursorStateChange(boolean)}.
     *
     * How cursor blinker starting works is by registering a {@link Runnable} with the looper of
     * the main thread of the app which when run, toggles the cursor blinking state and re-registers
     * itself to be called with the delay set by {@link #mTerminalCursorBlinkerRate}. When cursor
     * blinking needs to be disabled, we just cancel any callbacks registered. We don't run our own
     * "thread" and let the thread for the main looper do the work for us, whose usage is also
     * required to update the UI, since it also handles other calls to update the UI as well based
     * on a queue.
     *
     * Note that when moving cursor in text editors like nano, the cursor state is quickly
     * toggled `-> off -> on`, which would call this very quickly sequentially. So that if cursor
     * is moved 2 or more times quickly, like long hold on arrow keys, it would trigger
     * `-> off -> on -> off -> on -> ...`, and the "on" callback at index 2 is automatically
     * cancelled by next "off" callback at index 3 before getting a chance to be run. For this case
     * we log only if {@link #TERMINAL_VIEW_KEY_LOGGING_ENABLED} is enabled, otherwise would clutter
     * the log. We don't start the blinking with a delay to immediately show cursor in case it was
     * previously not visible.
     *
     * @param start If cursor blinker should be started or stopped.
     * @param startOnlyIfCursorEnabled If set to {@code true}, then it will also be checked if the
     *                                 cursor is even enabled by {@link TerminalEmulator} before
     *                                 starting the cursor blinker.
     */
    public synchronized void setTerminalCursorBlinkerState(boolean start, boolean startOnlyIfCursorEnabled) {
        if (start) {
            if (mEmulator == null) {
                stopTerminalCursorBlinker();
                return;
            }
            if (mTerminalCursorBlinkerRate < TERMINAL_CURSOR_BLINK_RATE_MIN || mTerminalCursorBlinkerRate > TERMINAL_CURSOR_BLINK_RATE_MAX) {
                stopTerminalCursorBlinker();
                mEmulator.setCursorBlinkingEnabled(false);
                mEmulator.setCursorBlinkState(true);
                invalidate();
                return;
            }
            if (startOnlyIfCursorEnabled && !mEmulator.isCursorEnabled()) {
                if (TERMINAL_VIEW_KEY_LOGGING_ENABLED && mClient != null)
                    mClient.logVerbose(LOG_TAG, "Ignoring call to start cursor blinker since cursor is not enabled");
                stopTerminalCursorBlinker();
                mEmulator.setCursorBlinkingEnabled(false);
                mEmulator.setCursorBlinkState(true);
                invalidate();
                return;
            }
            if (mCursorBlinkerRunning && mTerminalCursorBlinkerRunnable != null
                    && mTerminalCursorBlinkerRunnable.mEmulator == mEmulator
                    && mTerminalCursorBlinkerRunnable.mBlinkRate == mTerminalCursorBlinkerRate) {
                mEmulator.setCursorBlinkingEnabled(true);
                resetCursorBlinker();
                return;
            }
        }

        // Stop any existing cursor blinker callbacks
        stopTerminalCursorBlinker();

        if (mEmulator == null) return;

        mEmulator.setCursorBlinkingEnabled(false);
        mEmulator.setCursorBlinkState(true);

        if (start) {
            // Start cursor blinker runnable
            if (mPowerSaveMode || !canRunCursorBlinker()) {
                mEmulator.setCursorBlinkingEnabled(false);
                mEmulator.setCursorBlinkState(true);
                invalidate();
                return;
            }
            mCursorBlinkPausedForIdle = false;
            if (mLastCursorActivityUptimeMs <= 0L) {
                mLastCursorActivityUptimeMs = SystemClock.uptimeMillis();
            }
            if (TERMINAL_VIEW_KEY_LOGGING_ENABLED && mClient != null)
                mClient.logVerbose(LOG_TAG, "Starting cursor blinker with the blink rate " + mTerminalCursorBlinkerRate);
            mTerminalCursorBlinkerHandler = getMainHandler();
            mTerminalCursorBlinkerRunnable = new TerminalCursorBlinkerRunnable(mEmulator, mTerminalCursorBlinkerRate);
            mCursorBlinkerRunning = true;
            mEmulator.setCursorBlinkingEnabled(true);
            mTerminalCursorBlinkerRunnable.run();
        } else {
            invalidate();
        }
    }

    /**
     * Cancel the terminal cursor blinker callbacks
     */
    private synchronized void stopTerminalCursorBlinker() {
        mCursorBlinkerRunning = false;
        mCursorBlinkCallbackPending = false;
        if (mTerminalCursorBlinkerHandler != null && mTerminalCursorBlinkerRunnable != null) {
            if (TERMINAL_VIEW_KEY_LOGGING_ENABLED && mClient != null)
                mClient.logVerbose(LOG_TAG, "Stopping cursor blinker");
            mTerminalCursorBlinkerHandler.removeCallbacks(mTerminalCursorBlinkerRunnable);
        }
        if (mTerminalCursorBlinkerRunnable != null) {
            mTerminalCursorBlinkerRunnable.setEmulator(null);
            mTerminalCursorBlinkerRunnable = null;
        }
    }

    private void markCursorActivity() {
        mLastCursorActivityUptimeMs = SystemClock.uptimeMillis();
        if (mCursorBlinkPausedForIdle && mTerminalCursorBlinkerRate >= TERMINAL_CURSOR_BLINK_RATE_MIN && canRunCursorBlinker()) {
            mCursorBlinkPausedForIdle = false;
            setTerminalCursorBlinkerState(true, true);
        }
    }

    /**
     * Postpone cursor blink and keep it solid visible while user is typing or terminal is receiving output.
     */
    public synchronized void resetCursorBlinker() {
        markCursorActivity();
        if (mCursorBlinkerRunning && mTerminalCursorBlinkerHandler != null && mTerminalCursorBlinkerRunnable != null
                && mTerminalCursorBlinkerRate > 0 && hasWindowFocus() && isShown() && !mPowerSaveMode) {
            if (!mTerminalCursorBlinkerRunnable.mCursorVisible) {
                mTerminalCursorBlinkerRunnable.mCursorVisible = true;
                if (mEmulator != null) {
                    mEmulator.setCursorBlinkState(true);
                }
                invalidate();
                mTerminalCursorBlinkerHandler.removeCallbacks(mTerminalCursorBlinkerRunnable);
                mTerminalCursorBlinkerHandler.postDelayed(mTerminalCursorBlinkerRunnable, mTerminalCursorBlinkerRate);
                mCursorBlinkCallbackPending = true;
            } else if (!mCursorBlinkCallbackPending) {
                mTerminalCursorBlinkerHandler.postDelayed(mTerminalCursorBlinkerRunnable, mTerminalCursorBlinkerRate);
                mCursorBlinkCallbackPending = true;
            }
        }
    }

    private boolean canRunCursorBlinker() {
        return mInputEnabled
            && !mPowerSaveMode
            && hasWindowFocus()
            && isShown()
            && getWindowVisibility() == View.VISIBLE
            && (!isFocusable() || hasFocus());
    }

    @Override
    protected void onFocusChanged(boolean gainFocus, int direction, @Nullable Rect previouslyFocusedRect) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect);
        if (gainFocus && canRunCursorBlinker()) {
            markCursorActivity();
            invalidate();
            setTerminalCursorBlinkerState(true, true);
        } else if (!gainFocus) {
            stopTerminalCursorBlinker();
            if (mEmulator != null) {
                mEmulator.setCursorBlinkState(true);
                invalidate();
            }
        }
        if (mEmulator != null && mInputEnabled) {
            mEmulator.sendFocusEvent(gainFocus && hasWindowFocus());
        }
    }

    @Override
    public void onScreenStateChanged(int screenState) {
        super.onScreenStateChanged(screenState);
        if (screenState == SCREEN_STATE_OFF) {
            pauseTransientAnimationsAndTimers();
            stopTerminalCursorBlinker();
            if (mEmulator != null) {
                mEmulator.setCursorBlinkState(true);
            }
        } else if (screenState == SCREEN_STATE_ON && isShown() && getWindowVisibility() == View.VISIBLE && hasWindowFocus()) {
            markCursorActivity();
            updateDisplayRefreshRate();
            invalidate();
            if (canRunCursorBlinker()) {
                setTerminalCursorBlinkerState(true, true);
            }
            updateTextBlinkerSchedule();
        }
    }

    private void pauseTransientAnimationsAndTimers() {
        stopTextBlinker();
        mFlingRunnable.stop();
        if (!mScroller.isFinished()) {
            mScroller.abortAnimation();
        }
        removeCallbacks(mScrollbarFadeRunnable);
        removeCallbacks(mScrollbarFadeStepRunnable);
        mScrollbarAlpha = 0f;
        stopLinkClickHighlightImmediately();
        removeCallbacks(mApplyPendingTextSizeRunnable);
        mScaleFrameScheduled = false;
        mPendingTextSize = -1;
        removeCallbacks(mDeferredResizeRunnable);
        mTopEdgeEffect.finish();
        mBottomEdgeEffect.finish();
        if (mTextSelectionCursorController != null) {
            mTextSelectionCursorController.stopAutoScroll();
        }
        resetTransientTouchState();
        updateRequestedFrameRateHint();
    }

    @Override
    public void onWindowFocusChanged(boolean hasWindowFocus) {
        super.onWindowFocusChanged(hasWindowFocus);
        if (hasWindowFocus) {
            markCursorActivity();
            invalidate();
            if (canRunCursorBlinker()) {
                setTerminalCursorBlinkerState(true, true);
            } else {
                stopTerminalCursorBlinker();
            }
            updateTextBlinkerSchedule();
        } else {
            stopTerminalCursorBlinker();
            pauseTransientAnimationsAndTimers();
            if (mEmulator != null) {
                mEmulator.setCursorBlinkState(true);
            }
        }
        if (mEmulator != null && mInputEnabled) {
            mEmulator.sendFocusEvent(hasWindowFocus && hasFocus());
        }
    }

    private void updateSessionForegroundState(boolean foreground) {
        if (!foreground && mClient != null && !mClient.shouldSetSessionBackground()) {
            return;
        }
        if (mTermSession != null && mTermSession.isForeground() != foreground) {
            mTermSession.setForeground(foreground);
        }
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        boolean visible = (visibility == View.VISIBLE) && isShown() && getWindowVisibility() == View.VISIBLE;
        if (visible) {
            markCursorActivity();
            updateDisplayRefreshRate();
            invalidate();
            if (canRunCursorBlinker()) {
                setTerminalCursorBlinkerState(true, true);
            } else {
                stopTerminalCursorBlinker();
            }
            updateTextBlinkerSchedule();
        } else {
            stopTerminalCursorBlinker();
            pauseTransientAnimationsAndTimers();
            trimMemoryOnBackground(false);
        }
        updateSessionForegroundState(visible);
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        boolean visible = (visibility == View.VISIBLE) && isShown();
        if (visible) {
            markCursorActivity();
            updateDisplayRefreshRate();
            invalidate();
            if (canRunCursorBlinker()) {
                setTerminalCursorBlinkerState(true, true);
            } else {
                stopTerminalCursorBlinker();
            }
            updateTextBlinkerSchedule();
        } else {
            stopTerminalCursorBlinker();
            pauseTransientAnimationsAndTimers();
            trimMemoryOnBackground(false);
        }
        updateSessionForegroundState(visible);
    }

    private class TerminalCursorBlinkerRunnable implements Runnable {

        private TerminalEmulator mEmulator;
        private final int mBlinkRate;

        // Initialize with false so that initial blink state is visible after toggling
        boolean mCursorVisible = false;

        public TerminalCursorBlinkerRunnable(TerminalEmulator emulator, int blinkRate) {
            mEmulator = emulator;
            mBlinkRate = blinkRate;
        }

        public void setEmulator(TerminalEmulator emulator) {
            synchronized (TerminalView.this) {
                mEmulator = emulator;
            }
        }

        public void run() {
            synchronized (TerminalView.this) {
                mCursorBlinkCallbackPending = false;
                if (!mCursorBlinkerRunning) return;
                if (mEmulator == null || !mEmulator.isCursorEnabled() || !isAttachedToWindow()
                        || !isShown() || !hasWindowFocus() || getWindowVisibility() != View.VISIBLE) {
                    mCursorBlinkerRunning = false;
                    if (mEmulator != null && !mCursorVisible) {
                        mCursorVisible = true;
                        mEmulator.setCursorBlinkState(true);
                    }
                    return;
                }
                final long nowMs = SystemClock.uptimeMillis();
                if (mPowerSaveMode || shouldPauseCursorBlinkForIdle(
                        mLastCursorActivityUptimeMs, nowMs, CURSOR_BLINK_IDLE_TIMEOUT_MS)) {
                    mCursorBlinkerRunning = false;
                    mCursorBlinkPausedForIdle = !mPowerSaveMode;
                    mEmulator.setCursorBlinkingEnabled(false);
                    mEmulator.setCursorBlinkState(true);
                    if (!mCursorVisible) {
                        mCursorVisible = true;
                        invalidate();
                    }
                    return;
                }
                if (mCursorVisible) {
                    long remainingMs = (mLastCursorActivityUptimeMs + mBlinkRate) - nowMs;
                    if (remainingMs > 0L) {
                        if (mCursorBlinkerRunning && mTerminalCursorBlinkerHandler != null) {
                            mTerminalCursorBlinkerHandler.postDelayed(this, remainingMs);
                            mCursorBlinkCallbackPending = true;
                        }
                        return;
                    }
                }
                // Toggle the blink state and redraw view with updated cursor state
                mCursorVisible = !mCursorVisible;
                mEmulator.setCursorBlinkState(mCursorVisible);
                invalidate();
                if (mCursorBlinkerRunning && mTerminalCursorBlinkerHandler != null) {
                    mTerminalCursorBlinkerHandler.postDelayed(this, mBlinkRate);
                    mCursorBlinkCallbackPending = true;
                }
            }
        }
    }

    public void scrollToBottomIfScrolled() {
        if (mTopRow != 0) {
            setTopRow(0);
            invalidate();
        }
    }



    /**
     * Define functions required for text selection and its handles.
     */
    TextSelectionCursorController getTextSelectionCursorController() {
        if (mTextSelectionCursorController == null) {
            mTextSelectionCursorController = new TextSelectionCursorController(this);

            final ViewTreeObserver observer = getViewTreeObserver();
            if (observer != null) {
                observer.addOnTouchModeChangeListener(mTextSelectionCursorController);
            }
        }

        return mTextSelectionCursorController;
    }

    private void showTextSelectionCursors(MotionEvent event) {
        getTextSelectionCursorController().show(event);
    }

    private boolean hideTextSelectionCursors() {
        return mTextSelectionCursorController != null && mTextSelectionCursorController.hide();
    }

    private void renderTextSelection() {
        if (mTextSelectionCursorController != null)
            mTextSelectionCursorController.render();
    }

    public boolean isSelectingText() {
        if (mTextSelectionCursorController != null) {
            return mTextSelectionCursorController.isActive();
        } else {
            return false;
        }
    }

    /** Get the currently selected text if selecting. */
    public String getSelectedText() {
        if (isSelectingText() && mTextSelectionCursorController != null)
            return mTextSelectionCursorController.getSelectedText();
        else
            return null;
    }

    /** Get the selected text stored before "MORE" button was pressed on the context menu. */
    @Nullable
    public String getStoredSelectedText() {
        return mTextSelectionCursorController != null ? mTextSelectionCursorController.getStoredSelectedText() : null;
    }

    /** Unset the selected text stored before "MORE" button was pressed on the context menu. */
    public void unsetStoredSelectedText() {
        if (mTextSelectionCursorController != null) mTextSelectionCursorController.unsetStoredSelectedText();
    }

    public boolean isFloatingToolbarHidden() {
        return mFloatingToolbarHidden;
    }

    public void selectionCopy() {
        if (mTextSelectionCursorController != null) mTextSelectionCursorController.performSelectionCopy();
    }

    public void selectionCopyJoined() {
        if (mTextSelectionCursorController != null) mTextSelectionCursorController.performSelectionCopyJoined();
    }

    public void selectionPaste() {
        if (!mInputEnabled) return;
        if (mTextSelectionCursorController != null) mTextSelectionCursorController.performSelectionPaste();
    }

    public void selectionSelectLine() {
        if (mTextSelectionCursorController != null) mTextSelectionCursorController.performSelectionSelectLine();
    }

    public void selectionToggleBlock() {
        if (mTextSelectionCursorController != null) mTextSelectionCursorController.performSelectionToggleBlock();
    }

    public void selectionMore() {
        if (mTextSelectionCursorController != null) mTextSelectionCursorController.performSelectionMore();
    }

    private ActionMode getTextSelectionActionMode() {
        if (mTextSelectionCursorController != null) {
            return mTextSelectionCursorController.getActionMode();
        } else {
            return null;
        }
    }

    public boolean isGestureHapticEnabled() {
        return mGestureHapticEnabled;
    }

    public boolean selectWordAt(MotionEvent event) {
        if (mEmulator == null || event == null) return false;
        TextSelectionCursorController controller = getTextSelectionCursorController();
        if (controller.isTokenEmptyAt(event)) {
            return false;
        }
        performSelectionHaptic();
        startTextSelectionMode(event);
        return isSelectingText();
    }

    public boolean selectLogicalLineAt(MotionEvent event) {
        if (mEmulator == null || event == null) return false;
        if (mInputEnabled && !requestFocus()) return false;

        mIgnoreFloatingToolbarTouchUntilUp = false;
        mFloatingToolbarHidden = false;
        removeCallbacks(mShowFloatingToolbar);
        if (!mScroller.isFinished()) {
            mScroller.abortAnimation();
        }
        mFlingRunnable.stop();

        boolean started = getTextSelectionCursorController().showLine(event);
        if (started) {
            performSelectionHaptic();
            if (mClient != null) mClient.copyModeChanged(true);
            invalidate();
        }
        return started;
    }

    public void startTextSelectionMode(MotionEvent event) {
        if (mInputEnabled && !requestFocus()) {
            return;
        }

        mIgnoreFloatingToolbarTouchUntilUp = event != null
            && event.getActionMasked() != MotionEvent.ACTION_UP
            && event.getActionMasked() != MotionEvent.ACTION_CANCEL;
        mFloatingToolbarHidden = false;
        removeCallbacks(mShowFloatingToolbar);
        if (!mScroller.isFinished()) {
            mScroller.abortAnimation();
        }
        mFlingRunnable.stop();

        showTextSelectionCursors(event);
        if (mClient != null) mClient.copyModeChanged(isSelectingText());

        invalidate();
    }

    public void stopTextSelectionMode() {
        mIgnoreFloatingToolbarTouchUntilUp = false;
        mFloatingToolbarHidden = false;
        removeCallbacks(mShowFloatingToolbar);
        if (hideTextSelectionCursors()) {
            if (mClient != null) mClient.copyModeChanged(isSelectingText());
            invalidate();
        }
    }

    private void decrementYTextSelectionCursors(int decrement) {
        if (mTextSelectionCursorController != null) {
            mTextSelectionCursorController.decrementYTextSelectionCursors(decrement);
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        registerPowerStateListeners();
        registerDisplayRefreshListener();
        updateDisplayRefreshRate();
        if (mRenderer != null) {
            mRenderer.setGraphicsInvalidator(this::postInvalidate);
        }
        if (isShown() && getWindowVisibility() == View.VISIBLE) {
            updateSessionForegroundState(true);
        }

        if (mTextSelectionCursorController != null) {
            getViewTreeObserver().addOnTouchModeChangeListener(mTextSelectionCursorController);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        unregisterDisplayRefreshListener();
        unregisterPowerStateListeners();
        stopLinkClickHighlightImmediately();
        updateSessionForegroundState(false);
        if (mHasDeferredPtyResize) {
            updateSize(true);
            mHasDeferredPtyResize = false;
        }

        if (mRenderer != null) {
            mRenderer.clearGraphicsDecoderState();
            mRenderer.setGraphicsInvalidator(null);
        }

        stopTerminalCursorBlinker();
        stopTextBlinker();
        removeCallbacks(mDeferredResizeRunnable);
        removeCallbacks(mApplyPendingTextSizeRunnable);
        mScaleFrameScheduled = false;
        mPendingTextSize = -1;
        removeCallbacks(mScrollbarFadeRunnable);
        removeCallbacks(mScrollbarFadeStepRunnable);
        stopLinkClickHighlightImmediately();
        mTopEdgeEffect.finish();
        mBottomEdgeEffect.finish();
        removeCallbacks(mShowFloatingToolbar);
        resetTransientTouchState();

        if (mTextSelectionCursorController != null) {
            // Might solve the following exception
            // android.view.WindowLeaked: Activity com.termux.app.TermuxActivity has leaked window android.widget.PopupWindow
            stopTextSelectionMode();

            getViewTreeObserver().removeOnTouchModeChangeListener(mTextSelectionCursorController);
            mTextSelectionCursorController.onDetached();
        }
    }



    private boolean hasActiveSelectionMenu() {
        return getTextSelectionActionMode() != null
            || (mTextSelectionCursorController != null && mTextSelectionCursorController.isUsingClientSelectionMenu());
    }

    /**
     * Define functions required for long hold toolbar.
     */
    private final Runnable mShowFloatingToolbar = new Runnable() {
        @RequiresApi(api = Build.VERSION_CODES.M)
        @Override
        public void run() {
            mFloatingToolbarHidden = false;
            if (getTextSelectionActionMode() != null) {
                getTextSelectionActionMode().hide(0);  // hide off.
            } else if (mTextSelectionCursorController != null && mTextSelectionCursorController.isUsingClientSelectionMenu()) {
                mTextSelectionCursorController.notifyClientSelectionMenuChanged();
            }
        }
    };

    @RequiresApi(api = Build.VERSION_CODES.M)
    private void showFloatingToolbar() {
        if (mFloatingToolbarHidden && hasActiveSelectionMenu()) {
            removeCallbacks(mShowFloatingToolbar);
            postDelayed(mShowFloatingToolbar, 80L);
        }
    }

    @RequiresApi(api = Build.VERSION_CODES.M)
    void hideFloatingToolbar() {
        if (!mFloatingToolbarHidden && hasActiveSelectionMenu()) {
            mFloatingToolbarHidden = true;
            removeCallbacks(mShowFloatingToolbar);
            if (getTextSelectionActionMode() != null) {
                getTextSelectionActionMode().hide(-1);
            } else if (mTextSelectionCursorController != null && mTextSelectionCursorController.isUsingClientSelectionMenu()) {
                mTextSelectionCursorController.notifyClientSelectionMenuChanged();
            }
        }
    }

    public void updateFloatingToolbarVisibility(MotionEvent event) {
        if (hasActiveSelectionMenu()) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    mSelectionTouchDownRawX = event.getRawX();
                    mSelectionTouchDownRawY = event.getRawY();
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (TerminalInputUtils.shouldHideFloatingToolbarOnMove(
                            mIgnoreFloatingToolbarTouchUntilUp,
                            mFloatingToolbarHidden,
                            event.getRawX() - mSelectionTouchDownRawX,
                            event.getRawY() - mSelectionTouchDownRawY,
                            mTouchSlop)) {
                        hideFloatingToolbar();
                    }
                    break;
                case MotionEvent.ACTION_UP:  // fall through
                case MotionEvent.ACTION_CANCEL:
                    showFloatingToolbar();
                    break;
            }
        }
    }

}
