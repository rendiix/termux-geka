package com.termux.app.settings

import android.content.Context
import com.termux.shared.termux.settings.preferences.TermuxPreferenceConstants.TERMUX_APP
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
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
class TermuxConfigBackupManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun exportAndImportBackup_roundTripsConfigFilesAndPreferences() {
        val context = RuntimeEnvironment.getApplication()
        val srcDir = tempFolder.newFolder("src-termux")
        File(srcDir, "termux.properties").writeText("bell-character=ignore\n", StandardCharsets.UTF_8)
        File(srcDir, "colors.properties").writeText("background=#000000\nforeground=#FFFFFF\n", StandardCharsets.UTF_8)
        val fakeFont = byteArrayOf(0x00, 0x01, 0x00, 0x00, 1, 2, 3, 4, 5, 6, 7, 8)
        File(srcDir, "font.ttf").writeBytes(fakeFont)

        val srcPrefs = context.getSharedPreferences("backup_test_src", Context.MODE_PRIVATE)
        srcPrefs.edit()
            .putBoolean(TERMUX_APP.KEY_TERMINAL_BOLD_AS_BRIGHT, false)
            .putInt(TERMUX_APP.KEY_TERMINAL_LINE_SPACING, 120)
            .putString(TERMUX_APP.KEY_SPLIT_PANE_TOOLBAR_STYLE, "compact")
            .putString(TERMUX_APP.KEY_CURRENT_SESSION, "volatile-handle-should-exclude")
            .commit()

        val zipOut = ByteArrayOutputStream()
        val exported = TermuxConfigBackupManager.exportBackup(
            context = context,
            outputStream = zipOut,
            termuxDir = srcDir,
            overridePrefs = srcPrefs
        )
        assertEquals(3, exported.filesCount)
        assertEquals(3, exported.prefsCount)

        val dstDir = tempFolder.newFolder("dst-termux")
        val dstPrefs = context.getSharedPreferences("backup_test_dst", Context.MODE_PRIVATE)
        dstPrefs.edit().clear().commit()

        val imported = TermuxConfigBackupManager.importBackup(
            context = context,
            inputStream = ByteArrayInputStream(zipOut.toByteArray()),
            termuxDir = dstDir,
            overridePrefs = dstPrefs,
            sendReloadBroadcasts = false
        )
        assertEquals(3, imported.filesCount)
        assertEquals(3, imported.prefsCount)

