package io.earlisreal.ejournal.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.earlisreal.ejournal.domain.analytics.TradeType
import io.earlisreal.ejournal.domain.analytics.classifyTradeType
import io.earlisreal.ejournal.domain.analytics.verifiedEntryDate
import io.earlisreal.ejournal.domain.analytics.verifiedEntryTime
import io.earlisreal.ejournal.domain.model.ClosedPosition
import io.earlisreal.ejournal.ui.theme.AppTheme
import io.earlisreal.ejournal.ui.theme.NumberTextStyle
import io.earlisreal.ejournal.ui.theme.Spacing

/**
 * Right-side navigation list of the positions being analyzed: each row shows the
 * symbol, trade type, and net P/L (calendar-style). The current position is
 * highlighted, and clicking a row navigates there.
 */
@Composable
internal fun TradesNavList(
    positions: List<ClosedPosition>,
    currentIndex: Int,
    onSelect: (Int) -> Unit,
    symbol: String,
    listState: LazyListState,
    headingActions: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val entryDates = remember(positions) { positions.map { it.verifiedEntryDate() ?: it.entryDatetime.date } }
    val showDates = remember(entryDates) { entryDates.distinct().size > 1 }
    val showYears = remember(entryDates) { entryDates.map { it.year }.distinct().size > 1 }
    LaunchedEffect(currentIndex, positions) {
        if (currentIndex !in positions.indices) return@LaunchedEffect
        val info = listState.layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.index == currentIndex }
        when {
            item == null && currentIndex >= listState.firstVisibleItemIndex && info.visibleItemsInfo.isNotEmpty() ->
                listState.scrollToItem(currentIndex, -(info.viewportEndOffset - info.visibleItemsInfo.last().size).coerceAtLeast(0))
            item == null || item.offset < info.viewportStartOffset -> listState.scrollToItem(currentIndex)
            item.offset + item.size > info.viewportEndOffset ->
                listState.scrollToItem(currentIndex, -(info.viewportEndOffset - item.size).coerceAtLeast(0))
        }
    }

    Column(modifier = modifier.background(AppTheme.colors.surface)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Spacing.sm),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Trades", color = AppTheme.colors.textMuted, style = MaterialTheme.typography.labelSmall)
            headingActions()
        }
        HorizontalDivider(color = AppTheme.colors.border)
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                itemsIndexed(positions) { index, p ->
                    val date = entryDates[index]
                    val dateLabel = shortDate(date) + if (showYears) ", ${date.year}" else ""
                    val time = p.verifiedEntryTime()?.let(::formatClock)
                    val detail = when {
                        time == null -> dateLabel
                        showDates -> "$dateLabel · $time"
                        else -> time
                    }
                    TradeNavRow(p, symbol, detail, selected = index == currentIndex) { onSelect(index) }
                    if (index < positions.lastIndex) {
                        HorizontalDivider(color = AppTheme.colors.border.copy(alpha = 0.5f))
                    }
                }
            }
            ListVerticalScrollbar(
                listState = listState,
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
            )
        }
    }
}

@Composable
private fun TradeNavRow(p: ClosedPosition, symbol: String, detail: String, selected: Boolean, onClick: () -> Unit) {
    val pnlColor = if (p.profitLoss >= 0.0) AppTheme.colors.profit else AppTheme.colors.loss
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (selected) AppTheme.colors.accent.copy(alpha = 0.12f) else AppTheme.colors.surface)
            .selectable(selected = selected, onClick = onClick)
            .padding(horizontal = Spacing.md, vertical = Spacing.sm),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                p.symbol,
                modifier = Modifier.weight(1f).padding(end = Spacing.xs),
                color = if (selected) AppTheme.colors.accent else AppTheme.colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(signedMoney(p.profitLoss, symbol), color = pnlColor, style = NumberTextStyle)
        }
        Text(
            "${if (classifyTradeType(p) == TradeType.DAY) "Day" else "Swing"} · $detail",
            color = AppTheme.colors.textMuted,
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

@Composable
internal fun AnalysisNavigation(
    currentIndex: Int,
    count: Int,
    sidebarOpen: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onToggleSidebar: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        AnalysisAction(onPrevious, enabled = count > 1, label = "Previous position") {
            Text("◀", color = if (count > 1) AppTheme.colors.textPrimary else AppTheme.colors.textMuted, style = MaterialTheme.typography.labelSmall)
        }
        Text(
            "${currentIndex + 1} / $count",
            color = AppTheme.colors.textMuted,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
        )
        AnalysisAction(onNext, enabled = count > 1, label = "Next position") {
            Text("▶", color = if (count > 1) AppTheme.colors.textPrimary else AppTheme.colors.textMuted, style = MaterialTheme.typography.labelSmall)
        }
        val label = if (sidebarOpen) "Hide Trades and Notes" else "Show Trades and Notes"
        AnalysisAction(onToggleSidebar, Modifier.semantics { contentDescription = label }, label = label) {
            Text(if (sidebarOpen) "»" else "«", style = MaterialTheme.typography.titleMedium, color = AppTheme.colors.textMuted)
        }
    }
}
