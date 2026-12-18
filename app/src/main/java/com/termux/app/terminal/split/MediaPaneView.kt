package com.termux.app.terminal.split

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.view.isVisible
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Lightweight native media pane view using Android SDK [TextureView] + [MediaPlayer] for
 * hardware-accelerated video/audio playback and [ImageView] (+ [ImageDecoder] for animated
 * GIF/WebP on API 28+) for images, with zero external dependencies.
 */
class MediaPaneView(context: Context) : FrameLayout(context) {

    private val density = resources.displayMetrics.density
    private val mainHandler = Handler(Looper.getMainLooper())
    private val loadGeneration = AtomicInteger(0)

    private val textureView: TextureView
    private val imageView: ImageView
    private val statusLabel: TextView
    private val controlsBar: LinearLayout
    private val playPauseBtn: TextView
    private val muteBtn: TextView
    private val seekBar: SeekBar
    private val timeLabel: TextView

    data class PlaybackState(
        val source: String,
        val positionMs: Int,
        val isMuted: Boolean,
        val isUserPaused: Boolean,
        val isCompleted: Boolean
    )

    private var boundSource: String? = null
    private var savedSourceForReattach: String? = null
    private var savedResumePositionMs: Int = 0
    private var isLifecyclePaused: Boolean = false
    private var pausedByLifecycle: Boolean = false
    private var isUserPaused: Boolean = false
    private var isPlaybackCompleted: Boolean = false
    private var isImageMode: Boolean = false
    private var mediaPlayer: MediaPlayer? = null
    private var videoSurface: Surface? = null
    private var isPrepared: Boolean = false
    private var isMuted: Boolean = false
    private var isUserSeeking: Boolean = false
    private var videoWidth: Int = 0
    private var videoHeight: Int = 0
    private var activeAnimatedDrawable: Drawable? = null

    private val progressUpdater = object : Runnable {
        override fun run() {
            updateProgressUi()
            if (mediaPlayer != null && !isImageMode && isAttachedToWindow && safeIsPlaying()) {
                mainHandler.postDelayed(this, 500L)
            }
        }
    }

    private val hideControlsRunnable = Runnable {
        if (!isUserSeeking && safeIsPlaying()) {
            controlsBar.visibility = View.GONE
        }
    }

    init {
        setBackgroundColor(Color.BLACK)
        clipChildren = true
        clipToPadding = true

        textureView = TextureView(context).apply {
            visibility = View.GONE
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                    videoSurface?.release()
                    videoSurface = Surface(surface)
                    attachSurfaceAndStartIfReady()
                    applyAspectRatioTransform(width, height)
                }

                override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                    applyAspectRatioTransform(width, height)
                }

