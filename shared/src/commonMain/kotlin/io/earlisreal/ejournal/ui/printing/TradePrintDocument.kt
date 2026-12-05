package io.earlisreal.ejournal.ui.printing

import androidx.compose.ui.geometry.Rect
import io.earlisreal.ejournal.domain.analytics.TradeType
import io.earlisreal.ejournal.domain.analytics.classifyTradeType
import io.earlisreal.ejournal.domain.analytics.verifiedHoldSeconds
import io.earlisreal.ejournal.domain.marketdata.Bar
import io.earlisreal.ejournal.domain.marketdata.BarAggregator
import io.earlisreal.ejournal.domain.marketdata.ChartTimeframe
import io.earlisreal.ejournal.domain.marketdata.PositionChartData
import io.earlisreal.ejournal.domain.model.ClosedPosition
import io.github.earlisreal.wickplot.BarWindow
import io.github.earlisreal.wickplot.ChartInitialView
import io.github.earlisreal.wickplot.TradeFramingMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.serialization.Serializable
import kotlin.coroutines.coroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

internal enum class PrintLayout(val label: String, val columns: Int = 1, val rows: Int = 1) {
    DUAL_PORTRAIT("Dual timeframe · Portrait"),
    FULL_PAGE("Full-page chart"),
    FOUR_TRADES("Four trades per page", 2, 2),
    DUAL_LANDSCAPE("Dual timeframe · Landscape"),
    CONTEXT("Context and execution"),
    SEQUENCE("Execution sequence"),
    TWO_TRADES("Two trades per page", 2, 1),
    SIX_TRADES("Six trades per page", 3, 2),
    EIGHT_TRADES("Eight trades per page", 4, 2);

    val perPage get() = columns * rows
    val landscape get() = this != DUAL_PORTRAIT
    val width get() = mmToPoints(if (landscape) 297 else 210)
    val height get() = mmToPoints(if (landscape) 210 else 297)
}

internal fun mmToPoints(mm: Int): Float = mm * 72f / 25.4f

internal data class PrintMargins(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    constructor(points: Float) : this(points, points, points, points)
}

@Serializable
internal data class PrintStyle(
    val marginMm: Int = 10,
    val grayscale: Boolean = false,
    val showPnl: Boolean = false,
    val showMarkers: Boolean = true,
    val widerExecution: Boolean = false,
)

internal data class PrintChart(
    val position: ClosedPosition,
    val timeframe: ChartTimeframe,
    val bars: List<Bar> = emptyList(),
    val window: BarWindow = BarWindow(0, 0),
    val stage: String? = null,
    val unavailable: String? = null,
) {
    val intraday get() = timeframe != ChartTimeframe.DAILY && timeframe != ChartTimeframe.WEEKLY
}

internal data class TradePrintDocument(
    val layout: PrintLayout,
    val pages: List<List<PrintChart>>,
    val style: PrintStyle,
    val margins: PrintMargins = PrintMargins(mmToPoints(style.marginMm)),
) {
    val printable get() = pages.any { page -> page.any { it.bars.isNotEmpty() } }

    fun chartBounds(): List<Rect> {
        val area = Rect(margins.left, margins.top, layout.width - margins.right, layout.height - margins.bottom)
        val gap = mmToPoints(3)
        val vertical = area.height - gap
        val horizontal = area.width - gap
        val split = horizontal * if (style.widerExecution) 0.35f else 0.5f
        return when (layout) {
            PrintLayout.DUAL_PORTRAIT -> {
                val y = area.top + vertical * 0.4f
                listOf(area.copy(bottom = y), area.copy(top = y + gap))
            }
            PrintLayout.DUAL_LANDSCAPE -> listOf(area.copy(right = area.left + split), area.copy(left = area.left + split + gap))
            PrintLayout.CONTEXT -> {
                val x = area.left + horizontal * 0.4f
                val y = area.top + vertical * 0.5f
                listOf(area.copy(right = x, bottom = y), area.copy(right = x, top = y + gap), area.copy(left = x + gap))
            }
            PrintLayout.SEQUENCE -> {
                val y = area.top + vertical * 0.47f
                listOf(area.copy(bottom = y)) + grid(area.copy(top = y + gap), 3, 1, gap)
            }
            else -> grid(area, layout.columns, layout.rows, gap)
        }
    }
}

private fun grid(area: Rect, columns: Int, rows: Int, gap: Float): List<Rect> {
    val width = (area.width - (columns - 1) * gap) / columns
    val height = (area.height - (rows - 1) * gap) / rows
    return List(columns * rows) { index ->
        val left = area.left + index % columns * (width + gap)
        val top = area.top + index / columns * (height + gap)
        Rect(left, top, left + width, top + height)
    }
}

