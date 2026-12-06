package com.termux.app.terminal.io;

import android.graphics.Rect;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;

import com.termux.R;
import com.termux.app.TermuxActivity;

import java.lang.ref.WeakReference;

/**
 * Work around for fullscreen mode in Termux to fix ExtraKeysView not being visible.
 * This class is derived from:
 * https://stackoverflow.com/questions/7417123/android-how-to-adjust-layout-in-full-screen-mode-when-softkeyboard-is-visible
 * and has some additional tweaks
 * ---
 * For more information, see https://issuetracker.google.com/issues/36911528
 */
public class FullScreenWorkAround {
    private final WeakReference<TermuxActivity> mActivityRef;
    private final View mChildOfContent;
    private int mUsableHeightPrevious;
    private final Rect mVisibleRect = new Rect();
    private final ViewGroup.LayoutParams mViewGroupLayoutParams;
    private final ViewTreeObserver.OnGlobalLayoutListener mLayoutListener = this::possiblyResizeChildOfContent;

    public static void apply(TermuxActivity activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) return;
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        ViewGroup content = activity.findViewById(android.R.id.content);
        if (content == null || content.getChildCount() == 0) return;
        View child = content.getChildAt(0);
        if (child == null || Boolean.TRUE.equals(child.getTag(R.id.termux_fullscreen_workaround_applied))) return;
        child.setTag(R.id.termux_fullscreen_workaround_applied, Boolean.TRUE);
        new FullScreenWorkAround(activity, child);
    }

    private FullScreenWorkAround(TermuxActivity activity, View childOfContent) {
        mActivityRef = new WeakReference<>(activity);
        mChildOfContent = childOfContent;
        mViewGroupLayoutParams = mChildOfContent.getLayoutParams();
        mChildOfContent.getViewTreeObserver().addOnGlobalLayoutListener(mLayoutListener);
        mChildOfContent.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
                ViewTreeObserver vto = v.getViewTreeObserver();
                if (vto.isAlive()) {
                    vto.removeOnGlobalLayoutListener(mLayoutListener);
                    vto.addOnGlobalLayoutListener(mLayoutListener);
                }
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                ViewTreeObserver vto = v.getViewTreeObserver();
                if (vto.isAlive()) {
                    vto.removeOnGlobalLayoutListener(mLayoutListener);
                }
                v.setTag(R.id.termux_fullscreen_workaround_applied, null);
                v.removeOnAttachStateChangeListener(this);
            }
        });
    }

    private void possiblyResizeChildOfContent() {
        TermuxActivity activity = mActivityRef.get();
        if (activity == null || !activity.isVisible()) return;
        if (!mChildOfContent.isAttachedToWindow() || mViewGroupLayoutParams == null) return;
        View rootView = mChildOfContent.getRootView();
        if (rootView == null) return;
        int usableHeightNow = computeUsableHeight();
        if (usableHeightNow != mUsableHeightPrevious) {
            int usableHeightSansKeyboard = rootView.getHeight();
            int heightDifference = usableHeightSansKeyboard - usableHeightNow;
            if (heightDifference > (usableHeightSansKeyboard / 4)) {
                // keyboard probably just became visible

                // ensures that usable layout space does not extend behind the
                // soft keyboard, causing the extra keys to not be visible
                mViewGroupLayoutParams.height = (usableHeightSansKeyboard - heightDifference) + getNavBarHeight();
            } else {
                // keyboard probably just became hidden
                mViewGroupLayoutParams.height = usableHeightSansKeyboard;
            }
            mChildOfContent.requestLayout();
            mUsableHeightPrevious = usableHeightNow;
        }
    }

    private int getNavBarHeight() {
        TermuxActivity activity = mActivityRef.get();
        return activity != null ? activity.getNavBarHeight() : 0;
    }

    private int computeUsableHeight() {
        mChildOfContent.getWindowVisibleDisplayFrame(mVisibleRect);
        return (mVisibleRect.bottom - mVisibleRect.top);
    }

}

