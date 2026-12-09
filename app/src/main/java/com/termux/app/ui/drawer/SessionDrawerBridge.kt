package com.termux.app.ui.drawer

import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import com.termux.BuildConfig
import com.termux.app.TermuxActivity
import com.termux.app.activities.SettingsActivity
import com.termux.app.terminal.split.SplitLayoutPreset
import com.termux.app.ui.theme.TermuxTheme
import com.termux.shared.termux.shell.command.runner.terminal.TermuxSession
import com.termux.terminal.TerminalSession

@Immutable
data class SessionDrawerItem(
    val handle: String,
    val index: Int,
    val title: String,
    val customName: String,
    val isRunning: Boolean,
    val exitStatus: Int,
    val isSelected: Boolean,
    val splitPaneNumber: Int = -1,
    val cwd: String = ""
)

/**
 * Bridge between legacy Android View TermuxActivity and modern Compose Session Drawer.
 */
class SessionDrawerBridge(private val activity: TermuxActivity) {

    @Immutable
    private data class DrawerUiSnapshot(
        val items: List<SessionDrawerItem> = emptyList(),
        val currentSplitPreset: SplitLayoutPreset = SplitLayoutPreset.SINGLE,
        val activeSplitSlotIndex: Int = 0,
        val enabledSplitPresets: List<SplitLayoutPreset> = SplitLayoutPreset.DEFAULT_ENABLED_PRESETS
    )

    private var snapshot by mutableStateOf(DrawerUiSnapshot())
    private var isDrawerOpen = false
    private var hasPendingUpdate = false
    private var lastDrawerRefreshUptime = 0L
    private var attachedComposeView: ComposeView? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val throttledRefreshRunnable = Runnable {
        if (!activity.isFinishing && !activity.isDestroyed && isDrawerOpen) {
            hasPendingUpdate = false
            lastDrawerRefreshUptime = SystemClock.uptimeMillis()
            refreshSnapshot()
        }
    }

    private fun refreshSnapshot() {
        val rawSessions = activity.termuxService?.termuxSessions ?: emptyList()
        val currentSession = activity.currentSession
        val items = buildSessionDrawerItemsInline(rawSessions, currentSession) { handle ->
            activity.getSplitPaneSlotForHandle(handle)
        }
        val next = DrawerUiSnapshot(
            items = items,
            currentSplitPreset = activity.currentSplitPreset,
            activeSplitSlotIndex = activity.activeSplitSlotIndex,
            enabledSplitPresets = activity.enabledSplitPresets
        )
        if (snapshot != next) {
            snapshot = next
        }
    }

