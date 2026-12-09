package com.termux.app.styling

import android.net.Uri
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import java.nio.charset.StandardCharsets

@RunWith(RobolectricTestRunner::class)
class TermuxStylingImportTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun fontAndColorValidation_recognizesValidHeadersAndKeysOnly() {
        assertTrue(TermuxStylingRepository.isValidFontHeader(byteArrayOf(0x00, 0x01, 0x00, 0x00, 0, 1, 2, 3, 4, 5, 6, 7)))
        assertTrue(TermuxStylingRepository.isValidFontHeader("OTTO\u0000\u0001\u0002\u0003\u0004\u0005\u0006\u0007".toByteArray()))
        assertTrue(TermuxStylingRepository.isValidFontHeader("true\u0000\u0001\u0002\u0003\u0004\u0005\u0006\u0007".toByteArray()))
        assertTrue(TermuxStylingRepository.isValidFontHeader("ttcf\u0000\u0001\u0002\u0003\u0004\u0005\u0006\u0007".toByteArray()))
        assertFalse(TermuxStylingRepository.isValidFontHeader(byteArrayOf(0x00, 0x01)))
        assertFalse(TermuxStylingRepository.isValidFontHeader("not-a-font-file!".toByteArray()))

        assertTrue(TermuxStylingRepository.hasRecognizedColorKey("background=#112233\nforeground=#ffffff"))
        assertTrue(TermuxStylingRepository.hasRecognizedColorKey("  color15: #abcdef"))
        assertFalse(TermuxStylingRepository.hasRecognizedColorKey("# comment only\nfoo=bar\n"))
    }

    @Test
    fun repositoryImport_writesFilesAtomicallyAndCleansStaleVariants() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val termuxDir = tempFolder.newFolder("termux-home")
        val staleBold = File(termuxDir, "font-bold.ttf").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val repo = TermuxStylingRepository(context, termuxDir)

        // Import valid color properties
        val srcColor = tempFolder.newFile("mytheme.properties").apply {
            writeText("background=#101010\nforeground=#EAEAEA\ncolor1=#FF5555\n", StandardCharsets.UTF_8)
        }
        val colorRes = repo.importCustomColorScheme(Uri.fromFile(srcColor), sendReloadBroadcast = false)
        assertTrue(colorRes.isSuccess)
        assertEquals(0xFF101010.toInt(), colorRes.getOrThrow().background)
        assertTrue(File(termuxDir, TermuxStylingRepository.COLORS_OUTPUT_FILE).exists())

        // Reject invalid color file
        val badColor = tempFolder.newFile("invalid.txt").apply {
            writeText("hello=world\n", StandardCharsets.UTF_8)
        }
        assertTrue(repo.importCustomColorScheme(Uri.fromFile(badColor), sendReloadBroadcast = false).isFailure)

        // Import valid font & verify stale variant cleanup
        val validFontBytes = byteArrayOf(0x00, 0x01, 0x00, 0x00, 0x00, 0x08, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00)
        val srcFont = tempFolder.newFile("custom.ttf").apply { writeBytes(validFontBytes) }
        val fontRes = repo.importCustomFont(Uri.fromFile(srcFont), sendReloadBroadcast = false)
        assertTrue(fontRes.isSuccess)
        assertArrayEquals(validFontBytes, File(termuxDir, TermuxStylingRepository.FONT_OUTPUT_FILE).readBytes())
        assertFalse("Stale font-bold.ttf should be removed", staleBold.exists())

        // Reject invalid font bytes
        val badFont = tempFolder.newFile("bad.ttf").apply { writeText("definitely not a ttf") }
        assertTrue(repo.importCustomFont(Uri.fromFile(badFont), sendReloadBroadcast = false).isFailure)
    }
}
