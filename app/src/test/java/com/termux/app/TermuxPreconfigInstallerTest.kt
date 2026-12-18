package com.termux.app

import android.content.Context
import com.termux.app.extrakeys.ExtraKeysRepository
import com.termux.app.settings.TermuxPropertiesRepository
import com.termux.app.styling.TermuxStylingRepository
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
import java.nio.file.Files
import java.nio.file.Paths

@RunWith(RobolectricTestRunner::class)
class TermuxPreconfigInstallerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var homeDir: File
    private lateinit var termuxDir: File
    private lateinit var prefixDir: File

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        val root = tempFolder.newFolder("sandbox")
        homeDir = File(root, "home")
        termuxDir = File(homeDir, ".termux")
        prefixDir = File(root, "usr")

        File(prefixDir, "bin").mkdirs()
        File(prefixDir, "bin/zsh").writeText("#!/bin/sh\n")
        File(prefixDir, "libexec/termux-preconfig/gitstatus").mkdirs()
        File(prefixDir, "libexec/termux-preconfig/gitstatus/gitstatusd-linux-aarch64").writeText("elf")
    }

    @Test
    fun applyDefaultsIfNeeded_freshInstall_installsThemePropsZshP10kAndSymlinks() = runBlocking {
        val propsFile = File(termuxDir, "termux.properties")
        var notified = false

        TermuxPreconfigInstaller.applyDefaultsIfNeeded(
            assets = context.assets,
            homeDir = homeDir,
            termuxDir = termuxDir,
            prefixDir = prefixDir,
            candidatePropertiesFiles = listOf(propsFile.absolutePath),
            notifyPropertiesAndExtraKeys = { notified = true }
        )

        // 1. Catppuccin Mocha color theme applied via NativeStyling
        val stylingRepo = TermuxStylingRepository(context, termuxDir)
        assertEquals("catppuccin-mocha.properties", stylingRepo.detectActiveColorId())
        val colorsText = File(termuxDir, "colors.properties").readText()
        assertTrue(colorsText.contains("#1e1e2e"))
        assertTrue(colorsText.contains("#cdd6f4"))

        // 2. termux.properties with horizontal margin, transcript rows, and 2-row extra keys
        assertTrue(notified)
        assertTrue(propsFile.isFile)
        val propsState = TermuxPropertiesRepository(
            context = context,
            primaryPropertiesFile = propsFile,
            candidatePropertiesFiles = listOf(propsFile.absolutePath)
        ).load()
        assertEquals(10000, propsState.transcriptRows)
        assertTrue(propsFile.readText().contains("terminal-margin-horizontal = 3"))

        val loadedExtraKeys = ExtraKeysRepository(
            context = context,
            primaryPropertiesFile = propsFile,
            candidatePropertiesFiles = listOf(propsFile.absolutePath)
        ).loadConfig()
        assertNull(loadedExtraKeys.warningMessage)
        assertEquals(2, loadedExtraKeys.rows.size)
        assertEquals(8, loadedExtraKeys.rows[0].size)
        assertEquals(8, loadedExtraKeys.rows[1].size)
        assertEquals("ESC", loadedExtraKeys.rows[0][0].tap.value)
        assertEquals("CTRL c", loadedExtraKeys.rows[0][0].popup?.value)
        assertTrue(loadedExtraKeys.rows[0][0].popup?.isMacro == true)
        assertEquals("CTRL+c", loadedExtraKeys.rows[0][0].popup?.display)

        // 3. ~/.p10k.zsh and clean ~/.zshrc without personal configs
        val p10kFile = File(homeDir, ".p10k.zsh")
        assertTrue(p10kFile.isFile)
        assertTrue(p10kFile.length() > 10_000L)

        val zshrcText = File(homeDir, ".zshrc").readText()
        assertTrue(zshrcText.contains("powerlevel10k/powerlevel10k.zsh-theme"))
        assertTrue(zshrcText.contains("zsh-autosuggestions/zsh-autosuggestions.zsh"))
        assertTrue(zshrcText.contains("zsh-syntax-highlighting/zsh-syntax-highlighting.zsh"))
        assertTrue(zshrcText.contains(".p10k.zsh"))
        for (forbidden in listOf("fastfetch", "mikrotik", "rendiix", "ANDROID_HOME", "eza", "oh-my-zsh")) {
            assertFalse("Personal/OMZ string leaked into .zshrc: $forbidden", zshrcText.contains(forbidden))
        }

        // 4. Standalone zsh theme/plugin files & dot_ -> . renaming
        val zshDir = File(termuxDir, "zsh")
        assertTrue(File(zshDir, "powerlevel10k/powerlevel10k.zsh-theme").isFile)
        assertTrue(File(zshDir, "powerlevel10k/gitstatus/install").isFile)
        assertTrue(File(zshDir, "zsh-autosuggestions/zsh-autosuggestions.zsh").isFile)
        assertTrue(File(zshDir, "zsh-syntax-highlighting/zsh-syntax-highlighting.zsh").isFile)
        assertTrue(File(zshDir, "zsh-syntax-highlighting/.version").isFile)
        assertTrue(File(zshDir, "zsh-syntax-highlighting/.revision-hash").isFile)
        assertFalse(File(zshDir, "zsh-syntax-highlighting/dot_version").exists())
        assertFalse(File(zshDir, "zsh-syntax-highlighting/dot_revision-hash").exists())

        // 5. Offline gitstatusd symlink
        val gsLink = File(zshDir, "powerlevel10k/gitstatus/usrbin/gitstatusd-linux-aarch64")
        assertTrue(Files.isSymbolicLink(gsLink.toPath()))
        assertEquals(
            File(prefixDir, "libexec/termux-preconfig/gitstatus/gitstatusd-linux-aarch64").absolutePath,
            Files.readSymbolicLink(gsLink.toPath()).toString()
        )

        // 6. Default shell symlink -> $PREFIX/bin/zsh
        val shellLink = File(termuxDir, "shell")
        assertTrue(Files.isSymbolicLink(shellLink.toPath()))
        assertEquals(File(prefixDir, "bin/zsh").absolutePath, Files.readSymbolicLink(shellLink.toPath()).toString())
    }

    @Test
    fun applyDefaultsIfNeeded_existingUserFiles_neverOverwrites() {
        homeDir.mkdirs()
        termuxDir.mkdirs()
        val colorsFile = File(termuxDir, "colors.properties").apply { writeText("background=#000000\n") }
        val propsFile = File(termuxDir, "termux.properties").apply { writeText("terminal-margin-horizontal = 12\n") }
        val p10kFile = File(homeDir, ".p10k.zsh").apply { writeText("# custom p10k\n") }
        val zshrcFile = File(homeDir, ".zshrc").apply { writeText("# custom zshrc\n") }
        val shellLink = File(termuxDir, "shell")
        Files.createSymbolicLink(shellLink.toPath(), Paths.get("/system/bin/sh"))

        var notified = false
        TermuxPreconfigInstaller.applyDefaultsIfNeeded(
            assets = context.assets,
            homeDir = homeDir,
            termuxDir = termuxDir,
            prefixDir = prefixDir,
            candidatePropertiesFiles = listOf(propsFile.absolutePath),
            notifyPropertiesAndExtraKeys = { notified = true }
        )

        assertFalse(notified)
        assertEquals("background=#000000\n", colorsFile.readText())
        assertEquals("terminal-margin-horizontal = 12\n", propsFile.readText())
        assertEquals("# custom p10k\n", p10kFile.readText())
        assertEquals("# custom zshrc\n", zshrcFile.readText())
        assertEquals("/system/bin/sh", Files.readSymbolicLink(shellLink.toPath()).toString())
        assertNotNull(File(termuxDir, "zsh/powerlevel10k/powerlevel10k.zsh-theme"))
    }
}