        assertEquals("bell-character=ignore\n", File(dstDir, "termux.properties").readText(StandardCharsets.UTF_8))
        assertEquals("background=#000000\nforeground=#FFFFFF\n", File(dstDir, "colors.properties").readText(StandardCharsets.UTF_8))
        assertArrayEquals(fakeFont, File(dstDir, "font.ttf").readBytes())
        assertFalse(dstPrefs.getBoolean(TERMUX_APP.KEY_TERMINAL_BOLD_AS_BRIGHT, true))
        assertEquals(120, dstPrefs.getInt(TERMUX_APP.KEY_TERMINAL_LINE_SPACING, 100))
        assertEquals("compact", dstPrefs.getString(TERMUX_APP.KEY_SPLIT_PANE_TOOLBAR_STYLE, ""))
        assertFalse(dstPrefs.contains(TERMUX_APP.KEY_CURRENT_SESSION))
    }

    @Test
    fun importBackup_ignoresZipSlipAndRejectsUnrecognizedArchives() {
        val context = RuntimeEnvironment.getApplication()
        val dstDir = tempFolder.newFolder("safe-dst")
        val dstPrefs = context.getSharedPreferences("backup_test_safe", Context.MODE_PRIVATE)

        // Archive with malicious traversal + one valid file
        val maliciousZip = ByteArrayOutputStream()
        ZipOutputStream(maliciousZip).use { z ->
            z.putNextEntry(ZipEntry("../evil.txt"))
            z.write("pwn".toByteArray())
            z.closeEntry()
            z.putNextEntry(ZipEntry("termux/../../escape.sh"))
            z.write("rm -rf".toByteArray())
            z.closeEntry()
            z.putNextEntry(ZipEntry("termux/termux.properties"))
            z.write("use-fullscreen=true\n".toByteArray())
            z.closeEntry()
        }
        val res = TermuxConfigBackupManager.importBackup(
            context = context,
            inputStream = ByteArrayInputStream(maliciousZip.toByteArray()),
            termuxDir = dstDir,
            overridePrefs = dstPrefs,
            sendReloadBroadcasts = false
        )
        assertEquals(1, res.filesCount)
        assertFalse(File(dstDir.parentFile, "evil.txt").exists())
        assertTrue(File(dstDir, "termux.properties").exists())

        // Completely unrecognized ZIP throws IOException
        val garbageZip = ByteArrayOutputStream()
        ZipOutputStream(garbageZip).use { z ->
            z.putNextEntry(ZipEntry("random/hello.txt"))
            z.write("hi".toByteArray())
            z.closeEntry()
        }
        var threw = false
        try {
            TermuxConfigBackupManager.importBackup(
                context = context,
                inputStream = ByteArrayInputStream(garbageZip.toByteArray()),
                termuxDir = dstDir,
                overridePrefs = dstPrefs,
                sendReloadBroadcasts = false
            )
        } catch (_: IOException) {
            threw = true
        }
        assertTrue(threw)
    }

    @Test
    fun exportAndImportBackup_roundTripsZshDotfilesAndSnippetsWhenPresent() {
        val context = RuntimeEnvironment.getApplication()
        val srcHome = tempFolder.newFolder("src-home")
        val srcTermux = File(srcHome, ".termux").apply { mkdirs() }
        File(srcTermux, "termux.properties").writeText("bell-character=beep\n", StandardCharsets.UTF_8)
        File(srcHome, ".zshrc").writeText("# custom zshrc\n", StandardCharsets.UTF_8)
        File(srcHome, ".p10k.zsh").writeText("# custom p10k\n", StandardCharsets.UTF_8)
        val snippetsFile = File(context.filesDir, "terminal_snippets.json")
        snippetsFile.writeText("[{\"id\":\"1\",\"title\":\"Hi\",\"command\":\"echo hi\"}]", StandardCharsets.UTF_8)
        try {
            val zipOut = ByteArrayOutputStream()
            val exported = TermuxConfigBackupManager.exportBackup(
                context = context,
                outputStream = zipOut,
                termuxDir = srcTermux
            )
            assertEquals(4, exported.filesCount)

            snippetsFile.delete()
            val dstHome = tempFolder.newFolder("dst-home")
            val dstTermux = File(dstHome, ".termux")
            val imported = TermuxConfigBackupManager.importBackup(
                context = context,
                inputStream = ByteArrayInputStream(zipOut.toByteArray()),
                termuxDir = dstTermux,
                sendReloadBroadcasts = false
            )
            assertEquals(4, imported.filesCount)
            assertEquals("# custom zshrc\n", File(dstHome, ".zshrc").readText(StandardCharsets.UTF_8))
            assertEquals("# custom p10k\n", File(dstHome, ".p10k.zsh").readText(StandardCharsets.UTF_8))
            assertTrue(snippetsFile.isFile)
        } finally {
            snippetsFile.delete()
        }
    }

    @Test
    fun importBackup_atomicallyReplacesExistingFilesWithoutLeavingTempArtifacts() {
        val context = RuntimeEnvironment.getApplication()
        val srcDir = tempFolder.newFolder("atomic-src")
        val newColors = "background=#112233\nforeground=#DDEEFF\n"
        val newPortrait = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3, 4)
        val newLandscape = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 9, 8, 7, 6)
        File(srcDir, "colors.properties").writeText(newColors, StandardCharsets.UTF_8)
        File(srcDir, "background-portrait.img").writeBytes(newPortrait)
        File(srcDir, "background-landscape.img").writeBytes(newLandscape)

        val zipOut = ByteArrayOutputStream()
        TermuxConfigBackupManager.exportBackup(
            context = context,
            outputStream = zipOut,
            termuxDir = srcDir
        )

        val dstDir = tempFolder.newFolder("atomic-dst")
        File(dstDir, "colors.properties").writeText("background=#000000\n", StandardCharsets.UTF_8)
        File(dstDir, "background-portrait.img").writeBytes(byteArrayOf(0, 0, 0))
        File(dstDir, "background-landscape.img").writeBytes(byteArrayOf(0, 0, 0))

        val res = TermuxConfigBackupManager.importBackup(
            context = context,
            inputStream = ByteArrayInputStream(zipOut.toByteArray()),
            termuxDir = dstDir,
            sendReloadBroadcasts = false
        )
        assertEquals(3, res.filesCount)
        assertEquals(newColors, File(dstDir, "colors.properties").readText(StandardCharsets.UTF_8))
        assertArrayEquals(newPortrait, File(dstDir, "background-portrait.img").readBytes())
        assertArrayEquals(newLandscape, File(dstDir, "background-landscape.img").readBytes())
        val leftoverTemps = dstDir.listFiles()?.filter { it.name.endsWith(".tmp") }.orEmpty()
        assertTrue("Unexpected leftover temp files: $leftoverTemps", leftoverTemps.isEmpty())
    }
}
