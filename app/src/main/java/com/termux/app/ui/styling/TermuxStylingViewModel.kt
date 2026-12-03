package com.termux.app.ui.styling

import android.app.Application
import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.font.FontFamily
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.termux.R
import com.termux.app.styling.ColorFilter
import com.termux.app.styling.ColorPalettePreview
import com.termux.app.styling.ColorThemeItem
import com.termux.app.styling.FontItem
import com.termux.app.styling.STYLING_CUSTOM_ID
import com.termux.app.styling.STYLING_DEFAULT_ID
import com.termux.app.styling.StylingTab
import com.termux.app.styling.TermuxStylingRepository
import com.termux.terminal.TerminalColorScheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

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
    val previewPalette: ColorPalettePreview = ColorPalettePreview.fromScheme(TerminalColorScheme()),
    val previewFontFamily: FontFamily = FontFamily.Monospace,
    val previewColorLabel: String = TermuxStylingRepository.DEFAULT_COLOR_LABEL,
    val previewFontLabel: String = TermuxStylingRepository.DEFAULT_FONT_LABEL,
    val isApplyingColor: Boolean = false,
    val isApplyingFont: Boolean = false,
    val licenseDialogTitle: String? = null,
    val licenseDialogContent: String? = null,
    val statusMessage: String? = null
) {
    val isApplying: Boolean
        get() = isApplyingColor || isApplyingFont
}

class TermuxStylingViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = TermuxStylingRepository(application)

    private val _uiState = MutableStateFlow(StylingUiState())
    val uiState: StateFlow<StylingUiState> = _uiState.asStateFlow()

    private var colorQueryJob: Job? = null
    private var licenseJob: Job? = null
    private var defaultColorTheme: ColorThemeItem? = null

    private val colorApplyChannel = Channel<ColorThemeItem>(Channel.CONFLATED)
    private val fontApplyChannel = Channel<FontItem>(Channel.CONFLATED)

    init {
        startColorApplyConsumer()
        startFontApplyConsumer()
        loadInitialData()
    }

    private fun startColorApplyConsumer() {
        viewModelScope.launch {
            for (item in colorApplyChannel) {
                val result = try {
                    repository.applyColorTheme(item)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                }
                _uiState.update { state ->
                    val isStillLatest = state.activeColorId == item.id
                    state.copy(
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
            for (item in fontApplyChannel) {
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
                _uiState.update { state ->
                    val isStillLatest = state.activeFontId == item.id
                    state.copy(
                        previewFontFamily = if (isStillLatest && typeface != null) FontFamily(typeface) else state.previewFontFamily,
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
            try {
                coroutineScope {
                    val colorsDeferred = async { repository.loadColorThemes() }
                    val fontsDeferred = async { repository.loadFonts() }
                    val activeColorDeferred = async { repository.detectActiveColorId() }
                    val activeFontDeferred = async { repository.detectActiveFontId() }

                    val colors = colorsDeferred.await()
                    val fonts = fontsDeferred.await()
                    val activeColorId = activeColorDeferred.await()
                    val activeFontId = activeFontDeferred.await()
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

                    _uiState.update { state ->
                        val resolvedColors = if (state.searchQuery == cur.searchQuery && state.colorFilter == cur.colorFilter) {
                            initialFilteredColors
                        } else {
                            state.filteredColors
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
                            previewFontLabel = initialFontLabel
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

    fun selectTab(tab: StylingTab) {
        _uiState.update { it.copy(selectedTab = tab) }
    }

    fun updateSearch(query: String) {
        val filter = _uiState.value.colorFilter
        _uiState.update { state ->
            state.copy(
                searchQuery = query,
                filteredFonts = filterFonts(state.allFonts, query)
            )
        }
        refreshColorQuery(query, filter)
    }

    fun selectColorFilter(filter: ColorFilter) {
        val query = _uiState.value.searchQuery
        _uiState.update { it.copy(colorFilter = filter) }
        refreshColorQuery(query, filter)
    }

    private fun refreshColorQuery(query: String, filter: ColorFilter) {
        colorQueryJob?.cancel()
        colorQueryJob = viewModelScope.launch {
            try {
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
        _uiState.update {
            it.copy(
                activeColorId = item.id,
                previewPalette = item.palette,
                previewColorLabel = item.displayName,
                isApplyingColor = true
            )
        }
        colorApplyChannel.trySend(item)
    }

    fun selectFont(item: FontItem) {
        _uiState.update {
            it.copy(
                activeFontId = item.id,
                previewFontLabel = item.displayName,
                isApplyingFont = true
            )
        }
        fontApplyChannel.trySend(item)
    }

    fun resetColorsToDefault() {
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
        val defaultFont = _uiState.value.allFonts.firstOrNull { it.isDefault } ?: return
        selectFont(defaultFont)
    }

    fun resetAllToDefault() {
        resetColorsToDefault()
        resetFontToDefault()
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
}
