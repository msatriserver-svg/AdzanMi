package com.adzannotif.platform.audio

import com.adzannotif.domain.model.StopAdhanPress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Recognizes [press] in the raw key-downs and key-ups of the stop button. Presses that belong
 * together may be at most [maxGapMs] apart.
 */
internal class StopPressDetector(
    private val press: StopAdhanPress,
    private val maxGapMs: Long,
    private val scope: CoroutineScope,
    private val onDetected: () -> Unit,
) {
    private var isDown = false
    private var lastDownAt = 0L
    private var lastPressAt = 0L
    private var pressCount = 0
    private var holdJob: Job? = null

    /** [now] is any clock in milliseconds that keeps running. */
    fun onDown(now: Long) {
        // A held key keeps sending key-downs. After a long silence its key-up was lost instead.
        val isRepeat = isDown && now - lastDownAt <= MAX_REPEAT_GAP_MS
        lastDownAt = now
        if (isRepeat) return
        isDown = true

        if (press == StopAdhanPress.HOLD) {
            holdJob?.cancel()
            holdJob = scope.launch {
                delay(HOLD_MS)
                onDetected()
            }
            return
        }

        pressCount = if (now - lastPressAt <= maxGapMs) pressCount + 1 else 1
        lastPressAt = now
        if (pressCount >= press.count) {
            pressCount = 0
            onDetected()
        }
    }

    fun onUp() {
        isDown = false
        holdJob?.cancel()
    }

    companion object {
        const val HOLD_MS = 1_000L

        /** The first repeat can take 1.5 seconds, depending on the touch-and-hold delay. */
        private const val MAX_REPEAT_GAP_MS = 1_600L
    }
}
