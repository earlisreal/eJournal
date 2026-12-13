package io.earlisreal.ejournal.ui.chart.canvas

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import io.github.earlisreal.wickplot.BarWindow
import io.github.earlisreal.wickplot.CandlestickCanvasChart
import io.github.earlisreal.wickplot.ChartAppearance
import io.github.earlisreal.wickplot.ChartInitialView
import io.github.earlisreal.wickplot.LineOverlay
import io.github.earlisreal.wickplot.LinePoint
import io.github.earlisreal.wickplot.PriceMarker
import io.github.earlisreal.wickplot.TradeFramingMode
import io.earlisreal.ejournal.domain.marketdata.Bar
import io.earlisreal.ejournal.domain.marketdata.ChartTimeframe
import io.earlisreal.ejournal.domain.marketdata.VwapPoint
import io.earlisreal.ejournal.domain.marketdata.containingBar
import io.earlisreal.ejournal.domain.model.Action
import io.earlisreal.ejournal.domain.model.ClosedPosition
import io.earlisreal.ejournal.domain.model.TradeDirection
import io.earlisreal.ejournal.domain.model.Transaction
import io.earlisreal.ejournal.ui.theme.AppTheme
import io.earlisreal.ejournal.ui.viewmodel.AnalysisPane

/**
 * Maps an [AnalysisPane] onto the plain data the native [CandlestickCanvasChart] draws, and bridges the
 * app theme onto the chart's colours. This is the production entry point for the Analysis screen's
 * chart. The adapter supplies eJournal's chart appearance and review data to wickplot.
 */
@Composable
fun CandlestickCanvasChart(
    pane: AnalysisPane,
    position: ClosedPosition?,
    vwapEnabled: Boolean,
    overlapVolume: Boolean,
    modifier: Modifier = Modifier,
) {
    val bars = pane.chartData?.bars ?: emptyList()
    val tf = pane.timeframe
    val intraday = tf in INTRADAY
    val appearance = remember(tf, overlapVolume) {
        ChartAppearance(
            reservedVolumeFraction = 0.25f,
            overlapVolume = overlapVolume,
            compactCandles = true,
            adaptiveTimeAxis = true,
            timeAxisSeconds = tf == ChartTimeframe.TEN_SEC,
            showMarkerOutline = false,
        )
    }

    val appColors = AppTheme.colors
    val direction = position?.direction ?: TradeDirection.LONG
    val colors = remember(appColors, direction) { chartColorsFrom(appColors, direction) }

    // Precompute the derived overlays once per data load, not per frame.
    val markers = remember(bars, position, tf) { if (position != null) markersFor(position, bars, tf) else emptyList() }
    val overlays = remember(bars, vwapEnabled, pane.chartData) {
        val points = if (vwapEnabled && intraday) vwapFor(bars, pane.chartData?.vwap.orEmpty()) else emptyList()
        if (points.isEmpty()) emptyList() else listOf(LineOverlay(points = points, label = "VWAP"))
    }
    val initialWindow = remember(bars, position, tf) {
        if (position != null && bars.isNotEmpty()) {
            val mode = if (intraday) TradeFramingMode.INTRADAY else TradeFramingMode.CALENDAR
            ChartInitialView.forTrade(bars, position.entryDatetime, position.exitDatetime, mode)
        } else BarWindow.initial(bars.size)
    }

    val market = position?.market
    val backgroundBands = remember(bars, market, intraday, colors.background) {
        sessionBackgroundBands(bars, market, intraday, colors.background)
    }
    val title = "${position?.symbol ?: ""} · ${tf.label}"
    CandlestickCanvasChart(
        bars = bars,
        markers = markers,
        title = title,
        modifier = modifier,
        colors = colors,
        overlays = overlays,
        intraday = intraday,
        initialWindow = initialWindow,
        backgroundBands = backgroundBands,
        appearance = appearance,
    )
}

private val INTRADAY = setOf(ChartTimeframe.TEN_SEC, ChartTimeframe.ONE_MIN, ChartTimeframe.FIVE_MIN, ChartTimeframe.FIFTEEN_MIN)

/**
 * Place each trade fill on the bar that contains it — the last bar whose timestamp is at or before
 * the fill time (works for daily bars at midnight and intraday bars at the minute). Dedupes by
 * transaction id.
 */
internal fun markersFor(position: ClosedPosition, bars: List<Bar>, timeframe: ChartTimeframe): List<PriceMarker> {
    if (bars.isEmpty()) return emptyList()
    val seen = HashSet<Long>()
    return position.transactions.mapNotNull { tx ->
        if (seen.add(tx.id)) markerFor(tx, bars, timeframe) else null
    }
}

internal fun markerFor(tx: Transaction, bars: List<Bar>, timeframe: ChartTimeframe): PriceMarker? {
    val index = bars.containingBar(tx.datetime, timeframe.barDuration) ?: return null
    return PriceMarker(barIndex = index, price = tx.price, isBuy = tx.action == Action.BUY)
}

/** Anchor each VWAP point to its bar by timestamp so the line tracks the candles. */
private fun vwapFor(bars: List<Bar>, vwap: List<VwapPoint>): List<LinePoint> {
    if (bars.isEmpty() || vwap.isEmpty()) return emptyList()
    val indices = buildMap {
        bars.forEachIndexed { index, bar ->
            if (bar.timestamp !in this) put(bar.timestamp, index)
        }
    }
    return vwap.mapNotNull { p ->
        indices[p.timestamp]?.let { LinePoint(barIndex = it, value = p.value) }
    }
}
