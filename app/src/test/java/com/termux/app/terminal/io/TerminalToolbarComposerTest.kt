package com.termux.app.terminal.io

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalToolbarComposerTest {

    private class RecordingTarget(private val running: Boolean, private val emulator: Boolean) :
        TerminalToolbarViewPager.ComposerSessionTarget {
        val pasted = mutableListOf<String>()
        val written = mutableListOf<String>()
        var finishedActionCount = 0

        override fun isRunning(): Boolean = running
        override fun hasEmulator(): Boolean = emulator
        override fun paste(text: String) {
            pasted.add(text)
        }
        override fun write(text: String) {
            written.add(text)
        }
        override fun onSessionFinishedAction() {
            finishedActionCount++
        }
    }

    @Test
    fun insertWithoutEnterUsesPasteOnly() {
        val target = RecordingTarget(running = true, emulator = true)
        TerminalToolbarViewPager.dispatchComposerText(target, "tolong cek file ini\ndan rapikan", false)

        assertEquals(listOf("tolong cek file ini\ndan rapikan"), target.pasted)
        assertTrue(target.written.isEmpty())
    }

    @Test
    fun sendWithEnterUsesPasteThenCarriageReturn() {
        val target = RecordingTarget(running = true, emulator = true)
        TerminalToolbarViewPager.dispatchComposerText(target, "buatkan unit test", true)

        assertEquals(listOf("buatkan unit test"), target.pasted)
        assertEquals(listOf("\r"), target.written)
    }

    @Test
    fun emptySendWritesCarriageReturnOnly() {
        val target = RecordingTarget(running = true, emulator = true)
        TerminalToolbarViewPager.dispatchComposerText(target, "", true)

        assertTrue(target.pasted.isEmpty())
        assertEquals(listOf("\r"), target.written)
    }

    @Test
    fun fallsBackToWriteWhenEmulatorMissing() {
        val target = RecordingTarget(running = true, emulator = false)
        TerminalToolbarViewPager.dispatchComposerText(target, "ls -la", true)

        assertTrue(target.pasted.isEmpty())
        assertEquals(listOf("ls -la", "\r"), target.written)
    }

    @Test
    fun finishedSessionRemovesSessionOnlyWhenSubmitting() {
        val insertTarget = RecordingTarget(running = false, emulator = true)
        TerminalToolbarViewPager.dispatchComposerText(insertTarget, "ignored", false)
        assertEquals(0, insertTarget.finishedActionCount)

        val sendTarget = RecordingTarget(running = false, emulator = true)
        TerminalToolbarViewPager.dispatchComposerText(sendTarget, "ignored", true)
        assertEquals(1, sendTarget.finishedActionCount)
        assertTrue(sendTarget.pasted.isEmpty())
        assertTrue(sendTarget.written.isEmpty())
    }

    @Test
    fun composerHeightExpandsBetweenOneAndEightLinesAndTogglesScrollbar() {
        val density = 3.0f
        val extraKeysTwoRows = 225
        val heights = (1..8).map { lines ->
            TerminalToolbarViewPager.computeComposerToolbarHeightPx(extraKeysTwoRows, lines, 54, density)
        }
        val nineLinesClamped = TerminalToolbarViewPager.computeComposerToolbarHeightPx(extraKeysTwoRows, 9, 54, density)
        val twelveLinesClamped = TerminalToolbarViewPager.computeComposerToolbarHeightPx(extraKeysTwoRows, 12, 54, density)

        // Strictly grows monotonically from 1 up to 8 lines regardless of Extra Keys height
        for (i in 0 until heights.size - 1) {
            assertTrue("Line ${i + 2} should be taller than line ${i + 1}", heights[i] < heights[i + 1])
        }
        assertEquals(heights[7], nineLinesClamped)
        assertEquals(heights[7], twelveLinesClamped)

        // Vertical scrollbar only activates once lines exceed 8
        for (lines in 1..8) {
            assertFalse(TerminalToolbarViewPager.shouldShowComposerScrollbar(lines))
        }
        assertTrue(TerminalToolbarViewPager.shouldShowComposerScrollbar(9))
    }

    @Test
    fun toolbarHeightInterpolatesSmoothlyBetweenExtraKeysAndComposer() {
        assertEquals(225, TerminalToolbarViewPager.interpolateToolbarHeightPx(225, 132, 0f))
        assertEquals(179, TerminalToolbarViewPager.interpolateToolbarHeightPx(225, 132, 0.5f))
        assertEquals(132, TerminalToolbarViewPager.interpolateToolbarHeightPx(225, 132, 1f))
        // Clamps out-of-range offsets safely
        assertEquals(225, TerminalToolbarViewPager.interpolateToolbarHeightPx(225, 132, -0.2f))
        assertEquals(132, TerminalToolbarViewPager.interpolateToolbarHeightPx(225, 132, 1.3f))
    }

    @Test
    fun toolbarPagerInterceptsThumbArcSwipesAndRespectsPopupLock() {
        val touchSlop = 24
        // Pure horizontal or slight thumb arc (~30-40 deg) intercepts quickly
        assertTrue(TerminalToolbarPager.shouldInterceptHorizontalToolbarSwipe(-30f, 8f, touchSlop, 40L, false))
        assertTrue(TerminalToolbarPager.shouldInterceptHorizontalToolbarSwipe(30f, -22f, touchSlop, 60L, false))

        // Vertical popup swipe (steep upward movement) or locked popup must NOT intercept
        assertFalse(TerminalToolbarPager.shouldInterceptHorizontalToolbarSwipe(5f, -40f, touchSlop, 50L, false))
        assertFalse(TerminalToolbarPager.shouldInterceptHorizontalToolbarSwipe(-40f, 0f, touchSlop, 50L, true))

        // Stationary long-press with tiny finger wobble (>320ms) must NOT trigger swipe
        assertFalse(TerminalToolbarPager.shouldInterceptHorizontalToolbarSwipe(19f, 5f, touchSlop, 450L, false))
    }

    @Test
    fun toolbarPagerResolvesPageSwitchEffortlesslyOnDragOrFlick() {
        val width = 1440
        val density = 3.0f

        // Short thumb drag >= 52dp (156px) toggles mode either way
        assertEquals(1, TerminalToolbarPager.resolveTargetToolbarPage(0, -170f, 0f, width, density))
        assertEquals(0, TerminalToolbarPager.resolveTargetToolbarPage(1, 170f, 0f, width, density))
        assertEquals(1, TerminalToolbarPager.resolveTargetToolbarPage(0, 170f, 0f, width, density))

        // Gentle fast flick >= 180dp/s toggles even over tiny distance
        assertEquals(1, TerminalToolbarPager.resolveTargetToolbarPage(0, -40f, -220f, width, density))
        assertEquals(0, TerminalToolbarPager.resolveTargetToolbarPage(1, 40f, 220f, width, density))

        // Tiny accidental tap jitter stays on current page
        assertEquals(0, TerminalToolbarPager.resolveTargetToolbarPage(0, -20f, -40f, width, density))
        assertEquals(1, TerminalToolbarPager.resolveTargetToolbarPage(1, 20f, 40f, width, density))

        // Reversed flick velocity back toward origin cancels page flip even past drag threshold
        assertEquals(0, TerminalToolbarPager.resolveTargetToolbarPage(0, -220f, 260f, width, density))
        assertEquals(1, TerminalToolbarPager.resolveTargetToolbarPage(1, 220f, -260f, width, density))
    }

    @Test
    fun composerDispatchWithResult_returnsFalseWhenSessionStopped() {
        val stoppedTarget = RecordingTarget(running = false, emulator = true)
        val ok = TerminalToolbarViewPager.dispatchComposerTextWithResult(stoppedTarget, "keep-draft", false)
        assertFalse(ok)
        assertTrue(stoppedTarget.pasted.isEmpty())
        assertTrue(stoppedTarget.written.isEmpty())
        assertEquals(0, stoppedTarget.finishedActionCount)
    }
}
