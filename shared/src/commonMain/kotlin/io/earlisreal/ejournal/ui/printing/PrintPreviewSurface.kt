package io.earlisreal.ejournal.ui.printing

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.github.earlisreal.wickplot.BarWindow

internal data class PrintChartFraming(val window: BarWindow, val price: PrintPriceRange?)

@Composable
internal expect fun PrintPreviewSurface(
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
)
