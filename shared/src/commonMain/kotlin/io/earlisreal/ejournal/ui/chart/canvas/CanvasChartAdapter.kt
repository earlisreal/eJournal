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
import io.earlisreal.ejournal.domain.model.Action
import io.earlisreal.ejournal.domain.model.ClosedPosition
import io.earlisreal.ejournal.domain.model.TradeDirection
import io.earlisreal.ejournal.ui.theme.AppTheme
import io.earlisreal.ejournal.ui.viewmodel.AnalysisState
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Maps [AnalysisState] onto the plain data the native [CandlestickCanvasChart] draws, and bridges the
 * app theme onto the chart's colours. This is the production entry point for the Analysis screen's
 * chart. The adapter supplies eJournal's chart appearance and review data to wickplot.
 */
@Composable
fun CandlestickCanvasChart(state: AnalysisState, modifier: Modifier = Modifier) {
    val bars = state.chartData?.bars ?: emptyList()
    val position = state.position
    val tf = state.activeTimeframe
    val intraday = tf in INTRADAY
    val appearance = remember(tf) {
        ChartAppearance(
            reservedVolumeFraction = 0.25f,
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
    val overlays = remember(bars, state.vwapEnabled, state.chartData) {
        val points = if (state.vwapEnabled) vwapFor(bars, state.chartData?.vwap ?: emptyList()) else emptyList()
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
    return position.transactions.filter { seen.add(it.id) }.mapNotNull { tx ->
        val idx = bars.indexOfLast { it.timestamp <= tx.datetime }
        val bar = bars.getOrNull(idx)
        if (bar == null || tx.datetime.toInstant(UTC) >= bar.timestamp.toInstant(UTC) + timeframe.barDuration) null
        else PriceMarker(barIndex = idx, price = tx.price, isBuy = tx.action == Action.BUY)
    }
}

/** Anchor each VWAP point to its bar by timestamp so the line tracks the candles. */
private fun vwapFor(bars: List<Bar>, vwap: List<VwapPoint>): List<LinePoint> {
    if (bars.isEmpty() || vwap.isEmpty()) return emptyList()
    return vwap.mapNotNull { p ->
        val idx = bars.indexOfFirst { it.timestamp == p.timestamp }
        if (idx < 0) null else LinePoint(barIndex = idx, value = p.value)
    }
}

private val ChartTimeframe.barDuration: Duration
    get() = when (this) {
        ChartTimeframe.TEN_SEC -> 10.seconds
        ChartTimeframe.ONE_MIN -> 1.minutes
        ChartTimeframe.FIVE_MIN -> 5.minutes
        ChartTimeframe.FIFTEEN_MIN -> 15.minutes
        ChartTimeframe.DAILY -> 1.days
        ChartTimeframe.WEEKLY -> 7.days
    }

private val UTC = TimeZone.UTC
