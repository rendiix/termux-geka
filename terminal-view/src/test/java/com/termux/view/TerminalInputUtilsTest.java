package com.termux.view;

import org.junit.Assert;
import org.junit.Test;

public class TerminalInputUtilsTest {

    @Test
    public void testComputeAltBufferFlingMaxPixels() {
        Assert.assertEquals(3840, TerminalInputUtils.computeAltBufferFlingMaxPixels(40, 48));
        Assert.assertEquals(2, TerminalInputUtils.computeAltBufferFlingMaxPixels(0, 0));
        Assert.assertEquals(2, TerminalInputUtils.computeAltBufferFlingMaxPixels(-5, -10));
    }

    @Test
    public void testComputeTerminalDeleteCounts() {
        // Empty editable passes delete requests to terminal
        Assert.assertArrayEquals(new int[] { 1, 0 },
            TerminalInputUtils.computeTerminalDeleteCounts(0, 0, 0, 1, 0));

        // Composing text "hal" with cursor at end consumes 1 char locally
        Assert.assertArrayEquals(new int[] { 0, 0 },
            TerminalInputUtils.computeTerminalDeleteCounts(3, 3, 3, 1, 0));

        // Composing text "ha" with leftLength=5 consumes 2 locally, forwards 3 to terminal
        Assert.assertArrayEquals(new int[] { 3, 0 },
            TerminalInputUtils.computeTerminalDeleteCounts(2, 2, 2, 5, 0));

        // Cursor in middle of "abcd" (pos 2): left=1, right=3 -> left=0, right=1
        Assert.assertArrayEquals(new int[] { 0, 1 },
            TerminalInputUtils.computeTerminalDeleteCounts(4, 2, 2, 1, 3));

        // Unknown selection (-1, -1) defaults to end of editable
        Assert.assertArrayEquals(new int[] { 2, 1 },
            TerminalInputUtils.computeTerminalDeleteCounts(3, -1, -1, 5, 1));

        // Negative delete lengths clamped to 0
        Assert.assertArrayEquals(new int[] { 0, 0 },
            TerminalInputUtils.computeTerminalDeleteCounts(2, 1, 1, -3, -2));
    }

    @Test
    public void testComputeTerminalDeleteCountsForCodePoints() {
        // "a😀" has char length 3, code point count 2
        String textWithEmoji = "a\uD83D\uDE00";
        Assert.assertArrayEquals(new int[] { 0, 0 },
            TerminalInputUtils.computeTerminalDeleteCountsForCodePoints(textWithEmoji, 3, 3, 1, 0));
        Assert.assertArrayEquals(new int[] { 1, 0 },
            TerminalInputUtils.computeTerminalDeleteCountsForCodePoints(textWithEmoji, 3, 3, 3, 0));

        // Empty and null editable
        Assert.assertArrayEquals(new int[] { 0, 2 },
            TerminalInputUtils.computeTerminalDeleteCountsForCodePoints("", 0, 0, 0, 2));
        Assert.assertArrayEquals(new int[] { 2, 1 },
            TerminalInputUtils.computeTerminalDeleteCountsForCodePoints(null, -1, -1, 2, 1));
    }

