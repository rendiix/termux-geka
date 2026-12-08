package com.termux.view.textselection;

import android.graphics.Rect;
import android.os.Build;
import android.os.SystemClock;
import android.view.ActionMode;
import android.view.HapticFeedbackConstants;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Magnifier;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import com.termux.view.R;
import com.termux.view.TerminalView;

public class TextSelectionCursorController implements CursorController {

    private final TerminalView terminalView;
    private final TextSelectionHandleView mStartHandle, mEndHandle;
    private TextSelectionHandleView mAnchorStartHandle, mAnchorEndHandle;
    private String mStoredSelectedText;
    private boolean mIsSelectingText = false;
    private boolean mBlockSelectionMode = false;
    private long mShowStartTime = System.currentTimeMillis();

    private final int mHandleHeight;
    private int mSelX1 = -1, mSelX2 = -1, mSelY1 = -1, mSelY2 = -1;
    private int mLastActionModeSelX1 = Integer.MIN_VALUE;
    private int mLastActionModeSelY1 = Integer.MIN_VALUE;
    private int mLastActionModeSelX2 = Integer.MIN_VALUE;
    private int mLastActionModeSelY2 = Integer.MIN_VALUE;
    private int mLastActionModeTopRow = Integer.MIN_VALUE;
    private boolean mLastActionModeBlock = false;
    private boolean mLastActionModeMultiLine = false;
    private boolean mLastClientMenuHidden = false;
    private boolean mUsingClientSelectionMenu = false;
    private final Rect mSelectionRectScratch = new Rect();

    private ActionMode mActionMode;
    public final int ACTION_COPY = 1;
    public final int ACTION_PASTE = 2;
    public final int ACTION_MORE = 3;
    public final int ACTION_SELECT_LINE = 4;
    public final int ACTION_TOGGLE_BLOCK = 5;
    public final int ACTION_COPY_JOINED = 6;

    private Object mMagnifierHelper;

    private int mAutoScrollDir = 0;
    private TextSelectionHandleView mAutoScrollHandle;
    private int mAutoScrollX;
    private int mAutoScrollY;
    private static final long AUTO_SCROLL_INTERVAL_MS = 35L;
    private long mAutoScrollLastStepUptimeMs = 0L;
    private final Runnable mAutoScrollRunnable = new Runnable() {
        @Override
        public void run() {
            if (!mIsSelectingText || mAutoScrollDir == 0 || mAutoScrollHandle == null || !mAutoScrollHandle.isDragging()) {
                mAutoScrollDir = 0;
                return;
            }
            if (terminalView.mEmulator == null || terminalView.mEmulator.isAlternateBufferActive()) {
                mAutoScrollDir = 0;
                return;
            }
            long now = SystemClock.uptimeMillis();
            long elapsed = now - mAutoScrollLastStepUptimeMs;
            int steps = (int) (elapsed / AUTO_SCROLL_INTERVAL_MS);
            if (steps > 0) {
                mAutoScrollLastStepUptimeMs += steps * AUTO_SCROLL_INTERVAL_MS;
                int scrollRows = terminalView.mEmulator.getActiveTranscriptRows();
                int topRow = terminalView.getTopRow();
                int nextTop = Math.max(-scrollRows, Math.min(0, topRow + mAutoScrollDir * steps));
                if (nextTop != topRow) {
                    terminalView.setTopRow(nextTop);
                    updatePositionInternal(mAutoScrollHandle, mAutoScrollX, mAutoScrollY, false);
                    terminalView.postOnAnimation(this);
                } else {
                    mAutoScrollDir = 0;
                }
            } else {
                terminalView.postOnAnimation(this);
            }
        }
    };

    @RequiresApi(api = Build.VERSION_CODES.P)
    private static final class MagnifierHelper {
        private final View host;
        private final Magnifier magnifier;

        MagnifierHelper(View view) {
            this.host = view;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                this.magnifier = new Magnifier.Builder(view)
                    .setInitialZoom(1.6f)
                    .setDefaultSourceToMagnifierOffset(0, Math.round(-68 * view.getResources().getDisplayMetrics().density))
                    .build();
            } else {
                this.magnifier = new Magnifier(view);
            }
        }

