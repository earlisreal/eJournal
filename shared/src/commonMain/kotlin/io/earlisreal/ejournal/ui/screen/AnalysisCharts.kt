package io.earlisreal.ejournal.ui.screen

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import io.earlisreal.ejournal.domain.marketdata.ChartTimeframe
import io.earlisreal.ejournal.domain.model.Market
import io.earlisreal.ejournal.ui.chart.canvas.CandlestickCanvasChart
import io.earlisreal.ejournal.ui.chart.positionChartWindow
import io.earlisreal.ejournal.ui.components.AppTextButton
import io.earlisreal.ejournal.ui.components.LoadingIndicator
import io.earlisreal.ejournal.ui.printing.AnalysisPrintView
import io.earlisreal.ejournal.ui.printing.PrintChartInterval
import io.earlisreal.ejournal.ui.theme.AppTheme
import io.earlisreal.ejournal.ui.theme.Spacing
import io.earlisreal.ejournal.ui.viewmodel.AnalysisLayout
import io.earlisreal.ejournal.ui.viewmodel.AnalysisPane
import io.earlisreal.ejournal.ui.viewmodel.AnalysisState
import io.earlisreal.ejournal.ui.viewmodel.DAY_TIMEFRAMES
import io.earlisreal.ejournal.ui.viewmodel.SWING_TIMEFRAMES
import io.github.earlisreal.wickplot.BarWindow

private val AnalysisLayout.cells: List<IntRect>
    get() = when (this) {
        AnalysisLayout.SINGLE -> listOf(IntRect(0, 0, 2, 2))
        AnalysisLayout.DUAL -> listOf(IntRect(0, 0, 1, 2), IntRect(1, 0, 2, 2))
        AnalysisLayout.THREE_LEFT -> listOf(IntRect(0, 0, 1, 2), IntRect(1, 0, 2, 1), IntRect(1, 1, 2, 2))
        AnalysisLayout.THREE_TOP -> listOf(IntRect(0, 0, 2, 1), IntRect(0, 1, 1, 2), IntRect(1, 1, 2, 2))
        AnalysisLayout.FOUR -> listOf(IntRect(0, 0, 1, 1), IntRect(1, 0, 2, 1), IntRect(0, 1, 1, 2), IntRect(1, 1, 2, 2))
    }

@Composable
internal fun AnalysisChartToolbar(
    state: AnalysisState,
    isDay: Boolean,
    focused: Boolean,
    onLayoutChange: (AnalysisLayout) -> Unit,
    onFocusToggle: () -> Unit,
    onVwapToggle: () -> Unit,
    onPrint: (() -> Unit)?,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Spacing.md),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        var expanded by remember { mutableStateOf(false) }
        Box {
            TextButton(
                onClick = { expanded = true },
                modifier = Modifier.semantics { contentDescription = "Layout: ${state.layout.label}" },
            ) {
                LayoutDiagram(state.layout)
                Text(state.layout.label + " ▾", Modifier.padding(start = Spacing.xs))
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                AnalysisLayout.entries.filter { isDay || it.paneCount <= 2 }.forEach { layout ->
                    DropdownMenuItem(
                        text = { Text(layout.label) },
                        leadingIcon = { LayoutDiagram(layout) },
                        onClick = { expanded = false; onLayoutChange(layout) },
                    )
                }
            }
        }
        FilterChip(selected = focused, onClick = onFocusToggle, label = { Text("Focus charts") })
        if (state.panes.any { it.timeframe !in SWING_TIMEFRAMES }) {
            FilterChip(selected = state.vwapEnabled, onClick = onVwapToggle, label = { Text("VWAP") })
        }
        if (onPrint != null) AppTextButton("Print chart…", onPrint)
    }
}

@Composable
private fun LayoutDiagram(layout: AnalysisLayout) {
    val color = AppTheme.colors.textMuted
    Canvas(Modifier.size(18.dp, 14.dp)) {
        val gap = 1.dp.toPx()
        layout.cells.forEach { cell ->
            drawRect(
                color,
                Offset(cell.left * size.width / 2 + gap / 2, cell.top * size.height / 2 + gap / 2),
                Size(cell.width * size.width / 2 - gap, cell.height * size.height / 2 - gap),
            )
        }
    }
}

