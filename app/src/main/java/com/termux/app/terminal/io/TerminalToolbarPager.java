package com.termux.app.terminal.io;

import android.content.Context;
import android.graphics.Rect;
import android.os.Build;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.ViewConfiguration;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;
import androidx.viewpager.widget.PagerAdapter;
import androidx.viewpager.widget.ViewPager;

import java.util.Arrays;

/**
 * Custom {@link ViewPager} for the terminal toolbar that arbitrates cleanly between horizontal
 * mode swipes, vertical Extra Keys popup macros, multi-line EditText touch handling, and Android
 * edge back gestures so switching between Extra Keys and Smart Composer succeeds on the first try.
 */
public class TerminalToolbarPager extends ViewPager {

    private boolean mVerticalPopupLocked = false;
    private boolean mIsHorizontalDragging = false;
    private int mActivePointerId = MotionEvent.INVALID_POINTER_ID;
    private float mTouchDownX;
    private float mTouchDownY;
    private long mTouchDownTime;
    private final int mTouchSlop;
    private VelocityTracker mVelocityTracker;
    private final Rect mLeftExclusionRect = new Rect();
    private final Rect mRightExclusionRect = new Rect();
    private int mLastExclusionWidth = -1;
    private int mLastExclusionHeight = -1;

    public TerminalToolbarPager(@NonNull Context context) {
        this(context, null);
    }

    public TerminalToolbarPager(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        mTouchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
    }

    public void setVerticalPopupLocked(boolean locked) {
        mVerticalPopupLocked = locked;
    }

    /**
     * Pure gesture arbitration rule determining when a horizontal drag should take over from child
     * Extra Keys buttons or the Composer EditText, allowing natural thumb arcs while preserving
     * stationary long presses and vertical popup swipes.
     */
    public static boolean shouldInterceptHorizontalToolbarSwipe(float dx,
                                                                  float dy,
                                                                  int touchSlop,
                                                                  long elapsedMs,
                                                                  boolean verticalPopupLocked) {
        if (verticalPopupLocked) return false;
        if (elapsedMs > 320L && Math.hypot(dx, dy) < Math.max(1, touchSlop) * 1.5f) {
            return false;
        }
        int effectiveSlop = Math.max(8, touchSlop);
        return Math.abs(dx) > effectiveSlop && Math.abs(dx) > Math.abs(dy) * 0.85f;
    }