                override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                    try {
                        mediaPlayer?.setSurface(null)
                    } catch (_: Throwable) {
                    }
                    videoSurface?.release()
                    videoSurface = null
                    return true
                }

                override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
            }
        }
        addView(
            textureView,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER)
        )

        imageView = ImageView(context).apply {
            visibility = View.GONE
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        addView(
            imageView,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER)
        )

        statusLabel = TextView(context).apply {
            setTextColor(Color.argb(230, 235, 235, 240))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.MONOSPACE
            gravity = Gravity.CENTER
            setPadding((14f * density).toInt(), (8f * density).toInt(), (14f * density).toInt(), (8f * density).toInt())
            background = GradientDrawable().apply {
                cornerRadius = 8f * density
                setColor(Color.argb(170, 20, 20, 24))
            }
            visibility = View.GONE
        }
        addView(
            statusLabel,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        )

        controlsBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((8f * density).toInt(), (6f * density).toInt(), (8f * density).toInt(), (6f * density).toInt())
            background = GradientDrawable().apply {
                setColor(Color.argb(190, 12, 12, 16))
            }
            visibility = View.GONE
        }

        val rewindBtn = createControlButton("«10") { seekBy(-10_000) }
        playPauseBtn = createControlButton("⏸") { togglePlayPause() }
        val forwardBtn = createControlButton("10»") { seekBy(10_000) }
        muteBtn = createControlButton("🔊") { toggleMute() }

        seekBar = SeekBar(context).apply {
            max = 1000
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser && isPrepared) {
                        val dur = safeDurationMs()
                        if (dur > 0) {
                            val targetMs = (progress.toLong() * dur / 1000L).toInt()
                            timeLabel.text = formatTimePair(targetMs, dur)
                        }
                    }
                }

                override fun onStartTrackingTouch(sb: SeekBar?) {
                    isUserSeeking = true
                    mainHandler.removeCallbacks(hideControlsRunnable)
                }

                override fun onStopTrackingTouch(sb: SeekBar?) {
                    isUserSeeking = false
                    if (isPrepared && sb != null) {
                        val dur = safeDurationMs()
                        if (dur > 0) {
                            val targetMs = (sb.progress.toLong() * dur / 1000L).toInt()
                            try {
                                mediaPlayer?.seekTo(targetMs)
                            } catch (_: Throwable) {
                            }
                        }
                    }
                    scheduleHideControls()
                }
            })
        }

        timeLabel = TextView(context).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.MONOSPACE
            text = "00:00"
            setPadding((4f * density).toInt(), 0, (4f * density).toInt(), 0)
        }

        controlsBar.addView(rewindBtn)
        controlsBar.addView(playPauseBtn)
        controlsBar.addView(forwardBtn)
        controlsBar.addView(seekBar, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        controlsBar.addView(timeLabel)
        controlsBar.addView(muteBtn)

        addView(
            controlsBar,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
        )

        setOnClickListener {
            if (!isImageMode && mediaPlayer != null) {
                toggleControlsVisibility()
            }
        }
    }

    private fun createControlButton(label: String, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            text = label
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding((8f * density).toInt(), (4f * density).toInt(), (8f * density).toInt(), (4f * density).toInt())
            setOnClickListener {
                onClick()
                scheduleHideControls()
            }
        }
    }

    fun getBoundSource(): String? = boundSource

    internal fun isPointInControlsBar(x: Float, y: Float): Boolean {
        if (!controlsBar.isVisible || controlsBar.width <= 0 || controlsBar.height <= 0) {
            return false
        }
        val xi = x.toInt()
        val yi = y.toInt()
        return xi >= controlsBar.left && xi < controlsBar.right &&
            yi >= controlsBar.top && yi < controlsBar.bottom
    }

    fun capturePlaybackState(): PlaybackState? {
        val source = boundSource ?: savedSourceForReattach ?: return null
        val pos = if (!isImageMode && isPrepared) {
            safeCurrentPositionMs()
        } else {
            savedResumePositionMs
        }
        return PlaybackState(
            source = source,
            positionMs = pos.coerceAtLeast(0),
            isMuted = isMuted,
            isUserPaused = isUserPaused,
            isCompleted = isPlaybackCompleted
        )
    }

    fun restorePlaybackState(state: PlaybackState?) {
        if (state == null) return
        savedSourceForReattach = state.source
        savedResumePositionMs = state.positionMs.coerceAtLeast(0)
        isMuted = state.isMuted
        muteBtn.text = if (isMuted) "🔇" else "🔊"
        applyMuteState()
        isUserPaused = state.isUserPaused
        isPlaybackCompleted = state.isCompleted
    }

    fun bindSource(source: String?) {
        val normalized = source?.trim()?.takeIf { it.isNotEmpty() }
        if (normalized == boundSource) return
        if (normalized != savedSourceForReattach) {
            savedResumePositionMs = 0
            isUserPaused = false
            isPlaybackCompleted = false
        }
        releasePlayerAndImage()
        boundSource = normalized
        savedSourceForReattach = normalized
        if (normalized == null) {
            pausedByLifecycle = false
            isUserPaused = false
            isPlaybackCompleted = false
            showStatus("No media source")
            return
        }
        pausedByLifecycle = isLifecyclePaused && !isUserPaused && !isPlaybackCompleted

        if (isImageSource(normalized)) {
            isImageMode = true
            textureView.visibility = View.GONE
            controlsBar.visibility = View.GONE
            imageView.visibility = View.VISIBLE
            showStatus("Loading image…")
            loadImageAsync(normalized, loadGeneration.incrementAndGet())
        } else {
            isImageMode = false
            imageView.visibility = View.GONE
            textureView.visibility = View.VISIBLE
            showStatus("Loading media…")
            startVideoPlayer(normalized, loadGeneration.incrementAndGet())
        }
    }

    fun pauseForLifecycle() {
        isLifecyclePaused = true
        if (isImageMode) {
            pausedByLifecycle = true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                (activeAnimatedDrawable as? AnimatedImageDrawable)?.stop()
            }
            return
        }
        val mp = mediaPlayer ?: return
        if (!isPrepared) {
            if (!isUserPaused && !isPlaybackCompleted) {
                pausedByLifecycle = true
            }
            playPauseBtn.text = "▶"
            mainHandler.removeCallbacks(progressUpdater)
            mainHandler.removeCallbacks(hideControlsRunnable)
            return
        }
        try {
            if (mp.isPlaying) {
                mp.pause()
                pausedByLifecycle = true
                playPauseBtn.text = "▶"
                mainHandler.removeCallbacks(progressUpdater)
                mainHandler.removeCallbacks(hideControlsRunnable)
            }
        } catch (_: Throwable) {
        }
    }

    fun resumeFromLifecycle() {
        isLifecyclePaused = false
        if (isImageMode) {
            pausedByLifecycle = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                (activeAnimatedDrawable as? AnimatedImageDrawable)?.start()
            }
            return
        }
        if (!pausedByLifecycle) return
        pausedByLifecycle = false
        val mp = mediaPlayer ?: return
        if (!isPrepared) return
        try {
            mp.start()
            playPauseBtn.text = "⏸"
            scheduleHideControls()
            mainHandler.removeCallbacks(progressUpdater)
            mainHandler.post(progressUpdater)
        } catch (_: Throwable) {
        }
    }

    fun release() {
        boundSource = null
        savedSourceForReattach = null
        savedResumePositionMs = 0
        pausedByLifecycle = false
        isUserPaused = false
        isPlaybackCompleted = false
        isMuted = false
        muteBtn.text = "🔊"
        releasePlayerAndImage()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val pendingSource = savedSourceForReattach
        if (boundSource == null && pendingSource != null) {
            bindSource(pendingSource)
        } else if (!isImageMode && mediaPlayer != null && isPrepared) {
            mainHandler.removeCallbacks(progressUpdater)
            if (!isLifecyclePaused && !pausedByLifecycle && safeIsPlaying()) {
                mainHandler.post(progressUpdater)
            } else {
                updateProgressUi()
            }
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        if (!isImageMode && isPrepared) {
            val pos = safeCurrentPositionMs()
            if (pos > 0) {
                savedResumePositionMs = pos
            }
        }
        if (boundSource != null) {
            savedSourceForReattach = boundSource
        }
        releasePlayerAndImage()
        boundSource = null
    }

    private fun releasePlayerAndImage() {
        loadGeneration.incrementAndGet()
        mainHandler.removeCallbacks(progressUpdater)
        mainHandler.removeCallbacks(hideControlsRunnable)
        isPrepared = false
        videoWidth = 0
        videoHeight = 0

        val mp = mediaPlayer
        mediaPlayer = null
        if (mp != null) {
            try {
                mp.setSurface(null)
            } catch (_: Throwable) {
            }
            try {
                mp.stop()
            } catch (_: Throwable) {
            }
            try {
                mp.release()
            } catch (_: Throwable) {
            }
        }
        videoSurface?.release()
        videoSurface = null

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            (activeAnimatedDrawable as? AnimatedImageDrawable)?.stop()
        }
        activeAnimatedDrawable = null
        imageView.setImageDrawable(null)
        controlsBar.visibility = View.GONE
    }

    private fun showStatus(msg: String?) {
        if (msg.isNullOrEmpty()) {
            statusLabel.visibility = View.GONE
        } else {
            statusLabel.text = msg
            statusLabel.visibility = View.VISIBLE
        }
    }

    private fun startVideoPlayer(source: String, gen: Int) {
        val mp = MediaPlayer()
        mediaPlayer = mp
        mp.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                .build()
        )
        mp.setOnVideoSizeChangedListener { _, w, h ->
            if (loadGeneration.get() != gen) return@setOnVideoSizeChangedListener
            videoWidth = w
            videoHeight = h
            applyAspectRatioTransform(textureView.width, textureView.height)
        }
        mp.setOnPreparedListener { player ->
            if (loadGeneration.get() != gen || mediaPlayer !== player) return@setOnPreparedListener
            isPrepared = true
            showStatus(null)
            videoWidth = player.videoWidth
            videoHeight = player.videoHeight
            applyAspectRatioTransform(textureView.width, textureView.height)
            applyMuteState()
            videoSurface?.let { s ->
                try {
                    player.setSurface(s)
                } catch (_: Throwable) {
                }
            }
            val resumeMs = savedResumePositionMs
            savedResumePositionMs = 0
            if (resumeMs > 0) {
                try {
                    player.seekTo(resumeMs)
                } catch (_: Throwable) {
                }
            }
            if (!isLifecyclePaused && !pausedByLifecycle && !isUserPaused && !isPlaybackCompleted) {
                try {
                    player.start()
                } catch (_: Throwable) {
                }
                playPauseBtn.text = "⏸"
                controlsBar.visibility = View.VISIBLE
                scheduleHideControls()
                mainHandler.removeCallbacks(progressUpdater)
                mainHandler.post(progressUpdater)
            } else {
                playPauseBtn.text = "▶"
                controlsBar.visibility = View.VISIBLE
                updateProgressUi()
            }
        }
        mp.setOnSeekCompleteListener { player ->
            if (loadGeneration.get() != gen || mediaPlayer !== player) return@setOnSeekCompleteListener
            updateProgressUi()
        }
        mp.setOnCompletionListener { player ->
            if (loadGeneration.get() != gen || mediaPlayer !== player) return@setOnCompletionListener
            isPlaybackCompleted = true
            isUserPaused = false
            pausedByLifecycle = false
            playPauseBtn.text = "▶"
            controlsBar.visibility = View.VISIBLE
            mainHandler.removeCallbacks(progressUpdater)
            mainHandler.removeCallbacks(hideControlsRunnable)
        }
        mp.setOnErrorListener { player, what, extra ->
            if (loadGeneration.get() != gen || mediaPlayer !== player) return@setOnErrorListener true
            isPrepared = false
            pausedByLifecycle = false
            mainHandler.removeCallbacks(progressUpdater)
            mainHandler.removeCallbacks(hideControlsRunnable)
            controlsBar.visibility = View.GONE
            showStatus("Media error ($what/$extra)")
            true
        }

        try {
            if (source.startsWith("http://", ignoreCase = true)
                || source.startsWith("https://", ignoreCase = true)
                || source.startsWith("rtsp://", ignoreCase = true)
                || source.startsWith("content://", ignoreCase = true)
                || source.startsWith("file://", ignoreCase = true)
            ) {
                mp.setDataSource(context, Uri.parse(source))
            } else {
                mp.setDataSource(source)
            }
            if (textureView.isAvailable && textureView.surfaceTexture != null) {
                videoSurface?.release()
                videoSurface = Surface(textureView.surfaceTexture)
                mp.setSurface(videoSurface)
            }
            mp.prepareAsync()
        } catch (t: Throwable) {
            if (mediaPlayer === mp) {
                mediaPlayer = null
            }
            isPrepared = false
            pausedByLifecycle = false
            mainHandler.removeCallbacks(progressUpdater)
            mainHandler.removeCallbacks(hideControlsRunnable)
            controlsBar.visibility = View.GONE
            try {
                mp.setSurface(null)
            } catch (_: Throwable) {
            }
            try {
                mp.release()
            } catch (_: Throwable) {
            }
            showStatus("Cannot play: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun attachSurfaceAndStartIfReady() {
        val mp = mediaPlayer ?: return
        val surf = videoSurface ?: return
        try {
            mp.setSurface(surf)
        } catch (_: Throwable) {
        }
    }

    private fun applyAspectRatioTransform(viewW: Int, viewH: Int) {
        if (viewW <= 0 || viewH <= 0 || videoWidth <= 0 || videoHeight <= 0) return
        val viewAspect = viewW.toFloat() / viewH.toFloat()
        val videoAspect = videoWidth.toFloat() / videoHeight.toFloat()
        val scaleX: Float
        val scaleY: Float
        if (videoAspect > viewAspect) {
            scaleX = 1f
            scaleY = viewAspect / videoAspect
        } else {
            scaleX = videoAspect / viewAspect
            scaleY = 1f
        }
        val matrix = Matrix()
        matrix.setScale(scaleX, scaleY, viewW / 2f, viewH / 2f)
        textureView.setTransform(matrix)
    }

    private fun togglePlayPause() {
        val mp = mediaPlayer ?: return
        if (!isPrepared) return
        pausedByLifecycle = false
        try {
            if (mp.isPlaying) {
                mp.pause()
                isUserPaused = true
                isPlaybackCompleted = false
                playPauseBtn.text = "▶"
                mainHandler.removeCallbacks(progressUpdater)
            } else {
                mp.start()
                isUserPaused = false
                isPlaybackCompleted = false
                playPauseBtn.text = "⏸"
                mainHandler.removeCallbacks(progressUpdater)
                mainHandler.post(progressUpdater)
            }
        } catch (_: Throwable) {
        }
    }

    private fun seekBy(deltaMs: Int) {
        val mp = mediaPlayer ?: return
        if (!isPrepared) return
        try {
            val dur = safeDurationMs()
            val next = (mp.currentPosition + deltaMs).coerceIn(0, if (dur > 0) dur else Int.MAX_VALUE)
            mp.seekTo(next)
            updateProgressUi()
        } catch (_: Throwable) {
        }
    }

    private fun toggleMute() {
        isMuted = !isMuted
        applyMuteState()
        muteBtn.text = if (isMuted) "🔇" else "🔊"
    }

    private fun applyMuteState() {
        val vol = if (isMuted) 0f else 1f
        try {
            mediaPlayer?.setVolume(vol, vol)
        } catch (_: Throwable) {
        }
    }

    private fun toggleControlsVisibility() {
        if (controlsBar.visibility == View.VISIBLE) {
            controlsBar.visibility = View.GONE
            mainHandler.removeCallbacks(hideControlsRunnable)
        } else {
            controlsBar.visibility = View.VISIBLE
            updateProgressUi()
            scheduleHideControls()
        }
    }

    private fun scheduleHideControls() {
        mainHandler.removeCallbacks(hideControlsRunnable)
        mainHandler.postDelayed(hideControlsRunnable, 3000L)
    }

    private fun safeIsPlaying(): Boolean {
        return try {
            mediaPlayer?.isPlaying == true
        } catch (_: Throwable) {
            false
        }
    }

    private fun safeDurationMs(): Int {
        return try {
            mediaPlayer?.duration ?: 0
        } catch (_: Throwable) {
            0
        }
    }

    private fun safeCurrentPositionMs(): Int {
        return try {
            mediaPlayer?.currentPosition?.coerceAtLeast(0) ?: 0
        } catch (_: Throwable) {
            0
        }
    }

    private fun updateProgressUi() {
        if (isUserSeeking || !isPrepared) return
        val mp = mediaPlayer ?: return
        try {
            val pos = mp.currentPosition.coerceAtLeast(0)
            val dur = mp.duration
            if (dur > 0) {
                seekBar.progress = ((pos.toLong() * 1000L) / dur).toInt().coerceIn(0, 1000)
                timeLabel.text = formatTimePair(pos, dur)
            } else {
                timeLabel.text = formatMs(pos)
            }
        } catch (_: Throwable) {
        }
    }

    private fun loadImageAsync(source: String, gen: Int) {
        imageLoadExecutor.execute {
            if (loadGeneration.get() != gen) return@execute
            try {
                val drawable: Drawable?
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val decSource = when {
                        source.startsWith("http://", true) || source.startsWith("https://", true) -> {
                            val bytes = downloadBounded(source, MAX_REMOTE_IMAGE_BYTES)
                            ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes))
                        }
                        source.startsWith("content://", true) -> {
                            ImageDecoder.createSource(context.contentResolver, Uri.parse(source))
                        }
                        else -> {
                            val path = if (source.startsWith("file://", true)) Uri.parse(source).path ?: source else source
                            ImageDecoder.createSource(File(path))
                        }
                    }
                    drawable = ImageDecoder.decodeDrawable(decSource) { decoder, info, _ ->
                        val maxDim = 2048
                        val w = info.size.width
                        val h = info.size.height
                        if (w > maxDim || h > maxDim) {
                            val scale = minOf(maxDim.toFloat() / w, maxDim.toFloat() / h)
                            decoder.setTargetSize(
                                maxOf(1, (w * scale).toInt()),
                                maxOf(1, (h * scale).toInt())
                            )
                        }
                    }
                } else {
                    val bmp = when {
                        source.startsWith("http://", true) || source.startsWith("https://", true) -> {
                            val bytes = downloadBounded(source, MAX_REMOTE_IMAGE_BYTES)
                            decodeDownsampledBytes(bytes)
                        }
                        source.startsWith("content://", true) -> {
                            val bytes = context.contentResolver.openInputStream(Uri.parse(source))?.use { input ->
                                readStreamBounded(input, MAX_REMOTE_IMAGE_BYTES)
                            } ?: throw IllegalStateException("Cannot open content URI")
                            decodeDownsampledBytes(bytes)
                        }
                        else -> {
                            val path = if (source.startsWith("file://", true)) Uri.parse(source).path ?: source else source
                            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            BitmapFactory.decodeFile(path, opts)
                            var sample = 1
                            while (sample < 1024 && (opts.outWidth / sample > 2048 || opts.outHeight / sample > 2048)) {
                                sample = sample shl 1
                            }
                            BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
                        }
                    }
                    drawable = bmp?.let { android.graphics.drawable.BitmapDrawable(resources, it) }
                }

                mainHandler.post {
                    if (loadGeneration.get() != gen) return@post
                    if (drawable == null) {
                        showStatus("Failed to decode image")
                        return@post
                    }
                    showStatus(null)
                    activeAnimatedDrawable = drawable
                    imageView.setImageDrawable(drawable)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                        && drawable is AnimatedImageDrawable
                        && !isLifecyclePaused
                        && !pausedByLifecycle
                    ) {
                        drawable.start()
                    }
                }
            } catch (err: Throwable) {
                mainHandler.post {
                    if (loadGeneration.get() != gen) return@post
                    showStatus("Image error: ${err.message ?: err.javaClass.simpleName}")
                }
            }
        }
    }

    companion object {
        private const val MAX_REMOTE_IMAGE_BYTES = 16 * 1024 * 1024
        private const val MAX_IMAGE_REDIRECTS = 5
        private val imageLoadExecutor: ExecutorService = Executors.newFixedThreadPool(2) { r ->
            Thread(r, "TermuxMediaImageLoader").apply { isDaemon = true }
        }
        private val IMAGE_EXTENSIONS = setOf(
            "png", "jpg", "jpeg", "webp", "gif", "bmp", "avif", "heic", "heif"
        )

        @JvmStatic
        fun isImageSource(source: String): Boolean {
            val clean = source.substringBefore('?').substringBefore('#')
            val dot = clean.lastIndexOf('.')
            if (dot < 0 || dot == clean.lastIndex) return false
            val ext = clean.substring(dot + 1).lowercase(Locale.ROOT)
            return ext in IMAGE_EXTENSIONS
        }

        private fun decodeDownsampledBytes(bytes: ByteArray): android.graphics.Bitmap? {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            var sample = 1
            while (sample < 1024 && (opts.outWidth / sample > 2048 || opts.outHeight / sample > 2048)) {
                sample = sample shl 1
            }
            val decOpts = BitmapFactory.Options().apply { inSampleSize = sample }
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decOpts)
        }

        private fun readStreamBounded(input: java.io.InputStream, maxBytes: Int): ByteArray {
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                if (n == 0) continue
                total += n
                if (total > maxBytes) throw IllegalStateException("Image exceeds ${maxBytes / (1024 * 1024)}MB limit")
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }

        internal fun resolveRedirectUrl(base: URL, location: String): URL {
            return when {
                location.startsWith("?") -> {
                    val basePath = base.path.ifEmpty { "/" }
                    URL(base, "$basePath$location")
                }
                location.startsWith("#") -> {
                    val basePath = base.path.ifEmpty { "/" }
                    val queryPart = if (base.query.isNullOrEmpty()) "" else "?${base.query}"
                    URL(base, "$basePath$queryPart$location")
                }
                else -> URL(base, location)
            }
        }

        internal fun downloadBounded(
            urlStr: String,
            maxBytes: Int,
            connectionOpener: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection }
        ): ByteArray {
            var currentUrl = URL(urlStr)
            var redirects = 0
            while (true) {
                val scheme = currentUrl.protocol.lowercase(Locale.ROOT)
                if (scheme != "http" && scheme != "https") {
                    throw IOException("Unsupported URL scheme: $scheme")
                }
                if (currentUrl.host.isNullOrEmpty()) {
                    throw IOException("Invalid URL: missing host")
                }
                val conn = connectionOpener(currentUrl).apply {
                    connectTimeout = 5000
                    readTimeout = 10000
                    instanceFollowRedirects = false
                }
                try {
                    val code = conn.responseCode
                    if (code == HttpURLConnection.HTTP_MOVED_PERM
                        || code == HttpURLConnection.HTTP_MOVED_TEMP
                        || code == HttpURLConnection.HTTP_SEE_OTHER
                        || code == 307
                        || code == 308
                    ) {
                        if (redirects >= MAX_IMAGE_REDIRECTS) {
                            throw IOException("Too many redirects")
                        }
                        val location = conn.getHeaderField("Location")?.trim()
                        if (location.isNullOrEmpty()) {
                            throw IOException("Redirect missing Location header (HTTP $code)")
                        }
                        currentUrl = resolveRedirectUrl(currentUrl, location)
                        redirects++
                        continue
                    }
                    if (code !in 200..299) {
                        throw IOException("HTTP $code")
                    }
                    val contentLength = conn.contentLengthLong
                    if (contentLength > maxBytes) {
                        throw IllegalStateException("Image exceeds ${maxBytes / (1024 * 1024)}MB limit")
                    }
                    conn.inputStream.use { input ->
                        return readStreamBounded(input, maxBytes)
                    }
                } finally {
                    conn.disconnect()
                }
            }
        }

        private fun formatMs(ms: Int): String {
            val totalSec = (ms / 1000).coerceAtLeast(0)
            val mins = totalSec / 60
            val secs = totalSec % 60
            return String.format(Locale.ROOT, "%02d:%02d", mins, secs)
        }

        private fun formatTimePair(posMs: Int, durMs: Int): String {
            return "${formatMs(posMs)} / ${formatMs(durMs)}"
        }
    }
}
