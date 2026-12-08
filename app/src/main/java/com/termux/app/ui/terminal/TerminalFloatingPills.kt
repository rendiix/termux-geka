package com.termux.app.ui.terminal

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardReturn
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.WrapText
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.termux.R
import com.termux.app.ui.components.StatusPill
import kotlin.math.max
import kotlin.math.min

@Immutable
data class AnchorRect(
    val leftPx: Int = 0,
    val topPx: Int = 0,
    val rightPx: Int = 0,
    val bottomPx: Int = 0
)

@Immutable
data class SelectionPillUiState(
    val visible: Boolean = false,
    val hiddenForDrag: Boolean = false,
    val leftPx: Int = 0,
    val topPx: Int = 0,
    val rightPx: Int = 0,
    val bottomPx: Int = 0,
    val isMultiLine: Boolean = false,
    val isBlockMode: Boolean = false
)

@Immutable
data class LinkPillUiState(
    val target: String,
    val isUrl: Boolean,
    val includeSelectText: Boolean,
    val anchorX: Int,
    val anchorY: Int
)

@Composable
fun TextSelectionFloatingPill(
    state: SelectionPillUiState,
    onCopy: () -> Unit,
    onCopyJoined: () -> Unit,
    onPaste: () -> Unit,
    onSelectLine: () -> Unit,
    onToggleBlock: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
    anchorProvider: (() -> AnchorRect)? = null
) {
    val shown = state.visible && !state.hiddenForDrag
    AnchoredOverlayBox(
        anchorLeftProvider = { anchorProvider?.invoke()?.leftPx ?: state.leftPx },
        anchorTopProvider = { anchorProvider?.invoke()?.topPx ?: state.topPx },
        anchorRightProvider = { anchorProvider?.invoke()?.rightPx ?: state.rightPx },
        anchorBottomProvider = { anchorProvider?.invoke()?.bottomPx ?: state.bottomPx },
        modifier = modifier.fillMaxSize()
    ) {
        AnimatedVisibility(
            visible = shown,
            enter = fadeIn(tween(110)) + scaleIn(initialScale = 0.94f, animationSpec = tween(130)),
            exit = fadeOut(tween(55))
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shadowElevation = 8.dp,
                border = BorderStroke(
                    width = 0.8.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
                )
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 6.dp, vertical = 4.dp)
                ) {
                    FloatingPillChip(
                        icon = Icons.Default.ContentCopy,
                        label = stringResource(R.string.common_copy),
                        highlighted = true,
                        onClick = onCopy
                    )
                    if (state.isMultiLine) {
                        FloatingPillChip(
                            icon = Icons.AutoMirrored.Filled.WrapText,
                            label = stringResource(R.string.terminal_pill_join),
                            onClick = onCopyJoined
                        )
                    }
                    FloatingPillChip(
                        icon = Icons.Default.ContentPaste,
                        label = stringResource(R.string.common_paste),
                        onClick = onPaste
                    )
                    FloatingPillChip(
                        icon = Icons.Default.SelectAll,
                        label = stringResource(R.string.terminal_pill_line),
                        onClick = onSelectLine
                    )
                    FloatingPillChip(
                        icon = Icons.Default.GridView,
                        label = stringResource(
                            if (state.isBlockMode) R.string.terminal_pill_block_active else R.string.terminal_pill_block
                        ),
                        activeToggle = state.isBlockMode,
                        onClick = onToggleBlock
                    )
                    FloatingPillIconButton(
                        icon = Icons.Default.MoreHoriz,
                        contentDescription = stringResource(R.string.common_more),
                        onClick = onMore
                    )
                }
            }
        }
    }
}

