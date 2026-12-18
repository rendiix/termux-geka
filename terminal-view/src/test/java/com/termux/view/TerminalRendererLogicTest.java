package com.termux.view;

import android.os.PowerManager;
import android.view.View;

import com.termux.terminal.TerminalFontMetrics;
import com.termux.terminal.TextStyle;

import org.junit.Assert;
import org.junit.Test;

import java.io.File;

public class TerminalRendererLogicTest {

    @Test
    public void testGeometricAndIconClassification() {
        Assert.assertTrue(TerminalRenderer.isGeometricChar(0x2500));
        Assert.assertTrue(TerminalRenderer.isGeometricChar(0x2591));
        Assert.assertTrue(TerminalRenderer.isGeometricChar(0x2596));
        Assert.assertTrue(TerminalRenderer.isGeometricChar(0x259F));
        Assert.assertTrue(TerminalRenderer.isGeometricChar(0xE0B0));
        Assert.assertTrue(TerminalRenderer.isGeometricChar(0xE0B7));
        Assert.assertTrue(TerminalRenderer.isGeometricChar(0xE0B8));
        Assert.assertTrue(TerminalRenderer.isGeometricChar(0xE0BF));
        Assert.assertTrue(TerminalRenderer.isGeometricChar(0x1FB00));
        Assert.assertTrue(TerminalRenderer.isGeometricChar(0x1FB3B));
        Assert.assertFalse(TerminalRenderer.isGeometricChar('A'));
        Assert.assertFalse(TerminalRenderer.isGeometricChar(0x25A0));

        Assert.assertTrue(TerminalRenderer.isIconOrSymbol(0xE000));
        Assert.assertTrue(TerminalRenderer.isIconOrSymbol(0xF8FF));
        Assert.assertTrue(TerminalRenderer.isIconOrSymbol(0x2713));
        Assert.assertTrue(TerminalRenderer.isIconOrSymbol(0xF0000));
        Assert.assertTrue(TerminalRenderer.isIconOrSymbol(0xF024B));
        Assert.assertTrue(TerminalRenderer.isIconOrSymbol(0x1F680));
        Assert.assertFalse(TerminalRenderer.isIconOrSymbol('X'));
    }

    @Test
    public void testHasLigatureCandidate() {
        String[] withLigatures = {"a -> b", "x != y", "foo::bar", "a && b", "---"};
        for (String s : withLigatures) {
            char[] c = s.toCharArray();
            Assert.assertTrue("Expected ligature candidate for: " + s,
                TerminalRenderer.hasLigatureCandidate(c, 0, c.length));
        }

        String[] withoutLigatures = {"hello world", "/home/user/projects/termux-app", "12:34:56", "", "x"};
        for (String s : withoutLigatures) {
            char[] c = s.toCharArray();
            Assert.assertFalse("Expected no ligature candidate for: " + s,
                TerminalRenderer.hasLigatureCandidate(c, 0, c.length));
        }
    }

