package com.termux.app.ui.styling

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FontDownload
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.termux.R
import com.termux.app.styling.ColorFilter
import com.termux.app.styling.ColorPalettePreview
import com.termux.app.styling.ColorThemeItem
import com.termux.app.styling.FontItem
import com.termux.app.styling.StylingTab
import com.termux.app.ui.components.ExpressiveDialogSurface
import com.termux.app.ui.components.ObsidianDialogTitle
import com.termux.app.ui.components.StatusPill

@Composable
internal fun StylingTabSwitcher(
    selectedTab: StylingTab,
    colorCount: Int,
    fontCount: Int,
    onSelectTab: (StylingTab) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp)
        ) {
            TabPillButton(
                label = stringResource(R.string.styling_tab_colors, colorCount),
                icon = Icons.Default.Palette,
                selected = selectedTab == StylingTab.COLORS,
                onClick = { onSelectTab(StylingTab.COLORS) },
                modifier = Modifier.weight(1f)
            )
            TabPillButton(
                label = stringResource(R.string.styling_tab_fonts, fontCount),
                icon = Icons.Default.FontDownload,
                selected = selectedTab == StylingTab.FONTS,
                onClick = { onSelectTab(StylingTab.FONTS) },
                modifier = Modifier.weight(1f)
            )
            TabPillButton(
                label = stringResource(R.string.styling_tab_background),
                icon = Icons.Default.Wallpaper,
                selected = selectedTab == StylingTab.BACKGROUND,
                onClick = { onSelectTab(StylingTab.BACKGROUND) },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
internal fun TabPillButton(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
        modifier = modifier
            .height(38.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(15.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontSize = 11.5.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun StylingSearchField(
    query: String,
    placeholder: String,
    onQueryChange: (String) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Box(
                contentAlignment = Alignment.CenterStart,
                modifier = Modifier.weight(1f)
            ) {
                if (query.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall.copy(
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (query.isNotEmpty()) {
                IconButton(
                    onClick = { onQueryChange("") },
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.styling_clear_search_cd),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
internal fun ColorFilterRow(
    selectedFilter: ColorFilter,
    onSelectFilter: (ColorFilter) -> Unit
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        FilterChipPill(
            label = stringResource(R.string.styling_filter_all),
            selected = selectedFilter == ColorFilter.ALL,
            onClick = { onSelectFilter(ColorFilter.ALL) }
        )
        FilterChipPill(
            label = stringResource(R.string.styling_filter_dark),
            selected = selectedFilter == ColorFilter.DARK,
            onClick = { onSelectFilter(ColorFilter.DARK) }
        )
        FilterChipPill(
            label = stringResource(R.string.styling_filter_light),
            selected = selectedFilter == ColorFilter.LIGHT,
            onClick = { onSelectFilter(ColorFilter.LIGHT) }
        )
    }
}

@Composable
internal fun FilterChipPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        border = BorderStroke(
            0.7.dp,
            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
        ),
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
        )
    }
}

private val RowCardShape = RoundedCornerShape(14.dp)
private val SwatchBoxShape = RoundedCornerShape(10.dp)
private val RowDotModifier = Modifier.size(9.dp).clip(CircleShape)
private val RowSelectedBorderWidth = 1.2.dp
private val RowNormalBorderWidth = 0.6.dp
private val SwatchBorderWidth = 0.8.dp

@Composable
private fun ThemeColorDot(colorArgb: Int) {
    Box(
        modifier = RowDotModifier.background(Color(colorArgb))
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ColorThemeRow(
    item: ColorThemeItem,
    isSelected: Boolean,
    onSelect: (ColorThemeItem) -> Unit,
    onLicenseClick: (ColorThemeItem) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val borderColor = if (isSelected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    }
    val containerColor = if (isSelected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
    } else {
        MaterialTheme.colorScheme.surfaceContainer
    }
    val borderStroke = remember(isSelected, borderColor) {
        BorderStroke(if (isSelected) RowSelectedBorderWidth else RowNormalBorderWidth, borderColor)
    }
    val swatchBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
    val swatchBg = remember(item.palette.background) { Color(item.palette.background) }
    val swatchFg = remember(item.palette.foreground) { Color(item.palette.foreground) }

    Surface(
        shape = RowCardShape,
        color = containerColor,
        border = borderStroke,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RowCardShape)
            .combinedClickable(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onSelect(item)
                },
                onLongClick = {
                    if (item.hasLicense) {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onLicenseClick(item)
                    }
                }
            )
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 9.dp)
        ) {
            // Mini swatch box
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(38.dp)
                    .clip(SwatchBoxShape)
                    .background(swatchBg)
                    .border(SwatchBorderWidth, swatchBorderColor, SwatchBoxShape)
            ) {
                Text(
                    text = "Aa",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = swatchFg
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = item.displayName,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    StatusPill(
                        label = stringResource(if (item.isDark) R.string.styling_badge_dark else R.string.styling_badge_light),
                        badgeColor = if (item.isDark) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.tertiary
                        }
                    )
                }

                Spacer(modifier = Modifier.height(5.dp))

                // 6 accent color dots
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    ThemeColorDot(item.palette.color1)
                    ThemeColorDot(item.palette.color2)
                    ThemeColorDot(item.palette.color3)
                    ThemeColorDot(item.palette.color4)
                    ThemeColorDot(item.palette.color5)
                    ThemeColorDot(item.palette.color6)
                }
            }

            StylingRowTrailingActions(
                hasLicense = item.hasLicense,
                isSelected = isSelected,
                onLicenseClick = { onLicenseClick(item) }
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FontItemRow(
    item: FontItem,
    isSelected: Boolean,
    onSelect: (FontItem) -> Unit,
    onLicenseClick: (FontItem) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val borderColor = if (isSelected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    }
    val containerColor = if (isSelected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
    } else {
        MaterialTheme.colorScheme.surfaceContainer
    }
    val borderStroke = remember(isSelected, borderColor) {
        BorderStroke(if (isSelected) RowSelectedBorderWidth else RowNormalBorderWidth, borderColor)
    }

    Surface(
        shape = RowCardShape,
        color = containerColor,
        border = borderStroke,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RowCardShape)
            .combinedClickable(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onSelect(item)
                },
                onLongClick = {
                    if (item.hasLicense) {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onLicenseClick(item)
                    }
                }
            )
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Surface(
                shape = SwatchBoxShape,
                color = if (isSelected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
                modifier = Modifier.size(36.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = "Aa",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.displayName,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(3.dp))
                StatusPill(
                    label = item.badge,
                    badgeColor = if (item.isDefault) {
                        MaterialTheme.colorScheme.secondary
                    } else {
                        MaterialTheme.colorScheme.primary
                    }
                )
            }

            StylingRowTrailingActions(
                hasLicense = item.hasLicense,
                isSelected = isSelected,
                onLicenseClick = { onLicenseClick(item) }
            )
        }
    }
}

@Composable
private fun StylingRowTrailingActions(
    hasLicense: Boolean,
    isSelected: Boolean,
    onLicenseClick: () -> Unit
) {
    if (hasLicense) {
        IconButton(
            onClick = onLicenseClick,
            modifier = Modifier.size(32.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Info,
                contentDescription = stringResource(R.string.styling_license_cd),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp)
            )
        }
    }

    if (isSelected) {
        Spacer(modifier = Modifier.width(4.dp))
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(22.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = stringResource(R.string.styling_active_cd),
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}

@Composable
internal fun EmptyStylingResult(
    message: String,
    modifier: Modifier = Modifier
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.fillMaxWidth()
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
internal fun CustomActiveStylingRow(
    title: String,
    badge: String,
    previewFontFamily: FontFamily = FontFamily.Monospace,
    previewPalette: ColorPalettePreview? = null
) {
    Surface(
        shape = RowCardShape,
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f),
        border = BorderStroke(RowSelectedBorderWidth, MaterialTheme.colorScheme.primary),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Surface(
                shape = SwatchBoxShape,
                color = previewPalette?.let { Color(it.background) } ?: MaterialTheme.colorScheme.primary,
                border = previewPalette?.let {
                    BorderStroke(SwatchBorderWidth, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                },
                modifier = Modifier.size(36.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = "Aa",
                        fontFamily = previewFontFamily,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = previewPalette?.let { Color(it.foreground) } ?: MaterialTheme.colorScheme.onPrimary
                    )
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(3.dp))
                StatusPill(
                    label = badge,
                    badgeColor = MaterialTheme.colorScheme.primary
                )
            }
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = stringResource(R.string.styling_active_cd),
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }
    }
}

@Composable
internal fun ImportStylingActionRow(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = RowCardShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(RowNormalBorderWidth, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RowCardShape)
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 11.dp)
        ) {
            Surface(
                shape = SwatchBoxShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.size(36.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.UploadFile,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
internal fun ResetStylingDialog(
    onDismiss: () -> Unit,
    onResetColors: () -> Unit,
    onResetFont: () -> Unit,
    onResetBackground: () -> Unit,
    onResetAll: () -> Unit
) {
    ExpressiveDialogSurface(onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp)
        ) {
            ObsidianDialogTitle(
                title = stringResource(R.string.styling_reset_dialog_title),
                onClose = onDismiss,
                closeContentDescription = stringResource(R.string.common_cancel)
            )

            Spacer(modifier = Modifier.height(14.dp))

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ResetOptionRow(
                    title = stringResource(R.string.styling_reset_colors_title),
                    subtitle = stringResource(R.string.styling_reset_colors_target),
                    onClick = onResetColors
                )
                ResetOptionRow(
                    title = stringResource(R.string.styling_reset_font_title),
                    subtitle = stringResource(R.string.styling_reset_font_target),
                    onClick = onResetFont
                )
                ResetOptionRow(
                    title = stringResource(R.string.styling_reset_background_title),
                    subtitle = stringResource(R.string.styling_reset_background_target),
                    onClick = onResetBackground
                )
                ResetOptionRow(
                    title = stringResource(R.string.styling_reset_all_title),
                    onClick = onResetAll
                )
            }
        }
    }
}

@Composable
internal fun ResetOptionRow(
    title: String,
    subtitle: String? = null,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = if (subtitle.isNullOrBlank()) 12.dp else 9.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp
                )
            }
        }
    }
}
