package com.termux.app.terminal.io;

import android.graphics.Rect;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;

import com.termux.R;
import com.termux.app.TermuxActivity;
import com.termux.app.terminal.FullscreenInsetsPolicy;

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
    private final Rect mVisibleRect = new Rect();
    private final int[] mContainerLocation = new int[2];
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

    /**
     * Computes the target height for {@code mChildOfContent} on API < 30 fullscreen devices without
     * letting top notch/status-bar insets pollute IME occlusion detection, without adding nav bar
     * height (which pushes Extra Keys row 2 behind the keyboard), and without double-shrinking
     * when {@code childPaddingBottom} or {@code childBottomMargin} already reserves IME space.
     */
    public static int computeTargetChildHeight(int containerTopOnScreen,
                                               int containerHeight,
                                               int rootHeight,
                                               int visibleFrameBottom,
                                               int childPaddingBottom,
                                               int childBottomMargin) {
        if (containerHeight <= 0 || rootHeight <= 0 || visibleFrameBottom <= 0) {
            return ViewGroup.LayoutParams.MATCH_PARENT;
        }
        int containerBottomOnScreen = containerTopOnScreen + containerHeight;
        int bottomOcclusion = containerBottomOnScreen - visibleFrameBottom;
        if (bottomOcclusion <= (rootHeight / 4)) {
            return ViewGroup.LayoutParams.MATCH_PARENT;
        }
        int alreadyReservedBottom = Math.max(0, childPaddingBottom) + Math.max(0, childBottomMargin);
        int remainingOcclusion = bottomOcclusion - alreadyReservedBottom;
        if (remainingOcclusion <= 0) {
            return ViewGroup.LayoutParams.MATCH_PARENT;
        }
        int targetHeight = containerHeight - remainingOcclusion;
        if (targetHeight <= 0 || targetHeight >= containerHeight) {
            return ViewGroup.LayoutParams.MATCH_PARENT;
        }
        return targetHeight;
    }

    private FullScreenWorkAround(TermuxActivity activity, View childOfContent) {
        mActivityRef = new WeakReference<>(activity);
        mChildOfContent = childOfContent;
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

    void possiblyResizeChildOfContent() {
        TermuxActivity activity = mActivityRef.get();
        if (activity == null || !activity.isVisible()) return;
        ViewGroup.LayoutParams layoutParams = mChildOfContent.getLayoutParams();
        if (!mChildOfContent.isAttachedToWindow() || layoutParams == null) return;
        boolean inMultiWindow = activity.isInMultiWindowMode();
        boolean useWorkAround = activity.getProperties() != null
            && FullscreenInsetsPolicy.shouldUseFullScreenWorkAround(
                Build.VERSION.SDK_INT,
                activity.getProperties().isUsingFullScreen(),
                activity.getProperties().isUsingFullScreenWorkAround(),
                inMultiWindow
            );
        if (!useWorkAround) {
            if (layoutParams.height != ViewGroup.LayoutParams.MATCH_PARENT) {
                layoutParams.height = ViewGroup.LayoutParams.MATCH_PARENT;
                mChildOfContent.requestLayout();
            }
            return;
        }
        View rootView = mChildOfContent.getRootView();
        if (rootView == null) return;
        int rootHeight = rootView.getHeight();
        if (rootHeight <= 0) return;

        mChildOfContent.getWindowVisibleDisplayFrame(mVisibleRect);

        // Measure against the constant parent container (android.R.id.content) so shrinking
        // mChildOfContent does not feed back into containerHeight on subsequent layout passes.
        View containerView = (mChildOfContent.getParent() instanceof View)
            ? (View) mChildOfContent.getParent()
            : rootView;
        int containerHeight = containerView.getHeight() > 0 ? containerView.getHeight() : rootHeight;
        containerView.getLocationOnScreen(mContainerLocation);

        int childBottomMargin = (layoutParams instanceof ViewGroup.MarginLayoutParams)
            ? ((ViewGroup.MarginLayoutParams) layoutParams).bottomMargin
            : 0;

        int targetHeight = computeTargetChildHeight(
            mContainerLocation[1],
            containerHeight,
            rootHeight,
            mVisibleRect.bottom,
            mChildOfContent.getPaddingBottom(),
            childBottomMargin
        );
        if (layoutParams.height != targetHeight) {
            layoutParams.height = targetHeight;
            mChildOfContent.requestLayout();
        }
    }

}

