package com.termux.app.ui.drawer

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.termux.R
import com.termux.app.terminal.split.SplitLayoutPreset
import com.termux.app.ui.terminal.SplitLayoutPickerDialog

/**
 * Clean & minimal Material 3 Session Drawer for Termux.
 */
@Composable
fun TermuxSessionDrawer(
    items: List<SessionDrawerItem>,
    onSessionClick: (String) -> Unit,
    onNewSessionClick: () -> Unit,
    onNewSessionLongClick: () -> Unit,
    onToggleKeyboardClick: () -> Unit,
    onSettingsClick: () -> Unit,
    modifier: Modifier = Modifier,
    appVersion: String = "",
    currentSplitPreset: SplitLayoutPreset = SplitLayoutPreset.SINGLE,
    activeSplitSlotIndex: Int = 0,
    enabledSplitPresets: List<SplitLayoutPreset> = SplitLayoutPreset.DEFAULT_ENABLED_PRESETS,
    onSessionLongClick: ((String) -> Unit)? = null,
    onRenameSession: (String, String) -> Unit = { _, _ -> },
    onCloseSession: (String) -> Unit = {},
    onApplySnapLayout: (String, SplitLayoutPreset, Int) -> Unit = { _, _, _ -> },
    onOpenPaneSettings: (() -> Unit)? = null
) {
    var optionHandle by remember { mutableStateOf<String?>(null) }
    var snapHandle by remember { mutableStateOf<String?>(null) }
    var renameHandle by remember { mutableStateOf<String?>(null) }
    var closeConfirmHandle by remember { mutableStateOf<String?>(null) }

    val itemsByHandle = remember(items) { items.associateBy { it.handle } }
    LaunchedEffect(itemsByHandle) {
        if (optionHandle != null && optionHandle !in itemsByHandle) {
            optionHandle = null
        }
        if (snapHandle != null && snapHandle !in itemsByHandle) {
            snapHandle = null
        }
        if (renameHandle != null && renameHandle !in itemsByHandle) {
            renameHandle = null
        }
        val closeItem = closeConfirmHandle?.let { itemsByHandle[it] }
        if (closeConfirmHandle != null && (closeItem == null || !closeItem.isRunning)) {
            closeConfirmHandle = null
        }
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier.fillMaxHeight()
        ) {
            // 1. Clean Minimal Header
            DrawerHeader(
                totalCount = items.size,
                onSettingsClick = onSettingsClick
            )

            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                thickness = 0.5.dp
            )

            // 2. Simple Session List
            if (items.isEmpty()) {
                EmptySessionsPlaceholder(modifier = Modifier.weight(1f))
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    items(
                        items = items,
                        key = { it.handle },
                        contentType = { "session" }
                    ) { item ->
                        SessionItemRow(
                            item = item,
                            onClick = { onSessionClick(item.handle) },
                            onLongClick = {
                                snapHandle = item.handle
                                onSessionLongClick?.invoke(item.handle)
                            },
                            onOptionsClick = {
                                optionHandle = item.handle
                            }
                        )
                    }
                }
            }

            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                thickness = 0.5.dp
            )

            // 3. Balanced Action Footer
            ActionFooter(
                onNewSessionClick = onNewSessionClick,
                onNewSessionLongClick = onNewSessionLongClick,
                onToggleKeyboardClick = onToggleKeyboardClick
            )
        }
    }

    // Windows 11-style Snap Layout Picker (triggered on session long-click)
    snapHandle?.let { handle ->
        val item = itemsByHandle[handle]
        if (item != null) {
            SplitLayoutPickerDialog(
                sessionIndex = item.index,
                sessionTitle = item.title,
                currentPreset = currentSplitPreset,
                activeSlotIndex = activeSplitSlotIndex,
                isTargetSessionActiveInSplit = item.splitPaneNumber > 0 && (item.splitPaneNumber - 1) == activeSplitSlotIndex,
                enabledPresets = enabledSplitPresets,
                onSelectZone = { preset, slotIndex ->
                    onApplySnapLayout(item.handle, preset, slotIndex)
                },
                onOpenPaneSettings = onOpenPaneSettings,
                onDismiss = { snapHandle = null }
            )
        }
    }

    // Material 3 Expressive Dialogs (triggered on 3-dot menu click)
    optionHandle?.let { handle ->
        val item = itemsByHandle[handle]
        if (item != null) {
            SessionOptionsDialog(
                sessionIndex = item.index,
                title = item.title,
                isRunning = item.isRunning,
                onDismiss = { optionHandle = null },
                onRenameClick = {
                    renameHandle = handle
                    optionHandle = null
                },
                onCloseClick = {
                    optionHandle = null
                    if (item.isRunning) {
                        closeConfirmHandle = handle
                    } else {
                        onCloseSession(item.handle)
                    }
                }
            )
        }
    }

    renameHandle?.let { handle ->
        val item = itemsByHandle[handle]
        if (item != null) {
            SessionRenameDialog(
                sessionHandle = item.handle,
                initialName = item.customName,
                onDismiss = { renameHandle = null },
                onConfirm = { newName ->
                    onRenameSession(item.handle, newName)
                }
            )
        }
    }

    closeConfirmHandle?.let { handle ->
        val item = itemsByHandle[handle]
        if (item != null) {
            SessionCloseConfirmDialog(
                onDismiss = { closeConfirmHandle = null },
                onConfirm = {
                    onCloseSession(item.handle)
                }
            )
        }
    }
}

