package com.termux.app.api.file

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Patterns
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.termux.R
import com.termux.app.TermuxService
import com.termux.app.ui.components.ExpressiveDialogHeader
import com.termux.app.ui.components.ExpressiveDialogSurface
import com.termux.app.ui.theme.TermuxTheme
import com.termux.app.ui.theme.isTermuxDarkThemeActive
import com.termux.app.ui.theme.shouldUseTermuxDarkTheme
import com.termux.shared.android.PackageUtils
import com.termux.shared.data.DataUtils
import com.termux.shared.data.IntentUtils
import com.termux.shared.logger.Logger
import com.termux.shared.net.uri.UriScheme
import com.termux.shared.net.uri.UriUtils
import com.termux.shared.termux.TermuxConstants
import com.termux.shared.termux.TermuxConstants.TERMUX_APP
import com.termux.shared.termux.TermuxConstants.TERMUX_APP.TERMUX_SERVICE
import com.termux.shared.termux.settings.properties.TermuxAppSharedProperties
import com.termux.shared.ui.ExpressiveToastHost
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.regex.Pattern

class FileReceiverActivity : ComponentActivity() {

    private sealed interface DialogState {
        data object None : DialogState
        data class PromptFileName(
            val initialName: String,
            val inputStream: InputStream?
        ) : DialogState
        data class Error(
            val title: String,
            val message: String
        ) : DialogState
    }

    private var dialogState by mutableStateOf<DialogState>(DialogState.None)
    private var isSaving by mutableStateOf(false)
    private var pendingInputStream: InputStream? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val initialDark = isTermuxDarkThemeActive(resources.configuration, this)
        val initialStyle = if (initialDark) {
            SystemBarStyle.dark(Color.TRANSPARENT)
        } else {
            SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        }
        enableEdgeToEdge(statusBarStyle = initialStyle, navigationBarStyle = initialStyle)

        setContent {
            val darkTheme = shouldUseTermuxDarkTheme()
            LaunchedEffect(darkTheme) {
                val style = if (darkTheme) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }

            TermuxTheme(darkTheme = darkTheme) {
                Box(modifier = Modifier.fillMaxSize()) {
                    when (val state = dialogState) {
                        is DialogState.PromptFileName -> {
                            FileReceiveNameDialog(
                                initialFileName = state.initialName,
                                isSaving = isSaving,
                                onEdit = { fileName -> handleEditFile(state.inputStream, fileName) },
                                onOpenDir = { fileName -> handleOpenDirectory(state.inputStream, fileName) },
                                onCancel = { finish() }
                            )
                        }
                        is DialogState.Error -> {
                            FileReceiverErrorDialog(
                                title = state.title,
                                message = state.message,
                                onDismiss = { finish() }
                            )
                        }
                        DialogState.None -> Unit
                    }
                    ExpressiveToastHost()
                }
            }
        }

        handleIncomingIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onDestroy() {
        closePendingStream()
        super.onDestroy()
    }

