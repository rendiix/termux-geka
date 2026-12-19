package com.termux.view;

/** Pure-JVM helpers for terminal input, IME deletion math, and fling bounds. */
final class TerminalInputUtils {

    private TerminalInputUtils() {}

    /**
     * Compute pixel clamp distance for alternate-buffer and mouse-tracking fling scrolling
     * (2 viewports of {@code rows} lines at {@code fontLineSpacing} pixels per line).
     */
    static int computeAltBufferFlingMaxPixels(int rows, int fontLineSpacing) {
        return Math.max(1, rows) * 2 * Math.max(1, fontLineSpacing);
    }

    /**
     * Compute how many left/right delete key events must be sent to the terminal after consuming
     * any characters/composing text inside the {@link android.text.Editable} buffer.
     *
     * @return 2-element array {@code [terminalLeftDeletes, terminalRightDeletes]}.
     */
    static int[] computeTerminalDeleteCounts(int editableLength, int selectionStart, int selectionEnd,
                                             int leftLength, int rightLength) {
        int len = Math.max(0, editableLength);
        int start;
        int end;
        if (selectionStart < 0 || selectionEnd < 0) {
            start = len;
            end = len;
        } else {
            int rawStart = Math.min(selectionStart, selectionEnd);
            int rawEnd = Math.max(selectionStart, selectionEnd);
            start = Math.max(0, Math.min(len, rawStart));
            end = Math.max(0, Math.min(len, rawEnd));
        }

        int reqLeft = Math.max(0, leftLength);
        int reqRight = Math.max(0, rightLength);

        int consumedLeft = Math.min(reqLeft, start);
        int terminalLeft = reqLeft - consumedLeft;

        int consumedRight = Math.min(reqRight, len - end);
        int terminalRight = reqRight - consumedRight;

        return new int[] { terminalLeft, terminalRight };
    }

    /**
     * Code-point-aware variant of {@link #computeTerminalDeleteCounts} for
     * {@code InputConnection#deleteSurroundingTextInCodePoints(int, int)}.
     *
     * @return 2-element array {@code [terminalLeftDeletes, terminalRightDeletes]}.
     */
    static int[] computeTerminalDeleteCountsForCodePoints(CharSequence editable, int selectionStart, int selectionEnd,
                                                          int beforeLength, int afterLength) {
        CharSequence seq = editable != null ? editable : "";
        int len = seq.length();
        int start;
        int end;
        if (selectionStart < 0 || selectionEnd < 0) {
            start = len;
            end = len;
        } else {
            int rawStart = Math.min(selectionStart, selectionEnd);
            int rawEnd = Math.max(selectionStart, selectionEnd);
            start = Math.max(0, Math.min(len, rawStart));
            end = Math.max(0, Math.min(len, rawEnd));
        }

        int availBeforeCp = Character.codePointCount(seq, 0, start);
        int availAfterCp = Character.codePointCount(seq, end, len);

        int reqBefore = Math.max(0, beforeLength);
        int reqAfter = Math.max(0, afterLength);

        int terminalLeft = reqBefore - Math.min(reqBefore, availBeforeCp);
        int terminalRight = reqAfter - Math.min(reqAfter, availAfterCp);

        return new int[] { terminalLeft, terminalRight };
    }

    /** Minimal terminal backspace + append delta between two IME composing snapshots. */
    public static final class ComposingDelta {
        public final int deleteCount;
        public final String textToAppend;

        public ComposingDelta(int deleteCount, String textToAppend) {
            this.deleteCount = deleteCount;
            this.textToAppend = textToAppend;
        }
    }

    /**
     * Computes how many code points to backspace and what suffix to append so the terminal
     * matches {@code currentEditable} given {@code previouslySynced} was already sent.
     */
    public static ComposingDelta computeComposingDelta(CharSequence previouslySynced, CharSequence currentEditable) {
        String prev = previouslySynced == null ? "" : previouslySynced.toString();
        String curr = currentEditable == null ? "" : currentEditable.toString();

        int prevLen = prev.length();
        int currLen = curr.length();
        int prefixEnd = 0;

        while (prefixEnd < prevLen && prefixEnd < currLen) {
            int prevCp = Character.codePointAt(prev, prefixEnd);
            int currCp = Character.codePointAt(curr, prefixEnd);
            if (prevCp != currCp) break;
            prefixEnd += Character.charCount(prevCp);
        }

        int deleteCount = Character.codePointCount(prev, prefixEnd, prevLen);
        String textToAppend = curr.substring(prefixEnd);
        return new ComposingDelta(deleteCount, textToAppend);
    }

    /**
     * Returns true only when pointer movement while selecting text should temporarily hide the
     * floating ActionMode toolbar (ignoring long-press tail jitter and tiny sub-slop movements).
     */
    public static boolean shouldHideFloatingToolbarOnMove(boolean ignoreUntilUp,
                                                          boolean alreadyHidden,
                                                          float rawDx,
                                                          float rawDy,
                                                          int touchSlop) {
        if (ignoreUntilUp || alreadyHidden) return false;
        return Math.hypot(rawDx, rawDy) > Math.max(1, touchSlop);
    }