    /**
     * Resolves target toolbar page (0 = Extra Keys, 1 = Smart Composer) on swipe release using
     * low drag/velocity thresholds and bidirectional mode switching so one-handed thumb flicks
     * feel immediate and never hit a dead wall.
     */
    public static int resolveTargetToolbarPage(int currentPage,
                                               float totalDxPx,
                                               float velocityDpPerSec,
                                               int widthPx,
                                               float density) {
        int safeWidth = Math.max(1, widthPx);
        float safeDensity = density > 0f ? density : 1f;
        int minDragPx = Math.min(Math.round(52f * safeDensity), Math.max(1, safeWidth / 6));
        float minFlingDp = 180f;

        if (Math.abs(velocityDpPerSec) >= minFlingDp
            && Math.abs(totalDxPx) > 8f
            && Math.signum(totalDxPx) != Math.signum(velocityDpPerSec)) {
            return currentPage;
        }

        if (Math.abs(totalDxPx) >= minDragPx || Math.abs(velocityDpPerSec) >= minFlingDp) {
            return currentPage == 0 ? 1 : 0;
        }
        return currentPage;
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            int width = r - l;
            int height = b - t;
            if (width > 0 && height > 0 && (width != mLastExclusionWidth || height != mLastExclusionHeight)) {
                mLastExclusionWidth = width;
                mLastExclusionHeight = height;
                float density = getResources().getDisplayMetrics().density;
                int edgeWidth = Math.min(Math.round(36f * density), width / 4);
                mLeftExclusionRect.set(0, 0, edgeWidth, height);
                mRightExclusionRect.set(width - edgeWidth, 0, width, height);
                ViewCompat.setSystemGestureExclusionRects(
                    this, Arrays.asList(mLeftExclusionRect, mRightExclusionRect));
            }
        }
    }

    @Override
    public void requestDisallowInterceptTouchEvent(boolean disallowIntercept) {
        // Only lock ViewPager when ExtraKeysView explicitly engages a vertical swipe-up popup.
        // Prevent EditText horizontal-drag lockouts from blocking swipes back to Extra Keys.
        super.requestDisallowInterceptTouchEvent(disallowIntercept && mVerticalPopupLocked);
    }

    private void handleSecondaryPointerUp(@NonNull MotionEvent ev) {
        int pointerIndex = ev.getActionIndex();
        int pointerId = ev.getPointerId(pointerIndex);
        if (pointerId == mActivePointerId) {
            int newPointerIndex = pointerIndex == 0 ? 1 : 0;
            if (newPointerIndex < ev.getPointerCount()) {
                mActivePointerId = ev.getPointerId(newPointerIndex);
                mTouchDownX = ev.getX(newPointerIndex);
                mTouchDownY = ev.getY(newPointerIndex);
                if (mVelocityTracker != null) {
                    mVelocityTracker.clear();
                }
            } else {
                mActivePointerId = MotionEvent.INVALID_POINTER_ID;
            }
        }
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                mVerticalPopupLocked = false;
                mIsHorizontalDragging = false;
                mActivePointerId = ev.getPointerId(0);
                mTouchDownX = ev.getX(0);
                mTouchDownY = ev.getY(0);
                mTouchDownTime = ev.getEventTime();
                resetVelocityTracker();
                mVelocityTracker.addMovement(ev);
                try {
                    super.onInterceptTouchEvent(ev);
                } catch (IllegalArgumentException ignored) {
                }
                return false;

            case MotionEvent.ACTION_POINTER_UP:
                handleSecondaryPointerUp(ev);
                try {
                    return super.onInterceptTouchEvent(ev);
                } catch (IllegalArgumentException ignored) {
                    return false;
                }

            case MotionEvent.ACTION_MOVE:
                ensureVelocityTracker().addMovement(ev);
                int moveIdx = mActivePointerId != MotionEvent.INVALID_POINTER_ID
                    ? ev.findPointerIndex(mActivePointerId)
                    : -1;
                if (moveIdx < 0) return false;
                float dx = ev.getX(moveIdx) - mTouchDownX;
                float dy = ev.getY(moveIdx) - mTouchDownY;
                long elapsed = Math.max(0L, ev.getEventTime() - mTouchDownTime);
                if (shouldInterceptHorizontalToolbarSwipe(dx, dy, mTouchSlop, elapsed, mVerticalPopupLocked)) {
                    mIsHorizontalDragging = true;
                    return true;
                }
                try {
                    return super.onInterceptTouchEvent(ev);
                } catch (IllegalArgumentException ignored) {
                    return false;
                }

            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_UP:
                mVerticalPopupLocked = false;
                mIsHorizontalDragging = false;
                mActivePointerId = MotionEvent.INVALID_POINTER_ID;
                recycleVelocityTracker();
                try {
                    return super.onInterceptTouchEvent(ev);
                } catch (IllegalArgumentException ignored) {
                    return false;
                }

            default:
                try {
                    return super.onInterceptTouchEvent(ev);
                } catch (IllegalArgumentException ignored) {
                    return false;
                }
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        ensureVelocityTracker().addMovement(ev);
        int action = ev.getActionMasked();

        if (action == MotionEvent.ACTION_DOWN) {
            mActivePointerId = ev.getPointerId(0);
            mTouchDownX = ev.getX(0);
            mTouchDownY = ev.getY(0);
            mTouchDownTime = ev.getEventTime();
        } else if (action == MotionEvent.ACTION_POINTER_UP) {
            handleSecondaryPointerUp(ev);
        }

        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (mIsHorizontalDragging) {
                boolean wasUp = action == MotionEvent.ACTION_UP;
                int currentPage = getCurrentItem();
                int ptrIdx = mActivePointerId != MotionEvent.INVALID_POINTER_ID
                    ? ev.findPointerIndex(mActivePointerId)
                    : -1;
                float endX = ptrIdx >= 0 ? ev.getX(ptrIdx) : ev.getX();
                float totalDx = endX - mTouchDownX;
                float velocityDpPerSec = 0f;
                if (wasUp && mVelocityTracker != null) {
                    mVelocityTracker.computeCurrentVelocity(1000);
                    float density = getResources().getDisplayMetrics().density;
                    float xVel = mActivePointerId != MotionEvent.INVALID_POINTER_ID
                        ? mVelocityTracker.getXVelocity(mActivePointerId)
                        : mVelocityTracker.getXVelocity();
                    velocityDpPerSec = xVel / (density > 0f ? density : 1f);
                }

                try {
                    super.onTouchEvent(ev);
                } catch (IllegalArgumentException ignored) {
                }

                PagerAdapter adapter = getAdapter();
                if (wasUp && adapter != null && adapter.getCount() == 2) {
                    float density = getResources().getDisplayMetrics().density;
                    int targetPage = resolveTargetToolbarPage(
                        currentPage, totalDx, velocityDpPerSec, getWidth(), density);
                    if (getCurrentItem() != targetPage) {
                        setCurrentItem(targetPage, true);
                    }
                }

                mIsHorizontalDragging = false;
                mVerticalPopupLocked = false;
                mActivePointerId = MotionEvent.INVALID_POINTER_ID;
                recycleVelocityTracker();
                return true;
            }

            mVerticalPopupLocked = false;
            mActivePointerId = MotionEvent.INVALID_POINTER_ID;
            recycleVelocityTracker();
        }

        try {
            return super.onTouchEvent(ev);
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        mIsHorizontalDragging = false;
        mVerticalPopupLocked = false;
        mActivePointerId = MotionEvent.INVALID_POINTER_ID;
        recycleVelocityTracker();
        super.onDetachedFromWindow();
    }

    private VelocityTracker ensureVelocityTracker() {
        if (mVelocityTracker == null) {
            mVelocityTracker = VelocityTracker.obtain();
        }
        return mVelocityTracker;
    }

    private void resetVelocityTracker() {
        if (mVelocityTracker == null) {
            mVelocityTracker = VelocityTracker.obtain();
        } else {
            mVelocityTracker.clear();
        }
    }

    private void recycleVelocityTracker() {
        if (mVelocityTracker != null) {
            mVelocityTracker.recycle();
            mVelocityTracker = null;
        }
    }
}
