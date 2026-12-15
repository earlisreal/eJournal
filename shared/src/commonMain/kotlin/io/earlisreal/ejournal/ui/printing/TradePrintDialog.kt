package io.earlisreal.ejournal.ui.printing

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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class TradePrintMode { ANALYSIS, TRADE_PICKER, SELECTED_TRADES }

internal data class TradePrintRequest(
    val positions: List<ClosedPosition>,
    val activeTimeframe: ChartTimeframe? = null,
    val mode: TradePrintMode = TradePrintMode.ANALYSIS,
    val portfolioId: Long? = null,
    val analysisViews: List<AnalysisPrintView> = emptyList(),
)

@Composable
internal fun TradePrintDialog(
    request: TradePrintRequest,
    repository: MarketDataRepository,
    settingsRepository: SettingsRepository,
    overlapVolume: Boolean,
    portfolioPositions: suspend (Long) -> List<ClosedPosition>,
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
            positions,
            request, repository, settingsRepository, overlapVolume, portfolioPositions, onClose,
        )
    }
}

@Composable
private fun TradePrintSelection(
    positions: List<ClosedPosition>,
    onClose: () -> Unit,
    initial: List<ClosedPosition> = emptyList(),
    action: String = "Preview",
    onPreview: (List<ClosedPosition>) -> Unit,
) {
    var selected by remember(positions, initial) {
        val selectedPositions = initial.toSet()
        mutableStateOf(positions.indices.filter { positions[it] in selectedPositions }.toSet())
    }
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
                        Text(action)
                    }
                }
            }
        }
    }
}

private data class LoadedPrint(
    val document: TradePrintDocument,
    val portfolioFailed: Boolean = false,
) {
    val keys = document.chartKeys()
}

private data class PrintLayoutChange(
    val positions: List<ClosedPosition>,
    val preferences: TradePrintPreferences,
    val loaded: LoadedPrint,
    val matches: Map<PrintChartKey, PrintChartMatch>,
    val lost: Int,
)