        void show(float x, float y) {
            int w = host.getWidth();
            int h = host.getHeight();
            if (w <= 0 || h <= 0) return;
            float cx = Math.max(0f, Math.min(w - 1f, x));
            float cy = Math.max(0f, Math.min(h - 1f, y));
            magnifier.show(cx, cy);
        }

        void dismiss() {
            magnifier.dismiss();
        }
    }

    public TextSelectionCursorController(TerminalView terminalView) {
        this.terminalView = terminalView;
        mStartHandle = new TextSelectionHandleView(terminalView, this, TextSelectionHandleView.LEFT);
        mEndHandle = new TextSelectionHandleView(terminalView, this, TextSelectionHandleView.RIGHT);
        mAnchorStartHandle = mStartHandle;
        mAnchorEndHandle = mEndHandle;

        mHandleHeight = Math.max(mStartHandle.getHandleHeight(), mEndHandle.getHandleHeight());
    }

    private void showMagnifierForCell(int col, int row) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || terminalView.mRenderer == null) return;
        if (!terminalView.isAttachedToWindow() || terminalView.getWindowToken() == null) return;
        if (mMagnifierHelper == null) {
            mMagnifierHelper = new MagnifierHelper(terminalView);
        }
        float cx = (col + 0.5f) * terminalView.mRenderer.getFontWidth() + terminalView.mTerminalPaddingLeft;
        float cy = (row - terminalView.getTopRow() + 0.5f) * terminalView.mRenderer.getFontLineSpacing() + terminalView.mTerminalPaddingTop;
        ((MagnifierHelper) mMagnifierHelper).show(cx, cy);
    }

    private void dismissMagnifier() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && mMagnifierHelper != null) {
            ((MagnifierHelper) mMagnifierHelper).dismiss();
        }
    }

    public void stopAutoScroll() {
        mAutoScrollDir = 0;
        mAutoScrollHandle = null;
        terminalView.removeCallbacks(mAutoScrollRunnable);
    }

    @Override
    public void onHandleDragEnd(TextSelectionHandleView handle) {
        dismissMagnifier();
        stopAutoScroll();
        if (mUsingClientSelectionMenu) {
            notifyClientSelectionMenuChanged();
        } else if (mActionMode != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                mActionMode.invalidateContentRect();
            } else {
                mActionMode.invalidate();
            }
        }
    }

    @Override
    public void show(MotionEvent event) {
        if (event == null) return;
        int[] columnAndRow = terminalView.getColumnAndRow(event, true);
        if (terminalView.mEmulator != null) {
            int[] bounds = terminalView.mEmulator.expandSelection(columnAndRow[0], columnAndRow[1], 0);
            activateSelectionBounds(bounds[0], bounds[1], bounds[2], bounds[3]);
        } else {
            activateSelectionBounds(columnAndRow[0], columnAndRow[1], columnAndRow[0], columnAndRow[1]);
        }
    }

    public boolean showLine(MotionEvent event) {
        if (terminalView.mEmulator == null || event == null) return false;
        int[] columnAndRow = terminalView.getColumnAndRow(event, true);
        int[] bounds = terminalView.mEmulator.expandSelection(columnAndRow[0], columnAndRow[1], 1);
        activateSelectionBounds(bounds[0], bounds[1], bounds[2], bounds[3]);
        return true;
    }

    public boolean isTokenEmptyAt(MotionEvent event) {
        if (terminalView.mEmulator == null || event == null) return true;
        int[] columnAndRow = terminalView.getColumnAndRow(event, true);
        int[] bounds = terminalView.mEmulator.expandSelection(columnAndRow[0], columnAndRow[1], 0);
        String text = terminalView.mEmulator.getSelectedText(bounds[0], bounds[1], bounds[2], bounds[3], false);
        return text == null || text.trim().isEmpty();
    }

    private void activateSelectionBounds(int selX1, int selY1, int selX2, int selY2) {
        mBlockSelectionMode = false;
        mUsingClientSelectionMenu = false;
        mAnchorStartHandle = mStartHandle;
        mAnchorEndHandle = mEndHandle;
        mStartHandle.setLogicalOrientation(TextSelectionHandleView.LEFT);
        mEndHandle.setLogicalOrientation(TextSelectionHandleView.RIGHT);

        mSelX1 = selX1;
        mSelY1 = selY1;
        mSelX2 = selX2;
        mSelY2 = selY2;
        mAnchorStartHandle.positionAtCursor(mSelX1, mSelY1, true);
        mAnchorEndHandle.positionAtCursor(mSelX2 + 1, mSelY2, true);

        // Seed cached ActionMode bounds so the initial onDraw() does not immediately
        // re-invalidate the freshly created floating toolbar mid-entrance animation.
        mLastActionModeSelX1 = mSelX1;
        mLastActionModeSelY1 = mSelY1;
        mLastActionModeSelX2 = mSelX2;
        mLastActionModeSelY2 = mSelY2;
        mLastActionModeTopRow = terminalView.getTopRow();
        mLastActionModeBlock = mBlockSelectionMode;
        mLastActionModeMultiLine = (mSelY1 != mSelY2);
        mLastClientMenuHidden = false;

        mShowStartTime = System.currentTimeMillis();
        mIsSelectingText = true;
        if (terminalView.mClient != null) {
            computeSelectionContentRect(mSelectionRectScratch);
            if (terminalView.mClient.onShowTextSelectionMenu(
                    mSelectionRectScratch.left,
                    mSelectionRectScratch.top,
                    mSelectionRectScratch.right,
                    mSelectionRectScratch.bottom,
                    mLastActionModeMultiLine,
                    mBlockSelectionMode)) {
                mUsingClientSelectionMenu = true;
                return;
            }
        }
        setActionModeCallBacks();
    }

    @Override
    public boolean hide() {
        if (!isActive()) return false;

        boolean wasClientMenu = mUsingClientSelectionMenu;
        mIsSelectingText = false;
        mBlockSelectionMode = false;
        mUsingClientSelectionMenu = false;
        mLastActionModeMultiLine = false;
        mLastClientMenuHidden = false;
        mSelX1 = mSelY1 = mSelX2 = mSelY2 = -1;
        mLastActionModeSelX1 = mLastActionModeSelY1 = mLastActionModeSelX2 = mLastActionModeSelY2 = mLastActionModeTopRow = Integer.MIN_VALUE;
        dismissMagnifier();
        stopAutoScroll();

        mStartHandle.hide();
        mEndHandle.hide();
        mAnchorStartHandle = mStartHandle;
        mAnchorEndHandle = mEndHandle;

        if (wasClientMenu && terminalView.mClient != null) {
            terminalView.mClient.onHideTextSelectionMenu();
        }
        if (mActionMode != null) {
            ActionMode mode = mActionMode;
            mActionMode = null;
            mode.finish();
        }

        return true;
    }

    @Override
    public void render() {
        if (!isActive()) return;

        if (mBlockSelectionMode) {
            boolean startIsLeft = mSelX1 <= mSelX2;
            mAnchorStartHandle.setLogicalOrientation(
                startIsLeft ? TextSelectionHandleView.LEFT : TextSelectionHandleView.RIGHT);
            mAnchorEndHandle.setLogicalOrientation(
                startIsLeft ? TextSelectionHandleView.RIGHT : TextSelectionHandleView.LEFT);
            mAnchorStartHandle.positionAtCursor(startIsLeft ? mSelX1 : (mSelX1 + 1), mSelY1, false);
            mAnchorEndHandle.positionAtCursor(startIsLeft ? (mSelX2 + 1) : mSelX2, mSelY2, false);
        } else {
            mAnchorStartHandle.positionAtCursor(mSelX1, mSelY1, false);
            mAnchorEndHandle.positionAtCursor(mSelX2 + 1, mSelY2, false);
        }

        int dispX1 = mBlockSelectionMode ? Math.min(mSelX1, mSelX2) : mSelX1;
        int dispY1 = mBlockSelectionMode ? Math.min(mSelY1, mSelY2) : mSelY1;
        int dispX2 = mBlockSelectionMode ? Math.max(mSelX1, mSelX2) : mSelX2;
        int dispY2 = mBlockSelectionMode ? Math.max(mSelY1, mSelY2) : mSelY2;

        if (mUsingClientSelectionMenu || mActionMode != null) {
            int topRow = terminalView.getTopRow();
            boolean multiLine = (dispY1 != dispY2);
            boolean hidden = terminalView.isFloatingToolbarHidden() || isSelectionStartDragged() || isSelectionEndDragged();
            if (mLastActionModeSelX1 != dispX1
                    || mLastActionModeSelY1 != dispY1
                    || mLastActionModeSelX2 != dispX2
                    || mLastActionModeSelY2 != dispY2
                    || mLastActionModeTopRow != topRow
                    || mLastActionModeBlock != mBlockSelectionMode
                    || mLastActionModeMultiLine != multiLine
                    || (mUsingClientSelectionMenu && mLastClientMenuHidden != hidden)) {
                boolean menuChanged = (multiLine != mLastActionModeMultiLine) || (mBlockSelectionMode != mLastActionModeBlock);
                mLastActionModeSelX1 = dispX1;
                mLastActionModeSelY1 = dispY1;
                mLastActionModeSelX2 = dispX2;
                mLastActionModeSelY2 = dispY2;
                mLastActionModeTopRow = topRow;
                mLastActionModeBlock = mBlockSelectionMode;
                mLastActionModeMultiLine = multiLine;
                mLastClientMenuHidden = hidden;
                if (mUsingClientSelectionMenu) {
                    notifyClientSelectionMenuChanged();
                } else if (mActionMode != null) {
                    if (menuChanged || Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
                        mActionMode.invalidate();
                    } else {
                        mActionMode.invalidateContentRect();
                    }
                }
            }
        }
    }

    public boolean isUsingClientSelectionMenu() {
        return mUsingClientSelectionMenu;
    }

    public void computeSelectionContentRect(Rect outRect) {
        if (terminalView.mRenderer == null) {
            outRect.set(0, 0, terminalView.getWidth(), terminalView.getHeight());
            return;
        }
        int loX = Math.min(mSelX1, mSelX2);
        int hiX = Math.max(mSelX1, mSelX2);
        int loY = Math.min(mSelY1, mSelY2);
        int hiY = Math.max(mSelY1, mSelY2);

        int x1 = Math.round(loX * terminalView.mRenderer.getFontWidth()) + terminalView.mTerminalPaddingLeft;
        int x2 = Math.round((hiX + 1) * terminalView.mRenderer.getFontWidth()) + terminalView.mTerminalPaddingLeft;
        int y1 = Math.round((loY - 1 - terminalView.getTopRow()) * terminalView.mRenderer.getFontLineSpacing()) + terminalView.mTerminalPaddingTop;
        int y2 = Math.round((hiY + 1 - terminalView.getTopRow()) * terminalView.mRenderer.getFontLineSpacing()) + terminalView.mTerminalPaddingTop;

        int viewWidth = terminalView.getWidth();
        int viewHeight = terminalView.getHeight();
        int top = Math.max(0, Math.min(viewHeight, y1));
        int bottom = Math.max(0, Math.min(viewHeight, y2 + mHandleHeight));
        x1 = Math.max(0, Math.min(viewWidth, x1));
        x2 = Math.max(0, Math.min(viewWidth, x2));

        outRect.set(x1, top, x2, bottom);
    }

    public void notifyClientSelectionMenuChanged() {
        if (!mUsingClientSelectionMenu || !isActive() || terminalView.mClient == null) return;
        computeSelectionContentRect(mSelectionRectScratch);
        int loY = Math.min(mSelY1, mSelY2);
        int hiY = Math.max(mSelY1, mSelY2);
        boolean hidden = terminalView.isFloatingToolbarHidden() || isSelectionStartDragged() || isSelectionEndDragged();
        mLastClientMenuHidden = hidden;
        terminalView.mClient.onUpdateTextSelectionMenu(
            mSelectionRectScratch.left,
            mSelectionRectScratch.top,
            mSelectionRectScratch.right,
            mSelectionRectScratch.bottom,
            loY != hiY,
            mBlockSelectionMode,
            hidden);
    }

    public void performSelectionCopy() {
        if (!isActive() || terminalView.mTermSession == null) return;
        mShowStartTime = 0;
        String selectedText = getSelectedText();
        terminalView.mTermSession.onCopyTextToClipboard(selectedText);
        terminalView.stopTextSelectionMode();
    }

    public void performSelectionCopyJoined() {
        if (!isActive() || terminalView.mTermSession == null) return;
        mShowStartTime = 0;
        String joinedText = joinSelectedLines(getSelectedText());
        terminalView.mTermSession.onCopyTextToClipboard(joinedText);
        terminalView.stopTextSelectionMode();
    }

    public void performSelectionPaste() {
        if (!isActive() || terminalView.mTermSession == null) return;
        mShowStartTime = 0;
        terminalView.stopTextSelectionMode();
        terminalView.mTermSession.onPasteTextFromClipboard();
    }

    public void performSelectionSelectLine() {
        if (!isActive()) return;
        mShowStartTime = 0;
        if (terminalView.mEmulator != null) {
            int[] bounds = terminalView.mEmulator.expandSelection(mSelX1, mSelY1, 1);
            mSelX1 = bounds[0];
            mSelY1 = bounds[1];
            mSelX2 = bounds[2];
            mSelY2 = bounds[3];
            render();
            notifyClientSelectionMenuChanged();
            terminalView.invalidate();
        }
    }

    public void performSelectionToggleBlock() {
        if (!isActive()) return;
        mShowStartTime = 0;
        mBlockSelectionMode = !mBlockSelectionMode;
        if (!mBlockSelectionMode) {
            int nx1 = Math.min(mSelX1, mSelX2);
            int nx2 = Math.max(mSelX1, mSelX2);
            int ny1 = Math.min(mSelY1, mSelY2);
            int ny2 = Math.max(mSelY1, mSelY2);
            mSelX1 = nx1;
            mSelX2 = nx2;
            mSelY1 = ny1;
            mSelY2 = ny2;
            mAnchorStartHandle.setLogicalOrientation(TextSelectionHandleView.LEFT);
            mAnchorEndHandle.setLogicalOrientation(TextSelectionHandleView.RIGHT);
        }
        if (mActionMode != null) {
            mActionMode.invalidate();
        }
        render();
        notifyClientSelectionMenuChanged();
        terminalView.invalidate();
    }

    public void performSelectionMore() {
        if (!isActive()) return;
        mShowStartTime = 0;
        mStoredSelectedText = getSelectedText();
        terminalView.stopTextSelectionMode();
        terminalView.showContextMenu();
    }

    public void setActionModeCallBacks() {
        final ActionMode.Callback callback = new ActionMode.Callback() {
            @Override
            public boolean onCreateActionMode(ActionMode mode, Menu menu) {
                int show = MenuItem.SHOW_AS_ACTION_IF_ROOM | MenuItem.SHOW_AS_ACTION_WITH_TEXT;

                menu.add(Menu.NONE, ACTION_COPY, Menu.NONE, R.string.copy_text).setShowAsAction(show);
                menu.add(Menu.NONE, ACTION_PASTE, Menu.NONE, R.string.paste_text).setShowAsAction(show);
                menu.add(Menu.NONE, ACTION_COPY_JOINED, Menu.NONE, R.string.copy_joined).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
                menu.add(Menu.NONE, ACTION_SELECT_LINE, Menu.NONE, R.string.select_line).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
                menu.add(Menu.NONE, ACTION_TOGGLE_BLOCK, Menu.NONE,
                    mBlockSelectionMode ? R.string.select_mode_stream : R.string.select_mode_block)
                    .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
                menu.add(Menu.NONE, ACTION_MORE, Menu.NONE, R.string.text_selection_more);
                return true;
            }

            @Override
            public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
                MenuItem joinItem = menu.findItem(ACTION_COPY_JOINED);
                if (joinItem != null) {
                    joinItem.setVisible(mSelY1 != mSelY2);
                }
                MenuItem blockItem = menu.findItem(ACTION_TOGGLE_BLOCK);
                if (blockItem != null) {
                    blockItem.setTitle(mBlockSelectionMode ? R.string.select_mode_stream : R.string.select_mode_block);
                }
                return true;
            }

            @Override
            public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
                if (!isActive()) {
                    return true;
                }

                switch (item.getItemId()) {
                    case ACTION_COPY:
                        performSelectionCopy();
                        break;
                    case ACTION_COPY_JOINED:
                        performSelectionCopyJoined();
                        break;
                    case ACTION_PASTE:
                        performSelectionPaste();
                        break;
                    case ACTION_SELECT_LINE:
                        performSelectionSelectLine();
                        break;
                    case ACTION_TOGGLE_BLOCK:
                        performSelectionToggleBlock();
                        break;
                    case ACTION_MORE:
                        performSelectionMore();
                        break;
                }

                return true;
            }

            @Override
            public void onDestroyActionMode(ActionMode mode) {
                mActionMode = null;
                if (mIsSelectingText) {
                    mShowStartTime = 0;
                    terminalView.stopTextSelectionMode();
                }
            }
        };

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            mActionMode = terminalView.startActionMode(callback);
            return;
        }

        //noinspection NewApi
        mActionMode = terminalView.startActionMode(new ActionMode.Callback2() {
            @Override
            public boolean onCreateActionMode(ActionMode mode, Menu menu) {
                return callback.onCreateActionMode(mode, menu);
            }

            @Override
            public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
                return callback.onPrepareActionMode(mode, menu);
            }

            @Override
            public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
                return callback.onActionItemClicked(mode, item);
            }

            @Override
            public void onDestroyActionMode(ActionMode mode) {
                callback.onDestroyActionMode(mode);
            }

            @Override
            public void onGetContentRect(ActionMode mode, View view, Rect outRect) {
                computeSelectionContentRect(outRect);
            }
        }, ActionMode.TYPE_FLOATING);
    }

    @Override
    public void updatePosition(TextSelectionHandleView handle, int x, int y) {
        updatePositionInternal(handle, x, y, true);
    }

    private void updatePositionInternal(TextSelectionHandleView handle, int x, int y, boolean scheduleAutoScroll) {
        if (terminalView.mEmulator == null) return;
        final int scrollRows = terminalView.mEmulator.getActiveTranscriptRows();
        final int rows = terminalView.mEmulator.mRows;
        final int cols = terminalView.mEmulator.mColumns;

        final float fontWidth = (terminalView.mRenderer != null) ? terminalView.mRenderer.getFontWidth() : 0f;
        final boolean isRightEdgeHandle = mBlockSelectionMode
            ? ((handle == mAnchorStartHandle) ? (mSelX1 > mSelX2) : (mSelX2 >= mSelX1))
            : (handle == mAnchorEndHandle);
        final float adjustedX = isRightEdgeHandle ? (x - 0.5f * fontWidth) : (x + 0.5f);
        int nx = Math.max(0, Math.min(cols - 1, terminalView.getCursorX(adjustedX)));
        int ny = Math.max(-scrollRows, Math.min(rows - 1, terminalView.getCursorY(y)));

        int focalCol = nx;
        int focalRow = ny;

        if (mBlockSelectionMode) {
            if (handle == mAnchorStartHandle) {
                mSelX1 = nx;
                mSelY1 = ny;
            } else {
                mSelX2 = nx;
                mSelY2 = ny;
            }
        } else {
            if (handle == mAnchorStartHandle) {
                if (ny > mSelY2 || (ny == mSelY2 && nx > mSelX2)) {
                    mSelX1 = mSelX2;
                    mSelY1 = mSelY2;
                    mSelX2 = nx;
                    mSelY2 = ny;
                    TextSelectionHandleView tmp = mAnchorStartHandle;
                    mAnchorStartHandle = mAnchorEndHandle;
                    mAnchorEndHandle = tmp;
                    mAnchorStartHandle.setLogicalOrientation(TextSelectionHandleView.LEFT);
                    mAnchorEndHandle.setLogicalOrientation(TextSelectionHandleView.RIGHT);
                    if (terminalView.isGestureHapticEnabled()) {
                        terminalView.performHapticFeedback(HapticFeedbackConstants.TEXT_HANDLE_MOVE);
                    }
                } else {
                    mSelX1 = nx;
                    mSelY1 = ny;
                }
            } else {
                if (ny < mSelY1 || (ny == mSelY1 && nx < mSelX1)) {
                    mSelX2 = mSelX1;
                    mSelY2 = mSelY1;
                    mSelX1 = nx;
                    mSelY1 = ny;
                    TextSelectionHandleView tmp = mAnchorStartHandle;
                    mAnchorStartHandle = mAnchorEndHandle;
                    mAnchorEndHandle = tmp;
                    mAnchorStartHandle.setLogicalOrientation(TextSelectionHandleView.LEFT);
                    mAnchorEndHandle.setLogicalOrientation(TextSelectionHandleView.RIGHT);
                    if (terminalView.isGestureHapticEnabled()) {
                        terminalView.performHapticFeedback(HapticFeedbackConstants.TEXT_HANDLE_MOVE);
                    }
                } else {
                    mSelX2 = nx;
                    mSelY2 = ny;
                }
            }
        }

        if (scheduleAutoScroll && !terminalView.mEmulator.isAlternateBufferActive() && terminalView.mRenderer != null) {
            int lineH = terminalView.mRenderer.getFontLineSpacing();
            int topZone = terminalView.mTerminalPaddingTop + lineH;
            int botZone = terminalView.getHeight() - terminalView.mTerminalPaddingBottom - lineH;
            int topRow = terminalView.getTopRow();
            int desiredDir = 0;
            if (y <= topZone && topRow > -scrollRows) {
                desiredDir = -1;
            } else if (y >= botZone && topRow < 0) {
                desiredDir = 1;
            }

            mAutoScrollHandle = handle;
            mAutoScrollX = x;
            mAutoScrollY = y;
            if (desiredDir != 0) {
                if (mAutoScrollDir != desiredDir) {
                    mAutoScrollDir = desiredDir;
                    mAutoScrollLastStepUptimeMs = SystemClock.uptimeMillis();
                    terminalView.removeCallbacks(mAutoScrollRunnable);
                    terminalView.postOnAnimation(mAutoScrollRunnable);
                }
            } else if (mAutoScrollDir != 0) {
                stopAutoScroll();
            }
        }

        showMagnifierForCell(focalCol, focalRow);
        terminalView.invalidate();
    }

    public void decrementYTextSelectionCursors(int decrement) {
        mSelY1 -= decrement;
        mSelY2 -= decrement;
    }

    public boolean isSelectionOutOfHistory(int activeTranscriptRows) {
        int maxSelY = Math.max(mSelY1, mSelY2);
        return maxSelY < -activeTranscriptRows;
    }

    public boolean onTouchEvent(MotionEvent event) {
        return false;
    }

    public void onTouchModeChanged(boolean isInTouchMode) {
        if (!isInTouchMode && System.currentTimeMillis() - mShowStartTime >= 300) {
            terminalView.stopTextSelectionMode();
        }
    }

    @Override
    public void onDetached() {
        dismissMagnifier();
        mMagnifierHelper = null;
        stopAutoScroll();
    }

    @Override
    public boolean isActive() {
        return mIsSelectingText;
    }

    public boolean isBlockSelectionMode() {
        return mBlockSelectionMode;
    }

    public void getSelectors(int[] sel) {
        if (sel == null || sel.length != 4) {
            return;
        }
        if (mBlockSelectionMode) {
            sel[0] = Math.min(mSelY1, mSelY2);
            sel[1] = Math.max(mSelY1, mSelY2);
            sel[2] = Math.min(mSelX1, mSelX2);
            sel[3] = Math.max(mSelX1, mSelX2);
        } else {
            sel[0] = mSelY1;
            sel[1] = mSelY2;
            sel[2] = mSelX1;
            sel[3] = mSelX2;
        }
    }

    /** Get the currently selected text. */
    public String getSelectedText() {
        if (terminalView.mEmulator == null) return "";
        if (mBlockSelectionMode) {
            return terminalView.mEmulator.getSelectedText(
                Math.min(mSelX1, mSelX2),
                Math.min(mSelY1, mSelY2),
                Math.max(mSelX1, mSelX2),
                Math.max(mSelY1, mSelY2),
                true
            );
        }
        return terminalView.mEmulator.getSelectedText(mSelX1, mSelY1, mSelX2, mSelY2, false);
    }

    /**
     * Join multi-line selections into a single line for wrapped commands/URLs:
     * concatenates directly when continuing an active URL/path token, else joins with a space.
     */
    public static String joinSelectedLines(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String[] rawLines = text.split("\n");
        StringBuilder out = new StringBuilder(text.length());
        for (String raw : rawLines) {
            String trimmed = raw.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            if (out.length() == 0) {
                out.append(trimmed);
                continue;
            }
            // Strip shell line-continuation backslash when preceded by whitespace or at start
            int outLen = out.length();
            if (out.charAt(outLen - 1) == '\\'
                && (outLen == 1 || Character.isWhitespace(out.charAt(outLen - 2)))) {
                out.setLength(outLen - 1);
                while (out.length() > 0 && Character.isWhitespace(out.charAt(out.length() - 1))) {
                    out.setLength(out.length() - 1);
                }
                if (out.length() > 0) {
                    out.append(' ');
                }
                out.append(trimmed);
                continue;
            }
            int outEnd = out.length();
            int tokStart = outEnd;
            while (tokStart > 0 && out.charAt(tokStart - 1) != ' ') {
                tokStart--;
            }
            boolean looksLikeUrlOrPath = regionStartsWith(out, tokStart, "www.")
                || regionStartsWith(out, tokStart, "/")
                || regionStartsWith(out, tokStart, "~/")
                || regionStartsWith(out, tokStart, "./")
                || regionStartsWith(out, tokStart, "../")
                || regionContainsSchemeSep(out, tokStart, outEnd);
            char firstNext = trimmed.charAt(0);
            char lastPrev = out.charAt(outEnd - 1);
            boolean prevEndedWithDelimiter = "/-_=&?+%:#.".indexOf(lastPrev) >= 0;
            int nextSpaceIdx = trimmed.indexOf(' ');
            int nextTokEnd = (nextSpaceIdx >= 0) ? nextSpaceIdx : trimmed.length();
            boolean nextTokHasUrlCue = false;
            for (int k = 0; k < nextTokEnd; k++) {
                char c = trimmed.charAt(k);
                if ("/?&=:#_-%".indexOf(c) >= 0 || c == '.') {
                    nextTokHasUrlCue = true;
                    break;
                }
            }
            boolean nextIsUrlOrPathCont = !Character.isWhitespace(firstNext)
                && "<>\"'`{}|\\^".indexOf(firstNext) < 0
                && !regionContainsSchemeSep(trimmed, 0, nextTokEnd)
                && (prevEndedWithDelimiter || nextTokHasUrlCue || nextSpaceIdx < 0);
            if (looksLikeUrlOrPath && nextIsUrlOrPathCont) {
                out.append(trimmed);
            } else {
                out.append(' ').append(trimmed);
            }
        }
        return out.toString();
    }

    private static boolean regionStartsWith(CharSequence cs, int start, String prefix) {
        int plen = prefix.length();
        if (cs.length() - start < plen) return false;
        for (int i = 0; i < plen; i++) {
            if (cs.charAt(start + i) != prefix.charAt(i)) return false;
        }
        return true;
    }

    private static boolean regionContainsSchemeSep(CharSequence cs, int start, int end) {
        for (int i = start; i + 2 < end; i++) {
            if (cs.charAt(i) == ':' && cs.charAt(i + 1) == '/' && cs.charAt(i + 2) == '/') {
                return true;
            }
        }
        return false;
    }

    @Nullable
    public String getStoredSelectedText() {
        return mStoredSelectedText;
    }

    public void unsetStoredSelectedText() {
        mStoredSelectedText = null;
    }

    public ActionMode getActionMode() {
        return mActionMode;
    }

    public boolean isSelectionStartDragged() {
        return mAnchorStartHandle.isDragging();
    }

    public boolean isSelectionEndDragged() {
        return mAnchorEndHandle.isDragging();
    }
}
