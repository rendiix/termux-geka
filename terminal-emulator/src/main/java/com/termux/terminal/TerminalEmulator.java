package com.termux.terminal;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * JNI-backed terminal emulator powered by Rust {@code termux_core} ({@code alacritty_terminal}).
 */
public final class TerminalEmulator {

    public static final int MOUSE_LEFT_BUTTON = 0;
    public static final int MOUSE_MIDDLE_BUTTON = 1;
    public static final int MOUSE_RIGHT_BUTTON = 2;
    public static final int MOUSE_LEFT_BUTTON_MOVED = 32;
    public static final int MOUSE_WHEELUP_BUTTON = 64;
    public static final int MOUSE_WHEELDOWN_BUTTON = 65;

    public static final int UNICODE_REPLACEMENT_CHAR = 0xFFFD;

    public static final int DEFAULT_TERMINAL_TRANSCRIPT_ROWS = 2000;
    public static final int TERMINAL_TRANSCRIPT_ROWS_MIN = 100;
    public static final int TERMINAL_TRANSCRIPT_ROWS_MAX = 50000;

    public static final int TERMINAL_CURSOR_STYLE_BLOCK = 0;
    public static final int TERMINAL_CURSOR_STYLE_UNDERLINE = 1;
    public static final int TERMINAL_CURSOR_STYLE_BAR = 2;
    public static final int DEFAULT_TERMINAL_CURSOR_STYLE = TERMINAL_CURSOR_STYLE_BLOCK;
    public static final Integer[] TERMINAL_CURSOR_STYLES_LIST = new Integer[]{
        TERMINAL_CURSOR_STYLE_BLOCK, TERMINAL_CURSOR_STYLE_UNDERLINE, TERMINAL_CURSOR_STYLE_BAR
    };

    public static final int MODE_FLAG_CURSOR_VISIBLE = 1;
    public static final int MODE_FLAG_ALT_SCREEN = 1 << 1;
    public static final int MODE_FLAG_REVERSE_VIDEO = 1 << 2;
    public static final int MODE_FLAG_MOUSE_TRACKING = 1 << 3;
    public static final int MODE_FLAG_APP_CURSOR = 1 << 4;
    public static final int MODE_FLAG_APP_KEYPAD = 1 << 5;
    public static final int MODE_FLAG_BRACKETED_PASTE = 1 << 6;
    public static final int MODE_FLAG_AUTO_SCROLL_DISABLED = 1 << 7;
    public static final int MODE_FLAG_CURSOR_ENABLED = 1 << 8;
    public static final int MODE_FLAG_FOCUS_REPORTING = 1 << 9;

    public static final int KITTY_FLAG_DISAMBIGUATE = 1;
    public static final int KITTY_FLAG_REPORT_EVENTS = 1 << 1;
    public static final int KITTY_FLAG_REPORT_ALTERNATE = 1 << 2;
    public static final int KITTY_FLAG_REPORT_ALL_KEYS = 1 << 3;
    public static final int KITTY_FLAG_REPORT_TEXT = 1 << 4;

    public static final int SNAPSHOT_MAGIC = 0x544D5831;
    public static final int SNAPSHOT_HEADER_BYTES = 64;
    public static final int SNAPSHOT_CELL_BYTES = 16;
    public static final int SNAPSHOT_UNCHANGED = 1;
    public static final int EXTRA_FLAG_HAS_GRAPHICS = 1 << 2;
    public static final int EXTRA_FLAG_HAS_UNDERLINE_COLORS = 1 << 3;
    public static final int CELL_FLAG_HAS_UNDERLINE_COLOR = 1 << 22;
    public static final int PLACEMENT_STRIDE_INTS = 17;
    public static final int PLACEMENT_FLAG_PRESERVE_ASPECT = 1 << 0;
    public static final int PLACEMENT_FLAG_REPLACE_OCCLUDED = 1 << 1;
    public static final int PLACEMENT_FLAG_ENCODED = 1 << 2;
    public static final int IMAGE_FORMAT_RGBA8888 = 0;
    public static final int IMAGE_FORMAT_ENCODED = 1;
    public static final int COPY_TO_BITMAP_UNSUPPORTED = -2;
    public static final int COPY_TO_BITMAP_DIM_MISMATCH = -3;

