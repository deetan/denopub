package dev.dt.kinopub.ui.art

import org.junit.Assert.assertEquals
import org.junit.Test

/** Regression guard R8: the weather band is one row; a day that doesn't fit is dropped, not cut. */
class WeatherBandGuardsTest {
    @Test fun R8_allDaysFit_allShown() = assertEquals(4, fitCount(listOf(100, 100, 100, 100), gap = 10, maxWidth = 430))

    @Test fun R8_lastDayWouldCrossTheEdge_isDropped() {
        // 3 × 100 + 2 gaps = 320; the 4th would end at 430 > 429.
        assertEquals(3, fitCount(listOf(100, 100, 100, 100), gap = 10, maxWidth = 429))
    }

    @Test fun R8_wideTwoDigitDays_fewerShown_neverOverflow() {
        val narrow = List(4) { 90 }    // «пт 9°/3°»
        val wide = List(4) { 130 }     // forced two-digit «пт 19°/-13° 80 %»
        val max = 400
        assertEquals(4, fitCount(narrow, 6, max))
        val n = fitCount(wide, 6, max)
        assertEquals(2, n)
        assertEquals(true, wide.take(n).sum() + 6 * (n - 1) <= max)
    }

    @Test fun R8_noRoom_showsNothing() = assertEquals(0, fitCount(listOf(50), gap = 6, maxWidth = 40))
}
