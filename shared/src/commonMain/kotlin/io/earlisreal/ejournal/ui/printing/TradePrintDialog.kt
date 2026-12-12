package io.earlisreal.ejournal.ui.printing

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.earlisreal.ejournal.data.repository.MarketDataRepository
import io.earlisreal.ejournal.data.repository.SettingsRepository
import io.earlisreal.ejournal.domain.analytics.verifiedEntryTime
import io.earlisreal.ejournal.domain.marketdata.ChartTimeframe
import io.earlisreal.ejournal.domain.marketdata.PositionChartData
import io.earlisreal.ejournal.domain.model.ClosedPosition
import io.earlisreal.ejournal.domain.model.Market
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class TradePrintMode { ANALYSIS, TRADE_PICKER, SELECTED_TRADES }

internal data class TradePrintRequest(
    val positions: List<ClosedPosition>,
    val activeTimeframe: ChartTimeframe? = null,
    val mode: TradePrintMode = TradePrintMode.ANALYSIS,
)

@Composable
internal fun TradePrintDialog(
    request: TradePrintRequest,
    repository: MarketDataRepository,
    settingsRepository: SettingsRepository,
    overlapVolume: Boolean,
    onClose: () -> Unit,
) {
    var positions by remember(request) { mutableStateOf(request.positions) }
    var selecting by remember(request) { mutableStateOf(request.mode == TradePrintMode.TRADE_PICKER) }
    if (selecting) {
        TradePrintSelection(request.positions, onClose) {
            positions = it
            selecting = false
        }
    } else if (positions.isNotEmpty()) {
        TradePrintPreview(
            positions, { position -> positions = positions.filter { it != position } },
            request, repository, settingsRepository, overlapVolume, onClose,
        )
    }
}

