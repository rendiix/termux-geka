package com.termux.app

import android.content.Context
import android.content.res.AssetManager
import android.system.Os
import com.termux.app.settings.TermuxPropertiesRepository
import com.termux.app.styling.TermuxStylingManager
import com.termux.shared.logger.Logger
import com.termux.shared.termux.TermuxConstants
import com.termux.terminal.NativeStyling
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Paths

/**
 * Installs pre-configured theme, properties, standalone Zsh/Powerlevel10k assets,
 * and default shell symlink on first bootstrap without overwriting any existing user files.
 */
internal object TermuxPreconfigInstaller {

    private const val LOG_TAG = "TermuxPreconfigInstaller"
    private const val ASSETS_PRECONFIG_DIR = "preconfig"
    private const val DEFAULT_COLOR_THEME_ID = "catppuccin-mocha.properties"
    private const val DOT_PREFIX = "dot_"

    @JvmStatic
    fun applyDefaultsIfNeeded(context: Context) {
        applyDefaultsIfNeeded(assets = context.assets)
    }

    internal fun applyDefaultsIfNeeded(
        assets: AssetManager,
        homeDir: File = TermuxConstants.TERMUX_HOME_DIR,
        termuxDir: File = TermuxConstants.TERMUX_DATA_HOME_DIR,
        prefixDir: File = TermuxConstants.TERMUX_PREFIX_DIR,
        candidatePropertiesFiles: List<String> = TermuxConstants.TERMUX_PROPERTIES_FILE_PATHS_LIST,
        applyColorTheme: (String, String) -> String? = { dir, themeId ->
            NativeStyling.applyColorTheme(dir, themeId, IntArray(259))
        },
        notifyPropertiesAndExtraKeys: () -> Unit = {
            TermuxStylingManager.notifyExtraKeysChanged()
            TermuxStylingManager.notifyPropertiesChanged()
        },
        createSymlink: (String, String) -> Unit = { target, linkPath ->
            val link = Paths.get(linkPath)
            runCatching { Os.symlink(target, linkPath) }
            if (!Files.isSymbolicLink(link)) {
                Files.createSymbolicLink(link, Paths.get(target))
            }
        },
        setExecutable: (File) -> Unit = { file ->
            runCatching { Os.chmod(file.absolutePath, 448) } // 0700
                .onFailure { file.setExecutable(true, true) }
        }
    ) {
        ensureDirectory(homeDir)
        ensureDirectory(termuxDir)

        installDefaultColorThemeIfMissing(termuxDir, applyColorTheme)
        installDefaultPropertiesIfMissing(assets, termuxDir, candidatePropertiesFiles, notifyPropertiesAndExtraKeys)
        installStandaloneZshAssetsIfMissing(assets, termuxDir, setExecutable)
        linkGitstatusBinariesIfMissing(termuxDir, prefixDir, createSymlink)
        copyAssetFileIfMissing(assets, "$ASSETS_PRECONFIG_DIR/p10k.zsh", File(homeDir, ".p10k.zsh"))
        copyAssetFileIfMissing(assets, "$ASSETS_PRECONFIG_DIR/zshrc", File(homeDir, ".zshrc"))
        linkDefaultShellIfMissing(termuxDir, prefixDir, createSymlink)
    }

    private fun installDefaultColorThemeIfMissing(
        termuxDir: File,
        applyColorTheme: (String, String) -> String?
    ) {
        val colorsFile = File(termuxDir, "colors.properties")
        if (existsNoFollow(colorsFile)) return

        runCatching {
            val err = applyColorTheme(termuxDir.absolutePath, DEFAULT_COLOR_THEME_ID)
            if (!err.isNullOrBlank()) {
                Logger.logError(LOG_TAG, "Failed to apply default color theme $DEFAULT_COLOR_THEME_ID: $err")
            }
        }.onFailure { e ->
            Logger.logStackTraceWithMessage(LOG_TAG, "Error applying default color theme", e)
        }
    }

    private fun installDefaultPropertiesIfMissing(
        assets: AssetManager,
        termuxDir: File,
        candidatePropertiesFiles: List<String>,
        notifyPropertiesAndExtraKeys: () -> Unit
    ) {
        if (candidatePropertiesFiles.any { File(it).isFile }) return
        val primaryProps = File(termuxDir, "termux.properties")
        if (existsNoFollow(primaryProps)) return

        runCatching {
            val content = assets.open("$ASSETS_PRECONFIG_DIR/termux.properties")
                .bufferedReader(StandardCharsets.UTF_8)
                .use { it.readText() }
            TermuxPropertiesRepository.writeFileAtomically(primaryProps) { content }
            notifyPropertiesAndExtraKeys()
        }.onFailure { e ->
            Logger.logStackTraceWithMessage(LOG_TAG, "Error writing default termux.properties", e)
        }
    }

