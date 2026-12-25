package com.adzannotif.presentation.settings

import com.adzannotif.core.prayer.Prayer
import com.adzannotif.domain.model.AdhanSoundType
import com.adzannotif.domain.model.AdhanVoice
import com.adzannotif.domain.model.AlarmConfig
import com.adzannotif.domain.model.AllAlarmSettings
import com.adzannotif.platform.audio.AudioGateway
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class AdhanPreviewPlayerTest {

    private val settings = MutableStateFlow(AllAlarmSettings())
    private val audio = FakeAudio()
    private var pressStopButton: (() -> Unit)? = null

    // Runs eagerly, like viewModelScope does on the main thread.
    private fun TestScope.player() = AdhanPreviewPlayer(
        scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
        alarmSettings = settings,
        audio = audio,
        armStopButton = { pressStopButton = it },
        disarmStopButton = { pressStopButton = null },
    )

    private fun changeDhuhr(change: (AlarmConfig) -> AlarmConfig) {
        settings.value = settings.value.updateConfig(change(settings.value.dhuhr))
    }

    @Test
    fun aTestPlaysTheSoundChosenForThatPrayer() = runTest {
        changeDhuhr { it.copy(adhanVoice = AdhanVoice.MADINAH, customSoundUri = "content://adzan") }
        val player = player()

        player.toggle(DHUHR)

        assertEquals(AdhanVoice.MADINAH to "content://adzan", audio.played.single())
        assertEquals(DHUHR, player.playing.value)
    }

    @Test
    fun choosingAnotherSoundDuringATestPlaysThatOne() = runTest {
        val player = player()

        player.toggle(DHUHR)
        changeDhuhr { it.copy(adhanVoice = AdhanVoice.EGYPT) }

        assertEquals(listOf(AdhanVoice.MAKKAH, AdhanVoice.EGYPT), audio.played.map { it.first })
        assertEquals(DHUHR, player.playing.value)
    }

    @Test
    fun otherChangesDoNotRestartTheTest() = runTest {
        player().toggle(DHUHR)

        changeDhuhr { it.copy(isVibrate = false, preReminderMinutes = 10) }
        settings.value = settings.value.updateConfig(settings.value.asr.copy(adhanVoice = AdhanVoice.EGYPT))

        assertEquals(1, audio.played.size)
    }

    @Test
    fun aPrayerThatNoLongerPlaysAnAdhanEndsItsTest() = runTest {
        for (change in listOf<(AlarmConfig) -> AlarmConfig>(
            { it.copy(soundType = AdhanSoundType.BEEP_NOTIFICATION) },
            { it.copy(isEnabled = false) },
        )) {
            settings.value = AllAlarmSettings()
            val player = player()
            player.toggle(DHUHR)

            changeDhuhr(change)

            assertNull(player.playing.value)
            assertNull(audio.onCompletion, "sound still playing")
        }
    }

    @Test
    fun anEndedTestStaysQuiet() = runTest {
        val player = player()
        player.toggle(DHUHR)
        audio.finish()

        changeDhuhr { it.copy(adhanVoice = AdhanVoice.EGYPT) }

        assertEquals(1, audio.played.size)
        assertNull(player.playing.value)
        assertNull(pressStopButton, "stop button still armed")
    }

    @Test
    fun aSoundThatCannotPlayEndsTheTestForGood() = runTest {
        audio.failsAtOnce = true
        val player = player()
        player.toggle(DHUHR)

        assertNull(player.playing.value)
        assertNull(pressStopButton, "stop button still armed")

        changeDhuhr { it.copy(adhanVoice = AdhanVoice.EGYPT) }
        assertEquals(1, audio.played.size)
    }

    @Test
    fun tappingAgainOrTheStopButtonEndsTheTest() = runTest {
        val player = player()

        player.toggle(DHUHR)
        player.toggle(DHUHR)
        assertNull(player.playing.value)
        assertNull(audio.onCompletion, "sound still playing")

        player.toggle(DHUHR)
        assertNotNull(pressStopButton).invoke()
        assertNull(player.playing.value)
        assertNull(audio.onCompletion, "sound still playing")
    }

    @Test
    fun startingAnotherPreviewReplacesTheFirst() = runTest {
        val player = player()
        val voice = AdhanPreview.Voice(AdhanVoice.KUWAIT)

        player.toggle(DHUHR)
        player.toggle(voice)
        changeDhuhr { it.copy(adhanVoice = AdhanVoice.EGYPT) }

        assertEquals(voice, player.playing.value)
        assertEquals(listOf(AdhanVoice.MAKKAH, AdhanVoice.KUWAIT), audio.played.map { it.first })
        assertNotNull(pressStopButton)
    }

    @Test
    fun aRealAdhanThatTookOverPlaysOn() = runTest {
        val player = player()
        player.toggle(DHUHR)

        player.stop(keepAudio = true)

        assertNotNull(audio.onCompletion, "sound was stopped")
        assertNull(player.playing.value)
        assertNull(pressStopButton, "stop button still armed")
    }

    /** Like the real player, [stop] does not report completion. */
    private class FakeAudio : AudioGateway {
        val played = mutableListOf<Pair<AdhanVoice, String?>>()
        var failsAtOnce = false

        /** Set while something plays. */
        var onCompletion: (() -> Unit)? = null

        override fun playAdhan(voice: AdhanVoice, customUriString: String?, onCompletion: (() -> Unit)?) {
            played += voice to customUriString
            this.onCompletion = onCompletion
            if (failsAtOnce) finish()
        }

        override fun stop() {
            onCompletion = null
        }

        fun finish() {
            val ended = onCompletion
            onCompletion = null
            ended?.invoke()
        }
    }

    private companion object {
        val DHUHR = AdhanPreview.ForPrayer(Prayer.DHUHR)
    }
}
