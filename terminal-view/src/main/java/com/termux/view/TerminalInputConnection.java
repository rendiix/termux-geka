package com.termux.view;

import android.content.Context;
import android.text.Editable;
import android.text.Selection;
import android.view.KeyEvent;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.InputMethodManager;

import com.termux.terminal.TerminalEmulator;

/**
 * {@link BaseInputConnection} bridge that translates soft keyboard / IME composing
 * deltas, deletions, and context actions into terminal key and text events.
 */
final class TerminalInputConnection extends BaseInputConnection {

    private final TerminalView mView;
    private final StringBuilder mSyncedEditable = new StringBuilder();
    private int mBatchEditDepth = 0;
    private boolean mPendingSync = false;
    private boolean mPendingClearAfterSync = false;

    TerminalInputConnection(TerminalView view) {
        super(view, true);
        mView = view;
    }

    boolean hasSyncedText() {
        return mSyncedEditable.length() > 0;
    }

    void resetComposingTracking() {
        mSyncedEditable.setLength(0);
        mPendingSync = false;
        mPendingClearAfterSync = false;
    }

    @Override
    public boolean beginBatchEdit() {
        mBatchEditDepth++;
        return super.beginBatchEdit();
    }

    @Override
    public boolean endBatchEdit() {
        boolean result = super.endBatchEdit();
        if (mBatchEditDepth > 0) {
            mBatchEditDepth--;
        }
        if (mBatchEditDepth == 0 && mPendingSync) {
            boolean clearAfterSync = mPendingClearAfterSync;
            mPendingSync = false;
            mPendingClearAfterSync = false;
            syncEditableToTerminal(clearAfterSync);
        }
        return result;
    }

    private void requestSyncEditable(boolean clearAfterSync) {
        if (mBatchEditDepth > 0) {
            mPendingSync = true;
            if (clearAfterSync) mPendingClearAfterSync = true;
        } else {
            syncEditableToTerminal(clearAfterSync);
        }
    }

    private void clearEditableAndTracking(Editable content) {
        if (content != null) {
            BaseInputConnection.removeComposingSpans(content);
            content.clear();
            Selection.setSelection(content, 0);
        }
        resetComposingTracking();
    }