    private fun installStandaloneZshAssetsIfMissing(
        assets: AssetManager,
        termuxDir: File,
        setExecutable: (File) -> Unit
    ) {
        val zshTargetDir = File(termuxDir, "zsh")
        runCatching {
            copyAssetTreeIfMissing(assets, "$ASSETS_PRECONFIG_DIR/zsh", zshTargetDir)
            val gitstatusInstall = File(zshTargetDir, "powerlevel10k/gitstatus/install")
            if (gitstatusInstall.isFile) {
                setExecutable(gitstatusInstall)
            }
        }.onFailure { e ->
            Logger.logStackTraceWithMessage(LOG_TAG, "Error installing standalone zsh assets", e)
        }
    }

    private fun copyAssetTreeIfMissing(assets: AssetManager, assetPath: String, target: File) {
        val children = assets.list(assetPath)
        if (!children.isNullOrEmpty()) {
            ensureDirectory(target)
            for (child in children) {
                val mappedName = mapAssetLeafName(child)
                copyAssetTreeIfMissing(assets, "$assetPath/$child", File(target, mappedName))
            }
            return
        }
        copyAssetFileIfMissing(assets, assetPath, target)
    }

    private fun copyAssetFileIfMissing(assets: AssetManager, assetPath: String, targetFile: File) {
        if (existsNoFollow(targetFile)) return
        targetFile.parentFile?.let { ensureDirectory(it) }

        runCatching {
            val tmpFile = File(targetFile.parentFile, "${targetFile.name}.tmp")
            assets.open(assetPath).use { input ->
                FileOutputStream(tmpFile).use { output ->
                    input.copyTo(output)
                }
            }
            if (!tmpFile.renameTo(targetFile)) {
                tmpFile.delete()
                Logger.logError(LOG_TAG, "Failed to move preconfig asset to ${targetFile.absolutePath}")
            }
        }.onFailure { e ->
            Logger.logStackTraceWithMessage(LOG_TAG, "Error copying asset $assetPath", e)
        }
    }

    private fun linkGitstatusBinariesIfMissing(
        termuxDir: File,
        prefixDir: File,
        createSymlink: (String, String) -> Unit
    ) {
        val sourceDir = File(prefixDir, "libexec/termux-preconfig/gitstatus")
        val binaries = sourceDir.listFiles { file -> file.isFile } ?: return
        if (binaries.isEmpty()) return

        val usrbinDir = File(termuxDir, "zsh/powerlevel10k/gitstatus/usrbin")
        ensureDirectory(usrbinDir)

        for (binFile in binaries) {
            val linkFile = File(usrbinDir, binFile.name)
            if (existsNoFollow(linkFile)) continue
            runCatching {
                createSymlink(binFile.absolutePath, linkFile.absolutePath)
            }.onFailure { e ->
                Logger.logStackTraceWithMessage(LOG_TAG, "Error symlinking gitstatusd ${binFile.name}", e)
            }
        }
    }

    private fun linkDefaultShellIfMissing(
        termuxDir: File,
        prefixDir: File,
        createSymlink: (String, String) -> Unit
    ) {
        val shellLink = File(termuxDir, "shell")
        if (existsNoFollow(shellLink)) return
        val zshBinary = File(prefixDir, "bin/zsh")
        if (!zshBinary.exists()) return

        runCatching {
            createSymlink(zshBinary.absolutePath, shellLink.absolutePath)
        }.onFailure { e ->
            Logger.logStackTraceWithMessage(LOG_TAG, "Error symlinking default zsh shell", e)
        }
    }

    private fun mapAssetLeafName(name: String): String =
        name.split('/').joinToString("/") { segment ->
            if (segment.startsWith(DOT_PREFIX)) "." + segment.removePrefix(DOT_PREFIX) else segment
        }

    private fun ensureDirectory(dir: File) {
        if (!dir.exists() && !dir.mkdirs() && !dir.isDirectory) {
            Logger.logError(LOG_TAG, "Failed to create directory: ${dir.absolutePath}")
        }
    }

    private fun existsNoFollow(file: File): Boolean =
        Files.exists(file.toPath(), LinkOption.NOFOLLOW_LINKS)
}
