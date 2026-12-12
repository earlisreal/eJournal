package io.earlisreal.ejournal.ui.printing

import androidx.compose.ui.geometry.Rect
import io.earlisreal.ejournal.domain.analytics.TradeType
import io.earlisreal.ejournal.domain.analytics.classifyTradeType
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
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.coroutines.coroutineContext
import kotlin.time.Duration

internal val analysisDualTimeframes = listOf(ChartTimeframe.ONE_MIN, ChartTimeframe.TEN_SEC)
internal val batchDualTimeframes = listOf(ChartTimeframe.FIVE_MIN, ChartTimeframe.ONE_MIN)
internal const val DEFAULT_BATCH_TRADES_PER_PAGE = 4
internal val tradesPerPageOptions = listOf(1, 2, 3, 4, 6, 8)

internal fun timeframeCountOptions(tradesPerPage: Int) =
    if (tradesPerPage <= 2) listOf(1, 2, 4) else listOf(1, 2)

@Serializable
internal enum class PrintOrientation(val label: String) {
    PORTRAIT("Portrait"),
    LANDSCAPE("Landscape"),
}

internal data class PrintLayout(
    val perPage: Int,
    val timeframesPerTrade: Int,
    val orientation: PrintOrientation = defaultPrintOrientation(perPage, timeframesPerTrade),
) {
    init {
        require(perPage in tradesPerPageOptions && timeframesPerTrade in timeframeCountOptions(perPage))
    }

    val landscape get() = orientation == PrintOrientation.LANDSCAPE
    val width get() = mmToPoints(if (landscape) 297 else 210)
    val height get() = mmToPoints(if (landscape) 210 else 297)

    val tradeColumns get() = when {
        perPage == 1 -> 1
        perPage == 2 -> if (landscape && timeframesPerTrade == 1) 2 else 1
        perPage == 3 -> if (landscape) 3 else 1
        landscape -> perPage / 2
        else -> 2
    }

    val dualSideBySide get() = timeframesPerTrade == 2 && when (perPage) {
        1, 2 -> landscape
        3 -> !landscape
        else -> false
    }
}

internal fun defaultPrintOrientation(tradesPerPage: Int, timeframesPerTrade: Int) =
    if (tradesPerPage == 1 && timeframesPerTrade == 2) PrintOrientation.PORTRAIT else PrintOrientation.LANDSCAPE

internal enum class PrintTimeframePreset(val label: String, val timeframes: List<ChartTimeframe>) {
    EXECUTION(
        "Execution", listOf(ChartTimeframe.FIFTEEN_MIN, ChartTimeframe.FIVE_MIN, ChartTimeframe.ONE_MIN, ChartTimeframe.TEN_SEC),
    ),
    DAILY_CONTEXT(
        "Daily context", listOf(ChartTimeframe.DAILY, ChartTimeframe.FIFTEEN_MIN, ChartTimeframe.FIVE_MIN, ChartTimeframe.ONE_MIN),
    ),
    SWING(
        "Swing", listOf(ChartTimeframe.WEEKLY, ChartTimeframe.DAILY, ChartTimeframe.FIFTEEN_MIN, ChartTimeframe.FIVE_MIN),
    ),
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
    @SerialName("widerExecution")
    val widerRightChart: Boolean = false,
)

internal data class PrintChart(
    val position: ClosedPosition,
    val timeframe: ChartTimeframe,
    val bars: List<Bar> = emptyList(),
    val window: BarWindow = BarWindow(0, 0),
    val unavailable: String? = null,
) {
    val intraday get() = timeframe != ChartTimeframe.DAILY && timeframe != ChartTimeframe.WEEKLY
}

internal data class TradePrintDocument(
    val layout: PrintLayout,
    val pages: List<List<PrintChart>>,
    val style: PrintStyle,
    val margins: PrintMargins = PrintMargins(mmToPoints(style.marginMm)),
    val overlapVolume: Boolean = false,
    val groupedPages: List<List<GroupedPrintBlock>>? = null,
) {
    val pageCount get() = groupedPages?.size ?: pages.size
    val printable get() = groupedPages?.any { page -> page.any { it.hasBars } }
        ?: pages.any { page -> page.any { it.bars.isNotEmpty() } }

    private val printableArea get() = Rect(margins.left, margins.top, layout.width - margins.right, layout.height - margins.bottom)

    private val gap = mmToPoints(3)
    private val headerHeight = 32f

    private fun tradeSlots() = grid(printableArea, layout.tradeColumns, layout.perPage / layout.tradeColumns, gap)

    private val hasSharedHeaders get() = layout.timeframesPerTrade == 4 ||
        (layout.perPage > 1 && layout.timeframesPerTrade == 2)

    fun headerBounds(): List<Rect> = if (hasSharedHeaders) {
        tradeSlots().map { it.copy(bottom = it.top + headerHeight) }
    } else emptyList()

    fun chartBounds(): List<Rect> = tradeSlots().flatMap { slot ->
        val area = if (hasSharedHeaders) slot.copy(top = slot.top + headerHeight) else slot
        when {
            layout.timeframesPerTrade == 1 -> listOf(area)
            layout.timeframesPerTrade == 4 -> grid(area, 2, 2, gap)
            layout.perPage == 1 && layout.dualSideBySide -> {
                val x = area.left + (area.width - gap) * if (style.widerRightChart) 0.35f else 0.5f
                listOf(area.copy(right = x), area.copy(left = x + gap))
            }
            layout.perPage == 1 -> {
                val y = area.top + (area.height - gap) * 0.4f
                listOf(area.copy(bottom = y), area.copy(top = y + gap))
            }
            layout.dualSideBySide -> grid(area, 2, 1, gap)
            else -> grid(area, 1, 2, gap)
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

internal suspend fun defaultAnalysisPrintLayout(
    position: ClosedPosition,
    source: PositionChartData,
    dualTimeframes: List<ChartTimeframe>?,
): PrintLayout {
    val dual = PrintLayout(1, 2)
    val canUseDual = usualPrintTimeframe(position) == ChartTimeframe.ONE_MIN &&
        loadPrintPages(listOf(position), dual, null, source, dualTimeframes ?: analysisDualTimeframes).single().all { it.bars.isNotEmpty() }
    return if (canUseDual) dual else PrintLayout(1, 1)
}

internal suspend fun loadPrintPages(
    positions: List<ClosedPosition>,
    layout: PrintLayout,
    timeframe: ChartTimeframe?,
    source: PositionChartData,
    panelTimeframes: List<ChartTimeframe>? = null,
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

    require((panelTimeframes?.size ?: 1) == layout.timeframesPerTrade)
    return positions.chunked(layout.perPage).map { page ->
        page.flatMap { position ->
            val selected = panelTimeframes ?: listOf(timeframe ?: usualPrintTimeframe(position))
            selected.map { chart(position, it) }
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
