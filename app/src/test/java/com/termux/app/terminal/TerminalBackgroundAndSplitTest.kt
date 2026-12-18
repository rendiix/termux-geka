package com.termux.app.terminal

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import com.termux.R
import com.termux.app.TermuxActivity
import com.termux.app.terminal.split.SplitLayoutPreset
import com.termux.app.terminal.split.TerminalSplitContainerView
import com.termux.shared.termux.extrakeys.ExtraKeysConstants
import com.termux.shared.termux.extrakeys.ExtraKeysInfo
import com.termux.shared.termux.extrakeys.ExtraKeysView
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class TerminalBackgroundAndSplitTest {

    @Test
    fun terminalBackgroundView_centerCropAndVisibilityAndAspectSwitchWork() {
        val context: Context = RuntimeEnvironment.getApplication()
        val bgView = TerminalBackgroundView(context)

        // Default is GONE until a bitmap is supplied
        bgView.setBackgroundBitmap(null)
        assertEquals(View.GONE, bgView.visibility)

        val bmp = Bitmap.createBitmap(100, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.MAGENTA) }
        bgView.setBackgroundBitmap(bmp)
        assertEquals(View.VISIBLE, bgView.visibility)

        // Verify CENTER_CROP matrix math scales to fill viewport with no letterbox gaps
        val matrix = Matrix()
        val values = FloatArray(9)
        TerminalBackgroundView.computeCenterCropMatrix(100, 200, 1080, 1920, matrix)
        matrix.getValues(values)
        assertEquals(10.8f, values[Matrix.MSCALE_X], 0.01f)
        assertEquals(10.8f, values[Matrix.MSCALE_Y], 0.01f)
        assertTrue(values[Matrix.MTRANS_Y] < 0f)

        // Aspect orientation change listener fires when view rotates portrait -> landscape
        var observedLandscape: Boolean? = null
        bgView.setOnAspectOrientationChangedListener { isLandscape ->
            observedLandscape = isLandscape
        }
        bgView.layout(0, 0, 1080, 1920)
        bgView.layout(0, 0, 1920, 1080)
        assertEquals(true, observedLandscape)

        bgView.clearBitmap()
        assertEquals(View.GONE, bgView.visibility)
        bmp.recycle()
    }

    @Test
    fun activityTermuxLayout_hostsSingleFullViewportBackgroundBehindSplitContainer() {
        val context: Context = RuntimeEnvironment.getApplication()
        val root = LayoutInflater.from(context).inflate(R.layout.activity_termux, null)
        val relLayout = root.findViewById<ViewGroup>(R.id.activity_termux_root_relative_layout)
        val bgView = root.findViewById<TerminalBackgroundView>(R.id.terminal_background_view)
        val drawer = root.findViewById<View>(R.id.drawer_layout)
        val splitContainer = root.findViewById<TerminalSplitContainerView>(R.id.terminal_split_container)

        assertNotNull(relLayout)
        assertNotNull(bgView)
        assertNotNull(drawer)
        assertNotNull(splitContainer)

        // Background layer sits behind DrawerLayout (index 0) and is NOT inside split container
        assertEquals(0, relLayout.indexOfChild(bgView))
        assertTrue(relLayout.indexOfChild(drawer) > relLayout.indexOfChild(bgView))
        assertEquals(null, splitContainer.findViewById<View>(R.id.terminal_background_view))
    }

    @Test
    fun splitContainer_propagatesTranslucentAlphaToAllPanesAndKeepsPaneBackingTransparent() {
        val context: Context = RuntimeEnvironment.getApplication()
        val container = TerminalSplitContainerView(context)
        val client = StubSessionClient()
        val sessions = (1..4).map { idx ->
            TerminalSession("/bin/sh", "/", emptyArray(), emptyArray(), 100, client).apply {
                mSessionName = "Pane $idx"
            }
        }

        // Apply 4-pane grid, then enable 60% translucent background (alpha ~ 153)
        val views = container.applyLayout(
            SplitLayoutPreset.SPLIT_4_GRID,
            sessions,
            activeSlot = 0,
            titles = listOf("P1", "P2", "P3", "P4")
        )
        assertEquals(4, views.size)

        container.updatePalette(Color.BLACK, Color.WHITE, Color.CYAN)
        container.setBackgroundAlpha(153)

        // Every pane TerminalView receives the shared alpha (not isolated to active pane)
        for (tv in container.getAllPooledTerminalViews()) {
            assertEquals(153, tv.backgroundAlpha)
        }

        // Verify pane host background drawables do not paint opaque fills that would obscure the single wallpaper
        val paneHostsField = TerminalSplitContainerView::class.java.getDeclaredField("paneHosts").apply {
            isAccessible = true
        }
        val paneHosts = paneHostsField.get(container) as List<*>
        assertEquals(4, paneHosts.size)
        for (host in paneHosts) {
            val view = host as View
            val bg = view.background as GradientDrawable
            assertEquals(Color.TRANSPARENT, bg.color?.defaultColor)
        }

        // Restoring opaque 255 brings back opaque pane fill
        container.setBackgroundAlpha(255)
        for (tv in container.getAllPooledTerminalViews()) {
            assertEquals(255, tv.backgroundAlpha)
            assertTrue(tv.isOpaque)
        }
        for (host in paneHosts) {
            val view = host as View
            val bg = view.background as GradientDrawable
            assertEquals(Color.BLACK, bg.color?.defaultColor)
        }
    }

    @Test
    fun terminalView_isOpaqueReflectsBackgroundAlphaForCompositorCorrectness() {
        val context: Context = RuntimeEnvironment.getApplication()
        val tv = TerminalView(context, null)
        assertTrue(tv.isOpaque)

        tv.setBackgroundAlpha(254)
        assertFalse(tv.isOpaque)

        tv.setBackgroundAlpha(128)
        assertFalse(tv.isOpaque)

        tv.setBackgroundAlpha(0)
        assertFalse(tv.isOpaque)

        tv.setBackgroundAlpha(255)
        assertTrue(tv.isOpaque)
    }

    @Test
    fun resolveIsLandscapeOrientation_ignoresImeShrunkPortraitAspect() {
        // Phone in portrait (1080x2200) with IME open shrinking content height to 950px (w > h):
        // Configuration.ORIENTATION_PORTRAIT must win so portrait wallpaper does NOT flip to landscape!
        assertFalse(TermuxActivity.resolveIsLandscapeOrientation(Configuration.ORIENTATION_PORTRAIT, 1080, 950))
        assertTrue(TermuxActivity.resolveIsLandscapeOrientation(Configuration.ORIENTATION_LANDSCAPE, 950, 1080))
        // Fallback to aspect only when orientation is UNDEFINED
        assertTrue(TermuxActivity.resolveIsLandscapeOrientation(Configuration.ORIENTATION_UNDEFINED, 1920, 1080))
        assertFalse(TermuxActivity.resolveIsLandscapeOrientation(Configuration.ORIENTATION_UNDEFINED, 1080, 1920))
        assertFalse(TermuxActivity.resolveIsLandscapeOrientation(Configuration.ORIENTATION_UNDEFINED, 0, 0))
    }

    @Test
    fun extraKeysView_translucentPaletteKeepsOwnBackgroundTransparentAndRestoresOpaque() {
        val context: Context = RuntimeEnvironment.getApplication()
        val extraKeys = ExtraKeysView(context, null)

        val translucentBg = Color.argb(153, 0x1E, 0x1E, 0x2E)
        extraKeys.applyTerminalPalette(translucentBg, Color.WHITE, Color.CYAN)
        assertEquals(translucentBg, extraKeys.containerBackgroundColor)
        assertEquals(Color.TRANSPARENT, (extraKeys.background as ColorDrawable).color)
        assertTrue(Color.alpha(extraKeys.buttonBackgroundColor) in 145..235)

        val transparentBg = Color.argb(0, 0x1E, 0x1E, 0x2E)
        extraKeys.applyTerminalPalette(transparentBg, Color.WHITE, Color.CYAN)
        assertEquals(Color.TRANSPARENT, (extraKeys.background as ColorDrawable).color)
        assertEquals(128, Color.alpha(extraKeys.buttonBackgroundColor))

        val opaqueBg = Color.rgb(0x1E, 0x1E, 0x2E)
        extraKeys.applyTerminalPalette(opaqueBg, Color.WHITE, Color.CYAN)
        assertEquals(opaqueBg, extraKeys.containerBackgroundColor)
        assertEquals(opaqueBg, (extraKeys.background as ColorDrawable).color)
        assertEquals(255, Color.alpha(extraKeys.buttonBackgroundColor))
    }

    @Test
    fun extraKeysView_reloadPreservesTransparentBackgroundWhenTranslucentPaletteActive() {
        val themedContext = ContextThemeWrapper(
            RuntimeEnvironment.getApplication(),
            R.style.Theme_TermuxActivity_DayNight_NoActionBar
        )
        val extraKeys = ExtraKeysView(themedContext, null)
        val extraKeysInfo = ExtraKeysInfo(
            "[[\"ESC\",\"TAB\",\"CTRL\"]]",
            "default",
            ExtraKeysConstants.CONTROL_CHARS_ALIASES
        )

        val translucentBg = Color.argb(153, 0x1E, 0x1E, 0x2E)
        extraKeys.applyTerminalPalette(translucentBg, Color.WHITE, Color.CYAN)
        assertEquals(Color.TRANSPARENT, (extraKeys.background as ColorDrawable).color)

        // Calling reload() with a translucent palette must keep ExtraKeysView background TRANSPARENT
        // so it does not double-paint the translucent scrim over its ViewPager parent.
        extraKeys.reload(extraKeysInfo, 100f)
        assertEquals(translucentBg, extraKeys.containerBackgroundColor)
        assertEquals(Color.TRANSPARENT, (extraKeys.background as ColorDrawable).color)

        // Subsequent applyTerminalPalette with identical colors (early-return path) remains TRANSPARENT.
        extraKeys.applyTerminalPalette(translucentBg, Color.WHITE, Color.CYAN)
        assertEquals(Color.TRANSPARENT, (extraKeys.background as ColorDrawable).color)

        // Switching to opaque and reloading preserves the opaque background.
        val opaqueBg = Color.rgb(0x1E, 0x1E, 0x2E)
        extraKeys.applyTerminalPalette(opaqueBg, Color.WHITE, Color.CYAN)
        extraKeys.reload(extraKeysInfo, 100f)
        assertEquals(opaqueBg, (extraKeys.background as ColorDrawable).color)
    }

    private class StubSessionClient : TerminalSessionClient {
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