    private fun closePendingStream() {
        try {
            pendingInputStream?.close()
        } catch (_: IOException) {
        } finally {
            pendingInputStream = null
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) {
            showErrorDialogAndQuit("No intent received.")
            return
        }

        val action = intent.action
        val type = intent.type
        val scheme = intent.scheme

        Logger.logVerbose(LOG_TAG, "Intent Received:\n${IntentUtils.getIntentString(intent)}")

        val sharedTitle = IntentUtils.getStringExtraIfSet(intent, Intent.EXTRA_TITLE, null)

        if (Intent.ACTION_SEND == action && type != null) {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
            @Suppress("DEPRECATION")
            val sharedUri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }

            when {
                sharedUri != null -> handleContentUri(sharedUri, sharedTitle)
                sharedText != null -> {
                    if (isSharedTextAnUrl(sharedText)) {
                        handleUrlAndFinish(sharedText)
                    } else {
                        var subject = IntentUtils.getStringExtraIfSet(intent, Intent.EXTRA_SUBJECT, null)
                        if (subject == null) subject = sharedTitle
                        if (subject != null) subject += ".txt"
                        promptNameAndSave(
                            ByteArrayInputStream(sharedText.toByteArray(StandardCharsets.UTF_8)),
                            subject
                        )
                    }
                }
                else -> showErrorDialogAndQuit("Send action without content - nothing to save.")
            }
        } else {
            val dataUri = intent.data
            if (dataUri == null) {
                showErrorDialogAndQuit("Data uri not passed.")
                return
            }

            when (scheme) {
                UriScheme.SCHEME_CONTENT -> handleContentUri(dataUri, sharedTitle)
                UriScheme.SCHEME_FILE -> {
                    Logger.logVerbose(
                        LOG_TAG,
                        "uri: \"$dataUri\", path: \"${dataUri.path}\", fragment: \"${dataUri.fragment}\""
                    )
                    val path = UriUtils.getUriFilePathWithFragment(dataUri)
                    if (path.isNullOrEmpty()) {
                        showErrorDialogAndQuit("File path from data uri is null, empty or invalid.")
                        return
                    }
                    val file = File(path)
                    if (!isAllowedExternalFileUri(file)) {
                        showErrorDialogAndQuit("Access denied for file URI.")
                        return
                    }
                    try {
                        promptNameAndSave(FileInputStream(file), file.name)
                    } catch (e: FileNotFoundException) {
                        showErrorDialogAndQuit("Cannot open file: ${e.message}.")
                    }
                }
                else -> showErrorDialogAndQuit("Unable to receive any file or URL.")
            }
        }
    }

    private fun isAllowedExternalFileUri(file: File): Boolean {
        return try {
            if (!file.isFile) return false
            val canonicalPath = file.canonicalPath
            val privateRoots = listOf(
                File(applicationInfo.dataDir).canonicalPath,
                File(TermuxConstants.TERMUX_FILES_DIR_PATH).canonicalPath
            )
            for (root in privateRoots) {
                if (canonicalPath == root || canonicalPath.startsWith("$root/")) {
                    return false
                }
            }
            true
        } catch (_: IOException) {
            false
        }
    }

    private fun showErrorDialogAndQuit(message: String) {
        closePendingStream()
        dialogState = DialogState.Error(title = API_TAG, message = message)
    }

    private fun handleContentUri(uri: Uri, subjectFromIntent: String?) {
        Logger.logVerbose(
            LOG_TAG,
            "uri: \"$uri\", path: \"${uri.path}\", fragment: \"${uri.fragment}\""
        )
        lifecycleScope.launch {
            var openedStream: InputStream? = null
            var handedOff = false
            try {
                val (inputStream, attachmentFileName) = withContext(Dispatchers.IO) {
                    var displayName: String? = null
                    val projection = arrayOf(OpenableColumns.DISPLAY_NAME)
                    contentResolver.query(uri, projection, null, null, null)?.use { c ->
                        if (c.moveToFirst()) {
                            val fileNameColumnId = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (fileNameColumnId >= 0) displayName = c.getString(fileNameColumnId)
                        }
                    }
                    if (displayName == null) displayName = subjectFromIntent
                    if (displayName == null) displayName = UriUtils.getUriFileBasename(uri, true)
                    val stream = contentResolver.openInputStream(uri)
                    openedStream = stream
                    stream to displayName
                }
                if (!isFinishing && !isDestroyed) {
                    promptNameAndSave(inputStream, attachmentFileName)
                    handedOff = true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isFinishing && !isDestroyed) {
                    showErrorDialogAndQuit("Unable to handle shared content:\n\n${e.message}")
                }
                Logger.logStackTraceWithMessage(LOG_TAG, "handleContentUri(uri=$uri) failed", e)
            } finally {
                if (!handedOff) {
                    try { openedStream?.close() } catch (_: IOException) {}
                }
            }
        }
    }

    private fun promptNameAndSave(inputStream: InputStream?, attachmentFileName: String?) {
        closePendingStream()
        pendingInputStream = inputStream
        dialogState = DialogState.PromptFileName(
            initialName = sanitizeAttachmentFileName(attachmentFileName) ?: "",
            inputStream = inputStream
        )
    }

    private fun handleEditFile(inputStream: InputStream?, fileName: String) {
        if (isSaving) return
        isSaving = true
        lifecycleScope.launch {
            val (outFile, errMsg) = withContext(Dispatchers.IO) {
                saveStreamInternal(inputStream, fileName)
            }
            isSaving = false
            if (isFinishing || isDestroyed) return@launch
            if (outFile == null) {
                showErrorDialogAndQuit(errMsg ?: "Failed saving file")
                return@launch
            }
            closePendingStream()

            val editorProgramFile = File(EDITOR_PROGRAM)
            if (!editorProgramFile.isFile) {
                showErrorDialogAndQuit(
                    "The following file does not exist:\n\$HOME/bin/termux-file-editor\n\n" +
                        "Create this file as a script or a symlink - it will be called with the received file as only argument."
                )
                return@launch
            }

            editorProgramFile.setExecutable(true)
            val scriptUri = UriUtils.getFileUri(EDITOR_PROGRAM)

            val executeIntent = Intent(TERMUX_SERVICE.ACTION_SERVICE_EXECUTE, scriptUri).apply {
                setClass(this@FileReceiverActivity, TermuxService::class.java)
                putExtra(TERMUX_SERVICE.EXTRA_ARGUMENTS, arrayOf(outFile.absolutePath))
            }
            startService(executeIntent)
            finish()
        }
    }

    private fun handleOpenDirectory(inputStream: InputStream?, fileName: String) {
        if (isSaving) return
        isSaving = true
        lifecycleScope.launch {
            val (outFile, errMsg) = withContext(Dispatchers.IO) {
                saveStreamInternal(inputStream, fileName)
            }
            isSaving = false
            if (isFinishing || isDestroyed) return@launch
            if (outFile == null) {
                showErrorDialogAndQuit(errMsg ?: "Failed saving file")
                return@launch
            }
            closePendingStream()

            val executeIntent = Intent(TERMUX_SERVICE.ACTION_SERVICE_EXECUTE).apply {
                putExtra(TERMUX_SERVICE.EXTRA_WORKDIR, TERMUX_RECEIVEDIR)
                setClass(this@FileReceiverActivity, TermuxService::class.java)
            }
            startService(executeIntent)
            finish()
        }
    }

    fun saveStreamWithName(inStream: InputStream?, attachmentFileName: String?): File? {
        val (outFile, errMsg) = saveStreamInternal(inStream, attachmentFileName)
        if (outFile == null) {
            showErrorDialogAndQuit(errMsg ?: "Error saving file")
            return null
        }
        closePendingStream()
        return outFile
    }

    private fun saveStreamInternal(inStream: InputStream?, attachmentFileName: String?): Pair<File?, String?> {
        val receiveDir = File(TERMUX_RECEIVEDIR)

        val safeName = sanitizeAttachmentFileName(attachmentFileName)
            ?: return null to "File name cannot be null, empty, or contain path traversal"
        if (inStream == null) {
            return null to "Input stream cannot be null"
        }

        if (!receiveDir.isDirectory && !receiveDir.mkdirs()) {
            return null to "Cannot create directory: ${receiveDir.absolutePath}"
        }

        var tmpFile: File? = null
        return try {
            val canonicalReceiveDir = receiveDir.canonicalFile
            val outFile = File(canonicalReceiveDir, safeName).canonicalFile
            if (outFile.parentFile != canonicalReceiveDir) {
                return null to "Invalid file path outside receive directory"
            }
            tmpFile = File.createTempFile(".recv_", ".tmp", canonicalReceiveDir)
            FileOutputStream(tmpFile).use { f ->
                val buffer = ByteArray(64 * 1024)
                var totalBytes = 0L
                var readBytes: Int
                while (inStream.read(buffer).also { readBytes = it } != -1) {
                    if (readBytes == 0) continue
                    totalBytes += readBytes
                    if (totalBytes > MAX_RECEIVE_BYTES) {
                        throw IOException("Received file exceeds maximum allowed size")
                    }
                    f.write(buffer, 0, readBytes)
                }
                f.fd.sync()
            }
            if (!tmpFile.renameTo(outFile)) {
                tmpFile.copyTo(outFile, overwrite = true)
                tmpFile.delete()
            }
            outFile to null
        } catch (e: IOException) {
            tmpFile?.delete()
            Logger.logStackTraceWithMessage(LOG_TAG, "Error saving file", e)
            null to "Error saving file:\n\n$e"
        }
    }

    private fun handleUrlAndFinish(url: String) {
        val urlOpenerProgramFile = File(URL_OPENER_PROGRAM)
        if (!urlOpenerProgramFile.isFile) {
            showErrorDialogAndQuit(
                "The following file does not exist:\n\$HOME/bin/termux-url-opener\n\n" +
                    "Create this file as a script or a symlink - it will be called with the shared URL as the first argument."
            )
            return
        }

        urlOpenerProgramFile.setExecutable(true)
        val urlOpenerProgramUri = UriUtils.getFileUri(URL_OPENER_PROGRAM)

        val executeIntent = Intent(TERMUX_SERVICE.ACTION_SERVICE_EXECUTE, urlOpenerProgramUri).apply {
            setClass(this@FileReceiverActivity, TermuxService::class.java)
            putExtra(TERMUX_SERVICE.EXTRA_ARGUMENTS, arrayOf(url))
        }
        startService(executeIntent)
        finish()
    }

    companion object {
        @JvmField
        val TERMUX_RECEIVEDIR = "${TermuxConstants.TERMUX_FILES_DIR_PATH}/home/downloads"
        @JvmField
        val EDITOR_PROGRAM = "${TermuxConstants.TERMUX_HOME_DIR_PATH}/bin/termux-file-editor"
        @JvmField
        val URL_OPENER_PROGRAM = "${TermuxConstants.TERMUX_HOME_DIR_PATH}/bin/termux-url-opener"

        private val API_TAG = "${TermuxConstants.TERMUX_APP_NAME}FileReceiver"
        private const val LOG_TAG = "FileReceiverActivity"
        private const val MAX_RECEIVE_BYTES = 512L * 1024L * 1024L
        private val MAGNET_PATTERN = Pattern.compile("magnet:\\?xt=urn:btih:.*?")

        @JvmStatic
        fun sanitizeAttachmentFileName(rawName: String?): String? {
            if (rawName.isNullOrEmpty()) return null
            val cleaned = rawName.replace('\u0000', '_').replace('\\', '/')
            val baseName = cleaned.substringAfterLast('/').trim()
            if (baseName.isEmpty() || baseName == "." || baseName == "..") {
                return null
            }
            return baseName
        }

        @JvmStatic
        fun isSharedTextAnUrl(sharedText: String?): Boolean {
            if (sharedText.isNullOrEmpty()) return false
            return Patterns.WEB_URL.matcher(sharedText).matches() ||
                MAGNET_PATTERN.matcher(sharedText).matches()
        }

        /**
         * Update [TERMUX_APP.FILE_SHARE_RECEIVER_ACTIVITY_CLASS_NAME] and
         * [TERMUX_APP.FILE_VIEW_RECEIVER_ACTIVITY_CLASS_NAME] component states.
         */
        @JvmStatic
        fun updateFileReceiverActivityComponentsState(context: Context) {
            Thread({
                val properties = TermuxAppSharedProperties.getProperties()

                val shareState = !properties.isFileShareReceiverDisabled
                Logger.logVerbose(
                    LOG_TAG,
                    "Setting ${TERMUX_APP.FILE_SHARE_RECEIVER_ACTIVITY_CLASS_NAME} component state to $shareState"
                )
                PackageUtils.setComponentState(
                    context,
                    TermuxConstants.TERMUX_PACKAGE_NAME,
                    TERMUX_APP.FILE_SHARE_RECEIVER_ACTIVITY_CLASS_NAME,
                    shareState,
                    null,
                    false,
                    false
                )?.let { Logger.logError(LOG_TAG, it) }

                val viewState = !properties.isFileViewReceiverDisabled
                Logger.logVerbose(
                    LOG_TAG,
                    "Setting ${TERMUX_APP.FILE_VIEW_RECEIVER_ACTIVITY_CLASS_NAME} component state to $viewState"
                )
                PackageUtils.setComponentState(
                    context,
                    TermuxConstants.TERMUX_PACKAGE_NAME,
                    TERMUX_APP.FILE_VIEW_RECEIVER_ACTIVITY_CLASS_NAME,
                    viewState,
                    null,
                    false,
                    false
                )?.let { Logger.logError(LOG_TAG, it) }
            }, "FileReceiverCompState").start()
        }
    }
}

