package com.termux.app.ui.extrakeys

import com.termux.shared.ui.TermuxToastBus
import com.termux.shared.ui.ToastTone
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.termux.R
import com.termux.app.extrakeys.EditableExtraKey
import com.termux.app.extrakeys.EditableExtraKeySpec
import com.termux.app.extrakeys.ExtraKeyCategory
import com.termux.app.extrakeys.ExtraKeysLayoutPreset
import com.termux.app.extrakeys.ExtraKeysStyleOption
import com.termux.app.extrakeys.PaletteKeyTemplate
import com.termux.app.extrakeys.resolveKeyDisplay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExtraKeysEditorScreen(
    viewModel: ExtraKeysEditorViewModel,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val haptic = LocalHapticFeedback.current
    val snackbarHostState = remember { SnackbarHostState() }
    val savedMessage = stringResource(R.string.extra_keys_editor_saved_message)
    val latestOnNavigateBack by rememberUpdatedState(onNavigateBack)

    LaunchedEffect(viewModel) {
        withContext(Dispatchers.Main.immediate) {
            viewModel.events.collect { event ->
                when (event) {
                    is ExtraKeysEditorEvent.SaveSucceeded -> {
                        TermuxToastBus.show(savedMessage, false, ToastTone.SUCCESS)
                        latestOnNavigateBack()
                    }
                    is ExtraKeysEditorEvent.SaveFailed -> {
                        snackbarHostState.showSnackbar(event.message)
                    }
                }
            }
        }
    }

    var showPresetMenu by remember { mutableStateOf(false) }
    var showStyleMenu by remember { mutableStateOf(false) }
    var showSearchBar by remember { mutableStateOf(false) }

    // Root-relative coordinate tracking for cross-container drag and drop.
    // Stored in non-Snapshot holders so onGloballyPositioned never triggers recomposition loops.
    val layoutBounds = remember { EditorLayoutBounds() }
    var dragState by remember { mutableStateOf<ActiveDragState?>(null) }
    val dragPointerState = remember { mutableStateOf(Offset.Zero) }

    val latestRows by rememberUpdatedState(state.rows)
    val latestStyleId by rememberUpdatedState(state.styleId)

    fun computeDropTarget(pointerInRoot: Offset, payload: DragPayload): DropTarget? {
        if (payload is DragPayload.GridKey && layoutBounds.trashBounds?.inflate(18f)?.contains(pointerInRoot) == true) {
            return DropTarget.Trash
        }

        val currentRows = latestRows
        for (rowIdx in currentRows.indices) {
            val rawRowRect = layoutBounds.rowBounds[rowIdx] ?: continue
            val topBound = if (rowIdx == 0) rawRowRect.top - 20f else rawRowRect.top
            val bottomBound = if (rowIdx == currentRows.lastIndex) rawRowRect.bottom + 20f else rawRowRect.bottom
            val withinVertical = pointerInRoot.y in topBound..bottomBound
            val withinHorizontal = pointerInRoot.x in (rawRowRect.left - 120f)..(rawRowRect.right + 120f)
            if (!withinVertical || !withinHorizontal) continue

            val rowKeys = currentRows[rowIdx]
            if (rowKeys.isEmpty()) {
                return DropTarget.RowSlot(rowIdx, 0)
            }

            var insertAt = rowKeys.size
            for (colIdx in rowKeys.indices) {
                val cellRect = layoutBounds.cellBoundsById[rowKeys[colIdx].id] ?: continue
                if (pointerInRoot.x < cellRect.center.x) {
                    insertAt = colIdx
                    break
                }
            }
            return DropTarget.RowSlot(rowIdx, insertAt)
        }
        return null
    }

    fun finishDrag() {
        val current = dragState ?: return
        val target = current.hoverTarget
        dragState = null
        when (val payload = current.payload) {
            is DragPayload.GridKey -> when (target) {
                is DropTarget.Trash -> {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    viewModel.deleteKey(payload.key.id)
                }
                is DropTarget.RowSlot -> {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    viewModel.moveKey(payload.fromRow, payload.fromCol, target.rowIndex, target.insertCol)
                }
                null -> Unit
            }
            is DragPayload.CatalogTemplate -> {
                if (target is DropTarget.RowSlot) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    viewModel.addKeyFromTemplate(
                        template = payload.template,
                        targetRow = target.rowIndex,
                        targetIndex = target.insertCol
                    )
                }
            }
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.surface,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            ExtraKeysEditorTopBar(
                isSaving = state.isSaving,
                onNavigateBack = onNavigateBack,
                onReset = { viewModel.resetToDefault() },
                onSave = { viewModel.save() }
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .onGloballyPositioned { layoutBounds.rootOffsetInWindow = it.positionInRoot() }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 4.dp)
            ) {
                state.warningMessage?.let { warning ->
                    ExtraKeysWarningBanner(
                        warning = warning,
                        onDismiss = { viewModel.dismissWarning() }
                    )
                }

                ExtraKeysToolbarActions(
                    styleId = state.styleId,
                    showPresetMenu = showPresetMenu,
                    onTogglePresetMenu = { showPresetMenu = it },
                    onApplyPreset = { viewModel.applyPreset(it) },
                    showStyleMenu = showStyleMenu,
                    onToggleStyleMenu = { showStyleMenu = it },
                    onSelectStyle = { viewModel.setStyleId(it) },
                    onOpenCustomKey = { viewModel.openCustomKeyDialog() }
                )

                ExtraKeysGridPreviewCard(
                    rows = state.rows,
                    activeRowIndex = state.activeRowIndex,
                    selectedKeyId = state.selectedKeyId,
                    styleId = state.styleId,
                    allCaps = state.allCaps,
                    dragState = dragState,
                    layoutBounds = layoutBounds,
                    onSelectRow = { viewModel.selectRow(it) },
                    onAddRow = { viewModel.addRow() },
                    onRemoveRow = { viewModel.removeRow(it) },
                    onTapKey = { itemKey, isSelected ->
                        if (isSelected) {
                            viewModel.openMacroEditor(itemKey.id)
                        } else {
                            viewModel.selectKey(itemKey.id)
                        }
                    },
                    onStartGridDrag = { key, rowIdx, colIdx, pointer ->
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        val payload = DragPayload.GridKey(key = key, fromRow = rowIdx, fromCol = colIdx)
                        dragPointerState.value = pointer
                        dragState = ActiveDragState(
                            payload = payload,
                            label = resolveKeyDisplay(key.tap, latestStyleId),
                            popupHint = key.popup?.let { resolveKeyDisplay(it, latestStyleId) },
                            hoverTarget = computeDropTarget(pointer, payload)
                        )
                    },
                    onDragDelta = { delta ->
                        val current = dragState ?: return@ExtraKeysGridPreviewCard
                        val nextPointer = dragPointerState.value + delta
                        dragPointerState.value = nextPointer
                        val nextTarget = computeDropTarget(nextPointer, current.payload)
                        if (nextTarget != current.hoverTarget) {
                            dragState = current.copy(hoverTarget = nextTarget)
                        }
                    },
                    onDragEnd = { finishDrag() },
                    onDragCancel = { dragState = null }
                )

                ExtraKeysTrashDropZone(
                    visible = dragState?.payload is DragPayload.GridKey,
                    isHoveringTrash = dragState?.hoverTarget == DropTarget.Trash,
                    onTrashPositioned = { layoutBounds.trashBounds = it }
                )

                state.selectedKey?.let { activeSelectedKey ->
                    Spacer(modifier = Modifier.height(8.dp))
                    SelectedKeyInspectorBar(
                        selectedKey = activeSelectedKey,
                        styleId = state.styleId,
                        onNudgeLeft = { viewModel.nudgeSelectedKey(-1) },
                        onNudgeRight = { viewModel.nudgeSelectedKey(1) },
                        onEditMacro = { key -> viewModel.openMacroEditor(key.id) },
                        onDuplicate = { key -> viewModel.duplicateKey(key.id) },
                        onDelete = { key -> viewModel.deleteKey(key.id) }
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                ExtraKeysCatalogSection(
                    state = state,
                    showSearchBar = showSearchBar,
                    onToggleSearchBar = { next ->
                        showSearchBar = next
                        if (!next) viewModel.updateSearchQuery("")
                    },
                    onUpdateSearchQuery = { viewModel.updateSearchQuery(it) },
                    onSelectCategory = { viewModel.selectCategory(it) },
                    onTapTemplate = { template ->
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        viewModel.addKeyFromTemplate(template)
                    },
                    onStartCatalogDrag = { template, pointer ->
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        val payload = DragPayload.CatalogTemplate(template)
                        val label = resolveKeyDisplay(
                            EditableExtraKeySpec(
                                value = template.key,
                                isMacro = template.isMacro,
                                display = template.customDisplay
                            ),
                            latestStyleId
                        )
                        dragPointerState.value = pointer
                        dragState = ActiveDragState(
                            payload = payload,
                            label = label,
                            popupHint = null,
                            hoverTarget = computeDropTarget(pointer, payload)
                        )
                    },
                    onDragDelta = { delta ->
                        val current = dragState ?: return@ExtraKeysCatalogSection
                        val nextPointer = dragPointerState.value + delta
                        dragPointerState.value = nextPointer
                        val nextTarget = computeDropTarget(nextPointer, current.payload)
                        if (nextTarget != current.hoverTarget) {
                            dragState = current.copy(hoverTarget = nextTarget)
                        }
                    },
                    onDragEnd = { finishDrag() },
                    onDragCancel = { dragState = null }
                )
            }

            dragState?.let { activeDrag ->
                DragGhostBadge(
                    activeDrag = activeDrag,
                    pointerProvider = { dragPointerState.value },
                    rootOffsetInWindow = layoutBounds.rootOffsetInWindow
                )
            }
        }
    }

    state.editingTargetKey?.let { editingKey ->
        ExtraKeyMacroEditorDialog(
            title = stringResource(R.string.extra_keys_editor_macro_title),
            initialTap = editingKey.tap,
            initialPopup = editingKey.popup,
            styleId = state.styleId,
            allCaps = state.allCaps,
            onDismiss = { viewModel.dismissMacroEditor() },
            onApply = { newTap, newPopup ->
                viewModel.applyKeyEdit(editingKey.id, newTap, newPopup)
            }
        )
    }

    if (state.showCustomKeyDialog) {
        ExtraKeyMacroEditorDialog(
            title = stringResource(R.string.extra_keys_editor_custom_key_title),
            initialTap = EditableExtraKeySpec(value = "", isMacro = true, display = null),
            initialPopup = null,
            styleId = state.styleId,
            allCaps = state.allCaps,
            onDismiss = { viewModel.dismissCustomKeyDialog() },
            onApply = { newTap, newPopup ->
                viewModel.addCustomKey(newTap, newPopup)
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExtraKeysEditorTopBar(
    isSaving: Boolean,
    onNavigateBack: () -> Unit,
    onReset: () -> Unit,
    onSave: () -> Unit
) {
    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        navigationIcon = {
            IconButton(onClick = onNavigateBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.common_back)
                )
            }
        },
        title = {
            Text(
                text = stringResource(R.string.title_activity_extra_keys_editor),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        actions = {
            IconButton(
                onClick = onReset,
                modifier = Modifier.testTag("reset_extra_keys")
            ) {
                Icon(
                    imageVector = Icons.Default.RestartAlt,
                    contentDescription = stringResource(R.string.extra_keys_editor_reset_default)
                )
            }

            FilledTonalButton(
                onClick = onSave,
                enabled = !isSaving,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier
                    .padding(end = 8.dp)
                    .height(34.dp)
                    .testTag("save_extra_keys")
            ) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = if (isSaving) {
                        stringResource(R.string.extra_keys_editor_saving)
                    } else {
                        stringResource(R.string.extra_keys_editor_save)
                    },
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    )
}

@Composable
private fun ExtraKeysWarningBanner(
    warning: String,
    onDismiss: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Text(
                text = warning,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.extra_keys_editor_warning_dismiss))
            }
        }
    }
}

