package com.termux.app.ui

import android.content.Context
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import com.termux.app.settings.TermuxPropertiesRepository
import com.termux.app.ui.settings.SettingsViewModel
import com.termux.shared.theme.NightMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SettingsViewModelNightModeSyncTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var propsFile: File
    private lateinit var repo: TermuxPropertiesRepository
    private val viewModelStore = ViewModelStore()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        propsFile = File(tempFolder.root, "termux.properties")
        repo = TermuxPropertiesRepository(
            context = context,
            primaryPropertiesFile = propsFile,
            candidatePropertiesFiles = listOf(propsFile.absolutePath)
        )
        NightMode.setAppNightMode(NightMode.SYSTEM.getName())
    }

    @After
    fun tearDown() {
        TermuxPropertiesRepository.flushPendingWrites()
        viewModelStore.clear()
        NightMode.setAppNightMode(NightMode.SYSTEM.getName())
    }

    private fun createViewModel(): SettingsViewModel {
        val vm = SettingsViewModel(
            appContext = context,
            sharedPrefs = null,
            propertiesRepo = repo
        )
        viewModelStore.put("settings_${System.nanoTime()}", vm)
        return vm
    }

    private fun waitForCondition(timeoutMs: Long = 3_000L, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            ShadowLooper.idleMainLooper()
            if (condition()) return
            Thread.sleep(10L)
        }
        ShadowLooper.idleMainLooper()
        if (!condition()) {
            throw AssertionError("Condition was not satisfied within ${timeoutMs}ms")
        }
    }

    @Test
    fun init_loadsNightModeFromDiskAndSyncsAppNightMode() {
        propsFile.writeText("night-mode = true\n")
        NightMode.setAppNightMode(NightMode.FALSE.getName())

        val vm = createViewModel()
        waitForCondition {
            vm.uiState.value.corePrefs.properties.nightMode == "true" &&
                NightMode.getAppNightMode() == NightMode.TRUE
        }

        assertEquals("true", vm.uiState.value.corePrefs.properties.nightMode)
        assertEquals(NightMode.TRUE, NightMode.getAppNightMode())
    }

    @Test
    fun reload_loadsUpdatedNightModeAndSyncsAppNightMode() {
        propsFile.writeText("night-mode = false\n")
        val vm = createViewModel()
        waitForCondition {
            vm.uiState.value.corePrefs.properties.nightMode == "false" &&
                NightMode.getAppNightMode() == NightMode.FALSE
        }

        propsFile.writeText("night-mode = true\n")
        vm.reload()

        assertEquals("true", vm.uiState.value.corePrefs.properties.nightMode)
        assertEquals(NightMode.TRUE, NightMode.getAppNightMode())
    }

    @Test
    fun reloadAsync_loadsUpdatedNightModeAndSyncsAppNightMode() {
        propsFile.writeText("night-mode = true\n")
        val vm = createViewModel()
        waitForCondition {
            vm.uiState.value.corePrefs.properties.nightMode == "true" &&
                NightMode.getAppNightMode() == NightMode.TRUE
        }

        propsFile.writeText("night-mode = false\n")
        vm.reloadAsync()
        waitForCondition {
            vm.uiState.value.corePrefs.properties.nightMode == "false" &&
                NightMode.getAppNightMode() == NightMode.FALSE
        }

        assertEquals("false", vm.uiState.value.corePrefs.properties.nightMode)
        assertEquals(NightMode.FALSE, NightMode.getAppNightMode())
    }

    @Test
    fun selectNightMode_thenReloadAsync_preservesSelectedNightMode() {
        propsFile.writeText("night-mode = false\n")
        val vm = createViewModel()
        waitForCondition {
            vm.uiState.value.corePrefs.properties.nightMode == "false" &&
                NightMode.getAppNightMode() == NightMode.FALSE
        }

        // Write an unrelated property to disk so we can prove reloadAsync() actually completed.
        propsFile.writeText("night-mode = false\nterminal-cursor-style = underline\n")
        vm.selectNightMode("true")
        vm.reloadAsync()
        TermuxPropertiesRepository.flushPendingWrites()
        waitForCondition {
            vm.uiState.value.corePrefs.properties.cursorStyle == "underline"
        }

        assertEquals("underline", vm.uiState.value.corePrefs.properties.cursorStyle)
        assertEquals("true", vm.uiState.value.corePrefs.properties.nightMode)
        assertEquals(NightMode.TRUE, NightMode.getAppNightMode())
    }
}
