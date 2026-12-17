package com.termux.app.ui.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class TerminalSnippetsAndPaletteTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun snippetsRepository_seedsDefaultsAndPersistsAddAndDelete() {
        val file = File(tempFolder.newFolder("snippets"), "terminal_snippets.json")

        val initial = TerminalSnippetsRepository.load(file)
        assertTrue(initial.size >= 4)

        val afterAdd = TerminalSnippetsRepository.add(
            file = file,
            title = "Git Status",
            command = "git status -sb",
            openInNewSession = true
        )
        assertEquals("Git Status", afterAdd.first().title)
        assertTrue(afterAdd.first().openInNewSession)

        val reloaded = TerminalSnippetsRepository.load(file)
        assertEquals(afterAdd, reloaded)

        val addedId = reloaded.first().id
        val afterDelete = TerminalSnippetsRepository.delete(file, addedId)
        assertEquals(initial.size, afterDelete.size)
        assertEquals(afterDelete, TerminalSnippetsRepository.load(file))
    }

    @Test
    fun fuzzyMatchScore_ranksPrefixOverSubstringOverSubsequence() {
        val emptyScore = fuzzyMatchScore("", "Anything")
        assertTrue(emptyScore > 0)

        val prefixScore = fuzzyMatchScore("split", "Split Top / Bottom")
        val substrScore = fuzzyMatchScore("split", "Exit Split Mode")
        val subseqScore = fuzzyMatchScore("stb", "Split Top / Bottom")
        val noMatch = fuzzyMatchScore("xyz", "Split Top / Bottom")

        assertTrue("prefix ($prefixScore) > substr ($substrScore)", prefixScore > substrScore)
        assertTrue("substr ($substrScore) > subseq ($subseqScore)", substrScore > subseqScore)
        assertTrue("subseq ($subseqScore) > 0", subseqScore > 0)
        assertEquals(-1, noMatch)
    }
}