@Composable
private fun TradePrintSelection(
    positions: List<ClosedPosition>,
    onClose: () -> Unit,
    onPreview: (List<ClosedPosition>) -> Unit,
) {
    var selected by remember { mutableStateOf(emptySet<Int>()) }
    Dialog(onDismissRequest = onClose) {
        Surface(shape = MaterialTheme.shapes.large, tonalElevation = 3.dp) {
            Column(Modifier.width(475.dp).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Select trades to print", style = MaterialTheme.typography.titleLarge)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("${selected.size} selected", Modifier.weight(1f))
                    TextButton(onClick = { selected = if (selected.size == positions.size) emptySet() else positions.indices.toSet() }) {
                        Text(if (selected.size == positions.size) "Clear selection" else "Select all")
                    }
                }
                LazyColumn(Modifier.heightIn(max = 390.dp)) {
                    itemsIndexed(positions) { index, position ->
                        val checked = index in selected
                        Row(
                            Modifier.fillMaxWidth()
                                .toggleable(checked, role = Role.Checkbox) { selected = if (it) selected + index else selected - index }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Checkbox(checked, onCheckedChange = null)
                            Text(position.symbol, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            val time = position.verifiedEntryTime()?.time?.toString()?.let { " $it" }.orEmpty()
                            Text("${position.entryDatetime.date}$time · ${position.direction.name.lowercase()}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = onClose) { Text("Cancel") }
                    Button(enabled = selected.isNotEmpty(), onClick = { onPreview(positions.filterIndexed { index, _ -> index in selected }) }) {
                        Text("Preview")
                    }
                }
            }
        }
    }
}

private data class PreviewPage(val image: ImageBitmap? = null, val failed: Boolean = false)
private data class GroupedPreview(val document: TradePrintDocument? = null, val error: String? = null)

@Composable
private fun TradePrintPreview(
    positions: List<ClosedPosition>,
    onRemove: (ClosedPosition) -> Unit,
    request: TradePrintRequest,
    repository: MarketDataRepository,
    settingsRepository: SettingsRepository,
    overlapVolume: Boolean,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val source = remember(repository) { PositionChartData(repository, cacheReads = true) }
    val batch = request.mode != TradePrintMode.ANALYSIS
    var preferences by remember(request, settingsRepository) {
        mutableStateOf(settingsRepository.loadTradePrintPreferences())
    }
    var defaultLayout by remember(request) { mutableStateOf(PrintLayout(DEFAULT_BATCH_TRADES_PER_PAGE, 1).takeIf { batch }) }
    var pageIndex by remember { mutableStateOf(0) }
    var pending by remember { mutableStateOf<PreparedTradePrint?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var savedPdf by remember { mutableStateOf(false) }
    val mode = preferences.mode(batch)
    val grouped = batch && mode.batchLayout == BatchPrintLayout.BY_SYMBOL_AND_DAY
    val groupedOrientation = mode.orientation ?: PrintOrientation.LANDSCAPE
    val detailOptions = groupedTimeframes.filter {
        it != ChartTimeframe.TEN_SEC || positions.any { position ->
            position.market == Market.US_STOCKS && position.canGroupForPrinting()
        }
    }
    val detailTimeframe = mode.groupedTimeframe.takeIf { it in detailOptions } ?: ChartTimeframe.ONE_MIN
    val activeLayout = mode.layoutFor(defaultLayout)
    val timeframe = mode.timeframeFor(request.activeTimeframe)
    val panelTimeframes = when (activeLayout?.timeframesPerTrade) {
        2 -> mode.dualTimeframes ?: if (batch) batchDualTimeframes else analysisDualTimeframes
        4 -> mode.panelTimeframes ?: PrintTimeframePreset.EXECUTION.timeframes
        else -> null
    }
    val style = preferences.style

    fun savePreferences(updated: TradePrintPreferences) {
        settingsRepository.saveTradePrintPreferences(updated)
        preferences = updated
    }

    fun saveMode(updated: PrintModePreferences) {
        savePreferences(preferences.withMode(batch, updated))
    }

    fun saveStyle(updated: PrintStyle) {
        savePreferences(preferences.copy(style = updated))
    }

    LaunchedEffect(request) {
        if (activeLayout == null) {
            defaultLayout = withContext(Dispatchers.IO) {
                defaultAnalysisPrintLayout(positions.first(), source, mode.dualTimeframes)
            }
        }
    }

    val pages = key(grouped, positions, activeLayout?.perPage, activeLayout?.timeframesPerTrade, timeframe, panelTimeframes) {
        produceState<List<List<PrintChart>>?>(null) {
            if (!grouped && activeLayout != null) value = withContext(Dispatchers.IO) {
                loadPrintPages(positions, activeLayout, timeframe, source, panelTimeframes)
            }
        }.value
    }
    val items = key(grouped, positions, detailTimeframe) {
        produceState<List<GroupedPrintItem>?>(null) {
            if (grouped) value = withContext(Dispatchers.IO) {
                loadGroupedPrintItems(positions, detailTimeframe, source)
            }
        }.value
    }
    val margins = pending?.margins ?: PrintMargins(mmToPoints(style.marginMm))
    val groupedPreview = key(items, groupedOrientation, style, margins, overlapVolume) {
        produceState(GroupedPreview()) {
            if (items != null) value = try {
                GroupedPreview(layoutGroupedPrintDocument(items, groupedOrientation, style, margins, overlapVolume))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                GroupedPreview(error = e.message ?: "Could not lay out the grouped charts.")
            }
        }.value
    }
    val document = if (grouped) groupedPreview.document else remember(activeLayout, pages, style, margins, overlapVolume) {
        if (activeLayout == null || pages.isNullOrEmpty()) null
        else TradePrintDocument(
            activeLayout, pages, style, margins, overlapVolume,
        )
    }
    LaunchedEffect(document) { savedPdf = false }
    val pageCount = document?.pageCount ?: 0
    val visiblePage = pageIndex.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
    val page = key(document, visiblePage) {
        produceState(PreviewPage()) {
            if (document != null) value = try {
                PreviewPage(renderPrintPreview(document, visiblePage))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                PreviewPage(failed = true)
            }
        }.value
    }

    fun print() {
        val snapshot = document ?: return
        busy = true
        error = null
        savedPdf = false
        scope.launch {
            try {
                val prepared = pending?.takeUnless { grouped && it.hasPageRange }
                val printer = prepared ?: chooseTradePrinter(snapshot) ?: return@launch
                if (printer.margins != snapshot.margins) {
                    pending = printer
                } else {
                    printer.submit(snapshot)
                    onClose()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                pending = null
                error = e.message ?: "Could not print these charts."
            } finally {
                busy = false
            }
        }
    }

    fun savePdf() {
        val snapshot = document ?: return
        busy = true
        error = null
        savedPdf = false
        scope.launch {
            try {
                savedPdf = saveTradeChartsPdf(snapshot)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Could not save the PDF."
            } finally {
                busy = false
            }
        }
    }

    Dialog(onDismissRequest = { if (!busy) onClose() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth(0.92f).fillMaxHeight(0.88f), shape = MaterialTheme.shapes.large, tonalElevation = 3.dp) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Print preview", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    val orientation = if (grouped) groupedOrientation else activeLayout?.orientation
                    if (orientation != null) Text("A4 ${orientation.label.lowercase()}")
                }
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(
                        Modifier.weight(1f).fillMaxHeight().background(MaterialTheme.colorScheme.surfaceVariant).padding(10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        val image = page.image
                        when {
                            image != null -> Image(image, "Page ${visiblePage + 1} of $pageCount", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                            page.failed -> Text("Could not render the print preview.")
                            groupedPreview.error != null -> Text(groupedPreview.error, color = MaterialTheme.colorScheme.error)
                            else -> CircularProgressIndicator()
                        }
                    }
                    Column(
                        Modifier.width(245.dp).fillMaxHeight().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val editable = !busy && pending == null
                        if (batch) {
                            PrintChoice("Layout", mode.batchLayout.label, BatchPrintLayout.entries, { it.label }, editable) {
                                saveMode(mode.copy(batchLayout = it))
                                pageIndex = 0
                            }
                        }
                        if (grouped) {
                            PrintChoice("Orientation", groupedOrientation.label, PrintOrientation.entries, { it.label }, editable) {
                                saveMode(mode.copy(orientation = it))
                            }
                            PrintChoice("Timeframe", detailTimeframe.label, detailOptions, { it.label }, editable) {
                                saveMode(mode.copy(groupedTimeframe = it))
                            }
                        } else if (activeLayout != null) {
                            val trades = activeLayout.perPage
                            val count = activeLayout.timeframesPerTrade
                            if (batch) {
                                PrintChoice("Trades per page", trades.toString(), tradesPerPageOptions, Int::toString, editable) {
                                    saveMode(mode.withTradeCount(it, count))
                                    pageIndex = 0
                                }
                                PrintChoice("Timeframes per trade", count.toString(), timeframeCountOptions(trades), Int::toString, editable) {
                                    saveMode(mode.withTradeCount(trades, it))
                                }
                            } else {
                                PrintChoice("Layout", analysisLayoutLabel(count), timeframeCountOptions(1), ::analysisLayoutLabel, editable) {
                                    saveMode(mode.withTradeCount(1, it))
                                }
                            }
                            PrintChoice(
                                "Orientation", activeLayout.orientation.label, PrintOrientation.entries, { it.label }, editable,
                            ) { saveMode(mode.copy(orientation = it)) }

                            when (count) {
                                4 -> FourTimeframeChoices(checkNotNull(panelTimeframes), editable) {
                                    saveMode(mode.copy(panelTimeframes = it))
                                }
                                2 -> {
                                    val labels = if (activeLayout.dualSideBySide) listOf("Left timeframe", "Right timeframe")
                                    else listOf("Top timeframe", "Bottom timeframe")
                                    PanelTimeframeChoices(labels, checkNotNull(panelTimeframes), editable) {
                                        saveMode(mode.copy(dualTimeframes = it))
                                    }
                                }
                                else -> {
                                    val choices = listOf<ChartTimeframe?>(null) + ChartTimeframe.entries
                                    PrintChoice("Timeframe", timeframe.printLabel(), choices, { it.printLabel() }, editable) {
                                        saveMode(mode.copy(timeframe = PrintTimeframePreference(it)))
                                    }
                                }
                            }
                            if (trades == 1 && activeLayout.dualSideBySide) {
                                PrintToggle("Wider right chart", style.widerRightChart, editable) { saveStyle(style.copy(widerRightChart = it)) }
                            }
                        }
                        PrintChoice("Margins", "${style.marginMm} mm", printMarginOptions, { "$it mm" }, editable) {
                            saveStyle(style.copy(marginMm = it))
                        }
                        PrintChoice("Chart theme", if (style.grayscale) "Grayscale" else "Light", listOf(false, true), { if (it) "Grayscale" else "Light" }, editable) {
                            saveStyle(style.copy(grayscale = it))
                        }
                        PrintToggle("Show P&L", style.showPnl, editable) { saveStyle(style.copy(showPnl = it)) }
                        PrintToggle("Show entry/exit markers", style.showMarkers, editable) { saveStyle(style.copy(showMarkers = it)) }

                        val charts = pages?.getOrNull(visiblePage).orEmpty()
                        val missing = charts.filter { it.unavailable != null }
                        if (activeLayout?.perPage == 1 && editable &&
                            missing.any { it.timeframe == ChartTimeframe.TEN_SEC } &&
                            charts.any { it.timeframe == ChartTimeframe.ONE_MIN && it.bars.isNotEmpty() }
                        ) TextButton(onClick = {
                            saveMode(mode.withTradeCount(1, 1).copy(timeframe = PrintTimeframePreference(ChartTimeframe.ONE_MIN)))
                        }) { Text("Use full-page 1m") }
                        if (batch && positions.size > 1) {
                            missing.map { it.position }.distinct().forEach { position ->
                                TextButton(enabled = editable, onClick = { onRemove(position) }) {
                                    Text("Remove ${position.symbol} · ${position.entryDatetime.date}")
                                }
                            }
                        }
                    }
                }
                if (pending != null) Text("The printer requires larger margins. Review the adjusted page before printing.")
                if (document != null && !document.printable) Text("There is no chart data to print for this selection.")
                if (savedPdf) Text("PDF saved.")
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(enabled = !busy && visiblePage > 0, onClick = { pageIndex = visiblePage - 1 }) { Text("Previous") }
                    if (pageCount > 0) Text("Page ${visiblePage + 1} of $pageCount")
                    TextButton(enabled = !busy && visiblePage + 1 < pageCount, onClick = { pageIndex = visiblePage + 1 }) { Text("Next") }
                    Spacer(Modifier.weight(1f))
                    TextButton(enabled = !busy, onClick = { if (pending != null) pending = null else onClose() }) {
                        Text(if (pending == null) "Close" else "Cancel print")
                    }
                    TextButton(enabled = !busy && pending == null && document?.printable == true && page.image != null, onClick = { savePdf() }) {
                        Text("Save PDF…")
                    }
                    Button(enabled = !busy && document?.printable == true && page.image != null, onClick = { print() }) {
                        Text(if (busy) "Preparing…" else if (pending == null) "Print…" else "Print adjusted pages")
                    }
                }
            }
        }
    }
}

private fun analysisLayoutLabel(timeframes: Int) = when (timeframes) {
    2 -> "Dual timeframe"
    4 -> "Four timeframes"
    else -> "Full-page chart"
}

private fun ChartTimeframe?.printLabel() = this?.label ?: "Automatic"

@Composable
private fun FourTimeframeChoices(timeframes: List<ChartTimeframe>, enabled: Boolean, onChange: (List<ChartTimeframe>) -> Unit) {
    val presets = PrintTimeframePreset.entries
    val preset = presets.firstOrNull { it.timeframes == timeframes }
    PrintChoice("Timeframe preset", preset?.label ?: "Custom", presets, { it.label }, enabled) { onChange(it.timeframes) }

    PanelTimeframeChoices(listOf("Top left", "Top right", "Bottom left", "Bottom right"), timeframes, enabled, onChange)
}

@Composable
private fun PanelTimeframeChoices(
    labels: List<String>,
    timeframes: List<ChartTimeframe>,
    enabled: Boolean,
    onChange: (List<ChartTimeframe>) -> Unit,
) {
    labels.withIndex().chunked(2).forEach { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { (index, label) ->
                Box(Modifier.weight(1f)) {
                    PrintChoice(label, timeframes[index].label, ChartTimeframe.entries, { it.label }, enabled) { selected ->
                        onChange(timeframes.toMutableList().apply { this[index] = selected })
                    }
                }
            }
        }
    }
}

@Composable
private fun <T> PrintChoice(label: String, selected: String, choices: List<T>, name: (T) -> String, enabled: Boolean, onSelect: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Box {
            OutlinedButton(onClick = { expanded = true }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                Text(selected, Modifier.weight(1f))
                Text("▾")
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                choices.forEach { choice ->
                    DropdownMenuItem(text = { Text(name(choice)) }, onClick = {
                        expanded = false
                        onSelect(choice)
                    })
                }
            }
        }
    }
}

@Composable
private fun PrintToggle(label: String, checked: Boolean, enabled: Boolean, onChecked: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChecked),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}
