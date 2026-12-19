package com.termux.view;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.util.Log;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.termux.terminal.TerminalEmulator;
import com.termux.terminal.TerminalOutput;
import com.termux.terminal.TerminalSession;
import com.termux.terminal.TerminalSessionClient;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

@RunWith(AndroidJUnit4.class)
public class TerminalCoreOnDeviceTest {

    private static final String BENCH_TAG = "TermuxOnDeviceBench";

    private static final class RecordingTerminalOutput extends TerminalOutput {
        final ByteArrayOutputStream ptyWrites = new ByteArrayOutputStream();

        @Override
        public void write(byte[] data, int offset, int count) {
            ptyWrites.write(data, offset, count);
        }

        @Override
        public void titleChanged(String oldTitle, String newTitle) {}

        @Override
        public void onCopyTextToClipboard(String text) {}

        @Override
        public void onPasteTextFromClipboard() {}

        @Override
        public void onBell() {}

        @Override
        public void onColorsChanged() {}

        String drainUtf8() {
            String s = new String(ptyWrites.toByteArray(), StandardCharsets.UTF_8);
            ptyWrites.reset();
            return s;
        }
    }

    private static final class NoopSessionClient implements TerminalSessionClient {
        @Override public void onTextChanged(@NonNull TerminalSession changedSession) {}
        @Override public void onTitleChanged(@NonNull TerminalSession changedSession) {}
        @Override public void onSessionFinished(@NonNull TerminalSession finishedSession) {}
        @Override public void onCopyTextToClipboard(@NonNull TerminalSession session, String text) {}
        @Override public void onPasteTextFromClipboard(@Nullable TerminalSession session) {}
        @Override public void onBell(@NonNull TerminalSession session) {}
        @Override public void onColorsChanged(@NonNull TerminalSession session) {}
        @Override public void onTerminalCursorStateChange(boolean state) {}
        @Override public void setTerminalShellPid(@NonNull TerminalSession session, int pid) {}
        @Override public Integer getTerminalCursorStyle() { return null; }
        @Override public void logError(String tag, String message) {}
        @Override public void logWarn(String tag, String message) {}
        @Override public void logInfo(String tag, String message) {}
        @Override public void logDebug(String tag, String message) {}
        @Override public void logVerbose(String tag, String message) {}
        @Override public void logStackTraceWithMessage(String tag, String message, Exception e) {}
        @Override public void logStackTrace(String tag, Exception e) {}
    }

    private static final class NoopViewClient implements TerminalViewClient {
        @Override public float onScale(float scale) { return 1.0f; }
        @Override public void onSingleTapUp(MotionEvent e) {}
        @Override public boolean shouldBackButtonBeMappedToEscape() { return false; }
        @Override public boolean shouldEnforceCharBasedInput() { return false; }
        @Override public boolean shouldUseCtrlSpaceWorkaround() { return false; }
        @Override public boolean isTerminalViewSelected() { return true; }
        @Override public void copyModeChanged(boolean copyMode) {}
        @Override public boolean onKeyDown(int keyCode, KeyEvent e, TerminalSession session) { return false; }
        @Override public boolean onKeyUp(int keyCode, KeyEvent e) { return false; }
        @Override public boolean onLongPress(MotionEvent event) { return false; }
        @Override public boolean readControlKey() { return false; }
        @Override public boolean readAltKey() { return false; }
        @Override public boolean readShiftKey() { return false; }
        @Override public boolean readFnKey() { return false; }
        @Override public boolean onCodePoint(int codePoint, boolean ctrlDown, TerminalSession session) { return false; }
        @Override public void onEmulatorSet() {}
        @Override public void logError(String tag, String message) {}
        @Override public void logWarn(String tag, String message) {}
        @Override public void logInfo(String tag, String message) {}
        @Override public void logDebug(String tag, String message) {}
        @Override public void logVerbose(String tag, String message) {}
        @Override public void logStackTraceWithMessage(String tag, String message, Exception e) {}
        @Override public void logStackTrace(String tag, Exception e) {}
    }