    private void syncEditableToTerminal(boolean clearAfterSync) {
        Editable content = getEditable();
        if (content == null) {
            resetComposingTracking();
            return;
        }
        if (mView.mEmulator == null) {
            clearEditableAndTracking(content);
            return;
        }

        TerminalInputUtils.ComposingDelta delta = TerminalInputUtils.computeComposingDelta(mSyncedEditable, content);
        boolean consumedCtrlOrAlt = false;
        if (delta.deleteCount > 0 || !delta.textToAppend.isEmpty()) {
            if (mView.mClient != null) mView.mClient.dismissLinkActionMode();
            if (delta.deleteCount > 0) {
                sendDeleteKeys(delta.deleteCount, 0);
            }
            if (!delta.textToAppend.isEmpty()) {
                consumedCtrlOrAlt = sendTextToTerminal(delta.textToAppend);
            }
            mSyncedEditable.setLength(0);
            mSyncedEditable.append(content);
        }

        if (consumedCtrlOrAlt) {
            clearEditableAndTracking(content);
            InputMethodManager imm = (InputMethodManager) mView.getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.restartInput(mView);
            }
        } else if (clearAfterSync && (content.length() > 0 || mSyncedEditable.length() > 0)) {
            clearEditableAndTracking(content);
        }
    }

    @Override
    public boolean setComposingText(CharSequence text, int newCursorPosition) {
        if (TerminalView.TERMINAL_VIEW_KEY_LOGGING_ENABLED && mView.mClient != null) {
            mView.mClient.logInfo(TerminalView.LOG_TAG, "IME: setComposingText(\"" + text + "\", " + newCursorPosition + ")");
        }
        super.setComposingText(text, newCursorPosition);
        requestSyncEditable(false);
        return true;
    }

    @Override
    public boolean finishComposingText() {
        if (TerminalView.TERMINAL_VIEW_KEY_LOGGING_ENABLED && mView.mClient != null) {
            mView.mClient.logInfo(TerminalView.LOG_TAG, "IME: finishComposingText()");
        }
        super.finishComposingText();
        requestSyncEditable(true);
        return true;
    }

    @Override
    public boolean commitText(CharSequence text, int newCursorPosition) {
        if (TerminalView.TERMINAL_VIEW_KEY_LOGGING_ENABLED && mView.mClient != null) {
            mView.mClient.logInfo(TerminalView.LOG_TAG, "IME: commitText(\"" + text + "\", " + newCursorPosition + ")");
        }
        super.commitText(text, newCursorPosition);
        requestSyncEditable(true);
        return true;
    }

    @Override
    public boolean deleteSurroundingText(int leftLength, int rightLength) {
        if (TerminalView.TERMINAL_VIEW_KEY_LOGGING_ENABLED && mView.mClient != null) {
            mView.mClient.logInfo(TerminalView.LOG_TAG, "IME: deleteSurroundingText(" + leftLength + ", " + rightLength + ")");
        }
        Editable editable = getEditable();
        int[] counts = TerminalInputUtils.computeTerminalDeleteCounts(
            editable.length(),
            Selection.getSelectionStart(editable),
            Selection.getSelectionEnd(editable),
            leftLength,
            rightLength
        );
        boolean result = super.deleteSurroundingText(leftLength, rightLength);
        if (mView.mEmulator != null && (counts[0] > 0 || counts[1] > 0)) {
            if (mView.mClient != null) mView.mClient.dismissLinkActionMode();
            sendDeleteKeys(counts[0], counts[1]);
        }
        requestSyncEditable(false);
        return result;
    }

    @Override
    public boolean deleteSurroundingTextInCodePoints(int beforeLength, int afterLength) {
        if (TerminalView.TERMINAL_VIEW_KEY_LOGGING_ENABLED && mView.mClient != null) {
            mView.mClient.logInfo(TerminalView.LOG_TAG, "IME: deleteSurroundingTextInCodePoints(" + beforeLength + ", " + afterLength + ")");
        }
        Editable editable = getEditable();
        int[] counts = TerminalInputUtils.computeTerminalDeleteCountsForCodePoints(
            editable,
            Selection.getSelectionStart(editable),
            Selection.getSelectionEnd(editable),
            beforeLength,
            afterLength
        );
        boolean result = super.deleteSurroundingTextInCodePoints(beforeLength, afterLength);
        if (mView.mEmulator != null && (counts[0] > 0 || counts[1] > 0)) {
            if (mView.mClient != null) mView.mClient.dismissLinkActionMode();
            sendDeleteKeys(counts[0], counts[1]);
        }
        requestSyncEditable(false);
        return result;
    }

    private void sendDeleteKeys(int leftDeletes, int rightDeletes) {
        if (mView.mEmulator == null) return;
        if (mView.isSelectingText()) {
            mView.stopTextSelectionMode();
        }
        mView.resetCursorBlinker();
        mView.scrollToBottomIfScrolled();
        for (int i = 0; i < leftDeletes; i++) {
            mView.handleKeyCode(KeyEvent.KEYCODE_DEL, 0);
        }
        for (int i = 0; i < rightDeletes; i++) {
            mView.handleKeyCode(KeyEvent.KEYCODE_FORWARD_DEL, 0);
        }
    }

    @Override
    public boolean performContextMenuAction(int id) {
        if (id == android.R.id.paste || id == android.R.id.pasteAsPlainText) {
            if (mView.mTermSession != null) {
                mView.stopTextSelectionMode();
                mView.mTermSession.onPasteTextFromClipboard();
                return true;
            }
        } else if (id == android.R.id.copy) {
            if (mView.isSelectingText() && mView.mTermSession != null) {
                mView.mTermSession.onCopyTextToClipboard(mView.getSelectedText());
                mView.stopTextSelectionMode();
                return true;
            }
        }
        return super.performContextMenuAction(id);
    }

    boolean sendTextToTerminal(CharSequence text) {
        if (text == null || text.length() == 0) return false;
        mView.stopTextSelectionMode();
        mView.scrollToBottomIfScrolled();
        boolean consumedCtrlOrAlt = false;
        final int textLengthInChars = text.length();
        for (int i = 0; i < textLengthInChars; i++) {
            char firstChar = text.charAt(i);
            int codePoint;
            if (Character.isHighSurrogate(firstChar)) {
                if (++i < textLengthInChars) {
                    codePoint = Character.toCodePoint(firstChar, text.charAt(i));
                } else {
                    // At end of string, with no low surrogate following the high:
                    codePoint = TerminalEmulator.UNICODE_REPLACEMENT_CHAR;
                }
            } else {
                codePoint = firstChar;
            }

            // Check onKeyDown() for details.
            if (mView.mClient != null && mView.mClient.readShiftKey())
                codePoint = Character.toUpperCase(codePoint);

            boolean ctrlHeld = false;
            boolean altHeld = false;
            if (codePoint <= 31 && codePoint != 27) {
                if (codePoint == '\n') {
                    // The AOSP keyboard and descendants seems to send \n as text when the enter key is pressed,
                    // instead of a key event like most other keyboard apps. A terminal expects \r for the enter
                    // key (although when icrnl is enabled this doesn't make a difference - run 'stty -icrnl' to
                    // check the behaviour).
                    codePoint = '\r';
                }

                // E.g. penti keyboard for ctrl input.
                ctrlHeld = true;
                consumedCtrlOrAlt = true;
                switch (codePoint) {
                    case 31:
                        codePoint = '_';
                        break;
                    case 30:
                        codePoint = '^';
                        break;
                    case 29:
                        codePoint = ']';
                        break;
                    case 28:
                        codePoint = '\\';
                        break;
                    default:
                        codePoint += 96;
                        break;
                }
            } else if (mView.mClient != null && mView.mClient.readControlKey()) {
                ctrlHeld = true;
                consumedCtrlOrAlt = true;
            }
            if (mView.mClient != null && mView.mClient.readAltKey()) {
                altHeld = true;
                consumedCtrlOrAlt = true;
            }

            mView.inputCodePoint(TerminalView.KEY_EVENT_SOURCE_SOFT_KEYBOARD, codePoint, ctrlHeld, altHeld);
        }
        return consumedCtrlOrAlt;
    }
}
