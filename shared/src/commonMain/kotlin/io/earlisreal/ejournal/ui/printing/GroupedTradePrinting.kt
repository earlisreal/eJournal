package io.earlisreal.ejournal.ui.printing

import androidx.compose.ui.geometry.Rect
import io.earlisreal.ejournal.domain.analytics.TradeType
import io.earlisreal.ejournal.domain.analytics.classifyTradeType
import io.earlisreal.ejournal.domain.marketdata.Bar
import io.earlisreal.ejournal.domain.marketdata.BarAggregator
import io.earlisreal.ejournal.domain.marketdata.ChartTimeframe
import io.earlisreal.ejournal.domain.marketdata.PositionChartData
import io.earlisreal.ejournal.domain.marketdata.containingBar
import io.earlisreal.ejournal.domain.marketdata.coversTenSecondFills
import io.earlisreal.ejournal.domain.model.ClosedPosition
import io.earlisreal.ejournal.domain.model.Market
import io.earlisreal.ejournal.domain.model.TradeDirection
import io.earlisreal.ejournal.ui.chart.canvas.markerFor
import io.github.earlisreal.wickplot.BarWindow
import io.github.earlisreal.wickplot.ChartInitialView
import io.github.earlisreal.wickplot.PriceMarker
import io.github.earlisreal.wickplot.TradeFramingMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlin.coroutines.coroutineContext
import kotlin.time.Duration

@Serializable
internal enum class CandleSpacing(val millimeters: Float, val label: String) {
    COMPACT(1.2f, "Compact · 1.2 mm"),
    STANDARD(1.5f, "Standard · 1.5 mm"),
    LARGE(2f, "Large · 2 mm"),
    EXTRA_LARGE(2.5f, "Extra large · 2.5 mm"),
}

@Serializable
internal data class GroupedPrintPreferences(
    val enabled: Boolean = false,
    @Transient
    val includeAll: Boolean = false,
    val timeframes: List<ChartTimeframe> = listOf(ChartTimeframe.FIVE_MIN, ChartTimeframe.ONE_MIN, ChartTimeframe.TEN_SEC),
    val spacing: CandleSpacing = CandleSpacing.STANDARD,
    val orientation: PrintOrientation = PrintOrientation.LANDSCAPE,
    val highlightDetails: Boolean = true,
)

internal data class GroupedPrintPage(
    val positions: List<ClosedPosition>,
    val rows: List<List<PrintChart>>,
    val number: Int,
    val total: Int,
    val highlightDetails: Boolean,
    val notices: List<String>,
) {
    fun headerBounds(area: Rect): Rect = area.copy(bottom = area.top + GROUP_HEADER_HEIGHT)

    fun chartBounds(area: Rect): List<Rect> {
        val height = (area.height - GROUP_HEADER_HEIGHT - GROUP_GAP * (rows.size - 1)) / rows.size
        return rows.flatMapIndexed { row, charts ->
            val top = area.top + GROUP_HEADER_HEIGHT + row * (height + GROUP_GAP)
            val width = groupedPanelWidth(area.width, charts.size)
            charts.indices.map { column ->
                val left = area.left + column * (width + GROUP_GAP)
                Rect(left, top, left + width, top + height)
            }
        }
    }
}

internal data class GroupedFillMarker(val marker: PriceMarker, val direction: TradeDirection)

private data class SymbolDay(val portfolioId: Long?, val market: Market, val symbol: String, val date: LocalDate)

private fun ClosedPosition.symbolDay(): SymbolDay? =
    if (isClosed && classifyTradeType(this) == TradeType.DAY) {
        SymbolDay(transactions.firstOrNull()?.portfolioId, market, symbol, entryDatetime.date)
    } else null

private sealed interface PrintSelection {
    data class Day(val key: SymbolDay) : PrintSelection
    data class Individual(val position: ClosedPosition) : PrintSelection
}

