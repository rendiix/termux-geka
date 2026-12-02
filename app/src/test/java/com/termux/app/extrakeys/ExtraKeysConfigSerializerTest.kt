package com.termux.app.extrakeys

import com.termux.shared.termux.extrakeys.ExtraKeyButton
import com.termux.shared.termux.extrakeys.ExtraKeysConstants
import com.termux.shared.termux.extrakeys.ExtraKeysInfo
import com.termux.shared.termux.settings.properties.TermuxPropertyConstants
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.Properties

@RunWith(RobolectricTestRunner::class)
class ExtraKeysConfigSerializerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun parseAndSerializeRoundtrip_preservesMacrosPopupsAndFunctionKeys() {
        val originalJson = """[["F1","F2","ESC",{"key":"CTRL","popup":{"macro":"CTRL b d","display":"detach"}},{"macro":"git SPACE status ENTER","display":"gst","popup":{"key":"~"}}]]"""
        val parsed = ExtraKeysConfigSerializer.parse(originalJson, "default")
        assertNull(parsed.warningMessage)
        assertEquals(1, parsed.rows.size)
        assertEquals(5, parsed.rows[0].size)

        val ctrlKey = parsed.rows[0][3]
        assertEquals("CTRL", ctrlKey.tap.value)
        assertFalse(ctrlKey.tap.isMacro)
        assertNotNull(ctrlKey.popup)
        assertEquals("CTRL b d", ctrlKey.popup?.value)
        assertTrue(ctrlKey.popup?.isMacro == true)
        assertEquals("detach", ctrlKey.popup?.display)

        val macroCell = parsed.rows[0][4]
        assertEquals("git SPACE status ENTER", macroCell.tap.value)
        assertTrue(macroCell.tap.isMacro)
        assertEquals("gst", macroCell.tap.display)
        assertEquals("~", macroCell.popup?.value)

