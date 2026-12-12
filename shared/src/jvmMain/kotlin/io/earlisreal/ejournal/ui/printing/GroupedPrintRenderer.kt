@file:Suppress("INVISIBLE_REFERENCE", "INVISIBLE_MEMBER")

package io.earlisreal.ejournal.ui.printing

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import io.earlisreal.ejournal.domain.marketdata.ChartTimeframe
import io.earlisreal.ejournal.domain.marketdata.containingCandle
import io.earlisreal.ejournal.domain.model.TradeDirection
import io.earlisreal.ejournal.ui.chart.canvas.sessionBackgroundBands
import io.earlisreal.ejournal.ui.components.signedMoney
import io.github.earlisreal.wickplot.BarWindow
import io.github.earlisreal.wickplot.ChartAppearance
import io.github.earlisreal.wickplot.ChartViewport
import io.github.earlisreal.wickplot.PriceMarker
import io.github.earlisreal.wickplot.compactCandleWickWidth
import io.github.earlisreal.wickplot.drawCandlestickChart
import io.github.earlisreal.wickplot.layoutCandlestickChart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.math.floor
import kotlin.math.round

internal val printDensity = Density(0.8f)
private val ink = Color(0xFF202020)
private val keyStyle = TextStyle(color = ink, fontSize = 10.5.sp)
private val headingStyle = TextStyle(color = ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
private val candleSpacing = mmToPoints(1) * 1.5f

internal actual suspend fun layoutGroupedPrintDocument(
    items: List<GroupedPrintItem>,
    orientation: PrintOrientation,
    style: PrintStyle,
    margins: PrintMargins,
    overlapVolume: Boolean,
): TradePrintDocument = withContext(Dispatchers.Default) {
    val paper = PrintLayout(1, 1, orientation)
    val width = paper.width - margins.left - margins.right
    val height = paper.height - margins.top - margins.bottom
    val text = TextMeasurer(createFontFamilyResolver(), printDensity, LayoutDirection.Ltr)
    val blocks = buildList {
        for (item in items) {
            ensureActive()
            when (item) {
                is GroupedPrintItem.Individual -> {
                    val chart = Rect(0f, 0f, width, minOf(height, mmToPoints(77)))
                    add(GroupedPrintBlock(chart, chart, individual = item.chart))
                }
                is GroupedPrintItem.Day -> {
                    val maxCandles = (width / candleSpacing).toInt().coerceAtLeast(1)
                    val shownResults = mutableSetOf<Int>()
                    fun results(panel: GroupedChartPanel): List<Pair<Int, String>> {
                        if (!style.showPnl) return emptyList()
                        val numbers = panel.fills.flatMap { fill -> fill.roles.map { it.positionNumber } }.distinct()
                        return numbers.filterNot { it in shownResults }.map { number ->
                            val position = item.positions[number - 1]
                            number to "Position $number P&L ${signedMoney(position.profitLoss, position.market.symbol)}"
                        }
                    }
                    val panels = planGroupedPanels(item, maxCandles) { panel ->
                        ensureActive()
                        measureGroupedBlock(panel, width, height, style, text, overlapVolume, results(panel).map { it.second }) != null
                    }
                    for (panel in panels) {
                        val results = results(panel)
                        val block = measureGroupedBlock(panel, width, height, style, text, overlapVolume, results.map { it.second })
                        checkNotNull(block) { "The printable area is too small for the grouped chart." }
                        add(block)
                        shownResults += results.map { it.first }
                    }
                }
            }
        }
    }
    TradePrintDocument(paper, emptyList(), style, margins, overlapVolume, packGroupedPrintBlocks(blocks, paper, margins))
}

// Wickplot 0.1.6 resolves both axis width and the fill-aware price viewport during layout.
// Keep this bridge beside the grouped renderer until Wickplot publishes its projection API.
private class GroupedProjection(panel: GroupedChartPanel, size: Size, overlapVolume: Boolean, text: TextMeasurer) {
    val viewport = ChartViewport.fit(panel.bars, BarWindow(0, panel.bars.size))
    val appearance = ChartAppearance(
        reservedVolumeFraction = 0.23f,
        overlapVolume = overlapVolume,
        compactCandles = true,
        adaptiveTimeAxis = true,
        timeAxisSeconds = panel.timeframe == ChartTimeframe.TEN_SEC,
    )
    val anchored = panel.fills.mapNotNull { fill ->
        val index = fill.time?.let { containingCandle(panel.bars, it, panel.timeframe) }
        if (index == null || !fill.price.isFinite()) null else (index to fill.price) to fill
    }.groupBy({ it.first }, { it.second })
    val layout = with(printDensity) {
        layoutCandlestickChart(
            size, viewport, anchored.keys.map { (index, price) -> PriceMarker(index, price, true) },
            panel.bars, appearance, text, false,
        )
    }

    fun center(index: Int): Float {
        val x = viewport.xCenter(index, 0f, layout.plotWidth)
        if (viewport.slotWidth(layout.plotWidth) < 1f) return x
        return if (compactCandleWickWidth(printDensity.density) % 2 == 0) round(x) else floor(x) + 0.5f
    }

    fun anchor(index: Int, price: Double): Offset =
        Offset(center(index), layout.priceViewport.priceToY(price, layout.top, layout.priceHeight))
}

private fun measureGroupedBlock(
    panel: GroupedChartPanel,
    width: Float,
    height: Float,
    style: PrintStyle,
    text: TextMeasurer,
    overlapVolume: Boolean,
    results: List<String>,
): GroupedPrintBlock? {
    val textItems = mutableListOf<GroupedPrintText>()
    var top = 0f
    fun line(value: String, heading: Boolean = false) {
        val measured = text.measure(value, if (heading) headingStyle else keyStyle, constraints = Constraints(maxWidth = width.toInt()))
        textItems += GroupedPrintText(value, Offset(0f, top), heading)
        top += measured.size.height + 2f
    }
    line(panel.title, heading = true)
    panel.message?.let { line(it) }
    val chartHeight = if (panel.bars.isEmpty()) 0f else mmToPoints(if (panel.overview) 37 else 67)
    val chart = Rect(0f, top, width, top + chartHeight)
    val shown = if (style.showMarkers) panel else panel.copy(fills = emptyList())
    val marks: List<GroupedPrintMark>
    val sharedReferences = mutableMapOf<String, String>()
    if (chartHeight > 0f) {
        val projection = GroupedProjection(shown, chart.size, overlapVolume, text)
        if (projection.viewport.slotWidth(projection.layout.plotWidth) < candleSpacing) return null
        if (!panel.overview && projection.layout.priceHeight < mmToPoints(45)) return null
        marks = placeMarks(projection, text) ?: return null
        for (fills in projection.anchored.values) {
            for (fill in fills) sharedReferences[fill.reference] = fills.first().reference
        }
    } else {
        marks = emptyList()
    }
    top = chart.bottom
    val rows = shown.fills.map { fill ->
        val reference = sharedReferences[fill.reference]
        val status = if (reference == null && fill.time != null) " · No candle" else ""
        val roles = fill.roles.joinToString(" / ") { "${it.positionNumber} ${it.label}" }
        "${reference ?: fill.reference}  $roles  ${fill.timeLabel}  ${fill.price}$status"
    } + results
    if (rows.isNotEmpty()) {
        top += 3f
        val gap = 9f
        val halfWidth = (width - gap) / 2
        val twoColumns = rows.size > 1 && rows.all { text.measure(it, keyStyle).size.width <= halfWidth }
        val columns = if (twoColumns) 2 else 1
        val columnWidth = if (twoColumns) halfWidth else width
        for (row in rows.chunked(columns)) {
            var rowHeight = 0f
            row.forEachIndexed { index, value ->
                val x = index * (columnWidth + gap)
                val size = text.measure(value, keyStyle, constraints = Constraints(maxWidth = columnWidth.toInt())).size
                textItems += GroupedPrintText(value, Offset(x, top))
                rowHeight = maxOf(rowHeight, size.height.toFloat())
            }
            top += rowHeight + 0.5f
        }
    }
    if (top > height) return null
    return GroupedPrintBlock(Rect(0f, 0f, width, top), chart, panel, text = textItems, marks = marks)
}

private fun placeMarks(projection: GroupedProjection, text: TextMeasurer): List<GroupedPrintMark>? {
    val area = Rect(0f, projection.layout.top, projection.layout.plotWidth, projection.layout.priceBottom)
    val anchors = projection.anchored.map { (point, fills) ->
        projection.anchor(point.first, point.second) to fills.first().reference
    }
    for (index in 1 until anchors.size) {
        val point = anchors[index].first
        if ((0 until index).any { other -> (anchors[other].first - point).getDistanceSquared() < 16f }) return null
    }
    val occupied = mutableListOf<Rect>()
    return buildList {
        for ((anchor, reference) in anchors) {
            val size = text.measure(reference, headingStyle).size
            val width = size.width + 4f
            val height = size.height + 2f
            if (width >= area.width || height >= area.height) return null
            val candidates = sequence {
                for (distance in listOf(5f, 10f, 17f, 26f, 39f, 58f, 81f, 110f)) {
                    for (x in listOf(anchor.x + distance, anchor.x - distance - width)) {
                        yield(Offset(x, anchor.y - height / 2))
                        yield(Offset(x, anchor.y - distance - height))
                        yield(Offset(x, anchor.y + distance))
                    }
                    yield(Offset(anchor.x - width / 2, anchor.y - distance - height))
                    yield(Offset(anchor.x - width / 2, anchor.y + distance))
                }
            }
            val bounds = candidates.map { point ->
                val left = point.x.coerceIn(area.left, area.right - width)
                val top = point.y.coerceIn(area.top, area.bottom - height)
                Rect(left, top, left + width, top + height)
            }.firstOrNull { candidate ->
                occupied.none { it.overlaps(candidate.inflate(2f)) } &&
                    anchors.none { (point, _) -> candidate.inflate(2.5f).contains(point) }
            } ?: return null
            occupied += bounds
            add(GroupedPrintMark(anchor, GroupedPrintText(reference, bounds.topLeft + Offset(2f, 1f), heading = true)))
        }
    }
}

internal fun DrawScope.drawGroupedBlock(
    block: GroupedPrintBlock,
    style: PrintStyle,
    text: TextMeasurer,
    overlapVolume: Boolean,
) {
    val panel = block.panel ?: return
    val chart = block.chartBounds
    val shown = if (style.showMarkers) panel else panel.copy(fills = emptyList())
    if (panel.bars.isNotEmpty()) {
        inset(chart.left, chart.top, size.width - chart.right, size.height - chart.bottom) {
            val projection = GroupedProjection(shown, size, overlapVolume, text)
            val intraday = panel.timeframe in groupedTimeframes
            val bands = sessionBackgroundBands(panel.bars, panel.day.market, intraday, Color.White)
            drawCandlestickChart(
                panel.bars, emptyList(), projection.viewport, printColors(style.grayscale, TradeDirection.LONG),
                text, "", null, emptyList(), intraday,
                if (style.grayscale) bands.map { it.copy(color = Color.Black.copy(alpha = 0.045f)) } else bands,
                null, projection.appearance, projection.layout,
            )
            val interval = panel.timeframe.barDuration
            for (index in 1 until panel.bars.size) {
                val before = panel.bars[index - 1].timestamp.toInstant(TimeZone.UTC)
                val after = panel.bars[index].timestamp.toInstant(TimeZone.UTC)
                if (after - before > interval * 2) {
                    val x = (projection.center(index - 1) + projection.center(index)) / 2
                    drawLine(Color(0xFF888888), Offset(x, projection.layout.top), Offset(x, projection.layout.priceBottom),
                        strokeWidth = 0.6f, pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(2f, 2f)))
                }
            }
            for (mark in block.marks) {
                drawLine(ink, mark.anchor, mark.label.at + Offset(4f, 5f), strokeWidth = 0.7f)
                drawCircle(Color.White, 2.2f, mark.anchor)
                drawCircle(ink, 1.25f, mark.anchor)
            }
            for (mark in block.marks) {
                val label = text.measure(mark.label.value, headingStyle)
                drawRect(Color.White, mark.label.at - Offset(1f, 0f), Size(label.size.width + 2f, label.size.height.toFloat()))
                drawText(label, topLeft = mark.label.at)
            }
        }
    }
    for (item in block.text) {
        val available = (size.width - item.at.x).toInt().coerceAtLeast(1)
        drawText(text.measure(item.value, if (item.heading) headingStyle else keyStyle, constraints = Constraints(maxWidth = available)),
            topLeft = item.at)
    }
}