@Composable
private fun ExtraKeysToolbarActions(
    styleId: String,
    showPresetMenu: Boolean,
    onTogglePresetMenu: (Boolean) -> Unit,
    onApplyPreset: (ExtraKeysLayoutPreset) -> Unit,
    showStyleMenu: Boolean,
    onToggleStyleMenu: (Boolean) -> Unit,
    onSelectStyle: (String) -> Unit,
    onOpenCustomKey: () -> Unit
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
    ) {
        Box {
            OutlinedButton(
                onClick = { onTogglePresetMenu(true) },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier.height(34.dp)
            ) {
                Text(
                    text = stringResource(R.string.extra_keys_editor_presets),
                    style = MaterialTheme.typography.labelMedium
                )
                Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(18.dp))
            }
            DropdownMenu(
                expanded = showPresetMenu,
                onDismissRequest = { onTogglePresetMenu(false) }
            ) {
                ExtraKeysLayoutPreset.entries.forEach { preset ->
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(stringResource(preset.titleRes), fontWeight = FontWeight.Medium)
                                Text(
                                    stringResource(preset.subtitleRes),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        },
                        onClick = {
                            onTogglePresetMenu(false)
                            onApplyPreset(preset)
                        }
                    )
                }
            }
        }

        Box {
            val activeStyle = ExtraKeysStyleOption.entries.firstOrNull { it.styleId == styleId }
                ?: ExtraKeysStyleOption.DEFAULT
            OutlinedButton(
                onClick = { onToggleStyleMenu(true) },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier.height(34.dp)
            ) {
                Text(
                    text = "${stringResource(R.string.extra_keys_editor_style_label)} ${stringResource(activeStyle.labelRes)}",
                    style = MaterialTheme.typography.labelMedium
                )
                Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(18.dp))
            }
            DropdownMenu(
                expanded = showStyleMenu,
                onDismissRequest = { onToggleStyleMenu(false) }
            ) {
                ExtraKeysStyleOption.entries.forEach { option ->
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(stringResource(option.labelRes), fontWeight = FontWeight.Medium)
                                Text(
                                    stringResource(option.descriptionRes),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        },
                        onClick = {
                            onToggleStyleMenu(false)
                            onSelectStyle(option.styleId)
                        }
                    )
                }
            }
        }

        Spacer(modifier = Modifier.weight(1f))

        FilledTonalButton(
            onClick = onOpenCustomKey,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            modifier = Modifier
                .height(34.dp)
                .testTag("custom_key_button")
        ) {
            Icon(Icons.Default.AutoFixHigh, contentDescription = null, modifier = Modifier.size(15.dp))
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = stringResource(R.string.extra_keys_editor_custom_button),
                style = MaterialTheme.typography.labelMedium
            )
        }
    }
}

