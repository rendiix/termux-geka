package com.termux.app.terminal

import android.os.Build
import android.view.WindowManager
import androidx.core.graphics.Insets
import com.termux.app.terminal.FullscreenInsetsPolicy.RehideAction
import com.termux.app.terminal.FullscreenInsetsPolicy.SystemBarStrategy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.R])
class FullscreenInsetsPolicyTest {

    @Test
    fun resolveCutoutMode_adaptsAcrossApiLevels() {
        // Pre-P (26-27): no cutout API
        assertEquals(
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT,
            FullscreenInsetsPolicy.resolveCutoutMode(Build.VERSION_CODES.O, true)
        )
        assertEquals(
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT,
            FullscreenInsetsPolicy.resolveCutoutMode(Build.VERSION_CODES.O_MR1, true)
        )
        // P-Q (28-29): SHORT_EDGES
        assertEquals(
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES,
            FullscreenInsetsPolicy.resolveCutoutMode(Build.VERSION_CODES.P, true)
        )
        assertEquals(
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES,
            FullscreenInsetsPolicy.resolveCutoutMode(Build.VERSION_CODES.Q, true)
        )
        // R-36 (30-36): ALWAYS
        for (sdk in listOf(
            Build.VERSION_CODES.R,
            Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            Build.VERSION_CODES.VANILLA_ICE_CREAM,
            36
        )) {
            assertEquals(
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS,
                FullscreenInsetsPolicy.resolveCutoutMode(sdk, true)
            )
            assertEquals(
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT,
                FullscreenInsetsPolicy.resolveCutoutMode(sdk, false)
            )
        }
    }

    @Test
    fun resolveSystemBarStrategy_preventsToggleBlackBarOnApi35Plus() {
        assertEquals(
            SystemBarStrategy.NON_FULLSCREEN,
            FullscreenInsetsPolicy.resolveSystemBarStrategy(36, false)
        )
        assertEquals(
            SystemBarStrategy.NON_FULLSCREEN,
            FullscreenInsetsPolicy.resolveSystemBarStrategy(36, false, true, true)
        )
        // API 30-34 always hides all system bars in fullscreen
        assertEquals(
            SystemBarStrategy.HIDE_ALL,
            FullscreenInsetsPolicy.resolveSystemBarStrategy(Build.VERSION_CODES.UPSIDE_DOWN_CAKE, true)
        )
        assertEquals(
            SystemBarStrategy.HIDE_ALL,
            FullscreenInsetsPolicy.resolveSystemBarStrategy(Build.VERSION_CODES.UPSIDE_DOWN_CAKE, true, true, false)
        )
        // API 35-36: consistently uses KEEP_STATUS_BAR_TRANSPARENT in fullscreen so status bar
        // does not leave a resting black bar before IME opens or flash 2x when IME shows/hides.
        assertEquals(
            SystemBarStrategy.KEEP_STATUS_BAR_TRANSPARENT,
            FullscreenInsetsPolicy.resolveSystemBarStrategy(Build.VERSION_CODES.VANILLA_ICE_CREAM, true)
        )
        assertEquals(
            SystemBarStrategy.KEEP_STATUS_BAR_TRANSPARENT,
            FullscreenInsetsPolicy.resolveSystemBarStrategy(Build.VERSION_CODES.VANILLA_ICE_CREAM, true, false, false)
        )
        assertEquals(
            SystemBarStrategy.KEEP_STATUS_BAR_TRANSPARENT,
            FullscreenInsetsPolicy.resolveSystemBarStrategy(Build.VERSION_CODES.VANILLA_ICE_CREAM, true, true, false)
        )
        assertEquals(
            SystemBarStrategy.KEEP_STATUS_BAR_TRANSPARENT,
            FullscreenInsetsPolicy.resolveSystemBarStrategy(36, true, false, false)
        )
        assertEquals(
            SystemBarStrategy.KEEP_STATUS_BAR_TRANSPARENT,
            FullscreenInsetsPolicy.resolveSystemBarStrategy(36, true, false, true)
        )
    }

