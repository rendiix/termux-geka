package com.termux.terminal;

import org.junit.Assert;

public class CursorAndScreenTest extends TerminalTestCase {

	public void testDeleteLinesKeepsStyles() {
		int cols = 5, rows = 5;
		withTerminalSized(cols, rows);
		for (int row = 0; row < 5; row++) {
			for (int col = 0; col < 5; col++) {
				// Foreground color to col, background to row:
				enterString("\033[38;5;" + col + "m");
				enterString("\033[48;5;" + row + "m");
				enterString(Character.toString((char) ('A' + col + row * 5)));
			}
		}
		assertLinesAre("ABCDE", "FGHIJ", "KLMNO", "PQRST", "UVWXY");
		for (int row = 0; row < 5; row++) {
			for (int col = 0; col < 5; col++) {
				long s = getStyleAt(row, col);
				Assert.assertEquals(col, TextStyle.decodeForeColor(s));
				Assert.assertEquals(row, TextStyle.decodeBackColor(s));
			}
		}
		// "${CSI}H" - place cursor at 1,1, then "${CSI}2M" to delete two lines.
		enterString("\033[H\033[2M");
		assertLinesAre("KLMNO", "PQRST", "UVWXY", "     ", "     ");
		for (int row = 0; row < 3; row++) {
			for (int col = 0; col < 5; col++) {
				long s = getStyleAt(row, col);
				Assert.assertEquals(col, TextStyle.decodeForeColor(s));
				Assert.assertEquals(row + 2, TextStyle.decodeBackColor(s));
			}
		}
		// Set default fg and background for the new blank lines:
		enterString("\033[38;5;98m");
		enterString("\033[48;5;99m");
		// "${CSI}B" to go down one line, then "${CSI}2L" to insert two lines:
		enterString("\033[B\033[2L");
		assertLinesAre("KLMNO", "     ", "     ", "PQRST", "UVWXY");
		for (int row = 0; row < 5; row++) {
			for (int col = 0; col < 5; col++) {
				int wantedForeground = (row == 1 || row == 2) ? TextStyle.COLOR_INDEX_FOREGROUND : col;
				int wantedBackground = (row == 1 || row == 2) ? 99 : (row == 0 ? 2 : row);
				long s = getStyleAt(row, col);
				Assert.assertEquals(wantedForeground, TextStyle.decodeForeColor(s));
				Assert.assertEquals(wantedBackground, TextStyle.decodeBackColor(s));
			}
		}
	}

	public void testDeleteCharacters() {
		withTerminalSized(5, 2).enterString("枝ce").assertLinesAre("枝ce ", "     ");
		withTerminalSized(5, 2).enterString("a枝ce").assertLinesAre("a枝ce", "     ");
		withTerminalSized(5, 2).enterString("nice").enterString("\033[G\033[P").assertLinesAre("ice  ", "     ");
		withTerminalSized(5, 2).enterString("nice").enterString("\033[G\033[2P").assertLinesAre("ce   ", "     ");
		withTerminalSized(5, 2).enterString("nice").enterString("\033[2G\033[2P").assertLinesAre("ne   ", "     ");
		// "${CSI}${n}P, the delete characters (DCH) sequence should cap characters to delete.
		withTerminalSized(5, 2).enterString("nice").enterString("\033[G\033[99P").assertLinesAre("     ", "     ");
		// With combining char U+0302.
		withTerminalSized(5, 2).enterString("n\u0302ice").enterString("\033[G\033[2P").assertLinesAre("ce   ", "     ");
		withTerminalSized(5, 2).enterString("n\u0302ice").enterString("\033[G\033[P").assertLinesAre("ice  ", "     ");
		withTerminalSized(5, 2).enterString("n\u0302ice").enterString("\033[2G\033[2P").assertLinesAre("n\u0302e   ", "     ");
		// With wide 枝 char, checking that putting char at part replaces other with whitespace:
		withTerminalSized(5, 2).enterString("枝ce").enterString("\033[Ga").assertLinesAre("a ce ", "     ");
		withTerminalSized(5, 2).enterString("枝ce").enterString("\033[2Ga").assertLinesAre(" ace ", "     ");
		// With wide 枝 char, deleting from first part clears/shifts cleanly:
		withTerminalSized(5, 2).enterString("枝ce").enterString("\033[G\033[P").assertLinesAre(" ce  ", "     ");
		withTerminalSized(5, 2).enterString("枝ce").enterString("\033[G\033[2P").assertLinesAre("ce   ", "     ");
		withTerminalSized(5, 2).enterString("a枝ce").enterString("\033[G\033[P").assertLinesAre("枝ce ", "     ");
	}

