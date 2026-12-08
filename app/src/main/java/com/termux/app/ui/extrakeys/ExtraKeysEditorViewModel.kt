package com.termux.app.ui.extrakeys

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.termux.app.extrakeys.EditableExtraKey
import com.termux.app.extrakeys.EditableExtraKeySpec
import com.termux.app.extrakeys.ExtraKeyCatalog
import com.termux.app.extrakeys.ExtraKeyCategory
import com.termux.app.extrakeys.ExtraKeysConfigSerializer
import com.termux.app.extrakeys.ExtraKeysLayoutPreset
import com.termux.app.extrakeys.ExtraKeysRepository
import com.termux.app.extrakeys.PaletteKeyTemplate
import com.termux.app.extrakeys.normalizeSpecValue
import com.termux.shared.termux.settings.properties.TermuxPropertyConstants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

sealed interface ExtraKeysEditorEvent {
    data class SaveSucceeded(val file: File) : ExtraKeysEditorEvent
    data class SaveFailed(val message: String) : ExtraKeysEditorEvent
}

@Immutable
data class ExtraKeysEditorUiState(
    val rows: List<List<EditableExtraKey>> = emptyList(),
    val styleId: String = TermuxPropertyConstants.DEFAULT_IVALUE_EXTRA_KEYS_STYLE,
    val allCaps: Boolean = true,
    val activeRowIndex: Int = 0,
    val selectedKeyId: String? = null,
    val selectedCategory: ExtraKeyCategory = ExtraKeyCategory.FUNCTION,
    val searchQuery: String = "",
    val isDirty: Boolean = false,
    val isSaving: Boolean = false,
    val warningMessage: String? = null,
    val editingTargetKey: EditableExtraKey? = null,
    val showCustomKeyDialog: Boolean = false
) {
    val selectedKeyLocation: Pair<Int, Int>?
        get() {
            val id = selectedKeyId ?: return null
            rows.forEachIndexed { rowIdx, row ->
                row.forEachIndexed { colIdx, key ->
                    if (key.id == id) return rowIdx to colIdx
                }
            }
            return null
        }

    val selectedKey: EditableExtraKey?
        get() {
            val (r, c) = selectedKeyLocation ?: return null
            return rows.getOrNull(r)?.getOrNull(c)
        }

    val filteredCatalog: List<PaletteKeyTemplate>
        get() {
            val query = searchQuery.trim()
            val base = if (query.isEmpty()) {
                ExtraKeyCatalog.templatesFor(selectedCategory)
            } else {
                ExtraKeyCatalog.allTemplates
            }
            if (query.isEmpty()) return base
            return base.filter { template ->
                template.key.contains(query, ignoreCase = true) ||
                    (template.customDisplay?.contains(query, ignoreCase = true) == true) ||
                    template.description.contains(query, ignoreCase = true)
            }
        }
}