    @Test
    public void testComputeComposingDelta() {
        // Incremental typing in composing mode
        TerminalInputUtils.ComposingDelta d1 = TerminalInputUtils.computeComposingDelta("", "l");
        Assert.assertEquals(0, d1.deleteCount);
        Assert.assertEquals("l", d1.textToAppend);

        TerminalInputUtils.ComposingDelta d2 = TerminalInputUtils.computeComposingDelta("l", "ls");
        Assert.assertEquals(0, d2.deleteCount);
        Assert.assertEquals("s", d2.textToAppend);

        // Backspace inside composing
        TerminalInputUtils.ComposingDelta d3 = TerminalInputUtils.computeComposingDelta("ls", "l");
        Assert.assertEquals(1, d3.deleteCount);
        Assert.assertEquals("", d3.textToAppend);

        // Commit identical text + trailing space
        TerminalInputUtils.ComposingDelta d4 = TerminalInputUtils.computeComposingDelta("ls", "ls ");
        Assert.assertEquals(0, d4.deleteCount);
        Assert.assertEquals(" ", d4.textToAppend);

        // Autocorrect / replacement sharing prefix
        TerminalInputUtils.ComposingDelta d5 = TerminalInputUtils.computeComposingDelta("helo", "hello");
        Assert.assertEquals(1, d5.deleteCount);
        Assert.assertEquals("lo", d5.textToAppend);

        // Surrogate pair emoji: deleting 1 emoji counts as 1 code point, not 2 UTF-16 chars
        TerminalInputUtils.ComposingDelta d6 = TerminalInputUtils.computeComposingDelta("a😀", "a");
        Assert.assertEquals(1, d6.deleteCount);
        Assert.assertEquals("", d6.textToAppend);

        // Swapping one surrogate pair emoji for another sharing high surrogate if any
        TerminalInputUtils.ComposingDelta d7 = TerminalInputUtils.computeComposingDelta("😀", "😃");
        Assert.assertEquals(1, d7.deleteCount);
        Assert.assertEquals("😃", d7.textToAppend);
    }

    @Test
    public void testShouldHideFloatingToolbarOnMove() {
        int slop = 24;
        // Never hide during the tail of the initial long-press before finger lifts
        Assert.assertFalse(TerminalInputUtils.shouldHideFloatingToolbarOnMove(true, false, 100f, 100f, slop));
        // Already hidden -> do not re-trigger hide(-1)
        Assert.assertFalse(TerminalInputUtils.shouldHideFloatingToolbarOnMove(false, true, 100f, 100f, slop));
        // Tiny sub-slop jitter after touching screen -> keep toolbar steady
        Assert.assertFalse(TerminalInputUtils.shouldHideFloatingToolbarOnMove(false, false, 10f, 10f, slop));
        // Intentional drag beyond touchSlop -> hide toolbar during drag
        Assert.assertTrue(TerminalInputUtils.shouldHideFloatingToolbarOnMove(false, false, 30f, 0f, slop));
    }

    @Test
    public void testComputeTerminalGridDimensionsFillsFullCanvasWidth() {
        // 1066px usable width at 13.2f px/char with 0 padding gives 80 cols (vs 77 with 42px padding).
        int[] zeroPad = TerminalInputUtils.computeTerminalGridDimensions(
            1066, 2032, 0, 0, 0, 0, 13.2f, 30);
        Assert.assertArrayEquals(new int[] { 80, 67, 13, 30 }, zeroPad);

        int[] padded = TerminalInputUtils.computeTerminalGridDimensions(
            1066, 2032, 21, 21, 10, 10, 13.2f, 30);
        Assert.assertEquals(77, padded[0]);

        // Clamps tiny dimensions cleanly to 4x4 minimum.
        int[] tiny = TerminalInputUtils.computeTerminalGridDimensions(
            10, 10, 0, 0, 0, 0, 20f, 40);
        Assert.assertArrayEquals(new int[] { 4, 4, 20, 40 }, tiny);

        // Zero or invalid font metrics must never throw ArithmeticException or overflow columns.
        int[] zeroMetrics = TerminalInputUtils.computeTerminalGridDimensions(
            800, 1200, 0, 0, 0, 0, 0f, 0);
        Assert.assertArrayEquals(new int[] { 800, 1200, 1, 1 }, zeroMetrics);
    }

    @Test
    public void testGeometricCharMatchesImplementedBoxDrawingSet() {
        // Double-box corners and tees are implemented and handled geometrically.
        Assert.assertTrue(TerminalRenderer.isGeometricChar('╔'));
        Assert.assertTrue(TerminalRenderer.isGeometricChar('╗'));
        Assert.assertTrue(TerminalRenderer.isGeometricChar('╚'));
        Assert.assertTrue(TerminalRenderer.isGeometricChar('╝'));
        Assert.assertTrue(TerminalRenderer.isGeometricChar('╬'));
        // Dashed box lines are also drawn geometrically as crisp vectors.
        Assert.assertTrue(TerminalRenderer.isGeometricChar('┄'));
    }

