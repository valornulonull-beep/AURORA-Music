package com.aurora.music

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.audiofx.Equalizer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionToken
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private val statsHandler = Handler(Looper.getMainLooper())
    private var lastStatsTick = 0L
    private var lastStatsPath: String? = null
    private val statsTicker = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            val current = player?.currentMediaItem?.mediaId
            val delta = if (lastStatsTick == 0L) 0L else (now - lastStatsTick).coerceAtMost(5_000L)
            if (player?.isPlaying == true && !lastStatsPath.isNullOrBlank()) {
                PlaybackStats.add(this@PlaybackService, lastStatsPath!!, delta)
            }
            lastStatsTick = now
            lastStatsPath = current
            statsHandler.postDelayed(this, 1_000L)
        }
    }
    private var player: ExoPlayer? = null
    private var mediaSession: MediaSession? = null
    private var equalizer: Equalizer? = null
    private var sleepRunnable: Runnable? = null
    private var fadeStartedAt = 0L
    private var fadeFrom = 1f
    private var fadeTo = 1f
    private var fadeLengthMs = 0L
    private var fadeOutStartedForPath: String? = null

    private val fadeTicker = object : Runnable {
        override fun run() {
            val exo = player
            val prefs = getSharedPreferences("aurora_player", Context.MODE_PRIVATE)
            val configured = prefs.getLong("fade_ms", 0L).coerceIn(0L, 10_000L)
            if (exo != null && exo.isPlaying && configured > 0L && exo.duration > 0L) {
                val path = exo.currentMediaItem?.mediaId
                val remaining = exo.duration - exo.currentPosition
                if (remaining in 1..configured && path != null && fadeOutStartedForPath != path) {
                    fadeOutStartedForPath = path
                    beginFade(1f, 0f, configured.coerceAtMost(remaining))
                } else if (path != null && path == fadeOutStartedForPath && remaining > configured + 250L && fadeTo == 0f) {
                    // Se o usuário procurar para trás antes do fim, cancela o fade de saída.
                    fadeLengthMs = 0L
                    exo.volume = 1f
                    fadeOutStartedForPath = null
                }
            }
            statsHandler.postDelayed(this, 80L)
        }
    }

    private fun beginFade(from: Float, to: Float, durationMs: Long) {
        fadeStartedAt = SystemClock.elapsedRealtime()
        fadeFrom = from
        fadeTo = to
        fadeLengthMs = durationMs.coerceAtLeast(1L)
    }

    private val volumeTicker = object : Runnable {
        override fun run() {
            val exo = player
            if (exo != null && fadeLengthMs > 0L) {
                if (!exo.isPlaying) {
                    // Pausa não consome a duração do fade.
                    fadeStartedAt += 40L
                } else {
                    val fraction = ((SystemClock.elapsedRealtime() - fadeStartedAt).toFloat() / fadeLengthMs).coerceIn(0f, 1f)
                    exo.volume = fadeFrom + (fadeTo - fadeFrom) * fraction
                    if (fraction >= 1f) fadeLengthMs = 0L
                }
            }
            statsHandler.postDelayed(this, 40L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        val exo = ExoPlayer.Builder(this)
            .setAudioAttributes(AudioAttributes.DEFAULT, /* handleAudioFocus = */ true) // pausa em chamadas
            .setHandleAudioBecomingNoisy(true) // pausa ao desconectar o fone
            .build()
        player = exo
        exo.addListener(object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                ensureEqualizer(audioSessionId)
            }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                mediaItem?.mediaId?.let { PlaybackStats.recordHistory(this@PlaybackService, it) }
                fadeOutStartedForPath = null
                val fade = getSharedPreferences("aurora_player", Context.MODE_PRIVATE).getLong("fade_ms", 0L)
                if (fade > 0L) {
                    exo.volume = 0f
                    beginFade(0f, 1f, fade)
                } else exo.volume = 1f
            }
        })
        val openPlayerIntent = Intent(this, MainActivity::class.java).apply {
            action = MainActivity.ACTION_OPEN_PLAYER
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPlayerPendingIntent = PendingIntent.getActivity(
            this,
            4102,
            openPlayerIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        mediaSession = MediaSession.Builder(this, exo)
            .setSessionActivity(openPlayerPendingIntent)
            .build()
        lastStatsTick = SystemClock.elapsedRealtime()
        statsHandler.post(statsTicker)
        statsHandler.post(fadeTicker)
        statsHandler.post(volumeTicker)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_SET_SLEEP_TIMER -> {
                val minutes = intent.getIntExtra(EXTRA_TIMER_MINUTES, 0).coerceIn(1, 720)
                sleepRunnable?.let(statsHandler::removeCallbacks)
                sleepRunnable = Runnable {
                    player?.pause()
                    player?.seekTo(0L)
                    sleepRunnable = null
                }.also { statsHandler.postDelayed(it, minutes * 60_000L) }
            }
            ACTION_CANCEL_SLEEP_TIMER -> {
                sleepRunnable?.let(statsHandler::removeCallbacks)
                sleepRunnable = null
            }
            ACTION_SET_EQUALIZER_ENABLED -> setEqualizerEnabled(intent.getBooleanExtra(EXTRA_EQUALIZER_ENABLED, false))
            ACTION_SET_EQUALIZER_BAND -> setEqualizerBand(intent.getIntExtra(EXTRA_EQUALIZER_BAND, 0), intent.getIntExtra(EXTRA_EQUALIZER_LEVEL, 0))
            ACTION_SET_FADE -> getSharedPreferences("aurora_player", Context.MODE_PRIVATE).edit()
                .putLong("fade_ms", intent.getLongExtra(EXTRA_FADE_MS, 0L).coerceIn(0L, 10_000L)).apply()
        }
        return super.onStartCommand(intent, flags, startId)
    }

    private fun ensureEqualizer(sessionId: Int) {
        if (sessionId <= 0) return
        try {
            equalizer?.release()
            val effect = Equalizer(0, sessionId)
            equalizer = effect
            val prefs = getSharedPreferences("aurora_player", Context.MODE_PRIVATE)
            effect.enabled = prefs.getBoolean("eq_enabled", false)
            val count = effect.numberOfBands.toInt()
            val min = effect.bandLevelRange[0]
            val max = effect.bandLevelRange[1]
            for (index in 0 until count) {
                val level = prefs.getInt("eq_$index", 0).coerceIn(min.toInt(), max.toInt())
                effect.setBandLevel(index.toShort(), level.toShort())
            }
        } catch (_: Exception) {
            equalizer?.release()
            equalizer = null
        }
    }

    fun setEqualizerEnabled(enabled: Boolean) {
        getSharedPreferences("aurora_player", Context.MODE_PRIVATE).edit().putBoolean("eq_enabled", enabled).apply()
        try { equalizer?.enabled = enabled } catch (_: Exception) { }
    }

    fun setEqualizerBand(band: Int, level: Int) {
        val effect = equalizer ?: return
        try {
            if (band in 0 until effect.numberOfBands.toInt()) {
                val range = effect.bandLevelRange
                val bounded = level.coerceIn(range[0].toInt(), range[1].toInt())
                effect.setBandLevel(band.toShort(), bounded.toShort())
                getSharedPreferences("aurora_player", Context.MODE_PRIVATE).edit().putInt("eq_$band", bounded).apply()
            }
        } catch (_: Exception) { }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onTaskRemoved(rootIntent: android.content.Intent?) {
        // Se o usuário fechou o app e nada está tocando, encerra o serviço.
        val p = player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        statsHandler.removeCallbacks(statsTicker)
        statsHandler.removeCallbacks(fadeTicker)
        statsHandler.removeCallbacks(volumeTicker)
        sleepRunnable?.let(statsHandler::removeCallbacks)
        equalizer?.release()
        equalizer = null
        mediaSession?.release()
        player?.release()
        mediaSession = null
        player = null
        super.onDestroy()
    }

    companion object {
        const val ACTION_SET_SLEEP_TIMER = "com.aurora.music.action.SET_SLEEP_TIMER"
        const val ACTION_CANCEL_SLEEP_TIMER = "com.aurora.music.action.CANCEL_SLEEP_TIMER"
        const val EXTRA_TIMER_MINUTES = "minutes"
        const val ACTION_SET_EQUALIZER_ENABLED = "com.aurora.music.action.SET_EQ_ENABLED"
        const val ACTION_SET_EQUALIZER_BAND = "com.aurora.music.action.SET_EQ_BAND"
        const val EXTRA_EQUALIZER_ENABLED = "enabled"
        const val EXTRA_EQUALIZER_BAND = "band"
        const val EXTRA_EQUALIZER_LEVEL = "level"
        const val ACTION_SET_FADE = "com.aurora.music.action.SET_FADE"
        const val EXTRA_FADE_MS = "fade_ms"
    }
}