class ExtraKeysEditorViewModel(
    private val repository: ExtraKeysRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : ViewModel() {

    private val _uiState = MutableStateFlow(ExtraKeysEditorUiState())
    val uiState: StateFlow<ExtraKeysEditorUiState> = _uiState.asStateFlow()

    private val _events = Channel<ExtraKeysEditorEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private var loadJob: Job? = null

    init {
        load()
    }

    fun load() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            try {
                val loaded = withContext(ioDispatcher) { repository.loadConfig() }
                val firstKeyId = loaded.rows.firstOrNull()?.firstOrNull()?.id
                _uiState.value = ExtraKeysEditorUiState(
                    rows = loaded.rows,
                    styleId = loaded.styleId,
                    allCaps = loaded.allCaps,
                    activeRowIndex = 0,
                    selectedKeyId = firstKeyId,
                    selectedCategory = ExtraKeyCategory.FUNCTION,
                    isDirty = false,
                    warningMessage = loaded.warningMessage
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(warningMessage = e.message ?: "Failed to load extra keys configuration")
                }
            }
        }
    }

    fun selectCategory(category: ExtraKeyCategory) {
        _uiState.update { it.copy(selectedCategory = category) }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun selectRow(rowIndex: Int) {
        _uiState.update { state ->
            val clamped = rowIndex.coerceIn(0, (state.rows.size - 1).coerceAtLeast(0))
            state.copy(activeRowIndex = clamped)
        }
    }

    fun addRow() {
        _uiState.update { state ->
            val updated = state.rows + listOf(emptyList())
            state.copy(
                rows = updated,
                activeRowIndex = updated.lastIndex,
                isDirty = true
            )
        }
    }

    fun removeRow(rowIndex: Int) {
        _uiState.update { state ->
            if (state.rows.size <= 1 || rowIndex !in state.rows.indices) return@update state
            val removedIds = state.rows[rowIndex].map { it.id }.toSet()
            val updated = state.rows.filterIndexed { idx, _ -> idx != rowIndex }
            val nextActive = state.activeRowIndex.coerceIn(0, updated.lastIndex)
            val nextSelected = if (state.selectedKeyId in removedIds) {
                updated.getOrNull(nextActive)?.firstOrNull()?.id
            } else {
                state.selectedKeyId
            }
            state.copy(
                rows = updated,
                activeRowIndex = nextActive,
                selectedKeyId = nextSelected,
                isDirty = true
            )
        }
    }

    fun selectKey(keyId: String?) {
        _uiState.update { state ->
            val rowIdx = if (keyId != null) {
                state.rows.indexOfFirst { row -> row.any { it.id == keyId } }
                    .takeIf { it >= 0 } ?: state.activeRowIndex
            } else {
                state.activeRowIndex
            }
            state.copy(selectedKeyId = keyId, activeRowIndex = rowIdx)
        }
    }

    fun openMacroEditor(keyId: String) {
        _uiState.update { state ->
            val target = state.rows.asSequence().flatten().firstOrNull { it.id == keyId }
            state.copy(
                selectedKeyId = keyId,
                editingTargetKey = target
            )
        }
    }

    fun dismissMacroEditor() {
        _uiState.update { it.copy(editingTargetKey = null) }
    }

    fun openCustomKeyDialog() {
        _uiState.update { it.copy(showCustomKeyDialog = true) }
    }

    fun dismissCustomKeyDialog() {
        _uiState.update { it.copy(showCustomKeyDialog = false) }
    }

    fun applyKeyEdit(keyId: String, tap: EditableExtraKeySpec, popup: EditableExtraKeySpec?) {
        val cleanedTap = tap.copy(
            value = normalizeSpecValue(tap.value, tap.isMacro),
            display = tap.display?.trim()?.takeIf { it.isNotEmpty() }
        )
        if (cleanedTap.value.isEmpty()) return

        val cleanedPopup = popup?.let { p ->
            val trimmed = normalizeSpecValue(p.value, p.isMacro)
            if (trimmed.isEmpty()) null else p.copy(
                value = trimmed,
                display = p.display?.trim()?.takeIf { it.isNotEmpty() }
            )
        }

        _uiState.update { state ->
            var targetRowIdx = -1
            var targetColIdx = -1
            var foundItem: EditableExtraKey? = null
            for (r in state.rows.indices) {
                val row = state.rows[r]
                for (c in row.indices) {
                    if (row[c].id == keyId) {
                        targetRowIdx = r
                        targetColIdx = c
                        foundItem = row[c]
                        break
                    }
                }
                if (foundItem != null) break
            }
            if (foundItem == null) return@update state
            val nextRows = state.rows.toMutableList()
            val nextRow = nextRows[targetRowIdx].toMutableList()
            nextRow[targetColIdx] = foundItem.copy(tap = cleanedTap, popup = cleanedPopup)
            nextRows[targetRowIdx] = nextRow
            state.copy(
                rows = nextRows,
                editingTargetKey = null,
                isDirty = true
            )
        }
    }

    fun addKeyFromTemplate(
        template: PaletteKeyTemplate,
        targetRow: Int = _uiState.value.activeRowIndex,
        targetIndex: Int? = null
    ) {
        val newItem = EditableExtraKey(
            id = UUID.randomUUID().toString(),
            tap = EditableExtraKeySpec(
                value = template.key,
                isMacro = template.isMacro,
                display = template.customDisplay
            ),
            popup = template.defaultPopup
        )
        insertKeyItem(newItem, targetRow, targetIndex)
    }

    fun addCustomKey(
        tap: EditableExtraKeySpec,
        popup: EditableExtraKeySpec?,
        targetRow: Int = _uiState.value.activeRowIndex
    ) {
        val cleanedTap = tap.copy(
            value = normalizeSpecValue(tap.value, tap.isMacro),
            display = tap.display?.trim()?.takeIf { it.isNotEmpty() }
        )
        if (cleanedTap.value.isEmpty()) return
        val cleanedPopup = popup?.let { p ->
            val trimmed = normalizeSpecValue(p.value, p.isMacro)
            if (trimmed.isEmpty()) null else p.copy(
                value = trimmed,
                display = p.display?.trim()?.takeIf { it.isNotEmpty() }
            )
        }
        val newItem = EditableExtraKey(
            id = UUID.randomUUID().toString(),
            tap = cleanedTap,
            popup = cleanedPopup
        )
        insertKeyItem(newItem, targetRow, null)
        _uiState.update { it.copy(showCustomKeyDialog = false) }
    }

    private fun insertKeyItem(item: EditableExtraKey, targetRow: Int, targetIndex: Int?) {
        _uiState.update { state ->
            val nextRows = state.rows.toMutableList()
            if (nextRows.isEmpty()) {
                nextRows.add(listOf(item))
                return@update state.copy(
                    rows = nextRows,
                    activeRowIndex = 0,
                    selectedKeyId = item.id,
                    isDirty = true
                )
            }
            val safeRow = targetRow.coerceIn(0, nextRows.lastIndex)
            val nextRow = nextRows[safeRow].toMutableList()
            val insertAt = (targetIndex ?: nextRow.size).coerceIn(0, nextRow.size)
            nextRow.add(insertAt, item)
            nextRows[safeRow] = nextRow
            state.copy(
                rows = nextRows,
                activeRowIndex = safeRow,
                selectedKeyId = item.id,
                isDirty = true
            )
        }
    }

    fun duplicateKey(keyId: String) {
        _uiState.update { state ->
            var targetRow = -1
            var targetCol = -1
            var sourceKey: EditableExtraKey? = null
            for (r in state.rows.indices) {
                val row = state.rows[r]
                val c = row.indexOfFirst { it.id == keyId }
                if (c >= 0) {
                    targetRow = r
                    targetCol = c
                    sourceKey = row[c]
                    break
                }
            }
            if (sourceKey == null) return@update state
            val copy = sourceKey.copy(id = UUID.randomUUID().toString())
            val nextRows = state.rows.toMutableList()
            val nextRow = nextRows[targetRow].toMutableList()
            nextRow.add(targetCol + 1, copy)
            nextRows[targetRow] = nextRow
            state.copy(
                rows = nextRows,
                selectedKeyId = copy.id,
                isDirty = true
            )
        }
    }

    fun deleteKey(keyId: String) {
        _uiState.update { state ->
            var removedRow = -1
            var removedCol = -1
            for (r in state.rows.indices) {
                val c = state.rows[r].indexOfFirst { it.id == keyId }
                if (c >= 0) {
                    removedRow = r
                    removedCol = c
                    break
                }
            }
            if (removedRow < 0) return@update state
            val nextRows = state.rows.toMutableList()
            val nextRow = nextRows[removedRow].toMutableList()
            nextRow.removeAt(removedCol)
            nextRows[removedRow] = nextRow
            val nextSelected = if (state.selectedKeyId == keyId) {
                nextRow.getOrNull(removedCol.coerceAtMost((nextRow.size - 1).coerceAtLeast(0)))?.id
                    ?: nextRows.firstOrNull { it.isNotEmpty() }?.firstOrNull()?.id
            } else {
                state.selectedKeyId
            }
            state.copy(
                rows = nextRows,
                selectedKeyId = nextSelected,
                editingTargetKey = if (state.editingTargetKey?.id == keyId) null else state.editingTargetKey,
                isDirty = true
            )
        }
    }

    /**
     * Moves a cell from `(fromRow, fromCol)` into insertion slot `(toRow, insertBeforeCol)`.
     */
    fun moveKey(fromRow: Int, fromCol: Int, toRow: Int, insertBeforeCol: Int) {
        _uiState.update { state ->
            if (fromRow !in state.rows.indices || toRow !in state.rows.indices) return@update state
            val sourceRow = state.rows[fromRow]
            if (fromCol !in sourceRow.indices) return@update state

            val nextRows = state.rows.toMutableList()
            val mutableFrom = sourceRow.toMutableList()
            val moving = mutableFrom.removeAt(fromCol)
            nextRows[fromRow] = mutableFrom
            val mutableDest = if (fromRow == toRow) mutableFrom else nextRows[toRow].toMutableList()
            val adjustedCol = if (fromRow == toRow && insertBeforeCol > fromCol) {
                insertBeforeCol - 1
            } else {
                insertBeforeCol
            }.coerceIn(0, mutableDest.size)
            mutableDest.add(adjustedCol, moving)
            nextRows[toRow] = mutableDest

            state.copy(
                rows = nextRows,
                activeRowIndex = toRow,
                selectedKeyId = moving.id,
                isDirty = true
            )
        }
    }

    fun nudgeSelectedKey(delta: Int) {
        _uiState.update { state ->
            val (r, c) = state.selectedKeyLocation ?: return@update state
            val row = state.rows.getOrNull(r) ?: return@update state
            val targetCol = (c + delta).coerceIn(0, row.lastIndex)
            if (targetCol == c) return@update state
            val nextRows = state.rows.toMutableList()
            val nextRow = row.toMutableList()
            val item = nextRow.removeAt(c)
            nextRow.add(targetCol, item)
            nextRows[r] = nextRow
            state.copy(
                rows = nextRows,
                isDirty = true
            )
        }
    }

    fun setStyleId(styleId: String) {
        _uiState.update {
            if (it.styleId == styleId) it else it.copy(styleId = styleId, isDirty = true)
        }
    }

    fun applyPreset(preset: ExtraKeysLayoutPreset) {
        _uiState.update { state ->
            val parsed = ExtraKeysConfigSerializer.parse(preset.json, state.styleId)
            state.copy(
                rows = parsed.rows,
                activeRowIndex = 0,
                selectedKeyId = parsed.rows.firstOrNull()?.firstOrNull()?.id,
                warningMessage = parsed.warningMessage,
                isDirty = true
            )
        }
    }

    fun resetToDefault() {
        applyPreset(ExtraKeysLayoutPreset.DEFAULT)
    }

    fun dismissWarning() {
        _uiState.update { it.copy(warningMessage = null) }
    }

    fun save() {
        val snapshot = _uiState.value
        if (snapshot.isSaving) return
        _uiState.update { it.copy(isSaving = true, warningMessage = null) }

        viewModelScope.launch {
            val result = withContext(ioDispatcher) {
                repository.saveConfig(rows = snapshot.rows, styleId = snapshot.styleId)
            }
            result.fold(
                onSuccess = { savedFile ->
                    _uiState.update {
                        val stillMatchesSnapshot = it.rows == snapshot.rows && it.styleId == snapshot.styleId
                        it.copy(
                            isSaving = false,
                            isDirty = if (stillMatchesSnapshot) false else it.isDirty
                        )
                    }
                    _events.send(ExtraKeysEditorEvent.SaveSucceeded(savedFile))
                },
                onFailure = { err ->
                    val message = err.message ?: "Failed to save extra keys configuration"
                    _uiState.update {
                        it.copy(
                            isSaving = false,
                            warningMessage = message
                        )
                    }
                    _events.send(ExtraKeysEditorEvent.SaveFailed(message))
                }
            )
        }
    }

    class Factory(private val repository: ExtraKeysRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            ExtraKeysEditorViewModel(repository) as T
    }
}
