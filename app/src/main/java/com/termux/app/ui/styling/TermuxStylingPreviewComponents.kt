package com.termux.app.ui.styling

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.termux.R
import com.termux.app.styling.BackgroundOrientation
import com.termux.app.styling.ColorPalettePreview

@Composable
internal fun CompactTerminalPreviewBar(
    palette: ColorPalettePreview,
    fontFamily: FontFamily,
    colorLabel: String,
    fontLabel: String,
    isCustomColor: Boolean,
    isCustomFont: Boolean,
    backgroundBitmap: Bitmap? = null,
    backgroundOpacityPercent: Int = 100
) {
    val bgColor = Color(palette.background)
    val fgColor = Color(palette.foreground)
    val validBitmap = backgroundBitmap?.takeUnless { it.isRecycled }
    val imageBitmap = remember(validBitmap) { validBitmap?.asImageBitmap() }
    val overlayAlpha = if (imageBitmap != null) (backgroundOpacityPercent.coerceIn(0, 100) / 100f) else 1f
    val borderColor = if (palette.isDark) {
        Color.White.copy(alpha = 0.14f)
    } else {
        Color.Black.copy(alpha = 0.14f)
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = bgColor,
        border = BorderStroke(0.8.dp, borderColor),
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            if (imageBitmap != null) {
                Image(
                    bitmap = imageBitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize()
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(bgColor.copy(alpha = overlayAlpha))
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text(
                    text = "$ ls -la",
                    fontFamily = fontFamily,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(palette.color2),
                    maxLines = 1
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (isCustomColor) stringResource(R.string.styling_custom_color) else colorLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = fgColor.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Text(
                    text = " • ",
                    style = MaterialTheme.typography.labelSmall,
                    color = fgColor.copy(alpha = 0.45f)
                )
                Text(
                    text = if (isCustomFont) stringResource(R.string.styling_custom_font) else fontLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(palette.color6),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
internal fun TerminalLivePreviewCard(
    palette: ColorPalettePreview,
    fontFamily: FontFamily,
    colorLabel: String,
    fontLabel: String,
    isCustomColor: Boolean,
    isCustomFont: Boolean,
    backgroundBitmap: Bitmap? = null,
    backgroundOpacityPercent: Int = 100,
    previewOrientation: BackgroundOrientation = BackgroundOrientation.PORTRAIT,
    showOrientationToggle: Boolean = false,
    onSelectPreviewOrientation: (BackgroundOrientation) -> Unit = {}
) {
    val bgColor = Color(palette.background)
    val fgColor = Color(palette.foreground)
    val validBitmap = backgroundBitmap?.takeUnless { it.isRecycled }
    val imageBitmap = remember(validBitmap) { validBitmap?.asImageBitmap() }
    val overlayAlpha = if (imageBitmap != null) (backgroundOpacityPercent.coerceIn(0, 100) / 100f) else 1f
    val borderColor = if (palette.isDark) {
        Color.White.copy(alpha = 0.14f)
    } else {
        Color.Black.copy(alpha = 0.14f)
    }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = bgColor,
        border = BorderStroke(0.8.dp, borderColor),
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            if (imageBitmap != null) {
                Image(
                    bitmap = imageBitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize()
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(bgColor.copy(alpha = overlayAlpha))
                    .padding(horizontal = 14.dp, vertical = 12.dp)
            ) {
                // Header bar with terminal dots, active labels, and optional orientation toggle
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(Color(palette.color1))
                        )
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(Color(palette.color3))
                        )
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(Color(palette.color2))
                        )
                    }

                    Spacer(modifier = Modifier.width(10.dp))

                    Text(
                        text = if (isCustomColor) stringResource(R.string.styling_custom_color) else colorLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = fgColor.copy(alpha = 0.85f),
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )

                    Text(
                        text = " • ",
                        style = MaterialTheme.typography.labelSmall,
                        color = fgColor.copy(alpha = 0.45f)
                    )

                    Text(
                        text = if (isCustomFont) stringResource(R.string.styling_custom_font) else fontLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(palette.color6),
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )

                    if (showOrientationToggle) {
                        Spacer(modifier = Modifier.width(6.dp))
                        PreviewOrientationToggle(
                            selected = previewOrientation,
                            fgColor = fgColor,
                            accentColor = Color(palette.color4),
                            onSelect = onSelectPreviewOrientation
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Simulated terminal lines using active font & ANSI colors
                val line1 = remember(palette) {
                    buildAnnotatedString {
                        withStyle(SpanStyle(color = Color(palette.color2), fontWeight = FontWeight.Bold)) {
                            append("u0_a12@termux ")
                        }
                        withStyle(SpanStyle(color = Color(palette.color4), fontWeight = FontWeight.Bold)) {
                            append("~/projects ")
                        }
                        withStyle(SpanStyle(color = Color(palette.color6))) {
                            append("git:(main) ")
                        }
                        withStyle(SpanStyle(color = fgColor)) {
                            append("ls -la")
                        }
                    }
                }
                val line2 = remember(palette) {
                    buildAnnotatedString {
                        withStyle(SpanStyle(color = Color(palette.color8))) {
                            append("drwxr-xr-x ")
                        }
                        withStyle(SpanStyle(color = Color(palette.color4), fontWeight = FontWeight.SemiBold)) {
                            append("src/ ")
                        }
                        withStyle(SpanStyle(color = Color(palette.color2))) {
                            append("build.sh* ")
                        }
                        withStyle(SpanStyle(color = Color(palette.color3))) {
                            append("config.yml")
                        }
                    }
                }
                val line3 = remember(palette) {
                    buildAnnotatedString {
                        withStyle(SpanStyle(color = Color(palette.color5), fontWeight = FontWeight.Bold)) {
                            append("const ")
                        }
                        withStyle(SpanStyle(color = fgColor)) {
                            append("fps = ")
                        }
                        withStyle(SpanStyle(color = Color(palette.color11))) {
                            append("120")
                        }
                        withStyle(SpanStyle(color = fgColor)) {
                            append("; ")
                        }
                        withStyle(SpanStyle(color = Color(palette.color1))) {
                            append("// zero-jank 0123456789")
                        }
                    }
                }

                Text(
                    text = line1,
                    fontFamily = fontFamily,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = line2,
                    fontFamily = fontFamily,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = line3,
                        fontFamily = fontFamily,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Spacer(modifier = Modifier.width(3.dp))
                    Box(
                        modifier = Modifier
                            .width(6.dp)
                            .height(13.dp)
                            .background(Color(palette.cursor))
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                // 16-color compact ANSI strip
                val ansiColors = remember(palette) {
                    intArrayOf(
                        palette.color0, palette.color1, palette.color2, palette.color3,
                        palette.color4, palette.color5, palette.color6, palette.color7,
                        palette.color8, palette.color9, palette.color10, palette.color11,
                        palette.color12, palette.color13, palette.color14, palette.color15
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    for (i in ansiColors.indices) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(6.dp)
                                .clip(RoundedCornerShape(50))
                                .background(Color(ansiColors[i]))
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PreviewOrientationToggle(
    selected: BackgroundOrientation,
    fgColor: Color,
    accentColor: Color,
    onSelect: (BackgroundOrientation) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = fgColor.copy(alpha = 0.12f)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(2.dp)
        ) {
            OrientationToggleChip(
                label = stringResource(R.string.styling_bg_preview_portrait),
                selected = selected == BackgroundOrientation.PORTRAIT,
                fgColor = fgColor,
                accentColor = accentColor,
                onClick = { onSelect(BackgroundOrientation.PORTRAIT) }
            )
            OrientationToggleChip(
                label = stringResource(R.string.styling_bg_preview_landscape),
                selected = selected == BackgroundOrientation.LANDSCAPE,
                fgColor = fgColor,
                accentColor = accentColor,
                onClick = { onSelect(BackgroundOrientation.LANDSCAPE) }
            )
        }
    }
}

@Composable
private fun OrientationToggleChip(
    label: String,
    selected: Boolean,
    fgColor: Color,
    accentColor: Color,
    onClick: () -> Unit
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) accentColor.copy(alpha = 0.3f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 2.dp)
    ) {
        Text(
            text = label,
            fontSize = 9.5.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) fgColor else fgColor.copy(alpha = 0.65f),
            maxLines = 1
        )
    }
}
