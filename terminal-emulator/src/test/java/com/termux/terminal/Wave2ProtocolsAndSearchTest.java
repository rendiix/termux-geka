package com.termux.terminal;

import android.view.KeyEvent;

public class Wave2ProtocolsAndSearchTest extends TerminalTestCase {

    public void testKittyKeyboardSpecialKeysAndCodePoints() {
        // Legacy mode (kittyFlags == 0) preserves traditional sequences
        assertEquals("\r", KeyHandler.getCode(KeyEvent.KEYCODE_ENTER, KeyHandler.KEYMOD_SHIFT, false, false, 0));
        assertEquals("\033[Z", KeyHandler.getCode(KeyEvent.KEYCODE_TAB, KeyHandler.KEYMOD_SHIFT, false, false, 0));
        assertEquals("\033", KeyHandler.getCode(KeyEvent.KEYCODE_ESCAPE, 0, false, false, 0));
        assertEquals("\u0008", KeyHandler.getCode(KeyEvent.KEYCODE_DEL, KeyHandler.KEYMOD_CTRL, false, false, 0));

        // Kitty disambiguate mode (CSI u)
        int d = TerminalEmulator.KITTY_FLAG_DISAMBIGUATE;
        assertEquals("\033[13;2u", KeyHandler.getCode(KeyEvent.KEYCODE_ENTER, KeyHandler.KEYMOD_SHIFT, false, false, d));
        assertEquals("\033[13;5u", KeyHandler.getCode(KeyEvent.KEYCODE_ENTER, KeyHandler.KEYMOD_CTRL, false, false, d));
        assertEquals("\033[9;5u", KeyHandler.getCode(KeyEvent.KEYCODE_TAB, KeyHandler.KEYMOD_CTRL, false, false, d));
        assertEquals("\033[27u", KeyHandler.getCode(KeyEvent.KEYCODE_ESCAPE, 0, false, false, d));
        assertEquals("\033[127;5u", KeyHandler.getCode(KeyEvent.KEYCODE_DEL, KeyHandler.KEYMOD_CTRL, false, false, d));

        // Code point disambiguation (Ctrl+I vs Tab, Ctrl+M vs Enter, Alt+x)
        assertNull(KeyHandler.getKittyCodePoint('i', true, false, false, 0));
        assertEquals("\033[105;5u", KeyHandler.getKittyCodePoint('i', true, false, false, d));
        assertEquals("\033[109;5u", KeyHandler.getKittyCodePoint('m', true, false, false, d));
        assertEquals("\033[120;3u", KeyHandler.getKittyCodePoint('x', false, true, false, d));
        assertEquals("\033[97;6u", KeyHandler.getKittyCodePoint('A', true, false, true, d));
    }

    public void testDecset1004FocusReportingAndDeduplication() {
        withTerminalSized(20, 5);
        assertFalse(mTerminal.isFocusReportingActive());

        // When disabled, sendFocusEvent does not emit anything
        mTerminal.sendFocusEvent(true);
        assertEquals("", mOutput.getOutputAndClear());

        // Enable DECSET 1004
        enterString("\033[?1004h");
        assertTrue(mTerminal.isFocusReportingActive());

        // Focused -> CSI I once (repeated true is deduplicated)
        mTerminal.sendFocusEvent(true);
        assertEquals("\033[I", mOutput.getOutputAndClear());
        mTerminal.sendFocusEvent(true);
        assertEquals("", mOutput.getOutputAndClear());

        // Unfocused -> CSI O once (repeated false is deduplicated)
        mTerminal.sendFocusEvent(false);
        assertEquals("\033[O", mOutput.getOutputAndClear());
        mTerminal.sendFocusEvent(false);
        assertEquals("", mOutput.getOutputAndClear());

        // Disable via DECRST 1004
        enterString("\033[?1004l");
        assertFalse(mTerminal.isFocusReportingActive());
        mTerminal.sendFocusEvent(true);
        assertEquals("", mOutput.getOutputAndClear());

        // Reset clears focus state
        enterString("\033[?1004h");
        assertTrue(mTerminal.isFocusReportingActive());
        mTerminal.reset();
        assertFalse(mTerminal.isFocusReportingActive());
    }

