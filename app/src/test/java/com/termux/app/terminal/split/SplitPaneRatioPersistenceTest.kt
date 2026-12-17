package com.termux.app.terminal.split

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SplitPaneRatioPersistenceTest {

    @Test
    fun serializeAndDeserialize_v2RoundTripAndClamping() {
        val state = SplitPaneState(
            preset = SplitLayoutPreset.SPLIT_3_LEFT_WIDE,
            paneSessionHandles = listOf("s1", "s2", "s3"),
            activeSlotIndex = 1,
            primaryRatio = 0.625f,
            secondaryRatio = 0.375f
        )
        val encoded = SplitPaneLayoutEngine.serializeState(state)
        assertNotNull(encoded)
        assertTrue("Expected v2 serialization, got $encoded", encoded!!.startsWith("v2|"))

        val decoded = SplitPaneLayoutEngine.deserializeState(encoded)
        assertNotNull(decoded)
        assertEquals(SplitLayoutPreset.SPLIT_3_LEFT_WIDE, decoded!!.preset)
        assertEquals(listOf("s1", "s2", "s3"), decoded.paneSessionHandles)
        assertEquals(1, decoded.activeSlotIndex)
        assertEquals(0.625f, decoded.primaryRatio, 0.001f)
        assertEquals(0.375f, decoded.secondaryRatio, 0.001f)

        // Out-of-range ratios are clamped to [0.18, 0.82]
        val clamped = SplitPaneLayoutEngine.deserializeState("v2|split_2_v|0|s1,s2|0.0200|0.9900")!!
        assertEquals(0.18f, clamped.primaryRatio, 0.001f)
        assertEquals(0.82f, clamped.secondaryRatio, 0.001f)
    }

    @Test
    fun deserialize_v1RemainsCompatibleWithNaNRatios() {
        val decoded = SplitPaneLayoutEngine.deserializeState("v1|split_2_h|1|s1,s2")
        assertNotNull(decoded)
        assertEquals(SplitLayoutPreset.SPLIT_2_HORIZONTAL, decoded!!.preset)
        assertEquals(1, decoded.activeSlotIndex)
        assertTrue(decoded.primaryRatio.isNaN())
        assertTrue(decoded.secondaryRatio.isNaN())

        val v1Out = SplitPaneLayoutEngine.serializeState(decoded)
        assertEquals("v1|split_2_h|1|s1,s2", v1Out)
    }

    @Test
    fun restoreValidState_preservesRatiosOnSamePresetAndResetsOnDowngrade() {
        val state = SplitPaneState(
            preset = SplitLayoutPreset.SPLIT_3_TOP_WIDE,
            paneSessionHandles = listOf("s1", "s2", "s3"),
            activeSlotIndex = 0,
            primaryRatio = 0.70f,
            secondaryRatio = 0.40f
        )

        val preserved = SplitPaneLayoutEngine.restoreValidState(state, setOf("s1", "s2", "s3"))!!
        assertEquals(SplitLayoutPreset.SPLIT_3_TOP_WIDE, preserved.preset)
        assertEquals(0.70f, preserved.primaryRatio, 0.001f)
        assertEquals(0.40f, preserved.secondaryRatio, 0.001f)

        // Missing s3 downgrades to 2-pane layout, so preset ratios reset to NaN
        val downgraded = SplitPaneLayoutEngine.restoreValidState(state, setOf("s1", "s2"))!!
        assertEquals(2, downgraded.paneSessionHandles.size)
        assertTrue(downgraded.primaryRatio.isNaN())
        assertTrue(downgraded.secondaryRatio.isNaN())
    }
}
