package com.termux.app.terminal.split

import android.content.ClipData
import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.DragEvent
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import com.termux.R
import com.termux.shared.termux.settings.preferences.TermuxPreferenceConstants.TERMUX_APP
import com.termux.terminal.TerminalSession
import com.termux.view.TerminalView
import java.util.Collections
import java.util.IdentityHashMap
import kotlin.math.abs

/**
 * Native multi-pane container managing 1 to 4 [TerminalView] instances according to
 * [SplitLayoutPreset]. Supports 12 layout geometries, configurable pane toolbar visibility
 * (always / auto_hide / hidden), toolbar styles (solid / compact / transparent floating),
 * title-only headers, and Drag & Drop swapping between panes.
 */
class TerminalSplitContainerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    interface Listener {
        fun onConfigureNewTerminalView(view: TerminalView)
        fun onPaneActivated(slotIndex: Int, view: TerminalView)
        fun onPaneCloseRequested(slotIndex: Int)
        fun onPaneMaximizeRequested(slotIndex: Int)
        fun onPaneSwapRequested(fromSlot: Int, toSlot: Int)
    }

    fun interface OnDividerRatiosChangedListener {
        fun onRatiosChanged(primaryRatio: Float, secondaryRatio: Float)
    }

    private data class DragPanePayload(val sourceSlot: Int)

    private var listener: Listener? = null
    private var dividerRatiosListener: OnDividerRatiosChangedListener? = null
    private var primaryTerminalView: TerminalView? = null
    private val viewPool = ArrayList<TerminalView>(MAX_PANES)
    private val activeSlotViews = ArrayList<TerminalView>(MAX_PANES)
    private var cachedVisibleViews: List<TerminalView> = emptyList()
    private val paneHosts = ArrayList<PaneHostView>(MAX_PANES)
    private val hostPool = IdentityHashMap<TerminalView, PaneHostView>(MAX_PANES)
    private var splitGridLayout: SplitPaneGridLayout? = null

    private var currentPreset: SplitLayoutPreset = SplitLayoutPreset.SINGLE
    private var activeSlotIndex: Int = 0
    private var lastTitles: List<String> = emptyList()

    private var toolbarVisibilityMode: String = TERMUX_APP.DEFAULT_VALUE_SPLIT_PANE_TOOLBAR_VISIBILITY
    private var toolbarStyleMode: String = TERMUX_APP.DEFAULT_VALUE_SPLIT_PANE_TOOLBAR_STYLE
    private var dragSwapEnabled: Boolean = TERMUX_APP.DEFAULT_VALUE_SPLIT_PANE_DRAG_SWAP_ENABLED

    private var paletteBgColor: Int = Color.BLACK
    private var paletteFgColor: Int = Color.WHITE
    private var paletteAccentColor: Int = Color.CYAN
    private var hasAppliedPalette: Boolean = false
    private var backgroundAlpha: Int = 255
    private var isZoomedSingle: Boolean = false
    private var unzoomPill: TextView? = null
    private val unzoomPillDrawable = GradientDrawable()
    private var singleMediaPaneView: MediaPaneView? = null
    private var singleMediaSessionHandle: String? = null
    private val savedMediaStates = LinkedHashMap<String, MediaPaneView.PlaybackState>()
    private var isMediaLifecyclePaused: Boolean = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private val showInterpolator = PathInterpolator(0.05f, 0.7f, 0.1f, 1.0f)
    private val hideInterpolator = PathInterpolator(0.3f, 0.0f, 0.8f, 0.15f)

    private val density = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val dividerSizePx = maxOf(1, (1f * density).toInt())
    private val activeBorderPx = maxOf(2, (1.5f * density).toInt())
    private val inactiveBorderPx = maxOf(1, (0.8f * density).toInt())
    private val solidHeaderHeightPx = (24f * density).toInt()
    private val compactHeaderHeightPx = (18f * density).toInt()
    private val floatingHeaderHeightPx = (22f * density).toInt()
    private val solidButtonWidthPx = (28f * density).toInt()
    private val compactButtonWidthPx = (20f * density).toInt()
    private val topEdgeRevealThresholdPx = 36f * density

    override fun onFinishInflate() {
        super.onFinishInflate()
        val found = findViewById<TerminalView>(R.id.terminal_view)
        if (found != null) {
            primaryTerminalView = found
            if (!viewPool.contains(found)) {
                viewPool.add(found)
            }
            if (activeSlotViews.isEmpty()) {
                activeSlotViews.add(found)
                cachedVisibleViews = Collections.unmodifiableList(ArrayList(activeSlotViews))
            }
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        cancelAllPaneAutoHides()
        releaseAllMediaPanes()
    }

    fun setListener(listener: Listener?) {
        this.listener = listener
    }

    fun setOnDividerRatiosChangedListener(listener: OnDividerRatiosChangedListener?) {
        this.dividerRatiosListener = listener
    }

    fun setDividerRatios(primaryRatio: Float, secondaryRatio: Float) {
        splitGridLayout?.applyRatios(primaryRatio, secondaryRatio)
    }

    fun getPrimaryTerminalView(): TerminalView? = primaryTerminalView

    fun getActiveTerminalView(): TerminalView? {
        return activeSlotViews.getOrNull(activeSlotIndex)
            ?: activeSlotViews.firstOrNull()
            ?: primaryTerminalView
    }

    fun getVisibleTerminalViews(): List<TerminalView> {
        if (cachedVisibleViews.isNotEmpty()) {
            return cachedVisibleViews
        }
        return primaryTerminalView?.let { listOf(it) } ?: emptyList()
    }

    fun getAllPooledTerminalViews(): List<TerminalView> = viewPool.toList()

    fun findTerminalViewForSession(session: TerminalSession?): TerminalView? {
        if (session == null) return null
        if (activeSlotViews.isNotEmpty()) {
            for (i in activeSlotViews.indices) {
                val view = activeSlotViews[i]
                if (view.currentSession === session) {
                    return view
                }
            }
            return null
        }
        val primary = primaryTerminalView
        return if (primary != null && primary.currentSession === session) primary else null
    }

    fun isSessionVisible(session: TerminalSession?): Boolean = findTerminalViewForSession(session) != null

    fun getPaneSlotForSessionHandle(handle: String?): Int {
        if (handle.isNullOrEmpty() || currentPreset == SplitLayoutPreset.SINGLE || activeSlotViews.size <= 1) {
            return -1
        }
        for (i in activeSlotViews.indices) {
            val s = activeSlotViews[i].currentSession
            if (s != null && handle == s.mHandle) {
                return i
            }
        }
        return -1
    }

    fun getCurrentPreset(): SplitLayoutPreset = currentPreset

    fun setPaneZoomed(zoomed: Boolean) {
        if (isZoomedSingle == zoomed) return
        isZoomedSingle = zoomed
        val pill = unzoomPill
        if (currentPreset == SplitLayoutPreset.SINGLE) {
            if (zoomed) {
                val targetPill = ensureUnzoomPill()
                if (targetPill.parent !== this) {
                    (targetPill.parent as? ViewGroup)?.removeView(targetPill)
                    addView(
                        targetPill,
                        LayoutParams(
                            LayoutParams.WRAP_CONTENT,
                            LayoutParams.WRAP_CONTENT,
                            Gravity.TOP or Gravity.END
                        ).apply {
                            val margin = (10f * density).toInt()
                            setMargins(margin, margin, margin, margin)
                        }
                    )
                }
                targetPill.visibility = View.VISIBLE
                applyUnzoomPillPalette()
            } else {
                pill?.let {
                    it.visibility = View.GONE
                    (it.parent as? ViewGroup)?.removeView(it)
                }
            }
        } else {
            pill?.let {
                it.visibility = View.GONE
                (it.parent as? ViewGroup)?.removeView(it)
            }
        }
    }

    private fun ensureUnzoomPill(): TextView {
        unzoomPill?.let { return it }
        return TextView(context).apply {
            text = context.getString(R.string.terminal_pane_unzoom)
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = unzoomPillDrawable
            elevation = 6f * density
            setPadding(
                (10f * density).toInt(),
                (5f * density).toInt(),
                (10f * density).toInt(),
                (5f * density).toInt()
            )
            setOnClickListener {
                listener?.onPaneMaximizeRequested(0)
            }
        }.also {
            unzoomPill = it
            applyUnzoomPillPalette()
        }
    }

    private fun applyUnzoomPillPalette() {
        val pill = unzoomPill ?: return
        unzoomPillDrawable.apply {
            cornerRadius = 14f * density
            setColor(ColorUtils.setAlphaComponent(paletteBgColor, 228))
            setStroke(maxOf(1, (1.2f * density).toInt()), paletteAccentColor)
        }
        pill.setTextColor(paletteFgColor)
    }

    fun getActiveSlotIndex(): Int = activeSlotIndex

    fun updatePaneUiConfig(toolbarVisibility: String, toolbarStyle: String, dragSwapEnabled: Boolean) {
        val changed = this.toolbarVisibilityMode != toolbarVisibility ||
            this.toolbarStyleMode != toolbarStyle ||
            this.dragSwapEnabled != dragSwapEnabled
        this.toolbarVisibilityMode = toolbarVisibility
        this.toolbarStyleMode = toolbarStyle
        this.dragSwapEnabled = dragSwapEnabled
        if (!changed || paneHosts.isEmpty()) return

        for (host in paneHosts) {
            host.applyToolbarConfiguration(toolbarVisibility, toolbarStyle, dragSwapEnabled)
        }
        applyPaletteToPanes()
        revealOnlyPaneToolbarIfAutoHide(activeSlotIndex)
    }

    fun updatePalette(bgColor: Int, fgColor: Int, accentColor: Int) {
        val nextBg = Color.argb(255, Color.red(bgColor), Color.green(bgColor), Color.blue(bgColor))
        val nextFg = Color.argb(255, Color.red(fgColor), Color.green(fgColor), Color.blue(fgColor))
        val nextAccent = Color.argb(255, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
        if (hasAppliedPalette
            && paletteBgColor == nextBg
            && paletteFgColor == nextFg
            && paletteAccentColor == nextAccent
        ) {
            return
        }
        hasAppliedPalette = true
        paletteBgColor = nextBg
        paletteFgColor = nextFg
        paletteAccentColor = nextAccent
        applyPaletteToPanes()
    }

    fun setBackgroundAlpha(alpha: Int) {
        val clamped = alpha.coerceIn(0, 255)
        val changed = (backgroundAlpha != clamped)
        backgroundAlpha = clamped
        for (view in viewPool) {
            view.setBackgroundAlpha(clamped)
        }
        if (changed) {
            applyPaletteToPanes()
        }
    }

    fun getBackgroundAlpha(): Int = backgroundAlpha

    fun applyLayout(
        preset: SplitLayoutPreset,
        sessions: List<TerminalSession>,
        activeSlot: Int,
        titles: List<String>
    ): List<TerminalView> {
        val targetCount = maxOf(1, minOf(MAX_PANES, if (sessions.isEmpty()) 1 else sessions.size))
        val effectivePreset = if (targetCount <= 1) {
            SplitLayoutPreset.SINGLE
        } else if (preset.slotCount == targetCount) {
            preset
        } else {
            SplitLayoutPreset.downgradeForPaneCount(targetCount, preset)
        }

        val assignedViews = allocateViewsForSessions(targetCount, sessions)
        val clampedActive = activeSlot.coerceIn(0, assignedViews.lastIndex)

        var slotViewsChanged = activeSlotViews.size != assignedViews.size
        if (!slotViewsChanged) {
            for (i in activeSlotViews.indices) {
                if (activeSlotViews[i] !== assignedViews[i]) {
                    slotViewsChanged = true
                    break
                }
            }
        }
        val singleExpectedChildren = 1 + (if (isZoomedSingle) 1 else 0) + (if (singleMediaPaneView?.parent === this) 1 else 0)
        val needsRebuild = currentPreset != effectivePreset ||
            slotViewsChanged ||
            (effectivePreset == SplitLayoutPreset.SINGLE && childCount != singleExpectedChildren) ||
            (effectivePreset != SplitLayoutPreset.SINGLE && paneHosts.size != assignedViews.size)

        val previousActiveSlot = activeSlotIndex
        currentPreset = effectivePreset
        activeSlotIndex = clampedActive
        lastTitles = titles

        activeSlotViews.clear()
        activeSlotViews.addAll(assignedViews)
        cachedVisibleViews = Collections.unmodifiableList(ArrayList(assignedViews))

        for (view in viewPool) {
            if (view !in assignedViews && view.currentSession != null) {
                view.attachSession(null)
            }
        }
        for (i in assignedViews.indices) {
            val view = assignedViews[i]
            val targetSession = sessions.getOrNull(i)
            if (view.currentSession != null && view.currentSession !== targetSession) {
                view.attachSession(null)
            }
        }

        if (needsRebuild) {
            rebuildViewTree(effectivePreset, assignedViews, clampedActive, titles)
        } else {
            updatePaneHeaders(titles, clampedActive)
        }

        if (needsRebuild || previousActiveSlot != clampedActive) {
            revealOnlyPaneToolbarIfAutoHide(clampedActive)
        }
        syncMediaPanes(sessions)
        return assignedViews
    }

    fun clearMediaPlaybackState(sessionHandle: String?) {
        if (!sessionHandle.isNullOrEmpty()) {
            savedMediaStates.remove(sessionHandle)
        }
    }

    private fun saveMediaState(handle: String?, state: MediaPaneView.PlaybackState?) {
        if (handle.isNullOrEmpty() || state == null) return
        savedMediaStates.remove(handle)
        savedMediaStates[handle] = state
        while (savedMediaStates.size > 16) {
            val oldestKey = savedMediaStates.keys.firstOrNull() ?: break
            savedMediaStates.remove(oldestKey)
        }
    }

    private fun consumeSavedMediaState(handle: String?, source: String?): MediaPaneView.PlaybackState? {
        if (handle.isNullOrEmpty()) return null
        val normalized = source?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val saved = savedMediaStates[handle] ?: return null
        if (saved.source != normalized) return null
        savedMediaStates.remove(handle)
        return saved
    }

    fun syncMediaPanes(sessions: List<TerminalSession>) {
        if (currentPreset == SplitLayoutPreset.SINGLE || paneHosts.isEmpty()) {
            for (host in hostPool.values) {
                host.bindMediaSession(null)
            }
            val singleSession = sessions.firstOrNull()
            val singleView = activeSlotViews.firstOrNull() ?: primaryTerminalView
            if (singleSession != null && singleSession.isMediaMode) {
                val previousHandle = singleMediaSessionHandle
                val existingMp = singleMediaPaneView
                if (existingMp != null && previousHandle != null && previousHandle != singleSession.mHandle) {
                    saveMediaState(previousHandle, existingMp.capturePlaybackState())
                    existingMp.release()
                }
                val mp = existingMp ?: MediaPaneView(context).also {
                    if (isMediaLifecyclePaused) {
                        it.pauseForLifecycle()
                    }
                    singleMediaPaneView = it
                }
                singleMediaSessionHandle = singleSession.mHandle
                val savedState = consumeSavedMediaState(singleSession.mHandle, singleSession.mediaSource)
                if (savedState != null) {
                    mp.restorePlaybackState(savedState)
                }
                if (mp.parent !== this) {
                    (mp.parent as? ViewGroup)?.removeView(mp)
                    val insertIdx = if (unzoomPill != null && unzoomPill?.parent === this) {
                        indexOfChild(unzoomPill).coerceAtLeast(0)
                    } else {
                        childCount
                    }
                    addView(mp, insertIdx, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
                }
                mp.visibility = View.VISIBLE
                singleView?.visibility = View.GONE
                mp.bindSource(singleSession.mediaSource)
            } else {
                singleMediaPaneView?.let { mp ->
                    saveMediaState(singleMediaSessionHandle, mp.capturePlaybackState())
                    mp.release()
                    (mp.parent as? ViewGroup)?.removeView(mp)
                }
                singleMediaPaneView = null
                singleMediaSessionHandle = null
                singleView?.visibility = View.VISIBLE
            }
            return
        }

        singleMediaPaneView?.let { mp ->
            saveMediaState(singleMediaSessionHandle, mp.capturePlaybackState())
            mp.release()
            (mp.parent as? ViewGroup)?.removeView(mp)
        }
        singleMediaPaneView = null
        singleMediaSessionHandle = null

        val assignedMediaByHost = IdentityHashMap<PaneHostView, TerminalSession?>(paneHosts.size)
        for (i in paneHosts.indices) {
            val host = paneHosts[i]
            val session = sessions.getOrNull(i)
            assignedMediaByHost[host] = if (session != null && session.isMediaMode) session else null
        }
        // Pass 1: capture & release any host whose media session is removed or reassigned so
        // PlaybackState is saved before another slot consumes it (e.g., pane swap or slot shift).
        for (host in hostPool.values) {
            val targetMedia = assignedMediaByHost[host]
            if (targetMedia == null || !host.isBoundToMediaHandle(targetMedia.mHandle)) {
                host.bindMediaSession(null)
            }
        }
        // Pass 2: bind each visible media pane host after all captures are complete.
        for (i in paneHosts.indices) {
            val host = paneHosts[i]
            val targetMedia = assignedMediaByHost[host]
            if (targetMedia != null) {
                host.bindMediaSession(targetMedia)
            }
        }
    }

    fun pauseAllMediaPanes() {
        isMediaLifecyclePaused = true
        singleMediaPaneView?.pauseForLifecycle()
        for (host in hostPool.values) {
            host.pauseMediaIfActive()
        }
    }

    fun resumeAllMediaPanes() {
        isMediaLifecyclePaused = false
        singleMediaPaneView?.resumeFromLifecycle()
        for (host in hostPool.values) {
            host.resumeMediaIfActive()
        }
    }

    fun releaseAllMediaPanes() {
        singleMediaPaneView?.let { mp ->
            mp.release()
            (mp.parent as? ViewGroup)?.removeView(mp)
        }
        singleMediaPaneView = null
        singleMediaSessionHandle = null
        for (host in hostPool.values) {
            host.bindMediaSession(null)
        }
        savedMediaStates.clear()
    }

    fun setActiveSlot(slotIndex: Int, titles: List<String> = lastTitles) {
        if (activeSlotViews.isEmpty()) return
        activeSlotIndex = slotIndex.coerceIn(0, activeSlotViews.lastIndex)
        updatePaneHeaders(titles, activeSlotIndex)
        revealOnlyPaneToolbarIfAutoHide(activeSlotIndex)
    }

    fun updatePaneHeaders(titles: List<String>, activeSlot: Int) {
        lastTitles = titles
        if (activeSlotViews.isEmpty()) return
        activeSlotIndex = activeSlot.coerceIn(0, activeSlotViews.lastIndex)
        for (i in paneHosts.indices) {
            val title = titles.getOrNull(i) ?: formatDefaultSessionTitle(i + 1)
            val activeChanged = paneHosts[i].bindState(
                slotIndex = i,
                title = title,
                isActive = (i == activeSlotIndex)
            )
            if (activeChanged) {
                paneHosts[i].applyPalette(paletteBgColor, paletteFgColor, paletteAccentColor)
            }
        }
    }

    private fun formatDefaultSessionTitle(slotNumber: Int): String =
        context.getString(R.string.session_default_title, slotNumber)

    private fun revealOnlyPaneToolbarIfAutoHide(targetSlot: Int) {
        if (paneHosts.isEmpty()) return
        if (toolbarVisibilityMode != TERMUX_APP.SPLIT_PANE_TOOLBAR_VISIBILITY_AUTO_HIDE) return
        for (i in paneHosts.indices) {
            if (i == targetSlot) {
                paneHosts[i].revealToolbarTemporarily()
            } else {
                paneHosts[i].hideToolbarNowAnimated()
            }
        }
    }

    private fun cancelAllPaneAutoHides() {
        for (host in paneHosts) {
            host.cancelPendingAutoHide()
        }
    }

    private fun allocateViewsForSessions(
        count: Int,
        sessions: List<TerminalSession>
    ): List<TerminalView> {
        ensurePoolSize(count)
        val result = ArrayList<TerminalView>(count)
        val available = ArrayList(viewPool)

        if (count == 1) {
            val primary = primaryTerminalView ?: available.first()
            return listOf(primary)
        }

        val slotViews = arrayOfNulls<TerminalView>(count)
        for (i in 0 until count) {
            val session = sessions.getOrNull(i) ?: continue
            val matchIndex = available.indexOfFirst { it.currentSession === session }
            if (matchIndex >= 0) {
                slotViews[i] = available.removeAt(matchIndex)
            }
        }
        if (slotViews[0] == null && primaryTerminalView != null && available.remove(primaryTerminalView)) {
            slotViews[0] = primaryTerminalView
        }
        for (i in 0 until count) {
            if (slotViews[i] == null) {
                slotViews[i] = available.removeAt(0)
            }
            result.add(slotViews[i]!!)
        }
        return result
    }

    private fun ensurePoolSize(required: Int) {
        val capped = minOf(MAX_PANES, required)
        if (primaryTerminalView == null) {
            val created = createTerminalView()
            primaryTerminalView = created
            viewPool.add(created)
            listener?.onConfigureNewTerminalView(created)
        }
        while (viewPool.size < capped) {
            val extra = createTerminalView()
            viewPool.add(extra)
            listener?.onConfigureNewTerminalView(extra)
        }
    }

    private fun createTerminalView(): TerminalView {
        val view = TerminalView(context, null)
        view.isFocusableInTouchMode = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            view.defaultFocusHighlightEnabled = false
        }
        view.isVerticalScrollBarEnabled = true
        view.setBackgroundAlpha(backgroundAlpha)
        return view
    }

    private fun detachAllPooledViews() {
        cancelAllPaneAutoHides()
        splitGridLayout?.removeAllViews()
        for (view in viewPool) {
            if (view.parent === this || view.parent is SplitPaneGridLayout) {
                (view.parent as? ViewGroup)?.removeView(view)
            }
        }
        removeAllViews()
        paneHosts.clear()
    }

    private fun obtainPaneHost(slotIndex: Int, terminalView: TerminalView): PaneHostView {
        val existing = hostPool[terminalView]
        if (existing != null) {
            existing.reattachTerminalViewIfNeeded()
            return existing
        }
        val created = PaneHostView(context, slotIndex, terminalView)
        hostPool[terminalView] = created
        return created
    }

    private fun rebuildViewTree(
        preset: SplitLayoutPreset,
        views: List<TerminalView>,
        activeSlot: Int,
        titles: List<String>
    ) {
        detachAllPooledViews()

        if (preset == SplitLayoutPreset.SINGLE || views.size <= 1) {
            splitGridLayout?.resetToSingle()
            val singleView = views.firstOrNull() ?: primaryTerminalView ?: return
            (singleView.parent as? ViewGroup)?.removeView(singleView)
            addView(
                singleView,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            )
            if (isZoomedSingle) {
                val pill = ensureUnzoomPill()
                (pill.parent as? ViewGroup)?.removeView(pill)
                addView(
                    pill,
                    LayoutParams(
                        LayoutParams.WRAP_CONTENT,
                        LayoutParams.WRAP_CONTENT,
                        Gravity.TOP or Gravity.END
                    ).apply {
                        val margin = (10f * density).toInt()
                        setMargins(margin, margin, margin, margin)
                    }
                )
                pill.visibility = View.VISIBLE
                applyUnzoomPillPalette()
            }
            return
        }

        val hosts = ArrayList<PaneHostView>(views.size)
        for (idx in views.indices) {
            val host = obtainPaneHost(idx, views[idx])
            (host.parent as? ViewGroup)?.removeView(host)
            host.applyToolbarConfiguration(toolbarVisibilityMode, toolbarStyleMode, dragSwapEnabled)
            host.bindState(
                slotIndex = idx,
                title = titles.getOrNull(idx) ?: formatDefaultSessionTitle(idx + 1),
                isActive = (idx == activeSlot)
            )
            paneHosts.add(host)
            hosts.add(host)
        }

        val grid = splitGridLayout ?: SplitPaneGridLayout(context, dividerSizePx).also {
            splitGridLayout = it
        }
        grid.configure(preset, hosts)
        addView(grid, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        applyPaletteToPanes()
    }

    private fun applyPaletteToPanes() {
        val dividerColor = ColorUtils.setAlphaComponent(paletteFgColor, 42)
        splitGridLayout?.setDividerColor(dividerColor) ?: updateDividersRecursive(this, dividerColor)
        applyUnzoomPillPalette()
        for (host in paneHosts) {
            host.applyPalette(paletteBgColor, paletteFgColor, paletteAccentColor)
        }
    }

    private inner class SplitPaneGridLayout(
        context: Context,
        private val dividerSize: Int
    ) : ViewGroup(context) {

        private var gridPreset: SplitLayoutPreset = SplitLayoutPreset.SINGLE
        private var paneCount: Int = 0
        private var primaryRatio: Float = 0.5f
        private var secondaryRatio: Float = 0.5f
        private var normalDividerColor: Int = ColorUtils.setAlphaComponent(paletteFgColor, 36)
        private var pendingDividerIdx: Int = -1
        private var draggingDividerIdx: Int = -1
        private var dragDownX: Float = 0f
        private var dragDownY: Float = 0f
        private var dragMoved: Boolean = false
        private var lastDividerTapIdx: Int = -1
        private var lastDividerTapUptimeMs: Long = 0L
        private var lastDividerTapX: Float = 0f
        private var lastDividerTapY: Float = 0f
        private val doubleTapSlopSq: Float = ViewConfiguration.get(context).scaledDoubleTapSlop.let {
            it.toFloat() * it.toFloat()
        }
        private val dividerHitRadiusPx = (14f * density).toInt()
        private val dividers = Array(3) {
            View(context).apply {
                tag = TAG_DIVIDER
                setBackgroundColor(normalDividerColor)
            }
        }
        private val paneRects = Array(MAX_PANES) { Rect() }
        private val divRects = Array(3) { Rect() }
        private var dividerCount: Int = 0

        private fun resetRatiosForPreset(preset: SplitLayoutPreset) {
            when (preset) {
                SplitLayoutPreset.SPLIT_2_TOP_BIG,
                SplitLayoutPreset.SPLIT_2_LEFT_BIG -> {
                    primaryRatio = 0.65f
                    secondaryRatio = 0.5f
                }
                SplitLayoutPreset.SPLIT_3_TOP_WIDE,
                SplitLayoutPreset.SPLIT_3_LEFT_WIDE -> {
                    primaryRatio = 0.55f
                    secondaryRatio = 0.5f
                }
                SplitLayoutPreset.SPLIT_3_BOTTOM_WIDE,
                SplitLayoutPreset.SPLIT_3_RIGHT_WIDE -> {
                    primaryRatio = 0.45f
                    secondaryRatio = 0.5f
                }
                SplitLayoutPreset.SPLIT_3_ROWS,
                SplitLayoutPreset.SPLIT_3_COLS -> {
                    primaryRatio = 1f / 3f
                    secondaryRatio = 2f / 3f
                }
                else -> {
                    primaryRatio = 0.5f
                    secondaryRatio = 0.5f
                }
            }
        }

        private fun resetDividerTapHistory() {
            lastDividerTapIdx = -1
            lastDividerTapUptimeMs = 0L
            lastDividerTapX = 0f
            lastDividerTapY = 0f
        }

        fun resetToSingle() {
            removeAllViews()
            gridPreset = SplitLayoutPreset.SINGLE
            paneCount = 0
            dividerCount = 0
            pendingDividerIdx = -1
            draggingDividerIdx = -1
            resetDividerTapHistory()
        }

        fun configure(preset: SplitLayoutPreset, hosts: List<PaneHostView>) {
            val presetChanged = (preset != gridPreset)
            removeAllViews()
            gridPreset = preset
            if (presetChanged) {
                resetRatiosForPreset(preset)
            }
            pendingDividerIdx = -1
            draggingDividerIdx = -1
            resetDividerTapHistory()
            paneCount = hosts.size
            for (i in 0 until paneCount) {
                addView(hosts[i])
            }
            dividerCount = when (preset) {
                SplitLayoutPreset.SINGLE -> 0
                SplitLayoutPreset.SPLIT_2_VERTICAL,
                SplitLayoutPreset.SPLIT_2_HORIZONTAL,
                SplitLayoutPreset.SPLIT_2_TOP_BIG,
                SplitLayoutPreset.SPLIT_2_LEFT_BIG -> 1
                SplitLayoutPreset.SPLIT_3_TOP_WIDE,
                SplitLayoutPreset.SPLIT_3_BOTTOM_WIDE,
                SplitLayoutPreset.SPLIT_3_LEFT_WIDE,
                SplitLayoutPreset.SPLIT_3_RIGHT_WIDE,
                SplitLayoutPreset.SPLIT_3_ROWS,
                SplitLayoutPreset.SPLIT_3_COLS -> 2
                SplitLayoutPreset.SPLIT_4_GRID -> 3
            }
            for (i in 0 until dividerCount) {
                dividers[i].setBackgroundColor(normalDividerColor)
                addView(dividers[i])
            }
        }

        fun setDividerColor(color: Int) {
            normalDividerColor = color
            for (i in dividers.indices) {
                dividers[i].setBackgroundColor(if (i == draggingDividerIdx) paletteAccentColor else color)
            }
        }

        fun applyRatios(primary: Float, secondary: Float) {
            var nextPrimary = primaryRatio
            var nextSecondary = secondaryRatio
            if (primary.isFinite()) {
                nextPrimary = primary.coerceIn(0.18f, 0.82f)
            }
            if (secondary.isFinite()) {
                nextSecondary = secondary.coerceIn(0.18f, 0.82f)
            }
            if (gridPreset == SplitLayoutPreset.SPLIT_3_ROWS || gridPreset == SplitLayoutPreset.SPLIT_3_COLS) {
                nextPrimary = nextPrimary.coerceIn(0.18f, 0.64f)
                nextSecondary = nextSecondary.coerceIn((nextPrimary + 0.18f).coerceAtMost(0.82f), 0.82f)
            }
            if (nextPrimary != primaryRatio || nextSecondary != secondaryRatio) {
                primaryRatio = nextPrimary
                secondaryRatio = nextSecondary
                requestLayout()
            }
        }

        private fun isPointOnInteractivePaneControl(x: Float, y: Float): Boolean {
            val xi = x.toInt()
            val yi = y.toInt()
            for (i in 0 until paneCount) {
                val host = getChildAt(i) as? PaneHostView ?: continue
                if (xi >= host.left && xi < host.right && yi >= host.top && yi < host.bottom) {
                    return host.isTouchOnInteractiveControl(x - host.left, y - host.top)
                }
            }
            return false
        }

        private fun findDividerAt(x: Float, y: Float): Int {
            if (isPointOnInteractivePaneControl(x, y)) {
                return -1
            }
            val xi = x.toInt()
            val yi = y.toInt()
            var bestIdx = -1
            var bestDist = Int.MAX_VALUE
            for (i in 0 until dividerCount) {
                val r = divRects[i]
                if (xi >= r.left - dividerHitRadiusPx && xi <= r.right + dividerHitRadiusPx &&
                    yi >= r.top - dividerHitRadiusPx && yi <= r.bottom + dividerHitRadiusPx
                ) {
                    val dist = if (r.width() >= r.height()) {
                        abs(yi - r.centerY())
                    } else {
                        abs(xi - r.centerX())
                    }
                    if (dist < bestDist) {
                        bestDist = dist
                        bestIdx = i
                    }
                }
            }
            return bestIdx
        }

        private fun isDividerDragThresholdMet(divIdx: Int, dx: Float, dy: Float): Boolean {
            if (divIdx !in 0 until dividerCount) return false
            val r = divRects[divIdx]
            return if (r.width() >= r.height()) {
                dy > touchSlop && dy >= dx
            } else {
                dx > touchSlop && dx >= dy
            }
        }

        private fun isParallelScrollThresholdMet(divIdx: Int, dx: Float, dy: Float): Boolean {
            if (divIdx !in 0 until dividerCount) return false
            val r = divRects[divIdx]
            return if (r.width() >= r.height()) {
                dx > touchSlop && dx > dy
            } else {
                dy > touchSlop && dy > dx
            }
        }

        private fun handleDividerTapUp(divIdx: Int, eventTime: Long, x: Float, y: Float) {
            val deltaMs = eventTime - lastDividerTapUptimeMs
            val dx = x - lastDividerTapX
            val dy = y - lastDividerTapY
            if (lastDividerTapIdx == divIdx
                && deltaMs in 0L..320L
                && (dx * dx + dy * dy) <= doubleTapSlopSq
            ) {
                resetRatiosForPreset(gridPreset)
                resetDividerTapHistory()
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                requestLayout()
                dividerRatiosListener?.onRatiosChanged(primaryRatio, secondaryRatio)
            } else {
                lastDividerTapIdx = divIdx
                lastDividerTapUptimeMs = eventTime
                lastDividerTapX = x
                lastDividerTapY = y
            }
        }

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    pendingDividerIdx = findDividerAt(ev.x, ev.y)
                    if (pendingDividerIdx < 0) {
                        resetDividerTapHistory()
                    }
                    dragDownX = ev.x
                    dragDownY = ev.y
                    dragMoved = false
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    pendingDividerIdx = -1
                    resetDividerTapHistory()
                }
                MotionEvent.ACTION_MOVE -> {
                    if (pendingDividerIdx >= 0) {
                        val dx = abs(ev.x - dragDownX)
                        val dy = abs(ev.y - dragDownY)
                        if (isDividerDragThresholdMet(pendingDividerIdx, dx, dy)) {
                            dragMoved = true
                            draggingDividerIdx = pendingDividerIdx
                            resetDividerTapHistory()
                            dividers.getOrNull(draggingDividerIdx)?.setBackgroundColor(paletteAccentColor)
                            parent?.requestDisallowInterceptTouchEvent(true)
                            return true
                        } else if (isParallelScrollThresholdMet(pendingDividerIdx, dx, dy)) {
                            pendingDividerIdx = -1
                            resetDividerTapHistory()
                        }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (pendingDividerIdx >= 0 && !dragMoved &&
                        abs(ev.x - dragDownX) <= touchSlop && abs(ev.y - dragDownY) <= touchSlop
                    ) {
                        handleDividerTapUp(pendingDividerIdx, ev.eventTime, ev.x, ev.y)
                    }
                    pendingDividerIdx = -1
                }
                MotionEvent.ACTION_CANCEL -> {
                    pendingDividerIdx = -1
                    resetDividerTapHistory()
                }
            }
            return super.onInterceptTouchEvent(ev)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (pendingDividerIdx < 0) {
                        pendingDividerIdx = findDividerAt(event.x, event.y)
                    }
                    if (pendingDividerIdx >= 0) {
                        dragDownX = event.x
                        dragDownY = event.y
                        dragMoved = false
                        return true
                    }
                    resetDividerTapHistory()
                    return super.onTouchEvent(event)
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    if (draggingDividerIdx < 0) {
                        pendingDividerIdx = -1
                        resetDividerTapHistory()
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    if (draggingDividerIdx < 0 && pendingDividerIdx >= 0) {
                        val dx = abs(event.x - dragDownX)
                        val dy = abs(event.y - dragDownY)
                        if (isDividerDragThresholdMet(pendingDividerIdx, dx, dy)) {
                            dragMoved = true
                            draggingDividerIdx = pendingDividerIdx
                            resetDividerTapHistory()
                            dividers.getOrNull(draggingDividerIdx)?.setBackgroundColor(paletteAccentColor)
                            parent?.requestDisallowInterceptTouchEvent(true)
                        } else if (isParallelScrollThresholdMet(pendingDividerIdx, dx, dy)) {
                            pendingDividerIdx = -1
                            resetDividerTapHistory()
                        }
                    }
                    val divIdx = draggingDividerIdx
                    if (divIdx >= 0) {
                        updateRatioFromDrag(divIdx, event.x, event.y)
                        requestLayout()
                        return true
                    }
                    return pendingDividerIdx >= 0
                }
                MotionEvent.ACTION_UP -> {
                    val divIdx = draggingDividerIdx
                    if (divIdx >= 0) {
                        dividers.getOrNull(divIdx)?.setBackgroundColor(normalDividerColor)
                        draggingDividerIdx = -1
                        pendingDividerIdx = -1
                        parent?.requestDisallowInterceptTouchEvent(false)
                        dividerRatiosListener?.onRatiosChanged(primaryRatio, secondaryRatio)
                        return true
                    }
                    if (pendingDividerIdx >= 0) {
                        if (!dragMoved &&
                            abs(event.x - dragDownX) <= touchSlop && abs(event.y - dragDownY) <= touchSlop
                        ) {
                            handleDividerTapUp(pendingDividerIdx, event.eventTime, event.x, event.y)
                        }
                        pendingDividerIdx = -1
                        return true
                    }
                    return super.onTouchEvent(event)
                }
                MotionEvent.ACTION_CANCEL -> {
                    val divIdx = draggingDividerIdx
                    if (divIdx >= 0) {
                        dividers.getOrNull(divIdx)?.setBackgroundColor(normalDividerColor)
                        draggingDividerIdx = -1
                        pendingDividerIdx = -1
                        parent?.requestDisallowInterceptTouchEvent(false)
                        dividerRatiosListener?.onRatiosChanged(primaryRatio, secondaryRatio)
                        return true
                    }
                    if (pendingDividerIdx >= 0) {
                        pendingDividerIdx = -1
                        resetDividerTapHistory()
                        return true
                    }
                    resetDividerTapHistory()
                    return super.onTouchEvent(event)
                }
            }
            return draggingDividerIdx >= 0 || pendingDividerIdx >= 0 || super.onTouchEvent(event)
        }

        private fun updateRatioFromDrag(divIdx: Int, x: Float, y: Float) {
            val w = maxOf(1, width).toFloat()
            val h = maxOf(1, height).toFloat()
            val rx = (x / w).coerceIn(0.18f, 0.82f)
            val ry = (y / h).coerceIn(0.18f, 0.82f)
            when (gridPreset) {
                SplitLayoutPreset.SPLIT_2_VERTICAL,
                SplitLayoutPreset.SPLIT_2_TOP_BIG -> primaryRatio = ry
                SplitLayoutPreset.SPLIT_2_HORIZONTAL,
                SplitLayoutPreset.SPLIT_2_LEFT_BIG -> primaryRatio = rx
                SplitLayoutPreset.SPLIT_3_TOP_WIDE -> {
                    if (divIdx == 0) primaryRatio = ry else secondaryRatio = rx
                }
                SplitLayoutPreset.SPLIT_3_BOTTOM_WIDE -> {
                    if (divIdx == 1) primaryRatio = ry else secondaryRatio = rx
                }
                SplitLayoutPreset.SPLIT_3_LEFT_WIDE -> {
                    if (divIdx == 0) primaryRatio = rx else secondaryRatio = ry
                }
                SplitLayoutPreset.SPLIT_3_RIGHT_WIDE -> {
                    if (divIdx == 1) primaryRatio = rx else secondaryRatio = ry
                }
                SplitLayoutPreset.SPLIT_3_ROWS -> {
                    if (divIdx == 0) {
                        primaryRatio = ry.coerceIn(0.18f, (secondaryRatio - 0.18f).coerceAtLeast(0.18f))
                    } else {
                        secondaryRatio = ry.coerceIn((primaryRatio + 0.18f).coerceAtMost(0.82f), 0.82f)
                    }
                }
                SplitLayoutPreset.SPLIT_3_COLS -> {
                    if (divIdx == 0) {
                        primaryRatio = rx.coerceIn(0.18f, (secondaryRatio - 0.18f).coerceAtLeast(0.18f))
                    } else {
                        secondaryRatio = rx.coerceIn((primaryRatio + 0.18f).coerceAtMost(0.82f), 0.82f)
                    }
                }
                SplitLayoutPreset.SPLIT_4_GRID -> {
                    if (divIdx == 1) secondaryRatio = ry else primaryRatio = rx
                }
                SplitLayoutPreset.SINGLE -> Unit
            }
        }

        private fun computeGeometry(w: Int, h: Int) {
            val d = dividerSize
            when (gridPreset) {
                SplitLayoutPreset.SPLIT_2_VERTICAL,
                SplitLayoutPreset.SPLIT_2_TOP_BIG -> {
                    val availH = maxOf(0, h - d)
                    val topH = (availH * primaryRatio).toInt()
                    paneRects[0].set(0, 0, w, topH)
                    divRects[0].set(0, topH, w, topH + d)
                    paneRects[1].set(0, topH + d, w, h)
                }
                SplitLayoutPreset.SPLIT_2_HORIZONTAL,
                SplitLayoutPreset.SPLIT_2_LEFT_BIG -> {
                    val availW = maxOf(0, w - d)
                    val leftW = (availW * primaryRatio).toInt()
                    paneRects[0].set(0, 0, leftW, h)
                    divRects[0].set(leftW, 0, leftW + d, h)
                    paneRects[1].set(leftW + d, 0, w, h)
                }
                SplitLayoutPreset.SPLIT_3_TOP_WIDE -> {
                    val availH = maxOf(0, h - d)
                    val topH = (availH * primaryRatio).toInt()
                    val botTop = topH + d
                    val availW = maxOf(0, w - d)
                    val leftW = (availW * secondaryRatio).toInt()
                    paneRects[0].set(0, 0, w, topH)
                    divRects[0].set(0, topH, w, botTop)
                    paneRects[1].set(0, botTop, leftW, h)
                    divRects[1].set(leftW, botTop, leftW + d, h)
                    paneRects[2].set(leftW + d, botTop, w, h)
                }
                SplitLayoutPreset.SPLIT_3_BOTTOM_WIDE -> {
                    val availH = maxOf(0, h - d)
                    val topH = (availH * primaryRatio).toInt()
                    val botTop = topH + d
                    val availW = maxOf(0, w - d)
                    val leftW = (availW * secondaryRatio).toInt()
                    paneRects[0].set(0, 0, leftW, topH)
                    divRects[0].set(leftW, 0, leftW + d, topH)
                    paneRects[1].set(leftW + d, 0, w, topH)
                    divRects[1].set(0, topH, w, botTop)
                    paneRects[2].set(0, botTop, w, h)
                }
                SplitLayoutPreset.SPLIT_3_LEFT_WIDE -> {
                    val availW = maxOf(0, w - d)
                    val leftW = (availW * primaryRatio).toInt()
                    val rightLeft = leftW + d
                    val availH = maxOf(0, h - d)
                    val topH = (availH * secondaryRatio).toInt()
                    paneRects[0].set(0, 0, leftW, h)
                    divRects[0].set(leftW, 0, rightLeft, h)
                    paneRects[1].set(rightLeft, 0, w, topH)
                    divRects[1].set(rightLeft, topH, w, topH + d)
                    paneRects[2].set(rightLeft, topH + d, w, h)
                }
                SplitLayoutPreset.SPLIT_3_RIGHT_WIDE -> {
                    val availW = maxOf(0, w - d)
                    val leftW = (availW * primaryRatio).toInt()
                    val rightLeft = leftW + d
                    val availH = maxOf(0, h - d)
                    val topH = (availH * secondaryRatio).toInt()
                    paneRects[0].set(0, 0, leftW, topH)
                    divRects[0].set(0, topH, leftW, topH + d)
                    paneRects[1].set(0, topH + d, leftW, h)
                    divRects[1].set(leftW, 0, rightLeft, h)
                    paneRects[2].set(rightLeft, 0, w, h)
                }
                SplitLayoutPreset.SPLIT_3_ROWS -> {
                    val availH = maxOf(0, h - 2 * d)
                    val r0H = (availH * primaryRatio).toInt()
                    val r1End = (availH * secondaryRatio).toInt().coerceAtLeast(r0H)
                    val r1H = r1End - r0H
                    val y1 = r0H + d
                    val y2 = y1 + r1H
                    val y3 = y2 + d
                    paneRects[0].set(0, 0, w, r0H)
                    divRects[0].set(0, r0H, w, y1)
                    paneRects[1].set(0, y1, w, y2)
                    divRects[1].set(0, y2, w, y3)
                    paneRects[2].set(0, y3, w, h)
                }
                SplitLayoutPreset.SPLIT_3_COLS -> {
                    val availW = maxOf(0, w - 2 * d)
                    val c0W = (availW * primaryRatio).toInt()
                    val c1End = (availW * secondaryRatio).toInt().coerceAtLeast(c0W)
                    val c1W = c1End - c0W
                    val x1 = c0W + d
                    val x2 = x1 + c1W
                    val x3 = x2 + d
                    paneRects[0].set(0, 0, c0W, h)
                    divRects[0].set(c0W, 0, x1, h)
                    paneRects[1].set(x1, 0, x2, h)
                    divRects[1].set(x2, 0, x3, h)
                    paneRects[2].set(x3, 0, w, h)
                }
                SplitLayoutPreset.SPLIT_4_GRID -> {
                    val availH = maxOf(0, h - d)
                    val topH = (availH * secondaryRatio).toInt()
                    val botTop = topH + d
                    val availW = maxOf(0, w - d)
                    val leftW = (availW * primaryRatio).toInt()
                    val rightLeft = leftW + d
                    paneRects[0].set(0, 0, leftW, topH)
                    paneRects[1].set(rightLeft, 0, w, topH)
                    paneRects[2].set(0, botTop, leftW, h)
                    paneRects[3].set(rightLeft, botTop, w, h)
                    divRects[0].set(leftW, 0, rightLeft, topH)
                    divRects[1].set(0, topH, w, botTop)
                    divRects[2].set(leftW, botTop, rightLeft, h)
                }
                SplitLayoutPreset.SINGLE -> {
                    paneRects[0].set(0, 0, w, h)
                }
            }
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = MeasureSpec.getSize(widthMeasureSpec)
            val h = MeasureSpec.getSize(heightMeasureSpec)
            setMeasuredDimension(w, h)
            computeGeometry(w, h)
            for (i in 0 until paneCount) {
                val r = paneRects[i]
                getChildAt(i).measure(
                    MeasureSpec.makeMeasureSpec(r.width(), MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(r.height(), MeasureSpec.EXACTLY)
                )
            }
            for (i in 0 until dividerCount) {
                val r = divRects[i]
                getChildAt(paneCount + i).measure(
                    MeasureSpec.makeMeasureSpec(r.width(), MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(r.height(), MeasureSpec.EXACTLY)
                )
            }
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            computeGeometry(r - l, b - t)
            for (i in 0 until paneCount) {
                val rect = paneRects[i]
                getChildAt(i).layout(rect.left, rect.top, rect.right, rect.bottom)
            }
            for (i in 0 until dividerCount) {
                val rect = divRects[i]
                getChildAt(paneCount + i).layout(rect.left, rect.top, rect.right, rect.bottom)
            }
        }
    }

    private fun updateDividersRecursive(group: ViewGroup, dividerColor: Int) {
        for (i in 0 until group.childCount) {
            val child = group.getChildAt(i)
            if (child.tag == TAG_DIVIDER) {
                child.setBackgroundColor(dividerColor)
            } else if (child is ViewGroup && child !is PaneHostView) {
                updateDividersRecursive(child, dividerColor)
            }
        }
    }

    private inner class PaneHostView(
        context: Context,
        private var slotIndex: Int,
        val terminalView: TerminalView
    ) : FrameLayout(context) {

        private val contentColumn: LinearLayout
        private val headerBar: LinearLayout
        private val dragGrip: TextView
        private val activeDot: View
        private val titleText: TextView
        private val maximizeButton: TextView
        private val closeButton: TextView
        private val dropOverlay: FrameLayout
        private val dropLabel: TextView
        private var mediaPaneView: MediaPaneView? = null
        private var boundMediaSessionHandle: String? = null
        private val headerBgDrawable = GradientDrawable()
        private val borderDrawable = GradientDrawable()
        private val dropPillDrawable = GradientDrawable()

        private var isPaneActive: Boolean = false
        private var currentStyle: String = TERMUX_APP.SPLIT_PANE_TOOLBAR_STYLE_SOLID
        private var currentVisibility: String = TERMUX_APP.SPLIT_PANE_TOOLBAR_VISIBILITY_ALWAYS
        private var allowDragSwap: Boolean = true

        private val autoHideRunnable = Runnable { setToolbarVisibleAnimated(false) }
        private var isToolbarTargetVisible: Boolean = false
        private var tapDownX: Float = 0f
        private var tapDownY: Float = 0f
        private var tapDownTime: Long = 0L
        private var tapMoved: Boolean = false
        private var tapStartedOnHeader: Boolean = false
        private val headerHitRect = Rect()
        private val controlHitRect = Rect()

        init {
            clipChildren = true
            clipToPadding = true
            setPadding(activeBorderPx, activeBorderPx, activeBorderPx, activeBorderPx)
            background = borderDrawable

            contentColumn = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
            }

            headerBar = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = headerBgDrawable
            }

            dragGrip = TextView(context).apply {
                text = "⋮⋮"
                textSize = 10f
                gravity = Gravity.CENTER
                setPadding((3f * density).toInt(), 0, (4f * density).toInt(), 0)
            }
            headerBar.addView(
                dragGrip,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.MATCH_PARENT
                )
            )

            val dotSize = (6f * density).toInt()
            activeDot = View(context).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL }
            }
            headerBar.addView(
                activeDot,
                LinearLayout.LayoutParams(dotSize, dotSize).apply {
                    marginEnd = (5f * density).toInt()
                }
            )

            titleText = TextView(context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.MONOSPACE
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
            }
            headerBar.addView(
                titleText,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )

            maximizeButton = TextView(context).apply {
                text = "⛶"
                contentDescription = context.getString(R.string.split_pane_maximize_cd)
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setOnClickListener {
                    listener?.onPaneMaximizeRequested(slotIndex)
                }
            }
            headerBar.addView(
                maximizeButton,
                LinearLayout.LayoutParams(solidButtonWidthPx, LinearLayout.LayoutParams.MATCH_PARENT)
            )

            closeButton = TextView(context).apply {
                text = "×"
                contentDescription = context.getString(R.string.split_pane_close_cd)
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setOnClickListener {
                    listener?.onPaneCloseRequested(slotIndex)
                }
            }
            headerBar.addView(
                closeButton,
                LinearLayout.LayoutParams(solidButtonWidthPx, LinearLayout.LayoutParams.MATCH_PARENT)
            )

            contentColumn.addView(
                headerBar,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, solidHeaderHeightPx)
            )
            contentColumn.addView(
                terminalView,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            )
            addView(
                contentColumn,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            )

            dropOverlay = FrameLayout(context).apply {
                visibility = View.GONE
            }
            dropLabel = TextView(context).apply {
                text = context.getString(R.string.split_pane_drop_to_swap)
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                background = dropPillDrawable
                setPadding(
                    (12f * density).toInt(),
                    (6f * density).toInt(),
                    (12f * density).toInt(),
                    (6f * density).toInt()
                )
            }
            dropOverlay.addView(
                dropLabel,
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER)
            )
            addView(
                dropOverlay,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            )

            setupHeaderDragAndTap()
            setupDropTarget()
        }

        private fun setupHeaderDragAndTap() {
            var downX = 0f
            var downY = 0f
            var dragStarted = false

            headerBar.setOnLongClickListener {
                if (!allowDragSwap) return@setOnLongClickListener false
                startPaneDrag()
                true
            }

            headerBar.setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = event.x
                        downY = event.y
                        dragStarted = false
                        false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (allowDragSwap && !dragStarted) {
                            val dx = abs(event.x - downX)
                            val dy = abs(event.y - downY)
                            if (dx > touchSlop || dy > touchSlop) {
                                dragStarted = true
                                startPaneDrag()
                                return@setOnTouchListener true
                            }
                        }
                        false
                    }
                    else -> false
                }
            }
        }

        private fun startPaneDrag() {
            mainHandler.removeCallbacks(autoHideRunnable)
            val data = ClipData.newPlainText("termux_pane_slot", slotIndex.toString())
            val shadow = DragShadowBuilder(headerBar)
            val payload = DragPanePayload(slotIndex)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                headerBar.startDragAndDrop(data, shadow, payload, 0)
            } else {
                @Suppress("DEPRECATION")
                headerBar.startDrag(data, shadow, payload, 0)
            }
        }

        private fun setupDropTarget() {
            setOnDragListener { _, event ->
                val payload = event.localState as? DragPanePayload ?: return@setOnDragListener false
                when (event.action) {
                    DragEvent.ACTION_DRAG_STARTED -> true
                    DragEvent.ACTION_DRAG_ENTERED -> {
                        if (payload.sourceSlot != slotIndex) {
                            dropOverlay.visibility = View.VISIBLE
                        }
                        true
                    }
                    DragEvent.ACTION_DRAG_EXITED -> {
                        dropOverlay.visibility = View.GONE
                        true
                    }
                    DragEvent.ACTION_DRAG_ENDED -> {
                        dropOverlay.visibility = View.GONE
                        if (payload.sourceSlot == slotIndex &&
                            currentVisibility == TERMUX_APP.SPLIT_PANE_TOOLBAR_VISIBILITY_AUTO_HIDE
                        ) {
                            revealToolbarTemporarily()
                        }
                        true
                    }
                    DragEvent.ACTION_DROP -> {
                        dropOverlay.visibility = View.GONE
                        if (payload.sourceSlot != slotIndex) {
                            listener?.onPaneSwapRequested(payload.sourceSlot, slotIndex)
                        }
                        true
                    }
                    else -> true
                }
            }
        }

        override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
            if (ev != null) {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        tapStartedOnHeader = isTouchInsideHeader(ev.x, ev.y)
                        tapDownX = ev.x
                        tapDownY = ev.y
                        tapDownTime = ev.eventTime
                        tapMoved = false
                        handleDownActivationAndReveal(tapStartedOnHeader || ev.y <= topEdgeRevealThresholdPx)
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (!tapMoved &&
                            (abs(ev.x - tapDownX) > touchSlop || abs(ev.y - tapDownY) > touchSlop)
                        ) {
                            tapMoved = true
                        }
                    }
                    MotionEvent.ACTION_UP -> {
                        if ((isPaneActive || !terminalView.isInputEnabled) &&
                            !tapStartedOnHeader &&
                            !tapMoved &&
                            (ev.eventTime - tapDownTime) <= MAX_TAP_DURATION_MS &&
                            currentVisibility == TERMUX_APP.SPLIT_PANE_TOOLBAR_VISIBILITY_AUTO_HIDE
                        ) {
                            revealOnlyPaneToolbarIfAutoHide(slotIndex)
                        }
                    }
                }
            }
            return super.dispatchTouchEvent(ev)
        }

        private fun handleDownActivationAndReveal(isHeaderOrTopEdge: Boolean) {
            if (!isPaneActive && terminalView.isInputEnabled) {
                listener?.onPaneActivated(slotIndex, terminalView)
                revealOnlyPaneToolbarIfAutoHide(slotIndex)
            } else if (currentVisibility == TERMUX_APP.SPLIT_PANE_TOOLBAR_VISIBILITY_AUTO_HIDE && isHeaderOrTopEdge) {
                revealOnlyPaneToolbarIfAutoHide(slotIndex)
            }
        }

        private fun isTouchInsideHeader(x: Float, y: Float): Boolean {
            if (!headerBar.isVisible || headerBar.width <= 0 || headerBar.height <= 0) {
                return false
            }
            headerHitRect.set(0, 0, headerBar.width, headerBar.height)
            offsetDescendantRectToMyCoords(headerBar, headerHitRect)
            headerHitRect.offset(headerBar.translationX.toInt(), headerBar.translationY.toInt())
            return headerHitRect.contains(x.toInt(), y.toInt())
        }

        fun isTouchOnInteractiveControl(x: Float, y: Float): Boolean {
            if (isToolbarTargetVisible && isTouchInsideHeader(x, y)) {
                return true
            }
            val mp = mediaPaneView
            if (mp != null && mp.isVisible && mp.width > 0 && mp.height > 0) {
                controlHitRect.set(0, 0, mp.width, mp.height)
                offsetDescendantRectToMyCoords(mp, controlHitRect)
                val xi = x.toInt()
                val yi = y.toInt()
                if (controlHitRect.contains(xi, yi)) {
                    return mp.isPointInControlsBar(x - controlHitRect.left, y - controlHitRect.top)
                }
            }
            return false
        }

        fun reattachTerminalViewIfNeeded() {
            if (terminalView.parent === contentColumn) {
                return
            }
            (terminalView.parent as? ViewGroup)?.removeView(terminalView)
            contentColumn.addView(
                terminalView,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            )
        }

        fun isBoundToMediaHandle(handle: String?): Boolean =
            !handle.isNullOrEmpty() && boundMediaSessionHandle == handle

        fun bindMediaSession(session: TerminalSession?) {
            if (session != null && session.isMediaMode) {
                val previousHandle = boundMediaSessionHandle
                val existingMp = mediaPaneView
                if (existingMp != null && previousHandle != null && previousHandle != session.mHandle) {
                    saveMediaState(previousHandle, existingMp.capturePlaybackState())
                    existingMp.release()
                }
                val mp = existingMp ?: MediaPaneView(context).also {
                    if (isMediaLifecyclePaused) {
                        it.pauseForLifecycle()
                    }
                    mediaPaneView = it
                }
                boundMediaSessionHandle = session.mHandle
                val savedState = consumeSavedMediaState(session.mHandle, session.mediaSource)
                if (savedState != null) {
                    mp.restorePlaybackState(savedState)
                }
                if (mp.parent !== contentColumn) {
                    (mp.parent as? ViewGroup)?.removeView(mp)
                    contentColumn.addView(
                        mp,
                        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
                    )
                }
                terminalView.visibility = View.GONE
                mp.visibility = View.VISIBLE
                mp.bindSource(session.mediaSource)
            } else {
                mediaPaneView?.let { mp ->
                    saveMediaState(boundMediaSessionHandle, mp.capturePlaybackState())
                    mp.release()
                    mp.visibility = View.GONE
                    (mp.parent as? ViewGroup)?.removeView(mp)
                }
                mediaPaneView = null
                boundMediaSessionHandle = null
                terminalView.visibility = View.VISIBLE
            }
        }

        fun pauseMediaIfActive() {
            mediaPaneView?.pauseForLifecycle()
        }

        fun resumeMediaIfActive() {
            mediaPaneView?.resumeFromLifecycle()
        }

        fun applyToolbarConfiguration(visibilityMode: String, styleMode: String, dragEnabled: Boolean) {
            this.currentVisibility = visibilityMode
            this.currentStyle = styleMode
            this.allowDragSwap = dragEnabled

            dragGrip.visibility = if (dragEnabled) View.VISIBLE else View.GONE

            val isFloating = styleMode == TERMUX_APP.SPLIT_PANE_TOOLBAR_STYLE_TRANSPARENT
            val isCompact = styleMode == TERMUX_APP.SPLIT_PANE_TOOLBAR_STYLE_COMPACT
            val useOverlay = isFloating || visibilityMode == TERMUX_APP.SPLIT_PANE_TOOLBAR_VISIBILITY_AUTO_HIDE
            val targetParent: ViewGroup = if (useOverlay) this else contentColumn
            val alreadyInTargetParent = (headerBar.parent === targetParent)
            if (!alreadyInTargetParent) {
                (headerBar.parent as? ViewGroup)?.removeView(headerBar)
            }

            if (isFloating) {
                titleText.layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = (4f * density).toInt()
                }
                titleText.maxWidth = (92f * density).toInt()
                titleText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                maximizeButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                closeButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                maximizeButton.layoutParams = LinearLayout.LayoutParams(compactButtonWidthPx, LinearLayout.LayoutParams.MATCH_PARENT)
                closeButton.layoutParams = LinearLayout.LayoutParams(compactButtonWidthPx, LinearLayout.LayoutParams.MATCH_PARENT)
                headerBar.setPadding((6f * density).toInt(), 0, (3f * density).toInt(), 0)
            } else {
                titleText.layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
                )
                titleText.maxWidth = Integer.MAX_VALUE
                if (isCompact) {
                    titleText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                    maximizeButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    closeButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    maximizeButton.layoutParams = LinearLayout.LayoutParams(compactButtonWidthPx, LinearLayout.LayoutParams.MATCH_PARENT)
                    closeButton.layoutParams = LinearLayout.LayoutParams(compactButtonWidthPx, LinearLayout.LayoutParams.MATCH_PARENT)
                    headerBar.setPadding((4f * density).toInt(), 0, (2f * density).toInt(), 0)
                } else {
                    titleText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    maximizeButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    closeButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    maximizeButton.layoutParams = LinearLayout.LayoutParams(solidButtonWidthPx, LinearLayout.LayoutParams.MATCH_PARENT)
                    closeButton.layoutParams = LinearLayout.LayoutParams(solidButtonWidthPx, LinearLayout.LayoutParams.MATCH_PARENT)
                    headerBar.setPadding((6f * density).toInt(), 0, (2f * density).toInt(), 0)
                }
            }

            if (useOverlay) {
                headerBar.elevation = if (isCompact) 2f * density else 3f * density
                val overlayLp = if (isFloating) {
                    LayoutParams(
                        LayoutParams.WRAP_CONTENT,
                        floatingHeaderHeightPx,
                        Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    ).apply {
                        val m = (4f * density).toInt()
                        setMargins(m, m, m, m)
                    }
                } else {
                    val h = if (isCompact) compactHeaderHeightPx else solidHeaderHeightPx
                    LayoutParams(LayoutParams.MATCH_PARENT, h, Gravity.TOP)
                }
                if (alreadyInTargetParent) {
                    headerBar.layoutParams = overlayLp
                } else {
                    // Insert overlay header just before dropOverlay
                    val dropIdx = indexOfChild(dropOverlay).coerceAtLeast(1)
                    addView(headerBar, dropIdx, overlayLp)
                }
                (terminalView.layoutParams as? LinearLayout.LayoutParams)?.let {
                    it.height = 0
                    it.weight = 1f
                }
            } else {
                headerBar.elevation = 0f
                val h = if (isCompact) compactHeaderHeightPx else solidHeaderHeightPx
                val dockedLp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, h)
                if (alreadyInTargetParent) {
                    headerBar.layoutParams = dockedLp
                } else {
                    contentColumn.addView(headerBar, 0, dockedLp)
                }
            }

            cancelPendingAutoHide()
            when (visibilityMode) {
                TERMUX_APP.SPLIT_PANE_TOOLBAR_VISIBILITY_HIDDEN -> {
                    isToolbarTargetVisible = false
                    headerBar.alpha = 0f
                    headerBar.translationY = 0f
                    headerBar.scaleX = 1f
                    headerBar.scaleY = 1f
                    headerBar.visibility = View.GONE
                }
                TERMUX_APP.SPLIT_PANE_TOOLBAR_VISIBILITY_AUTO_HIDE -> {
                    isToolbarTargetVisible = false
                    val s = hiddenScale()
                    headerBar.alpha = 0f
                    headerBar.translationY = -slideDistancePx()
                    headerBar.scaleX = s
                    headerBar.scaleY = s
                    headerBar.visibility = View.GONE
                }
                else -> {
                    isToolbarTargetVisible = true
                    headerBar.alpha = 1f
                    headerBar.translationY = 0f
                    headerBar.scaleX = 1f
                    headerBar.scaleY = 1f
                    headerBar.visibility = View.VISIBLE
                }
            }
        }

        private fun slideDistancePx(): Float = when (currentStyle) {
            TERMUX_APP.SPLIT_PANE_TOOLBAR_STYLE_TRANSPARENT -> floatingHeaderHeightPx + 6f * density
            TERMUX_APP.SPLIT_PANE_TOOLBAR_STYLE_COMPACT -> compactHeaderHeightPx.toFloat()
            else -> solidHeaderHeightPx.toFloat()
        }

        private fun hiddenScale(): Float =
            if (currentStyle == TERMUX_APP.SPLIT_PANE_TOOLBAR_STYLE_TRANSPARENT) 0.94f else 1f

        fun revealToolbarTemporarily() {
            if (currentVisibility != TERMUX_APP.SPLIT_PANE_TOOLBAR_VISIBILITY_AUTO_HIDE) return
            mainHandler.removeCallbacks(autoHideRunnable)
            setToolbarVisibleAnimated(true)
            mainHandler.postDelayed(autoHideRunnable, AUTO_HIDE_DELAY_MS)
        }

        fun hideToolbarNowAnimated() {
            if (currentVisibility != TERMUX_APP.SPLIT_PANE_TOOLBAR_VISIBILITY_AUTO_HIDE) return
            mainHandler.removeCallbacks(autoHideRunnable)
            setToolbarVisibleAnimated(false)
        }

        fun cancelPendingAutoHide() {
            mainHandler.removeCallbacks(autoHideRunnable)
            headerBar.animate().cancel()
        }

        fun setToolbarVisibleAnimated(visible: Boolean) {
            if (currentVisibility == TERMUX_APP.SPLIT_PANE_TOOLBAR_VISIBILITY_HIDDEN) {
                isToolbarTargetVisible = false
                headerBar.animate().cancel()
                headerBar.visibility = View.GONE
                return
            }
            if (visible) {
                if (isToolbarTargetVisible && headerBar.visibility == View.VISIBLE) return
                isToolbarTargetVisible = true
                headerBar.animate().cancel()
                if (headerBar.visibility != View.VISIBLE) {
                    val s = hiddenScale()
                    headerBar.alpha = 0f
                    headerBar.translationY = -slideDistancePx()
                    headerBar.scaleX = s
                    headerBar.scaleY = s
                    headerBar.visibility = View.VISIBLE
                }
                headerBar.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(SHOW_ANIM_DURATION_MS)
                    .setInterpolator(showInterpolator)
                    .withLayer()
                    .withEndAction(null)
                    .start()
            } else {
                if (!isToolbarTargetVisible && headerBar.visibility != View.VISIBLE) return
                isToolbarTargetVisible = false
                headerBar.animate().cancel()
                if (headerBar.visibility != View.VISIBLE) {
                    val s = hiddenScale()
                    headerBar.alpha = 0f
                    headerBar.translationY = -slideDistancePx()
                    headerBar.scaleX = s
                    headerBar.scaleY = s
                    return
                }
                val s = hiddenScale()
                headerBar.animate()
                    .alpha(0f)
                    .translationY(-slideDistancePx())
                    .scaleX(s)
                    .scaleY(s)
                    .setDuration(HIDE_ANIM_DURATION_MS)
                    .setInterpolator(hideInterpolator)
                    .withLayer()
                    .withEndAction {
                        if (!isToolbarTargetVisible &&
                            currentVisibility == TERMUX_APP.SPLIT_PANE_TOOLBAR_VISIBILITY_AUTO_HIDE
                        ) {
                            headerBar.visibility = View.GONE
                        }
                    }
                    .start()
            }
        }

        fun bindState(slotIndex: Int, title: String, isActive: Boolean): Boolean {
            this.slotIndex = slotIndex
            val activeChanged = (this.isPaneActive != isActive)
            this.isPaneActive = isActive
            if (!TextUtils.equals(titleText.text, title)) {
                titleText.text = title
            }
            if (activeChanged) {
                titleText.setTypeface(Typeface.MONOSPACE, if (isActive) Typeface.BOLD else Typeface.NORMAL)
            }
            return activeChanged
        }

        fun applyPalette(bgColor: Int, fgColor: Int, accentColor: Int) {
            val isFloating = currentStyle == TERMUX_APP.SPLIT_PANE_TOOLBAR_STYLE_TRANSPARENT
            val hasTranslucentBackground = backgroundAlpha < 255
            val baseHeaderBg = if (isPaneActive) {
                ColorUtils.blendARGB(bgColor, accentColor, 0.18f)
            } else {
                ColorUtils.blendARGB(bgColor, fgColor, 0.07f)
            }

            if (isFloating) {
                headerBgDrawable.cornerRadius = 10f * density
                val floatingAlpha = if (hasTranslucentBackground) minOf(165, maxOf(120, backgroundAlpha)) else 165
                headerBgDrawable.setColor(ColorUtils.setAlphaComponent(baseHeaderBg, floatingAlpha))
                headerBgDrawable.setStroke(
                    maxOf(1, (0.8f * density).toInt()),
                    ColorUtils.setAlphaComponent(if (isPaneActive) accentColor else fgColor, 90)
                )
            } else {
                headerBgDrawable.cornerRadius = 0f
                val solidAlpha = if (currentVisibility == TERMUX_APP.SPLIT_PANE_TOOLBAR_VISIBILITY_AUTO_HIDE) 238 else 255
                val bgAlpha = if (hasTranslucentBackground) minOf(solidAlpha, maxOf(148, backgroundAlpha)) else solidAlpha
                headerBgDrawable.setColor(ColorUtils.setAlphaComponent(baseHeaderBg, bgAlpha))
                headerBgDrawable.setStroke(0, Color.TRANSPARENT)
            }

            val borderColor = if (isPaneActive) {
                accentColor
            } else {
                ColorUtils.setAlphaComponent(fgColor, 50)
            }
            borderDrawable.setColor(if (hasTranslucentBackground) Color.TRANSPARENT else bgColor)
            borderDrawable.setStroke(if (isPaneActive) activeBorderPx else inactiveBorderPx, borderColor)

            (activeDot.background as? GradientDrawable)?.setColor(
                if (isPaneActive) accentColor else ColorUtils.setAlphaComponent(fgColor, 90)
            )
            titleText.setTextColor(
                if (isPaneActive) fgColor else ColorUtils.setAlphaComponent(fgColor, 180)
            )
            val actionColor = ColorUtils.setAlphaComponent(fgColor, if (isPaneActive) 225 else 155)
            dragGrip.setTextColor(ColorUtils.setAlphaComponent(fgColor, 140))
            maximizeButton.setTextColor(actionColor)
            closeButton.setTextColor(actionColor)

            dropOverlay.setBackgroundColor(ColorUtils.setAlphaComponent(accentColor, 48))
            dropPillDrawable.apply {
                cornerRadius = 12f * density
                setColor(ColorUtils.setAlphaComponent(bgColor, 225))
                setStroke(maxOf(1, (1f * density).toInt()), accentColor)
            }
            dropLabel.setTextColor(fgColor)
        }
    }

    companion object {
        const val MAX_PANES = 4
        private const val TAG_DIVIDER = "split_divider"
        private const val AUTO_HIDE_DELAY_MS = 2200L
        private const val SHOW_ANIM_DURATION_MS = 220L
        private const val HIDE_ANIM_DURATION_MS = 260L
        private const val MAX_TAP_DURATION_MS = 350L
    }
}
