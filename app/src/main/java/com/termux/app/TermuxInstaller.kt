package com.termux.app

import android.app.Activity
import android.content.Context
import android.os.Build
import android.os.Environment
import android.system.Os
import com.termux.R
import com.termux.shared.android.PackageUtils
import com.termux.shared.errors.Error
import com.termux.shared.file.FileUtils
import com.termux.shared.interact.MessageDialogUtils
import com.termux.shared.logger.Logger
import com.termux.shared.markdown.MarkdownUtils
import com.termux.shared.termux.TermuxConstants
import com.termux.shared.termux.TermuxConstants.TERMUX_PREFIX_DIR
import com.termux.shared.termux.TermuxConstants.TERMUX_PREFIX_DIR_PATH
import com.termux.shared.termux.TermuxConstants.TERMUX_STAGING_PREFIX_DIR
import com.termux.shared.termux.TermuxConstants.TERMUX_STAGING_PREFIX_DIR_PATH
import com.termux.shared.termux.TermuxUtils
import com.termux.shared.termux.crash.TermuxCrashUtils
import com.termux.shared.termux.file.TermuxFileUtils
import com.termux.shared.termux.shell.command.environment.TermuxShellEnvironment
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import kotlin.system.exitProcess

/**
 * Install the Termux bootstrap packages if necessary by following the below steps:
 * (1) If $PREFIX already exists and is non-empty, run [whenDone].
 * (2) Show a Material 3 Expressive Compose progress dialog via [TerminalUiOverlayBridge].
 * (3) Clear $STAGING_PREFIX, extract the bootstrap zip, create symlinks, and move into $PREFIX.
 */
internal object TermuxInstaller {

    private const val LOG_TAG = "TermuxInstaller"

    @JvmStatic
    fun setupBootstrapIfNeeded(activity: Activity, whenDone: Runnable) {
        val filesDirectoryAccessibleError = TermuxFileUtils.isTermuxFilesDirectoryAccessible(activity, true, true)
        val isFilesDirectoryAccessible = filesDirectoryAccessibleError == null

        // Termux can only be run as the primary user (device owner) since only that
        // account has the expected file system paths.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && !PackageUtils.isCurrentUserThePrimaryUser(activity)) {
            val bootstrapErrorMessage = activity.getString(
                R.string.bootstrap_error_not_primary_user_message,
                MarkdownUtils.getMarkdownCodeForString(TERMUX_PREFIX_DIR_PATH, false)
            )
            Logger.logError(LOG_TAG, "isFilesDirectoryAccessible: $isFilesDirectoryAccessible")
            Logger.logError(LOG_TAG, bootstrapErrorMessage)
            sendBootstrapCrashReportNotification(activity, bootstrapErrorMessage)
            showFatalBootstrapError(
                activity = activity,
                title = activity.getString(R.string.bootstrap_error_title),
                message = bootstrapErrorMessage,
                exitAppOnDismiss = true
            )
            return
        }

        if (!isFilesDirectoryAccessible) {
            var bootstrapErrorMessage = Error.getMinimalErrorString(filesDirectoryAccessibleError)
            @Suppress("SdCardPath")
            if (PackageUtils.isAppInstalledOnExternalStorage(activity) &&
                TermuxConstants.TERMUX_FILES_DIR_PATH != activity.filesDir.absolutePath.replace(Regex("^/data/user/0/"), "/data/data/")
            ) {
                bootstrapErrorMessage += "\n\n" + activity.getString(
                    R.string.bootstrap_error_installed_on_portable_sd,
                    MarkdownUtils.getMarkdownCodeForString(TERMUX_PREFIX_DIR_PATH, false)
                )
            }

            Logger.logError(LOG_TAG, bootstrapErrorMessage)
            sendBootstrapCrashReportNotification(activity, bootstrapErrorMessage)
            showFatalBootstrapError(
                activity = activity,
                title = activity.getString(R.string.bootstrap_error_title),
                message = bootstrapErrorMessage,
                exitAppOnDismiss = false
            )
            return
        }

        // If prefix directory exists, even if it's a symlink to a valid directory and symlink is not broken/dangling
        if (FileUtils.directoryFileExists(TERMUX_PREFIX_DIR_PATH, true)) {
            if (TermuxFileUtils.isTermuxPrefixDirectoryEmpty()) {
                Logger.logInfo(LOG_TAG, "The termux prefix directory \"$TERMUX_PREFIX_DIR_PATH\" exists but is empty or only contains specific unimportant files.")
            } else {
                whenDone.run()
                return
            }
        } else if (FileUtils.fileExists(TERMUX_PREFIX_DIR_PATH, false)) {
            Logger.logInfo(LOG_TAG, "The termux prefix directory \"$TERMUX_PREFIX_DIR_PATH\" does not exist but another file exists at its destination.")
        }

