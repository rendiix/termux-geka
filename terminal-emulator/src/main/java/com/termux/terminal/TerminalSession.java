package com.termux.terminal;

import android.annotation.SuppressLint;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.system.ErrnoException;
import android.system.Os;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * A terminal session backed by Rust PTY and terminal state machine in {@link NativeTerminal}.
 */
public final class TerminalSession extends TerminalOutput {

    private static final int MSG_WAKEUP = 1;
    private static final String LOG_TAG = "TerminalSession";
    private static final byte[] VIEWER_HIDE_CURSOR_SEQ = "\u001b[?25l".getBytes(StandardCharsets.UTF_8);

    public enum SessionMode {
        SHELL("shell"),
        VIEWER("viewer"),
        EXEC("exec"),
        MEDIA("media");

        private final String wireName;

        SessionMode(String wireName) {
            this.wireName = wireName;
        }

        public String getWireName() {
            return wireName;
        }

        public static SessionMode fromWireName(String raw) {
            if (raw == null) return SHELL;
            String normalized = raw.trim().toLowerCase(Locale.ROOT);
            for (SessionMode mode : values()) {
                if (mode.wireName.equals(normalized)) {
                    return mode;
                }
            }
            return SHELL;
        }
    }

    public final String mHandle = UUID.randomUUID().toString();
    public String mSessionName;

    volatile TerminalEmulator mEmulator;
    volatile TerminalSessionClient mClient;

    private final String mShellPath;
    private final String mCwd;
    private final String[] mArgs;
    private final String[] mEnv;
    private final Integer mTranscriptRows;

    private volatile SessionMode mSessionMode = SessionMode.SHELL;
    private volatile boolean mInputEnabled = true;
    private volatile boolean mRemainOnExit = false;
    private volatile String mExplicitTitle = null;
    private volatile String mMediaSource = null;
    private final Object mDirectWriteLock = new Object();
    private boolean mLastViewerByteWasCr = false;
    private final AtomicReference<String> mPendingScrollMode = new AtomicReference<>(null);

    private volatile long mNativeHandle;
    private volatile int mShellPid = -1;
    private int mShellExitStatus = -1;
    private volatile boolean mProcessExited = false;
    private volatile boolean mDestroyed = false;
    private volatile boolean mIsForeground = true;

    private final AtomicBoolean mWakeupPending = new AtomicBoolean(false);
    private final Handler mMainThreadHandler = new MainThreadHandler();
    private final int[] mEventStats = new int[17];

    private final NativeTerminal.WakeupCallback mWakeupCallback = () -> {
        if (mWakeupPending.compareAndSet(false, true)) {
            mMainThreadHandler.sendEmptyMessage(MSG_WAKEUP);
        }
    };

    public TerminalSession(String shellPath, String cwd, String[] args, String[] env,
                           Integer transcriptRows, TerminalSessionClient client) {
        this.mShellPath = shellPath;
        this.mCwd = cwd;
        this.mArgs = args;
        this.mEnv = env;
        this.mTranscriptRows = transcriptRows;
        this.mClient = client;
    }

    /** Create a headless read-only/direct-output viewer session without spawning any shell process. */
    public static TerminalSession createViewerSession(Integer transcriptRows, boolean inputEnabled,
                                                      TerminalSessionClient client) {
        TerminalSession session = new TerminalSession(null, null, null, null, transcriptRows, client);
        session.mSessionMode = SessionMode.VIEWER;
        session.mInputEnabled = inputEnabled;
        session.mRemainOnExit = false;
        return session;
    }

    /** Create a headless native media pane session without spawning any shell process. */
    public static TerminalSession createMediaSession(Integer transcriptRows, String mediaSource,
                                                     TerminalSessionClient client) {
        TerminalSession session = new TerminalSession(null, null, null, null, transcriptRows, client);
        session.mSessionMode = SessionMode.MEDIA;
        session.mInputEnabled = false;
        session.mRemainOnExit = false;
        session.mMediaSource = (mediaSource != null && !mediaSource.trim().isEmpty()) ? mediaSource.trim() : null;
        return session;
    }

    public SessionMode getSessionMode() {
        return mSessionMode;
    }

    public void setSessionMode(SessionMode mode) {
        this.mSessionMode = mode != null ? mode : SessionMode.SHELL;
    }

