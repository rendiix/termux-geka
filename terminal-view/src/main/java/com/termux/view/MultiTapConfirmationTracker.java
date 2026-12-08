package com.termux.view;

import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;

/**
 * Tracks multi-tap gesture sequences (single, double, and triple tap) and schedules
 * delayed tap confirmation callbacks when waiting for subsequent taps.
 */
final class MultiTapConfirmationTracker {

    private final Handler mTapHandler = new Handler(Looper.getMainLooper());
    private final GestureAndScaleRecognizer.Listener mListener;
    private final int mDoubleTapSlop;
    private final long mMultiTapWindowMs;

    private long mTapConfirmationDelayMs = GestureAndScaleRecognizer.DEFAULT_TAP_CONFIRMATION_DELAY_MS;
    private boolean mDoubleTapEnabled = true;
    private boolean mTripleTapEnabled = true;

    private int mPendingTapCount = 0;
    private long mLastTapUpTime = 0L;
    private float mFirstTapX = 0f;
    private float mFirstTapY = 0f;
    private MotionEvent mPendingTapEvent;
    private int mPendingConfirmTargetCount = 0;
    private final Runnable mConfirmTapRunnable = this::runConfirmTap;

    MultiTapConfirmationTracker(GestureAndScaleRecognizer.Listener listener, int doubleTapSlop, long multiTapWindowMs) {
        mListener = listener;
        mDoubleTapSlop = doubleTapSlop;
        mMultiTapWindowMs = multiTapWindowMs;
    }

    void setTapConfirmationDelayMs(long delayMs) {
        mTapConfirmationDelayMs = Math.max(0L, delayMs);
    }

    void setDoubleTapEnabled(boolean enabled) {
        mDoubleTapEnabled = enabled;
    }

    void setTripleTapEnabled(boolean enabled) {
        mTripleTapEnabled = enabled;
    }

    private long getEffectiveTapDelayMs() {
        if (!mDoubleTapEnabled && !mTripleTapEnabled) {
            return 0L;
        }
        return mTapConfirmationDelayMs;
    }

    private void runConfirmTap() {
        MotionEvent ev = mPendingTapEvent;
        int targetCount = mPendingConfirmTargetCount;
        mPendingTapEvent = null;
        mPendingConfirmTargetCount = 0;
        mPendingTapCount = 0;
        if (ev == null) return;
        try {
            if (targetCount == 1) {
                mListener.onSingleTapConfirmed(ev);
            } else if (targetCount == 2 && mDoubleTapEnabled) {
                mListener.onDoubleTap(ev);
            }
        } finally {
            ev.recycle();
        }
    }

    private void cancelPendingTapRunnable() {
        mTapHandler.removeCallbacks(mConfirmTapRunnable);
        if (mPendingTapEvent != null) {
            mPendingTapEvent.recycle();
            mPendingTapEvent = null;
        }
        mPendingConfirmTargetCount = 0;
    }

    void cancelAll() {
        cancelPendingTapRunnable();
        mPendingTapCount = 0;
    }

    void onActionDown(MotionEvent event) {
        boolean withinChain = mPendingTapCount > 0
            && (event.getEventTime() - mLastTapUpTime) <= Math.max(getEffectiveTapDelayMs(), mMultiTapWindowMs)
            && Math.hypot(event.getX() - mFirstTapX, event.getY() - mFirstTapY) <= mDoubleTapSlop;
        if (withinChain) {
            cancelPendingTapRunnable();
        } else {
            cancelAll();
            mFirstTapX = event.getX();
            mFirstTapY = event.getY();
        }
    }

    void handleConfirmedMultiTapChain(MotionEvent e) {
        long delayMs = getEffectiveTapDelayMs();
        long eventTime = e.getEventTime();
        if (mPendingTapCount == 0 || (eventTime - mLastTapUpTime) > Math.max(delayMs, mMultiTapWindowMs)) {
            mFirstTapX = e.getX();
            mFirstTapY = e.getY();
            mPendingTapCount = 1;
        } else {
            mPendingTapCount++;
        }
        mLastTapUpTime = eventTime;

        if (mPendingTapCount == 1) {
            if (delayMs <= 0L) {
                if (!mDoubleTapEnabled && !mTripleTapEnabled) {
                    mPendingTapCount = 0;
                }
                mListener.onSingleTapConfirmed(e);
            } else {
                cancelPendingTapRunnable();
                mPendingTapEvent = MotionEvent.obtain(e);
                mPendingConfirmTargetCount = 1;
                mTapHandler.postDelayed(mConfirmTapRunnable, delayMs);
            }
        } else if (mPendingTapCount == 2) {
            cancelPendingTapRunnable();
            if (delayMs <= 0L || !mTripleTapEnabled) {
                if (!mTripleTapEnabled) {
                    mPendingTapCount = 0;
                }
                if (mDoubleTapEnabled) {
                    mListener.onDoubleTap(e);
                }
            } else {
                mPendingTapEvent = MotionEvent.obtain(e);
                mPendingConfirmTargetCount = 2;
                mTapHandler.postDelayed(mConfirmTapRunnable, delayMs);
            }
        } else {
            cancelPendingTapRunnable();
            mPendingTapCount = 0;
            if (mTripleTapEnabled) {
                mListener.onTripleTap(e);
            } else if (mDoubleTapEnabled) {
                mListener.onDoubleTap(e);
            }
        }
    }
}
