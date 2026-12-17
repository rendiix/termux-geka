package com.termux.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RenderNode
import android.graphics.Typeface
import com.termux.terminal.TerminalEmulator
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.lang.reflect.Field
import java.lang.reflect.Method

@RunWith(RobolectricTestRunner::class)
class TerminalRendererApiCompatTest {

    private class HardwareFlagCanvas : Canvas() {
        val recordedRenderNodes = mutableListOf<RenderNode>()
        var throwOnDrawRenderNode = false

        override fun isHardwareAccelerated(): Boolean = true

        override fun drawRenderNode(renderNode: RenderNode) {
            if (throwOnDrawRenderNode) {
                throw IllegalStateException("Simulated drawRenderNode failure")
            }
            recordedRenderNodes.add(renderNode)
        }
    }

    private fun getApi29RowCacheField(renderer: TerminalRenderer): Any? {
        val field: Field = TerminalRenderer::class.java.getDeclaredField("mApi29RowCache")
        field.isAccessible = true
        return field.get(renderer)
    }

    private fun buildSnapshotInts(cols: Int, rows: Int, text: String): IntArray {
        val ints = IntArray(16 + cols * rows * 4)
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
        ints[13] = 0
        for (c in 0 until minOf(cols, text.length)) {
            val off = 16 + c * 4
            ints[off] = text[c].code
            ints[off + 1] = 0
            ints[off + 2] = 0xFFFFFFFF.toInt()
            ints[off + 3] = 0xFF000000.toInt()
        }
        return ints
    }

    private fun invokeRenderRow(renderer: TerminalRenderer, canvas: Canvas, ints: IntArray, cols: Int, cellBottom: Float, cursorX: Int = 0): Boolean {
        val m: Method = TerminalRenderer::class.java.getDeclaredMethod(
            "renderRowFromSnapshot",
            Canvas::class.java, IntArray::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType, Float::class.javaPrimitiveType, Int::class.javaPrimitiveType
        )
        m.isAccessible = true
        return m.invoke(
            renderer, canvas, ints, 0, cols, 16, 0, 0, 0, 0,
            0xFFFFFFFF.toInt(), 0xFF000000.toInt(), 0xFF000000.toInt(),
            false, cursorX, 0, 0xFFFFFFFF.toInt(), 0, -1, -1, cellBottom, 0
        ) as Boolean
    }

    @Test
    @Config(sdk = [26])
    fun render_api26_loadsRendererAndDrawsWithoutApi29RowCache() {
        val renderer = TerminalRenderer(14, Typeface.MONOSPACE)
        assertNull(getApi29RowCacheField(renderer))
        val ints = buildSnapshotInts(8, 1, "API26")
        val bmp = Bitmap.createBitmap(400, 100, Bitmap.Config.ARGB_8888)
        val hwLikeCanvas = object : Canvas(bmp) {
            override fun isHardwareAccelerated(): Boolean = true
        }
        assertTrue(invokeRenderRow(renderer, hwLikeCanvas, ints, 8, renderer.fontLineSpacing.toFloat()))
        assertNull(getApi29RowCacheField(renderer))
    }

    @Test
    @Config(sdk = [28])
    fun render_api28_fullEmulatorRenderNeverInstantiatesApi29RowCache() {
        val renderer = TerminalRenderer(14, Typeface.MONOSPACE)
        val client = NoOpSessionClient()
        val session = TerminalSession("/bin/sh", "/", emptyArray(), emptyArray(), 100, client)
        val emulator = TerminalEmulator(session, 20, 6, 10, 20, 100, client)
        try {
            val payload = "API28\r\n\u001B[32mGreen\u001B[0m\r\n".toByteArray(Charsets.UTF_8)
            emulator.append(payload, payload.size)

            val hwLikeCanvas = object : Canvas() {
                override fun isHardwareAccelerated(): Boolean = true
            }
            renderer.render(emulator, hwLikeCanvas, 0, -1, -1, -1, -1, true, false)
            assertNull("API 28 must never instantiate Api29RowCache", getApi29RowCacheField(renderer))
        } finally {
            emulator.destroy()
        }
    }

    @Test
    @Config(sdk = [29])
    fun api29RowCache_recordHitDiscardAndInvalidate_workOnApi29() {
        verifyApi29RowCacheLifecycle()
    }

    @Test
    @Config(sdk = [34])
    fun api29RowCache_recordHitDiscardAndInvalidate_workOnApi34() {
        verifyApi29RowCacheLifecycle()
    }

