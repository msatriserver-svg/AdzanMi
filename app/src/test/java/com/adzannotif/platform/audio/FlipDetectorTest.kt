package com.adzannotif.platform.audio

import org.junit.Test
import kotlin.test.assertEquals

class FlipDetectorTest {

    private var detected = 0
    private var now = 100_000L
    private val detector = FlipDetector { detected++ }

    /** Keeps the phone in one position, with as many readings as a real sensor gives. */
    private fun hold(z: Float, seconds: Double) {
        repeat((seconds * 1_000 / READING_MS).toInt()) {
            now += READING_MS
            detector.onReading(z, now)
        }
    }

    @Test
    fun turningThePhoneOverIsDetectedOnce() {
        hold(FACE_UP, seconds = 3.0)
        hold(ON_ITS_SIDE, seconds = 0.4)
        assertEquals(0, detected)

        hold(FACE_DOWN, seconds = 10.0)
        assertEquals(1, detected)
    }

    @Test
    fun aPhoneHeldUpToReadCanBeTurnedOver() {
        hold(HELD_TO_READ, seconds = 3.0)
        hold(FACE_DOWN, seconds = 1.0)

        assertEquals(1, detected)
    }

    @Test
    fun aPhoneThatAlreadyLiesFaceDownHasToBeTurnedUpFirst() {
        hold(FACE_DOWN, seconds = 60.0)
        hold(ON_ITS_SIDE, seconds = 1.0)
        hold(FACE_DOWN, seconds = 5.0)
        assertEquals(0, detected)

        hold(FACE_UP, seconds = 1.0)
        hold(FACE_DOWN, seconds = 1.0)
        assertEquals(1, detected)
    }

    @Test
    fun aShortSwingIsNotAFlip() {
        hold(FACE_UP, seconds = 3.0)
        repeat(20) {
            hold(FACE_DOWN, seconds = 0.4)
            hold(FACE_UP, seconds = 0.4)
        }

        assertEquals(0, detected)
    }

    @Test
    fun sittingDownWithThePhoneInAPocketIsNotAFlip() {
        hold(FACE_UP, seconds = 3.0)
        hold(ON_ITS_SIDE, seconds = 20.0)
        hold(FACE_DOWN, seconds = 60.0)

        assertEquals(0, detected)
    }

    private companion object {
        const val READING_MS = 66L

        const val FACE_UP = 9.8f
        const val HELD_TO_READ = 4f
        const val ON_ITS_SIDE = 0f
        const val FACE_DOWN = -9.8f
    }
}
