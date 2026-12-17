package com.termux.app.terminal.split

import android.app.Application
import android.media.MediaPlayer
import android.net.Uri
import android.widget.LinearLayout
import android.widget.TextView
import com.termux.terminal.TerminalSession
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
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
}
