package com.termux.app.settings

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import com.termux.BuildConfig
import com.termux.app.styling.TermuxStylingManager
import com.termux.shared.settings.preferences.SharedPreferenceUtils
import com.termux.shared.termux.TermuxConstants
import com.termux.shared.termux.TermuxConstants.TERMUX_APP.TERMUX_ACTIVITY
import com.termux.shared.termux.settings.preferences.TermuxPreferenceConstants.TERMUX_APP
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * 1-click ZIP backup and restore for Termux user configuration:
 * `~/.termux/{termux.properties,colors.properties,font*.ttf}` and app SharedPreferences.
 */
object TermuxConfigBackupManager {

    data class BackupResult(
        val filesCount: Int,
        val prefsCount: Int
    )

    private const val MAX_TOTAL_RESTORE_BYTES = 64L * 1024L * 1024L

    private val ALLOWLIST_CONFIG_FILES = listOf(
        "termux.properties",
        "colors.properties",
        "font.ttf",
        "font-bold.ttf",
        "font-italic.ttf",
        "font-bold-italic.ttf",
        "font-thin.ttf",
        "font-light.ttf",
        "background-portrait.img",
        "background-landscape.img"
    )

    private val ALLOWLIST_HOME_FILES = listOf(
        ".zshrc",
        ".p10k.zsh"
    )

    private const val SNIPPETS_BACKUP_ENTRY = "app/terminal_snippets.json"

    private val EXCLUDED_PREF_KEYS = setOf(
        TERMUX_APP.KEY_CURRENT_SESSION,
        TERMUX_APP.KEY_LAST_NOTIFICATION_ID,
        TERMUX_APP.KEY_APP_SHELL_NUMBER_SINCE_BOOT,
        TERMUX_APP.KEY_TERMINAL_SESSION_NUMBER_SINCE_BOOT,
        TERMUX_APP.KEY_SPLIT_PANE_STATE
    )

    @JvmStatic
    @JvmOverloads
    fun exportBackup(
        context: Context,
        outputStream: OutputStream,
        termuxDir: File = TermuxConstants.TERMUX_DATA_HOME_DIR,
        overridePrefs: SharedPreferences? = null
    ): BackupResult {
        val prefs = overridePrefs ?: SharedPreferenceUtils.getPrivateSharedPreferences(
            context,
            TermuxConstants.TERMUX_DEFAULT_PREFERENCES_FILE_BASENAME_WITHOUT_EXTENSION
        )
        val includedFiles = JSONArray()
        var filesCount = 0
        var prefsCount = 0

        ZipOutputStream(outputStream.buffered()).use { zip ->
            for (fileName in ALLOWLIST_CONFIG_FILES) {
                val f = File(termuxDir, fileName)
                if (f.isFile && f.canRead()) {
                    val entryName = "termux/$fileName"
                    zip.putNextEntry(ZipEntry(entryName))
                    f.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                    includedFiles.put(entryName)
                    filesCount++
                }
            }
            val homeDir = termuxDir.parentFile
            if (homeDir != null) {
                for (dotFile in ALLOWLIST_HOME_FILES) {
                    val f = File(homeDir, dotFile)
                    if (f.isFile && f.canRead()) {
                        val entryName = "home/$dotFile"
                        zip.putNextEntry(ZipEntry(entryName))
                        f.inputStream().use { it.copyTo(zip) }
                        zip.closeEntry()
                        includedFiles.put(entryName)
                        filesCount++
                    }
                }
            }
            val snippetsFile = File(context.filesDir, "terminal_snippets.json")
            if (snippetsFile.isFile && snippetsFile.canRead()) {
                zip.putNextEntry(ZipEntry(SNIPPETS_BACKUP_ENTRY))
                snippetsFile.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
                includedFiles.put(SNIPPETS_BACKUP_ENTRY)
                filesCount++
            }

            val prefsJson = JSONObject()
            if (prefs != null) {
                for ((key, value) in prefs.all) {
                    if (key in EXCLUDED_PREF_KEYS || value == null) continue
                    val entry = JSONObject()
                    when (value) {
                        is Boolean -> {
                            entry.put("type", "bool")
                            entry.put("value", value)
                        }
                        is Int -> {
                            entry.put("type", "int")
                            entry.put("value", value)
                        }
                        is Long -> {
                            entry.put("type", "long")
                            entry.put("value", value)
                        }
                        is Float -> {
                            entry.put("type", "float")
                            entry.put("value", value.toDouble())
                        }
                        is String -> {
                            entry.put("type", "string")
                            entry.put("value", value)
                        }
                        is Set<*> -> {
                            entry.put("type", "string_set")
                            val arr = JSONArray()
                            value.filterIsInstance<String>().forEach { arr.put(it) }
                            entry.put("value", arr)
                        }
                        else -> continue
                    }
                    prefsJson.put(key, entry)
                    prefsCount++
                }
            }

            val prefsBytes = prefsJson.toString(2).toByteArray(StandardCharsets.UTF_8)
            zip.putNextEntry(ZipEntry("preferences.json"))
            zip.write(prefsBytes)
            zip.closeEntry()

            val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            val manifest = JSONObject().apply {
                put("version", 1)
                put("appVersion", BuildConfig.VERSION_NAME)
                put("timestampUtc", fmt.format(Date()))
                put("includedFiles", includedFiles)
                put("prefsCount", prefsCount)
            }
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(manifest.toString(2).toByteArray(StandardCharsets.UTF_8))
            zip.closeEntry()
        }

        return BackupResult(filesCount = filesCount, prefsCount = prefsCount)
    }

