package io.earlisreal.ejournal.ui.printing

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import io.earlisreal.ejournal.domain.marketdata.ChartTimeframe
import io.earlisreal.ejournal.domain.model.ClosedPosition
import io.earlisreal.ejournal.domain.model.Market
import io.earlisreal.ejournal.ui.chart.canvas.markersFor
import io.github.earlisreal.wickplot.BarWindow
import io.github.earlisreal.wickplot.PriceMarker
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlin.math.abs
import kotlin.math.roundToInt

internal enum class PrintVolume(val label: String) {
    SEPARATE("Separate"), OVERLAP("Overlapping"), HIDDEN("Hidden"),
}

internal data class PrintPriceRange(val low: Double, val high: Double) {
    val span get() = high - low
    operator fun contains(price: Double) = price in low..high

    fun pan(fraction: Double) = adjusted(low + span * fraction, high + span * fraction)

    fun zoom(factor: Double, anchor: Double): PrintPriceRange {
        val pivot = low + span * anchor
        return adjusted(pivot + (low - pivot) * factor, pivot + (high - pivot) * factor)
    }

    private fun adjusted(low: Double, high: Double): PrintPriceRange {
        val span = high - low
        val magnitude = maxOf(abs(low), abs(high), 0.001)
        if (!span.isFinite() || span < maxOf(1e-10, magnitude * 1e-10) || magnitude > 1e12) return this
        return PrintPriceRange(low, high)
    }
}

internal data class PrintChartEdit(
    val window: BarWindow? = null,
    val price: PrintPriceRange? = null,
    val vwap: Boolean? = null,
    val volume: PrintVolume? = null,
)

internal data class PrintChartInterval(
    val timeframe: ChartTimeframe,
    val first: LocalDateTime?,
    val last: LocalDateTime?,
)

internal data class AnalysisPrintView(val pane: Int, val interval: PrintChartInterval)

internal fun PrintChart.windowFor(interval: PrintChartInterval): BarWindow? {
    if (interval.timeframe != timeframe || interval.first == null || interval.last == null) return null
    val first = bars.binarySearchBy(interval.first) { it.timestamp }
    val last = bars.binarySearchBy(interval.last) { it.timestamp }
    return if (first >= 0 && last >= first) BarWindow(first, last - first + 1) else null
}

internal sealed interface PrintChartKey {
    data class Individual(val position: ClosedPosition, val timeframe: ChartTimeframe, val slot: Int) : PrintChartKey
    data class Grouped(
        val portfolio: Long?,
        val market: Market,
        val symbol: String,
        val date: LocalDate,
        val interval: PrintChartInterval,
        val sheet: List<PrintChartInterval>?,
        val occurrence: Int,
    ) : PrintChartKey
}

private fun PrintChart.interval() = PrintChartInterval(
    timeframe,
    bars.getOrNull(window.startIndex)?.timestamp,
    bars.getOrNull(window.startIndex + window.visibleBars - 1)?.timestamp,
)

internal fun TradePrintDocument.chartKeys(): List<List<PrintChartKey>> {
    val groupedCounts = groupedPages.entries
        .flatMap { (page, group) -> pages[page].map { group.positions.first().groupKey(it.interval()) } }
        .groupingBy { it }.eachCount()
    val repeatedCounts = mutableMapOf<PrintChartKey.Grouped, Int>()
    return pages.mapIndexed { page, charts ->
        val group = groupedPages[page]
        val sheet = if (group != null) charts.map { it.interval() } else emptyList()
        charts.mapIndexed { index, chart ->
            if (group == null) {
                PrintChartKey.Individual(chart.position, chart.timeframe, index % layout.timeframesPerTrade)
            } else {
                val key = group.positions.first().groupKey(chart.interval())
                if (groupedCounts.getValue(key) == 1) key
                else {
                    val repeat = key.copy(sheet = sheet)
                    val occurrence = repeatedCounts.getOrElse(repeat) { 0 }
                    repeatedCounts[repeat] = occurrence + 1
                    repeat.copy(occurrence = occurrence)
                }
            }
        }
    }
}

private fun ClosedPosition.groupKey(interval: PrintChartInterval) = PrintChartKey.Grouped(
    transactions.firstOrNull()?.portfolioId, market, symbol, entryDatetime.date, interval, null, 0,
)

