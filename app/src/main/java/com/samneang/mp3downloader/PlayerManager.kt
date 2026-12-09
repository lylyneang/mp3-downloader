package com.samneang.mp3downloader

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper

/**
 * Single owner of music playback for the whole app. It lives for the app
 * process lifetime (object singleton), so a song KEEPS PLAYING when the user
 * leaves the speaker screen, switches playlists, or locks the phone — the
 * foreground [PlayerService] keeps the process alive and shows the
 * notification with controls.
 *
 * Rules from Neang (do not change):
 * - Switching playlists on the left NEVER changes what is playing. Only
 *   tapping a DIFFERENT song changes the bar / the song.
 * - The mini-player bar stays visible on every screen until the user
 *   closes it (✕) — closing stops playback.
 * - Queue = the list the song was tapped from (a playlist, or All).
 *   Play All / shuffle / repeat work on that queue.
 */
object PlayerManager {

    const val REPEAT_OFF = 0
    const val REPEAT_ALL = 1
    const val REPEAT_ONE = 2

    interface Listener {
        fun onStateChanged()
    }

    private val listeners = mutableSetOf<Listener>()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var appContext: Context? = null
    private var mediaPlayer: MediaPlayer? = null
    private var audioManager: AudioManager? = null
    private var wasPlayingBeforeFocusLoss = false

    /** The list the current song was tapped from (playlist, or All). */
    var queue: List<DownloadedTrack> = emptyList()
        private set

    /** Play sequence: the queue in order, or shuffled when shuffle is on. */
    private var playOrder: List<DownloadedTrack> = emptyList()
    private var orderPos: Int = -1

    var isPlaying: Boolean = false
        private set
    var shuffle: Boolean = false
        private set
    var repeatMode: Int = REPEAT_OFF
        private set
    var positionMs: Int = 0
        private set
    var durationMs: Int = 0
        private set

    val currentTrack: DownloadedTrack?
        get() = playOrder.getOrNull(orderPos)

    /** Call once from an Activity (idempotent). */
    fun init(context: Context) {
        if (appContext == null) {
            appContext = context.applicationContext
            audioManager =
                appContext?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        }
    }

    fun addListener(l: Listener) {
        listeners.add(l)
    }

    fun removeListener(l: Listener) {
        listeners.remove(l)
    }

    private fun notifyChanged() {
        mainHandler.post { listeners.toList().forEach { it.onStateChanged() } }
    }

    // ---- Progress ticker (updates the seek bar, 2x per second) ----

    private val ticker = object : Runnable {
        override fun run() {
            val mp = mediaPlayer
            if (mp != null && isPlaying) {
                try {
                    positionMs = mp.currentPosition
                    durationMs = mp.duration
                } catch (_: Exception) {
                }
                notifyChanged()
                mainHandler.postDelayed(this, 500)
            }
        }
    }

    private fun startTicker() {
        mainHandler.removeCallbacks(ticker)
        mainHandler.postDelayed(ticker, 500)
    }

    private fun stopTicker() {
        mainHandler.removeCallbacks(ticker)
    }

    // ---- Playback ----

    /**
     * Play [track] from within [tracks] (the queue: a playlist or All).
     * Tapping the SAME track that is already loaded toggles pause/play.
     */
    fun play(context: Context, tracks: List<DownloadedTrack>, track: DownloadedTrack) {
        init(context)
        if (currentTrack?.id == track.id && mediaPlayer != null) {
            togglePlayPause()
            return
        }
        queue = tracks
        rebuildOrder(startTrack = track)
        startTrack(context)
    }

    /** Play the whole [tracks] list from the first song (Play All). */
    fun playAll(context: Context, tracks: List<DownloadedTrack>) {
        init(context)
        if (tracks.isEmpty()) return
        queue = tracks
        rebuildOrder(startTrack = tracks[0])
        startTrack(context)
    }

    private fun rebuildOrder(startTrack: DownloadedTrack) {
        playOrder = if (shuffle) {
            val rest = queue.filter { it.id != startTrack.id }.shuffled()
            listOf(startTrack) + rest
        } else {
            queue
        }
        orderPos = playOrder.indexOfFirst { it.id == startTrack.id }
            .takeIf { it >= 0 } ?: 0
    }

