package com.termux.view;

import android.view.InputDevice;
import android.view.MotionEvent;

/**
 * Drives momentum fling animations for {@link TerminalView} across both normal
 * scrollback history and alternate-screen / mouse-tracking TUI applications.
 */
final class TerminalFlingRunnable implements Runnable {

    private final TerminalView mView;
    private int mLastY = 0;
    private float mPixelRemainder = 0f;
    private MotionEvent mE2Copy = null;
    private boolean mMouseTrackingAtStart = false;
    private boolean mAltBufferAtStart = false;
    private int mRouteAtStart = TerminalInputUtils.SCROLL_ROUTE_NONE;

    TerminalFlingRunnable(TerminalView view) {
        mView = view;
    }

    public void start(MotionEvent e2, boolean mouseTracking, boolean altBuffer, int routeAtStart) {
        stop();
        mLastY = 0;
        mPixelRemainder = 0f;
        mMouseTrackingAtStart = mouseTracking;
        mAltBufferAtStart = altBuffer;
        mRouteAtStart = routeAtStart;
        mE2Copy = (e2 != null) ? MotionEvent.obtain(e2) : null;
        mView.postOnAnimation(this);
    }

    public void stop() {
        mView.removeCallbacks(this);
        if (mE2Copy != null) {
            mE2Copy.recycle();
            mE2Copy = null;
        }
        mView.onFlingStopped();
    }

    @Override
    public void run() {
        if (mView.mEmulator == null || mView.mRenderer == null || (mMouseTrackingAtStart && mE2Copy == null)
                || mMouseTrackingAtStart != mView.mEmulator.isMouseTrackingActive()
                || mAltBufferAtStart != mView.mEmulator.isAlternateBufferActive()) {
            mView.mScroller.abortAnimation();
            stop();
            return;
        }
        boolean isHardwareMouse = mE2Copy != null && mE2Copy.isFromSource(InputDevice.SOURCE_MOUSE);
        int currentRoute = TerminalInputUtils.resolveScrollRoute(
            mView.isSelectingText(),
            mAltBufferAtStart,
            mMouseTrackingAtStart,
            isHardwareMouse,
            mView.mTouchMouseSimulationEnabled,
            mView.mTuiScrollMode);
        if (currentRoute == TerminalInputUtils.SCROLL_ROUTE_NONE || currentRoute != mRouteAtStart) {
            mView.mScroller.abortAnimation();
            stop();
            return;
        }
        if (mView.mScroller.isFinished()) {
            stop();
            return;
        }
        boolean more = mView.mScroller.computeScrollOffset();
        boolean tuiTarget = (mRouteAtStart == TerminalInputUtils.SCROLL_ROUTE_REMOTE_TUI);
        if (tuiTarget) {
            int newY = mView.mScroller.getCurrY();
            int pixelDiff = newY - mLastY;
            mLastY = newY;
            if (pixelDiff != 0) {
                mPixelRemainder += pixelDiff;
                float stepPx = (mView.mTuiScrollMode == TerminalView.TUI_SCROLL_MODE_PAGE)
                    ? (mView.mRenderer.mFontLineSpacing * 4.0f)
                    : mView.mRenderer.mFontLineSpacing;
                int rowDiff = (int) (mPixelRemainder / stepPx);
                if (rowDiff != 0) {
                    mPixelRemainder -= rowDiff * stepPx;
                    mView.doScroll(mE2Copy, rowDiff);
                }
            }
        } else {
            int histRows = mView.mEmulator.getActiveTranscriptRows();
            int currPixelY = mView.mScroller.getCurrY();
            int targetRow = Math.round((float) currPixelY / mView.mRenderer.mFontLineSpacing);
            targetRow = Math.min(0, Math.max(-histRows, targetRow));
            int prevTopRow = mView.mTopRow;
            int diff = targetRow - prevTopRow;
            if (diff != 0) {
                mView.doScroll(mE2Copy, diff);
            }
            if (prevTopRow > -histRows && targetRow <= -histRows && mView.mTopEdgeEffect.isFinished()) {
                mView.mTopEdgeEffect.onAbsorb(Math.max(1, Math.round(mView.mScroller.getCurrVelocity())));
                mView.performScrollBoundaryHaptic();
                mView.postInvalidateOnAnimation();
            } else if (prevTopRow < 0 && targetRow >= 0 && mView.mBottomEdgeEffect.isFinished()) {
                mView.mBottomEdgeEffect.onAbsorb(Math.max(1, Math.round(mView.mScroller.getCurrVelocity())));
                mView.performScrollBoundaryHaptic();
                mView.postInvalidateOnAnimation();
            }
        }
        if (more) {
            mView.postOnAnimation(this);
        } else {
            stop();
        }
    }
}