    @Test
    public void testComputeRowHashSensitivityAndStability() {
        int cols = 4;
        int rowIntBase = 16;
        int[] ints = new int[rowIntBase + cols * 4];
        for (int c = 0; c < cols; c++) {
            ints[rowIntBase + c * 4] = 'a' + c;
            ints[rowIntBase + c * 4 + 1] = 0;
            ints[rowIntBase + c * 4 + 2] = 0xFFFFFFFF;
            ints[rowIntBase + c * 4 + 3] = 0xFF000000;
        }
        int[] combIdx = new int[]{2};
        int[] combOff = new int[]{0};
        int[] combLen = new int[]{1};
        int[] combCps = new int[]{0x0301};

        long base = TerminalRenderer.computeRowHash(
            ints, rowIntBase, cols, -1, -1, combIdx, combOff, combLen, combCps, 0, 1, 0);
        Assert.assertNotEquals(0L, base);

        // Identical input yields identical hash
        long same = TerminalRenderer.computeRowHash(
            ints.clone(), rowIntBase, cols, -1, -1, combIdx, combOff, combLen, combCps, 0, 1, 0);
        Assert.assertEquals(base, same);

        // Changing codepoint changes hash
        int[] diffCp = ints.clone();
        diffCp[rowIntBase] = 'z';
        Assert.assertNotEquals(base, TerminalRenderer.computeRowHash(
            diffCp, rowIntBase, cols, -1, -1, combIdx, combOff, combLen, combCps, 0, 1, 0));

        // Changing flags changes hash
        int[] diffFlags = ints.clone();
        diffFlags[rowIntBase + 1] = 1;
        Assert.assertNotEquals(base, TerminalRenderer.computeRowHash(
            diffFlags, rowIntBase, cols, -1, -1, combIdx, combOff, combLen, combCps, 0, 1, 0));

        // Changing foreground color changes hash
        int[] diffFg = ints.clone();
        diffFg[rowIntBase + 2] = 0xFF00FF00;
        Assert.assertNotEquals(base, TerminalRenderer.computeRowHash(
            diffFg, rowIntBase, cols, -1, -1, combIdx, combOff, combLen, combCps, 0, 1, 0));

        // Changing background color changes hash
        int[] diffBg = ints.clone();
        diffBg[rowIntBase + 3] = 0xFF112233;
        Assert.assertNotEquals(base, TerminalRenderer.computeRowHash(
            diffBg, rowIntBase, cols, -1, -1, combIdx, combOff, combLen, combCps, 0, 1, 0));

        // Changing selection bounds changes hash
        Assert.assertNotEquals(base, TerminalRenderer.computeRowHash(
            ints, rowIntBase, cols, 0, 2, combIdx, combOff, combLen, combCps, 0, 1, 0));

        // Changing combining codepoint changes hash
        int[] diffComb = new int[]{0x0302};
        Assert.assertNotEquals(base, TerminalRenderer.computeRowHash(
            ints, rowIntBase, cols, -1, -1, combIdx, combOff, combLen, diffComb, 0, 1, 0));
    }

    @Test
    public void testTerminalFontMetricsJniIntegration() {
        File fontAsset = new File("../app/src/main/assets/fonts/JetBrainsMonoNerdFont-Regular.ttf");
        if (!fontAsset.isFile()) {
            fontAsset = new File("app/src/main/assets/fonts/JetBrainsMonoNerdFont-Regular.ttf");
        }
        Assert.assertTrue("Missing font asset at " + fontAsset.getAbsolutePath(), fontAsset.isFile());

        TerminalFontMetrics.Profile profile =
            TerminalFontMetrics.setActiveFontFile(fontAsset.getAbsolutePath(), 0xCAFEBABEL);
        Assert.assertNotNull("Expected Rust font metrics profile", profile);
        Assert.assertTrue(profile.isMonospace);
        Assert.assertEquals(TerminalFontMetrics.NERD_NON_MONO, profile.nerdVariant);
        Assert.assertEquals(1000f, profile.unitsPerEm, 0.01f);
        Assert.assertEquals(600f, profile.refCellWidth, 0.01f);

        float[] c = new float[TerminalFontMetrics.CONSTRAINT_ARRAY_LEN];
        Assert.assertTrue(profile.getGlyphConstraint(0xF015, 1, c));
        Assert.assertTrue(c[1] < 0.65f);
        Assert.assertEquals(1f, c[4], 0.001f);
        Assert.assertEquals(1f, c[7], 0.001f);

        // Cached second hit returns identical constraint
        float[] c2 = new float[TerminalFontMetrics.CONSTRAINT_ARRAY_LEN];
        Assert.assertTrue(profile.getGlyphConstraint(0xF015, 1, c2));
        Assert.assertArrayEquals(c, c2, 0.0001f);

        // Docker icon fits 1 cell without overflow
        Assert.assertTrue(profile.getGlyphConstraint(0xF01DA, 1, c));
        Assert.assertEquals(1f, c[1], 0.001f);
        Assert.assertEquals(0f, c[7], 0.001f);

        // Progress bar middle segment stays unscaled seam
        Assert.assertTrue(profile.getGlyphConstraint(0xEE01, 1, c));
        Assert.assertEquals(1f, c[1], 0.001f);
        Assert.assertEquals(0f, c[2], 0.001f);
        Assert.assertEquals(0f, c[3], 0.001f);

        // Asymmetric spinner arcs preserve native horizontal position
        Assert.assertTrue(profile.getGlyphConstraint(0xEE07, 1, c));
        Assert.assertEquals(1f, c[1], 0.001f);
        Assert.assertEquals(0f, c[2], 0.001f);
        Assert.assertEquals(0f, c[3], 0.001f);
        Assert.assertTrue(profile.getGlyphConstraint(0xEE0B, 1, c));
        Assert.assertEquals(1f, c[1], 0.001f);
        Assert.assertEquals(0f, c[2], 0.001f);
        Assert.assertEquals(0f, c[3], 0.001f);

        // Missing color emoji returns false (triggers Paint fallback)
        Assert.assertFalse(profile.getGlyphConstraint(0x1F680, 2, c));

        TerminalFontMetrics.clearActiveFont();
    }

