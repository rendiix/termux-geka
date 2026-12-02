package com.termux.view;

import android.view.MotionEvent;

/**
 * Tracks two-finger touch gestures and disambiguates between two-finger tap,
 * two-finger vertical scroll, and pinch-to-zoom.
 */
final class TwoFingerGestureTracker {

    private final int mTouchSlop;
    private final long mTapTimeoutMs;

    private boolean mTwoFingerScrollEnabled = true;
    private boolean mTwoFingerTapEnabled = true;

    private boolean mTwoFingerTracking;
    private boolean mTwoFingerScrolling;
    private boolean mTwoFingerCandidateTap;
    private boolean mFireTwoFingerTapOnFinalUp;
    private float mTwoFingerStartSpan;
    private float mTwoFingerStartMidY;
    private float mTwoFingerLastMidY;
    private float mTwoFingerDownX0;
    private float mTwoFingerDownY0;
    private float mTwoFingerDownX1;
    private float mTwoFingerDownY1;
    private float mTwoFingerMidX;
    private float mTwoFingerMidY;
    private long mPrimaryDownTime;
    private long mTwoFingerDownTime;

    TwoFingerGestureTracker(int touchSlop, long tapTimeoutMs) {
        mTouchSlop = touchSlop;
        mTapTimeoutMs = tapTimeoutMs;
    }

    void setTwoFingerScrollEnabled(boolean enabled) {
        mTwoFingerScrollEnabled = enabled;
    }

    void setTwoFingerTapEnabled(boolean enabled) {
        mTwoFingerTapEnabled = enabled;
    }

    void cancelTapCandidates() {
        mFireTwoFingerTapOnFinalUp = false;
        mTwoFingerCandidateTap = false;
    }

    void resetTrackingState() {
        mTwoFingerTracking = false;
        mTwoFingerScrolling = false;
        mTwoFingerCandidateTap = false;
    }

    void resetAll() {
        resetTrackingState();
        mFireTwoFingerTapOnFinalUp = false;
    }

    void onActionDown(long eventTime) {
        resetAll();
        mPrimaryDownTime = eventTime;
    }

    void onPointerDown(MotionEvent event) {
        if (event.getPointerCount() == 2) {
            float x0 = event.getX(0);
            float y0 = event.getY(0);
            float x1 = event.getX(1);
            float y1 = event.getY(1);
            float dx = x0 - x1;
            float dy = y0 - y1;
            float midX = (x0 + x1) * 0.5f;
            float midY = (y0 + y1) * 0.5f;
            mTwoFingerStartSpan = (float) Math.hypot(dx, dy);
            mTwoFingerStartMidY = midY;
            mTwoFingerLastMidY = midY;
            mTwoFingerTracking = true;
            mTwoFingerScrolling = false;
            mTwoFingerDownX0 = x0;
            mTwoFingerDownY0 = y0;
            mTwoFingerDownX1 = x1;
            mTwoFingerDownY1 = y1;
            mTwoFingerMidX = midX;
            mTwoFingerMidY = midY;
            mTwoFingerDownTime = event.getEventTime();
            mTwoFingerCandidateTap = mTwoFingerTapEnabled
                && (mTwoFingerDownTime - mPrimaryDownTime) <= (mTapTimeoutMs + 80L);
        } else {
            resetTrackingState();
        }
    }

    /**
     * Updates two-finger tracking on {@link MotionEvent#ACTION_MOVE} with 2 pointers.
     * Returns vertical scroll delta in pixels when two-finger scrolling is active,
     * or {@link Float#NaN} otherwise.
     */
    float onMoveTwoPointers(MotionEvent event, boolean pinchZoomEnabled, boolean scaleInProgress) {
        float x0 = event.getX(0);
        float y0 = event.getY(0);
        float x1 = event.getX(1);
        float y1 = event.getY(1);
        if (mTwoFingerCandidateTap) {
            double d0 = Math.hypot(x0 - mTwoFingerDownX0, y0 - mTwoFingerDownY0);
            double d1 = Math.hypot(x1 - mTwoFingerDownX1, y1 - mTwoFingerDownY1);
            if (d0 > mTouchSlop || d1 > mTouchSlop) {
                mTwoFingerCandidateTap = false;
            }
        }
        if (!mTwoFingerTracking) {
            return Float.NaN;
        }
        float span = (float) Math.hypot(x0 - x1, y0 - y1);
        float midX = (x0 + x1) * 0.5f;
        float midY = (y0 + y1) * 0.5f;
        mTwoFingerMidX = midX;
        mTwoFingerMidY = midY;

        float spanDelta = Math.abs(span - mTwoFingerStartSpan);
        float midYDelta = Math.abs(midY - mTwoFingerStartMidY);
        if (!mTwoFingerScrolling && !scaleInProgress) {
            if (pinchZoomEnabled && spanDelta > mTouchSlop * 1.25f && spanDelta > midYDelta * 1.15f) {
                mTwoFingerTracking = false;
            } else if (mTwoFingerScrollEnabled
                    && midYDelta > mTouchSlop * 0.9f
                    && midYDelta > spanDelta * 1.35f) {
                mTwoFingerScrolling = true;
                mTwoFingerCandidateTap = false;
                mTwoFingerLastMidY = midY;
            }
        }

        if (mTwoFingerScrolling) {
            float deltaY = mTwoFingerLastMidY - midY;
            mTwoFingerLastMidY = midY;
            return deltaY;
        }
        return Float.NaN;
    }

    void onMoveSinglePointer(MotionEvent event) {
        if (!mFireTwoFingerTapOnFinalUp) return;
        int activeIdx = 0;
        if (Math.hypot(event.getX(activeIdx) - mTwoFingerDownX0, event.getY(activeIdx) - mTwoFingerDownY0) > mTouchSlop
            && Math.hypot(event.getX(activeIdx) - mTwoFingerDownX1, event.getY(activeIdx) - mTwoFingerDownY1) > mTouchSlop) {
            mFireTwoFingerTapOnFinalUp = false;
        }
    }

    void onPointerUp(MotionEvent event, boolean scaledInCurrentGesture) {
        if (mTwoFingerCandidateTap
            && !mTwoFingerScrolling
            && !scaledInCurrentGesture
            && event.getPointerCount() == 2
            && (event.getEventTime() - mTwoFingerDownTime) <= (mTapTimeoutMs + 140L)) {
            mFireTwoFingerTapOnFinalUp = true;
        }
        resetTrackingState();
    }

    boolean isScrolling() {
        return mTwoFingerScrolling;
    }

    void clearCandidateTap() {
        mTwoFingerCandidateTap = false;
    }

    boolean consumePendingTwoFingerTap() {
        boolean pending = mFireTwoFingerTapOnFinalUp;
        mFireTwoFingerTapOnFinalUp = false;
        return pending;
    }

    float getLastPrimaryX() {
        return mTwoFingerDownX0;
    }

    float getLastPrimaryY() {
        return mTwoFingerDownY0;
    }

    float getLastMidX() {
        return mTwoFingerMidX;
    }

    float getLastMidY() {
        return mTwoFingerMidY;
    }
}
