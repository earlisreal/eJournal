package io.earlisreal.ejournal.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import io.earlisreal.ejournal.domain.analytics.verifiedHoldSeconds
import io.earlisreal.ejournal.domain.model.ClosedPosition
import io.earlisreal.ejournal.ui.components.AnalysisAction
import io.earlisreal.ejournal.ui.components.PositionTransactionsTable
import io.earlisreal.ejournal.ui.components.formatClock
import io.earlisreal.ejournal.ui.components.formatHeldDuration
import io.earlisreal.ejournal.ui.components.formatPriceDifference
import io.earlisreal.ejournal.ui.theme.AppTheme
import io.earlisreal.ejournal.ui.theme.NumberTextStyle
import io.earlisreal.ejournal.ui.theme.Spacing
import io.earlisreal.ejournal.ui.theme.priceDifferenceColor

@Composable
internal fun AnalysisFills(
    position: ClosedPosition,
    currency: String,
    isDay: Boolean,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().background(AppTheme.colors.surfaceElevated)) {
        FillsSummary(position, isDay, expanded, onToggle)
        if (expanded && position.transactions.isNotEmpty()) {
            PositionTransactionsTable(
                position, currency,
                Modifier.fillMaxWidth().padding(horizontal = Spacing.md, vertical = Spacing.xs),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FillsSummary(position: ClosedPosition, isDay: Boolean, expanded: Boolean, onToggle: () -> Unit) {
    SubcomposeLayout(Modifier.fillMaxWidth().padding(horizontal = Spacing.md)) { constraints ->
        val width = constraints.maxWidth
        val gap = Spacing.md.roundToPx()
        val primary = subcompose("primary") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.md), itemVerticalAlignment = Alignment.CenterVertically) {
                if (position.transactions.isNotEmpty()) {
                    AnalysisAction(
                        onToggle,
                        Modifier.semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" },
                        label = if (expanded) "Hide fills" else "Show fills",
                    ) {
                        val arrow = if (expanded) "▾" else "▸"
                        Text("$arrow Fills (${position.transactions.size})", color = AppTheme.colors.accent,
                            style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    }
                }
                FillStat("Avg entry", "%.2f".format(position.averageEntryPrice))
                FillStat("Avg exit", "%.2f".format(position.averageExitPrice))
                FillStat("Hold", position.verifiedHoldSeconds()?.let { formatHeldDuration(it.toLong(), isDay) } ?: "Unverified")
            }
        }.single().measure(Constraints(maxWidth = width))
        val difference = position.averagePriceDifference
        val secondary: @Composable () -> Unit = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.md), itemVerticalAlignment = Alignment.CenterVertically) {
                FillStat("Avg diff", formatPriceDifference(difference), AppTheme.colors.priceDifferenceColor(difference))
                FillStat("Fees", "%.2f".format(position.fees))
                FillStat("Entry", formatClock(position.entryDatetime))
                FillStat("Exit", formatClock(position.exitDatetime))
            }
        }
        val inline = subcompose("inline", secondary).single().measure(Constraints())
        val fits = primary.width + gap + inline.width <= width
        val below = if (!fits && expanded) subcompose("below", secondary).single().measure(Constraints(maxWidth = width))
        else null
        val rowHeight = maxOf(primary.height, if (fits) inline.height else 0)
        layout(width, rowHeight + (below?.height ?: 0)) {
            primary.placeRelative(0, (rowHeight - primary.height) / 2)
            if (fits) inline.placeRelative(primary.width + gap, (rowHeight - inline.height) / 2)
            below?.placeRelative(0, rowHeight)
        }
    }
}

@Composable
private fun FillStat(label: String, value: String, tint: Color = AppTheme.colors.textPrimary) {
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = AppTheme.colors.textMuted, style = MaterialTheme.typography.labelSmall)
        Text(value, color = tint, style = NumberTextStyle)
    }
}