internal suspend fun loadGroupedPrintDocument(
    selected: List<ClosedPosition>,
    portfolioPositions: List<ClosedPosition>,
    options: GroupedPrintPreferences,
    source: PositionChartData,
    style: PrintStyle,
    margins: PrintMargins,
    overlapVolume: Boolean,
): TradePrintDocument {
    val layout = PrintLayout(1, 1, options.orientation)
    val width = layout.width - margins.left - margins.right
    val height = layout.height - margins.top - margins.bottom
    val capacity = (width - PRICE_AXIS_ALLOWANCE).barCapacity(options.spacing)
    val halfCapacity = (groupedPanelWidth(width, 2) - PRICE_AXIS_ALLOWANCE).barCapacity(options.spacing)
    val maxRows = ((height - GROUP_HEADER_HEIGHT + GROUP_GAP) / (MIN_ROW_HEIGHT + GROUP_GAP)).toInt().coerceAtLeast(1)
    val selection = selected.groupBy { position ->
        position.symbolDay()?.let(PrintSelection::Day) ?: PrintSelection.Individual(position)
    }
    val allByDay = if (options.includeAll) portfolioPositions.groupBy { it.symbolDay() } else emptyMap()
    val pages = mutableListOf<List<PrintChart>>()
    val groupedPages = mutableMapOf<Int, GroupedPrintPage>()
    for ((item, positions) in selection) {
        coroutineContext.ensureActive()
        when (item) {
            is PrintSelection.Individual -> pages += loadPrintPages(positions, layout, null, source)
            is PrintSelection.Day -> {
                val group = (positions + allByDay[item.key].orEmpty())
                    .distinctBy { it.openingTransactionId ?: it }.sortedBy { it.entryDatetime }
                val result = planGroup(group, options, source, capacity, halfCapacity)
                val laidOut = result.sheets.flatMap { rows ->
                    if (rows.size <= maxRows) listOf(rows)
                    else if (maxRows == 1) rows.chunked(1)
                    else rows.drop(1).chunked(maxRows - 1).map { listOf(rows.first()) + it }
                }
                for ((index, rows) in laidOut.withIndex()) {
                    groupedPages[pages.size] = GroupedPrintPage(
                        group, rows, index + 1, laidOut.size, options.highlightDetails, result.notices,
                    )
                    pages += rows.flatten()
                }
            }
        }
    }
    return TradePrintDocument(layout, pages, style, margins, overlapVolume, groupedPages)
}

private data class ChartSeries(
    val timeframe: ChartTimeframe,
    val bars: List<Bar>,
    val positions: List<ClosedPosition>,
) {
    private val framing = if (timeframe == ChartTimeframe.DAILY || timeframe == ChartTimeframe.WEEKLY) {
        TradeFramingMode.CALENDAR
    } else TradeFramingMode.INTRADAY

    fun frame(entry: LocalDateTime, exit: LocalDateTime): IntRange {
        val window = ChartInitialView.forTrade(bars, entry, exit, framing)
        return window.startIndex until window.startIndex + window.visibleBars
    }

    fun chart(range: IntRange, markers: List<GroupedFillMarker>): PrintChart = PrintChart(
        positions.first(), timeframe, bars, BarWindow(range.first, range.barCount), groupMarkers = markers,
    )
}

private data class GroupPlan(val sheets: List<List<List<PrintChart>>>, val notices: List<String>)

