package com.adzannotif.domain.model

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Test
import kotlin.test.assertEquals

class StopAdhanGestureTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Test
    fun settingsSavedBeforeThisChoiceExistedAreKept() {
        val saved = """{"fajr":{"prayer":"FAJR","soundType":"SILENT"},"dndAutoSilenceMinutes":20}"""

        val settings = json.decodeFromString<AllAlarmSettings>(saved)

        assertEquals(AdhanSoundType.SILENT, settings.fajr.soundType)
        assertEquals(20, settings.dndAutoSilenceMinutes)
        assertEquals(StopAdhanGesture(StopAdhanButton.VOLUME_DOWN, StopAdhanPress.SINGLE), settings.stopGesture)
    }

    @Test
    fun aButtonChosenBeforeFlippingExistedIsKept() {
        val saved = """{"stopGesture":{"button":"POWER","press":"DOUBLE"}}"""

        assertEquals(
            StopAdhanGesture(StopAdhanButton.POWER, StopAdhanPress.DOUBLE, flip = false),
            json.decodeFromString<AllAlarmSettings>(saved).stopGesture,
        )
    }

    @Test
    fun choiceSurvivesSaving() {
        val chosen = StopAdhanGesture(StopAdhanButton.VOLUME_ANY, StopAdhanPress.HOLD, flip = true)

        val saved = json.encodeToString(AllAlarmSettings(stopGesture = chosen))

        assertEquals(chosen, json.decodeFromString<AllAlarmSettings>(saved).stopGesture)
    }

    @Test
    fun powerFallsBackToOnePressWhenItLacksTheCurrentOne() {
        for (press in listOf(StopAdhanPress.TRIPLE, StopAdhanPress.HOLD)) {
            assertEquals(
                StopAdhanGesture(StopAdhanButton.POWER, StopAdhanPress.SINGLE),
                StopAdhanGesture(StopAdhanButton.VOLUME_UP, press).withButton(StopAdhanButton.POWER),
            )
        }
    }

    @Test
    fun switchingButtonsKeepsThePressWhenPossible() {
        val chosen = StopAdhanGesture(StopAdhanButton.VOLUME_DOWN, StopAdhanPress.DOUBLE)

        assertEquals(StopAdhanPress.DOUBLE, chosen.withButton(StopAdhanButton.POWER).press)
        assertEquals(
            StopAdhanPress.DOUBLE,
            chosen.withButton(StopAdhanButton.NONE).withButton(StopAdhanButton.VOLUME_UP).press,
        )
    }

    @Test
    fun switchingButtonsKeepsTheFlip() {
        assertEquals(
            StopAdhanGesture(StopAdhanButton.NONE, StopAdhanPress.SINGLE, flip = true),
            StopAdhanGesture(flip = true).withButton(StopAdhanButton.NONE),
        )
    }
}