    public static final class LinkTarget {
        public static final int KIND_URL = 0;
        public static final int KIND_PATH = 1;

        public final int kind;
        public final String target;
        public final int startCol;
        public final int startRow;
        public final int endCol;
        public final int endRow;

        public LinkTarget(int kind, String target, int startCol, int startRow, int endCol, int endRow) {
            this.kind = kind;
            this.target = target;
            this.startCol = startCol;
            this.startRow = startRow;
            this.endCol = endCol;
            this.endRow = endRow;
        }
    }

    public int mRows;
    public int mColumns;
    public final TerminalColors mColors = new TerminalColors();

    private final TerminalOutput mSession;
    private volatile TerminalSessionClient mClient;
    private volatile long mNativeHandle;
    private final boolean mOwnsNativeHandle;
    private int mCellWidthPixels;
    private int mCellHeightPixels;

    private int mCursorCol;
    private int mCursorRow;
    private int mCursorStyle = DEFAULT_TERMINAL_CURSOR_STYLE;
    private int mModeFlags = MODE_FLAG_CURSOR_VISIBLE | MODE_FLAG_CURSOR_ENABLED;
    private int mActiveTranscriptRows;
    private int mTopRow;
    private boolean mLastNotifiedCursorEnabled = true;
    private String mTitle;
    private String mOsc7Cwd;
    private int mProgressState = 0;
    private int mProgressValue = 0;
    private final Object mSnapshotLock = new Object();
    private ByteBuffer mSnapshotBuffer;
    private final int[] mTempStats = new int[17];
    private final int[] mStateSyncBuf = new int[8];
    private int mCachedScrollCounter = 0;
    private boolean mCursorBlinkingEnabled = false;
    private boolean mCursorBlinkState = true;
    private Boolean mLastFocusReported = null;

    /** Factory method attached to a live PTY session handle owned by TerminalSession. */
    static TerminalEmulator attach(TerminalOutput session, long nativeHandle, int columns, int rows,
                                   int cellWidthPixels, int cellHeightPixels, TerminalSessionClient client) {
        return new TerminalEmulator(session, nativeHandle, columns, rows, cellWidthPixels, cellHeightPixels, client);
    }

    private TerminalEmulator(TerminalOutput session, long nativeHandle, int columns, int rows,
                             int cellWidthPixels, int cellHeightPixels, TerminalSessionClient client) {
        mSession = session;
        mNativeHandle = nativeHandle;
        mOwnsNativeHandle = false;
        mColumns = Math.max(2, columns);
        mRows = Math.max(1, rows);
        mCellWidthPixels = cellWidthPixels;
        mCellHeightPixels = cellHeightPixels;
        mClient = client;
        mColors.setOnPaletteResetListener(this::pushPaletteColorsToNative);
        pushPaletteColorsToNative();
        setCursorStyle(false);
        setBoldAsBright(client == null || client.isTerminalBoldAsBrightEnabled());
        syncNativeState();
        mLastNotifiedCursorEnabled = isCursorEnabled();
    }

    /** Standalone headless constructor for unit tests. */
    public TerminalEmulator(TerminalOutput session, int columns, int rows,
                            int cellWidthPixels, int cellHeightPixels, Integer transcriptRows,
                            TerminalSessionClient client) {
        mSession = session;
        mOwnsNativeHandle = true;
        mColumns = Math.max(2, columns);
        mRows = Math.max(1, rows);
        mCellWidthPixels = cellWidthPixels;
        mCellHeightPixels = cellHeightPixels;
        mClient = client;
        int history = transcriptRows == null ? DEFAULT_TERMINAL_TRANSCRIPT_ROWS : transcriptRows;
        history = Math.max(TERMINAL_TRANSCRIPT_ROWS_MIN, Math.min(TERMINAL_TRANSCRIPT_ROWS_MAX, history));
        mNativeHandle = NativeTerminal.createHeadlessSession(mColumns, mRows, cellWidthPixels, cellHeightPixels, history);
        mColors.setOnPaletteResetListener(this::pushPaletteColorsToNative);
        pushPaletteColorsToNative();
        setCursorStyle(false);
        setBoldAsBright(client == null || client.isTerminalBoldAsBrightEnabled());
        syncNativeState();
        mLastNotifiedCursorEnabled = isCursorEnabled();
    }