@Composable
private fun ExtraKeysGridPreviewCard(
    rows: List<List<EditableExtraKey>>,
    activeRowIndex: Int,
    selectedKeyId: String?,
    styleId: String,
    allCaps: Boolean,
    dragState: ActiveDragState?,
    layoutBounds: EditorLayoutBounds,
    onSelectRow: (Int) -> Unit,
    onAddRow: () -> Unit,
    onRemoveRow: (Int) -> Unit,
    onTapKey: (EditableExtraKey, Boolean) -> Unit,
    onStartGridDrag: (EditableExtraKey, Int, Int, Offset) -> Unit,
    onDragDelta: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit
) {
    val maxCols = rows.maxOfOrNull { it.size }?.coerceAtLeast(1) ?: 1
    val rowAccentColor = MaterialTheme.colorScheme.primary

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState())
                ) {
                    rows.forEachIndexed { rowIdx, _ ->
                        val isActiveRow = rowIdx == activeRowIndex
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = if (isActiveRow) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .clickable { onSelectRow(rowIdx) }
                        ) {
                            Text(
                                text = stringResource(R.string.extra_keys_editor_row_label, rowIdx + 1),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isActiveRow) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable(onClick = onAddRow)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = stringResource(R.string.extra_keys_editor_add_row),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(modifier = Modifier.width(2.dp))
                            Text(
                                text = stringResource(R.string.extra_keys_editor_add_row),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }

                if (rows.size > 1) {
                    IconButton(
                        onClick = { onRemoveRow(activeRowIndex) },
                        modifier = Modifier.size(24.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.extra_keys_editor_remove_row),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }

            HorizontalDivider(
                thickness = 0.6.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 3.dp, vertical = 3.dp)
            ) {
                rows.forEachIndexed { rowIdx, rowKeys ->
                    val isActiveRow = rowIdx == activeRowIndex
                    val isRowHovered = (dragState?.hoverTarget as? DropTarget.RowSlot)?.rowIndex == rowIdx

                    val rowModifier = Modifier
                        .fillMaxWidth()
                        .onGloballyPositioned { coords ->
                            if (coords.isAttached) {
                                layoutBounds.rowBounds[rowIdx] = coords.boundsInRoot()
                            }
                        }
                        .drawWithContent {
                            if (isRowHovered) {
                                drawRect(rowAccentColor.copy(alpha = 0.10f))
                            }
                            drawContent()
                            if (isRowHovered || (isActiveRow && rows.size > 1)) {
                                drawRect(
                                    color = if (isRowHovered) rowAccentColor else rowAccentColor.copy(alpha = 0.55f),
                                    topLeft = Offset.Zero,
                                    size = Size(2.dp.toPx(), size.height)
                                )
                            }
                        }

                    if (rowKeys.isEmpty()) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = rowModifier
                                .height(37.5.dp)
                                .clickable { onSelectRow(rowIdx) }
                        ) {
                            Text(
                                text = stringResource(R.string.extra_keys_editor_empty_row),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = rowModifier
                        ) {
                            rowKeys.forEachIndexed { colIdx, itemKey ->
                                key(itemKey.id) {
                                    val hoveredSlot = dragState?.hoverTarget as? DropTarget.RowSlot
                                    val showLeadingIndicator = hoveredSlot != null &&
                                        hoveredSlot.rowIndex == rowIdx &&
                                        hoveredSlot.insertCol == colIdx
                                    val showTrailingIndicator = hoveredSlot != null &&
                                        hoveredSlot.rowIndex == rowIdx &&
                                        colIdx == rowKeys.lastIndex &&
                                        hoveredSlot.insertCol >= rowKeys.size

                                    val isDraggingThisCell =
                                        (dragState?.payload as? DragPayload.GridKey)?.key?.id == itemKey.id
                                    val isSelected = selectedKeyId == itemKey.id
                                    val displayLabel = resolveKeyDisplay(itemKey.tap, styleId)
                                    val popupLabel = itemKey.popup?.let { resolveKeyDisplay(it, styleId) }

                                    val latestKey by rememberUpdatedState(itemKey)
                                    val latestRowIdx by rememberUpdatedState(rowIdx)
                                    val latestColIdx by rememberUpdatedState(colIdx)
                                    val tileCoordsHolder = remember { CoordinatesHolder() }

                                    GridKeyTile(
                                        displayLabel = displayLabel,
                                        popupLabel = popupLabel,
                                        allCaps = allCaps,
                                        maxCols = maxCols,
                                        isSelected = isSelected,
                                        isDraggingGhost = isDraggingThisCell,
                                        showLeadingIndicator = showLeadingIndicator,
                                        showTrailingIndicator = showTrailingIndicator,
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(horizontal = 2.dp, vertical = 2.5.dp)
                                            .testTag("grid_key_${rowIdx}_${colIdx}")
                                            .onGloballyPositioned { coords ->
                                                tileCoordsHolder.coords = coords
                                                if (coords.isAttached) {
                                                    layoutBounds.cellBoundsById[itemKey.id] = coords.boundsInRoot()
                                                }
                                            }
                                            .tapOrLongPressDrag(
                                                key1 = itemKey.id,
                                                onTap = { onTapKey(itemKey, isSelected) },
                                                onDragStart = { startOffset ->
                                                    val coords = tileCoordsHolder.coords
                                                    if (coords != null && coords.isAttached) {
                                                        onStartGridDrag(
                                                            latestKey,
                                                            latestRowIdx,
                                                            latestColIdx,
                                                            coords.localToRoot(startOffset)
                                                        )
                                                    }
                                                },
                                                onDrag = onDragDelta,
                                                onDragEnd = onDragEnd,
                                                onDragCancel = onDragCancel
                                            )
                                    )
                                }
                            }

                            if (rowKeys.size < maxCols) {
                                Spacer(modifier = Modifier.weight((maxCols - rowKeys.size).toFloat()))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExtraKeysTrashDropZone(
    visible: Boolean,
    isHoveringTrash: Boolean,
    onTrashPositioned: (androidx.compose.ui.geometry.Rect) -> Unit
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(),
        exit = fadeOut()
    ) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = if (isHoveringTrash) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
            border = BorderStroke(
                width = if (isHoveringTrash) 2.dp else 1.dp,
                color = MaterialTheme.colorScheme.error
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp)
                .onGloballyPositioned { coords ->
                    if (coords.isAttached) {
                        onTrashPositioned(coords.boundsInRoot())
                    }
                }
        ) {
            Row(
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(vertical = 9.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = null,
                    tint = if (isHoveringTrash) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.extra_keys_editor_trash_drop),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isHoveringTrash) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onErrorContainer
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExtraKeysCatalogSection(
    state: ExtraKeysEditorUiState,
    showSearchBar: Boolean,
    onToggleSearchBar: (Boolean) -> Unit,
    onUpdateSearchQuery: (String) -> Unit,
    onSelectCategory: (ExtraKeyCategory) -> Unit,
    onTapTemplate: (PaletteKeyTemplate) -> Unit,
    onStartCatalogDrag: (PaletteKeyTemplate, Offset) -> Unit,
    onDragDelta: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = stringResource(R.string.extra_keys_editor_catalog_title),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f)
        )
        IconButton(
            onClick = { onToggleSearchBar(!(showSearchBar || state.searchQuery.isNotEmpty())) },
            modifier = Modifier
                .size(32.dp)
                .testTag("toggle_catalog_search")
        ) {
            Icon(
                imageVector = if (showSearchBar || state.searchQuery.isNotEmpty()) Icons.Default.Close else Icons.Default.Search,
                contentDescription = stringResource(R.string.extra_keys_search_keys_cd),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
    }

    AnimatedVisibility(visible = showSearchBar || state.searchQuery.isNotEmpty()) {
        OutlinedTextField(
            value = state.searchQuery,
            onValueChange = onUpdateSearchQuery,
            singleLine = true,
            placeholder = { Text(stringResource(R.string.extra_keys_search_keys_placeholder)) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
            trailingIcon = {
                if (state.searchQuery.isNotEmpty()) {
                    IconButton(onClick = {
                        onUpdateSearchQuery("")
                        onToggleSearchBar(false)
                    }) {
                        Icon(Icons.Default.Close, contentDescription = stringResource(R.string.common_clear), modifier = Modifier.size(16.dp))
                    }
                }
            },
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp, bottom = 4.dp)
        )
    }

    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        items(ExtraKeyCategory.entries) { category ->
            FilterChip(
                selected = state.searchQuery.isBlank() && state.selectedCategory == category,
                onClick = {
                    onUpdateSearchQuery("")
                    onSelectCategory(category)
                },
                label = { Text(categoryLabel(category), style = MaterialTheme.typography.labelSmall) },
                modifier = Modifier.testTag("category_${category.name}")
            )
        }
    }

    Spacer(modifier = Modifier.height(6.dp))

    val filteredTemplates = remember(state.searchQuery, state.selectedCategory) {
        state.filteredCatalog
    }

    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        maxItemsInEachRow = 4,
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 20.dp)
    ) {
        filteredTemplates.forEach { template ->
            val previewSpec = EditableExtraKeySpec(
                value = template.key,
                isMacro = template.isMacro,
                display = template.customDisplay
            )
            val display = resolveKeyDisplay(previewSpec, state.styleId)
            val chipCoordsHolder = remember { CoordinatesHolder() }
            val latestTemplate by rememberUpdatedState(template)

            CatalogKeyCard(
                display = display,
                description = template.description,
                compactSingleLine = template.category == ExtraKeyCategory.FUNCTION,
                modifier = Modifier
                    .weight(1f)
                    .widthIn(min = 78.dp)
                    .testTag("catalog_key_${template.key}")
                    .onGloballyPositioned { chipCoordsHolder.coords = it }
                    .tapOrLongPressDrag(
                        key1 = template.category,
                        key2 = template.key,
                        onTap = { onTapTemplate(latestTemplate) },
                        onDragStart = { startOffset ->
                            val coords = chipCoordsHolder.coords
                            if (coords != null && coords.isAttached) {
                                onStartCatalogDrag(latestTemplate, coords.localToRoot(startOffset))
                            }
                        },
                        onDrag = onDragDelta,
                        onDragEnd = onDragEnd,
                        onDragCancel = onDragCancel
                    )
            )
        }
    }
}

@Composable
private fun DragGhostBadge(
    activeDrag: ActiveDragState,
    pointerProvider: () -> Offset,
    rootOffsetInWindow: Offset
) {
    val density = LocalDensity.current
    val halfWidthPx = with(density) { 36.dp.toPx() }
    val heightOffsetPx = with(density) { 46.dp.toPx() }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (activeDrag.hoverTarget == DropTarget.Trash) {
            MaterialTheme.colorScheme.errorContainer
        } else {
            MaterialTheme.colorScheme.primaryContainer
        },
        shadowElevation = 8.dp,
        border = BorderStroke(
            1.5.dp,
            if (activeDrag.hoverTarget == DropTarget.Trash) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.primary
            }
        ),
        modifier = Modifier.offset {
            val pointer = pointerProvider()
            IntOffset(
                x = (pointer.x - rootOffsetInWindow.x - halfWidthPx).roundToInt(),
                y = (pointer.y - rootOffsetInWindow.y - heightOffsetPx).roundToInt()
            )
        }
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Icon(
                imageVector = Icons.Default.DragIndicator,
                contentDescription = null,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = activeDrag.label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold
            )
            activeDrag.popupHint?.let { hint ->
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "↑$hint",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}
