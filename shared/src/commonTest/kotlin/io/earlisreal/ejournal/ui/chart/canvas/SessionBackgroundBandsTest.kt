package io.earlisreal.ejournal.ui.chart.canvas

import androidx.compose.ui.graphics.luminance
import io.earlisreal.ejournal.domain.marketdata.Bar
import io.earlisreal.ejournal.domain.marketdata.Timeframe
import io.earlisreal.ejournal.domain.model.Market
import io.earlisreal.ejournal.ui.theme.darkAppColors
import io.earlisreal.ejournal.ui.theme.lightAppColors
import kotlinx.datetime.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SessionBackgroundBandsTest {
    private val bars = listOf(
        bar("2026-11-25T04:15:00"), // First available pre-market candle.
        bar("2026-11-25T08:30:00"),
        bar("2026-11-25T10:00:00"),
        bar("2026-11-25T16:15:00"),
        bar("2026-11-25T21:00:00"), // Overnight.
        bar("2026-11-27T09:30:00"),
        bar("2026-11-27T13:30:00"), // Early close.
    )

    @Test
    fun `bands use only available candle slots and one shade per theme`() {
        val light = lightAppColors.contentBackground
        val dark = darkAppColors.contentBackground
        val expectedRanges = listOf(0 to 2, 3 to 4, 6 to 7)
        for (background in listOf(light, dark)) {
            val bands = sessionBackgroundBands(bars, Market.US_STOCKS, true, background)
            assertEquals(expectedRanges, bands.map { it.startIndex to it.endIndexExclusive })
            val tint = bands.map { it.color }.distinct().single()
            if (background == light) assertTrue(tint.luminance() < light.luminance())
            else assertTrue(tint.luminance() > dark.luminance())
        }
    }

    @Test
    fun `only intraday US equity charts get bands`() {
        val background = darkAppColors.contentBackground
        assertTrue(sessionBackgroundBands(bars, Market.US_STOCKS, false, background).isEmpty())
        assertTrue(sessionBackgroundBands(bars, Market.CRYPTO, true, background).isEmpty())
        assertTrue(sessionBackgroundBands(bars, Market.PH_STOCKS, true, background).isEmpty())
        assertTrue(sessionBackgroundBands(bars, null, true, background).isEmpty())
        assertTrue(sessionBackgroundBands(emptyList(), Market.US_STOCKS, true, background).isEmpty())
    }

    private fun bar(timestamp: String) = Bar(
        "SPY", Timeframe.ONE_MINUTE, LocalDateTime.parse(timestamp), 100.0, 101.0, 99.0, 100.0, 100,
    )
}
