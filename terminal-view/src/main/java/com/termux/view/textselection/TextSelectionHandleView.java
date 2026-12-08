package com.termux.view.textselection;

import android.annotation.SuppressLint;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.WindowManager;
import android.widget.PopupWindow;

import com.termux.view.R;
import com.termux.view.TerminalView;
import com.termux.view.support.PopupWindowCompatGingerbread;

@SuppressLint("ViewConstructor")
public class TextSelectionHandleView extends View {
    private final TerminalView terminalView;
    private PopupWindow mHandle;
    private final CursorController mCursorController;

    private final Drawable mHandleLeftDrawable;
    private final Drawable mHandleRightDrawable;
    private Drawable mHandleDrawable;

    private boolean mIsDragging;

    final int[] mTempCoords = new int[2];
    Rect mTempRect;

    private int mPointX;
    private int mPointY;
    private float mTouchToWindowOffsetX;
    private float mTouchToWindowOffsetY;
    private float mHotspotX;
    private float mHotspotY;
    private float mTouchOffsetY;
    private int mLastParentX;
    private int mLastParentY;
    private int mLastWindowX = Integer.MIN_VALUE;
    private int mLastWindowY = Integer.MIN_VALUE;
    private int mLastPopupWidth = Integer.MIN_VALUE;
    private int mLastPopupHeight = Integer.MIN_VALUE;
    private boolean mLastPopupShowing = false;

    private int mHandleHeight;
    private int mHandleWidth;

    private int mLogicalOrientation;
    private int mOrientation;

    public static final int LEFT = 0;
    public static final int RIGHT = 2;

    private long mLastTime;

    public TextSelectionHandleView(TerminalView terminalView, CursorController cursorController, int initialOrientation) {
        super(terminalView.getContext());
        this.terminalView = terminalView;
        mCursorController = cursorController;
        mLogicalOrientation = initialOrientation;

        mHandleLeftDrawable = getContext().getDrawable(R.drawable.text_select_handle_left_material);
        mHandleRightDrawable = getContext().getDrawable(R.drawable.text_select_handle_right_material);

        setOrientation(mLogicalOrientation);
    }

