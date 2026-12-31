package com.seshbud.ai

/**
 * 2.9.0 Stage C — procedural soundscape playback.
 *
 * A foreground service (mediaPlayback) generating PCM on the fly
 * with [StageCLogic.SoundscapeSynth] — no audio assets, works
 * offline, keeps playing with the screen off or while Juan uses
 * breathing / wind-down / Ground Me. Notification carries a Stop
 * action; tapping it opens the app. Sleep timer fades out over
 * the last 30 seconds, then the service stops itself cleanly.
 *
 * Battery honesty: generated audio still uses the speaker and a
 * little CPU. The UI says so; the timer is the guardrail.
 */

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.IBinder
import androidx.compose.runtime.mutableStateOf
import kotlin.math.roundToInt

internal object SoundscapePlayer {
    /** Observable player state for the Toolkit page. */
    data class State(
        val playing: Boolean = false,
        val paused: Boolean = false,
        val kind: StageCLogic.SoundscapeKind = StageCLogic.SoundscapeKind.RAIN,
        val volume: Float = 0.7f,
        val timerMinutes: Int = 0,
        val remainingSeconds: Long? = null,
        val status: String = ""
    )

    val state = mutableStateOf(State())

    fun play(
        context: Context,
        kind: StageCLogic.SoundscapeKind,
        volume: Float,
        timerMinutes: Int
    ) {
        val intent = Intent(context, SoundscapeService::class.java).apply {
            action = SoundscapeService.ACTION_PLAY
            putExtra(SoundscapeService.EXTRA_KIND, kind.id)
            putExtra(SoundscapeService.EXTRA_VOLUME, volume)
            putExtra(SoundscapeService.EXTRA_TIMER_MIN, timerMinutes)
        }
        try {
            context.startForegroundService(intent)
        } catch (e: Exception) {
            state.value = state.value.copy(
                status = "Couldn't start the soundscape: " +
                    (e.message ?: "the system refused background playback."))
        }
    }

    fun pause(context: Context) = send(context, SoundscapeService.ACTION_PAUSE)
    fun resume(context: Context) = send(context, SoundscapeService.ACTION_RESUME)
    fun stop(context: Context) = send(context, SoundscapeService.ACTION_STOP)

    fun setVolume(context: Context, volume: Float) {
        state.value = state.value.copy(volume = StageCLogic.clampVolume(volume))
        if (!state.value.playing) return
        val intent = Intent(context, SoundscapeService::class.java).apply {
            action = SoundscapeService.ACTION_VOLUME
            putExtra(SoundscapeService.EXTRA_VOLUME, volume)
        }
        try { context.startService(intent) } catch (_: Exception) { }
    }

    private fun send(context: Context, action: String) {
        try {
            context.startService(
                Intent(context, SoundscapeService::class.java)
                    .setAction(action))
        } catch (e: Exception) {
            state.value = state.value.copy(
                status = "Couldn't reach the soundscape player: " +
                    (e.message ?: "unknown error"))
        }
    }
}

internal class SoundscapeService : Service() {

    companion object {
        const val ACTION_PLAY = "com.seshbud.ai.SOUNDSCAPE_PLAY"
        const val ACTION_PAUSE = "com.seshbud.ai.SOUNDSCAPE_PAUSE"
        const val ACTION_RESUME = "com.seshbud.ai.SOUNDSCAPE_RESUME"
        const val ACTION_STOP = "com.seshbud.ai.SOUNDSCAPE_STOP"
        const val ACTION_VOLUME = "com.seshbud.ai.SOUNDSCAPE_VOLUME"
        const val EXTRA_KIND = "kind"
        const val EXTRA_VOLUME = "volume"
        const val EXTRA_TIMER_MIN = "timer_min"
        private const val CHANNEL_ID = "seshbud_soundscape"
        private const val NOTIFICATION_ID = 2901
        private const val SAMPLE_RATE = 22050
        private const val BUFFER_SAMPLES = 2205   // 0.1s chunks
    }