    fun notifySessionsChanged() {
        if (activity.isFinishing || activity.isDestroyed) return
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { notifySessionsChanged() }
            return
        }
        if (isDrawerOpen) {
            val now = SystemClock.uptimeMillis()
            val elapsed = now - lastDrawerRefreshUptime
            if (elapsed >= DRAWER_REFRESH_THROTTLE_MS) {
                mainHandler.removeCallbacks(throttledRefreshRunnable)
                hasPendingUpdate = false
                lastDrawerRefreshUptime = now
                refreshSnapshot()
            } else {
                mainHandler.removeCallbacks(throttledRefreshRunnable)
                mainHandler.postDelayed(throttledRefreshRunnable, DRAWER_REFRESH_THROTTLE_MS - elapsed)
            }
        } else {
            hasPendingUpdate = true
        }
    }

    fun setDrawerOpen(open: Boolean) {
        if (activity.isFinishing || activity.isDestroyed) return
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { setDrawerOpen(open) }
            return
        }
        if (isDrawerOpen == open && (!open || !hasPendingUpdate)) {
            return
        }
        val transitioningOpen = open && !isDrawerOpen
        isDrawerOpen = open
        if (!open) {
            mainHandler.removeCallbacks(throttledRefreshRunnable)
        } else if (transitioningOpen || hasPendingUpdate) {
            mainHandler.removeCallbacks(throttledRefreshRunnable)
            hasPendingUpdate = false
            lastDrawerRefreshUptime = SystemClock.uptimeMillis()
            refreshSnapshot()
        }
    }

    fun detach() {
        mainHandler.removeCallbacksAndMessages(null)
        attachedComposeView = null
        isDrawerOpen = false
    }

    fun attach(composeView: ComposeView) {
        if (attachedComposeView === composeView) {
            notifySessionsChanged()
            return
        }
        attachedComposeView = composeView
        refreshSnapshot()
        composeView.setViewCompositionStrategy(
            ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed
        )
        composeView.setContent {
            TermuxTheme {
                val cur = snapshot

                val onSessionClick = remember(activity) {
                    { handle: String ->
                        val session = activity.termuxService?.getTerminalSessionForHandle(handle)
                        if (session != null) {
                            activity.termuxTerminalSessionClient?.setCurrentSession(session)
                        }
                        activity.drawer?.closeDrawers()
                        Unit
                    }
                }
                val onRenameSession = remember(activity) {
                    { handle: String, newName: String ->
                        val session = activity.termuxService?.getTerminalSessionForHandle(handle)
                        if (session != null) {
                            activity.termuxTerminalSessionClient?.setSessionName(session, newName)
                        }
                    }
                }
                val onCloseSession = remember(activity) {
                    { handle: String ->
                        val session = activity.termuxService?.getTerminalSessionForHandle(handle)
                        if (session != null) {
                            activity.termuxTerminalSessionClient?.removeFinishedSession(session)
                        }
                    }
                }
                val onNewSessionClick = remember(activity) {
                    {
                        activity.termuxTerminalSessionClient?.addNewSession(false, null)
                        activity.drawer?.closeDrawers()
                        Unit
                    }
                }
                val onNewSessionLongClick = remember(activity) {
                    {
                        activity.termuxTerminalSessionClient?.addNewSession(true, null)
                        activity.drawer?.closeDrawers()
                        Unit
                    }
                }
                val onToggleKeyboardClick = remember(activity) {
                    {
                        activity.termuxTerminalViewClient?.onToggleSoftKeyboardRequest()
                        activity.drawer?.closeDrawers()
                        Unit
                    }
                }
                val onSettingsClick = remember(activity) {
                    {
                        if (!activity.isFinishing && !activity.isDestroyed) {
                            activity.startActivity(Intent(activity, SettingsActivity::class.java))
                            activity.drawer?.closeDrawers()
                        }
                        Unit
                    }
                }
                val onApplySnapLayout = remember(activity) {
                    { handle: String, preset: SplitLayoutPreset, slotIndex: Int ->
                        activity.applySplitLayout(handle, preset, slotIndex)
                        activity.drawer?.closeDrawers()
                        Unit
                    }
                }
                val onOpenPaneSettings = remember(activity) {
                    {
                        if (!activity.isFinishing && !activity.isDestroyed) {
                            activity.startActivity(SettingsActivity.newIntentForSplitPane(activity))
                            activity.drawer?.closeDrawers()
                        }
                        Unit
                    }
                }

                TermuxSessionDrawer(
                    items = cur.items,
                    appVersion = BuildConfig.VERSION_NAME,
                    currentSplitPreset = cur.currentSplitPreset,
                    activeSplitSlotIndex = cur.activeSplitSlotIndex,
                    enabledSplitPresets = cur.enabledSplitPresets,
                    onSessionClick = onSessionClick,
                    onRenameSession = onRenameSession,
                    onCloseSession = onCloseSession,
                    onApplySnapLayout = onApplySnapLayout,
                    onOpenPaneSettings = onOpenPaneSettings,
                    onNewSessionClick = onNewSessionClick,
                    onNewSessionLongClick = onNewSessionLongClick,
                    onToggleKeyboardClick = onToggleKeyboardClick,
                    onSettingsClick = onSettingsClick
                )
            }
        }
    }

    companion object {
        private const val DRAWER_REFRESH_THROTTLE_MS = 120L

        @JvmStatic
        fun toDrawerItem(
            displayIndex: Int,
            ts: TerminalSession,
            currentSession: TerminalSession?
        ): SessionDrawerItem = toDrawerItem(displayIndex, ts, currentSession, -1)

        @JvmStatic
        fun toDrawerItem(
            displayIndex: Int,
            ts: TerminalSession,
            currentSession: TerminalSession?,
            splitPaneSlot: Int
        ): SessionDrawerItem {
            val customName = ts.mSessionName?.trim().orEmpty()
            val title = customName.ifEmpty {
                ts.title?.takeIf { it.isNotBlank() } ?: "Session $displayIndex"
            }
            val rawOsc7 = ts.emulator?.osc7Cwd?.trim().orEmpty()
            val homeDir = com.termux.shared.termux.TermuxConstants.TERMUX_HOME_DIR_PATH
            val shortCwd = if (rawOsc7.isEmpty()) {
                ""
            } else if (rawOsc7 == homeDir || rawOsc7 == "$homeDir/") {
                "~"
            } else if (rawOsc7.startsWith("$homeDir/")) {
                "~" + rawOsc7.substring(homeDir.length)
            } else {
                rawOsc7
            }
            return SessionDrawerItem(
                handle = ts.mHandle,
                index = displayIndex,
                title = title,
                customName = ts.mSessionName ?: "",
                isRunning = ts.isRunning,
                exitStatus = ts.exitStatus,
                isSelected = ts === currentSession,
                splitPaneNumber = if (splitPaneSlot >= 0) splitPaneSlot + 1 else -1,
                cwd = shortCwd
            )
        }

        @JvmStatic
        fun buildSessionDrawerItems(
            sessions: List<TermuxSession>,
            currentSession: TerminalSession?
        ): List<SessionDrawerItem> = buildSessionDrawerItems(sessions, currentSession) { -1 }

        private inline fun buildSessionDrawerItemsInline(
            sessions: List<TermuxSession>,
            currentSession: TerminalSession?,
            paneSlotLookup: (String) -> Int
        ): List<SessionDrawerItem> {
            val result = ArrayList<SessionDrawerItem>(sessions.size)
            var displayIndex = 1
            for (i in sessions.indices) {
                val ts = sessions[i].terminalSession ?: continue
                val paneSlot = paneSlotLookup(ts.mHandle)
                result.add(toDrawerItem(displayIndex, ts, currentSession, paneSlot))
                displayIndex++
            }
            return result
        }

        @JvmStatic
        fun buildSessionDrawerItems(
            sessions: List<TermuxSession>,
            currentSession: TerminalSession?,
            paneSlotLookup: (String) -> Int
        ): List<SessionDrawerItem> = buildSessionDrawerItemsInline(sessions, currentSession, paneSlotLookup)
    }
}
