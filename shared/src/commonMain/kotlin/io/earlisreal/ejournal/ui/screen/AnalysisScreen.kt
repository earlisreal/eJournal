package io.earlisreal.ejournal.ui.screen

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import io.earlisreal.ejournal.data.repository.MarketDataRepository
import io.earlisreal.ejournal.data.repository.SettingsRepository
import io.earlisreal.ejournal.data.repository.TagRepository
import io.earlisreal.ejournal.domain.PositionNoteService
import io.earlisreal.ejournal.domain.PositionTagService
import io.earlisreal.ejournal.domain.analytics.TradeType
import io.earlisreal.ejournal.domain.analytics.classifyTradeType
import io.earlisreal.ejournal.domain.marketdata.ChartTimeframe
import io.earlisreal.ejournal.domain.model.ClosedPosition
import io.earlisreal.ejournal.domain.model.Tag
import io.earlisreal.ejournal.domain.model.defaultTagColors
import io.earlisreal.ejournal.ui.components.AnalysisNavigation
import io.earlisreal.ejournal.ui.components.EmptyState
import io.earlisreal.ejournal.ui.components.ColumnVerticalScrollbar
import io.earlisreal.ejournal.ui.components.TagManagerDialog
import io.earlisreal.ejournal.ui.components.TradesNavList
import io.earlisreal.ejournal.ui.shell.Destination
import io.earlisreal.ejournal.ui.printing.AnalysisPrintView
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import io.earlisreal.ejournal.ui.theme.AppTheme
import io.earlisreal.ejournal.ui.theme.Spacing
import io.earlisreal.ejournal.ui.viewmodel.AnalysisLayout
import io.earlisreal.ejournal.ui.viewmodel.AnalysisViewModel