    public boolean isViewerMode() {
        return mSessionMode == SessionMode.VIEWER;
    }

    public boolean isMediaMode() {
        return mSessionMode == SessionMode.MEDIA;
    }

    public boolean isHeadlessMode() {
        return mSessionMode == SessionMode.VIEWER || mSessionMode == SessionMode.MEDIA;
    }

    public String getMediaSource() {
        return mMediaSource;
    }

    public void setMediaSource(String mediaSource) {
        this.mMediaSource = (mediaSource != null && !mediaSource.trim().isEmpty()) ? mediaSource.trim() : null;
    }

    public boolean isInputEnabled() {
        return mInputEnabled;
    }

    public void setInputEnabled(boolean inputEnabled) {
        this.mInputEnabled = inputEnabled;
    }

    public boolean isRemainOnExit() {
        return mRemainOnExit;
    }

    public void setRemainOnExit(boolean remainOnExit) {
        this.mRemainOnExit = remainOnExit;
    }

    public String getExplicitTitle() {
        return mExplicitTitle;
    }

    public void setExplicitTitle(String title) {
        String normalized = (title != null && !title.trim().isEmpty()) ? title.trim() : null;
        String prev = getTitle();
        this.mExplicitTitle = normalized;
        String next = getTitle();
        if (!Objects.equals(prev, next)) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                titleChanged(prev, next);
            } else {
                mMainThreadHandler.post(() -> titleChanged(prev, next));
            }
        }
    }

    public String consumePendingScrollMode() {
        return mPendingScrollMode.getAndSet(null);
    }

    public void updateTerminalSessionClient(TerminalSessionClient client) {
        mClient = client;
        if (mEmulator != null) {
            mEmulator.updateTerminalSessionClient(client);
        }
    }

    public void updateSize(int columns, int rows, int cellWidthPixels, int cellHeightPixels) {
        updateSize(columns, rows, cellWidthPixels, cellHeightPixels, true);
    }

    public synchronized void updateSize(int columns, int rows, int cellWidthPixels, int cellHeightPixels, boolean notifyPty) {
        if (mEmulator == null) {
            initializeEmulator(columns, rows, cellWidthPixels, cellHeightPixels);
        } else if (mNativeHandle != 0) {
            mEmulator.resize(columns, rows, cellWidthPixels, cellHeightPixels, notifyPty);
        }
    }

    public String getTitle() {
        String explicit = mExplicitTitle;
        if (explicit != null && !explicit.isEmpty()) {
            return explicit;
        }
        return mEmulator == null ? null : mEmulator.getTitle();
    }

    public synchronized void initializeEmulator(int columns, int rows, int cellWidthPixels, int cellHeightPixels) {
        if (mEmulator != null || mDestroyed || mProcessExited) return;

        int history = mTranscriptRows == null
            ? TerminalEmulator.DEFAULT_TERMINAL_TRANSCRIPT_ROWS
            : Math.max(TerminalEmulator.TERMINAL_TRANSCRIPT_ROWS_MIN,
                Math.min(TerminalEmulator.TERMINAL_TRANSCRIPT_ROWS_MAX, mTranscriptRows));

        if (isHeadlessMode()) {
            int safeCols = Math.max(2, columns);
            int safeRows = Math.max(1, rows);
            mNativeHandle = NativeTerminal.createHeadlessSession(
                safeCols,
                safeRows,
                cellWidthPixels,
                cellHeightPixels,
                history
            );
            mEmulator = TerminalEmulator.attach(this, mNativeHandle, safeCols, safeRows, cellWidthPixels, cellHeightPixels, mClient);
            if (mNativeHandle == 0) {
                mProcessExited = true;
                mShellExitStatus = 127;
                notifySessionFinishedOnMainThread();
                return;
            }
            mShellPid = -1;
            mProcessExited = false;
            NativeTerminal.appendDirect(mNativeHandle, VIEWER_HIDE_CURSOR_SEQ, 0, VIEWER_HIDE_CURSOR_SEQ.length);
            if (Looper.myLooper() == Looper.getMainLooper()) {
                pollAndDispatchEvents();
            } else {
                mWakeupCallback.onNativeWakeup();
            }
            return;
        }

        mNativeHandle = NativeTerminal.createSession(
            mShellPath,
            mCwd,
            mArgs,
            mEnv,
            Math.max(2, columns),
            Math.max(1, rows),
            cellWidthPixels,
            cellHeightPixels,
            history,
            mWakeupCallback
        );

        mEmulator = TerminalEmulator.attach(this, mNativeHandle, columns, rows, cellWidthPixels, cellHeightPixels, mClient);

        if (mNativeHandle == 0) {
            mProcessExited = true;
            mShellExitStatus = 127;
            notifySessionFinishedOnMainThread();
            return;
        }

        mShellPid = NativeTerminal.getChildPid(mNativeHandle);
        if (!mIsForeground) {
            NativeTerminal.setForeground(mNativeHandle, false);
        }
        TerminalSessionClient client = mClient;
        if (client != null) {
            client.setTerminalShellPid(this, mShellPid);
        }

        if (Looper.myLooper() == Looper.getMainLooper()) {
            pollAndDispatchEvents();
        } else {
            mWakeupCallback.onNativeWakeup();
        }
    }

    private void notifySessionFinishedOnMainThread() {
        TerminalSessionClient client = mClient;
        if (client == null) return;
        if (Looper.myLooper() == Looper.getMainLooper()) {
            client.onSessionFinished(this);
        } else {
            mMainThreadHandler.post(() -> {
                TerminalSessionClient c = mClient;
                if (c != null) c.onSessionFinished(this);
            });
        }
    }

    @Override
    public void write(byte[] data, int offset, int count) {
        if (isHeadlessMode() || !mInputEnabled) return;
        long h = mNativeHandle;
        if (h != 0 && !mProcessExited && data != null && count > 0) {
            NativeTerminal.writeToPty(h, data, offset, count);
        }
    }

    /**
     * Thread-safe direct ANSI/UTF-8 output writer for headless viewer panes (or any session).
     * Bypasses PTY stdin and shell completely.
     */
    public boolean appendDirectOutput(byte[] data, boolean clear, String scrollMode) {
        synchronized (mDirectWriteLock) {
            if (mEmulator == null) {
                initializeEmulator(80, 24, 0, 0);
            }
            long h = mNativeHandle;
            if (h == 0 || mProcessExited) return false;

            if (clear) {
                mLastViewerByteWasCr = false;
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    mEmulator.reset();
                } else {
                    // Off Main thread, only reset the mutex-guarded native engine; Main wakeup resyncs Java state.
                    NativeTerminal.reset(h);
                }
                if (isHeadlessMode()) {
                    NativeTerminal.appendDirect(h, VIEWER_HIDE_CURSOR_SEQ, 0, VIEWER_HIDE_CURSOR_SEQ.length);
                }
            }

            if (data != null && data.length > 0) {
                byte[] normalized = normalizeNewlinesForDirectAppend(data);
                NativeTerminal.appendDirect(h, normalized, 0, normalized.length);
                if (isHeadlessMode()) {
                    NativeTerminal.drainPtyWrites(h);
                }
            }

            if (scrollMode != null && !scrollMode.isEmpty()) {
                mPendingScrollMode.set(scrollMode);
            }

            if (Looper.myLooper() == Looper.getMainLooper()) {
                pollAndDispatchEvents();
            } else {
                mWakeupCallback.onNativeWakeup();
            }
            return true;
        }
    }

    private byte[] normalizeNewlinesForDirectAppend(byte[] data) {
        int bareLfCount = 0;
        boolean prevCr = mLastViewerByteWasCr;
        for (int i = 0; i < data.length; i++) {
            byte b = data[i];
            if (b == '\n' && !prevCr) {
                bareLfCount++;
            }
            prevCr = (b == '\r');
        }
        if (bareLfCount == 0) {
            mLastViewerByteWasCr = prevCr;
            return data;
        }

        byte[] out = new byte[data.length + bareLfCount];
        int outPos = 0;
        prevCr = mLastViewerByteWasCr;
        for (int i = 0; i < data.length; i++) {
            byte b = data[i];
            if (b == '\n' && !prevCr) {
                out[outPos++] = '\r';
            }
            out[outPos++] = b;
            prevCr = (b == '\r');
        }
        mLastViewerByteWasCr = prevCr;
        return out;
    }

    private final byte[] mUtf8Scratch = new byte[5];

    public void writeCodePoint(boolean prependEscape, int codePoint) {
        if (codePoint < 0 || codePoint > 1114111 || (codePoint >= 0xD800 && codePoint <= 0xDFFF)) {
            throw new IllegalArgumentException("Invalid code point: " + codePoint);
        }

        synchronized (mUtf8Scratch) {
            byte[] utf8Buf = mUtf8Scratch;
            int bufferPosition = 0;
            if (prependEscape) utf8Buf[bufferPosition++] = 27;

            if (codePoint <= 0b1111111) {
                utf8Buf[bufferPosition++] = (byte) codePoint;
            } else if (codePoint <= 0b11111111111) {
                utf8Buf[bufferPosition++] = (byte) (0b11000000 | (codePoint >> 6));
                utf8Buf[bufferPosition++] = (byte) (0b10000000 | (codePoint & 0b111111));
            } else if (codePoint <= 0b1111111111111111) {
                utf8Buf[bufferPosition++] = (byte) (0b11100000 | (codePoint >> 12));
                utf8Buf[bufferPosition++] = (byte) (0b10000000 | ((codePoint >> 6) & 0b111111));
                utf8Buf[bufferPosition++] = (byte) (0b10000000 | (codePoint & 0b111111));
            } else {
                utf8Buf[bufferPosition++] = (byte) (0b11110000 | (codePoint >> 18));
                utf8Buf[bufferPosition++] = (byte) (0b10000000 | ((codePoint >> 12) & 0b111111));
                utf8Buf[bufferPosition++] = (byte) (0b10000000 | ((codePoint >> 6) & 0b111111));
                utf8Buf[bufferPosition++] = (byte) (0b10000000 | (codePoint & 0b111111));
            }
            write(utf8Buf, 0, bufferPosition);
        }
    }

    public TerminalEmulator getEmulator() {
        return mEmulator;
    }

    protected void notifyScreenUpdate() {
        TerminalSessionClient client = mClient;
        if (client != null) client.onTextChanged(this);
    }

    public void reset() {
        if (mEmulator != null) {
            mEmulator.reset();
            if (isHeadlessMode() && mNativeHandle != 0) {
                NativeTerminal.appendDirect(mNativeHandle, VIEWER_HIDE_CURSOR_SEQ, 0, VIEWER_HIDE_CURSOR_SEQ.length);
            }
            notifyScreenUpdate();
            TerminalSessionClient client = mClient;
            if (client != null) client.onColorsChanged(this);
        }
    }

    public void finishIfRunning() {
        if (isHeadlessMode()) {
            mProcessExited = true;
            return;
        }
        long h = mNativeHandle;
        if (h != 0 && isRunning()) {
            NativeTerminal.killProcess(h);
        }
    }

    public synchronized void destroyNative() {
        mDestroyed = true;
        mMainThreadHandler.removeMessages(MSG_WAKEUP);
        mWakeupPending.set(false);
        long h = mNativeHandle;
        mNativeHandle = 0;
        if (mEmulator != null) {
            mEmulator.detachNativeHandle();
        }
        if (h != 0) {
            NativeTerminal.destroySession(h);
        }
        mProcessExited = true;
    }

    @Override
    public void titleChanged(String oldTitle, String newTitle) {
        TerminalSessionClient client = mClient;
        if (client != null) client.onTitleChanged(this);
    }

    public synchronized boolean isRunning() {
        if (isHeadlessMode()) {
            return !mProcessExited && !mDestroyed;
        }
        return mNativeHandle != 0 && !mProcessExited;
    }

    public synchronized boolean isExited() {
        return mProcessExited;
    }

    public synchronized int getExitStatus() {
        return mShellExitStatus;
    }

    @Override
    public void onCopyTextToClipboard(String text) {
        TerminalSessionClient client = mClient;
        if (client != null) client.onCopyTextToClipboard(this, text);
    }

    @Override
    public void onPasteTextFromClipboard() {
        TerminalSessionClient client = mClient;
        if (client != null) client.onPasteTextFromClipboard(this);
    }

    @Override
    public void onBell() {
        TerminalSessionClient client = mClient;
        if (client != null) client.onBell(this);
    }

    @Override
    public void onColorsChanged() {
        TerminalSessionClient client = mClient;
        if (client != null) client.onColorsChanged(this);
    }

    public int getPid() {
        return mShellPid;
    }

    public String getCwd() {
        if (mEmulator != null) {
            String osc7 = mEmulator.getOsc7Cwd();
            if (osc7 != null && !osc7.isEmpty()) {
                return osc7.endsWith("/") ? osc7 : (osc7 + "/");
            }
        }
        if (mShellPid < 1 || !isRunning()) {
            return null;
        }
        try {
            final String activityCwd = "/proc/" + mShellPid + "/cwd";
            final String symlinkPath = Os.readlink(activityCwd);
            if (symlinkPath == null) {
                return null;
            }
            if (!symlinkPath.endsWith("/")) {
                return symlinkPath + "/";
            }
            return symlinkPath;
        } catch (ErrnoException e) {
            TerminalSessionClient client = mClient;
            if (e.errno != android.system.OsConstants.ENOENT && client != null) {
                Logger.logStackTraceWithMessage(client, LOG_TAG, "Error finding current working directory", e);
            }
            return null;
        }
    }

    public void setForeground(boolean foreground) {
        mIsForeground = foreground;
        long h = mNativeHandle;
        if (h != 0) {
            NativeTerminal.setForeground(h, foreground);
            if (foreground) {
                mWakeupCallback.onNativeWakeup();
            }
        }
    }

    public boolean isForeground() {
        return mIsForeground;
    }

    private void pollAndDispatchEvents() {
        if (mEmulator == null || mNativeHandle == 0) return;

        String prevTitle = mEmulator.getCachedTitle();
        String[] strings = mEmulator.pollEvents(mEventStats);

        boolean screenDirty = mEventStats[0] != 0;
        int bellCount = mEventStats[1];
        boolean colorsDirty = mEventStats[2] != 0;
        int blinkChanged = mEventStats[3];
        boolean hasExit = mEventStats[4] != 0;
        int exitCode = mEventStats[5];

        if (blinkChanged >= 0) {
            mEmulator.setCursorBlinkingEnabled(blinkChanged == 1);
            TerminalSessionClient client = mClient;
            if (client != null) {
                client.onTerminalCursorStateChange(this, mEmulator.isCursorEnabled());
            }
        }

        if (strings != null) {
            if (strings[0] != null) {
                String newTitle = strings[0].isEmpty() ? null : strings[0];
                mEmulator.setCachedTitle(newTitle);
                if (!Objects.equals(prevTitle, newTitle)) {
                    titleChanged(prevTitle, newTitle);
                }
            }
            if (strings[1] != null) {
                onCopyTextToClipboard(strings[1]);
            }
            mEmulator.applyShellIntegrationStrings(strings);
        }

        for (int i = 0; i < bellCount; i++) {
            onBell();
        }
        if (colorsDirty) {
            onColorsChanged();
        }
        mEmulator.dispatchPendingCursorStateChange();
        if (mIsForeground && (screenDirty || mPendingScrollMode.get() != null)) {
            notifyScreenUpdate();
        }

        if (hasExit && !mProcessExited) {
            synchronized (this) {
                mProcessExited = true;
                mShellExitStatus = exitCode;
            }
            String exitDescription = "\r\n[Process completed";
            if (exitCode > 0) {
                exitDescription += " (code " + exitCode + ")";
            } else if (exitCode < 0) {
                exitDescription += " (signal " + (-exitCode) + ")";
            }
            exitDescription += " - press Enter]";

            byte[] bytesToWrite = exitDescription.getBytes(StandardCharsets.UTF_8);
            mEmulator.append(bytesToWrite, bytesToWrite.length);
            notifyScreenUpdate();

            TerminalSessionClient client = mClient;
            if (client != null) {
                client.onSessionFinished(TerminalSession.this);
            }
        }
    }

    @SuppressLint("HandlerLeak")
    class MainThreadHandler extends Handler {
        MainThreadHandler() {
            super(Looper.getMainLooper());
        }

        @Override
        public void handleMessage(Message msg) {
            if (msg.what == MSG_WAKEUP) {
                mWakeupPending.set(false);
                pollAndDispatchEvents();
            }
        }
    }
}
