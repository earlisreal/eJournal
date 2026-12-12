package io.earlisreal.ejournal.ui.printing

import androidx.compose.ui.graphics.ImageBitmap

internal expect suspend fun renderPrintPreview(document: TradePrintDocument, page: Int): ImageBitmap

/** The selected printer can require more space at an edge than the preview preset. */
internal class PreparedTradePrint(
    val margins: PrintMargins,
    val hasPageRange: Boolean = false,
    val submit: suspend (TradePrintDocument) -> Unit,
)

internal expect suspend fun chooseTradePrinter(document: TradePrintDocument): PreparedTradePrint?

internal expect suspend fun saveTradeChartsPdf(document: TradePrintDocument): Boolean