	public void testInsertMode() {
		// "${CSI}4h" enables insert mode.
		withTerminalSized(5, 2).enterString("nice").enterString("\033[G\033[4hA").assertLinesAre("Anice", "     ");
		withTerminalSized(5, 2).enterString("nice").enterString("\033[2G\033[4hA").assertLinesAre("nAice", "     ");
		withTerminalSized(5, 2).enterString("nice").enterString("\033[G\033[4hABC").assertLinesAre("ABCni", "     ");
		// With combining char U+0302.
		withTerminalSized(5, 2).enterString("n\u0302ice").enterString("\033[G\033[4hA").assertLinesAre("An\u0302ice", "     ");
		withTerminalSized(5, 2).enterString("n\u0302ice").enterString("\033[G\033[4hAB").assertLinesAre("ABn\u0302ic", "     ");
		withTerminalSized(5, 2).enterString("n\u0302ic\u0302e").enterString("\033[2G\033[4hA").assertLinesAre("n\u0302Aic\u0302e", "     ");
		// ... but without insert mode, combining char should be overwritten:
		withTerminalSized(5, 2).enterString("n\u0302ice").enterString("\033[GA").assertLinesAre("Aice ", "     ");
		// ... also with two combining:
		withTerminalSized(5, 2).enterString("n\u0302\u0302i\u0302ce").enterString("\033[GA").assertLinesAre("Ai\u0302ce ", "     ");
		// ... and in last column:
		withTerminalSized(5, 2).enterString("n\u0302\u0302ice!\u0302").enterString("\033[5GA").assertLinesAre("n\u0302\u0302iceA", "     ");
		withTerminalSized(5, 2).enterString("nic\u0302e!\u0302").enterString("\033[4G枝").assertLinesAre("nic\u0302枝", "     ");
		withTerminalSized(5, 2).enterString("nic枝\u0302").enterString("\033[3GA").assertLinesAre("niA枝\u0302", "     ");
		withTerminalSized(5, 2).enterString("nic枝\u0302").enterString("\033[3GA").assertLinesAre("niA枝\u0302", "     ");
		// With wide 枝 char.
		withTerminalSized(5, 2).enterString("nice").enterString("\033[G\033[4h枝").assertLinesAre("枝nic", "     ");
		withTerminalSized(5, 2).enterString("nice").enterString("\033[2G\033[4h枝").assertLinesAre("n枝ic", "     ");
		withTerminalSized(5, 2).enterString("n枝ce").enterString("\033[G\033[4ha").assertLinesAre("an枝c", "     ");
	}

	/** HPA—Horizontal Position Absolute (http://www.vt100.net/docs/vt510-rm/HPA) */
	public void testCursorHorizontalPositionAbsolute() {
		withTerminalSized(4, 4).enterString("ABC\033[`").assertCursorAt(0, 0);
		enterString("\033[1`").assertCursorAt(0, 0).enterString("\033[2`").assertCursorAt(0, 1);
		enterString("\r\n\033[3`").assertCursorAt(1, 2).enterString("\033[22`").assertCursorAt(1, 3);
	}

	public void testCursorForward() {
		// "${CSI}${N:=1}C" moves cursor forward N columns:
		withTerminalSized(6, 2).enterString("A\033[CB\033[2CC").assertLinesAre("A B  C", "      ");
		// If an attempt is made to move the cursor to the right of the right margin, the cursor stops at the right margin:
		withTerminalSized(6, 2).enterString("A\033[44CB").assertLinesAre("A    B", "      ");
	}

	public void testCursorBack() {
		// "${CSI}${N:=1}D" moves cursor back N columns:
		withTerminalSized(3, 2).enterString("A\033[DB").assertLinesAre("B  ", "   ");
		withTerminalSized(3, 2).enterString("AB\033[2DC").assertLinesAre("CB ", "   ");
		// If an attempt is made to move the cursor to the left of the left margin, the cursor stops at the left margin:
		withTerminalSized(3, 2).enterString("AB\033[44DC").assertLinesAre("CB ", "   ");
	}