    private static void appendUtf8(TerminalEmulator emu, String text) {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        emu.append(bytes, bytes.length);
    }

    @Test
    public void testNativeCoreSyncUpdatesClearAndAltScreenOnDevice() {
        RecordingTerminalOutput output = new RecordingTerminalOutput();
        TerminalEmulator emu = new TerminalEmulator(output, 80, 24, 12, 24, 2000, new NoopSessionClient());
        try {
            // 1. Nested BSU + mid-frame DSR (\x1b[6n) + split ESU (\x1b[?202 then 6l)
            appendUtf8(emu, "\u001b[?2026h\u001b[?2026hBody\u001b[6n\u001b[?202");
            assertEquals("\u001b[1;5R", output.drainUtf8());
            // Outer sync mode should still hold Body until ESU completes, or commit cleanly once 6l arrives
            appendUtf8(emu, "6l");
            assertEquals("Body", emu.getScreenLineText(0));

            // 2. Reordered Kitty graphics query, XTSMGRAPHICS, and split OSC 12 inside BSU
            appendUtf8(emu, "\u001b[?2026h\u001b_Gi=31,s=1,v=1,a=q,t=d,f=24;");
            assertEquals("", output.drainUtf8());
            appendUtf8(emu, "AAAA\u001b\\");
            String kittyReply = output.drainUtf8();
            assertTrue("Expected Kitty reply, got: " + kittyReply, kittyReply.startsWith("\u001b_Gi=31;"));

            appendUtf8(emu, "\u001b[?2;1;0S");
            String sixelReply = output.drainUtf8();
            assertTrue("Expected XTSMGRAPHICS reply, got: " + sixelReply, sixelReply.startsWith("\u001b[?2;0;"));

            appendUtf8(emu, "\u001b]12;?");
            assertEquals("", output.drainUtf8());
            appendUtf8(emu, "\u0007");
            String osc12Reply = output.drainUtf8();
            assertTrue("Expected OSC 12 reply, got: " + osc12Reply, osc12Reply.startsWith("\u001b]12;rgb:"));

            appendUtf8(emu, "\u001b[?2026l");

            // 3. CSI 2 J + CSI 3 J inside running OSC 133 command preserves output, alt-screen returns null
            appendUtf8(emu, "\u001b[2J\u001b[H\u001b[3J");
            appendUtf8(emu,
                "\u001b]133;A\u0007$ clear && echo after-clear\r\n"
                    + "\u001b]133;C\u0007\u001b[H\u001b[2J\u001b[3Jafter-clear\r\n"
                    + "\u001b]133;D;0\u0007\u001b]133;A\u0007$ ");
            assertEquals("after-clear", emu.getLastCommandOutput());

            appendUtf8(emu, "\u001b[?1049hALT_CONTENT");
            assertNull(emu.getLastCommandOutput());

            appendUtf8(emu, "\u001b[?1049l");
            assertEquals("after-clear", emu.getLastCommandOutput());
        } finally {
            emu.destroy();
        }
    }

