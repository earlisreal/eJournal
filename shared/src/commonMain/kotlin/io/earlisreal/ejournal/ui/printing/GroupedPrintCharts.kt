package io.earlisreal.ejournal.ui.printing

import io.earlisreal.ejournal.domain.analytics.marketClock
import io.earlisreal.ejournal.domain.analytics.TradeType
import io.earlisreal.ejournal.domain.analytics.classifyTradeType
import io.earlisreal.ejournal.domain.marketdata.Bar
import io.earlisreal.ejournal.domain.marketdata.BarAggregator
import io.earlisreal.ejournal.domain.marketdata.ChartTimeframe
import io.earlisreal.ejournal.domain.marketdata.PositionChartData
import io.earlisreal.ejournal.domain.marketdata.containingCandle
import io.earlisreal.ejournal.domain.model.Action
import io.earlisreal.ejournal.domain.model.ClosedPosition
import io.earlisreal.ejournal.domain.model.Market
import io.earlisreal.ejournal.domain.model.TradeDirection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.coroutines.coroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

internal val groupedTimeframes = listOf(
    ChartTimeframe.TEN_SEC, ChartTimeframe.ONE_MIN, ChartTimeframe.FIVE_MIN, ChartTimeframe.FIFTEEN_MIN,
)

internal data class PrintDay(val market: Market, val symbol: String, val date: LocalDate) {
    val label get() = "$symbol · $date"
}

internal data class GroupedPrintFill(
    val reference: String,
    val roles: List<PrintFillRole>,
    val time: LocalDateTime?,
    val recorded: Boolean,
    val price: Double,
) {
    val timeLabel: String
        get() = time?.let { formatExecutionTime(it.time) + if (recorded) " (recorded)" else "" } ?: "Time unavailable"
}

internal data class PrintFillRole(val positionNumber: Int, val opening: Boolean) {
    val label get() = if (opening) "In" else "Out"
}

internal data class PrintBarSeries(val bars: List<Bar> = emptyList(), val failed: Boolean = false) {
    fun index(fill: GroupedPrintFill, timeframe: ChartTimeframe): Int? =
        fill.time?.let { containingCandle(bars, it, timeframe) }?.takeIf { fill.price.isFinite() }
}

internal sealed interface GroupedPrintItem {
    data class Individual(val chart: PrintChart) : GroupedPrintItem

    data class Day(
        val day: PrintDay,
        val positions: List<ClosedPosition>,
        val fills: List<GroupedPrintFill>,
        val requested: ChartTimeframe,
        val series: Map<ChartTimeframe, PrintBarSeries>,
    ) : GroupedPrintItem
}

internal fun ClosedPosition.canGroupForPrinting(): Boolean = isClosed && classifyTradeType(this) == TradeType.DAY

private fun elapsed(start: LocalDateTime, end: LocalDateTime): Duration =
    end.toInstant(TimeZone.UTC) - start.toInstant(TimeZone.UTC)

internal fun formatExecutionTime(time: LocalTime): String {
    val seconds = listOf(time.hour, time.minute, time.second).joinToString(":") { it.toString().padStart(2, '0') }
    val fraction = time.nanosecond.toString().padStart(9, '0').trimEnd('0')
    return if (fraction.isEmpty()) seconds else "$seconds.$fraction"
}

internal suspend fun loadGroupedPrintItems(
    positions: List<ClosedPosition>,
    timeframe: ChartTimeframe,
    source: PositionChartData,
): List<GroupedPrintItem> {
    val groups = positions.withIndex().groupBy { (index, position) ->
        if (position.canGroupForPrinting()) {
            PrintDay(position.market, position.symbol, position.entryDatetime.date)
        } else index
    }
    return groups.map { (key, group) ->
        coroutineContext.ensureActive()
        val first = group.first().value
        if (key !is PrintDay) {
            GroupedPrintItem.Individual(loadPrintPages(listOf(first), PrintLayout(1, 1), null, source).single().single())
        } else {
            val sorted = group.sortedBy { it.value.entryDatetime }.map { it.value }
            val requested = if (key.market != Market.US_STOCKS && timeframe == ChartTimeframe.TEN_SEC) ChartTimeframe.ONE_MIN else timeframe
            val minute = loadPrintSeries(source, first, ChartTimeframe.ONE_MIN)
            val fills = fillsForDay(sorted)
            val series = buildMap {
                put(ChartTimeframe.ONE_MIN, minute)
                for (interval in groupedTimeframes.drop(2)) {
                    put(interval, minute.copy(bars = BarAggregator.aggregate(minute.bars, interval).bars))
                }
                if (requested == ChartTimeframe.TEN_SEC) put(requested, loadPrintSeries(source, first, requested))
                if (fills.isNotEmpty() && fills.none { it.time != null } && minute.bars.isEmpty()) {
                    put(ChartTimeframe.DAILY, loadPrintSeries(source, first, ChartTimeframe.DAILY))
                }
            }
            GroupedPrintItem.Day(key, sorted, fills, requested, series)
        }
    }
}

