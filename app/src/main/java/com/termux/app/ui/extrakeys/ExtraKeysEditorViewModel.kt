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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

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
            val updated = state.rows.map { row ->
                row.map { item ->
                    if (item.id == keyId) item.copy(tap = cleanedTap, popup = cleanedPopup) else item
                }
            }
            state.copy(
                rows = updated,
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
            val mutableRows = state.rows.map { it.toMutableList() }.toMutableList()
            if (mutableRows.isEmpty()) {
                mutableRows.add(mutableListOf())
            }
            val safeRow = targetRow.coerceIn(0, mutableRows.lastIndex)
            val row = mutableRows[safeRow]
            val insertAt = (targetIndex ?: row.size).coerceIn(0, row.size)
            row.add(insertAt, item)
            state.copy(
                rows = mutableRows.map { it.toList() },
                activeRowIndex = safeRow,
                selectedKeyId = item.id,
                isDirty = true
            )
        }
    }

    fun duplicateKey(keyId: String) {
        _uiState.update { state ->
            val mutableRows = state.rows.map { it.toMutableList() }.toMutableList()
            var duplicatedId: String? = null
            for (r in mutableRows.indices) {
                val col = mutableRows[r].indexOfFirst { it.id == keyId }
                if (col >= 0) {
                    val copy = mutableRows[r][col].copy(id = UUID.randomUUID().toString())
                    mutableRows[r].add(col + 1, copy)
                    duplicatedId = copy.id
                    break
                }
            }
            if (duplicatedId == null) return@update state
            state.copy(
                rows = mutableRows.map { it.toList() },
                selectedKeyId = duplicatedId,
                isDirty = true
            )
        }
    }

    fun deleteKey(keyId: String) {
        _uiState.update { state ->
            val mutableRows = state.rows.map { it.toMutableList() }.toMutableList()
            var removedRow = -1
            var removedCol = -1
            for (r in mutableRows.indices) {
                val c = mutableRows[r].indexOfFirst { it.id == keyId }
                if (c >= 0) {
                    mutableRows[r].removeAt(c)
                    removedRow = r
                    removedCol = c
                    break
                }
            }
            if (removedRow < 0) return@update state
            val nextSelected = if (state.selectedKeyId == keyId) {
                val rowList = mutableRows.getOrNull(removedRow).orEmpty()
                rowList.getOrNull(removedCol.coerceAtMost((rowList.size - 1).coerceAtLeast(0)))?.id
                    ?: mutableRows.firstOrNull { it.isNotEmpty() }?.firstOrNull()?.id
            } else {
                state.selectedKeyId
            }
            state.copy(
                rows = mutableRows.map { it.toList() },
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

            val mutableRows = state.rows.map { it.toMutableList() }.toMutableList()
            val moving = mutableRows[fromRow].removeAt(fromCol)
            val destRow = mutableRows[toRow]
            val adjustedCol = if (fromRow == toRow && insertBeforeCol > fromCol) {
                insertBeforeCol - 1
            } else {
                insertBeforeCol
            }.coerceIn(0, destRow.size)
            destRow.add(adjustedCol, moving)

            state.copy(
                rows = mutableRows.map { it.toList() },
                activeRowIndex = toRow,
                selectedKeyId = moving.id,
                isDirty = true
            )
        }
    }

    fun nudgeSelectedKey(delta: Int) {
        val state = _uiState.value
        val (r, c) = state.selectedKeyLocation ?: return
        val row = state.rows.getOrNull(r) ?: return
        val targetCol = (c + delta).coerceIn(0, row.lastIndex)
        if (targetCol == c) return
        val mutableRows = state.rows.map { it.toMutableList() }.toMutableList()
        val item = mutableRows[r].removeAt(c)
        mutableRows[r].add(targetCol, item)
        _uiState.update {
            it.copy(
                rows = mutableRows.map { rowList -> rowList.toList() },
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

    fun save(onSuccess: (File) -> Unit, onFailure: (Throwable) -> Unit) {
        val snapshot = _uiState.value
        if (snapshot.isSaving) return
        _uiState.update { it.copy(isSaving = true, warningMessage = null) }

        viewModelScope.launch {
            val result = withContext(ioDispatcher) {
                repository.saveConfig(rows = snapshot.rows, styleId = snapshot.styleId)
            }
            result.fold(
                onSuccess = { savedFile ->
                    _uiState.update { it.copy(isSaving = false, isDirty = false) }
                    onSuccess(savedFile)
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isSaving = false,
                            warningMessage = err.message ?: "Failed to save extra keys configuration"
                        )
                    }
                    onFailure(err)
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