    private void initHandle() {
        if (mHandle != null) {
            mHandle.setContentView(this);
            return;
        }
        mHandle = new PopupWindow(terminalView.getContext(), null,
            android.R.attr.textSelectHandleWindowStyle);
        mHandle.setSplitTouchEnabled(true);
        mHandle.setClippingEnabled(false);
        mHandle.setWidth(ViewGroup.LayoutParams.WRAP_CONTENT);
        mHandle.setHeight(ViewGroup.LayoutParams.WRAP_CONTENT);
        mHandle.setBackgroundDrawable(null);
        mHandle.setAnimationStyle(0);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            mHandle.setWindowLayoutType(WindowManager.LayoutParams.TYPE_APPLICATION_SUB_PANEL);
            mHandle.setEnterTransition(null);
            mHandle.setExitTransition(null);
        } else {
            PopupWindowCompatGingerbread.setWindowLayoutType(mHandle, WindowManager.LayoutParams.TYPE_APPLICATION_SUB_PANEL);
        }
        mHandle.setContentView(this);
    }

    public void setOrientation(int orientation) {
        mOrientation = orientation;
        int handleWidth = 0;
        switch (orientation) {
            case LEFT: {
                mHandleDrawable = mHandleLeftDrawable;
                handleWidth = mHandleDrawable.getIntrinsicWidth();
                mHotspotX = (handleWidth * 3) / (float) 4;
                break;
            }

            case RIGHT: {
                mHandleDrawable = mHandleRightDrawable;
                handleWidth = mHandleDrawable.getIntrinsicWidth();
                mHotspotX = handleWidth / (float) 4;
                break;
            }
        }

        mHandleHeight = mHandleDrawable.getIntrinsicHeight();

        mHandleWidth = handleWidth;
        mTouchOffsetY = -mHandleHeight * 0.3f;
        mHotspotY = 0;
        invalidate();
    }

    public void show() {
        showInternal(null, false);
    }

    private void showInternal(int[] precomputedCoords, boolean clipComputed) {
        if (!terminalView.isAttachedToWindow() || terminalView.getWindowToken() == null
                || !isPositionVisible(precomputedCoords, clipComputed)) {
            hide();
            return;
        }

        // We remove handle from its parent first otherwise the following exception may be thrown
        // java.lang.IllegalStateException: The specified child already has a parent. You must call removeView() on the child's parent first.
        removeFromParent();

        initHandle(); // init the handle
        invalidate(); // invalidate to make sure onDraw is called

        final int[] coords = mTempCoords;
        if (precomputedCoords == null) {
            terminalView.getLocationInWindow(coords);
        }
        int showX = coords[0] + mPointX;
        int showY = coords[1] + mPointY;

        if (mHandle != null) {
            try {
                mHandle.showAtLocation(terminalView, 0, showX, showY);
                mLastWindowX = showX;
                mLastWindowY = showY;
                mLastPopupWidth = getWidth() > 0 ? getWidth() : -1;
                mLastPopupHeight = getHeight() > 0 ? getHeight() : -1;
                mLastPopupShowing = true;
            } catch (WindowManager.BadTokenException ignored) {
                hide();
            }
        }
    }

    public void hide() {
        mIsDragging = false;
        mLastPopupShowing = false;
        mLastWindowX = Integer.MIN_VALUE;
        mLastWindowY = Integer.MIN_VALUE;

        if (mHandle != null) {
            mHandle.dismiss();

            // We remove handle from its parent, otherwise it may still be shown in some cases even after the dismiss call
            removeFromParent();
        }
        invalidate();
    }

    public void removeFromParent() {
        if (!isParentNull()) {
            ((ViewGroup)this.getParent()).removeView(this);
        }
    }

    public void positionAtCursor(final int cx, final int cy, boolean forceOrientationCheck) {
        int x = terminalView.getPointX(cx);
        int y = terminalView.getPointY(cy + 1);
        moveTo(x, y, forceOrientationCheck);
    }

    private void moveTo(int x, int y, boolean forceOrientationCheck) {
        final int[] coords = mTempCoords;
        terminalView.getLocationInWindow(coords);

        boolean clipComputed = checkChangedOrientation(x, forceOrientationCheck, coords);
        mPointX = (int) (x - mHotspotX);
        mPointY = y;

        if (isPositionVisible(coords, clipComputed)) {
            if (isShowing()) {
                int x1 = coords[0] + mPointX;
                int y1 = coords[1] + mPointY;
                if (mHandle != null) {
                    int w = getWidth() > 0 ? getWidth() : -1;
                    int h = getHeight() > 0 ? getHeight() : -1;
                    if (forceOrientationCheck || !mLastPopupShowing
                            || x1 != mLastWindowX || y1 != mLastWindowY
                            || w != mLastPopupWidth || h != mLastPopupHeight) {
                        mHandle.update(x1, y1, w, h);
                        mLastWindowX = x1;
                        mLastWindowY = y1;
                        mLastPopupWidth = w;
                        mLastPopupHeight = h;
                        mLastPopupShowing = true;
                    }
                }
            } else {
                showInternal(coords, clipComputed);
            }

            if (mIsDragging) {
                if (coords[0] != mLastParentX || coords[1] != mLastParentY) {
                    mTouchToWindowOffsetX += coords[0] - mLastParentX;
                    mTouchToWindowOffsetY += coords[1] - mLastParentY;
                    mLastParentX = coords[0];
                    mLastParentY = coords[1];
                }
            }
        } else {
            hide();
        }
    }

    public void setLogicalOrientation(int orientation) {
        if (mLogicalOrientation == orientation) {
            return;
        }
        mLogicalOrientation = orientation;
        changeOrientation(orientation);
    }

    public void changeOrientation(int orientation) {
        if (mOrientation != orientation) {
            setOrientation(orientation);
        }
    }

    private boolean computeVisibleClip(Rect clip) {
        final TerminalView hostView = terminalView;
        clip.left = hostView.getPaddingLeft();
        clip.top = hostView.getPaddingTop();
        clip.right = hostView.getWidth() - hostView.getPaddingRight();
        clip.bottom = hostView.getHeight() - hostView.getPaddingBottom();

        final ViewParent parent = hostView.getParent();
        return parent != null && parent.getChildVisibleRect(hostView, clip, null);
    }

    private boolean checkChangedOrientation(int posX, boolean force, int[] coords) {
        if (!mIsDragging && !force) {
            return false;
        }
        long millis = SystemClock.uptimeMillis();
        if (millis - mLastTime < 50 && !force) {
            return false;
        }
        mLastTime = millis;

        if (mTempRect == null) {
            mTempRect = new Rect();
        }
        final Rect clip = mTempRect;
        if (!computeVisibleClip(clip)) {
            return false;
        }

        final int windowPosX = coords[0] + posX;

        if (windowPosX - mHandleWidth < clip.left) {
            changeOrientation(RIGHT);
        } else if (windowPosX + mHandleWidth > clip.right) {
            changeOrientation(LEFT);
        } else {
            changeOrientation(mLogicalOrientation);
        }
        return true;
    }

    private boolean isPositionVisible(int[] precomputedCoords, boolean clipComputed) {
        // Always show a dragging handle.
        if (mIsDragging) {
            return true;
        }

        if (mTempRect == null) {
            mTempRect = new Rect();
        }
        final Rect clip = mTempRect;
        if (!clipComputed && !computeVisibleClip(clip)) {
            return false;
        }

        final int[] coords = mTempCoords;
        if (precomputedCoords == null) {
            terminalView.getLocationInWindow(coords);
        }
        final int posX = coords[0] + mPointX + (int) mHotspotX;
        final int posY = coords[1] + mPointY + (int) mHotspotY;

        return posX >= clip.left && posX <= clip.right &&
            posY >= clip.top && posY <= clip.bottom;
    }

    @Override
    public void onDraw(Canvas c) {
        final int width = mHandleDrawable.getIntrinsicWidth();
        int height = mHandleDrawable.getIntrinsicHeight();
        mHandleDrawable.setBounds(0, 0, width, height);
        mHandleDrawable.draw(c);
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        terminalView.updateFloatingToolbarVisibility(event);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                final float rawX = event.getRawX();
                final float rawY = event.getRawY();
                mTouchToWindowOffsetX = rawX - (mPointX + mHotspotX);
                mTouchToWindowOffsetY = rawY - mPointY;
                final int[] coords = mTempCoords;
                terminalView.getLocationInWindow(coords);
                mLastParentX = coords[0];
                mLastParentY = coords[1];
                mIsDragging = true;
                break;
            }

            case MotionEvent.ACTION_MOVE: {
                final float rawX = event.getRawX();
                final float rawY = event.getRawY();

                final float newPosX = rawX - mTouchToWindowOffsetX;
                final float newPosY = rawY - mTouchToWindowOffsetY + mHotspotY + mTouchOffsetY;

                mCursorController.updatePosition(this, Math.round(newPosX), Math.round(newPosY));
                break;
            }

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                mIsDragging = false;
                mCursorController.onHandleDragEnd(this);
        }
        return true;
    }

    @Override
    public void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        setMeasuredDimension(mHandleDrawable.getIntrinsicWidth(),
            mHandleDrawable.getIntrinsicHeight());
    }

    public int getHandleHeight() {
        return mHandleHeight;
    }

    public boolean isShowing() {
        if (mHandle != null)
            return mHandle.isShowing();
        else
            return false;
    }

    public boolean isParentNull() {
        return this.getParent() == null;
    }

    public boolean isDragging() {
        return mIsDragging;
    }

}
