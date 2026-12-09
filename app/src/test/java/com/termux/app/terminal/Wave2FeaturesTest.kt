package com.termux.app.terminal

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import com.termux.R
import com.termux.app.terminal.split.SplitLayoutPreset
import com.termux.app.terminal.split.TermuxPaneIpcServer
import com.termux.app.terminal.split.TermuxPaneIpcServer.PaneIpcBridge
import com.termux.app.terminal.split.TermuxPaneIpcServer.PaneIpcBridge.CreateOrEnsureRequest
import com.termux.app.terminal.split.TermuxPaneIpcServer.PaneIpcBridge.SessionInfo
import com.termux.app.ui.terminal.TerminalSearchBar
import com.termux.app.ui.theme.TermuxTheme
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

@RunWith(RobolectricTestRunner::class)
class Wave2FeaturesTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun clipboardImageHelper_mapsExtensionsAndSavesImageUriToTmp() {
        assertEquals("png", TermuxClipboardImageHelper.extensionForMime("image/png"))
        assertEquals("jpg", TermuxClipboardImageHelper.extensionForMime("image/jpeg"))
        assertEquals("jpg", TermuxClipboardImageHelper.extensionForMime("image/jpg"))
        assertEquals("webp", TermuxClipboardImageHelper.extensionForMime("image/webp; charset=binary"))
        assertEquals("gif", TermuxClipboardImageHelper.extensionForMime("image/gif"))
        assertEquals("bmp", TermuxClipboardImageHelper.extensionForMime("image/bmp"))
        assertEquals("png", TermuxClipboardImageHelper.extensionForMime("image/unknown"))
        assertEquals("png", TermuxClipboardImageHelper.extensionForMime(null))

        val context = RuntimeEnvironment.getApplication()
        val tmpDir = tempFolder.newFolder("tmp-paste")
        val sourceImg = File(tmpDir, "source.webp").apply {
            writeBytes(byteArrayOf(0x52, 0x49, 0x46, 0x46, 0x01, 0x02, 0x03, 0x04))
        }
        val uri = Uri.fromFile(sourceImg)

        val savedPath = TermuxClipboardImageHelper.saveImageUriToTmp(
            context = context,
            uri = uri,
            explicitMimeType = "image/webp",
            tmpDir = tmpDir
        )
        assertNotNull(savedPath)
        val savedFile = File(savedPath!!)
        assertTrue(savedFile.exists())
        assertTrue(savedFile.name.endsWith(".webp"))
        assertArrayEquals(sourceImg.readBytes(), savedFile.readBytes())

        // Non-image MIME is rejected cleanly
        val rejected = TermuxClipboardImageHelper.saveImageUriToTmp(
            context = context,
            uri = uri,
            explicitMimeType = "text/plain",
            tmpDir = tmpDir
        )
        assertNull(rejected)
    }

    @Test
    fun maxSessionsRaisedTo16() {
        assertEquals(16, TermuxTerminalSessionActivityClient.getMaxSessions())
    }

    @Test
    fun paneIpcServer_returnsDetailedConflictReasonWhenCreateFails() {
        val prefixDir = tempFolder.newFolder("usr")
        val procDir = tempFolder.newFolder("proc")
        val bridge = object : PaneIpcBridge {
            override fun listSessions(): List<SessionInfo> = emptyList()
            override fun sendText(handle: String, text: String): Boolean = false
            override fun readTranscript(handle: String, lines: Int, joined: Boolean): String? = null
            override fun focusTarget(handle: String): Boolean = false
            override fun createSession(request: CreateOrEnsureRequest): SessionInfo? = null
            override fun getLastCreateFailureReason(): String = "Maximum session limit (16) reached"
        }
        val server = TermuxPaneIpcServer(prefixDir, bridge, procDir)
        assertTrue(server.start())
        try {
            val conn = (URL("http://127.0.0.1:${server.port}/v1/new?name=demo").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("X-Termux-Pane-Token", server.getToken())
            }
            conn.outputStream.use { }
            assertEquals(409, conn.responseCode)
            val errBody = conn.errorStream.bufferedReader(StandardCharsets.UTF_8).readText()
            assertTrue("Expected conflict reason in body, got: $errBody", errBody.contains("Maximum session limit (16) reached"))
        } finally {
            server.stop()
        }
    }

    @Test
    fun terminalSearchBar_rendersCounterAndTriggersCallbacks() {
        val context: Application = RuntimeEnvironment.getApplication()
        var query by mutableStateOf("hello")
        var matchCount by mutableIntStateOf(3)
        var activeIdx by mutableIntStateOf(1)
        var caseSensitive by mutableStateOf(false)
        var useRegex by mutableStateOf(false)
        var prevClicks = 0
        var nextClicks = 0
        var dismissed = false

        composeRule.setContent {
            TermuxTheme(darkTheme = true, dynamicColor = false) {
                TerminalSearchBar(
                    visible = true,
                    query = query,
                    matchCount = matchCount,
                    activeMatchIndex = activeIdx,
                    caseSensitive = caseSensitive,
                    useRegex = useRegex,
                    onQueryChange = { query = it },
                    onToggleCaseSensitive = { caseSensitive = !caseSensitive },
                    onToggleRegex = { useRegex = !useRegex },
                    onPrevMatch = { prevClicks++ },
                    onNextMatch = { nextClicks++ },
                    onDismiss = { dismissed = true }
                )
            }
        }

        composeRule.onNodeWithText("2/3").assertIsDisplayed()
        composeRule.onNodeWithText("Aa").performClick()
        assertTrue(caseSensitive)

        composeRule.onNodeWithText(".*").performClick()
        assertTrue(useRegex)

        composeRule.onNodeWithContentDescription(context.getString(R.string.terminal_search_prev)).performClick()
        assertEquals(1, prevClicks)

        composeRule.onNodeWithContentDescription(context.getString(R.string.terminal_search_next)).performClick()
        assertEquals(1, nextClicks)

        composeRule.onNodeWithText("hello").performTextReplacement("world")
        assertEquals("world", query)

        composeRule.onNodeWithContentDescription(context.getString(R.string.common_close)).performClick()
        assertTrue(dismissed)
    }
}
