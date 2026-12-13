package io.earlisreal.ejournal.ui.chart

import io.earlisreal.ejournal.domain.marketdata.Bar
import io.earlisreal.ejournal.domain.marketdata.ChartTimeframe
import io.github.earlisreal.wickplot.BarWindow
import io.github.earlisreal.wickplot.ChartInitialView
import io.github.earlisreal.wickplot.TradeFramingMode
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant

internal fun positionChartWindow(
    bars: List<Bar>,
    timeframe: ChartTimeframe,
    entry: LocalDateTime,
    exit: LocalDateTime,
): BarWindow {
    if (timeframe == ChartTimeframe.DAILY || timeframe == ChartTimeframe.WEEKLY) {
        return ChartInitialView.forTrade(bars, entry, exit, TradeFramingMode.CALENDAR)
    }

    val exitIndex = bars.indexOfLast { it.timestamp <= exit }
    if (exitIndex < 0 || bars[exitIndex].timestamp.date < entry.date) return BarWindow(0, 0)

    val firstInTradeDates = bars.indexOfFirst { it.timestamp.date >= entry.date }
    val entryIndex = maxOf(firstInTradeDates, bars.indexOfLast { it.timestamp <= entry })
    val heldBars = exitIndex - entryIndex + 1
    val contextBars = maxOf(60 - heldBars, heldBars)
    val setupBars = (contextBars * 0.65).toInt()
    val earliest = when (timeframe) {
        ChartTimeframe.TEN_SEC, ChartTimeframe.ONE_MIN -> firstInTradeDates
        else -> 0
    }
    val start = (entryIndex - setupBars).coerceAtLeast(earliest)

    var end = exitIndex
    var nextTime = bars[exitIndex].timestamp.toInstant(TimeZone.UTC) + timeframe.barDuration
    // A missing exit candle ends the starting view at the last available candle before it.
    if (exit.toInstant(TimeZone.UTC) < nextTime) {
        val endLimit = minOf(bars.lastIndex, exitIndex + contextBars - setupBars)
        while (end < endLimit && bars[end + 1].timestamp.toInstant(TimeZone.UTC) == nextTime) {
            end++
            nextTime += timeframe.barDuration
        }
    }
    return BarWindow(start, end - start + 1)
}
