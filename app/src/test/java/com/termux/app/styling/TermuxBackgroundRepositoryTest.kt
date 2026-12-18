package com.termux.app.styling

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.ExifInterface
import android.net.Uri
import com.termux.app.settings.TermuxConfigBackupManager
import com.termux.shared.termux.settings.preferences.TermuxAppSharedPreferences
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
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets

@RunWith(RobolectricTestRunner::class)
class TermuxBackgroundRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var termuxDir: File
    private lateinit var prefs: TermuxAppSharedPreferences
    private lateinit var repository: TermuxBackgroundRepository

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        termuxDir = tempFolder.newFolder(".termux")
        prefs = TermuxAppSharedPreferences.build(context, false)!!
        prefs.setTerminalBackgroundOpacityPercent(100)
        repository = TermuxBackgroundRepository(context, termuxDir, prefs)
    }

    private fun createTempPngFile(name: String, width: Int, height: Int, color: Int): File {
        val file = tempFolder.newFile(name)
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(color)
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        bmp.recycle()
        return file
    }

    @Test
    fun resolveBackgroundFile_switchesByOrientationAndFallsBackCleanly() {
        assertNull(TermuxBackgroundRepository.resolveBackgroundFile(termuxDir, isLandscape = false))
        assertNull(TermuxBackgroundRepository.resolveBackgroundFile(termuxDir, isLandscape = true))

        val portraitFile = File(termuxDir, BackgroundOrientation.PORTRAIT.fileName)
        val landscapeFile = File(termuxDir, BackgroundOrientation.LANDSCAPE.fileName)

        // 0-byte files must be ignored
        portraitFile.writeBytes(ByteArray(0))
        assertNull(TermuxBackgroundRepository.resolveBackgroundFile(termuxDir, isLandscape = false))

        // Portrait only -> portrait in portrait mode, portrait fallback in landscape mode
        portraitFile.writeBytes(byteArrayOf(1, 2, 3, 4))
        assertEquals(portraitFile, TermuxBackgroundRepository.resolveBackgroundFile(termuxDir, isLandscape = false))
        assertEquals(portraitFile, TermuxBackgroundRepository.resolveBackgroundFile(termuxDir, isLandscape = true))

        // Both set -> exact orientation match
        landscapeFile.writeBytes(byteArrayOf(5, 6, 7, 8))
        assertEquals(portraitFile, TermuxBackgroundRepository.resolveBackgroundFile(termuxDir, isLandscape = false))
        assertEquals(landscapeFile, TermuxBackgroundRepository.resolveBackgroundFile(termuxDir, isLandscape = true))

        // Landscape only -> landscape in landscape mode, landscape fallback in portrait mode
        portraitFile.delete()
        assertEquals(landscapeFile, TermuxBackgroundRepository.resolveBackgroundFile(termuxDir, isLandscape = false))
        assertEquals(landscapeFile, TermuxBackgroundRepository.resolveBackgroundFile(termuxDir, isLandscape = true))
    }

    @Test
    fun resolveEffectiveAlpha_clampsAndStaysOpaqueWithoutActiveImage() {
        assertEquals(255, TermuxBackgroundRepository.resolveEffectiveAlpha(0, hasActiveBackgroundImage = false))
        assertEquals(255, TermuxBackgroundRepository.resolveEffectiveAlpha(50, hasActiveBackgroundImage = false))
        assertEquals(0, TermuxBackgroundRepository.resolveEffectiveAlpha(0, hasActiveBackgroundImage = true))
        assertEquals(128, TermuxBackgroundRepository.resolveEffectiveAlpha(50, hasActiveBackgroundImage = true))
        assertEquals(191, TermuxBackgroundRepository.resolveEffectiveAlpha(75, hasActiveBackgroundImage = true))
        assertEquals(255, TermuxBackgroundRepository.resolveEffectiveAlpha(100, hasActiveBackgroundImage = true))
        assertEquals(0, TermuxBackgroundRepository.resolveEffectiveAlpha(-20, hasActiveBackgroundImage = true))
        assertEquals(255, TermuxBackgroundRepository.resolveEffectiveAlpha(150, hasActiveBackgroundImage = true))
    }

    @Test
    fun isSupportedImageHeader_validatesCommonImageFormatsAndRejectsGarbage() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13)
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 16, 0x4A, 0x46, 0x49, 0x46, 0, 1)
        val webp = "RIFF\u0020\u0000\u0000\u0000WEBP".toByteArray(StandardCharsets.ISO_8859_1)
        val gif = "GIF89a\u0001\u0000\u0001\u0000\u0000\u0000".toByteArray(StandardCharsets.ISO_8859_1)
        val bmp = "BM\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000".toByteArray(StandardCharsets.ISO_8859_1)
        val heif = "\u0000\u0000\u0000\u0018ftypheic".toByteArray(StandardCharsets.ISO_8859_1)

        assertTrue(TermuxBackgroundRepository.isSupportedImageHeader(png))
        assertTrue(TermuxBackgroundRepository.isSupportedImageHeader(jpeg))
        assertTrue(TermuxBackgroundRepository.isSupportedImageHeader(webp))
        assertTrue(TermuxBackgroundRepository.isSupportedImageHeader(gif))
        assertTrue(TermuxBackgroundRepository.isSupportedImageHeader(bmp))
        assertTrue(TermuxBackgroundRepository.isSupportedImageHeader(heif))

        assertFalse(TermuxBackgroundRepository.isSupportedImageHeader(ByteArray(0)))
        assertFalse(TermuxBackgroundRepository.isSupportedImageHeader(byteArrayOf(1, 2, 3)))
        assertFalse(TermuxBackgroundRepository.isSupportedImageHeader("not an image file!".toByteArray(StandardCharsets.UTF_8)))
    }

    @Test
    fun computeInSampleSize_handlesNormalOversizedAndEdgeDimensions() {
        assertEquals(1, TermuxBackgroundRepository.computeInSampleSize(1080, 1920, 2560))
        assertEquals(1, TermuxBackgroundRepository.computeInSampleSize(2560, 1440, 2560))
        assertEquals(2, TermuxBackgroundRepository.computeInSampleSize(6000, 4000, 2560))
        assertEquals(4, TermuxBackgroundRepository.computeInSampleSize(12000, 8000, 2560))
        assertEquals(1, TermuxBackgroundRepository.computeInSampleSize(0, 0, 2560))
        assertEquals(1, TermuxBackgroundRepository.computeInSampleSize(100, 100, 0))
    }

    @Test
    fun importClearResetAndOpacity_persistCorrectlyAndBumpGeneration() = runBlocking {
        val portraitSrc = createTempPngFile("src-portrait.png", 120, 240, Color.BLUE)
        val landscapeSrc = createTempPngFile("src-landscape.png", 240, 120, Color.GREEN)

        val gen0 = TermuxStylingManager.getBackgroundGeneration()
        val pRes = repository.importBackgroundImage(
            Uri.fromFile(portraitSrc),
            BackgroundOrientation.PORTRAIT,
            sendReloadBroadcast = false
        )
        assertTrue(pRes.isSuccess)
        assertNotNull(pRes.getOrNull())
        assertTrue(repository.hasBackgroundImage(BackgroundOrientation.PORTRAIT))
        assertFalse(repository.hasBackgroundImage(BackgroundOrientation.LANDSCAPE))
        assertEquals(gen0 + 1, TermuxStylingManager.getBackgroundGeneration())

        val lRes = repository.importBackgroundImage(
            Uri.fromFile(landscapeSrc),
            BackgroundOrientation.LANDSCAPE,
            sendReloadBroadcast = false
        )
        assertTrue(lRes.isSuccess)
        assertTrue(repository.hasBackgroundImage(BackgroundOrientation.LANDSCAPE))
        assertEquals(gen0 + 2, TermuxStylingManager.getBackgroundGeneration())

        // Invalid non-image file must fail cleanly without touching existing files
        val badFile = tempFolder.newFile("bad.txt").apply {
            writeText("not an image", StandardCharsets.UTF_8)
        }
        val badRes = repository.importBackgroundImage(
            Uri.fromFile(badFile),
            BackgroundOrientation.PORTRAIT,
            sendReloadBroadcast = false
        )
        assertTrue(badRes.isFailure)
        assertTrue(repository.hasBackgroundImage(BackgroundOrientation.PORTRAIT))

        // Opacity clamping & persistence
        assertEquals(65, repository.setOpacityPercent(65, sendReloadBroadcast = false))
        assertEquals(65, repository.getOpacityPercent())
        assertEquals(0, repository.setOpacityPercent(-15, sendReloadBroadcast = false))
        assertEquals(100, repository.setOpacityPercent(180, sendReloadBroadcast = false))

        // Clear portrait only
        assertTrue(repository.clearBackgroundImage(BackgroundOrientation.PORTRAIT, sendReloadBroadcast = false).isSuccess)
        assertFalse(repository.hasBackgroundImage(BackgroundOrientation.PORTRAIT))
        assertTrue(repository.hasBackgroundImage(BackgroundOrientation.LANDSCAPE))

        // Reset removes everything and restores 100% opacity
        repository.setOpacityPercent(40, sendReloadBroadcast = false)
        assertTrue(repository.resetBackgroundToDefaults(sendReloadBroadcast = false).isSuccess)
        assertFalse(repository.hasAnyBackgroundImage())
        assertEquals(100, repository.getOpacityPercent())
    }

    @Test
    fun customColorAndFontImport_bumpStyleGenerationsForLiveReload() = runBlocking {
        val stylingRepo = TermuxStylingRepository(context, termuxDir)

        val colorGenBefore = TermuxStylingManager.getColorGeneration()
        val colorSrc = tempFolder.newFile("custom.properties").apply {
            writeText("background=#111111\nforeground=#EEEEEE\n", StandardCharsets.UTF_8)
        }
        assertTrue(stylingRepo.importCustomColorScheme(Uri.fromFile(colorSrc), sendReloadBroadcast = false).isSuccess)
        assertTrue(TermuxStylingManager.getColorGeneration() > colorGenBefore)

        val fontGenBefore = TermuxStylingManager.getFontGeneration()
        val fontSrc = tempFolder.newFile("custom-font.ttf").apply {
            writeBytes(byteArrayOf(0x00, 0x01, 0x00, 0x00, 0, 8, 0, 0, 0, 0, 0, 0))
        }
        assertTrue(stylingRepo.importCustomFont(Uri.fromFile(fontSrc), sendReloadBroadcast = false).isSuccess)
        assertTrue(TermuxStylingManager.getFontGeneration() > fontGenBefore)
    }

    @Test
    fun backupExportAndRestore_preservesPortraitAndLandscapeBackgroundImages() = runBlocking {
        val portraitSrc = createTempPngFile("bk-portrait.png", 64, 128, Color.RED)
        val landscapeSrc = createTempPngFile("bk-landscape.png", 128, 64, Color.CYAN)
        assertTrue(repository.importBackgroundImage(Uri.fromFile(portraitSrc), BackgroundOrientation.PORTRAIT, false).isSuccess)
        assertTrue(repository.importBackgroundImage(Uri.fromFile(landscapeSrc), BackgroundOrientation.LANDSCAPE, false).isSuccess)
        repository.setOpacityPercent(60, sendReloadBroadcast = false)

        val zipBytes = ByteArrayOutputStream().use { out ->
            val exported = TermuxConfigBackupManager.exportBackup(context, out, termuxDir)
            assertTrue(exported.filesCount >= 2)
            out.toByteArray()
        }

        val restoreDir = tempFolder.newFolder(".termux-restored")
        val bgGenBefore = TermuxStylingManager.getBackgroundGeneration()
        val bgImgGenBefore = TermuxStylingManager.getBackgroundImageGeneration()
        val restored = TermuxConfigBackupManager.importBackup(
            context,
            ByteArrayInputStream(zipBytes),
            restoreDir,
            sendReloadBroadcasts = true
        )
        assertTrue(restored.filesCount >= 2)
        assertTrue(File(restoreDir, BackgroundOrientation.PORTRAIT.fileName).length() > 0L)
        assertTrue(File(restoreDir, BackgroundOrientation.LANDSCAPE.fileName).length() > 0L)
        assertTrue(TermuxStylingManager.getBackgroundGeneration() > bgGenBefore)
        assertTrue(TermuxStylingManager.getBackgroundImageGeneration() > bgImgGenBefore)
    }

    @Test
    fun backgroundImageGeneration_separatesImageChangesFromOpacityOnlyUpdates() = runBlocking {
        val portraitSrc = createTempPngFile("gen-portrait.png", 80, 160, Color.MAGENTA)
        val imgGen0 = TermuxStylingManager.getBackgroundImageGeneration()
        val bgGen0 = TermuxStylingManager.getBackgroundGeneration()

        assertTrue(repository.importBackgroundImage(Uri.fromFile(portraitSrc), BackgroundOrientation.PORTRAIT, false).isSuccess)
        assertEquals(imgGen0 + 1, TermuxStylingManager.getBackgroundImageGeneration())
        assertEquals(bgGen0 + 1, TermuxStylingManager.getBackgroundGeneration())

        // Opacity change bumps backgroundGeneration, NOT backgroundImageGeneration
        repository.setOpacityPercent(55, sendReloadBroadcast = false)
        assertEquals(imgGen0 + 1, TermuxStylingManager.getBackgroundImageGeneration())
        assertEquals(bgGen0 + 2, TermuxStylingManager.getBackgroundGeneration())
    }

    @Test
    fun applyExifTransform_rotatesAndFlipsDimensionsCorrectly() {
        val src = Bitmap.createBitmap(100, 60, Bitmap.Config.ARGB_8888)
        src.eraseColor(Color.RED)

        val normal = TermuxBackgroundRepository.applyExifTransform(src, ExifInterface.ORIENTATION_NORMAL)
        assertEquals(100, normal.width)
        assertEquals(60, normal.height)

        val rot90 = TermuxBackgroundRepository.applyExifTransform(src, ExifInterface.ORIENTATION_ROTATE_90)
        assertEquals(60, rot90.width)
        assertEquals(100, rot90.height)

        val rot180 = TermuxBackgroundRepository.applyExifTransform(src, ExifInterface.ORIENTATION_ROTATE_180)
        assertEquals(100, rot180.width)
        assertEquals(60, rot180.height)

        val rot270 = TermuxBackgroundRepository.applyExifTransform(src, ExifInterface.ORIENTATION_ROTATE_270)
        assertEquals(60, rot270.width)
        assertEquals(100, rot270.height)

        val flipH = TermuxBackgroundRepository.applyExifTransform(src, ExifInterface.ORIENTATION_FLIP_HORIZONTAL)
        assertEquals(100, flipH.width)
        assertEquals(60, flipH.height)

        if (rot90 !== src) rot90.recycle()
        if (rot180 !== src) rot180.recycle()
        if (rot270 !== src) rot270.recycle()
        if (flipH !== src) flipH.recycle()
        src.recycle()
    }

    @Test
    fun customFontImport_cleansStaleFontLightVariantAndBackupPreservesIt() = runBlocking {
        val stylingRepo = TermuxStylingRepository(context, termuxDir)
        val staleLight = File(termuxDir, "font-light.ttf").apply {
            writeBytes(byteArrayOf(0x00, 0x01, 0x00, 0x00, 1, 2, 3, 4, 5, 6, 7, 8))
        }
        val staleBold = File(termuxDir, "font-bold.ttf").apply {
            writeBytes(byteArrayOf(0x00, 0x01, 0x00, 0x00, 1, 2, 3, 4, 5, 6, 7, 8))
        }

        // Verify backup preserves font-light.ttf before cleanup
        val zipBytes = ByteArrayOutputStream().use { out ->
            TermuxConfigBackupManager.exportBackup(context, out, termuxDir)
            out.toByteArray()
        }
        val restoreDir = tempFolder.newFolder(".termux-light-restored")
        TermuxConfigBackupManager.importBackup(context, ByteArrayInputStream(zipBytes), restoreDir, sendReloadBroadcasts = false)
        assertTrue(File(restoreDir, "font-light.ttf").isFile)

        // Importing a single custom font removes stale font-light.ttf and font-bold.ttf
        val fontSrc = tempFolder.newFile("single-custom.ttf").apply {
            writeBytes(byteArrayOf(0x00, 0x01, 0x00, 0x00, 0, 8, 0, 0, 0, 0, 0, 0))
        }
        assertTrue(stylingRepo.importCustomFont(Uri.fromFile(fontSrc), sendReloadBroadcast = false).isSuccess)
        assertFalse(staleLight.exists())
        assertFalse(staleBold.exists())
    }
}
