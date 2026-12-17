package com.termux.app.terminal

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class TermuxClipboardImageHelperTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun pruneOldPasteFiles_deletesExpiredAndExcessWithoutTouchingOtherFiles() {
        val dir = tempFolder.newFolder("tmp")
        val nowMs = 1_700_000_000_000L

        val expired = File(dir, "termux-paste-old.png").apply {
            writeText("old")
            setLastModified(nowMs - 48L * 60L * 60L * 1000L)
        }
        val recentOldest = File(dir, "termux-paste-1.png").apply {
            writeText("1")
            setLastModified(nowMs - 30_000L)
        }
        val recentMid = File(dir, "termux-paste-2.png").apply {
            writeText("2")
            setLastModified(nowMs - 20_000L)
        }
        val recentNewest = File(dir, "termux-paste-3.png").apply {
            writeText("3")
            setLastModified(nowMs - 10_000L)
        }
        val unrelated = File(dir, "other-temp-file.txt").apply {
            writeText("keep")
            setLastModified(nowMs - 72L * 60L * 60L * 1000L)
        }

        TermuxClipboardImageHelper.pruneOldPasteFiles(
            tmpDir = dir,
            nowMs = nowMs,
            maxAgeMs = 24L * 60L * 60L * 1000L,
            maxKeep = 2
        )

        assertFalse(expired.exists())
        assertFalse(recentOldest.exists())
        assertTrue(recentMid.exists())
        assertTrue(recentNewest.exists())
        assertTrue(unrelated.exists())
    }
}
