package com.termux.app.ui.styling

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Opacity
import androidx.compose.material.icons.filled.StayCurrentLandscape
import androidx.compose.material.icons.filled.StayCurrentPortrait
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.termux.R
import com.termux.app.styling.BackgroundImageState
import com.termux.app.styling.BackgroundOrientation
import com.termux.app.ui.components.StatusPill
import kotlin.math.roundToInt

private val OPACITY_PRESETS = intArrayOf(100, 85, 70, 50, 25, 0)

@Composable
internal fun BackgroundStylingTabContent(
    backgroundState: BackgroundImageState,
    portraitBitmap: Bitmap?,
    landscapeBitmap: Bitmap?,
    isBusy: Boolean,
    onOpacityChange: (Int) -> Unit,
    onPickImage: (BackgroundOrientation) -> Unit,
    onClearImage: (BackgroundOrientation) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 16.dp)
    ) {
        BackgroundOpacityCard(
            opacityPercent = backgroundState.opacityPercent,
            hasAnyImage = backgroundState.hasAnyImage,
            onOpacityChange = onOpacityChange
        )

        BackgroundPicturesCard(
            backgroundState = backgroundState,
            portraitBitmap = portraitBitmap,
            landscapeBitmap = landscapeBitmap,
            isBusy = isBusy,
            onPickImage = onPickImage,
            onClearImage = onClearImage
        )
    }
}

@Composable
private fun BackgroundOpacityCard(
    opacityPercent: Int,
    hasAnyImage: Boolean,
    onOpacityChange: (Int) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = Icons.Default.Opacity,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.styling_bg_opacity_title),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                StatusPill(
                    label = stringResource(R.string.styling_bg_opacity_value, opacityPercent),
                    badgeColor = MaterialTheme.colorScheme.primary
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            Slider(
                value = opacityPercent.toFloat(),
                onValueChange = { onOpacityChange(it.roundToInt()) },
                valueRange = 0f..100f,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                for (preset in OPACITY_PRESETS) {
                    val selected = opacityPercent == preset
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = if (selected) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        border = BorderStroke(
                            0.7.dp,
                            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(50))
                            .clickable { onOpacityChange(preset) }
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(vertical = 5.dp)
                        ) {
                            Text(
                                text = "$preset%",
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 10.5.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            if (!hasAnyImage) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.styling_bg_opacity_hint_no_image),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp
                )
            }
        }
    }
}

@Composable
private fun BackgroundPicturesCard(
    backgroundState: BackgroundImageState,
    portraitBitmap: Bitmap?,
    landscapeBitmap: Bitmap?,
    isBusy: Boolean,
    onPickImage: (BackgroundOrientation) -> Unit,
    onClearImage: (BackgroundOrientation) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = Icons.Default.Image,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.styling_bg_picture_section),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = stringResource(R.string.styling_bg_picture_scope_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.sp
            )

            Spacer(modifier = Modifier.height(12.dp))

            OrientationPictureSlotRow(
                title = stringResource(R.string.styling_bg_portrait_title),
                status = when {
                    backgroundState.hasPortraitImage -> stringResource(R.string.styling_bg_status_custom)
                    backgroundState.hasLandscapeImage -> stringResource(R.string.styling_bg_status_fallback_landscape)
                    else -> stringResource(R.string.styling_bg_status_not_set)
                },
                previewBitmap = portraitBitmap,
                placeholderIcon = Icons.Default.StayCurrentPortrait,
                thumbWidth = 40.dp,
                thumbHeight = 62.dp,
                hasImage = backgroundState.hasPortraitImage,
                isBusy = isBusy,
                onPick = { onPickImage(BackgroundOrientation.PORTRAIT) },
                onClear = { onClearImage(BackgroundOrientation.PORTRAIT) }
            )

            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                thickness = 0.6.dp,
                modifier = Modifier.padding(vertical = 10.dp)
            )

            OrientationPictureSlotRow(
                title = stringResource(R.string.styling_bg_landscape_title),
                status = when {
                    backgroundState.hasLandscapeImage -> stringResource(R.string.styling_bg_status_custom)
                    backgroundState.hasPortraitImage -> stringResource(R.string.styling_bg_status_fallback_portrait)
                    else -> stringResource(R.string.styling_bg_status_not_set)
                },
                previewBitmap = landscapeBitmap,
                placeholderIcon = Icons.Default.StayCurrentLandscape,
                thumbWidth = 62.dp,
                thumbHeight = 40.dp,
                hasImage = backgroundState.hasLandscapeImage,
                isBusy = isBusy,
                onPick = { onPickImage(BackgroundOrientation.LANDSCAPE) },
                onClear = { onClearImage(BackgroundOrientation.LANDSCAPE) }
            )
        }
    }
}

@Composable
private fun OrientationPictureSlotRow(
    title: String,
    status: String,
    previewBitmap: Bitmap?,
    placeholderIcon: ImageVector,
    thumbWidth: Dp,
    thumbHeight: Dp,
    hasImage: Boolean,
    isBusy: Boolean,
    onPick: () -> Unit,
    onClear: () -> Unit
) {
    val validBitmap = previewBitmap?.takeUnless { it.isRecycled }
    val imageBitmap = remember(validBitmap) { validBitmap?.asImageBitmap() }
    val thumbShape = RoundedCornerShape(8.dp)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(width = 64.dp, height = 64.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(width = thumbWidth, height = thumbHeight)
                    .clip(thumbShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .border(
                        width = 0.8.dp,
                        color = if (hasImage) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                        shape = thumbShape
                    )
                    .clickable(enabled = !isBusy, onClick = onPick)
            ) {
                if (imageBitmap != null) {
                    Image(
                        bitmap = imageBitmap,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = placeholderIcon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.width(10.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = status,
                style = MaterialTheme.typography.bodySmall,
                color = if (hasImage) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        FilledTonalButton(
            onClick = onPick,
            enabled = !isBusy,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            shape = RoundedCornerShape(10.dp),
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurface
            )
        ) {
            Text(
                text = stringResource(if (hasImage) R.string.styling_bg_change else R.string.styling_bg_pick),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold
            )
        }

        if (hasImage) {
            IconButton(
                onClick = onClear,
                enabled = !isBusy,
                modifier = Modifier.size(34.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.DeleteOutline,
                    contentDescription = stringResource(R.string.styling_bg_remove),
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}