@Composable
internal fun AnalysisChartGrid(
    state: AnalysisState,
    isDay: Boolean,
    onTimeframeChange: (ChartTimeframe?, Int) -> Unit,
    overlapVolume: Boolean,
    printViews: MutableMap<Int, AnalysisPrintView>,
    modifier: Modifier = Modifier,
) {
    val cells = state.layout.cells
    // Each pane stays at the same composition index when its bounds change.
    Layout(
        modifier = modifier.background(AppTheme.colors.border),
        content = {
            state.panes.forEachIndexed { index, pane ->
                key(index) {
                    ChartPane(state, pane, index, isDay, overlapVolume, printViews) { onTimeframeChange(it, index) }
                }
            }
        },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val gutter = 1.dp.roundToPx()
        val panes = measurables.mapIndexed { index, measurable ->
            val cell = cells[index]
            val x = cell.left * width / 2
            val y = cell.top * height / 2
            val right = cell.right * width / 2 - if (cell.right < 2) gutter else 0
            val bottom = cell.bottom * height / 2 - if (cell.bottom < 2) gutter else 0
            val placeable = measurable.measure(Constraints.fixed((right - x).coerceAtLeast(0), (bottom - y).coerceAtLeast(0)))
            Triple(placeable, x, y)
        }
        layout(width, height) {
            panes.forEach { (placeable, x, y) -> placeable.placeRelative(x, y) }
        }
    }
}

@Composable
private fun ChartPane(
    state: AnalysisState,
    pane: AnalysisPane,
    index: Int,
    isDay: Boolean,
    overlapVolume: Boolean,
    printViews: MutableMap<Int, AnalysisPrintView>,
    onTimeframeChange: (ChartTimeframe?) -> Unit,
) {
    var resetVersion by remember { mutableIntStateOf(0) }
    val bars = pane.chartData?.bars
    val position = state.position
    val initialWindow = remember(bars, position, pane.timeframe) {
        bars?.let {
            if (position == null) BarWindow.initial(it.size)
            else positionChartWindow(it, pane.timeframe, position.entryDatetime, position.exitDatetime)
        }
    }
    Column(Modifier.background(AppTheme.colors.surface)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
            var expanded by remember(state.positionVersion) { mutableStateOf(false) }
            val label = if (isDay && pane.automatic) "Auto · ${pane.timeframe.label}" else pane.timeframe.label
            Box(Modifier.weight(1f)) {
                TextButton(
                    onClick = { expanded = true },
                    contentPadding = PaddingValues(horizontal = Spacing.xs),
                    modifier = Modifier.semantics { contentDescription = "Chart ${index + 1} timeframe: $label" },
                ) { Text("$label ▾") }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    if (isDay) {
                        DropdownMenuItem(
                            text = { Text("Auto") },
                            onClick = { expanded = false; onTimeframeChange(null) },
                        )
                    }
                    val timeframes = if (isDay) DAY_TIMEFRAMES else SWING_TIMEFRAMES
                    timeframes.filter { it != ChartTimeframe.TEN_SEC || state.position?.market == Market.US_STOCKS }.forEach { tf ->
                        DropdownMenuItem(
                            text = { Text(if (tf == ChartTimeframe.TEN_SEC && !state.hasTenSecData) "10s · No data" else tf.label) },
                            enabled = tf != ChartTimeframe.TEN_SEC || state.hasTenSecData,
                            onClick = { expanded = false; onTimeframeChange(tf) },
                        )
                    }
                }
            }
            AppTextButton(
                "Reset", { resetVersion++ },
                modifier = Modifier.semantics { contentDescription = "Reset chart ${index + 1}" },
                enabled = initialWindow != null && initialWindow.visibleBars > 0,
            )
        }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            when {
                pane.loading -> LoadingIndicator()
                initialWindow == null || initialWindow.visibleBars == 0 -> Column(Modifier.padding(Spacing.sm), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("No ${pane.timeframe.label} market data", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        when {
                            pane.timeframe != ChartTimeframe.TEN_SEC -> "Open Settings to sync market data."
                            state.position?.market == Market.US_STOCKS -> "Import the Position date from eTape."
                            else -> "10s is available for US stocks with eTape data."
                        },
                        color = AppTheme.colors.textMuted,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                else -> key(state.positionVersion, pane.timeframe, resetVersion) {
                    DisposableEffect(printViews, index) {
                        onDispose { printViews.remove(index) }
                    }
                    CandlestickCanvasChart(
                        pane, position, state.vwapEnabled, overlapVolume, initialWindow, Modifier.fillMaxSize(),
                    ) { window ->
                        printViews[index] = AnalysisPrintView(index + 1, PrintChartInterval(
                            pane.timeframe,
                            bars?.getOrNull(window.startIndex)?.timestamp,
                            bars?.getOrNull(window.startIndex + window.visibleBars - 1)?.timestamp,
                        ))
                    }
                }
            }
        }
    }
}