    @Test
    public void testComputeFallbackGlyphConstraintPreservesFullSizeCjkAndEmoji() {
        float[] out = new float[TerminalFontMetrics.CONSTRAINT_ARRAY_LEN];
        float cellW = 21f;
        float ascent = -36f;
        float textSize = 35f;

        // 1. 2-column CJK glyph with natural width 35px inside 42px 2-cell slot stays scale=1.0
        TerminalRenderer.computeFallbackGlyphConstraint(0x4E2D, 2, cellW, ascent, textSize, 35f, out);
        Assert.assertEquals(1f, out[0], 0.001f);
        Assert.assertEquals(1f, out[1], 0.001f);
        Assert.assertTrue("Expected positive horizontal centering offset", out[2] > 0.1f);
        Assert.assertEquals(0f, out[3], 0.001f);

        // 2. 2-column Color Emoji with 41px advance inside 42px 2-cell slot stays unshrunk (scale=1.0)
        TerminalRenderer.computeFallbackGlyphConstraint(0x1F525, 2, cellW, ascent, textSize, 41f, out);
        Assert.assertEquals(1f, out[0], 0.001f);
        Assert.assertEquals(1f, out[1], 0.001f);
        Assert.assertEquals(0f, out[3], 0.001f);

        // 3. Slightly wider 2-column Emoji scales proportionally (~0.93) instead of shrinking to a dot
        TerminalRenderer.computeFallbackGlyphConstraint(0x1F680, 2, cellW, ascent, textSize, 45f, out);
        Assert.assertEquals(1f, out[0], 0.001f);
        Assert.assertEquals(42f / 45f, out[1], 0.001f);
        Assert.assertTrue("Scale must remain readable (> 0.85): " + out[1], out[1] > 0.85f);
    }

    @Test
    public void testInspectRowFastAndMixRowCacheKey() {
        final int clearBg = 0xFF000000;
        final int attrMask = TextStyle.CHARACTER_ATTRIBUTE_UNDERLINE
            | TextStyle.CHARACTER_ATTRIBUTE_BLINK
            | TextStyle.CHARACTER_ATTRIBUTE_BLINK_RAPID;

        int[] blankRow = new int[] {
            ' ', 0, 0xFFFFFFFF, clearBg,
            0, 0, 0xFFFFFFFF, clearBg
        };
        Assert.assertEquals(0, TerminalRenderer.inspectRowFast(blankRow, 0, 2, clearBg, attrMask));

        int[] bgOnlyRow = new int[] {
            ' ', 0, 0xFFFFFFFF, 0xFF112233,
            ' ', 0, 0xFFFFFFFF, clearBg
        };
        Assert.assertEquals(TerminalRenderer.ROW_HAS_CONTENT,
            TerminalRenderer.inspectRowFast(bgOnlyRow, 0, 2, clearBg, attrMask));

        int[] slowBlinkRow = new int[] {
            ' ', TextStyle.CHARACTER_ATTRIBUTE_BLINK, 0xFFFFFFFF, clearBg,
            'A', 0, 0xFFFFFFFF, clearBg
        };
        Assert.assertEquals(TerminalRenderer.ROW_BLINK_SLOW | TerminalRenderer.ROW_HAS_CONTENT,
            TerminalRenderer.inspectRowFast(slowBlinkRow, 0, 2, clearBg, attrMask));

        int[] rapidBlinkRow = new int[] {
            'B', TextStyle.CHARACTER_ATTRIBUTE_BLINK | TextStyle.CHARACTER_ATTRIBUTE_BLINK_RAPID, 0xFFFFFFFF, clearBg,
            ' ', 0, 0xFFFFFFFF, clearBg
        };
        Assert.assertEquals(TerminalRenderer.ROW_BLINK_RAPID | TerminalRenderer.ROW_HAS_CONTENT,
            TerminalRenderer.inspectRowFast(rapidBlinkRow, 0, 2, clearBg, attrMask));

        long baseHash = 0x123456789ABCDEF0L;
        Assert.assertEquals(baseHash, TerminalRenderer.mixRowCacheKey(baseHash, -1, 0xFFFFFFFF, 0));

        long k0 = TerminalRenderer.mixRowCacheKey(baseHash, 0, 0xFFFFFFFF, 0);
        long k1 = TerminalRenderer.mixRowCacheKey(baseHash, 1, 0xFFFFFFFF, 0);
        long k2 = TerminalRenderer.mixRowCacheKey(baseHash, 0, 0xFF00FF00, 0);
        long k3 = TerminalRenderer.mixRowCacheKey(baseHash, 0, 0xFFFFFFFF, 2);
        Assert.assertNotEquals(0L, k0);
        Assert.assertNotEquals(baseHash, k0);
        Assert.assertNotEquals(k0, k1);
        Assert.assertNotEquals(k0, k2);
        Assert.assertNotEquals(k0, k3);
    }