    @Test
    public void testShouldUpdateTerminalSize() {
        // Unchanged dimensions and cell pixels skip redundant resize.
        Assert.assertFalse(TerminalInputUtils.shouldUpdateTerminalSize(
            false, 80, 80, 40, 40, 13, 13, 30, 30));
        // Cell pixel size change triggers update.
        Assert.assertTrue(TerminalInputUtils.shouldUpdateTerminalSize(
            false, 80, 80, 40, 40, 14, 13, 30, 30));
        // Dimension change always triggers update.
        Assert.assertTrue(TerminalInputUtils.shouldUpdateTerminalSize(
            false, 95, 80, 40, 40, 11, 11, 25, 25));
        // Null emulator always triggers update.
        Assert.assertTrue(TerminalInputUtils.shouldUpdateTerminalSize(
            true, 80, 0, 40, 0, 13, 0, 30, 0));
    }

    @Test
    public void testRowContainsBlinkFlagAndBlinkHash() {
        int clearBg = 0xFF000000;
        int attrMask = com.termux.terminal.TextStyle.CHARACTER_ATTRIBUTE_BLINK
            | com.termux.terminal.TextStyle.CHARACTER_ATTRIBUTE_BLINK_RAPID;

        int[] plainRow = new int[] {
            'A', 0, 0xFFFFFFFF, clearBg,
            'B', com.termux.terminal.TextStyle.CHARACTER_ATTRIBUTE_BOLD, 0xFFFFFFFF, clearBg
        };
        Assert.assertEquals(
            TerminalRenderer.ROW_HAS_CONTENT,
            TerminalRenderer.inspectRowFast(plainRow, 0, 2, clearBg, attrMask));

        int[] slowRow = new int[] {
            'A', com.termux.terminal.TextStyle.CHARACTER_ATTRIBUTE_BLINK, 0xFFFFFFFF, clearBg,
            'B', 0, 0xFFFFFFFF, clearBg
        };
        Assert.assertEquals(
            TerminalRenderer.ROW_BLINK_SLOW | TerminalRenderer.ROW_HAS_CONTENT,
            TerminalRenderer.inspectRowFast(slowRow, 0, 2, clearBg, attrMask));

        int[] mixedRow = new int[] {
            'A', com.termux.terminal.TextStyle.CHARACTER_ATTRIBUTE_BLINK, 0xFFFFFFFF, clearBg,
            'B', com.termux.terminal.TextStyle.CHARACTER_ATTRIBUTE_BLINK
                | com.termux.terminal.TextStyle.CHARACTER_ATTRIBUTE_BLINK_RAPID, 0xFFFFFFFF, clearBg
        };
        Assert.assertEquals(
            TerminalRenderer.ROW_BLINK_SLOW | TerminalRenderer.ROW_BLINK_RAPID | TerminalRenderer.ROW_HAS_CONTENT,
            TerminalRenderer.inspectRowFast(mixedRow, 0, 2, clearBg, attrMask));

        int[] emptyComb = new int[0];
        long h0 = TerminalRenderer.computeRowHash(
            mixedRow, 0, 2, -1, -1, emptyComb, emptyComb, emptyComb, emptyComb, 0, 0, 0, 0);
        long h1 = TerminalRenderer.computeRowHash(
            mixedRow, 0, 2, -1, -1, emptyComb, emptyComb, emptyComb, emptyComb, 0, 0, 0, TerminalRenderer.ROW_BLINK_SLOW);
        long h2 = TerminalRenderer.computeRowHash(
            mixedRow, 0, 2, -1, -1, emptyComb, emptyComb, emptyComb, emptyComb, 0, 0, 0, TerminalRenderer.ROW_BLINK_RAPID);
        long h3 = TerminalRenderer.computeRowHash(
            mixedRow, 0, 2, -1, -1, emptyComb, emptyComb, emptyComb, emptyComb, 0, 0, 0,
            TerminalRenderer.ROW_BLINK_SLOW | TerminalRenderer.ROW_BLINK_RAPID);
        Assert.assertNotEquals(h0, h1);
        Assert.assertNotEquals(h0, h2);
        Assert.assertNotEquals(h1, h2);
        Assert.assertNotEquals(h2, h3);
    }