    public void pushPaletteColorsToNative() {
        long h = mNativeHandle;
        if (h != 0) {
            NativeTerminal.setPaletteColors(h, mColors.mCurrentColors);
        }
    }

    void detachNativeHandle() {
        mNativeHandle = 0;
        synchronized (mSnapshotLock) {
            mSnapshotBuffer = null;
        }
    }

    public void trimMemory(boolean aggressive) {
        long h = mNativeHandle;
        if (h != 0) {
            NativeTerminal.trimMemory(h, aggressive);
        }
        if (aggressive) {
            synchronized (mSnapshotLock) {
                mSnapshotBuffer = null;
            }
        }
    }

    public synchronized void destroy() {
        if (mOwnsNativeHandle && mNativeHandle != 0) {
            long h = mNativeHandle;
            mNativeHandle = 0;
            NativeTerminal.destroySession(h);
        }
    }

    public void updateTerminalSessionClient(TerminalSessionClient client) {
        mClient = client;
        setCursorStyle();
    }

    public int getRows() {
        return mRows;
    }

    public int getColumns() {
        return mColumns;
    }

    public int getCellWidthPixels() {
        return mCellWidthPixels;
    }

    public int getCellHeightPixels() {
        return mCellHeightPixels;
    }

    public int getCursorCol() {
        return mCursorCol;
    }

    public int getCursorRow() {
        return mCursorRow;
    }

    public int getCursorStyle() {
        return mCursorStyle;
    }

    public void setCursorStyle() {
        setCursorStyle(false);
    }

    public void setCursorStyle(boolean clearOverride) {
        long h = mNativeHandle;
        if (h == 0) return;
        TerminalSessionClient client = mClient;
        Integer style = client != null ? client.getTerminalCursorStyle() : null;
        if (style != null) {
            int normalized = style;
            if (normalized != TERMINAL_CURSOR_STYLE_BLOCK
                && normalized != TERMINAL_CURSOR_STYLE_UNDERLINE
                && normalized != TERMINAL_CURSOR_STYLE_BAR) {
                normalized = DEFAULT_TERMINAL_CURSOR_STYLE;
            }
            mCursorStyle = NativeTerminal.setCursorStyle(h, normalized, clearOverride);
        } else {
            syncNativeState();
        }
    }

    public void setTranscriptRows(int transcriptRows) {
        long h = mNativeHandle;
        if (h == 0) return;
        int clamped = Math.max(TERMINAL_TRANSCRIPT_ROWS_MIN,
            Math.min(TERMINAL_TRANSCRIPT_ROWS_MAX, transcriptRows));
        NativeTerminal.setTranscriptRows(h, clamped);
    }

    public static void setDisplayFrameIntervalMs(int intervalMs) {
        int clamped = Math.max(4, Math.min(100, intervalMs));
        try {
            NativeTerminal.setDisplayFrameIntervalMs(clamped);
        } catch (UnsatisfiedLinkError ignored) {
            // Safe no-op in pure JVM/Robolectric tests without native library loaded.
        }
    }

    public boolean isReverseVideo() {
        return (mModeFlags & MODE_FLAG_REVERSE_VIDEO) != 0;
    }

    public boolean isCursorEnabled() {
        return (mModeFlags & MODE_FLAG_CURSOR_ENABLED) != 0;
    }

    public boolean shouldCursorBeVisible() {
        return isCursorEnabled() && (!mCursorBlinkingEnabled || mCursorBlinkState);
    }

