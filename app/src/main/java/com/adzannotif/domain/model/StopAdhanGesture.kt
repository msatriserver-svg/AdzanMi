package com.adzannotif.domain.model

import kotlinx.serialization.Serializable

/** How the stop button has to be pressed; [count] is the number of presses it takes. */
enum class StopAdhanPress(val count: Int) {
    SINGLE(1),
    DOUBLE(2),
    TRIPLE(3),
    HOLD(1),
}

/**
 * Phone button that stops a playing adhan, with the [presses] that make sense for it.
 *
 * Android never passes the power key to apps. A press only shows as the screen turning on or
 * off, so holding it cannot be seen, and three presses can send an SOS on some phones.
 */
enum class StopAdhanButton(val presses: List<StopAdhanPress>) {
    VOLUME_DOWN(StopAdhanPress.entries),
    VOLUME_UP(StopAdhanPress.entries),
    VOLUME_ANY(StopAdhanPress.entries),
    POWER(listOf(StopAdhanPress.SINGLE, StopAdhanPress.DOUBLE)),
    NONE(emptyList()),
}

/** What stops a playing adhan: the [button] and, with [flip], also turning the phone face down. */
@Serializable
data class StopAdhanGesture(
    val button: StopAdhanButton = StopAdhanButton.VOLUME_DOWN,
    val press: StopAdhanPress = StopAdhanPress.SINGLE,
    val flip: Boolean = false,
) {
    /** Changes the button, keeping the press unless the new button does not offer it. */
    fun withButton(button: StopAdhanButton): StopAdhanGesture {
        val keepPress = button == StopAdhanButton.NONE || press in button.presses
        return copy(button = button, press = if (keepPress) press else button.presses.first())
    }
}
