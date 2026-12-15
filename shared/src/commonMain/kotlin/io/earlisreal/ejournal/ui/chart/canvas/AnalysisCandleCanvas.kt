@file:Suppress("INVISIBLE_REFERENCE", "INVISIBLE_MEMBER")

package io.earlisreal.ejournal.ui.chart.canvas

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.toSize
import io.earlisreal.ejournal.domain.marketdata.Bar
import io.github.earlisreal.wickplot.BackgroundBand
import io.github.earlisreal.wickplot.BarWindow
import io.github.earlisreal.wickplot.ChartAppearance
import io.github.earlisreal.wickplot.ChartColors
import io.github.earlisreal.wickplot.ChartViewport
import io.github.earlisreal.wickplot.LineOverlay
import io.github.earlisreal.wickplot.PriceMarker
import io.github.earlisreal.wickplot.accumulatePan
import io.github.earlisreal.wickplot.defaultCrosshairTimeFormatter
import io.github.earlisreal.wickplot.drawCandlestickChart
import io.github.earlisreal.wickplot.layoutCandlestickChart

// Own the actual Wickplot window so Print Preview can snapshot the candles on screen.
@Composable
internal fun AnalysisCandleCanvas(
    bars: List<Bar>,
    markers: List<PriceMarker>,
    title: String,
    modifier: Modifier,
    colors: ChartColors,
    overlays: List<LineOverlay>,
    intraday: Boolean,
    initialWindow: BarWindow,
    backgroundBands: List<BackgroundBand>,
    appearance: ChartAppearance,
    onWindow: (BarWindow) -> Unit,
) {
    val density = LocalDensity.current
    val text = rememberTextMeasurer()
    val formatter = remember(bars) { defaultCrosshairTimeFormatter(bars) }
    val report by rememberUpdatedState(onWindow)
    var window by remember(bars, initialWindow) { mutableStateOf(initialWindow) }
    var hover by remember(bars) { mutableStateOf<Offset?>(null) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val viewport by remember(bars, initialWindow) { derivedStateOf { ChartViewport.fit(bars, window) } }
    val layout by remember(bars, initialWindow, markers, appearance, density, text) {
        derivedStateOf {
            density.layoutCandlestickChart(size.toSize(), viewport, markers, bars, appearance, text, true)
        }
    }
    SideEffect { report(window) }

    fun update(next: BarWindow) {
        if (next != window) {
            window = next
            report(next)
        }
    }

    Canvas(modifier.onSizeChanged { size = it }
        .pointerInput(bars, initialWindow, markers, appearance, density) {
            var remainder = 0f
            detectDragGestures(onDragStart = { remainder = 0f }) { change, delta ->
                change.consume()
                val (steps, carry) = accumulatePan(remainder, delta.x, viewport.slotWidth(layout.plotWidth))
                remainder = carry
                if (steps != 0) update(window.pan(steps, bars.size))
            }
        }
        .pointerInput(bars, initialWindow, markers, appearance, density) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull() ?: continue
                    when (event.type) {
                        PointerEventType.Scroll -> {
                            val focus = (change.position.x / layout.plotWidth).coerceIn(0f, 1f)
                            val factor = if (change.scrollDelta.y > 0f) 1.15 else 0.87
                            update(window.zoom(factor, focus.toDouble(), bars.size))
                            change.consume()
                        }
                        PointerEventType.Move -> hover = change.position.takeIf { it.x in 0f..layout.plotWidth }
                        PointerEventType.Exit -> hover = null
                    }
                }
            }
        },
    ) {
        drawCandlestickChart(
            bars, markers, viewport, colors, text, title, hover, overlays, intraday,
            backgroundBands, formatter, appearance, layout,
        )
    }
}
