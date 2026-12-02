package com.termux.shared.termux.extrakeys;

import org.junit.Assert;
import org.junit.Test;

import java.util.Locale;

public class ExtraKeysLogicTest {

    @Test
    public void testSpecialButtonValueOfCaseInsensitiveAndLocaleSafe() {
        Assert.assertSame(SpecialButton.CTRL, SpecialButton.valueOf("CTRL"));
        Assert.assertSame(SpecialButton.CTRL, SpecialButton.valueOf("ctrl"));
        Assert.assertSame(SpecialButton.SHIFT, SpecialButton.valueOf("Shift"));
        Assert.assertSame(SpecialButton.ALT, SpecialButton.valueOf("alt"));
        Assert.assertSame(SpecialButton.FN, SpecialButton.valueOf("fn"));
        Assert.assertNull(SpecialButton.valueOf(null));
        Assert.assertNull(SpecialButton.valueOf("UNKNOWN"));

        Locale original = Locale.getDefault();
        try {
            Locale.setDefault(new Locale("tr", "TR"));
            Assert.assertSame(SpecialButton.SHIFT, SpecialButton.valueOf("shift"));
        } finally {
            Locale.setDefault(original);
        }
    }

    @Test
    public void testResolveLongPressRepeatDelay() {
        Assert.assertEquals(ExtraKeysView.DEFAULT_LONG_PRESS_REPEAT_DELAY, ExtraKeysView.resolveLongPressRepeatDelay(0));
        Assert.assertEquals(ExtraKeysView.DEFAULT_LONG_PRESS_REPEAT_DELAY, ExtraKeysView.resolveLongPressRepeatDelay(4));
        Assert.assertEquals(ExtraKeysView.MIN_LONG_PRESS__REPEAT_DELAY,
            ExtraKeysView.resolveLongPressRepeatDelay(ExtraKeysView.MIN_LONG_PRESS__REPEAT_DELAY));
        Assert.assertEquals(50, ExtraKeysView.resolveLongPressRepeatDelay(50));
        Assert.assertEquals(ExtraKeysView.MAX_LONG_PRESS__REPEAT_DELAY,
            ExtraKeysView.resolveLongPressRepeatDelay(ExtraKeysView.MAX_LONG_PRESS__REPEAT_DELAY));
        Assert.assertEquals(ExtraKeysView.DEFAULT_LONG_PRESS_REPEAT_DELAY, ExtraKeysView.resolveLongPressRepeatDelay(2001));
        Assert.assertEquals(ExtraKeysView.DEFAULT_LONG_PRESS_REPEAT_DELAY, ExtraKeysView.resolveLongPressRepeatDelay(-10));
    }

    @Test
    public void testShouldLockParentForVerticalPopup() {
        int touchSlop = 24;

        // Horizontal swipe left or right from popup key must NOT lock parent ViewPager
        Assert.assertFalse(ExtraKeysView.shouldLockParentForVerticalPopup(-40f, -5f, touchSlop));
        Assert.assertFalse(ExtraKeysView.shouldLockParentForVerticalPopup(40f, -5f, touchSlop));

        // Diagonal swipe dominated by horizontal movement must NOT lock parent ViewPager
        Assert.assertFalse(ExtraKeysView.shouldLockParentForVerticalPopup(-40f, -30f, touchSlop));

        // Downward swipe or small jitter inside touchSlop must NOT lock parent
        Assert.assertFalse(ExtraKeysView.shouldLockParentForVerticalPopup(0f, 35f, touchSlop));
        Assert.assertFalse(ExtraKeysView.shouldLockParentForVerticalPopup(0f, -15f, touchSlop));
        Assert.assertFalse(ExtraKeysView.shouldLockParentForVerticalPopup(0f, -24f, touchSlop));

        // Predominantly upward swipe beyond touchSlop MUST lock parent for popup selection
        Assert.assertTrue(ExtraKeysView.shouldLockParentForVerticalPopup(0f, -30f, touchSlop));
        Assert.assertTrue(ExtraKeysView.shouldLockParentForVerticalPopup(10f, -35f, touchSlop));
    }

    @Test
    public void testComputeToolbarPaletteSyncsBackgroundAndMaintainsContrast() {
        // Dark terminal palette (Catppuccin/OneDark-style)
        int darkBg = 0xFF1E1E2E;
        int darkFg = 0xFFCDD6F4;
        int[] darkPalette = ExtraKeysView.computeToolbarPalette(darkBg, darkFg, 0xFFF5E0DC);
        Assert.assertEquals(darkBg, darkPalette[0]); // containerBg == terminalBg
        Assert.assertTrue(ExtraKeysView.contrastRatio(darkPalette[2], darkPalette[1]) >= 4.5d);
        Assert.assertTrue(ExtraKeysView.contrastRatio(darkPalette[4], darkPalette[3]) >= 4.5d);

        // Light sky-blue terminal palette (matching user's device screenshot #B6DCFC)
        int lightBg = 0xFFB6DCFC;
        int lightFg = 0xFF102030;
        int[] lightPalette = ExtraKeysView.computeToolbarPalette(lightBg, lightFg, 0xFF0055AA);
        Assert.assertEquals(lightBg, lightPalette[0]); // containerBg == terminalBg
        Assert.assertTrue(ExtraKeysView.contrastRatio(lightPalette[2], lightPalette[1]) >= 4.5d);
        Assert.assertTrue(ExtraKeysView.contrastRatio(lightPalette[4], lightPalette[3]) >= 4.5d);

        // Low-contrast fg fallback still ensures readable button text
        int[] lowContrast = ExtraKeysView.computeToolbarPalette(0xFF202020, 0xFF252525, 0xFFFFFFFF);
        Assert.assertTrue(ExtraKeysView.contrastRatio(lowContrast[2], lowContrast[1]) >= 4.5d);
        Assert.assertTrue(ExtraKeysView.contrastRatio(lowContrast[4], lowContrast[3]) >= 4.5d);
    }

}