    private fun verifyApi29RowCacheLifecycle() {
        val renderer = TerminalRenderer(14, Typeface.MONOSPACE)
        val api29Class = Class.forName("com.termux.view.TerminalRenderer\$Api29RowCache")
        val createMethod = api29Class.getDeclaredMethod("create")
        createMethod.isAccessible = true
        val cache = createMethod.invoke(null)
        assertNotNull(cache)

        val rowCacheIface = Class.forName("com.termux.view.TerminalRenderer\$RowCache")
        val beginFrame = rowCacheIface.getDeclaredMethod("beginFrame").apply { isAccessible = true }
        val drawIfCached = rowCacheIface.getDeclaredMethod(
            "drawIfCached", Canvas::class.java, Long::class.javaPrimitiveType, Int::class.javaPrimitiveType, Float::class.javaPrimitiveType
        ).apply { isAccessible = true }
        val beginRecord = rowCacheIface.getDeclaredMethod(
            "beginRecord", Long::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType
        ).apply { isAccessible = true }
        val endRecord = rowCacheIface.getDeclaredMethod(
            "endRecord", Canvas::class.java, Float::class.javaPrimitiveType
        ).apply { isAccessible = true }
        val invalidateAll = rowCacheIface.getDeclaredMethod("invalidateAll").apply { isAccessible = true }

        val hwCanvas = HardwareFlagCanvas()
        val key1 = 0x1122334455667788L
        val key2 = 0x2233445566778899L
        val epoch = 1
        val w = 320
        val h = renderer.fontLineSpacing.coerceAtLeast(1)

        // 1. Initial miss
        beginFrame.invoke(cache)
        assertFalse(drawIfCached.invoke(cache, hwCanvas, key1, epoch, 0f) as Boolean)

        // 2. Record key1 and draw at cellTop = 24f
        val rc = beginRecord.invoke(cache, key1, epoch, w, h) as Canvas
        val ints = buildSnapshotInts(8, 1, "CACHE")
        assertTrue(invokeRenderRow(renderer, rc, ints, 8, h.toFloat(), cursorX = -1))
        endRecord.invoke(cache, hwCanvas, 24f)
        assertEquals(1, hwCanvas.recordedRenderNodes.size)

        // 3. Cache hit for key1
        beginFrame.invoke(cache)
        assertTrue(drawIfCached.invoke(cache, hwCanvas, key1, epoch, 48f) as Boolean)
        assertEquals(2, hwCanvas.recordedRenderNodes.size)

        // 4. Failed recording (drawTarget = null) must discard display list and NOT pollute cache
        beginRecord.invoke(cache, key2, epoch, w, h)
        endRecord.invoke(cache, null, 0f)
        assertFalse(drawIfCached.invoke(cache, hwCanvas, key2, epoch, 0f) as Boolean)

        // 5. Epoch mismatch misses
        assertFalse(drawIfCached.invoke(cache, hwCanvas, key1, epoch + 1, 0f) as Boolean)

        // 6. invalidateAll clears all epochs
        invalidateAll.invoke(cache)
        assertFalse(drawIfCached.invoke(cache, hwCanvas, key1, epoch, 0f) as Boolean)

        // 7. Re-record key1 and verify drawAt exception keeps canvas translation balanced
        beginFrame.invoke(cache)
        val rc2 = beginRecord.invoke(cache, key1, epoch, w, h) as Canvas
        assertTrue(invokeRenderRow(renderer, rc2, ints, 8, h.toFloat(), cursorX = -1))
        hwCanvas.throwOnDrawRenderNode = true
        var threw = false
        try {
            endRecord.invoke(cache, hwCanvas, 30f)
        } catch (t: Throwable) {
            threw = true
        }
        assertTrue(threw)
        hwCanvas.throwOnDrawRenderNode = false
        // Translation should have been restored to 0, and key1's completed display list is still valid
        beginFrame.invoke(cache)
        assertTrue(drawIfCached.invoke(cache, hwCanvas, key1, epoch, 0f) as Boolean)

        // 8. Same-frame pinning + 4-way set-associative LRU eviction on set 0
        // Set index = ((key ^ (key >>> 32)) & 127). Using keys whose upper==lower gives set 0.
        invalidateAll.invoke(cache)
        val kSet0A = 0x00000001_00000001L
        val kSet0B = 0x00000002_00000002L
        val kSet0C = 0x00000003_00000003L
        val kSet0D = 0x00000004_00000004L
        val kSet0E = 0x00000005_00000005L

        // Within a single frame, recording 4 keys fills all 4 ways in set 0 and pins them.
        // Recording a 5th key in the SAME frame must return null instead of evicting/overwriting A..D.
        beginFrame.invoke(cache)
        for (k in listOf(kSet0A, kSet0B, kSet0C, kSet0D)) {
            val rcLoop = beginRecord.invoke(cache, k, epoch, w, h) as Canvas
            assertNotNull(rcLoop)
            assertTrue(invokeRenderRow(renderer, rcLoop, ints, 8, h.toFloat(), cursorX = -1))
            endRecord.invoke(cache, hwCanvas, 0f)
        }
        assertNull("5th key in same frame must fall back instead of evicting pinned RenderNodes",
            beginRecord.invoke(cache, kSet0E, epoch, w, h))

        // Next frame: touch A, C, D so B becomes LRU victim, then insert E in a following frame.
        beginFrame.invoke(cache)
        assertTrue(drawIfCached.invoke(cache, hwCanvas, kSet0A, epoch, 0f) as Boolean)
        assertTrue(drawIfCached.invoke(cache, hwCanvas, kSet0C, epoch, 0f) as Boolean)
        assertTrue(drawIfCached.invoke(cache, hwCanvas, kSet0D, epoch, 0f) as Boolean)

        beginFrame.invoke(cache)
        val rcE = beginRecord.invoke(cache, kSet0E, epoch, w, h) as Canvas
        assertNotNull(rcE)
        assertTrue(invokeRenderRow(renderer, rcE, ints, 8, h.toFloat(), cursorX = -1))
        endRecord.invoke(cache, hwCanvas, 0f)

        beginFrame.invoke(cache)
        assertTrue(drawIfCached.invoke(cache, hwCanvas, kSet0A, epoch, 0f) as Boolean)
        assertFalse(drawIfCached.invoke(cache, hwCanvas, kSet0B, epoch, 0f) as Boolean)
        assertTrue(drawIfCached.invoke(cache, hwCanvas, kSet0C, epoch, 0f) as Boolean)
        assertTrue(drawIfCached.invoke(cache, hwCanvas, kSet0D, epoch, 0f) as Boolean)
        assertTrue(drawIfCached.invoke(cache, hwCanvas, kSet0E, epoch, 0f) as Boolean)
    }

