package com.termux.view

import android.app.Activity
import android.app.Application
import android.graphics.Typeface
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.termux.terminal.TerminalEmulator
import com.termux.terminal.TerminalOutput
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class GestureAndScaleRecognizerTest {

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
    }

    private class RecordingListener : GestureAndScaleRecognizer.Listener {
        var singleTapUp = 0
        var singleTapConfirmed = 0
        var doubleTap = 0
        var tripleTap = 0
        var twoFingerTap = 0
        var scrollCalls = 0
        var twoFingerScrollCalls = 0
        var scaleBeginCalls = 0
        var longPressCalls = 0

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            singleTapUp++
            return false
        }

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            singleTapConfirmed++
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            doubleTap++
            return true
        }

        override fun onTripleTap(e: MotionEvent): Boolean {
            tripleTap++
            return true
        }

        override fun onTwoFingerTap(e: MotionEvent): Boolean {
            twoFingerTap++
            return true
        }

        override fun onScroll(e2: MotionEvent, dx: Float, dy: Float): Boolean {
            scrollCalls++
            return true
        }

        override fun onTwoFingerScroll(e: MotionEvent, dy: Float): Boolean {
            twoFingerScrollCalls++
            return true
        }

        override fun onFling(e: MotionEvent, velocityX: Float, velocityY: Float): Boolean = true

        override fun onScale(focusX: Float, focusY: Float, scale: Float): Boolean = true

        override fun onScaleBegin() {
            scaleBeginCalls++
        }

        override fun onDown(x: Float, y: Float): Boolean = false

        override fun onUp(e: MotionEvent): Boolean = false

        override fun onCancel() {}

        override fun onLongPress(e: MotionEvent) {
            longPressCalls++
        }
    }

    private fun tapAt(recognizer: GestureAndScaleRecognizer, downTime: Long, x: Float, y: Float) {
        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0)
        val up = MotionEvent.obtain(downTime, downTime + 25L, MotionEvent.ACTION_UP, x, y, 0)
        try {
            recognizer.onTouchEvent(down)
            recognizer.onTouchEvent(up)
        } finally {
            down.recycle()
            up.recycle()
        }
    }

    @Test
    fun balancedMode_delaysSingleTapAndSeparatesDoubleAndTripleTap() {
        val listener = RecordingListener()
        val recognizer = GestureAndScaleRecognizer(app, listener)
        recognizer.setTapConfirmationDelayMs(180L)
        recognizer.setDoubleTapEnabled(true)
        recognizer.setTripleTapEnabled(true)

        val t0 = SystemClock.uptimeMillis()
        tapAt(recognizer, t0, 120f, 160f)
        assertEquals(0, listener.singleTapConfirmed)

        ShadowLooper.idleMainLooper(185L, TimeUnit.MILLISECONDS)
        assertEquals(1, listener.singleTapConfirmed)
        assertEquals(0, listener.doubleTap)
        assertEquals(0, listener.tripleTap)

        // Double tap stays inside confirmation window -> fires doubleTap only
        val t1 = t0 + 500L
        tapAt(recognizer, t1, 200f, 220f)
        tapAt(recognizer, t1 + 80L, 204f, 222f)
        assertEquals(1, listener.singleTapConfirmed)
        assertEquals(0, listener.doubleTap)

        ShadowLooper.idleMainLooper(185L, TimeUnit.MILLISECONDS)
        assertEquals(1, listener.singleTapConfirmed)
        assertEquals(1, listener.doubleTap)
        assertEquals(0, listener.tripleTap)

        // Triple tap fires immediately on 3rd up
        val t2 = t1 + 600L
        tapAt(recognizer, t2, 300f, 320f)
        tapAt(recognizer, t2 + 70L, 302f, 321f)
        tapAt(recognizer, t2 + 140L, 301f, 319f)
        assertEquals(1, listener.tripleTap)
        assertEquals(1, listener.doubleTap)
        assertEquals(1, listener.singleTapConfirmed)
    }

    @Test
    fun instantMode_andDisabledMultiTap_fireSingleTapConfirmedImmediately() {
        val listener = RecordingListener()
        val recognizer = GestureAndScaleRecognizer(app, listener)
        recognizer.setTapConfirmationDelayMs(0L)

        val t0 = SystemClock.uptimeMillis()
        tapAt(recognizer, t0, 80f, 90f)
        assertEquals(1, listener.singleTapConfirmed)

        // Even with 180ms configured, disabling double & triple drops confirmation wait to 0ms
        recognizer.setTapConfirmationDelayMs(180L)
        recognizer.setDoubleTapEnabled(false)
        recognizer.setTripleTapEnabled(false)
        tapAt(recognizer, t0 + 400L, 80f, 90f)
        assertEquals(2, listener.singleTapConfirmed)
    }

    @Test
    fun twoFingerTap_triggersWithoutSingleTapOrLongPress() {
        val listener = RecordingListener()
        val recognizer = GestureAndScaleRecognizer(app, listener)
        val t0 = SystemClock.uptimeMillis()

        val p0 = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER }
        val p1 = MotionEvent.PointerProperties().apply { id = 1; toolType = MotionEvent.TOOL_TYPE_FINGER }
        val c0 = MotionEvent.PointerCoords().apply { x = 150f; y = 200f }
        val c1 = MotionEvent.PointerCoords().apply { x = 350f; y = 210f }

        val down0 = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, 150f, 200f, 0)
        val down1 = MotionEvent.obtain(t0, t0 + 20L, MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, arrayOf(p0, p1), arrayOf(c0, c1), 0, 0, 1f, 1f, 0, 0, 0, 0)
        val up1 = MotionEvent.obtain(t0, t0 + 60L, MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, arrayOf(p0, p1), arrayOf(c0, c1), 0, 0, 1f, 1f, 0, 0, 0, 0)
        val up0 = MotionEvent.obtain(t0, t0 + 70L, MotionEvent.ACTION_UP, 150f, 200f, 0)
        try {
            recognizer.onTouchEvent(down0)
            recognizer.onTouchEvent(down1)
            recognizer.onTouchEvent(up1)
            recognizer.onTouchEvent(up0)
        } finally {
            down0.recycle()
            down1.recycle()
            up1.recycle()
            up0.recycle()
        }

        ShadowLooper.idleMainLooper(250L, TimeUnit.MILLISECONDS)
        assertEquals(1, listener.twoFingerTap)
        assertEquals(0, listener.singleTapConfirmed)
        assertEquals(0, listener.longPressCalls)
    }

    @Test
    fun twoFingerVerticalDrag_scrollsWithoutScaleBegin() {
        val listener = RecordingListener()
        val recognizer = GestureAndScaleRecognizer(app, listener)
        val slop = ViewConfiguration.get(app).scaledTouchSlop.toFloat()
        val t0 = SystemClock.uptimeMillis()

        val p0 = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER }
        val p1 = MotionEvent.PointerProperties().apply { id = 1; toolType = MotionEvent.TOOL_TYPE_FINGER }
        val c0 = MotionEvent.PointerCoords().apply { x = 200f; y = 300f }
        val c1 = MotionEvent.PointerCoords().apply { x = 400f; y = 300f }
        val moveShift = (slop * 2.5f).coerceAtLeast(30f)
        val mc0 = MotionEvent.PointerCoords().apply { x = 200f; y = 300f + moveShift }
        val mc1 = MotionEvent.PointerCoords().apply { x = 400f; y = 300f + moveShift }

        val down0 = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, 200f, 300f, 0)
        val down1 = MotionEvent.obtain(t0, t0 + 15L, MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, arrayOf(p0, p1), arrayOf(c0, c1), 0, 0, 1f, 1f, 0, 0, 0, 0)
        val move = MotionEvent.obtain(t0, t0 + 35L, MotionEvent.ACTION_MOVE, 2, arrayOf(p0, p1), arrayOf(mc0, mc1), 0, 0, 1f, 1f, 0, 0, 0, 0)
        val up1 = MotionEvent.obtain(t0, t0 + 50L, MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, arrayOf(p0, p1), arrayOf(mc0, mc1), 0, 0, 1f, 1f, 0, 0, 0, 0)
        val up0 = MotionEvent.obtain(t0, t0 + 60L, MotionEvent.ACTION_UP, 200f, 300f + moveShift, 0)
        try {
            recognizer.onTouchEvent(down0)
            recognizer.onTouchEvent(down1)
            recognizer.onTouchEvent(move)
            recognizer.onTouchEvent(up1)
            recognizer.onTouchEvent(up0)
        } finally {
            down0.recycle(); down1.recycle(); move.recycle(); up1.recycle(); up0.recycle()
        }

        assertTrue(listener.twoFingerScrollCalls >= 1)
        assertEquals(0, listener.scaleBeginCalls)
        assertEquals(0, listener.twoFingerTap)
    }

    @Test
    fun twoFingerVerticalDrag_withSlightSpanDrift_stillScrollsWithoutPinch() {
        val listener = RecordingListener()
        val recognizer = GestureAndScaleRecognizer(app, listener)
        val slop = ViewConfiguration.get(app).scaledTouchSlop.toFloat()
        val t0 = SystemClock.uptimeMillis()

        val p0 = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER }
        val p1 = MotionEvent.PointerProperties().apply { id = 1; toolType = MotionEvent.TOOL_TYPE_FINGER }
        val c0 = MotionEvent.PointerCoords().apply { x = 200f; y = 300f }
        val c1 = MotionEvent.PointerCoords().apply { x = 400f; y = 300f }
        // Slight finger spread drift (~0.85 * slop horizontally) while dragging vertically (~2.5 * slop)
        val driftX = (slop * 0.85f).coerceAtLeast(10f)
        val moveShift = (slop * 2.5f).coerceAtLeast(32f)
        val mc0 = MotionEvent.PointerCoords().apply { x = 200f - driftX * 0.5f; y = 300f + moveShift }
        val mc1 = MotionEvent.PointerCoords().apply { x = 400f + driftX * 0.5f; y = 300f + moveShift }

        val down0 = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, 200f, 300f, 0)
        val down1 = MotionEvent.obtain(t0, t0 + 15L, MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, arrayOf(p0, p1), arrayOf(c0, c1), 0, 0, 1f, 1f, 0, 0, 0, 0)
        val move = MotionEvent.obtain(t0, t0 + 35L, MotionEvent.ACTION_MOVE, 2, arrayOf(p0, p1), arrayOf(mc0, mc1), 0, 0, 1f, 1f, 0, 0, 0, 0)
        val up1 = MotionEvent.obtain(t0, t0 + 50L, MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, arrayOf(p0, p1), arrayOf(mc0, mc1), 0, 0, 1f, 1f, 0, 0, 0, 0)
        val up0 = MotionEvent.obtain(t0, t0 + 60L, MotionEvent.ACTION_UP, 200f, 300f + moveShift, 0)
        try {
            recognizer.onTouchEvent(down0)
            recognizer.onTouchEvent(down1)
            recognizer.onTouchEvent(move)
            recognizer.onTouchEvent(up1)
            recognizer.onTouchEvent(up0)
        } finally {
            down0.recycle(); down1.recycle(); move.recycle(); up1.recycle(); up0.recycle()
        }

        assertTrue(listener.twoFingerScrollCalls >= 1)
        assertEquals(0, listener.scaleBeginCalls)
    }

    @Test
    fun terminalView_wordAndLineSelectionAndRightEdgeTapBehavior() {
        val activityController = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = activityController.get()
        val view = TerminalView(activity, null)
        activity.setContentView(view)
        var singleTapCount = 0
        view.setTerminalViewClient(object : TerminalViewClient {
            override fun onScale(scale: Float): Float = 1.0f
            override fun onSingleTapUp(e: MotionEvent) { singleTapCount++ }
            override fun shouldBackButtonBeMappedToEscape(): Boolean = false
            override fun shouldEnforceCharBasedInput(): Boolean = false
            override fun shouldUseCtrlSpaceWorkaround(): Boolean = false
            override fun isTerminalViewSelected(): Boolean = true
            override fun copyModeChanged(copyMode: Boolean) {}
            override fun onKeyDown(keyCode: Int, e: android.view.KeyEvent, session: TerminalSession?): Boolean = false
            override fun onKeyUp(keyCode: Int, e: android.view.KeyEvent): Boolean = false
            override fun onLongPress(event: MotionEvent): Boolean = false
            override fun readControlKey(): Boolean = false
            override fun readAltKey(): Boolean = false
            override fun readShiftKey(): Boolean = false
            override fun readFnKey(): Boolean = false
            override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession?): Boolean = false
            override fun onShowTextSelectionMenu(left: Int, top: Int, right: Int, bottom: Int, isMultiLine: Boolean, isBlockMode: Boolean): Boolean = true
            override fun onEmulatorSet() {}
            override fun logError(tag: String?, message: String?) {}
            override fun logWarn(tag: String?, message: String?) {}
            override fun logInfo(tag: String?, message: String?) {}
            override fun logDebug(tag: String?, message: String?) {}
            override fun logVerbose(tag: String?, message: String?) {}
            override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) {}
            override fun logStackTrace(tag: String?, e: Exception?) {}
        })
        view.isFocusable = true
        view.isFocusableInTouchMode = true
        view.setTypeface(Typeface.MONOSPACE)
        view.setTextSize(14)

        val session = TerminalSession("/bin/sh", "/", emptyArray(), emptyArray(), 100, object : TerminalSessionClient {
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
        })

        try {
            view.attachSession(session)
            view.measure(
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1200, View.MeasureSpec.EXACTLY)
            )
            view.layout(0, 0, 800, 1200)
            view.updateSize()
            val text = "\u001b[2J\u001b[Hhello world_token\r\n"
            view.mEmulator.append(text.toByteArray(Charsets.UTF_8), text.length)

            assertTrue("TerminalView.requestFocus() failed", view.requestFocus())
            assertEquals("hello world_token", view.mEmulator.getScreenLineText(0).trim())

            val t0 = SystemClock.uptimeMillis()
            val hitWord = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, view.getPointX(7).toFloat() + 0.5f, view.getPointY(0).toFloat() + 0.5f, 0)
            assertFalse("Token at (7,0) should not be empty", view.textSelectionCursorController.isTokenEmptyAt(hitWord))
            assertTrue(view.selectWordAt(hitWord))
            assertEquals("world_token", view.selectedText)
            hitWord.recycle()
            view.stopTextSelectionMode()

            val hitBlank = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, view.getPointX(10).toFloat() + 0.5f, view.getPointY(3).toFloat() + 0.5f, 0)
            assertFalse(view.selectWordAt(hitBlank))
            assertFalse(view.isSelectingText)
            hitBlank.recycle()

            val hitLine = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, view.getPointX(2).toFloat() + 0.5f, view.getPointY(0).toFloat() + 0.5f, 0)
            assertTrue(view.selectLogicalLineAt(hitLine))
            assertEquals("hello world_token", view.selectedText)
            hitLine.recycle()
            view.stopTextSelectionMode()

            // Edge tap near right border with no visible thumb still triggers single tap instead of being swallowed
            val edgeDown = MotionEvent.obtain(t0 + 100L, t0 + 100L, MotionEvent.ACTION_DOWN, 795f, 300f, 0)
            val edgeUp = MotionEvent.obtain(t0 + 100L, t0 + 120L, MotionEvent.ACTION_UP, 795f, 300f, 0)
            view.onTouchEvent(edgeDown)
            view.onTouchEvent(edgeUp)
            edgeDown.recycle()
            edgeUp.recycle()
            ShadowLooper.idleMainLooper(220L, TimeUnit.MILLISECONDS)
            assertEquals(1, singleTapCount)
        } finally {
            session.finishIfRunning()
            activityController.pause().stop().destroy()
        }
    }

    @Test
    fun terminalView_touchMouseSimulation_sendsLeftAndRightClicksWithAnchorAndFallback() {
        val activityController = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = activityController.get()
        val view = TerminalView(activity, null)
        activity.setContentView(view)
        var singleTapCount = 0
        var twoFingerTapCount = 0
        view.setTerminalViewClient(object : TerminalViewClient {
            override fun onScale(scale: Float): Float = 1.0f
            override fun onSingleTapUp(e: MotionEvent) { singleTapCount++ }
            override fun onTwoFingerTap(e: MotionEvent): Boolean {
                twoFingerTapCount++
                return true
            }
            override fun shouldBackButtonBeMappedToEscape(): Boolean = false
            override fun shouldEnforceCharBasedInput(): Boolean = false
            override fun shouldUseCtrlSpaceWorkaround(): Boolean = false
            override fun isTerminalViewSelected(): Boolean = true
            override fun copyModeChanged(copyMode: Boolean) {}
            override fun onKeyDown(keyCode: Int, e: android.view.KeyEvent, session: TerminalSession?): Boolean = false
            override fun onKeyUp(keyCode: Int, e: android.view.KeyEvent): Boolean = false
            override fun onLongPress(event: MotionEvent): Boolean = false
            override fun readControlKey(): Boolean = false
            override fun readAltKey(): Boolean = false
            override fun readShiftKey(): Boolean = false
            override fun readFnKey(): Boolean = false
            override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession?): Boolean = false
            override fun onEmulatorSet() {}
            override fun logError(tag: String?, message: String?) {}
            override fun logWarn(tag: String?, message: String?) {}
            override fun logInfo(tag: String?, message: String?) {}
            override fun logDebug(tag: String?, message: String?) {}
            override fun logVerbose(tag: String?, message: String?) {}
            override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) {}
            override fun logStackTrace(tag: String?, e: Exception?) {}
        })
        view.isFocusable = true
        view.isFocusableInTouchMode = true
        view.setTypeface(Typeface.MONOSPACE)
        view.setTextSize(14)

        val ptyWrites = StringBuilder()
        val sessionClient = object : TerminalSessionClient {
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
        val recordingOutput = object : TerminalOutput() {
            override fun write(data: ByteArray, offset: Int, count: Int) {
                ptyWrites.append(String(data, offset, count, Charsets.UTF_8))
            }
            override fun titleChanged(oldTitle: String?, newTitle: String?) {}
            override fun onCopyTextToClipboard(text: String?) {}
            override fun onPasteTextFromClipboard() {}
            override fun onBell() {}
            override fun onColorsChanged() {}
        }
        val session = TerminalSession("/bin/sh", "/", emptyArray(), emptyArray(), 100, sessionClient)
        var testEmulator: TerminalEmulator? = null

        try {
            view.attachSession(session)
            view.measure(
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1200, View.MeasureSpec.EXACTLY)
            )
            view.layout(0, 0, 800, 1200)
            view.updateSize()
            testEmulator = TerminalEmulator(
                recordingOutput,
                view.mEmulator.mColumns,
                view.mEmulator.mRows,
                view.mEmulator.cellWidthPixels,
                view.mEmulator.cellHeightPixels,
                100,
                sessionClient
            )
            view.mTermSession = null
            view.mEmulator = testEmulator

            // Enable X10/normal + SGR mouse reporting
            val enableMouse = "\u001b[?1000h\u001b[?1006h"
            view.mEmulator.append(enableMouse.toByteArray(Charsets.UTF_8), enableMouse.length)
            assertTrue(view.mEmulator.isMouseTrackingActive)

            view.configureGestures(false, true, true, true, true, true, false)
            view.configureTouchMouseSimulation(
                true,
                TerminalEmulator.MOUSE_LEFT_BUTTON,
                TerminalEmulator.MOUSE_RIGHT_BUTTON,
                true
            )

            // 1. Single-finger tap -> immediate left click (button 0) at (col, row)
            val xLeft = view.getPointX(4).toFloat() + 1f
            val yLeft = view.getPointY(2).toFloat() + 1f
            val leftColRow = view.getColumnAndRow(xLeft, yLeft, false)
            val leftX = leftColRow[0] + 1
            val leftY = leftColRow[1] + 1
            val t0 = SystemClock.uptimeMillis()
            val sDown = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, xLeft, yLeft, 0)
            val sUp = MotionEvent.obtain(t0, t0 + 25L, MotionEvent.ACTION_UP, xLeft, yLeft, 0)
            view.onTouchEvent(sDown)
            view.onTouchEvent(sUp)
            sDown.recycle(); sUp.recycle()
            ShadowLooper.idleMainLooper(220L, TimeUnit.MILLISECONDS)

            assertEquals("\u001b[<0;$leftX;${leftY}M\u001b[<0;$leftX;${leftY}m", ptyWrites.toString())
            assertEquals(0, singleTapCount)

            // 2. Two-finger tap with primary-finger anchor -> ONLY right click (button 2) at primary finger, no left click
            ptyWrites.setLength(0)
            val xPrimary = 120f
            val yPrimary = 160f
            val xSecond = 320f
            val ySecond = 240f
            val primaryColRow = view.getColumnAndRow(xPrimary, yPrimary, false)
            val primaryX = primaryColRow[0] + 1
            val primaryY = primaryColRow[1] + 1
            val p0 = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER }
            val p1 = MotionEvent.PointerProperties().apply { id = 1; toolType = MotionEvent.TOOL_TYPE_FINGER }
            val c0 = MotionEvent.PointerCoords().apply { x = xPrimary; y = yPrimary }
            val c1 = MotionEvent.PointerCoords().apply { x = xSecond; y = ySecond }

            val t1 = t0 + 400L
            val d0 = MotionEvent.obtain(t1, t1, MotionEvent.ACTION_DOWN, xPrimary, yPrimary, 0)
            val d1 = MotionEvent.obtain(t1, t1 + 15L, MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, arrayOf(p0, p1), arrayOf(c0, c1), 0, 0, 1f, 1f, 0, 0, 0, 0)
            val u1 = MotionEvent.obtain(t1, t1 + 50L, MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, arrayOf(p0, p1), arrayOf(c0, c1), 0, 0, 1f, 1f, 0, 0, 0, 0)
            val u0 = MotionEvent.obtain(t1, t1 + 60L, MotionEvent.ACTION_UP, xPrimary, yPrimary, 0)
            view.onTouchEvent(d0); view.onTouchEvent(d1); view.onTouchEvent(u1); view.onTouchEvent(u0)
            d0.recycle(); d1.recycle(); u1.recycle(); u0.recycle()
            ShadowLooper.idleMainLooper(220L, TimeUnit.MILLISECONDS)

            assertEquals("\u001b[<2;$primaryX;${primaryY}M\u001b[<2;$primaryX;${primaryY}m", ptyWrites.toString())
            assertEquals(0, twoFingerTapCount)

            // 3. Two-finger tap with midpoint anchor -> right click at midpoint (distinct from primary finger)
            ptyWrites.setLength(0)
            view.configureTouchMouseSimulation(
                true,
                TerminalEmulator.MOUSE_LEFT_BUTTON,
                TerminalEmulator.MOUSE_RIGHT_BUTTON,
                false
            )
            val t2 = t1 + 400L
            val md0 = MotionEvent.obtain(t2, t2, MotionEvent.ACTION_DOWN, xPrimary, yPrimary, 0)
            val md1 = MotionEvent.obtain(t2, t2 + 15L, MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, arrayOf(p0, p1), arrayOf(c0, c1), 0, 0, 1f, 1f, 0, 0, 0, 0)
            val mu1 = MotionEvent.obtain(t2, t2 + 50L, MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, arrayOf(p0, p1), arrayOf(c0, c1), 0, 0, 1f, 1f, 0, 0, 0, 0)
            val mu0 = MotionEvent.obtain(t2, t2 + 60L, MotionEvent.ACTION_UP, xPrimary, yPrimary, 0)
            view.onTouchEvent(md0); view.onTouchEvent(md1); view.onTouchEvent(mu1); view.onTouchEvent(mu0)
            md0.recycle(); md1.recycle(); mu1.recycle(); mu0.recycle()
            ShadowLooper.idleMainLooper(220L, TimeUnit.MILLISECONDS)

            val midColRow = view.getColumnAndRow((xPrimary + xSecond) * 0.5f, (yPrimary + ySecond) * 0.5f, false)
            val midX = midColRow[0] + 1
            val midY = midColRow[1] + 1
            assertTrue(midX != primaryX && midY != primaryY)
            assertEquals("\u001b[<2;$midX;${midY}M\u001b[<2;$midX;${midY}m", ptyWrites.toString())

            // 4. Disabling touch mouse simulation falls back cleanly to shell gestures
            ptyWrites.setLength(0)
            view.configureTouchMouseSimulation(
                false,
                TerminalView.TOUCH_MOUSE_ACTION_SHELL_GESTURE,
                TerminalView.TOUCH_MOUSE_ACTION_SHELL_GESTURE,
                true
            )
            val t3 = t2 + 400L
            val fd0 = MotionEvent.obtain(t3, t3, MotionEvent.ACTION_DOWN, xLeft, yLeft, 0)
            val fu0 = MotionEvent.obtain(t3, t3 + 25L, MotionEvent.ACTION_UP, xLeft, yLeft, 0)
            view.onTouchEvent(fd0); view.onTouchEvent(fu0)
            fd0.recycle(); fu0.recycle()
            ShadowLooper.idleMainLooper(220L, TimeUnit.MILLISECONDS)
            assertEquals("", ptyWrites.toString())
            assertEquals(1, singleTapCount)
        } finally {
            testEmulator?.destroy()
            session.finishIfRunning()
            activityController.pause().stop().destroy()
        }
    }

    @Test
    fun terminalView_overscrollEdgeEffect_smoothScrollbarFade_andBoundaryHaptics() {
        val activityController = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = activityController.get()
        val view = TerminalView(activity, null)
        activity.setContentView(view)
        view.setTerminalViewClient(object : TerminalViewClient {
            override fun onScale(scale: Float): Float = 1.0f
            override fun onSingleTapUp(e: MotionEvent) {}
            override fun shouldBackButtonBeMappedToEscape(): Boolean = false
            override fun shouldEnforceCharBasedInput(): Boolean = false
            override fun shouldUseCtrlSpaceWorkaround(): Boolean = false
            override fun isTerminalViewSelected(): Boolean = true
            override fun copyModeChanged(copyMode: Boolean) {}
            override fun onKeyDown(keyCode: Int, e: android.view.KeyEvent, session: TerminalSession?): Boolean = false
            override fun onKeyUp(keyCode: Int, e: android.view.KeyEvent): Boolean = false
            override fun onLongPress(event: MotionEvent): Boolean = false
            override fun readControlKey(): Boolean = false
            override fun readAltKey(): Boolean = false
            override fun readShiftKey(): Boolean = false
            override fun readFnKey(): Boolean = false
            override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession?): Boolean = false
            override fun onEmulatorSet() {}
            override fun logError(tag: String?, message: String?) {}
            override fun logWarn(tag: String?, message: String?) {}
            override fun logInfo(tag: String?, message: String?) {}
            override fun logDebug(tag: String?, message: String?) {}
            override fun logVerbose(tag: String?, message: String?) {}
            override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) {}
            override fun logStackTrace(tag: String?, e: Exception?) {}
        })
        view.setTypeface(Typeface.MONOSPACE)
        view.setTextSize(14)

        val sessionClient = object : TerminalSessionClient {
            override fun onTextChanged(changedSession: TerminalSession) {}
            override fun onTitleChanged(updatedSession: TerminalSession) {}
            override fun onSessionFinished(finishedSession: TerminalSession) {}
            override fun onCopyTextToClipboard(session: TerminalSession, text: String?) {}
            override fun onPasteTextFromClipboard(session: TerminalSession?) {}
            override fun onBell(session: TerminalSession) {}
            override fun onColorsChanged(changedSession: TerminalSession) {}
            override fun onTerminalCursorStateChange(cursorVisible: Boolean) {}
            override fun setTerminalShellPid(session: TerminalSession, pid: Int) {}
            override fun getTerminalCursorStyle(): Int = 2
            override fun logError(tag: String?, message: String?) {}
            override fun logWarn(tag: String?, message: String?) {}
            override fun logInfo(tag: String?, message: String?) {}
            override fun logDebug(tag: String?, message: String?) {}
            override fun logVerbose(tag: String?, message: String?) {}
            override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) {}
            override fun logStackTrace(tag: String?, e: Exception?) {}
        }
        val session = TerminalSession("/bin/sh", "/", emptyArray(), emptyArray(), 100, sessionClient)

        try {
            view.attachSession(session)
            view.measure(
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1200, View.MeasureSpec.EXACTLY)
            )
            view.layout(0, 0, 800, 1200)
            view.updateSize()

            // Fill enough lines so transcript scrollback exists
            val sb = StringBuilder()
            for (i in 0 until 80) {
                sb.append("line ").append(i).append("\r\n")
            }
            val bytes = sb.toString().toByteArray(Charsets.UTF_8)
            view.mEmulator.append(bytes, bytes.size)

            // Drag finger upward past bottom boundary (mTopRow == 0) to pull bottom EdgeEffect
            view.configureGestures(false, true, true, true, true, true, true)
            val t0 = SystemClock.uptimeMillis()
            val down = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, 400f, 600f, 0)
            val move1 = MotionEvent.obtain(t0, t0 + 16L, MotionEvent.ACTION_MOVE, 400f, 450f, 0)
            val move2 = MotionEvent.obtain(t0, t0 + 32L, MotionEvent.ACTION_MOVE, 400f, 300f, 0)
            val up = MotionEvent.obtain(t0, t0 + 48L, MotionEvent.ACTION_UP, 400f, 300f, 0)
            view.onTouchEvent(down)
            view.onTouchEvent(move1)
            view.onTouchEvent(move2)
            view.onTouchEvent(up)
            down.recycle(); move1.recycle(); move2.recycle(); up.recycle()

            val bottomEdgeField = TerminalView::class.java.getDeclaredField("mBottomEdgeEffect")
            bottomEdgeField.isAccessible = true
            val bottomEdge = bottomEdgeField.get(view) as android.widget.EdgeEffect
            assertFalse("Bottom EdgeEffect should be active after overscroll at bottom", bottomEdge.isFinished)

            // Scroll up into history so scrollbar awakens, then verify fade clears alpha smoothly
            view.scrollBy(0, 0)
            val awakenMethod = TerminalView::class.java.getDeclaredMethod("awakenCustomScrollbar")
            awakenMethod.isAccessible = true
            awakenMethod.invoke(view)

            val alphaField = TerminalView::class.java.getDeclaredField("mScrollbarAlpha")
            alphaField.isAccessible = true
            assertTrue(alphaField.getFloat(view) > 0f)

            ShadowLooper.idleMainLooper(1600L, TimeUnit.MILLISECONDS)
            assertEquals(0f, alphaField.getFloat(view), 0.01f)

            // Blinker rate 0 restores visible blink state
            view.mEmulator.setCursorBlinkState(false)
            assertTrue(view.setTerminalCursorBlinkerRate(0))
            assertTrue(view.mEmulator.shouldCursorBeVisible())
        } finally {
            session.finishIfRunning()
            activityController.pause().stop().destroy()
        }
    }

    @Test
    fun terminalView_tuiScrollRouting_twoFingerPageUpDown_liveCoords_and_historyBypass() {
        val activityController = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = activityController.get()
        val view = TerminalView(activity, null)
        activity.setContentView(view)
        view.setTerminalViewClient(object : TerminalViewClient {
            override fun onScale(scale: Float): Float = 1.0f
            override fun onSingleTapUp(e: MotionEvent) {}
            override fun shouldBackButtonBeMappedToEscape(): Boolean = false
            override fun shouldEnforceCharBasedInput(): Boolean = false
            override fun shouldUseCtrlSpaceWorkaround(): Boolean = false
            override fun isTerminalViewSelected(): Boolean = true
            override fun copyModeChanged(copyMode: Boolean) {}
            override fun onKeyDown(keyCode: Int, e: android.view.KeyEvent, session: TerminalSession?): Boolean = false
            override fun onKeyUp(keyCode: Int, e: android.view.KeyEvent): Boolean = false
            override fun onLongPress(event: MotionEvent): Boolean = false
            override fun readControlKey(): Boolean = false
            override fun readAltKey(): Boolean = false
            override fun readShiftKey(): Boolean = false
            override fun readFnKey(): Boolean = false
            override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession?): Boolean = false
            override fun onEmulatorSet() {}
            override fun logError(tag: String?, message: String?) {}
            override fun logWarn(tag: String?, message: String?) {}
            override fun logInfo(tag: String?, message: String?) {}
            override fun logDebug(tag: String?, message: String?) {}
            override fun logVerbose(tag: String?, message: String?) {}
            override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) {}
            override fun logStackTrace(tag: String?, e: Exception?) {}
        })
        view.setTypeface(Typeface.MONOSPACE)
        view.setTextSize(14)

        val ptyWrites = StringBuilder()
        val sessionClient = object : TerminalSessionClient {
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
        val recordingOutput = object : TerminalOutput() {
            override fun write(data: ByteArray, offset: Int, count: Int) {
                ptyWrites.append(String(data, offset, count, Charsets.UTF_8))
            }
            override fun titleChanged(oldTitle: String?, newTitle: String?) {}
            override fun onCopyTextToClipboard(text: String?) {}
            override fun onPasteTextFromClipboard() {}
            override fun onBell() {}
            override fun onColorsChanged() {}
        }
        val session = TerminalSession("/bin/sh", "/", emptyArray(), emptyArray(), 200, sessionClient)
        var testEmulator: TerminalEmulator? = null

        try {
            view.attachSession(session)
            view.measure(
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1200, View.MeasureSpec.EXACTLY)
            )
            view.layout(0, 0, 800, 1200)
            view.updateSize()
            testEmulator = TerminalEmulator(
                recordingOutput,
                view.mEmulator.mColumns,
                view.mEmulator.mRows,
                view.mEmulator.cellWidthPixels,
                view.mEmulator.cellHeightPixels,
                200,
                sessionClient
            )
            view.mTermSession = null
            view.mEmulator = testEmulator
            view.configureGestures(false, true, true, true, true, true, false)
            view.configureTouchMouseSimulation(
                true,
                TerminalEmulator.MOUSE_LEFT_BUTTON,
                TerminalEmulator.MOUSE_RIGHT_BUTTON,
                true
            )
            view.configureTuiScroll(
                TerminalView.TUI_SCROLL_MODE_AUTO,
                TerminalView.TUI_SCROLL_MODE_AUTO,
                1.0f,
                false
            )

            // 1. Main screen with history AND mouse tracking -> 2-finger scroll bypasses mouse tracking to scroll transcript history
            val lines = StringBuilder()
            val lineCount = view.mEmulator.mRows + 60
            for (i in 0 until lineCount) lines.append("line ").append(i).append("\r\n")
            lines.append("\u001b[?1000h\u001b[?1006h")
            val mainBytes = lines.toString().toByteArray(Charsets.UTF_8)
            view.mEmulator.append(mainBytes, mainBytes.size)
            assertFalse(view.mEmulator.isAlternateBufferActive)
            assertTrue(view.mEmulator.isMouseTrackingActive)
            assertTrue(view.mEmulator.activeTranscriptRows > 0)

            val slop = ViewConfiguration.get(app).scaledTouchSlop.toFloat()
            val lockShift = (slop * 1.5f).coerceAtLeast(36f)
            val p0 = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER }
            val p1 = MotionEvent.PointerProperties().apply { id = 1; toolType = MotionEvent.TOOL_TYPE_FINGER }
            fun twoFingerDrag(tBase: Long, x0: Float, x1: Float, yStart: Float, dyTotal: Float) {
                val c0 = MotionEvent.PointerCoords().apply { x = x0; y = yStart }
                val c1 = MotionEvent.PointerCoords().apply { x = x1; y = yStart }
                val lc0 = MotionEvent.PointerCoords().apply { x = x0; y = yStart + lockShift }
                val lc1 = MotionEvent.PointerCoords().apply { x = x1; y = yStart + lockShift }
                val mc0 = MotionEvent.PointerCoords().apply { x = x0; y = yStart + lockShift + dyTotal }
                val mc1 = MotionEvent.PointerCoords().apply { x = x1; y = yStart + lockShift + dyTotal }
                val d0 = MotionEvent.obtain(tBase, tBase, MotionEvent.ACTION_DOWN, x0, yStart, 0)
                val d1 = MotionEvent.obtain(tBase, tBase + 10L, MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, arrayOf(p0, p1), arrayOf(c0, c1), 0, 0, 1f, 1f, 0, 0, 0, 0)
                val m1 = MotionEvent.obtain(tBase, tBase + 22L, MotionEvent.ACTION_MOVE, 2, arrayOf(p0, p1), arrayOf(lc0, lc1), 0, 0, 1f, 1f, 0, 0, 0, 0)
                val m2 = MotionEvent.obtain(tBase, tBase + 35L, MotionEvent.ACTION_MOVE, 2, arrayOf(p0, p1), arrayOf(mc0, mc1), 0, 0, 1f, 1f, 0, 0, 0, 0)
                val u1 = MotionEvent.obtain(tBase, tBase + 50L, MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, arrayOf(p0, p1), arrayOf(mc0, mc1), 0, 0, 1f, 1f, 0, 0, 0, 0)
                val u0 = MotionEvent.obtain(tBase, tBase + 60L, MotionEvent.ACTION_UP, x0, yStart + lockShift + dyTotal, 0)
                view.onTouchEvent(d0); view.onTouchEvent(d1); view.onTouchEvent(m1); view.onTouchEvent(m2); view.onTouchEvent(u1); view.onTouchEvent(u0)
                d0.recycle(); d1.recycle(); m1.recycle(); m2.recycle(); u1.recycle(); u0.recycle()
            }

            val t0 = SystemClock.uptimeMillis()
            twoFingerDrag(t0, 200f, 350f, 300f, (slop * 4f).coerceAtLeast(140f))
            assertTrue("2-finger scroll in main screen should scroll transcript history", view.topRow < 0)
            assertEquals("", ptyWrites.toString())

            // Reset topRow back to 0 and test alt-screen without mouse tracking -> PageUp/PageDown (NOT Shift+Up/Down)
            view.setTopRow(0)
            val altNoMouse = "\u001b[?1000l\u001b[?1049h\u001b[H"
            view.mEmulator.append(altNoMouse.toByteArray(Charsets.UTF_8), altNoMouse.length)
            assertTrue(view.mEmulator.isAlternateBufferActive)
            assertFalse(view.mEmulator.isMouseTrackingActive)

            ptyWrites.setLength(0)
            twoFingerDrag(t0 + 200L, 200f, 350f, 300f, (slop * 6f).coerceAtLeast(220f))
            val altWrites = ptyWrites.toString()
            assertTrue("Expected PageUp (\u001b[5~) in alt screen, got: $altWrites", altWrites.contains("\u001b[5~"))
            assertFalse("Must not send Shift+Up (\u001b[1;2A)", altWrites.contains("\u001b[1;2A"))

            // 3. Alt-screen WITH mouse tracking -> 2-finger scroll sends SGR wheel at live finger midpoint (not hardcoded center)
            val altMouse = "\u001b[?1000h\u001b[?1006h"
            view.mEmulator.append(altMouse.toByteArray(Charsets.UTF_8), altMouse.length)
            assertTrue(view.mEmulator.isMouseTrackingActive)
            ptyWrites.setLength(0)
            val fx0 = 40f
            val fx1 = 80f
            val fyStart = 120f
            val dragDist = (slop * 4f).coerceAtLeast(140f)
            val expectedMid = view.getColumnAndRow((fx0 + fx1) * 0.5f, fyStart + lockShift + dragDist, false)
            twoFingerDrag(t0 + 400L, fx0, fx1, fyStart, dragDist)
            val wheelWrites = ptyWrites.toString()
            assertTrue(
                "Expected SGR wheel up at col=${expectedMid[0] + 1}, got: $wheelWrites",
                wheelWrites.contains("\u001b[<64;${expectedMid[0] + 1};${expectedMid[1] + 1}M")
            )

            // 4. Invert TUI scroll flips wheel up -> wheel down
            ptyWrites.setLength(0)
            view.configureTuiScroll(
                TerminalView.TUI_SCROLL_MODE_AUTO,
                TerminalView.TUI_SCROLL_MODE_AUTO,
                1.0f,
                true
            )
            twoFingerDrag(t0 + 600L, fx0, fx1, fyStart, dragDist)
            assertTrue(
                "Inverted TUI scroll should send wheel down (65), got: $ptyWrites",
                ptyWrites.toString().contains("\u001b[<65;")
            )

            // 5. Disabling touch mouse on main screen allows 1-finger drag to scroll transcript history
            val exitAlt = "\u001b[?1049l\u001b[?1000h\u001b[?1006h"
            view.mEmulator.append(exitAlt.toByteArray(Charsets.UTF_8), exitAlt.length)
            view.setTopRow(0)
            view.configureTouchMouseSimulation(
                false,
                TerminalView.TOUCH_MOUSE_ACTION_SHELL_GESTURE,
                TerminalView.TOUCH_MOUSE_ACTION_SHELL_GESTURE,
                true
            )
            ptyWrites.setLength(0)
            val sd = MotionEvent.obtain(t0 + 800L, t0 + 800L, MotionEvent.ACTION_DOWN, 400f, 300f, 0)
            val sm1 = MotionEvent.obtain(t0 + 800L, t0 + 815L, MotionEvent.ACTION_MOVE, 400f, 350f, 0)
            val sm2 = MotionEvent.obtain(t0 + 800L, t0 + 830L, MotionEvent.ACTION_MOVE, 400f, 650f, 0)
            val su = MotionEvent.obtain(t0 + 800L, t0 + 845L, MotionEvent.ACTION_UP, 400f, 650f, 0)
            view.onTouchEvent(sd); view.onTouchEvent(sm1); view.onTouchEvent(sm2); view.onTouchEvent(su)
            sd.recycle(); sm1.recycle(); sm2.recycle(); su.recycle()
            assertTrue("1-finger drag with touchMouse disabled should scroll history", view.topRow < 0)
            assertEquals("", ptyWrites.toString())
        } finally {
            testEmulator?.destroy()
            session.finishIfRunning()
            activityController.pause().stop().destroy()
        }
    }

    @Test
    fun terminalView_pinchZoom_defersPtyResizeUntilFlush() {
        val activityController = Robolectric.buildActivity(Activity::class.java).create().start().resume()
        val activity = activityController.get()
        val view = TerminalView(activity, null)
        activity.setContentView(view)
        activityController.visible()
        ShadowLooper.idleMainLooper()
        view.setTerminalViewClient(object : TerminalViewClient {
            override fun onScale(scale: Float): Float = 1.0f
            override fun onSingleTapUp(e: MotionEvent) {}
            override fun shouldBackButtonBeMappedToEscape(): Boolean = false
            override fun shouldEnforceCharBasedInput(): Boolean = false
            override fun shouldUseCtrlSpaceWorkaround(): Boolean = false
            override fun isTerminalViewSelected(): Boolean = true
            override fun copyModeChanged(copyMode: Boolean) {}
            override fun onKeyDown(keyCode: Int, e: android.view.KeyEvent, session: TerminalSession?): Boolean = false
            override fun onKeyUp(keyCode: Int, e: android.view.KeyEvent): Boolean = false
            override fun onLongPress(event: MotionEvent): Boolean = false
            override fun readControlKey(): Boolean = false
            override fun readAltKey(): Boolean = false
            override fun readShiftKey(): Boolean = false
            override fun readFnKey(): Boolean = false
            override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession?): Boolean = false
            override fun onEmulatorSet() {}
            override fun logError(tag: String?, message: String?) {}
            override fun logWarn(tag: String?, message: String?) {}
            override fun logInfo(tag: String?, message: String?) {}
            override fun logDebug(tag: String?, message: String?) {}
            override fun logVerbose(tag: String?, message: String?) {}
            override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) {}
            override fun logStackTrace(tag: String?, e: Exception?) {}
        })
        view.setTypeface(Typeface.MONOSPACE)
        view.setTextSize(14)

        val sessionClient = object : TerminalSessionClient {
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
        val session = TerminalSession("/bin/sh", "/", emptyArray(), emptyArray(), 200, sessionClient)

        try {
            view.attachSession(session)
            view.measure(
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1200, View.MeasureSpec.EXACTLY)
            )
            view.layout(0, 0, 800, 1200)
            view.updateSize()
            assertTrue("TerminalView must be attached to window for throttled zoom", view.isAttachedToWindow)
            assertFalse("Initial attach should not leave deferred PTY resize", view.mHasDeferredPtyResize)
            val cols14 = view.mEmulator.mColumns
            val rows14 = view.mEmulator.mRows

            // Robolectric legacy Paint reports constant glyph metrics regardless of textSize;
            // simulate a grid dimension delta before each throttled zoom frame so updateSize(false) executes.
            view.mEmulator.resize(40, 10, 1, 1, false)

            // Throttled zoom step 1: applies renderer/grid without notifying PTY
            view.setTextSize(18, true)
            ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
            assertEquals(18, view.mRenderer.mTextSize)
            assertEquals(cols14, view.mEmulator.mColumns)
            assertEquals(rows14, view.mEmulator.mRows)
            assertTrue("Zoom frame must mark PTY resize as deferred", view.mHasDeferredPtyResize)

            // Throttled zoom step 2: updates grid again and keeps PTY resize deferred
            view.mEmulator.resize(50, 12, 1, 1, false)
            view.setTextSize(22, true)
            ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
            assertEquals(22, view.mRenderer.mTextSize)
            assertEquals(cols14, view.mEmulator.mColumns)
            assertTrue("Subsequent zoom frame must keep PTY resize deferred", view.mHasDeferredPtyResize)

            // Case A: flushPendingTextSize() with no pending size (already applied on prior frame)
            view.flushPendingTextSize()
            assertFalse("flushPendingTextSize() must flush deferred PTY resize even when mPendingTextSize == -1", view.mHasDeferredPtyResize)

            // Case B: flushPendingTextSize() with a queued pending size matching current mRenderer.mTextSize
            view.mEmulator.resize(45, 11, 1, 1, false)
            view.setTextSize(18, true)
            ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
            assertTrue(view.mHasDeferredPtyResize)
            view.setTextSize(18, true)
            view.flushPendingTextSize()
            assertFalse("flushPendingTextSize() must flush deferred PTY resize even when pending size equals current renderer size", view.mHasDeferredPtyResize)

            // Case C: flushPendingTextSize() with a new queued pending size
            view.mEmulator.resize(42, 10, 1, 1, false)
            view.setTextSize(20, true)
            ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
            assertTrue(view.mHasDeferredPtyResize)
            view.setTextSize(24, true)
            view.flushPendingTextSize()
            assertEquals(24, view.mRenderer.mTextSize)
            assertFalse("flushPendingTextSize() must flush deferred PTY resize after applying pending size", view.mHasDeferredPtyResize)
            ShadowLooper.idleMainLooper()
        } finally {
            session.finishIfRunning()
            activityController.pause().stop().destroy()
            ShadowLooper.idleMainLooper()
        }
    }
}