    @Test
    public void testResolveCursorColorHandlesReverseVideo() {
        int fg = 0xFFFFFFFF;
        int bg = 0xFF000000;
        int custom = 0xFF00FF00;

        // Normal video: cursor matching background or 0 falls back to foreground
        Assert.assertEquals(fg, TerminalRenderer.resolveCursorColor(0, fg, bg, false));
        Assert.assertEquals(fg, TerminalRenderer.resolveCursorColor(bg, fg, bg, false));
        Assert.assertEquals(fg, TerminalRenderer.resolveCursorColor(fg, fg, bg, false));
        Assert.assertEquals(custom, TerminalRenderer.resolveCursorColor(custom, fg, bg, false));

        // Reverse video: canvas clear color is fg, so cursor matching fg or 0 falls back to bg
        Assert.assertEquals(bg, TerminalRenderer.resolveCursorColor(0, fg, bg, true));
        Assert.assertEquals(bg, TerminalRenderer.resolveCursorColor(fg, fg, bg, true));
        Assert.assertEquals(bg, TerminalRenderer.resolveCursorColor(bg, fg, bg, true));
        Assert.assertEquals(custom, TerminalRenderer.resolveCursorColor(custom, fg, bg, true));
    }

    @Test
    public void testResolveLinkColorRespectsThemeAndContrast() {
        int[] palette = new int[259];
        palette[4] = 0xFF0055CC;   // high contrast on light bg
        palette[12] = 0xFF7AA2F7;  // Tokyo Night bright blue on dark bg
        palette[14] = 0xFF7DCFFF;  // bright cyan

        // Dark background picks theme palette[12]
        Assert.assertEquals(0xFF7AA2F7, TerminalRenderer.resolveLinkColor(0xFF1A1B26, palette));
        // Light background picks theme palette[4]
        Assert.assertEquals(0xFF0055CC, TerminalRenderer.resolveLinkColor(0xFFF6F8FA, palette));

        // Low-contrast theme color falls back to readable default
        int[] lowContrastPalette = new int[259];
        lowContrastPalette[4] = 0xFFCCCCCC;
        lowContrastPalette[12] = 0xFF222222;
        lowContrastPalette[14] = 0xFF282828;
        Assert.assertEquals(0xFF58A6FF, TerminalRenderer.resolveLinkColor(0xFF101010, lowContrastPalette));
        Assert.assertEquals(0xFF0969DA, TerminalRenderer.resolveLinkColor(0xFFFFFFFF, lowContrastPalette));
        Assert.assertEquals(0xFF58A6FF, TerminalRenderer.resolveLinkColor(0xFF000000, null));
    }

