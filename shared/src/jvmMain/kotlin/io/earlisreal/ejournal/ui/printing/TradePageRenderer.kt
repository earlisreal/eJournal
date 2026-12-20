@file:Suppress("INVISIBLE_REFERENCE", "INVISIBLE_MEMBER")

package io.earlisreal.ejournal.ui.printing

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.graphics.skiaCanvas
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import io.earlisreal.ejournal.domain.marketdata.ChartTimeframe
import io.earlisreal.ejournal.domain.marketdata.containingBar
import io.earlisreal.ejournal.domain.model.ClosedPosition
import io.earlisreal.ejournal.domain.model.TradeDirection
import io.earlisreal.ejournal.ui.chart.canvas.markersFor
import io.earlisreal.ejournal.ui.chart.canvas.sessionBackgroundBands
import io.earlisreal.ejournal.ui.chart.canvas.vwapFor
import io.earlisreal.ejournal.ui.chart.canvas.tradeBuyMarkerColor
import io.earlisreal.ejournal.ui.chart.canvas.tradeSellMarkerColor
import io.earlisreal.ejournal.ui.components.signedMoney
import io.earlisreal.ejournal.ui.theme.lightAppColors
import io.github.earlisreal.wickplot.ChartAppearance
import io.github.earlisreal.wickplot.BackgroundBand
import io.github.earlisreal.wickplot.ChartColors
import io.github.earlisreal.wickplot.ChartViewport
import io.github.earlisreal.wickplot.CandlestickChartLayout
import io.github.earlisreal.wickplot.LineOverlay
import io.github.earlisreal.wickplot.drawCandlestickChart
import io.github.earlisreal.wickplot.layoutCandlestickChart
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Picture
import org.jetbrains.skia.PictureRecorder
import org.jetbrains.skia.Surface
import kotlin.math.ceil
import kotlin.math.floor

internal val printDensity = Density(0.8f)

internal fun renderTradePage(document: TradePrintDocument, page: Int, dpi: Int): BufferedImage {
    val logicalSize = Size(document.layout.width, document.layout.height)
    val scale = dpi / 72f
    val layoutDirection = LayoutDirection.Ltr
    // Keep all chart geometry in points for both output resolutions.
    val density = printDensity
    val text = TextMeasurer(createFontFamilyResolver(), density, layoutDirection)
    return Surface.makeRasterN32Premul(ceil(logicalSize.width * scale).toInt(), ceil(logicalSize.height * scale).toInt()).use { surface ->
        surface.canvas.clear(org.jetbrains.skia.Color.WHITE)
        surface.canvas.scale(scale, scale)
        CanvasDrawScope().draw(density, layoutDirection, surface.canvas.asComposeCanvas(), logicalSize) {
            val fit = document.pageFit()
            withTransform({
                translate(fit.translation.x, fit.translation.y)
                scale(fit.scale, fit.scale, Offset.Zero)
            }) { drawPrintSheet(document, page, text) }
        }
        surface.makeImageSnapshot().use { image ->
            checkNotNull(image.encodeToData(EncodedImageFormat.PNG)).use { encoded ->
                checkNotNull(ImageIO.read(encoded.bytes.inputStream()))
            }
        }
    }
}

internal data class PrintChartGeometry(
    val panel: Rect,
    val plot: Rect,
    val timeAxis: Rect,
    val priceAxis: Rect,
    val price: PrintPriceRange,
)

internal fun TradePrintDocument.pageChartBounds(page: Int): List<Rect> =
    groupedPages[page]?.chartBounds(printableArea) ?: chartBounds()