@Composable
fun LinkTargetFloatingPill(
    state: LinkPillUiState?,
    onOpenUrl: (String) -> Unit,
    onCopyTarget: (String) -> Unit,
    onInsertPath: (String) -> Unit,
    onSelectText: () -> Unit,
    onShareTarget: (String, Boolean) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    class PillStateRef<T>(var value: T)
    val lastStateRef = remember { PillStateRef(state) }
    if (state != null) {
        lastStateRef.value = state
    }
    val active = lastStateRef.value
    val anchorX = active?.anchorX ?: 0
    val anchorY = active?.anchorY ?: 0
    AnchoredOverlayBox(
        anchorLeftProvider = { anchorX - 36 },
        anchorTopProvider = { anchorY - 24 },
        anchorRightProvider = { anchorX + 36 },
        anchorBottomProvider = { anchorY + 24 },
        modifier = modifier.fillMaxSize()
    ) {
        AnimatedVisibility(
            visible = state != null,
            enter = fadeIn(tween(130)) + scaleIn(
                initialScale = 0.90f,
                animationSpec = spring(dampingRatio = 0.78f, stiffness = 550f)
            ),
            exit = fadeOut(tween(80)) + scaleOut(
                targetScale = 0.95f,
                animationSpec = tween(80)
            )
        ) {
            if (active != null) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shadowElevation = 10.dp,
                    border = BorderStroke(
                        width = 0.8.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
                    ),
                    modifier = Modifier.widthIn(min = 210.dp, max = 336.dp)
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                    ) {
                        // Preview header
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(horizontal = 2.dp)
                        ) {
                            StatusPill(
                                label = if (active.isUrl) "URL" else "PATH",
                                badgeColor = if (active.isUrl) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.secondary
                                }
                            )
                            Text(
                                text = active.target,
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = Color.Transparent,
                                modifier = Modifier
                                    .size(24.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(onClick = onDismiss)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = stringResource(R.string.terminal_pill_close_link_cd),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                        }

                        // Action chips row
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.horizontalScroll(rememberScrollState())
                        ) {
                            if (active.isUrl) {
                                FloatingPillChip(
                                    icon = Icons.AutoMirrored.Filled.OpenInNew,
                                    label = stringResource(R.string.common_open),
                                    highlighted = true,
                                    onClick = { onOpenUrl(active.target) }
                                )
                                FloatingPillChip(
                                    icon = Icons.Default.ContentCopy,
                                    label = stringResource(R.string.common_copy),
                                    onClick = { onCopyTarget(active.target) }
                                )
                            } else {
                                FloatingPillChip(
                                    icon = Icons.AutoMirrored.Filled.KeyboardReturn,
                                    label = stringResource(R.string.common_insert),
                                    highlighted = true,
                                    onClick = { onInsertPath(active.target) }
                                )
                                FloatingPillChip(
                                    icon = Icons.Default.ContentCopy,
                                    label = stringResource(R.string.terminal_pill_copy_path),
                                    onClick = { onCopyTarget(active.target) }
                                )
                            }
                            if (active.includeSelectText) {
                                FloatingPillChip(
                                    icon = Icons.Default.TextFields,
                                    label = stringResource(R.string.terminal_pill_select_text),
                                    onClick = onSelectText
                                )
                            }
                            FloatingPillIconButton(
                                icon = Icons.Default.Share,
                                contentDescription = stringResource(R.string.common_share),
                                onClick = { onShareTarget(active.target, active.isUrl) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FloatingPillChip(
    icon: ImageVector,
    label: String,
    highlighted: Boolean = false,
    activeToggle: Boolean = false,
    onClick: () -> Unit
) {
    val containerColor = when {
        activeToggle -> MaterialTheme.colorScheme.primaryContainer
        highlighted -> MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
        else -> Color.Transparent
    }
    val contentColor = when {
        activeToggle -> MaterialTheme.colorScheme.onPrimaryContainer
        highlighted -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurface
    }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = containerColor,
        modifier = Modifier
            .height(34.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 10.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(15.dp)
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontSize = 12.sp,
                fontWeight = if (highlighted || activeToggle) FontWeight.SemiBold else FontWeight.Medium,
                color = contentColor,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun FloatingPillIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color.Transparent,
        modifier = Modifier
            .size(34.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(17.dp)
            )
        }
    }
}

/**
 * Places its child floating surface above or below the target rectangle while clamping inside
 * viewport bounds, without intercepting touches anywhere outside the child bounds.
 */
@Composable
private fun AnchoredOverlayBox(
    anchorLeftProvider: () -> Int,
    anchorTopProvider: () -> Int,
    anchorRightProvider: () -> Int,
    anchorBottomProvider: () -> Int,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val density = LocalDensity.current
    val edgeMarginPx = with(density) { 8.dp.roundToPx() }
    val gapPx = with(density) { 10.dp.roundToPx() }

    Layout(
        content = content,
        modifier = modifier
    ) { measurables, constraints ->
        val maxW = if (constraints.hasBoundedWidth) constraints.maxWidth else 0
        val maxH = if (constraints.hasBoundedHeight) constraints.maxHeight else 0
        val childMaxW = max(1, maxW - edgeMarginPx * 2)
        val childConstraints = Constraints(
            minWidth = 0,
            maxWidth = childMaxW,
            minHeight = 0,
            maxHeight = max(1, maxH - edgeMarginPx * 2)
        )
        val placeables = measurables.map { it.measure(childConstraints) }

        layout(maxW, maxH) {
            val anchorLeftPx = anchorLeftProvider()
            val anchorTopPx = anchorTopProvider()
            val anchorRightPx = anchorRightProvider()
            val anchorBottomPx = anchorBottomProvider()
            placeables.forEach { placeable ->
                val centerX = (anchorLeftPx + anchorRightPx) / 2
                val maxX = max(edgeMarginPx, maxW - placeable.width - edgeMarginPx)
                val x = min(maxX, max(edgeMarginPx, centerX - placeable.width / 2))

                val aboveY = anchorTopPx - placeable.height - gapPx
                val belowY = anchorBottomPx + gapPx
                val y = when {
                    aboveY >= edgeMarginPx -> aboveY
                    belowY + placeable.height <= maxH - edgeMarginPx -> belowY
                    else -> min(max(edgeMarginPx, maxH - placeable.height - edgeMarginPx), max(edgeMarginPx, aboveY))
                }
                placeable.placeRelative(x, y)
            }
        }
    }
}
