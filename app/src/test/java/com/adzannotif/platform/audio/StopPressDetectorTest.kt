package com.adzannotif.platform.audio

import com.adzannotif.domain.model.StopAdhanPress
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class StopPressDetectorTest {

    private var detected = 0

    private fun TestScope.detector(press: StopAdhanPress) =
        StopPressDetector(press, maxGapMs = 1_000L, scope = this) { detected++ }

    private fun StopPressDetector.click(at: Long) {
        onDown(at)
        onUp()
    }

    @Test
    fun singleIsDetectedOnTheWayDown() = runTest {
        detector(StopAdhanPress.SINGLE).onDown(START)

        assertEquals(1, detected)
    }

    @Test
    fun doubleNeedsTwoQuickPresses() = runTest {
        val detector = detector(StopAdhanPress.DOUBLE)

        detector.click(START)
        assertEquals(0, detected)

        detector.click(START + 400)
        assertEquals(1, detected)
    }

    @Test
    fun tripleNeedsThreeQuickPresses() = runTest {
        val detector = detector(StopAdhanPress.TRIPLE)

        detector.click(START)
        detector.click(START + 900)
        assertEquals(0, detected)

        detector.click(START + 1_800)
        assertEquals(1, detected)
    }

    @Test
    fun slowPressesStartCountingAgain() = runTest {
        val detector = detector(StopAdhanPress.DOUBLE)

        detector.click(START)
        detector.click(START + 1_001)
        assertEquals(0, detected)

        detector.click(START + 1_400)
        assertEquals(1, detected)
    }

    @Test
    fun repeatsOfAHeldKeyCountAsOnePress() = runTest {
        val detector = detector(StopAdhanPress.DOUBLE)

        detector.onDown(START)
        for (repeat in 0L..20L) detector.onDown(START + 500 + repeat * 50)

        assertEquals(0, detected)
    }

    @Test
    fun aLostReleaseDoesNotBlockLaterPresses() = runTest {
        val detector = detector(StopAdhanPress.DOUBLE)

        detector.onDown(START)
        detector.click(START + 5_000)
        assertEquals(0, detected)

        detector.click(START + 5_400)
        assertEquals(1, detected)
    }

    @Test
    fun holdIsDetectedWhileTheKeyIsStillDown() = runTest {
        val detector = detector(StopAdhanPress.HOLD)

        detector.onDown(START)
        advanceTimeBy(StopPressDetector.HOLD_MS)
        assertEquals(0, detected)

        advanceTimeBy(1)
        assertEquals(1, detected)
    }

    @Test
    fun repeatsDoNotRestartTheHold() = runTest {
        val detector = detector(StopAdhanPress.HOLD)

        detector.onDown(START)
        advanceTimeBy(500)
        detector.onDown(START + 500)
        advanceTimeBy(501)

        assertEquals(1, detected)
    }

    @Test
    fun releasingEarlyCancelsTheHold() = runTest {
        val detector = detector(StopAdhanPress.HOLD)

        detector.onDown(START)
        advanceTimeBy(900)
        detector.onUp()
        advanceTimeBy(5_000)

        assertEquals(0, detected)
    }

    private companion object {
        const val START = 100_000L
    }
}
