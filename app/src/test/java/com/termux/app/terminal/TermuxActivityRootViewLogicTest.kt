package com.termux.app.terminal

import android.os.Build
import android.view.ViewGroup
import com.termux.app.TermuxActivity
import com.termux.app.terminal.io.FullScreenWorkAround
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    @Test
    fun computeTargetBottomMargin_mitigatesPhysicalDisplayOverflowWhenImeHiddenWithoutSwipeBackBounce() {
        // Normal phone in fullscreen with IME hidden: container fits within display (2400 <= 2400)
        // Even if windowAvailableBottom lags at 1500 during swipe-back IME dismissal, or stale margin=96 is present, margin clears to 0
        assertEquals(0, TermuxActivityRootView.computeTargetBottomMargin(0, 1500, 2400, 2400, 2400, false, false))
        assertEquals(0, TermuxActivityRootView.computeTargetBottomMargin(176, 1500, 2224, 2400, 2400, false, false))
        assertEquals(0, TermuxActivityRootView.computeTargetBottomMargin(96, 2400, 2400, 2400, 2400, false, false))
        assertEquals(0, TermuxActivityRootView.computeTargetBottomMargin(176, 1500, 2400, 2400, 2400, false, true))

        // Cleanly letterboxed below notch (window [0, 104, 1080, 2400]): containerBottomOnScreen == 2400 -> 0 margin
        assertEquals(0, TermuxActivityRootView.computeTargetBottomMargin(0, 2400, 2400, 2400, 2400, false, false))

        // Broken OEM notch shift pushes container 104px past physical displayBottom (2504 > 2400):
        // margin reconciles to 104px so lower Extra Keys row is pulled back on screen
        assertEquals(104, TermuxActivityRootView.computeTargetBottomMargin(0, 2400, 2504, 2504, 2400, false, false))

        // Fixed-point stability once 104px margin brings bottomSpaceViewBottom == 2400 while container stays at 2504
        assertEquals(104, TermuxActivityRootView.computeTargetBottomMargin(104, 2400, 2400, 2504, 2400, false, false))

        // Leaving fullscreen restores normal container geometry (containerBottomOnScreen == 2400) -> resets cleanly to 0
        assertEquals(0, TermuxActivityRootView.computeTargetBottomMargin(104, 2400, 2296, 2400, 2400, false, false))
    }

    @Test
    fun computePhysicalDisplayOverflow_subtractsRootPaddingBottomWithoutDoubleCounting() {
        assertEquals(0, TermuxActivityRootView.computePhysicalDisplayOverflow(2400, 2400, 0))
        assertEquals(104, TermuxActivityRootView.computePhysicalDisplayOverflow(2504, 2400, 0))
        assertEquals(56, TermuxActivityRootView.computePhysicalDisplayOverflow(2504, 2400, 48))
        assertEquals(0, TermuxActivityRootView.computePhysicalDisplayOverflow(2504, 2400, 104))
        assertEquals(0, TermuxActivityRootView.computePhysicalDisplayOverflow(2504, 2400, 132))

        // 8-arg overload respects rootPaddingBottom when IME is hidden (and during IME hide animation)
        assertEquals(56, TermuxActivityRootView.computeTargetBottomMargin(0, 2400, 2456, 2504, 2400, 48, false, false))
        assertEquals(0, TermuxActivityRootView.computeTargetBottomMargin(104, 2400, 2372, 2504, 2400, 132, false, false))
        assertEquals(104, TermuxActivityRootView.computeTargetBottomMargin(104, 1500, 2400, 2504, 2400, 0, false, true))
    }

    @Test
    fun fullScreenWorkAround_computeTargetChildHeight_handlesNotchImePaddingAndOemShift() {
        val matchParent = ViewGroup.LayoutParams.MATCH_PARENT

        // Top notch (104px) with IME hidden -> MATCH_PARENT
        assertEquals(matchParent, FullScreenWorkAround.computeTargetChildHeight(0, 2400, 2400, 2400, 0, 0))

        // Top notch (104px) + IME 800px ALREADY reserved by paddingBottom=800 -> MUST stay MATCH_PARENT (no double shrink!)
        assertEquals(matchParent, FullScreenWorkAround.computeTargetChildHeight(0, 2400, 2400, 1600, 800, 0))

        // Top notch (104px) + IME 800px NOT reserved by paddingBottom (paddingBottom=0) -> shrink to 1600
        assertEquals(1600, FullScreenWorkAround.computeTargetChildHeight(0, 2400, 2400, 1600, 0, 0))

        // Letterboxed below notch (containerTop=104, containerHeight=2296, bottom=2400) + IME 800px, paddingBottom=0 -> 1496
        assertEquals(1496, FullScreenWorkAround.computeTargetChildHeight(104, 2296, 2296, 1600, 0, 0))

        // Broken OEM notch shift (containerTop=104, containerHeight=2400, bottom=2504) + IME paddingBottom=800 -> 2296 (104+2296-800 == 1600)
        assertEquals(2296, FullScreenWorkAround.computeTargetChildHeight(104, 2400, 2400, 1600, 800, 0))

        // Partial IME padding (680) + existing bottomMargin (120) already covers 800px occlusion -> MATCH_PARENT
        assertEquals(matchParent, FullScreenWorkAround.computeTargetChildHeight(0, 2400, 2400, 1600, 680, 120))
    }

    @Test
    fun computeEffectiveNonImePaddingBottom_preservesPhysicalOverflowWhileImeIsOpen() {
        assertEquals(0, TermuxActivityRootView.computeEffectiveNonImePaddingBottom(850, 850))
        assertEquals(250, TermuxActivityRootView.computeEffectiveNonImePaddingBottom(850, 600))
        assertEquals(0, TermuxActivityRootView.computeEffectiveNonImePaddingBottom(-10, 600))
        assertEquals(850, TermuxActivityRootView.computeEffectiveNonImePaddingBottom(850, -20))

        // Notch-shifted window (2504 > 2400) with active IME padding (850px) must keep 104px overflow margin
        val nonImePaddingBottom = TermuxActivityRootView.computeEffectiveNonImePaddingBottom(850, 850)
        assertEquals(0, nonImePaddingBottom)
        assertEquals(104, TermuxActivityRootView.computePhysicalDisplayOverflow(2504, 2400, nonImePaddingBottom))
        assertEquals(
            104,
            TermuxActivityRootView.computeTargetBottomMargin(
                0, 1550, 1550, 2504, 2400, nonImePaddingBottom, true, false
            )
        )
    }

    @Test
    fun shouldKeepStatusBarVisibleForImeInFullscreen_enablesOnlyOnApi35PlusWhileImeActive() {
        for (sdk in Build.VERSION_CODES.R..Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            assertFalse(TermuxActivity.shouldKeepStatusBarVisibleForImeInFullscreen(sdk, false))
            assertFalse(TermuxActivity.shouldKeepStatusBarVisibleForImeInFullscreen(sdk, true))
        }
        assertFalse(TermuxActivity.shouldKeepStatusBarVisibleForImeInFullscreen(Build.VERSION_CODES.VANILLA_ICE_CREAM, false))
        assertTrue(TermuxActivity.shouldKeepStatusBarVisibleForImeInFullscreen(Build.VERSION_CODES.VANILLA_ICE_CREAM, true))
        assertTrue(TermuxActivity.shouldKeepStatusBarVisibleForImeInFullscreen(36, true))
    }
}