private suspend fun loadPrintSeries(
    source: PositionChartData,
    position: ClosedPosition,
    timeframe: ChartTimeframe,
): PrintBarSeries = try {
    PrintBarSeries(source.bars(position, timeframe).filter { it.timestamp.date == position.entryDatetime.date })
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    PrintBarSeries(failed = true)
}

private fun fillsForDay(positions: List<ClosedPosition>): List<GroupedPrintFill> {
    val fills = linkedMapOf<Pair<Long, Long>, GroupedPrintFill>()
    positions.forEachIndexed { positionIndex, position ->
        position.transactions.distinctBy { it.id }.forEachIndexed { index, tx ->
            val verified = tx.verifiedExecutionInstant?.toLocalDateTime(marketClock(position.market))
            val recorded = tx.datetime.takeIf {
                it.time != LocalTime(0, 0) && (tx.verifiedMarketDate == null || position.market != Market.US_STOCKS)
            }
            val positionNumber = positionIndex + 1
            val role = PrintFillRole(positionNumber, (tx.action == Action.BUY) == (position.direction == TradeDirection.LONG))
            val reference = "$positionNumber.${index + 1}"
            val identity = tx.portfolioId to tx.id
            val previous = fills[identity]
            fills[identity] = if (previous == null) {
                GroupedPrintFill(reference, listOf(role), verified ?: recorded, verified == null, tx.price)
            } else previous.copy(roles = previous.roles + role)
        }
    }
    return fills.values.sortedBy { it.time }
}

internal data class GroupedChartPanel(
    val day: PrintDay,
    val timeframe: ChartTimeframe,
    val bars: List<Bar>,
    val fills: List<GroupedPrintFill> = emptyList(),
    val overview: Boolean = false,
    val message: String? = null,
    val continuation: Boolean = false,
) {
    val title: String
        get() {
            val range = bars.takeIf { it.isNotEmpty() && timeframe in groupedTimeframes }?.let {
                val end = (it.last().timestamp.toInstant(TimeZone.UTC) + timeframe.barDuration).toLocalDateTime(TimeZone.UTC)
                " · ${formatExecutionTime(it.first().timestamp.time)}–${formatExecutionTime(end.time)}"
            }.orEmpty()
            return day.label + " · " + timeframe.label + (if (overview) " overview" else "") + range +
                (if (continuation) " · continued" else "")
        }
}

private data class DetailSpan(val from: LocalDateTime, val through: LocalDateTime, val fills: List<GroupedPrintFill>)

