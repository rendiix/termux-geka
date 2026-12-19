package com.termux.app.terminal

import android.app.Application
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.graphics.Insets
import android.graphics.Rect
import android.os.Build
import android.view.DisplayCutout
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import com.termux.R
import com.termux.app.TermuxActivity
import com.termux.app.TermuxService
import com.termux.app.terminal.io.TerminalToolbarViewPager
import com.termux.shared.view.ViewUtils
import com.termux.shared.shell.command.ExecutionCommand
import com.termux.shared.termux.settings.properties.TermuxPropertyConstants
import com.termux.shared.termux.settings.properties.TermuxSharedProperties
import com.termux.shared.termux.shell.TermuxShellManager
import com.termux.shared.termux.shell.command.environment.TermuxShellEnvironment
import com.termux.shared.termux.shell.command.runner.terminal.TermuxSession
import com.termux.shared.ui.TermuxToastBus
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
class TermuxActivityRootViewTest {

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        clearShellManager()
        TermuxToastBus.dismiss()
    }

    @After
    fun tearDown() {
        TermuxToastBus.dismiss()
        clearShellManager()
    }

    private fun clearShellManager() {
        TermuxShellManager.getShellManager()?.let {
            it.mTermuxSessions.clear()
            it.mTermuxTasks.clear()
            it.mPendingPluginExecutionCommands.clear()
        }
    }

    @Test
    fun setImeVisibleFalse_cancelsPendingMarginAndPreventsStaleLastMarginBounce() {
        val (activityController, serviceController) = createAttachedActivityAndService()
        val activity = activityController.get()
        val rootView = activity.termuxActivityRootView!!

        try {
            // Simulate a previously applied non-zero margin and a stale pending runnable
            val lp = rootView.layoutParams as ViewGroup.MarginLayoutParams
            lp.setMargins(0, 0, 0, 180)
            rootView.layoutParams = lp
            rootView.marginBottom = 180
            rootView.lastMarginBottom = 180

            // Schedule a pending non-zero margin update via reflection
            val postMethod = TermuxActivityRootView::class.java.getDeclaredMethod("postApplyMarginBottom", Int::class.javaPrimitiveType)
            postMethod.isAccessible = true
            postMethod.invoke(rootView, 220)

            // Swipe-back dismisses IME -> setImeVisible(false)
            rootView.setImeVisible(false)
            assertEquals(0, (rootView.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin)
            assertEquals(0, rootView.marginBottom)
            assertNull(rootView.lastMarginBottom)

            // Flushing main looper must NOT re-apply the cancelled 220px margin
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            assertEquals(0, (rootView.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin)

            // Repeated onGlobalLayout() calls while IME is hidden must keep margin at 0 without bouncing
            repeat(5) {
                rootView.onGlobalLayout()
                ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
                assertEquals(0, (rootView.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin)
                assertNull(rootView.lastMarginBottom)
            }
        } finally {
            activityController.pause().stop().destroy()
            serviceController.destroy()
        }
    }

    @Test
    fun setImeAnimationInProgress_suppressesMutationDuringAnimationAndReconcilesAfter() {
        val (activityController, serviceController) = createAttachedActivityAndService()
        val activity = activityController.get()
        val rootView = activity.termuxActivityRootView!!

        try {
            val lp = rootView.layoutParams as ViewGroup.MarginLayoutParams
            lp.setMargins(0, 0, 0, 120)
            rootView.layoutParams = lp
            rootView.setImeVisible(true)

            // Schedule a pending margin change, then start IME animation -> must cancel pending change
            val postMethod = TermuxActivityRootView::class.java.getDeclaredMethod("postApplyMarginBottom", Int::class.javaPrimitiveType)
            postMethod.isAccessible = true
            postMethod.invoke(rootView, 240)

            rootView.setImeAnimationInProgress(true)
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            assertEquals(120, (rootView.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin)

            // Calling onGlobalLayout during animation must not change margin
            rootView.onGlobalLayout()
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            assertEquals(120, (rootView.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin)

            // Ending animation reconciles cleanly (in Robolectric bottomSpaceView is unshown or 0 overlap)
            rootView.setImeAnimationInProgress(false)
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        } finally {
            activityController.pause().stop().destroy()
            serviceController.destroy()
        }
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.R])
    fun nonFullscreenInsetsDispatch_preservesExistingPaddingWithoutSpuriousReset() {
        val (activityController, serviceController) = createAttachedActivityAndService()
        val activity = activityController.get()
        val rootView = activity.termuxActivityRootView!!

        try {
            val sharedPropsField = TermuxSharedProperties::class.java.getDeclaredField("mSharedProperties")
            sharedPropsField.isAccessible = true
            val sharedProps = sharedPropsField.get(activity.properties)
            val mapField = sharedProps.javaClass.getDeclaredField("mMap")
            mapField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val internalMap = mapField.get(sharedProps) as MutableMap<String, Any>
            val applyFullscreen = TermuxActivity::class.java.getDeclaredMethod("applyFullscreenMode", Boolean::class.javaPrimitiveType)
            applyFullscreen.isAccessible = true

            // Ensure non-fullscreen state regardless of host ~/.termux/termux.properties
            internalMap[TermuxPropertyConstants.KEY_USE_FULLSCREEN] = false
            applyFullscreen.invoke(activity, false)

            // Simulate padding already present while fitsSystemWindows is false so default
            // v.onApplyWindowInsets(insets) leaves padding untouched; any spurious reset to (0,0)
            // in the non-fullscreen listener branch would fail the assertions below.
            rootView.fitsSystemWindows = false
            rootView.setPadding(0, 72, 0, 48)

            val insets = WindowInsets.Builder()
                .setInsets(WindowInsets.Type.statusBars(), Insets.of(0, 72, 0, 0))
                .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, 48))
                .setInsets(WindowInsets.Type.ime(), Insets.of(0, 0, 0, 0))
                .setVisible(WindowInsets.Type.ime(), false)
                .build()

            // Repeated inset dispatches in non-fullscreen mode must NOT zero out fitsSystemWindows padding
            rootView.dispatchApplyWindowInsets(insets)
            assertEquals(72, rootView.paddingTop)
            assertEquals(48, rootView.paddingBottom)

            // Transitioning to fullscreen applies zero cutout/nav padding + IME bottom padding,
            // uses ALWAYS cutout mode on API 30+, disables contrast scrims, and clears stale padding when returning to non-fullscreen
            val cancelRehide = TermuxActivity::class.java.getDeclaredMethod("cancelPendingFullscreenRehideRunnables")
            cancelRehide.isAccessible = true

            internalMap[TermuxPropertyConstants.KEY_USE_FULLSCREEN] = true
            cancelRehide.invoke(activity)
            applyFullscreen.invoke(activity, true)
            assertEquals(
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS,
                activity.window.attributes.layoutInDisplayCutoutMode
            )
            assertFalse(activity.window.isStatusBarContrastEnforced)
            assertFalse(activity.window.isNavigationBarContrastEnforced)
            assertEquals(0, rootView.paddingTop)
            assertEquals(0, rootView.paddingBottom)

            val imeInsets = WindowInsets.Builder()
                .setInsets(WindowInsets.Type.displayCutout(), Insets.of(0, 64, 0, 0))
                .setInsets(WindowInsets.Type.ime(), Insets.of(0, 0, 0, 600))
                .setVisible(WindowInsets.Type.ime(), true)
                .build()
            rootView.dispatchApplyWindowInsets(imeInsets)
            assertEquals(0, rootView.paddingLeft)
            assertEquals(0, rootView.paddingTop)
            assertEquals(0, rootView.paddingRight)
            assertEquals(600, rootView.paddingBottom)

            val hiddenImeInsets = WindowInsets.Builder()
                .setInsets(WindowInsets.Type.displayCutout(), Insets.of(0, 64, 0, 0))
                .setInsets(WindowInsets.Type.ime(), Insets.of(0, 0, 0, 0))
                .setVisible(WindowInsets.Type.ime(), false)
                .build()
            rootView.dispatchApplyWindowInsets(hiddenImeInsets)
            assertEquals(0, rootView.paddingTop)
            assertEquals(0, rootView.paddingBottom)

            // Landscape left notch + bottom cutout + right visible navigation bar stays zero-padded edge-to-edge
            val landscapeCutoutInsets = WindowInsets.Builder()
                .setInsets(WindowInsets.Type.displayCutout(), Insets.of(88, 0, 0, 24))
                .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 126, 0))
                .setVisible(WindowInsets.Type.navigationBars(), true)
                .setInsets(WindowInsets.Type.ime(), Insets.of(0, 0, 0, 0))
                .setVisible(WindowInsets.Type.ime(), false)
                .build()
            rootView.dispatchApplyWindowInsets(landscapeCutoutInsets)
            assertEquals(0, rootView.paddingLeft)
            assertEquals(0, rootView.paddingTop)
            assertEquals(0, rootView.paddingRight)
            assertEquals(0, rootView.paddingBottom)

            // Transition back to non-fullscreen clears stale fullscreen padding cleanly via the listener
            internalMap[TermuxPropertyConstants.KEY_USE_FULLSCREEN] = false
            rootView.dispatchApplyWindowInsets(insets)
            assertEquals(0, rootView.paddingLeft)
            assertEquals(0, rootView.paddingTop)
            assertEquals(0, rootView.paddingRight)
            assertEquals(0, rootView.paddingBottom)

            // applyFullscreenMode(false) restores DEFAULT cutout mode, contrast enforcement, and fitsSystemWindows
            applyFullscreen.invoke(activity, false)
            assertEquals(
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT,
                activity.window.attributes.layoutInDisplayCutoutMode
            )
            assertTrue(activity.window.isNavigationBarContrastEnforced)
        } finally {
            activityController.pause().stop().destroy()
            serviceController.destroy()
        }
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.R])
    fun fullscreenInsetsAndImeOverlap_preserveBottomExtraKeysVisibility() {
        val (activityController, serviceController) = createAttachedActivityAndService()
        val activity = activityController.get()
        val rootView = activity.termuxActivityRootView!!

        try {
            val sharedPropsField = TermuxSharedProperties::class.java.getDeclaredField("mSharedProperties")
            sharedPropsField.isAccessible = true
            val sharedProps = sharedPropsField.get(activity.properties)
            val mapField = sharedProps.javaClass.getDeclaredField("mMap")
            mapField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val internalMap = mapField.get(sharedProps) as MutableMap<String, Any>
            val applyFullscreen = TermuxActivity::class.java.getDeclaredMethod("applyFullscreenMode", Boolean::class.javaPrimitiveType)
            applyFullscreen.isAccessible = true

            val cancelRehide = TermuxActivity::class.java.getDeclaredMethod("cancelPendingFullscreenRehideRunnables")
            cancelRehide.isAccessible = true

            internalMap[TermuxPropertyConstants.KEY_USE_FULLSCREEN] = true
            cancelRehide.invoke(activity)
            applyFullscreen.invoke(activity, true)

            // Navigation bar in fullscreen while IME is hidden reserves zero bottom padding (true edge-to-edge)
            val visibleNavOnly = WindowInsets.Builder()
                .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, 144))
                .setVisible(WindowInsets.Type.navigationBars(), true)
                .setInsets(WindowInsets.Type.ime(), Insets.of(0, 0, 0, 0))
                .setVisible(WindowInsets.Type.ime(), false)
                .build()
            rootView.dispatchApplyWindowInsets(visibleNavOnly)
            assertEquals(0, rootView.paddingBottom)

            // OEM quirk: navigationBars marked visible with zero visible inset but non-zero ignoringVisibility inset
            val oemVisibleNavFallback = WindowInsets.Builder()
                .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, 0))
                .setInsetsIgnoringVisibility(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, 132))
                .setVisible(WindowInsets.Type.navigationBars(), true)
                .setInsets(WindowInsets.Type.ime(), Insets.of(0, 0, 0, 0))
                .setVisible(WindowInsets.Type.ime(), false)
                .build()
            rootView.dispatchApplyWindowInsets(oemVisibleNavFallback)
            assertEquals(0, rootView.paddingBottom)

            // IME + navigationBars uses IME bottom padding
            val imeAndNav = WindowInsets.Builder()
                .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, 144))
                .setVisible(WindowInsets.Type.navigationBars(), true)
                .setInsets(WindowInsets.Type.ime(), Insets.of(0, 0, 0, 600))
                .setVisible(WindowInsets.Type.ime(), true)
                .build()
            rootView.dispatchApplyWindowInsets(imeAndNav)
            assertEquals(600, rootView.paddingBottom)

            // Hidden navigation bar + hidden IME leaves 0 bottom padding
            val hiddenAll = WindowInsets.Builder()
                .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, 0))
                .setVisible(WindowInsets.Type.navigationBars(), false)
                .setInsets(WindowInsets.Type.ime(), Insets.of(0, 0, 0, 0))
                .setVisible(WindowInsets.Type.ime(), false)
                .build()
            rootView.dispatchApplyWindowInsets(hiddenAll)
            assertEquals(0, rootView.paddingBottom)
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()

            val listenerField = TermuxActivity::class.java.getDeclaredField("mIsRootViewGlobalLayoutListenerRegistered")
            listenerField.isAccessible = true
            assertTrue(listenerField.getBoolean(activity))

            // Detach global layout listener before testing postApplyMarginBottom directly so Robolectric's
            // non-IME windowVisibleDisplayFrame doesn't immediately reconcile the synthetic 132px margin back to 0.
            activity.removeTermuxActivityRootViewGlobalLayoutListener()

            // Bottom margin overlap reconciliation in fullscreen: allowed while IME is visible, cleared when hidden
            val postMethod = TermuxActivityRootView::class.java.getDeclaredMethod("postApplyMarginBottom", Int::class.javaPrimitiveType)
            postMethod.isAccessible = true

            rootView.setImeVisible(true)
            postMethod.invoke(rootView, 132)
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            assertEquals(132, (rootView.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin)

            rootView.setImeVisible(false)
            assertEquals(0, (rootView.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin)

            postMethod.invoke(rootView, 132)
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            assertEquals(0, (rootView.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin)
        } finally {
            activityController.pause().stop().destroy()
            serviceController.destroy()
        }
    }

    @Test
    fun computeFullscreenPadding_reservesOnlyImeBottomAndZeroesOtherEdges() {
        assertEquals(Rect(0, 0, 0, 0), TermuxActivityRootView.computeFullscreenPadding(0))
        assertEquals(Rect(0, 0, 0, 620), TermuxActivityRootView.computeFullscreenPadding(620))
        assertEquals(Rect(0, 0, 0, 0), TermuxActivityRootView.computeFullscreenPadding(-50))
    }

    @Test
    fun viewUtilsGetWindowAndViewRects_usesScreenCoordinatesWhenWindowShiftedByNotch() {
        val (activityController, serviceController) = createAttachedActivityAndService()
        val activity = activityController.get()
        try {
            // Simulate a view inside a window shifted down 104px by a notch (screen Y = 1580, window Y = 1476)
            // while visible display frame bottom is 1470 in screen coordinates.
            val syntheticView = object : View(activity) {
                override fun isShown(): Boolean = true
                override fun getWindowVisibleDisplayFrame(outRect: Rect) {
                    outRect.set(0, 104, 1080, 1470)
                }
                override fun getLocationInWindow(outLocation: IntArray) {
                    outLocation[0] = 0
                    outLocation[1] = 1475
                }
                override fun getLocationOnScreen(outLocation: IntArray) {
                    outLocation[0] = 0
                    outLocation[1] = 1579
                }
            }
            syntheticView.layout(0, 0, 1080, 1)

            val rects = ViewUtils.getWindowAndViewRects(syntheticView, 104)!!
            assertEquals(1470, rects[0].bottom)
            assertEquals(1580, rects[1].bottom)
            // Exact overlap is 110px (not 6px as getLocationInWindow would have miscomputed!)
            assertEquals(110, TermuxActivityRootView.computeTargetBottomMargin(0, rects[0].bottom, rects[1].bottom, true, false))
        } finally {
            activityController.pause().stop().destroy()
            serviceController.destroy()
        }
    }

    @Test
    fun stuckImeAnimationFlag_recoversAfterWatchdogTimeout() {
        val (activityController, serviceController) = createAttachedActivityAndService()
        val activity = activityController.get()
        val rootView = activity.termuxActivityRootView!!

        try {
            rootView.setImeVisible(true)
            rootView.setImeAnimationInProgress(true)

            val animField = TermuxActivityRootView::class.java.getDeclaredField("mImeAnimationInProgress")
            animField.isAccessible = true
            assertTrue(animField.getBoolean(rootView))

            // Before timeout: stays suppressed
            ShadowSystemClock.advanceBy(Duration.ofMillis(200))
            rootView.onGlobalLayout()
            assertTrue(animField.getBoolean(rootView))

            // After timeout (> 1000ms without onEnd): recovers automatically
            ShadowSystemClock.advanceBy(Duration.ofMillis(1200))
            rootView.onGlobalLayout()
            assertEquals(false, animField.getBoolean(rootView))
        } finally {
            activityController.pause().stop().destroy()
            serviceController.destroy()
        }
    }

    @Test
    fun stuckImeAnimationFlag_recoversAfterTimeoutOnInsetDispatchWithoutLayoutEvent() {
        val (activityController, serviceController) = createAttachedActivityAndService()
        val activity = activityController.get()
        val rootView = activity.termuxActivityRootView!!

        try {
            rootView.setImeVisible(true)
            rootView.setImeAnimationInProgress(true)

            val animField = TermuxActivityRootView::class.java.getDeclaredField("mImeAnimationInProgress")
            animField.isAccessible = true
            assertTrue(animField.getBoolean(rootView))

            // Even with NO onGlobalLayout() event firing, an inset update after 1000ms must recover
            ShadowSystemClock.advanceBy(Duration.ofMillis(1200))
            rootView.setImeVisible(true)
            assertEquals(false, animField.getBoolean(rootView))
        } finally {
            activityController.pause().stop().destroy()
            serviceController.destroy()
        }
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.R])
    fun setImeVisibleFalse_preservesPhysicalOverflowMarginAndReapplyingFullscreenPreservesCutoutPadding() {
        val (activityController, serviceController) = createAttachedActivityAndService()
        val activity = activityController.get()
        val rootView = activity.termuxActivityRootView!!

        try {
            val sharedPropsField = TermuxSharedProperties::class.java.getDeclaredField("mSharedProperties")
            sharedPropsField.isAccessible = true
            val sharedProps = sharedPropsField.get(activity.properties)
            val mapField = sharedProps.javaClass.getDeclaredField("mMap")
            mapField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val internalMap = mapField.get(sharedProps) as MutableMap<String, Any>
            val applyFullscreen = TermuxActivity::class.java.getDeclaredMethod("applyFullscreenMode", Boolean::class.javaPrimitiveType)
            applyFullscreen.isAccessible = true

            val cancelRehide = TermuxActivity::class.java.getDeclaredMethod("cancelPendingFullscreenRehideRunnables")
            cancelRehide.isAccessible = true

            internalMap[TermuxPropertyConstants.KEY_USE_FULLSCREEN] = true
            cancelRehide.invoke(activity)
            applyFullscreen.invoke(activity, true)

            val cutoutWithImeInsets = WindowInsets.Builder()
                .setInsets(WindowInsets.Type.displayCutout(), Insets.of(0, 96, 0, 0))
                .setInsets(WindowInsets.Type.ime(), Insets.of(0, 0, 0, 600))
                .setVisible(WindowInsets.Type.ime(), true)
                .build()
            rootView.dispatchApplyWindowInsets(cutoutWithImeInsets)
            assertEquals(0, rootView.paddingTop)
            assertEquals(600, rootView.paddingBottom)

            // Re-applying fullscreen while IME is open preserves active IME bottom padding and keeps paddingTop at 0
            applyFullscreen.invoke(activity, true)
            assertEquals(0, rootView.paddingTop)
            assertEquals(600, rootView.paddingBottom)

            // Test physical display overflow preservation in setImeVisible(false) using a detached root view
            // inside a parent whose screen bottom overflows the maximum display height by 104px.
            val maxDisplayBottom = ViewUtils.getDisplaySize(activity, false).y
            assertTrue(maxDisplayBottom > 0)

            val shiftedParent = object : FrameLayout(activity) {
                override fun getLocationOnScreen(outLocation: IntArray) {
                    outLocation[0] = 0
                    outLocation[1] = 104
                }
            }
            shiftedParent.layout(0, 0, 1080, maxDisplayBottom)

            val testRoot = TermuxActivityRootView(activity)
            testRoot.setActivity(activity)
            testRoot.layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            shiftedParent.addView(testRoot)

            // With paddingBottom = 0, setImeVisible(false) preserves the 104px physical overflow margin
            testRoot.setPadding(0, 0, 0, 0)
            testRoot.setImeVisible(false)
            assertEquals(104, (testRoot.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin)

            // With paddingBottom = 48, setImeVisible(false) reconciles to 56px without double-counting
            testRoot.setPadding(0, 0, 0, 48)
            testRoot.setImeVisible(false)
            assertEquals(56, (testRoot.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin)

            // With paddingBottom = 132 (>= 104), setImeVisible(false) clears margin to 0
            testRoot.setPadding(0, 0, 0, 132)
            testRoot.setImeVisible(false)
            assertEquals(0, (testRoot.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin)
        } finally {
            activityController.pause().stop().destroy()
            serviceController.destroy()
        }
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.Q])
    @Suppress("DEPRECATION")
    fun preApi30FullscreenInsets_respectsCutoutAndSystemWindowImeFallback() {
        val (activityController, serviceController) = createAttachedActivityAndService()
        val activity = activityController.get()
        val rootView = activity.termuxActivityRootView!!

        try {
            val sharedPropsField = TermuxSharedProperties::class.java.getDeclaredField("mSharedProperties")
            sharedPropsField.isAccessible = true
            val sharedProps = sharedPropsField.get(activity.properties)
            val mapField = sharedProps.javaClass.getDeclaredField("mMap")
            mapField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val internalMap = mapField.get(sharedProps) as MutableMap<String, Any>
            val applyFullscreen = TermuxActivity::class.java.getDeclaredMethod("applyFullscreenMode", Boolean::class.javaPrimitiveType)
            applyFullscreen.isAccessible = true

            internalMap[TermuxPropertyConstants.KEY_USE_FULLSCREEN] = true
            internalMap[TermuxPropertyConstants.KEY_USE_FULLSCREEN_WORKAROUND] = true
            applyFullscreen.invoke(activity, true)
            assertEquals(
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES,
                activity.window.attributes.layoutInDisplayCutoutMode
            )
            assertFalse(activity.window.isStatusBarContrastEnforced)
            assertFalse(activity.window.isNavigationBarContrastEnforced)
            // Enabling fullscreen at runtime on API < 30 attaches FullScreenWorkAround when enabled in properties
            assertEquals(true, rootView.getTag(R.id.termux_fullscreen_workaround_applied))

            val notchCutout = DisplayCutout(
                Insets.of(0, 88, 0, 0),
                null,
                Rect(440, 0, 640, 88),
                null,
                null
            )

            // API 29 with top notch + keyboard hidden: stable nav bar = 120px, systemWindowInsetBottom = 120px -> top=0, bottom=0
            val hiddenIme = WindowInsets.Builder()
                .setDisplayCutout(notchCutout)
                .setStableInsets(Insets.of(0, 88, 0, 120))
                .setSystemWindowInsets(Insets.of(0, 88, 0, 120))
                .build()
            rootView.dispatchApplyWindowInsets(hiddenIme)
            assertEquals(0, rootView.paddingTop)
            assertEquals(0, rootView.paddingBottom)

            // API 29 with top notch + keyboard open: systemWindowInsetBottom = 680px (> navBarHeight 120px) -> top=0, bottom=680
            val openIme = WindowInsets.Builder()
                .setDisplayCutout(notchCutout)
                .setStableInsets(Insets.of(0, 88, 0, 120))
                .setSystemWindowInsets(Insets.of(0, 88, 0, 680))
                .build()
            rootView.dispatchApplyWindowInsets(openIme)
            assertEquals(0, rootView.paddingTop)
            assertEquals(680, rootView.paddingBottom)
        } finally {
            activityController.pause().stop().destroy()
            serviceController.destroy()
        }
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.Q])
    @Suppress("DEPRECATION")
    fun preApi30FullscreenInsets_nullCutoutClearsPaddingEvenWhenRootWindowInsetsHasStaleCutout() {
        val (activityController, serviceController) = createAttachedActivityAndService()
        val activity = activityController.get()
        val rootView = activity.termuxActivityRootView!!

        try {
            val sharedPropsField = TermuxSharedProperties::class.java.getDeclaredField("mSharedProperties")
            sharedPropsField.isAccessible = true
            val sharedProps = sharedPropsField.get(activity.properties)
            val mapField = sharedProps.javaClass.getDeclaredField("mMap")
            mapField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val internalMap = mapField.get(sharedProps) as MutableMap<String, Any>
            val applyFullscreen = TermuxActivity::class.java.getDeclaredMethod("applyFullscreenMode", Boolean::class.javaPrimitiveType)
            applyFullscreen.isAccessible = true

            val cancelRehide = TermuxActivity::class.java.getDeclaredMethod("cancelPendingFullscreenRehideRunnables")
            cancelRehide.isAccessible = true

            internalMap[TermuxPropertyConstants.KEY_USE_FULLSCREEN] = true
            cancelRehide.invoke(activity)
            applyFullscreen.invoke(activity, true)

            val notchCutout = DisplayCutout(
                Insets.of(0, 88, 0, 0),
                null,
                Rect(440, 0, 640, 88),
                null,
                null
            )
            val withCutout = WindowInsets.Builder()
                .setDisplayCutout(notchCutout)
                .setStableInsets(Insets.of(0, 88, 0, 120))
                .setSystemWindowInsets(Insets.of(0, 88, 0, 120))
                .build()
            rootView.dispatchApplyWindowInsets(withCutout)
            assertEquals(0, rootView.paddingTop)
            assertEquals(0, rootView.paddingBottom)

            // Seed stale rootWindowInsets containing the previous notch cutout (as happens on API 28-29
            // when a subsequent WindowInsets dispatch has its cutout consumed or cleared after rotation/letterbox).
            val attachInfoField = View::class.java.getDeclaredField("mAttachInfo")
            attachInfoField.isAccessible = true
            val attachInfo = attachInfoField.get(rootView)!!
            val viewRootImplField = attachInfo.javaClass.getDeclaredField("mViewRootImpl")
            viewRootImplField.isAccessible = true
            val viewRootImpl = viewRootImplField.get(attachInfo)!!
            val lastWindowInsetsField = viewRootImpl.javaClass.getDeclaredField("mLastWindowInsets")
            lastWindowInsetsField.isAccessible = true
            lastWindowInsetsField.set(viewRootImpl, withCutout)
            assertEquals(88, rootView.rootWindowInsets?.displayCutout?.safeInsetTop)

            // Subsequent null-cutout WindowInsets must clear paddingTop back to 0 instead of reading stale rootWindowInsets
            val clearedCutout = WindowInsets.Builder()
                .setDisplayCutout(null)
                .setStableInsets(Insets.of(0, 0, 0, 120))
                .setSystemWindowInsets(Insets.of(0, 0, 0, 120))
                .build()
            rootView.dispatchApplyWindowInsets(clearedCutout)
            assertEquals(0, rootView.paddingLeft)
            assertEquals(0, rootView.paddingTop)
            assertEquals(0, rootView.paddingRight)
            assertEquals(0, rootView.paddingBottom)

            // With IME open and null cutout, paddingTop must stay 0 while IME paddingBottom applies
            val clearedCutoutWithIme = WindowInsets.Builder()
                .setDisplayCutout(null)
                .setStableInsets(Insets.of(0, 0, 0, 120))
                .setSystemWindowInsets(Insets.of(0, 0, 0, 680))
                .build()
            rootView.dispatchApplyWindowInsets(clearedCutoutWithIme)
            assertEquals(0, rootView.paddingTop)
            assertEquals(680, rootView.paddingBottom)

            // Landscape rotation with nav bar moved to right (stableBottom=0) must update navBarHeight to 0
            // even while stale mRootWindowInsets still holds portrait stableBottom=120.
            val landscapeNullCutout = WindowInsets.Builder()
                .setDisplayCutout(null)
                .setStableInsets(Insets.of(0, 0, 120, 0))
                .setSystemWindowInsets(Insets.of(0, 0, 120, 0))
                .build()
            rootView.dispatchApplyWindowInsets(landscapeNullCutout)
            assertEquals(0, activity.navBarHeight)
            assertEquals(0, rootView.paddingTop)
            assertEquals(0, rootView.paddingBottom)
        } finally {
            activityController.pause().stop().destroy()
            serviceController.destroy()
        }
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.Q])
    fun fullScreenWorkAround_runtimeCallback_avoidsDoubleShrinkAndRestoresMatchParentWhenPaddingArrivesOrFullscreenExits() {
        val (activityController, serviceController) = createAttachedActivityAndService()
        val activity = activityController.get()

        try {
            val sharedPropsField = TermuxSharedProperties::class.java.getDeclaredField("mSharedProperties")
            sharedPropsField.isAccessible = true
            val sharedProps = sharedPropsField.get(activity.properties)
            val mapField = sharedProps.javaClass.getDeclaredField("mMap")
            mapField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val internalMap = mapField.get(sharedProps) as MutableMap<String, Any>
            internalMap[TermuxPropertyConstants.KEY_USE_FULLSCREEN] = true
            internalMap[TermuxPropertyConstants.KEY_USE_FULLSCREEN_WORKAROUND] = true

            var simulatedVisibleBottom = 1600
            val container = object : FrameLayout(activity) {
                override fun getLocationOnScreen(outLocation: IntArray) {
                    outLocation[0] = 0
                    outLocation[1] = 0
                }
            }
            container.layout(0, 0, 1080, 2400)

            val syntheticChild = object : View(activity) {
                override fun isAttachedToWindow(): Boolean = true
                override fun getWindowVisibleDisplayFrame(outRect: Rect) {
                    // 104px top notch + 800px IME at bottom
                    outRect.set(0, 104, 1080, simulatedVisibleBottom)
                }
            }
            syntheticChild.layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            container.addView(syntheticChild)

            val ctor = com.termux.app.terminal.io.FullScreenWorkAround::class.java
                .getDeclaredConstructor(TermuxActivity::class.java, View::class.java)
            ctor.isAccessible = true
            val workaround = ctor.newInstance(activity, syntheticChild)
            val resizeMethod = com.termux.app.terminal.io.FullScreenWorkAround::class.java
                .getDeclaredMethod("possiblyResizeChildOfContent")
            resizeMethod.isAccessible = true

            // Step 1: IME open (bottom=1600), paddingBottom=0 -> shrinks child height to 1600
            syntheticChild.setPadding(0, 104, 0, 0)
            resizeMethod.invoke(workaround)
            assertEquals(1600, syntheticChild.layoutParams.height)

            // Step 2: WindowInsets later sets paddingBottom=800 while mVisibleRect stays unchanged at (0,104,1080,1600)
            // MUST restore MATCH_PARENT instead of getting stuck double-shrunk!
            syntheticChild.setPadding(0, 104, 0, 800)
            resizeMethod.invoke(workaround)
            assertEquals(ViewGroup.LayoutParams.MATCH_PARENT, syntheticChild.layoutParams.height)

            // Step 3: Partial paddingBottom=680 (120px suggestion bar missing) -> shrinks to 2280 (2280 - 680 = 1600)
            syntheticChild.setPadding(0, 104, 0, 680)
            resizeMethod.invoke(workaround)
            assertEquals(2280, syntheticChild.layoutParams.height)

            // Step 4: Disabling use-fullscreen-workaround at runtime while still fullscreen restores MATCH_PARENT
            internalMap[TermuxPropertyConstants.KEY_USE_FULLSCREEN_WORKAROUND] = false
            resizeMethod.invoke(workaround)
            assertEquals(ViewGroup.LayoutParams.MATCH_PARENT, syntheticChild.layoutParams.height)

            // Step 5: Re-enabling workaround and replacing LayoutParams instance dynamically updates the live LayoutParams
            internalMap[TermuxPropertyConstants.KEY_USE_FULLSCREEN_WORKAROUND] = true
            val replacedParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            syntheticChild.layoutParams = replacedParams
            syntheticChild.setPadding(0, 104, 0, 0)
            resizeMethod.invoke(workaround)
            assertEquals(1600, replacedParams.height)
            assertEquals(1600, syntheticChild.layoutParams.height)

            // Step 6: Exiting fullscreen restores MATCH_PARENT immediately
            internalMap[TermuxPropertyConstants.KEY_USE_FULLSCREEN] = false
            resizeMethod.invoke(workaround)
            assertEquals(ViewGroup.LayoutParams.MATCH_PARENT, syntheticChild.layoutParams.height)

            // Step 7: Re-entering fullscreen with IME hidden (visibleBottom=2400) keeps MATCH_PARENT
            internalMap[TermuxPropertyConstants.KEY_USE_FULLSCREEN] = true
            simulatedVisibleBottom = 2400
            syntheticChild.setPadding(0, 104, 0, 0)
            resizeMethod.invoke(workaround)
            assertEquals(ViewGroup.LayoutParams.MATCH_PARENT, syntheticChild.layoutParams.height)
        } finally {
            activityController.pause().stop().destroy()
            serviceController.destroy()
        }
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.O])
    @Suppress("DEPRECATION")
    fun api26FullscreenInsets_noCutoutApiHandlesImeAndConsumesInsetsCleanly() {
        val (activityController, serviceController) = createAttachedActivityAndService()
        val activity = activityController.get()
        val rootView = activity.termuxActivityRootView!!

        try {
            val sharedPropsField = TermuxSharedProperties::class.java.getDeclaredField("mSharedProperties")
            sharedPropsField.isAccessible = true
            val sharedProps = sharedPropsField.get(activity.properties)
            val mapField = sharedProps.javaClass.getDeclaredField("mMap")
            mapField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val internalMap = mapField.get(sharedProps) as MutableMap<String, Any>
            val applyFullscreen = TermuxActivity::class.java.getDeclaredMethod("applyFullscreenMode", Boolean::class.javaPrimitiveType)
            applyFullscreen.isAccessible = true

            val cancelRehide = TermuxActivity::class.java.getDeclaredMethod("cancelPendingFullscreenRehideRunnables")
            cancelRehide.isAccessible = true

            internalMap[TermuxPropertyConstants.KEY_USE_FULLSCREEN] = true
            cancelRehide.invoke(activity)
            applyFullscreen.invoke(activity, true)

            val openIme = androidx.core.view.WindowInsetsCompat.Builder()
                .setSystemWindowInsets(androidx.core.graphics.Insets.of(0, 72, 0, 640))
                .build()
                .toWindowInsets()!!
            val returned = rootView.dispatchApplyWindowInsets(openIme)
            assertEquals(0, rootView.paddingLeft)
            assertEquals(0, rootView.paddingTop)
            assertEquals(0, rootView.paddingRight)
            assertEquals(640, rootView.paddingBottom)
            assertEquals(0, returned.systemWindowInsetBottom)

            val hiddenIme = androidx.core.view.WindowInsetsCompat.Builder()
                .setSystemWindowInsets(androidx.core.graphics.Insets.of(0, 72, 0, 0))
                .build()
                .toWindowInsets()!!
            rootView.dispatchApplyWindowInsets(hiddenIme)
            assertEquals(0, rootView.paddingTop)
            assertEquals(0, rootView.paddingBottom)
        } finally {
            activityController.pause().stop().destroy()
            serviceController.destroy()
        }
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.P])
    @Suppress("DEPRECATION")
    fun api28FullscreenInsets_appliesCutoutAndClearsOnNullCutoutWithStaleRootInsets() {
        val (activityController, serviceController) = createAttachedActivityAndService()
        val activity = activityController.get()
        val rootView = activity.termuxActivityRootView!!

        try {
            val sharedPropsField = TermuxSharedProperties::class.java.getDeclaredField("mSharedProperties")
            sharedPropsField.isAccessible = true
            val sharedProps = sharedPropsField.get(activity.properties)
            val mapField = sharedProps.javaClass.getDeclaredField("mMap")
            mapField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val internalMap = mapField.get(sharedProps) as MutableMap<String, Any>
            val applyFullscreen = TermuxActivity::class.java.getDeclaredMethod("applyFullscreenMode", Boolean::class.javaPrimitiveType)
            applyFullscreen.isAccessible = true

            val cancelRehide = TermuxActivity::class.java.getDeclaredMethod("cancelPendingFullscreenRehideRunnables")
            cancelRehide.isAccessible = true

            internalMap[TermuxPropertyConstants.KEY_USE_FULLSCREEN] = true
            cancelRehide.invoke(activity)
            applyFullscreen.invoke(activity, true)
            assertEquals(
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES,
                activity.window.attributes.layoutInDisplayCutoutMode
            )

            val ctor = WindowInsets::class.java.getDeclaredConstructor(
                Rect::class.java,
                Rect::class.java,
                Rect::class.java,
                Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType,
                DisplayCutout::class.java
            )
            ctor.isAccessible = true

            val notchCutout = DisplayCutout(Rect(0, 84, 0, 0), listOf(Rect(440, 0, 640, 84)))
            val withCutout = ctor.newInstance(
                Rect(0, 84, 0, 120),
                Rect(0, 0, 0, 0),
                Rect(0, 84, 0, 120),
                false,
                false,
                notchCutout
            )
            rootView.dispatchApplyWindowInsets(withCutout)
            assertEquals(0, rootView.paddingTop)
            assertEquals(0, rootView.paddingBottom)

            // Seed stale rootWindowInsets on API 28
            val attachInfoField = View::class.java.getDeclaredField("mAttachInfo")
            attachInfoField.isAccessible = true
            val attachInfo = attachInfoField.get(rootView)!!
            val viewRootImplField = attachInfo.javaClass.getDeclaredField("mViewRootImpl")
            viewRootImplField.isAccessible = true
            val viewRootImpl = viewRootImplField.get(attachInfo)!!
            val lastWindowInsetsField = viewRootImpl.javaClass.getDeclaredField("mLastWindowInsets")
            lastWindowInsetsField.isAccessible = true
            lastWindowInsetsField.set(viewRootImpl, withCutout)
            assertEquals(84, rootView.rootWindowInsets?.displayCutout?.safeInsetTop)

            // Subsequent null-cutout WindowInsets clears paddingTop back to 0 even with stale rootWindowInsets
            val clearedCutout = ctor.newInstance(
                Rect(0, 0, 0, 120),
                Rect(0, 0, 0, 0),
                Rect(0, 0, 0, 120),
                false,
                false,
                null
            )
            val returned = rootView.dispatchApplyWindowInsets(clearedCutout)
            assertEquals(0, rootView.paddingTop)
            assertEquals(0, rootView.paddingBottom)
            assertEquals(0, returned.systemWindowInsetBottom)
        } finally {
            activityController.pause().stop().destroy()
            serviceController.destroy()
        }
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.R])
    fun fullscreenReappliesSystemBarsOnUnexpectedStatusBarAndToolbarPageSwitches() {
        val (activityController, serviceController) = createAttachedActivityAndService()
        val activity = activityController.get()
        val rootView = activity.termuxActivityRootView!!

        try {
            val sharedPropsField = TermuxSharedProperties::class.java.getDeclaredField("mSharedProperties")
            sharedPropsField.isAccessible = true
            val sharedProps = sharedPropsField.get(activity.properties)
            val mapField = sharedProps.javaClass.getDeclaredField("mMap")
            mapField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val internalMap = mapField.get(sharedProps) as MutableMap<String, Any>
            val applyFullscreen = TermuxActivity::class.java.getDeclaredMethod("applyFullscreenMode", Boolean::class.javaPrimitiveType)
            applyFullscreen.isAccessible = true
            val rehideUptimeField = TermuxActivity::class.java.getDeclaredField("mLastFullscreenRehideUptimeMs")
            rehideUptimeField.isAccessible = true
            val pendingRehideField = TermuxActivity::class.java.getDeclaredField("mPendingFullscreenRehideRunnable")
            pendingRehideField.isAccessible = true

            val cancelRehide = TermuxActivity::class.java.getDeclaredMethod("cancelPendingFullscreenRehideRunnables")
            cancelRehide.isAccessible = true

            internalMap[TermuxPropertyConstants.KEY_USE_FULLSCREEN] = true
            cancelRehide.invoke(activity)
            applyFullscreen.invoke(activity, true)
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()

            // Simulate status bar re-appearing while IME opens (toolbar focus/input handoff)
            rootView.fitsSystemWindows = true
            val driftedLp = activity.window.attributes
            driftedLp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
            activity.window.attributes = driftedLp

            val statusBarAndIme = WindowInsets.Builder()
                .setInsets(WindowInsets.Type.statusBars(), Insets.of(0, 96, 0, 0))
                .setVisible(WindowInsets.Type.statusBars(), true)
                .setInsets(WindowInsets.Type.ime(), Insets.of(0, 0, 0, 600))
                .setVisible(WindowInsets.Type.ime(), true)
                .build()
            rootView.dispatchApplyWindowInsets(statusBarAndIme)
            assertTrue(pendingRehideField.get(activity) != null)
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()

            assertFalse(rootView.fitsSystemWindows)
            assertEquals(
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS,
                activity.window.attributes.layoutInDisplayCutoutMode
            )
            val firstRehideUptime = rehideUptimeField.getLong(activity)
            assertTrue(firstRehideUptime > 0L)
            assertNull(pendingRehideField.get(activity))

            // Establish active IME + hidden status bar without scheduling rehide
            val hiddenStatusBarWithIme = WindowInsets.Builder()
                .setInsets(WindowInsets.Type.statusBars(), Insets.of(0, 0, 0, 0))
                .setVisible(WindowInsets.Type.statusBars(), false)
                .setInsets(WindowInsets.Type.ime(), Insets.of(0, 0, 0, 600))
                .setVisible(WindowInsets.Type.ime(), true)
                .build()
            rootView.dispatchApplyWindowInsets(hiddenStatusBarWithIme)
            assertNull(pendingRehideField.get(activity))

            // Rapid false -> true transition within cooldown (< 250ms) respects cooldown and does not schedule rehide
            ShadowSystemClock.advanceBy(Duration.ofMillis(50))
            rootView.dispatchApplyWindowInsets(statusBarAndIme)
            assertNull(pendingRehideField.get(activity))
            assertEquals(firstRehideUptime, rehideUptimeField.getLong(activity))

            // After cooldown (>= 250ms), a statusBar-visible dispatch that was suppressed during cooldown
            // is no longer deadlocked and re-enforces fullscreen.
            ShadowSystemClock.advanceBy(Duration.ofMillis(300))
            rootView.dispatchApplyWindowInsets(statusBarAndIme)
            assertTrue(pendingRehideField.get(activity) != null)
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            assertTrue(rehideUptimeField.getLong(activity) > firstRehideUptime)

            // After cooldown (>= 250ms), a false -> true transition while IME stays open re-enforces fullscreen
            ShadowSystemClock.advanceBy(Duration.ofMillis(300))
            val cooldownDriftLp = activity.window.attributes
            cooldownDriftLp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
            activity.window.attributes = cooldownDriftLp
            rootView.dispatchApplyWindowInsets(hiddenStatusBarWithIme)
            rootView.dispatchApplyWindowInsets(statusBarAndIme)
            assertTrue(pendingRehideField.get(activity) != null)
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            assertEquals(
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS,
                activity.window.attributes.layoutInDisplayCutoutMode
            )
            assertTrue(rehideUptimeField.getLong(activity) > firstRehideUptime)

            // Toolbar page switches (Extra Keys <-> Smart Composer) re-enforce fullscreen
            val pager = activity.terminalToolbarViewPager!!
            val pageChangeListener = TerminalToolbarViewPager.OnPageChangeListener(activity, pager)

            rootView.fitsSystemWindows = true
            val driftComposerLp = activity.window.attributes
            driftComposerLp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
            activity.window.attributes = driftComposerLp
            pageChangeListener.onPageSelected(1)
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            assertFalse(rootView.fitsSystemWindows)
            assertEquals(
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS,
                activity.window.attributes.layoutInDisplayCutoutMode
            )

            rootView.fitsSystemWindows = true
            val driftExtraKeysLp = activity.window.attributes
            driftExtraKeysLp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
            activity.window.attributes = driftExtraKeysLp
            pageChangeListener.onPageSelected(0)
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            assertFalse(rootView.fitsSystemWindows)
            assertEquals(
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS,
                activity.window.attributes.layoutInDisplayCutoutMode
            )

            // Unfocused window suppresses pending rehides; regaining focus restores fullscreen immediately
            activity.onWindowFocusChanged(false)
            rootView.fitsSystemWindows = true
            activity.reapplyFullscreenSystemBarsIfNeeded(true)
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            assertTrue(rootView.fitsSystemWindows)

            activity.onWindowFocusChanged(true)
            assertFalse(rootView.fitsSystemWindows)
            assertEquals(
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS,
                activity.window.attributes.layoutInDisplayCutoutMode
            )
        } finally {
            activityController.pause().stop().destroy()
            serviceController.destroy()
        }
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.R])
    fun setImeInsetsTrue_preservesPhysicalOverflowMarginWithoutClobberingGboardMargin() {
        val (activityController, serviceController) = createAttachedActivityAndService()
        val activity = activityController.get()

        try {
            val maxDisplayBottom = ViewUtils.getDisplaySize(activity, false).y
            assertTrue(maxDisplayBottom > 0)

            val shiftedParent = object : FrameLayout(activity) {
                override fun getLocationOnScreen(outLocation: IntArray) {
                    outLocation[0] = 0
                    outLocation[1] = 104
                }
            }
            shiftedParent.layout(0, 0, 1080, maxDisplayBottom)

            val testRoot = TermuxActivityRootView(activity)
            testRoot.setActivity(activity)
            testRoot.layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            shiftedParent.addView(testRoot)

            // Active IME bottom padding (600px) must NOT cancel the 104px physical display overflow
            testRoot.setPadding(0, 0, 0, 600)
            testRoot.setImeInsets(true, 600)
            assertEquals(104, (testRoot.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin)

            // Unshifted parent with larger existing Gboard margin (176px) must NOT shrink when IME opens
            val unshiftedParent = object : FrameLayout(activity) {
                override fun getLocationOnScreen(outLocation: IntArray) {
                    outLocation[0] = 0
                    outLocation[1] = 0
                }
            }
            unshiftedParent.layout(0, 0, 1080, maxDisplayBottom)

            val gboardRoot = TermuxActivityRootView(activity)
            gboardRoot.setActivity(activity)
            val lp = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            lp.setMargins(0, 0, 0, 176)
            gboardRoot.layoutParams = lp
            unshiftedParent.addView(gboardRoot)

            gboardRoot.setPadding(0, 0, 0, 600)
            gboardRoot.setImeInsets(true, 600)
            assertEquals(176, (gboardRoot.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin)
        } finally {
            activityController.pause().stop().destroy()
            serviceController.destroy()
        }
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.R])
    fun imeAnimationStateToggle_tracksProgressAndMaintainsFullscreenWindowAttributes() {
        val (activityController, serviceController) = createAttachedActivityAndService()
        val activity = activityController.get()
        val rootView = activity.termuxActivityRootView!!

        try {
            val sharedPropsField = TermuxSharedProperties::class.java.getDeclaredField("mSharedProperties")
            sharedPropsField.isAccessible = true
            val sharedProps = sharedPropsField.get(activity.properties)
            val mapField = sharedProps.javaClass.getDeclaredField("mMap")
            mapField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val internalMap = mapField.get(sharedProps) as MutableMap<String, Any>
            val applyFullscreen = TermuxActivity::class.java.getDeclaredMethod("applyFullscreenMode", Boolean::class.javaPrimitiveType)
            applyFullscreen.isAccessible = true

            val cancelRehide = TermuxActivity::class.java.getDeclaredMethod("cancelPendingFullscreenRehideRunnables")
            cancelRehide.isAccessible = true

            internalMap[TermuxPropertyConstants.KEY_USE_FULLSCREEN] = true
            cancelRehide.invoke(activity)
            applyFullscreen.invoke(activity, true)
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()

            assertFalse(rootView.isImeAnimationInProgress)
            assertEquals(android.graphics.Color.TRANSPARENT, activity.window.statusBarColor)

            rootView.setImeAnimationInProgress(true)
            assertTrue(rootView.isImeAnimationInProgress)

            rootView.setImeAnimationInProgress(false)
            assertFalse(rootView.isImeAnimationInProgress)
            assertFalse(rootView.fitsSystemWindows)
            assertEquals(
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS,
                activity.window.attributes.layoutInDisplayCutoutMode
            )
            assertEquals(android.graphics.Color.TRANSPARENT, activity.window.statusBarColor)
        } finally {
            activityController.pause().stop().destroy()
            serviceController.destroy()
        }
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.R])
    fun fullscreenImeHidden_clearsStaleContentPaddingAndSchedulesRehideAndReconcilesOverflow() {
        val (activityController, serviceController) = createAttachedActivityAndService()
        val activity = activityController.get()
        val rootView = activity.termuxActivityRootView!!

        try {
            val sharedPropsField = TermuxSharedProperties::class.java.getDeclaredField("mSharedProperties")
            sharedPropsField.isAccessible = true
            val sharedProps = sharedPropsField.get(activity.properties)
            val mapField = sharedProps.javaClass.getDeclaredField("mMap")
            mapField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val internalMap = mapField.get(sharedProps) as MutableMap<String, Any>
            val applyFullscreen = TermuxActivity::class.java.getDeclaredMethod("applyFullscreenMode", Boolean::class.javaPrimitiveType)
            applyFullscreen.isAccessible = true
            val hideSystemBars = TermuxActivity::class.java.getDeclaredMethod("hideSystemBarsForFullscreen")
            hideSystemBars.isAccessible = true
            val pendingRehideField = TermuxActivity::class.java.getDeclaredField("mPendingFullscreenRehideRunnable")
            pendingRehideField.isAccessible = true
            val pendingFollowupField = TermuxActivity::class.java.getDeclaredField("mPendingFullscreenFollowupRehideRunnable")
            pendingFollowupField.isAccessible = true

            val cancelRehide = TermuxActivity::class.java.getDeclaredMethod("cancelPendingFullscreenRehideRunnables")
            cancelRehide.isAccessible = true

            internalMap[TermuxPropertyConstants.KEY_USE_FULLSCREEN] = true
            cancelRehide.invoke(activity)
            applyFullscreen.invoke(activity, true)
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()

            // Simulate stale top padding left on android.R.id.content by an OEM ROM after IME hides
            val contentParent = activity.findViewById<ViewGroup>(android.R.id.content)
            contentParent.setPadding(0, 108, 0, 0)
            assertEquals(108, contentParent.paddingTop)

            hideSystemBars.invoke(activity)
            assertEquals(0, contentParent.paddingTop)

            // Follow-up rehide schedules cleanly and clears after delay
            activity.reapplyFullscreenSystemBarsIfNeeded(true)
            assertTrue(pendingFollowupField.get(activity) != null)
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            assertNull(pendingFollowupField.get(activity))

            // Simulate delayed OEM window shift appearing after setImeInsets(false, 0)
            val maxDisplayBottom = com.termux.shared.view.ViewUtils.getDisplaySize(activity, false).y
            var shiftedTop = 0
            val shiftedParent = object : FrameLayout(activity) {
                override fun getLocationOnScreen(outLocation: IntArray) {
                    outLocation[0] = 0
                    outLocation[1] = shiftedTop
                }
            }
            shiftedParent.layout(0, 0, 1080, maxDisplayBottom)
            val testRoot = TermuxActivityRootView(activity).apply {
                setActivity(activity)
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
            shiftedParent.addView(testRoot)
            contentParent.addView(shiftedParent)
            try {
                testRoot.setImeInsets(false, 0)
                assertEquals(0, (testRoot.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin)

                // Shift happens before the posted reconciliation runs
                shiftedTop = 104
                ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
                assertEquals(104, (testRoot.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin)
            } finally {
                contentParent.removeView(shiftedParent)
            }
        } finally {
            activityController.pause().stop().destroy()
            serviceController.destroy()
        }
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.R])
    fun api35Fullscreen_focusRegainSchedulesFollowupAndImeAnimationSkipsRedundantReapply() {
        val (activityController, serviceController) = createAttachedActivityAndService()
        val activity = activityController.get()
        val originalSdkInt = Build.VERSION.SDK_INT

        try {
            org.robolectric.util.ReflectionHelpers.setStaticField(
                Build.VERSION::class.java,
                "SDK_INT",
                Build.VERSION_CODES.VANILLA_ICE_CREAM
            )
            val sharedPropsField = TermuxSharedProperties::class.java.getDeclaredField("mSharedProperties")
            sharedPropsField.isAccessible = true
            val sharedProps = sharedPropsField.get(activity.properties)
            val mapField = sharedProps.javaClass.getDeclaredField("mMap")
            mapField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val internalMap = mapField.get(sharedProps) as MutableMap<String, Any>
            val applyFullscreen = TermuxActivity::class.java.getDeclaredMethod("applyFullscreenMode", Boolean::class.javaPrimitiveType)
            applyFullscreen.isAccessible = true
            val pendingRehideField = TermuxActivity::class.java.getDeclaredField("mPendingFullscreenRehideRunnable")
            pendingRehideField.isAccessible = true
            val pendingFollowupField = TermuxActivity::class.java.getDeclaredField("mPendingFullscreenFollowupRehideRunnable")
            pendingFollowupField.isAccessible = true
            val lastRehideUptimeField = TermuxActivity::class.java.getDeclaredField("mLastFullscreenRehideUptimeMs")
            lastRehideUptimeField.isAccessible = true
            val lastStrategyField = TermuxActivity::class.java.getDeclaredField("mLastAppliedSystemBarStrategy")
            lastStrategyField.isAccessible = true

            val cancelRehide = TermuxActivity::class.java.getDeclaredMethod("cancelPendingFullscreenRehideRunnables")
            cancelRehide.isAccessible = true

            internalMap[TermuxPropertyConstants.KEY_USE_FULLSCREEN] = true
            cancelRehide.invoke(activity)
            applyFullscreen.invoke(activity, true)

            // API 35+ starts directly in KEEP_STATUS_BAR_TRANSPARENT (no HIDE_ALL black bar before IME opens)
            assertEquals(
                FullscreenInsetsPolicy.SystemBarStrategy.KEEP_STATUS_BAR_TRANSPARENT,
                lastStrategyField.get(activity)
            )
            val sentinelTime = 123456L
            lastRehideUptimeField.setLong(activity, sentinelTime)

            // IME animation start must NOT re-issue hideSystemBarsForFullscreen() or toggle strategy
            activity.onFullscreenImeAnimationStateChanged(true)
            assertEquals(
                FullscreenInsetsPolicy.SystemBarStrategy.KEEP_STATUS_BAR_TRANSPARENT,
                lastStrategyField.get(activity)
            )
            assertEquals(sentinelTime, lastRehideUptimeField.getLong(activity))
            assertNull(pendingFollowupField.get(activity))

            // IME animation end while hidden must stay in KEEP_STATUS_BAR_TRANSPARENT without re-hide or follow-up
            activity.onFullscreenImeAnimationStateChanged(false)
            assertEquals(
                FullscreenInsetsPolicy.SystemBarStrategy.KEEP_STATUS_BAR_TRANSPARENT,
                lastStrategyField.get(activity)
            )
            assertEquals(sentinelTime, lastRehideUptimeField.getLong(activity))
            assertNull(pendingFollowupField.get(activity))

            // Starting a second IME animation stays in KEEP_STATUS_BAR_TRANSPARENT with zero re-apply
            activity.onFullscreenImeAnimationStateChanged(true)
            assertEquals(
                FullscreenInsetsPolicy.SystemBarStrategy.KEEP_STATUS_BAR_TRANSPARENT,
                lastStrategyField.get(activity)
            )
            assertEquals(sentinelTime, lastRehideUptimeField.getLong(activity))

            // Drain any pending Robolectric API 30 looper tasks safely before focus-loss assertions
            org.robolectric.util.ReflectionHelpers.setStaticField(
                Build.VERSION::class.java,
                "SDK_INT",
                originalSdkInt
            )
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            org.robolectric.util.ReflectionHelpers.setStaticField(
                Build.VERSION::class.java,
                "SDK_INT",
                Build.VERSION_CODES.VANILLA_ICE_CREAM
            )

            // Losing and regaining focus after minimize clears stale state and re-hides immediately without duplicate follow-up
            activity.onWindowFocusChanged(false)
            assertNull(lastStrategyField.get(activity))

            val contentParent = activity.findViewById<ViewGroup>(android.R.id.content)
            contentParent.setPadding(0, 108, 0, 0)
            val decorView = activity.window.decorView as ViewGroup
            val fakeStatusBarBg = View(activity).apply {
                id = android.R.id.statusBarBackground
                setBackgroundColor(android.graphics.Color.BLACK)
                alpha = 1f
                visibility = View.VISIBLE
            }
            decorView.addView(fakeStatusBarBg)
            try {
                activity.onWindowFocusChanged(true)
                assertEquals(0, contentParent.paddingTop)
                assertEquals(0f, fakeStatusBarBg.alpha, 0.0001f)
                assertEquals(View.GONE, fakeStatusBarBg.visibility)
                assertNull(pendingRehideField.get(activity))
                assertNull(pendingFollowupField.get(activity))
                // Restore real Robolectric SDK level before draining Compose inset callbacks on SDK 30
                org.robolectric.util.ReflectionHelpers.setStaticField(
                    Build.VERSION::class.java,
                    "SDK_INT",
                    originalSdkInt
                )
                ShadowLooper.runUiThreadTasksIncludingDelayedTasks()

                // Exiting fullscreen must restore legacy status bar background alpha, visibility, and color
                applyFullscreen.invoke(activity, false)
                assertEquals(1f, fakeStatusBarBg.alpha, 0.0001f)
                assertEquals(View.VISIBLE, fakeStatusBarBg.visibility)
                assertEquals(
                    android.graphics.Color.BLACK,
                    (fakeStatusBarBg.background as android.graphics.drawable.ColorDrawable).color
                )
            } finally {
                decorView.removeView(fakeStatusBarBg)
            }
        } finally {
            org.robolectric.util.ReflectionHelpers.setStaticField(
                Build.VERSION::class.java,
                "SDK_INT",
                originalSdkInt
            )
            activityController.pause().stop().destroy()
            serviceController.destroy()
        }
    }

    @Test
    fun coldLaunchPrepareAndInitialFocus_skipsDuplicateRehideUntilFocusLost() {
        val (activityController, serviceController) = createAttachedActivityAndService()
        val activity = activityController.get()
        try {
            val sharedPropsField = TermuxSharedProperties::class.java.getDeclaredField("mSharedProperties")
            sharedPropsField.isAccessible = true
            val sharedProps = sharedPropsField.get(activity.properties)
            val mapField = sharedProps.javaClass.getDeclaredField("mMap")
            mapField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val internalMap = mapField.get(sharedProps) as MutableMap<String, Any>
            val prepareBeforeContent = TermuxActivity::class.java.getDeclaredMethod("prepareFullscreenWindowBeforeContent")
            prepareBeforeContent.isAccessible = true
            val decorFitsField = TermuxActivity::class.java.getDeclaredField("mFullscreenDecorFitsApplied")
            decorFitsField.isAccessible = true
            val lastStrategyField = TermuxActivity::class.java.getDeclaredField("mLastAppliedSystemBarStrategy")
            lastStrategyField.isAccessible = true
            val lastBarsVisibleField = TermuxActivity::class.java.getDeclaredField("mLastSystemBarsVisibleInFullscreen")
            lastBarsVisibleField.isAccessible = true
            val lastRehideUptimeField = TermuxActivity::class.java.getDeclaredField("mLastFullscreenRehideUptimeMs")
            lastRehideUptimeField.isAccessible = true
            val pendingFollowupField = TermuxActivity::class.java.getDeclaredField("mPendingFullscreenFollowupRehideRunnable")
            pendingFollowupField.isAccessible = true

            internalMap[TermuxPropertyConstants.KEY_USE_FULLSCREEN] = true
            lastBarsVisibleField.setBoolean(activity, false)

            val decorView = activity.window.decorView as ViewGroup
            val fakeStatusBarBg = View(activity).apply {
                id = android.R.id.statusBarBackground
                setBackgroundColor(android.graphics.Color.BLACK)
                alpha = 1f
                visibility = View.VISIBLE
            }
            decorView.addView(fakeStatusBarBg)
            try {
                val cancelRehide = TermuxActivity::class.java.getDeclaredMethod("cancelPendingFullscreenRehideRunnables")
                cancelRehide.isAccessible = true
                cancelRehide.invoke(activity)
                assertNull(pendingFollowupField.get(activity))

                prepareBeforeContent.invoke(activity)
                assertTrue(decorFitsField.getBoolean(activity))
                assertEquals(
                    FullscreenInsetsPolicy.SystemBarStrategy.HIDE_ALL,
                    lastStrategyField.get(activity)
                )
                assertEquals(0f, fakeStatusBarBg.alpha, 0.0001f)
                assertEquals(View.GONE, fakeStatusBarBg.visibility)
                assertNull(pendingFollowupField.get(activity))

                // Initial cold-launch focus gain (no prior focus loss) must NOT redundantly re-hide
                val sentinelTime = 654321L
                lastRehideUptimeField.setLong(activity, sentinelTime)
                activity.onWindowFocusChanged(true)
                assertEquals(sentinelTime, lastRehideUptimeField.getLong(activity))
                assertNull(pendingFollowupField.get(activity))

                // If an initial cold-launch inset pass transiently reported visible system bars
                // within the cooldown window, onWindowFocusChanged(true) skips the immediate hide
                // but schedules a deferred retry once cooldown elapses so bars cannot stay stuck.
                lastBarsVisibleField.setBoolean(activity, true)
                val recentRehide = android.os.SystemClock.uptimeMillis() - 50L
                lastRehideUptimeField.setLong(activity, recentRehide)
                activity.onWindowFocusChanged(true)
                assertEquals(recentRehide, lastRehideUptimeField.getLong(activity))
                assertTrue(pendingFollowupField.get(activity) != null)

                // Losing and regaining focus (resume from minimize) MUST clear state and re-hide immediately
                // without scheduling a duplicate 180ms follow-up pass.
                activity.onWindowFocusChanged(false)
                assertFalse(decorFitsField.getBoolean(activity))
                assertNull(lastStrategyField.get(activity))
                assertNull(pendingFollowupField.get(activity))

                activity.onWindowFocusChanged(true)
                assertTrue(lastRehideUptimeField.getLong(activity) != recentRehide)
                assertNull(pendingFollowupField.get(activity))
            } finally {
                decorView.removeView(fakeStatusBarBg)
            }
        } finally {
            activityController.pause().stop().destroy()
            serviceController.destroy()
        }
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.R])
    fun coldLaunchInsetBeforeOnStart_latchesVisibleAndForcesOnResumeRehide() {
        val (activityController, serviceController) = createAttachedActivityAndService()
        val activity = activityController.get()
        val rootView = activity.termuxActivityRootView!!

        try {
            val sharedPropsField = TermuxSharedProperties::class.java.getDeclaredField("mSharedProperties")
            sharedPropsField.isAccessible = true
            val sharedProps = sharedPropsField.get(activity.properties)
            val mapField = sharedProps.javaClass.getDeclaredField("mMap")
            mapField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val internalMap = mapField.get(sharedProps) as MutableMap<String, Any>
            val prepareBeforeContent = TermuxActivity::class.java.getDeclaredMethod("prepareFullscreenWindowBeforeContent")
            prepareBeforeContent.isAccessible = true
            val isVisibleField = TermuxActivity::class.java.getDeclaredField("mIsVisible")
            isVisibleField.isAccessible = true
            val hasFocusField = TermuxActivity::class.java.getDeclaredField("mHasWindowFocus")
            hasFocusField.isAccessible = true
            val isResumeAfterCreateField = TermuxActivity::class.java.getDeclaredField("mIsOnResumeAfterOnCreate")
            isResumeAfterCreateField.isAccessible = true
            val lastBarsVisibleField = TermuxActivity::class.java.getDeclaredField("mLastSystemBarsVisibleInFullscreen")
            lastBarsVisibleField.isAccessible = true
            val lastRehideUptimeField = TermuxActivity::class.java.getDeclaredField("mLastFullscreenRehideUptimeMs")
            lastRehideUptimeField.isAccessible = true
            val pendingFollowupField = TermuxActivity::class.java.getDeclaredField("mPendingFullscreenFollowupRehideRunnable")
            pendingFollowupField.isAccessible = true
            val cancelRehide = TermuxActivity::class.java.getDeclaredMethod("cancelPendingFullscreenRehideRunnables")
            cancelRehide.isAccessible = true

            internalMap[TermuxPropertyConstants.KEY_USE_FULLSCREEN] = true
            cancelRehide.invoke(activity)
            prepareBeforeContent.invoke(activity)
            val prepareUptime = lastRehideUptimeField.getLong(activity)

            // Simulate inset dispatch arriving during onCreate() before onStart() (mIsVisible=false, mHasWindowFocus=true)
            isVisibleField.setBoolean(activity, false)
            hasFocusField.setBoolean(activity, true)
            lastBarsVisibleField.setBoolean(activity, false)
            isResumeAfterCreateField.setBoolean(activity, true)

            val visibleStatusBarInsets = androidx.core.view.WindowInsetsCompat.Builder()
                .setInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars(), androidx.core.graphics.Insets.of(0, 105, 0, 0))
                .setVisible(androidx.core.view.WindowInsetsCompat.Type.statusBars(), true)
                .build()
                .toWindowInsets()!!

            ShadowSystemClock.advanceBy(Duration.ofMillis(30))
            rootView.dispatchApplyWindowInsets(visibleStatusBarInsets)

            // Cannot schedule while !mIsVisible, so mLastSystemBarsVisibleInFullscreen MUST be latched true
            assertNull(pendingFollowupField.get(activity))
            assertTrue(lastBarsVisibleField.getBoolean(activity))

            // When onStart()/onResume() follow, onResume() must NOT skip hideSystemBarsForFullscreen()
            isVisibleField.setBoolean(activity, true)
            ShadowSystemClock.advanceBy(Duration.ofMillis(10))
            activity.onResume()
            assertTrue(lastRehideUptimeField.getLong(activity) > prepareUptime)
        } finally {
            activityController.pause().stop().destroy()
            serviceController.destroy()
        }
    }

    @Test
    @Config(sdk = [Build.VERSION_CODES.R])
    fun api35Fullscreen_navBarVisibleInsideCooldownDefersRehideAndLatchesBeforeOnStart() {
        val originalSdkInt = Build.VERSION.SDK_INT
        val (activityController, serviceController) = createAttachedActivityAndService()
        val activity = activityController.get()
        val rootView = activity.termuxActivityRootView!!

        try {
            org.robolectric.util.ReflectionHelpers.setStaticField(
                Build.VERSION::class.java,
                "SDK_INT",
                Build.VERSION_CODES.VANILLA_ICE_CREAM
            )
            val sharedPropsField = TermuxSharedProperties::class.java.getDeclaredField("mSharedProperties")
            sharedPropsField.isAccessible = true
            val sharedProps = sharedPropsField.get(activity.properties)
            val mapField = sharedProps.javaClass.getDeclaredField("mMap")
            mapField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val internalMap = mapField.get(sharedProps) as MutableMap<String, Any>
            val prepareBeforeContent = TermuxActivity::class.java.getDeclaredMethod("prepareFullscreenWindowBeforeContent")
            prepareBeforeContent.isAccessible = true
            val isVisibleField = TermuxActivity::class.java.getDeclaredField("mIsVisible")
            isVisibleField.isAccessible = true
            val hasFocusField = TermuxActivity::class.java.getDeclaredField("mHasWindowFocus")
            hasFocusField.isAccessible = true
            val isResumeAfterCreateField = TermuxActivity::class.java.getDeclaredField("mIsOnResumeAfterOnCreate")
            isResumeAfterCreateField.isAccessible = true
            val lastBarsVisibleField = TermuxActivity::class.java.getDeclaredField("mLastSystemBarsVisibleInFullscreen")
            lastBarsVisibleField.isAccessible = true
            val lastRehideUptimeField = TermuxActivity::class.java.getDeclaredField("mLastFullscreenRehideUptimeMs")
            lastRehideUptimeField.isAccessible = true
            val pendingFollowupField = TermuxActivity::class.java.getDeclaredField("mPendingFullscreenFollowupRehideRunnable")
            pendingFollowupField.isAccessible = true
            val cancelRehide = TermuxActivity::class.java.getDeclaredMethod("cancelPendingFullscreenRehideRunnables")
            cancelRehide.isAccessible = true

            internalMap[TermuxPropertyConstants.KEY_USE_FULLSCREEN] = true
            cancelRehide.invoke(activity)
            prepareBeforeContent.invoke(activity)
            val prepareUptime = lastRehideUptimeField.getLong(activity)

            val visibleNavBarInsets = androidx.core.view.WindowInsetsCompat.Builder()
                .setInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars(), androidx.core.graphics.Insets.of(0, 0, 0, 96))
                .setVisible(androidx.core.view.WindowInsetsCompat.Type.navigationBars(), true)
                .build()
                .toWindowInsets()!!

            // Case 1: Visible & focused inside cooldown -> must schedule deferred re-hide instead of dropping it
            isVisibleField.setBoolean(activity, true)
            hasFocusField.setBoolean(activity, true)
            lastBarsVisibleField.setBoolean(activity, false)
            ShadowSystemClock.advanceBy(Duration.ofMillis(30))
            rootView.dispatchApplyWindowInsets(visibleNavBarInsets)
            org.junit.Assert.assertNotNull(pendingFollowupField.get(activity))
            assertFalse(lastBarsVisibleField.getBoolean(activity))

            // Case 2: Before onStart() (mIsVisible=false) inside cooldown -> must latch visible so onResume() retries
            cancelRehide.invoke(activity)
            isVisibleField.setBoolean(activity, false)
            hasFocusField.setBoolean(activity, true)
            lastBarsVisibleField.setBoolean(activity, false)
            isResumeAfterCreateField.setBoolean(activity, true)
            ShadowSystemClock.advanceBy(Duration.ofMillis(20))
            rootView.dispatchApplyWindowInsets(visibleNavBarInsets)
            assertNull(pendingFollowupField.get(activity))
            assertTrue(lastBarsVisibleField.getBoolean(activity))

            isVisibleField.setBoolean(activity, true)
            ShadowSystemClock.advanceBy(Duration.ofMillis(10))
            activity.onResume()
            assertTrue(lastRehideUptimeField.getLong(activity) > prepareUptime)
        } finally {
            org.robolectric.util.ReflectionHelpers.setStaticField(
                Build.VERSION::class.java,
                "SDK_INT",
                originalSdkInt
            )
            activityController.pause().stop().destroy()
            serviceController.destroy()
        }
    }

    private fun createAttachedActivityAndService(): Pair<ActivityController<TermuxActivity>, ServiceController<TermuxService>> {
        val serviceController = Robolectric.buildService(TermuxService::class.java).create()
        val service = serviceController.get()

        val cmd = ExecutionCommand(
            TermuxShellManager.getNextShellId(),
            "/system/bin/sh",
            null,
            null,
            "/",
            ExecutionCommand.Runner.TERMINAL_SESSION.getName(),
            true
        )
        cmd.shellName = "seed"
        val seedSession = TermuxSession.execute(
            app,
            cmd,
            NoOpSessionClient,
            null,
            TermuxShellEnvironment(),
            null,
            false
        )!!
        TermuxShellManager.getShellManager().mTermuxSessions.add(seedSession)

        shadowOf(app).setComponentNameAndServiceForBindService(
            ComponentName(app, TermuxService::class.java),
            service.onBind(Intent(app, TermuxService::class.java))
        )

        val activityController = Robolectric.buildActivity(TermuxActivity::class.java).setup()
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        return activityController to serviceController
    }

    private object NoOpSessionClient : TerminalSessionClient {
        override fun onTextChanged(changedSession: TerminalSession) {}
        override fun onTitleChanged(updatedSession: TerminalSession) {}
        override fun onSessionFinished(finishedSession: TerminalSession) {}
        override fun onCopyTextToClipboard(session: TerminalSession, text: String?) {}
        override fun onPasteTextFromClipboard(session: TerminalSession?) {}
        override fun onBell(session: TerminalSession) {}
        override fun onColorsChanged(changedSession: TerminalSession) {}
        override fun onTerminalCursorStateChange(cursorVisible: Boolean) {}
        override fun setTerminalShellPid(session: TerminalSession, pid: Int) {}
        override fun getTerminalCursorStyle(): Int = 0
        override fun logError(tag: String?, message: String?) {}
        override fun logWarn(tag: String?, message: String?) {}
        override fun logInfo(tag: String?, message: String?) {}
        override fun logDebug(tag: String?, message: String?) {}
        override fun logVerbose(tag: String?, message: String?) {}
        override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) {}
        override fun logStackTrace(tag: String?, e: Exception?) {}
    }
}