	public void testCursorUp() {
		// "${CSI}${N:=1}A" moves cursor up N rows:
		withTerminalSized(3, 3).enterString("ABCDEFG\033[AH").assertLinesAre("ABC", "DHF", "G  ");
		withTerminalSized(3, 3).enterString("ABCDEFG\033[2AH").assertLinesAre("AHC", "DEF", "G  ");
		// If an attempt is made to move the cursor above the top margin, the cursor stops at the top margin:
		withTerminalSized(3, 3).enterString("ABCDEFG\033[44AH").assertLinesAre("AHC", "DEF", "G  ");
	}

	public void testCursorDown() {
		// "${CSI}${N:=1}B" moves cursor down N rows:
		withTerminalSized(3, 3).enterString("AB\033[BC").assertLinesAre("AB ", "  C", "   ");
		withTerminalSized(3, 3).enterString("AB\033[2BC").assertLinesAre("AB ", "   ", "  C");
		// If an attempt is made to move the cursor below the bottom margin, the cursor stops at the bottom margin:
		withTerminalSized(3, 3).enterString("AB\033[44BC").assertLinesAre("AB ", "   ", "  C");
	}

	public void testReportCursorPosition() {
		withTerminalSized(10, 10);
		for (int i = 0; i < 10; i++) {
			for (int j = 0; j < 10; j++) {
				enterString("\033[" + (i + 1) + ";" + (j + 1) + "H"); // CUP cursor position.
				assertCursorAt(i, j);
				// Device Status Report (DSR):
				assertEnteringStringGivesResponse("\033[6n", "\033[" + (i + 1) + ";" + (j + 1) + "R");
			}
		}
	}

	/**
	 * See comments on horizontal tab handling in TerminalEmulator.java.
	 * <p/>
	 * We do not want to color already written cells when tabbing over them.
	 */
	public void DISABLED_testHorizontalTabColorsBackground() {
		withTerminalSized(10, 3).enterString("\033[48;5;15m").enterString("\t");
		assertCursorAt(0, 8);
		for (int i = 0; i < 10; i++) {
			int expectedColor = i < 8 ? 15 : TextStyle.COLOR_INDEX_BACKGROUND;
			assertEquals(expectedColor, TextStyle.decodeBackColor(getStyleAt(0, i)));
		}
	}

	public void testBackspaceAcrossWrappedLines() {
		// Backspace should not go to previous line if not auto-wrapped:
		withTerminalSized(3, 3).enterString("hi\r\n\b\byou").assertLinesAre("hi ", "you", "   ");
		// Initial backspace should do nothing:
		withTerminalSized(3, 3).enterString("\b\b\b\bhi").assertLinesAre("hi ", "   ", "   ");
	}

	public void testCursorSaveRestoreLocation() {
		// DEC save/restore
		withTerminalSized(4, 2).enterString("t\0337est\r\nme\0338ry ").assertLinesAre("try ", "me  ");
		// ANSI.SYS save/restore
		withTerminalSized(4, 2).enterString("t\033[sest\r\nme\033[ury ").assertLinesAre("try ", "me  ");
		// Alternate screen enter/exit
		withTerminalSized(4, 2).enterString("t\033[?1049h\033[Hest\r\nme").assertLinesAre("est ", "me  ").enterString("\033[?1049lry").assertLinesAre("try ", "    ");
	}

	public void testCursorSaveRestoreTextStyle() {
		long s;

		// DEC save/restore
		withTerminalSized(4, 2).enterString("\033[31;42;4m..\0337\033[36;47;24m\0338..");
		s = getStyleAt(0, 3);
		Assert.assertEquals(1, TextStyle.decodeForeColor(s));
		Assert.assertEquals(2, TextStyle.decodeBackColor(s));
		Assert.assertEquals(TextStyle.CHARACTER_ATTRIBUTE_UNDERLINE, TextStyle.decodeEffect(s));

		// ANSI.SYS save/restore
		withTerminalSized(4, 2).enterString("\033[31;42;4m..\033[s\033[36;47;24m\033[u..");
		s = getStyleAt(0, 3);
		Assert.assertEquals(1, TextStyle.decodeForeColor(s));
		Assert.assertEquals(2, TextStyle.decodeBackColor(s));
		Assert.assertEquals(TextStyle.CHARACTER_ATTRIBUTE_UNDERLINE, TextStyle.decodeEffect(s));

		// Alternate screen enter/exit
		withTerminalSized(4, 2);
		enterString("\033[31;42;4m..\033[?1049h\033[H\033[36;47;24m.");
		s = getStyleAt(0, 0);
		Assert.assertEquals(6, TextStyle.decodeForeColor(s));
		Assert.assertEquals(7, TextStyle.decodeBackColor(s));
		Assert.assertEquals(0, TextStyle.decodeEffect(s));
		enterString("\033[?1049l..");
		s = getStyleAt(0, 3);
		Assert.assertEquals(1, TextStyle.decodeForeColor(s));
		Assert.assertEquals(2, TextStyle.decodeBackColor(s));
		Assert.assertEquals(TextStyle.CHARACTER_ATTRIBUTE_UNDERLINE, TextStyle.decodeEffect(s));
	}

