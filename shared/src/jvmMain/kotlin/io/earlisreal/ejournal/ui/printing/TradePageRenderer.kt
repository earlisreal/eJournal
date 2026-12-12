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
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import io.earlisreal.ejournal.domain.marketdata.ChartTimeframe
import io.earlisreal.ejournal.domain.model.ClosedPosition
import io.earlisreal.ejournal.domain.model.TradeDirection
import io.earlisreal.ejournal.ui.chart.canvas.markersFor
import io.earlisreal.ejournal.ui.chart.canvas.sessionBackgroundBands
import io.earlisreal.ejournal.ui.chart.canvas.tradeBuyMarkerColor
import io.earlisreal.ejournal.ui.chart.canvas.tradeSellMarkerColor
import io.earlisreal.ejournal.ui.components.signedMoney
import io.github.earlisreal.wickplot.ChartAppearance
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
    val density = printDensity
    val text = TextMeasurer(createFontFamilyResolver(), density, layoutDirection)
    return Surface.makeRasterN32Premul(ceil(logicalSize.width * scale).toInt(), ceil(logicalSize.height * scale).toInt()).use { surface ->
        surface.canvas.clear(org.jetbrains.skia.Color.WHITE)
        surface.canvas.scale(scale, scale)
        CanvasDrawScope().draw(density, layoutDirection, surface.canvas.asComposeCanvas(), logicalSize) {
            val grouped = document.groupedPages
            if (grouped != null) {
                for (block in grouped[page]) {
                    val bounds = block.bounds
                    inset(bounds.left, bounds.top, size.width - bounds.right, size.height - bounds.bottom) {
                        clipRect {
                            val individual = block.individual
                            if (individual != null) drawPrintChart(individual, document.style, text, true, document.overlapVolume)
                            else drawGroupedBlock(block, document.style, text, document.overlapVolume)
                        }
                    }
                }
                return@draw
            }
            val charts = document.pages[page]
            val headers = document.headerBounds()
            if (headers.isNotEmpty()) {
                val chartsPerTrade = document.layout.timeframesPerTrade
                headers.zip(charts.chunked(chartsPerTrade)).forEach { (bounds, tradeCharts) ->
                    inset(bounds.left, bounds.top, size.width - bounds.right, size.height - bounds.bottom) {
                        clipRect { drawTradeHeader(tradeCharts.first().position, document.style, text) }
                    }
                }
            }
            charts.zip(document.chartBounds()).forEach { (chart, bounds) ->
                inset(bounds.left, bounds.top, size.width - bounds.right, size.height - bounds.bottom) {
                    clipRect {
                        drawPrintChart(chart, document.style, text, headers.isEmpty(), document.overlapVolume)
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
) {
    val position = chart.position
    val title = if (showTradeDetails) {
        "${position.symbol} · ${chart.timeframe.label} · ${position.entryDatetime.date}"
    } else {
        chart.timeframe.label
    }
    val caption = if (showTradeDetails) printPnl(position, style) else null
    val titleHeight = printText(text, title, 0f, bold = true)
    val captionHeight = if (caption == null) 0f else printText(text, caption, titleHeight)
    val chartTop = titleHeight + captionHeight + 3f
    if (chart.unavailable != null) {
        printText(text, chart.unavailable, chartTop + 7f)
        return
    }
    val colors = printColors(style.grayscale, position.direction)
    val markers = if (style.showMarkers) markersFor(position, chart.bars, chart.timeframe) else emptyList()
    val sessionBands = sessionBackgroundBands(chart.bars, position.market, chart.intraday, Color.White)
    inset(0f, chartTop, 0f, 0f) {
        drawCandlestickChart(
            bars = chart.bars,
            markers = markers,
            viewport = ChartViewport.fit(chart.bars, chart.window),
            colors = colors,
            textMeasurer = text,
            title = "",
            intraday = chart.intraday,
            backgroundBands = if (style.grayscale) sessionBands.map { it.copy(color = Color.Black.copy(alpha = 0.045f)) } else sessionBands,
            appearance = ChartAppearance(
                reservedVolumeFraction = 0.23f,
                overlapVolume = overlapVolume,
                compactCandles = true,
                adaptiveTimeAxis = true,
                timeAxisSeconds = chart.timeframe == ChartTimeframe.TEN_SEC,
                showMarkerOutline = false,
            ),
        )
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

internal fun printColors(grayscale: Boolean, direction: TradeDirection) = ChartColors(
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
