package com.termux.app.terminal

import org.junit.Assert.assertEquals
import org.junit.Test

class TermuxActivityRootViewLogicTest {

    @Test
    fun computeTargetBottomMargin_isStableAndOscillationFree() {
        // Steady state with no overlap
        assertEquals(0, TermuxActivityRootView.computeTargetBottomMargin(0, 2000, 2000, null, false))
        assertEquals(0, TermuxActivityRootView.computeTargetBottomMargin(0, 2000, 1995, null, false))

        // Overlap detected -> adds hidden px
        assertEquals(176, TermuxActivityRootView.computeTargetBottomMargin(0, 1824, 2000, null, false))

        // Fixed-point stability: once bottomMargin == 176 brings bottomSpaceViewBottom == 1824,
        // subsequent calls must keep 176 instead of oscillating back to 0!
        assertEquals(176, TermuxActivityRootView.computeTargetBottomMargin(176, 1824, 1824, null, false))
        assertEquals(176, TermuxActivityRootView.computeTargetBottomMargin(176, 1824, 1824, true, false))

        // Incremental growth (e.g. Gboard clipboard row appears while already adjusted by 100px)
        assertEquals(150, TermuxActivityRootView.computeTargetBottomMargin(100, 1850, 1900, true, false))

        // Partial shrink (keyboard height reduced by 100px)
        assertEquals(76, TermuxActivityRootView.computeTargetBottomMargin(176, 1924, 1824, true, false))

        // Full shrink (keyboard closed, windowAvailableBottom returns to 2000)
        assertEquals(0, TermuxActivityRootView.computeTargetBottomMargin(176, 2000, 1824, null, false))

        // Negative currentMargin is clamped to 0 safely
        assertEquals(0, TermuxActivityRootView.computeTargetBottomMargin(-40, 2000, 2000, null, false))
        assertEquals(50, TermuxActivityRootView.computeTargetBottomMargin(-40, 1950, 2000, true, false))
    }

    @Test
    fun computeTargetBottomMargin_respectsImeVisibilityAndAnimationGuards() {
        // API 30+ IME hidden -> always 0 even if display frame temporarily lags behind
        assertEquals(0, TermuxActivityRootView.computeTargetBottomMargin(176, 1500, 2000, false, false))
        assertEquals(0, TermuxActivityRootView.computeTargetBottomMargin(176, 1500, 2000, false, true))
        assertEquals(0, TermuxActivityRootView.computeTargetBottomMargin(0, 1500, 2000, false, false))

        // API 30+ IME visible but animation in progress -> hold currentMargin steady
        assertEquals(0, TermuxActivityRootView.computeTargetBottomMargin(0, 1500, 2000, true, true))
        assertEquals(176, TermuxActivityRootView.computeTargetBottomMargin(176, 1500, 2000, true, true))

        // Invalid / unmeasured rects -> hold currentMargin
        assertEquals(120, TermuxActivityRootView.computeTargetBottomMargin(120, 0, 2000, true, false))
        assertEquals(120, TermuxActivityRootView.computeTargetBottomMargin(120, 2000, 0, true, false))
        assertEquals(0, TermuxActivityRootView.computeTargetBottomMargin(-10, 0, 2000, true, false))
    }
}
