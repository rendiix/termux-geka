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
import androidx.compose.material.icons.filled.BrightnessHigh
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Password
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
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
    onFindInTerminal: () -> Unit = {}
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

            Surface(
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 0.dp,
                shadowElevation = 12.dp,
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
                        onFindInTerminal = onFindInTerminal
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
    onFindInTerminal: () -> Unit = {}
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(start = 16.dp, end = 16.dp, bottom = 18.dp)
    ) {
        // 1. Compact Hero Header (static status dot)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 2.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(34.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.Terminal,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = state.sessionTitle.ifBlank { stringResource(R.string.session_fallback_title) },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(top = 2.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(
                                if (state.isRunning) {
                                    MaterialTheme.colorScheme.secondary
                                } else {
                                    MaterialTheme.colorScheme.outline
                                }
                            )
                    )
                    StatusPill(
                        label = if (state.isRunning && state.pid > 0) "PID ${state.pid}" else stringResource(R.string.session_status_exited),
                        badgeColor = if (state.isRunning) {
                            MaterialTheme.colorScheme.secondary
                        } else {
                            MaterialTheme.colorScheme.outline
                        }
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // 2. High-Density 3-Tile Quick Action Strip (Session-only actions)
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            QuickTile(
                icon = Icons.Default.Link,
                label = stringResource(R.string.terminal_context_select_url),
                accent = MaterialTheme.colorScheme.primary,
                onClick = onSelectUrl,
                modifier = Modifier.weight(1f)
            )
            QuickTile(
                icon = Icons.Default.Share,
                label = stringResource(R.string.terminal_context_transcript),
                accent = MaterialTheme.colorScheme.secondary,
                onClick = onShareTranscript,
                modifier = Modifier.weight(1f)
            )
            QuickTile(
                icon = Icons.Default.Search,
                label = stringResource(R.string.terminal_context_find),
                accent = MaterialTheme.colorScheme.secondary,
                onClick = onFindInTerminal,
                modifier = Modifier.weight(1f)
            )
            QuickTile(
                icon = Icons.Default.Refresh,
                label = stringResource(R.string.terminal_context_reset),
                accent = MaterialTheme.colorScheme.tertiary,
                onClick = onResetTerminal,
                modifier = Modifier.weight(1f)
            )
        }

        // 3. Conditional Selection & Autofill Connected Inset Sheet
        if (state.hasSelectedText || state.autoFillEnabled) {
            Spacer(modifier = Modifier.height(12.dp))
            SheetSectionTitle(stringResource(R.string.terminal_context_section_text_autofill))
            ConnectedInsetSheet {
                var needsDivider = false
                if (state.hasSelectedText) {
                    SheetActionRow(
                        icon = Icons.Default.ContentCopy,
                        title = stringResource(R.string.terminal_context_share_selected),
                        subtitle = state.selectedTextPreview.takeIf { it.isNotBlank() },
                        accent = MaterialTheme.colorScheme.primary,
                        onClick = onShareSelectedText
                    )
                    needsDivider = true
                }
                if (state.autoFillEnabled) {
                    if (needsDivider) SheetRowDivider()
                    SheetActionRow(
                        icon = Icons.Default.Person,
                        title = stringResource(R.string.terminal_context_autofill_username),
                        accent = MaterialTheme.colorScheme.secondary,
                        onClick = onAutofillUsername
                    )
                    SheetRowDivider()
                    SheetActionRow(
                        icon = Icons.Default.Password,
                        title = stringResource(R.string.terminal_context_autofill_password),
                        accent = MaterialTheme.colorScheme.secondary,
                        onClick = onAutofillPassword
                    )
                }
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
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                SheetRowIconBadge(
                    icon = Icons.Default.BrightnessHigh,
                    tint = MaterialTheme.colorScheme.tertiary
                )
                Spacer(modifier = Modifier.width(12.dp))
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
                icon = Icons.Default.Cancel,
                title = if (state.pid > 0) {
                    stringResource(R.string.terminal_context_kill_process_pid, state.pid)
                } else {
                    stringResource(R.string.terminal_context_kill_process)
                },
                accent = MaterialTheme.colorScheme.error,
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
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = 0.8.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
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
    icon: ImageVector,
    label: String,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = 0.8.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
        ),
        modifier = modifier
            .height(58.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 4.dp, vertical = 6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontSize = 11.sp,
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
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    accent: Color,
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
            .padding(horizontal = 12.dp, vertical = if (subtitle.isNullOrBlank()) 12.dp else 10.dp)
    ) {
        SheetRowIconBadge(icon = icon, tint = accent)
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = if (destructive && enabled) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Icon(
            imageVector = Icons.Default.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun SheetRowIconBadge(
    icon: ImageVector,
    tint: Color
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = tint.copy(alpha = 0.14f),
        modifier = Modifier.size(34.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun SheetRowDivider() {
    HorizontalDivider(
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f),
        thickness = 0.6.dp,
        modifier = Modifier.padding(start = 58.dp, end = 12.dp)
    )
}