@Composable
internal fun AnalysisScreen(
    positions: List<ClosedPosition>,
    initialIndex: Int,
    marketDataRepository: MarketDataRepository,
    settingsRepository: SettingsRepository,
    positionNotes: PositionNoteService,
    positionTags: PositionTagService,
    tagRepository: TagRepository,
    portfolioId: Long?,
    portfolioName: String? = null,
    isDarkTheme: Boolean,
    symbol: String = "$",
    sourceDestination: Destination? = null,
    onBack: (() -> Unit)? = null,
    onTagDeleted: (Long) -> Unit = {},
    onPrint: ((ClosedPosition, ChartTimeframe, List<AnalysisPrintView>) -> Unit)? = null,
    overlapVolume: Boolean = false,
) {
    val vm = viewModel { AnalysisViewModel(marketDataRepository, settingsRepository) }
    val state by vm.state.collectAsState()
    val printViews = remember(state.positionVersion) { mutableMapOf<Int, AnalysisPrintView>() }

    LaunchedEffect(positions, initialIndex) { vm.init(positions, initialIndex, isDarkTheme) }
    LaunchedEffect(isDarkTheme) { vm.updateTheme(isDarkTheme) }

    // Tag editing. Positions arrive as a snapshot (already tag-hydrated by the source screen); edits
    // update a per-opening-transaction override so chips refresh without reloading the whole list.
    val tagScope = rememberCoroutineScope()
    var allTags by remember { mutableStateOf<List<Tag>>(emptyList()) }
    var tagOverrides by remember { mutableStateOf<Map<Long, List<Tag>>>(emptyMap()) }
    var showTagManager by remember { mutableStateOf(false) }
    LaunchedEffect(portfolioId) {
        tagOverrides = emptyMap()
        allTags = portfolioId?.let { tagRepository.getAll(it) }.orEmpty()
    }

    fun currentTagsFor(p: ClosedPosition): List<Tag> =
        p.openingTransactionId?.let { tagOverrides[it] } ?: p.tags

    fun toggleTag(p: ClosedPosition, tag: Tag) {
        val txId = p.openingTransactionId ?: return
        val ownerId = portfolioId ?: return
        val current = currentTagsFor(p)
        val has = current.any { it.id == tag.id }
        tagOverrides = tagOverrides + (txId to if (has) current.filter { it.id != tag.id } else current + tag)
        tagScope.launch { if (has) positionTags.removeTag(ownerId, p, tag.id) else positionTags.addTag(ownerId, p, tag.id) }
    }

    fun createAndAssignTag(p: ClosedPosition, name: String) {
        val txId = p.openingTransactionId ?: return
        val ownerId = portfolioId ?: return
        tagScope.launch {
            val color = defaultTagColors[allTags.size % defaultTagColors.size]
            val id = try {
                tagRepository.create(ownerId, name, color)
            } catch (e: Exception) {
                tagRepository.getAll(ownerId).firstOrNull { it.name.equals(name, ignoreCase = true) }?.id
            } ?: return@launch
            positionTags.addTag(ownerId, p, id)
            allTags = tagRepository.getAll(ownerId)
            val created = allTags.firstOrNull { it.id == id } ?: return@launch
            if (created.id !in currentTagsFor(p).map { it.id }) {
                tagOverrides = tagOverrides + (txId to (currentTagsFor(p) + created))
            }
        }
    }

    if (positions.isEmpty()) {
        EmptyState(
            title = "No trade selected",
            subtitle = "Open the Calendar or Trade Logs and click a trade to analyze it.",
        )
        return
    }

    val position = state.position
    val firstPane = state.panes.firstOrNull()
    val isDay = position?.let { classifyTradeType(it) == TradeType.DAY } ?: false
    var sidebarOpen by remember(settingsRepository) { mutableStateOf(settingsRepository.getAnalysisSidebarOpen()) }
    var fillsExpanded by remember(settingsRepository) { mutableStateOf(settingsRepository.getAnalysisFillsExpanded()) }
    val tradesListState = rememberLazyListState()
    val resetVersions = remember { List(AnalysisLayout.FOUR.paneCount) { mutableIntStateOf(0) } }
    val resetChart: (Int) -> Unit = { resetVersions[it].intValue++ }

    var noteText by remember { mutableStateOf("") }
    var noteLoadedForId by remember { mutableStateOf<Long?>(null) }
    var noteDirty by remember { mutableStateOf(false) }
    var noteSaveJob by remember { mutableStateOf<Job?>(null) }
    var noteEditorReadyForId by remember { mutableStateOf<Long?>(null) }
    val noteEditorState = rememberTextFieldState()
    val noteScrollState = rememberScrollState()
    val positionId = position?.openingTransactionId

    LaunchedEffect(positionId) {
        noteSaveJob?.cancelAndJoin()
        noteSaveJob = null
        noteLoadedForId = null
        noteEditorReadyForId = null
        noteDirty = false
        noteText = ""
        val current = position
        if (current != null && positionId != null) {
            noteText = positionNotes.forPosition(current).orEmpty()
        }
        noteLoadedForId = positionId
    }

    fun scheduleNoteSave(value: String) {
        val current = position ?: return
        val id = current.openingTransactionId ?: return
        if (noteLoadedForId != id) return
        noteText = value
        noteDirty = true
        noteSaveJob?.cancel()
        noteSaveJob = tagScope.launch {
            delay(500)
            positionNotes.setNote(current, value)
            noteDirty = false
        }
    }

    fun navigateWithNote(action: () -> Unit) {
        tagScope.launch {
            noteSaveJob?.cancelAndJoin()
            noteSaveJob = null
            val current = position
            val id = current?.openingTransactionId
            val latestNoteText = noteEditorState.text.toString()
            val textToSave =
                if (noteDirty || noteEditorReadyForId == id) latestNoteText else noteText
            if ((noteDirty || textToSave != noteText) && current != null && id != null && noteLoadedForId == id) {
                positionNotes.setNote(current, textToSave)
                noteText = textToSave
                noteDirty = false
            }
            action()
        }
    }

    // Arrow-key navigation: Up/Left → previous trade, Down/Right → next (both wrap around).
    // The root grabs focus on entry so keys work immediately.
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(sidebarOpen) { focusRequester.requestFocus() }

    val navigation: @Composable () -> Unit = {
        AnalysisNavigation(
            state.currentIndex, state.totalCount, sidebarOpen,
            onPrevious = { navigateWithNote(vm::navigatePrev) },
            onNext = { navigateWithNote(vm::navigateNext) },
            onToggleSidebar = {
                navigateWithNote {
                    sidebarOpen = !sidebarOpen
                    settingsRepository.setAnalysisSidebarOpen(sidebarOpen)
                }
            },
        )
    }
    val back = onBack?.let { action -> { navigateWithNote(action) } }
    val editableTags = position?.takeIf { portfolioId != null && positionId != null }?.let(::currentTagsFor)
    val print = if (position != null && onPrint != null && firstPane != null) {
        {
            val views = state.panes.mapIndexedNotNull { index, pane ->
                printViews[index]?.takeIf {
                    !pane.loading && !pane.resolvingTimeframe && it.interval.timeframe == pane.timeframe
                }
            }
            onPrint(position, firstPane.timeframe, views)
        }
    } else null

    BoxWithConstraints(
        modifier = Modifier.fillMaxSize().focusRequester(focusRequester).focusable()
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (event.key) {
                    Key.DirectionUp, Key.DirectionLeft -> { navigateWithNote(vm::navigatePrev); true }
                    Key.DirectionDown, Key.DirectionRight -> { navigateWithNote(vm::navigateNext); true }
                    else -> false
                }
            },
    ) {
        val sidebarWidth = minOf(280.dp, maxWidth * 0.42f)
        Row(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).fillMaxHeight()) {
                AnalysisHeader(
                    hasTagsEditor = editableTags != null,
                    identity = { compact ->
                        AnalysisIdentity(position, isDay, symbol, compact, sourceDestination, back)
                    },
                    tags = { compact ->
                        if (editableTags != null && positionId != null) {
                            AnalysisTags(
                                positionId, editableTags, allTags, compact,
                                onToggle = { toggleTag(position, it) },
                                onCreate = { createAndAssignTag(position, it) },
                                onManage = { showTagManager = true },
                            )
                        }
                    },
                    tools = { compact, printInMenu ->
                        AnalysisChartTools(
                            state, isDay, compact, printInMenu, vm::selectLayout,
                            { vm.selectTimeframe(it, 0) }, { resetChart(0) }, vm::toggleVwap,
                            printEnabled = firstPane?.resolvingTimeframe == false, onPrint = print,
                        )
                    },
                    navigation = navigation.takeUnless { sidebarOpen },
                )
                AnalysisChartGrid(
                    overlapVolume = overlapVolume,
                    printViews = printViews,
                    state = state,
                    isDay = isDay,
                    onTimeframeChange = vm::selectTimeframe,
                    resetVersions = resetVersions,
                    onReset = resetChart,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
                if (position != null) {
                    AnalysisFills(position, symbol, isDay, fillsExpanded) {
                        fillsExpanded = !fillsExpanded
                        settingsRepository.setAnalysisFillsExpanded(fillsExpanded)
                    }
                }
            }
            if (sidebarOpen) {
                VerticalDivider(color = AppTheme.colors.border)
                Column(modifier = Modifier.width(sidebarWidth).fillMaxHeight()) {
                    TradesNavList(
                        positions = positions,
                        currentIndex = state.currentIndex,
                        onSelect = { navigateWithNote { vm.navigateTo(it) } },
                        symbol = symbol,
                        listState = tradesListState,
                        headingActions = navigation,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                    HorizontalDivider(color = AppTheme.colors.border)
                    if (positionId != null) {
                        PositionNoteEditor(
                            positionId = positionId,
                            loadedForId = noteLoadedForId,
                            value = noteText,
                            dirty = noteDirty,
                            textFieldState = noteEditorState,
                            scrollState = noteScrollState,
                            onReadyForId = { noteEditorReadyForId = it },
                            onValueChange = ::scheduleNoteSave,
                            modifier = Modifier.weight(1f).fillMaxWidth()
                                .padding(horizontal = Spacing.md, vertical = Spacing.xs),
                        )
                    }
                }
            }
        }
    }

    if (showTagManager && portfolioId != null) {
        TagManagerDialog(
            tagRepository = tagRepository,
            portfolioId = portfolioId,
            portfolioName = portfolioName ?: "Portfolio $portfolioId",
            onChanged = { tagScope.launch { allTags = tagRepository.getAll(portfolioId) } },
            onTagDeleted = onTagDeleted,
            onDismiss = { showTagManager = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PositionNoteEditor(
    positionId: Long?,
    loadedForId: Long?,
    value: String,
    dirty: Boolean,
    textFieldState: TextFieldState,
    scrollState: ScrollState,
    onReadyForId: (Long?) -> Unit,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var syncedValue by remember(positionId) { mutableStateOf<String?>(null) }
    var ready by remember(positionId) { mutableStateOf(false) }
    val loaded = positionId != null && loadedForId == positionId

    LaunchedEffect(positionId, loadedForId, value, dirty) {
        if (!loaded) {
            ready = false
            onReadyForId(null)
            syncedValue = null
            if (textFieldState.text.isNotEmpty()) {
                textFieldState.edit {
                    replace(0, length, "")
                    selection = TextRange.Zero
                }
            }
            scrollState.scrollTo(0)
        } else if (!dirty && syncedValue != value) {
            ready = false
            onReadyForId(null)
            syncedValue = value
            textFieldState.edit {
                replace(0, length, value)
                selection = TextRange.Zero
            }
            scrollState.scrollTo(0)
            ready = true
            onReadyForId(positionId)
        }
    }

    LaunchedEffect(textFieldState, positionId, loadedForId, ready) {
        snapshotFlow { textFieldState.text.toString() }
            .distinctUntilChanged()
            .collect { current ->
                if (loaded && ready && current != syncedValue) {
                    syncedValue = current
                    onValueChange(current)
                }
            }
    }

    Box(modifier = modifier) {
        OutlinedTextField(
            state = textFieldState,
            label = { Text("Notes") },
            modifier = Modifier.fillMaxSize(),
            enabled = loaded && ready,
            lineLimits = TextFieldLineLimits.MultiLine(),
            scrollState = scrollState,
        )
        if (scrollState.maxValue > 0) {
            ColumnVerticalScrollbar(
                scrollState = scrollState,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .padding(vertical = 8.dp),
            )
        }
    }
}
