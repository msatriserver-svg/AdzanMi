package com.adzannotif.platform.audio

import android.content.Context
import android.media.AudioManager
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** The phone's alarm volume, and a note about a change to it that outlives the app. */
interface AlarmStream {
    var volume: Int
    val max: Int

    /** The user's own volume and the one the app set in its place, until it is put back. */
    var replaced: Replaced?

    data class Replaced(val original: Int, val level: Int)
}

/**
 * Changes the alarm volume while an adhan plays and puts the user's own volume back afterwards.
 * A volume the user picks in the meantime is kept, and a muted alarm stays muted. Use it on the
 * main thread only.
 */
@Singleton
class AlarmVolume @Inject constructor(private val stream: AlarmStream) {
    private var atMax = false
    private var limits: IntRange? = null
    private var limitsOwner: Any? = null

    /** The volume the app last set or accepted. */
    var level = stream.volume
        private set

    init {
        // Puts back a volume that was still raised when the app was killed.
        update()
    }

    /** Plays at full volume until [restore]. */
    fun raiseToMax() {
        atMax = true
        update()
    }

    fun restore() {
        atMax = false
        update()
    }

    /** Keeps the volume within [range] until [owner] releases it. */
    fun limit(owner: Any, range: IntRange) {
        limitsOwner = owner
        limits = range
        update()
    }

    fun releaseLimit(owner: Any) {
        if (limitsOwner !== owner) return
        limitsOwner = null
        limits = null
        update()
    }

    /** Undoes a change made by a key that was meant to stop the adhan. */
    fun undoKeyPress() {
        stream.volume = level
    }

    /** The user picked [volume], so there is nothing to put back any more. */
    fun onUserChange(volume: Int) {
        atMax = false
        level = volume
        stream.replaced = null
    }

    private fun update() {
        val current = stream.volume
        stream.replaced?.let { if (current != it.level) onUserChange(current) }
        val original = stream.replaced?.original ?: current
        val wanted = if (atMax) stream.max else original
        val target = if (original == 0) 0 else limits?.let { wanted.coerceIn(it) } ?: wanted
        level = target
        stream.replaced = if (target == original) null else AlarmStream.Replaced(original, target)
        if (target != current) stream.volume = target
    }
}

class AndroidAlarmStream @Inject constructor(
    @ApplicationContext context: Context,
) : AlarmStream {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val preferences = context.getSharedPreferences("alarm_volume", Context.MODE_PRIVATE)

    override var volume: Int
        get() = audioManager.getStreamVolume(AudioManager.STREAM_ALARM)
        set(value) {
            runCatching { audioManager.setStreamVolume(AudioManager.STREAM_ALARM, value, 0) }
                .onFailure { Log.w("AlarmVolume", "Could not set the alarm volume", it) }
        }

    override val max: Int get() = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM)

    override var replaced: AlarmStream.Replaced? = readReplaced()
        set(value) {
            if (value == field) return
            field = value
            preferences.edit().apply {
                if (value == null) clear() else putInt(ORIGINAL, value.original).putInt(LEVEL, value.level)
            }.apply()
        }

    private fun readReplaced(): AlarmStream.Replaced? =
        if (preferences.contains(ORIGINAL) && preferences.contains(LEVEL)) {
            AlarmStream.Replaced(preferences.getInt(ORIGINAL, 0), preferences.getInt(LEVEL, 0))
        } else {
            null
        }

    private companion object {
        const val ORIGINAL = "original"
        const val LEVEL = "level"
    }
}