    public void testKittyKeyboardModeTrackingViaCsiU() {
        withTerminalSized(20, 5);
        assertEquals(0, mTerminal.getKittyKeyboardFlags());

        enterString("\033[>1u");
        assertEquals(1, mTerminal.getKittyKeyboardFlags() & 1);

        enterString("\033[=5u");
        assertEquals(5, mTerminal.getKittyKeyboardFlags() & 5);

        enterString("\033[<u");
        assertEquals(0, mTerminal.getKittyKeyboardFlags());
    }

    public void testSearchTranscriptPlainCaseSensitiveRegexAndScrollback() {
        withTerminalSized(40, 3);
        enterString("alpha line 1\r\n");
        enterString("BETA line 2\r\n");
        enterString("gamma alpha 3\r\n");
        enterString("delta final 4");

        // Plain case-insensitive search finds all "alpha" / "ALPHA" across scrollback + screen
        int[] plain = mTerminal.searchTranscript("ALPHA", false, false, 100);
        assertEquals(6, plain.length); // 2 matches * 3 ints (row, startCol, endColInclusive)

        // Case-sensitive search for uppercase "ALPHA" finds 0
        int[] caseSens = mTerminal.searchTranscript("ALPHA", true, false, 100);
        assertEquals(0, caseSens.length);

        // Regex search for "line \\d" finds 2 matches
        int[] regexMatches = mTerminal.searchTranscript("line \\d", false, true, 100);
        assertEquals(6, regexMatches.length);

        // Invalid regex returns empty without throwing
        int[] badRegex = mTerminal.searchTranscript("[unclosed(", false, true, 100);
        assertEquals(0, badRegex.length);

        // Empty / null query returns empty
        assertEquals(0, mTerminal.searchTranscript("", false, false, 100).length);
        assertEquals(0, mTerminal.searchTranscript(null, false, false, 100).length);
    }

    public void testWave3ShellIntegrationOsc7Osc94Osc133AndBoldAsBright() {
        withTerminalSized(30, 3);
        // OSC 7 CWD
        enterString("\033]7;file://localhost/tmp/my%20work\007");
        assertEquals("/tmp/my work", mTerminal.getOsc7Cwd());

        // OSC 9;4 Progress Bar
        enterString("\033]9;4;1;72\007");
        assertEquals(1, mTerminal.getProgressState());
        assertEquals(72, mTerminal.getProgressValue());
        enterString("\033]9;4;0\033\\");
        assertEquals(0, mTerminal.getProgressState());

        // OSC 133 Prompt Markers + jumpToPrompt
        enterString("\033]133;A\007$ p1\r\n1\r\n2\r\n3\r\n\033]133;A\007$ p2\r\n4\r\n5\r\n\033]133;A\007$ p3");
        int up1 = mTerminal.jumpToPrompt(0, -1);
        assertTrue("Expected negative topRow from jumpToPrompt(-1), got " + up1, up1 < 0);
        assertEquals(Integer.MIN_VALUE, mTerminal.jumpToPrompt(-9999, -1));

        // setBoldAsBright toggles bright foreground promotion
        enterString("\033[2J\033[H\033[1;31mB\033[0m");
        int brightFg = mTerminal.fillSnapshot().asIntBuffer().get(16 + 2);
        mTerminal.setBoldAsBright(false);
        int normalFg = mTerminal.fillSnapshot().asIntBuffer().get(16 + 2);
        assertEquals(mTerminal.mColors.mCurrentColors[9], brightFg);
        assertEquals(mTerminal.mColors.mCurrentColors[1], normalFg);
    }

    public void testXtVersionAndLastCommandOutputOverJni() {
        withTerminalSized(40, 6);
        assertEnteringStringGivesResponse("\033[>q", "\033P>|termux-geka 0.1.0\033\\");

        enterString("\033]133;A\007$ echo hi\r\n\033]133;C\007line one\r\nline two\r\n\033]133;D;0\007\033]133;A\007$ ");
        assertEquals("line one\nline two", mTerminal.getLastCommandOutput());
    }
}
