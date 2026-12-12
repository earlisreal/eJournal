package io.earlisreal.ejournal.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import io.earlisreal.ejournal.data.repository.TagRepository
import io.earlisreal.ejournal.domain.analytics.DateRange
import io.earlisreal.ejournal.domain.analytics.DateRangePreset
import io.earlisreal.ejournal.domain.analytics.EntryTimeFilter
import io.earlisreal.ejournal.domain.analytics.Segment
import io.earlisreal.ejournal.domain.analytics.TagMatch
import io.earlisreal.ejournal.domain.model.Portfolio
import io.earlisreal.ejournal.ui.components.DateRangeFilter
import io.earlisreal.ejournal.ui.components.EntryTimeFilterControl
import io.earlisreal.ejournal.ui.components.PortfolioSwitcher
import io.earlisreal.ejournal.ui.components.SegmentToggle
import io.earlisreal.ejournal.ui.components.TagFilterControl
import io.earlisreal.ejournal.ui.theme.AppTheme
import io.earlisreal.ejournal.ui.theme.Spacing

@Composable
fun TopBar(
    portfolios: List<Portfolio>,
    selectedPortfolio: Portfolio?,
    enabled: Boolean,
    onSelectPortfolio: (Portfolio) -> Unit,
    preset: DateRangePreset,
    customRange: DateRange?,
    onDateChange: (DateRangePreset, DateRange?) -> Unit,
    segment: Segment,
    onSegmentChange: (Segment) -> Unit,
    showDateFilter: Boolean,
    onManagePortfolios: () -> Unit,
    tagRepository: TagRepository,
    selectedTagIds: Set<Long>,
    tagMatch: TagMatch,
    onToggleTagFilter: (Long) -> Unit,
    onSetTagMatch: (TagMatch) -> Unit,
    onClearTagFilter: () -> Unit,
    showTagFilter: Boolean,
    entryTime: EntryTimeFilter,
    onEntryTimeChange: (EntryTimeFilter) -> Unit,
    showEntryTimeFilter: Boolean,
    modifier: Modifier = Modifier,
) {
    val surfaceColor = AppTheme.colors.surface
    val borderColor = AppTheme.colors.border
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .background(surfaceColor)
            .drawBehind {
                drawLine(borderColor, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
            }
            .padding(horizontal = Spacing.lg),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        key(selectedPortfolio?.id) {
            PortfolioSwitcher(
                portfolios = portfolios,
                selected = selectedPortfolio,
                enabled = enabled,
                onSelect = onSelectPortfolio,
                onManage = onManagePortfolios,
            )
        }
        if (showDateFilter) {
            key(selectedPortfolio?.id) {
                DateRangeFilter(preset = preset, customRange = customRange, onChange = onDateChange, enabled = enabled)
            }
        }
        if (showEntryTimeFilter) {
            key(selectedPortfolio?.id) {
                EntryTimeFilterControl(entryTime, enabled, onEntryTimeChange)
            }
        }
        if (showDateFilter || showEntryTimeFilter) Spacer(Modifier.width(Spacing.lg))
        SegmentToggle(segment = segment, onSegmentChange = onSegmentChange, enabled = enabled)
        if (showTagFilter && selectedPortfolio != null) {
            Spacer(Modifier.width(Spacing.md))
            key(selectedPortfolio.id) {
                TagFilterControl(
                    tagRepository = tagRepository,
                    enabled = enabled,
                    portfolioId = selectedPortfolio.id,
                    selectedTagIds = selectedTagIds,
                    tagMatch = tagMatch,
                    onToggleTag = onToggleTagFilter,
                    onSetMatch = onSetTagMatch,
                    onClear = onClearTagFilter,
                )
            }
        }
    }
}