    public void setCursorBlinkingEnabled(boolean cursorBlinkingEnabled) {
        // Keep cursor blink state purely in Java so toggling blink doesn't bump native snapshot_version
        // or acquire the Rust engine mutex on every blink tick.
        mCursorBlinkingEnabled = cursorBlinkingEnabled;
    }

    public void setCursorBlinkState(boolean cursorBlinkState) {
        mCursorBlinkState = cursorBlinkState;
    }

    public boolean isAlternateBufferActive() {
        return (mModeFlags & MODE_FLAG_ALT_SCREEN) != 0;
    }

    public boolean isKeypadApplicationMode() {
        return (mModeFlags & MODE_FLAG_APP_KEYPAD) != 0;
    }

    public boolean isCursorKeysApplicationMode() {
        return (mModeFlags & MODE_FLAG_APP_CURSOR) != 0;
    }

    public boolean isMouseTrackingActive() {
        return (mModeFlags & MODE_FLAG_MOUSE_TRACKING) != 0;
    }

    public boolean isAutoScrollDisabled() {
        return (mModeFlags & MODE_FLAG_AUTO_SCROLL_DISABLED) != 0;
    }

    public boolean isFocusReportingActive() {
        return (mModeFlags & MODE_FLAG_FOCUS_REPORTING) != 0;
    }

    public int getKittyKeyboardFlags() {
        return (mModeFlags >>> 10) & 0x1F;
    }

    public void sendFocusEvent(boolean focused) {
        if (!isFocusReportingActive()) {
            mLastFocusReported = null;
            return;
        }
        if (mLastFocusReported != null && mLastFocusReported == focused) {
            return;
        }
        mLastFocusReported = focused;
        if (mSession != null) {
            mSession.write(focused ? "\033[I" : "\033[O");
        }
    }

    public void toggleAutoScrollDisabled() {
        long h = mNativeHandle;
        if (h != 0) {
            boolean now = NativeTerminal.toggleAutoScrollDisabled(h);
            if (now) {
                mModeFlags |= MODE_FLAG_AUTO_SCROLL_DISABLED;
            } else {
                mModeFlags &= ~MODE_FLAG_AUTO_SCROLL_DISABLED;
            }
        }
    }

    public int getTopRow() {
        long h = mNativeHandle;
        if (h != 0) {
            mTopRow = NativeTerminal.getTopRow(h);
        }
        return mTopRow;
    }

    public int getCachedTopRow() {
        return mTopRow;
    }

    public void setTopRow(int topRow) {
        long h = mNativeHandle;
        if (h != 0) {
            mTopRow = NativeTerminal.setTopRow(h, topRow);
        } else {
            mTopRow = topRow;
        }
    }

    public void scrollDisplay(int deltaRows) {
        long h = mNativeHandle;
        if (h != 0) {
            mTopRow = NativeTerminal.scrollDisplay(h, deltaRows);
        }
    }

    public int getScrollCounter() {
        long h = mNativeHandle;
        return h == 0 ? 0 : NativeTerminal.getScrollCounter(h);
    }

    public int getCachedScrollCounter() {
        return mCachedScrollCounter;
    }

    public void clearScrollCounter() {
        mCachedScrollCounter = 0;
        long h = mNativeHandle;
        if (h != 0) {
            NativeTerminal.clearScrollCounter(h);
        }
    }

    public int getActiveTranscriptRows() {
        return mActiveTranscriptRows;
    }

    public int getActiveRows() {
        return mActiveTranscriptRows + mRows;
    }

    public void resize(int columns, int rows, int cellWidthPixels, int cellHeightPixels) {
        resize(columns, rows, cellWidthPixels, cellHeightPixels, true);
    }

    public void resize(int columns, int rows, int cellWidthPixels, int cellHeightPixels, boolean notifyPty) {
        mColumns = Math.max(2, columns);
        mRows = Math.max(1, rows);
        mCellWidthPixels = cellWidthPixels;
        mCellHeightPixels = cellHeightPixels;
        long h = mNativeHandle;
        if (h != 0) {
            NativeTerminal.resizeWithPty(h, mColumns, mRows, cellWidthPixels, cellHeightPixels, notifyPty);
            syncNativeState();
        }
    }