internal data class PrintChartMatch(
    val key: PrintChartKey,
    val old: PrintChart,
    val new: PrintChart,
) {
    fun reframe(edit: PrintChartEdit): PrintChartEdit? {
        val oldWindow = edit.window ?: return edit
        val updated = new.windowFor(old.copy(window = oldWindow).interval()) ?: return null
        return edit.copy(window = updated.takeUnless { it == new.window })
    }
}

internal fun matchPrintCharts(
    oldDocument: TradePrintDocument, oldKeys: List<List<PrintChartKey>>,
    newDocument: TradePrintDocument, newKeys: List<List<PrintChartKey>>,
): Map<PrintChartKey, PrintChartMatch> {
    val old = oldKeys.flatten().zip(oldDocument.pages.flatten()).filter { it.second.unavailable == null }.toMap()
    val new = newKeys.flatten().zip(newDocument.pages.flatten()).filter { it.second.unavailable == null }.toMap()
    return buildMap {
        for ((key, chart) in old) {
            val same = new[key]
            if (same != null) put(key, PrintChartMatch(key, chart, same))
        }
        // A unique Position and timeframe can move into another slot when the layout changes.
        val unmatchedOld = old.keys.filterIsInstance<PrintChartKey.Individual>().groupBy { it.position to it.timeframe }
        val unmatchedNew = new.keys.filterIsInstance<PrintChartKey.Individual>().groupBy { it.position to it.timeframe }
        for ((identity, originals) in unmatchedOld) {
            val from = originals.singleOrNull() ?: continue
            val to = unmatchedNew[identity]?.singleOrNull() ?: continue
            if (from !in this) put(from, PrintChartMatch(to, old.getValue(from), new.getValue(to)))
        }
        val used = values.map { it.key }.toSet()
        val previous = groupedContexts(oldKeys, old.keys - keys)
        val next = groupedContexts(newKeys, new.keys - used)
        for ((from, context) in previous) {
            val to = bestGroupedMatch(from, context, next) ?: continue
            if (bestGroupedMatch(to, next.getValue(to), previous) == from) {
                put(from, PrintChartMatch(to, old.getValue(from), new.getValue(to)))
            }
        }
    }
}

private fun groupedContexts(keys: List<List<PrintChartKey>>, available: Set<PrintChartKey>) = buildMap {
    for (sheet in keys) {
        val group = sheet.filterIsInstance<PrintChartKey.Grouped>()
        for (key in group) {
            if (key in available) put(key, group.filter { it != key }.map { it.interval }.toSet())
        }
    }
}

private fun bestGroupedMatch(
    key: PrintChartKey.Grouped,
    context: Set<PrintChartInterval>,
    candidates: Map<PrintChartKey.Grouped, Set<PrintChartInterval>>,
): PrintChartKey.Grouped? {
    val identity = key.copy(sheet = null, occurrence = 0)
    val scores = candidates.mapNotNull { (candidate, details) ->
        if (candidate.copy(sheet = null, occurrence = 0) != identity) null
        else (context intersect details).size.takeIf { it > 0 }?.let { candidate to it }
    }
    val best = scores.maxOfOrNull { it.second } ?: return null
    return scores.singleOrNull { it.second == best }?.first
}

internal data class PrintPreviewChoices(
    val charts: Map<PrintChartKey, PrintChartEdit> = emptyMap(),
    val vwap: Boolean = false,
    val volume: PrintVolume? = null,
) {
    fun withChart(key: PrintChartKey, edit: PrintChartEdit) = copy(
        charts = if (edit == PrintChartEdit()) charts - key else charts + (key to edit),
    )
}

