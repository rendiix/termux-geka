package com.termux.terminal;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.nio.charset.StandardCharsets;

/**
 * <pre>
 * "CSI ? Pm h", DEC Private Mode Set (DECSET)
 * </pre>
 * <p/>
 * and
 * <p/>
 * <pre>
 * "CSI ? Pm l", DEC Private Mode Reset (DECRST)
 * </pre>
 * <p/>
 * controls various aspects of the terminal
 */
public class DecSetTest extends TerminalTestCase {

	/** DECSET 25, DECTCEM, controls visibility of the cursor. */
	public void testEnableDisableCursor() {
		withTerminalSized(3, 3);
		assertTrue("Initially the cursor should be enabled", mTerminal.isCursorEnabled());
		enterString("\033[?25l"); // Disable Cursor (DECTCEM).
		assertFalse(mTerminal.isCursorEnabled());
		enterString("\033[?25h"); // Enable Cursor (DECTCEM).
		assertTrue(mTerminal.isCursorEnabled());

		enterString("\033[?25l"); // Disable Cursor (DECTCEM), again.
		assertFalse(mTerminal.isCursorEnabled());
		mTerminal.reset();
		assertTrue("Resetting the terminal should enable the cursor", mTerminal.isCursorEnabled());

		enterString("\033[?25l");
		assertFalse(mTerminal.isCursorEnabled());
		enterString("\033c"); // RIS resetting should enabled cursor.
		assertTrue(mTerminal.isCursorEnabled());
	}

	/** DECSET 2004, controls bracketed paste mode. */
	public void testBracketedPasteMode() {
		withTerminalSized(3, 3);

		mTerminal.paste("a");
		assertEquals("Pasting 'a' should output 'a' when bracketed paste mode is disabled", "a", mOutput.getOutputAndClear());

		enterString("\033[?2004h"); // Enable bracketed paste mode.
		mTerminal.paste("a");
		assertEquals("Pasting when in bracketed paste mode should be bracketed", "\033[200~a\033[201~", mOutput.getOutputAndClear());

		enterString("\033[?2004l"); // Disable bracketed paste mode.
		mTerminal.paste("a");
		assertEquals("Pasting 'a' should output 'a' when bracketed paste mode is disabled", "a", mOutput.getOutputAndClear());

		enterString("\033[?2004h"); // Enable bracketed paste mode, again.
		mTerminal.paste("a");
		assertEquals("Pasting when in bracketed paste mode again should be bracketed", "\033[200~a\033[201~", mOutput.getOutputAndClear());

		mTerminal.paste("\033ab\033cd\033");
		assertEquals("Pasting an escape character should not input it", "\033[200~abcd\033[201~", mOutput.getOutputAndClear());
		mTerminal.paste("\u0081ab\u0081cd\u009F");
		assertEquals("Pasting C1 control codes should not input it", "\033[200~abcd\033[201~", mOutput.getOutputAndClear());

		mTerminal.reset();
		mTerminal.paste("a");
		assertEquals("Terminal reset() should disable bracketed paste mode", "a", mOutput.getOutputAndClear());
	}

	/** DECSET 7, DECAWM, controls wraparound mode. */
	public void testWrapAroundMode() {
		// Default with wraparound:
		withTerminalSized(3, 3).enterString("abcd").assertLinesAre("abc", "d  ", "   ");
		// With wraparound disabled:
		withTerminalSized(3, 3).enterString("\033[?7labcd").assertLinesAre("abd", "   ", "   ");
		enterString("efg").assertLinesAre("abg", "   ", "   ");
		// Re-enabling wraparound:
		enterString("\033[?7h\r\nhij").assertLinesAre("abg", "hij", "   ");
	}

	private boolean isSyncActiveFromSnapshot() {
		return (mTerminal.fillSnapshot().asIntBuffer().get(15) & 1) != 0;
	}

	/** DECSET 2026, synchronized output mode. */
	public void testSynchronizedOutputMode2026() {
		withTerminalSized(10, 4);
		assertFalse(isSyncActiveFromSnapshot());

		enterString("\033[?2026h");
		assertTrue(isSyncActiveFromSnapshot());

		enterString("\033[?2026l");
		assertFalse(isSyncActiveFromSnapshot());

		enterString("\033[?2026h");
		assertTrue(isSyncActiveFromSnapshot());
		mTerminal.reset();
		assertFalse(isSyncActiveFromSnapshot());
	}

	/** DECSET 25 notifications are coalesced per append() batch and deduplicated when unchanged. */
	public void testCursorVisibilityNotificationCoalescedWithinAppend() {
		final int[] changeCount = {0};
		final boolean[] lastState = {true};
		TerminalSessionClient spyClient = new TerminalSessionClient() {
			@Override public void onTextChanged(@NonNull TerminalSession changedSession) {}
			@Override public void onTitleChanged(@NonNull TerminalSession changedSession) {}
			@Override public void onSessionFinished(@NonNull TerminalSession finishedSession) {}
			@Override public void onCopyTextToClipboard(@NonNull TerminalSession session, String text) {}
			@Override public void onPasteTextFromClipboard(@Nullable TerminalSession session) {}
			@Override public void onBell(@NonNull TerminalSession session) {}
			@Override public void onColorsChanged(@NonNull TerminalSession session) {}
			@Override public void onTerminalCursorStateChange(boolean state) {
				changeCount[0]++;
				lastState[0] = state;
			}
			@Override public void setTerminalShellPid(@NonNull TerminalSession session, int pid) {}
			@Override public Integer getTerminalCursorStyle() { return null; }
			@Override public void logError(String tag, String message) {}
			@Override public void logWarn(String tag, String message) {}
			@Override public void logInfo(String tag, String message) {}
			@Override public void logDebug(String tag, String message) {}
			@Override public void logVerbose(String tag, String message) {}
			@Override public void logStackTraceWithMessage(String tag, String message, Exception e) {}
			@Override public void logStackTrace(String tag, Exception e) {}
		};

		mTerminal = new TerminalEmulator(mOutput, 20, 4, INITIAL_CELL_WIDTH_PIXELS, INITIAL_CELL_HEIGHT_PIXELS, 8, spyClient);

		byte[] frame = "\033[?25lhello\033[?25h".getBytes(StandardCharsets.UTF_8);
		mTerminal.append(frame, frame.length);
		assertEquals(0, changeCount[0]);
		assertTrue(mTerminal.isCursorEnabled());

		byte[] hide = "\033[?25l".getBytes(StandardCharsets.UTF_8);
		mTerminal.append(hide, hide.length);
		assertEquals(1, changeCount[0]);
		assertFalse(lastState[0]);
		assertFalse(mTerminal.isCursorEnabled());

		// Duplicate hide must not notify again
		mTerminal.append(hide, hide.length);
		assertEquals(1, changeCount[0]);

		byte[] show = "\033[?25h".getBytes(StandardCharsets.UTF_8);
		mTerminal.append(show, show.length);
		assertEquals(2, changeCount[0]);
		assertTrue(lastState[0]);
		assertTrue(mTerminal.isCursorEnabled());
	}

}
