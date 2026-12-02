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
        if ("Tutup panel" == view.contentDescription) {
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