internal data class PrintPreviewEdits(
    val choices: PrintPreviewChoices = PrintPreviewChoices(),
    private val past: List<PrintPreviewChoices> = emptyList(),
    private val future: List<PrintPreviewChoices> = emptyList(),
) {
    val canUndo get() = past.isNotEmpty()
    val canRedo get() = future.isNotEmpty()

    fun withChart(key: PrintChartKey, edit: PrintChartEdit) = change(choices.withChart(key, edit))

    fun change(updated: PrintPreviewChoices) = if (updated == choices) this
        else PrintPreviewEdits(updated, (past + choices).takeLast(80))

    fun undo() = if (!canUndo) this else PrintPreviewEdits(past.last(), past.dropLast(1), future + choices)

    fun redo() = if (!canRedo) this else PrintPreviewEdits(future.last(), past + choices, future.dropLast(1))

    fun retain(matches: Map<PrintChartKey, PrintChartMatch>): PrintPreviewEdits {
        fun PrintPreviewChoices.retained() = copy(charts = buildMap {
            for ((key, edit) in charts) {
                val match = matches[key] ?: continue
                val updated = match.reframe(edit) ?: continue
                if (updated != PrintChartEdit()) put(match.key, updated)
            }
        })
        val retained = choices.retained()
        fun compact(choices: List<PrintPreviewChoices>) = buildList {
            for (item in choices) {
                if (lastOrNull() != item) add(item)
            }
        }
        return PrintPreviewEdits(
            retained,
            compact(past.map { it.retained() } + retained).dropLast(1),
            compact(future.map { it.retained() } + retained).dropLast(1),
        )
    }

    fun document(base: TradePrintDocument): TradePrintDocument = base.withChoices(choices)
}

internal fun TradePrintDocument.withChoices(
    choices: PrintPreviewChoices,
    keys: List<List<PrintChartKey>> = chartKeys(),
): TradePrintDocument {
    val editedPages = pages.mapIndexed { page, charts ->
        charts.mapIndexed { index, chart ->
            chart.withEdit(choices.charts[keys[page][index]], choices)
        }
    }
    return copy(pages = editedPages, groupedPages = groupedPages.mapValues { (page, group) ->
        var index = 0
        group.copy(rows = group.rows.map { row -> editedPages[page].subList(index, index + row.size).also { index += row.size } })
    })
}

internal fun TradePrintDocument.withFraming(page: Int, index: Int, frame: PrintChartFraming): TradePrintDocument {
    val charts = pages[page].toMutableList()
    charts[index] = charts[index].copy(window = frame.window, price = frame.price)
    val withDraft = pages.toMutableList().apply { this[page] = charts }
    val group = groupedPages[page] ?: return copy(pages = withDraft)
    var offset = 0
    val rows = group.rows.map { row ->
        charts.subList(offset, offset + row.size).also { offset += row.size }
    }
    return copy(pages = withDraft, groupedPages = groupedPages + (page to group.copy(rows = rows)))
}

private fun PrintChart.withEdit(edit: PrintChartEdit?, choices: PrintPreviewChoices) = copy(
    window = edit?.window ?: window,
    price = edit?.price,
    volume = edit?.volume ?: choices.volume,
    showVwap = intraday && (edit?.vwap ?: choices.vwap),
)

internal fun PrintChart.fillMarkers(): List<PriceMarker> =
    if (groupMarkers.isNotEmpty()) groupMarkers.map { it.marker } else markersFor(position, bars, timeframe)

internal fun PrintChart.croppedFills(original: PrintChart, style: PrintStyle): Int {
    if (!style.showMarkers) return 0
    val previous = original.window.startIndex until original.window.startIndex + original.window.visibleBars
    val current = window.startIndex until window.startIndex + window.visibleBars
    return fillMarkers().count { it.barIndex in previous && (it.barIndex !in current || price?.contains(it.price) == false) }
}

internal data class PrintPageFit(val translation: Offset = Offset.Zero, val scale: Float = 1f)

internal fun TradePrintDocument.pageFit(): PrintPageFit {
    val margins = printerMargins ?: return PrintPageFit()
    val area = printableArea
    val available = Rect(margins.left, margins.top, layout.width - margins.right, layout.height - margins.bottom)
    val scale = minOf(1f, available.width / area.width, available.height / area.height)
    return PrintPageFit(available.center - area.center * scale, scale)
}

internal fun BarWindow.zoomForPrint(factor: Double, anchor: Double, total: Int, wheelStep: Boolean = false): BarWindow {
    val scaled = (visibleBars * factor).roundToInt()
    val requested = if (wheelStep && scaled == visibleBars) {
        visibleBars + if (factor < 1.0) -1 else 1
    } else scaled
    val count = requested.coerceIn(1, total)
    val start = (startIndex + (visibleBars - count) * anchor).roundToInt().coerceIn(0, total - count)
    return BarWindow(start, count)
}