    @Volatile private var running = false
    @Volatile private var paused = false
    @Volatile private var volume = 0.7f
    @Volatile private var kind = StageCLogic.SoundscapeKind.RAIN
    @Volatile private var timerMinutes = 0
    @Volatile private var startedAtMs = 0L
    @Volatile private var pausedAccumMs = 0L
    @Volatile private var pauseBeganMs = 0L
    private var worker: Thread? = null
    private var track: AudioTrack? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopPlayback("Soundscape stopped.")
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_PAUSE -> {
                if (running && !paused) {
                    paused = true
                    pauseBeganMs = System.currentTimeMillis()
                    publish("Paused — tap Play to keep going.")
                    updateNotification()
                }
                return START_NOT_STICKY
            }
            ACTION_RESUME -> {
                if (running && paused) {
                    paused = false
                    pausedAccumMs +=
                        System.currentTimeMillis() - pauseBeganMs
                    publish("Playing ${kind.label.lowercase()}.")
                    updateNotification()
                }
                return START_NOT_STICKY
            }
            ACTION_VOLUME -> {
                volume = StageCLogic.clampVolume(
                    intent.getFloatExtra(EXTRA_VOLUME, volume))
                publish(SoundscapePlayer.state.value.status)
                return START_NOT_STICKY
            }
            else -> {   // ACTION_PLAY (or a bare restart)
                kind = StageCLogic.soundscapeKind(
                    intent?.getStringExtra(EXTRA_KIND))
                volume = StageCLogic.clampVolume(
                    intent?.getFloatExtra(EXTRA_VOLUME, 0.7f) ?: 0.7f)
                timerMinutes = (intent?.getIntExtra(EXTRA_TIMER_MIN, 0) ?: 0)
                    .coerceIn(0, 240)
                startPlayback()
                return START_NOT_STICKY
            }
        }
    }

    private fun elapsedSeconds(): Double {
        if (startedAtMs == 0L) return 0.0
        val now = System.currentTimeMillis()
        val pausedMs = pausedAccumMs +
            if (paused) now - pauseBeganMs else 0L
        return maxOf(0.0, (now - startedAtMs - pausedMs) / 1000.0)
    }

    private fun publish(status: String) {
        val totalSec = timerMinutes * 60.0
        SoundscapePlayer.state.value = SoundscapePlayer.State(
            playing = running,
            paused = paused,
            kind = kind,
            volume = volume,
            timerMinutes = timerMinutes,
            remainingSeconds = if (running && totalSec > 0)
                maxOf(0L, (totalSec - elapsedSeconds()).roundToInt().toLong())
            else null,
            status = status)
    }

    private fun startPlayback() {
        stopWorker()
        ensureChannel()
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION_ID, buildNotification(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                startForeground(NOTIFICATION_ID, buildNotification())
            }
        } catch (e: Exception) {
            SoundscapePlayer.state.value = SoundscapePlayer.State(
                status = "Couldn't start background playback: " +
                    (e.message ?: "the system refused it."))
            stopSelf()
            return
        }
        running = true
        paused = false
        pausedAccumMs = 0L
        startedAtMs = System.currentTimeMillis()
        publish(
            "Playing ${kind.label.lowercase()}" +
                if (timerMinutes > 0)
                    " — fades out in $timerMinutes min."
                else " — no timer, Stop when you're done.")
        worker = Thread({ runAudioLoop() }, "seshbud-soundscape")
            .apply { isDaemon = true; start() }
    }

    private fun runAudioLoop() {
        val synth = StageCLogic.SoundscapeSynth(kind, SAMPLE_RATE)
        val minBuffer = AudioTrack.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT)
        val audioTrack = try {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build())
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build())
                .setBufferSizeInBytes(
                    maxOf(minBuffer, BUFFER_SAMPLES * 4))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (e: Exception) {
            running = false
            publish("Audio couldn't start: " +
                (e.message ?: "no output available."))
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        track = audioTrack
        try {
            audioTrack.play()
            var lastPublishSec = -1L
            while (running) {
                if (paused) {
                    Thread.sleep(120)
                    continue
                }
                val totalSec = timerMinutes * 60.0
                val elapsed = elapsedSeconds()
                if (StageCLogic.timerPhase(elapsed, totalSec) ==
                    StageCLogic.TimerPhase.DONE) {
                    running = false
                    publish("Timer done — soundscape faded out. Sleep well 🌙")
                    break
                }
                val gain = volume *
                    StageCLogic.fadeGain(elapsed, totalSec).toFloat()
                val buffer = synth.nextBuffer(BUFFER_SAMPLES)
                if (gain < 0.999f) {
                    for (i in buffer.indices) {
                        buffer[i] = (buffer[i] * gain).roundToInt()
                            .coerceIn(Short.MIN_VALUE.toInt(),
                                Short.MAX_VALUE.toInt()).toShort()
                    }
                }
                val written = audioTrack.write(buffer, 0, buffer.size)
                if (written < 0) {
                    publish("Audio output stopped (error $written) — " +
                        "tap Play to try again.")
                    running = false
                    break
                }
                val wholeSec = elapsed.roundToInt().toLong()
                if (wholeSec != lastPublishSec && totalSec > 0) {
                    lastPublishSec = wholeSec
                    publish(SoundscapePlayer.state.value.status)
                }
            }
        } catch (_: InterruptedException) {
            // Stop requested; fall through to cleanup.
        } catch (e: Exception) {
            publish("Soundscape stopped: " +
                (e.message ?: "unknown audio error"))
        } finally {
            try { audioTrack.pause() } catch (_: Exception) { }
            try { audioTrack.flush() } catch (_: Exception) { }
            try { audioTrack.release() } catch (_: Exception) { }
            if (track === audioTrack) track = null
            if (!running) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun stopWorker() {
        running = false
        worker?.interrupt()
        worker = null
        try { track?.pause() } catch (_: Exception) { }
        try { track?.flush() } catch (_: Exception) { }
    }

    private fun stopPlayback(status: String) {
        stopWorker()
        paused = false
        startedAtMs = 0L
        SoundscapePlayer.state.value = SoundscapePlayer.State(
            kind = kind, volume = volume, status = status)
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    override fun onDestroy() {
        stopWorker()
        super.onDestroy()
    }

    // --- notification -----------------------------------------------------

    private fun ensureChannel() {
        val manager = getSystemService(NotificationManager::class.java)
            ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID, "Audio playback",
                    NotificationManager.IMPORTANCE_LOW).apply {
                    description =
                        "Background audio playback"
                    setShowBadge(false)
                })
        }
    }

    private fun updateNotification() {
        val manager = getSystemService(NotificationManager::class.java)
            ?: return
        try {
            manager.notify(NOTIFICATION_ID, buildNotification())
        } catch (_: Exception) { /* notification is best-effort */ }
    }

    private fun servicePendingIntent(action: String, requestCode: Int):
        PendingIntent {
        val intent = Intent(this, SoundscapeService::class.java)
            .setAction(action)
        return PendingIntent.getService(
            this, requestCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or
                PendingIntent.FLAG_IMMUTABLE)
    }

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this, 2900, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or
                PendingIntent.FLAG_IMMUTABLE)
        val timerNote = if (timerMinutes > 0)
            " · fades out in $timerMinutes min" else ""
        val hide = StageBLogic.shouldHideRealContent(
            DiscreetMode.isDiscreet(this), DecoyStore.isActive(this))
        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tile_ground)
            .setContentTitle(
                if (hide) "Daily Notes"
                else if (paused) "Soundscape paused"
                else "🌿 ${kind.label}")
            .setContentText(
                if (hide) "Audio is playing."
                else (if (paused) "Tap Play in SeshBud to resume"
                 else "Playing in the background") + timerNote)
            .setContentIntent(openPending)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(
                Notification.Action.Builder(
                    null, if (paused) "Resume" else "Pause",
                    servicePendingIntent(
                        if (paused) ACTION_RESUME else ACTION_PAUSE, 2902))
                    .build())
            .addAction(
                Notification.Action.Builder(
                    null, "Stop",
                    servicePendingIntent(ACTION_STOP, 2903))
                    .build())
        // Media style when the platform supports it (API 26+ does);
        // actions above keep Stop reachable either way.
        builder.style = Notification.MediaStyle()
            .setShowActionsInCompactView(0, 1)
        return builder.build()
    }
}
