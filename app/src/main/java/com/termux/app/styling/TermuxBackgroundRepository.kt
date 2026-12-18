package com.termux.app.styling

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import androidx.core.graphics.scale
import com.termux.shared.termux.TermuxConstants
import com.termux.shared.termux.TermuxConstants.TERMUX_APP.TERMUX_ACTIVITY
import com.termux.shared.termux.settings.preferences.TermuxAppSharedPreferences
import com.termux.shared.termux.settings.preferences.TermuxPreferenceConstants.TERMUX_APP
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Persists full-viewport portrait and landscape terminal background pictures and
 * terminal background opacity preference.
 *
 * Background images are stored under `~/.termux/background-portrait.img` and
 * `~/.termux/background-landscape.img` and rendered once behind the entire
 * terminal container (never duplicated per split pane).
 */
class TermuxBackgroundRepository(
    context: Context,
    private val termuxDir: File = TermuxConstants.TERMUX_DATA_HOME_DIR,
    private val sharedPrefs: TermuxAppSharedPreferences? = TermuxAppSharedPreferences.build(context.applicationContext, false)
) {
    private val appContext = context.applicationContext
    private val writeMutex = Mutex()

    fun getBackgroundFile(orientation: BackgroundOrientation): File =
        File(termuxDir, orientation.fileName)

    fun hasBackgroundImage(orientation: BackgroundOrientation): Boolean {
        val file = getBackgroundFile(orientation)
        return file.isFile && file.length() > 0L
    }

    fun hasAnyBackgroundImage(): Boolean =
        hasBackgroundImage(BackgroundOrientation.PORTRAIT) || hasBackgroundImage(BackgroundOrientation.LANDSCAPE)

    fun getOpacityPercent(): Int =
        sharedPrefs?.terminalBackgroundOpacityPercent
            ?: TERMUX_APP.DEFAULT_VALUE_TERMINAL_BACKGROUND_OPACITY

    fun setOpacityPercent(percent: Int, sendReloadBroadcast: Boolean = true): Int {
        val clamped = percent.coerceIn(
            TERMUX_APP.MIN_TERMINAL_BACKGROUND_OPACITY,
            TERMUX_APP.MAX_TERMINAL_BACKGROUND_OPACITY
        )
        sharedPrefs?.setTerminalBackgroundOpacityPercent(clamped)
        TermuxStylingManager.notifyBackgroundChanged()
        if (sendReloadBroadcast) {
            sendBackgroundReloadBroadcast()
        }
        return clamped
    }

    suspend fun loadState(): BackgroundImageState = withContext(Dispatchers.IO) {
        val portraitFile = getBackgroundFile(BackgroundOrientation.PORTRAIT)
        val landscapeFile = getBackgroundFile(BackgroundOrientation.LANDSCAPE)
        val hasPortrait = portraitFile.isFile && portraitFile.length() > 0L
        val hasLandscape = landscapeFile.isFile && landscapeFile.length() > 0L
        BackgroundImageState(
            hasPortraitImage = hasPortrait,
            hasLandscapeImage = hasLandscape,
            portraitVersion = if (hasPortrait) portraitFile.lastModified() xor portraitFile.length() else 0L,
            landscapeVersion = if (hasLandscape) landscapeFile.lastModified() xor landscapeFile.length() else 0L,
            opacityPercent = getOpacityPercent()
        )
    }

    suspend fun loadPreviewBitmap(
        orientation: BackgroundOrientation,
        maxEdgePx: Int = PREVIEW_MAX_EDGE_PX
    ): Bitmap? = withContext(Dispatchers.IO) {
        val file = getBackgroundFile(orientation)
        if (!file.isFile || file.length() <= 0L) return@withContext null
        decodeFileBounded(file, maxEdgePx)
    }

    suspend fun importBackgroundImage(
        uri: Uri,
        orientation: BackgroundOrientation,
        sendReloadBroadcast: Boolean = true
    ): Result<Bitmap> = withContext(Dispatchers.IO + NonCancellable) {
        writeMutex.withLock {
            runCatching {
                val rawBytes = appContext.contentResolver.openInputStream(uri)?.use {
                    readBoundedBytes(it, MAX_INPUT_IMAGE_BYTES)
                } ?: throw IOException("Unable to open selected image")

                if (!isSupportedImageHeader(rawBytes)) {
                    throw IOException("Unsupported or corrupted image file")
                }

                val normalized = decodeAndNormalizeBitmap(rawBytes, MAX_SAVED_EDGE_PX)
                    ?: throw IOException("Unsupported or corrupted image file")

                val encodedBytes = try {
                    encodeNormalizedBitmap(normalized)
                } catch (t: Throwable) {
                    normalized.recycle()
                    throw t
                }

                ensureTermuxDir()
                val targetFile = getBackgroundFile(orientation)
                try {
                    writeAtomicBytes(targetFile, encodedBytes)
                } catch (t: Throwable) {
                    normalized.recycle()
                    throw t
                }

                val preview = createBoundedPreviewCopy(normalized, PREVIEW_MAX_EDGE_PX)
                if (preview !== normalized) {
                    normalized.recycle()
                }

                TermuxStylingManager.notifyBackgroundImageChanged()
                if (sendReloadBroadcast) {
                    sendBackgroundReloadBroadcast()
                }
                preview
            }
        }
    }

    suspend fun clearBackgroundImage(
        orientation: BackgroundOrientation,
        sendReloadBroadcast: Boolean = true
    ): Result<Unit> = withContext(Dispatchers.IO + NonCancellable) {
        writeMutex.withLock {
            runCatching {
                val file = getBackgroundFile(orientation)
                if (file.exists() && !file.delete()) {
                    throw IOException("Cannot remove ${file.name}")
                }
                TermuxStylingManager.notifyBackgroundImageChanged()
                if (sendReloadBroadcast) {
                    sendBackgroundReloadBroadcast()
                }
            }
        }
    }

    suspend fun resetBackgroundToDefaults(
        sendReloadBroadcast: Boolean = true
    ): Result<Unit> = withContext(Dispatchers.IO + NonCancellable) {
        writeMutex.withLock {
            runCatching {
                for (orientation in BackgroundOrientation.entries) {
                    val file = getBackgroundFile(orientation)
                    if (file.exists() && !file.delete()) {
                        throw IOException("Cannot remove ${file.name}")
                    }
                }
                sharedPrefs?.setTerminalBackgroundOpacityPercent(TERMUX_APP.DEFAULT_VALUE_TERMINAL_BACKGROUND_OPACITY)
                TermuxStylingManager.notifyBackgroundImageChanged()
                if (sendReloadBroadcast) {
                    sendBackgroundReloadBroadcast()
                }
            }
        }
    }

    private fun ensureTermuxDir() {
        if (!termuxDir.exists() && !termuxDir.mkdirs()) {
            throw IOException("Cannot create styling directory: ${termuxDir.absolutePath}")
        }
    }

    private fun readBoundedBytes(input: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buf)
            if (read < 0) break
            total += read
            if (total > maxBytes) {
                throw IOException("Image exceeds maximum allowed size (${maxBytes / (1024 * 1024)} MB)")
            }
            out.write(buf, 0, read)
        }
        return out.toByteArray()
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
    internal fun sendBackgroundReloadBroadcast() {
        val intent = Intent(TERMUX_ACTIVITY.ACTION_RELOAD_STYLE).apply {
            setPackage(appContext.packageName)
            putExtra(TERMUX_ACTIVITY.EXTRA_RELOAD_STYLE, TermuxStylingManager.STYLE_TARGET_BACKGROUND)
            putExtra(TERMUX_ACTIVITY.EXTRA_RECREATE_ACTIVITY, false)
        }
        appContext.sendBroadcast(intent)
    }

    companion object {
        const val PORTRAIT_FILE_NAME = "background-portrait.img"
        const val LANDSCAPE_FILE_NAME = "background-landscape.img"

        private const val MAX_INPUT_IMAGE_BYTES = 25 * 1024 * 1024
        private const val MAX_SAVED_EDGE_PX = 2560
        const val PREVIEW_MAX_EDGE_PX = 720
        private const val JPEG_QUALITY = 92

        @JvmStatic
        fun resolveBackgroundFile(termuxDir: File, isLandscape: Boolean): File? {
            val primary = File(
                termuxDir,
                if (isLandscape) BackgroundOrientation.LANDSCAPE.fileName else BackgroundOrientation.PORTRAIT.fileName
            )
            if (primary.isFile && primary.length() > 0L) {
                return primary
            }
            val fallback = File(
                termuxDir,
                if (isLandscape) BackgroundOrientation.PORTRAIT.fileName else BackgroundOrientation.LANDSCAPE.fileName
            )
            if (fallback.isFile && fallback.length() > 0L) {
                return fallback
            }
            return null
        }

        @JvmStatic
        fun resolveEffectiveAlpha(opacityPercent: Int, hasActiveBackgroundImage: Boolean): Int {
            if (!hasActiveBackgroundImage) return 255
            val clamped = opacityPercent.coerceIn(
                TERMUX_APP.MIN_TERMINAL_BACKGROUND_OPACITY,
                TERMUX_APP.MAX_TERMINAL_BACKGROUND_OPACITY
            )
            return (clamped * 255f / 100f).roundToInt().coerceIn(0, 255)
        }

        @JvmStatic
        fun computeInSampleSize(width: Int, height: Int, maxEdgePx: Int): Int {
            if (width <= 0 || height <= 0 || maxEdgePx <= 0) return 1
            var sample = 1
            var curW = width
            var curH = height
            while (max(curW, curH) > maxEdgePx * 2) {
                sample *= 2
                curW /= 2
                curH /= 2
            }
            return sample.coerceAtLeast(1)
        }

        @JvmStatic
        fun decodeFileBounded(file: File, maxEdgePx: Int): Bitmap? {
            if (!file.isFile || file.length() <= 0L) return null
            return try {
                val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, boundsOpts)
                if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) {
                    return null
                }
                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = computeInSampleSize(boundsOpts.outWidth, boundsOpts.outHeight, maxEdgePx)
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val decoded = BitmapFactory.decodeFile(file.absolutePath, decodeOpts) ?: return null
                downscaleIfNeeded(decoded, maxEdgePx)
            } catch (_: OutOfMemoryError) {
                null
            } catch (_: Exception) {
                null
            }
        }

        @JvmStatic
        fun isSupportedImageHeader(bytes: ByteArray): Boolean {
            if (bytes.size < 12) return false
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            val b2 = bytes[2].toInt() and 0xFF
            val b3 = bytes[3].toInt() and 0xFF
            // PNG: 89 50 4E 47 0D 0A 1A 0A
            if (b0 == 0x89 && b1 == 0x50 && b2 == 0x4E && b3 == 0x47
                && (bytes[4].toInt() and 0xFF) == 0x0D
                && (bytes[5].toInt() and 0xFF) == 0x0A
                && (bytes[6].toInt() and 0xFF) == 0x1A
                && (bytes[7].toInt() and 0xFF) == 0x0A
            ) return true
            // JPEG: FF D8 FF
            if (b0 == 0xFF && b1 == 0xD8 && b2 == 0xFF) return true
            // WEBP: RIFF....WEBP
            if (b0 == 0x52 && b1 == 0x49 && b2 == 0x46 && b3 == 0x46
                && (bytes[8].toInt() and 0xFF) == 0x57
                && (bytes[9].toInt() and 0xFF) == 0x45
                && (bytes[10].toInt() and 0xFF) == 0x42
                && (bytes[11].toInt() and 0xFF) == 0x50
            ) return true
            // GIF: GIF87a / GIF89a
            if (b0 == 0x47 && b1 == 0x49 && b2 == 0x46 && b3 == 0x38
                && ((bytes[4].toInt() and 0xFF) == 0x37 || (bytes[4].toInt() and 0xFF) == 0x39)
                && (bytes[5].toInt() and 0xFF) == 0x61
            ) return true
            // BMP: BM
            if (b0 == 0x42 && b1 == 0x4D) return true
            // ISO BMFF (HEIC / HEIF / AVIF): ....ftyp
            if ((bytes[4].toInt() and 0xFF) == 0x66
                && (bytes[5].toInt() and 0xFF) == 0x74
                && (bytes[6].toInt() and 0xFF) == 0x79
                && (bytes[7].toInt() and 0xFF) == 0x70
            ) return true
            return false
        }

        @JvmStatic
        fun decodeAndNormalizeBitmap(rawBytes: ByteArray, maxEdgePx: Int = MAX_SAVED_EDGE_PX): Bitmap? {
            if (rawBytes.isEmpty()) return null
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, boundsOpts)
            if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) {
                return null
            }

            val exifOrientation = runCatching {
                ExifInterface(ByteArrayInputStream(rawBytes)).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = computeInSampleSize(boundsOpts.outWidth, boundsOpts.outHeight, maxEdgePx)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = try {
                BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
            } catch (_: OutOfMemoryError) {
                null
            } ?: return null

            val oriented = applyExifTransform(decoded, exifOrientation)
            if (oriented !== decoded) {
                decoded.recycle()
            }
            return downscaleIfNeeded(oriented, maxEdgePx)
        }

        @JvmStatic
        internal fun applyExifTransform(bitmap: Bitmap, orientation: Int): Bitmap {
            val matrix = Matrix()
            when (orientation) {
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
                ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
                    matrix.setRotate(180f)
                    matrix.postScale(-1f, 1f)
                }
                ExifInterface.ORIENTATION_TRANSPOSE -> {
                    matrix.setRotate(90f)
                    matrix.postScale(-1f, 1f)
                }
                ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
                ExifInterface.ORIENTATION_TRANSVERSE -> {
                    matrix.setRotate(-90f)
                    matrix.postScale(-1f, 1f)
                }
                ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(270f)
                else -> return bitmap
            }
            return try {
                Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            } catch (_: OutOfMemoryError) {
                bitmap
            }
        }

        private fun downscaleIfNeeded(bitmap: Bitmap, maxEdgePx: Int): Bitmap {
            val maxDim = max(bitmap.width, bitmap.height)
            if (maxEdgePx <= 0 || maxDim <= maxEdgePx) return bitmap
            val scale = maxEdgePx.toFloat() / maxDim.toFloat()
            val targetW = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
            val targetH = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
            return try {
                val scaled = bitmap.scale(targetW, targetH)
                if (scaled !== bitmap) {
                    bitmap.recycle()
                }
                scaled
            } catch (_: OutOfMemoryError) {
                bitmap
            }
        }

        private fun createBoundedPreviewCopy(source: Bitmap, maxEdgePx: Int): Bitmap {
            val maxDim = max(source.width, source.height)
            if (maxEdgePx <= 0 || maxDim <= maxEdgePx) return source
            val scale = maxEdgePx.toFloat() / maxDim.toFloat()
            val targetW = (source.width * scale).roundToInt().coerceAtLeast(1)
            val targetH = (source.height * scale).roundToInt().coerceAtLeast(1)
            return try {
                source.scale(targetW, targetH)
            } catch (_: OutOfMemoryError) {
                source
            }
        }

        private fun encodeNormalizedBitmap(bitmap: Bitmap): ByteArray {
            val out = ByteArrayOutputStream()
            val format = if (bitmap.hasAlpha()) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
            val quality = if (format == Bitmap.CompressFormat.PNG) 100 else JPEG_QUALITY
            if (!bitmap.compress(format, quality, out)) {
                throw IOException("Failed to encode background image")
            }
            return out.toByteArray()
        }
    }
}
