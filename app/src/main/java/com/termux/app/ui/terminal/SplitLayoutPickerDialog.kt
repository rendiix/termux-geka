package com.termux.app.ui.terminal

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.termux.R
import com.termux.app.terminal.split.SplitLayoutPreset
import com.termux.app.ui.components.ExpressiveDialogSurface
import com.termux.app.ui.components.StatusPill

/**
 * Windows 11-style Snap Layout Picker dialog for Termux multi-window split panes.
 * Displays up to 6 user-configured presets and links directly to Pane Settings.
 */
@Composable
fun SplitLayoutPickerDialog(
    sessionIndex: Int,
    sessionTitle: String,
    currentPreset: SplitLayoutPreset,
    activeSlotIndex: Int,
    isTargetSessionActiveInSplit: Boolean,
    onSelectZone: (SplitLayoutPreset, Int) -> Unit,
    enabledPresets: List<SplitLayoutPreset> = SplitLayoutPreset.DEFAULT_ENABLED_PRESETS,
    onCloseActivePane: (() -> Unit)? = null,
    onCyclePane: (() -> Unit)? = null,
    onExitSplit: (() -> Unit)? = null,
    onOpenPaneSettings: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val visiblePresets = enabledPresets
        .distinct()
        .take(SplitLayoutPreset.MAX_ENABLED_PRESETS)
        .ifEmpty { SplitLayoutPreset.DEFAULT_ENABLED_PRESETS }

    ExpressiveDialogSurface(
        onDismiss = onDismiss,
        widthFraction = 0.92f,
        borderAlpha = 0.5f
    ) {
        Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 18.dp)
            ) {
                // Header
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 12.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.size(28.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = "$sessionIndex",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.split_picker_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = sessionTitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(modifier = Modifier.width(6.dp))

                    StatusPill(
                        label = currentPreset.shortLabel,
                        badgeColor = if (currentPreset == SplitLayoutPreset.SINGLE) {
                            MaterialTheme.colorScheme.outline
                        } else {
                            MaterialTheme.colorScheme.primary
                        }
                    )

                    if (onOpenPaneSettings != null) {
                        IconButton(
                            onClick = {
                                onDismiss()
                                onOpenPaneSettings()
                            },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Settings,
                                contentDescription = stringResource(R.string.split_pane_settings_cd),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                // Quick actions when already in split mode
                if (currentPreset != SplitLayoutPreset.SINGLE &&
                    (onExitSplit != null || onCyclePane != null || onCloseActivePane != null)
                ) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp)
                    ) {
                        if (onExitSplit != null) {
                            FilledTonalButton(
                                onClick = {
                                    onExitSplit()
                                    onDismiss()
                                },
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(34.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.split_action_single),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                            }
                        }
                        if (onCyclePane != null) {
                            FilledTonalButton(
                                onClick = {
                                    onCyclePane()
                                    onDismiss()
                                },
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(34.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.split_action_cycle),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                            }
                        }
                        if (onCloseActivePane != null) {
                            FilledTonalButton(
                                onClick = {
                                    onCloseActivePane()
                                    onDismiss()
                                },
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(34.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.split_action_close_pane),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f),
                    thickness = 0.6.dp,
                    modifier = Modifier.padding(horizontal = 20.dp)
                )

                Spacer(modifier = Modifier.height(14.dp))

                // Windows 11 Snap Layout Grid (up to 6 enabled presets in 2 columns)
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp)
                    ) {
                        val presetRows = remember(visiblePresets) { visiblePresets.chunked(2) }
                        presetRows.forEach { rowPresets ->
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                rowPresets.forEach { preset ->
                                    SnapPresetCard(
                                        preset = preset,
                                        currentPreset = currentPreset,
                                        activeSlotIndex = activeSlotIndex,
                                        isTargetSessionActiveInSplit = isTargetSessionActiveInSplit,
                                        onZoneClick = { slot ->
                                            onSelectZone(preset, slot)
                                            onDismiss()
                                        },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                if (rowPresets.size == 1) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                ) {
                    if (onOpenPaneSettings != null) {
                        TextButton(
                            onClick = {
                                onDismiss()
                                onOpenPaneSettings()
                            }
                        ) {
                            Text(text = stringResource(R.string.split_action_customize_layouts, SplitLayoutPreset.MAX_ENABLED_PRESETS))
                        }
                    } else {
                        Spacer(modifier = Modifier.width(1.dp))
                    }
                    TextButton(onClick = onDismiss) {
                        Text(text = stringResource(R.string.common_close))
                    }
                }
            }
    }
}

@Composable
private fun SnapPresetCard(
    preset: SplitLayoutPreset,
    currentPreset: SplitLayoutPreset,
    activeSlotIndex: Int,
    isTargetSessionActiveInSplit: Boolean,
    onZoneClick: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val isPresetActive = preset == currentPreset

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
    ) {
        SnapLayoutWireframePreview(
            preset = preset,
            isSelectedCard = isPresetActive,
            highlightedSlotIndex = if (isPresetActive && isTargetSessionActiveInSplit) activeSlotIndex else -1,
            onZoneClick = onZoneClick,
            height = 78.dp
        )

        Spacer(modifier = Modifier.height(5.dp))

        Text(
            text = stringResource(preset.labelRes),
            style = MaterialTheme.typography.labelSmall,
            fontSize = 11.sp,
            fontWeight = if (isPresetActive) FontWeight.Bold else FontWeight.Medium,
            color = if (isPresetActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Reusable miniature wireframe renderer for all 12 [SplitLayoutPreset] geometries.
 * When [onZoneClick] is non-null, each individual zone is clickable; otherwise the whole
 * preview acts as a passive display inside the Pane Settings picker card.
 */
@Composable
fun SnapLayoutWireframePreview(
    preset: SplitLayoutPreset,
    isSelectedCard: Boolean,
    modifier: Modifier = Modifier,
    highlightedSlotIndex: Int = -1,
    height: Dp = 74.dp,
    onZoneClick: ((Int) -> Unit)? = null
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(
            width = if (isSelectedCard) 1.4.dp else 0.7.dp,
            color = if (isSelectedCard) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
            }
        ),
        modifier = modifier
            .fillMaxWidth()
            .height(height)
    ) {
        Box(modifier = Modifier.padding(6.dp)) {
            val tileHighlighted: (Int) -> Boolean = { slot ->
                if (highlightedSlotIndex >= 0) slot == highlightedSlotIndex else isSelectedCard
            }
            val clickHandler: (Int) -> (() -> Unit)? = { slot ->
                onZoneClick?.let { handler -> { handler(slot) } }
            }

            when (preset) {
                SplitLayoutPreset.SINGLE -> {
                    SnapZoneTile(preset, 0, tileHighlighted(0), clickHandler(0), Modifier.fillMaxSize())
                }
                SplitLayoutPreset.SPLIT_2_VERTICAL -> {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxSize()) {
                        SnapZoneTile(preset, 0, tileHighlighted(0), clickHandler(0), Modifier.fillMaxWidth().weight(1f))
                        SnapZoneTile(preset, 1, tileHighlighted(1), clickHandler(1), Modifier.fillMaxWidth().weight(1f))
                    }
                }
                SplitLayoutPreset.SPLIT_2_HORIZONTAL -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxSize()) {
                        SnapZoneTile(preset, 0, tileHighlighted(0), clickHandler(0), Modifier.fillMaxHeight().weight(1f))
                        SnapZoneTile(preset, 1, tileHighlighted(1), clickHandler(1), Modifier.fillMaxHeight().weight(1f))
                    }
                }
                SplitLayoutPreset.SPLIT_2_TOP_BIG -> {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxSize()) {
                        SnapZoneTile(preset, 0, tileHighlighted(0), clickHandler(0), Modifier.fillMaxWidth().weight(0.65f))
                        SnapZoneTile(preset, 1, tileHighlighted(1), clickHandler(1), Modifier.fillMaxWidth().weight(0.35f))
                    }
                }
                SplitLayoutPreset.SPLIT_2_LEFT_BIG -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxSize()) {
                        SnapZoneTile(preset, 0, tileHighlighted(0), clickHandler(0), Modifier.fillMaxHeight().weight(0.65f))
                        SnapZoneTile(preset, 1, tileHighlighted(1), clickHandler(1), Modifier.fillMaxHeight().weight(0.35f))
                    }
                }
                SplitLayoutPreset.SPLIT_3_TOP_WIDE -> {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxSize()) {
                        SnapZoneTile(preset, 0, tileHighlighted(0), clickHandler(0), Modifier.fillMaxWidth().weight(0.55f))
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth().weight(0.45f)) {
                            SnapZoneTile(preset, 1, tileHighlighted(1), clickHandler(1), Modifier.fillMaxHeight().weight(1f))
                            SnapZoneTile(preset, 2, tileHighlighted(2), clickHandler(2), Modifier.fillMaxHeight().weight(1f))
                        }
                    }
                }
                SplitLayoutPreset.SPLIT_3_BOTTOM_WIDE -> {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxSize()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth().weight(0.45f)) {
                            SnapZoneTile(preset, 0, tileHighlighted(0), clickHandler(0), Modifier.fillMaxHeight().weight(1f))
                            SnapZoneTile(preset, 1, tileHighlighted(1), clickHandler(1), Modifier.fillMaxHeight().weight(1f))
                        }
                        SnapZoneTile(preset, 2, tileHighlighted(2), clickHandler(2), Modifier.fillMaxWidth().weight(0.55f))
                    }
                }
                SplitLayoutPreset.SPLIT_3_LEFT_WIDE -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxSize()) {
                        SnapZoneTile(preset, 0, tileHighlighted(0), clickHandler(0), Modifier.fillMaxHeight().weight(0.55f))
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxHeight().weight(0.45f)) {
                            SnapZoneTile(preset, 1, tileHighlighted(1), clickHandler(1), Modifier.fillMaxWidth().weight(1f))
                            SnapZoneTile(preset, 2, tileHighlighted(2), clickHandler(2), Modifier.fillMaxWidth().weight(1f))
                        }
                    }
                }
                SplitLayoutPreset.SPLIT_3_RIGHT_WIDE -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxSize()) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxHeight().weight(0.45f)) {
                            SnapZoneTile(preset, 0, tileHighlighted(0), clickHandler(0), Modifier.fillMaxWidth().weight(1f))
                            SnapZoneTile(preset, 1, tileHighlighted(1), clickHandler(1), Modifier.fillMaxWidth().weight(1f))
                        }
                        SnapZoneTile(preset, 2, tileHighlighted(2), clickHandler(2), Modifier.fillMaxHeight().weight(0.55f))
                    }
                }
                SplitLayoutPreset.SPLIT_3_ROWS -> {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.fillMaxSize()) {
                        SnapZoneTile(preset, 0, tileHighlighted(0), clickHandler(0), Modifier.fillMaxWidth().weight(1f))
                        SnapZoneTile(preset, 1, tileHighlighted(1), clickHandler(1), Modifier.fillMaxWidth().weight(1f))
                        SnapZoneTile(preset, 2, tileHighlighted(2), clickHandler(2), Modifier.fillMaxWidth().weight(1f))
                    }
                }
                SplitLayoutPreset.SPLIT_3_COLS -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.fillMaxSize()) {
                        SnapZoneTile(preset, 0, tileHighlighted(0), clickHandler(0), Modifier.fillMaxHeight().weight(1f))
                        SnapZoneTile(preset, 1, tileHighlighted(1), clickHandler(1), Modifier.fillMaxHeight().weight(1f))
                        SnapZoneTile(preset, 2, tileHighlighted(2), clickHandler(2), Modifier.fillMaxHeight().weight(1f))
                    }
                }
                SplitLayoutPreset.SPLIT_4_GRID -> {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxSize()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth().weight(1f)) {
                            SnapZoneTile(preset, 0, tileHighlighted(0), clickHandler(0), Modifier.fillMaxHeight().weight(1f))
                            SnapZoneTile(preset, 1, tileHighlighted(1), clickHandler(1), Modifier.fillMaxHeight().weight(1f))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth().weight(1f)) {
                            SnapZoneTile(preset, 2, tileHighlighted(2), clickHandler(2), Modifier.fillMaxHeight().weight(1f))
                            SnapZoneTile(preset, 3, tileHighlighted(3), clickHandler(3), Modifier.fillMaxHeight().weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SnapZoneTile(
    preset: SplitLayoutPreset,
    slotIndex: Int,
    highlighted: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val zoneNumber = slotIndex + 1
    val zoneContentDesc = stringResource(R.string.split_zone_cd, preset.id, zoneNumber)

    val clickableModifier = if (onClick != null) {
        modifier
            .semantics {
                contentDescription = zoneContentDesc
            }
            .clickable {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
    } else {
        modifier
    }

    Surface(
        shape = RoundedCornerShape(6.dp),
        color = if (highlighted) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHighest
        },
        border = BorderStroke(
            width = if (highlighted) 1.2.dp else 0.6.dp,
            color = if (highlighted) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
            }
        ),
        modifier = clickableModifier
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = "$zoneNumber",
                style = MaterialTheme.typography.labelSmall,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = if (highlighted) FontWeight.Bold else FontWeight.Medium,
                color = if (highlighted) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
        }
    }
}
