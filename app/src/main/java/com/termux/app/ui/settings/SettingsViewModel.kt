package com.termux.app.ui.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.termux.app.settings.TermuxPropertiesRepository
import com.termux.app.settings.TermuxRuntimePropertiesState
import com.termux.app.styling.BackgroundOrientation
import com.termux.app.styling.TermuxBackgroundRepository
import com.termux.app.styling.TermuxStylingManager
import com.termux.app.terminal.split.SplitLayoutPreset
import com.termux.shared.logger.Logger
import com.termux.shared.termux.settings.preferences.TermuxAppSharedPreferences
import com.termux.shared.termux.settings.preferences.TermuxPreferenceConstants.TERMUX_APP
import com.termux.shared.termux.settings.properties.TermuxPropertyConstants
import com.termux.shared.termux.theme.TermuxThemeUtils
import com.termux.shared.theme.NightMode
import com.termux.shared.ui.TermuxToastBus
import com.termux.shared.ui.ToastTone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

/**
 * Holds and mutates Termux Settings state cleanly outside [SettingsActivity].
 */
class SettingsViewModel(
    appContext: Context,
    private val sharedPrefs: TermuxAppSharedPreferences? = TermuxAppSharedPreferences.build(appContext, false),
    private val propertiesRepo: TermuxPropertiesRepository = TermuxPropertiesRepository(appContext)
) : ViewModel() {

    private val appContext: Context = appContext.applicationContext
    private val backgroundRepo: TermuxBackgroundRepository = TermuxBackgroundRepository(this.appContext, sharedPrefs = sharedPrefs)
    private val propertiesWriteSeq = AtomicLong(0L)

    private val _uiState = MutableStateFlow(loadSnapshot(loadPropertiesFromDisk = false))
    val uiState: StateFlow<TermuxSettingsUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val startSeq = propertiesWriteSeq.get()
            val loadedProps = withContext(Dispatchers.IO) {
                TermuxPropertiesRepository.flushPendingWrites()
                propertiesRepo.load()
            }
            if (propertiesWriteSeq.get() == startSeq) {
                _uiState.update { state ->
                    if (state.corePrefs.properties == loadedProps) state
                    else state.copy(corePrefs = state.corePrefs.copy(properties = loadedProps))
                }
                TermuxThemeUtils.setAppNightMode(loadedProps.nightMode)
            }
        }
    }

    fun reload() {
        val startSeq = propertiesWriteSeq.get()
        TermuxPropertiesRepository.flushPendingWrites()
        val snapshot = loadSnapshot(loadPropertiesFromDisk = true)
        if (propertiesWriteSeq.get() == startSeq) {
            _uiState.value = snapshot
            TermuxThemeUtils.setAppNightMode(snapshot.corePrefs.properties.nightMode)
        } else {
            _uiState.update { current ->
                snapshot.copy(
                    corePrefs = snapshot.corePrefs.copy(properties = current.corePrefs.properties)
                )
            }
        }
    }

    fun reloadAsync() {
        viewModelScope.launch {
            val startSeq = propertiesWriteSeq.get()
            val snapshot = withContext(Dispatchers.IO) {
                TermuxPropertiesRepository.flushPendingWrites()
                loadSnapshot(loadPropertiesFromDisk = true)
            }
            if (propertiesWriteSeq.get() == startSeq) {
                _uiState.value = snapshot
                TermuxThemeUtils.setAppNightMode(snapshot.corePrefs.properties.nightMode)
            } else {
                _uiState.update { current ->
                    snapshot.copy(
                        corePrefs = snapshot.corePrefs.copy(properties = current.corePrefs.properties)
                    )
                }
            }
        }
    }

    private fun loadSnapshot(loadPropertiesFromDisk: Boolean = true): TermuxSettingsUiState {
        val prefs = sharedPrefs
        val corePrefs = TermuxCorePreferencesState(
            softKeyboardEnabled = prefs?.isSoftKeyboardEnabled ?: true,
            softKeyboardOnlyIfNoHardware = prefs?.isSoftKeyboardEnabledOnlyIfNoHardware ?: false,
            terminalMarginAdjustment = prefs?.isTerminalMarginAdjustmentEnabled ?: true,
            keepScreenOn = prefs?.shouldKeepScreenOn() ?: false,
            logLevel = prefs?.logLevel ?: Logger.DEFAULT_LOG_LEVEL,
            terminalViewKeyLogging = prefs?.isTerminalViewKeyLoggingEnabled ?: false,
            pluginErrorNotifications = prefs?.arePluginErrorNotificationsEnabled(false) ?: true,
            crashReportNotifications = prefs?.areCrashReportNotificationsEnabled(false) ?: true,
            boldAsBright = prefs?.isTerminalBoldAsBrightEnabled ?: TERMUX_APP.DEFAULT_VALUE_TERMINAL_BOLD_AS_BRIGHT,
            fontLigatures = prefs?.isTerminalFontLigaturesEnabled ?: TERMUX_APP.DEFAULT_VALUE_TERMINAL_FONT_LIGATURES,
            lineSpacingPercent = prefs?.terminalLineSpacingPercent ?: TERMUX_APP.DEFAULT_VALUE_TERMINAL_LINE_SPACING,
            backgroundOpacityPercent = prefs?.terminalBackgroundOpacityPercent ?: TERMUX_APP.DEFAULT_VALUE_TERMINAL_BACKGROUND_OPACITY,
            hasPortraitBackground = backgroundRepo.hasBackgroundImage(BackgroundOrientation.PORTRAIT),
            hasLandscapeBackground = backgroundRepo.hasBackgroundImage(BackgroundOrientation.LANDSCAPE),
            properties = if (loadPropertiesFromDisk) {
                propertiesRepo.load()
            } else {
                TermuxRuntimePropertiesState(nightMode = NightMode.getAppNightMode().getName())
            }
        )
        val gesturePrefs = TermuxGesturePreferencesState(
            singleTapAction = prefs?.gestureSingleTapAction ?: TERMUX_APP.DEFAULT_VALUE_GESTURE_SINGLE_TAP_ACTION,
            doubleTapAction = prefs?.gestureDoubleTapAction ?: TERMUX_APP.DEFAULT_VALUE_GESTURE_DOUBLE_TAP_ACTION,
            tripleTapAction = prefs?.gestureTripleTapAction ?: TERMUX_APP.DEFAULT_VALUE_GESTURE_TRIPLE_TAP_ACTION,
            twoFingerTapAction = prefs?.gestureTwoFingerTapAction ?: TERMUX_APP.DEFAULT_VALUE_GESTURE_TWO_FINGER_TAP_ACTION,
            tapResponseMode = prefs?.gestureTapResponseMode ?: TERMUX_APP.DEFAULT_VALUE_GESTURE_TAP_RESPONSE_MODE,
            pinchZoomEnabled = prefs?.isGesturePinchZoomEnabled ?: TERMUX_APP.DEFAULT_VALUE_GESTURE_PINCH_ZOOM_ENABLED,
            twoFingerScrollEnabled = prefs?.isGestureTwoFingerScrollEnabled ?: TERMUX_APP.DEFAULT_VALUE_GESTURE_TWO_FINGER_SCROLL_ENABLED,
            hapticFeedbackEnabled = prefs?.isGestureHapticFeedbackEnabled ?: TERMUX_APP.DEFAULT_VALUE_GESTURE_HAPTIC_FEEDBACK_ENABLED,
            touchMouseEnabled = prefs?.isGestureTouchMouseEnabled ?: TERMUX_APP.DEFAULT_VALUE_GESTURE_TOUCH_MOUSE_ENABLED,
            mouseSingleTapAction = prefs?.gestureMouseSingleTapAction ?: TERMUX_APP.DEFAULT_VALUE_GESTURE_MOUSE_SINGLE_TAP_ACTION,
            mouseTwoFingerTapAction = prefs?.gestureMouseTwoFingerTapAction ?: TERMUX_APP.DEFAULT_VALUE_GESTURE_MOUSE_TWO_FINGER_TAP_ACTION,
            mouseTwoFingerAnchor = prefs?.gestureMouseTwoFingerAnchor ?: TERMUX_APP.DEFAULT_VALUE_GESTURE_MOUSE_TWO_FINGER_ANCHOR,
            tuiScrollMode = prefs?.gestureTuiScrollMode ?: TERMUX_APP.DEFAULT_VALUE_GESTURE_TUI_SCROLL_MODE,
            tuiTwoFingerScrollMode = prefs?.gestureTuiTwoFingerScrollMode ?: TERMUX_APP.DEFAULT_VALUE_GESTURE_TUI_TWO_FINGER_SCROLL_MODE,
            tuiScrollSpeed = prefs?.gestureTuiScrollSpeed ?: TERMUX_APP.DEFAULT_VALUE_GESTURE_TUI_SCROLL_SPEED,
            tuiScrollInvert = prefs?.isGestureTuiScrollInvert ?: TERMUX_APP.DEFAULT_VALUE_GESTURE_TUI_SCROLL_INVERT
        )
        val splitPanePrefs = TermuxSplitPanePreferencesState(
            enabledPresetIds = SplitLayoutPreset.parseEnabledPresets(prefs?.splitPaneEnabledPresetsCsv).map { it.id },
            toolbarVisibility = prefs?.splitPaneToolbarVisibility ?: TERMUX_APP.DEFAULT_VALUE_SPLIT_PANE_TOOLBAR_VISIBILITY,
            toolbarStyle = prefs?.splitPaneToolbarStyle ?: TERMUX_APP.DEFAULT_VALUE_SPLIT_PANE_TOOLBAR_STYLE,
            dragSwapEnabled = prefs?.isSplitPaneDragSwapEnabled ?: TERMUX_APP.DEFAULT_VALUE_SPLIT_PANE_DRAG_SWAP_ENABLED
        )
        return TermuxSettingsUiState(
            corePrefs = corePrefs,
            gesturePrefs = gesturePrefs,
            splitPanePrefs = splitPanePrefs
        )
    }

    private fun updateCore(transform: (TermuxCorePreferencesState) -> TermuxCorePreferencesState) {
        _uiState.update { state -> state.copy(corePrefs = transform(state.corePrefs)) }
    }

    private fun persistProperties(updates: Map<String, String?>) {
        val seq = propertiesWriteSeq.incrementAndGet()
        val future = propertiesRepo.updatePropertiesAsync(updates)
        viewModelScope.launch {
            val result = runCatching {
                runInterruptible(Dispatchers.IO) { future.get() }
            }.getOrElse { Result.failure(it) }
            if (result.isFailure) {
                val err = result.exceptionOrNull()
                if (err is kotlinx.coroutines.CancellationException) throw err
                Logger.logStackTraceWithMessage("SettingsViewModel", "Failed to save termux.properties", err)
                if (propertiesWriteSeq.get() == seq) {
                    val reloaded = withContext(Dispatchers.IO) { propertiesRepo.load() }
                    if (propertiesWriteSeq.get() == seq) {
                        updateCore { it.copy(properties = reloaded) }
                        TermuxThemeUtils.setAppNightMode(reloaded.nightMode)
                    }
                }
                TermuxToastBus.show(
                    err?.localizedMessage ?: "Failed to save properties",
                    false,
                    ToastTone.ERROR
                )
            }
        }
    }

    private fun updateRuntimeProp(
        key: String,
        value: String,
        transform: (TermuxRuntimePropertiesState) -> TermuxRuntimePropertiesState
    ) {
        updateCore { it.copy(properties = transform(it.properties)) }
        persistProperties(mapOf(key to value))
    }

    private fun updateGesture(transform: (TermuxGesturePreferencesState) -> TermuxGesturePreferencesState) {
        _uiState.update { state -> state.copy(gesturePrefs = transform(state.gesturePrefs)) }
    }

    private fun updateSplitPane(transform: (TermuxSplitPanePreferencesState) -> TermuxSplitPanePreferencesState) {
        _uiState.update { state -> state.copy(splitPanePrefs = transform(state.splitPanePrefs)) }
    }

    fun toggleSoftKeyboard(enabled: Boolean) {
        updateCore { it.copy(softKeyboardEnabled = enabled) }
        sharedPrefs?.setSoftKeyboardEnabled(enabled)
    }

    fun toggleSoftKeyboardOnlyIfNoHardware(enabled: Boolean) {
        updateCore { it.copy(softKeyboardOnlyIfNoHardware = enabled) }
        sharedPrefs?.setSoftKeyboardEnabledOnlyIfNoHardware(enabled)
    }

    fun toggleTerminalMarginAdjustment(enabled: Boolean) {
        updateCore { it.copy(terminalMarginAdjustment = enabled) }
        sharedPrefs?.setTerminalMarginAdjustment(enabled)
    }

    fun toggleKeepScreenOn(enabled: Boolean) {
        updateCore { it.copy(keepScreenOn = enabled) }
        sharedPrefs?.setKeepScreenOn(enabled)
    }

    fun selectLogLevel(level: Int) {
        updateCore { it.copy(logLevel = level) }
        sharedPrefs?.setLogLevel(appContext, level)
    }

    fun toggleTerminalViewKeyLogging(enabled: Boolean) {
        updateCore { it.copy(terminalViewKeyLogging = enabled) }
        sharedPrefs?.setTerminalViewKeyLoggingEnabled(enabled)
    }

    fun togglePluginErrorNotifications(enabled: Boolean) {
        updateCore { it.copy(pluginErrorNotifications = enabled) }
        sharedPrefs?.setPluginErrorNotificationsEnabled(enabled)
    }

    fun toggleCrashReportNotifications(enabled: Boolean) {
        updateCore { it.copy(crashReportNotifications = enabled) }
        sharedPrefs?.setCrashReportNotificationsEnabled(enabled)
    }

    fun selectCursorStyle(style: String) =
        updateRuntimeProp(TermuxPropertyConstants.KEY_TERMINAL_CURSOR_STYLE, style) {
            it.copy(cursorStyle = style)
        }

    fun selectCursorBlinkRate(rate: Int) =
        updateRuntimeProp(TermuxPropertyConstants.KEY_TERMINAL_CURSOR_BLINK_RATE, rate.toString()) {
            it.copy(cursorBlinkRate = rate)
        }

    fun selectNightMode(mode: String) {
        updateCore { it.copy(properties = it.properties.copy(nightMode = mode)) }
        TermuxThemeUtils.setAppNightMode(mode)
        persistProperties(mapOf(TermuxPropertyConstants.KEY_NIGHT_MODE to mode))
    }

    fun toggleFullscreen(enabled: Boolean) =
        updateRuntimeProp(TermuxPropertyConstants.KEY_USE_FULLSCREEN, enabled.toString()) {
            it.copy(fullscreen = enabled)
        }

    fun selectBellBehaviour(bell: String) =
        updateRuntimeProp(TermuxPropertyConstants.KEY_BELL_BEHAVIOUR, bell) {
            it.copy(bellBehaviour = bell)
        }

    fun selectTranscriptRows(rows: Int) =
        updateRuntimeProp(TermuxPropertyConstants.KEY_TERMINAL_TRANSCRIPT_ROWS, rows.toString()) {
            it.copy(transcriptRows = rows)
        }

    fun toggleOnClickUrlOpen(enabled: Boolean) =
        updateRuntimeProp(TermuxPropertyConstants.KEY_TERMINAL_ONCLICK_URL_OPEN, enabled.toString()) {
            it.copy(onClickUrlOpen = enabled)
        }

    fun toggleHideSoftKeyboardOnStartup(enabled: Boolean) =
        updateRuntimeProp(TermuxPropertyConstants.KEY_HIDE_SOFT_KEYBOARD_ON_STARTUP, enabled.toString()) {
            it.copy(hideSoftKeyboardOnStartup = enabled)
        }

    fun toggleEnforceCharBasedInput(enabled: Boolean) =
        updateRuntimeProp(TermuxPropertyConstants.KEY_ENFORCE_CHAR_BASED_INPUT, enabled.toString()) {
            it.copy(enforceCharBasedInput = enabled)
        }

    fun selectSoftKeyboardToggleBehaviour(mode: String) =
        updateRuntimeProp(TermuxPropertyConstants.KEY_SOFT_KEYBOARD_TOGGLE_BEHAVIOUR, mode) {
            it.copy(softKeyboardToggleBehaviour = mode)
        }

    fun selectBackKeyBehaviour(mode: String) =
        updateRuntimeProp(TermuxPropertyConstants.KEY_BACK_KEY_BEHAVIOUR, mode) {
            it.copy(backKeyBehaviour = mode)
        }

    fun selectVolumeKeysBehaviour(mode: String) =
        updateRuntimeProp(TermuxPropertyConstants.KEY_VOLUME_KEYS_BEHAVIOUR, mode) {
            it.copy(volumeKeysBehaviour = mode)
        }

    fun toggleDisableHardwareKeyboardShortcuts(enabled: Boolean) =
        updateRuntimeProp(TermuxPropertyConstants.KEY_DISABLE_HARDWARE_KEYBOARD_SHORTCUTS, enabled.toString()) {
            it.copy(disableHardwareKeyboardShortcuts = enabled)
        }

    fun toggleCtrlSpaceWorkaround(enabled: Boolean) =
        updateRuntimeProp(TermuxPropertyConstants.KEY_USE_CTRL_SPACE_WORKAROUND, enabled.toString()) {
            it.copy(ctrlSpaceWorkaround = enabled)
        }

    fun toggleDisableSessionChangeToast(enabled: Boolean) =
        updateRuntimeProp(TermuxPropertyConstants.KEY_DISABLE_TERMINAL_SESSION_CHANGE_TOAST, enabled.toString()) {
            it.copy(disableSessionChangeToast = enabled)
        }

    fun toggleBoldAsBright(enabled: Boolean) {
        updateCore { it.copy(boldAsBright = enabled) }
        sharedPrefs?.setTerminalBoldAsBrightEnabled(enabled)
    }

    fun toggleFontLigatures(enabled: Boolean) {
        updateCore { it.copy(fontLigatures = enabled) }
        sharedPrefs?.setTerminalFontLigaturesEnabled(enabled)
    }

    fun selectLineSpacingPercent(percent: Int) {
        val clamped = percent.coerceIn(100, 150)
        updateCore { it.copy(lineSpacingPercent = clamped) }
        sharedPrefs?.setTerminalLineSpacingPercent(clamped)
    }

    fun resetAppearanceDefaults() {
        val defaults = TermuxRuntimePropertiesState()
        updateCore { core ->
            core.copy(
                terminalMarginAdjustment = true,
                keepScreenOn = false,
                boldAsBright = TERMUX_APP.DEFAULT_VALUE_TERMINAL_BOLD_AS_BRIGHT,
                fontLigatures = TERMUX_APP.DEFAULT_VALUE_TERMINAL_FONT_LIGATURES,
                lineSpacingPercent = TERMUX_APP.DEFAULT_VALUE_TERMINAL_LINE_SPACING,
                backgroundOpacityPercent = TERMUX_APP.DEFAULT_VALUE_TERMINAL_BACKGROUND_OPACITY,
                properties = core.properties.copy(
                    cursorStyle = defaults.cursorStyle,
                    cursorBlinkRate = defaults.cursorBlinkRate,
                    nightMode = defaults.nightMode,
                    fullscreen = defaults.fullscreen,
                    bellBehaviour = defaults.bellBehaviour,
                    transcriptRows = defaults.transcriptRows,
                    onClickUrlOpen = defaults.onClickUrlOpen
                )
            )
        }
        sharedPrefs?.setTerminalMarginAdjustment(true)
        sharedPrefs?.setKeepScreenOn(false)
        sharedPrefs?.setTerminalBoldAsBrightEnabled(TERMUX_APP.DEFAULT_VALUE_TERMINAL_BOLD_AS_BRIGHT)
        sharedPrefs?.setTerminalFontLigaturesEnabled(TERMUX_APP.DEFAULT_VALUE_TERMINAL_FONT_LIGATURES)
        sharedPrefs?.setTerminalLineSpacingPercent(TERMUX_APP.DEFAULT_VALUE_TERMINAL_LINE_SPACING)
        sharedPrefs?.setTerminalBackgroundOpacityPercent(TERMUX_APP.DEFAULT_VALUE_TERMINAL_BACKGROUND_OPACITY)
        TermuxStylingManager.notifyBackgroundChanged()
        TermuxThemeUtils.setAppNightMode(defaults.nightMode)
        persistProperties(
            mapOf(
                TermuxPropertyConstants.KEY_TERMINAL_CURSOR_STYLE to null,
                TermuxPropertyConstants.KEY_TERMINAL_CURSOR_BLINK_RATE to null,
                TermuxPropertyConstants.KEY_NIGHT_MODE to null,
                TermuxPropertyConstants.KEY_USE_FULLSCREEN to null,
                TermuxPropertyConstants.KEY_BELL_BEHAVIOUR to null,
                TermuxPropertyConstants.KEY_TERMINAL_TRANSCRIPT_ROWS to null,
                TermuxPropertyConstants.KEY_TERMINAL_ONCLICK_URL_OPEN to null
            )
        )
    }

    fun resetKeyboardDefaults() {
        val defaults = TermuxRuntimePropertiesState()
        updateCore { core ->
            core.copy(
                softKeyboardEnabled = true,
                softKeyboardOnlyIfNoHardware = false,
                properties = core.properties.copy(
                    hideSoftKeyboardOnStartup = defaults.hideSoftKeyboardOnStartup,
                    enforceCharBasedInput = defaults.enforceCharBasedInput,
                    softKeyboardToggleBehaviour = defaults.softKeyboardToggleBehaviour,
                    backKeyBehaviour = defaults.backKeyBehaviour,
                    volumeKeysBehaviour = defaults.volumeKeysBehaviour,
                    disableHardwareKeyboardShortcuts = defaults.disableHardwareKeyboardShortcuts,
                    ctrlSpaceWorkaround = defaults.ctrlSpaceWorkaround
                )
            )
        }
        sharedPrefs?.setSoftKeyboardEnabled(true)
        sharedPrefs?.setSoftKeyboardEnabledOnlyIfNoHardware(false)
        persistProperties(
            mapOf(
                TermuxPropertyConstants.KEY_HIDE_SOFT_KEYBOARD_ON_STARTUP to null,
                TermuxPropertyConstants.KEY_ENFORCE_CHAR_BASED_INPUT to null,
                TermuxPropertyConstants.KEY_SOFT_KEYBOARD_TOGGLE_BEHAVIOUR to null,
                TermuxPropertyConstants.KEY_BACK_KEY_BEHAVIOUR to null,
                TermuxPropertyConstants.KEY_VOLUME_KEYS_BEHAVIOUR to null,
                TermuxPropertyConstants.KEY_DISABLE_HARDWARE_KEYBOARD_SHORTCUTS to null,
                TermuxPropertyConstants.KEY_USE_CTRL_SPACE_WORKAROUND to null
            )
        )
    }

    fun resetDiagnosticsDefaults() {
        val defaults = TermuxRuntimePropertiesState()
        updateCore { core ->
            core.copy(
                logLevel = Logger.DEFAULT_LOG_LEVEL,
                terminalViewKeyLogging = false,
                pluginErrorNotifications = true,
                crashReportNotifications = true,
                properties = core.properties.copy(disableSessionChangeToast = defaults.disableSessionChangeToast)
            )
        }
        sharedPrefs?.setLogLevel(appContext, Logger.DEFAULT_LOG_LEVEL)
        sharedPrefs?.setTerminalViewKeyLoggingEnabled(false)
        sharedPrefs?.setPluginErrorNotificationsEnabled(true)
        sharedPrefs?.setCrashReportNotificationsEnabled(true)
        persistProperties(
            mapOf(TermuxPropertyConstants.KEY_DISABLE_TERMINAL_SESSION_CHANGE_TOAST to null)
        )
    }

    fun selectSingleTapAction(action: String) {
        updateGesture { it.copy(singleTapAction = action) }
        sharedPrefs?.setGestureSingleTapAction(action)
    }

    fun selectDoubleTapAction(action: String) {
        updateGesture { it.copy(doubleTapAction = action) }
        sharedPrefs?.setGestureDoubleTapAction(action)
    }

    fun selectTripleTapAction(action: String) {
        updateGesture { it.copy(tripleTapAction = action) }
        sharedPrefs?.setGestureTripleTapAction(action)
    }

    fun selectTwoFingerTapAction(action: String) {
        updateGesture { it.copy(twoFingerTapAction = action) }
        sharedPrefs?.setGestureTwoFingerTapAction(action)
    }

    fun selectTapResponseMode(mode: String) {
        updateGesture { it.copy(tapResponseMode = mode) }
        sharedPrefs?.setGestureTapResponseMode(mode)
    }

    fun togglePinchZoom(enabled: Boolean) {
        updateGesture { it.copy(pinchZoomEnabled = enabled) }
        sharedPrefs?.setGesturePinchZoomEnabled(enabled)
    }

    fun toggleTwoFingerScroll(enabled: Boolean) {
        updateGesture { it.copy(twoFingerScrollEnabled = enabled) }
        sharedPrefs?.setGestureTwoFingerScrollEnabled(enabled)
    }

    fun toggleGestureHaptics(enabled: Boolean) {
        updateGesture { it.copy(hapticFeedbackEnabled = enabled) }
        sharedPrefs?.setGestureHapticFeedbackEnabled(enabled)
    }

    fun toggleTouchMouseEnabled(enabled: Boolean) {
        updateGesture { it.copy(touchMouseEnabled = enabled) }
        sharedPrefs?.setGestureTouchMouseEnabled(enabled)
    }

    fun selectMouseSingleTapAction(action: String) {
        updateGesture { it.copy(mouseSingleTapAction = action) }
        sharedPrefs?.setGestureMouseSingleTapAction(action)
    }

    fun selectMouseTwoFingerTapAction(action: String) {
        updateGesture { it.copy(mouseTwoFingerTapAction = action) }
        sharedPrefs?.setGestureMouseTwoFingerTapAction(action)
    }

    fun selectMouseTwoFingerAnchor(anchor: String) {
        updateGesture { it.copy(mouseTwoFingerAnchor = anchor) }
        sharedPrefs?.setGestureMouseTwoFingerAnchor(anchor)
    }

    fun selectTuiScrollMode(mode: String) {
        updateGesture { it.copy(tuiScrollMode = mode) }
        sharedPrefs?.setGestureTuiScrollMode(mode)
    }

    fun selectTuiTwoFingerScrollMode(mode: String) {
        updateGesture { it.copy(tuiTwoFingerScrollMode = mode) }
        sharedPrefs?.setGestureTuiTwoFingerScrollMode(mode)
    }

    fun selectTuiScrollSpeed(speed: String) {
        updateGesture { it.copy(tuiScrollSpeed = speed) }
        sharedPrefs?.setGestureTuiScrollSpeed(speed)
    }

    fun toggleTuiScrollInvert(invert: Boolean) {
        updateGesture { it.copy(tuiScrollInvert = invert) }
        sharedPrefs?.setGestureTuiScrollInvert(invert)
    }

    fun resetGestureDefaults() {
        sharedPrefs?.resetGesturePreferencesToDefault()
        _uiState.update { it.copy(gesturePrefs = TermuxGesturePreferencesState()) }
    }

    fun selectSplitToolbarVisibility(mode: String) {
        updateSplitPane { it.copy(toolbarVisibility = mode) }
        sharedPrefs?.setSplitPaneToolbarVisibility(mode)
    }

    fun selectSplitToolbarStyle(style: String) {
        updateSplitPane { it.copy(toolbarStyle = style) }
        sharedPrefs?.setSplitPaneToolbarStyle(style)
    }

    fun toggleSplitDragSwap(enabled: Boolean) {
        updateSplitPane { it.copy(dragSwapEnabled = enabled) }
        sharedPrefs?.setSplitPaneDragSwapEnabled(enabled)
    }

    fun updateSplitEnabledPresets(ids: List<String>) {
        val parsed = ids.mapNotNull { id -> SplitLayoutPreset.entries.firstOrNull { it.id == id } }
            .distinct()
            .take(SplitLayoutPreset.MAX_ENABLED_PRESETS)
        if (parsed.isNotEmpty()) {
            updateSplitPane { it.copy(enabledPresetIds = parsed.map { preset -> preset.id }) }
            sharedPrefs?.setSplitPaneEnabledPresetsCsv(SplitLayoutPreset.toEnabledPresetsCsv(parsed))
        }
    }

    fun resetSplitPaneDefaults() {
        sharedPrefs?.resetSplitPanePreferencesToDefaults()
        _uiState.update { it.copy(splitPanePrefs = TermuxSplitPanePreferencesState()) }
    }

    fun createCallbacks(navigation: TermuxSettingsNavigationCallbacks): TermuxSettingsCallbacks =
        TermuxSettingsCallbacks(
            core = TermuxCoreSettingsCallbacks(
                onToggleSoftKeyboard = ::toggleSoftKeyboard,
                onToggleSoftKeyboardOnlyIfNoHardware = ::toggleSoftKeyboardOnlyIfNoHardware,
                onToggleTerminalMarginAdjustment = ::toggleTerminalMarginAdjustment,
                onToggleKeepScreenOn = ::toggleKeepScreenOn,
                onSelectLogLevel = ::selectLogLevel,
                onToggleTerminalViewKeyLogging = ::toggleTerminalViewKeyLogging,
                onTogglePluginErrorNotifications = ::togglePluginErrorNotifications,
                onToggleCrashReportNotifications = ::toggleCrashReportNotifications,
                onSelectCursorStyle = ::selectCursorStyle,
                onSelectCursorBlinkRate = ::selectCursorBlinkRate,
                onSelectNightMode = ::selectNightMode,
                onToggleFullscreen = ::toggleFullscreen,
                onSelectBellBehaviour = ::selectBellBehaviour,
                onSelectTranscriptRows = ::selectTranscriptRows,
                onToggleOnClickUrlOpen = ::toggleOnClickUrlOpen,
                onToggleHideSoftKeyboardOnStartup = ::toggleHideSoftKeyboardOnStartup,
                onToggleEnforceCharBasedInput = ::toggleEnforceCharBasedInput,
                onSelectSoftKeyboardToggleBehaviour = ::selectSoftKeyboardToggleBehaviour,
                onSelectBackKeyBehaviour = ::selectBackKeyBehaviour,
                onSelectVolumeKeysBehaviour = ::selectVolumeKeysBehaviour,
                onToggleDisableHardwareKeyboardShortcuts = ::toggleDisableHardwareKeyboardShortcuts,
                onToggleCtrlSpaceWorkaround = ::toggleCtrlSpaceWorkaround,
                onToggleDisableSessionChangeToast = ::toggleDisableSessionChangeToast,
                onToggleBoldAsBright = ::toggleBoldAsBright,
                onToggleFontLigatures = ::toggleFontLigatures,
                onSelectLineSpacingPercent = ::selectLineSpacingPercent,
                onResetAppearanceDefaults = ::resetAppearanceDefaults,
                onResetKeyboardDefaults = ::resetKeyboardDefaults,
                onResetDiagnosticsDefaults = ::resetDiagnosticsDefaults
            ),
            gesture = TermuxGestureSettingsCallbacks(
                onSelectSingleTapAction = ::selectSingleTapAction,
                onSelectDoubleTapAction = ::selectDoubleTapAction,
                onSelectTripleTapAction = ::selectTripleTapAction,
                onSelectTwoFingerTapAction = ::selectTwoFingerTapAction,
                onSelectTapResponseMode = ::selectTapResponseMode,
                onTogglePinchZoom = ::togglePinchZoom,
                onToggleTwoFingerScroll = ::toggleTwoFingerScroll,
                onToggleGestureHaptics = ::toggleGestureHaptics,
                onToggleTouchMouseEnabled = ::toggleTouchMouseEnabled,
                onSelectMouseSingleTapAction = ::selectMouseSingleTapAction,
                onSelectMouseTwoFingerTapAction = ::selectMouseTwoFingerTapAction,
                onSelectMouseTwoFingerAnchor = ::selectMouseTwoFingerAnchor,
                onSelectTuiScrollMode = ::selectTuiScrollMode,
                onSelectTuiTwoFingerScrollMode = ::selectTuiTwoFingerScrollMode,
                onSelectTuiScrollSpeed = ::selectTuiScrollSpeed,
                onToggleTuiScrollInvert = ::toggleTuiScrollInvert,
                onResetDefaults = ::resetGestureDefaults
            ),
            splitPane = TermuxSplitPaneSettingsCallbacks(
                onSelectToolbarVisibility = ::selectSplitToolbarVisibility,
                onSelectToolbarStyle = ::selectSplitToolbarStyle,
                onToggleDragSwap = ::toggleSplitDragSwap,
                onUpdateEnabledPresets = ::updateSplitEnabledPresets,
                onResetDefaults = ::resetSplitPaneDefaults
            ),
            navigation = navigation
        )

    class Factory(private val appContext: Context) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(SettingsViewModel::class.java)) {
                return SettingsViewModel(appContext.applicationContext) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
