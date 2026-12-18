package com.termux.app.terminal.split

import android.app.Application
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.termux.shared.termux.settings.preferences.TermuxPreferenceConstants.TERMUX_APP
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalView
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
class TerminalSplitContainerViewTest {

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
    }

    @Test
    fun autoHide_revealsOnlyActivePaneAndUsesOverlayWithoutLayoutReflow() {
        val container = TerminalSplitContainerView(app)
        val sessions = listOf(createDummySession(), createDummySession())

        container.updatePaneUiConfig(
            toolbarVisibility = TERMUX_APP.SPLIT_PANE_TOOLBAR_VISIBILITY_AUTO_HIDE,
            toolbarStyle = TERMUX_APP.SPLIT_PANE_TOOLBAR_STYLE_SOLID,
            dragSwapEnabled = true
        )
        val views = container.applyLayout(
            preset = SplitLayoutPreset.SPLIT_2_VERTICAL,
            sessions = sessions,
            activeSlot = 0,
            titles = listOf("Sesi 1", "Sesi 2")
        )
        layoutContainer(container)

        val headers = findPaneHeaders(container)
        assertEquals(2, headers.size)

        val paneHost0 = views[0].parent?.parent as FrameLayout
        val paneHost1 = views[1].parent?.parent as FrameLayout

        // Both headers must be mounted directly on their PaneHostView (overlay), not contentColumn
        assertSame(paneHost0, headers[0].parent)
        assertSame(paneHost1, headers[1].parent)

        // Only active pane (slot 0) reveals its toolbar on initial entry; inactive pane 1 stays GONE
        assertEquals(View.VISIBLE, headers[0].visibility)
        assertEquals(View.GONE, headers[1].visibility)

        val initialTerm0Height = views[0].height
        val initialTerm1Height = views[1].height
        assertTrue(initialTerm0Height > 0 && initialTerm1Height > 0)

        // Advance past show animation, verify TerminalView height did not change at all
        ShadowLooper.idleMainLooper(300, TimeUnit.MILLISECONDS)
        layoutContainer(container)
        assertEquals(initialTerm0Height, views[0].height)
        assertEquals(initialTerm1Height, views[1].height)

        // Switching focus to pane 1 must reveal pane 1 toolbar and hide pane 0 toolbar
        container.setActiveSlot(1, listOf("Sesi 1", "Sesi 2"))
        assertEquals(View.VISIBLE, headers[1].visibility)

        ShadowLooper.idleMainLooper(350, TimeUnit.MILLISECONDS)
        assertEquals(View.GONE, headers[0].visibility)
        assertEquals(View.VISIBLE, headers[1].visibility)

        // Advancing past auto-hide delay + hide animation hides pane 1 toolbar smoothly with zero reflow
        ShadowLooper.idleMainLooper(2600, TimeUnit.MILLISECONDS)
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        layoutContainer(container)
        assertEquals(View.GONE, headers[1].visibility)
        assertEquals(initialTerm0Height, views[0].height)
        assertEquals(initialTerm1Height, views[1].height)
    }

    @Test
    fun alwaysMode_docksSolidHeaderInContentColumn() {
        val container = TerminalSplitContainerView(app)
        val sessions = listOf(createDummySession(), createDummySession())

        container.updatePaneUiConfig(
            toolbarVisibility = TERMUX_APP.SPLIT_PANE_TOOLBAR_VISIBILITY_ALWAYS,
            toolbarStyle = TERMUX_APP.SPLIT_PANE_TOOLBAR_STYLE_SOLID,
            dragSwapEnabled = true
        )
        val views = container.applyLayout(
            preset = SplitLayoutPreset.SPLIT_2_VERTICAL,
            sessions = sessions,
            activeSlot = 0,
            titles = listOf("Sesi 1", "Sesi 2")
        )
        layoutContainer(container)

        val headers = findPaneHeaders(container)
        assertEquals(2, headers.size)

        val contentColumn0 = views[0].parent as LinearLayout
        val contentColumn1 = views[1].parent as LinearLayout
        val paneHost0 = contentColumn0.parent as FrameLayout
        val paneHost1 = contentColumn1.parent as FrameLayout

        assertNotSame(paneHost0, headers[0].parent)
        assertSame(contentColumn0, headers[0].parent)
        assertSame(contentColumn1, headers[1].parent)
        assertEquals(View.VISIBLE, headers[0].visibility)
        assertEquals(View.VISIBLE, headers[1].visibility)
        assertEquals(0f, headers[0].translationY, 0.01f)
        assertEquals(1f, headers[0].alpha, 0.01f)
        assertEquals(0f, headers[1].translationY, 0.01f)
        assertEquals(1f, headers[1].alpha, 0.01f)
    }

    @Test
    fun transparentMode_centersFloatingHeaderAtTopCenter() {
        val container = TerminalSplitContainerView(app)
        val sessions = listOf(createDummySession(), createDummySession())

        container.updatePaneUiConfig(
            toolbarVisibility = TERMUX_APP.SPLIT_PANE_TOOLBAR_VISIBILITY_ALWAYS,
            toolbarStyle = TERMUX_APP.SPLIT_PANE_TOOLBAR_STYLE_TRANSPARENT,
            dragSwapEnabled = true
        )
        val views = container.applyLayout(
            preset = SplitLayoutPreset.SPLIT_2_VERTICAL,
            sessions = sessions,
            activeSlot = 0,
            titles = listOf("Sesi 1", "Sesi 2")
        )
        layoutContainer(container)

        val headers = findPaneHeaders(container)
        assertEquals(2, headers.size)

        val paneHost0 = views[0].parent?.parent as FrameLayout
        assertSame(paneHost0, headers[0].parent)

        val lp = headers[0].layoutParams as FrameLayout.LayoutParams
        assertEquals(Gravity.TOP or Gravity.CENTER_HORIZONTAL, lp.gravity)
    }

    @Test
    fun touchOnInputDisabledViewerPane_doesNotStealFocusActivation() {
        val container = TerminalSplitContainerView(app)
        val sessions = listOf(createDummySession(), createDummySession())
        val activatedSlots = mutableListOf<Int>()
        container.setListener(object : TerminalSplitContainerView.Listener {
            override fun onConfigureNewTerminalView(view: TerminalView) {}
            override fun onPaneActivated(slotIndex: Int, view: TerminalView) {
                activatedSlots.add(slotIndex)
            }
            override fun onPaneCloseRequested(slotIndex: Int) {}
            override fun onPaneMaximizeRequested(slotIndex: Int) {}
            override fun onPaneSwapRequested(fromSlot: Int, toSlot: Int) {}
        })

        val views = container.applyLayout(
            preset = SplitLayoutPreset.SPLIT_2_VERTICAL,
            sessions = sessions,
            activeSlot = 0,
            titles = listOf("P1", "Viewer")
        )
        views[1].isInputEnabled = false
        layoutContainer(container)

        val paneHost1 = views[1].parent?.parent as FrameLayout
        val down = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, 20f, 80f, 0)
        paneHost1.dispatchTouchEvent(down)
        down.recycle()

        assertTrue("Touching input-disabled pane must not call onPaneActivated", activatedSlots.isEmpty())
        assertFalse(views[1].isInputEnabled)
    }

    @Test
    fun setPaneZoomedFalse_detachesUnzoomPillAndDoesNotLeaveStaleChild() {
        val container = TerminalSplitContainerView(app)
        val sessions = listOf(createDummySession())
        container.applyLayout(SplitLayoutPreset.SINGLE, sessions, 0, listOf("S1"))
        assertEquals(1, container.childCount)

        container.setPaneZoomed(true)
        assertEquals(2, container.childCount)

        container.setPaneZoomed(false)
        assertEquals("Unzoom pill must be removed when unzoomed", 1, container.childCount)
    }

    @Test
    fun split3Rows_applyInvertedRatios_enforcesMinimumMiddlePaneHeight() {
        val container = TerminalSplitContainerView(app)
        val sessions = listOf(createDummySession(), createDummySession(), createDummySession())
        val views = container.applyLayout(
            SplitLayoutPreset.SPLIT_3_ROWS,
            sessions,
            0,
            listOf("P1", "P2", "P3")
        )
        // Inverted ratios (primary > secondary) previously collapsed middle pane to 0px
        container.setDividerRatios(0.75f, 0.25f)
        layoutContainer(container)

        assertTrue("Top pane must have positive height", views[0].height > 0)
        assertTrue("Middle pane must not collapse to 0px", views[1].height > 100)
        assertTrue("Bottom pane must have positive height", views[2].height > 0)
    }

    @Test
    fun exitSplitAndReenterSamePreset_resetsDraggedDividerRatios() {
        val container = TerminalSplitContainerView(app)
        val sessions = listOf(createDummySession(), createDummySession())
        container.applyLayout(SplitLayoutPreset.SPLIT_2_VERTICAL, sessions, 0, listOf("P1", "P2"))
        container.setDividerRatios(0.75f, Float.NaN)
        layoutContainer(container)
        val stretchedTopHeight = container.getVisibleTerminalViews()[0].height

        // Exit to SINGLE, then re-enter SPLIT_2_VERTICAL without restoring custom ratio
        container.applyLayout(SplitLayoutPreset.SINGLE, listOf(sessions[0]), 0, listOf("P1"))
        container.applyLayout(SplitLayoutPreset.SPLIT_2_VERTICAL, sessions, 0, listOf("P1", "P2"))
        layoutContainer(container)
        val resetTopHeight = container.getVisibleTerminalViews()[0].height

        assertTrue(
            "Re-entering same preset after SINGLE must reset ratio from 0.75 ($stretchedTopHeight) to default 0.5 ($resetTopHeight)",
            resetTopHeight < stretchedTopHeight - 200
        )
    }

    @Test
    fun dividerDrag_acceptsDirectTouchOnDividerAndIgnoresParallelScroll() {
        val container = TerminalSplitContainerView(app)
        val sessions = listOf(createDummySession(), createDummySession())
        var lastPrimary = Float.NaN
        container.setOnDividerRatiosChangedListener { p, _ -> lastPrimary = p }
        container.applyLayout(SplitLayoutPreset.SPLIT_2_VERTICAL, sessions, 0, listOf("P1", "P2"))
        layoutContainer(container)

        val grid = container.getChildAt(0) as ViewGroup
        // Horizontal divider sits around y = 960 in 1080x1920 container
        // 1. Horizontal scroll along the horizontal divider must NOT intercept
        val hDown = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, 400f, 960f, 0)
        val hMove = MotionEvent.obtain(0L, 10L, MotionEvent.ACTION_MOVE, 600f, 962f, 0)
        val hUp = MotionEvent.obtain(0L, 20L, MotionEvent.ACTION_UP, 600f, 962f, 0)
        assertFalse(grid.onInterceptTouchEvent(hDown))
        assertFalse("Horizontal scroll along horizontal divider must not hijack gesture", grid.onInterceptTouchEvent(hMove))
        grid.onInterceptTouchEvent(hUp)
        hDown.recycle(); hMove.recycle(); hUp.recycle()

        // 2. Direct touch on divider followed by vertical drag must succeed via onTouchEvent
        val vDown = MotionEvent.obtain(100L, 100L, MotionEvent.ACTION_DOWN, 540f, 960f, 0)
        val vMove = MotionEvent.obtain(100L, 120L, MotionEvent.ACTION_MOVE, 540f, 1344f, 0)
        val vUp = MotionEvent.obtain(100L, 140L, MotionEvent.ACTION_UP, 540f, 1344f, 0)
        assertTrue("Direct ACTION_DOWN on divider must be accepted", grid.onTouchEvent(vDown))
        assertTrue(grid.onTouchEvent(vMove))
        assertTrue(grid.onTouchEvent(vUp))
        vDown.recycle(); vMove.recycle(); vUp.recycle()

        assertTrue("Divider drag must update primaryRatio (~0.70), got $lastPrimary", lastPrimary in 0.65f..0.75f)

        // 3. Two quick parallel scrolls near the horizontal divider must NOT trigger double-tap reset
        //    nor hijack mid-gesture if X drifts back near start
        var resetCallbacks = 0
        container.setOnDividerRatiosChangedListener { _, _ -> resetCallbacks++ }
        for (tap in 0..1) {
            val t0 = 500L + tap * 100L
            val d = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, 400f, 960f, 0)
            val m1 = MotionEvent.obtain(t0, t0 + 15L, MotionEvent.ACTION_MOVE, 560f, 962f, 0)
            val m2 = MotionEvent.obtain(t0, t0 + 30L, MotionEvent.ACTION_MOVE, 405f, 995f, 0)
            val u = MotionEvent.obtain(t0, t0 + 45L, MotionEvent.ACTION_UP, 405f, 995f, 0)
            assertFalse(grid.onInterceptTouchEvent(d))
            assertFalse("Parallel scroll must cancel divider pending capture", grid.onInterceptTouchEvent(m1))
            assertFalse("Drifting perpendicular after parallel scroll must NOT hijack", grid.onInterceptTouchEvent(m2))
            grid.onInterceptTouchEvent(u)
            d.recycle(); m1.recycle(); m2.recycle(); u.recycle()
        }
        assertEquals("Parallel scrolls near divider must never trigger double-tap ratio reset", 0, resetCallbacks)
    }

    @Test
    fun horizontalDivider_doesNotHijackLowerHeaderBarDragOrDoubleTapControls() {
        val container = TerminalSplitContainerView(app)
        val sessions = listOf(createDummySession(), createDummySession())
        var ratioResetCount = 0
        var lastPrimary = Float.NaN
        container.setOnDividerRatiosChangedListener { p, _ ->
            ratioResetCount++
            lastPrimary = p
        }
        container.updatePaneUiConfig(
            toolbarVisibility = TERMUX_APP.SPLIT_PANE_TOOLBAR_VISIBILITY_ALWAYS,
            toolbarStyle = TERMUX_APP.SPLIT_PANE_TOOLBAR_STYLE_SOLID,
            dragSwapEnabled = true
        )
        container.applyLayout(SplitLayoutPreset.SPLIT_2_VERTICAL, sessions, 0, listOf("Top", "Bottom"))
        container.setDividerRatios(0.68f, Float.NaN)
        layoutContainer(container)

        val grid = container.getChildAt(0) as ViewGroup
        val headers = findPaneHeaders(container)
        assertEquals(2, headers.size)
        val lowerHeader = headers[1]

        // Compute coordinates inside the top half of lowerHeader (within 14dp below the horizontal divider)
        val headerRect = android.graphics.Rect(0, 0, lowerHeader.width, lowerHeader.height)
        grid.offsetDescendantRectToMyCoords(lowerHeader, headerRect)
        val headerTopY = (headerRect.top + 4).toFloat()
        val gripX = (headerRect.left + 8).toFloat()
        val closeX = (headerRect.right - 8).toFloat()

        // 1. Vertical drag starting on lower header's dragGrip must NOT be intercepted as a divider resize
        val dragDown = MotionEvent.obtain(10L, 10L, MotionEvent.ACTION_DOWN, gripX, headerTopY, 0)
        val dragMove = MotionEvent.obtain(10L, 30L, MotionEvent.ACTION_MOVE, gripX, headerTopY + 80f, 0)
        val dragUp = MotionEvent.obtain(10L, 50L, MotionEvent.ACTION_UP, gripX, headerTopY + 80f, 0)
        assertFalse(grid.onInterceptTouchEvent(dragDown))
        assertFalse("Vertical drag from lower headerBar must not be hijacked as divider resize", grid.onInterceptTouchEvent(dragMove))
        grid.onInterceptTouchEvent(dragUp)
        dragDown.recycle(); dragMove.recycle(); dragUp.recycle()

        // 2. Rapid double-tap on lower header's closeButton/maximizeButton area must NOT reset custom split ratios
        for (tap in 0..1) {
            val t = 200L + tap * 90L
            val d = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, closeX, headerTopY, 0)
            val u = MotionEvent.obtain(t, t + 20L, MotionEvent.ACTION_UP, closeX, headerTopY, 0)
            assertFalse(grid.onInterceptTouchEvent(d))
            assertFalse(grid.onInterceptTouchEvent(u))
            d.recycle(); u.recycle()
        }
        assertEquals("Rapid taps on lower headerBar controls must never reset split ratios", 0, ratioResetCount)

        // 3. Direct double-tap on the horizontal divider itself MUST still reset ratio back to default (0.5f)
        val dividerY = (headerRect.top - 3).toFloat()
        for (tap in 0..1) {
            val t = 600L + tap * 90L
            val d = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, 540f, dividerY, 0)
            val u = MotionEvent.obtain(t, t + 20L, MotionEvent.ACTION_UP, 540f, dividerY, 0)
            assertTrue(grid.onTouchEvent(d))
            assertTrue(grid.onTouchEvent(u))
            d.recycle(); u.recycle()
        }
        assertEquals("Direct double-tap on horizontal divider must still reset ratio", 1, ratioResetCount)
        assertEquals(0.5f, lastPrimary, 0.01f)
    }

    @Test
    fun horizontalDivider_doesNotHijackUpperMediaControlsBarTapsOrDrags() {
        val container = TerminalSplitContainerView(app)
        val mediaSession = TerminalSession.createMediaSession(null, "https://example.com/demo.mp4", null)
        val shellSession = createDummySession()
        var ratioCallbacks = 0
        container.setOnDividerRatiosChangedListener { _, _ -> ratioCallbacks++ }
        container.applyLayout(
            SplitLayoutPreset.SPLIT_2_VERTICAL,
            listOf(mediaSession, shellSession),
            1,
            listOf("Media", "Shell")
        )
        container.setDividerRatios(0.62f, Float.NaN)
        layoutContainer(container)

        val grid = container.getChildAt(0) as ViewGroup
        val mediaPane = findMediaPaneView(container)!!
        val controlsBar = (0 until mediaPane.childCount)
            .map { mediaPane.getChildAt(it) }
            .filterIsInstance<LinearLayout>()
            .single()
        controlsBar.visibility = View.VISIBLE
        layoutContainer(container)

        val controlsRect = android.graphics.Rect(0, 0, controlsBar.width, controlsBar.height)
        grid.offsetDescendantRectToMyCoords(controlsBar, controlsRect)
        // Touch near the bottom of controlsBar (within 14dp above the horizontal divider)
        val bottomY = (controlsRect.bottom - 4).toFloat()
        val seekBtnX = (controlsRect.left + 20).toFloat()

        // 1. Rapid double-tap on media controlsBar button (e.g., rewind/forward) must NOT reset custom ratios
        for (tap in 0..1) {
            val t = 100L + tap * 80L
            val d = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, seekBtnX, bottomY, 0)
            val u = MotionEvent.obtain(t, t + 15L, MotionEvent.ACTION_UP, seekBtnX, bottomY, 0)
            assertFalse(grid.onInterceptTouchEvent(d))
            assertFalse(grid.onInterceptTouchEvent(u))
            d.recycle(); u.recycle()
        }
        assertEquals("Rapid double-taps on MediaPaneView controlsBar must not reset split ratios", 0, ratioCallbacks)

        // 2. Vertical drag starting inside controlsBar must NOT be hijacked as a divider resize
        val dDown = MotionEvent.obtain(400L, 400L, MotionEvent.ACTION_DOWN, controlsRect.centerX().toFloat(), bottomY, 0)
        val dMove = MotionEvent.obtain(400L, 420L, MotionEvent.ACTION_MOVE, controlsRect.centerX().toFloat(), bottomY - 60f, 0)
        val dUp = MotionEvent.obtain(400L, 440L, MotionEvent.ACTION_UP, controlsRect.centerX().toFloat(), bottomY - 60f, 0)
        assertFalse(grid.onInterceptTouchEvent(dDown))
        assertFalse("Drag inside visible controlsBar must not be hijacked by divider", grid.onInterceptTouchEvent(dMove))
        grid.onInterceptTouchEvent(dUp)
        dDown.recycle(); dMove.recycle(); dUp.recycle()
        assertEquals(0, ratioCallbacks)

        // 3. Once controlsBar is hidden, dragging from the same spot near the divider works normally
        controlsBar.visibility = View.GONE
        layoutContainer(container)
        val hDown = MotionEvent.obtain(600L, 600L, MotionEvent.ACTION_DOWN, controlsRect.centerX().toFloat(), bottomY, 0)
        val hMove = MotionEvent.obtain(600L, 620L, MotionEvent.ACTION_MOVE, controlsRect.centerX().toFloat(), bottomY - 120f, 0)
        assertFalse(grid.onInterceptTouchEvent(hDown))
        assertTrue("When controlsBar is GONE, divider grab zone above divider must still work", grid.onInterceptTouchEvent(hMove))
        val hCancel = MotionEvent.obtain(600L, 640L, MotionEvent.ACTION_CANCEL, controlsRect.centerX().toFloat(), bottomY - 120f, 0)
        grid.onTouchEvent(hCancel)
        hDown.recycle(); hMove.recycle(); hCancel.recycle()

        container.releaseAllMediaPanes()
    }

    @Test
    fun verticalDivider_doesNotHijackAdjacentHeaderBarButtonsOrDoubleTap() {
        val container = TerminalSplitContainerView(app)
        val sessions = listOf(createDummySession(), createDummySession())
        var ratioCallbacks = 0
        container.setOnDividerRatiosChangedListener { _, _ -> ratioCallbacks++ }
        container.updatePaneUiConfig(
            toolbarVisibility = TERMUX_APP.SPLIT_PANE_TOOLBAR_VISIBILITY_ALWAYS,
            toolbarStyle = TERMUX_APP.SPLIT_PANE_TOOLBAR_STYLE_SOLID,
            dragSwapEnabled = true
        )
        container.applyLayout(SplitLayoutPreset.SPLIT_2_HORIZONTAL, sessions, 0, listOf("Left", "Right"))
        container.setDividerRatios(0.38f, Float.NaN)
        layoutContainer(container)

        val grid = container.getChildAt(0) as ViewGroup
        val headers = findPaneHeaders(container)
        val leftHeader = headers[0]
        val rightHeader = headers[1]

        val leftRect = android.graphics.Rect(0, 0, leftHeader.width, leftHeader.height)
        val rightRect = android.graphics.Rect(0, 0, rightHeader.width, rightHeader.height)
        grid.offsetDescendantRectToMyCoords(leftHeader, leftRect)
        grid.offsetDescendantRectToMyCoords(rightHeader, rightRect)

        // Rapid double-tap on left header's closeButton (immediately left of vertical divider) must not reset ratio
        val closeX = (leftRect.right - 4).toFloat()
        val headerMidY = leftRect.centerY().toFloat()
        for (tap in 0..1) {
            val t = 100L + tap * 80L
            val d = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, closeX, headerMidY, 0)
            val u = MotionEvent.obtain(t, t + 15L, MotionEvent.ACTION_UP, closeX, headerMidY, 0)
            assertFalse(grid.onInterceptTouchEvent(d))
            assertFalse(grid.onInterceptTouchEvent(u))
            d.recycle(); u.recycle()
        }
        assertEquals("Rapid taps on closeButton next to vertical divider must not reset ratio", 0, ratioCallbacks)

        // Horizontal drag starting on right header's dragGrip (immediately right of vertical divider) must not hijack
        val gripX = (rightRect.left + 4).toFloat()
        val dDown = MotionEvent.obtain(400L, 400L, MotionEvent.ACTION_DOWN, gripX, headerMidY, 0)
        val dMove = MotionEvent.obtain(400L, 420L, MotionEvent.ACTION_MOVE, gripX + 80f, headerMidY, 0)
        val dUp = MotionEvent.obtain(400L, 440L, MotionEvent.ACTION_UP, gripX + 80f, headerMidY, 0)
        assertFalse(grid.onInterceptTouchEvent(dDown))
        assertFalse("Horizontal drag from right headerBar must not be hijacked as vertical divider resize", grid.onInterceptTouchEvent(dMove))
        grid.onInterceptTouchEvent(dUp)
        dDown.recycle(); dMove.recycle(); dUp.recycle()
        assertEquals(0, ratioCallbacks)
    }

    @Test
    fun horizontalDivider_farApartTapsCancelledGestureAndTranslatedAutoHideHeader() {
        val container = TerminalSplitContainerView(app)
        val sessions = listOf(createDummySession(), createDummySession())
        var ratioCallbacks = 0
        container.setOnDividerRatiosChangedListener { _, _ -> ratioCallbacks++ }
        container.updatePaneUiConfig(
            toolbarVisibility = TERMUX_APP.SPLIT_PANE_TOOLBAR_VISIBILITY_AUTO_HIDE,
            toolbarStyle = TERMUX_APP.SPLIT_PANE_TOOLBAR_STYLE_SOLID,
            dragSwapEnabled = true
        )
        container.applyLayout(SplitLayoutPreset.SPLIT_2_VERTICAL, sessions, 0, listOf("Top", "Bottom"))
        container.setDividerRatios(0.65f, Float.NaN)
        layoutContainer(container)

        val grid = container.getChildAt(0) as ViewGroup
        val headers = findPaneHeaders(container)
        val lowerHeader = headers[1]
        val lowerHost = grid.getChildAt(1)
        val dividerY = (lowerHost.top - 1).toFloat()

        // 1. Two quick taps at far-apart X positions along the horizontal divider must NOT trigger double-tap reset
        val t1Down = MotionEvent.obtain(100L, 100L, MotionEvent.ACTION_DOWN, 120f, dividerY, 0)
        val t1Up = MotionEvent.obtain(100L, 115L, MotionEvent.ACTION_UP, 120f, dividerY, 0)
        assertTrue(grid.onTouchEvent(t1Down))
        assertTrue(grid.onTouchEvent(t1Up))
        t1Down.recycle(); t1Up.recycle()

        val t2Down = MotionEvent.obtain(200L, 200L, MotionEvent.ACTION_DOWN, 900f, dividerY, 0)
        val t2Up = MotionEvent.obtain(200L, 215L, MotionEvent.ACTION_UP, 900f, dividerY, 0)
        assertTrue(grid.onTouchEvent(t2Down))
        assertTrue(grid.onTouchEvent(t2Up))
        t2Down.recycle(); t2Up.recycle()
        assertEquals("Far-apart taps along the divider must not reset split ratios", 0, ratioCallbacks)

        // 2. Tap -> ACTION_CANCEL -> Tap within 320ms at same spot must NOT trigger double-tap reset
        val c1Down = MotionEvent.obtain(500L, 500L, MotionEvent.ACTION_DOWN, 540f, dividerY, 0)
        val c1Up = MotionEvent.obtain(500L, 515L, MotionEvent.ACTION_UP, 540f, dividerY, 0)
        assertTrue(grid.onTouchEvent(c1Down))
        assertTrue(grid.onTouchEvent(c1Up))
        c1Down.recycle(); c1Up.recycle()

        val cMidDown = MotionEvent.obtain(560L, 560L, MotionEvent.ACTION_DOWN, 540f, dividerY, 0)
        val cMidCancel = MotionEvent.obtain(560L, 570L, MotionEvent.ACTION_CANCEL, 540f, dividerY, 0)
        grid.onTouchEvent(cMidDown)
        grid.onTouchEvent(cMidCancel)
        cMidDown.recycle(); cMidCancel.recycle()

        val c2Down = MotionEvent.obtain(620L, 620L, MotionEvent.ACTION_DOWN, 540f, dividerY, 0)
        val c2Up = MotionEvent.obtain(620L, 635L, MotionEvent.ACTION_UP, 540f, dividerY, 0)
        assertTrue(grid.onTouchEvent(c2Down))
        assertTrue(grid.onTouchEvent(c2Up))
        c2Down.recycle(); c2Up.recycle()
        assertEquals("Tap separated by ACTION_CANCEL must not trigger double-tap ratio reset", 0, ratioCallbacks)

        // 3. AUTO_HIDE header mid-animation (translated completely off-screen at -height) must NOT block divider grabs,
        //    whereas once settled (translationY == 0f) it MUST protect the header from divider hijacking.
        container.setActiveSlot(1)
        lowerHeader.visibility = View.VISIBLE
        layoutContainer(container)
        val visibleHeaderRect = android.graphics.Rect(0, 0, lowerHeader.width, lowerHeader.height)
        grid.offsetDescendantRectToMyCoords(lowerHeader, visibleHeaderRect)
        lowerHeader.translationY = -lowerHeader.height.toFloat()
        val headerTopY = (visibleHeaderRect.top + 4).toFloat()

        val offDown = MotionEvent.obtain(900L, 900L, MotionEvent.ACTION_DOWN, 540f, headerTopY, 0)
        val offMove = MotionEvent.obtain(900L, 920L, MotionEvent.ACTION_MOVE, 540f, headerTopY + 80f, 0)
        val offCancel = MotionEvent.obtain(900L, 940L, MotionEvent.ACTION_CANCEL, 540f, headerTopY + 80f, 0)
        assertFalse(grid.onInterceptTouchEvent(offDown))
        assertTrue("Off-screen translated AUTO_HIDE header must not block divider drag", grid.onInterceptTouchEvent(offMove))
        grid.onTouchEvent(offCancel)
        offDown.recycle(); offMove.recycle(); offCancel.recycle()

        lowerHeader.translationY = 0f
        val onDown = MotionEvent.obtain(1200L, 1200L, MotionEvent.ACTION_DOWN, 540f, headerTopY, 0)
        val onMove = MotionEvent.obtain(1200L, 1220L, MotionEvent.ACTION_MOVE, 540f, headerTopY + 80f, 0)
        val onUp = MotionEvent.obtain(1200L, 1240L, MotionEvent.ACTION_UP, 540f, headerTopY + 80f, 0)
        assertFalse(grid.onInterceptTouchEvent(onDown))
        assertFalse("Settled visible AUTO_HIDE header must protect touches from divider hijack", grid.onInterceptTouchEvent(onMove))
        grid.onInterceptTouchEvent(onUp)
        onDown.recycle(); onMove.recycle(); onUp.recycle()
    }

    private fun findMediaPaneView(root: View): MediaPaneView? {
        if (root is MediaPaneView) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                val found = findMediaPaneView(root.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }

    private fun layoutContainer(container: TerminalSplitContainerView) {
        val w = View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY)
        val h = View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY)
        container.measure(w, h)
        container.layout(0, 0, 1080, 1920)
    }

    private fun findPaneHeaders(root: View): List<View> {
        val headers = ArrayList<View>()
        collectHeaders(root, headers)
        return headers
    }

    private fun collectHeaders(view: View, out: MutableList<View>) {
        if ("Close pane" == view.contentDescription) {
            (view.parent as? View)?.let { out.add(it) }
            return
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                collectHeaders(view.getChildAt(i), out)
            }
        }
    }

    private fun createDummySession(): TerminalSession {
        return TerminalSession("/system/bin/sh", "/", emptyArray(), emptyArray(), null, NoOpSessionClient)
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
