package com.termux.terminal;

import java.nio.ByteBuffer;

public class TerminalPerformanceTest extends TerminalTestCase {

    public void testHighThroughputSnapshotGeneration() {
        withTerminalSized(80, 24);
        StringBuilder chunk = new StringBuilder();
        for (int i = 0; i < 100; i++) {
            chunk.append("line ").append(i).append(" hello rust terminal\r\n");
        }
        byte[] bytes = chunk.toString().getBytes();
        mTerminal.append(bytes, bytes.length);

        ByteBuffer snap = mTerminal.fillSnapshot();
        assertNotNull(snap);
        assertTrue(snap.remaining() >= TerminalEmulator.SNAPSHOT_HEADER_BYTES + 80 * 24 * TerminalEmulator.SNAPSHOT_CELL_BYTES);
    }

    public void testTerminalSessionForegroundStateToggle() {
        TerminalSession session = new TerminalSession("/bin/sh", "/", new String[]{}, new String[]{}, null, null);
        assertTrue(session.isForeground());

        session.setForeground(false);
        assertFalse(session.isForeground());

        session.setForeground(false);
        assertFalse(session.isForeground());

        session.setForeground(true);
        assertTrue(session.isForeground());
    }

    public void testVersionedSnapshotSkipsUnchangedAndDetectsAllMutations() {
        withTerminalSized(40, 5);
        long[] ver = new long[1];

        int rc1 = mTerminal.fillSnapshotIfChanged(0L, ver);
        assertTrue(rc1 >= TerminalEmulator.SNAPSHOT_HEADER_BYTES);
        long v1 = ver[0];
        assertTrue(v1 != 0L);

        // Repeat call with matching version skips snapshot work
        assertEquals(TerminalEmulator.SNAPSHOT_UNCHANGED, mTerminal.fillSnapshotIfChanged(v1, ver));

        // Appending text updates version
        byte[] msg = "hello\u0301 world\r\n".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        mTerminal.append(msg, msg.length);
        int rc2 = mTerminal.fillSnapshotIfChanged(v1, ver);
        assertTrue(rc2 >= TerminalEmulator.SNAPSHOT_HEADER_BYTES);
        long v2 = ver[0];
        assertTrue(v2 != v1);
        assertEquals(TerminalEmulator.SNAPSHOT_UNCHANGED, mTerminal.fillSnapshotIfChanged(v2, ver));

        // Cursor blink state toggle updates Java visibility without invalidating native snapshot
        mTerminal.setCursorBlinkingEnabled(true);
        mTerminal.setCursorBlinkState(false);
        assertFalse(mTerminal.shouldCursorBeVisible());
        assertEquals(TerminalEmulator.SNAPSHOT_UNCHANGED, mTerminal.fillSnapshotIfChanged(v2, ver));
        mTerminal.setCursorBlinkState(true);
        assertTrue(mTerminal.shouldCursorBeVisible());
        assertEquals(TerminalEmulator.SNAPSHOT_UNCHANGED, mTerminal.fillSnapshotIfChanged(v2, ver));
        long v3 = v2;

        // Resize updates version
        mTerminal.resize(50, 6, 10, 20);
        int rc4 = mTerminal.fillSnapshotIfChanged(v3, ver);
        assertTrue(rc4 >= TerminalEmulator.SNAPSHOT_HEADER_BYTES);
        long v4 = ver[0];
        assertTrue(v4 != v3);
        assertEquals(TerminalEmulator.SNAPSHOT_UNCHANGED, mTerminal.fillSnapshotIfChanged(v4, ver));

        // Scrollback + scrollDisplay + setTopRow + reset update version
        byte[] scrollLines = "a\r\nb\r\nc\r\nd\r\ne\r\nf\r\ng\r\nh\r\n".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        mTerminal.append(scrollLines, scrollLines.length);
        int rc5 = mTerminal.fillSnapshotIfChanged(v4, ver);
        assertTrue(rc5 >= TerminalEmulator.SNAPSHOT_HEADER_BYTES);
        long v5 = ver[0];
        assertTrue(v5 != v4);

        mTerminal.scrollDisplay(1);
        int rc6 = mTerminal.fillSnapshotIfChanged(v5, ver);
        assertTrue(rc6 >= TerminalEmulator.SNAPSHOT_HEADER_BYTES);
        long v6 = ver[0];
        assertTrue(v6 != v5);

        mTerminal.setTopRow(0);
        int rc7 = mTerminal.fillSnapshotIfChanged(v6, ver);
        assertTrue(rc7 >= TerminalEmulator.SNAPSHOT_HEADER_BYTES);
        long v7 = ver[0];
        assertTrue(v7 != v6);

        mTerminal.reset();
        int rc8 = mTerminal.fillSnapshotIfChanged(v7, ver);
        assertTrue(rc8 >= TerminalEmulator.SNAPSHOT_HEADER_BYTES);
        assertTrue(ver[0] != v7);
        assertEquals(TerminalEmulator.SNAPSHOT_UNCHANGED, mTerminal.fillSnapshotIfChanged(ver[0], ver));
    }

