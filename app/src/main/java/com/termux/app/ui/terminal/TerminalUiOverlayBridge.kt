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
                    SearchBarHost()
                    ContextSheetHost()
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
            }
        )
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
                        { activity.closeSplitPane(dialog.activeSlotIndex) }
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