data class QueueEntry(val path: String, val title: String, val artist: String)

data class PlayerUi(
    val hasItem: Boolean = false,
    val isPlaying: Boolean = false,
    val title: String = "",
    val artist: String = "",
    val currentPath: String? = null,
    val durationMs: Long = 0L,
    val shuffle: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val queue: List<QueueEntry> = emptyList(),
    val queueIndex: Int = 0,
    val equalizerBands: Int = 5,
    val equalizerEnabled: Boolean = false
)

/** Ponte entre a interface e o serviço de reprodução. Use sempre a partir da thread principal. */
object PlaybackClient {
    private var controller: MediaController? = null
    private var connecting = false
    private val pendingActions = mutableListOf<() -> Unit>()

    private val _state = MutableStateFlow(PlayerUi())
    val state: StateFlow<PlayerUi> = _state.asStateFlow()

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = refresh()
    }

    fun connect(context: Context) {
        if (controller != null || connecting) return
        connecting = true
        val app = context.applicationContext
        val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
        val future = MediaController.Builder(app, token).buildAsync()
        future.addListener({
            try {
                val c = future.get()
                c.addListener(listener)
                controller = c
                refresh()
                pendingActions.toList().forEach { action ->
                    try { action() } catch (_: Exception) { }
                }
                pendingActions.clear()
            } catch (_: Exception) {
                // sem conexão com o serviço; a próxima tentativa de tocar reconecta
            } finally {
                connecting = false
            }
        }, ContextCompat.getMainExecutor(app))
    }

    fun playQueue(context: Context, tracks: List<Track>, startIndex: Int, shuffle: Boolean = false) {
        if (tracks.isEmpty()) return
        val items = tracks.map { t ->
            MediaItem.Builder()
                .setMediaId(t.path)
                .setUri(Uri.fromFile(File(t.path)))
                .setMediaMetadata(
                    MediaMetadata.Builder().setTitle(t.title).setArtist(t.artist).setAlbumTitle(t.album)
                        .setArtworkUri(t.coverPath?.let { Uri.fromFile(File(it)) }).build()
                )
                .build()
        }
        val start = startIndex.coerceIn(0, items.lastIndex)
        val run = {
            controller?.let { c ->
                c.shuffleModeEnabled = shuffle
                c.setMediaItems(items, start, 0L)
                c.prepare()
                c.play()
            }
        }
        if (controller != null) run() else {
            pendingActions += { run() }
            connect(context)
        }
    }

    fun addToQueue(context: Context, tracks: List<Track>) {
        if (tracks.isEmpty()) return
        val action: () -> Unit = {
            val c = controller
            if (c != null) {
                val items = tracks.map { t ->
                    MediaItem.Builder().setMediaId(t.path).setUri(Uri.fromFile(File(t.path)))
                        .setMediaMetadata(MediaMetadata.Builder().setTitle(t.title).setArtist(t.artist)
                            .setAlbumTitle(t.album).setArtworkUri(t.coverPath?.let { Uri.fromFile(File(it)) }).build())
                        .build()
                }
                if (items.isNotEmpty()) c.addMediaItems(items)
            }
        }
        if (controller != null) action() else {
            pendingActions += action
            connect(context)
        }
    }

    fun playQueueItem(index: Int) {
        val c = controller ?: return
        if (index in 0 until c.mediaItemCount) {
            c.seekToDefaultPosition(index)
            c.play()
        }
    }

    fun removeQueueItem(index: Int) {
        val c = controller ?: return
        if (index in 0 until c.mediaItemCount) c.removeMediaItem(index)
    }

    fun moveQueueItem(from: Int, to: Int) {
        val c = controller ?: return
        if (from in 0 until c.mediaItemCount && to in 0 until c.mediaItemCount && from != to) c.moveMediaItem(from, to)
    }

    fun setFadeTransition(context: Context, milliseconds: Long) {
        context.startService(Intent(context, PlaybackService::class.java).apply {
            action = PlaybackService.ACTION_SET_FADE
            putExtra(PlaybackService.EXTRA_FADE_MS, milliseconds)
        })
    }

    fun setSleepTimer(context: Context, minutes: Int) {
        context.startService(Intent(context, PlaybackService::class.java).apply {
            action = PlaybackService.ACTION_SET_SLEEP_TIMER
            putExtra(PlaybackService.EXTRA_TIMER_MINUTES, minutes)
        })
    }

    fun cancelSleepTimer(context: Context) {
        context.startService(Intent(context, PlaybackService::class.java).apply { action = PlaybackService.ACTION_CANCEL_SLEEP_TIMER })
    }

    fun setEqualizerEnabled(context: Context, enabled: Boolean) {
        context.startService(Intent(context, PlaybackService::class.java).apply {
            action = ACTION_SET_EQUALIZER_ENABLED
            putExtra(EXTRA_EQUALIZER_ENABLED, enabled)
        })
    }

    fun setEqualizerBand(context: Context, band: Int, level: Int) {
        context.startService(Intent(context, PlaybackService::class.java).apply {
            action = ACTION_SET_EQUALIZER_BAND
            putExtra(EXTRA_EQUALIZER_BAND, band)
            putExtra(EXTRA_EQUALIZER_LEVEL, level)
        })
    }

    fun togglePlay() {
        val c = controller ?: return
        if (c.isPlaying) c.pause() else c.play()
    }

    fun next() { controller?.seekToNextMediaItem() }

    fun previous() {
        val c = controller ?: return
        // Comportamento padrão de players: se já passou de 3 s, volta ao início da faixa.
        if (c.currentPosition > 3000) c.seekTo(0) else c.seekToPreviousMediaItem()
    }

    fun seekTo(ms: Long) { controller?.seekTo(ms) }

    fun toggleShuffle() { controller?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled } }

    fun cycleRepeat() {
        val c = controller ?: return
        c.repeatMode = when (c.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    fun position(): Long = controller?.currentPosition ?: 0L

    private fun refresh() {
        val c = controller ?: return
        val item = c.currentMediaItem
        val queue = (0 until c.mediaItemCount).map { index ->
            val media = c.getMediaItemAt(index)
            QueueEntry(media.mediaId, media.mediaMetadata.title?.toString().orEmpty(), media.mediaMetadata.artist?.toString().orEmpty())
        }
        _state.value = PlayerUi(
            hasItem = item != null,
            isPlaying = c.isPlaying,
            title = item?.mediaMetadata?.title?.toString().orEmpty(),
            artist = item?.mediaMetadata?.artist?.toString().orEmpty(),
            currentPath = item?.mediaId,
            durationMs = c.duration.coerceAtLeast(0L),
            shuffle = c.shuffleModeEnabled,
            repeatMode = c.repeatMode,
            queue = queue,
            queueIndex = c.currentMediaItemIndex.coerceAtLeast(0)
        )
    }


    private const val ACTION_SET_EQUALIZER_ENABLED = "com.aurora.music.action.SET_EQ_ENABLED"
    private const val ACTION_SET_EQUALIZER_BAND = "com.aurora.music.action.SET_EQ_BAND"
    private const val EXTRA_EQUALIZER_ENABLED = "enabled"
    private const val EXTRA_EQUALIZER_BAND = "band"
    private const val EXTRA_EQUALIZER_LEVEL = "level"
}