    @Test
    @Config(sdk = [34])
    fun api29RowCache_60CollidingRowsInSingleFrame_neverAliasesSameFrameRenderNodes() {
        val renderer = TerminalRenderer(14, Typeface.MONOSPACE)
        val api29Class = Class.forName("com.termux.view.TerminalRenderer\$Api29RowCache")
        val createMethod = api29Class.getDeclaredMethod("create").apply { isAccessible = true }
        val cache = createMethod.invoke(null)

        val rowCacheIface = Class.forName("com.termux.view.TerminalRenderer\$RowCache")
        val beginFrame = rowCacheIface.getDeclaredMethod("beginFrame").apply { isAccessible = true }
        val drawIfCached = rowCacheIface.getDeclaredMethod(
            "drawIfCached", Canvas::class.java, Long::class.javaPrimitiveType, Int::class.javaPrimitiveType, Float::class.javaPrimitiveType
        ).apply { isAccessible = true }
        val beginRecord = rowCacheIface.getDeclaredMethod(
            "beginRecord", Long::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType
        ).apply { isAccessible = true }
        val endRecord = rowCacheIface.getDeclaredMethod(
            "endRecord", Canvas::class.java, Float::class.javaPrimitiveType
        ).apply { isAccessible = true }

        val hwCanvas = HardwareFlagCanvas()
        val epoch = 1
        val w = 320
        val h = renderer.fontLineSpacing.coerceAtLeast(1)
        val ints = buildSnapshotInts(8, 1, "ROW60")

        // Frame 1: 60 distinct keys all mapping to set 0 ((key ^ (key >>> 32)) & 127 == 0).
        // First 4 fill the 4 ways and stay pinned; remaining 56 return null for direct fallback.
        beginFrame.invoke(cache)
        var fallbackCount = 0
        for (i in 1..60) {
            val key = (i.toLong() shl 32) or i.toLong()
            assertFalse(drawIfCached.invoke(cache, hwCanvas, key, epoch, i * h.toFloat()) as Boolean)
            val rc = beginRecord.invoke(cache, key, epoch, w, h) as Canvas?
            if (rc != null) {
                assertTrue(invokeRenderRow(renderer, rc, ints, 8, h.toFloat(), cursorX = -1))
                endRecord.invoke(cache, hwCanvas, i * h.toFloat())
            } else {
                fallbackCount++
            }
        }
        assertEquals(4, hwCanvas.recordedRenderNodes.size)
        assertEquals(4, hwCanvas.recordedRenderNodes.distinct().size)
        assertEquals(56, fallbackCount)

        // Frame 2: The 4 pinned rows remain intact cache hits with the exact same RenderNode instances.
        val frame1Nodes = hwCanvas.recordedRenderNodes.toList()
        val hwCanvas2 = HardwareFlagCanvas()
        beginFrame.invoke(cache)
        for (i in 1..4) {
            val key = (i.toLong() shl 32) or i.toLong()
            assertTrue(drawIfCached.invoke(cache, hwCanvas2, key, epoch, i * h.toFloat()) as Boolean)
        }
        assertEquals(frame1Nodes, hwCanvas2.recordedRenderNodes)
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