internal fun DrawScope.drawPrintSheet(
    document: TradePrintDocument,
    page: Int,
    text: TextMeasurer,
    onlyChart: Int? = null,
    cache: PrintChartPictureCache? = null,
    onChart: (Int, PrintChartGeometry) -> Unit = { _, _ -> },
) {
    val charts = document.pages[page]
    val group = document.groupedPages[page]
    val headers = if (group == null) document.headerBounds() else emptyList()
    if (onlyChart == null && group != null) {
        val bounds = group.headerBounds(document.printableArea)
        val first = group.positions.first()
        inset(bounds.left, bounds.top, size.width - bounds.right, size.height - bounds.bottom) {
            val pnl = if (document.style.showPnl) {
                " · P&L ${signedMoney(group.positions.sumOf { it.profitLoss }, first.market.symbol)}"
            } else ""
            val count = group.positions.size
            printText(
                text, "${first.symbol} · ${first.entryDatetime.date} · $count " +
                    (if (count == 1) "position" else "positions") + " · Sheet ${group.number} of ${group.total}$pnl",
                0f, bold = true,
            )
        }
    } else if (onlyChart == null && headers.isNotEmpty()) {
        val chartsPerTrade = document.layout.timeframesPerTrade
        headers.zip(charts.chunked(chartsPerTrade)).forEach { (bounds, tradeCharts) ->
            inset(bounds.left, bounds.top, size.width - bounds.right, size.height - bounds.bottom) {
                clipRect { drawTradeHeader(tradeCharts.first().position, document.style, text) }
            }
        }
    }
    val bounds = document.pageChartBounds(page)
    val detailBands = group?.rows?.flatMapIndexed { index, row ->
        row.map { chart ->
            if (group.highlightDetails) chart.detailBands(group.rows.getOrNull(index + 1).orEmpty(), document.style.grayscale)
            else emptyList()
        }
    }.orEmpty()
    charts.zip(bounds).forEachIndexed { index, (chart, panel) ->
        if (onlyChart != null && index != onlyChart) return@forEachIndexed
        val drawing = PrintChartDrawing(
            chart, panel, document.style, group == null && headers.isEmpty(), document.overlapVolume,
            group != null, detailBands.getOrElse(index) { emptyList() },
        )
        val geometry = if (cache == null) drawPrintPanel(drawing, text) else cache.draw(this, index, drawing, text)
        geometry?.let { onChart(index, it) }
    }
}

internal data class PrintChartDrawing(
    val chart: PrintChart,
    val bounds: Rect,
    val style: PrintStyle,
    val showTradeDetails: Boolean,
    val overlapVolume: Boolean,
    val grouped: Boolean,
    val bands: List<BackgroundBand>,
)

private fun DrawScope.drawPrintPanel(drawing: PrintChartDrawing, text: TextMeasurer): PrintChartGeometry? {
    val panel = drawing.bounds
    val origin = panel.topLeft
    var geometry: PrintChartGeometry? = null
    inset(panel.left, panel.top, size.width - panel.right, size.height - panel.bottom) {
        clipRect {
            drawPrintChart(
                drawing.chart, drawing.style, text, drawing.showTradeDetails, drawing.overlapVolume,
                drawing.grouped, drawing.bands,
            ) { plot ->
                geometry = plot.copy(
                    panel = panel,
                    plot = plot.plot.translate(origin),
                    timeAxis = plot.timeAxis.translate(origin),
                    priceAxis = plot.priceAxis.translate(origin),
                )
            }
        }
    }
    return geometry
}

// Store vector drawing commands for unchanged panels, including their precise pointer bounds.
internal class PrintChartPictureCache : AutoCloseable {
    private data class Cached(
        val drawing: PrintChartDrawing,
        val picture: Picture,
        val geometry: PrintChartGeometry?,
    )

    private val panels = mutableMapOf<Int, Cached>()

    fun draw(scope: DrawScope, index: Int, drawing: PrintChartDrawing, text: TextMeasurer): PrintChartGeometry? {
        val cached = panels[index]?.takeIf { it.drawing == drawing } ?: record(scope.size, drawing, text).also {
            panels.put(index, it)?.picture?.close()
        }
        scope.drawContext.canvas.skiaCanvas.drawPicture(cached.picture)
        return cached.geometry
    }

    private fun record(size: Size, drawing: PrintChartDrawing, text: TextMeasurer): Cached = PictureRecorder().use { recorder ->
        val canvas = recorder.beginRecording(0f, 0f, size.width, size.height)
        var geometry: PrintChartGeometry? = null
        CanvasDrawScope().draw(printDensity, LayoutDirection.Ltr, canvas.asComposeCanvas(), size) {
            geometry = drawPrintPanel(drawing, text)
        }
        Cached(drawing, recorder.finishRecordingAsPicture(), geometry)
    }

    override fun close() {
        panels.values.forEach { it.picture.close() }
        panels.clear()
    }
}

private fun DrawScope.drawTradeHeader(position: ClosedPosition, style: PrintStyle, text: TextMeasurer) {
    val titleHeight = printText(text, position.symbol, 0f, bold = true)
    val details = listOfNotNull(position.entryDatetime.date.toString(), printPnl(position, style)).joinToString(" · ")
    printText(text, details, titleHeight)
}

private fun printPnl(position: ClosedPosition, style: PrintStyle): String? =
    if (style.showPnl) "P&L ${signedMoney(position.profitLoss, position.market.symbol)}" else null

