package com.termux.app.styling

import android.app.Application
import com.termux.app.ui.styling.TermuxStylingViewModel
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

        // Reset search/filter, select Dracula, filter to Light (so default OLED Black is not in filteredColors), then resetColorsToDefault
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
}
