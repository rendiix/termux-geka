package com.termux.app.ui.styling

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.font.FontFamily
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.termux.R
import com.termux.app.styling.BackgroundImageState
import com.termux.app.styling.BackgroundOrientation
import com.termux.app.styling.ColorFilter
import com.termux.app.styling.ColorPalettePreview
import com.termux.app.styling.ColorThemeItem
import com.termux.app.styling.FontItem
import com.termux.app.styling.STYLING_CUSTOM_ID
import com.termux.app.styling.STYLING_DEFAULT_ID
import com.termux.app.styling.StylingTab
import com.termux.app.styling.TermuxBackgroundRepository
import com.termux.app.styling.TermuxStylingRepository
import com.termux.shared.termux.settings.preferences.TermuxPreferenceConstants.TERMUX_APP
import com.termux.terminal.TerminalColorScheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

private val DEFAULT_PALETTE_PREVIEW: ColorPalettePreview by lazy(LazyThreadSafetyMode.PUBLICATION) {
    ColorPalettePreview.fromScheme(TerminalColorScheme())
}

@Immutable
data class StylingUiState(
    val isLoading: Boolean = true,
    val selectedTab: StylingTab = StylingTab.COLORS,
    val searchQuery: String = "",
    val colorFilter: ColorFilter = ColorFilter.ALL,
    val totalColorCount: Int = 0,
    val filteredColors: List<ColorThemeItem> = emptyList(),
    val allFonts: List<FontItem> = emptyList(),
    val filteredFonts: List<FontItem> = emptyList(),
    val activeColorId: String = STYLING_DEFAULT_ID,
    val activeFontId: String = STYLING_DEFAULT_ID,
    val previewPalette: ColorPalettePreview = DEFAULT_PALETTE_PREVIEW,
    val previewFontFamily: FontFamily = FontFamily.Monospace,
    val previewColorLabel: String = TermuxStylingRepository.DEFAULT_COLOR_LABEL,
    val previewFontLabel: String = TermuxStylingRepository.DEFAULT_FONT_LABEL,
    val isApplyingColor: Boolean = false,
    val isApplyingFont: Boolean = false,
    val isApplyingBackground: Boolean = false,
    val backgroundState: BackgroundImageState = BackgroundImageState(),
    val portraitPreviewBitmap: Bitmap? = null,
    val landscapePreviewBitmap: Bitmap? = null,
    val previewOrientation: BackgroundOrientation = BackgroundOrientation.PORTRAIT,
    val licenseDialogTitle: String? = null,
    val licenseDialogContent: String? = null,
    val statusMessage: String? = null
) {
    val isApplying: Boolean
        get() = isApplyingColor || isApplyingFont || isApplyingBackground

    val activePreviewBitmap: Bitmap?
        get() = when (previewOrientation) {
            BackgroundOrientation.PORTRAIT -> portraitPreviewBitmap ?: landscapePreviewBitmap
            BackgroundOrientation.LANDSCAPE -> landscapePreviewBitmap ?: portraitPreviewBitmap
        }
}