private suspend fun planGroup(
    positions: List<ClosedPosition>,
    options: GroupedPrintPreferences,
    source: PositionChartData,
    capacity: Int,
    halfCapacity: Int,
): GroupPlan {
    val first = positions.first()
    val notices = mutableListOf<String>()

    suspend fun series(timeframe: ChartTimeframe): ChartSeries? {
        coroutineContext.ensureActive()
        return try {
            val raw = source.bars(first, timeframe)
            val bars = if (raw.any { it.timestamp.date == first.entryDatetime.date }) {
                BarAggregator.aggregate(raw, timeframe).bars
            } else emptyList()
            val covered = mutableListOf<ClosedPosition>()
            var incomplete = 0
            for (position in positions) {
                if (timeframe == ChartTimeframe.TEN_SEC) {
                    if (first.market == Market.US_STOCKS && bars.coversTenSecondFills(position)) covered += position
                    else incomplete++
                } else {
                    val fills = position.fillTimes()
                    val available = fills.count { bars.containingBar(it, timeframe.barDuration) != null }
                    if (available > 0) covered += position
                    if (available < fills.size) incomplete++
                }
            }
            if (incomplete > 0) {
                notices += if (covered.isEmpty()) "${timeframe.label} data unavailable"
                    else "${timeframe.label} data missing for $incomplete of ${positions.size} positions"
            }
            if (covered.isEmpty()) null else ChartSeries(timeframe, bars, covered)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            notices += "Could not read ${timeframe.label} data"
            null
        }
    }

    val series = options.timeframes.distinct().sortedByDescending { it.barDuration }.mapNotNull { series(it) }
    if (series.isEmpty()) {
        val empty = PrintChart(first, options.timeframes.first(), unavailable = "No chart data available")
        return GroupPlan(listOf(listOf(listOf(empty))), notices)
    }
    val overview = series.first()
    val overviewRange = overview.positions.map { overview.frame(it.entryDatetime, it.exitDatetime) }.cover()
    val promoted = if (overview.timeframe == ChartTimeframe.FIVE_MIN && overviewRange.barCount > capacity) {
        series(ChartTimeframe.FIFTEEN_MIN)
    } else null
    val actualOverview = promoted ?: overview
    val rows = series.mapIndexed { index, data ->
        val current = if (index == 0) actualOverview else data
        val windows = when {
            index == 0 && (current.timeframe != ChartTimeframe.TEN_SEC || overviewRange.barCount <= capacity) -> {
                val range = if (promoted == null) overviewRange else {
                    val start = overview.bars[overviewRange.first].timestamp
                    val end = overview.bars[overviewRange.last].timestamp.plusBars(ChartTimeframe.FIVE_MIN.barDuration)
                    val left = promoted.bars.indexOfLast { it.timestamp <= start }.coerceAtLeast(0)
                    left..promoted.bars.indexOfLast { it.timestamp < end }.coerceAtLeast(left)
                }
                range.split(capacity)
            }
            else -> detailWindows(current, capacity)
        }
        val markers = markersForGroup(current)
        windows.map { current.chart(it, markers) }
    }
    return GroupPlan(assembleSheets(rows, halfCapacity, overview = true), notices.distinct())
}

private fun detailWindows(series: ChartSeries, capacity: Int): List<IntRange> {
    val candidates = series.positions.flatMap { position ->
        val frame = series.frame(position.entryDatetime, position.exitDatetime)
        val entry = series.bars.indexOfLast { it.timestamp <= position.entryDatetime }.coerceAtLeast(0)
        val exit = series.bars.indexOfLast { it.timestamp <= position.exitDatetime }.coerceAtLeast(entry)
        if (series.timeframe == ChartTimeframe.TEN_SEC && exit - entry + 1 > capacity) {
            position.fillTimes().map { series.frame(it, it) }
        } else listOf(frame)
    }
    val merged = mutableListOf<IntRange>()
    for (candidate in candidates.sortedBy { it.first }) {
        val last = merged.lastOrNull()
        val union = if (last == null) candidate else last.first..maxOf(last.last, candidate.last)
        if (last != null && (candidate.last <= last.last || union.barCount <= capacity)) {
            merged[merged.lastIndex] = union
        } else merged += candidate
    }
    return merged.flatMap { it.split(capacity) }
}

private fun ClosedPosition.fillTimes() =
    transactions.map { it.datetime }.ifEmpty { listOf(entryDatetime, exitDatetime) }

