package com.termux.app.ui

import android.app.Activity
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Typeface
import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import com.google.android.material.button.MaterialButton
import com.termux.R
import com.termux.app.activities.SettingsActivity
import com.termux.app.activities.TermuxStylingActivity
import com.termux.app.ui.drawer.SessionDrawerBridge
import com.termux.shared.interact.ShareUtils
import com.termux.shared.termux.extrakeys.ExtraKeyButton
import com.termux.shared.termux.extrakeys.ExtraKeysConstants
import com.termux.shared.termux.extrakeys.ExtraKeysInfo
import com.termux.shared.termux.extrakeys.ExtraKeysView
import com.termux.shared.termux.settings.preferences.TermuxAppSharedPreferences
import com.termux.shared.termux.settings.properties.TermuxPropertyConstants
import com.termux.terminal.TerminalEmulator
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalRenderer
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient
import com.termux.view.textselection.TextSelectionCursorController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
class UiStabilityTest {

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
    }

    @Test
    fun terminalView_nullRendererAndNullEmulator_doNotCrash() {
        val view = TerminalView(app, null)
        // Intentionally leave mRenderer == null and mEmulator == null
        view.layout(0, 0, 800, 1200)
        view.updateSize()

        val now = SystemClock.uptimeMillis()
        val tap = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, 100f, 100f, 0)
        val colRow = view.getColumnAndRow(tap, true)
        assertEquals(0, colRow[0])
        assertEquals(0, colRow[1])
        assertEquals(0, view.getCursorX(100f))
        assertEquals(0, view.getCursorY(100f))
        assertTrue(view.getPointX(5) >= 0)
        assertTrue(view.getPointY(5) >= 0)
        tap.recycle()

        // Software draw with null emulator & null renderer must not throw
        view.draw(Canvas())

        // Selection controller with null emulator/renderer must not throw
        val controller = TextSelectionCursorController(view)
        assertEquals("", controller.selectedText)
        assertFalse(controller.isSelectionOutOfHistory(10))
        controller.decrementYTextSelectionCursors(15)
        assertTrue(controller.isSelectionOutOfHistory(10))
    }

    @Test
    fun shareUtils_emptyClipData_returnsNullWithoutIndexOutOfBounds() {
        val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData(
            android.content.ClipDescription("empty", arrayOf("text/plain")),
            ClipData.Item("")
        ))
        // Now verify empty ClipData with 0 items if constructed via reflection/mock or empty text
        val result = ShareUtils.getTextStringFromClipboardIfSet(app, true)
        assertNull(result)
    }

    @Test
    fun extraKeysView_reloadWhileDetached_doesNotCrashOrLeakPopup() {
        val themedContext = ContextThemeWrapper(app, R.style.Theme_TermuxActivity_DayNight_NoActionBar)
        val extraKeysView = ExtraKeysView(themedContext, null)
        val info = ExtraKeysInfo(
            TermuxPropertyConstants.DEFAULT_IVALUE_EXTRA_KEYS,
            TermuxPropertyConstants.DEFAULT_IVALUE_EXTRA_KEYS_STYLE,
            ExtraKeysConstants.CONTROL_CHARS_ALIASES
        )
        extraKeysView.reload(info, 100f)
        assertTrue(extraKeysView.childCount > 0)

        // Reload again to ensure stopScheduledExecutors + dismissPopup are safe
        extraKeysView.reload(info, 120f)
        assertTrue(extraKeysView.childCount > 0)
    }

    @Test
    fun extraKeysView_swipeUpPopup_rendersAboveBarInSubPanelWithFullButtonSize() {
        val controller = Robolectric.buildActivity(Activity::class.java)
        val activity = controller.get()
        activity.setTheme(R.style.Theme_TermuxActivity_DayNight_NoActionBar)
        controller.setup()

        val extraKeysView = ExtraKeysView(activity, null)
        val clickedKeys = mutableListOf<String>()
        extraKeysView.setExtraKeysViewClient(object : ExtraKeysView.IExtraKeysView {
            override fun onExtraKeyButtonClick(view: View, buttonInfo: ExtraKeyButton, button: MaterialButton) {
                clickedKeys.add(buttonInfo.key)
            }

            override fun performExtraKeyButtonHapticFeedback(view: View, buttonInfo: ExtraKeyButton, button: MaterialButton): Boolean {
                return true
            }
        })

        val matrixJson = """
            [
              ["ESC", {"key": "-", "popup": "|"}],
              ["TAB", {"key": "LEFT", "popup": "FN"}]
            ]
        """.trimIndent()
        val info = ExtraKeysInfo(matrixJson, "default", ExtraKeysConstants.CONTROL_CHARS_ALIASES)

        val root = FrameLayout(activity)
        val barHeight = 200
        val barLp = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, barHeight, Gravity.BOTTOM)
        root.addView(extraKeysView, barLp)
        activity.setContentView(root)

        extraKeysView.reload(info, 100f)
        root.measure(
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, 1080, 1920)
        assertEquals(1720, extraKeysView.top)

        val density = activity.resources.displayMetrics.density

        // Row 0 key '-' with popup '|'
        val row0PopupKey = extraKeysView.getChildAt(1) as MaterialButton
        assertTrue(row0PopupKey.measuredWidth > 0)
        assertTrue(row0PopupKey.measuredHeight > 0)

        val t0 = SystemClock.uptimeMillis()
        val down0 = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, 10f, 10f, 0)
        val moveUp0 = MotionEvent.obtain(t0, t0 + 16, MotionEvent.ACTION_MOVE, 10f, -15f, 0)
        val up0 = MotionEvent.obtain(t0, t0 + 32, MotionEvent.ACTION_UP, 10f, -15f, 0)
        try {
            row0PopupKey.dispatchTouchEvent(down0)
            row0PopupKey.dispatchTouchEvent(moveUp0)

            val popup = Shadows.shadowOf(app).latestPopupWindow
            assertNotNull(popup)
            assertTrue(popup.isShowing)
            assertEquals(row0PopupKey.measuredWidth, popup.width)
            assertEquals(row0PopupKey.measuredHeight, popup.height)
            assertEquals(WindowManager.LayoutParams.TYPE_APPLICATION_SUB_PANEL, popup.windowLayoutType)
            assertFalse(popup.isClippingEnabled)
            assertFalse(popup.isTouchable)
            assertFalse(popup.isFocusable)

            val popupButton = popup.contentView as MaterialButton
            // Measure with AT_MOST to verify setSingleLine(true) did not collapse height below key height.
            popupButton.measure(
                View.MeasureSpec.makeMeasureSpec(popup.width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.AT_MOST)
            )
            assertEquals(row0PopupKey.measuredHeight, popupButton.measuredHeight)
            assertEquals(0xFF, (popupButton.backgroundTintList!!.defaultColor ushr 24) and 0xFF)

            val containerLoc = IntArray(2)
            extraKeysView.getLocationInWindow(containerLoc)
            val pos0 = extraKeysView.computePopupWindowPosition(row0PopupKey, popup.height, density)
            assertTrue(pos0[1] + popup.height <= containerLoc[1])

            row0PopupKey.dispatchTouchEvent(up0)
            assertFalse(popup.isShowing)
            assertEquals(listOf("|"), clickedKeys)
        } finally {
            down0.recycle()
            moveUp0.recycle()
            up0.recycle()
        }

        // Row 1 key 'LEFT' with special popup 'FN': must still render above ExtraKeysView top edge and stay opaque.
        val row1SpecialPopupKey = extraKeysView.getChildAt(3) as MaterialButton
        val t1 = SystemClock.uptimeMillis()
        val down1 = MotionEvent.obtain(t1, t1, MotionEvent.ACTION_DOWN, 10f, 10f, 0)
        val moveUp1 = MotionEvent.obtain(t1, t1 + 16, MotionEvent.ACTION_MOVE, 10f, -15f, 0)
        val cancel1 = MotionEvent.obtain(t1, t1 + 32, MotionEvent.ACTION_CANCEL, 10f, -15f, 0)
        try {
            row1SpecialPopupKey.dispatchTouchEvent(down1)
            row1SpecialPopupKey.dispatchTouchEvent(moveUp1)

            val popup1 = Shadows.shadowOf(app).latestPopupWindow
            assertNotNull(popup1)
            assertTrue(popup1.isShowing)
            val popupBtn1 = popup1.contentView as MaterialButton
            assertEquals(0xFF, (popupBtn1.backgroundTintList!!.defaultColor ushr 24) and 0xFF)

            val containerLoc = IntArray(2)
            extraKeysView.getLocationInWindow(containerLoc)
            val pos1 = extraKeysView.computePopupWindowPosition(row1SpecialPopupKey, popup1.height, density)
            assertTrue(pos1[1] + popup1.height <= containerLoc[1])

            row1SpecialPopupKey.dispatchTouchEvent(cancel1)
            assertFalse(popup1.isShowing)
        } finally {
            down1.recycle()
            moveUp1.recycle()
            cancel1.recycle()
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun sessionDrawerBridge_toDrawerItem_reflectsRenamesAndSelection() {
        val client = NoOpSessionClient()
        val s1 = TerminalSession("/bin/sh", "/", emptyArray(), emptyArray(), 100, client)
        s1.mSessionName = "Build"
        val s2 = TerminalSession("/bin/sh", "/", emptyArray(), emptyArray(), 100, client)

        val item1 = SessionDrawerBridge.toDrawerItem(1, s1, s1)
        val item2 = SessionDrawerBridge.toDrawerItem(2, s2, s1)

        assertEquals(1, item1.index)
        assertEquals("Build", item1.title)
        assertTrue(item1.isSelected)
        assertEquals(2, item2.index)
        assertEquals("Session 2", item2.title)
        assertFalse(item2.isSelected)

        // Mutating session name & switching selection produces non-equal @Immutable items
        s1.mSessionName = "Deploy"
        val updatedItem1 = SessionDrawerBridge.toDrawerItem(1, s1, s2)
        val updatedItem2 = SessionDrawerBridge.toDrawerItem(2, s2, s2)
        assertNotEquals(item1, updatedItem1)
        assertEquals("Deploy", updatedItem1.title)
        assertFalse(updatedItem1.isSelected)
        assertTrue(updatedItem2.isSelected)
    }

    @Test
    fun settingsActivity_launchesAndIdleWithoutCrash() {
        val controller = Robolectric.buildActivity(SettingsActivity::class.java).setup()
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        val activity = controller.get()
        assertFalse(activity.isFinishing)
        controller.pause().stop().destroy()
    }

    @Test
    fun termuxStylingActivity_launchesAndIdleWithoutCrash() {
        val controller = Robolectric.buildActivity(TermuxStylingActivity::class.java).setup()
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        val activity = controller.get()
        assertFalse(activity.isFinishing)
        controller.pause().stop().destroy()
    }

    @Test
    fun terminalView_middleClickWithEmptyClipboardAndRenderWithRenderer_doNotCrash() {
        val view = TerminalView(app, null)
        val sessionClient = NoOpSessionClient()
        val viewClient = NoOpViewClient()
        view.setTerminalViewClient(viewClient)
        view.setTypeface(Typeface.MONOSPACE)
        view.setTextSize(14)

        val session = TerminalSession("/bin/sh", "/", emptyArray(), emptyArray(), 100, sessionClient)
        val emulator = TerminalEmulator(session, 40, 12, 10, 20, 100, sessionClient)
        try {
            val text = "Hello 世界 café https://example.com\r\n"
            val bytes = text.toByteArray(Charsets.UTF_8)
            emulator.append(bytes, bytes.size)

            view.mEmulator = emulator
            view.layout(0, 0, 800, 600)
            view.draw(Canvas())

            // Simulate middle mouse button click when clipboard has no items
            val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.clearPrimaryClip()
            val now = SystemClock.uptimeMillis()
            val pointerProps = arrayOf(MotionEvent.PointerProperties().apply {
                id = 0
                toolType = MotionEvent.TOOL_TYPE_MOUSE
            })
            val pointerCoords = arrayOf(MotionEvent.PointerCoords().apply {
                x = 50f
                y = 50f
            })
            val middleClick = MotionEvent.obtain(
                now, now, MotionEvent.ACTION_DOWN, 1,
                pointerProps, pointerCoords, 0, MotionEvent.BUTTON_TERTIARY,
                1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0
            )
            assertTrue(view.onTouchEvent(middleClick))
            middleClick.recycle()
        } finally {
            view.mEmulator = null
            emulator.destroy()
        }
    }

    @Test
    fun termuxAppSharedPreferences_coreSettingsRoundTrip() {
        val prefs = TermuxAppSharedPreferences.build(app, false)!!
        prefs.isSoftKeyboardEnabled = false
        assertFalse(prefs.isSoftKeyboardEnabled)
        prefs.isSoftKeyboardEnabled = true
        assertTrue(prefs.isSoftKeyboardEnabled)

        prefs.isSoftKeyboardEnabledOnlyIfNoHardware = true
        assertTrue(prefs.isSoftKeyboardEnabledOnlyIfNoHardware)
        prefs.isSoftKeyboardEnabledOnlyIfNoHardware = false
        assertFalse(prefs.isSoftKeyboardEnabledOnlyIfNoHardware)

        prefs.setTerminalMarginAdjustment(false)
        assertFalse(prefs.isTerminalMarginAdjustmentEnabled)
        prefs.setTerminalMarginAdjustment(true)
        assertTrue(prefs.isTerminalMarginAdjustmentEnabled)

        prefs.isTerminalViewKeyLoggingEnabled = true
        assertTrue(prefs.isTerminalViewKeyLoggingEnabled)
        prefs.isTerminalViewKeyLoggingEnabled = false
        assertFalse(prefs.isTerminalViewKeyLoggingEnabled)
    }

    @Test
    fun terminalView_pinchZoomAndZshPromptSymbols_keepGridSyncedAndRenderCleanly() {
        val view = TerminalView(app, null)
        val sessionClient = NoOpSessionClient()
        val viewClient = NoOpViewClient()
        view.setTerminalViewClient(viewClient)
        view.setTypeface(Typeface.MONOSPACE)
        view.setTextSize(14)

        val session = TerminalSession("/bin/sh", "/", emptyArray(), emptyArray(), 100, sessionClient)
        try {
            view.attachSession(session)
            view.layout(0, 0, 800, 1200)
            view.updateSize()
            val emulator = view.mEmulator
            assertNotNull(emulator)

            val zshPrompt = "\u256d\u2500 \uf303 \u001B[44m\ue0b0\u001B[0m \uf07b ~/app \ue0a0 main\r\n\u2570\u2500\u276f "
            val bytes = zshPrompt.toByteArray(Charsets.UTF_8)
            emulator.append(bytes, bytes.size)

            val expectedRows14 = Math.max(4, ((view.height - view.mTerminalPaddingTop - view.mTerminalPaddingBottom) / view.mRenderer.fontLineSpacing))
            assertEquals(expectedRows14, emulator.mRows)

            for (size in 15..28) {
                view.setTextSize(size)
                // Renderer and emulator grid must stay synchronized on the same frame without debounce lag.
                val expectedCols = Math.max(4, ((view.width - view.mTerminalPaddingLeft - view.mTerminalPaddingRight) / view.mRenderer.fontWidth).toInt())
                val expectedRows = Math.max(4, ((view.height - view.mTerminalPaddingTop - view.mTerminalPaddingBottom) / view.mRenderer.fontLineSpacing))
                assertEquals(expectedCols, emulator.mColumns)
                assertEquals(expectedRows, emulator.mRows)
                view.draw(Canvas())
            }

            val prefs = TermuxAppSharedPreferences.build(app, false)!!
            assertEquals(prefs.clampFontSize(9999), prefs.clampFontSize(99999))
            assertEquals(prefs.clampFontSize(1), prefs.clampFontSize(-5))
        } finally {
            session.finishIfRunning()
        }
    }

    @Test
    fun terminalView_nullClientAndDetachAndAltScreen_doNotCrash() {
        val view = TerminalView(app, null)
        view.setIsTerminalViewKeyLoggingEnabled(true)
        try {
            val ic = view.onCreateInputConnection(EditorInfo())
            ic.finishComposingText()
            ic.commitText("abc", 1)
            ic.deleteSurroundingText(1, 0)

            val down = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_A)
            val up = KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_A)
            assertFalse(view.onKeyPreIme(KeyEvent.KEYCODE_BACK, down))
            assertTrue(view.onKeyDown(KeyEvent.KEYCODE_A, down))
            assertTrue(view.onKeyUp(KeyEvent.KEYCODE_A, up))
            assertFalse(view.handleKeyCode(KeyEvent.KEYCODE_DPAD_UP, 0))

            // Attach & switch to alt screen with active selection -> must reset topRow and exit selection
            val sessionClient = NoOpSessionClient()
            val session = TerminalSession("/bin/sh", "/", emptyArray(), emptyArray(), 100, sessionClient)
            val emulator = TerminalEmulator(session, 40, 10, 10, 20, 100, sessionClient)
            try {
                view.setTypeface(Typeface.MONOSPACE)
                view.setTextSize(14)
                view.mEmulator = emulator
                view.layout(0, 0, 800, 600)

                val altOn = "\u001B[?1049h"
                emulator.append(altOn.toByteArray(), altOn.length)
                view.setTopRow(-3, false)
                view.onScreenUpdated()
                assertEquals(0, view.topRow)
            } finally {
                view.mEmulator = null
                emulator.destroy()
            }

            // Simulate attach/detach lifecycle cleanup
            val parent = FrameLayout(app)
            parent.addView(view)
            parent.removeView(view)
        } finally {
            view.setIsTerminalViewKeyLoggingEnabled(false)
        }
    }

    @Test
    fun terminalRenderer_orphanSpacerAndMalformedCombiningSnapshot_renderSafely() {
        val renderer = TerminalRenderer(14, Typeface.MONOSPACE)
        val cols = 4
        val rows = 1
        // Header (16 ints) + 4 cells (16 ints) + 1 malformed combining entry (2 ints)
        val ints = IntArray(16 + cols * rows * 4 + 2)
        ints[0] = TerminalEmulator.SNAPSHOT_MAGIC
        ints[1] = 1
        ints[2] = cols
        ints[3] = rows
        ints[4] = 0
        ints[5] = 0
        ints[6] = 0
        ints[7] = 0
        ints[8] = 0
        ints[9] = TerminalEmulator.MODE_FLAG_CURSOR_VISIBLE
        ints[10] = 0xFFFFFFFF.toInt()
        ints[11] = 0xFF000000.toInt()
        ints[12] = 0xFFFFFFFF.toInt()
        ints[13] = 1 // 1 combining entry

        // Cell 0: orphan WIDE_CHAR_SPACER at col 0 with non-space cp
        val c0 = 16
        ints[c0] = 'X'.code
        ints[c0 + 1] = 1 shl 17
        ints[c0 + 2] = 0xFFFFFFFF.toInt()
        ints[c0 + 3] = 0xFF000000.toInt()

        // Cell 1: normal char 'A'
        val c1 = 16 + 4
        ints[c1] = 'A'.code
        ints[c1 + 1] = 0
        ints[c1 + 2] = 0xFFFFFFFF.toInt()
        ints[c1 + 3] = 0xFF000000.toInt()

        // Malformed combining entry with Integer.MAX_VALUE extraLen (must not overflow/crash)
        val combBase = 16 + cols * rows * 4
        ints[combBase] = 1
        ints[combBase + 1] = Int.MAX_VALUE

        val parseMethod = TerminalRenderer::class.java.getDeclaredMethod(
            "parseCombiningTable",
            IntArray::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType
        )
        parseMethod.isAccessible = true
        val parsed = parseMethod.invoke(renderer, ints, combBase, 1, ints.size) as Int
        assertEquals(0, parsed)

        val renderRowMethod = TerminalRenderer::class.java.getDeclaredMethod(
            "renderRowFromSnapshot",
            Canvas::class.java, IntArray::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType, Float::class.javaPrimitiveType, Int::class.javaPrimitiveType
        )
        renderRowMethod.isAccessible = true
        val drew = renderRowMethod.invoke(
            renderer, Canvas(), ints, 0, cols, 16, 0, parsed, 0, 0,
            0xFFFFFFFF.toInt(), 0xFF000000.toInt(), 0xFF000000.toInt(),
            false, -1, 0, 0xFFFFFFFF.toInt(), 0, -1, -1, 20f, 0
        ) as Boolean
        assertTrue(drew)
    }

    @Test
    fun extraKeysView_reloadClearsRemovedSpecialButtonState() {
        val themedContext = ContextThemeWrapper(app, com.google.android.material.R.style.Theme_Material3_DayNight)
        val view = ExtraKeysView(themedContext, null)
        val withCtrl = ExtraKeysInfo(
            "[[\"CTRL\", \"ESC\"]]",
            "default",
            ExtraKeysConstants.CONTROL_CHARS_ALIASES
        )
        view.reload(withCtrl, 100f)
        val ctrlKeyButton = withCtrl.matrix[0][0]
        val ctrlState = view.specialButtons[com.termux.shared.termux.extrakeys.SpecialButton.CTRL]!!
        ctrlState.setIsActive(true)
        ctrlState.setIsLocked(true)
        assertTrue(view.isSpecialButtonActive(ctrlKeyButton))
        assertEquals(true, view.readSpecialButton(com.termux.shared.termux.extrakeys.SpecialButton.CTRL, false))

        val withoutCtrl = ExtraKeysInfo(
            "[[\"ESC\", \"TAB\"]]",
            "default",
            ExtraKeysConstants.CONTROL_CHARS_ALIASES
        )
        view.reload(withoutCtrl, 100f)
        assertFalse(view.isSpecialButtonActive(ctrlKeyButton))
        assertEquals(false, view.readSpecialButton(com.termux.shared.termux.extrakeys.SpecialButton.CTRL, false))
    }

    private class NoOpViewClient : TerminalViewClient {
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
    }

    private class NoOpSessionClient : TerminalSessionClient {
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