    public void testResetClearsNativeTitleAndFillSnapshotFlushesExpiredSyncUpdate() throws Exception {
        withTerminalSized(40, 4);
        byte[] setTitle = "\u001b]0;BeforeReset\u0007".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        mTerminal.append(setTitle, setTitle.length);
        assertEquals("BeforeReset", mTerminal.getTitle());

        mTerminal.reset();
        assertNull(mTerminal.getTitle());

        byte[] syncOnly = "\u001b[?2026hSyncExpiredJni".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        mTerminal.append(syncOnly, syncOnly.length);
        assertEquals("", mTerminal.getScreenLineText(0));

        Thread.sleep(280);
        ByteBuffer snap = mTerminal.fillSnapshot();
        assertNotNull(snap);
        assertEquals("SyncExpiredJni", mTerminal.getScreenLineText(0));
    }

    public void testPrefixBeforeBsuUpdatesVersionedSnapshotAndCsi2JPreservesCommandOutput() {
        withTerminalSized(40, 5);
        long[] ver = new long[1];
        assertTrue(mTerminal.fillSnapshotIfChanged(0L, ver) >= TerminalEmulator.SNAPSHOT_HEADER_BYTES);
        long v0 = ver[0];

        // Prefix before unclosed BSU must bump snapshot version so JNI fillSnapshotIfChanged redraws it
        byte[] prefixThenBsu = "ShownNow\u001b[?2026hHiddenUntilEsu".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        mTerminal.append(prefixThenBsu, prefixThenBsu.length);
        int rc = mTerminal.fillSnapshotIfChanged(v0, ver);
        assertTrue("Expected snapshot update for prefix before BSU", rc >= TerminalEmulator.SNAPSHOT_HEADER_BYTES);
        assertTrue(ver[0] != v0);
        assertEquals("ShownNow", mTerminal.getScreenLineText(0));

        // Finish sync update, then record an OSC 133 command block and run CSI 2 J (clear screen)
        byte[] finishAndCmd = "\u001b[?2026l\r\n\u001b]133;A\u0007$ cmd\r\n\u001b]133;C\u0007output-line\r\n\u001b]133;D;0\u0007\u001b]133;A\u0007$ "
            .getBytes(java.nio.charset.StandardCharsets.UTF_8);
        mTerminal.append(finishAndCmd, finishAndCmd.length);
        mTerminal.clearScrollCounter();

        byte[] clearAll = "\u001b[2J\u001b[H".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        mTerminal.append(clearAll, clearAll.length);
        assertTrue("CSI 2 J on primary screen must advance scroll counter", mTerminal.getScrollCounter() > 0);
        assertEquals("output-line", mTerminal.getLastCommandOutput());
    }

    public void testWriteCodePointRejectsNegativeAndSurrogates() {
        TerminalSession session = TerminalSession.createViewerSession(100, false, null);
        try {
            session.writeCodePoint(false, -1);
            fail("Expected IllegalArgumentException for negative code point");
        } catch (IllegalArgumentException expected) {
            // expected
        }
        try {
            session.writeCodePoint(false, 0xDC00);
            fail("Expected IllegalArgumentException for low surrogate code point");
        } catch (IllegalArgumentException expected) {
            // expected
        }
    }

    public void testClearInsideRunningCommandPreservesOutputAndAltScreenReturnsNull() {
        withTerminalSized(40, 5);
        byte[] seq = ("\u001b]133;A\u0007$ clear && echo after-clear\r\n"
            + "\u001b]133;C\u0007\u001b[H\u001b[2J\u001b[3Jafter-clear\r\n"
            + "\u001b]133;D;0\u0007\u001b]133;A\u0007$ ").getBytes(java.nio.charset.StandardCharsets.UTF_8);
        mTerminal.append(seq, seq.length);
        assertEquals("after-clear", mTerminal.getLastCommandOutput());

        byte[] enterAlt = "\u001b[?1049hALT_TEXT".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        mTerminal.append(enterAlt, enterAlt.length);
        assertNull("Alt screen must not expose unrelated cells as last command output", mTerminal.getLastCommandOutput());

        byte[] leaveAlt = "\u001b[?1049l".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        mTerminal.append(leaveAlt, leaveAlt.length);
        assertEquals("after-clear", mTerminal.getLastCommandOutput());
    }
}