private fun DrawScope.drawPrintChart(
    chart: PrintChart,
    style: PrintStyle,
    text: TextMeasurer,
    showTradeDetails: Boolean,
    overlapVolume: Boolean,
    grouped: Boolean,
    detailBands: List<BackgroundBand>,
    onGeometry: (PrintChartGeometry) -> Unit,
) {
    val position = chart.position
    val title = if (showTradeDetails) {
        "${position.symbol} · ${chart.timeframe.label} · ${position.entryDatetime.date}"
    } else if (grouped && chart.unavailable == null) {
        val start = chart.startTime
        val end = chart.endTime
        val sameDay = start.date == end.date
        val length = if (chart.timeframe == ChartTimeframe.TEN_SEC) 8 else 5
        val range = if (sameDay && chart.intraday) "${start.time.toString().take(length)}–${end.time.toString().take(length)}"
        else "${start.date}–${end.date}"
        "${chart.timeframe.label} · $range"
    } else chart.timeframe.label
    val caption = if (showTradeDetails) printPnl(position, style) else null
    val titleHeight = printText(text, title, 0f, bold = true)
    val captionHeight = if (caption == null) 0f else printText(text, caption, titleHeight)
    val chartTop = titleHeight + captionHeight + 3f
    if (chart.unavailable != null) {
        printText(text, chart.unavailable, chartTop + 7f)
        return
    }
    val colors = printColors(style.grayscale, position.direction)
    val markers = if (style.showMarkers && !grouped) markersFor(position, chart.bars, chart.timeframe) else emptyList()
    val sessionBands = if (style.highlightExtendedHours) {
        sessionBackgroundBands(chart.bars, position.market, chart.intraday, Color.White)
    } else emptyList()
    if (size.height <= chartTop + 1f) return
    inset(0f, chartTop, 0f, 0f) {
        val volume = chart.volume ?: if (overlapVolume) PrintVolume.OVERLAP else PrintVolume.SEPARATE
        val appearance = ChartAppearance(
            reservedVolumeFraction = if (volume == PrintVolume.HIDDEN) 0f else 0.23f,
            overlapVolume = volume == PrintVolume.OVERLAP,
            compactCandles = true,
            adaptiveTimeAxis = true,
            timeAxisSeconds = chart.timeframe == ChartTimeframe.TEN_SEC,
            showMarkerOutline = false,
        )
        val groupMarkers = if (grouped && style.showMarkers) chart.groupMarkers else emptyList()
        val allMarkers = if (grouped) groupMarkers.map { it.marker } else markers
        val fitted = ChartViewport.fit(chart.bars, chart.window)
        val viewport = if (volume == PrintVolume.HIDDEN) fitted.copy(maxVolume = 0.0) else fitted
        val manual = chart.price
        val explicitPrice = manual?.let { viewport.copy(priceLow = it.low, priceHigh = it.high) }
            ?: if (volume == PrintVolume.HIDDEN) {
                val visible = chart.window.startIndex until chart.window.startIndex + chart.window.visibleBars
                val shown = allMarkers.filter { it.barIndex in visible && it.price.isFinite() }
                viewport.copy(
                    priceLow = minOf(viewport.priceLow, shown.minOfOrNull { it.price } ?: viewport.priceLow),
                    priceHigh = maxOf(viewport.priceHigh, shown.maxOfOrNull { it.price } ?: viewport.priceHigh),
                )
            } else null
        val layout = explicitPrice?.let {
            CandlestickChartLayout(size, this, appearance, it, text, reserveCrosshairPrice = false)
        } ?: layoutCandlestickChart(size, viewport, allMarkers, chart.bars, appearance, text, false)
        if (layout.plotWidth <= 1f) return@inset

        val ranges = layout.priceViewport
        onGeometry(PrintChartGeometry(
            panel = Rect.Zero,
            plot = Rect(0f, chartTop + layout.top, layout.plotWidth, chartTop + layout.priceBottom),
            timeAxis = Rect(0f, chartTop + layout.bottom, layout.plotWidth, chartTop + size.height),
            priceAxis = Rect(layout.plotWidth, chartTop, size.width, chartTop + layout.bottom),
            price = PrintPriceRange(ranges.priceLow, ranges.priceHigh),
        ))
        val bands = (if (style.grayscale) sessionBands.map { it.copy(color = Color.Black.copy(alpha = 0.045f)) } else sessionBands) + detailBands
        val overlays = if (chart.showVwap) {
            val from = (chart.window.startIndex - 1).coerceAtLeast(0)
            val to = (chart.window.startIndex + chart.window.visibleBars + 1).coerceAtMost(chart.bars.size)
            val points = vwapFor(chart.bars, chart.vwap, from, to)
            if (points.isEmpty()) emptyList() else listOf(LineOverlay(
                points, "VWAP", if (style.grayscale) Color(0xFF555555) else lightAppColors.profit, 1.4f,
            ))
        } else emptyList()

        fun DrawScope.drawSeries(palette: ChartColors, axesOnly: Boolean) {
            drawCandlestickChart(
                chart.bars, if (axesOnly) emptyList() else markers,
                if (axesOnly) viewport.copy(maxVolume = 0.0) else viewport, palette, text, "",
                null, if (axesOnly) emptyList() else overlays, chart.intraday, bands, null, appearance, layout,
            )
        }
        if (manual == null) {
            drawSeries(colors, axesOnly = false)
        } else {
            // Wickplot 0.1.6 clips overlays, but raw candle strokes can extend beyond a manual price range.
            clipRect(0f, layout.top, layout.plotWidth, layout.priceBottom, ClipOp.Difference) {
                drawSeries(colors.copy(up = Color.Transparent, down = Color.Transparent), axesOnly = true)
                if (volume == PrintVolume.SEPARATE) drawSeparateVolume(chart, viewport, layout, colors)
            }
            clipRect(0f, layout.top, layout.plotWidth, layout.priceBottom) {
                drawSeries(colors, axesOnly = false)
            }
        }
        if (groupMarkers.isNotEmpty()) {
            clipRect(0f, layout.top, layout.plotWidth, layout.priceBottom) {
                drawGroupedMarkers(groupMarkers, viewport, colors, layout, style.grayscale)
            }
        }
    }
}

