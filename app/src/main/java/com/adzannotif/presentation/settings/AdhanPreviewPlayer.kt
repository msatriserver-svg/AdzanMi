package com.adzannotif.presentation.settings

import com.adzannotif.core.prayer.Prayer
import com.adzannotif.domain.model.AdhanSoundType
import com.adzannotif.domain.model.AdhanVoice
import com.adzannotif.domain.model.AllAlarmSettings
import com.adzannotif.platform.audio.AudioGateway
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** What a play button in Settings plays. */
sealed interface AdhanPreview {
    data class Voice(val voice: AdhanVoice) : AdhanPreview

    /** The sound chosen for [prayer], as its adhan will play it. */
    data class ForPrayer(val prayer: Prayer) : AdhanPreview
}

/**
 * Plays one [AdhanPreview] at a time. The stop button ends it too, so the chosen button
 * can be tried out. Use it on the main thread only.
 */
internal class AdhanPreviewPlayer(
    private val scope: CoroutineScope,
    private val alarmSettings: Flow<AllAlarmSettings>,
    private val audio: AudioGateway,
    private val armStopButton: (onPressed: () -> Unit) -> Unit,
    private val disarmStopButton: () -> Unit,
) {
    private val _playing = MutableStateFlow<AdhanPreview?>(null)
    val playing: StateFlow<AdhanPreview?> = _playing

    private var job: Job? = null

    fun toggle(preview: AdhanPreview) {
        val wasPlaying = _playing.value == preview
        stop()
        if (!wasPlaying) start(preview)
    }

    /** With [keepAudio] the sound goes on, for when a real adhan has replaced the preview. */
    fun stop(keepAudio: Boolean = false) {
        if (_playing.value == null) return
        if (!keepAudio) audio.stop()
        onEnded()
    }

    private fun start(preview: AdhanPreview) {
        _playing.value = preview
        armStopButton { stop() }
        // Follows the settings, so choosing another sound during a test plays that one.
        job = scope.launch(start = CoroutineStart.LAZY) {
            alarmSettings
                .map { preview.soundIn(it) }
                .distinctUntilChanged()
                .collect { sound ->
                    if (sound == null) {
                        stop()
                    } else {
                        audio.playAdhan(sound.voice, sound.customUri, onCompletion = { onEnded() })
                    }
                }
        }
        // Started separately because playback can fail at once, and onEnded() needs the job.
        job?.start()
    }

    private fun onEnded() {
        job?.cancel()
        job = null
        _playing.value = null
        disarmStopButton()
    }

    private data class Sound(val voice: AdhanVoice, val customUri: String?)

    /** Null when the prayer plays no adhan. */
    private fun AdhanPreview.soundIn(settings: AllAlarmSettings): Sound? = when (this) {
        is AdhanPreview.Voice -> Sound(voice, customUri = null)
        is AdhanPreview.ForPrayer -> {
            val config = settings.getConfigForPrayer(prayer)
            val playsAdhan = config.isEnabled &&
                (config.soundType == AdhanSoundType.FULL_ADHAN || config.soundType == AdhanSoundType.SHORT_TAKBEER)
            if (playsAdhan) Sound(config.adhanVoice, config.customSoundUri) else null
        }
    }
}