internal fun planGroupedPanels(
    item: GroupedPrintItem.Day,
    maxCandles: Int,
    fits: (GroupedChartPanel) -> Boolean,
): List<GroupedChartPanel> {
    val timed = item.fills.filter { it.time != null }
    val unknown = item.fills - timed.toSet()
    val primary = item.series.getValue(item.requested)
    val overlong = item.positions.filter { position ->
        if (elapsed(position.entryDatetime, position.exitDatetime) >= item.requested.barDuration * maxCandles) {
            true
        } else {
            val bars = barsInSpan(primary.bars, item.requested, position.entryDatetime, position.exitDatetime)
            bars.isNotEmpty() && !fits(GroupedChartPanel(item.day, item.requested, bars))
        }
    }
    val spans = timed.map { fill ->
        val time = checkNotNull(fill.time)
        val held = item.positions.firstOrNull {
            it !in overlong && time >= it.entryDatetime && time <= it.exitDatetime
        }
        DetailSpan(held?.entryDatetime ?: time, held?.exitDatetime ?: time, listOf(fill))
    }
    val panels = mutableListOf<GroupedChartPanel>()
    val overviewSpans = mutableListOf<Pair<LocalDateTime, LocalDateTime>>()
    for (position in overlong) {
        val last = overviewSpans.lastOrNull()
        if (last != null && position.entryDatetime <= last.second) {
            overviewSpans[overviewSpans.lastIndex] = last.first to maxOf(last.second, position.exitDatetime)
        } else overviewSpans += position.entryDatetime to position.exitDatetime
    }
    val overviews = overviewSpans.flatMap { (from, through) -> overviewPanels(item, from, through, fits).map { from to it } }

    var start = 0
    while (start < spans.size) {
        val clusterEnd = (start + 1 until spans.size).firstOrNull { index ->
            val earlier = spans[index - 1].fills.single().time!!
            val later = spans[index].fills.single().time!!
            elapsed(earlier, later) >= 30.minutes && item.positions.none {
                it.entryDatetime < later && it.exitDatetime > earlier
            }
        } ?: spans.size
        while (start < clusterEnd) {
            var best: GroupedChartPanel? = null
            var bestEnd = start
            var bestGap: Duration? = null
            var through = spans[start].through
            val from = spans[start].from
            for (end in start + 1..clusterEnd) {
                through = maxOf(through, spans[end - 1].through)
                val fills = timed.subList(start, end)
                if (elapsed(checkNotNull(fills.first().time), checkNotNull(fills.last().time)) >=
                    item.requested.barDuration * maxCandles) break
                val whole = DetailSpan(from, through, fills)
                val candidate = fittingPanel(item, whole, fits) ?: fittingPanel(
                    item, DetailSpan(checkNotNull(fills.first().time), checkNotNull(fills.last().time), fills), fits,
                )
                if (candidate == null) break
                val next = timed.getOrNull(end)?.time
                val last = checkNotNull(fills.last().time)
                val flatGap = next?.takeIf { later ->
                    item.positions.none { it.entryDatetime < later && it.exitDatetime > last }
                }?.let { elapsed(last, it) }
                if (bestGap == null || end == clusterEnd || (flatGap != null && flatGap >= bestGap)) {
                    best = candidate
                    bestEnd = end
                    bestGap = flatGap
                }
            }
            if (best == null) {
                val fill = timed[start]
                check(!item.hasCandle(fill)) { "The printable area is too small for this fill." }
                best = missingPanel(item, listOf(fill))
                bestEnd = start + 1
                while (bestEnd < clusterEnd && !item.hasCandle(timed[bestEnd])) {
                    val more = missingPanel(item, timed.subList(start, bestEnd + 1))
                    if (!fits(more)) break
                    best = more
                    bestEnd++
                }
            }
            val previous = panels.lastOrNull()
            val firstTime = best.fills.firstOrNull()?.time
            val previousTime = previous?.fills?.lastOrNull()?.time
            if (firstTime != null && previousTime != null && previous.timeframe == best.timeframe) {
                val firstCandle = containingCandle(best.bars, firstTime, best.timeframe)
                val previousCandle = containingCandle(previous.bars, previousTime, previous.timeframe)
                if (firstCandle != null && previousCandle != null &&
                    best.bars[firstCandle].timestamp == previous.bars[previousCandle].timestamp
                ) best = best.copy(continuation = true)
            }
            panels += best
            start = bestEnd
        }
    }
    if (unknown.isNotEmpty() || panels.isEmpty()) {
        val context = if (timed.isEmpty()) dateContext(item, fits) else emptyList()
        fun unknownPanel(fills: List<GroupedPrintFill>, continuation: Boolean) =
            context.firstOrNull()?.copy(fills = fills, continuation = continuation) ?: missingPanel(item, fills)
        var remaining = unknown
        while (remaining.isNotEmpty()) {
            var count = remaining.size
            val continuation = remaining.size < unknown.size
            while (count > 1 && !fits(unknownPanel(remaining.take(count), continuation))) count /= 2
            panels += unknownPanel(remaining.take(count), continuation)
            remaining = remaining.drop(count)
        }
        panels += context.drop(1)
        if (panels.isEmpty()) panels += missingPanel(item, emptyList())
    }
    return (overviews + panels.map { it.fills.firstOrNull()?.time to it })
        .sortedWith(compareBy<Pair<LocalDateTime?, GroupedChartPanel>> { it.first == null }.thenBy { it.first })
        .map { it.second }
}

private fun dateContext(item: GroupedPrintItem.Day, fits: (GroupedChartPanel) -> Boolean): List<GroupedChartPanel> {
    val timeframe = if (item.series.getValue(ChartTimeframe.FIFTEEN_MIN).bars.isNotEmpty()) ChartTimeframe.FIFTEEN_MIN
        else ChartTimeframe.DAILY
    val bars = item.series[timeframe]?.bars.orEmpty()
    if (bars.isEmpty()) return emptyList()
    val panel = GroupedChartPanel(item.day, timeframe, bars, overview = true, message = "Fill times unavailable")
    return splitOverview(panel, fits)
}

