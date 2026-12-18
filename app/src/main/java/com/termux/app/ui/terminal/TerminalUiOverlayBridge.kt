package com.termux.app.ui.terminal

import android.os.Handler
import android.os.Looper
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import com.termux.R
import com.termux.app.TermuxActivity
import com.termux.app.activities.SettingsActivity
import com.termux.app.terminal.split.SplitLayoutPreset
import com.termux.app.ui.drawer.SessionRenameDialog
import com.termux.app.ui.theme.TermuxTheme
import com.termux.shared.interact.ShareUtils
import com.termux.shared.ui.ExpressiveToastHost
import com.termux.shared.ui.TermuxToastBus
import com.termux.terminal.TerminalSession

/**
 * Coordinates Material 3 Expressive floating pills, bottom sheets, and dialogs
 * on top of TermuxActivity without coupling `:terminal-view` to Compose.
 */
class TerminalUiOverlayBridge(private val activity: TermuxActivity) {

    fun interface ReportIssueCallback {
        fun onConfirm(includeDebugInfo: Boolean)
    }

    sealed interface OverlayDialog {
        data class UrlSelection(val urls: List<String>) : OverlayDialog
        data class KillProcess(val session: TerminalSession, val pid: Int, val sessionTitle: String) : OverlayDialog
        data object CreateNamedSession : OverlayDialog
        data class RenameSession(val session: TerminalSession, val initialName: String) : OverlayDialog
        data class ReportIssue(val callback: ReportIssueCallback) : OverlayDialog
        data class MaxSessions(val maxSessions: Int) : OverlayDialog
        data class BootstrapProgress(val message: String) : OverlayDialog
        data class BootstrapError(
            val title: String,
            val message: String,
            val canRetry: Boolean,
            val onRetry: (() -> Unit)?,
            val onAbort: () -> Unit
        ) : OverlayDialog
        data class SplitLayoutPicker(
            val sessionHandle: String,
            val sessionIndex: Int,
            val sessionTitle: String,
            val currentPreset: SplitLayoutPreset,
            val activeSlotIndex: Int,
            val enabledPresets: List<SplitLayoutPreset>
        ) : OverlayDialog
        data class ClosePaneOptions(
            val slotIndex: Int,
            val sessionHandle: String,
            val sessionIndex: Int,
            val sessionTitle: String,
            val isRunning: Boolean
        ) : OverlayDialog
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var attachedComposeView: ComposeView? = null
    private var isToastHostRegistered = false
    private var toastListener: TermuxToastBus.ToastStateListener? = null
    private val hideOverlayRunnable = Runnable {
        if (!hasAnyActiveOverlay()) {
            attachedComposeView?.visibility = View.GONE
        }
    }

    private var selectionPillState by mutableStateOf(SelectionPillUiState())
    private var selectionAnchor by mutableStateOf(AnchorRect())
    private var linkPillState by mutableStateOf<LinkPillUiState?>(null)
    private var onLinkSelectTextAction: Runnable? = null

    private var showContextSheet by mutableStateOf(false)
    private var contextSheetState by mutableStateOf(
        TerminalContextSheetState(
            sessionTitle = "Termux",
            pid = 0,
            isRunning = false,
            hasSelectedText = false,
            selectedTextPreview = "",
            autoFillEnabled = false,
            keepScreenOn = false
        )
    )
    private var capturedSelectedTextForSheet by mutableStateOf<String?>(null)
    private var capturedSessionForSheet by mutableStateOf<TerminalSession?>(null)

    private var activeDialog by mutableStateOf<OverlayDialog?>(null)

    private var searchVisible by mutableStateOf(false)
    private var searchQuery by mutableStateOf("")
    private var searchCaseSensitive by mutableStateOf(false)
    private var searchRegex by mutableStateOf(false)
    private var searchMatches by mutableStateOf(IntArray(0))
    private var activeMatchIndex by mutableStateOf(-1)

    private var commandPaletteVisible by mutableStateOf(false)
    private var broadcastInputActive by mutableStateOf(false)
    private var broadcastPaneCount by mutableStateOf(0)
    private var snippets by mutableStateOf<List<TerminalSnippet>>(emptyList())

    private fun openUrlSafely(target: String) {
        if (target.startsWith("file://", ignoreCase = true)) {
            ShareUtils.copyTextToClipboard(activity, target, activity.getString(R.string.terminal_link_file_copied))
        } else {
            ShareUtils.openUrl(activity, target)
        }
    }

    private fun runOnMain(block: () -> Unit) {
        if (activity.isFinishing || activity.isDestroyed) return
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post {
                if (!activity.isFinishing && !activity.isDestroyed) {
                    block()
                }
            }
        }
    }

