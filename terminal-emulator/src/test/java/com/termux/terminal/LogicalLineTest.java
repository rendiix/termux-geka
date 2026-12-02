package com.termux.terminal;

public class LogicalLineTest extends TerminalTestCase {

    public void testWrappedUrlAcrossThreeLines() {
        String url = "https://auth.example.com/oauth2/authorize?client_id=123456&state=abcdef";
        withTerminalSized(25, 6).enterString("Open: " + url + ".");

        assertEquals(url, mTerminal.getHyperlinkAt(8, 0));
        assertEquals(url, mTerminal.getHyperlinkAt(5, 1));
        assertEquals(url, mTerminal.getHyperlinkAt(5, 2));
        assertNull(mTerminal.getHyperlinkAt(1, 0));
    }

    public void testWideCharOffsetMappingInLogicalLine() {
        withTerminalSized(30, 4).enterString("日本語 https://example.com/ok");
        assertNull(mTerminal.getHyperlinkAt(2, 0));
        assertNull(mTerminal.getHyperlinkAt(6, 0));
        assertEquals("https://example.com/ok", mTerminal.getHyperlinkAt(7, 0));
        assertEquals("https://example.com/ok", mTerminal.getHyperlinkAt(28, 0));
    }

    public void testTuiPaneBoundaryStopsUrlAndSelectionLeak() {
        withTerminalSized(40, 4).enterString("pane1 text │ https://example.com/ok");
        TerminalEmulator.LinkTarget url = mTerminal.detectLinkOrPathAt(18, 0);
        assertNotNull(url);
        assertEquals("https://example.com/ok", url.target);

        int[] selLeft = mTerminal.expandSelection(7, 0, 1);
        assertEquals("pane1 text", mTerminal.getSelectedText(selLeft[0], selLeft[1], selLeft[2], selLeft[3]));
    }
}
