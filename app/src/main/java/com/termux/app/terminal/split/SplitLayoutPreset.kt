package com.termux.app.terminal.split

import androidx.annotation.StringRes
import com.termux.R

/**
 * Windows 11-style Snap Layout presets for Termux multi-window split panes.
 * Up to [MAX_ENABLED_PRESETS] presets can be active in the quick Snap Picker at once.
 */
enum class SplitLayoutPreset(
    val id: String,
    val slotCount: Int,
    val label: String,
    @StringRes val labelRes: Int,
    val shortLabel: String
) {
    SINGLE("single", 1, "Single", R.string.split_preset_single, "1"),
    SPLIT_2_VERTICAL("split_2_v", 2, "2 Stacked", R.string.split_preset_2_v, "2V"),
    SPLIT_2_HORIZONTAL("split_2_h", 2, "2 Side-by-Side", R.string.split_preset_2_h, "2H"),
    SPLIT_2_TOP_BIG("split_2_top_big", 2, "2 Top Focus", R.string.split_preset_2_top_big, "2T+"),
    SPLIT_2_LEFT_BIG("split_2_left_big", 2, "2 Left Focus", R.string.split_preset_2_left_big, "2L+"),
    SPLIT_3_TOP_WIDE("split_3_top", 3, "3 Top Wide", R.string.split_preset_3_top, "1+2"),
    SPLIT_3_BOTTOM_WIDE("split_3_bottom", 3, "3 Bottom Wide", R.string.split_preset_3_bottom, "2+1"),
    SPLIT_3_LEFT_WIDE("split_3_left", 3, "3 Left Wide", R.string.split_preset_3_left, "1|2"),
    SPLIT_3_RIGHT_WIDE("split_3_right", 3, "3 Right Wide", R.string.split_preset_3_right, "2|1"),
    SPLIT_3_ROWS("split_3_rows", 3, "3 Equal Rows", R.string.split_preset_3_rows, "3V"),
    SPLIT_3_COLS("split_3_cols", 3, "3 Equal Columns", R.string.split_preset_3_cols, "3H"),
    SPLIT_4_GRID("split_4_grid", 4, "4 Grid 2×2", R.string.split_preset_4_grid, "2×2");

    companion object {
        const val MAX_ENABLED_PRESETS = 6

        @JvmField
        val DEFAULT_ENABLED_PRESETS: List<SplitLayoutPreset> = listOf(
            SINGLE,
            SPLIT_2_VERTICAL,
            SPLIT_2_HORIZONTAL,
            SPLIT_3_TOP_WIDE,
            SPLIT_3_LEFT_WIDE,
            SPLIT_4_GRID
        )

        @JvmStatic
        fun fromId(id: String?): SplitLayoutPreset =
            entries.firstOrNull { it.id == id } ?: SINGLE

        @JvmStatic
        fun parseEnabledPresets(csv: String?): List<SplitLayoutPreset> {
            if (csv.isNullOrBlank()) return DEFAULT_ENABLED_PRESETS
            val parsed = csv.split(',')
                .mapNotNull { token -> entries.firstOrNull { it.id == token.trim() } }
                .distinct()
                .take(MAX_ENABLED_PRESETS)
            return parsed.ifEmpty { DEFAULT_ENABLED_PRESETS }
        }

        @JvmStatic
        fun toEnabledPresetsCsv(presets: List<SplitLayoutPreset>): String {
            val bounded = presets.distinct().take(MAX_ENABLED_PRESETS)
            val source = bounded.ifEmpty { DEFAULT_ENABLED_PRESETS }
            return source.joinToString(",") { it.id }
        }

        @JvmStatic
        @JvmOverloads
        fun autoForPaneCount(count: Int, previous: SplitLayoutPreset? = null): SplitLayoutPreset {
            return when {
                count <= 1 -> SINGLE
                count == 2 -> if (previous != null && previous.slotCount == 2) previous else SPLIT_2_VERTICAL
                count == 3 -> if (previous != null && previous.slotCount == 3) previous else SPLIT_3_LEFT_WIDE
                else -> SPLIT_4_GRID
            }
        }

        @JvmStatic
        fun downgradeForPaneCount(count: Int, previous: SplitLayoutPreset): SplitLayoutPreset {
            return when {
                count <= 1 -> SINGLE
                count == 2 -> when (previous) {
                    SPLIT_2_HORIZONTAL,
                    SPLIT_2_LEFT_BIG,
                    SPLIT_3_LEFT_WIDE,
                    SPLIT_3_RIGHT_WIDE,
                    SPLIT_3_COLS -> SPLIT_2_HORIZONTAL
                    SPLIT_2_TOP_BIG -> SPLIT_2_TOP_BIG
                    else -> SPLIT_2_VERTICAL
                }
                count == 3 -> when (previous) {
                    SPLIT_3_LEFT_WIDE,
                    SPLIT_3_RIGHT_WIDE,
                    SPLIT_3_BOTTOM_WIDE,
                    SPLIT_3_ROWS,
                    SPLIT_3_COLS -> previous
                    else -> SPLIT_3_TOP_WIDE
                }
                else -> SPLIT_4_GRID
            }
        }
    }
}
