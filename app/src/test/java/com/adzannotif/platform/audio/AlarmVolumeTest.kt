package com.adzannotif.platform.audio

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AlarmVolumeTest {

    private val stream = FakeStream(volume = 5)

    @Test
    fun theUsersVolumeComesBackAfterwards() {
        val volume = AlarmVolume(stream)

        volume.raiseToMax()
        assertEquals(MAX, stream.volume)

        volume.restore()
        assertEquals(5, stream.volume)
        assertNull(stream.replaced)
    }

    @Test
    fun raisingAgainDoesNotForgetTheUsersVolume() {
        val volume = AlarmVolume(stream)

        volume.raiseToMax()
        volume.raiseToMax()
        volume.restore()

        assertEquals(5, stream.volume)
    }

    @Test
    fun aMutedAlarmStaysMuted() {
        stream.volume = 0
        val volume = AlarmVolume(stream)

        volume.limit(this, 1..MAX)
        volume.raiseToMax()

        assertEquals(0, stream.volume)
    }

    @Test
    fun aVolumeTheUserPicksDuringTheAdhanIsKept() {
        val volume = AlarmVolume(stream)
        volume.raiseToMax()

        stream.volume = 3
        volume.restore()

        assertEquals(3, stream.volume)
    }

    @Test
    fun aReportedUserChangeIsKept() {
        val volume = AlarmVolume(stream)
        volume.limit(this, 2..MAX)
        volume.raiseToMax()

        stream.volume = 4
        volume.onUserChange(4)
        volume.releaseLimit(this)
        volume.restore()

        assertEquals(4, stream.volume)
    }

    @Test
    fun aStopKeyIsUndoneAndTheUsersVolumeStillComesBack() {
        val volume = AlarmVolume(stream)
        volume.limit(this, 2..MAX)
        volume.raiseToMax()

        stream.volume = MAX - 1
        volume.undoKeyPress()
        assertEquals(MAX, stream.volume)

        volume.releaseLimit(this)
        volume.restore()
        assertEquals(5, stream.volume)
    }

    @Test
    fun roomForTheStopKeyIsKeptAtFullVolume() {
        val volume = AlarmVolume(stream)

        volume.raiseToMax()
        volume.limit(this, 1..MAX - 1)
        assertEquals(MAX - 1, stream.volume)

        volume.releaseLimit(this)
        volume.restore()
        assertEquals(5, stream.volume)
    }

    @Test
    fun aLimitAloneIsUndoneToo() {
        stream.volume = 1
        val volume = AlarmVolume(stream)

        volume.limit(this, 2..MAX)
        assertEquals(2, stream.volume)

        volume.releaseLimit(this)
        assertEquals(1, stream.volume)
    }

    @Test
    fun aPreviousOwnerCannotReleaseTheLimitOfTheNext() {
        stream.volume = MAX
        val volume = AlarmVolume(stream)

        volume.limit("preview", 1..MAX - 1)
        volume.limit("adhan", 1..MAX - 1)
        volume.releaseLimit("preview")
        assertEquals(MAX - 1, stream.volume)

        volume.releaseLimit("adhan")
        assertEquals(MAX, stream.volume)
    }

    @Test
    fun aVolumeLeftRaisedByAKilledAppIsPutBack() {
        AlarmVolume(stream).raiseToMax()

        AlarmVolume(stream)

        assertEquals(5, stream.volume)
    }

    @Test
    fun aVolumePickedAfterTheAppWasKilledIsKept() {
        AlarmVolume(stream).raiseToMax()
        stream.volume = 2

        AlarmVolume(stream)

        assertEquals(2, stream.volume)
    }

    private class FakeStream(override var volume: Int) : AlarmStream {
        override val max = MAX
        override var replaced: AlarmStream.Replaced? = null
    }

    private companion object {
        const val MAX = 7
    }
}
