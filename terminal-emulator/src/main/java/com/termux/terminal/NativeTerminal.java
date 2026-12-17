package com.termux.terminal;

import androidx.annotation.Keep;
import java.nio.ByteBuffer;

@Keep
public final class NativeTerminal {
    static {
        System.loadLibrary("termux_core");
    }

    @Keep
    public interface WakeupCallback {
        @Keep
        void onNativeWakeup();
    }

    private NativeTerminal() {}

    public static native long createSession(
        String cmd, String cwd, String[] args, String[] envVars,
        int cols, int rows, int cellW, int cellH, int transcriptRows,
        WakeupCallback wakeupCallback);

    public static native long createHeadlessSession(
        int cols, int rows, int cellW, int cellH, int transcriptRows);

    public static native void destroySession(long handle);
    public static native int getChildPid(long handle);
    public static native void setForeground(long handle, boolean foreground);
    public static native void trimMemory(long handle, boolean aggressive);
    public static native void setDisplayFrameIntervalMs(int intervalMs);
    public static native void resize(long handle, int cols, int rows, int cellW, int cellH);
    public static native void resizeWithPty(long handle, int cols, int rows, int cellW, int cellH, boolean notifyPty);
    public static native void reset(long handle);
    public static native void writeToPty(long handle, byte[] data, int offset, int len);
    public static native void appendDirect(long handle, byte[] data, int offset, int len);
    public static native byte[] drainPtyWrites(long handle);
    public static native void paste(long handle, String text);
    public static native void sendMouseEvent(long handle, int button, int x, int y, boolean pressed);
    public static native void sendMouseEventRepeated(long handle, int button, int x, int y, boolean pressed, int count);
    public static native int setTopRow(long handle, int topRow);
    public static native int getTopRow(long handle);
    public static native int scrollDisplay(long handle, int deltaRows);
    public static native int getScrollCounter(long handle);
    public static native void clearScrollCounter(long handle);
    public static native boolean toggleAutoScrollDisabled(long handle);
    public static native int setCursorBlinkingEnabled(long handle, boolean enabled);
    public static native int setCursorBlinkState(long handle, boolean visible);
    public static native int setCursorStyle(long handle, int styleCode, boolean clearOverride);
    public static native void setTranscriptRows(long handle, int transcriptRows);
    public static native void syncState(long handle, int[] outState8);
    public static native void setPaletteColors(long handle, int[] argb259);
    public static native void getPaletteColors(long handle, int[] outArgb259);
    public static native int fillSnapshot(long handle, ByteBuffer directBuf);
    public static native int fillSnapshotVersioned(long handle, ByteBuffer directBuf, long knownVersion, long[] outVersion1);
    public static native String getSelectedText(long handle, int x1, int y1, int x2, int y2, boolean blockMode);
    public static native String getTranscriptText(long handle, boolean linesJoined);
    public static native String getTranscriptTailText(long handle, int maxLines, boolean linesJoined);
    public static native long getSnapshotVersion(long handle);
    public static native String getHyperlinkAt(long handle, int col, int row);
    public static native int[] expandSelection(long handle, int col, int row, int mode);
    public static native String detectLinkOrPathAt(long handle, int col, int row);
    public static native String getScreenLineText(long handle, int row);
    public static native long getCellStyle(long handle, int col, int row);
    public static native String getTitle(long handle);
    public static native void killProcess(long handle);
    public static native boolean isLineWrapped(long handle, int row);
    public static native String getScreenLineRaw(long handle, int row);
    public static native String[] pollEvents(long handle, int[] outStats);
    public static native int getVisiblePlacements(long handle, int[] outInts);
    public static native int copyImagePixels(long handle, int imageId, ByteBuffer directBuf, int[] outMeta4);
    public static native int copyImagePixelsToBitmap(long handle, int imageId, Object bitmap, int[] outMeta4);
    public static native int[] searchTranscript(long handle, String query, boolean caseSensitive, boolean useRegex, int maxMatches);
    public static native int jumpToPrompt(long handle, int currentTopRow, int direction);
    public static native String getLastCommandOutput(long handle);
    public static native void setBoldAsBright(long handle, boolean enabled);
}
