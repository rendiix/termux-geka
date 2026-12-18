package com.termux.app.terminal.split

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SplitPaneLayoutEngineTest {

    @Test
    fun planSnapLayout_placesTargetInRequestedSlotAndUsesDistinctExistingSessions() {
        val current = SplitPaneState(
            preset = SplitLayoutPreset.SINGLE,
            paneSessionHandles = listOf("h1"),
            activeSlotIndex = 0
        )
        val plan = SplitPaneLayoutEngine.planSnapLayout(
            preset = SplitLayoutPreset.SPLIT_3_TOP_WIDE,
            targetSessionHandle = "h2",
            targetSlotIndex = 2,
            currentState = current,
            availableRunningHandles = listOf("h1", "h2"),
            availableOtherHandles = emptyList()
        )

        assertEquals(SplitLayoutPreset.SPLIT_3_TOP_WIDE, plan.preset)
        assertEquals(listOf("h1", null, "h2"), plan.slotHandles)
        assertEquals(2, plan.activeSlotIndex)
        assertEquals(1, plan.missingSlotsCount)

        val finalized = SplitPaneLayoutEngine.finalizeWithCreatedHandles(plan, listOf("h3"))
        assertEquals(SplitLayoutPreset.SPLIT_3_TOP_WIDE, finalized.preset)
        assertEquals(listOf("h1", "h3", "h2"), finalized.paneSessionHandles)
        assertEquals(2, finalized.activeSlotIndex)
        assertEquals("h2", finalized.activeSessionHandle)
        assertEquals(3, finalized.paneSessionHandles.distinct().size)
    }

    @Test
    fun finalizeWithCreatedHandles_downgradesPresetWhenMaxSessionsBlocksCreation() {
        val plan = SplitPaneLayoutEngine.planSnapLayout(
            preset = SplitLayoutPreset.SPLIT_4_GRID,
            targetSessionHandle = "h1",
            targetSlotIndex = 3,
            currentState = SplitPaneState(SplitLayoutPreset.SINGLE, listOf("h1"), 0),
            availableRunningHandles = listOf("h1", "h2"),
            availableOtherHandles = emptyList()
        )
        assertEquals(2, plan.missingSlotsCount)

        // Simulate only 1 extra session could be created before hitting MAX_SESSIONS
        val finalized = SplitPaneLayoutEngine.finalizeWithCreatedHandles(plan, listOf("h3"))
        assertEquals(SplitLayoutPreset.SPLIT_3_TOP_WIDE, finalized.preset)
        assertEquals(listOf("h2", "h3", "h1"), finalized.paneSessionHandles)
        assertEquals("h1", finalized.activeSessionHandle)
    }

    @Test
    fun closePane_downgradesLayoutAndAdjustsActiveSlot() {
        val state = SplitPaneState(
            preset = SplitLayoutPreset.SPLIT_4_GRID,
            paneSessionHandles = listOf("h1", "h2", "h3", "h4"),
            activeSlotIndex = 2
        )

        // Closing slot 0 before active shifts active index from 2 -> 1 and downgrades to 3 panes
        val afterClose0 = SplitPaneLayoutEngine.closePane(state, 0)
        assertEquals(SplitLayoutPreset.SPLIT_3_TOP_WIDE, afterClose0.preset)
        assertEquals(listOf("h2", "h3", "h4"), afterClose0.paneSessionHandles)
        assertEquals(1, afterClose0.activeSlotIndex)
        assertEquals("h3", afterClose0.activeSessionHandle)

        // Closing slot 2 -> downgrades to 2 vertical panes
        val afterClose2 = SplitPaneLayoutEngine.closePane(afterClose0, 2)
        assertEquals(SplitLayoutPreset.SPLIT_2_VERTICAL, afterClose2.preset)
        assertEquals(listOf("h2", "h3"), afterClose2.paneSessionHandles)
        assertEquals(1, afterClose2.activeSlotIndex)

        // Closing active slot -> collapses cleanly to SINGLE
        val afterClose1 = SplitPaneLayoutEngine.closePane(afterClose2, 1)
        assertEquals(SplitLayoutPreset.SINGLE, afterClose1.preset)
        assertEquals(listOf("h2"), afterClose1.paneSessionHandles)
        assertEquals(0, afterClose1.activeSlotIndex)
        assertFalse(afterClose1.isSplitMode)
    }

    @Test
    fun selectSession_focusesExistingVisiblePaneWithoutDuplicating() {
        val state = SplitPaneState(
            preset = SplitLayoutPreset.SPLIT_2_HORIZONTAL,
            paneSessionHandles = listOf("h1", "h2"),
            activeSlotIndex = 0
        )

        val focused = SplitPaneLayoutEngine.selectSession(state, "h2")
        assertEquals(listOf("h1", "h2"), focused.paneSessionHandles)
        assertEquals(1, focused.activeSlotIndex)
        assertTrue(focused.isSplitMode)

        val replaced = SplitPaneLayoutEngine.selectSession(focused, "h3")
        assertEquals(listOf("h1", "h3"), replaced.paneSessionHandles)
        assertEquals(1, replaced.activeSlotIndex)
    }

    @Test
    fun removeSession_collapsesExitedSplitPaneOrSwitchesSingleFallback() {
        val splitState = SplitPaneState(
            preset = SplitLayoutPreset.SPLIT_3_LEFT_WIDE,
            paneSessionHandles = listOf("h1", "h2", "h3"),
            activeSlotIndex = 0
        )
        val afterExit = SplitPaneLayoutEngine.removeSession(splitState, "h2", "h4")
        assertEquals(SplitLayoutPreset.SPLIT_2_HORIZONTAL, afterExit.preset)
        assertEquals(listOf("h1", "h3"), afterExit.paneSessionHandles)

        val singleState = SplitPaneState(
            preset = SplitLayoutPreset.SINGLE,
            paneSessionHandles = listOf("h1"),
            activeSlotIndex = 0
        )
        val afterSingleExit = SplitPaneLayoutEngine.removeSession(singleState, "h1", "h4")
        assertEquals(SplitLayoutPreset.SINGLE, afterSingleExit.preset)
        assertEquals(listOf("h4"), afterSingleExit.paneSessionHandles)
    }

    @Test
    fun swapPanes_swapsHandlesAndUpdatesActiveSlot() {
        val state = SplitPaneState(
            preset = SplitLayoutPreset.SPLIT_3_ROWS,
            paneSessionHandles = listOf("h1", "h2", "h3"),
            activeSlotIndex = 0
        )
        val swapped = SplitPaneLayoutEngine.swapPanes(state, 0, 2)
        assertEquals(listOf("h3", "h2", "h1"), swapped.paneSessionHandles)
        assertEquals(2, swapped.activeSlotIndex)

        // Out of bounds / same slot is a safe no-op
        assertEquals(swapped, SplitPaneLayoutEngine.swapPanes(swapped, 1, 1))
        assertEquals(swapped, SplitPaneLayoutEngine.swapPanes(swapped, 0, 9))
    }

    @Test
    fun parseEnabledPresets_enforcesMaxSixAndFallsBackWhenEmpty() {
        val allCsv = SplitLayoutPreset.entries.joinToString(",") { it.id }
        val parsed = SplitLayoutPreset.parseEnabledPresets(allCsv)
        assertEquals(SplitLayoutPreset.MAX_ENABLED_PRESETS, parsed.size)
        assertEquals(12, SplitLayoutPreset.entries.size)

        assertEquals(
            SplitLayoutPreset.DEFAULT_ENABLED_PRESETS,
            SplitLayoutPreset.parseEnabledPresets(" , invalid_id ")
        )
    }

    @Test
    fun autoForPaneCount_mapsCountsToExpectedPresets() {
        assertEquals(SplitLayoutPreset.SINGLE, SplitLayoutPreset.autoForPaneCount(1))
        assertEquals(SplitLayoutPreset.SPLIT_2_VERTICAL, SplitLayoutPreset.autoForPaneCount(2))
        assertEquals(SplitLayoutPreset.SPLIT_3_LEFT_WIDE, SplitLayoutPreset.autoForPaneCount(3))
        assertEquals(SplitLayoutPreset.SPLIT_4_GRID, SplitLayoutPreset.autoForPaneCount(4))
        assertEquals(SplitLayoutPreset.SPLIT_2_HORIZONTAL, SplitLayoutPreset.autoForPaneCount(2, SplitLayoutPreset.SPLIT_2_HORIZONTAL))
    }

    @Test
    fun placeSessionInLayout_placesMultiPaneViewersWithoutOverwritingOrStealingFocus() {
        val initial = SplitPaneState(
            preset = SplitLayoutPreset.SINGLE,
            paneSessionHandles = listOf("h1"),
            activeSlotIndex = 0
        )

        // Ensure P2 (agy-editor) with auto slot & focus=false
        val withEditor = SplitPaneLayoutEngine.placeSessionInLayout(
            currentState = initial,
            targetHandle = "h_editor",
            requestedPreset = null,
            autoPreset = true,
            requestedSlotIndex = null,
            focusTarget = false
        )
        assertEquals(SplitLayoutPreset.SPLIT_2_VERTICAL, withEditor.preset)
        assertEquals(listOf("h1", "h_editor"), withEditor.paneSessionHandles)
        assertEquals(0, withEditor.activeSlotIndex)
        assertEquals("h1", withEditor.activeSessionHandle)

        // Ensure P3 (agy-cmd) with auto slot & focus=false -> upgrades to 3l without overwriting P1 or P2
        val withCmd = SplitPaneLayoutEngine.placeSessionInLayout(
            currentState = withEditor,
            targetHandle = "h_cmd",
            requestedPreset = null,
            autoPreset = true,
            requestedSlotIndex = null,
            focusTarget = false
        )
        assertEquals(SplitLayoutPreset.SPLIT_3_LEFT_WIDE, withCmd.preset)
        assertEquals(listOf("h1", "h_editor", "h_cmd"), withCmd.paneSessionHandles)
        assertEquals(0, withCmd.activeSlotIndex)

        // Re-ensuring agy-editor is idempotent and does not duplicate or steal focus
        val reEnsured = SplitPaneLayoutEngine.placeSessionInLayout(
            currentState = withCmd,
            targetHandle = "h_editor",
            requestedPreset = null,
            autoPreset = true,
            requestedSlotIndex = null,
            focusTarget = false
        )
        assertEquals(withCmd, reEnsured)

        // Ensure P4 (agy-log) -> upgrades to 4 grid
        val withLog = SplitPaneLayoutEngine.placeSessionInLayout(
            currentState = reEnsured,
            targetHandle = "h_log",
            requestedPreset = null,
            autoPreset = true,
            requestedSlotIndex = null,
            focusTarget = false
        )
        assertEquals(SplitLayoutPreset.SPLIT_4_GRID, withLog.preset)
        assertEquals(listOf("h1", "h_editor", "h_cmd", "h_log"), withLog.paneSessionHandles)
        assertEquals(0, withLog.activeSlotIndex)

        // Closing single viewer pane steps down 4 -> 3l while preserving P1 focus
        val afterCloseLog = SplitPaneLayoutEngine.removeSessionsAutoLayout(withLog, setOf("h_log"), "h1")
        assertEquals(SplitLayoutPreset.SPLIT_3_LEFT_WIDE, afterCloseLog.preset)
        assertEquals(listOf("h1", "h_editor", "h_cmd"), afterCloseLog.paneSessionHandles)
        assertEquals(0, afterCloseLog.activeSlotIndex)

        // Closing prefix agy-* steps down 3l -> 1 (SINGLE) while keeping P1 active
        val afterClosePrefix = SplitPaneLayoutEngine.removeSessionsAutoLayout(
            afterCloseLog,
            setOf("h_editor", "h_cmd"),
            "h1"
        )
        assertEquals(SplitLayoutPreset.SINGLE, afterClosePrefix.preset)
        assertEquals(listOf("h1"), afterClosePrefix.paneSessionHandles)
        assertEquals(0, afterClosePrefix.activeSlotIndex)

        // Explicit preset + slot=0 + focus=false from SINGLE does not evict active h1
        val noFocusExplicitSlot = SplitPaneLayoutEngine.placeSessionInLayout(
            currentState = initial,
            targetHandle = "h2",
            requestedPreset = SplitLayoutPreset.SPLIT_2_VERTICAL,
            autoPreset = false,
            requestedSlotIndex = 0,
            focusTarget = false
        )
        assertEquals(SplitLayoutPreset.SPLIT_2_VERTICAL, noFocusExplicitSlot.preset)
        assertEquals(listOf("h2", "h1"), noFocusExplicitSlot.paneSessionHandles)
        assertEquals(1, noFocusExplicitSlot.activeSlotIndex)
        assertEquals("h1", noFocusExplicitSlot.activeSessionHandle)

        // Swapping non-active slots keeps activeSlotIndex on active session
        val threePanes = SplitPaneState(
            preset = SplitLayoutPreset.SPLIT_3_ROWS,
            paneSessionHandles = listOf("h1", "h2", "h3"),
            activeSlotIndex = 0
        )
        val swappedNonActive = SplitPaneLayoutEngine.swapPanes(threePanes, 1, 2)
        assertEquals(listOf("h1", "h3", "h2"), swappedNonActive.paneSessionHandles)
        assertEquals(0, swappedNonActive.activeSlotIndex)
    }

    @Test
    fun restoreValidState_preservesMultiPaneDowngradesCleanlyAndHandlesInvalidCandidates() {
        assertEquals(null, SplitPaneLayoutEngine.restoreValidState(null, setOf("h1")))
        assertEquals(
            null,
            SplitPaneLayoutEngine.restoreValidState(
                SplitPaneState(SplitLayoutPreset.SINGLE, emptyList(), 0),
                setOf("h1")
            )
        )
        assertEquals(
            null,
            SplitPaneLayoutEngine.restoreValidState(
                SplitPaneState(SplitLayoutPreset.SPLIT_2_HORIZONTAL, listOf("h1", "h2"), 1),
                setOf("h3")
            )
        )

        // Full restore when all handles remain alive
        val threePane = SplitPaneState(
            preset = SplitLayoutPreset.SPLIT_3_TOP_WIDE,
            paneSessionHandles = listOf("h1", "h2", "h3"),
            activeSlotIndex = 2
        )
        val restoredFull = SplitPaneLayoutEngine.restoreValidState(threePane, setOf("h1", "h2", "h3"))
        assertEquals(threePane, restoredFull)

        // Non-active slot h1 exits -> downgrades 3 -> 2 panes and preserves focus on h3 (now slot 1)
        val restoredDowngraded = SplitPaneLayoutEngine.restoreValidState(threePane, setOf("h2", "h3"))
        assertEquals(
            SplitPaneState(
                preset = SplitLayoutPreset.SPLIT_2_VERTICAL,
                paneSessionHandles = listOf("h2", "h3"),
                activeSlotIndex = 1
            ),
            restoredDowngraded
        )

        // Only 1 handle remains -> collapses to SINGLE
        val restoredSingle = SplitPaneLayoutEngine.restoreValidState(threePane, setOf("h2"))
        assertEquals(
            SplitPaneState(
                preset = SplitLayoutPreset.SINGLE,
                paneSessionHandles = listOf("h2"),
                activeSlotIndex = 0
            ),
            restoredSingle
        )

        // Duplicate handles are deduplicated and active handle lookup remains accurate
        val withDuplicates = SplitPaneState(
            preset = SplitLayoutPreset.SPLIT_3_LEFT_WIDE,
            paneSessionHandles = listOf("h1", "h1", "h2"),
            activeSlotIndex = 2
        )
        val restoredDedup = SplitPaneLayoutEngine.restoreValidState(withDuplicates, setOf("h1", "h2"))
        assertEquals(
            SplitPaneState(
                preset = SplitLayoutPreset.SPLIT_2_HORIZONTAL,
                paneSessionHandles = listOf("h1", "h2"),
                activeSlotIndex = 1
            ),
            restoredDedup
        )
    }

    @Test
    fun serializeAndDeserializeState_roundTripsPresetsAndRejectsInvalidPayloads() {
        val states = listOf(
            SplitPaneState(SplitLayoutPreset.SINGLE, listOf("h1"), 0),
            SplitPaneState(SplitLayoutPreset.SPLIT_2_HORIZONTAL, listOf("h1", "h2"), 1),
            SplitPaneState(SplitLayoutPreset.SPLIT_3_TOP_WIDE, listOf("h1", "h2", "h3"), 2),
            SplitPaneState(SplitLayoutPreset.SPLIT_4_GRID, listOf("h1", "h2", "h3", "h4"), 3)
        )
        for (state in states) {
            val encoded = SplitPaneLayoutEngine.serializeState(state)
            assertEquals(state, SplitPaneLayoutEngine.deserializeState(encoded))
        }

        // Invalid / empty inputs
        assertEquals(null, SplitPaneLayoutEngine.serializeState(null))
        assertEquals(null, SplitPaneLayoutEngine.serializeState(SplitPaneState(SplitLayoutPreset.SINGLE, emptyList(), 0)))
        assertEquals(null, SplitPaneLayoutEngine.serializeState(SplitPaneState(SplitLayoutPreset.SINGLE, listOf("bad|handle"), 0)))
        assertEquals(null, SplitPaneLayoutEngine.deserializeState(null))
        assertEquals(null, SplitPaneLayoutEngine.deserializeState("   "))
        assertEquals(null, SplitPaneLayoutEngine.deserializeState("v2|split_2_h|0|h1,h2"))
        assertEquals(null, SplitPaneLayoutEngine.deserializeState("v1|unknown_preset|0|h1,h2"))
        assertEquals(null, SplitPaneLayoutEngine.deserializeState("v1|split_2_h|notanint|h1,h2"))
        assertEquals(null, SplitPaneLayoutEngine.deserializeState("v1|split_2_h|0| , "))

        // Deduplicates handles and clamps out-of-bounds activeSlotIndex
        val deserialized = SplitPaneLayoutEngine.deserializeState("v1|split_2_v|99|h1,h1,h2")
        assertEquals(
            SplitPaneState(
                preset = SplitLayoutPreset.SPLIT_2_VERTICAL,
                paneSessionHandles = listOf("h1", "h2"),
                activeSlotIndex = 1
            ),
            deserialized
        )

        // Combined deserialize + restoreValidState lifecycle cases
        val encodedThree = SplitPaneLayoutEngine.serializeState(
            SplitPaneState(SplitLayoutPreset.SPLIT_3_LEFT_WIDE, listOf("h1", "h2", "h3"), 2)
        )
        val parsedThree = SplitPaneLayoutEngine.deserializeState(encodedThree)
        assertEquals(
            SplitPaneState(SplitLayoutPreset.SPLIT_3_LEFT_WIDE, listOf("h1", "h2", "h3"), 2),
            SplitPaneLayoutEngine.restoreValidState(parsedThree, setOf("h1", "h2", "h3"))
        )
        assertEquals(
            SplitPaneState(SplitLayoutPreset.SPLIT_2_HORIZONTAL, listOf("h1", "h3"), 1),
            SplitPaneLayoutEngine.restoreValidState(parsedThree, setOf("h1", "h3"))
        )
        assertEquals(
            null,
            SplitPaneLayoutEngine.restoreValidState(parsedThree, setOf("new_uuid_1", "new_uuid_2"))
        )
    }

    @Test
    fun placeSessionInLayout_preservesRatiosOnSamePresetAndHonorsSlotWhenShrinking() {
        val current = SplitPaneState(
            preset = SplitLayoutPreset.SPLIT_2_VERTICAL,
            paneSessionHandles = listOf("h1", "h2"),
            activeSlotIndex = 0,
            primaryRatio = 0.72f,
            secondaryRatio = 0.50f
        )
        val reEnsured = SplitPaneLayoutEngine.placeSessionInLayout(
            currentState = current,
            targetHandle = "h2",
            requestedPreset = null,
            autoPreset = true,
            requestedSlotIndex = null,
            focusTarget = false
        )
        assertEquals(SplitLayoutPreset.SPLIT_2_VERTICAL, reEnsured.preset)
        assertEquals(0.72f, reEnsured.primaryRatio, 0.001f)
        assertEquals(0.50f, reEnsured.secondaryRatio, 0.001f)

        // Shrinking 3 -> 2 with target h3 requested at slot 0 and focus=false keeps h3 at slot 0 and active h1 at slot 1
        val three = SplitPaneState(
            preset = SplitLayoutPreset.SPLIT_3_LEFT_WIDE,
            paneSessionHandles = listOf("h1", "h2", "h3"),
            activeSlotIndex = 0
        )
        val shrunk = SplitPaneLayoutEngine.placeSessionInLayout(
            currentState = three,
            targetHandle = "h3",
            requestedPreset = SplitLayoutPreset.SPLIT_2_VERTICAL,
            autoPreset = false,
            requestedSlotIndex = 0,
            focusTarget = false
        )
        assertEquals(SplitLayoutPreset.SPLIT_2_VERTICAL, shrunk.preset)
        assertEquals(listOf("h3", "h1"), shrunk.paneSessionHandles)
        assertEquals(1, shrunk.activeSlotIndex)
        assertEquals("h1", shrunk.activeSessionHandle)
    }

    @Test
    fun removeSessionsAutoLayout_ignoresNonVisibleHandles_andRestoreCapsHandlesToMaxFour() {
        val current = SplitPaneState(
            preset = SplitLayoutPreset.SPLIT_2_HORIZONTAL,
            paneSessionHandles = listOf("h1", "h2"),
            activeSlotIndex = 1,
            primaryRatio = 0.35f,
            secondaryRatio = Float.NaN
        )
        val unchanged = SplitPaneLayoutEngine.removeSessionsAutoLayout(current, setOf("h_bg_1", "h_bg_2"), "h1")
        assertEquals(
            "Removing non-visible sessions must preserve current split preset and ratios",
            current,
            unchanged
        )

        val oversized = SplitPaneState(
            preset = SplitLayoutPreset.SPLIT_4_GRID,
            paneSessionHandles = listOf("h1", "h2", "h3", "h4", "h5"),
            activeSlotIndex = 1
        )
        val restored = SplitPaneLayoutEngine.restoreValidState(oversized, setOf("h1", "h2", "h3", "h4", "h5"))!!
        assertEquals(SplitLayoutPreset.SPLIT_4_GRID, restored.preset)
        assertEquals(4, restored.paneSessionHandles.size)
        assertEquals(listOf("h1", "h2", "h3", "h4"), restored.paneSessionHandles)

        val deserializedOversized = SplitPaneLayoutEngine.deserializeState("v1|split_4_grid|0|h1,h2,h3,h4,h5")!!
        assertEquals(4, deserializedOversized.paneSessionHandles.size)
    }
}