    @Test
    public void testComputeFrameIntervalMsMatchesDeviceFps() {
        Assert.assertEquals(16L, TerminalView.computeFrameIntervalMs(60f));
        Assert.assertEquals(11L, TerminalView.computeFrameIntervalMs(90f));
        Assert.assertEquals(8L, TerminalView.computeFrameIntervalMs(120f));
        Assert.assertEquals(6L, TerminalView.computeFrameIntervalMs(144f));
        Assert.assertEquals(6L, TerminalView.computeFrameIntervalMs(165f));
        Assert.assertEquals(16L, TerminalView.computeFrameIntervalMs(0f));
        Assert.assertEquals(16L, TerminalView.computeFrameIntervalMs(Float.NaN));
    }

    @Test
    public void testComputeEffectiveFrameIntervalMsRespectsPowerSaveAndThermal() {
        Assert.assertEquals(16L, TerminalView.computeEffectiveFrameIntervalMs(120f, false, 0));
        Assert.assertEquals(16L, TerminalView.computeEffectiveFrameIntervalMs(60f, false, 0));
        Assert.assertEquals(33L, TerminalView.computeEffectiveFrameIntervalMs(30f, false, 0));
        Assert.assertEquals(33L, TerminalView.computeEffectiveFrameIntervalMs(120f, true, 0));
        Assert.assertEquals(33L, TerminalView.computeEffectiveFrameIntervalMs(120f, false, PowerManager.THERMAL_STATUS_MODERATE));
        Assert.assertEquals(50L, TerminalView.computeEffectiveFrameIntervalMs(120f, false, PowerManager.THERMAL_STATUS_SEVERE));
        Assert.assertEquals(50L, TerminalView.computeEffectiveFrameIntervalMs(120f, true, PowerManager.THERMAL_STATUS_SEVERE));
    }

    @Test
    public void testShouldPauseCursorBlinkForIdle() {
        long timeout = TerminalView.CURSOR_BLINK_IDLE_TIMEOUT_MS;
        Assert.assertFalse(TerminalView.shouldPauseCursorBlinkForIdle(0L, 60_000L, timeout));
        Assert.assertFalse(TerminalView.shouldPauseCursorBlinkForIdle(10_000L, 10_000L + timeout - 1L, timeout));
        Assert.assertTrue(TerminalView.shouldPauseCursorBlinkForIdle(10_000L, 10_000L + timeout, timeout));
        Assert.assertTrue(TerminalView.shouldPauseCursorBlinkForIdle(10_000L, 100_000L, timeout));
    }

    @Test
    public void testApi35FrameRateCategoryResolution() {
        Assert.assertEquals(0, Float.compare(
            View.REQUESTED_FRAME_RATE_CATEGORY_DEFAULT,
            TerminalView.Api35FrameRateHelper.resolveCategory(false, false)));
        Assert.assertEquals(0, Float.compare(
            View.REQUESTED_FRAME_RATE_CATEGORY_DEFAULT,
            TerminalView.Api35FrameRateHelper.resolveCategory(true, false)));
        Assert.assertEquals(0, Float.compare(
            View.REQUESTED_FRAME_RATE_CATEGORY_HIGH,
            TerminalView.Api35FrameRateHelper.resolveCategory(false, true)));
        Assert.assertEquals(0, Float.compare(
            View.REQUESTED_FRAME_RATE_CATEGORY_NORMAL,
            TerminalView.Api35FrameRateHelper.resolveCategory(true, true)));
    }

    @Test
    public void testResolveCanvasClearColorWithAlpha() {
        int color = 0xFF1A2B3C;
        Assert.assertEquals(0x001A2B3C, TerminalRenderer.resolveCanvasClearColorWithAlpha(color, 0));
        Assert.assertEquals(0x801A2B3C, TerminalRenderer.resolveCanvasClearColorWithAlpha(color, 128));
        Assert.assertEquals(0xFF1A2B3C, TerminalRenderer.resolveCanvasClearColorWithAlpha(color, 255));
        Assert.assertEquals(0x001A2B3C, TerminalRenderer.resolveCanvasClearColorWithAlpha(color, -42));
        Assert.assertEquals(0xFF1A2B3C, TerminalRenderer.resolveCanvasClearColorWithAlpha(color, 999));
    }
}