    public void reset() {
        long h = mNativeHandle;
        if (h != 0) {
            NativeTerminal.reset(h);
            NativeTerminal.getPaletteColors(h, mColors.mCurrentColors);
            TerminalSessionClient client = mClient;
            setBoldAsBright(client == null || client.isTerminalBoldAsBrightEnabled());
            mTitle = null;
            mOsc7Cwd = null;
            mProgressState = 0;
            mProgressValue = 0;
            mLastFocusReported = null;
            syncNativeState();
        }
    }

    private void drainAndForwardPtyWrites() {
        long h = mNativeHandle;
        if (h != 0 && mOwnsNativeHandle && mSession != null) {
            byte[] writes = NativeTerminal.drainPtyWrites(h);
            if (writes != null && writes.length > 0) {
                mSession.write(writes, 0, writes.length);
            }
        }
    }

    public void append(byte[] buffer, int length) {
        long h = mNativeHandle;
        if (h == 0 || buffer == null || length <= 0) return;
        NativeTerminal.appendDirect(h, buffer, 0, Math.min(length, buffer.length));
        if (mOwnsNativeHandle) {
            drainAndForwardPtyWrites();
            String[] strings = pollEvents(mTempStats);
            dispatchClientCallbacks(mTempStats, strings);
        }
    }

    public void paste(String text) {
        if (text == null || text.isEmpty()) return;
        long h = mNativeHandle;
        if (h != 0) {
            NativeTerminal.paste(h, text);
            drainAndForwardPtyWrites();
        }
    }

    public void sendMouseEvent(int mouseButton, int column, int row, boolean pressed) {
        long h = mNativeHandle;
        if (h != 0) {
            NativeTerminal.sendMouseEvent(h, mouseButton, column, row, pressed);
            drainAndForwardPtyWrites();
        }
    }

    public void sendMouseEventRepeated(int mouseButton, int column, int row, boolean pressed, int count) {
        long h = mNativeHandle;
        if (h != 0 && count > 0) {
            NativeTerminal.sendMouseEventRepeated(h, mouseButton, column, row, pressed, count);
            drainAndForwardPtyWrites();
        }
    }

    public TerminalOutput getOutput() {
        return mSession;
    }

    public String getTitle() {
        long h = mNativeHandle;
        if (h != 0) {
            String t = NativeTerminal.getTitle(h);
            mTitle = t;
            return t;
        }
        return mTitle;
    }

    String getCachedTitle() {
        return mTitle;
    }

    void setCachedTitle(String title) {
        mTitle = title;
    }

    public String getHyperlinkAt(int col, int row) {
        long h = mNativeHandle;
        return h == 0 ? null : NativeTerminal.getHyperlinkAt(h, col, row);
    }

