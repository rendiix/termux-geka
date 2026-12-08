package com.termux.app.ui.extrakeys

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.termux.R
import com.termux.app.extrakeys.EditableExtraKey
import com.termux.app.extrakeys.ExtraKeyCategory
import com.termux.app.extrakeys.PaletteKeyTemplate
import com.termux.app.extrakeys.resolveKeyDisplay

@Immutable
internal sealed interface DragPayload {
    @Immutable
    data class GridKey(val key: EditableExtraKey, val fromRow: Int, val fromCol: Int) : DragPayload
    @Immutable
    data class CatalogTemplate(val template: PaletteKeyTemplate) : DragPayload
}

@Immutable
internal sealed interface DropTarget {
    @Immutable
    data class RowSlot(val rowIndex: Int, val insertCol: Int) : DropTarget
    @Immutable
    data object Trash : DropTarget
}

internal class EditorLayoutBounds {
    var rootOffsetInWindow: Offset = Offset.Zero
    val rowBounds = HashMap<Int, Rect>()
    val cellBoundsById = HashMap<String, Rect>()
    var trashBounds: Rect? = null
}

internal class CoordinatesHolder {
    var coords: LayoutCoordinates? = null
}

@Immutable
internal data class ActiveDragState(
    val payload: DragPayload,
    val label: String,
    val popupHint: String?,
    val hoverTarget: DropTarget?
)

@Composable
internal fun GridKeyTile(
    displayLabel: String,
    popupLabel: String?,
    allCaps: Boolean = true,
    maxCols: Int = 7,
    isSelected: Boolean,
    isDraggingGhost: Boolean,
    modifier: Modifier = Modifier,
    showLeadingIndicator: Boolean = false,
    showTrailingIndicator: Boolean = false
) {
    val indicatorColor = MaterialTheme.colorScheme.primary
    val textToRender = if (allCaps) displayLabel.uppercase() else displayLabel
    val popupToRender = popupLabel?.trim()?.takeIf { it.isNotEmpty() }?.let { raw ->
        (if (allCaps) raw.uppercase() else raw).take(5)
    }
    val textColor = if (isSelected) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val bgColor = if (isSelected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val keyFontSize = when {
        maxCols >= 11 -> 10.sp
        maxCols >= 9 -> 11.sp
        else -> 12.sp
    }

    Surface(
        shape = RoundedCornerShape(8.dp),
        color = bgColor,
        border = if (isSelected) BorderStroke(1.dp, indicatorColor) else null,
        modifier = modifier
            .height(32.5.dp)
            .alpha(if (isDraggingGhost) 0.35f else 1f)
            .drawWithContent {
                drawContent()
                val barWidthPx = 3.dp.toPx()
                if (showLeadingIndicator) {
                    drawRect(
                        color = indicatorColor,
                        topLeft = Offset.Zero,
                        size = Size(barWidthPx, size.height)
                    )
                }
                if (showTrailingIndicator) {
                    drawRect(
                        color = indicatorColor,
                        topLeft = Offset(size.width - barWidthPx, 0f),
                        size = Size(barWidthPx, size.height)
                    )
                }
            }
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (popupToRender != null) {
                Text(
                    text = popupToRender,
                    fontSize = 8.sp,
                    lineHeight = 8.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = FontFamily.SansSerif,
                    color = textColor.copy(alpha = 0.58f),
                    maxLines = 1,
                    softWrap = false,
                    style = MaterialTheme.typography.labelSmall.copy(
                        letterSpacing = 0.sp,
                        platformStyle = PlatformTextStyle(includeFontPadding = false)
                    ),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 1.5.dp, end = 3.5.dp)
                )
            }
            Text(
                text = textToRender,
                fontSize = keyFontSize,
                lineHeight = keyFontSize,
                fontWeight = FontWeight.Medium,
                fontFamily = FontFamily.SansSerif,
                color = textColor,
                textAlign = TextAlign.Center,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelMedium.copy(
                    letterSpacing = 0.sp,
                    platformStyle = PlatformTextStyle(includeFontPadding = false)
                ),
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 2.dp)
            )
        }
    }
}