private fun GroupedPrintItem.Day.hasCandle(fill: GroupedPrintFill): Boolean =
    series.getValue(requested).index(fill, requested) != null ||
        (requested == ChartTimeframe.TEN_SEC && series.getValue(ChartTimeframe.ONE_MIN).index(fill, ChartTimeframe.ONE_MIN) != null)

private fun barsInSpan(bars: List<Bar>, interval: ChartTimeframe, from: LocalDateTime, through: LocalDateTime): List<Bar> =
    bars.filter { it.timestamp <= through && elapsed(it.timestamp, from) < interval.barDuration }

private fun missingPanel(item: GroupedPrintItem.Day, fills: List<GroupedPrintFill>): GroupedChartPanel {
    val failed = item.series[item.requested]?.failed == true ||
        (item.requested == ChartTimeframe.TEN_SEC && item.series[ChartTimeframe.ONE_MIN]?.failed == true)
    val message = when {
        failed -> "Could not read chart data"
        fills.none { it.time != null } && fills.isNotEmpty() -> "Fill times unavailable"
        else -> "${item.requested.label} chart data unavailable"
    }
    return GroupedChartPanel(item.day, item.requested, emptyList(), fills, message = message)
}

private fun fittingPanel(
    item: GroupedPrintItem.Day,
    span: DetailSpan,
    fits: (GroupedChartPanel) -> Boolean,
): GroupedChartPanel? {
    val requested = item.requested
    val primary = item.series.getValue(requested)
    val timeframe = when {
        span.fills.all { primary.index(it, requested) != null } -> requested
        requested == ChartTimeframe.TEN_SEC &&
            span.fills.all { item.series.getValue(ChartTimeframe.ONE_MIN).index(it, ChartTimeframe.ONE_MIN) != null } ->
            ChartTimeframe.ONE_MIN
        else -> return null
    }
    val bars = item.series.getValue(timeframe).bars
    val firstFill = item.series.getValue(timeframe).index(span.fills.first(), timeframe) ?: return null
    val lastFill = item.series.getValue(timeframe).index(span.fills.last(), timeframe) ?: return null
    val first = bars.indexOfFirst { it.timestamp >= span.from }.let { if (it < 0) firstFill else minOf(it, firstFill) }
    val last = maxOf(lastFill, bars.indexOfLast { it.timestamp <= span.through })
    val message = if (timeframe != requested) {
        if (primary.failed) "Could not read 10s data" else "10s data unavailable"
    } else null
    for (context in listOf(6, 2, 0)) {
        var left = first
        var right = last
        repeat(context) {
            if (left > 0 && elapsed(bars[left - 1].timestamp, bars[left].timestamp) == timeframe.barDuration) left--
            if (right < bars.lastIndex && elapsed(bars[right].timestamp, bars[right + 1].timestamp) == timeframe.barDuration) right++
        }
        val panel = GroupedChartPanel(item.day, timeframe, bars.subList(left, right + 1), span.fills, message = message)
        if (fits(panel)) return panel
    }
    return null
}

private fun overviewPanels(
    item: GroupedPrintItem.Day,
    from: LocalDateTime,
    through: LocalDateTime,
    fits: (GroupedChartPanel) -> Boolean,
): List<GroupedChartPanel> {
    val intervals = groupedTimeframes.filter { it.barDuration > item.requested.barDuration }
        .ifEmpty { listOf(ChartTimeframe.FIFTEEN_MIN) }
    var widest: GroupedChartPanel? = null
    for (interval in intervals) {
        val bars = barsInSpan(item.series[interval]?.bars.orEmpty(), interval, from, through)
        if (bars.isEmpty()) continue
        val candidate = GroupedChartPanel(item.day, interval, bars, overview = true)
        if (fits(candidate)) return listOf(candidate)
        widest = candidate
    }
    val panel = widest ?: return listOf(
        GroupedChartPanel(item.day, intervals.last(), emptyList(), overview = true, message = "Overview data unavailable"),
    )
    return splitOverview(panel, fits)
}

private fun splitOverview(panel: GroupedChartPanel, fits: (GroupedChartPanel) -> Boolean): List<GroupedChartPanel> {
    if (fits(panel)) return listOf(panel)
    val result = mutableListOf<GroupedChartPanel>()
    var start = 0
    while (start < panel.bars.size) {
        var end = start + 1
        while (end < panel.bars.size && fits(panel.copy(bars = panel.bars.subList(start, end + 1)))) end++
        result += panel.copy(bars = panel.bars.subList(start, end), continuation = start > 0)
        start = end
    }
    return result
}
