package io.earlisreal.ejournal.ui.printing

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

private data class PreviewTransform(val origin: Offset, val scale: Float) {
    fun toPage(position: Offset) = (position - origin) / scale
}

private class VisiblePrintCharts {
    var transform = PreviewTransform(Offset.Zero, 1f)
    val charts = mutableMapOf<Int, PrintChartGeometry>()

    fun hit(position: Offset): Map.Entry<Int, PrintChartGeometry>? {
        val point = transform.toPage(position)
        return charts.entries.firstOrNull { point in it.value.panel }
    }
}

private enum class DragArea { PLOT, TIME_AXIS, PRICE_AXIS }

private class PrintChartDrag(
    val index: Int,
    val chart: PrintChart,
    val geometry: PrintChartGeometry,
    val anchor: Offset,
    val area: DragArea,
    val scale: Float,
    val verticalThreshold: Float,
) {
    private var movement = Offset.Zero
    private var manualPan = false

    fun move(delta: Offset): PrintChartFraming {
        movement += delta
        val plot = geometry.plot
        val horizontal = movement.x / (plot.width * scale)
        val vertical = movement.y / (plot.height * scale)
        return when (area) {
            DragArea.PLOT -> {
                manualPan = manualPan || abs(movement.y) >= verticalThreshold
                PrintChartFraming(
                    chart.window.pan((-horizontal * chart.window.visibleBars).roundToInt(), chart.bars.size),
                    if (manualPan) geometry.price.pan(vertical.toDouble()) else chart.price,
                )
            }
            DragArea.TIME_AXIS -> {
                val focus = ((anchor.x - plot.left) / plot.width).coerceIn(0f, 1f)
                PrintChartFraming(chart.window.zoomForPrint(exp(-horizontal * 2.0), focus.toDouble(), chart.bars.size), chart.price)
            }
            DragArea.PRICE_AXIS -> {
                val focus = ((plot.bottom - anchor.y) / plot.height).coerceIn(0f, 1f)
                PrintChartFraming(chart.window, geometry.price.zoom(exp(vertical * 2.0), focus.toDouble()))
            }
        }
    }
}

@Composable
internal actual fun PrintPreviewSurface(
    document: TradePrintDocument,
    page: Int,
    selected: Int?,
    enlarged: Int?,
    editable: Boolean,
    onSelect: (Int) -> Unit,
    onZoom: (Int, Double, Double) -> Unit,
    onDrag: (Int, PrintChartFraming) -> Unit,
    onDragEnd: (Boolean) -> Unit,
    modifier: Modifier,
) {
    val visible = remember(page, enlarged, editable) { VisiblePrintCharts() }
    val currentDocument by rememberUpdatedState(document)
    val select by rememberUpdatedState(onSelect)
    val zoom by rememberUpdatedState(onZoom)
    val dragEdit by rememberUpdatedState(onDrag)
    val finish by rememberUpdatedState(onDragEnd)
    val fonts = LocalFontFamilyResolver.current
    val text = remember(fonts) { TextMeasurer(fonts, printDensity, LayoutDirection.Ltr, cacheSize = 120) }
    val cache = remember(page, text) { PrintChartPictureCache() }
    DisposableEffect(cache) { onDispose(cache::close) }
    val selectionColor = MaterialTheme.colorScheme.primary
    val logicalSize = Size(document.layout.width, document.layout.height)
    val panel = enlarged?.let { document.pageChartBounds(page).getOrNull(it) }
    val frame = panel ?: Rect(Offset.Zero, logicalSize)
    val label = if (enlarged == null) "Page ${page + 1} of ${document.pages.size}" else "Enlarged print chart"
    val interactive = if (editable) Modifier
        .pointerInput(visible) {
            detectTapGestures { position -> visible.hit(position)?.let { select(it.key) } }
        }
        .pointerInput(visible) {
            var drag: PrintChartDrag? = null
            detectDragGestures(
                orientationLock = null,
                onDragStart = { down, _, _ ->
                    val position = down.position
                    val hit = visible.hit(position)
                    if (hit != null) {
                        val (index, geometry) = hit
                        val anchor = visible.transform.toPage(position)
                        val area = when (anchor) {
                            in geometry.plot -> DragArea.PLOT
                            in geometry.timeAxis -> DragArea.TIME_AXIS
                            in geometry.priceAxis -> DragArea.PRICE_AXIS
                            else -> null
                        }
                        if (area != null) {
                            select(index)
                            drag = PrintChartDrag(
                                index, currentDocument.pages[page][index], geometry, anchor, area,
                                visible.transform.scale, 4.dp.toPx(),
                            )
                        }
                    }
                },
                onDragEnd = {
                    if (drag != null) finish(true)
                    drag = null
                },
                onDragCancel = {
                    if (drag != null) finish(false)
                    drag = null
                },
            ) { change, amount ->
                drag?.let {
                    change.consume()
                    dragEdit(it.index, it.move(amount))
                }
            }
        }
        .pointerInput(visible) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    if (event.type != PointerEventType.Scroll) continue
                    val change = event.changes.firstOrNull() ?: continue
                    if (change.scrollDelta.y == 0f) continue
                    val (index, geometry) = visible.hit(change.position) ?: continue
                    val point = visible.transform.toPage(change.position)
                    if (point !in geometry.plot) continue
                    val anchor = ((point.x - geometry.plot.left) / geometry.plot.width).toDouble()
                    val factor = exp((change.scrollDelta.y * 0.14).coerceIn(-0.65, 0.65))
                    select(index)
                    zoom(index, factor, anchor)
                    change.consume()
                }
            }
        } else Modifier
    Canvas(modifier.semantics { contentDescription = label }.then(interactive)) {
        val scale = minOf(size.width / frame.width, size.height / frame.height)
        if (!scale.isFinite() || scale <= 0f) return@Canvas
        val fitted = Size(frame.width * scale, frame.height * scale)
        val topLeft = Offset((size.width - fitted.width) / 2, (size.height - fitted.height) / 2)
        drawRect(Color.White, topLeft, fitted)
        val fit = document.pageFit()
        val origin = topLeft - frame.topLeft * scale + fit.translation * scale
        visible.transform = PreviewTransform(origin, scale * fit.scale)
        visible.charts.clear()
        val canvas = drawContext.canvas
        canvas.save()
        try {
            canvas.clipRect(Rect(topLeft, fitted))
            canvas.translate(origin.x, origin.y)
            canvas.scale(scale * fit.scale, scale * fit.scale)
            CanvasDrawScope().draw(printDensity, LayoutDirection.Ltr, canvas, logicalSize) {
                drawPrintSheet(document, page, text, enlarged, cache) { index, geometry ->
                    if (editable) visible.charts[index] = geometry
                }
                if (editable && enlarged == null) {
                    selected?.let(visible.charts::get)?.panel?.let {
                        drawRect(selectionColor, it.topLeft, it.size, style = Stroke(width = 2f / scale))
                    }
                }
            }
        } finally {
            canvas.restore()
        }
    }
}
