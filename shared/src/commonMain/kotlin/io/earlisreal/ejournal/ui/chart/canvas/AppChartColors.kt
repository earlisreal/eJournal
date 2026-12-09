package io.earlisreal.ejournal.ui.chart.canvas

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import io.github.earlisreal.wickplot.ChartColors
import io.earlisreal.ejournal.domain.model.TradeDirection
import io.earlisreal.ejournal.ui.theme.AppColors

internal val tradeBuyMarkerColor = Color(0xFFA5D6A7)

// Each chart shows one position, so a sell opens a short or closes a long.
internal fun tradeSellMarkerColor(direction: TradeDirection): Color =
    if (direction == TradeDirection.SHORT) Color(0xFF2196F3) else Color(0xFFF48FB1)

/** Bridges the app theme and position direction onto the chart library's [ChartColors]. */
fun chartColorsFrom(c: AppColors, direction: TradeDirection = TradeDirection.LONG): ChartColors {
    val dark = c.contentBackground.luminance() < 0.5f
    return ChartColors(
        background = if (dark) Color(0xFF131722) else Color.White,
        grid = (if (dark) Color(0xFFF0F3FA) else Color(0xFF2A2E39)).copy(alpha = 0.06f),
        up = Color(0xFF089981),
        down = Color(0xFFF23645),
        axisText = if (dark) Color(0xFFD1D4DC) else Color(0xFF131722),
        axisLine = if (dark) Color(0xFF2A2E39) else Color(0xFFE0E3EB),
        crosshair = Color(0xFF787B86),
        legendBg = Color.Transparent,
        legendText = if (dark) Color(0xFFD1D4DC) else Color(0xFF131722),
        buyMarker = tradeBuyMarkerColor,
        sellMarker = tradeSellMarkerColor(direction),
        overlay = c.profit,
    )
}
