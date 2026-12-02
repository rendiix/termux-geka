package com.termux.app.styling

import com.termux.terminal.NativeStyling
import java.util.concurrent.atomic.AtomicLong

/**
 * Thin Kotlin bridge to Rust atomic generation counters in `libtermux_core.so`
 * and process-local extra keys generation counter.
 */
object TermuxStylingManager {
    const val STYLE_TARGET_COLORS = "colors"
    const val STYLE_TARGET_FONT = "font"
    const val STYLE_TARGET_EXTRA_KEYS = "extra-keys"

    private val extraKeysGeneration = AtomicLong(0L)
    private val propertiesGeneration = AtomicLong(0L)

    @JvmStatic
    fun getColorGeneration(): Long = NativeStyling.getColorGeneration()

    @JvmStatic
    fun getFontGeneration(): Long = NativeStyling.getFontGeneration()

    @JvmStatic
    fun getExtraKeysGeneration(): Long = extraKeysGeneration.get()

    @JvmStatic
    fun notifyExtraKeysChanged(): Long = extraKeysGeneration.incrementAndGet()

    @JvmStatic
    fun getPropertiesGeneration(): Long = propertiesGeneration.get()

    @JvmStatic
    fun notifyPropertiesChanged(): Long = propertiesGeneration.incrementAndGet()
}
