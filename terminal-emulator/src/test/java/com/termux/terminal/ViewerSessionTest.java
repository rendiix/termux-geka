package com.termux.terminal;

import junit.framework.TestCase;

import java.nio.charset.StandardCharsets;

public class ViewerSessionTest extends TestCase {

    public void testViewerSession_headlessDirectOutputClearAndNoInput() {
        TerminalSession session = TerminalSession.createViewerSession(500, false, null);
        assertEquals(TerminalSession.SessionMode.VIEWER, session.getSessionMode());
        assertTrue(session.isViewerMode());
        assertFalse(session.isInputEnabled());
        assertEquals(-1, session.getPid());

        session.initializeEmulator(40, 10, 0, 0);
        assertTrue(session.isRunning());
        assertNotNull(session.getEmulator());
        assertFalse("Viewer cursor should be hidden by default", session.getEmulator().isCursorEnabled());

        // Plain LF should normalize cleanly without staircase
        assertTrue(session.appendDirectOutput("line1\nline2\n".getBytes(StandardCharsets.UTF_8), false, "bottom"));
        String transcript = session.getEmulator().getTranscriptText(true);
        assertEquals("line1\nline2", transcript.trim());

        // write() must be ignored on viewer/input=0 sessions
        session.write("ignored-stdin\r");
        assertEquals("line1\nline2", session.getEmulator().getTranscriptText(true).trim());

        // clear=true resets prior content and keeps cursor hidden
        assertTrue(session.appendDirectOutput("\u001b[32mok\u001b[0m\n".getBytes(StandardCharsets.UTF_8), true, "top"));
        assertEquals("ok", session.getEmulator().getTranscriptText(true).trim());
        assertFalse("Viewer cursor should remain hidden after clear", session.getEmulator().isCursorEnabled());
        assertEquals("top", session.consumePendingScrollMode());

        // Explicit title overrides emulator title
        session.setExplicitTitle("src/Main.kt");
        assertEquals("src/Main.kt", session.getTitle());

        session.destroyNative();
        assertFalse(session.isRunning());
    }

    public void testMediaSession_headlessLifecycleAndSourceUpdate() {
        TerminalSession session = TerminalSession.createMediaSession(200, "https://example.com/a.mp4", null);
        assertEquals(TerminalSession.SessionMode.MEDIA, session.getSessionMode());
        assertEquals(TerminalSession.SessionMode.MEDIA, TerminalSession.SessionMode.fromWireName("media"));
        assertTrue(session.isMediaMode());
        assertTrue(session.isHeadlessMode());
        assertFalse(session.isViewerMode());
        assertFalse(session.isInputEnabled());
        assertEquals("https://example.com/a.mp4", session.getMediaSource());
        assertTrue("Media session should report running even before initializeEmulator", session.isRunning());

        TerminalSession viewerBeforeInit = TerminalSession.createViewerSession(200, false, null);
        assertTrue("Viewer session should report running even before initializeEmulator", viewerBeforeInit.isRunning());
        viewerBeforeInit.finishIfRunning();
        assertFalse(viewerBeforeInit.isRunning());

        session.initializeEmulator(40, 10, 0, 0);
        assertTrue(session.isRunning());
        session.setMediaSource(" /sdcard/photo.png ");
        assertEquals("/sdcard/photo.png", session.getMediaSource());
        session.finishIfRunning();
        assertFalse(session.isRunning());
        session.destroyNative();
    }
}