    private fun hasAnyActiveOverlay(): Boolean {
        return selectionPillState.visible
            || linkPillState != null
            || showContextSheet
            || searchVisible
            || commandPaletteVisible
            || broadcastInputActive
            || activeDialog != null
            || TermuxToastBus.currentToast.value != null
    }

    private fun syncOverlayVisibility(immediateHide: Boolean = false) {
        val view = attachedComposeView ?: return
        mainHandler.removeCallbacks(hideOverlayRunnable)
        if (hasAnyActiveOverlay()) {
            if (view.visibility != View.VISIBLE) {
                view.visibility = View.VISIBLE
            }
        } else if (immediateHide) {
            if (view.visibility != View.GONE) {
                view.visibility = View.GONE
            }
        } else if (view.visibility == View.VISIBLE) {
            mainHandler.postDelayed(hideOverlayRunnable, 250L)
        }
    }

    private fun setDialog(next: OverlayDialog?) {
        activeDialog = next
        syncOverlayVisibility()
    }

    fun attach(composeView: ComposeView) {
        if (attachedComposeView === composeView) return
        attachedComposeView = composeView
        if (!isToastHostRegistered) {
            TermuxToastBus.registerHost()
            isToastHostRegistered = true
        }
        if (toastListener == null) {
            val listener = TermuxToastBus.ToastStateListener {
                runOnMain { syncOverlayVisibility() }
            }
            toastListener = listener
            TermuxToastBus.addListener(listener)
        }
        composeView.setViewCompositionStrategy(
            ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed
        )
        composeView.setContent {
            TermuxTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    SelectionPillHost()
                    LinkPillHost()
                    BroadcastBannerHost()
                    SearchBarHost()
                    ContextSheetHost()
                    CommandPaletteHost()
                    ExpressiveToastHost()
                }
                DialogHost()
            }
        }
        syncOverlayVisibility(immediateHide = true)
    }

    @Composable
    private fun SelectionPillHost() {
        val anchorProvider = remember { { selectionAnchor } }
        val onCopy = remember(activity) { { activity.selectingTerminalView?.selectionCopy(); Unit } }
        val onCopyJoined = remember(activity) { { activity.selectingTerminalView?.selectionCopyJoined(); Unit } }
        val onPaste = remember(activity) { { activity.selectingTerminalView?.takeIf { it.isInputEnabled }?.selectionPaste(); Unit } }
        val onSelectLine = remember(activity) { { activity.selectingTerminalView?.selectionSelectLine(); Unit } }
        val onToggleBlock = remember(activity) { { activity.selectingTerminalView?.selectionToggleBlock(); Unit } }
        val onMore = remember(activity) { { activity.selectingTerminalView?.selectionMore(); Unit } }
        TextSelectionFloatingPill(
            state = selectionPillState,
            onCopy = onCopy,
            onCopyJoined = onCopyJoined,
            onPaste = onPaste,
            onSelectLine = onSelectLine,
            onToggleBlock = onToggleBlock,
            onMore = onMore,
            anchorProvider = anchorProvider
        )
    }

    @Composable
    private fun LinkPillHost() {
        LinkTargetFloatingPill(
            state = linkPillState,
            onOpenUrl = { target ->
                dismissLinkTargetPill()
                openUrlSafely(target)
            },
            onCopyTarget = { target ->
                dismissLinkTargetPill()
                ShareUtils.copyTextToClipboard(
                    activity,
                    target,
                    activity.getString(R.string.msg_select_url_copied_to_clipboard)
                )
            },
            onInsertPath = { target ->
                dismissLinkTargetPill()
                val session = activity.currentSession
                if (session != null && session.isRunning && session.emulator != null) {
                    session.emulator.paste(target)
                }
            },
            onSelectText = {
                val action = onLinkSelectTextAction
                dismissLinkTargetPill()
                action?.run()
            },
            onShareTarget = { target, isUrl ->
                dismissLinkTargetPill()
                ShareUtils.shareText(
                    activity,
                    activity.getString(if (isUrl) R.string.terminal_share_link_label else R.string.terminal_share_path_label),
                    target,
                    activity.getString(if (isUrl) R.string.terminal_share_link_title else R.string.terminal_share_path_title)
                )
            },
            onDismiss = { dismissLinkTargetPill() }
        )
    }

    @Composable
    private fun ContextSheetHost() {
        val sheetSession = capturedSessionForSheet ?: activity.currentSession
        TerminalContextBottomSheet(
            visible = showContextSheet,
            state = contextSheetState,
            onDismiss = { closeContextSheet() },
            onSelectUrl = {
                closeContextSheet()
                activity.termuxTerminalViewClient?.showUrlSelection()
            },
            onShareTranscript = {
                closeContextSheet()
                activity.termuxTerminalViewClient?.shareSessionTranscript()
            },
            onShareSelectedText = {
                val selectedText = capturedSelectedTextForSheet
                closeContextSheet()
                if (!selectedText.isNullOrEmpty()) {
                    ShareUtils.shareText(
                        activity,
                        activity.getString(R.string.title_share_selected_text),
                        selectedText,
                        activity.getString(R.string.title_share_selected_text_with)
                    )
                }
            },
            onAutofillUsername = {
                closeContextSheet()
                activity.terminalView?.requestAutoFillUsername()
            },
            onAutofillPassword = {
                closeContextSheet()
                activity.terminalView?.requestAutoFillPassword()
            },
            onToggleKeepScreenOn = { enabled ->
                activity.setKeepScreenOnEnabled(enabled)
                contextSheetState = contextSheetState.copy(keepScreenOn = enabled)
            },
            onResetTerminal = {
                closeContextSheet()
                activity.resetTerminalSession(sheetSession)
            },
            onKillProcess = {
                closeContextSheet()
                if (sheetSession != null) {
                    showKillProcessDialog(sheetSession)
                }
            },
            onFindInTerminal = {
                closeContextSheet()
                showSearchBar()
            },
            onCopyLastOutput = {
                val targetSession = sheetSession ?: activity.currentSession
                closeContextSheet()
                val output = targetSession?.emulator?.lastCommandOutput
                if (!output.isNullOrEmpty()) {
                    ShareUtils.copyTextToClipboard(
                        activity,
                        output,
                        activity.getString(R.string.msg_last_output_copied)
                    )
                } else {
                    TermuxToastBus.show(
                        activity.getString(R.string.msg_no_last_output),
                        false,
                        com.termux.shared.ui.ToastTone.INFO
                    )
                }
            },
            onOpenCommandPalette = {
                closeContextSheet()
                showCommandPalette()
            },
            onOpenSettings = {
                closeContextSheet()
                if (!activity.isFinishing && !activity.isDestroyed) {
                    activity.startActivity(android.content.Intent(activity, SettingsActivity::class.java))
                }
            }
        )
    }

    @Composable
    private fun BroadcastBannerHost() {
        BroadcastInputBanner(
            visible = broadcastInputActive,
            paneCount = broadcastPaneCount,
            onDisable = { activity.setBroadcastInputEnabled(false) }
        )
    }

    @Composable
    private fun CommandPaletteHost() {
        val items = if (commandPaletteVisible) buildPaletteItems() else emptyList()
        TerminalCommandPalette(
            visible = commandPaletteVisible,
            items = items,
            onDismiss = { dismissCommandPalette() },
            onAddSnippet = { title, command, openInNewSession ->
                val file = TerminalSnippetsRepository.defaultFile(activity)
                snippets = TerminalSnippetsRepository.add(file, title, command, openInNewSession)
            }
        )
    }

    internal fun buildPaletteItems(): List<PaletteItem> {
        val out = ArrayList<PaletteItem>()
        val currentSession = activity.currentSession
        val currentHandle = currentSession?.mHandle

        out.add(PaletteItem(
            id = "act-find",
            title = activity.getString(R.string.terminal_context_find),
            subtitle = "Ctrl+Alt+F",
            category = PaletteCategory.ACTION,
            badge = null,
            onExecute = { showSearchBar() }
        ))
        out.add(PaletteItem(
            id = "act-copy-last-output",
            title = activity.getString(R.string.action_copy_last_output),
            subtitle = "",
            category = PaletteCategory.ACTION,
            badge = null,
            onExecute = {
                val output = currentSession?.emulator?.lastCommandOutput
                if (!output.isNullOrEmpty()) {
                    ShareUtils.copyTextToClipboard(
                        activity,
                        output,
                        activity.getString(R.string.msg_last_output_copied)
                    )
                } else {
                    TermuxToastBus.show(
                        activity.getString(R.string.msg_no_last_output),
                        false,
                        com.termux.shared.ui.ToastTone.INFO
                    )
                }
            }
        ))
        if (activity.isSplitModeActive) {
            out.add(PaletteItem(
                id = "act-broadcast",
                title = activity.getString(R.string.action_broadcast_input),
                subtitle = "Ctrl+Alt+B",
                category = PaletteCategory.ACTION,
                badge = if (activity.isBroadcastInputEnabled) "ON" else null,
                onExecute = { activity.toggleBroadcastInput() }
            ))
            out.add(PaletteItem(
                id = "act-split-close-pane",
                title = activity.getString(R.string.split_action_close_pane),
                subtitle = "Ctrl+Alt+W",
                category = PaletteCategory.ACTION,
                badge = null,
                onExecute = { activity.requestCloseSplitPane(activity.activeSplitSlotIndex) }
            ))
            out.add(PaletteItem(
                id = "act-split-exit",
                title = "Exit Split Mode",
                subtitle = "",
                category = PaletteCategory.ACTION,
                badge = null,
                onExecute = { activity.exitSplitMode() }
            ))
        } else if (currentHandle != null) {
            out.add(PaletteItem(
                id = "act-split-2v",
                title = "Split Top / Bottom",
                subtitle = "Ctrl+Alt+S",
                category = PaletteCategory.ACTION,
                badge = null,
                onExecute = { activity.applySplitLayout(currentHandle, SplitLayoutPreset.SPLIT_2_VERTICAL, 0) }
            ))
            out.add(PaletteItem(
                id = "act-split-2h",
                title = "Split Left / Right",
                subtitle = "Ctrl+Alt+H",
                category = PaletteCategory.ACTION,
                badge = null,
                onExecute = { activity.applySplitLayout(currentHandle, SplitLayoutPreset.SPLIT_2_HORIZONTAL, 0) }
            ))
            out.add(PaletteItem(
                id = "act-split-4",
                title = "Split 4-Pane Grid",
                subtitle = "",
                category = PaletteCategory.ACTION,
                badge = null,
                onExecute = { activity.applySplitLayout(currentHandle, SplitLayoutPreset.SPLIT_4_GRID, 0) }
            ))
        }
        out.add(PaletteItem(
            id = "act-new-session",
            title = "New Session",
            subtitle = "Ctrl+Alt+C",
            category = PaletteCategory.ACTION,
            badge = null,
            onExecute = { activity.termuxTerminalSessionClient?.addNewSession(false, null) }
        ))
        out.add(PaletteItem(
            id = "act-select-url",
            title = activity.getString(R.string.terminal_context_select_url),
            subtitle = "Ctrl+Alt+U",
            category = PaletteCategory.ACTION,
            badge = null,
            onExecute = { activity.termuxTerminalViewClient?.showUrlSelection() }
        ))
        out.add(PaletteItem(
            id = "act-reset",
            title = activity.getString(R.string.terminal_context_reset),
            subtitle = "",
            category = PaletteCategory.ACTION,
            badge = null,
            onExecute = { activity.resetTerminalSession(currentSession) }
        ))
        out.add(PaletteItem(
            id = "act-background",
            title = activity.getString(R.string.settings_background_title),
            subtitle = "",
            category = PaletteCategory.ACTION,
            badge = null,
            onExecute = {
                activity.startActivity(
                    com.termux.app.activities.TermuxStylingActivity.newIntent(
                        activity,
                        com.termux.app.styling.StylingTab.BACKGROUND
                    )
                )
            }
        ))
        out.add(PaletteItem(
            id = "act-settings",
            title = activity.getString(R.string.action_open_settings),
            subtitle = "",
            category = PaletteCategory.ACTION,
            badge = null,
            onExecute = { activity.startActivity(android.content.Intent(activity, SettingsActivity::class.java)) }
        ))

        val service = activity.termuxService
        if (service != null) {
            for (tsWrapper in service.termuxSessions) {
                val ts = tsWrapper.terminalSession ?: continue
                val title = ts.title?.takeIf { it.isNotBlank() }
                    ?: ts.mSessionName?.takeIf { it.isNotBlank() }
                    ?: "Session"
                val cwd = ts.cwd ?: ""
                out.add(PaletteItem(
                    id = "sess-${ts.mHandle}",
                    title = title,
                    subtitle = cwd,
                    category = PaletteCategory.SESSION,
                    badge = if (ts === currentSession) "Active" else null,
                    onExecute = { activity.termuxTerminalSessionClient?.setCurrentSession(ts) }
                ))
            }
        }

        for (snip in snippets) {
            out.add(PaletteItem(
                id = "snip-${snip.id}",
                title = snip.title,
                subtitle = snip.command,
                category = PaletteCategory.SNIPPET,
                badge = if (snip.openInNewSession) "New" else null,
                canDelete = true,
                onExecute = { executeSnippet(snip) },
                onDelete = {
                    val file = TerminalSnippetsRepository.defaultFile(activity)
                    snippets = TerminalSnippetsRepository.delete(file, snip.id)
                }
            ))
        }
        return out
    }

    private fun executeSnippet(snippet: TerminalSnippet) {
        if (snippet.openInNewSession) {
            activity.termuxTerminalSessionClient?.addNewSession(false, snippet.title)
            val created = activity.currentSession
            if (created != null && created.isRunning) {
                created.write(snippet.command + "\r")
            }
        } else {
            val active = activity.currentSession
            if (active != null && active.isRunning) {
                active.write(snippet.command + "\r")
            }
        }
    }

    @Composable
    private fun SearchBarHost() {
        val matchCount = searchMatches.size / 3
        TerminalSearchBar(
            visible = searchVisible,
            query = searchQuery,
            matchCount = matchCount,
            activeMatchIndex = activeMatchIndex,
            caseSensitive = searchCaseSensitive,
            useRegex = searchRegex,
            onQueryChange = { q ->
                searchQuery = q
                executeSearch()
            },
            onToggleCaseSensitive = {
                searchCaseSensitive = !searchCaseSensitive
                executeSearch()
            },
            onToggleRegex = {
                searchRegex = !searchRegex
                executeSearch()
            },
            onPrevMatch = { stepSearchMatch(-1) },
            onNextMatch = { stepSearchMatch(1) },
            onDismiss = { dismissSearchBar() }
        )
    }

    @Composable
    private fun DialogHost() {
        when (val dialog = activeDialog) {
            is OverlayDialog.UrlSelection -> {
                UrlSelectionDialog(
                    urls = dialog.urls,
                    onCopyUrl = { url ->
                        if (activeDialog === dialog) setDialog(null)
                        ShareUtils.copyTextToClipboard(
                            activity,
                            url,
                            activity.getString(R.string.msg_select_url_copied_to_clipboard)
                        )
                    },
                    onOpenUrl = { url ->
                        if (activeDialog === dialog) setDialog(null)
                        openUrlSafely(url)
                    },
                    onShareUrl = { url ->
                        if (activeDialog === dialog) setDialog(null)
                        ShareUtils.shareText(
                            activity,
                            activity.getString(R.string.terminal_share_link_label),
                            url,
                            activity.getString(R.string.terminal_share_link_title)
                        )
                    },
                    onDismiss = { if (activeDialog === dialog) setDialog(null) }
                )
            }
            is OverlayDialog.KillProcess -> {
                KillProcessConfirmDialog(
                    pid = dialog.pid,
                    sessionTitle = dialog.sessionTitle,
                    onConfirm = { dialog.session.finishIfRunning() },
                    onDismiss = { if (activeDialog === dialog) setDialog(null) }
                )
            }
            OverlayDialog.CreateNamedSession -> {
                CreateNamedSessionDialog(
                    onConfirmNormal = { name ->
                        activity.termuxTerminalSessionClient?.addNewSession(false, name)
                    },
                    onConfirmFailsafe = { name ->
                        activity.termuxTerminalSessionClient?.addNewSession(true, name)
                    },
                    onDismiss = { if (activeDialog === OverlayDialog.CreateNamedSession) setDialog(null) }
                )
            }
            is OverlayDialog.RenameSession -> {
                SessionRenameDialog(
                    sessionHandle = dialog.session.mHandle,
                    initialName = dialog.initialName,
                    onDismiss = { if (activeDialog === dialog) setDialog(null) },
                    onConfirm = { newName ->
                        activity.termuxTerminalSessionClient?.setSessionName(dialog.session, newName)
                    }
                )
            }
            is OverlayDialog.ReportIssue -> {
                ReportIssueConfirmDialog(
                    onIncludeDebugInfo = { includeDebug -> dialog.callback.onConfirm(includeDebug) },
                    onDismiss = { if (activeDialog === dialog) setDialog(null) }
                )
            }
            is OverlayDialog.MaxSessions -> {
                MaxSessionsReachedDialog(
                    maxSessions = dialog.maxSessions,
                    onDismiss = { if (activeDialog === dialog) setDialog(null) }
                )
            }
            is OverlayDialog.BootstrapProgress -> {
                BootstrapProgressDialog(message = dialog.message)
            }
            is OverlayDialog.BootstrapError -> {
                BootstrapErrorDialog(
                    title = dialog.title,
                    message = dialog.message,
                    canRetry = dialog.canRetry,
                    onRetry = dialog.onRetry?.let { retry ->
                        {
                            if (activeDialog === dialog) setDialog(null)
                            retry()
                        }
                    },
                    onDismissOrAbort = {
                        if (activeDialog === dialog) setDialog(null)
                        dialog.onAbort()
                    }
                )
            }
            is OverlayDialog.SplitLayoutPicker -> {
                SplitLayoutPickerDialog(
                    sessionIndex = dialog.sessionIndex,
                    sessionTitle = dialog.sessionTitle,
                    currentPreset = dialog.currentPreset,
                    activeSlotIndex = dialog.activeSlotIndex,
                    isTargetSessionActiveInSplit = true,
                    onSelectZone = { preset, slotIndex ->
                        activity.applySplitLayout(dialog.sessionHandle, preset, slotIndex)
                    },
                    enabledPresets = dialog.enabledPresets,
                    onCloseActivePane = if (dialog.currentPreset != SplitLayoutPreset.SINGLE) {
                        { activity.requestCloseSplitPane(dialog.activeSlotIndex) }
                    } else null,
                    onCyclePane = if (dialog.currentPreset != SplitLayoutPreset.SINGLE) {
                        { activity.cycleSplitPane(true) }
                    } else null,
                    onExitSplit = if (dialog.currentPreset != SplitLayoutPreset.SINGLE) {
                        { activity.exitSplitMode() }
                    } else null,
                    onOpenPaneSettings = {
                        if (!activity.isFinishing && !activity.isDestroyed) {
                            activity.startActivity(SettingsActivity.newIntentForSplitPane(activity))
                        }
                    },
                    onDismiss = { if (activeDialog === dialog) setDialog(null) }
                )
            }
            is OverlayDialog.ClosePaneOptions -> {
                ClosePaneOptionsDialog(
                    sessionIndex = dialog.sessionIndex,
                    sessionTitle = dialog.sessionTitle,
                    isRunning = dialog.isRunning,
                    onClosePaneOnly = { activity.closeSplitPaneByHandle(dialog.sessionHandle, dialog.slotIndex) },
                    onCloseAndKillSession = { activity.closeSplitPaneAndKillSession(dialog.sessionHandle, dialog.slotIndex) },
                    onDismiss = { if (activeDialog === dialog) setDialog(null) }
                )
            }
            null -> Unit
        }
    }

    fun showSelectionPill(
        leftPx: Int,
        topPx: Int,
        rightPx: Int,
        bottomPx: Int,
        isMultiLine: Boolean,
        isBlockMode: Boolean
    ) {
        runOnMain {
            dismissLinkTargetPillInternal()
            val nextAnchor = AnchorRect(leftPx, topPx, rightPx, bottomPx)
            if (selectionAnchor != nextAnchor) {
                selectionAnchor = nextAnchor
            }
            val cur = selectionPillState
            if (!cur.visible || cur.hiddenForDrag || cur.isMultiLine != isMultiLine || cur.isBlockMode != isBlockMode) {
                selectionPillState = SelectionPillUiState(
                    visible = true,
                    hiddenForDrag = false,
                    isMultiLine = isMultiLine,
                    isBlockMode = isBlockMode
                )
            }
            syncOverlayVisibility()
        }
    }

    fun updateSelectionPill(
        leftPx: Int,
        topPx: Int,
        rightPx: Int,
        bottomPx: Int,
        isMultiLine: Boolean,
        isBlockMode: Boolean,
        hidden: Boolean
    ) {
        runOnMain {
            if (!selectionPillState.visible) return@runOnMain
            if (hidden && selectionPillState.hiddenForDrag) return@runOnMain
            val nextAnchor = AnchorRect(leftPx, topPx, rightPx, bottomPx)
            if (selectionAnchor != nextAnchor) {
                selectionAnchor = nextAnchor
            }
            val cur = selectionPillState
            if (cur.hiddenForDrag != hidden || cur.isMultiLine != isMultiLine || cur.isBlockMode != isBlockMode) {
                selectionPillState = cur.copy(
                    hiddenForDrag = hidden,
                    isMultiLine = isMultiLine,
                    isBlockMode = isBlockMode
                )
            }
        }
    }

    fun hideSelectionPill() {
        runOnMain {
            if (selectionPillState.visible) {
                selectionPillState = selectionPillState.copy(visible = false, hiddenForDrag = false)
                syncOverlayVisibility()
            }
        }
    }

    fun showLinkTargetPill(
        target: String,
        isUrl: Boolean,
        includeSelectText: Boolean,
        anchorX: Int,
        anchorY: Int,
        onSelectText: Runnable?
    ) {
        runOnMain {
            onLinkSelectTextAction = onSelectText
            linkPillState = LinkPillUiState(
                target = target,
                isUrl = isUrl,
                includeSelectText = includeSelectText,
                anchorX = anchorX,
                anchorY = anchorY
            )
            syncOverlayVisibility()
        }
    }

    fun hasLinkTargetPill(): Boolean = linkPillState != null

    fun dismissLinkTargetPill() {
        runOnMain {
            dismissLinkTargetPillInternal()
            syncOverlayVisibility()
        }
    }

    private fun dismissLinkTargetPillInternal() {
        linkPillState = null
        onLinkSelectTextAction = null
        for (tv in activity.allVisibleTerminalViews) {
            tv.clearLinkClickHighlight()
        }
    }

    fun showContextSheet() {
        runOnMain {
            val session = activity.currentSession ?: return@runOnMain
            val terminalView = activity.terminalView ?: return@runOnMain
            dismissLinkTargetPillInternal()
            capturedSessionForSheet = session
            val storedSelected = terminalView.storedSelectedText
            capturedSelectedTextForSheet = storedSelected
            val preview = storedSelected
                ?.trim()
                ?.replace('\n', ' ')
                ?.take(72)
                .orEmpty()
            val title = session.mSessionName?.takeIf { it.isNotBlank() }
                ?: session.title?.takeIf { it.isNotBlank() }
                ?: activity.getString(R.string.session_fallback_title)
            val keepOn = activity.preferences?.shouldKeepScreenOn() ?: terminalView.keepScreenOn
            contextSheetState = TerminalContextSheetState(
                sessionTitle = title,
                pid = session.pid,
                isRunning = session.isRunning,
                hasSelectedText = !storedSelected.isNullOrEmpty(),
                selectedTextPreview = preview,
                autoFillEnabled = terminalView.isAutoFillEnabled,
                keepScreenOn = keepOn
            )
            showContextSheet = true
            syncOverlayVisibility()
        }
    }

    fun hasContextSheet(): Boolean = showContextSheet

    fun dismissContextSheet() {
        runOnMain {
            if (showContextSheet) {
                closeContextSheet()
            }
        }
    }

    private fun closeContextSheet() {
        showContextSheet = false
        capturedSelectedTextForSheet = null
        capturedSessionForSheet = null
        activity.terminalView?.onContextMenuClosed(null)
        syncOverlayVisibility()
    }

    fun showUrlSelectionDialog(urls: List<String>) {
        runOnMain {
            setDialog(OverlayDialog.UrlSelection(urls))
        }
    }

    fun showKillProcessDialog(session: TerminalSession?) {
        if (session == null) return
        runOnMain {
            val title = session.mSessionName?.takeIf { it.isNotBlank() }
                ?: session.title?.takeIf { it.isNotBlank() }
                ?: activity.getString(R.string.session_fallback_title)
            setDialog(OverlayDialog.KillProcess(session, session.pid, title))
        }
    }

    fun showCreateNamedSessionDialog() {
        runOnMain {
            setDialog(OverlayDialog.CreateNamedSession)
        }
    }

    fun showRenameSessionDialog(session: TerminalSession?) {
        if (session == null) return
        runOnMain {
            setDialog(OverlayDialog.RenameSession(session, session.mSessionName ?: ""))
        }
    }

    fun showReportIssueDialog(callback: ReportIssueCallback) {
        runOnMain {
            setDialog(OverlayDialog.ReportIssue(callback))
        }
    }

    fun showMaxSessionsDialog(maxSessions: Int) {
        runOnMain {
            setDialog(OverlayDialog.MaxSessions(maxSessions))
        }
    }

    fun showBootstrapProgress(message: String) {
        runOnMain {
            setDialog(OverlayDialog.BootstrapProgress(message))
        }
    }

    fun dismissBootstrapProgress() {
        runOnMain {
            if (activeDialog is OverlayDialog.BootstrapProgress) {
                setDialog(null)
            }
        }
    }

    fun showBootstrapError(
        title: String,
        message: String,
        canRetry: Boolean,
        onRetry: Runnable?,
        onAbort: Runnable
    ) {
        runOnMain {
            setDialog(OverlayDialog.BootstrapError(
                title = title,
                message = message,
                canRetry = canRetry,
                onRetry = onRetry?.let { r -> { r.run() } },
                onAbort = { onAbort.run() }
            ))
        }
    }

    fun showSplitLayoutPicker(
        sessionHandle: String,
        sessionIndex: Int,
        sessionTitle: String,
        currentPreset: SplitLayoutPreset,
        activeSlotIndex: Int,
        enabledPresets: List<SplitLayoutPreset> = SplitLayoutPreset.DEFAULT_ENABLED_PRESETS
    ) {
        runOnMain {
            setDialog(OverlayDialog.SplitLayoutPicker(
                sessionHandle = sessionHandle,
                sessionIndex = sessionIndex,
                sessionTitle = sessionTitle,
                currentPreset = currentPreset,
                activeSlotIndex = activeSlotIndex,
                enabledPresets = enabledPresets
            ))
        }
    }

    fun showClosePaneOptions(
        slotIndex: Int,
        sessionHandle: String,
        sessionIndex: Int,
        sessionTitle: String,
        isRunning: Boolean
    ) {
        runOnMain {
            setDialog(OverlayDialog.ClosePaneOptions(
                slotIndex = slotIndex,
                sessionHandle = sessionHandle,
                sessionIndex = sessionIndex,
                sessionTitle = sessionTitle,
                isRunning = isRunning
            ))
        }
    }

    fun showCommandPalette() {
        runOnMain {
            dismissLinkTargetPillInternal()
            if (showContextSheet) showContextSheet = false
            snippets = TerminalSnippetsRepository.load(TerminalSnippetsRepository.defaultFile(activity))
            commandPaletteVisible = true
            syncOverlayVisibility()
        }
    }

    fun dismissCommandPalette() {
        runOnMain {
            if (!commandPaletteVisible) return@runOnMain
            commandPaletteVisible = false
            syncOverlayVisibility()
            activity.terminalView?.requestFocus()
        }
    }

    fun setBroadcastInputActive(active: Boolean, paneCount: Int) {
        runOnMain {
            broadcastInputActive = active
            broadcastPaneCount = paneCount
            syncOverlayVisibility()
        }
    }

    fun showSearchBar() {
        runOnMain {
            dismissLinkTargetPillInternal()
            searchVisible = true
            if (searchQuery.isNotEmpty()) {
                executeSearch()
            }
            syncOverlayVisibility()
        }
    }

    fun dismissSearchBar() {
        runOnMain {
            if (!searchVisible && searchMatches.isEmpty()) return@runOnMain
            searchVisible = false
            searchMatches = IntArray(0)
            activeMatchIndex = -1
            activity.terminalView?.apply {
                setSearchMatches(null, -1)
                requestFocus()
            }
            syncOverlayVisibility()
        }
    }

    private fun executeSearch() {
        val tv = activity.terminalView ?: return
        val emulator = tv.mEmulator ?: return
        if (searchQuery.isEmpty()) {
            searchMatches = IntArray(0)
            activeMatchIndex = -1
            tv.setSearchMatches(null, -1)
            return
        }
        val matches = emulator.searchTranscript(searchQuery, searchCaseSensitive, searchRegex, 2000)
        searchMatches = matches
        val count = matches.size / 3
        activeMatchIndex = if (count > 0) count - 1 else -1
        tv.setSearchMatches(matches, activeMatchIndex)
        if (activeMatchIndex >= 0) {
            tv.scrollToRow(matches[activeMatchIndex * 3])
        }
    }

    private fun stepSearchMatch(delta: Int) {
        val count = searchMatches.size / 3
        if (count <= 0) return
        val next = ((activeMatchIndex + delta) % count + count) % count
        activeMatchIndex = next
        val tv = activity.terminalView ?: return
        tv.setSearchMatches(searchMatches, next)
        tv.scrollToRow(searchMatches[next * 3])
    }

    fun dismissTransientPopups() {
        runOnMain {
            selectionPillState = selectionPillState.copy(visible = false, hiddenForDrag = false)
            dismissLinkTargetPillInternal()
            if (showContextSheet) {
                closeContextSheet()
            }
            if (commandPaletteVisible) {
                dismissCommandPalette()
            }
            if (searchVisible) {
                dismissSearchBar()
            }
            val currentDialog = activeDialog
            if (currentDialog !is OverlayDialog.BootstrapProgress && currentDialog !is OverlayDialog.BootstrapError) {
                setDialog(null)
            }
        }
    }

    fun detach() {
        mainHandler.removeCallbacksAndMessages(null)
        toastListener?.let {
            TermuxToastBus.removeListener(it)
            toastListener = null
        }
        if (isToastHostRegistered) {
            TermuxToastBus.unregisterHost()
            isToastHostRegistered = false
        }
        val clearState = {
            dismissLinkTargetPillInternal()
            selectionPillState = SelectionPillUiState()
            showContextSheet = false
            commandPaletteVisible = false
            broadcastInputActive = false
            broadcastPaneCount = 0
            searchVisible = false
            searchMatches = IntArray(0)
            activeMatchIndex = -1
            capturedSelectedTextForSheet = null
            capturedSessionForSheet = null
            activeDialog = null
            attachedComposeView?.visibility = View.GONE
            attachedComposeView = null
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            clearState()
        } else {
            mainHandler.post(clearState)
        }
    }
}
