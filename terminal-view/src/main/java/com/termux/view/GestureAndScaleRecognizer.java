package com.termux.view;

import android.content.Context;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.ViewConfiguration;

/** A combination of {@link GestureDetector} and {@link ScaleGestureDetector}. */
final class GestureAndScaleRecognizer {

    public static final long DEFAULT_TAP_CONFIRMATION_DELAY_MS = 180L;

    public interface Listener {
        boolean onSingleTapUp(MotionEvent e);

        default boolean onSingleTapConfirmed(MotionEvent e) {
            return onSingleTapUp(e);
        }

        boolean onDoubleTap(MotionEvent e);

        default boolean onTripleTap(MotionEvent e) {
            return false;
        }

        default boolean onTwoFingerTap(MotionEvent e) {
            return false;
        }

        boolean onScroll(MotionEvent e2, float dx, float dy);

        boolean onTwoFingerScroll(MotionEvent e, float dy);

        boolean onFling(MotionEvent e, float velocityX, float velocityY);

        boolean onScale(float focusX, float focusY, float scale);

        void onScaleBegin();

        default void onScaleEnd() {}

        boolean onDown(float x, float y);

        boolean onUp(MotionEvent e);

        void onCancel();

        void onLongPress(MotionEvent e);
    }

    private final GestureDetector mGestureDetector;
    private final ScaleGestureDetector mScaleDetector;
    private final MultiTapConfirmationTracker mMultiTapTracker;
    private final TwoFingerGestureTracker mTwoFingerTracker;
    final Listener mListener;

    private boolean mPinchZoomEnabled = true;

    boolean isAfterLongPress;
    private boolean mScaledInCurrentGesture;
    private boolean mWasMultiTouchInCurrentGesture;

    public GestureAndScaleRecognizer(Context context, Listener listener) {
        mListener = listener;
        ViewConfiguration vc = ViewConfiguration.get(context);
        int touchSlop = vc.getScaledTouchSlop();
        int doubleTapSlop = vc.getScaledDoubleTapSlop();
        long tapTimeoutMs = ViewConfiguration.getTapTimeout();
        long multiTapWindowMs = Math.max(240L, ViewConfiguration.getDoubleTapTimeout());

        mMultiTapTracker = new MultiTapConfirmationTracker(listener, doubleTapSlop, multiTapWindowMs);
        mTwoFingerTracker = new TwoFingerGestureTracker(touchSlop, tapTimeoutMs);

        mGestureDetector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onSingleTapUp(MotionEvent e) {
                if (mWasMultiTouchInCurrentGesture || mScaledInCurrentGesture) {
                    return false;
                }
                if (mListener.onSingleTapUp(e)) {
                    cancelPendingCallbacks();
                    return true;
                }
                mMultiTapTracker.handleConfirmedMultiTapChain(e);
                return true;
            }

            @Override
            public boolean onScroll(MotionEvent e1, MotionEvent e2, float dx, float dy) {
                if (mWasMultiTouchInCurrentGesture || mScaledInCurrentGesture) {
                    return false;
                }
                return mListener.onScroll(e2, dx, dy);
            }

            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float velocityX, float velocityY) {
                if (mWasMultiTouchInCurrentGesture || mScaledInCurrentGesture) {
                    return false;
                }
                return mListener.onFling(e2, velocityX, velocityY);
            }

            @Override
            public boolean onDown(MotionEvent e) {
                return mListener.onDown(e.getX(), e.getY());
            }

