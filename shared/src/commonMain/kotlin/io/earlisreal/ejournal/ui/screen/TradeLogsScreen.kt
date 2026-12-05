package io.earlisreal.ejournal.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import io.earlisreal.ejournal.data.repository.TagRepository
import io.earlisreal.ejournal.domain.analytics.computeMetrics
import io.earlisreal.ejournal.domain.model.ClosedPosition
import io.earlisreal.ejournal.ui.components.AppTextButton
import io.earlisreal.ejournal.ui.components.BulkTagDialog
import io.earlisreal.ejournal.ui.components.EmptyState
import io.earlisreal.ejournal.ui.components.LoadingIndicator
import io.earlisreal.ejournal.ui.components.ScreenScaffold
import io.earlisreal.ejournal.ui.components.TagManagerDialog
import io.earlisreal.ejournal.ui.components.TradeLogsTable
import io.earlisreal.ejournal.ui.components.signedMoney
import io.earlisreal.ejournal.ui.shell.FilterState
import io.earlisreal.ejournal.ui.theme.AppTheme
import io.earlisreal.ejournal.ui.theme.NumberTextStyle
import io.earlisreal.ejournal.ui.theme.Spacing
import io.earlisreal.ejournal.ui.viewmodel.TradeLogsViewModel

@Composable
fun TradeLogsScreen(
    vm: TradeLogsViewModel,
    tagRepository: TagRepository,
    filter: FilterState,
    onAnalyze: (ClosedPosition, List<ClosedPosition>) -> Unit = { _, _ -> },
    onTagDeleted: (Long) -> Unit = {},
    onPrint: ((List<ClosedPosition>, Boolean) -> Unit)? = null,
) {
    val state by vm.state.collectAsState()
    var showTagManager by remember { mutableStateOf(false) }
    var bulkTagTargets by remember(filter) { mutableStateOf<Set<Long>?>(null) }
    val selected = remember(state.positions, state.selectedIds) { state.selectedPositions }

    ScreenScaffold(title = "Trade Logs") {
        when {
            filter.portfolio == null -> EmptyState(
                title = "No portfolio selected",
                subtitle = "Import transactions to get started.",
            )
            state.loading || state.filter != filter -> LoadingIndicator()
            state.positions.isEmpty() -> EmptyState(
                title = "No closed positions in this range",
                subtitle = "Adjust the date range or segment in the top bar.",
            )
            else -> {
                val symbol = filter.portfolio.market.symbol
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        TradeLogsSummary(state.positions, symbol, modifier = Modifier.weight(1f))
                        if (onPrint != null && selected.isEmpty()) {
                            AppTextButton(text = "Print charts…", onClick = { onPrint(state.positions, false) })
                        }
                        AppTextButton(text = "Manage tags", onClick = { showTagManager = true })
                    }
                    if (selected.isNotEmpty()) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("${selected.size} selected", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                            AppTextButton("Edit tags…", { bulkTagTargets = state.selectedIds })
                            AppTextButton("Analyze selected (${selected.size})", { onAnalyze(selected.first(), selected) })
                            if (onPrint != null) {
                                AppTextButton("Print selected (${selected.size})…", { onPrint(selected, true) })
                            }
                        }
                    }
                    TradeLogsTable(
                        positions = state.positions,
                        allTags = state.allTags,
                        sortColumn = state.sortColumn,
                        sortDirection = state.sortDirection,
                        onSort = vm::sortBy,
                        symbol = symbol,
                        onAnalyze = onAnalyze,
                        onToggleTag = vm::toggleTag,
                        onCreateTag = vm::createAndAssignTag,
                        onManageTags = { showTagManager = true },
                        selectedIds = state.selectedIds,
                        onToggleSelection = vm::toggleSelection,
                        onToggleAllSelections = vm::toggleAllSelections,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                    )
                }
            }
        }
    }

    val portfolioId = filter.portfolio?.id
    val targets = bulkTagTargets
    if (portfolioId != null && targets != null) {
        BulkTagDialog(
            positionCount = targets.size,
            tags = state.allTags,
            onApply = { add, remove -> vm.applyTagChanges(portfolioId, targets, add, remove) },
            onDismiss = { bulkTagTargets = null },
        )
    }

    if (showTagManager) {
        filter.portfolio?.let { portfolio ->
            TagManagerDialog(
                tagRepository = tagRepository,
                portfolioId = portfolio.id,
                portfolioName = portfolio.name,
                onChanged = { vm.onTagsChanged() },
                onTagDeleted = onTagDeleted,
                onDismiss = { showTagManager = false },
            )
        }
    }
}

/** Lead-with-the-number summary for the filtered set: net P&L, then count and win rate as context. */
@Composable
private fun TradeLogsSummary(positions: List<ClosedPosition>, symbol: String, modifier: Modifier = Modifier) {
    val metrics = remember(positions) { computeMetrics(positions) }
    val context = buildString {
        append(metrics.tradeCount)
        append(if (metrics.tradeCount == 1) " trade" else " trades")
        append("  ·  ${metrics.winCount}W / ${metrics.lossCount}L")
        if (metrics.scratchCount > 0) append(" / ${metrics.scratchCount}S")
        if (metrics.breakEvenCount > 0) append(" / ${metrics.breakEvenCount}BE")
        metrics.winRate?.let { append("  ·  %.1f%% win rate".format(it * 100)) }
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Column {
            Text("NET P&L", color = AppTheme.colors.textMuted, style = MaterialTheme.typography.labelSmall)
            Text(
                signedMoney(metrics.netPnl, symbol),
                color = if (metrics.netPnl >= 0.0) AppTheme.colors.profit else AppTheme.colors.loss,
                style = NumberTextStyle,
                fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.weight(1f))
        Text(context, color = AppTheme.colors.textMuted, style = MaterialTheme.typography.bodySmall)
    }
}
