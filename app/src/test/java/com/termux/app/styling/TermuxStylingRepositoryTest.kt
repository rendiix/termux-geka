package com.termux.app.styling

import android.content.Context
import com.termux.terminal.NativeStyling
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File

@RunWith(RobolectricTestRunner::class)
class TermuxStylingRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var termuxDir: File
    private lateinit var repository: TermuxStylingRepository

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        termuxDir = tempFolder.newFolder(".termux")
        repository = TermuxStylingRepository(context, termuxDir)
    }

    @Test
    fun formatDisplayName_formatsHyphensExtensionsAndDefault() {
        assertEquals("Default", TermuxStylingRepository.formatDisplayName("Default"))
        assertEquals("Base16 3024 Dark", TermuxStylingRepository.formatDisplayName("base16-3024-dark.properties"))
        assertEquals("JetBrains Mono", TermuxStylingRepository.formatDisplayName("JetBrains-Mono.ttf"))
        assertEquals("Catppuccin Mocha", TermuxStylingRepository.formatDisplayName("catppuccin_mocha.properties"))
    }

    @Test
    fun parseColorPalette_handlesEqualsColonLightAndMissingBgFg() {
        val darkArgonaut = """
            background=#0e1019
            foreground=#fffaf4
            cursor=#fffaf4
            color1=#ff000f
            color2=#8ce10b
        """.trimIndent()
        val darkPalette = TermuxStylingRepository.parseColorPalette(darkArgonaut)
        assertTrue(darkPalette.isDark)
        assertEquals(0xff0e1019.toInt(), darkPalette.background)
        assertEquals(0xfffffaf4.toInt(), darkPalette.foreground)
        assertEquals(0xffff000f.toInt(), darkPalette.color1)

        val lightTheme = """
            background=#fafafa
            foreground=#1a1c1e
        """.trimIndent()
        val lightPalette = TermuxStylingRepository.parseColorPalette(lightTheme)
        assertFalse(lightPalette.isDark)
        assertEquals(0xff000000.toInt(), lightPalette.cursor)

        val colonOnlyColors = """
            color0: #171421
            color1: #c01c28
        """.trimIndent()
        val colonPalette = TermuxStylingRepository.parseColorPalette(colonOnlyColors)
        assertEquals(0xffc01c28.toInt(), colonPalette.color1)
        assertEquals(0xff000000.toInt(), colonPalette.background)
    }

    @Test
    fun queryColorThemesAndLoadFonts_loadsRustThemesAndCompleteJetBrainsFamily() = runBlocking {
        val colors = repository.loadColorThemes()
        assertEquals(115, colors.size)
        assertTrue(colors.first().isDefault)
        assertEquals(STYLING_DEFAULT_ID, colors.first().id)
        assertTrue(colors.any { it.id == "rose-pine.properties" })
        assertTrue(colors.any { it.id == "dracula.properties" })
        assertTrue(colors.any { it.id == "gnometerm-new.properties" })

        val roseDark = repository.queryColorThemes("rose pine", ColorFilter.DARK)
        assertEquals(2, roseDark.size)
        val roseLight = repository.queryColorThemes("rose pine", ColorFilter.LIGHT)
        assertEquals(1, roseLight.size)
        assertEquals("rose-pine-dawn.properties", roseLight.first().id)

        val fonts = repository.loadFonts()
        // Only the bundled JetBrains Mono Nerd Font (5-style default) remains
        assertEquals(1, fonts.size)
        val defaultFont = fonts.first()
        assertTrue(defaultFont.isDefault)
        assertEquals(STYLING_DEFAULT_ID, defaultFont.id)
        assertEquals(TermuxStylingRepository.DEFAULT_TERMINAL_FONT_ASSET, defaultFont.regularAssetPath)
        assertTrue(defaultFont.hasLicense)

        val licenseText = repository.loadFontLicenseText(defaultFont)
        assertNotNull(licenseText)
        assertTrue(licenseText!!.contains("SIL OPEN FONT LICENSE"))

        // Only JetBrainsMonoNerdFont-Regular.ttf and OFL.txt should remain bundled in assets/fonts
        val fontAssets = context.assets.list("fonts")?.toSet().orEmpty()
        assertEquals(setOf("JetBrainsMonoNerdFont-Regular.ttf", "OFL.txt"), fontAssets)
        context.assets.open("fonts/JetBrainsMonoNerdFont-Regular.ttf").use { stream ->
            assertTrue("Expected non-empty asset: fonts/JetBrainsMonoNerdFont-Regular.ttf", stream.read() != -1)
        }
    }

    @Test
    fun applyColorAndFontFamily_writesAtomicallyCleansSiblingsAndInspectsNativeState() = runBlocking {
        assertEquals(STYLING_DEFAULT_ID, repository.detectActiveColorId())
        assertEquals(STYLING_DEFAULT_ID, repository.detectActiveFontId())

        val colors = repository.loadColorThemes()
        val dracula = colors.first { it.id == "dracula.properties" }
        val colorGenBefore = TermuxStylingManager.getColorGeneration()
        assertTrue(repository.applyColorTheme(dracula, sendReloadBroadcast = false).isSuccess)
        assertEquals(colorGenBefore + 1, TermuxStylingManager.getColorGeneration())
        assertEquals(dracula.id, repository.detectActiveColorId())
        assertNotNull(repository.loadColorLicenseText("catppuccin-mocha.properties"))

        val defaultColor = colors.first { it.isDefault }
        assertTrue(repository.applyColorTheme(defaultColor, sendReloadBroadcast = false).isSuccess)
        assertEquals(STYLING_DEFAULT_ID, repository.detectActiveColorId())

        val colorFile = File(termuxDir, TermuxStylingRepository.COLORS_OUTPUT_FILE)
        colorFile.writeText("background=#111111\nforeground=#eeeeee\n")
        assertEquals(STYLING_CUSTOM_ID, repository.detectActiveColorId())
        assertEquals(0xff111111.toInt(), repository.loadCurrentDiskColorPalette()!!.background)

        // Apply 5-style JetBrains Mono preset -> writes all 5 font slots atomically
        val fonts = repository.loadFonts()
        val regularAsset = "fonts/JetBrainsMonoNerdFont-Regular.ttf"
        val jbFiveStyle = FontItem(
            id = "jb-nf-test-family",
            fileName = "JetBrainsMonoNerdFont-Regular.ttf",
            displayName = "JetBrains Mono Nerd Test",
            isDefault = false,
            badge = "5 Style",
            hasLicense = true,
            regularAssetPath = regularAsset,
            boldAssetPath = regularAsset,
            italicAssetPath = regularAsset,
            boldItalicAssetPath = regularAsset,
            thinAssetPath = regularAsset
        )
        val fontGenBefore = TermuxStylingManager.getFontGeneration()
        assertTrue(repository.applyFont(jbFiveStyle, sendReloadBroadcast = false).isSuccess)
        assertEquals(fontGenBefore + 1, TermuxStylingManager.getFontGeneration())
        assertEquals(jbFiveStyle.id, repository.detectActiveFontId())

        val meta = LongArray(3)
        val paths = NativeStyling.inspectFontState(termuxDir.absolutePath, meta)
        assertEquals(1L, meta[1]) // hasCustomFont
        assertEquals(0L, meta[2]) // static font, not variable
        assertNotNull(paths[0])
        assertNotNull(paths[1])
        assertNotNull(paths[2])
        assertNotNull(paths[3])
        assertNotNull(paths[4])

        // Switch to single-file font -> removes stale bold/italic/boldItalic/light siblings
        val jbSingle = FontItem(
            id = "jb-nf-light-single",
            fileName = "JetBrainsMonoNerdFont-Regular.ttf",
            displayName = "JetBrains Single",
            isDefault = false,
            badge = "Single",
            hasLicense = true,
            regularAssetPath = regularAsset
        )
        assertTrue(repository.applyFont(jbSingle, sendReloadBroadcast = false).isSuccess)
        assertEquals(jbSingle.id, repository.detectActiveFontId())
        val singlePaths = NativeStyling.inspectFontState(termuxDir.absolutePath, meta)
        assertEquals(1L, meta[1])
        assertNotNull(singlePaths[0])
        assertNull(singlePaths[1])
        assertNull(singlePaths[2])
        assertNull(singlePaths[3])
        assertNull(singlePaths[4])

        // Reset to Default -> 0-byte font.ttf and hasCustomFont == 0
        val defaultFont = fonts.first { it.isDefault }
        assertTrue(repository.applyFont(defaultFont, sendReloadBroadcast = false).isSuccess)
        val fontFile = File(termuxDir, TermuxStylingRepository.FONT_OUTPUT_FILE)
        assertEquals(0L, fontFile.length())
        assertEquals(STYLING_DEFAULT_ID, repository.detectActiveFontId())
        NativeStyling.inspectFontState(termuxDir.absolutePath, meta)
        assertEquals(0L, meta[1])

        // Preview typeface resolves for default and custom font.ttf without throwing
        assertNotNull(repository.loadPreviewTypeface(defaultFont, STYLING_DEFAULT_ID))
        fontFile.writeBytes(context.assets.open("fonts/JetBrainsMonoNerdFont-Regular.ttf").use { it.readBytes() })
        assertEquals(STYLING_CUSTOM_ID, repository.detectActiveFontId())
        assertNotNull(repository.loadPreviewTypeface(null, STYLING_CUSTOM_ID))
    }
}
