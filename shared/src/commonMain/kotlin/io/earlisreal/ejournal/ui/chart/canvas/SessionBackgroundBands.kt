package io.earlisreal.ejournal.ui.chart.canvas

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import io.earlisreal.ejournal.domain.marketdata.Bar
import io.earlisreal.ejournal.domain.marketdata.isUsEquityExtendedHours
import io.earlisreal.ejournal.domain.model.Market
import io.github.earlisreal.wickplot.BackgroundBand

internal fun sessionBackgroundBands(
    bars: List<Bar>,
    market: Market?,
    intraday: Boolean,
    chartBackground: Color,
): List<BackgroundBand> {
    if (market != Market.US_STOCKS || !intraday) return emptyList()

    val tint = if (chartBackground.luminance() < 0.5f) {
        Color(0xFFF0F3FA).copy(alpha = 0.05f)
    } else {
        Color(0xFF787B86).copy(alpha = 0.06f)
    }
    return buildList {
        var start: Int? = null
        for ((index, bar) in bars.withIndex()) {
            if (isUsEquityExtendedHours(bar.timestamp)) {
                if (start == null) start = index
            } else if (start != null) {
                add(BackgroundBand(start, index, tint))
                start = null
            }
        }
        if (start != null) add(BackgroundBand(start, bars.size, tint))
    }
}
