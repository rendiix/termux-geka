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
    const val STYLE_TARGET_BACKGROUND = "background"

    private val localColorGeneration = AtomicLong(0L)
    private val localFontGeneration = AtomicLong(0L)
    private val extraKeysGeneration = AtomicLong(0L)
    private val propertiesGeneration = AtomicLong(0L)
    private val backgroundGeneration = AtomicLong(0L)
    private val backgroundImageGeneration = AtomicLong(0L)

    @JvmStatic
    fun getColorGeneration(): Long = NativeStyling.getColorGeneration() + localColorGeneration.get()

    @JvmStatic
    fun notifyColorsChanged(): Long = NativeStyling.getColorGeneration() + localColorGeneration.incrementAndGet()

    @JvmStatic
    fun getFontGeneration(): Long = NativeStyling.getFontGeneration() + localFontGeneration.get()

    @JvmStatic
    fun notifyFontChanged(): Long = NativeStyling.getFontGeneration() + localFontGeneration.incrementAndGet()

    @JvmStatic
    fun getExtraKeysGeneration(): Long = extraKeysGeneration.get()

    @JvmStatic
    fun notifyExtraKeysChanged(): Long = extraKeysGeneration.incrementAndGet()

    @JvmStatic
    fun getPropertiesGeneration(): Long = propertiesGeneration.get()

    @JvmStatic
    fun notifyPropertiesChanged(): Long = propertiesGeneration.incrementAndGet()

    @JvmStatic
    fun getBackgroundGeneration(): Long = backgroundGeneration.get()

    @JvmStatic
    fun notifyBackgroundChanged(): Long = backgroundGeneration.incrementAndGet()

    @JvmStatic
    fun getBackgroundImageGeneration(): Long = backgroundImageGeneration.get()

    @JvmStatic
    fun notifyBackgroundImageChanged(): Long {
        backgroundImageGeneration.incrementAndGet()
        return backgroundGeneration.incrementAndGet()
    }
}