        val reserialized = ExtraKeysConfigSerializer.toJson(parsed.rows)
        val info = ExtraKeysInfo(reserialized, "default", ExtraKeysConstants.CONTROL_CHARS_ALIASES)
        val matrix = info.matrix
        assertEquals(1, matrix.size)
        assertEquals(5, matrix[0].size)
        assertEquals("F1", matrix[0][0].key)
        assertEquals("CTRL b d", matrix[0][3].popup?.key)
        assertTrue(matrix[0][3].popup?.isMacro == true)
        assertEquals("detach", matrix[0][3].popup?.display)
    }

    @Test
    fun parseInvalidJson_fallsBackToDefaultWithWarning() {
        val parsed = ExtraKeysConfigSerializer.parse("[['broken'", "default")
        assertNotNull(parsed.warningMessage)
        assertTrue(parsed.rows.isNotEmpty())
    }

    @Test
    fun commandToMacroTokens_convertsSpacesTabsAndNewlines() {
        assertEquals("git SPACE status ENTER", commandToMacroTokens("git status"))
        assertEquals("ls SPACE -la ENTER pwd ENTER", commandToMacroTokens("ls -la\npwd"))
        assertEquals("echo SPACE hi", commandToMacroTokens("echo hi", appendEnter = false))
    }

    @Test
    fun upsertPropertiesContent_preservesCommentsAndReplacesMultilineExtraKeys() {
        val initial = """
            # User comment kept intact
            use-black-ui = true
            extra-keys = [['ESC', \
              'TAB']]
            bell-character = ignore
        """.trimIndent()

        val newJson = """[["F1",{"key":"-","popup":"|"}]]"""
        val updated = ExtraKeysConfigSerializer.upsertPropertiesContent(
            existingContent = initial,
            extraKeysJson = newJson,
            extraKeysStyle = "arrows-all"
        )

        assertTrue(updated.contains("# User comment kept intact"))
        assertTrue(updated.contains("use-black-ui = true"))
        assertTrue(updated.contains("bell-character = ignore"))
        assertFalse(updated.contains("'TAB']]"))

        val props = Properties()
        InputStreamReader(
            ByteArrayInputStream(updated.toByteArray(StandardCharsets.UTF_8)),
            StandardCharsets.UTF_8
        ).use { props.load(it) }

        assertEquals("true", props.getProperty("use-black-ui"))
        assertEquals("ignore", props.getProperty("bell-character"))
        assertEquals("arrows-all", props.getProperty(TermuxPropertyConstants.KEY_EXTRA_KEYS_STYLE))
        assertEquals(newJson, props.getProperty(TermuxPropertyConstants.KEY_EXTRA_KEYS))
    }

    @Test
    fun repositorySaveAndReload_roundtripsBackslashesAndUnicode() {
        val propsFile = tempFolder.newFile("termux.properties")
        propsFile.writeText("# Existing header\nfontsize = 14\n", StandardCharsets.UTF_8)

        val repo = ExtraKeysRepository(
            context = null,
            primaryPropertiesFile = propsFile,
            candidatePropertiesFiles = listOf(propsFile.absolutePath)
        )

        val rows = listOf(
            listOf(
                EditableExtraKey(
                    tap = EditableExtraKeySpec("F1"),
                    popup = EditableExtraKeySpec("CTRL l", isMacro = true, display = "^L")
                ),
                EditableExtraKey(
                    tap = EditableExtraKeySpec("\\"),
                    popup = EditableExtraKeySpec("|")
                )
            )
        )

        val saveResult = repo.saveConfig(rows, styleId = "arrows-only", notifyRuntime = false)
        assertTrue(saveResult.isSuccess)

        val reloaded = repo.loadConfig()
        assertEquals("arrows-only", reloaded.styleId)
        assertEquals(1, reloaded.rows.size)
        assertEquals("F1", reloaded.rows[0][0].tap.value)
        assertEquals("CTRL l", reloaded.rows[0][0].popup?.value)
        assertTrue(reloaded.rows[0][0].popup?.isMacro == true)
        assertEquals("\\", reloaded.rows[0][1].tap.value)
        assertEquals("|", reloaded.rows[0][1].popup?.value)
        assertTrue(propsFile.readText(StandardCharsets.UTF_8).contains("fontsize = 14"))
    }

    @Test
    fun macroTokenHelpers_chainRemovePopAndValidateModifiers() {
        val (first, firstMacro) = appendMacroToken("", false, "CTRL")
        assertEquals("CTRL", first)
        assertFalse(firstMacro)

        val (second, secondMacro) = appendMacroToken(first, firstMacro, "F5")
        assertEquals("CTRL F5", second)
        assertTrue(secondMacro)

        val (third, thirdMacro) = appendMacroToken(second, secondMacro, "ENTER")
        assertEquals("CTRL F5 ENTER", third)
        assertTrue(thirdMacro)

        assertEquals("CTRL ENTER", removeMacroTokenAt(third, 1))
        assertEquals("CTRL F5", popLastMacroToken(third))

        val (afterRemove, stillMacro) = removeMacroTokenWithMode("CTRL F5", 0)
        assertEquals("F5", afterRemove)
        assertFalse(stillMacro)

        val (afterPop, popStillMacro) = popLastMacroTokenWithMode("CTRL F5 ENTER")
        assertEquals("CTRL F5", afterPop)
        assertTrue(popStillMacro)

        val dangling = EditableExtraKeySpec("CTRL", isMacro = true)
        assertTrue(hasDanglingTrailingModifier(dangling))
        assertNotNull(dangling.validate())

        val danglingTwo = EditableExtraKeySpec("CTRL ALT", isMacro = true)
        assertTrue(hasDanglingTrailingModifier(danglingTwo))
        assertNotNull(danglingTwo.validate())

        val singleModifier = EditableExtraKeySpec("CTRL", isMacro = false)
        assertFalse(hasDanglingTrailingModifier(singleModifier))
        assertNull(singleModifier.validate())

        val validCombo = EditableExtraKeySpec("PASTE ENTER", isMacro = true)
        assertFalse(hasDanglingTrailingModifier(validCombo))
        assertNull(validCombo.validate())
    }

    @Test
    fun multiSpaceMacro_normalizesInButtonAndSerializer_andAllPresetsParseCleanly() {
        val jsonObj = JSONObject().put("macro", "  CTRL   b   d  ")
        val button = ExtraKeyButton(
            jsonObj,
            ExtraKeysInfo.getCharDisplayMapForStyle("default"),
            ExtraKeysConstants.CONTROL_CHARS_ALIASES
        )
        assertTrue(button.isMacro)
        assertEquals("CTRL b d", button.key)

        val serialized = ExtraKeysConfigSerializer.toJson(
            listOf(
                listOf(
                    EditableExtraKey(
                        tap = EditableExtraKeySpec("  PASTE   ENTER  ", isMacro = true, display = "⎘↵")
                    )
                )
            )
        )
        val parsed = ExtraKeysConfigSerializer.parse(serialized, "default")
        assertEquals("PASTE ENTER", parsed.rows[0][0].tap.value)

        // Verify every layout preset and macro preset parses cleanly through ExtraKeysInfo
        ExtraKeysLayoutPreset.entries.forEach { preset ->
            val info = ExtraKeysInfo(preset.json, "default", ExtraKeysConstants.CONTROL_CHARS_ALIASES)
            assertTrue("Preset ${preset.name} should have rows", info.matrix.isNotEmpty())
        }

        val presetCells = ExtraKeyCatalog.macroPresets.map { EditableExtraKey(tap = it.spec) }
        val presetsJson = ExtraKeysConfigSerializer.toJson(listOf(presetCells))
        val presetsInfo = ExtraKeysInfo(presetsJson, "default", ExtraKeysConstants.CONTROL_CHARS_ALIASES)
        assertEquals(presetCells.size, presetsInfo.matrix[0].size)
    }
}