@Composable
internal fun SelectedKeyInspectorBar(
    selectedKey: EditableExtraKey,
    styleId: String,
    onNudgeLeft: () -> Unit,
    onNudgeRight: () -> Unit,
    onEditMacro: (EditableExtraKey) -> Unit,
    onDuplicate: (EditableExtraKey) -> Unit,
    onDelete: (EditableExtraKey) -> Unit
) {
    val tapTitle = resolveKeyDisplay(selectedKey.tap, styleId)
    val swipeSummary = selectedKey.popup?.let { popup ->
        "↑ ${resolveKeyDisplay(popup, styleId)}"
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.primaryContainer
            ) {
                Text(
                    text = tapTitle,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = selectedKey.tap.value,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (swipeSummary != null) {
                    Text(
                        text = "$swipeSummary (${selectedKey.popup.value})",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            IconButton(onClick = onNudgeLeft, modifier = Modifier.size(30.dp)) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = stringResource(R.string.extra_keys_move_left_cd), modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = onNudgeRight, modifier = Modifier.size(30.dp)) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = stringResource(R.string.extra_keys_move_right_cd), modifier = Modifier.size(18.dp))
            }
            IconButton(
                onClick = { onEditMacro(selectedKey) },
                modifier = Modifier
                    .size(30.dp)
                    .testTag("edit_macro_button")
            ) {
                Icon(
                    Icons.Default.Edit,
                    contentDescription = stringResource(R.string.extra_keys_edit_macro_cd),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(17.dp)
                )
            }
            IconButton(onClick = { onDuplicate(selectedKey) }, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Default.ContentCopy, contentDescription = stringResource(R.string.extra_keys_editor_duplicate), modifier = Modifier.size(16.dp))
            }
            IconButton(onClick = { onDelete(selectedKey) }, modifier = Modifier.size(30.dp)) {
                Icon(
                    Icons.Default.Delete,
                    contentDescription = stringResource(R.string.extra_keys_editor_delete),
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(17.dp)
                )
            }
        }
    }
}

@Composable
internal fun CatalogKeyCard(
    display: String,
    description: String,
    compactSingleLine: Boolean = false,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)),
        modifier = modifier
    ) {
        if (compactSingleLine) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(38.dp)
                    .padding(horizontal = 6.dp)
            ) {
                Text(
                    text = display,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 9.dp, vertical = 6.dp)
            ) {
                Text(
                    text = display,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = description,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
internal fun Modifier.tapOrLongPressDrag(
    key1: Any?,
    key2: Any? = Unit,
    onTap: () -> Unit,
    onDragStart: (Offset) -> Unit,
    onDrag: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit
): Modifier {
    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnDragStart by rememberUpdatedState(onDragStart)
    val currentOnDrag by rememberUpdatedState(onDrag)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)
    val currentOnDragCancel by rememberUpdatedState(onDragCancel)

    return this
        .semantics {
            role = Role.Button
            onClick {
                currentOnTap()
                true
            }
        }
        .pointerInput(key1, key2) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val longPress = awaitLongPressOrCancellation(down.id)
                if (longPress == null) {
                    val upChange = currentEvent.changes.firstOrNull { it.id == down.id }
                    if (upChange != null && upChange.changedToUp() && !upChange.isConsumed) {
                        upChange.consume()
                        currentOnTap()
                    }
                } else {
                    currentOnDragStart(longPress.position)
                    val completed = drag(longPress.id) { change ->
                        val delta = change.positionChange()
                        if (delta != Offset.Zero) {
                            currentOnDrag(delta)
                        }
                        change.consume()
                    }
                    if (completed) {
                        currentEvent.changes.forEach { if (it.changedToUp()) it.consume() }
                        currentOnDragEnd()
                    } else {
                        currentOnDragCancel()
                    }
                }
            }
        }
}

@Composable
internal fun categoryLabel(category: ExtraKeyCategory): String = when (category) {
    ExtraKeyCategory.MODIFIERS -> stringResource(R.string.extra_keys_cat_modifiers)
    ExtraKeyCategory.NAVIGATION -> stringResource(R.string.extra_keys_cat_navigation)
    ExtraKeyCategory.FUNCTION -> stringResource(R.string.extra_keys_cat_function)
    ExtraKeyCategory.TERMUX -> stringResource(R.string.extra_keys_cat_termux)
    ExtraKeyCategory.MACROS -> stringResource(R.string.extra_keys_cat_macros)
    ExtraKeyCategory.SYMBOLS -> stringResource(R.string.extra_keys_cat_symbols)
}
