package io.earlisreal.ejournal.ui.printing

/** The selected printer can require more space at an edge than the preview preset. */
internal class PreparedTradePrint(
    val margins: PrintMargins,
    val submit: suspend (TradePrintDocument) -> Unit,
)

internal expect suspend fun chooseTradePrinter(document: TradePrintDocument): PreparedTradePrint?

internal expect suspend fun saveTradeChartsPdf(document: TradePrintDocument): Boolean
