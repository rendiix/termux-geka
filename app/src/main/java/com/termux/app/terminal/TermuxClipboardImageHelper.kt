package com.termux.app.terminal

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.termux.R
import com.termux.shared.termux.TermuxConstants
import com.termux.shared.ui.TermuxToastBus
import com.termux.shared.ui.ToastTone
import com.termux.terminal.TerminalEmulator
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.Executors

object TermuxClipboardImageHelper {

    private const val MAX_IMAGE_BYTES = 25L * 1024L * 1024L
    private const val PASTE_FILE_PREFIX = "termux-paste-"
    private const val PASTE_FILE_MAX_AGE_MS = 24L * 60L * 60L * 1000L
    private const val PASTE_FILE_MAX_KEEP = 20
    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "TermuxClipboardImage").apply { isDaemon = true }
    }
    private val mainHandler = Handler(Looper.getMainLooper())

    @JvmStatic
    @JvmOverloads
    fun trySaveClipboardImage(
        context: Context,
        tmpDir: File = File(TermuxConstants.TERMUX_TMP_PREFIX_DIR_PATH)
    ): String? {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
        val clip: ClipData = clipboard.primaryClip ?: return null
        if (clip.itemCount <= 0) return null
        val uri = clip.getItemAt(0)?.uri ?: return null
        val mime = resolveImageMimeType(context, clip, uri) ?: return null
        return saveImageUriToTmp(context, uri, mime, tmpDir)
    }

    @JvmStatic
    @JvmOverloads
    fun saveImageUriToTmp(
        context: Context,
        uri: Uri,
        explicitMimeType: String? = null,
        tmpDir: File = File(TermuxConstants.TERMUX_TMP_PREFIX_DIR_PATH)
    ): String? {
        val mime = (explicitMimeType ?: context.contentResolver.getType(uri))?.lowercase(Locale.ROOT)
        if (mime != null && !mime.startsWith("image/")) {
            return null
        }
        val ext = extensionForMime(mime)
        if (!tmpDir.exists() && !tmpDir.mkdirs()) {
            return null
        }
        pruneOldPasteFiles(tmpDir)
        val outFile = File(tmpDir, "termux-paste-${System.currentTimeMillis()}.$ext")
        return try {
            val input = context.contentResolver.openInputStream(uri) ?: return null
            var totalBytes = 0L
            input.use { src ->
                FileOutputStream(outFile).use { dst ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = src.read(buffer)
                        if (read < 0) break
                        totalBytes += read
                        if (totalBytes > MAX_IMAGE_BYTES) {
                            outFile.delete()
                            return null
                        }
                        dst.write(buffer, 0, read)
                    }
                }
            }
            if (totalBytes <= 0L) {
                outFile.delete()
                null
            } else {
                outFile.absolutePath
            }
        } catch (_: Throwable) {
            outFile.delete()
            null
        }
    }

    @JvmStatic
    fun pasteClipboardImageAsync(context: Context, emulator: TerminalEmulator) {
        val appContext = context.applicationContext
        ioExecutor.execute {
            val savedPath = trySaveClipboardImage(appContext) ?: return@execute
            mainHandler.post {
                emulator.paste(savedPath)
                TermuxToastBus.show(
                    appContext.getString(R.string.terminal_clipboard_image_pasted),
                    false,
                    ToastTone.INFO
                )
            }
        }
    }

    @JvmStatic
    fun pasteImageUriAsync(context: Context, uri: Uri, emulator: TerminalEmulator) {
        val appContext = context.applicationContext
        ioExecutor.execute {
            val savedPath = saveImageUriToTmp(appContext, uri) ?: return@execute
            mainHandler.post {
                emulator.paste(savedPath)
                TermuxToastBus.show(
                    appContext.getString(R.string.terminal_clipboard_image_pasted),
                    false,
                    ToastTone.INFO
                )
            }
        }
    }

    internal fun pruneOldPasteFiles(
        tmpDir: File,
        nowMs: Long = System.currentTimeMillis(),
        maxAgeMs: Long = PASTE_FILE_MAX_AGE_MS,
        maxKeep: Int = PASTE_FILE_MAX_KEEP
    ) {
        val candidates = tmpDir.listFiles { file ->
            file.isFile && file.name.startsWith(PASTE_FILE_PREFIX)
        } ?: return

        val surviving = ArrayList<File>(candidates.size)
        for (file in candidates) {
            if (nowMs - file.lastModified() > maxAgeMs) {
                file.delete()
            } else {
                surviving.add(file)
            }
        }
        if (surviving.size > maxKeep) {
            surviving.sortByDescending { it.lastModified() }
            for (i in maxKeep until surviving.size) {
                surviving[i].delete()
            }
        }
    }

    internal fun extensionForMime(mimeType: String?): String {
        val normalized = mimeType?.lowercase(Locale.ROOT)?.substringBefore(';')?.trim()
        return when (normalized) {
            "image/jpeg", "image/jpg" -> "jpg"
            "image/webp" -> "webp"
            "image/gif" -> "gif"
            "image/bmp" -> "bmp"
            else -> "png"
        }
    }

    private fun resolveImageMimeType(context: Context, clip: ClipData, uri: Uri): String? {
        val desc = clip.description
        if (desc != null) {
            for (i in 0 until desc.mimeTypeCount) {
                val m = desc.getMimeType(i)?.lowercase(Locale.ROOT)
                if (m != null && m.startsWith("image/")) {
                    return m
                }
            }
        }
        val resolved = context.contentResolver.getType(uri)?.lowercase(Locale.ROOT)
        return resolved?.takeIf { it.startsWith("image/") }
    }
}
