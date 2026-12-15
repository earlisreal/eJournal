@file:Suppress("INVISIBLE_REFERENCE", "INVISIBLE_MEMBER")

package io.earlisreal.ejournal.ui.printing

import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import io.earlisreal.ejournal.ui.chart.canvas.tradeSellMarkerColor
import io.github.earlisreal.wickplot.CandlestickChartLayout
import io.github.earlisreal.wickplot.ChartColors
import io.github.earlisreal.wickplot.ChartViewport
import kotlin.math.floor

// Wickplot 0.1.6 takes one sell color per chart. Reuse its layout so the per-fill
// color overlay uses the same axes, fill-inclusive prices, and candle centers.
internal fun DrawScope.drawGroupedMarkers(
    markers: List<GroupedFillMarker>,
    viewport: ChartViewport,
    colors: ChartColors,
    layout: CandlestickChartLayout,
    grayscale: Boolean,
) {
    val radius = 6.dp.toPx()
    val visible = viewport.startIndex until viewport.startIndex + viewport.visibleBars
    val slotWidth = viewport.slotWidth(layout.plotWidth)
    for ((marker, direction) in markers) {
        if (marker.barIndex !in visible || !marker.price.isFinite()) continue
        val center = viewport.xCenter(marker.barIndex, 0f, layout.plotWidth)
        val x = if (slotWidth < 1f) center else floor(center) + 0.5f
        val y = layout.priceViewport.priceToY(marker.price, layout.top, layout.priceHeight)
        val color = when {
            marker.isBuy -> colors.buyMarker
            grayscale -> colors.sellMarker
            else -> tradeSellMarkerColor(direction)
        }
        drawPath(Path().apply {
            moveTo(x, y - radius)
            lineTo(x + radius, y)
            lineTo(x, y + radius)
            lineTo(x - radius, y)
            close()
        }, color.copy(alpha = 0.8f))
    }
}
