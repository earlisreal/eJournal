package io.earlisreal.ejournal.ui.chart.canvas

import androidx.compose.ui.graphics.Color
import io.earlisreal.ejournal.domain.marketdata.Bar
import io.earlisreal.ejournal.domain.marketdata.ChartTimeframe
import io.earlisreal.ejournal.domain.marketdata.Timeframe
import io.earlisreal.ejournal.domain.model.Action
import io.earlisreal.ejournal.domain.model.ClosedPosition
import io.earlisreal.ejournal.domain.model.TradeDirection
import io.earlisreal.ejournal.domain.model.Transaction
import io.earlisreal.ejournal.ui.theme.darkAppColors
import io.earlisreal.ejournal.ui.theme.lightAppColors
import kotlinx.datetime.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals

class CanvasChartAdapterTest {

    @Test
    fun `analysis uses eTape candle colors and the existing green VWAP in both themes`() {
        for (theme in listOf(lightAppColors, darkAppColors)) {
            val colors = chartColorsFrom(theme)
            assertEquals(Color(0xFF089981), colors.up)
            assertEquals(Color(0xFFF23645), colors.down)
            assertEquals(theme.profit, colors.overlay)
        }
    }

    @Test
    fun `sell markers use eTape blue for short positions and pink for long positions in both themes`() {
        for (theme in listOf(lightAppColors, darkAppColors)) {
            val longColors = chartColorsFrom(theme, TradeDirection.LONG)
            val shortColors = chartColorsFrom(theme, TradeDirection.SHORT)

            assertEquals(Color(0xFFF48FB1), longColors.sellMarker)
            assertEquals(Color(0xFF2196F3), shortColors.sellMarker)
            assertEquals(Color(0xFFA5D6A7), longColors.buyMarker)
            assertEquals(longColors.buyMarker, shortColors.buyMarker)
        }
    }

    @Test
    fun `marker is omitted when the transaction falls across a missing bar gap`() {
        val position = ClosedPosition(
            symbol = "AAPL",
            entryDatetime = LocalDateTime.parse("2026-06-10T09:30:05"),
            exitDatetime = LocalDateTime.parse("2026-06-10T09:31:05"),
            averageEntryPrice = 100.0,
            averageExitPrice = 101.0,
            shares = 1.0,
            fees = 0.0,
            profitLoss = 1.0,
            transactions = listOf(
                Transaction(1L, 1L, "AAPL", LocalDateTime.parse("2026-06-10T09:31:05"), Action.SELL, 101.0, 1.0, 0.0),
            ),
        )
        val bars = listOf(
            Bar("AAPL", Timeframe.TEN_SECONDS, LocalDateTime.parse("2026-06-10T09:30:00"), 100.0, 101.0, 99.0, 100.5, 10L),
        )

        assertEquals(emptyList(), markersFor(position, bars, ChartTimeframe.TEN_SEC))
    }
}