	public void testCursorBlinkAndStateSyncPreserveScreenDirty() throws Exception {
		withTerminalSized(10, 3);
		int[] stats = new int[14];
		mTerminal.resize(12, 3, INITIAL_CELL_WIDTH_PIXELS, INITIAL_CELL_HEIGHT_PIXELS);
		mTerminal.pollEvents(stats); // Clear initial dirty state from construction/resize

		java.lang.reflect.Field handleField = TerminalEmulator.class.getDeclaredField("mNativeHandle");
		handleField.setAccessible(true);
		long nativeHandle = handleField.getLong(mTerminal);
		Assert.assertTrue(nativeHandle != 0);

		// Simulate PTY reader processing echo bytes + bell directly into native engine without polling yet
		byte[] bytes = "abc\u0007".getBytes(java.nio.charset.StandardCharsets.UTF_8);
		NativeTerminal.appendDirect(nativeHandle, bytes, 0, bytes.length);

		// Cursor blink toggles and style sync must NOT drain screen_dirty or bell_count
		mTerminal.setCursorBlinkingEnabled(true);
		mTerminal.setCursorBlinkState(false);
		mTerminal.setCursorBlinkState(true);
		mTerminal.setCursorStyle();

		mTerminal.pollEvents(stats);
		Assert.assertEquals("screen_dirty must remain 1 until MSG_WAKEUP pollEvents runs", 1, stats[0]);
		Assert.assertEquals("bell_count must remain 1 until MSG_WAKEUP pollEvents runs", 1, stats[1]);
		assertCursorAt(0, 3);
	}

	public void testSendMouseEventRepeatedAndPollEventsScrollCounter() {
		withTerminalSized(10, 3);
		enterString("\033[?1000h\033[?1006h");
		mOutput.getOutputAndClear();

		mTerminal.sendMouseEventRepeated(TerminalEmulator.MOUSE_WHEELUP_BUTTON, 4, 2, true, 4);
		Assert.assertEquals("\033[<64;4;2M\033[<64;4;2M\033[<64;4;2M\033[<64;4;2M", mOutput.getOutputAndClear());

		mTerminal.clearScrollCounter();
		enterString("\r\n\r\n\r\n\r\n");
		int cached = mTerminal.getCachedScrollCounter();
		Assert.assertTrue("Expected positive cached scroll counter, got " + cached, cached > 0);
		Assert.assertEquals(mTerminal.getScrollCounter(), cached);

		int[] stats15 = new int[15];
		mTerminal.pollEvents(stats15);
		Assert.assertEquals(cached, stats15[14]);

		int[] stats14 = new int[14];
		mTerminal.pollEvents(stats14);
	}

