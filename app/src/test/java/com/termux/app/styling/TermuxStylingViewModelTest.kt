package com.termux.app.styling

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import com.termux.app.ui.styling.TermuxStylingViewModel
import com.termux.shared.termux.settings.preferences.TermuxAppSharedPreferences
import com.termux.shared.termux.settings.preferences.TermuxPreferenceConstants.TERMUX_APP
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
class TermuxStylingViewModelTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var app: Application
    private lateinit var termuxDir: File
    private lateinit var repository: TermuxStylingRepository

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        termuxDir = tempFolder.newFolder(".termux")
        repository = TermuxStylingRepository(app, termuxDir)
    }

    @Test
    fun repository_concurrentApplyColorAndFont_serializesCleanly() = runBlocking {
        val colors = repository.loadColorThemes()
        val fonts = repository.loadFonts()

        val dracula = colors.first { it.id == "dracula.properties" }
        val nord = colors.first { it.id == "nord.properties" }
        val defaultFont = fonts.first { it.isDefault }
        val jbLight = FontItem(
            id = "jb-nf-light-test",
            fileName = "JetBrainsMonoNerdFont-Regular.ttf",
            displayName = "JetBrains Mono Nerd Test",
            isDefault = false,
            badge = "Single",
            hasLicense = true,
            regularAssetPath = "fonts/JetBrainsMonoNerdFont-Regular.ttf"
        )

        val colorResults = listOf(
            async { repository.applyColorTheme(dracula, sendReloadBroadcast = false) },
            async { repository.applyColorTheme(nord, sendReloadBroadcast = false) }
        ).awaitAll()
        colorResults.forEach { assertTrue(it.isSuccess) }

        val fontResults = listOf(
            async { repository.applyFont(jbLight, sendReloadBroadcast = false) },
            async { repository.applyFont(defaultFont, sendReloadBroadcast = false) }
        ).awaitAll()
        fontResults.forEach { assertTrue(it.isSuccess) }

        val activeColor = repository.detectActiveColorId()
        assertTrue(activeColor == dracula.id || activeColor == nord.id)
        val activeFont = repository.detectActiveFontId()
        assertTrue(activeFont == jbLight.id || activeFont == defaultFont.id)
    }

    private fun awaitUntil(timeoutMs: Long = 5000L, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < deadline) {
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            if (!condition()) Thread.sleep(25)
        }
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
    }

    @Test
    fun viewModel_initialLoadAndSearchAndReset_stayConsistent() {
        val vm = TermuxStylingViewModel(app)
        awaitUntil { !vm.uiState.value.isLoading }

        val loaded = vm.uiState.value
        assertFalse(loaded.isLoading)
        assertTrue(loaded.totalColorCount > 0)
        assertTrue(loaded.allFonts.isNotEmpty())

        vm.updateSearch("dracula")
        awaitUntil { vm.uiState.value.filteredColors.any { it.id == "dracula.properties" } }
        assertTrue(vm.uiState.value.filteredColors.any { it.id == "dracula.properties" })

        vm.selectColorFilter(ColorFilter.LIGHT)
        awaitUntil {
            val colors = vm.uiState.value.filteredColors
            colors.isEmpty() || colors.all { !it.isDark }
        }
        assertTrue(vm.uiState.value.filteredColors.all { !it.isDark })

        vm.selectTab(StylingTab.FONTS)
        assertEquals(StylingTab.FONTS, vm.uiState.value.selectedTab)

        vm.resetAllToDefault()
        awaitUntil {
            val s = vm.uiState.value
            s.activeColorId == STYLING_DEFAULT_ID && s.activeFontId == STYLING_DEFAULT_ID && !s.isApplying
        }
        assertEquals(STYLING_DEFAULT_ID, vm.uiState.value.activeColorId)
        assertEquals(STYLING_DEFAULT_ID, vm.uiState.value.activeFontId)
        assertFalse(vm.uiState.value.isApplying)

        // Reset search/filter, select Dracula, filter to Light (so Default (Catppuccin Mocha) is not in filteredColors), then resetColorsToDefault
        vm.updateSearch("")
        vm.selectColorFilter(ColorFilter.ALL)
        awaitUntil { vm.uiState.value.filteredColors.any { it.id == "dracula.properties" } }
        val dracula = vm.uiState.value.filteredColors.first { it.id == "dracula.properties" }
        vm.selectColor(dracula)
        awaitUntil { !vm.uiState.value.isApplyingColor }
        vm.selectColorFilter(ColorFilter.LIGHT)
        awaitUntil { vm.uiState.value.filteredColors.all { !it.isDark } }

        vm.resetColorsToDefault()
        awaitUntil {
            vm.uiState.value.activeColorId == STYLING_DEFAULT_ID && !vm.uiState.value.isApplyingColor
        }
        assertEquals(STYLING_DEFAULT_ID, vm.uiState.value.activeColorId)
        assertFalse(vm.uiState.value.isApplyingColor)
    }

    private fun createTempPng(name: String, width: Int = 32, height: Int = 64): File {
        val file = tempFolder.newFile(name)
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.BLUE)
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        bmp.recycle()
        return file
    }

    @Test
    fun viewModel_importBackgroundImage_preservesUserOpacityAdjustedDuringImport() {
        val prefs = TermuxAppSharedPreferences.build(app, false)!!
        prefs.setTerminalBackgroundOpacityPercent(TERMUX_APP.MAX_TERMINAL_BACKGROUND_OPACITY)
        val bgDir = tempFolder.newFolder("bg-race-termux")
        val bgRepo = TermuxBackgroundRepository(app, bgDir, prefs)
        val vm = TermuxStylingViewModel(app, repository, bgRepo)
        awaitUntil { !vm.uiState.value.isLoading }
        assertEquals(TERMUX_APP.MAX_TERMINAL_BACKGROUND_OPACITY, vm.uiState.value.backgroundState.opacityPercent)

        // 1. First image import starts at 100%, user drags opacity to 42% while import is in flight:
        //    opacity MUST remain 42% (not overwritten by 100% or auto-default 85%).
        val portraitPng = createTempPng("portrait_race.png", 32, 64)
        vm.importBackgroundImage(Uri.fromFile(portraitPng), BackgroundOrientation.PORTRAIT)
        assertTrue(vm.uiState.value.isApplyingBackground)
        vm.updateBackgroundOpacity(42)
        awaitUntil { !vm.uiState.value.isApplyingBackground && vm.uiState.value.backgroundState.hasPortraitImage }
        assertEquals(42, vm.uiState.value.backgroundState.opacityPercent)
        assertEquals(42, prefs.getTerminalBackgroundOpacityPercent())

        // 2. Subsequent image import starts at 42%, user drags opacity to 35% while import is in flight:
        //    opacity MUST remain 35% (not reverted to pre-import snapshot 42%).
        val landscapePng = createTempPng("landscape_race.png", 64, 32)
        vm.importBackgroundImage(Uri.fromFile(landscapePng), BackgroundOrientation.LANDSCAPE)
        assertTrue(vm.uiState.value.isApplyingBackground)
        vm.updateBackgroundOpacity(35)
        awaitUntil { !vm.uiState.value.isApplyingBackground && vm.uiState.value.backgroundState.hasLandscapeImage }
        assertEquals(35, vm.uiState.value.backgroundState.opacityPercent)
        assertEquals(35, prefs.getTerminalBackgroundOpacityPercent())
    }

    @Test
    fun viewModel_importFirstBackgroundImage_autoDropsOpaqueDefaultWhenUnchanged() {
        val prefs = TermuxAppSharedPreferences.build(app, false)!!
        prefs.setTerminalBackgroundOpacityPercent(TERMUX_APP.MAX_TERMINAL_BACKGROUND_OPACITY)
        val bgDir = tempFolder.newFolder("bg-autodefault-termux")
        val bgRepo = TermuxBackgroundRepository(app, bgDir, prefs)
        val vm = TermuxStylingViewModel(app, repository, bgRepo)
        awaitUntil { !vm.uiState.value.isLoading }
        assertEquals(TERMUX_APP.MAX_TERMINAL_BACKGROUND_OPACITY, vm.uiState.value.backgroundState.opacityPercent)

        val portraitPng = createTempPng("portrait_default.png", 32, 64)
        vm.importBackgroundImage(Uri.fromFile(portraitPng), BackgroundOrientation.PORTRAIT)
        awaitUntil { !vm.uiState.value.isApplyingBackground && vm.uiState.value.backgroundState.hasPortraitImage }

        assertEquals(
            TERMUX_APP.DEFAULT_VALUE_TERMINAL_BACKGROUND_OPACITY_WITH_IMAGE,
            vm.uiState.value.backgroundState.opacityPercent
        )
        assertEquals(
            TERMUX_APP.DEFAULT_VALUE_TERMINAL_BACKGROUND_OPACITY_WITH_IMAGE,
            prefs.getTerminalBackgroundOpacityPercent()
        )
    }

    @Test
    fun viewModel_clearAndResetBackground_preserveConcurrentOpacityAdjustment() {
        val prefs = TermuxAppSharedPreferences.build(app, false)!!
        prefs.setTerminalBackgroundOpacityPercent(80)
        val bgDir = tempFolder.newFolder("bg-clear-reset-race")
        val bgRepo = TermuxBackgroundRepository(app, bgDir, prefs)
        val vm = TermuxStylingViewModel(app, repository, bgRepo)
        awaitUntil { !vm.uiState.value.isLoading }

        // Seed portrait image
        val portraitPng = createTempPng("portrait_clear_race.png", 32, 64)
        vm.importBackgroundImage(Uri.fromFile(portraitPng), BackgroundOrientation.PORTRAIT)
        awaitUntil { !vm.uiState.value.isApplyingBackground && vm.uiState.value.backgroundState.hasPortraitImage }
        assertEquals(80, vm.uiState.value.backgroundState.opacityPercent)

        // 1. User adjusts opacity while clearBackgroundImage is in flight -> must keep 33%
        vm.clearBackgroundImage(BackgroundOrientation.PORTRAIT)
        assertTrue(vm.uiState.value.isApplyingBackground)
        vm.updateBackgroundOpacity(33)
        awaitUntil { !vm.uiState.value.isApplyingBackground && !vm.uiState.value.backgroundState.hasPortraitImage }
        assertEquals(33, vm.uiState.value.backgroundState.opacityPercent)
        assertEquals(33, prefs.getTerminalBackgroundOpacityPercent())

        // 2. User updates opacity then immediately resets -> reset to 100% must NOT be clobbered by stale opacity consumer
        vm.updateBackgroundOpacity(25)
        vm.resetBackgroundToDefault()
        awaitUntil { !vm.uiState.value.isApplyingBackground && vm.uiState.value.backgroundState.opacityPercent == 100 }
        // Give any background IO broadcast consumer a moment to flush and verify prefs stay 100%
        Thread.sleep(100)
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        assertEquals(100, vm.uiState.value.backgroundState.opacityPercent)
        assertEquals(100, prefs.getTerminalBackgroundOpacityPercent())

        // 3. User adjusts opacity while resetBackgroundToDefault is in flight -> images cleared, user opacity 47% preserved
        val landscapePng = createTempPng("landscape_reset_race.png", 64, 32)
        vm.importBackgroundImage(Uri.fromFile(landscapePng), BackgroundOrientation.LANDSCAPE)
        awaitUntil { !vm.uiState.value.isApplyingBackground && vm.uiState.value.backgroundState.hasLandscapeImage }

        vm.resetBackgroundToDefault()
        assertTrue(vm.uiState.value.isApplyingBackground)
        vm.updateBackgroundOpacity(47)
        awaitUntil { !vm.uiState.value.isApplyingBackground && !vm.uiState.value.backgroundState.hasAnyImage }
        assertEquals(47, vm.uiState.value.backgroundState.opacityPercent)
        assertEquals(47, prefs.getTerminalBackgroundOpacityPercent())
    }
}
