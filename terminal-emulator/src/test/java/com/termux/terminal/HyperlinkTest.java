package com.termux.terminal;

public class HyperlinkTest extends TerminalTestCase {

    public void testOsc8PerCellStorageAndClose() {
        withTerminalSized(20, 4).enterString("pre \033]8;;https://example.com\033\\klik\033]8;;\033\\ post");

        assertNull(mTerminal.getHyperlinkAt(0, 0));
        assertNull(mTerminal.getHyperlinkAt(3, 0));
        assertEquals("https://example.com", mTerminal.getHyperlinkAt(4, 0));
        assertEquals("https://example.com", mTerminal.getHyperlinkAt(7, 0));
        assertNull(mTerminal.getHyperlinkAt(8, 0));
        assertNull(mTerminal.getHyperlinkAt(10, 0));
    }

    public void testOsc8WithSemicolonInUrlAndParams() {
        String url = "https://example.com/path?a=1;b=2;c=3";
        withTerminalSized(20, 4).enterString("\033]8;id=link1;" + url + "\007ABC\033]8;;\007");

        assertEquals(url, mTerminal.getHyperlinkAt(0, 0));
        assertEquals(url, mTerminal.getHyperlinkAt(2, 0));
        assertNull(mTerminal.getHyperlinkAt(3, 0));
    }

    public void testOsc8WideCharactersAndEraseInLine() {
        withTerminalSized(20, 4).enterString("\033]8;;https://wide.test\033\\日本A\033]8;;\033\\");
        // '日' occupies cols 0..1, '本' occupies cols 2..3, 'A' at col 4
        assertEquals("https://wide.test", mTerminal.getHyperlinkAt(0, 0));
        assertEquals("https://wide.test", mTerminal.getHyperlinkAt(1, 0));
        assertEquals("https://wide.test", mTerminal.getHyperlinkAt(2, 0));
        assertEquals("https://wide.test", mTerminal.getHyperlinkAt(3, 0));
        assertEquals("https://wide.test", mTerminal.getHyperlinkAt(4, 0));

        // Move to col 2 and erase to end of line (CSI K) -> clears cols 2..end
        enterString("\033[1;3H\033[K");
        assertEquals("https://wide.test", mTerminal.getHyperlinkAt(0, 0));
        assertEquals("https://wide.test", mTerminal.getHyperlinkAt(1, 0));
        assertNull(mTerminal.getHyperlinkAt(2, 0));
        assertNull(mTerminal.getHyperlinkAt(4, 0));
    }

    public void testOsc8InsertShiftsLinkIds() {
        withTerminalSized(20, 4).enterString("\033]8;;https://shift.test\033\\XY\033]8;;\033\\");
        assertEquals("https://shift.test", mTerminal.getHyperlinkAt(0, 0));
        assertEquals("https://shift.test", mTerminal.getHyperlinkAt(1, 0));

        // Move to col 0, enable insert mode (CSI 4 h), emit plain 'Z'
        enterString("\033[1;1H\033[4hZ\033[4l");
        assertNull(mTerminal.getHyperlinkAt(0, 0));
        assertEquals("https://shift.test", mTerminal.getHyperlinkAt(1, 0));
        assertEquals("https://shift.test", mTerminal.getHyperlinkAt(2, 0));
    }
}