    public LinkTarget detectLinkOrPathAt(int col, int row) {
        long h = mNativeHandle;
        if (h == 0) return null;
        String packed = NativeTerminal.detectLinkOrPathAt(h, col, row);
        if (packed == null) return null;
        String[] parts = packed.split("\n", 6);
        if (parts.length != 6) return null;
        try {
            return new LinkTarget(
                Integer.parseInt(parts[0]),
                parts[1],
                Integer.parseInt(parts[2]),
                Integer.parseInt(parts[3]),
                Integer.parseInt(parts[4]),
                Integer.parseInt(parts[5])
            );
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public int[] expandSelection(int col, int row, int mode) {
        long h = mNativeHandle;
        if (h == 0) return new int[]{col, row, col, row};
        int[] res = NativeTerminal.expandSelection(h, col, row, mode);
        return (res != null && res.length == 4) ? res : new int[]{col, row, col, row};
    }

    public String getSelectedText(int x1, int y1, int x2, int y2) {
        return getSelectedText(x1, y1, x2, y2, false);
    }

    public String getSelectedText(int x1, int y1, int x2, int y2, boolean blockMode) {
        long h = mNativeHandle;
        if (h == 0) return "";
        String res = NativeTerminal.getSelectedText(h, x1, y1, x2, y2, blockMode);
        return res == null ? "" : res;
    }

    public String getTranscriptText(boolean linesJoined) {
        long h = mNativeHandle;
        if (h == 0) return "";
        String res = NativeTerminal.getTranscriptText(h, linesJoined);
        return res == null ? "" : res;
    }

    public String getTranscriptTailText(int maxLines, boolean linesJoined) {
        long h = mNativeHandle;
        if (h == 0) return "";
        String res = NativeTerminal.getTranscriptTailText(h, Math.max(1, maxLines), linesJoined);
        return res == null ? "" : res;
    }

    public long getSnapshotVersion() {
        long h = mNativeHandle;
        return h == 0 ? 0L : NativeTerminal.getSnapshotVersion(h);
    }

    public String getScreenLineText(int row) {
        long h = mNativeHandle;
        if (h == 0) return "";
        String res = NativeTerminal.getScreenLineText(h, row);
        return res == null ? "" : res;
    }

    public String getScreenLineRaw(int row) {
        long h = mNativeHandle;
        if (h == 0) return "";
        String res = NativeTerminal.getScreenLineRaw(h, row);
        return res == null ? "" : res;
    }

    public boolean isLineWrapped(int row) {
        long h = mNativeHandle;
        return h != 0 && NativeTerminal.isLineWrapped(h, row);
    }

    public long getCellStyle(int col, int row) {
        long h = mNativeHandle;
        return h == 0 ? TextStyle.NORMAL : NativeTerminal.getCellStyle(h, col, row);
    }

    public ByteBuffer fillSnapshot() {
        long h = mNativeHandle;
        if (h == 0) return null;
        synchronized (mSnapshotLock) {
            int minBytes = SNAPSHOT_HEADER_BYTES + Math.max(1, mColumns * mRows) * SNAPSHOT_CELL_BYTES;
            if (mSnapshotBuffer == null || mSnapshotBuffer.capacity() < minBytes) {
                mSnapshotBuffer = ByteBuffer.allocateDirect(minBytes).order(ByteOrder.nativeOrder());
            }
            mSnapshotBuffer.clear();
            int rc = NativeTerminal.fillSnapshot(h, mSnapshotBuffer);
            if (rc < 0) {
                int needed = -rc;
                int grown = Math.max(needed, Math.max(mSnapshotBuffer.capacity() * 2, needed + 8192));
                mSnapshotBuffer = ByteBuffer.allocateDirect(grown).order(ByteOrder.nativeOrder());
                rc = NativeTerminal.fillSnapshot(h, mSnapshotBuffer);
            }
            if (rc <= 0) return null;
            mSnapshotBuffer.limit(rc);
            mSnapshotBuffer.position(0);
            return mSnapshotBuffer;
        }
    }

    /**
     * Fills the direct snapshot buffer only if the native terminal state version differs from {@code knownVersion}.
     * Returns {@link #SNAPSHOT_UNCHANGED} if nothing changed, {@code >= SNAPSHOT_HEADER_BYTES} if updated
     * (storing the new version into {@code outVersion1[0]}), or {@code 0} on failure.
     */
    public int fillSnapshotIfChanged(long knownVersion, long[] outVersion1) {
        long h = mNativeHandle;
        if (h == 0) return 0;
        synchronized (mSnapshotLock) {
            int minBytes = SNAPSHOT_HEADER_BYTES + Math.max(1, mColumns * mRows) * SNAPSHOT_CELL_BYTES;
            if (mSnapshotBuffer == null || mSnapshotBuffer.capacity() < minBytes) {
                mSnapshotBuffer = ByteBuffer.allocateDirect(minBytes).order(ByteOrder.nativeOrder());
            }
            mSnapshotBuffer.clear();
            int rc = NativeTerminal.fillSnapshotVersioned(h, mSnapshotBuffer, knownVersion, outVersion1);
            if (rc == SNAPSHOT_UNCHANGED) {
                return SNAPSHOT_UNCHANGED;
            }
            if (rc < 0) {
                int needed = -rc;
                int grown = Math.max(needed, Math.max(mSnapshotBuffer.capacity() * 2, needed + 8192));
                mSnapshotBuffer = ByteBuffer.allocateDirect(grown).order(ByteOrder.nativeOrder());
                rc = NativeTerminal.fillSnapshotVersioned(h, mSnapshotBuffer, knownVersion, outVersion1);
                if (rc == SNAPSHOT_UNCHANGED) {
                    return SNAPSHOT_UNCHANGED;
                }
            }
            if (rc <= 0) return 0;
            mSnapshotBuffer.limit(rc);
            mSnapshotBuffer.position(0);
            return rc;
        }
    }

    public ByteBuffer getSnapshotBuffer() {
        synchronized (mSnapshotLock) {
            return mSnapshotBuffer;
        }
    }

    public int getVisiblePlacements(int[] outInts) {
        long h = mNativeHandle;
        return h == 0 ? 0 : NativeTerminal.getVisiblePlacements(h, outInts);
    }

    public int copyImagePixels(int imageId, ByteBuffer directBuf, int[] outMeta4) {
        long h = mNativeHandle;
        return (h == 0 || directBuf == null) ? 0 : NativeTerminal.copyImagePixels(h, imageId, directBuf, outMeta4);
    }

    public int copyImagePixelsToBitmap(int imageId, Object bitmap, int[] outMeta4) {
        long h = mNativeHandle;
        return (h == 0 || bitmap == null) ? 0 : NativeTerminal.copyImagePixelsToBitmap(h, imageId, bitmap, outMeta4);
    }

    public int[] searchTranscript(String query, boolean caseSensitive, boolean useRegex, int maxMatches) {
        long h = mNativeHandle;
        if (h == 0 || query == null || query.isEmpty() || maxMatches <= 0) {
            return new int[0];
        }
        int[] res = NativeTerminal.searchTranscript(h, query, caseSensitive, useRegex, maxMatches);
        return res == null ? new int[0] : res;
    }

    public String getOsc7Cwd() {
        return mOsc7Cwd;
    }

    public int getProgressState() {
        return mProgressState;
    }

    public int getProgressValue() {
        return mProgressValue;
    }

    public int jumpToPrompt(int currentTopRow, int direction) {
        long h = mNativeHandle;
        return h == 0 ? Integer.MIN_VALUE : NativeTerminal.jumpToPrompt(h, currentTopRow, direction);
    }

    @androidx.annotation.Nullable
    public String getLastCommandOutput() {
        long h = mNativeHandle;
        return h == 0 ? null : NativeTerminal.getLastCommandOutput(h);
    }

    public void setBoldAsBright(boolean enabled) {
        long h = mNativeHandle;
        if (h != 0) {
            NativeTerminal.setBoldAsBright(h, enabled);
        }
    }

    String[] pollEvents(int[] outStats) {
        long h = mNativeHandle;
        if (h == 0) return null;
        String[] strings = NativeTerminal.pollEvents(h, outStats);
        syncStateFromStats(outStats);
        if (outStats[2] != 0) {
            NativeTerminal.getPaletteColors(h, mColors.mCurrentColors);
        }
        return strings;
    }

    private void syncNativeState() {
        long h = mNativeHandle;
        if (h == 0) return;
        NativeTerminal.syncState(h, mStateSyncBuf);
        applySyncedState(mStateSyncBuf, 0);
    }

    public void syncCursorFromSnapshot(int columns, int rows, int cursorCol, int cursorRow,
                                       int cursorStyle, int activeTranscriptRows, int topRow) {
        if (columns > 0) mColumns = columns;
        if (rows > 0) mRows = rows;
        mCursorCol = cursorCol;
        mCursorRow = cursorRow;
        mCursorStyle = cursorStyle;
        mActiveTranscriptRows = activeTranscriptRows;
        mTopRow = topRow;
    }

    private void syncStateFromStats(int[] stats) {
        applySyncedState(stats, 6);
        if (stats.length >= 15) {
            mCachedScrollCounter = stats[14];
        }
        if (stats.length >= 17) {
            mProgressState = stats[15];
            mProgressValue = stats[16];
        }
    }

    private void applySyncedState(int[] buf, int offset) {
        if (buf[offset] > 0) mColumns = buf[offset];
        if (buf[offset + 1] > 0) mRows = buf[offset + 1];
        mCursorCol = buf[offset + 2];
        mCursorRow = buf[offset + 3];
        mCursorStyle = buf[offset + 4];
        mModeFlags = buf[offset + 5];
        mActiveTranscriptRows = buf[offset + 6];
        mTopRow = buf[offset + 7];
    }

    void dispatchPendingCursorStateChange() {
        boolean nowCursorEnabled = isCursorEnabled();
        if (nowCursorEnabled != mLastNotifiedCursorEnabled) {
            mLastNotifiedCursorEnabled = nowCursorEnabled;
            TerminalSessionClient client = mClient;
            if (client != null) {
                if (mSession instanceof TerminalSession) {
                    client.onTerminalCursorStateChange((TerminalSession) mSession, nowCursorEnabled);
                } else {
                    client.onTerminalCursorStateChange(nowCursorEnabled);
                }
            }
        }
    }

    void dispatchClientCallbacks(int[] stats, String[] strings) {
        TerminalSession realSession = (mSession instanceof TerminalSession) ? (TerminalSession) mSession : null;
        TerminalSessionClient client = mClient;
        if (strings != null) {
            if (strings[0] != null) {
                String oldTitle = mTitle;
                String newTitle = strings[0].isEmpty() ? null : strings[0];
                mTitle = newTitle;
                if (!java.util.Objects.equals(oldTitle, newTitle)) {
                    if (mOwnsNativeHandle && mSession != null) {
                        mSession.titleChanged(oldTitle, newTitle);
                    }
                    if (client != null && realSession != null) {
                        client.onTitleChanged(realSession);
                    }
                }
            }
            if (strings[1] != null) {
                if (mOwnsNativeHandle && mSession != null) {
                    mSession.onCopyTextToClipboard(strings[1]);
                }
                if (client != null && realSession != null) {
                    client.onCopyTextToClipboard(realSession, strings[1]);
                }
            }
            applyShellIntegrationStrings(strings);
        }
        int bells = stats[1];
        for (int i = 0; i < bells; i++) {
            if (mOwnsNativeHandle && mSession != null) mSession.onBell();
            if (client != null && realSession != null) client.onBell(realSession);
        }
        if (stats[2] != 0) {
            if (mOwnsNativeHandle && mSession != null) mSession.onColorsChanged();
            if (client != null && realSession != null) client.onColorsChanged(realSession);
        }
        dispatchPendingCursorStateChange();
    }

    void applyShellIntegrationStrings(String[] strings) {
        if (strings == null) return;
        TerminalSession realSession = (mSession instanceof TerminalSession) ? (TerminalSession) mSession : null;
        TerminalSessionClient client = mClient;
        if (strings.length > 2 && strings[2] != null) {
            String nextCwd = strings[2].isEmpty() ? null : strings[2];
            if (!java.util.Objects.equals(mOsc7Cwd, nextCwd)) {
                mOsc7Cwd = nextCwd;
                if (client != null && realSession != null) {
                    client.onTitleChanged(realSession);
                }
            }
        }
        if (strings.length > 4 && (strings[3] != null || strings[4] != null) && client != null && realSession != null) {
            String notifTitle = strings[3] != null ? strings[3] : "";
            String notifBody = strings[4] != null ? strings[4] : "";
            client.onTerminalNotification(realSession, notifTitle, notifBody);
        }
    }

    @Override
    public String toString() {
        return getTranscriptText(true);
    }
}
