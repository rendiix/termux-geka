package com.termux.app.settings

import android.content.Context
import androidx.compose.runtime.Immutable
import com.termux.app.extrakeys.ExtraKeysConfigSerializer
import com.termux.app.styling.TermuxStylingManager
import com.termux.shared.settings.properties.SharedProperties
import com.termux.shared.termux.TermuxConstants
import com.termux.shared.termux.settings.properties.TermuxPropertyConstants
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.Locale
import java.util.Properties
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

@Immutable
data class TermuxRuntimePropertiesState(
    val cursorStyle: String = TermuxPropertyConstants.VALUE_TERMINAL_CURSOR_STYLE_BAR,
    val cursorBlinkRate: Int = TermuxPropertyConstants.DEFAULT_IVALUE_TERMINAL_CURSOR_BLINK_RATE,
    val nightMode: String = TermuxPropertyConstants.DEFAULT_IVALUE_NIGHT_MODE,
    val fullscreen: Boolean = false,
    val bellBehaviour: String = TermuxPropertyConstants.VALUE_BELL_BEHAVIOUR_VIBRATE,
    val transcriptRows: Int = TermuxPropertyConstants.DEFAULT_IVALUE_TERMINAL_TRANSCRIPT_ROWS,
    val onClickUrlOpen: Boolean = false,
    val hideSoftKeyboardOnStartup: Boolean = false,
    val enforceCharBasedInput: Boolean = false,
    val softKeyboardToggleBehaviour: String = TermuxPropertyConstants.DEFAULT_IVALUE_SOFT_KEYBOARD_TOGGLE_BEHAVIOUR,
    val backKeyBehaviour: String = TermuxPropertyConstants.DEFAULT_IVALUE_BACK_KEY_BEHAVIOUR,
    val volumeKeysBehaviour: String = TermuxPropertyConstants.DEFAULT_IVALUE_VOLUME_KEYS_BEHAVIOUR,
    val disableHardwareKeyboardShortcuts: Boolean = false,
    val ctrlSpaceWorkaround: Boolean = false,
    val disableSessionChangeToast: Boolean = false
)

/**
 * Loads and atomically updates `termux.properties` keys while preserving user comments,
 * formatting, and multi-line `\` continuation entries such as `extra-keys`.
 */