    @JvmStatic
    @JvmOverloads
    fun importBackup(
        context: Context,
        inputStream: InputStream,
        termuxDir: File = TermuxConstants.TERMUX_DATA_HOME_DIR,
        overridePrefs: SharedPreferences? = null,
        sendReloadBroadcasts: Boolean = true
    ): BackupResult {
        val prefs = overridePrefs ?: SharedPreferenceUtils.getPrivateSharedPreferences(
            context,
            TermuxConstants.TERMUX_DEFAULT_PREFERENCES_FILE_BASENAME_WITHOUT_EXTENSION
        )
        val allowlistMap = ALLOWLIST_CONFIG_FILES.associateBy { "termux/$it" }
        val homeAllowlistMap = ALLOWLIST_HOME_FILES.associateBy { "home/$it" }

        var totalBytesRead = 0L
        var filesRestored = 0
        var prefsRestored = 0
        var recognizedEntries = 0
        var reloadedColors = false
        var reloadedFont = false
        var reloadedBackground = false

        ZipInputStream(inputStream.buffered()).use { zip ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) {
                    zip.closeEntry()
                    continue
                }
                val name = entry.name.replace('\\', '/')
                // Strictly allow only exact known entries; reject any path traversal or unknown files.
                val targetFileName = allowlistMap[name]
                val targetHomeName = homeAllowlistMap[name]
                val isSnippets = name == SNIPPETS_BACKUP_ENTRY
                val isPrefs = name == "preferences.json"
                val isManifest = name == "manifest.json"
                if (targetFileName == null && targetHomeName == null && !isSnippets && !isPrefs && !isManifest) {
                    zip.closeEntry()
                    continue
                }
                recognizedEntries++

                val out = ByteArrayOutputStream()
                while (true) {
                    val read = zip.read(buf)
                    if (read < 0) break
                    totalBytesRead += read
                    if (totalBytesRead > MAX_TOTAL_RESTORE_BYTES) {
                        throw IOException("Backup archive exceeds 64 MB limit")
                    }
                    out.write(buf, 0, read)
                }
                val bytes = out.toByteArray()

                if (targetFileName != null) {
                    if (!termuxDir.exists() && !termuxDir.mkdirs()) {
                        throw IOException("Cannot create config directory: ${termuxDir.absolutePath}")
                    }
                    val targetFile = File(termuxDir, targetFileName)
                    writeAtomicBytes(targetFile, bytes)
                    filesRestored++
                    if (targetFileName == "colors.properties") reloadedColors = true
                    if (targetFileName.startsWith("font")) reloadedFont = true
                    if (targetFileName.startsWith("background-")) reloadedBackground = true
                } else if (targetHomeName != null) {
                    val homeDir = termuxDir.parentFile
                    if (homeDir != null) {
                        if (!homeDir.exists() && !homeDir.mkdirs()) {
                            throw IOException("Cannot create home directory: ${homeDir.absolutePath}")
                        }
                        writeAtomicBytes(File(homeDir, targetHomeName), bytes)
                        filesRestored++
                    }
                } else if (isSnippets) {
                    val filesDir = context.filesDir
                    if (filesDir != null) {
                        if (!filesDir.exists() && !filesDir.mkdirs()) {
                            throw IOException("Cannot create app files directory: ${filesDir.absolutePath}")
                        }
                        writeAtomicBytes(File(filesDir, "terminal_snippets.json"), bytes)
                        filesRestored++
                    }
                } else if (isPrefs && prefs != null) {
                    prefsRestored = applyPreferencesJson(prefs, String(bytes, StandardCharsets.UTF_8))
                }
                zip.closeEntry()
            }
        }

        if (recognizedEntries == 0) {
            throw IOException("Archive does not contain a recognized Termux backup")
        }

        if (sendReloadBroadcasts) {
            val appCtx = context.applicationContext ?: context
            if (reloadedColors) {
                TermuxStylingManager.notifyColorsChanged()
                sendStyleReloadBroadcast(appCtx, TermuxStylingManager.STYLE_TARGET_COLORS)
            }
            if (reloadedFont) {
                TermuxStylingManager.notifyFontChanged()
                sendStyleReloadBroadcast(appCtx, TermuxStylingManager.STYLE_TARGET_FONT)
            }
            if (reloadedBackground) {
                TermuxStylingManager.notifyBackgroundImageChanged()
                sendStyleReloadBroadcast(appCtx, TermuxStylingManager.STYLE_TARGET_BACKGROUND)
            } else if (prefsRestored > 0) {
                TermuxStylingManager.notifyBackgroundChanged()
                sendStyleReloadBroadcast(appCtx, TermuxStylingManager.STYLE_TARGET_BACKGROUND)
            }
            TermuxStylingManager.notifyExtraKeysChanged()
            TermuxStylingManager.notifyPropertiesChanged()
        }

        return BackupResult(filesCount = filesRestored, prefsCount = prefsRestored)
    }

    private fun applyPreferencesJson(prefs: SharedPreferences, rawJson: String): Int {
        val root = JSONObject(rawJson)
        val editor = prefs.edit()
        var count = 0
        val keys = root.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (key in EXCLUDED_PREF_KEYS) continue
            val obj = root.optJSONObject(key) ?: continue
            val type = obj.optString("type")
            when (type) {
                "bool" -> {
                    editor.putBoolean(key, obj.optBoolean("value"))
                    count++
                }
                "int" -> {
                    editor.putInt(key, obj.optInt("value"))
                    count++
                }
                "long" -> {
                    editor.putLong(key, obj.optLong("value"))
                    count++
                }
                "float" -> {
                    editor.putFloat(key, obj.optDouble("value").toFloat())
                    count++
                }
                "string" -> {
                    editor.putString(key, obj.optString("value"))
                    count++
                }
                "string_set" -> {
                    val arr = obj.optJSONArray("value") ?: continue
                    val set = HashSet<String>(arr.length())
                    for (i in 0 until arr.length()) {
                        set.add(arr.optString(i))
                    }
                    editor.putStringSet(key, set)
                    count++
                }
            }
        }
        editor.commit()
        return count
    }

    private fun writeAtomicBytes(target: File, data: ByteArray) {
        val tmp = File(target.parentFile, ".${target.name}.tmp")
        try {
            FileOutputStream(tmp).use { it.write(data) }
            if (!tmp.renameTo(target)) {
                if (target.exists() && !target.delete()) {
                    throw IOException("Cannot replace ${target.name}")
                }
                if (!tmp.renameTo(target)) {
                    throw IOException("Cannot finalize ${target.name}")
                }
            }
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
    }

    @Suppress("DEPRECATION")
    private fun sendStyleReloadBroadcast(context: Context, target: String) {
        val intent = Intent(TERMUX_ACTIVITY.ACTION_RELOAD_STYLE).apply {
            setPackage(context.packageName)
            putExtra(TERMUX_ACTIVITY.EXTRA_RELOAD_STYLE, target)
            putExtra(TERMUX_ACTIVITY.EXTRA_RECREATE_ACTIVITY, false)
        }
        context.sendBroadcast(intent)
    }

    fun suggestedBackupFileName(): String {
        val fmt = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US)
        return "termux-geka-backup-${fmt.format(Date())}.zip"
    }
}