@Composable
private fun FileReceiveNameDialog(
    initialFileName: String,
    isSaving: Boolean,
    onEdit: (String) -> Unit,
    onOpenDir: (String) -> Unit,
    onCancel: () -> Unit
) {
    var fileName by rememberSaveable(initialFileName) { mutableStateOf(initialFileName) }

    ExpressiveDialogSurface(
        onDismiss = onCancel,
        imeAware = true,
        dismissOnClickOutside = false
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(20.dp)
        ) {
            ExpressiveDialogHeader(
                icon = Icons.Default.Download,
                iconTint = MaterialTheme.colorScheme.primary,
                iconContainer = MaterialTheme.colorScheme.primaryContainer,
                title = stringResource(R.string.title_file_received)
            )

            Spacer(modifier = Modifier.height(14.dp))

            OutlinedTextField(
                value = fileName,
                onValueChange = { fileName = it },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                ),
                trailingIcon = {
                    if (fileName.isNotEmpty()) {
                        IconButton(onClick = { fileName = "" }) {
                            Icon(
                                imageVector = Icons.Default.Clear,
                                contentDescription = stringResource(R.string.common_clear),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (!isSaving) onEdit(fileName) }),
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(18.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                TextButton(
                    onClick = onCancel,
                    enabled = !isSaving,
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(text = stringResource(android.R.string.cancel))
                }
                FilledTonalButton(
                    onClick = { onOpenDir(fileName) },
                    enabled = !isSaving,
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(text = stringResource(R.string.action_file_received_open_directory))
                }
                Button(
                    onClick = { onEdit(fileName) },
                    enabled = !isSaving,
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(
                        text = stringResource(R.string.action_file_received_edit),
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun FileReceiverErrorDialog(
    title: String,
    message: String,
    onDismiss: () -> Unit
) {
    ExpressiveDialogSurface(onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(20.dp)
        ) {
            ExpressiveDialogHeader(
                icon = Icons.Default.ErrorOutline,
                iconTint = MaterialTheme.colorScheme.error,
                iconContainer = MaterialTheme.colorScheme.errorContainer,
                title = title
            )

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(18.dp))

            Row(
                horizontalArrangement = Arrangement.End,
                modifier = Modifier.fillMaxWidth()
            ) {
                Button(onClick = onDismiss, shape = RoundedCornerShape(10.dp)) {
                    Text(
                        text = stringResource(android.R.string.ok),
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}