    @Test
    fun computeFullscreenPadding_andLegacyImeBottom() {
        val pad = FullscreenInsetsPolicy.computeFullscreenPadding(720)
        assertEquals(0, pad.left)
        assertEquals(0, pad.top)
        assertEquals(0, pad.right)
        assertEquals(720, pad.bottom)

        val negativePad = FullscreenInsetsPolicy.computeFullscreenPadding(-100)
        assertEquals(0, negativePad.bottom)

        assertEquals(0, FullscreenInsetsPolicy.computeLegacyImeBottom(120, 120, 96))
        assertEquals(0, FullscreenInsetsPolicy.computeLegacyImeBottom(100, 120, 144))
        assertEquals(850, FullscreenInsetsPolicy.computeLegacyImeBottom(850, 120, 144))
    }

    @Test
    fun shouldUseFullScreenWorkAround_respectsApiAndMultiWindow() {
        assertTrue(FullscreenInsetsPolicy.shouldUseFullScreenWorkAround(Build.VERSION_CODES.O, true, true, false))
        assertTrue(FullscreenInsetsPolicy.shouldUseFullScreenWorkAround(Build.VERSION_CODES.Q, true, true, false))
        assertFalse(FullscreenInsetsPolicy.shouldUseFullScreenWorkAround(Build.VERSION_CODES.Q, true, true, true))
        assertFalse(FullscreenInsetsPolicy.shouldUseFullScreenWorkAround(Build.VERSION_CODES.Q, false, true, false))
        assertFalse(FullscreenInsetsPolicy.shouldUseFullScreenWorkAround(Build.VERSION_CODES.Q, true, false, false))
        assertFalse(FullscreenInsetsPolicy.shouldUseFullScreenWorkAround(Build.VERSION_CODES.R, true, true, false))
    }

    @Test
    fun resolveCutoutSafeInsets_handlesPortraitLandscapeAndLegacyApis() {
        // Pre-P ignores cutouts
        assertEquals(
            Insets.NONE,
            FullscreenInsetsPolicy.resolveCutoutSafeInsets(Build.VERSION_CODES.O, Insets.of(0, 80, 0, 0), true, 0, 80, 0, 0)
        )
        // API 28-29 uses direct cutout, ignoring stale typeCutoutInsets
        assertEquals(
            Insets.of(88, 0, 0, 0),
            FullscreenInsetsPolicy.resolveCutoutSafeInsets(Build.VERSION_CODES.P, Insets.of(0, 96, 0, 0), true, 88, 0, 0, 0)
        )
        assertEquals(
            Insets.NONE,
            FullscreenInsetsPolicy.resolveCutoutSafeInsets(Build.VERSION_CODES.P, Insets.of(0, 96, 0, 0), false, 0, 0, 0, 0)
        )
        // API 30+ prefers Type.displayCutout() and falls back to direct cutout if zero
        assertEquals(
            Insets.of(0, 100, 0, 0),
            FullscreenInsetsPolicy.resolveCutoutSafeInsets(Build.VERSION_CODES.R, Insets.of(0, 100, 0, 0), true, 0, 80, 0, 0)
        )
        assertEquals(
            Insets.of(0, 80, 0, 0),
            FullscreenInsetsPolicy.resolveCutoutSafeInsets(Build.VERSION_CODES.R, Insets.NONE, true, 0, 80, 0, 0)
        )
    }

    @Test
    fun resolveRehideAction_respectsStrategyAndCooldown() {
        assertEquals(
            RehideAction.NONE,
            FullscreenInsetsPolicy.resolveRehideAction(
                SystemBarStrategy.KEEP_STATUS_BAR_TRANSPARENT, true, false, true, 1000L, 0L, 250L
            )
        )
        assertEquals(
            RehideAction.IMMEDIATE_WITH_FOLLOWUP,
            FullscreenInsetsPolicy.resolveRehideAction(
                SystemBarStrategy.HIDE_ALL, true, false, false, 100L, 90L, 250L
            )
        )
        assertEquals(
            RehideAction.NONE,
            FullscreenInsetsPolicy.resolveRehideAction(
                SystemBarStrategy.HIDE_ALL, false, false, true, 200L, 100L, 250L
            )
        )
        assertEquals(
            RehideAction.IMMEDIATE,
            FullscreenInsetsPolicy.resolveRehideAction(
                SystemBarStrategy.HIDE_ALL, false, false, true, 400L, 100L, 250L
            )
        )
    }