    private fun startTrack(context: Context) {
        val track = currentTrack ?: return
        val ctx = appContext ?: context.applicationContext
        releasePlayer()
        positionMs = 0
        durationMs = track.durationMs.toInt()
        isPlaying = false
        val focus = requestFocus()
        if (!focus) {
            // No audio focus: still try to play; the system may duck us.
        }
        mediaPlayer = try {
            MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                setDataSource(ctx, track.uri)
                setOnPreparedListener {
                    // NOTE: qualified with this@PlayerManager — inside
                    // MediaPlayer.apply, plain `isPlaying` would resolve to
                    // MediaPlayer's synthetic read-only `isPlaying` val.
                    this@PlayerManager.durationMs = it.duration
                    it.start()
                    this@PlayerManager.isPlaying = true
                    startTicker()
                    PlayerService.start(ctx)
                    notifyChanged()
                }
                setOnCompletionListener { onTrackFinished() }
                setOnErrorListener { _, _, _ ->
                    // Skip a broken file instead of getting stuck.
                    stopInternal()
                    notifyChanged()
                    true
                }
                prepareAsync()
            }
        } catch (_: Exception) {
            // File gone or unreadable: skip it instead of crashing.
            stopInternal()
            notifyChanged()
            null
        }
        notifyChanged()
    }

    fun togglePlayPause() {
        val mp = mediaPlayer ?: return
        try {
            if (isPlaying) {
                mp.pause()
                isPlaying = false
                stopTicker()
                positionMs = mp.currentPosition
            } else {
                if (requestFocus()) {
                    mp.start()
                    isPlaying = true
                    startTicker()
                }
            }
        } catch (_: Exception) {
        }
        notifyChanged()
    }

    /** Next song. Manual taps wrap around; auto-advance stops at the end
     *  unless repeat-all is on. Returns false when there is no next song. */
    fun next(manual: Boolean = false): Boolean {
        if (playOrder.isEmpty() || orderPos < 0) return false
        val ctx = appContext ?: return false
        if (orderPos + 1 < playOrder.size) {
            orderPos++
            startTrack(ctx)
            return true
        }
        if (repeatMode == REPEAT_ALL || manual) {
            orderPos = 0
            startTrack(ctx)
            return true
        }
        return false
    }

    /** Previous song (or restart the current one when past 3 seconds). */
    fun prev() {
        if (playOrder.isEmpty() || orderPos < 0) return
        val ctx = appContext ?: return
        if (positionMs > 3000) {
            seekTo(0)
            return
        }
        orderPos = if (orderPos - 1 < 0) playOrder.size - 1 else orderPos - 1
        startTrack(ctx)
    }

    fun seekTo(ms: Int) {
        try {
            mediaPlayer?.seekTo(ms)
            positionMs = ms
        } catch (_: Exception) {
        }
        notifyChanged()
    }

    fun toggleShuffle() {
        shuffle = !shuffle
        val current = currentTrack
        if (current != null && queue.isNotEmpty()) {
            rebuildOrder(startTrack = current)
        }
        notifyChanged()
    }

    /** Cycles repeat OFF -> ALL -> ONE. */
    fun toggleRepeat() {
        repeatMode = when (repeatMode) {
            REPEAT_OFF -> REPEAT_ALL
            REPEAT_ALL -> REPEAT_ONE
            else -> REPEAT_OFF
        }
        notifyChanged()
    }

    private fun onTrackFinished() {
        if (repeatMode == REPEAT_ONE) {
            seekTo(0)
            try {
                mediaPlayer?.start()
                isPlaying = true
                startTicker()
            } catch (_: Exception) {
            }
            notifyChanged()
            return
        }
        if (!next(manual = false)) {
            // End of queue, repeat off: stop, keep the last song loaded so
            // the mini-player bar stays until the user closes it.
            isPlaying = false
            positionMs = 0
            stopTicker()
            notifyChanged()
        }
    }

    /** Close (✕): stop everything, hide the bar, stop the service. */
    fun stop() {
        stopInternal()
        queue = emptyList()
        playOrder = emptyList()
        orderPos = -1
        positionMs = 0
        durationMs = 0
        isPlaying = false
        appContext?.let { PlayerService.stop(it) }
        notifyChanged()
    }

    private fun stopInternal() {
        stopTicker()
        try {
            mediaPlayer?.stop()
        } catch (_: Exception) {
        }
        releasePlayer()
        abandonFocus()
        isPlaying = false
    }

    private fun releasePlayer() {
        try {
            mediaPlayer?.release()
        } catch (_: Exception) {
        }
        mediaPlayer = null
    }

    // ---- Audio focus (pause when another app takes over) ----

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                if (isPlaying) {
                    wasPlayingBeforeFocusLoss = true
                    togglePlayPause()
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                if (wasPlayingBeforeFocusLoss && !isPlaying && mediaPlayer != null) {
                    wasPlayingBeforeFocusLoss = false
                    togglePlayPause()
                }
            }
        }
    }

    private fun requestFocus(): Boolean {
        val am = audioManager ?: return false
        @Suppress("DEPRECATION")
        val r = am.requestAudioFocus(
            focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN
        )
        return r == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonFocus() {
        @Suppress("DEPRECATION")
        audioManager?.abandonAudioFocus(focusListener)
        wasPlayingBeforeFocusLoss = false
    }
}
