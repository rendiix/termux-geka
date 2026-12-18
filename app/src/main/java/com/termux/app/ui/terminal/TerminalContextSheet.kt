package com.termux.app.ui.terminal

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.termux.R
import com.termux.app.ui.components.StatusPill
import kotlin.math.roundToInt

@Immutable
data class TerminalContextSheetState(
    val sessionTitle: String,
    val pid: Int,
    val isRunning: Boolean,
    val hasSelectedText: Boolean,
    val selectedTextPreview: String,
    val autoFillEnabled: Boolean,
    val keepScreenOn: Boolean
)

/**
 * In-overlay context sheet rendered directly inside the Compose overlay window
 * to avoid Dialog/ModalBottomSheet window creation lag.
 */
@Composable
fun TerminalContextBottomSheet(
    visible: Boolean,
    state: TerminalContextSheetState,
    onDismiss: () -> Unit,
    onSelectUrl: () -> Unit,
    onShareTranscript: () -> Unit,
    onShareSelectedText: () -> Unit,
    onAutofillUsername: () -> Unit,
    onAutofillPassword: () -> Unit,
    onToggleKeepScreenOn: (Boolean) -> Unit,
    onResetTerminal: () -> Unit,
    onKillProcess: () -> Unit,
    modifier: Modifier = Modifier,
    onFindInTerminal: () -> Unit = {},
    onCopyLastOutput: () -> Unit = {},
    onOpenCommandPalette: () -> Unit = {},
    onOpenSettings: () -> Unit = {}
) {
    val density = LocalDensity.current
    val dismissThresholdPx = with(density) { 64.dp.toPx() }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    val currentOnDismiss by rememberUpdatedState(onDismiss)

    LaunchedEffect(visible) {
        if (visible) {
            dragOffsetY = 0f
        }
    }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(110)),
        exit = fadeOut(tween(90)),
        modifier = modifier.fillMaxSize()
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.45f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss
                    )
            )

            val sheetRimBrush = Brush.verticalGradient(
                colors = listOf(
                    MaterialTheme.colorScheme.outline.copy(alpha = 0.85f),
                    MaterialTheme.colorScheme.outlineVariant,
                    MaterialTheme.colorScheme.outlineVariant
                )
            )
            Surface(
                shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 0.dp,
                shadowElevation = 16.dp,
                border = BorderStroke(0.8.dp, sheetRimBrush),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .offset { IntOffset(0, dragOffsetY.roundToInt()) }
                    .animateEnterExit(
                        enter = slideInVertically(
                            animationSpec = tween(150, easing = FastOutSlowInEasing)
                        ) { it / 2 },
                        exit = slideOutVertically(
                            animationSpec = tween(100)
                        ) { it / 2 }
                    )
                    .pointerInput(dismissThresholdPx) {
                        detectVerticalDragGestures(
                            onVerticalDrag = { _, dragAmount ->
                                dragOffsetY = (dragOffsetY + dragAmount).coerceAtLeast(0f)
                            },
                            onDragEnd = {
                                if (dragOffsetY >= dismissThresholdPx) {
                                    dragOffsetY = 0f
                                    currentOnDismiss()
                                } else {
                                    dragOffsetY = 0f
                                }
                            },
                            onDragCancel = {
                                dragOffsetY = 0f
                            }
                        )
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp, bottom = 8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 36.dp, height = 4.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f))
                        )
                    }
                    TerminalContextSheetContent(
                        state = state,
                        onSelectUrl = onSelectUrl,
                        onShareTranscript = onShareTranscript,
                        onShareSelectedText = onShareSelectedText,
                        onAutofillUsername = onAutofillUsername,
                        onAutofillPassword = onAutofillPassword,
                        onToggleKeepScreenOn = onToggleKeepScreenOn,
                        onResetTerminal = onResetTerminal,
                        onKillProcess = onKillProcess,
                        onFindInTerminal = onFindInTerminal,
                        onCopyLastOutput = onCopyLastOutput,
                        onOpenCommandPalette = onOpenCommandPalette,
                        onOpenSettings = onOpenSettings
                    )
                }
            }
        }
    }
}