            @Override
            public void onLongPress(MotionEvent e) {
                if (mWasMultiTouchInCurrentGesture || mScaledInCurrentGesture) {
                    return;
                }
                cancelPendingCallbacks();
                mListener.onLongPress(e);
                isAfterLongPress = true;
            }
        }, null, true /* ignoreMultitouch */);
        mGestureDetector.setOnDoubleTapListener(null);

        mScaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScaleBegin(ScaleGestureDetector detector) {
                if (!mPinchZoomEnabled || mTwoFingerTracker.isScrolling()) {
                    return false;
                }
                mScaledInCurrentGesture = true;
                mTwoFingerTracker.clearCandidateTap();
                mListener.onScaleBegin();
                return true;
            }

            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                if (!mPinchZoomEnabled || mTwoFingerTracker.isScrolling()) {
                    return false;
                }
                return mListener.onScale(detector.getFocusX(), detector.getFocusY(), detector.getScaleFactor());
            }

            @Override
            public void onScaleEnd(ScaleGestureDetector detector) {
                mListener.onScaleEnd();
            }
        });
        mScaleDetector.setQuickScaleEnabled(false);
    }

    public void setTapConfirmationDelayMs(long delayMs) {
        mMultiTapTracker.setTapConfirmationDelayMs(delayMs);
    }

    public void setDoubleTapEnabled(boolean enabled) {
        mMultiTapTracker.setDoubleTapEnabled(enabled);
    }

    public void setTripleTapEnabled(boolean enabled) {
        mMultiTapTracker.setTripleTapEnabled(enabled);
    }

    public void setPinchZoomEnabled(boolean enabled) {
        mPinchZoomEnabled = enabled;
    }

    public void setTwoFingerScrollEnabled(boolean enabled) {
        mTwoFingerTracker.setTwoFingerScrollEnabled(enabled);
    }

    public void setTwoFingerTapEnabled(boolean enabled) {
        mTwoFingerTracker.setTwoFingerTapEnabled(enabled);
    }

    public void cancelPendingCallbacks() {
        mMultiTapTracker.cancelAll();
        mTwoFingerTracker.cancelTapCandidates();
    }

    private void resetGestureState(boolean clearLongPress) {
        if (clearLongPress) {
            isAfterLongPress = false;
        }
        mScaledInCurrentGesture = false;
        mWasMultiTouchInCurrentGesture = false;
        mTwoFingerTracker.resetTrackingState();
    }

    private void sendSyntheticCancelToDetectors(MotionEvent source, boolean cancelGestureDetector, boolean cancelScaleDetector) {
        MotionEvent cancelEvent = MotionEvent.obtain(source);
        cancelEvent.setAction(MotionEvent.ACTION_CANCEL);
        try {
            if (cancelGestureDetector) {
                mGestureDetector.onTouchEvent(cancelEvent);
            }
            if (cancelScaleDetector) {
                mScaleDetector.onTouchEvent(cancelEvent);
            }
        } finally {
            cancelEvent.recycle();
        }
    }

    public void onTouchEvent(MotionEvent event) {
        final int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            resetGestureState(true);
            mTwoFingerTracker.onActionDown(event.getEventTime());
            mMultiTapTracker.onActionDown(event);
        } else if (action == MotionEvent.ACTION_POINTER_DOWN) {
            cancelPendingCallbacks();
            if (!mWasMultiTouchInCurrentGesture) {
                mWasMultiTouchInCurrentGesture = true;
                sendSyntheticCancelToDetectors(event, true, false);
                mListener.onCancel();
            }
            mTwoFingerTracker.onPointerDown(event);
        } else if (action == MotionEvent.ACTION_MOVE && event.getPointerCount() == 2) {
            boolean wasScrolling = mTwoFingerTracker.isScrolling();
            float deltaY = mTwoFingerTracker.onMoveTwoPointers(
                event, mPinchZoomEnabled, mScaleDetector.isInProgress());
            if (!wasScrolling && mTwoFingerTracker.isScrolling()) {
                mScaledInCurrentGesture = true;
                sendSyntheticCancelToDetectors(event, false, true);
            }
            if (!Float.isNaN(deltaY)) {
                mListener.onTwoFingerScroll(event, deltaY);
                return;
            }
        } else if (action == MotionEvent.ACTION_MOVE && event.getPointerCount() == 1) {
            mTwoFingerTracker.onMoveSinglePointer(event);
        } else if (action == MotionEvent.ACTION_POINTER_UP) {
            mTwoFingerTracker.onPointerUp(event, mScaledInCurrentGesture);
        }

        if (mPinchZoomEnabled) {
            mScaleDetector.onTouchEvent(event);
        }
        if (!mWasMultiTouchInCurrentGesture) {
            mGestureDetector.onTouchEvent(event);
        }

        switch (action) {
            case MotionEvent.ACTION_UP:
                if (mTwoFingerTracker.consumePendingTwoFingerTap()) {
                    if (!isAfterLongPress && !mScaledInCurrentGesture && !mTwoFingerTracker.isScrolling()) {
                        mListener.onTwoFingerTap(event);
                    }
                } else if (!isAfterLongPress && !mScaledInCurrentGesture && !mWasMultiTouchInCurrentGesture) {
                    // This behaviour is desired when in e.g. vim with mouse events, where we do not
                    // want to move the cursor when lifting finger after a long press.
                    mListener.onUp(event);
                }
                resetGestureState(false);
                break;
            case MotionEvent.ACTION_CANCEL:
                resetGestureState(true);
                mTwoFingerTracker.resetAll();
                cancelPendingCallbacks();
                mListener.onCancel();
                break;
        }
    }

    public boolean isInProgress() {
        return mPinchZoomEnabled && mScaleDetector.isInProgress();
    }

    public boolean isScalingOrJustScaled() {
        return (mPinchZoomEnabled && mScaleDetector.isInProgress()) || mScaledInCurrentGesture || mWasMultiTouchInCurrentGesture;
    }

    public float getLastTwoFingerPrimaryX() {
        return mTwoFingerTracker.getLastPrimaryX();
    }

    public float getLastTwoFingerPrimaryY() {
        return mTwoFingerTracker.getLastPrimaryY();
    }

    public float getLastTwoFingerMidX() {
        return mTwoFingerTracker.getLastMidX();
    }

    public float getLastTwoFingerMidY() {
        return mTwoFingerTracker.getLastMidY();
    }
}