    @Test
    public void testResolveScrollRoute() {
        int[] modes = new int[] {
            TerminalView.TUI_SCROLL_MODE_AUTO,
            TerminalView.TUI_SCROLL_MODE_ARROWS,
            TerminalView.TUI_SCROLL_MODE_PAGE,
            TerminalView.TUI_SCROLL_MODE_HISTORY
        };

        // Selecting text on alternate buffer must suppress scrolling across every mode/device combo.
        for (int mode : modes) {
            for (boolean mouseTrack : new boolean[] { false, true }) {
                for (boolean hwMouse : new boolean[] { false, true }) {
                    for (boolean touchMouseSim : new boolean[] { false, true }) {
                        Assert.assertEquals(
                            TerminalInputUtils.SCROLL_ROUTE_NONE,
                            TerminalInputUtils.resolveScrollRoute(true, true, mouseTrack, hwMouse, touchMouseSim, mode));
                    }
                }
            }
        }

        // Selecting text on main buffer always scrolls local transcript history, even with mouse tracking.
        for (int mode : modes) {
            for (boolean mouseTrack : new boolean[] { false, true }) {
                for (boolean hwMouse : new boolean[] { false, true }) {
                    for (boolean touchMouseSim : new boolean[] { false, true }) {
                        Assert.assertEquals(
                            TerminalInputUtils.SCROLL_ROUTE_LOCAL_HISTORY,
                            TerminalInputUtils.resolveScrollRoute(true, false, mouseTrack, hwMouse, touchMouseSim, mode));
                    }
                }
            }
        }

        // Normal shell (not selecting, main buffer, no mouse tracking) -> local history.
        for (int mode : modes) {
            Assert.assertEquals(
                TerminalInputUtils.SCROLL_ROUTE_LOCAL_HISTORY,
                TerminalInputUtils.resolveScrollRoute(false, false, false, false, true, mode));
            Assert.assertEquals(
                TerminalInputUtils.SCROLL_ROUTE_LOCAL_HISTORY,
                TerminalInputUtils.resolveScrollRoute(false, false, false, true, true, mode));
        }

        // Not selecting on alternate screen -> remote TUI across touch and hardware mouse.
        for (int mode : modes) {
            Assert.assertEquals(
                TerminalInputUtils.SCROLL_ROUTE_REMOTE_TUI,
                TerminalInputUtils.resolveScrollRoute(false, true, false, false, true, mode));
            Assert.assertEquals(
                TerminalInputUtils.SCROLL_ROUTE_REMOTE_TUI,
                TerminalInputUtils.resolveScrollRoute(false, true, true, false, true, mode));
            Assert.assertEquals(
                TerminalInputUtils.SCROLL_ROUTE_REMOTE_TUI,
                TerminalInputUtils.resolveScrollRoute(false, true, false, true, true, mode));
        }

        // Not selecting on main buffer with mouse tracking active.
        Assert.assertEquals(TerminalInputUtils.SCROLL_ROUTE_REMOTE_TUI,
            TerminalInputUtils.resolveScrollRoute(false, false, true, false, true, TerminalView.TUI_SCROLL_MODE_AUTO));
        Assert.assertEquals(TerminalInputUtils.SCROLL_ROUTE_REMOTE_TUI,
            TerminalInputUtils.resolveScrollRoute(false, false, true, false, true, TerminalView.TUI_SCROLL_MODE_ARROWS));
        Assert.assertEquals(TerminalInputUtils.SCROLL_ROUTE_REMOTE_TUI,
            TerminalInputUtils.resolveScrollRoute(false, false, true, false, true, TerminalView.TUI_SCROLL_MODE_PAGE));
        Assert.assertEquals(TerminalInputUtils.SCROLL_ROUTE_LOCAL_HISTORY,
            TerminalInputUtils.resolveScrollRoute(false, false, true, false, true, TerminalView.TUI_SCROLL_MODE_HISTORY));
        Assert.assertEquals(TerminalInputUtils.SCROLL_ROUTE_LOCAL_HISTORY,
            TerminalInputUtils.resolveScrollRoute(false, false, true, false, false, TerminalView.TUI_SCROLL_MODE_AUTO));
        Assert.assertEquals(TerminalInputUtils.SCROLL_ROUTE_REMOTE_TUI,
            TerminalInputUtils.resolveScrollRoute(false, false, true, true, false, TerminalView.TUI_SCROLL_MODE_HISTORY));
    }