internal fun usualPrintTimeframe(position: ClosedPosition): ChartTimeframe =
    if (classifyTradeType(position) == TradeType.DAY) ChartTimeframe.ONE_MIN else ChartTimeframe.DAILY

internal suspend fun loadPrintPages(
    positions: List<ClosedPosition>,
    layout: PrintLayout,
    timeframe: ChartTimeframe?,
    source: PositionChartData,
): List<List<PrintChart>> {
    suspend fun chart(position: ClosedPosition, tf: ChartTimeframe): PrintChart {
        coroutineContext.ensureActive()
        return try {
            val raw = if (tf == ChartTimeframe.TEN_SEC) source.nativeTenSecondBars(position) else source.bars(position, tf)
            val dates = position.entryDatetime.date..position.exitDatetime.date
            val mode = if (tf == ChartTimeframe.DAILY || tf == ChartTimeframe.WEEKLY) TradeFramingMode.CALENDAR else TradeFramingMode.INTRADAY
            val aggregated = if (raw.any { it.timestamp.date in dates }) BarAggregator.aggregate(raw, tf).bars else emptyList()
            val bars = if (mode == TradeFramingMode.INTRADAY) {
                aggregated.throughContiguousExitContext(position, tf.barDuration)
            } else aggregated
            val window = ChartInitialView.forTrade(bars, position.entryDatetime, position.exitDatetime, mode)
            PrintChart(position, tf, bars, window, unavailable = "${tf.label} data unavailable".takeIf { bars.isEmpty() })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PrintChart(position, tf, unavailable = "Could not read ${tf.label} chart data")
        }
    }

    return when (layout) {
        PrintLayout.DUAL_PORTRAIT, PrintLayout.DUAL_LANDSCAPE -> positions.map { position ->
            listOf(chart(position, ChartTimeframe.ONE_MIN), chart(position, ChartTimeframe.TEN_SEC))
        }
        PrintLayout.CONTEXT -> positions.map { position ->
            listOf(ChartTimeframe.FIVE_MIN, ChartTimeframe.ONE_MIN, ChartTimeframe.TEN_SEC).map { chart(position, it) }
        }
        PrintLayout.SEQUENCE -> positions.map { position ->
            val overview = chart(position, ChartTimeframe.ONE_MIN)
            val execution = chart(position, ChartTimeframe.TEN_SEC)
            listOf(
                overview,
                execution.snapshot("First entry", position.entryDatetime),
                execution.snapshot("Final exit", position.exitDatetime),
                execution.snapshot("After exit", position.exitDatetime, after = true),
            )
        }
        else -> positions.chunked(layout.perPage).map { page ->
            page.map { chart(it, timeframe ?: usualPrintTimeframe(it)) }
        }
    }
}

private fun List<Bar>.throughContiguousExitContext(position: ClosedPosition, barDuration: Duration): List<Bar> {
    var last = indexOfLast { it.timestamp <= position.exitDatetime }
    val exitBar = getOrNull(last) ?: return emptyList()
    if (exitBar.timestamp.date < position.entryDatetime.date) return emptyList()

    val exit = position.exitDatetime.toInstant(TimeZone.UTC)
    var nextTime = exitBar.timestamp.toInstant(TimeZone.UTC) + barDuration
    // When the exit candle is missing, stop at the last bar before the exit.
    if (exit < nextTime) {
        while (last < lastIndex && this[last + 1].timestamp.toInstant(TimeZone.UTC) == nextTime) {
            last++
            nextTime += barDuration
        }
    }
    return subList(0, last + 1)
}

private fun PrintChart.snapshot(stage: String, time: LocalDateTime, after: Boolean = false): PrintChart {
    val at = bars.binarySearchBy(time) { it.timestamp }.let { if (it >= 0) it else -it - 2 }
    val failure = when {
        unavailable != null -> unavailable
        position.verifiedHoldSeconds() == null -> "Execution time unverified"
        at < 0 -> "No 10s data at execution"
        after && at == bars.lastIndex -> "No 10s data after exit"
        else -> null
    }
    if (failure != null) return copy(bars = emptyList(), stage = stage, unavailable = failure)
    val anchor = time.toInstant(TimeZone.UTC)
    val start = if (after) at + 1 else bars.indexOfFirst { it.timestamp.toInstant(TimeZone.UTC) >= anchor - 90.seconds }
    val end = bars.indexOfLast { it.timestamp.toInstant(TimeZone.UTC) <= anchor + if (after) 180.seconds else 90.seconds }
    if (end < start) return copy(bars = emptyList(), stage = stage, unavailable = "No 10s data after exit")
    return copy(window = BarWindow(start, end - start + 1), stage = stage)
}