    /**
     * Compute terminal grid column/row counts and cell pixel dimensions from the view bounds,
     * optional internal padding, and renderer font metrics.
     *
     * @return 4-element array {@code [columns, rows, cellWidthPx, cellHeightPx]}.
     */
    static int[] computeTerminalGridDimensions(int viewWidth, int viewHeight,
                                             int padLeft, int padRight,
                                             int padTop, int padBottom,
                                             float fontWidth, int fontLineSpacing) {
        int usableWidth = Math.max(0, viewWidth - padLeft - padRight);
        int usableHeight = Math.max(0, viewHeight - padTop - padBottom);
        float safeFontWidth = (Float.isNaN(fontWidth) || Float.isInfinite(fontWidth) || fontWidth < 1f)
            ? 1f
            : fontWidth;
        int safeLineSpacing = Math.max(1, fontLineSpacing);
        int newColumns = Math.max(4, (int) (usableWidth / safeFontWidth));
        int newRows = Math.max(4, usableHeight / safeLineSpacing);
        int cellWidthPx = Math.max(1, Math.round(safeFontWidth));
        int cellHeightPx = safeLineSpacing;
        return new int[] { newColumns, newRows, cellWidthPx, cellHeightPx };
    }

    /**
     * Determine whether {@link TerminalSession#updateSize} must run for the current layout/zoom state.
     */
    static boolean shouldUpdateTerminalSize(boolean emulatorNull,
                                            int newColumns, int oldColumns,
                                            int newRows, int oldRows,
                                            int newCellWidthPx, int oldCellWidthPx,
                                            int newCellHeightPx, int oldCellHeightPx) {
        boolean dimsChanged = emulatorNull || newColumns != oldColumns || newRows != oldRows;
        boolean cellPxChanged = !emulatorNull
            && (newCellWidthPx != oldCellWidthPx || newCellHeightPx != oldCellHeightPx);
        return dimsChanged || cellPxChanged;
    }

    static final int SCROLL_ROUTE_NONE = 0;
    static final int SCROLL_ROUTE_LOCAL_HISTORY = 1;
    static final int SCROLL_ROUTE_REMOTE_TUI = 2;

    /**
     * Decide whether a scroll gesture/wheel event should be ignored, scrolled in local transcript
     * history, or forwarded as wheel/key events to a TUI application.
     */
    static int resolveScrollRoute(boolean isSelectingText,
                                  boolean isAlternateBuffer,
                                  boolean isMouseTracking,
                                  boolean isHardwareMouse,
                                  boolean touchMouseSimulationEnabled,
                                  int tuiScrollMode) {
        if (isSelectingText) {
            return isAlternateBuffer ? SCROLL_ROUTE_NONE : SCROLL_ROUTE_LOCAL_HISTORY;
        }
        if (isHardwareMouse) {
            return (isMouseTracking || isAlternateBuffer)
                ? SCROLL_ROUTE_REMOTE_TUI
                : SCROLL_ROUTE_LOCAL_HISTORY;
        }
        boolean touchMouse = isMouseTracking && touchMouseSimulationEnabled;
        if (!isAlternateBuffer && (!touchMouse || tuiScrollMode == TerminalView.TUI_SCROLL_MODE_HISTORY)) {
            return SCROLL_ROUTE_LOCAL_HISTORY;
        }
        return SCROLL_ROUTE_REMOTE_TUI;
    }

    /**
     * Returns true when a multi-character IME commit can safely bypass per-code-point
     * dispatch and write directly as UTF-8 (while still honoring broadcast mirroring).
     */
    static boolean canUsePlainTextBulkWrite(CharSequence text,
                                            boolean inputEnabled,
                                            boolean hasSession,
                                            boolean keyLoggingEnabled,
                                            int combiningAccent,
                                            int kittyKeyboardFlags) {
        if (text == null || text.length() <= 1 || !inputEnabled || !hasSession
                || keyLoggingEnabled || combiningAccent != 0
                || (kittyKeyboardFlags & com.termux.terminal.TerminalEmulator.KITTY_FLAG_REPORT_ALL_KEYS) != 0) {
            return false;
        }
        final int len = text.length();
        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);
            if (c <= 31 || Character.isLowSurrogate(c)) {
                return false;
            }
            if (Character.isHighSurrogate(c)) {
                if (i + 1 >= len || !Character.isLowSurrogate(text.charAt(i + 1))) {
                    return false;
                }
                i++;
            }
        }
        return true;
    }

    /**
     * Safely decodes one Unicode code point at {@code index}, replacing any unpaired high or low
     * surrogate with {@link com.termux.terminal.TerminalEmulator#UNICODE_REPLACEMENT_CHAR} without
     * consuming a following valid character or letting invalid surrogates reach {@code writeCodePoint}.
     */
    static int decodeCodePointAt(CharSequence text, int index, int[] outNextIndex1) {
        final int len = text.length();
        char first = text.charAt(index);
        if (Character.isHighSurrogate(first)) {
            if (index + 1 < len) {
                char second = text.charAt(index + 1);
                if (Character.isLowSurrogate(second)) {
                    outNextIndex1[0] = index + 2;
                    return Character.toCodePoint(first, second);
                }
            }
            outNextIndex1[0] = index + 1;
            return com.termux.terminal.TerminalEmulator.UNICODE_REPLACEMENT_CHAR;
        }
        if (Character.isLowSurrogate(first)) {
            outNextIndex1[0] = index + 1;
            return com.termux.terminal.TerminalEmulator.UNICODE_REPLACEMENT_CHAR;
        }
        outNextIndex1[0] = index + 1;
        return first;
    }

}
