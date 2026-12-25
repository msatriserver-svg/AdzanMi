package com.adzannotif.platform.audio

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import com.adzannotif.R
import com.adzannotif.core.prayer.Prayer
import com.adzannotif.domain.model.AdhanVoice
import com.adzannotif.platform.notification.NotificationHelper
import com.adzannotif.platform.receiver.StopAdhanReceiver
import com.adzannotif.presentation.localization.prayerLabel
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * Keeps alarm playback alive after the alarm receiver finishes its callback.
 * Playback ends only when the configured source reports completion, an error is
 * reported, or the user explicitly dismisses/stops the alarm.
 */
@AndroidEntryPoint
class AdhanPlaybackService : Service() {

    @Inject
    lateinit var audioGateway: AudioGateway

    private var volumeKeySession: MediaSession? = null
    private var currentPrayer: Prayer? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val voice = intent?.getStringExtra(EXTRA_VOICE)
            ?.let { name -> runCatching { AdhanVoice.valueOf(name) }.getOrNull() }
            ?: return stopForInvalidRequest(startId)
        val prayer = intent.getStringExtra(EXTRA_PRAYER)
            ?.let { name -> runCatching { Prayer.valueOf(name) }.getOrNull() }
        val prayerTitle = intent.getStringExtra(EXTRA_PRAYER_TITLE)
            ?.takeIf(String::isNotBlank)
            ?: getString(R.string.alarm_default_title)
        val locationName = intent.getStringExtra(EXTRA_LOCATION_NAME)
            ?.takeIf(String::isNotBlank)
            ?: getString(R.string.location_unavailable)
        val customUriString = intent.getStringExtra(EXTRA_CUSTOM_URI)

        startForeground(
            SERVICE_NOTIFICATION_ID,
            buildPlaybackNotification(prayer, prayerTitle, locationName),
        )
        currentPrayer = prayer
        startVolumeKeySession()
        audioGateway.playAdhan(
            voice = voice,
            customUriString = customUriString,
            onCompletion = {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelfResult(startId)
            },
        )
        return START_REDELIVER_INTENT
    }

    /**
     * While the adhan plays, an active media session with its own [VolumeProvider]
     * receives the volume keys, also when the screen is off or locked or another app
     * is open. One volume-down press stops the adhan; volume up raises the alarm volume.
     */
    private fun startVolumeKeySession() {
        if (volumeKeySession != null) return
        runCatching {
            val session = MediaSession(this, TAG)
            volumeKeySession = session
            // The framework only delivers volume changes when a callback is set.
            session.setCallback(object : MediaSession.Callback() {}, Handler(Looper.getMainLooper()))
            session.setPlaybackToRemote(
                object : VolumeProvider(VOLUME_CONTROL_RELATIVE, MAX_VOLUME, MAX_VOLUME / 2) {
                    override fun onAdjustVolume(direction: Int) {
                        // direction is 0 when the key is released.
                        if (direction < 0) stopByVolumeDown() else if (direction > 0) raiseAlarmVolume()
                    }
                },
            )
            session.setPlaybackState(
                PlaybackState.Builder()
                    .setState(PlaybackState.STATE_PLAYING, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
                    .build(),
            )
            session.isActive = true
        }.onFailure {
            Log.w(TAG, "Could not listen for volume keys", it)
            releaseVolumeKeySession()
        }
    }

    private fun releaseVolumeKeySession() {
        volumeKeySession?.let { runCatching { it.release() } }
        volumeKeySession = null
    }

    private fun raiseAlarmVolume() {
        runCatching {
            getSystemService(AudioManager::class.java)?.adjustStreamVolume(
                AudioManager.STREAM_ALARM,
                AudioManager.ADJUST_RAISE,
                AudioManager.FLAG_SHOW_UI,
            )
        }.onFailure { Log.w(TAG, "Could not raise the alarm volume", it) }
    }

    private fun stopByVolumeDown() {
        Log.d(TAG, "Volume down pressed; stopping adhan")
        releaseVolumeKeySession()
        audioGateway.stop()
        currentPrayer?.let {
            getSystemService(NotificationManager::class.java)
                ?.cancel(NotificationHelper.NOTIFICATION_ID_ADHAN + it.ordinal)
        }
        sendBroadcast(Intent(ACTION_ADHAN_STOPPED).setPackage(packageName))
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun stopForInvalidRequest(startId: Int): Int {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelfResult(startId)
        return START_NOT_STICKY
    }

    private fun buildPlaybackNotification(
        prayer: Prayer?,
        prayerTitle: String,
        locationName: String,
    ): Notification {
        val localizedPrayer = prayer?.let { prayerLabel(this, it) } ?: prayerTitle
        val stopIntent = Intent(this, StopAdhanReceiver::class.java).apply {
            action = StopAdhanReceiver.ACTION_STOP_ADHAN
            prayer?.let {
                putExtra(
                    StopAdhanReceiver.EXTRA_NOTIFICATION_ID,
                    NotificationHelper.NOTIFICATION_ID_ADHAN + it.ordinal,
                )
            }
        }
        val stopPendingIntent = PendingIntent.getBroadcast(
            this,
            STOP_REQUEST_CODE,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, NotificationHelper.CHANNEL_ADHAN_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(getString(R.string.notification_adhan_title, localizedPrayer))
            .setContentText(getString(R.string.notification_adhan_content, localizedPrayer, locationName))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                getString(R.string.notification_stop_audio),
                stopPendingIntent,
            )
            .build()
    }

    override fun onDestroy() {
        releaseVolumeKeySession()
        audioGateway.stop()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val ACTION_PLAY = "com.adzannotif.action.PLAY_ADHAN"
        private const val EXTRA_VOICE = "extra_voice"
        private const val EXTRA_CUSTOM_URI = "extra_custom_uri"
        private const val EXTRA_PRAYER = "extra_prayer"
        private const val EXTRA_PRAYER_TITLE = "extra_prayer_title"
        private const val EXTRA_LOCATION_NAME = "extra_location_name"
        private const val SERVICE_NOTIFICATION_ID = 9001
        private const val STOP_REQUEST_CODE = 9002
        private const val TAG = "AdhanPlaybackService"
        private const val MAX_VOLUME = 100

        /** Sent (package-local) when playback is stopped by the volume-down key. */
        const val ACTION_ADHAN_STOPPED = "com.satriaweb.adzanmi.action.ADHAN_STOPPED"

        fun start(
            context: Context,
            voice: AdhanVoice,
            customUriString: String?,
            prayer: Prayer,
            prayerTitle: String,
            locationName: String,
        ) {
            val intent = Intent(context, AdhanPlaybackService::class.java).apply {
                action = ACTION_PLAY
                putExtra(EXTRA_VOICE, voice.name)
                putExtra(EXTRA_CUSTOM_URI, customUriString)
                putExtra(EXTRA_PRAYER, prayer.name)
                putExtra(EXTRA_PRAYER_TITLE, prayerTitle)
                putExtra(EXTRA_LOCATION_NAME, locationName)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, AdhanPlaybackService::class.java))
        }
    }
}