        val bridge = (activity as? TermuxActivity)?.terminalUiOverlayBridge
        bridge?.showBootstrapProgress(activity.getString(R.string.bootstrap_installer_body))

        Thread({
            var installSucceeded = false
            try {
                Logger.logInfo(LOG_TAG, "Installing ${TermuxConstants.TERMUX_APP_NAME} bootstrap packages.")

                var error = FileUtils.deleteFile("termux prefix staging directory", TERMUX_STAGING_PREFIX_DIR_PATH, true)
                if (error != null) {
                    showBootstrapErrorDialog(activity, whenDone, Error.getErrorMarkdownString(error))
                    return@Thread
                }

                error = FileUtils.deleteFile("termux prefix directory", TERMUX_PREFIX_DIR_PATH, true)
                if (error != null) {
                    showBootstrapErrorDialog(activity, whenDone, Error.getErrorMarkdownString(error))
                    return@Thread
                }

                error = TermuxFileUtils.isTermuxPrefixStagingDirectoryAccessible(true, true)
                if (error != null) {
                    showBootstrapErrorDialog(activity, whenDone, Error.getErrorMarkdownString(error))
                    return@Thread
                }

                error = TermuxFileUtils.isTermuxPrefixDirectoryAccessible(true, true)
                if (error != null) {
                    showBootstrapErrorDialog(activity, whenDone, Error.getErrorMarkdownString(error))
                    return@Thread
                }

                Logger.logInfo(LOG_TAG, "Extracting bootstrap zip to prefix staging directory \"$TERMUX_STAGING_PREFIX_DIR_PATH\".")

                val buffer = ByteArray(64 * 1024)
                val stagingPrefixSlash = "$TERMUX_STAGING_PREFIX_DIR_PATH/"
                val symlinks = ArrayList<Pair<String, String>>(64)
                val zipBytes = loadZipBytes()

                ZipInputStream(ByteArrayInputStream(zipBytes)).use { zipInput ->
                    var zipEntry: ZipEntry?
                    while (zipInput.nextEntry.also { zipEntry = it } != null) {
                        val entry = zipEntry ?: break
                        val zipEntryName = entry.name
                        if (zipEntryName == "SYMLINKS.txt") {
                            val symlinksReader = BufferedReader(InputStreamReader(zipInput), 8192)
                            var line: String?
                            while (symlinksReader.readLine().also { line = it } != null) {
                                val currentLine = line ?: continue
                                val sep = currentLine.indexOf('←')
                                if (sep < 0 || currentLine.indexOf('←', sep + 1) >= 0) {
                                    throw RuntimeException("Malformed symlink line: $currentLine")
                                }
                                val oldPath = currentLine.substring(0, sep)
                                val newPath = stagingPrefixSlash + currentLine.substring(sep + 1)
                                symlinks.add(oldPath to newPath)

                                error = ensureDirectoryExists(File(newPath).parentFile)
                                if (error != null) {
                                    showBootstrapErrorDialog(activity, whenDone, Error.getErrorMarkdownString(error))
                                    return@Thread
                                }
                            }
                        } else {
                            val targetFile = File(TERMUX_STAGING_PREFIX_DIR_PATH, zipEntryName)
                            val isDirectory = entry.isDirectory

                            error = ensureDirectoryExists(if (isDirectory) targetFile else targetFile.parentFile)
                            if (error != null) {
                                showBootstrapErrorDialog(activity, whenDone, Error.getErrorMarkdownString(error))
                                return@Thread
                            }

                            if (!isDirectory) {
                                BufferedOutputStream(FileOutputStream(targetFile), buffer.size).use { outStream ->
                                    var readBytes: Int
                                    while (zipInput.read(buffer).also { readBytes = it } != -1) {
                                        outStream.write(buffer, 0, readBytes)
                                    }
                                }
                                if (zipEntryName.startsWith("bin/") ||
                                    zipEntryName.startsWith("libexec") ||
                                    zipEntryName.startsWith("lib/apt/apt-helper") ||
                                    zipEntryName.startsWith("lib/apt/methods")
                                ) {
                                    Os.chmod(targetFile.absolutePath, 448) // 0700
                                }
                            }
                        }
                    }
                }

                if (symlinks.isEmpty()) {
                    throw RuntimeException("No SYMLINKS.txt encountered")
                }
                for ((target, linkPath) in symlinks) {
                    Os.symlink(target, linkPath)
                }

                Logger.logInfo(LOG_TAG, "Moving termux prefix staging to prefix directory.")

                if (!TERMUX_STAGING_PREFIX_DIR.renameTo(TERMUX_PREFIX_DIR)) {
                    throw RuntimeException("Moving termux prefix staging to prefix directory failed")
                }

                Logger.logInfo(LOG_TAG, "Bootstrap packages installed successfully.")

                // Recreate env file since termux prefix was wiped earlier
                TermuxShellEnvironment.writeEnvironmentToFile(activity)

                // Apply default theme, extra keys, standalone Zsh/P10k assets, and default shell
                runCatching {
                    TermuxPreconfigInstaller.applyDefaultsIfNeeded(activity)
                }.onFailure { e ->
                    Logger.logStackTraceWithMessage(LOG_TAG, "Failed to apply default pre-configuration", e)
                }

                installSucceeded = true
                activity.runOnUiThread {
                    bridge?.dismissBootstrapProgress()
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    whenDone.run()
                }
            } catch (e: Exception) {
                showBootstrapErrorDialog(
                    activity,
                    whenDone,
                    Logger.getStackTracesMarkdownString(null, Logger.getStackTracesStringArray(e))
                )
            } finally {
                if (!installSucceeded) {
                    activity.runOnUiThread {
                        bridge?.dismissBootstrapProgress()
                    }
                }
            }
        }, "TermuxBootstrapInstall").start()
    }

    private fun showFatalBootstrapError(
        activity: Activity,
        title: String,
        message: String,
        exitAppOnDismiss: Boolean
    ) {
        val bridge = (activity as? TermuxActivity)?.terminalUiOverlayBridge
        if (bridge != null) {
            bridge.showBootstrapError(
                title = title,
                message = message,
                canRetry = false,
                onRetry = null,
                onAbort = {
                    if (exitAppOnDismiss) {
                        exitProcess(0)
                    }
                }
            )
        } else {
            if (exitAppOnDismiss) {
                MessageDialogUtils.exitAppWithErrorMessage(activity, title, message)
            } else {
                MessageDialogUtils.showMessage(activity, title, message, null)
            }
        }
    }

    @JvmStatic
    fun showBootstrapErrorDialog(activity: Activity, whenDone: Runnable, message: String) {
        Logger.logErrorExtended(LOG_TAG, "Bootstrap Error:\n$message")

        // Send a notification with the exception so that the user knows why bootstrap setup failed
        sendBootstrapCrashReportNotification(activity, message)

        activity.runOnUiThread {
            if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
            val title = activity.getString(R.string.bootstrap_error_title)
            val body = activity.getString(R.string.bootstrap_error_body)
            val bridge = (activity as? TermuxActivity)?.terminalUiOverlayBridge
            if (bridge != null) {
                bridge.showBootstrapError(
                    title = title,
                    message = body,
                    canRetry = true,
                    onRetry = {
                        setupBootstrapIfNeeded(activity, whenDone)
                    },
                    onAbort = { activity.finish() }
                )
            } else {
                MessageDialogUtils.showMessage(
                    activity,
                    title,
                    body,
                    activity.getString(R.string.bootstrap_error_try_again),
                    { d, _ ->
                        d.dismiss()
                        setupBootstrapIfNeeded(activity, whenDone)
                    },
                    activity.getString(R.string.bootstrap_error_abort),
                    { d, _ ->
                        d.dismiss()
                        activity.finish()
                    },
                    null
                )
            }
        }
    }

    private fun sendBootstrapCrashReportNotification(activity: Activity, message: String) {
        val title = "${TermuxConstants.TERMUX_APP_NAME} Bootstrap Error"

        // Add info of all installed Termux plugin apps as well since their target sdk or installation
        // on external/portable sd card can affect Termux app files directory access or exec.
        TermuxCrashUtils.sendCrashReportNotification(
            activity,
            LOG_TAG,
            title,
            null,
            "## $title\n\n$message\n\n${TermuxUtils.getTermuxDebugMarkdownString(activity)}",
            true,
            false,
            TermuxUtils.AppInfoMode.TERMUX_AND_PLUGIN_PACKAGES,
            true
        )
    }

    @JvmStatic
    fun setupStorageSymlinks(context: Context) {
        val logTag = "termux-storage"
        val title = "${TermuxConstants.TERMUX_APP_NAME} Setup Storage Error"

        Logger.logInfo(logTag, "Setting up storage symlinks.")

        Thread({
            try {
                val storageDir = TermuxConstants.TERMUX_STORAGE_HOME_DIR
                val error = FileUtils.clearDirectory("~/storage", storageDir.absolutePath)
                if (error != null) {
                    Logger.logErrorAndShowToast(context, logTag, error.message)
                    Logger.logErrorExtended(logTag, "Setup Storage Error\n$error")
                    TermuxCrashUtils.sendCrashReportNotification(
                        context,
                        logTag,
                        title,
                        null,
                        "## $title\n\n${Error.getErrorMarkdownString(error)}",
                        true,
                        false,
                        TermuxUtils.AppInfoMode.TERMUX_PACKAGE,
                        true
                    )
                    return@Thread
                }

                @Suppress("DEPRECATION")
                val sharedDir = Environment.getExternalStorageDirectory()
                Logger.logInfo(
                    logTag,
                    "Setting up storage symlinks at ~/storage/shared, ~/storage/downloads, ~/storage/dcim, ~/storage/pictures, ~/storage/music and ~/storage/movies for directories in \"${sharedDir.absolutePath}\"."
                )

                Os.symlink(sharedDir.absolutePath, File(storageDir, "shared").absolutePath)

                @Suppress("DEPRECATION")
                val publicDirs = listOf(
                    Environment.DIRECTORY_DOCUMENTS to "documents",
                    Environment.DIRECTORY_DOWNLOADS to "downloads",
                    Environment.DIRECTORY_DCIM to "dcim",
                    Environment.DIRECTORY_PICTURES to "pictures",
                    Environment.DIRECTORY_MUSIC to "music",
                    Environment.DIRECTORY_MOVIES to "movies",
                    Environment.DIRECTORY_PODCASTS to "podcasts"
                )
                for ((envType, linkName) in publicDirs) {
                    val dir = Environment.getExternalStoragePublicDirectory(envType)
                    Os.symlink(dir.absolutePath, File(storageDir, linkName).absolutePath)
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    @Suppress("DEPRECATION")
                    val audiobooksDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_AUDIOBOOKS)
                    Os.symlink(audiobooksDir.absolutePath, File(storageDir, "audiobooks").absolutePath)
                }

                // Create "Android/data/com.termux" symlinks
                context.getExternalFilesDirs(null)?.forEachIndexed { i, dir ->
                    if (dir != null) {
                        val symlinkName = "external-$i"
                        Logger.logInfo(logTag, "Setting up storage symlinks at ~/storage/$symlinkName for \"${dir.absolutePath}\".")
                        Os.symlink(dir.absolutePath, File(storageDir, symlinkName).absolutePath)
                    }
                }

                // Create "Android/media/com.termux" symlinks (getExternalMediaDirs remains required for ~/storage/media-* links)
                @Suppress("DEPRECATION")
                val externalMediaDirs = context.getExternalMediaDirs()
                externalMediaDirs?.forEachIndexed { i, dir ->
                    if (dir != null) {
                        val symlinkName = "media-$i"
                        Logger.logInfo(logTag, "Setting up storage symlinks at ~/storage/$symlinkName for \"${dir.absolutePath}\".")
                        Os.symlink(dir.absolutePath, File(storageDir, symlinkName).absolutePath)
                    }
                }

                Logger.logInfo(logTag, "Storage symlinks created successfully.")
            } catch (e: Exception) {
                Logger.logErrorAndShowToast(context, logTag, e.message)
                Logger.logStackTraceWithMessage(logTag, "Setup Storage Error: Error setting up link", e)
                TermuxCrashUtils.sendCrashReportNotification(
                    context,
                    logTag,
                    title,
                    null,
                    "## $title\n\n${Logger.getStackTracesMarkdownString(null, Logger.getStackTracesStringArray(e))}",
                    true,
                    false,
                    TermuxUtils.AppInfoMode.TERMUX_PACKAGE,
                    true
                )
            }
        }, "TermuxStorageSymlinks").start()
    }

    private fun ensureDirectoryExists(directory: File?): Error? {
        if (directory == null) return null
        return FileUtils.createDirectoryFile(directory.absolutePath)
    }

    @JvmStatic
    fun loadZipBytes(): ByteArray {
        // Only load the shared library when necessary to save memory usage.
        System.loadLibrary("termux-bootstrap")
        return getZip()
    }

    @JvmStatic
    external fun getZip(): ByteArray
}
