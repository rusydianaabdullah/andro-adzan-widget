package com.rusydiana.adzantime.alarm

import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import androidx.core.app.ServiceCompat
import android.content.pm.ServiceInfo
import com.rusydiana.adzantime.R
import com.rusydiana.adzantime.data.AdzanSound
import com.rusydiana.adzantime.data.Settings
import com.rusydiana.adzantime.prayer.Prayer

/**
 * Plays one adzan through the alarm stream, in the foreground so the system does not kill it
 * mid-call. A "Stop" action and a wake lock keep it predictable on a locked phone.
 */
class AdzanService : Service() {

    private var player: MediaPlayer? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        val prayer = Prayer.fromKey(intent?.getStringExtra(EXTRA_PRAYER))
        val isJumuah = intent?.getBooleanExtra(EXTRA_JUMUAH, false) == true
        val sound = AdzanSound.fromName(intent?.getStringExtra(EXTRA_SOUND), AdzanSound.MAKKAH)
        val uri = soundUri(this, sound)
        if (uri == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        startAsForeground(prayer, isJumuah)
        play(uri)
        return START_NOT_STICKY
    }

    private fun startAsForeground(prayer: Prayer?, isJumuah: Boolean) {
        AdzanNotifier.ensureChannels(this)
        val label = when {
            isJumuah -> getString(R.string.notif_title_jumuah)
            prayer != null -> getString(R.string.notif_title_adzan, getString(prayer.labelRes))
            else -> getString(R.string.app_name)
        }
        val stopIntent = stopPendingIntent(this)
        val notification = NotificationCompat.Builder(this, AdzanNotifier.CHANNEL_PLAYBACK)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(label)
            .setContentText(getString(R.string.playing_adzan))
            .setOngoing(true)
            .addAction(0, getString(R.string.action_stop), stopIntent)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this, AdzanNotifier.NOTIF_PLAYBACK, notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
            )
        } else {
            startForeground(AdzanNotifier.NOTIF_PLAYBACK, notification)
        }
    }

    private fun play(uri: Uri) {
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "adzantime:playback")
            .also { it.acquire(WAKE_LOCK_TIMEOUT_MS) }

        // Assigned before it is configured: prepare() throws on a custom sound the user has
        // since deleted, and an unreferenced MediaPlayer is one onDestroy cannot release.
        val mediaPlayer = MediaPlayer()
        player = mediaPlayer
        val started = runCatching {
            mediaPlayer.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            mediaPlayer.setDataSource(this@AdzanService, uri)
            mediaPlayer.setOnCompletionListener { stopSelf() }
            mediaPlayer.setOnErrorListener { _, _, _ -> stopSelf(); true }
            mediaPlayer.prepare()
            mediaPlayer.start()
        }.isSuccess
        if (started) playingState.value = true else stopSelf()
    }

    override fun onDestroy() {
        playingState.value = false
        player?.runCatching { stop() }
        player?.release()
        player = null
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
        super.onDestroy()
    }

    companion object {
        /**
         * A safety net for a service killed without [onDestroy], not a budget: the longest
         * bundled adzan runs under five minutes, and a partial wake lock left holding the CPU
         * for a quarter of an hour is the app's single largest avoidable battery cost.
         */
        private const val WAKE_LOCK_TIMEOUT_MS = 6 * 60 * 1000L

        private const val ACTION_STOP = "com.rusydiana.adzantime.STOP_PLAYBACK"
        private const val EXTRA_PRAYER = "prayer"
        private const val EXTRA_JUMUAH = "jumuah"
        private const val EXTRA_SOUND = "sound"

        private val playingState = MutableStateFlow(false)

        /**
         * True while an adzan is actually sounding. [com.rusydiana.adzantime.ui.AdzanAlarmActivity]
         * watches it so the alarm face can close itself instead of holding the screen awake
         * until someone comes back to the phone.
         */
        val playing: StateFlow<Boolean> = playingState.asStateFlow()

        /**
         * Silences the adzan from wherever a notification can reach: the Stop action, and the
         * swipe that dismisses the alert. Safe when nothing is playing — the service simply
         * starts, finds [ACTION_STOP] and stops again.
         */
        fun stopPendingIntent(context: Context): PendingIntent = PendingIntent.getService(
            context, 0,
            Intent(context, AdzanService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        /**
         * Where a choice actually plays from: a bundled raw resource, or the user's own file.
         * Null means nothing to play — SILENT, or a custom sound that was never set.
         */
        fun soundUri(context: Context, sound: AdzanSound): Uri? = when {
            sound.isCustom -> Settings.get(context).customSoundUri?.let(Uri::parse)
            sound.rawRes != null ->
                Uri.parse("android.resource://${context.packageName}/${sound.rawRes}")
            else -> null
        }

        fun start(context: Context, prayer: Prayer, isJumuah: Boolean, sound: AdzanSound) {
            val intent = Intent(context, AdzanService::class.java).apply {
                putExtra(EXTRA_PRAYER, prayer.key)
                putExtra(EXTRA_JUMUAH, isJumuah)
                putExtra(EXTRA_SOUND, sound.name)
            }
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, AdzanService::class.java))
        }

        /** Used by the settings screen to audition a sound. */
        fun preview(context: Context, sound: AdzanSound) {
            val uri = soundUri(context, sound) ?: return
            PreviewPlayer.play(context, uri)
        }
    }
}

/** A tiny separate player for the settings screen, so previews never touch the alarm service. */
object PreviewPlayer {
    private var player: MediaPlayer? = null

    fun play(context: Context, uri: Uri) {
        stop()
        player = MediaPlayer.create(context, uri)?.apply {
            setOnCompletionListener { stop() }
            start()
        }
    }

    fun stop() {
        player?.runCatching { if (isPlaying) stop() }
        player?.release()
        player = null
    }
}