@Composable
private fun DrawerHeader(
    totalCount: Int,
    onSettingsClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 8.dp)
    ) {
        Icon(
            imageVector = Icons.Default.Terminal,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp)
        )

        Spacer(modifier = Modifier.width(10.dp))

        Text(
            text = "Termux",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )

        if (totalCount > 0) {
            Text(
                text = "$totalCount",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(end = 4.dp)
            )
        }

        IconButton(
            onClick = onSettingsClick,
            modifier = Modifier.size(36.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Settings,
                contentDescription = stringResource(R.string.action_open_settings),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SessionItemRow(
    item: SessionDrawerItem,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onOptionsClick: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val index = item.index
    val isRunning = item.isRunning
    val title = item.title
    val exitStatus = item.exitStatus
    val isSelected = item.isSelected

    val backgroundColor = if (isSelected) {
        MaterialTheme.colorScheme.surfaceContainerHigh
    } else {
        Color.Transparent
    }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = backgroundColor,
        border = if (isSelected) BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant) else null,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .combinedClickable(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                },
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongClick()
                }
            )
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp)
        ) {
            // Minimalist Index Badge
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = if (isSelected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
                modifier = Modifier.size(24.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = "$index",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            // Session Title & optional OSC 7 CWD
            androidx.compose.foundation.layout.Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (isRunning) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
                    textDecoration = if (!isRunning) TextDecoration.LineThrough else TextDecoration.None,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (item.cwd.isNotEmpty()) {
                    Text(
                        text = item.cwd,
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Split pane badge (P1..P4) when visible in split mode
            if (item.splitPaneNumber > 0) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    modifier = Modifier.padding(end = 4.dp)
                ) {
                    Text(
                        text = "P${item.splitPaneNumber}",
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                    )
                }
            }

            // Status Indicator
            if (!isRunning) {
                Text(
                    text = if (exitStatus == 0) {
                        stringResource(R.string.session_exit_ok)
                    } else {
                        stringResource(R.string.session_exit_error, exitStatus)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = if (exitStatus == 0) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(end = 2.dp)
                )
            } else if (isSelected) {
                Box(
                    modifier = Modifier
                        .padding(end = 2.dp)
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                )
            }

            // Three-dot menu button for SessionOptionsDialog (Rename / Close)
            IconButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onOptionsClick()
                },
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.MoreVert,
                    contentDescription = stringResource(R.string.session_options_cd, title),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ActionFooter(
    onNewSessionClick: () -> Unit,
    onNewSessionLongClick: () -> Unit,
    onToggleKeyboardClick: () -> Unit
) {
    val haptic = LocalHapticFeedback.current

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Keyboard Button (Obsidian Secondary)
        OutlinedButton(
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onToggleKeyboardClick()
            },
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer
            ),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
            modifier = Modifier
                .weight(1f)
                .height(42.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Keyboard,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.action_toggle_soft_keyboard),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1
            )
        }

        // New Session Button (Primary) with long-press failsafe
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .weight(1f)
                .height(42.dp)
                .clip(RoundedCornerShape(10.dp))
                .combinedClickable(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onNewSessionClick()
                    },
                    onLongClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onNewSessionLongClick()
                    }
                )
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.action_new_session),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimary,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun EmptySessionsPlaceholder(modifier: Modifier = Modifier) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxWidth()
            .padding(24.dp)
    ) {
        Text(
            text = stringResource(R.string.session_drawer_empty),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