class TermuxPropertiesRepository(
    @Suppress("unused") private val context: Context? = null,
    private val primaryPropertiesFile: File = TermuxConstants.TERMUX_PROPERTIES_PRIMARY_FILE,
    private val candidatePropertiesFiles: List<String> = TermuxConstants.TERMUX_PROPERTIES_FILE_PATHS_LIST
) {

    fun load(): TermuxRuntimePropertiesState {
        val activeFile = resolveActiveFile()
        val props = Properties()
        if (activeFile.isFile && activeFile.canRead()) {
            runCatching {
                InputStreamReader(FileInputStream(activeFile), StandardCharsets.UTF_8).use { reader ->
                    props.load(reader)
                }
            }
        }
        return fromProperties(props)
    }

    fun updatePropertiesAsync(
        updates: Map<String, String?>,
        notifyRuntime: Boolean = true
    ): Future<Result<File>> {
        val future = WRITE_EXECUTOR.submit(Callable { updateProperties(updates, notifyRuntime) })
        synchronized(PENDING_WRITE_LOCK) {
            latestPendingWrite = future
        }
        return future
    }

    fun updateProperties(
        updates: Map<String, String?>,
        notifyRuntime: Boolean = true
    ): Result<File> = runCatching {
        val targetFile = resolveActiveFile()
        writeFileAtomically(targetFile) { existingContent ->
            upsertPropertiesContent(existingContent, updates)
        }.also {
            if (notifyRuntime) {
                TermuxStylingManager.notifyPropertiesChanged()
            }
        }
    }

    private fun resolveActiveFile(): File {
        val active = SharedProperties.getPropertiesFileFromList(
            candidatePropertiesFiles,
            TermuxConstants.TERMUX_APP_NAME
        )
        return active ?: primaryPropertiesFile
    }

    companion object {
        private val WRITE_LOCK = Any()
        private val PENDING_WRITE_LOCK = Any()
        private val WRITE_EXECUTOR = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "TermuxPropsWriter").apply { isDaemon = true }
        }
        @Volatile
        private var latestPendingWrite: Future<*>? = null

        /**
         * Serializes read-modify-write updates to `termux.properties` across repositories
         * without deleting the target file prior to atomic POSIX rename replacement.
         */
        internal fun writeFileAtomically(
            targetFile: File,
            transform: (existingContent: String) -> String
        ): File = synchronized(WRITE_LOCK) {
            val rawPath = targetFile.toPath()
            val effectiveTarget = if (Files.isSymbolicLink(rawPath)) targetFile.canonicalFile else targetFile
            val parentDir = effectiveTarget.parentFile
                ?: error("Target file missing parent directory: ${effectiveTarget.absolutePath}")
            if (!parentDir.exists() && !parentDir.mkdirs()) {
                error("Failed to create configuration directory: ${parentDir.absolutePath}")
            }

            val targetPath = effectiveTarget.toPath()
            if (Files.exists(targetPath, LinkOption.NOFOLLOW_LINKS) && !effectiveTarget.canRead()) {
                throw IOException("Existing properties file is not readable: ${effectiveTarget.absolutePath}")
            }
            val existingContent = if (effectiveTarget.isFile) {
                effectiveTarget.readText(StandardCharsets.UTF_8)
            } else {
                ""
            }
            val updatedContent = transform(existingContent)

            val tempFile = File.createTempFile(".${effectiveTarget.name}.", ".tmp", parentDir)
            try {
                FileOutputStream(tempFile).use { fos ->
                    fos.write(updatedContent.toByteArray(StandardCharsets.UTF_8))
                    fos.flush()
                    runCatching { fos.fd.sync() }
                }
                if (!tempFile.renameTo(effectiveTarget)) {
                    tempFile.copyTo(effectiveTarget, overwrite = true)
                }
            } finally {
                if (tempFile.exists()) {
                    tempFile.delete()
                }
            }
            targetFile
        }

        @JvmStatic
        fun flushPendingWrites(timeoutMs: Long = 500L) {
            val pending = synchronized(PENDING_WRITE_LOCK) { latestPendingWrite } ?: return
            if (pending.isDone) return
            runCatching {
                pending.get(timeoutMs, TimeUnit.MILLISECONDS)
            }
        }

        @JvmStatic
        fun runAfterPendingWrites(onIdle: Runnable): Boolean {
            val pending = synchronized(PENDING_WRITE_LOCK) { latestPendingWrite }
            if (pending == null || pending.isDone) return false
            WRITE_EXECUTOR.execute(onIdle)
            return true
        }

        fun fromProperties(props: Properties): TermuxRuntimePropertiesState {
            val rawCursorStyle = props.getProperty(TermuxPropertyConstants.KEY_TERMINAL_CURSOR_STYLE)
                ?.trim()?.lowercase(Locale.ROOT)
            val cursorStyle = when (rawCursorStyle) {
                TermuxPropertyConstants.VALUE_TERMINAL_CURSOR_STYLE_BLOCK,
                TermuxPropertyConstants.VALUE_TERMINAL_CURSOR_STYLE_UNDERLINE,
                TermuxPropertyConstants.VALUE_TERMINAL_CURSOR_STYLE_BAR -> rawCursorStyle
                else -> TermuxPropertyConstants.VALUE_TERMINAL_CURSOR_STYLE_BAR
            }

            val rawBlinkRate = props.getProperty(TermuxPropertyConstants.KEY_TERMINAL_CURSOR_BLINK_RATE)
                ?.trim()?.toIntOrNull()
            val cursorBlinkRate = when {
                rawBlinkRate == null -> TermuxPropertyConstants.DEFAULT_IVALUE_TERMINAL_CURSOR_BLINK_RATE
                rawBlinkRate == 0 -> 0
                rawBlinkRate in TermuxPropertyConstants.IVALUE_TERMINAL_CURSOR_BLINK_RATE_MIN..TermuxPropertyConstants.IVALUE_TERMINAL_CURSOR_BLINK_RATE_MAX -> rawBlinkRate
                else -> TermuxPropertyConstants.DEFAULT_IVALUE_TERMINAL_CURSOR_BLINK_RATE
            }

            val rawNightMode = props.getProperty(TermuxPropertyConstants.KEY_NIGHT_MODE)
                ?.trim()?.lowercase(Locale.ROOT)
            val nightMode = when (rawNightMode) {
                TermuxPropertyConstants.IVALUE_NIGHT_MODE_TRUE,
                TermuxPropertyConstants.IVALUE_NIGHT_MODE_FALSE,
                TermuxPropertyConstants.IVALUE_NIGHT_MODE_SYSTEM -> rawNightMode
                else -> TermuxPropertyConstants.DEFAULT_IVALUE_NIGHT_MODE
            }

            val rawBell = props.getProperty(TermuxPropertyConstants.KEY_BELL_BEHAVIOUR)
                ?.trim()?.lowercase(Locale.ROOT)
            val bellBehaviour = when (rawBell) {
                TermuxPropertyConstants.VALUE_BELL_BEHAVIOUR_VIBRATE,
                TermuxPropertyConstants.VALUE_BELL_BEHAVIOUR_BEEP,
                TermuxPropertyConstants.VALUE_BELL_BEHAVIOUR_IGNORE -> rawBell
                else -> TermuxPropertyConstants.DEFAULT_VALUE_BELL_BEHAVIOUR
            }

            val rawTranscriptRows = props.getProperty(TermuxPropertyConstants.KEY_TERMINAL_TRANSCRIPT_ROWS)
                ?.trim()?.toIntOrNull()
            val transcriptRows = if (rawTranscriptRows != null &&
                rawTranscriptRows in TermuxPropertyConstants.IVALUE_TERMINAL_TRANSCRIPT_ROWS_MIN..TermuxPropertyConstants.IVALUE_TERMINAL_TRANSCRIPT_ROWS_MAX
            ) {
                rawTranscriptRows
            } else {
                TermuxPropertyConstants.DEFAULT_IVALUE_TERMINAL_TRANSCRIPT_ROWS
            }

            val rawToggle = props.getProperty(TermuxPropertyConstants.KEY_SOFT_KEYBOARD_TOGGLE_BEHAVIOUR)
                ?.trim()?.lowercase(Locale.ROOT)
            val softKeyboardToggleBehaviour = when (rawToggle) {
                TermuxPropertyConstants.IVALUE_SOFT_KEYBOARD_TOGGLE_BEHAVIOUR_SHOW_HIDE,
                TermuxPropertyConstants.IVALUE_SOFT_KEYBOARD_TOGGLE_BEHAVIOUR_ENABLE_DISABLE -> rawToggle
                else -> TermuxPropertyConstants.DEFAULT_IVALUE_SOFT_KEYBOARD_TOGGLE_BEHAVIOUR
            }

            val rawBackKey = props.getProperty(TermuxPropertyConstants.KEY_BACK_KEY_BEHAVIOUR)
                ?.trim()?.lowercase(Locale.ROOT)
            val backKeyBehaviour = when (rawBackKey) {
                TermuxPropertyConstants.IVALUE_BACK_KEY_BEHAVIOUR_BACK,
                TermuxPropertyConstants.IVALUE_BACK_KEY_BEHAVIOUR_ESCAPE -> rawBackKey
                else -> TermuxPropertyConstants.DEFAULT_IVALUE_BACK_KEY_BEHAVIOUR
            }

            val rawVolumeKeys = props.getProperty(TermuxPropertyConstants.KEY_VOLUME_KEYS_BEHAVIOUR)
                ?.trim()?.lowercase(Locale.ROOT)
            val volumeKeysBehaviour = when (rawVolumeKeys) {
                TermuxPropertyConstants.IVALUE_VOLUME_KEY_BEHAVIOUR_VIRTUAL,
                TermuxPropertyConstants.IVALUE_VOLUME_KEY_BEHAVIOUR_VOLUME -> rawVolumeKeys
                else -> TermuxPropertyConstants.DEFAULT_IVALUE_VOLUME_KEYS_BEHAVIOUR
            }

            return TermuxRuntimePropertiesState(
                cursorStyle = cursorStyle,
                cursorBlinkRate = cursorBlinkRate,
                nightMode = nightMode,
                fullscreen = parseBooleanProperty(props.getProperty(TermuxPropertyConstants.KEY_USE_FULLSCREEN)),
                bellBehaviour = bellBehaviour,
                transcriptRows = transcriptRows,
                onClickUrlOpen = parseBooleanProperty(props.getProperty(TermuxPropertyConstants.KEY_TERMINAL_ONCLICK_URL_OPEN)),
                hideSoftKeyboardOnStartup = parseBooleanProperty(props.getProperty(TermuxPropertyConstants.KEY_HIDE_SOFT_KEYBOARD_ON_STARTUP)),
                enforceCharBasedInput = parseBooleanProperty(props.getProperty(TermuxPropertyConstants.KEY_ENFORCE_CHAR_BASED_INPUT)),
                softKeyboardToggleBehaviour = softKeyboardToggleBehaviour,
                backKeyBehaviour = backKeyBehaviour,
                volumeKeysBehaviour = volumeKeysBehaviour,
                disableHardwareKeyboardShortcuts = parseBooleanProperty(props.getProperty(TermuxPropertyConstants.KEY_DISABLE_HARDWARE_KEYBOARD_SHORTCUTS)),
                ctrlSpaceWorkaround = parseBooleanProperty(props.getProperty(TermuxPropertyConstants.KEY_USE_CTRL_SPACE_WORKAROUND)),
                disableSessionChangeToast = parseBooleanProperty(props.getProperty(TermuxPropertyConstants.KEY_DISABLE_TERMINAL_SESSION_CHANGE_TOAST))
            )
        }

        private fun parseBooleanProperty(rawValue: String?): Boolean {
            return rawValue?.trim()?.equals("true", ignoreCase = true) == true
        }

        fun upsertPropertiesContent(
            existingContent: String,
            updates: Map<String, String?>
        ): String {
            if (updates.isEmpty()) {
                return existingContent
            }

            val normalized = existingContent.replace("\r\n", "\n")
            val lines = if (normalized.isEmpty()) emptyList() else normalized.split('\n')
            val result = ArrayList<String>(lines.size + updates.size)
            val writtenKeys = HashSet<String>(updates.size)

            var inForeignContinuation = false
            var skippingTargetContinuation = false

            for (line in lines) {
                if (skippingTargetContinuation) {
                    skippingTargetContinuation = hasLineContinuation(line)
                    continue
                }
                if (inForeignContinuation) {
                    result += line
                    inForeignContinuation = hasLineContinuation(line)
                    continue
                }

                val propertyKey = extractPropertyKey(line)
                if (propertyKey != null && updates.containsKey(propertyKey)) {
                    val newValue = updates[propertyKey]
                    if (newValue != null && writtenKeys.add(propertyKey)) {
                        result += "$propertyKey = ${ExtraKeysConfigSerializer.escapeForPropertiesValue(newValue)}"
                    }
                    skippingTargetContinuation = hasLineContinuation(line)
                } else {
                    result += line
                    if (propertyKey != null) {
                        inForeignContinuation = hasLineContinuation(line)
                    }
                }
            }

            while (result.isNotEmpty() && result.last().isEmpty()) {
                result.removeAt(result.lastIndex)
            }

            for ((key, value) in updates) {
                if (value != null && !writtenKeys.contains(key)) {
                    result += "$key = ${ExtraKeysConfigSerializer.escapeForPropertiesValue(value)}"
                    writtenKeys.add(key)
                }
            }

            return if (result.isEmpty()) "" else result.joinToString(separator = "\n", postfix = "\n")
        }

        private fun extractPropertyKey(line: String): String? {
            val trimmedStart = line.trimStart()
            if (trimmedStart.isEmpty() || trimmedStart.startsWith("#") || trimmedStart.startsWith("!")) {
                return null
            }
            val separatorIndex = trimmedStart.indexOfFirst { it == '=' || it == ':' || it == ' ' || it == '\t' }
            return if (separatorIndex <= 0) null else trimmedStart.substring(0, separatorIndex).trim()
        }

        private fun hasLineContinuation(line: String): Boolean {
            var backslashes = 0
            var idx = line.length - 1
            while (idx >= 0 && line[idx] == '\\') {
                backslashes++
                idx--
            }
            return backslashes % 2 == 1
        }
    }
}