private fun markersForGroup(series: ChartSeries): List<GroupedFillMarker> {
    // A reversal belongs to both positions. Its one marker uses the opening side's color.
    return series.positions.asReversed().flatMap { position ->
        position.transactions.map { it to position.direction }
    }.distinctBy { (transaction, _) -> transaction.id }
        .sortedBy { (transaction, _) -> transaction.datetime }
        .mapNotNull { (transaction, direction) ->
            markerFor(transaction, series.bars, series.timeframe)?.let { GroupedFillMarker(it, direction) }
        }
}

private fun packRow(charts: List<PrintChart>, halfCapacity: Int): List<List<PrintChart>> = buildList {
    var index = 0
    while (index < charts.size) {
        val first = charts[index++]
        val second = charts.getOrNull(index)
        if (second != null && maxOf(first.window.visibleBars, second.window.visibleBars) <= halfCapacity) {
            add(listOf(first, second))
            index++
        } else add(listOf(first))
    }
}

// Attach each finer row to its closest coarser row. Continuation sheets repeat that context.
private fun assembleSheets(
    chartsByTimeframe: List<List<PrintChart>>,
    halfCapacity: Int,
    overview: Boolean = false,
): List<List<List<PrintChart>>> {
    val charts = chartsByTimeframe.firstOrNull() ?: return listOf(emptyList())
    val rows = if (overview) charts.map { listOf(it) } else packRow(charts, halfCapacity)
    val lower = chartsByTimeframe.drop(1).map { finerCharts ->
        finerCharts.groupBy { chart ->
            val scores = rows.map { row -> row.maxOf { matchScore(it, chart) } }
            val closest = scores.indices.maxBy { scores[it] }
            closest.takeIf { overview || scores[closest] > Duration.ZERO }
        }
    }
    val sheets = rows.flatMapIndexed { index, row ->
        assembleSheets(lower.mapNotNull { it[index] }, halfCapacity).map { listOf(row) + it }
    }
    val outside = lower.mapNotNull { it[null] }
    if (outside.isEmpty()) return sheets
    return (sheets + assembleSheets(outside, halfCapacity)).sortedBy { it.last().first().startTime }
}

private fun matchScore(parent: PrintChart, child: PrintChart): Duration {
    val start = maxOf(parent.startTime, child.startTime).toInstant(TimeZone.UTC)
    val end = minOf(parent.endTime, child.endTime).toInstant(TimeZone.UTC)
    return end - start
}

private val IntRange.barCount get() = last - first + 1
private fun List<IntRange>.cover(): IntRange = minOf { it.first }..maxOf { it.last }

private fun IntRange.split(capacity: Int): List<IntRange> = buildList {
    if (barCount <= capacity) {
        add(this@split)
        return@buildList
    }
    val overlap = minOf(10, capacity / 3)
    val pageCount = (barCount - overlap + capacity - overlap - 1) / (capacity - overlap)
    var start = first
    for (pagesRemaining in pageCount downTo 1) {
        val remaining = last - start + 1 - overlap
        val bars = (remaining + pagesRemaining - 1) / pagesRemaining + overlap
        val end = start + bars - 1
        add(start..end)
        start = end + 1 - overlap
    }
}

internal val PrintChart.startTime get() = bars[window.startIndex].timestamp
internal val PrintChart.endTime get() = bars[window.startIndex + window.visibleBars - 1].timestamp.plusBars(timeframe.barDuration)

private fun LocalDateTime.plusBars(duration: Duration): LocalDateTime =
    (toInstant(TimeZone.UTC) + duration).toLocalDateTime(TimeZone.UTC)

private fun groupedPanelWidth(width: Float, columns: Int) = (width - GROUP_GAP * (columns - 1)) / columns
private fun Float.barCapacity(spacing: CandleSpacing) = (this / (spacing.millimeters * 72f / 25.4f)).toInt().coerceAtLeast(1)
private val GROUP_GAP = mmToPoints(3)
private val GROUP_HEADER_HEIGHT = mmToPoints(8)
private val MIN_ROW_HEIGHT = mmToPoints(34)
private val PRICE_AXIS_ALLOWANCE = mmToPoints(21)