    @Test
    fun shouldReapplyKeepStatusBarStrategy_skipsDuringImeAnimationAndAvoidsStatusBarLoop() {
        // Never re-issue controller.show/hide while an IME animation is running
        assertFalse(
            FullscreenInsetsPolicy.shouldReapplyKeepStatusBarStrategy(
                false, true, true, 1000L, 0L, 250L
            )
        )
        // Apply immediately when strategy has not been applied yet (outside IME animation)
        assertTrue(
            FullscreenInsetsPolicy.shouldReapplyKeepStatusBarStrategy(
                false, false, false, 100L, 100L, 250L
            )
        )
        // Do NOT loop controller.show(statusBars()) when already applied and nav bar is hidden
        // (e.g., landscape fullscreen where status bar is intentionally reported invisible)
        assertFalse(
            FullscreenInsetsPolicy.shouldReapplyKeepStatusBarStrategy(
                true, false, false, 5000L, 100L, 250L
            )
        )
        // Throttle re-hiding nav bar when it pops up while IME is hidden
        assertFalse(
            FullscreenInsetsPolicy.shouldReapplyKeepStatusBarStrategy(
                true, false, true, 349L, 100L, 250L
            )
        )
        assertTrue(
            FullscreenInsetsPolicy.shouldReapplyKeepStatusBarStrategy(
                true, false, true, 350L, 100L, 250L
            )
        )
    }

    @Test
    fun shouldReapplyOnWindowFocusGain_respectsCooldownForTransientColdStartBars() {
        // Always reapply when decor fits or strategy is not applied (e.g. resume from minimize)
        assertTrue(
            FullscreenInsetsPolicy.shouldReapplyOnWindowFocusGain(
                false, SystemBarStrategy.HIDE_ALL, false, 120L, 100L, 250L
            )
        )
        assertTrue(
            FullscreenInsetsPolicy.shouldReapplyOnWindowFocusGain(
                true, null, false, 120L, 100L, 250L
            )
        )
        // Skip when already applied and bars are hidden
        assertFalse(
            FullscreenInsetsPolicy.shouldReapplyOnWindowFocusGain(
                true, SystemBarStrategy.HIDE_ALL, false, 5000L, 100L, 250L
            )
        )
        // Skip when already applied and transient visible bars arrive inside cooldown window
        assertFalse(
            FullscreenInsetsPolicy.shouldReapplyOnWindowFocusGain(
                true, SystemBarStrategy.HIDE_ALL, true, 140L, 100L, 250L
            )
        )
        assertFalse(
            FullscreenInsetsPolicy.shouldReapplyOnWindowFocusGain(
                true, SystemBarStrategy.HIDE_ALL, true, 349L, 100L, 250L
            )
        )
        // Reapply once cooldown elapses or if never hidden yet
        assertTrue(
            FullscreenInsetsPolicy.shouldReapplyOnWindowFocusGain(
                true, SystemBarStrategy.HIDE_ALL, true, 350L, 100L, 250L
            )
        )
        assertTrue(
            FullscreenInsetsPolicy.shouldReapplyOnWindowFocusGain(
                true, SystemBarStrategy.HIDE_ALL, true, 100L, 0L, 250L
            )
        )
    }

    @Test
    fun computeRemainingRehideDelayMs_handlesBoundaryAndEdgeCases() {
        assertEquals(0L, FullscreenInsetsPolicy.computeRemainingRehideDelayMs(100L, 0L, 250L))
        assertEquals(0L, FullscreenInsetsPolicy.computeRemainingRehideDelayMs(100L, 50L, 0L))
        assertEquals(0L, FullscreenInsetsPolicy.computeRemainingRehideDelayMs(100L, 50L, -10L))
        assertEquals(210L, FullscreenInsetsPolicy.computeRemainingRehideDelayMs(140L, 100L, 250L))
        assertEquals(1L, FullscreenInsetsPolicy.computeRemainingRehideDelayMs(349L, 100L, 250L))
        assertEquals(0L, FullscreenInsetsPolicy.computeRemainingRehideDelayMs(350L, 100L, 250L))
        assertEquals(0L, FullscreenInsetsPolicy.computeRemainingRehideDelayMs(1000L, 100L, 250L))
        assertEquals(250L, FullscreenInsetsPolicy.computeRemainingRehideDelayMs(100L, 100L, 250L))
        // Non-monotonic / backwards clock returns 0 instead of inflating the cooldown delay
        assertEquals(0L, FullscreenInsetsPolicy.computeRemainingRehideDelayMs(50L, 100L, 250L))
    }
}
