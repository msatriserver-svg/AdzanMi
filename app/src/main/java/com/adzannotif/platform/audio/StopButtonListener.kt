package com.adzannotif.platform.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import com.adzannotif.domain.model.StopAdhanButton
import com.adzannotif.domain.model.StopAdhanGesture
import com.adzannotif.domain.model.StopAdhanPress
import com.adzannotif.domain.repository.SettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Listens for what stops the adhan, as chosen in settings: a phone button and, if turned on,
 * turning the phone over. Follows changes to that choice while it runs. Use it on the main
 * thread only.
 */
class StopButtonListener @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsRepository: SettingsRepository,
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val accelerometer = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    private var settingsJob: Job? = null
    private var button = StopAdhanButton.NONE
    private var detector: StopPressDetector? = null
    private var session: MediaSession? = null
    private var receiver: BroadcastReceiver? = null
    private var screenLock: PowerManager.WakeLock? = null
    private var alarmVolumeToRestore: Int? = null
    private var flipListener: SensorEventListener? = null

    /** Whether this phone can tell that it is turned over. */
    val canDetectFlip: Boolean get() = accelerometer != null

    /** Calls [onStop] when the adhan is stopped one of the chosen ways, until [stop]. */
    fun start(scope: CoroutineScope, onStop: () -> Unit) {
        if (settingsJob != null) return
        settingsJob = scope.launch {
            settingsRepository.alarmSettings
                .map { it.stopGesture }
                .catch { emit(StopAdhanGesture()) }
                .distinctUntilChanged()
                .collect { gesture ->
                    release()
                    listen(gesture, scope, onStop)
                }
        }
    }

    fun stop() {
        settingsJob?.cancel()
        settingsJob = null
        release()
    }

    /** Press styles this phone can recognize on [button]. */
    fun supportedPresses(button: StopAdhanButton): List<StopAdhanPress> =
        if (passesVolumeKeys()) button.presses else button.presses - StopAdhanPress.HOLD

    /** Handles a key that reached one of our own screens. Returns false for other buttons. */
    fun onKeyEvent(event: KeyEvent): Boolean {
        val direction = when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_DOWN -> AudioManager.ADJUST_LOWER
            KeyEvent.KEYCODE_VOLUME_UP -> AudioManager.ADJUST_RAISE
            else -> return false
        }
        if (!isStopKey(direction)) return false
        onVolumeKey(if (event.action == KeyEvent.ACTION_DOWN) direction else AudioManager.ADJUST_SAME)
        return true
    }

    private fun listen(gesture: StopAdhanGesture, scope: CoroutineScope, onStop: () -> Unit) {
        button = gesture.button
        detector = StopPressDetector(
            press = gesture.press,
            maxGapMs = if (button == StopAdhanButton.POWER) MAX_SCREEN_GAP_MS else MAX_KEY_GAP_MS,
            scope = scope,
            onDetected = onStop,
        )
        runCatching {
            when (button) {
                StopAdhanButton.NONE -> Unit
                StopAdhanButton.POWER -> watchScreen(keepOn = gesture.press == StopAdhanPress.SINGLE)
                else -> if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || passesVolumeKeys()) {
                    watchVolumeKeys()
                } else {
                    watchAlarmVolume()
                }
            }
        }.onFailure { Log.w(TAG, "Could not listen for $button", it) }
        if (gesture.flip) watchFlip(onStop)
    }

    private fun release() {
        button = StopAdhanButton.NONE
        detector?.onUp()
        detector = null
        session?.release()
        session = null
        receiver?.let { context.unregisterReceiver(it) }
        receiver = null
        screenLock?.let { if (it.isHeld) it.release() }
        screenLock = null
        alarmVolumeToRestore?.let { setAlarmVolume(it) }
        alarmVolumeToRestore = null
        flipListener?.let { sensorManager?.unregisterListener(it) }
        flipListener = null
    }

    /**
     * Whether a session with its own volume control receives the volume keys. Android 12 to 14
     * can hold them back: a system flag decides, and the first builds lack it and always do.
     */
    private fun passesVolumeKeys(): Boolean {
        if (Build.VERSION.SDK_INT !in Build.VERSION_CODES.S..Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return true
        val flag = context.resources.getIdentifier(REMOTE_VOLUME_FLAG, "bool", "android")
        return flag != 0 && context.resources.getBoolean(flag)
    }

    /** Receives the volume keys everywhere, also while the screen is off or locked. */
    private fun watchVolumeKeys() = openSession {
        setPlaybackToRemote(
            object : VolumeProvider(VOLUME_CONTROL_RELATIVE, MAX_VOLUME, MAX_VOLUME / 2) {
                override fun onAdjustVolume(direction: Int) = onVolumeKey(direction)
            },
        )
    }

    /**
     * Fallback for when [passesVolumeKeys] is false. A session on the alarm stream makes the
     * keys change the alarm volume; each step of the stop button counts as a press and is
     * undone.
     */
    @RequiresApi(Build.VERSION_CODES.P)
    private fun watchAlarmVolume() {
        val initial = audioManager.getStreamVolume(AudioManager.STREAM_ALARM)
        // At the end of the range a press would change nothing and go unnoticed.
        val lowest = audioManager.getStreamMinVolume(AudioManager.STREAM_ALARM) +
            if (isStopKey(AudioManager.ADJUST_LOWER)) 1 else 0
        val highest = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM) -
            if (isStopKey(AudioManager.ADJUST_RAISE)) 1 else 0
        // A muted alarm stays muted.
        var level = if (initial == 0) initial else initial.coerceIn(lowest, highest)
        if (level != initial) {
            alarmVolumeToRestore = initial
            setAlarmVolume(level)
        }

        openSession {
            setPlaybackToLocal(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
        }
        register(VOLUME_CHANGED_ACTION) { intent ->
            if (intent.getIntExtra(EXTRA_VOLUME_STREAM_TYPE, -1) != AudioManager.STREAM_ALARM) return@register
            val value = intent.getIntExtra(EXTRA_VOLUME_STREAM_VALUE, level)
            val step = value - intent.getIntExtra(EXTRA_PREV_VOLUME_STREAM_VALUE, level)
            when {
                value == level -> Unit // Our own correction.
                isStopKey(step) -> {
                    setAlarmVolume(level)
                    onPress()
                }
                else -> {
                    level = value
                    alarmVolumeToRestore = null
                }
            }
        }
    }

    /** Reads the power key from the screen turning on or off. */
    private fun watchScreen(keepOn: Boolean) {
        val startedAt = SystemClock.elapsedRealtime()
        var wentOff = false
        register(Intent.ACTION_SCREEN_ON, Intent.ACTION_SCREEN_OFF) { intent ->
            if (intent.action == Intent.ACTION_SCREEN_OFF) {
                wentOff = true
            } else if (!wentOff && SystemClock.elapsedRealtime() - startedAt < ALARM_SCREEN_ON_MS) {
                return@register // The alarm screen itself turned the display on.
            }
            onPress()
        }
        if (keepOn) keepScreenOn()
    }

    /** Keeps the screen timeout from looking like a press of the power key. */
    @Suppress("DEPRECATION") // The alternative only works while our own screen is showing.
    private fun keepScreenOn() {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        screenLock = powerManager.newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK, "AdzanMi:StopButton")
            .apply { acquire(MAX_SCREEN_ON_MS) }
    }

    /** Works while the screen is off too, because playback keeps the processor awake. */
    private fun watchFlip(onFlipped: () -> Unit) {
        val flips = FlipDetector(onFlipped)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) =
                flips.onReading(z = event.values[2], now = SystemClock.elapsedRealtime())

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        flipListener = listener
        if (sensorManager?.registerListener(listener, accelerometer, SensorManager.SENSOR_DELAY_UI) != true) {
            Log.w(TAG, "Could not listen for the phone being turned over")
        }
    }

    private fun openSession(configure: MediaSession.() -> Unit) {
        val newSession = MediaSession(context, TAG)
        session = newSession
        // Volume keys are only delivered to a session that has a callback.
        newSession.setCallback(object : MediaSession.Callback() {}, Handler(Looper.getMainLooper()))
        newSession.configure()
        newSession.setPlaybackState(
            PlaybackState.Builder()
                .setState(PlaybackState.STATE_PLAYING, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
                .build(),
        )
        newSession.isActive = true
    }

    private fun register(vararg actions: String, onIntent: (Intent) -> Unit) {
        val newReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = onIntent(intent)
        }
        val filter = IntentFilter()
        for (action in actions) filter.addAction(action)
        ContextCompat.registerReceiver(context, newReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        receiver = newReceiver
    }

    /** [direction] is the change a volume key asks for, or 0 when the key is released. */
    private fun onVolumeKey(direction: Int) {
        when {
            direction == AudioManager.ADJUST_SAME -> detector?.onUp()
            isStopKey(direction) -> detector?.onDown(SystemClock.elapsedRealtime())
            else -> changeAlarmVolume(raise = direction > 0)
        }
    }

    /** A press whose release cannot be observed. */
    private fun onPress() {
        val current = detector ?: return
        current.onDown(SystemClock.elapsedRealtime())
        current.onUp()
    }

    private fun isStopKey(direction: Int): Boolean = when (button) {
        StopAdhanButton.VOLUME_DOWN -> direction < 0
        StopAdhanButton.VOLUME_UP -> direction > 0
        StopAdhanButton.VOLUME_ANY -> direction != 0
        StopAdhanButton.POWER, StopAdhanButton.NONE -> false
    }

    private fun changeAlarmVolume(raise: Boolean) {
        runCatching {
            audioManager.adjustStreamVolume(
                AudioManager.STREAM_ALARM,
                if (raise) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
                AudioManager.FLAG_SHOW_UI,
            )
        }.onFailure { Log.w(TAG, "Could not change the alarm volume", it) }
    }

    private fun setAlarmVolume(level: Int) {
        runCatching { audioManager.setStreamVolume(AudioManager.STREAM_ALARM, level, 0) }
            .onFailure { Log.w(TAG, "Could not set the alarm volume", it) }
    }

    private companion object {
        const val TAG = "StopButtonListener"
        const val MAX_VOLUME = 100
        const val MAX_KEY_GAP_MS = 1_000L
        const val MAX_SCREEN_GAP_MS = 2_000L
        const val ALARM_SCREEN_ON_MS = 5_000L
        const val MAX_SCREEN_ON_MS = 10 * 60_000L

        // Hidden in the SDK, but sent to every app and read this way by Media3 as well.
        const val VOLUME_CHANGED_ACTION = "android.media.VOLUME_CHANGED_ACTION"
        const val EXTRA_VOLUME_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE"
        const val EXTRA_VOLUME_STREAM_VALUE = "android.media.EXTRA_VOLUME_STREAM_VALUE"
        const val EXTRA_PREV_VOLUME_STREAM_VALUE = "android.media.EXTRA_PREV_VOLUME_STREAM_VALUE"
        const val REMOTE_VOLUME_FLAG = "config_volumeAdjustmentForRemoteGroupSessions"
    }
}
