package com.termux.app.styling

import androidx.compose.runtime.Immutable
import com.termux.shared.termux.settings.preferences.TermuxPreferenceConstants.TERMUX_APP
import com.termux.terminal.TerminalColorScheme
import com.termux.terminal.TerminalColors
import com.termux.terminal.TextStyle

const val STYLING_DEFAULT_ID = "Default"
const val STYLING_CUSTOM_ID = "__custom__"

enum class StylingTab {
    COLORS,
    FONTS,
    BACKGROUND
}

enum class BackgroundOrientation(val fileName: String) {
    PORTRAIT("background-portrait.img"),
    LANDSCAPE("background-landscape.img")
}

@Immutable
data class BackgroundImageState(
    val hasPortraitImage: Boolean = false,
    val hasLandscapeImage: Boolean = false,
    val portraitVersion: Long = 0L,
    val landscapeVersion: Long = 0L,
    val opacityPercent: Int = TERMUX_APP.DEFAULT_VALUE_TERMINAL_BACKGROUND_OPACITY
) {
    val hasAnyImage: Boolean
        get() = hasPortraitImage || hasLandscapeImage
}

enum class ColorFilter(val nativeMode: Int) {
    ALL(0),
    DARK(1),
    LIGHT(2)
}

@Immutable
data class ColorPalettePreview(
    val background: Int,
    val foreground: Int,
    val cursor: Int,
    val color0: Int,
    val color1: Int,
    val color2: Int,
    val color3: Int,
    val color4: Int,
    val color5: Int,
    val color6: Int,
    val color7: Int,
    val color8: Int,
    val color9: Int,
    val color10: Int,
    val color11: Int,
    val color12: Int,
    val color13: Int,
    val color14: Int,
    val color15: Int
) {
    val isDark: Boolean
        get() = TerminalColors.getPerceivedBrightnessOfColor(background) < 130

    companion object {
        fun fromScheme(scheme: TerminalColorScheme): ColorPalettePreview =
            fromArgb259(scheme.mDefaultColors)

        fun fromArgb259(colors: IntArray): ColorPalettePreview = ColorPalettePreview(
            background = colors[TextStyle.COLOR_INDEX_BACKGROUND],
            foreground = colors[TextStyle.COLOR_INDEX_FOREGROUND],
            cursor = colors[TextStyle.COLOR_INDEX_CURSOR],
            color0 = colors[0],
            color1 = colors[1],
            color2 = colors[2],
            color3 = colors[3],
            color4 = colors[4],
            color5 = colors[5],
            color6 = colors[6],
            color7 = colors[7],
            color8 = colors[8],
            color9 = colors[9],
            color10 = colors[10],
            color11 = colors[11],
            color12 = colors[12],
            color13 = colors[13],
            color14 = colors[14],
            color15 = colors[15]
        )
    }
}

@Immutable
data class ColorThemeItem(
    val id: String,
    val fileName: String,
    val displayName: String,
    val isDefault: Boolean,
    val isDark: Boolean,
    val hasLicense: Boolean,
    val palette: ColorPalettePreview
)

@Immutable
data class FontItem(
    val id: String,
    val fileName: String,
    val displayName: String,
    val isDefault: Boolean,
    val badge: String,
    val hasLicense: Boolean,
    val regularAssetPath: String?,
    val boldAssetPath: String? = null,
    val italicAssetPath: String? = null,
    val boldItalicAssetPath: String? = null,
    val thinAssetPath: String? = null,
    val licenseAssetPath: String? = null
)
