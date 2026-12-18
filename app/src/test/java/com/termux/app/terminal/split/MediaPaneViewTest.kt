package com.termux.app.terminal.split

import android.app.Application
import android.media.MediaPlayer
import android.net.Uri
import android.widget.LinearLayout
import android.widget.TextView
import com.termux.terminal.TerminalSession
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.shadows.util.DataSource

@RunWith(RobolectricTestRunner::class)
class MediaPaneViewTest {

    private lateinit var app: Application
    private var createdPlayer: MediaPlayer? = null
    private var createdShadow: ShadowMediaPlayer? = null

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        createdPlayer = null
        createdShadow = null
        ShadowMediaPlayer.setCreateListener { player, shadow ->
            createdPlayer = player
            createdShadow = shadow
        }
    }

    @After
    fun tearDown() {
        ShadowMediaPlayer.setCreateListener(null)
    }

    @Test
    fun pauseForLifecycle_duringPrepareAsync_blocksAutoStartUntilResume() {
        val url = "https://example.com/stream.mp4"
        ShadowMediaPlayer.addMediaInfo(
            DataSource.toDataSource(app, Uri.parse(url)),
            ShadowMediaPlayer.MediaInfo(30_000, 150)
        )

        val view = MediaPaneView(app)
        view.bindSource(url)

        val player = createdPlayer
        val shadow = createdShadow
        assertNotNull("MediaPlayer should be created on bindSource", player)
        assertNotNull("ShadowMediaPlayer should be captured", shadow)
        assertEquals(ShadowMediaPlayer.State.PREPARING, shadow!!.state)

        // Activity backgrounds while async preparation is still in flight.
        view.pauseForLifecycle()

        // Preparation finishes while backgrounded — must NOT auto-start playback.
        ShadowLooper.idleMainLooper(200, TimeUnit.MILLISECONDS)
        assertEquals(ShadowMediaPlayer.State.PREPARED, shadow.state)
        assertFalse("Player must stay paused when prepared while backgrounded", player!!.isPlaying)

        // A redundant lifecycle pause after preparation must not lose the pending resume flag.
        view.pauseForLifecycle()
        assertFalse(player.isPlaying)

        // Activity returns to foreground — playback must start now.
        view.resumeFromLifecycle()
        assertTrue("Player must start on resumeFromLifecycle after prepared-while-paused", player.isPlaying)
        assertEquals(ShadowMediaPlayer.State.STARTED, shadow.state)

        view.release()
    }

    @Test
    fun pauseThenResumeBeforePrepared_allowsAutoStartOnPrepared() {
        val url = "https://example.com/quick-return.mp4"
        ShadowMediaPlayer.addMediaInfo(
            DataSource.toDataSource(app, Uri.parse(url)),
            ShadowMediaPlayer.MediaInfo(30_000, 200)
        )

        val view = MediaPaneView(app)
        view.bindSource(url)

        val player = createdPlayer!!
        val shadow = createdShadow!!
        assertEquals(ShadowMediaPlayer.State.PREPARING, shadow.state)

        view.pauseForLifecycle()
        view.resumeFromLifecycle()

        // Preparation finishes after returning to foreground — should auto-start.
        ShadowLooper.idleMainLooper(250, TimeUnit.MILLISECONDS)
        assertTrue("Player should auto-start when resumed before prepareAsync completes", player.isPlaying)
        assertEquals(ShadowMediaPlayer.State.STARTED, shadow.state)

        view.release()
    }

    @Test
    fun userPausedPlayback_staysPausedAcrossLifecyclePauseAndResume() {
        val path = "/sdcard/test-video.mp4"
        ShadowMediaPlayer.addMediaInfo(
            DataSource.toDataSource(path),
            ShadowMediaPlayer.MediaInfo(30_000, 50)
        )

        val view = MediaPaneView(app)
        view.bindSource(path)

        val player = createdPlayer!!
        ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
        assertTrue("Player should start playing once prepared", player.isPlaying)

        // User explicitly pauses via the play/pause button in the controls bar.
        val controlsBar = (0 until view.childCount)
            .map { view.getChildAt(it) }
            .filterIsInstance<LinearLayout>()
            .single()
        val playPauseBtn = controlsBar.getChildAt(1) as TextView
        playPauseBtn.performClick()
        assertFalse("User click should pause playback", player.isPlaying)

        // Lifecycle pause + resume must respect explicit user pause.
        view.pauseForLifecycle()
        view.resumeFromLifecycle()
        assertFalse("User-paused video must remain paused after lifecycle resume", player.isPlaying)

        view.release()
    }

    @Test
    fun playingMedia_pausesOnLifecyclePauseAndResumesOnLifecycleResume() {
        val path = "/sdcard/playing-video.mp4"
        ShadowMediaPlayer.addMediaInfo(
            DataSource.toDataSource(path),
            ShadowMediaPlayer.MediaInfo(30_000, 50)
        )

        val view = MediaPaneView(app)
        view.bindSource(path)

        val player = createdPlayer!!
        ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
        assertTrue(player.isPlaying)

        view.pauseForLifecycle()
        assertFalse(player.isPlaying)

        view.resumeFromLifecycle()
        assertTrue(player.isPlaying)

        view.release()
    }

    @Test
    fun bindSource_whileAlreadyBackgrounded_blocksAutoStartUntilResume() {
        val url = "https://example.com/ipc-while-backgrounded.mp4"
        ShadowMediaPlayer.addMediaInfo(
            DataSource.toDataSource(app, Uri.parse(url)),
            ShadowMediaPlayer.MediaInfo(30_000, 120)
        )

        val view = MediaPaneView(app)
        // Activity goes to background BEFORE bindSource() is called (e.g., IPC command off-screen).
        view.pauseForLifecycle()
        view.bindSource(url)

        val player = createdPlayer!!
        val shadow = createdShadow!!
        assertEquals(ShadowMediaPlayer.State.PREPARING, shadow.state)

        // Preparation finishes while still backgrounded — must NOT auto-start playback.
        ShadowLooper.idleMainLooper(200, TimeUnit.MILLISECONDS)
        assertEquals(ShadowMediaPlayer.State.PREPARED, shadow.state)
        assertFalse("Player bound while backgrounded must not auto-start", player.isPlaying)

        // Returning to foreground starts playback cleanly.
        view.resumeFromLifecycle()
        assertTrue("Player bound while backgrounded must start on resume", player.isPlaying)
        assertEquals(ShadowMediaPlayer.State.STARTED, shadow.state)

        view.release()
    }

    @Test
    fun switchSource_whileBackgrounded_blocksAutoStartUntilResume() {
        val url1 = "https://example.com/first.mp4"
        val url2 = "https://example.com/second.mp4"
        ShadowMediaPlayer.addMediaInfo(
            DataSource.toDataSource(app, Uri.parse(url1)),
            ShadowMediaPlayer.MediaInfo(30_000, 50)
        )
        ShadowMediaPlayer.addMediaInfo(
            DataSource.toDataSource(app, Uri.parse(url2)),
            ShadowMediaPlayer.MediaInfo(30_000, 100)
        )

        val view = MediaPaneView(app)
        view.bindSource(url1)
        ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
        assertTrue(createdPlayer!!.isPlaying)

        view.pauseForLifecycle()
        assertFalse(createdPlayer!!.isPlaying)

        // Switch media source while still backgrounded.
        view.bindSource(url2)
        val secondPlayer = createdPlayer!!
        val secondShadow = createdShadow!!
        ShadowLooper.idleMainLooper(150, TimeUnit.MILLISECONDS)
        assertEquals(ShadowMediaPlayer.State.PREPARED, secondShadow.state)
        assertFalse("New source bound while backgrounded must stay paused", secondPlayer.isPlaying)

        view.resumeFromLifecycle()
        assertTrue("New source must start once Activity returns to foreground", secondPlayer.isPlaying)

        view.release()
    }

    @Test
    fun splitContainer_syncMediaPanesWhileLifecyclePaused_blocksAutoStartUntilResumeAll() {
        val url = "https://example.com/split-pane-bg.mp4"
        ShadowMediaPlayer.addMediaInfo(
            DataSource.toDataSource(app, Uri.parse(url)),
            ShadowMediaPlayer.MediaInfo(30_000, 100)
        )

        val container = TerminalSplitContainerView(app)
        container.pauseAllMediaPanes()

        val mediaSession = TerminalSession.createMediaSession(null, url, null)
        container.syncMediaPanes(listOf(mediaSession))

        val player = createdPlayer
        val shadow = createdShadow
        assertNotNull("MediaPlayer should be created for media session", player)
        assertNotNull(shadow)

        ShadowLooper.idleMainLooper(150, TimeUnit.MILLISECONDS)
        assertEquals(ShadowMediaPlayer.State.PREPARED, shadow!!.state)
        assertFalse("Newly created split media pane while paused must not auto-start", player!!.isPlaying)

        container.resumeAllMediaPanes()
        assertTrue("Split media pane must start on resumeAllMediaPanes", player.isPlaying)

        container.releaseAllMediaPanes()
    }

    @Test
    fun completedPlayback_staysStoppedAcrossLifecyclePauseAndResume() {
        val path = "/sdcard/short-clip.mp4"
        ShadowMediaPlayer.addMediaInfo(
            DataSource.toDataSource(path),
            ShadowMediaPlayer.MediaInfo(200, 50)
        )

        val view = MediaPaneView(app)
        view.bindSource(path)

        val player = createdPlayer!!
        val shadow = createdShadow!!
        ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
        assertTrue(player.isPlaying)

        // Advance past media duration so playback completes.
        ShadowLooper.idleMainLooper(300, TimeUnit.MILLISECONDS)
        assertEquals(ShadowMediaPlayer.State.PLAYBACK_COMPLETED, shadow.state)
        assertFalse(player.isPlaying)

        view.pauseForLifecycle()
        view.resumeFromLifecycle()
        assertFalse("Completed playback must not unexpectedly restart on lifecycle resume", player.isPlaying)

        view.release()
    }

    @Test
    fun userPausedPlayback_staysPausedAcrossSplitZoomAndUnzoom_andPreservesPositionAndMute() {
        val url = "https://example.com/zoom-preserve.mp4"
        ShadowMediaPlayer.addMediaInfo(
            DataSource.toDataSource(app, Uri.parse(url)),
            ShadowMediaPlayer.MediaInfo(60_000, 50)
        )

        val container = TerminalSplitContainerView(app)
        val shellSession = TerminalSession("/system/bin/sh", "/", emptyArray(), emptyArray(), null, null)
        val mediaSession = TerminalSession.createMediaSession(null, url, null)

        // Mount in 2-pane split mode
        container.applyLayout(
            SplitLayoutPreset.SPLIT_2_VERTICAL,
            listOf(shellSession, mediaSession),
            0,
            listOf("Shell", "Media")
        )
        ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
        val splitPlayer = createdPlayer!!
        assertTrue(splitPlayer.isPlaying)

        // Advance position, mute, and explicitly pause via controls
        val mediaView = findMediaPaneView(container)!!
        val controlsBar = (0 until mediaView.childCount)
            .map { mediaView.getChildAt(it) }
            .filterIsInstance<LinearLayout>()
            .single()
        val playPauseBtn = controlsBar.getChildAt(1) as TextView
        val muteBtn = controlsBar.getChildAt(5) as TextView
        muteBtn.performClick()
        playPauseBtn.performClick()
        assertFalse(splitPlayer.isPlaying)
        splitPlayer.seekTo(12_345)
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        assertEquals(12_345, splitPlayer.currentPosition)

        // Zoom media pane (SPLIT -> SINGLE): position, mute, and user-paused state must survive!
        container.setPaneZoomed(true)
        container.applyLayout(
            SplitLayoutPreset.SINGLE,
            listOf(mediaSession),
            0,
            listOf("Media")
        )
        ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        val zoomedPlayer = createdPlayer!!
        assertFalse("User-paused media must NOT auto-start after zoom", zoomedPlayer.isPlaying)
        assertEquals(12_345, zoomedPlayer.currentPosition)
        val zoomedMediaView = findMediaPaneView(container)!!
        val zoomedState = zoomedMediaView.capturePlaybackState()!!
        assertTrue("Mute state must survive zoom", zoomedState.isMuted)
        assertTrue("User-paused state must survive zoom", zoomedState.isUserPaused)

        // Unzoom back to SPLIT (SINGLE -> SPLIT): state must survive again!
        container.setPaneZoomed(false)
        container.applyLayout(
            SplitLayoutPreset.SPLIT_2_VERTICAL,
            listOf(shellSession, mediaSession),
            0,
            listOf("Shell", "Media")
        )
        ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        val unzoomedPlayer = createdPlayer!!
        assertFalse("User-paused media must NOT auto-start after unzoom", unzoomedPlayer.isPlaying)
        assertEquals(12_345, unzoomedPlayer.currentPosition)
        val unzoomedState = findMediaPaneView(container)!!.capturePlaybackState()!!
        assertTrue("Mute state must survive unzoom", unzoomedState.isMuted)

        container.releaseAllMediaPanes()
    }

    @Test
    fun setDataSourceFailure_releasesPlayerAndHidesControlsCleanly() {
        val badUrl = "https://example.com/broken.mp4"
        ShadowMediaPlayer.addException(
            DataSource.toDataSource(app, Uri.parse(badUrl)),
            java.io.IOException("Simulated data source error")
        )

        val view = MediaPaneView(app)
        view.bindSource(badUrl)

        val shadow = createdShadow!!
        assertEquals(
            "MediaPlayer must be released when setDataSource fails",
            ShadowMediaPlayer.State.END,
            shadow.state
        )
        val controlsBar = (0 until view.childCount)
            .map { view.getChildAt(it) }
            .filterIsInstance<LinearLayout>()
            .single()
        assertEquals(android.view.View.GONE, controlsBar.visibility)
        view.release()
    }

    @Test
    fun switchingToDifferentMediaSession_resetsMuteStateAndPreservesPlaybackAcrossPaneSwap() {
        val urlA = "https://example.com/session-a.mp4"
        val urlB = "https://example.com/session-b.mp4"
        ShadowMediaPlayer.addMediaInfo(
            DataSource.toDataSource(app, Uri.parse(urlA)),
            ShadowMediaPlayer.MediaInfo(60_000, 50)
        )
        ShadowMediaPlayer.addMediaInfo(
            DataSource.toDataSource(app, Uri.parse(urlB)),
            ShadowMediaPlayer.MediaInfo(60_000, 50)
        )

        val container = TerminalSplitContainerView(app)
        val shellSession = TerminalSession("/system/bin/sh", "/", emptyArray(), emptyArray(), null, null)
        val mediaA = TerminalSession.createMediaSession(null, urlA, null)
        val mediaB = TerminalSession.createMediaSession(null, urlB, null)

        // Mount mediaA in SINGLE mode and mute it
        container.applyLayout(SplitLayoutPreset.SINGLE, listOf(mediaA), 0, listOf("A"))
        ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
        val viewA = findMediaPaneView(container)!!
        val controlsA = (0 until viewA.childCount).map { viewA.getChildAt(it) }.filterIsInstance<LinearLayout>().single()
        val muteBtnA = controlsA.getChildAt(5) as TextView
        muteBtnA.performClick()
        assertTrue("Session A should be muted", viewA.capturePlaybackState()!!.isMuted)
        assertEquals("🔇", muteBtnA.text.toString())

        // Switch SINGLE mode directly to a brand-new mediaB -> must NOT inherit muted state from A
        container.applyLayout(SplitLayoutPreset.SINGLE, listOf(mediaB), 0, listOf("B"))
        ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
        val viewB = findMediaPaneView(container)!!
        val controlsB = (0 until viewB.childCount).map { viewB.getChildAt(it) }.filterIsInstance<LinearLayout>().single()
        val muteBtnB = controlsB.getChildAt(5) as TextView
        assertFalse("New media session B must NOT inherit mute state from A", viewB.capturePlaybackState()!!.isMuted)
        assertEquals("🔊", muteBtnB.text.toString())

        // Put [shell, mediaA] in split, then swap to [mediaA, shell] -> mediaA's muted state must survive swap
        container.applyLayout(
            SplitLayoutPreset.SPLIT_2_VERTICAL,
            listOf(shellSession, mediaA),
            0,
            listOf("Shell", "A")
        )
        ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
        val beforeSwapView = findMediaPaneView(container)!!
        assertTrue("mediaA mute state should restore into split", beforeSwapView.capturePlaybackState()!!.isMuted)

        container.applyLayout(
            SplitLayoutPreset.SPLIT_2_VERTICAL,
            listOf(mediaA, shellSession),
            1,
            listOf("A", "Shell")
        )
        ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
        val afterSwapView = findMediaPaneView(container)!!
        assertTrue("mediaA mute state must survive pane swap", afterSwapView.capturePlaybackState()!!.isMuted)

        container.releaseAllMediaPanes()
    }

    @Test
    fun downloadBounded_followsCrossProtocolAndRelativeRedirectsAndDisconnectsEachHop() {
        val payload = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val visited = mutableListOf<String>()
        val disconnected = mutableListOf<String>()

        val result = MediaPaneView.downloadBounded("http://example.com/start.gif", 1024) { url ->
            visited.add(url.toString())
            when (url.toString()) {
                "http://example.com/start.gif" -> FakeHttpConnection(
                    url = url,
                    status = HttpURLConnection.HTTP_MOVED_PERM,
                    location = "https://cdn.example.com/v1/anim.gif",
                    onDisconnect = { disconnected.add(url.toString()) }
                )
                "https://cdn.example.com/v1/anim.gif" -> FakeHttpConnection(
                    url = url,
                    status = 307,
                    location = "/v2/final.gif",
                    onDisconnect = { disconnected.add(url.toString()) }
                )
                "https://cdn.example.com/v2/final.gif" -> FakeHttpConnection(
                    url = url,
                    status = 308,
                    location = "http://fallback.example.com/final.gif",
                    onDisconnect = { disconnected.add(url.toString()) }
                )
                "http://fallback.example.com/final.gif" -> FakeHttpConnection(
                    url = url,
                    status = HttpURLConnection.HTTP_OK,
                    body = payload,
                    onDisconnect = { disconnected.add(url.toString()) }
                )
                else -> error("Unexpected URL: $url")
            }
        }

        assertArrayEquals(payload, result)
        assertEquals(
            listOf(
                "http://example.com/start.gif",
                "https://cdn.example.com/v1/anim.gif",
                "https://cdn.example.com/v2/final.gif",
                "http://fallback.example.com/final.gif"
            ),
            visited
        )
        assertEquals("Every redirect hop and final response must disconnect", visited, disconnected)
    }

    @Test
    fun downloadBounded_enforcesRedirectLimitSchemeSafetyHttpStatusAndSizeBounds() {
        // 1. Disallowed redirect scheme (file://) must be rejected
        try {
            MediaPaneView.downloadBounded("http://example.com/pic.png", 1024) { url ->
                FakeHttpConnection(
                    url = url,
                    status = HttpURLConnection.HTTP_MOVED_TEMP,
                    location = "file:///etc/passwd"
                )
            }
            fail("Expected IOException for file:// redirect scheme")
        } catch (expected: IOException) {
            assertTrue(expected.message!!.contains("Unsupported URL scheme"))
        }

        // 2. Redirect loop exceeding MAX_IMAGE_REDIRECTS (5) must fail cleanly
        try {
            var hop = 0
            MediaPaneView.downloadBounded("http://example.com/loop0.png", 1024) { url ->
                hop++
                FakeHttpConnection(
                    url = url,
                    status = HttpURLConnection.HTTP_MOVED_TEMP,
                    location = "https://example.com/loop$hop.png"
                )
            }
            fail("Expected IOException when redirects exceed limit")
        } catch (expected: IOException) {
            assertTrue(expected.message!!.contains("Too many redirects"))
        }

        // 3. Redirect missing Location header must fail
        try {
            MediaPaneView.downloadBounded("http://example.com/no-loc.png", 1024) { url ->
                FakeHttpConnection(url = url, status = HttpURLConnection.HTTP_MOVED_TEMP, location = null)
            }
            fail("Expected IOException when Location header is missing")
        } catch (expected: IOException) {
            assertTrue(expected.message!!.contains("missing Location"))
        }

        // 4. Non-2xx status must fail
        try {
            MediaPaneView.downloadBounded("https://example.com/missing.png", 1024) { url ->
                FakeHttpConnection(url = url, status = HttpURLConnection.HTTP_NOT_FOUND)
            }
            fail("Expected IOException for HTTP 404")
        } catch (expected: IOException) {
            assertTrue(expected.message!!.contains("HTTP 404"))
        }

        // 5. Oversized Content-Length must fail before reading body
        try {
            MediaPaneView.downloadBounded("https://example.com/huge.png", 1024) { url ->
                FakeHttpConnection(url = url, status = HttpURLConnection.HTTP_OK, declaredLength = 4096L, body = ByteArray(16))
            }
            fail("Expected IllegalStateException for oversized Content-Length")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message!!.contains("exceeds"))
        }
    }

    @Test
    fun downloadBounded_followsRealLoopbackHttpRedirect() {
        val expectedBytes = "GIF89a-test-image-bytes".toByteArray(Charsets.UTF_8)
        val server = ServerSocket(0)
        val port = server.localPort
        val serverThread = Thread {
            try {
                // Request 1: 302 redirect to /final.gif
                server.accept().use { sock ->
                    val reader = sock.getInputStream().bufferedReader()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val resp = "HTTP/1.1 302 Found\r\nLocation: /final.gif\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                    sock.getOutputStream().write(resp.toByteArray(Charsets.US_ASCII))
                    sock.getOutputStream().flush()
                }
                // Request 2: 200 OK with payload
                server.accept().use { sock ->
                    val reader = sock.getInputStream().bufferedReader()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val header = "HTTP/1.1 200 OK\r\nContent-Length: ${expectedBytes.size}\r\nConnection: close\r\n\r\n"
                    sock.getOutputStream().write(header.toByteArray(Charsets.US_ASCII))
                    sock.getOutputStream().write(expectedBytes)
                    sock.getOutputStream().flush()
                }
            } catch (_: Throwable) {
            } finally {
                try {
                    server.close()
                } catch (_: Throwable) {
                }
            }
        }
        serverThread.isDaemon = true
        serverThread.start()

        val actual = MediaPaneView.downloadBounded("http://127.0.0.1:$port/start.gif", 1024)
        serverThread.join(3000)
        assertArrayEquals(expectedBytes, actual)
    }

    @Test
    fun downloadBounded_resolvesQueryOnlyAndProtocolRelativeRedirects_andGuardsHostAndChunkedSize() {
        val payload = "PNG-DATA".toByteArray(Charsets.UTF_8)
        val visited = mutableListOf<String>()

        // 1. Query-only relative redirect must preserve filename (RFC 3986) + protocol-relative redirect must preserve scheme
        val actual = MediaPaneView.downloadBounded("http://example.com/dir/anim.gif", 1024) { url ->
            visited.add(url.toString())
            when (url.toString()) {
                "http://example.com/dir/anim.gif" -> FakeHttpConnection(
                    url = url,
                    status = HttpURLConnection.HTTP_MOVED_TEMP,
                    location = "?token=abc123"
                )
                "http://example.com/dir/anim.gif?token=abc123" -> FakeHttpConnection(
                    url = url,
                    status = HttpURLConnection.HTTP_MOVED_PERM,
                    location = "https://cdn.example.com/v1/anim.gif"
                )
                "https://cdn.example.com/v1/anim.gif" -> FakeHttpConnection(
                    url = url,
                    status = HttpURLConnection.HTTP_SEE_OTHER,
                    location = "//edge.example.org/final/anim.gif"
                )
                "https://edge.example.org/final/anim.gif" -> FakeHttpConnection(
                    url = url,
                    status = HttpURLConnection.HTTP_OK,
                    body = payload
                )
                else -> error("Unexpected redirect URL: $url")
            }
        }
        assertArrayEquals(payload, actual)
        assertEquals(
            listOf(
                "http://example.com/dir/anim.gif",
                "http://example.com/dir/anim.gif?token=abc123",
                "https://cdn.example.com/v1/anim.gif",
                "https://edge.example.org/final/anim.gif"
            ),
            visited
        )

        // 2. Redirect to empty host (https://) must fail cleanly
        try {
            MediaPaneView.downloadBounded("http://example.com/bad.png", 1024) { url ->
                FakeHttpConnection(url = url, status = HttpURLConnection.HTTP_MOVED_TEMP, location = "https://")
            }
            fail("Expected IOException for empty host redirect")
        } catch (expected: IOException) {
            assertTrue(expected.message!!.contains("missing host"))
        }

        // 3. Chunked response (Content-Length = -1) exceeding maxBytes must fail while reading stream
        try {
            MediaPaneView.downloadBounded("https://example.com/chunked.png", 64) { url ->
                FakeHttpConnection(
                    url = url,
                    status = HttpURLConnection.HTTP_OK,
                    body = ByteArray(128),
                    declaredLength = -1L
                )
            }
            fail("Expected IllegalStateException when chunked body exceeds maxBytes")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message!!.contains("exceeds"))
        }
    }

    private class FakeHttpConnection(
        url: URL,
        private val status: Int,
        private val location: String? = null,
        private val body: ByteArray = ByteArray(0),
        private val declaredLength: Long = body.size.toLong(),
        private val onDisconnect: () -> Unit = {}
    ) : HttpURLConnection(url) {
        override fun connect() {}
        override fun disconnect() { onDisconnect() }
        override fun usingProxy(): Boolean = false
        override fun getResponseCode(): Int = status
        override fun getHeaderField(name: String?): String? =
            if (name.equals("Location", ignoreCase = true)) location else null
        override fun getContentLength(): Int = declaredLength.toInt()
        override fun getContentLengthLong(): Long = declaredLength
        override fun getInputStream(): InputStream = ByteArrayInputStream(body)
    }

    private fun findMediaPaneView(root: android.view.View): MediaPaneView? {
        if (root is MediaPaneView) return root
        if (root is android.view.ViewGroup) {
            for (i in 0 until root.childCount) {
                val found = findMediaPaneView(root.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }
}
