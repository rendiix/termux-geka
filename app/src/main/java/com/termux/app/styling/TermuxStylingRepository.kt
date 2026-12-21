package com.termux.app.styling

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import com.termux.R
import com.termux.shared.termux.TermuxConstants
import com.termux.shared.termux.TermuxConstants.TERMUX_APP.TERMUX_ACTIVITY
import com.termux.terminal.NativeStyling
import com.termux.terminal.TerminalColorScheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets

/**
 * Thin Android orchestrator delegating color cataloging, search/filtering, parsing,
 * atomic file writes, and active state detection to Rust (`libtermux_core.so`).
 */
class TermuxStylingRepository(
    context: Context,
    private val termuxDir: File = TermuxConstants.TERMUX_DATA_HOME_DIR
) {
    private val appContext = context.applicationContext
    private val colorApplyMutex = Mutex()
    private val fontApplyMutex = Mutex()

    @Volatile
    private var cachedColorThemeCount: Int = 0

    private fun resolveColorThemeCount(): Int {
        val cached = cachedColorThemeCount
        if (cached > 0) return cached
        val count = NativeStyling.getColorThemeCount().coerceAtLeast(1)
        cachedColorThemeCount = count
        return count
    }

    suspend fun getColorThemeCount(): Int = withContext(Dispatchers.IO) {
        resolveColorThemeCount()
    }

    suspend fun queryColorThemes(query: String, filter: ColorFilter): List<ColorThemeItem> =
        withContext(Dispatchers.IO) {
            val maxCount = resolveColorThemeCount()
            val flatInts = IntArray(maxCount * QUERY_INT_STRIDE)
            val strings = NativeStyling.queryColorThemes(query, filter.nativeMode, flatInts)
                ?: return@withContext emptyList()

            val count = strings.size / 2
            val items = ArrayList<ColorThemeItem>(count)
            for (i in 0 until count) {
                val id = strings[i * 2]
                val displayName = strings[i * 2 + 1]
                val base = i * QUERY_INT_STRIDE
                val isDefault = flatInts[base] != 0
                val isDark = flatInts[base + 1] != 0
                val hasLicense = flatInts[base + 2] != 0
                val palette = ColorPalettePreview(
                    background = flatInts[base + 3],
                    foreground = flatInts[base + 4],
                    cursor = flatInts[base + 5],
                    color0 = flatInts[base + 6],
                    color1 = flatInts[base + 7],
                    color2 = flatInts[base + 8],
                    color3 = flatInts[base + 9],
                    color4 = flatInts[base + 10],
                    color5 = flatInts[base + 11],
                    color6 = flatInts[base + 12],
                    color7 = flatInts[base + 13],
                    color8 = flatInts[base + 14],
                    color9 = flatInts[base + 15],
                    color10 = flatInts[base + 16],
                    color11 = flatInts[base + 17],
                    color12 = flatInts[base + 18],
                    color13 = flatInts[base + 19],
                    color14 = flatInts[base + 20],
                    color15 = flatInts[base + 21]
                )
                items.add(
                    ColorThemeItem(
                        id = id,
                        fileName = id,
                        displayName = displayName,
                        isDefault = isDefault,
                        isDark = isDark,
                        hasLicense = hasLicense,
                        palette = palette
                    )
                )
            }
            items
        }

    suspend fun loadColorThemes(): List<ColorThemeItem> = queryColorThemes("", ColorFilter.ALL)

    suspend fun loadFonts(): List<FontItem> = withContext(Dispatchers.IO) {
        listOf(buildDefaultJetBrainsFont())
    }

    suspend fun detectActiveColorId(): String = withContext(Dispatchers.IO) {
        NativeStyling.detectActiveColorId(termuxDir.absolutePath) ?: STYLING_DEFAULT_ID
    }

    suspend fun loadCurrentDiskColorPalette(): ColorPalettePreview? = withContext(Dispatchers.IO) {
        val buf = IntArray(259)
        if (NativeStyling.loadActivePalette(termuxDir.absolutePath, buf)) {
            ColorPalettePreview.fromArgb259(buf)
        } else {
            null
        }
    }

    suspend fun detectActiveFontId(): String = withContext(Dispatchers.IO) {
        NativeStyling.detectActiveFontId(termuxDir.absolutePath) ?: STYLING_DEFAULT_ID
    }

    suspend fun loadPreviewTypeface(
        fontItem: FontItem?,
        activeFontId: String = fontItem?.id ?: STYLING_DEFAULT_ID
    ): Typeface = withContext(Dispatchers.IO) {
        when {
            activeFontId == STYLING_CUSTOM_ID -> {
                val customFile = File(termuxDir, FONT_OUTPUT_FILE)
                if (customFile.isFile && customFile.length() > 0L) {
                    runCatching { Typeface.createFromFile(customFile) }.getOrNull()
                        ?: loadDefaultJetBrainsTypeface()
                } else {
                    loadDefaultJetBrainsTypeface()
                }
            }
            fontItem == null || fontItem.isDefault -> loadDefaultJetBrainsTypeface()
            else -> {
                val assetPath = fontItem.regularAssetPath ?: DEFAULT_TERMINAL_FONT_ASSET
                runCatching { Typeface.createFromAsset(appContext.assets, assetPath) }
                    .getOrElse { loadDefaultJetBrainsTypeface() }
            }
        }
    }

    suspend fun loadColorLicenseText(themeId: String): String? = withContext(Dispatchers.IO) {
        NativeStyling.getColorThemeLicense(themeId)
    }

    suspend fun loadFontLicenseText(item: FontItem): String? = withContext(Dispatchers.IO) {
        val path = item.licenseAssetPath ?: return@withContext null
        try {
            appContext.assets.open(path).bufferedReader().use { it.readText() }
        } catch (_: IOException) {
            null
        }
    }

    suspend fun applyColorTheme(
        item: ColorThemeItem,
        sendReloadBroadcast: Boolean = true
    ): Result<Unit> = withContext(Dispatchers.IO + NonCancellable) {
        colorApplyMutex.withLock {
            runCatching {
                val outPalette = IntArray(259)
                val err = NativeStyling.applyColorTheme(termuxDir.absolutePath, item.id, outPalette)
                if (err != null) {
                    throw IOException(err)
                }
                if (sendReloadBroadcast) {
                    sendStyleReloadBroadcast(TermuxStylingManager.STYLE_TARGET_COLORS)
                }
            }
        }
    }

    suspend fun applyFont(
        item: FontItem,
        sendReloadBroadcast: Boolean = true
    ): Result<Unit> = withContext(Dispatchers.IO + NonCancellable) {
        fontApplyMutex.withLock {
            runCatching {
                val err = if (item.isDefault) {
                    NativeStyling.applyFontFiles(
                        termuxDir.absolutePath,
                        STYLING_DEFAULT_ID,
                        null, null, null, null, null
                    )
                } else {
                    val reg = readAssetBytes(item.regularAssetPath)
                        ?: throw IOException("Missing font asset: ${item.regularAssetPath}")
                    val bold = readAssetBytes(item.boldAssetPath)
                    val italic = readAssetBytes(item.italicAssetPath)
                    val boldItalic = readAssetBytes(item.boldItalicAssetPath)
                    val thin = readAssetBytes(item.thinAssetPath)
                    NativeStyling.applyFontFiles(
                        termuxDir.absolutePath,
                        item.id,
                        reg, bold, italic, boldItalic, thin
                    )
                }
                if (err != null) {
                    throw IOException(err)
                }
                if (sendReloadBroadcast) {
                    sendStyleReloadBroadcast(TermuxStylingManager.STYLE_TARGET_FONT)
                }
            }
        }
    }

    suspend fun importCustomColorScheme(
        uri: Uri,
        sendReloadBroadcast: Boolean = true
    ): Result<ColorPalettePreview> = withContext(Dispatchers.IO + NonCancellable) {
        colorApplyMutex.withLock {
            runCatching {
                val rawBytes = appContext.contentResolver.openInputStream(uri)?.use {
                    readBoundedBytes(it, MAX_COLOR_SCHEME_BYTES)
                } ?: throw IOException("Unable to open selected color file")
                val content = String(rawBytes, StandardCharsets.UTF_8)
                if (!hasRecognizedColorKey(content)) {
                    throw IOException("File does not contain valid terminal color keys")
                }
                ensureTermuxDir()
                writeAtomicBytes(File(termuxDir, COLORS_OUTPUT_FILE), rawBytes)
                TermuxStylingManager.notifyColorsChanged()
                if (sendReloadBroadcast) {
                    sendStyleReloadBroadcast(TermuxStylingManager.STYLE_TARGET_COLORS)
                }
                parseColorPalette(content)
            }
        }
    }

    suspend fun importCustomFont(
        uri: Uri,
        sendReloadBroadcast: Boolean = true
    ): Result<Typeface> = withContext(Dispatchers.IO + NonCancellable) {
        fontApplyMutex.withLock {
            runCatching {
                val fontBytes = appContext.contentResolver.openInputStream(uri)?.use {
                    readBoundedBytes(it, MAX_FONT_BYTES)
                } ?: throw IOException("Unable to open selected font file")
                if (!isValidFontHeader(fontBytes)) {
                    throw IOException("Unsupported or corrupted font file (expected .ttf/.otf/.ttc)")
                }
                ensureTermuxDir()
                val outFile = File(termuxDir, FONT_OUTPUT_FILE)
                writeAtomicBytes(outFile, fontBytes)
                for (variant in VARIANT_FONT_FILES) {
                    File(termuxDir, variant).delete()
                }
                val typeface = runCatching { Typeface.createFromFile(outFile) }.getOrNull()
                    ?: loadDefaultJetBrainsTypeface()
                TermuxStylingManager.notifyFontChanged()
                if (sendReloadBroadcast) {
                    sendStyleReloadBroadcast(TermuxStylingManager.STYLE_TARGET_FONT)
                }
                typeface
            }
        }
    }

    private fun ensureTermuxDir() {
        if (!termuxDir.exists() && !termuxDir.mkdirs()) {
            throw IOException("Cannot create styling directory: ${termuxDir.absolutePath}")
        }
    }

    private fun readBoundedBytes(input: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buf)
            if (read < 0) break
            total += read
            if (total > maxBytes) {
                throw IOException("File exceeds maximum allowed size (${maxBytes / 1024} KB)")
            }
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    private fun writeAtomicBytes(target: File, data: ByteArray) {
        val tmp = File(target.parentFile, ".${target.name}.tmp")
        try {
            FileOutputStream(tmp).use { it.write(data) }
            if (!tmp.renameTo(target)) {
                if (target.exists() && !target.delete()) {
                    throw IOException("Cannot replace ${target.name}")
                }
                if (!tmp.renameTo(target)) {
                    throw IOException("Cannot finalize ${target.name}")
                }
            }
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
    }

    private fun readAssetBytes(assetPath: String?): ByteArray? {
        if (assetPath.isNullOrEmpty()) return null
        return appContext.assets.open(assetPath).use { it.readBytes() }
    }

    private fun loadDefaultJetBrainsTypeface(): Typeface {
        return runCatching {
            Typeface.createFromAsset(appContext.assets, DEFAULT_TERMINAL_FONT_ASSET)
        }.getOrDefault(Typeface.MONOSPACE)
    }

    @Suppress("DEPRECATION")
    private fun sendStyleReloadBroadcast(target: String) {
        val intent = Intent(TERMUX_ACTIVITY.ACTION_RELOAD_STYLE).apply {
            setPackage(appContext.packageName)
            putExtra(TERMUX_ACTIVITY.EXTRA_RELOAD_STYLE, target)
            putExtra(TERMUX_ACTIVITY.EXTRA_RECREATE_ACTIVITY, false)
        }
        appContext.sendBroadcast(intent)
    }

    private fun buildDefaultJetBrainsFont(): FontItem = FontItem(
        id = STYLING_DEFAULT_ID,
        fileName = STYLING_DEFAULT_ID,
        displayName = appContext.getString(R.string.styling_default_font_label),
        isDefault = true,
        badge = appContext.getString(R.string.styling_default_font_badge),
        hasLicense = true,
        regularAssetPath = DEFAULT_TERMINAL_FONT_ASSET,
        licenseAssetPath = JETBRAINS_LICENSE_ASSET
    )

    companion object {
        const val ASSETS_DEFAULT_FONTS_DIR = "fonts"
        const val DEFAULT_TERMINAL_FONT_ASSET = "fonts/JetBrainsMonoNerdFont-Regular.ttf"
        const val JETBRAINS_LICENSE_ASSET = "$ASSETS_DEFAULT_FONTS_DIR/OFL.txt"

        const val COLORS_OUTPUT_FILE = "colors.properties"
        const val FONT_OUTPUT_FILE = "font.ttf"

        const val DEFAULT_COLOR_LABEL = "Default (Catppuccin Mocha)"
        const val DEFAULT_FONT_LABEL = "Default (JetBrains Mono Nerd)"
        private const val QUERY_INT_STRIDE = 22
        private const val MAX_FONT_BYTES = 20 * 1024 * 1024
        private const val MAX_COLOR_SCHEME_BYTES = 256 * 1024
        private val VARIANT_FONT_FILES = listOf(
            "font-bold.ttf",
            "font-italic.ttf",
            "font-bold-italic.ttf",
            "font-thin.ttf",
            "font-light.ttf"
        )
        private val COLOR_KEY_REGEX = Regex(
            "^\\s*(?:background|foreground|cursor|color(?:[0-9]|1[0-5]))\\s*[:=]",
            setOf(RegexOption.MULTILINE, RegexOption.IGNORE_CASE)
        )

        @JvmStatic
        fun isValidFontHeader(bytes: ByteArray): Boolean {
            if (bytes.size < 12) return false
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            val b2 = bytes[2].toInt() and 0xFF
            val b3 = bytes[3].toInt() and 0xFF
            // TTF sfnt 0x00010000
            if (b0 == 0x00 && b1 == 0x01 && b2 == 0x00 && b3 == 0x00) return true
            // OTF 'OTTO'
            if (b0 == 0x4F && b1 == 0x54 && b2 == 0x54 && b3 == 0x4F) return true
            // Apple TrueType 'true'
            if (b0 == 0x74 && b1 == 0x72 && b2 == 0x75 && b3 == 0x65) return true
            // TrueType collection 'ttcf'
            if (b0 == 0x74 && b1 == 0x74 && b2 == 0x63 && b3 == 0x66) return true
            return false
        }

        @JvmStatic
        fun hasRecognizedColorKey(content: String): Boolean = COLOR_KEY_REGEX.containsMatchIn(content)

        fun formatDisplayName(fileName: String): String =
            NativeStyling.formatDisplayName(fileName) ?: fileName

        fun parseColorPalette(content: String): ColorPalettePreview {
            val buf = IntArray(259)
            return if (NativeStyling.parseColorPalette(content, buf)) {
                ColorPalettePreview.fromArgb259(buf)
            } else {
                ColorPalettePreview.fromScheme(TerminalColorScheme())
            }
        }
    }
}
