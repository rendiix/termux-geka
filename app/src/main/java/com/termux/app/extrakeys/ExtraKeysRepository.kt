package com.termux.app.extrakeys

import android.content.Context
import android.content.Intent
import com.termux.R
import com.termux.app.settings.TermuxPropertiesRepository
import com.termux.app.styling.TermuxStylingManager
import com.termux.shared.settings.properties.SharedProperties
import com.termux.shared.termux.TermuxConstants
import com.termux.shared.termux.TermuxConstants.TERMUX_APP.TERMUX_ACTIVITY
import com.termux.shared.termux.extrakeys.ExtraKeysConstants
import com.termux.shared.termux.extrakeys.ExtraKeysInfo
import com.termux.shared.termux.settings.properties.TermuxPropertyConstants
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.Properties

/**
 * Loads and atomically persists Termux extra-keys configuration to `termux.properties`,
 * then signals live reload without recreating `TermuxActivity`.
 */
class ExtraKeysRepository(
    private val context: Context? = null,
    private val primaryPropertiesFile: File = TermuxConstants.TERMUX_PROPERTIES_PRIMARY_FILE,
    private val candidatePropertiesFiles: List<String> = TermuxConstants.TERMUX_PROPERTIES_FILE_PATHS_LIST
) {

    data class LoadedExtraKeysConfig(
        val rows: List<List<EditableExtraKey>>,
        val styleId: String,
        val allCaps: Boolean = true,
        val warningMessage: String? = null,
        val sourceFile: File
    )

    fun loadConfig(): LoadedExtraKeysConfig {
        val activeFile = SharedProperties.getPropertiesFileFromList(
            candidatePropertiesFiles,
            TermuxConstants.TERMUX_APP_NAME
        ) ?: primaryPropertiesFile

        val props = Properties()
        if (activeFile.isFile && activeFile.canRead()) {
            runCatching {
                InputStreamReader(FileInputStream(activeFile), StandardCharsets.UTF_8).use { reader ->
                    props.load(reader)
                }
            }
        }

        val rawStyle = props.getProperty(TermuxPropertyConstants.KEY_EXTRA_KEYS_STYLE)
            ?: TermuxPropertyConstants.DEFAULT_IVALUE_EXTRA_KEYS_STYLE
        val styleId = if (ExtraKeysStyleOption.entries.any { it.styleId == rawStyle }) {
            rawStyle
        } else {
            TermuxPropertyConstants.DEFAULT_IVALUE_EXTRA_KEYS_STYLE
        }

        val rawAllCaps = props.getProperty(TermuxPropertyConstants.KEY_EXTRA_KEYS_TEXT_ALL_CAPS)
        val allCaps = !rawAllCaps.equals("false", ignoreCase = true)

        val rawExtraKeys = props.getProperty(TermuxPropertyConstants.KEY_EXTRA_KEYS)
        val parsed = ExtraKeysConfigSerializer.parse(rawExtraKeys, styleId)
        return LoadedExtraKeysConfig(
            rows = parsed.rows,
            styleId = styleId,
            allCaps = allCaps,
            warningMessage = parsed.warningMessage,
            sourceFile = activeFile
        )
    }

    fun saveConfig(
        rows: List<List<EditableExtraKey>>,
        styleId: String,
        notifyRuntime: Boolean = true
    ): Result<File> = runCatching {
        val nonEmptyRows = rows.filter { it.isNotEmpty() }
        require(nonEmptyRows.isNotEmpty()) {
            context?.getString(R.string.extra_keys_error_min_one_row)
                ?: "At least 1 row of keys is required before saving"
        }

        val json = ExtraKeysConfigSerializer.toJson(nonEmptyRows)
        // Validate serialized JSON via ExtraKeysInfo before touching disk.
        ExtraKeysInfo(json, styleId, ExtraKeysConstants.CONTROL_CHARS_ALIASES)

        val targetFile = resolveWritableFile()
        TermuxPropertiesRepository.writeFileAtomically(targetFile) { existingContent ->
            ExtraKeysConfigSerializer.upsertPropertiesContent(
                existingContent = existingContent,
                extraKeysJson = json,
                extraKeysStyle = styleId
            )
        }

        if (notifyRuntime) {
            TermuxStylingManager.notifyExtraKeysChanged()
            context?.let { ctx ->
                val reloadIntent = Intent(TERMUX_ACTIVITY.ACTION_RELOAD_STYLE).apply {
                    `package` = ctx.packageName
                    @Suppress("DEPRECATION")
                    putExtra(TERMUX_ACTIVITY.EXTRA_RELOAD_STYLE, TermuxStylingManager.STYLE_TARGET_EXTRA_KEYS)
                    putExtra(TERMUX_ACTIVITY.EXTRA_RECREATE_ACTIVITY, false)
                }
                ctx.sendBroadcast(reloadIntent)
            }
        }

        targetFile
    }

    private fun resolveWritableFile(): File {
        val active = SharedProperties.getPropertiesFileFromList(
            candidatePropertiesFiles,
            TermuxConstants.TERMUX_APP_NAME
        )
        return active ?: primaryPropertiesFile
    }
}
