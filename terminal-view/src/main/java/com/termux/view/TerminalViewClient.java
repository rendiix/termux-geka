package com.termux.view;

import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

import com.termux.terminal.TerminalSession;

/**
 * The interface for communication between {@link TerminalView} and its client. It allows for getting
 * various  configuration options from the client and for sending back data to the client like logs,
 * key events, both hardware and IME (which makes it different from that available with
 * {@link View#setOnKeyListener(View.OnKeyListener)}, etc. It must be set for the
 * {@link TerminalView} through {@link TerminalView#setTerminalViewClient(TerminalViewClient)}.
 */
public interface TerminalViewClient {

    /**
     * Callback function on scale events according to {@link ScaleGestureDetector#getScaleFactor()}.
     */
    float onScale(float scale);

    /**
     * Callback invoked when a pinch-scale gesture finishes or is cancelled.
     */
    default void onScaleEnd() {}



    /**
     * On a single tap on the terminal if terminal mouse reporting not enabled.
     */
    void onSingleTapUp(MotionEvent e);

    boolean shouldBackButtonBeMappedToEscape();

    boolean shouldEnforceCharBasedInput();

    boolean shouldUseCtrlSpaceWorkaround();

    boolean isTerminalViewSelected();



    void copyModeChanged(boolean copyMode);



    boolean onKeyDown(int keyCode, KeyEvent e, TerminalSession session);

    boolean onKeyUp(int keyCode, KeyEvent e);

    boolean onLongPress(MotionEvent event);

    default boolean onLongPress(TerminalView view, MotionEvent event) {
        return onLongPress(event);
    }



    boolean readControlKey();

    boolean readAltKey();

    boolean readShiftKey();

    boolean readFnKey();



    boolean onCodePoint(int codePoint, boolean ctrlDown, TerminalSession session);


    void onEmulatorSet();


    void logError(String tag, String message);

    void logWarn(String tag, String message);

    void logInfo(String tag, String message);

    void logDebug(String tag, String message);

    void logVerbose(String tag, String message);

    void logStackTraceWithMessage(String tag, String message, Exception e);

    void logStackTrace(String tag, Exception e);

    default void dismissLinkActionMode() {}

    default boolean hasLinkTargetPill() {
        return false;
    }

    default boolean onDoubleTap(MotionEvent e) {
        return false;
    }

    default boolean onTripleTap(MotionEvent e) {
        return false;
    }

    default boolean onTwoFingerTap(MotionEvent e) {
        return false;
    }

    /**
     * Intercepts context menu presentation (e.g. selection "More", hardware menu, or secondary click).
     * Return true if the client presents its own UI instead of Android's platform ContextMenu.
     */
    default boolean onShowContextMenu() {
        return false;
    }

    /**
     * Intercepts the floating text selection toolbar.
     * Return true if the client presents its own floating selection UI instead of platform ActionMode.
     */
    default boolean onShowTextSelectionMenu(int left, int top, int right, int bottom, boolean isMultiLine, boolean isBlockMode) {
        return false;
    }

    /**
     * Notifies the client when the text selection bounds, mode, or drag-visibility changes.
     */
    default void onUpdateTextSelectionMenu(int left, int top, int right, int bottom, boolean isMultiLine, boolean isBlockMode, boolean hidden) {}

    /**
     * Notifies the client to dismiss its custom text selection UI.
     */
    default void onHideTextSelectionMenu() {}

    /**
     * Returns whether a view visibility callback may demote the attached session to background.
     */
    default boolean shouldSetSessionBackground() {
        return true;
    }

}
