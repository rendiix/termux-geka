package com.termux.view;

import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.InputDevice;
import android.view.MotionEvent;

/**
 * {@link GestureAndScaleRecognizer.Listener} implementation handling taps, scrolling,
 * flinging, pinch-zoom, and long-press selection for {@link TerminalView}.
 */
final class TerminalViewGestureListener implements GestureAndScaleRecognizer.Listener {

    private final TerminalView mView;
    private boolean mScrolledWithFinger;

    TerminalViewGestureListener(TerminalView view) {
        mView = view;
    }

    @Override
    public boolean onUp(MotionEvent event) {
        mView.mScrollRemainder = 0.0f;
        mView.mScrollAxisLock = TerminalView.SCROLL_AXIS_NONE;
        mView.mScrollAccumX = 0f;
        mView.mScrollAccumY = 0f;
        mView.releaseEdgeEffects();
        boolean wasScrolled = mScrolledWithFinger;
        mScrolledWithFinger = false;
        if (mView.mEmulator != null
                && mView.mEmulator.isMouseTrackingActive()
                && !event.isFromSource(InputDevice.SOURCE_MOUSE)
                && !mView.isSelectingText()
                && !wasScrolled
                && !mView.mDownAbortedFling
                && !mView.mDownDismissedLinkPill
                && mView.mTouchMouseSimulationEnabled) {
            if (mView.mTouchMouseSingleTapButton >= 0) {
                mView.sendMouseClickAt(event.getX(), event.getY(), mView.mTouchMouseSingleTapButton);
                return true;
            }
            if (mView.mTouchMouseSingleTapButton == TerminalView.TOUCH_MOUSE_ACTION_NONE) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean onSingleTapUp(MotionEvent event) {
        if (mView.mEmulator == null) return true;

        if (mView.mDownAbortedFling || mView.mDownDismissedLinkPill) {
            return true;
        }
        if (mView.isSelectingText()) {
            mView.stopTextSelectionMode();
            return true;
        }
        return false;
    }

    @Override
    public boolean onSingleTapConfirmed(MotionEvent event) {
        if (mView.mEmulator == null || mView.mDownAbortedFling || mView.mDownDismissedLinkPill) return true;
        if (mView.isSelectingText()) {
            mView.stopTextSelectionMode();
            return true;
        }
        if (!mView.mInputEnabled) {
            return true;
        }
        if (mView.mEmulator.isMouseTrackingActive()
                && !event.isFromSource(InputDevice.SOURCE_MOUSE)
                && mView.mTouchMouseSimulationEnabled
                && mView.mTouchMouseSingleTapButton != TerminalView.TOUCH_MOUSE_ACTION_SHELL_GESTURE) {
            return true;
        }
        mView.requestFocus();
        if (mView.mClient != null) mView.mClient.onSingleTapUp(event);
        return true;
    }

    @Override
    public boolean onDoubleTap(MotionEvent event) {
        if (mView.mEmulator == null || mView.mDownAbortedFling || mView.mDownDismissedLinkPill) return true;
        if (mView.isSelectingText()) {
            mView.stopTextSelectionMode();
            return true;
        }
        if (!mView.mInputEnabled) {
            mView.selectWordAt(event);
            return true;
        }
        mView.requestFocus();
        return mView.mClient != null && mView.mClient.onDoubleTap(event);
    }

    @Override
    public boolean onTripleTap(MotionEvent event) {
        if (mView.mEmulator == null || mView.mDownAbortedFling || mView.mDownDismissedLinkPill) return true;
        if (mView.isSelectingText()) {
            mView.stopTextSelectionMode();
            return true;
        }
        if (!mView.mInputEnabled) {
            mView.selectLogicalLineAt(event);
            return true;
        }
        mView.requestFocus();
        return mView.mClient != null && mView.mClient.onTripleTap(event);
    }

    @Override
    public boolean onTwoFingerTap(MotionEvent event) {
        if (mView.mEmulator == null || mView.mDownAbortedFling || mView.mDownDismissedLinkPill) return true;
        if (mView.isSelectingText()) return true;
        if (!mView.mInputEnabled) {
            return true;
        }
        if (mView.mEmulator.isMouseTrackingActive()
                && !event.isFromSource(InputDevice.SOURCE_MOUSE)
                && mView.mTouchMouseSimulationEnabled) {
            if (mView.mTouchMouseTwoFingerTapButton >= 0) {
                mView.requestFocus();
                float clickX = mView.mTouchMouseTwoFingerPrimaryAnchor
                    ? mView.mGestureRecognizer.getLastTwoFingerPrimaryX()
                    : mView.mGestureRecognizer.getLastTwoFingerMidX();
                float clickY = mView.mTouchMouseTwoFingerPrimaryAnchor
                    ? mView.mGestureRecognizer.getLastTwoFingerPrimaryY()
                    : mView.mGestureRecognizer.getLastTwoFingerMidY();
                mView.sendMouseClickAt(clickX, clickY, mView.mTouchMouseTwoFingerTapButton);
                return true;
            }
            if (mView.mTouchMouseTwoFingerTapButton == TerminalView.TOUCH_MOUSE_ACTION_NONE) {
                return true;
            }
        }
        mView.requestFocus();
        return mView.mClient != null && mView.mClient.onTwoFingerTap(event);
    }

    @Override
    public boolean onScroll(MotionEvent e, float distanceX, float distanceY) {
        if (mView.mClient != null) mView.mClient.dismissLinkActionMode();
        if (mView.mEmulator == null || mView.mRenderer == null || mView.mGestureRecognizer.isScalingOrJustScaled()) return true;
        boolean isHardwareMouse = e.isFromSource(InputDevice.SOURCE_MOUSE);
        if (mView.mEmulator.isMouseTrackingActive() && isHardwareMouse && !mView.isSelectingText()) {
            // Mouse button-moved events are already dispatched directly by onTouchEvent().
            return true;
        }
        int scrollRoute = TerminalInputUtils.resolveScrollRoute(
            mView.isSelectingText(),
            mView.mEmulator.isAlternateBufferActive(),
            mView.mEmulator.isMouseTrackingActive(),
            isHardwareMouse,
            mView.mTouchMouseSimulationEnabled,
            mView.mTuiScrollMode);
        if (scrollRoute == TerminalInputUtils.SCROLL_ROUTE_NONE) {
            return true;
        }
        if (!isHardwareMouse && mView.mScrollAxisLock == TerminalView.SCROLL_AXIS_NONE) {
            mView.mScrollAccumX += Math.abs(distanceX);
            mView.mScrollAccumY += Math.abs(distanceY);
            float axisThreshold = Math.max(8f, mView.mTouchSlop * 0.65f);
            if (Math.max(mView.mScrollAccumX, mView.mScrollAccumY) >= axisThreshold) {
                if (mView.mScrollAccumX > mView.mScrollAccumY * 1.75f) {
                    mView.mScrollAxisLock = TerminalView.SCROLL_AXIS_HORIZONTAL;
                } else {
                    mView.mScrollAxisLock = TerminalView.SCROLL_AXIS_VERTICAL;
                }
            } else {
                return true;
            }
        }
        if (!isHardwareMouse && mView.mScrollAxisLock == TerminalView.SCROLL_AXIS_HORIZONTAL) {
            return true;
        }
        mScrolledWithFinger = true;
        boolean tuiTarget = !isHardwareMouse && scrollRoute == TerminalInputUtils.SCROLL_ROUTE_REMOTE_TUI;
        boolean canOverscroll = !tuiTarget && !mView.mEmulator.isAlternateBufferActive();
        int viewHeight = Math.max(1, mView.getHeight());
        float displacement = mView.getWidth() > 0 ? Math.max(0f, Math.min(1f, e.getX() / mView.getWidth())) : 0.5f;
        float effectiveDistanceY = distanceY;
        if (canOverscroll) {
            if (effectiveDistanceY > 0f && TerminalView.getEdgeEffectDistance(mView.mTopEdgeEffect) > 0f) {
                float consumed = TerminalView.pullEdgeEffect(mView.mTopEdgeEffect, -effectiveDistanceY / viewHeight, displacement) * viewHeight;
                effectiveDistanceY += consumed;
                mView.postInvalidateOnAnimation();
            } else if (effectiveDistanceY < 0f && TerminalView.getEdgeEffectDistance(mView.mBottomEdgeEffect) > 0f) {
                float consumed = TerminalView.pullEdgeEffect(mView.mBottomEdgeEffect, effectiveDistanceY / viewHeight, 1f - displacement) * viewHeight;
                effectiveDistanceY -= consumed;
                mView.postInvalidateOnAnimation();
            }
        }
        float stepPx = mView.mRenderer.mFontLineSpacing;
        if (tuiTarget) {
            effectiveDistanceY *= mView.mTuiScrollSpeedMultiplier;
            if (mView.mTuiScrollMode == TerminalView.TUI_SCROLL_MODE_PAGE) {
                stepPx = mView.mRenderer.mFontLineSpacing * 4.0f;
            }
        }
        distanceY = effectiveDistanceY + mView.mScrollRemainder;
        int deltaRows = (int) (distanceY / stepPx);
        mView.mScrollRemainder = distanceY - deltaRows * stepPx;
        mView.doScroll(e, deltaRows);
        if (canOverscroll) {
            int histRows = mView.mEmulator.getActiveTranscriptRows();
            if (mView.mTopRow > -histRows) {
                mView.mHitTopBoundaryInGesture = false;
            }
            if (mView.mTopRow < 0) {
                mView.mHitBottomBoundaryInGesture = false;
            }
            if (effectiveDistanceY < 0f && mView.mTopRow <= -histRows) {
                TerminalView.pullEdgeEffect(mView.mTopEdgeEffect, Math.abs(effectiveDistanceY) / viewHeight, displacement);
                if (!mView.mHitTopBoundaryInGesture) {
                    mView.mHitTopBoundaryInGesture = true;
                    mView.performScrollBoundaryHaptic();
                }
                mView.postInvalidateOnAnimation();
            } else if (effectiveDistanceY > 0f && mView.mTopRow >= 0) {
                TerminalView.pullEdgeEffect(mView.mBottomEdgeEffect, Math.abs(effectiveDistanceY) / viewHeight, 1f - displacement);
                if (!mView.mHitBottomBoundaryInGesture) {
                    mView.mHitBottomBoundaryInGesture = true;
                    mView.performScrollBoundaryHaptic();
                }
                mView.postInvalidateOnAnimation();
            }
        }
        return true;
    }

    @Override
    public boolean onTwoFingerScroll(MotionEvent e, float dy) {
        if (mView.mClient != null) mView.mClient.dismissLinkActionMode();
        if (mView.mEmulator == null || mView.mRenderer == null || mView.isSelectingText()) return true;
        boolean altScreen = mView.mEmulator.isAlternateBufferActive();
        boolean mainScreenHistoryBypass = !altScreen
            && (mView.mEmulator.getActiveTranscriptRows() > 0
                || !mView.mEmulator.isMouseTrackingActive()
                || !mView.mTouchMouseSimulationEnabled
                || mView.mTuiTwoFingerScrollMode == TerminalView.TUI_SCROLL_MODE_HISTORY);
        if (!mainScreenHistoryBypass) {
            boolean mouseWheelMode = mView.mTuiTwoFingerScrollMode == TerminalView.TUI_SCROLL_MODE_AUTO
                && mView.mEmulator.isMouseTrackingActive()
                && mView.mTouchMouseSimulationEnabled;
            boolean pageMode = mView.mTuiTwoFingerScrollMode == TerminalView.TUI_SCROLL_MODE_PAGE
                || (mView.mTuiTwoFingerScrollMode == TerminalView.TUI_SCROLL_MODE_AUTO && !mouseWheelMode);
            float stepPx = pageMode
                ? mView.mRenderer.mFontLineSpacing * 3.5f
                : mView.mRenderer.mFontLineSpacing;
            mView.mTwoFingerScrollRemainder += dy * mView.mTuiScrollSpeedMultiplier;
            int steps = (int) (mView.mTwoFingerScrollRemainder / stepPx);
            if (steps != 0) {
                mView.mTwoFingerScrollRemainder -= steps * stepPx;
                if (!mView.mTwoFingerScrollHapticFired) {
                    mView.mTwoFingerScrollHapticFired = true;
                    mView.performSelectionHaptic();
                }
                mView.doAltViewportScroll(
                    mView.mGestureRecognizer.getLastTwoFingerMidX(),
                    mView.mGestureRecognizer.getLastTwoFingerMidY(),
                    steps < 0,
                    Math.abs(steps)
                );
            }
        } else {
            mView.mTwoFingerScrollRemainder += dy * 3f;
            int deltaRows = (int) (mView.mTwoFingerScrollRemainder / mView.mRenderer.mFontLineSpacing);
            if (deltaRows != 0) {
                mView.mTwoFingerScrollRemainder -= deltaRows * mView.mRenderer.mFontLineSpacing;
                if (!mView.mTwoFingerScrollHapticFired) {
                    mView.mTwoFingerScrollHapticFired = true;
                    mView.performSelectionHaptic();
                }
                mView.scrollTranscriptBy(deltaRows);
            }
        }
        return true;
    }

    @Override
    public boolean onScale(float focusX, float focusY, float scale) {
        if (mView.mEmulator == null || mView.isSelectingText()) return true;
        mView.mScaleFactor *= scale;
        if (mView.mClient != null) mView.mScaleFactor = mView.mClient.onScale(mView.mScaleFactor);
        return true;
    }

    @Override
    public void onScaleBegin() {
        mView.mScaleFactor = 1.0f;
        mView.mScrollRemainder = 0.0f;
        mView.mTwoFingerScrollRemainder = 0f;
        mView.mLastZoomHapticTextSize = mView.mRenderer != null ? mView.mRenderer.mTextSize : -1;
        if (mView.mTopRowAtTouchDown == 0 && mView.mTopRow < 0 && mView.mTopRow >= -2
                && (SystemClock.uptimeMillis() - mView.mTouchDownUptimeMs) < 180L) {
            mView.setTopRow(0);
        }
        if (!mView.mScroller.isFinished()) {
            mView.mScroller.abortAnimation();
            mView.mFlingRunnable.stop();
        }
    }

    @Override
    public void onScaleEnd() {
        mView.flushPendingTextSize();
        mView.mLastZoomHapticTextSize = -1;
        if (mView.mClient != null) mView.mClient.onScaleEnd();
    }

    @Override
    public boolean onFling(final MotionEvent e2, float velocityX, float velocityY) {
        if (mView.mEmulator == null || mView.mRenderer == null || mView.mGestureRecognizer.isScalingOrJustScaled()) return true;
        boolean isHardwareMouse = e2 != null && e2.isFromSource(InputDevice.SOURCE_MOUSE);
        if (!isHardwareMouse
                && (mView.mScrollAxisLock == TerminalView.SCROLL_AXIS_HORIZONTAL || Math.abs(velocityX) > Math.abs(velocityY) * 1.25f)) {
            return true;
        }
        // Do not start scrolling until last fling has been taken care of:
        if (!mView.mScroller.isFinished()) {
            mView.mScroller.abortAnimation();
            mView.mFlingRunnable.stop();
        }

        final boolean mouseTrackingAtStartOfFling = mView.mEmulator.isMouseTrackingActive();
        final boolean altBufferAtStartOfFling = mView.mEmulator.isAlternateBufferActive();
        final int scrollRoute = TerminalInputUtils.resolveScrollRoute(
            mView.isSelectingText(),
            altBufferAtStartOfFling,
            mouseTrackingAtStartOfFling,
            isHardwareMouse,
            mView.mTouchMouseSimulationEnabled,
            mView.mTuiScrollMode);
        if (scrollRoute == TerminalInputUtils.SCROLL_ROUTE_NONE) {
            return true;
        }
        final boolean tuiTarget = (scrollRoute == TerminalInputUtils.SCROLL_ROUTE_REMOTE_TUI);
        if (tuiTarget) {
            int maxDistPx = TerminalInputUtils.computeAltBufferFlingMaxPixels(mView.mEmulator.mRows, mView.mRenderer.mFontLineSpacing);
            float velScale = (mView.mTuiScrollMode == TerminalView.TUI_SCROLL_MODE_PAGE)
                ? 0.25f
                : (0.45f * mView.mTuiScrollSpeedMultiplier);
            mView.mScroller.fling(0, 0, 0, -(int) (velocityY * velScale), 0, 0, -maxDistPx, maxDistPx);
        } else {
            int startY = mView.mTopRow * mView.mRenderer.mFontLineSpacing;
            int minY = -mView.mEmulator.getActiveTranscriptRows() * mView.mRenderer.mFontLineSpacing;
            int maxY = 0;
            mView.mScroller.fling(0, startY, 0, -(int) velocityY, 0, 0, minY, maxY);
        }

        mView.mFlingRunnable.start(e2, mouseTrackingAtStartOfFling, altBufferAtStartOfFling, scrollRoute);
        return true;
    }

    @Override
    public boolean onDown(float x, float y) {
        mScrolledWithFinger = false;
        mView.mScrollRemainder = 0.0f;
        mView.mTwoFingerScrollRemainder = 0f;
        mView.mScrollAxisLock = TerminalView.SCROLL_AXIS_NONE;
        mView.mScrollAccumX = 0f;
        mView.mScrollAccumY = 0f;
        mView.mHitTopBoundaryInGesture = false;
        mView.mHitBottomBoundaryInGesture = false;
        mView.mTwoFingerScrollHapticFired = false;
        mView.mTopRowAtTouchDown = mView.mTopRow;
        mView.mTouchDownUptimeMs = SystemClock.uptimeMillis();
        mView.mDownAbortedFling = !mView.mScroller.isFinished();
        if (mView.mDownAbortedFling) {
            mView.mScroller.abortAnimation();
            mView.mFlingRunnable.stop();
        }
        return false;
    }

    @Override
    public void onCancel() {
        mScrolledWithFinger = false;
        mView.mScrollRemainder = 0.0f;
        mView.mTwoFingerScrollRemainder = 0f;
        mView.mScrollAxisLock = TerminalView.SCROLL_AXIS_NONE;
        mView.mScrollAccumX = 0f;
        mView.mScrollAccumY = 0f;
        mView.mHitTopBoundaryInGesture = false;
        mView.mHitBottomBoundaryInGesture = false;
        mView.mTwoFingerScrollHapticFired = false;
        mView.mScaleFactor = 1.0f;
        mView.mLastZoomHapticTextSize = -1;
        mView.releaseEdgeEffects();
        mView.flushPendingTextSize();
        if (mView.mClient != null) mView.mClient.onScaleEnd();
    }

    @Override
    public void onLongPress(MotionEvent event) {
        if (mView.mGestureRecognizer.isScalingOrJustScaled()) return;
        if (mView.mClient != null) mView.mClient.dismissLinkActionMode();
        if (mView.mClient != null && mView.mClient.onLongPress(mView, event)) return;
        if (!mView.isSelectingText()) {
            if (mView.mGestureHapticEnabled) {
                mView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            }
            mView.startTextSelectionMode(event);
        }
    }
}
