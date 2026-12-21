package com.termux.app.ui

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import androidx.appcompat.view.ContextThemeWrapper
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.core.graphics.ColorUtils
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.button.MaterialButton
import com.termux.app.ui.theme.TermuxTheme
import com.termux.app.ui.theme.isTermuxDarkThemeActive
import com.termux.app.ui.theme.shouldUseTermuxDarkTheme
import com.termux.shared.termux.extrakeys.ExtraKeysView
import com.termux.shared.theme.NightMode
import com.termux.shared.theme.ThemeUtils
import com.termux.shared.ui.SharedLightColorScheme
import com.termux.shared.ui.SharedTermuxTheme
import com.termux.shared.ui.shouldUseSharedDarkTheme
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ThemeAndNightModeTest {

    @get:Rule
    val composeRule = createComposeRule()

    @After
    fun tearDown() {
        NightMode.setAppNightMode(NightMode.SYSTEM.getName())
    }

    @Test
    fun resolveSystemDarkThemeFlags_allDark_returnsTrue() {
        assertTrue(
            ThemeUtils.resolveSystemDarkThemeFlags(
                Configuration.UI_MODE_NIGHT_YES,
                Configuration.UI_MODE_NIGHT_YES,
                Configuration.UI_MODE_NIGHT_YES,
                UiModeManager.MODE_NIGHT_YES
            )
        )
    }

    @Test
    fun resolveSystemDarkThemeFlags_allLight_returnsFalse() {
        assertFalse(
            ThemeUtils.resolveSystemDarkThemeFlags(
                Configuration.UI_MODE_NIGHT_NO,
                Configuration.UI_MODE_NIGHT_NO,
                Configuration.UI_MODE_NIGHT_NO,
                UiModeManager.MODE_NIGHT_NO
            )
        )
    }

    @Test
    fun resolveSystemDarkThemeFlags_staleLocalLightWhileSystemDark_returnsTrue() {
        assertTrue(
            ThemeUtils.resolveSystemDarkThemeFlags(
                Configuration.UI_MODE_NIGHT_NO,
                Configuration.UI_MODE_NIGHT_NO,
                Configuration.UI_MODE_NIGHT_YES,
                UiModeManager.MODE_NIGHT_YES
            )
        )
        assertTrue(
            ThemeUtils.resolveSystemDarkThemeFlags(
                Configuration.UI_MODE_NIGHT_NO,
                Configuration.UI_MODE_NIGHT_NO,
                Configuration.UI_MODE_NIGHT_NO,
                UiModeManager.MODE_NIGHT_YES
            )
        )
        assertTrue(
            ThemeUtils.resolveSystemDarkThemeFlags(
                Configuration.UI_MODE_NIGHT_UNDEFINED,
                Configuration.UI_MODE_NIGHT_YES,
                Configuration.UI_MODE_NIGHT_NO,
                UiModeManager.MODE_NIGHT_AUTO
            )
        )
    }

    @Test
    fun resolveSystemDarkThemeFlags_staleAppOrLocalDarkDuringAuto_returnsFalse() {
        assertFalse(
            ThemeUtils.resolveSystemDarkThemeFlags(
                Configuration.UI_MODE_NIGHT_NO,
                Configuration.UI_MODE_NIGHT_YES,
                Configuration.UI_MODE_NIGHT_NO,
                UiModeManager.MODE_NIGHT_AUTO
            )
        )
        assertFalse(
            ThemeUtils.resolveSystemDarkThemeFlags(
                Configuration.UI_MODE_NIGHT_YES,
                Configuration.UI_MODE_NIGHT_NO,
                Configuration.UI_MODE_NIGHT_UNDEFINED,
                UiModeManager.MODE_NIGHT_AUTO
            )
        )
        assertFalse(
            ThemeUtils.resolveSystemDarkThemeFlags(
                Configuration.UI_MODE_NIGHT_YES,
                Configuration.UI_MODE_NIGHT_NO,
                Configuration.UI_MODE_NIGHT_UNDEFINED,
                UiModeManager.MODE_NIGHT_CUSTOM
            )
        )
    }

    @Test
    fun resolveSystemDarkThemeFlags_staleLocalDarkWhileSystemExplicitlyLight_returnsFalse() {
        assertFalse(
            ThemeUtils.resolveSystemDarkThemeFlags(
                Configuration.UI_MODE_NIGHT_YES,
                Configuration.UI_MODE_NIGHT_NO,
                Configuration.UI_MODE_NIGHT_NO,
                UiModeManager.MODE_NIGHT_NO
            )
        )
        assertFalse(
            ThemeUtils.resolveSystemDarkThemeFlags(
                Configuration.UI_MODE_NIGHT_YES,
                Configuration.UI_MODE_NIGHT_YES,
                Configuration.UI_MODE_NIGHT_NO,
                UiModeManager.MODE_NIGHT_NO
            )
        )
    }

    @Test
    fun resolveSystemDarkThemeFlags_staleLocalDarkDuringScheduledDaytimeLight_returnsFalse() {
        assertFalse(
            ThemeUtils.resolveSystemDarkThemeFlags(
                Configuration.UI_MODE_NIGHT_YES,
                Configuration.UI_MODE_NIGHT_NO,
                Configuration.UI_MODE_NIGHT_NO,
                UiModeManager.MODE_NIGHT_AUTO
            )
        )
        assertFalse(
            ThemeUtils.resolveSystemDarkThemeFlags(
                Configuration.UI_MODE_NIGHT_YES,
                Configuration.UI_MODE_NIGHT_NO,
                Configuration.UI_MODE_NIGHT_NO,
                UiModeManager.MODE_NIGHT_CUSTOM
            )
        )
    }

    @Test
    @Config(sdk = [33], qualifiers = "notnight")
    fun extraKeysView_initDynamicThemeColors_forcedDarkOnLightContextUsesDarkSurface() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        NightMode.setAppNightMode(NightMode.FALSE.getName())
        val view = ExtraKeysView(context, null)
        val button = MaterialButton(
            ContextThemeWrapper(context, com.google.android.material.R.style.Theme_Material3_Light_NoActionBar)
        )
        view.addView(button)
        view.initDynamicThemeColors(context)
        val lightBtnTextColor = button.currentTextColor

        NightMode.setAppNightMode(NightMode.TRUE.getName())
        view.initDynamicThemeColors(context)
        val luminance = ColorUtils.calculateLuminance(view.containerBackgroundColor)
        assertTrue("Expected dark container on forced dark mode, luminance=$luminance", luminance < 0.2)
        val contrast = ColorUtils.calculateContrast(view.buttonTextColor, view.buttonBackgroundColor)
        assertTrue("Expected readable dark button contrast, contrast=$contrast", contrast >= 4.5)
        assertEquals(view.buttonTextColor, button.currentTextColor)
        assertEquals(view.buttonBackgroundColor, button.backgroundTintList?.defaultColor)
        assertNotEquals(lightBtnTextColor, button.currentTextColor)
    }

    @Test
    @Config(sdk = [33], qualifiers = "night")
    fun extraKeysView_initDynamicThemeColors_forcedLightOnDarkContextUsesLightSurface() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        NightMode.setAppNightMode(NightMode.TRUE.getName())
        val view = ExtraKeysView(context, null)
        val button = MaterialButton(
            ContextThemeWrapper(context, com.google.android.material.R.style.Theme_Material3_Dark_NoActionBar)
        )
        view.addView(button)
        view.initDynamicThemeColors(context)
        val darkBtnTextColor = button.currentTextColor

        NightMode.setAppNightMode(NightMode.FALSE.getName())
        view.initDynamicThemeColors(context)
        val luminance = ColorUtils.calculateLuminance(view.containerBackgroundColor)
        assertTrue("Expected light container on forced light mode, luminance=$luminance", luminance > 0.7)
        val contrast = ColorUtils.calculateContrast(view.buttonTextColor, view.buttonBackgroundColor)
        assertTrue("Expected readable light button contrast, contrast=$contrast", contrast >= 4.5)
        assertEquals(view.buttonTextColor, button.currentTextColor)
        assertEquals(view.buttonBackgroundColor, button.backgroundTintList?.defaultColor)
        assertNotEquals(darkBtnTextColor, button.currentTextColor)
    }

    @Test
    fun resolveSystemDarkThemeFlags_autoModeFollowsResolvedMask() {
        assertTrue(
            ThemeUtils.resolveSystemDarkThemeFlags(
                Configuration.UI_MODE_NIGHT_YES,
                Configuration.UI_MODE_NIGHT_YES,
                Configuration.UI_MODE_NIGHT_YES,
                UiModeManager.MODE_NIGHT_AUTO
            )
        )
        assertFalse(
            ThemeUtils.resolveSystemDarkThemeFlags(
                Configuration.UI_MODE_NIGHT_NO,
                Configuration.UI_MODE_NIGHT_NO,
                Configuration.UI_MODE_NIGHT_NO,
                UiModeManager.MODE_NIGHT_AUTO
            )
        )
    }

    @Test
    fun resolveSystemDarkThemeFlags_undefinedLocalRespectsKnownLightAndDefaultsDarkWhenAllUndefined() {
        assertFalse(
            ThemeUtils.resolveSystemDarkThemeFlags(
                Configuration.UI_MODE_NIGHT_UNDEFINED,
                Configuration.UI_MODE_NIGHT_UNDEFINED,
                Configuration.UI_MODE_NIGHT_NO,
                UiModeManager.MODE_NIGHT_AUTO
            )
        )
        assertTrue(
            ThemeUtils.resolveSystemDarkThemeFlags(
                Configuration.UI_MODE_NIGHT_UNDEFINED,
                Configuration.UI_MODE_NIGHT_UNDEFINED,
                Configuration.UI_MODE_NIGHT_UNDEFINED,
                UiModeManager.MODE_NIGHT_AUTO
            )
        )
    }

    @Test
    fun isTermuxDarkThemeActive_explicitModesOverrideSystemConfig() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val lightConfig = Configuration().apply {
            uiMode = Configuration.UI_MODE_NIGHT_NO
        }
        val darkConfig = Configuration().apply {
            uiMode = Configuration.UI_MODE_NIGHT_YES
        }

        NightMode.setAppNightMode(NightMode.TRUE.getName())
        assertTrue(isTermuxDarkThemeActive(lightConfig))
        assertTrue(isTermuxDarkThemeActive(lightConfig, context))

        NightMode.setAppNightMode(NightMode.FALSE.getName())
        assertFalse(isTermuxDarkThemeActive(darkConfig))
        assertFalse(isTermuxDarkThemeActive(darkConfig, context))

        NightMode.setAppNightMode(NightMode.SYSTEM.getName())
        assertTrue(isTermuxDarkThemeActive(darkConfig))
        assertFalse(isTermuxDarkThemeActive(lightConfig))
        assertEquals(
            ThemeUtils.resolveSystemDarkTheme(darkConfig, context),
            isTermuxDarkThemeActive(darkConfig, context)
        )
        assertEquals(
            ThemeUtils.resolveSystemDarkTheme(lightConfig, context),
            isTermuxDarkThemeActive(lightConfig, context)
        )
    }

    @Test
    @Config(sdk = [33], qualifiers = "night")
    fun shouldEnableDarkTheme_unknownOrNullFallsBackToSystem_night() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertTrue(ThemeUtils.isNightModeEnabled(context))
        assertTrue(ThemeUtils.shouldEnableDarkTheme(context, null))
        assertTrue(ThemeUtils.shouldEnableDarkTheme(context, ""))
        assertTrue(ThemeUtils.shouldEnableDarkTheme(context, "invalid"))
    }

    @Test
    @Config(sdk = [33], qualifiers = "notnight")
    fun shouldEnableDarkTheme_unknownOrNullFallsBackToSystem_notNight() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertFalse(ThemeUtils.isNightModeEnabled(context))
        assertFalse(ThemeUtils.shouldEnableDarkTheme(context, null))
        assertFalse(ThemeUtils.shouldEnableDarkTheme(context, ""))
        assertFalse(ThemeUtils.shouldEnableDarkTheme(context, "invalid"))
    }

    @Test
    fun nightMode_setAppNightMode_noSpuriousNotifyAndIsolatesListenerExceptions() {
        NightMode.setAppNightMode(NightMode.SYSTEM.getName())
        val initialSystemCalls = AtomicInteger(0)
        val initialListener = Runnable { initialSystemCalls.incrementAndGet() }
        NightMode.addAppNightModeListener(initialListener)
        try {
            NightMode.setAppNightMode(NightMode.SYSTEM.getName())
            assertEquals(0, initialSystemCalls.get())
        } finally {
            NightMode.removeAppNightModeListener(initialListener)
        }

        val healthyCalls = AtomicInteger(0)
        val throwingListener = Runnable { throw RuntimeException("boom") }
        val healthyListener = Runnable { healthyCalls.incrementAndGet() }
        NightMode.addAppNightModeListener(throwingListener)
        NightMode.addAppNightModeListener(healthyListener)
        try {
            NightMode.setAppNightMode(NightMode.TRUE.getName())
            assertEquals(1, healthyCalls.get())
            NightMode.setAppNightMode(NightMode.TRUE.getName())
            assertEquals(1, healthyCalls.get())
            NightMode.setAppNightMode(NightMode.FALSE.getName())
            assertEquals(2, healthyCalls.get())
        } finally {
            NightMode.removeAppNightModeListener(throwingListener)
            NightMode.removeAppNightModeListener(healthyListener)
        }
    }

    @Test
    @Config(sdk = [33], qualifiers = "night")
    fun shouldUseDarkTheme_followSystemInNightQualifier_returnsTrue() {
        var termuxDark: Boolean? = null
        var sharedDark: Boolean? = null
        NightMode.setAppNightMode(NightMode.SYSTEM.getName())
        composeRule.setContent {
            termuxDark = shouldUseTermuxDarkTheme()
            sharedDark = shouldUseSharedDarkTheme()
        }
        composeRule.waitForIdle()
        assertTrue(termuxDark == true)
        assertTrue(sharedDark == true)
    }

    @Test
    @Config(sdk = [33], qualifiers = "notnight")
    fun shouldUseDarkTheme_followSystemAndExplicitModesInNotNightQualifier() {
        var termuxSystem: Boolean? = null
        var sharedSystem: Boolean? = null
        var termuxForcedDark: Boolean? = null
        var sharedForcedDark: Boolean? = null
        NightMode.setAppNightMode(NightMode.SYSTEM.getName())
        composeRule.setContent {
            termuxSystem = shouldUseTermuxDarkTheme()
            sharedSystem = shouldUseSharedDarkTheme()
            termuxForcedDark = shouldUseTermuxDarkTheme(NightMode.TRUE.getName())
            sharedForcedDark = shouldUseSharedDarkTheme(NightMode.TRUE.getName())
        }
        composeRule.waitForIdle()
        assertFalse(termuxSystem == true)
        assertFalse(sharedSystem == true)
        assertTrue(termuxForcedDark == true)
        assertTrue(sharedForcedDark == true)
    }

    @Test
    @Config(sdk = [33], qualifiers = "notnight")
    fun shouldUseDarkTheme_recomposesWhenAppNightModeChangesExternally() {
        var termuxDark: Boolean? = null
        var sharedDark: Boolean? = null
        NightMode.setAppNightMode(NightMode.SYSTEM.getName())
        composeRule.setContent {
            termuxDark = shouldUseTermuxDarkTheme()
            sharedDark = shouldUseSharedDarkTheme()
        }
        composeRule.waitForIdle()
        assertFalse(termuxDark == true)
        assertFalse(sharedDark == true)

        composeRule.runOnIdle {
            NightMode.setAppNightMode(NightMode.TRUE.getName())
        }
        composeRule.waitForIdle()
        assertTrue(termuxDark == true)
        assertTrue(sharedDark == true)

        composeRule.runOnIdle {
            NightMode.setAppNightMode(NightMode.FALSE.getName())
        }
        composeRule.waitForIdle()
        assertFalse(termuxDark == true)
        assertFalse(sharedDark == true)
    }

    @Test
    fun lightColorSchemes_defineDistinctNeutralSurfaceContainers() {
        var termuxBg: Color? = null
        var termuxSurface: Color? = null
        var termuxLow: Color? = null
        var termuxContainer: Color? = null
        var termuxHigh: Color? = null
        var termuxHighest: Color? = null
        var sharedLow: Color? = null
        var sharedContainer: Color? = null
        var sharedHighest: Color? = null

        composeRule.setContent {
            TermuxTheme(darkTheme = false, dynamicColor = false) {
                termuxBg = MaterialTheme.colorScheme.background
                termuxSurface = MaterialTheme.colorScheme.surface
                termuxLow = MaterialTheme.colorScheme.surfaceContainerLow
                termuxContainer = MaterialTheme.colorScheme.surfaceContainer
                termuxHigh = MaterialTheme.colorScheme.surfaceContainerHigh
                termuxHighest = MaterialTheme.colorScheme.surfaceContainerHighest
            }
            SharedTermuxTheme(darkTheme = false, dynamicColor = false) {
                sharedLow = MaterialTheme.colorScheme.surfaceContainerLow
                sharedContainer = MaterialTheme.colorScheme.surfaceContainer
                sharedHighest = MaterialTheme.colorScheme.surfaceContainerHighest
            }
        }
        composeRule.waitForIdle()

        assertNotEquals(termuxBg, termuxContainer)
        assertNotEquals(termuxSurface, termuxContainer)
        assertNotEquals(termuxContainer, termuxHigh)
        assertNotEquals(termuxHigh, termuxHighest)
        // Must not fall back to default M3 lavender tints (#F7F2FA / #E6E0E9)
        assertNotEquals(Color(0xFFF7F2FA), termuxLow)
        assertNotEquals(Color(0xFFE6E0E9), termuxHighest)
        assertEquals(termuxLow, sharedLow)
        assertEquals(termuxContainer, sharedContainer)
        assertEquals(termuxHighest, sharedHighest)
    }

    @Test
    fun lightColorSchemes_tertiaryIsNotDefaultMauve() {
        val defaultM3Mauve = Color(0xFF7D5260)
        var termuxTertiary: Color? = null
        var sharedTertiary: Color? = null

        composeRule.setContent {
            TermuxTheme(darkTheme = false, dynamicColor = false) {
                termuxTertiary = MaterialTheme.colorScheme.tertiary
            }
            SharedTermuxTheme(darkTheme = false, dynamicColor = false) {
                sharedTertiary = MaterialTheme.colorScheme.tertiary
            }
        }
        composeRule.waitForIdle()

        assertNotEquals(defaultM3Mauve, SharedLightColorScheme.tertiary)
        assertNotEquals(defaultM3Mauve, termuxTertiary)
        assertNotEquals(defaultM3Mauve, sharedTertiary)
        assertEquals(termuxTertiary, sharedTertiary)
        assertEquals(SharedLightColorScheme.tertiary, sharedTertiary)
    }
}