    @Test
    public void testCanvasReverseVideoAndOrphanSpacerCursorRendering() {
        TerminalRenderer renderer = new TerminalRenderer(24, Typeface.MONOSPACE);
        int cellW = Math.max(1, (int) Math.ceil(renderer.mFontWidth));
        int cellH = Math.max(1, renderer.mFontLineSpacing);
        int cols = 40;
        int rows = 6;
        int widthPx = Math.max(1, (int) Math.ceil(cols * renderer.mFontWidth));
        int heightPx = rows * cellH;

        RecordingTerminalOutput output = new RecordingTerminalOutput();
        TerminalEmulator emu = new TerminalEmulator(output, cols, rows, cellW, cellH, 200, new NoopSessionClient());
        Bitmap bmp = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(bmp);
            // Reverse video with red foreground spaces on row 1 -> red background must be drawn
            appendUtf8(emu, "\u001b[?5h\r\n\u001b[31m   \u001b[0m");
            renderer.render(emu, canvas, 0, -1, -1, -1, -1);

            boolean foundRedBgPixel = false;
            int yStart = cellH + 2;
            int yEnd = Math.min(heightPx, cellH * 2 - 2);
            int xEnd = Math.min(widthPx, cellW * 3);
            for (int y = yStart; y < yEnd && !foundRedBgPixel; y++) {
                for (int x = 1; x < xEnd; x++) {
                    int px = bmp.getPixel(x, y);
                    if (Color.red(px) > Color.green(px) + 50 && Color.red(px) > Color.blue(px) + 50) {
                        foundRedBgPixel = true;
                        break;
                    }
                }
            }
            assertTrue("Reverse-video row with colored space bg must be rendered to Canvas", foundRedBgPixel);

            // Wide CJK rendering with cursor on trailing spacer column and leading column
            appendUtf8(emu, "\u001b[?5l\u001b[2J\u001b[H中文");
            renderer.render(emu, canvas, 0, -1, -1, -1, -1);

            // Move cursor onto trailing spacer of '中' (col 2, 1-based) and onto leading cell (col 1, 1-based)
            appendUtf8(emu, "\u001b[1;2H");
            renderer.render(emu, canvas, 0, -1, -1, -1, -1, true);
            appendUtf8(emu, "\u001b[1;1H");
            renderer.render(emu, canvas, 0, -1, -1, -1, -1, true);

            // Verify resolveCursorCell against wide pair + orphan spacer snapshot
            final int WIDE = 1 << 16;
            final int SPACER = 1 << 17;
            int[] snap = new int[16 + 4 * 4];
            snap[16 + 0] = 'X';
            snap[16 + 1] = SPACER; // col 0 orphan spacer
            snap[16 + 4] = 0x4E2D;
            snap[16 + 5] = WIDE;   // col 1 '中'
            snap[16 + 8] = ' ';
            snap[16 + 9] = SPACER; // col 2 paired spacer
            snap[16 + 12] = 'Z';
            snap[16 + 13] = WIDE | SPACER; // col 3 corrupted orphan spacer after spacer

            int[] out = new int[5];
            TerminalRenderer.resolveCursorCell(snap, 0, 4, 2, out);
            assertEquals(1, out[0]);
            assertEquals(0x4E2D, out[2]);
            assertEquals(2, out[4]);

            TerminalRenderer.resolveCursorCell(snap, 0, 4, 0, out);
            assertEquals(0, out[0]);
            assertEquals(' ', out[2]);
            assertEquals(1, out[4]);

            TerminalRenderer.resolveCursorCell(snap, 0, 4, 3, out);
            assertEquals(3, out[0]);
            assertEquals(' ', out[2]);
            assertEquals(1, out[4]);
        } finally {
            bmp.recycle();
            emu.destroy();
        }
    }

    @Test
    public void testTerminalViewImeCommitTextMirrorAndSurrogates() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        final List<String> mirrorWrites = new ArrayList<>();
        final List<Integer> mirrorCodePoints = new ArrayList<>();
        final TerminalSession[] holder = new TerminalSession[1];

        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            TerminalView view = new TerminalView(context, null);
            view.setTerminalViewClient(new NoopViewClient());
            view.setTextSize(24);
            view.measure(
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY));
            view.layout(0, 0, 800, 400);

            TerminalSession session = TerminalSession.createViewerSession(200, true, new NoopSessionClient());
            holder[0] = session;
            session.initializeEmulator(40, 10, 12, 24);
            view.attachSession(session);
            assertNotNull("Expected TerminalView emulator after attachSession", view.mEmulator);

            view.setInputMirror(new TerminalView.InputMirror() {
                @Override
                public void onMirrorWrite(TerminalSession source, String data) {
                    mirrorWrites.add(data);
                }

                @Override
                public void onMirrorCodePoint(TerminalSession source, boolean altDown, int codePoint) {
                    mirrorCodePoints.add(codePoint);
                }
            });

            InputConnection ic = view.onCreateInputConnection(new EditorInfo());
            assertNotNull(ic);

            // 1. Multi-char plain text bulk write must still invoke InputMirror
            mirrorWrites.clear();
            mirrorCodePoints.clear();
            assertTrue(ic.commitText("hello world", 1));
            assertEquals(1, mirrorWrites.size());
            assertEquals("hello world", mirrorWrites.get(0));
            assertTrue(mirrorCodePoints.isEmpty());

            // 2. Single-char commit goes through codePoint path without error
            mirrorWrites.clear();
            mirrorCodePoints.clear();
            assertTrue(ic.commitText("x", 1));
            assertEquals(1, mirrorCodePoints.size());
            assertEquals(Integer.valueOf('x'), mirrorCodePoints.get(0));

            // 3. Unpaired high surrogate + ASCII must emit U+FFFD and 'a' without throwing
            mirrorWrites.clear();
            mirrorCodePoints.clear();
            assertTrue(ic.commitText("\uD800a", 1));
            assertEquals(2, mirrorCodePoints.size());
            assertEquals(Integer.valueOf(TerminalEmulator.UNICODE_REPLACEMENT_CHAR), mirrorCodePoints.get(0));
            assertEquals(Integer.valueOf('a'), mirrorCodePoints.get(1));

            // 4. Unpaired low surrogate + ASCII must emit U+FFFD and 'z' without throwing
            mirrorWrites.clear();
            mirrorCodePoints.clear();
            assertTrue(ic.commitText("\uDC00z", 1));
            assertEquals(2, mirrorCodePoints.size());
            assertEquals(Integer.valueOf(TerminalEmulator.UNICODE_REPLACEMENT_CHAR), mirrorCodePoints.get(0));
            assertEquals(Integer.valueOf('z'), mirrorCodePoints.get(1));

            // 5. Pending dead-key accent must bypass bulk write
            mirrorWrites.clear();
            mirrorCodePoints.clear();
            view.mCombiningAccent = '^';
            assertTrue(ic.commitText("ab", 1));
            assertTrue("Dead-key commit must not use bulk raw write", mirrorWrites.isEmpty());
            assertFalse(mirrorCodePoints.isEmpty());
            view.mCombiningAccent = 0;

            // 6. Kitty REPORT_ALL_KEYS mode must bypass bulk write
            byte[] kittyOn = "\u001b[>8u".getBytes(StandardCharsets.UTF_8);
            session.appendDirectOutput(kittyOn, false, null);
            assertTrue((view.mEmulator.getKittyKeyboardFlags() & TerminalEmulator.KITTY_FLAG_REPORT_ALL_KEYS) != 0);
            mirrorWrites.clear();
            mirrorCodePoints.clear();
            assertTrue(ic.commitText("cd", 1));
            assertTrue("Kitty REPORT_ALL_KEYS commit must not use bulk raw write", mirrorWrites.isEmpty());
            assertEquals(2, mirrorCodePoints.size());
            assertEquals(Integer.valueOf('c'), mirrorCodePoints.get(0));
            assertEquals(Integer.valueOf('d'), mirrorCodePoints.get(1));
        });

        if (holder[0] != null) {
            holder[0].destroyNative();
        }
    }

    @Test
    public void testOnDevicePerformanceBenchmarks() {
        final int cols = 80;
        final int rows = 24;
        RecordingTerminalOutput output = new RecordingTerminalOutput();
        TerminalRenderer renderer = new TerminalRenderer(20, Typeface.MONOSPACE);
        int cellW = Math.max(1, (int) Math.ceil(renderer.mFontWidth));
        int cellH = Math.max(1, renderer.mFontLineSpacing);
        TerminalEmulator emu = new TerminalEmulator(output, cols, rows, cellW, cellH, 12000, new NoopSessionClient());
        Bitmap bmp = Bitmap.createBitmap(
            Math.max(1, (int) Math.ceil(cols * renderer.mFontWidth)),
            rows * cellH,
            Bitmap.Config.ARGB_8888
        );
        try {
            // 1. Scrollback search benchmark across 10,000 lines
            StringBuilder sb = new StringBuilder(720_000);
            for (int i = 0; i < 10_000; i++) {
                if (i % 500 == 100) {
                    sb.append("line ").append(i).append(" NEEDLE_EXACT token in scrollback\r\n");
                } else if (i % 500 == 200) {
                    sb.append("line ").append(i).append(" needle_fold token in scrollback\r\n");
                } else if (i % 500 == 300) {
                    sb.append("line ").append(i).append(" status ERR-12345 reported\r\n");
                } else {
                    sb.append("row ").append(i).append(" lorem ipsum dolor sit amet consectetur adipiscing elit\r\n");
                }
            }
            byte[] corpus = sb.toString().getBytes(StandardCharsets.UTF_8);
            long tFeedStart = System.nanoTime();
            emu.append(corpus, corpus.length);
            long feedMs = (System.nanoTime() - tFeedStart) / 1_000_000L;

            long tExact = System.nanoTime();
            int[] exactHits = emu.searchTranscript("NEEDLE_EXACT", true, false, 1000);
            long exactMs = (System.nanoTime() - tExact) / 1_000_000L;
            assertEquals(20 * 3, exactHits.length);

            long tFold = System.nanoTime();
            int[] foldHits = emu.searchTranscript("NEEDLE_FOLD", false, false, 1000);
            long foldMs = (System.nanoTime() - tFold) / 1_000_000L;
            assertEquals(20 * 3, foldHits.length);

            long tRegex = System.nanoTime();
            int[] regexHits = emu.searchTranscript("ERR-[0-9]+", true, true, 1000);
            long regexMs = (System.nanoTime() - tRegex) / 1_000_000L;
            assertEquals(20 * 3, regexHits.length);

            // 2. Sync-update + Canvas rendering benchmark across 100 24-row colored TUI frames
            byte[][] frames = new byte[100][];
            for (int f = 0; f < frames.length; f++) {
                StringBuilder frame = new StringBuilder(2048);
                frame.append("\u001b[?2026h\u001b[H");
                for (int r = 0; r < rows; r++) {
                    frame.append("\u001b[38;5;").append((f + r) % 216 + 16).append("m")
                         .append("Frame ").append(f).append(" Row ").append(r)
                         .append(" status=OK cpu=12% mem=34% delta=0.4ms\u001b[K");
                    if (r + 1 < rows) frame.append("\r\n");
                }
                frame.append("\u001b[0m\u001b[?2026l");
                frames[f] = frame.toString().getBytes(StandardCharsets.UTF_8);
            }

            Canvas canvas = new Canvas(bmp);
            // Warmup frame
            emu.append(frames[0], frames[0].length);
            renderer.render(emu, canvas, 0, -1, -1, -1, -1);

            long tRenderStart = System.nanoTime();
            for (int f = 0; f < frames.length; f++) {
                emu.append(frames[f], frames[f].length);
                renderer.render(emu, canvas, 0, -1, -1, -1, -1);
            }
            long renderTotalMs = (System.nanoTime() - tRenderStart) / 1_000_000L;
            double avgFrameMs = renderTotalMs / (double) frames.length;

            String summary = String.format(
                "feed10k=%dms exact10k=%dms fold10k=%dms regex10k=%dms render100=%dms avgFrame=%.2fms",
                feedMs, exactMs, foldMs, regexMs, renderTotalMs, avgFrameMs
            );
            Log.i(BENCH_TAG, summary);
            Bundle b = new Bundle();
            b.putString("benchmark", summary);
            InstrumentationRegistry.getInstrumentation().sendStatus(0, b);
        } finally {
            bmp.recycle();
            emu.destroy();
        }
    }
}
