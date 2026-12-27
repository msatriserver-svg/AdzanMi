package com.adzannotif.presentation.widget

import com.adzannotif.domain.model.WidgetFontSize
import kotlin.test.Test
import kotlin.test.assertEquals

class WidgetLayoutTest {
    private fun typo(size: WidgetFontSize = WidgetFontSize.MEDIUM, fontScale: Float = 1f) =
        WidgetRenderer.Typo(
            PrayerWidgetSnapshot(
                availability = PrayerWidgetAvailability.AVAILABLE,
                fontSize = size,
            ),
            fontScale,
        )

    private fun layout(width: Float, height: Float, t: WidgetRenderer.Typo = typo()) =
        WidgetRenderer.chooseLayout(width, height, rows = 8, t = t)

    @Test
    fun tallWidgetShowsTheWholeList() {
        assertEquals(WidgetRenderer.Layout.LIST, layout(260f, 300f))
    }

    @Test
    fun wideTwoRowWidgetUsesTwoColumnsInsteadOfClippingRows() {
        // 3x2 and 4x2 on a Galaxy S24 Ultra (about 263 x 190 dp and 357 x 190 dp).
        assertEquals(WidgetRenderer.Layout.TWO_COLUMNS, layout(263f, 190f))
        assertEquals(WidgetRenderer.Layout.TWO_COLUMNS, layout(357f, 190f))
    }

    @Test
    fun largerTextNeedsMoreRoomBeforeTheFullList() {
        assertEquals(WidgetRenderer.Layout.LIST, layout(260f, 260f))
        assertEquals(
            WidgetRenderer.Layout.TWO_COLUMNS,
            layout(260f, 260f, typo(WidgetFontSize.EXTRA_LARGE)),
        )
    }

    @Test
    fun narrowWidgetShowsAWindowOrTheCountdown() {
        assertEquals(WidgetRenderer.Layout.WINDOW, layout(180f, 150f))
        assertEquals(WidgetRenderer.Layout.COMPACT, layout(110f, 110f))
        assertEquals(WidgetRenderer.Layout.COMPACT, layout(357f, 70f))
    }
}