private fun DrawScope.drawSeparateVolume(
    chart: PrintChart, viewport: ChartViewport, layout: CandlestickChartLayout, colors: ChartColors,
) {
    val slot = viewport.slotWidth(layout.plotWidth)
    val width = floor(slot * 0.72f).coerceAtLeast(1f)
    for (index in chart.window.startIndex until chart.window.startIndex + chart.window.visibleBars) {
        val candle = chart.bars[index]
        val center = viewport.xCenter(index, 0f, layout.plotWidth)
        val x = if (slot < 1f) center else floor(center) + 0.5f
        val left = (x - width / 2).coerceAtLeast(0f)
        val right = (x + width / 2).coerceAtMost(layout.plotWidth)
        val height = viewport.volumeToHeight(candle.volume, layout.volumeHeight)
        val color = if (candle.close >= candle.open) colors.up else colors.down
        drawRect(color.copy(alpha = 0.5f), Offset(left, layout.bottom - height), Size(right - left, height))
    }
}

private fun PrintChart.detailBands(children: List<PrintChart>, grayscale: Boolean): List<BackgroundBand> {
    if (bars.isEmpty()) return emptyList()
    val color = if (grayscale) Color(0xFF707070).copy(alpha = 0.12f) else Color(0xFF3D84BF).copy(alpha = 0.13f)
    return children.filter { it.unavailable == null && it.bars.isNotEmpty() }.mapNotNull { child ->
        val first = bars.indexOfFirst { it.timestamp >= child.startTime }
        val containing = bars.containingBar(child.startTime, timeframe.barDuration)
        val last = bars.indexOfLast { it.timestamp < child.endTime }
        val start = containing ?: first
        if (start >= 0 && last >= start) BackgroundBand(start, last + 1, color) else null
    }
}

private fun DrawScope.printText(text: TextMeasurer, value: String, y: Float, bold: Boolean = false): Float {
    val result = text.measure(
        value, TextStyle(
            color = Color(0xFF202020),
            fontSize = if (bold) 13.sp else 11.sp,
            fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
        ),
        overflow = TextOverflow.Ellipsis,
        maxLines = 1,
        constraints = Constraints(maxWidth = size.width.toInt()),
    )
    drawText(result, topLeft = Offset(0f, y))
    return result.size.height.toFloat()
}

private fun printColors(grayscale: Boolean, direction: TradeDirection) = ChartColors(
    background = Color.White,
    grid = Color(0xFFECECEC),
    up = if (grayscale) Color(0xFF999999) else Color(0xFF089981),
    down = if (grayscale) Color(0xFF222222) else Color(0xFFE12D3D),
    axisText = Color(0xFF252525),
    axisLine = Color(0xFFC7C7C7),
    crosshair = Color.Transparent,
    legendBg = Color.Transparent,
    legendText = Color.Transparent,
    overlay = Color.Transparent,
    buyMarker = if (grayscale) Color(0xFFAAAAAA) else tradeBuyMarkerColor,
    sellMarker = if (grayscale) Color(0xFF171717) else tradeSellMarkerColor(direction),
)