    @Test
    public void testCanUsePlainTextBulkWriteGating() {
        Assert.assertTrue(TerminalInputUtils.canUsePlainTextBulkWrite("hello world", true, true, false, 0, 0));
        Assert.assertTrue(TerminalInputUtils.canUsePlainTextBulkWrite("hi \uD83D\uDE80!", true, true, false, 0, 0));

        // Disallow single char, control chars, unpaired surrogates, pending dead-key accent, Kitty report-all-keys
        Assert.assertFalse(TerminalInputUtils.canUsePlainTextBulkWrite("a", true, true, false, 0, 0));
        Assert.assertFalse(TerminalInputUtils.canUsePlainTextBulkWrite("a\nb", true, true, false, 0, 0));
        Assert.assertFalse(TerminalInputUtils.canUsePlainTextBulkWrite("a\uD800b", true, true, false, 0, 0));
        Assert.assertFalse(TerminalInputUtils.canUsePlainTextBulkWrite("a\uDC00b", true, true, false, 0, 0));
        Assert.assertFalse(TerminalInputUtils.canUsePlainTextBulkWrite("hello", true, true, false, '^', 0));
        Assert.assertFalse(TerminalInputUtils.canUsePlainTextBulkWrite(
            "hello", true, true, false, 0, com.termux.terminal.TerminalEmulator.KITTY_FLAG_REPORT_ALL_KEYS));
    }

    @Test
    public void testDecodeCodePointAtSanitizesUnpairedSurrogatesWithoutEatingFollowingChars() {
        int[] next = new int[1];

        // Valid surrogate pair (U+1F680 ROCKET)
        String pair = "\uD83D\uDE80X";
        Assert.assertEquals(0x1F680, TerminalInputUtils.decodeCodePointAt(pair, 0, next));
        Assert.assertEquals(2, next[0]);
        Assert.assertEquals('X', TerminalInputUtils.decodeCodePointAt(pair, next[0], next));
        Assert.assertEquals(3, next[0]);

        // Unpaired high surrogate followed by ASCII 'a' -> U+FFFD and preserves 'a'
        String loneHighFollowedByAscii = "\uD800a";
        Assert.assertEquals(
            com.termux.terminal.TerminalEmulator.UNICODE_REPLACEMENT_CHAR,
            TerminalInputUtils.decodeCodePointAt(loneHighFollowedByAscii, 0, next)
        );
        Assert.assertEquals(1, next[0]);
        Assert.assertEquals('a', TerminalInputUtils.decodeCodePointAt(loneHighFollowedByAscii, 1, next));
        Assert.assertEquals(2, next[0]);

        // Trailing lone high surrogate -> U+FFFD
        String trailingHigh = "\uD800";
        Assert.assertEquals(
            com.termux.terminal.TerminalEmulator.UNICODE_REPLACEMENT_CHAR,
            TerminalInputUtils.decodeCodePointAt(trailingHigh, 0, next)
        );
        Assert.assertEquals(1, next[0]);

        // Lone low surrogate -> U+FFFD (never passes 0xDC00..0xDFFF to writeCodePoint)
        String loneLow = "\uDC00z";
        Assert.assertEquals(
            com.termux.terminal.TerminalEmulator.UNICODE_REPLACEMENT_CHAR,
            TerminalInputUtils.decodeCodePointAt(loneLow, 0, next)
        );
        Assert.assertEquals(1, next[0]);
        Assert.assertEquals('z', TerminalInputUtils.decodeCodePointAt(loneLow, 1, next));
    }

}
