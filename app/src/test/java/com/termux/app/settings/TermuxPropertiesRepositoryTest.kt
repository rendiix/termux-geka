package com.termux.app.settings

import com.termux.app.styling.TermuxStylingManager
import com.termux.shared.termux.settings.properties.TermuxPropertyConstants
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class TermuxPropertiesRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun load_returnsSafeDefaultsWhenFileMissingOrInvalid() {
        val propsFile = File(tempFolder.root, "termux.properties")
        val repo = TermuxPropertiesRepository(
            primaryPropertiesFile = propsFile,
            candidatePropertiesFiles = listOf(propsFile.absolutePath)
        )

        val defaults = repo.load()
        assertEquals(TermuxPropertyConstants.VALUE_TERMINAL_CURSOR_STYLE_BAR, defaults.cursorStyle)
        assertEquals(TermuxPropertyConstants.DEFAULT_IVALUE_TERMINAL_CURSOR_BLINK_RATE, defaults.cursorBlinkRate)
        assertEquals(TermuxPropertyConstants.DEFAULT_IVALUE_NIGHT_MODE, defaults.nightMode)
        assertFalse(defaults.fullscreen)
        assertEquals(TermuxPropertyConstants.VALUE_BELL_BEHAVIOUR_VIBRATE, defaults.bellBehaviour)
        assertEquals(TermuxPropertyConstants.DEFAULT_IVALUE_TERMINAL_TRANSCRIPT_ROWS, defaults.transcriptRows)

        propsFile.writeText(
            """
            terminal-cursor-style = invalid-shape
            terminal-cursor-blink-rate = 99999
            night-mode = neon
            bell-character = laser
            terminal-transcript-rows = -10
            """.trimIndent()
        )
        val normalized = repo.load()
        assertEquals(TermuxPropertyConstants.VALUE_TERMINAL_CURSOR_STYLE_BAR, normalized.cursorStyle)
        assertEquals(TermuxPropertyConstants.DEFAULT_IVALUE_TERMINAL_CURSOR_BLINK_RATE, normalized.cursorBlinkRate)
        assertEquals(TermuxPropertyConstants.DEFAULT_IVALUE_NIGHT_MODE, normalized.nightMode)
        assertEquals(TermuxPropertyConstants.VALUE_BELL_BEHAVIOUR_VIBRATE, normalized.bellBehaviour)
        assertEquals(TermuxPropertyConstants.DEFAULT_IVALUE_TERMINAL_TRANSCRIPT_ROWS, normalized.transcriptRows)
    }

    @Test
    fun updateProperties_preservesCommentsAndMultilineExtraKeys_andSupportsResetRemoval() {
        val propsFile = File(tempFolder.root, "termux.properties")
        propsFile.writeText(
            """
            # User comment must stay intact
            extra-keys = [['ESC','/'],\
              ['TAB','CTRL']]
            terminal-cursor-style = block
            fullscreen : true
            """.trimIndent() + "\n"
        )
        val repo = TermuxPropertiesRepository(
            primaryPropertiesFile = propsFile,
            candidatePropertiesFiles = listOf(propsFile.absolutePath)
        )

        val updateRes = repo.updateProperties(
            updates = mapOf(
                TermuxPropertyConstants.KEY_TERMINAL_CURSOR_STYLE to "underline",
                TermuxPropertyConstants.KEY_BACK_KEY_BEHAVIOUR to "escape"
            ),
            notifyRuntime = false
        )
        assertTrue(updateRes.isSuccess)

        val updatedText = propsFile.readText()
        assertTrue(updatedText.contains("# User comment must stay intact"))
        assertTrue(updatedText.contains("extra-keys = [['ESC','/'],\\\n  ['TAB','CTRL']]"))
        assertTrue(updatedText.contains("terminal-cursor-style = underline"))
        assertTrue(updatedText.contains("fullscreen : true"))
        assertTrue(updatedText.contains("back-key = escape"))

        val loaded = repo.load()
        assertEquals("underline", loaded.cursorStyle)
        assertEquals("escape", loaded.backKeyBehaviour)
        assertTrue(loaded.fullscreen)

        // Removing keys with null resets them back to defaults without harming extra-keys
        val resetRes = repo.updateProperties(
            updates = mapOf(
                TermuxPropertyConstants.KEY_TERMINAL_CURSOR_STYLE to null,
                TermuxPropertyConstants.KEY_USE_FULLSCREEN to null
            ),
            notifyRuntime = false
        )
        assertTrue(resetRes.isSuccess)
        val afterResetText = propsFile.readText()
        assertFalse(afterResetText.contains("terminal-cursor-style"))
        assertFalse(afterResetText.contains("fullscreen"))
        assertTrue(afterResetText.contains("extra-keys = [['ESC','/'],\\\n  ['TAB','CTRL']]"))

        val afterResetState = repo.load()
        assertEquals(TermuxPropertyConstants.VALUE_TERMINAL_CURSOR_STYLE_BAR, afterResetState.cursorStyle)
        assertFalse(afterResetState.fullscreen)
        assertEquals("escape", afterResetState.backKeyBehaviour)
    }

    @Test
    fun updatePropertiesAsync_andFlushPendingWrites_persistsSeriallyAndBumpsGeneration() {
        val propsFile = File(tempFolder.root, "termux.properties")
        val repo = TermuxPropertiesRepository(
            primaryPropertiesFile = propsFile,
            candidatePropertiesFiles = listOf(propsFile.absolutePath)
        )

        val genBefore = TermuxStylingManager.getPropertiesGeneration()
        repo.updatePropertiesAsync(mapOf(TermuxPropertyConstants.KEY_TERMINAL_CURSOR_STYLE to "block"))
        repo.updatePropertiesAsync(mapOf(TermuxPropertyConstants.KEY_BELL_BEHAVIOUR to "beep"))
        TermuxPropertiesRepository.flushPendingWrites(2000L)

        val genAfter = TermuxStylingManager.getPropertiesGeneration()
        assertTrue(genAfter >= genBefore + 2)

        val loaded = repo.load()
        assertEquals("block", loaded.cursorStyle)
        assertEquals("beep", loaded.bellBehaviour)
    }

    @Test
    fun updateProperties_refusesToOverwriteUnreadableExistingFile() {
        val propsFile = File(tempFolder.root, "termux.properties")
        val originalContent = "# keep me\nterminal-cursor-style = block\n"
        propsFile.writeText(originalContent)
        if (!propsFile.setReadable(false) || propsFile.canRead()) {
            propsFile.setReadable(true)
            return
        }
        try {
            val repo = TermuxPropertiesRepository(
                primaryPropertiesFile = propsFile,
                candidatePropertiesFiles = listOf(propsFile.absolutePath)
            )
            val result = repo.updateProperties(
                updates = mapOf(TermuxPropertyConstants.KEY_BELL_BEHAVIOUR to "beep"),
                notifyRuntime = false
            )
            assertTrue(result.isFailure)
        } finally {
            propsFile.setReadable(true)
        }
        assertEquals(originalContent, propsFile.readText())
    }

    @Test
    fun fromProperties_handlesTurkishLocaleCaseInsensitively() {
        val previous = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("tr-TR"))
            val props = java.util.Properties().apply {
                setProperty("bell-character", "IGNORE")
                setProperty("volume-keys", "VIRTUAL")
                setProperty("soft-keyboard-toggle-behaviour", "ENABLE/DISABLE")
                setProperty("terminal-cursor-style", "UNDERLINE")
            }
            val parsed = TermuxPropertiesRepository.fromProperties(props)
            assertEquals("ignore", parsed.bellBehaviour)
            assertEquals("virtual", parsed.volumeKeysBehaviour)
            assertEquals("enable/disable", parsed.softKeyboardToggleBehaviour)
            assertEquals("underline", parsed.cursorStyle)
        } finally {
            java.util.Locale.setDefault(previous)
        }
    }
}