@Composable
fun TerminalContextSheetContent(
    state: TerminalContextSheetState,
    onSelectUrl: () -> Unit,
    onShareTranscript: () -> Unit,
    onShareSelectedText: () -> Unit,
    onAutofillUsername: () -> Unit,
    onAutofillPassword: () -> Unit,
    onToggleKeepScreenOn: (Boolean) -> Unit,
    onResetTerminal: () -> Unit,
    onKillProcess: () -> Unit,
    modifier: Modifier = Modifier,
    onFindInTerminal: () -> Unit = {},
    onCopyLastOutput: () -> Unit = {},
    onOpenCommandPalette: () -> Unit = {},
    onOpenSettings: () -> Unit = {}
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(start = 16.dp, end = 16.dp, bottom = 18.dp)
    ) {
        // 1. Compact Header
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 0.dp, top = 2.dp, bottom = 2.dp)
        ) {
            Text(
                text = state.sessionTitle.ifBlank { stringResource(R.string.session_fallback_title) },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(8.dp))
            StatusPill(
                label = if (state.isRunning && state.pid > 0) "PID ${state.pid}" else stringResource(R.string.session_status_exited),
                badgeColor = if (state.isRunning) {
                    MaterialTheme.colorScheme.secondary
                } else {
                    MaterialTheme.colorScheme.outline
                }
            )
            Spacer(modifier = Modifier.width(4.dp))
            IconButton(
                onClick = onOpenSettings,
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

        Spacer(modifier = Modifier.height(12.dp))

        // 2. Quick Action Strip (text-only tonal chips)
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            QuickTile(
                label = stringResource(R.string.terminal_context_select_url),
                onClick = onSelectUrl,
                modifier = Modifier.weight(1f)
            )
            QuickTile(
                label = stringResource(R.string.terminal_context_transcript),
                onClick = onShareTranscript,
                modifier = Modifier.weight(1f)
            )
            QuickTile(
                label = stringResource(R.string.terminal_context_find),
                onClick = onFindInTerminal,
                modifier = Modifier.weight(1f)
            )
            QuickTile(
                label = stringResource(R.string.terminal_context_reset),
                onClick = onResetTerminal,
                modifier = Modifier.weight(1f)
            )
        }

        // 3. Text, Output & Autofill Connected Inset Sheet
        Spacer(modifier = Modifier.height(12.dp))
        SheetSectionTitle(stringResource(R.string.terminal_context_section_text_autofill))
        ConnectedInsetSheet {
            SheetActionRow(
                title = stringResource(R.string.action_command_palette),
                onClick = onOpenCommandPalette
            )
            SheetRowDivider()
            SheetActionRow(
                title = stringResource(R.string.action_copy_last_output),
                onClick = onCopyLastOutput
            )
            if (state.hasSelectedText) {
                SheetRowDivider()
                SheetActionRow(
                    title = stringResource(R.string.terminal_context_share_selected),
                    onClick = onShareSelectedText
                )
            }
            if (state.autoFillEnabled) {
                SheetRowDivider()
                SheetActionRow(
                    title = stringResource(R.string.terminal_context_autofill_username),
                    onClick = onAutofillUsername
                )
                SheetRowDivider()
                SheetActionRow(
                    title = stringResource(R.string.terminal_context_autofill_password),
                    onClick = onAutofillPassword
                )
            }
        }

        // 4. Session Control Sheet
        Spacer(modifier = Modifier.height(12.dp))
        SheetSectionTitle(stringResource(R.string.terminal_context_section_session))
        ConnectedInsetSheet {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggleKeepScreenOn(!state.keepScreenOn) }
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Text(
                    text = stringResource(R.string.terminal_context_keep_screen_on),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                Switch(
                    checked = state.keepScreenOn,
                    onCheckedChange = onToggleKeepScreenOn,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                        checkedTrackColor = MaterialTheme.colorScheme.primary
                    )
                )
            }
            SheetRowDivider()
            SheetActionRow(
                title = if (state.pid > 0) {
                    stringResource(R.string.terminal_context_kill_process_pid, state.pid)
                } else {
                    stringResource(R.string.terminal_context_kill_process)
                },
                destructive = true,
                enabled = state.isRunning,
                onClick = onKillProcess
            )
        }
    }
}

@Composable
private fun SheetSectionTitle(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp, bottom = 6.dp)
    )
}

@Composable
private fun ConnectedInsetSheet(content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = 0.8.dp,
            color = MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            content()
        }
    }
}

@Composable
private fun QuickTile(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(
            width = 0.8.dp,
            color = MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = modifier
            .height(38.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 6.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SheetActionRow(
    title: String,
    destructive: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.45f)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 13.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = if (destructive && enabled) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SheetRowDivider() {
    HorizontalDivider(
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f),
        thickness = 0.6.dp,
        modifier = Modifier.padding(horizontal = 14.dp)
    )
}
