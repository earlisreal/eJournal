package io.earlisreal.ejournal.ui.printing

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.toComposeImageBitmap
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
import io.earlisreal.ejournal.ui.chart.canvas.tradeBuyMarkerColor
import io.earlisreal.ejournal.ui.chart.canvas.tradeSellMarkerColor
import io.earlisreal.ejournal.ui.components.signedMoney
import io.github.earlisreal.wickplot.ChartAppearance
import io.github.earlisreal.wickplot.BackgroundBand
import io.github.earlisreal.wickplot.ChartColors
import io.github.earlisreal.wickplot.ChartViewport
import io.github.earlisreal.wickplot.drawCandlestickChart
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface
import kotlin.math.ceil

internal actual suspend fun renderPrintPreview(document: TradePrintDocument, page: Int): ImageBitmap =
    withContext(Dispatchers.Default) { renderTradePage(document, page, dpi = 110).toComposeImageBitmap() }

internal fun renderTradePage(document: TradePrintDocument, page: Int, dpi: Int): BufferedImage {
    val logicalSize = Size(document.layout.width, document.layout.height)
    val scale = dpi / 72f
    val layoutDirection = LayoutDirection.Ltr
    // Keep all chart geometry in points for both output resolutions.
    val density = Density(0.8f)
    val text = TextMeasurer(createFontFamilyResolver(), density, layoutDirection)
    return Surface.makeRasterN32Premul(ceil(logicalSize.width * scale).toInt(), ceil(logicalSize.height * scale).toInt()).use { surface ->
        surface.canvas.clear(org.jetbrains.skia.Color.WHITE)
        surface.canvas.scale(scale, scale)
        CanvasDrawScope().draw(density, layoutDirection, surface.canvas.asComposeCanvas(), logicalSize) {
            val charts = document.pages[page]
            val group = document.groupedPages[page]
            val headers = if (group == null) document.headerBounds() else emptyList()
            if (group != null) {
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
            } else if (headers.isNotEmpty()) {
                val chartsPerTrade = document.layout.timeframesPerTrade
                headers.zip(charts.chunked(chartsPerTrade)).forEach { (bounds, tradeCharts) ->
                    inset(bounds.left, bounds.top, size.width - bounds.right, size.height - bounds.bottom) {
                        clipRect { drawTradeHeader(tradeCharts.first().position, document.style, text) }
                    }
                }
            }
            val bounds = group?.chartBounds(document.printableArea) ?: document.chartBounds()
            val detailBands = group?.rows?.flatMapIndexed { index, row ->
                row.map { chart ->
                    if (group.highlightDetails) chart.detailBands(group.rows.getOrNull(index + 1).orEmpty(), document.style.grayscale)
                    else emptyList()
                }
            }.orEmpty()
            charts.zip(bounds).forEachIndexed { index, (chart, bounds) ->
                inset(bounds.left, bounds.top, size.width - bounds.right, size.height - bounds.bottom) {
                    clipRect {
                        drawPrintChart(
                            chart, document.style, text, group == null && headers.isEmpty(), document.overlapVolume,
                            grouped = group != null, detailBands = detailBands.getOrElse(index) { emptyList() },
                        )
                    }
                }
            }
        }
        surface.makeImageSnapshot().use { image ->
            checkNotNull(image.encodeToData(EncodedImageFormat.PNG)).use { encoded ->
                checkNotNull(ImageIO.read(encoded.bytes.inputStream()))
            }
        }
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
    inset(0f, chartTop, 0f, 0f) {
        val viewport = ChartViewport.fit(chart.bars, chart.window)
        val appearance = ChartAppearance(
            reservedVolumeFraction = 0.23f,
            overlapVolume = overlapVolume,
            compactCandles = true,
            adaptiveTimeAxis = true,
            timeAxisSeconds = chart.timeframe == ChartTimeframe.TEN_SEC,
            showMarkerOutline = false,
        )
        val bands = (if (style.grayscale) sessionBands.map { it.copy(color = Color.Black.copy(alpha = 0.045f)) } else sessionBands) + detailBands
        if (grouped && style.showMarkers) {
            drawGroupedCandlestickChart(chart, viewport, colors, text, appearance, bands, style.grayscale)
        } else {
            drawCandlestickChart(
                chart.bars, markers, viewport, colors, text, "", intraday = chart.intraday,
                backgroundBands = bands, appearance = appearance,
            )
        }
    }
}

private fun PrintChart.detailBands(children: List<PrintChart>, grayscale: Boolean): List<BackgroundBand> {
    if (bars.isEmpty()) return emptyList()
    val color = if (grayscale) Color(0xFF707070).copy(alpha = 0.12f) else Color(0xFF3D84BF).copy(alpha = 0.13f)
    return children.mapNotNull { child ->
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