	public void testCursorStyleSyncAndDecscusrOverrideAndSnapshot() throws Exception {
		final int[] configuredStyle = {TerminalEmulator.TERMINAL_CURSOR_STYLE_BAR};
		TerminalSessionClient client = new TerminalSessionClient() {
			@Override public void onTextChanged(TerminalSession changedSession) {}
			@Override public void onTitleChanged(TerminalSession changedSession) {}
			@Override public void onSessionFinished(TerminalSession finishedSession) {}
			@Override public void onCopyTextToClipboard(TerminalSession session, String text) {}
			@Override public void onPasteTextFromClipboard(TerminalSession session) {}
			@Override public void onBell(TerminalSession session) {}
			@Override public void onColorsChanged(TerminalSession changedSession) {}
			@Override public void onTerminalCursorStateChange(boolean state) {}
			@Override public void setTerminalShellPid(TerminalSession session, int pid) {}
			@Override public Integer getTerminalCursorStyle() { return configuredStyle[0]; }
			@Override public void logError(String tag, String message) {}
			@Override public void logWarn(String tag, String message) {}
			@Override public void logInfo(String tag, String message) {}
			@Override public void logDebug(String tag, String message) {}
			@Override public void logVerbose(String tag, String message) {}
			@Override public void logStackTraceWithMessage(String tag, String message, Exception e) {}
			@Override public void logStackTrace(String tag, Exception e) {}
		};

		TerminalEmulator emu = new TerminalEmulator(new MockTerminalOutput(), 12, 4,
			INITIAL_CELL_WIDTH_PIXELS, INITIAL_CELL_HEIGHT_PIXELS, null, client);
		try {
			Assert.assertEquals(TerminalEmulator.TERMINAL_CURSOR_STYLE_BAR, emu.getCursorStyle());

			java.nio.ByteBuffer snap = emu.fillSnapshot();
			Assert.assertNotNull(snap);
			snap.order(java.nio.ByteOrder.LITTLE_ENDIAN);
			Assert.assertEquals(TerminalEmulator.TERMINAL_CURSOR_STYLE_BAR, snap.getInt(32));

			// DECSCUSR 4 -> Underline overrides default Bar
			byte[] decscusrUnderline = "\033[4 q".getBytes(java.nio.charset.StandardCharsets.UTF_8);
			emu.append(decscusrUnderline, decscusrUnderline.length);
			Assert.assertEquals(TerminalEmulator.TERMINAL_CURSOR_STYLE_UNDERLINE, emu.getCursorStyle());

			// Without clearOverride, DECSCUSR override remains active until reset with DECSCUSR 0
			configuredStyle[0] = TerminalEmulator.TERMINAL_CURSOR_STYLE_BLOCK;
			emu.setCursorStyle(false);
			Assert.assertEquals(TerminalEmulator.TERMINAL_CURSOR_STYLE_UNDERLINE, emu.getCursorStyle());

			byte[] decscusrReset = "\033[0 q".getBytes(java.nio.charset.StandardCharsets.UTF_8);
			emu.append(decscusrReset, decscusrReset.length);
			Assert.assertEquals(TerminalEmulator.TERMINAL_CURSOR_STYLE_BLOCK, emu.getCursorStyle());

			// With clearOverride=true, changing user setting overrides active DECSCUSR immediately
			byte[] decscusrBar = "\033[6 q".getBytes(java.nio.charset.StandardCharsets.UTF_8);
			emu.append(decscusrBar, decscusrBar.length);
			Assert.assertEquals(TerminalEmulator.TERMINAL_CURSOR_STYLE_BAR, emu.getCursorStyle());

			configuredStyle[0] = TerminalEmulator.TERMINAL_CURSOR_STYLE_UNDERLINE;
			emu.setCursorStyle(true);
			Assert.assertEquals(TerminalEmulator.TERMINAL_CURSOR_STYLE_UNDERLINE, emu.getCursorStyle());

			snap = emu.fillSnapshot();
			Assert.assertNotNull(snap);
			snap.order(java.nio.ByteOrder.LITTLE_ENDIAN);
			Assert.assertEquals(TerminalEmulator.TERMINAL_CURSOR_STYLE_UNDERLINE, snap.getInt(32));

			// Updating cursor style and transcript rows must not drain screen_dirty or bell_count
			int[] stats = new int[15];
			emu.pollEvents(stats);
			java.lang.reflect.Field handleField = TerminalEmulator.class.getDeclaredField("mNativeHandle");
			handleField.setAccessible(true);
			long nativeHandle = handleField.getLong(emu);
			byte[] bytes = "xy\u0007".getBytes(java.nio.charset.StandardCharsets.UTF_8);
			NativeTerminal.appendDirect(nativeHandle, bytes, 0, bytes.length);

			configuredStyle[0] = TerminalEmulator.TERMINAL_CURSOR_STYLE_BAR;
			emu.setCursorStyle(true);
			emu.setTranscriptRows(5000);

			emu.pollEvents(stats);
			Assert.assertEquals(1, stats[0]);
			Assert.assertEquals(1, stats[1]);
		} finally {
			emu.destroy();
		}
	}

}