class TermuxStylingViewModel internal constructor(
    application: Application,
    private val repository: TermuxStylingRepository,
    private val backgroundRepository: TermuxBackgroundRepository
) : AndroidViewModel(application) {

    constructor(application: Application) : this(
        application = application,
        repository = TermuxStylingRepository(application),
        backgroundRepository = TermuxBackgroundRepository(application)
    )

    private val _uiState = MutableStateFlow(StylingUiState())
    val uiState: StateFlow<StylingUiState> = _uiState.asStateFlow()

    private var colorQueryJob: Job? = null
    private var fontQueryJob: Job? = null
    private var licenseJob: Job? = null
    private var defaultColorTheme: ColorThemeItem? = null

    private data class PendingColorApply(val seq: Long, val item: ColorThemeItem)
    private data class PendingFontApply(val seq: Long, val item: FontItem)

    private var initialTabApplied: Boolean = false
    private var persistedColorId: String = STYLING_DEFAULT_ID
    private var persistedPalette: ColorPalettePreview = DEFAULT_PALETTE_PREVIEW
    private var persistedColorLabel: String = TermuxStylingRepository.DEFAULT_COLOR_LABEL
    private var persistedFontId: String = STYLING_DEFAULT_ID
    private var persistedFontLabel: String = TermuxStylingRepository.DEFAULT_FONT_LABEL
    private var persistedFontFamily: FontFamily = FontFamily.Monospace

    private val colorReqSeq = AtomicLong(0L)
    private val fontReqSeq = AtomicLong(0L)
    private val opacityReqSeq = AtomicLong(0L)
    private val colorApplyChannel = Channel<PendingColorApply>(Channel.CONFLATED)
    private val fontApplyChannel = Channel<PendingFontApply>(Channel.CONFLATED)
    private val opacityBroadcastChannel = Channel<Long>(Channel.CONFLATED)

    init {
        startColorApplyConsumer()
        startFontApplyConsumer()
        startOpacityApplyConsumer()
        loadInitialData()
    }

    private fun startOpacityApplyConsumer() {
        viewModelScope.launch {
            for (seq in opacityBroadcastChannel) {
                if (opacityReqSeq.get() != seq) continue
                withContext(Dispatchers.IO) {
                    if (opacityReqSeq.get() == seq) {
                        backgroundRepository.sendBackgroundReloadBroadcast()
                    }
                }
            }
        }
    }

    private fun startColorApplyConsumer() {
        viewModelScope.launch {
            for (req in colorApplyChannel) {
                val item = req.item
                val result = try {
                    repository.applyColorTheme(item)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                }
                if (result.isSuccess) {
                    persistedColorId = item.id
                    persistedPalette = item.palette
                    persistedColorLabel = item.displayName
                }
                val isStillLatest = colorReqSeq.get() == req.seq
                val snapColorId = persistedColorId
                val snapPalette = persistedPalette
                val snapColorLabel = persistedColorLabel
                _uiState.update { state ->
                    val rollback = result.isFailure && isStillLatest
                    state.copy(
                        activeColorId = if (rollback) snapColorId else state.activeColorId,
                        previewPalette = if (rollback) snapPalette else state.previewPalette,
                        previewColorLabel = if (rollback) snapColorLabel else state.previewColorLabel,
                        isApplyingColor = if (isStillLatest) false else state.isApplyingColor,
                        statusMessage = result.exceptionOrNull()?.let { err ->
                            val app = getApplication<Application>()
                            app.getString(
                                R.string.styling_error_apply_color,
                                err.localizedMessage ?: app.getString(R.string.common_error)
                            )
                        } ?: state.statusMessage
                    )
                }
            }
        }
    }

    private fun startFontApplyConsumer() {
        viewModelScope.launch {
            for (req in fontApplyChannel) {
                val item = req.item
                val (typeface, applyResult) = try {
                    coroutineScope {
                        val previewDeferred = async { repository.loadPreviewTypeface(item) }
                        val res = repository.applyFont(item)
                        previewDeferred.await() to res
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null to Result.failure<Unit>(e)
                }
                val fontFamily = typeface?.let { FontFamily(it) }
                if (applyResult.isSuccess) {
                    persistedFontId = item.id
                    persistedFontLabel = item.displayName
                    if (fontFamily != null) {
                        persistedFontFamily = fontFamily
                    }
                }
                val isStillLatest = fontReqSeq.get() == req.seq
                val snapFontId = persistedFontId
                val snapFontLabel = persistedFontLabel
                val snapFontFamily = persistedFontFamily
                _uiState.update { state ->
                    val rollback = applyResult.isFailure && isStillLatest
                    state.copy(
                        activeFontId = if (rollback) snapFontId else state.activeFontId,
                        previewFontLabel = if (rollback) snapFontLabel else state.previewFontLabel,
                        previewFontFamily = when {
                            rollback -> snapFontFamily
                            isStillLatest && fontFamily != null -> fontFamily
                            else -> state.previewFontFamily
                        },
                        isApplyingFont = if (isStillLatest) false else state.isApplyingFont,
                        statusMessage = applyResult.exceptionOrNull()?.let { err ->
                            val app = getApplication<Application>()
                            app.getString(
                                R.string.styling_error_apply_font,
                                err.localizedMessage ?: app.getString(R.string.common_error)
                            )
                        } ?: state.statusMessage
                    )
                }
            }
        }
    }

    private fun loadInitialData() {
        viewModelScope.launch {
            val opacitySeqBeforeLoad = opacityReqSeq.get()
            try {
                coroutineScope {
                    val colorsDeferred = async { repository.loadColorThemes() }
                    val fontsDeferred = async { repository.loadFonts() }
                    val activeColorDeferred = async { repository.detectActiveColorId() }
                    val activeFontDeferred = async { repository.detectActiveFontId() }
                    val bgStateDeferred = async { backgroundRepository.loadState() }
                    val portraitBmpDeferred = async { backgroundRepository.loadPreviewBitmap(BackgroundOrientation.PORTRAIT) }
                    val landscapeBmpDeferred = async { backgroundRepository.loadPreviewBitmap(BackgroundOrientation.LANDSCAPE) }

                    val colors = colorsDeferred.await()
                    val fonts = fontsDeferred.await()
                    val activeColorId = activeColorDeferred.await()
                    val activeFontId = activeFontDeferred.await()
                    val bgState = bgStateDeferred.await()
                    val portraitBmp = portraitBmpDeferred.await()
                    val landscapeBmp = landscapeBmpDeferred.await()
                    defaultColorTheme = colors.firstOrNull { it.isDefault }

                    val activeColorItem = colors.firstOrNull { it.id == activeColorId }
                    val customPalette = if (activeColorId == STYLING_CUSTOM_ID) {
                        repository.loadCurrentDiskColorPalette()
                    } else {
                        null
                    }
                    val initialPalette = activeColorItem?.palette
                        ?: customPalette
                        ?: colors.firstOrNull()?.palette
                        ?: ColorPalettePreview.fromScheme(TerminalColorScheme())
                    val app = getApplication<Application>()
                    val initialColorLabel = when {
                        activeColorItem != null -> activeColorItem.displayName
                        activeColorId == STYLING_CUSTOM_ID -> app.getString(R.string.styling_custom_color_file)
                        else -> app.getString(R.string.styling_default_color_label)
                    }

                    val activeFontItem = fonts.firstOrNull { it.id == activeFontId }
                    val resolvedActiveFontId = if (activeFontId != STYLING_DEFAULT_ID && activeFontItem == null) {
                        STYLING_CUSTOM_ID
                    } else {
                        activeFontId
                    }
                    val initialFontLabel = when {
                        activeFontItem != null -> activeFontItem.displayName
                        resolvedActiveFontId == STYLING_CUSTOM_ID -> app.getString(R.string.styling_custom_font_file)
                        else -> app.getString(R.string.styling_default_font_label)
                    }

                    val previewTypeface = repository.loadPreviewTypeface(activeFontItem, resolvedActiveFontId)
                    val previewFamily = FontFamily(previewTypeface)

                    val cur = _uiState.value
                    val initialFilteredColors = if (cur.searchQuery.isEmpty() && cur.colorFilter == ColorFilter.ALL) {
                        colors
                    } else {
                        repository.queryColorThemes(cur.searchQuery, cur.colorFilter)
                    }

                    persistedColorId = activeColorId
                    persistedPalette = initialPalette
                    persistedColorLabel = initialColorLabel
                    persistedFontId = resolvedActiveFontId
                    persistedFontLabel = initialFontLabel
                    persistedFontFamily = previewFamily

                    _uiState.update { state ->
                        val resolvedColors = if (state.searchQuery == cur.searchQuery && state.colorFilter == cur.colorFilter) {
                            initialFilteredColors
                        } else {
                            state.filteredColors
                        }
                        val resolvedBgState = if (opacityReqSeq.get() != opacitySeqBeforeLoad) {
                            bgState.copy(opacityPercent = state.backgroundState.opacityPercent)
                        } else {
                            bgState
                        }
                        state.copy(
                            isLoading = false,
                            totalColorCount = colors.size,
                            filteredColors = resolvedColors,
                            allFonts = fonts,
                            filteredFonts = filterFonts(fonts, state.searchQuery),
                            activeColorId = activeColorId,
                            activeFontId = resolvedActiveFontId,
                            previewPalette = initialPalette,
                            previewFontFamily = previewFamily,
                            previewColorLabel = initialColorLabel,
                            previewFontLabel = initialFontLabel,
                            backgroundState = resolvedBgState,
                            portraitPreviewBitmap = portraitBmp,
                            landscapePreviewBitmap = landscapeBmp,
                            previewOrientation = if (!bgState.hasPortraitImage && bgState.hasLandscapeImage) {
                                BackgroundOrientation.LANDSCAPE
                            } else {
                                BackgroundOrientation.PORTRAIT
                            }
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { state ->
                    val app = getApplication<Application>()
                    state.copy(
                        isLoading = false,
                        statusMessage = app.getString(
                            R.string.styling_error_load,
                            e.localizedMessage ?: app.getString(R.string.common_error)
                        )
                    )
                }
            }
        }
    }

    fun applyInitialTabIfUnset(tab: StylingTab?) {
        if (initialTabApplied) return
        initialTabApplied = true
        if (tab != null) {
            selectTab(tab)
        }
    }

    fun selectTab(tab: StylingTab) {
        initialTabApplied = true
        _uiState.update { it.copy(selectedTab = tab) }
    }

    fun selectPreviewOrientation(orientation: BackgroundOrientation) {
        _uiState.update { it.copy(previewOrientation = orientation) }
    }

    fun updateBackgroundOpacity(percent: Int) {
        val clamped = percent.coerceIn(
            TERMUX_APP.MIN_TERMINAL_BACKGROUND_OPACITY,
            TERMUX_APP.MAX_TERMINAL_BACKGROUND_OPACITY
        )
        val seq = opacityReqSeq.incrementAndGet()
        _uiState.update { state ->
            if (state.backgroundState.opacityPercent == clamped) {
                state
            } else {
                state.copy(backgroundState = state.backgroundState.copy(opacityPercent = clamped))
            }
        }
        // Persist immediately on the main thread so pressing Back never drops the update and
        // background IO cannot overwrite SharedPreferences with a stale value; send reload
        // broadcast asynchronously via conflated channel.
        backgroundRepository.setOpacityPercent(clamped, sendReloadBroadcast = false)
        opacityBroadcastChannel.trySend(seq)
    }

    fun importBackgroundImage(uri: Uri, orientation: BackgroundOrientation) {
        viewModelScope.launch {
            val hadAnyImageBefore = _uiState.value.backgroundState.hasAnyImage
            val opacitySeqBefore = opacityReqSeq.get()
            _uiState.update { it.copy(isApplyingBackground = true) }
            val result = backgroundRepository.importBackgroundImage(uri, orientation)
            val app = getApplication<Application>()
            result.fold(
                onSuccess = { previewBmp ->
                    val refreshed = backgroundRepository.loadState()
                    val shouldAutoDrop = !hadAnyImageBefore
                        && opacityReqSeq.get() == opacitySeqBefore
                        && _uiState.value.backgroundState.opacityPercent >= TERMUX_APP.MAX_TERMINAL_BACKGROUND_OPACITY
                    val autoAppliedOpacity = if (shouldAutoDrop) {
                        val seq = opacityReqSeq.incrementAndGet()
                        val defaultWithImage = backgroundRepository.setOpacityPercent(
                            TERMUX_APP.DEFAULT_VALUE_TERMINAL_BACKGROUND_OPACITY_WITH_IMAGE,
                            sendReloadBroadcast = false
                        )
                        opacityBroadcastChannel.trySend(seq)
                        defaultWithImage
                    } else {
                        null
                    }
                    val msgRes = if (orientation == BackgroundOrientation.PORTRAIT) {
                        R.string.styling_bg_import_portrait_success
                    } else {
                        R.string.styling_bg_import_landscape_success
                    }
                    _uiState.update { state ->
                        val resolvedOpacity = autoAppliedOpacity ?: state.backgroundState.opacityPercent
                        state.copy(
                            isApplyingBackground = false,
                            backgroundState = refreshed.copy(opacityPercent = resolvedOpacity),
                            portraitPreviewBitmap = if (orientation == BackgroundOrientation.PORTRAIT) previewBmp else state.portraitPreviewBitmap,
                            landscapePreviewBitmap = if (orientation == BackgroundOrientation.LANDSCAPE) previewBmp else state.landscapePreviewBitmap,
                            previewOrientation = orientation,
                            statusMessage = app.getString(msgRes)
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update { state ->
                        state.copy(
                            isApplyingBackground = false,
                            statusMessage = app.getString(
                                R.string.styling_error_apply_background,
                                err.localizedMessage ?: app.getString(R.string.common_error)
                            )
                        )
                    }
                }
            )
        }
    }

    fun clearBackgroundImage(orientation: BackgroundOrientation) {
        viewModelScope.launch {
            _uiState.update { it.copy(isApplyingBackground = true) }
            val result = backgroundRepository.clearBackgroundImage(orientation)
            val app = getApplication<Application>()
            result.fold(
                onSuccess = {
                    val refreshed = backgroundRepository.loadState()
                    val msgRes = if (orientation == BackgroundOrientation.PORTRAIT) {
                        R.string.styling_bg_removed_portrait
                    } else {
                        R.string.styling_bg_removed_landscape
                    }
                    _uiState.update { state ->
                        val nextPreviewOri = when {
                            orientation == BackgroundOrientation.PORTRAIT && refreshed.hasLandscapeImage -> BackgroundOrientation.LANDSCAPE
                            orientation == BackgroundOrientation.LANDSCAPE && refreshed.hasPortraitImage -> BackgroundOrientation.PORTRAIT
                            else -> state.previewOrientation
                        }
                        state.copy(
                            isApplyingBackground = false,
                            backgroundState = refreshed.copy(opacityPercent = state.backgroundState.opacityPercent),
                            portraitPreviewBitmap = if (orientation == BackgroundOrientation.PORTRAIT) null else state.portraitPreviewBitmap,
                            landscapePreviewBitmap = if (orientation == BackgroundOrientation.LANDSCAPE) null else state.landscapePreviewBitmap,
                            previewOrientation = nextPreviewOri,
                            statusMessage = app.getString(msgRes)
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update { state ->
                        state.copy(
                            isApplyingBackground = false,
                            statusMessage = app.getString(
                                R.string.styling_error_apply_background,
                                err.localizedMessage ?: app.getString(R.string.common_error)
                            )
                        )
                    }
                }
            )
        }
    }

    fun resetBackgroundToDefault() {
        if (_uiState.value.isLoading) return
        val resetSeq = opacityReqSeq.incrementAndGet()
        viewModelScope.launch {
            _uiState.update { it.copy(isApplyingBackground = true) }
            val result = backgroundRepository.resetBackgroundToDefaults()
            val app = getApplication<Application>()
            result.fold(
                onSuccess = {
                    val userAdjustedDuringReset = opacityReqSeq.get() != resetSeq
                    if (userAdjustedDuringReset) {
                        val latestUserOpacity = _uiState.value.backgroundState.opacityPercent
                        val seq = opacityReqSeq.incrementAndGet()
                        backgroundRepository.setOpacityPercent(latestUserOpacity, sendReloadBroadcast = false)
                        opacityBroadcastChannel.trySend(seq)
                    }
                    _uiState.update { state ->
                        val resolvedOpacity = if (userAdjustedDuringReset) {
                            state.backgroundState.opacityPercent
                        } else {
                            TERMUX_APP.DEFAULT_VALUE_TERMINAL_BACKGROUND_OPACITY
                        }
                        state.copy(
                            isApplyingBackground = false,
                            backgroundState = BackgroundImageState(
                                hasPortraitImage = false,
                                hasLandscapeImage = false,
                                opacityPercent = resolvedOpacity
                            ),
                            portraitPreviewBitmap = null,
                            landscapePreviewBitmap = null,
                            previewOrientation = BackgroundOrientation.PORTRAIT
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update { state ->
                        state.copy(
                            isApplyingBackground = false,
                            statusMessage = app.getString(
                                R.string.styling_error_apply_background,
                                err.localizedMessage ?: app.getString(R.string.common_error)
                            )
                        )
                    }
                }
            )
        }
    }

    fun updateSearch(query: String) {
        val current = _uiState.value
        val filter = current.colorFilter
        if (query.isEmpty()) {
            fontQueryJob?.cancel()
            _uiState.update { state ->
                state.copy(
                    searchQuery = query,
                    filteredFonts = state.allFonts
                )
            }
            refreshColorQuery(query, filter, debounce = false)
            return
        }
        _uiState.update { state ->
            state.copy(searchQuery = query)
        }
        fontQueryJob?.cancel()
        fontQueryJob = viewModelScope.launch {
            delay(SEARCH_DEBOUNCE_MS)
            val snapshotFonts = _uiState.value.allFonts
            val filtered = withContext(Dispatchers.Default) {
                filterFonts(snapshotFonts, query)
            }
            _uiState.update { state ->
                if (state.searchQuery == query) {
                    state.copy(filteredFonts = filtered)
                } else {
                    state
                }
            }
        }
        refreshColorQuery(query, filter, debounce = true)
    }

    fun selectColorFilter(filter: ColorFilter) {
        val query = _uiState.value.searchQuery
        _uiState.update { it.copy(colorFilter = filter) }
        refreshColorQuery(query, filter, debounce = false)
    }

    private fun refreshColorQuery(query: String, filter: ColorFilter, debounce: Boolean) {
        colorQueryJob?.cancel()
        colorQueryJob = viewModelScope.launch {
            try {
                if (debounce && query.isNotBlank()) {
                    delay(SEARCH_DEBOUNCE_MS)
                }
                val queried = repository.queryColorThemes(query, filter)
                _uiState.update { state ->
                    if (state.searchQuery == query && state.colorFilter == filter) {
                        state.copy(filteredColors = queried)
                    } else {
                        state
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { state ->
                    val app = getApplication<Application>()
                    state.copy(
                        statusMessage = app.getString(
                            R.string.styling_error_search,
                            e.localizedMessage ?: app.getString(R.string.common_error)
                        )
                    )
                }
            }
        }
    }

    fun selectColor(item: ColorThemeItem) {
        val seq = colorReqSeq.incrementAndGet()
        _uiState.update {
            it.copy(
                activeColorId = item.id,
                previewPalette = item.palette,
                previewColorLabel = item.displayName,
                isApplyingColor = true
            )
        }
        colorApplyChannel.trySend(PendingColorApply(seq, item))
    }

    fun selectFont(item: FontItem) {
        val seq = fontReqSeq.incrementAndGet()
        _uiState.update {
            it.copy(
                activeFontId = item.id,
                previewFontLabel = item.displayName,
                isApplyingFont = true
            )
        }
        fontApplyChannel.trySend(PendingFontApply(seq, item))
    }

    fun resetColorsToDefault() {
        if (_uiState.value.isLoading) return
        val cached = defaultColorTheme
            ?: _uiState.value.filteredColors.firstOrNull { it.isDefault }
        if (cached != null) {
            selectColor(cached)
            return
        }
        viewModelScope.launch {
            try {
                val defaultColor = repository.queryColorThemes("", ColorFilter.ALL)
                    .firstOrNull { it.isDefault } ?: return@launch
                defaultColorTheme = defaultColor
                selectColor(defaultColor)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { state ->
                    val app = getApplication<Application>()
                    state.copy(
                        isApplyingColor = false,
                        statusMessage = app.getString(
                            R.string.styling_error_reset_color,
                            e.localizedMessage ?: app.getString(R.string.common_error)
                        )
                    )
                }
            }
        }
    }

    fun resetFontToDefault() {
        if (_uiState.value.isLoading) return
        val defaultFont = _uiState.value.allFonts.firstOrNull { it.isDefault } ?: return
        selectFont(defaultFont)
    }

    fun resetAllToDefault() {
        if (_uiState.value.isLoading) return
        resetColorsToDefault()
        resetFontToDefault()
        resetBackgroundToDefault()
    }

    fun importCustomColorScheme(uri: Uri) {
        colorReqSeq.incrementAndGet()
        viewModelScope.launch {
            _uiState.update { it.copy(isApplyingColor = true) }
            val result = repository.importCustomColorScheme(uri)
            val app = getApplication<Application>()
            result.fold(
                onSuccess = { palette ->
                    val label = app.getString(R.string.styling_custom_color_file)
                    persistedColorId = STYLING_CUSTOM_ID
                    persistedPalette = palette
                    persistedColorLabel = label
                    _uiState.update { state ->
                        state.copy(
                            activeColorId = STYLING_CUSTOM_ID,
                            previewPalette = palette,
                            previewColorLabel = label,
                            isApplyingColor = false,
                            statusMessage = app.getString(R.string.styling_import_color_success)
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update { state ->
                        state.copy(
                            isApplyingColor = false,
                            statusMessage = app.getString(
                                R.string.styling_error_apply_color,
                                err.localizedMessage ?: app.getString(R.string.common_error)
                            )
                        )
                    }
                }
            )
        }
    }

    fun importCustomFont(uri: Uri) {
        fontReqSeq.incrementAndGet()
        viewModelScope.launch {
            _uiState.update { it.copy(isApplyingFont = true) }
            val result = repository.importCustomFont(uri)
            val app = getApplication<Application>()
            result.fold(
                onSuccess = { typeface ->
                    val fontFamily = FontFamily(typeface)
                    val label = app.getString(R.string.styling_custom_font_file)
                    persistedFontId = STYLING_CUSTOM_ID
                    persistedFontLabel = label
                    persistedFontFamily = fontFamily
                    _uiState.update { state ->
                        state.copy(
                            activeFontId = STYLING_CUSTOM_ID,
                            previewFontFamily = fontFamily,
                            previewFontLabel = label,
                            isApplyingFont = false,
                            statusMessage = app.getString(R.string.styling_import_font_success)
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update { state ->
                        state.copy(
                            isApplyingFont = false,
                            statusMessage = app.getString(
                                R.string.styling_error_apply_font,
                                err.localizedMessage ?: app.getString(R.string.common_error)
                            )
                        )
                    }
                }
            )
        }
    }

    fun openColorLicense(item: ColorThemeItem) {
        licenseJob?.cancel()
        licenseJob = viewModelScope.launch {
            try {
                val text = repository.loadColorLicenseText(item.id) ?: return@launch
                _uiState.update {
                    it.copy(
                        licenseDialogTitle = item.displayName,
                        licenseDialogContent = text
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    fun openFontLicense(item: FontItem) {
        licenseJob?.cancel()
        licenseJob = viewModelScope.launch {
            try {
                val text = repository.loadFontLicenseText(item) ?: return@launch
                _uiState.update {
                    it.copy(
                        licenseDialogTitle = item.displayName,
                        licenseDialogContent = text
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    fun dismissLicense() {
        licenseJob?.cancel()
        licenseJob = null
        _uiState.update {
            it.copy(licenseDialogTitle = null, licenseDialogContent = null)
        }
    }

    fun consumeStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    private fun filterFonts(
        source: List<FontItem>,
        query: String
    ): List<FontItem> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return source
        return source.filter { item ->
            item.displayName.contains(trimmed, ignoreCase = true) ||
                item.fileName.contains(trimmed, ignoreCase = true) ||
                item.badge.contains(trimmed, ignoreCase = true)
        }
    }

    companion object {
        private const val SEARCH_DEBOUNCE_MS = 90L
    }
}