@Composable
private fun TradePrintPreview(
    initialPositions: List<ClosedPosition>,
    request: TradePrintRequest,
    repository: MarketDataRepository,
    settingsRepository: SettingsRepository,
    overlapVolume: Boolean,
    portfolioPositions: suspend (Long) -> List<ClosedPosition>,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val source = remember(repository) { PositionChartData(repository, cacheReads = true) }
    val batch = request.mode != TradePrintMode.ANALYSIS
    var preferences by remember(request, settingsRepository) {
        mutableStateOf(settingsRepository.loadTradePrintPreferences())
    }
    var positions by remember(request) { mutableStateOf(initialPositions) }
    var defaultLayout by remember(request) { mutableStateOf(PrintLayout(DEFAULT_BATCH_TRADES_PER_PAGE, 1).takeIf { batch }) }
    var loaded by remember(request) { mutableStateOf<LoadedPrint?>(null) }
    var proposedLayout by remember { mutableStateOf<PrintLayoutChange?>(null) }
    var selectingPositions by remember { mutableStateOf(false) }
    var history by remember(request) { mutableStateOf(PrintPreviewEdits()) }
    var draft by remember { mutableStateOf<Pair<PrintChartKey, PrintChartEdit>?>(null) }
    var selectedKey by remember { mutableStateOf<PrintChartKey?>(null) }
    var enlarged by remember { mutableStateOf(false) }
    var pageIndex by remember { mutableIntStateOf(0) }
    var pending by remember { mutableStateOf<PreparedTradePrint?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val mode = preferences.mode(batch)
    val activeLayout = mode.layoutFor(defaultLayout)
    val timeframe = mode.timeframeFor(request.activeTimeframe)
    val panelTimeframes = mode.timeframesFor(activeLayout, batch)
    val style = preferences.style
    val grouped = preferences.grouped
    val useGrouped = batch && grouped.enabled
    val base = loaded
    val choices = history.choices
    val committed = remember(base, choices, style, grouped.highlightDetails, pending) {
        base?.let {
            it.edited(choices, preferences, pending)
        }
    }
    val pageCount = committed?.pages?.size ?: 0
    val visiblePage = pageIndex.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
    val sheetKeys = base?.keys?.getOrNull(visiblePage).orEmpty()
    val document = remember(committed, visiblePage, draft) {
        val frame = draft
        val index = sheetKeys.indexOf(frame?.first)
        if (committed == null || frame == null || index < 0) committed else {
            val window = frame.second.window ?: checkNotNull(base).document.pages[visiblePage][index].window
            committed.withFraming(visiblePage, index, PrintChartFraming(window, frame.second.price))
        }
    }
    val sheetCharts = document?.pages?.getOrNull(visiblePage).orEmpty()
    val selected = sheetKeys.indexOf(selectedKey).takeIf { it >= 0 && sheetCharts[it].unavailable == null }
        ?: sheetCharts.indexOfFirst { it.unavailable == null }.takeIf { it >= 0 }
    val editable = !busy && pending == null && proposedLayout == null
    val controlsEnabled = editable && draft == null
    val canOutput = !busy && proposedLayout == null && draft == null && document?.printable == true

    suspend fun load(selection: List<ClosedPosition>, options: TradePrintPreferences): LoadedPrint =
        withContext(Dispatchers.IO) {
            val margins = PrintMargins(mmToPoints(options.style.marginMm))
            if (batch && options.grouped.enabled) {
                val id = request.portfolioId
                var failed = false
                val portfolio = if (options.grouped.includeAll && id != null) {
                    try {
                        portfolioPositions(id)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        failed = true
                        emptyList()
                    }
                } else emptyList()
                LoadedPrint(loadGroupedPrintDocument(
                    selection, portfolio, options.grouped, source, options.style, margins, overlapVolume,
                ), failed)
            } else {
                val selectedMode = options.mode(batch)
                val layout = checkNotNull(selectedMode.layoutFor(defaultLayout))
                val pages = loadPrintPages(
                    selection, layout, selectedMode.timeframeFor(request.activeTimeframe),
                    source, selectedMode.timeframesFor(layout, batch),
                )
                LoadedPrint(TradePrintDocument(layout, pages, options.style, margins, overlapVolume))
            }
        }

    fun savePreferences(updated: TradePrintPreferences) {
        settingsRepository.saveTradePrintPreferences(updated)
        preferences = updated
    }

    fun applyLayout(change: PrintLayoutChange) {
        val keys = change.loaded.keys
        val previous = selected?.let(sheetKeys::get)?.let(change.matches::get)?.key
        val nextPage = keys.indexOfFirst { previous in it }
        savePreferences(change.preferences)
        history = history.retain(change.matches)
        selectedKey = previous
        positions = change.positions
        loaded = change.loaded
        pageIndex = if (nextPage >= 0) nextPage else visiblePage
        enlarged = false
        draft = null
        message = null
        proposedLayout = null
    }

    fun proposeLayout(updated: TradePrintPreferences, selection: List<ClosedPosition> = positions) {
        if (!controlsEnabled || updated == preferences && selection == positions) return
        busy = true
        error = null
        scope.launch {
            try {
                val next = load(selection, updated)
                val matches = base?.let { matchPrintCharts(it.document, it.keys, next.document, next.keys) }.orEmpty()
                val lost = history.choices.charts.count { (key, edit) -> matches[key]?.reframe(edit) == null }
                val change = PrintLayoutChange(selection, updated, next, matches, lost)
                if (change.lost > 0) proposedLayout = change else applyLayout(change)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Could not change the print layout."
            } finally {
                busy = false
            }
        }
    }

    fun saveMode(updated: PrintModePreferences) = proposeLayout(preferences.withMode(batch, updated))

    fun saveStyle(updated: PrintStyle) {
        val options = preferences.copy(style = updated)
        if (updated.marginMm != style.marginMm || updated.widerRightChart != style.widerRightChart) proposeLayout(options)
        else savePreferences(options)
    }

    fun saveGrouped(updated: GroupedPrintPreferences) {
        val options = preferences.copy(grouped = updated)
        if (updated.copy(highlightDetails = grouped.highlightDetails) == grouped) savePreferences(options)
        else proposeLayout(options)
    }

    LaunchedEffect(request) {
        busy = true
        try {
            if (activeLayout == null) {
                defaultLayout = withContext(Dispatchers.IO) {
                    defaultAnalysisPrintLayout(positions.first(), source, mode.dualTimeframes)
                }
            }
            loaded = load(positions, preferences)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "Could not open Print Preview."
        } finally {
            busy = false
        }
    }

    fun updateChart(index: Int, update: (PrintChartEdit) -> PrintChartEdit) {
        val key = sheetKeys.getOrNull(index) ?: return
        val chart = base?.document?.pages?.getOrNull(visiblePage)?.getOrNull(index) ?: return
        val edit = update(history.choices.charts[key] ?: PrintChartEdit())
        history = history.withChart(key, edit.copy(window = edit.window?.takeUnless { it == chart.window }))
        error = null
        message = null
    }

    fun outputDocument(): TradePrintDocument? {
        val current = loaded ?: return null
        if (draft != null) return null
        return current.edited(history.choices, preferences, pending)
    }

    fun print() {
        val snapshot = outputDocument() ?: return
        busy = true
        error = null
        message = null
        scope.launch {
            try {
                val reviewed = pending
                val printer = reviewed ?: chooseTradePrinter(snapshot) ?: return@launch
                if (reviewed == null && printer.margins != snapshot.margins) {
                    pending = printer
                    enlarged = false
                } else {
                    printer.submit(snapshot)
                    pending = null
                    message = "Sent to printer."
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
        val snapshot = outputDocument() ?: return
        busy = true
        error = null
        message = null
        scope.launch {
            try {
                if (saveTradeChartsPdf(snapshot)) message = "PDF saved."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Could not save the PDF."
            } finally {
                busy = false
            }
        }
    }

    Dialog(onDismissRequest = {
        if (!busy && proposedLayout == null) {
            when {
                pending != null -> pending = null
                enlarged -> enlarged = false
                else -> onClose()
            }
        }
    }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth(0.92f).fillMaxHeight(0.88f), shape = MaterialTheme.shapes.large, tonalElevation = 3.dp) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Print preview", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    val orientation = if (useGrouped) grouped.orientation else activeLayout?.orientation
                    orientation?.let { Text("A4 ${it.label.lowercase()}") }
                }
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(
                        Modifier.weight(1f).fillMaxHeight().background(MaterialTheme.colorScheme.surfaceVariant).padding(10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (document == null) {
                            if (error == null) CircularProgressIndicator()
                            else Text("Print Preview unavailable")
                        } else {
                            PrintPreviewSurface(
                                document, visiblePage, selected, selected.takeIf { enlarged }, editable,
                                onSelect = { selectedKey = sheetKeys[it] },
                                onZoom = { index, factor, anchor ->
                                    val original = checkNotNull(base).document.pages[visiblePage][index]
                                    updateChart(index) { edit ->
                                        val window = edit.window ?: original.window
                                        edit.copy(window = window.zoomForPrint(factor, anchor, original.bars.size, wheelStep = true))
                                    }
                                },
                                onDrag = { index, framing ->
                                    val key = sheetKeys[index]
                                    val original = base?.document?.pages?.get(visiblePage)?.get(index)?.window
                                    val edit = history.choices.charts[key] ?: PrintChartEdit()
                                    draft = key to edit.copy(
                                        window = framing.window.takeUnless { it == original }, price = framing.price,
                                    )
                                },
                                onDragEnd = { apply ->
                                    if (apply) draft?.let { (key, edit) -> history = history.withChart(key, edit) }
                                    draft = null
                                    message = null
                                },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                    Column(
                        Modifier.width(245.dp).fillMaxHeight().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val editable = controlsEnabled
                        if (selected != null && document != null) {
                            val available = sheetCharts.indices.filter { sheetCharts[it].unavailable == null }
                            if (available.size > 1 && !enlarged) {
                                fun label(index: Int): String {
                                    val candidate = sheetCharts[index]
                                    return "${index + 1}. ${candidate.position.symbol} · ${candidate.timeframe.label}"
                                }
                                PrintChoice("Print Chart", label(selected), available, ::label, editable) {
                                    selectedKey = sheetKeys[it]
                                }
                            }
                            val chart = sheetCharts[selected]
                            val edit = choices.charts[sheetKeys[selected]] ?: PrintChartEdit()
                            val original = checkNotNull(base).document.pages[visiblePage][selected]
                            PrintChartControls(
                                chart, original, style, edit, editable, enlarged, history,
                                request.analysisViews.filter { it.interval.timeframe == chart.timeframe },
                                onEnlarge = { enlarged = !enlarged },
                                onEdit = { updated -> updateChart(selected) { updated } },
                                onUndo = { history = history.undo(); message = null },
                                onRedo = { history = history.redo(); message = null },
                                onAnalysisView = { view ->
                                    val window = chart.windowFor(view.interval)
                                    if (window == null) error = "The Analysis range is unavailable in this print chart."
                                    else updateChart(selected) { it.copy(window = window, price = null) }
                                },
                            )
                            HorizontalDivider()
                        }
                        Text("Page settings", style = MaterialTheme.typography.titleSmall)
                        if (batch && request.positions.size > 1) {
                            TextButton(enabled = editable, onClick = { selectingPositions = true }) { Text("Select positions…") }
                        }
                        PrintToggle("VWAP on intraday charts", choices.vwap, editable) {
                            history = history.change(history.choices.copy(vwap = it))
                        }
                        val volumes = listOf(null) + PrintVolume.entries
                        PrintChoice("Volume", choices.volume?.label ?: "Follow Settings", volumes,
                            { it?.label ?: "Follow Settings" }, editable) {
                            history = history.change(history.choices.copy(volume = it))
                        }
                        if (batch) PrintToggle("Group by symbol and day", useGrouped, editable) {
                            saveGrouped(grouped.copy(enabled = it))
                        }
                        if (useGrouped) {
                            if (request.portfolioId != null) {
                                PrintToggle("Include all positions for each symbol and day", grouped.includeAll, editable) {
                                    saveGrouped(grouped.copy(includeAll = it))
                                }
                            }
                            if (base?.portfolioFailed == true) Text("Could not load all positions. Showing the selection.")
                            PrintChoice("Orientation", grouped.orientation.label, PrintOrientation.entries, { it.label }, editable) {
                                saveGrouped(grouped.copy(orientation = it))
                            }
                            PrintChoice("Candle spacing", grouped.spacing.label, CandleSpacing.entries, { it.label }, editable) {
                                saveGrouped(grouped.copy(spacing = it))
                            }
                            Text("Timeframes", style = MaterialTheme.typography.titleSmall)
                            for (tf in ChartTimeframe.entries.asReversed()) {
                                val shown = tf in grouped.timeframes
                                PrintToggle(tf.label, shown, editable && (!shown || grouped.timeframes.size > 1)) {
                                    val timeframes = if (it) grouped.timeframes + tf else grouped.timeframes - tf
                                    saveGrouped(grouped.copy(timeframes = timeframes))
                                }
                            }
                            PrintToggle("Highlight detail ranges", grouped.highlightDetails, editable) {
                                saveGrouped(grouped.copy(highlightDetails = it))
                            }
                            document?.groupedPages?.get(visiblePage)?.notices.orEmpty().forEach { Text(it) }
                        } else if (activeLayout != null) {
                            val trades = activeLayout.perPage
                            val count = activeLayout.timeframesPerTrade
                            if (batch) {
                                PrintChoice("Trades per page", trades.toString(), tradesPerPageOptions, Int::toString, editable) {
                                    saveMode(mode.withTradeCount(it, count))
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
                        PrintToggle("Highlight extended hours", style.highlightExtendedHours, editable) {
                            saveStyle(style.copy(highlightExtendedHours = it))
                        }
                        PrintToggle("Show P&L", style.showPnl, editable) { saveStyle(style.copy(showPnl = it)) }
                        PrintToggle("Show entry/exit markers", style.showMarkers, editable) { saveStyle(style.copy(showMarkers = it)) }

                        val charts = if (useGrouped) emptyList() else sheetCharts
                        val missing = charts.filter { it.unavailable != null }
                        if (activeLayout?.perPage == 1 && editable &&
                            missing.any { it.timeframe == ChartTimeframe.TEN_SEC } &&
                            charts.any { it.timeframe == ChartTimeframe.ONE_MIN && it.bars.isNotEmpty() }
                        ) TextButton(onClick = {
                            saveMode(mode.withTradeCount(1, 1).copy(timeframe = PrintTimeframePreference(ChartTimeframe.ONE_MIN)))
                        }) { Text("Use full-page 1m") }
                        if (batch && positions.size > 1) {
                            missing.map { it.position }.distinct().forEach { position ->
                                TextButton(enabled = editable, onClick = { proposeLayout(preferences, positions.filter { it != position }) }) {
                                    Text("Remove ${position.symbol} · ${position.entryDatetime.date}")
                                }
                            }
                        }
                    }
                }
                if (pending != null) Text("The printer requires larger margins. Review the fitted sheets before printing.")
                if (document != null && !document.printable) Text("There is no chart data to print for this selection.")
                message?.let { Text(it) }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(enabled = !busy && draft == null && visiblePage > 0, onClick = { pageIndex = visiblePage - 1; enlarged = false }) { Text("Previous") }
                    if (pageCount > 0) Text("Page ${visiblePage + 1} of $pageCount")
                    TextButton(enabled = !busy && draft == null && visiblePage + 1 < pageCount, onClick = { pageIndex = visiblePage + 1; enlarged = false }) { Text("Next") }
                    Spacer(Modifier.weight(1f))
                    TextButton(enabled = !busy, onClick = { if (pending != null) pending = null else onClose() }) {
                        Text(if (pending == null) "Close" else "Cancel print")
                    }
                    TextButton(enabled = canOutput && pending == null, onClick = { savePdf() }) {
                        Text("Save PDF…")
                    }
                    Button(enabled = canOutput, onClick = { print() }) {
                        Text(if (busy) "Preparing…" else if (pending == null) "Print…" else "Print adjusted pages")
                    }
                }
            }
        }
    }
    proposedLayout?.let { change ->
        val count = change.lost
        AlertDialog(
            onDismissRequest = { proposedLayout = null },
            title = { Text("Discard chart edits?") },
            text = { Text(if (count == 1) "One edited chart has no match in the new layout."
                else "$count edited charts have no match in the new layout.") },
            confirmButton = { TextButton(onClick = { applyLayout(change) }) { Text("Change layout") } },
            dismissButton = { TextButton(onClick = { proposedLayout = null }) { Text("Cancel") } },
        )
    }
    if (selectingPositions) {
        TradePrintSelection(request.positions, { selectingPositions = false }, positions, "Update preview") {
            selectingPositions = false
            proposeLayout(preferences, it)
        }
    }
}

private fun LoadedPrint.edited(
    choices: PrintPreviewChoices, preferences: TradePrintPreferences, printer: PreparedTradePrint?,
): TradePrintDocument {
    val groups = document.groupedPages.mapValues { (_, page) ->
        page.copy(highlightDetails = preferences.grouped.highlightDetails)
    }
    return document.copy(style = preferences.style, groupedPages = groups, printerMargins = printer?.margins)
        .withChoices(choices, keys)
}

private fun PrintModePreferences.timeframesFor(layout: PrintLayout?, batch: Boolean): List<ChartTimeframe>? =
    when (layout?.timeframesPerTrade) {
        2 -> dualTimeframes ?: if (batch) batchDualTimeframes else analysisDualTimeframes
        4 -> panelTimeframes ?: PrintTimeframePreset.EXECUTION.timeframes
        else -> null
    }

@Composable
private fun PrintChartControls(
    chart: PrintChart,
    original: PrintChart,
    style: PrintStyle,
    edit: PrintChartEdit,
    enabled: Boolean,
    enlarged: Boolean,
    history: PrintPreviewEdits,
    sources: List<AnalysisPrintView>,
    onEnlarge: () -> Unit,
    onEdit: (PrintChartEdit) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onAnalysisView: (AnalysisPrintView) -> Unit,
) {
    Text("${chart.position.symbol} · ${chart.timeframe.label}", style = MaterialTheme.typography.titleSmall)
    Text("${chart.startTime.toString().replace('T', ' ')} – ${chart.endTime.toString().replace('T', ' ')}",
        style = MaterialTheme.typography.bodySmall)
    val cropped = chart.croppedFills(original, style)
    if (cropped > 0) Text(
        if (cropped == 1) "1 fill outside the chart" else "$cropped fills outside the chart",
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        TextButton(enabled = enabled, onClick = onEnlarge) { Text(if (enlarged) "Back to page" else "Enlarge chart") }
        TextButton(enabled = enabled && edit.price != null, onClick = { onEdit(edit.copy(price = null)) }) {
            Text("Auto price")
        }
    }
    Row {
        TextButton(enabled = enabled && history.canUndo, onClick = onUndo) { Text("Undo") }
        TextButton(enabled = enabled && history.canRedo, onClick = onRedo) { Text("Redo") }
        TextButton(enabled = enabled && (edit.window != null || edit.price != null), onClick = {
            onEdit(edit.copy(window = null, price = null))
        }) { Text("Reset framing") }
    }
    if (sources.size == 1) {
        TextButton(enabled = enabled, onClick = { onAnalysisView(sources.single()) }) { Text("Use Analysis view") }
    } else if (sources.isNotEmpty()) {
        PrintChoice("Use Analysis view", "Choose Analysis pane", sources, {
            val first = it.interval.first.toString().replace('T', ' ')
            val last = it.interval.last.toString().replace('T', ' ')
            "Pane ${it.pane} · $first – $last"
        }, enabled, onAnalysisView)
    }
    if (chart.intraday) {
        val options = listOf(null, true, false)
        fun label(value: Boolean?) = when (value) { true -> "On"; false -> "Off"; null -> "Follow preview" }
        PrintChoice("Chart VWAP", label(edit.vwap), options, ::label, enabled) {
            onEdit(edit.copy(vwap = it))
        }
    }
    val volumes = listOf(null) + PrintVolume.entries
    PrintChoice("Chart volume", edit.volume?.label ?: "Follow preview", volumes,
        { it?.label ?: "Follow preview" }, enabled) {
        onEdit(edit.copy(volume = it))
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
