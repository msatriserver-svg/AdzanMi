package com.adzannotif.platform.audio

/**
 * Recognizes the phone being turned over from screen up to screen down. A phone that already
 * lies face down has to be turned up first.
 */
internal class FlipDetector(private val onDetected: () -> Unit) {
    private enum class Side { UP, DOWN, NEITHER }

    private var side = Side.NEITHER
    private var sideSince = 0L
    private var lastFaceUpAt: Long? = null

    /**
     * [z] is what the accelerometer reads along the axis out of the screen, in m/s²: 9.8 when
     * the phone lies face up. [now] is any clock in milliseconds that keeps running.
     */
    fun onReading(z: Float, now: Long) {
        val newSide = when {
            z >= MIN_FACE_UP -> Side.UP
            z <= MAX_FACE_DOWN -> Side.DOWN
            else -> Side.NEITHER
        }
        if (newSide != side) {
            side = newSide
            sideSince = now
        }
        if (now - sideSince < SETTLE_MS) return

        when (side) {
            Side.UP -> lastFaceUpAt = now
            Side.DOWN -> {
                val faceUpAt = lastFaceUpAt ?: return
                lastFaceUpAt = null
                if (sideSince - faceUpAt <= MAX_TURN_MS) onDetected()
            }
            Side.NEITHER -> Unit
        }
    }

    private companion object {
        /** Also true for a phone held up to read, until about 70 degrees from flat. */
        const val MIN_FACE_UP = 3f

        /** Within about 45 degrees of flat, so a hand or a pillow will do as well as a table. */
        const val MAX_FACE_DOWN = -7f

        /** Walking and shaking swing the reading too, but do not keep it on one side this long. */
        const val SETTLE_MS = 500L

        /** If it takes longer, the phone was put away, for example in a pocket. */
        const val MAX_TURN_MS = 5_000L
    }
}
