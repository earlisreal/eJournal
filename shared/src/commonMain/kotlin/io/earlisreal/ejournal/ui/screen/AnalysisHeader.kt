package io.earlisreal.ejournal.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Print
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.earlisreal.ejournal.domain.marketdata.ChartTimeframe
import io.earlisreal.ejournal.domain.model.ClosedPosition
import io.earlisreal.ejournal.domain.model.Tag
import io.earlisreal.ejournal.domain.model.TradeDirection
import io.earlisreal.ejournal.ui.components.AnalysisAction
import io.earlisreal.ejournal.ui.components.AnalysisActionHorizontalPadding
import io.earlisreal.ejournal.ui.components.AnalysisActionMinWidth
import io.earlisreal.ejournal.ui.components.LocalAnalysisMeasureOnly
import io.earlisreal.ejournal.ui.components.ShareQuantityText
import io.earlisreal.ejournal.ui.components.TagChip
import io.earlisreal.ejournal.ui.components.TagEditorMenu
import io.earlisreal.ejournal.ui.components.longDate
import io.earlisreal.ejournal.ui.components.shortDate
import io.earlisreal.ejournal.ui.components.signedMoney
import io.earlisreal.ejournal.ui.shell.Destination
import io.earlisreal.ejournal.ui.theme.AppTheme
import io.earlisreal.ejournal.ui.theme.ControlShape
import io.earlisreal.ejournal.ui.theme.NumberTextStyle
import io.earlisreal.ejournal.ui.theme.Spacing
import io.earlisreal.ejournal.ui.viewmodel.AnalysisLayout
import io.earlisreal.ejournal.ui.viewmodel.AnalysisState
import io.earlisreal.ejournal.ui.viewmodel.SWING_TIMEFRAMES

/** Measure the actual labels, including the pager when it lives in the main column. */
@Composable
internal fun AnalysisHeader(
    hasTagsEditor: Boolean,
    identity: @Composable (compact: Boolean) -> Unit,
    tags: @Composable (compact: Boolean) -> Unit,
    tools: @Composable (compact: Boolean, printInMenu: Boolean) -> Unit,
    navigation: (@Composable () -> Unit)?,
) {
    val tagStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold)
    val textMeasurer = rememberTextMeasurer()
    SubcomposeLayout(
        Modifier.fillMaxWidth().background(AppTheme.colors.surfaceElevated)
            .padding(horizontal = Spacing.md, vertical = Spacing.xs),
    ) { constraints ->
        val width = constraints.maxWidth
        val gap = Spacing.sm.roundToPx()
        val tagWidth = if (hasTagsEditor) tagButtonWidth(textMeasurer, tagStyle) else 0
        fun measure(slot: String, maxWidth: Int = Constraints.Infinity, content: @Composable () -> Unit) =
            subcompose(slot, content).single().measure(Constraints(maxWidth = maxWidth))

        val pager = navigation?.let { measure("navigation", width, it) }
        val pagerSpace = pager?.let { it.width + gap } ?: 0
        // Width probes always stay unplaced. Visible controls get their own slots so
        // their open menus are disposed when the header switches layouts.
        val compactTools by lazy { measure("tools-probe-compact") { HeaderProbe { tools(true, false) } } }
        fun oneRow(compact: Boolean): HeaderRow? {
            val detailsProbe = measure("identity-probe-$compact") { HeaderProbe { identity(compact) } }
            val toolsProbe = if (compact) compactTools
            else measure("tools-probe-full") { HeaderProbe { tools(false, false) } }
            val space = width - detailsProbe.width - toolsProbe.width - pagerSpace - gap
            if (space < if (hasTagsEditor) tagWidth + gap else 0) return null
            val tagGroup = if (hasTagsEditor) measure("tags-$compact", space - gap) { tags(compact) } else null
            val details = measure("identity-$compact") { identity(compact) }
            val actions = measure("tools-$compact") { tools(compact, false) }
            return HeaderRow(details, tagGroup, actions)
        }

        val row = oneRow(false) ?: oneRow(true)
        if (row != null) {
            val (details, tagGroup, actions) = row
            val height = maxOf(details.height, tagGroup?.height ?: 0, actions.height, pager?.height ?: 0)
            layout(width, height) {
                details.placeRelative(0, (height - details.height) / 2)
                tagGroup?.placeRelative(details.width + gap, (height - tagGroup.height) / 2)
                actions.placeRelative(width - pagerSpace - actions.width, (height - actions.height) / 2)
                pager?.placeRelative(width - pager.width, (height - pager.height) / 2)
            }
        } else {
            val details = measure("stacked-identity", (width - pagerSpace).coerceAtLeast(0)) { identity(true) }
            val toolbarWidth = (width - if (hasTagsEditor) tagWidth + gap else 0).coerceAtLeast(0)
            val useMore = compactTools.width > toolbarWidth
            val actions = measure("stacked-tools-$useMore", toolbarWidth) { tools(true, useMore) }
            val tagGroup = if (hasTagsEditor) {
                measure("stacked-tags", (width - actions.width - gap).coerceAtLeast(0)) { tags(false) }
            } else null
            val topHeight = maxOf(details.height, pager?.height ?: 0)
            val lowerHeight = maxOf(tagGroup?.height ?: 0, actions.height)
            layout(width, topHeight + lowerHeight) {
                details.placeRelative(0, (topHeight - details.height) / 2)
                pager?.placeRelative(width - pager.width, (topHeight - pager.height) / 2)
                tagGroup?.placeRelative(0, topHeight + (lowerHeight - tagGroup.height) / 2)
                actions.placeRelative(width - actions.width, topHeight + (lowerHeight - actions.height) / 2)
            }
        }
    }
}

private data class HeaderRow(val details: Placeable, val tags: Placeable?, val actions: Placeable)

@Composable
private fun HeaderProbe(content: @Composable () -> Unit) {
    Box(Modifier.clearAndSetSemantics { hideFromAccessibility() }) {
        CompositionLocalProvider(LocalAnalysisMeasureOnly provides true, content = content)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AnalysisIdentity(
    position: ClosedPosition?,
    isDay: Boolean,
    currency: String,
    compact: Boolean,
    source: Destination?,
    onBack: (() -> Unit)?,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        if (source != null && onBack != null) {
            AnalysisAction(onBack, label = "Back to ${source.label}") {
                Text(if (compact) "←" else "← ${source.label}", color = AppTheme.colors.accent, style = MaterialTheme.typography.labelSmall)
            }
        }
        if (position != null) {
            val cost = position.averageEntryPrice * position.shares
            val percent = if (cost == 0.0) 0.0 else position.profitLoss / cost * 100.0
            val percentLabel = "%+.1f%%".format(percent)
            val pnlColor = if (position.profitLoss >= 0) AppTheme.colors.profit else AppTheme.colors.loss
            Text(position.symbol, color = AppTheme.colors.textPrimary, style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold)
            Text("${signedMoney(position.profitLoss, currency)} ($percentLabel)", color = pnlColor,
                style = NumberTextStyle, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            val side = if (position.direction == TradeDirection.SHORT) "Short" else "Long"
            val date = position.entryDatetime.date
            val dateLabel = if (compact) "${shortDate(date)}, ${date.year}" else longDate(date)
            ShareQuantityText(
                position.shares, MaterialTheme.typography.bodySmall, AppTheme.colors.textMuted,
                prefix = "$side · ${if (isDay) "Day" else "Swing"} · ", suffix = " sh · $dateLabel",
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AnalysisChartTools(
    state: AnalysisState,
    isDay: Boolean,
    compact: Boolean,
    printInMenu: Boolean,
    onLayoutChange: (AnalysisLayout) -> Unit,
    onTimeframeChange: (ChartTimeframe?) -> Unit,
    onReset: () -> Unit,
    onVwapToggle: () -> Unit,
    printEnabled: Boolean,
    onPrint: (() -> Unit)?,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        val measureOnly = LocalAnalysisMeasureOnly.current
        AnalysisLayoutPicker(state, isDay, compact, onLayoutChange)
        val singlePane = state.panes.firstOrNull()?.takeIf { state.layout == AnalysisLayout.SINGLE }
        if (singlePane != null) {
            AnalysisTimeframePicker(state, singlePane, 0, isDay, onTimeframeChange)
            if (!printInMenu) AnalysisResetButton(singlePane, 0, onReset)
        }
        if (state.panes.any { it.timeframe !in SWING_TIMEFRAMES }) {
            Text(
                "VWAP",
                modifier = Modifier.clip(ControlShape)
                    .background(if (state.vwapEnabled) MaterialTheme.colorScheme.secondaryContainer else AppTheme.colors.surface)
                    .then(if (measureOnly) Modifier else Modifier.toggleable(
                        value = state.vwapEnabled, role = Role.Checkbox, onValueChange = { onVwapToggle() },
                    ))
                    .padding(horizontal = 7.dp, vertical = 6.dp),
                color = if (state.vwapEnabled) MaterialTheme.colorScheme.onSecondaryContainer else AppTheme.colors.textMuted,
                style = MaterialTheme.typography.labelMedium,
            )
        }
        if (printInMenu && (onPrint != null || singlePane != null)) {
            var expanded by remember { mutableStateOf(false) }
            Box {
                AnalysisAction({ expanded = true }, label = "More chart actions") {
                    Icon(Icons.Outlined.MoreHoriz, contentDescription = "More chart actions", modifier = Modifier.size(18.dp))
                }
                DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                    if (singlePane != null) {
                        DropdownMenuItem(
                            text = { Text("Reset chart") },
                            enabled = singlePane.canReset,
                            onClick = { expanded = false; onReset() },
                        )
                    }
                    if (onPrint != null) {
                        DropdownMenuItem(
                            text = { Text("Print chart…") },
                            enabled = printEnabled,
                            onClick = { expanded = false; onPrint() },
                        )
                    }
                }
            }
        } else if (onPrint != null) {
            AnalysisAction(onPrint, enabled = printEnabled, label = "Print chart…") {
                Icon(
                    Icons.Outlined.Print, contentDescription = "Print chart…", modifier = Modifier.size(18.dp),
                    tint = if (printEnabled) AppTheme.colors.accent else AppTheme.colors.textMuted,
                )
            }
        }
    }
}

private fun Density.tagButtonWidth(measurer: TextMeasurer, style: TextStyle) = maxOf(
    AnalysisActionMinWidth.roundToPx(),
    measurer.measure("Tags (99+)", style, maxLines = 1).size.width + 2 * AnalysisActionHorizontalPadding.roundToPx(),
)

private fun tagMenuLabel(count: Int) = when {
    count == 0 -> "+ Tag"
    count > 99 -> "Tags (99+)"
    else -> "Tags ($count)"
}

@Composable
internal fun AnalysisTags(
    positionId: Long,
    tags: List<Tag>,
    allTags: List<Tag>,
    compact: Boolean,
    onToggle: (Tag) -> Unit,
    onCreate: (String) -> Unit,
    onManage: () -> Unit,
) {
    var expanded by remember(positionId) { mutableStateOf(false) }
    val style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold)
    val textMeasurer = rememberTextMeasurer()
    SubcomposeLayout { constraints ->
        val gap = Spacing.xs.roundToPx()
        val reserve = tagButtonWidth(textMeasurer, style)
        val chips = mutableListOf<Placeable>()
        var chipWidth = 0
        if (!compact) {
            for (tag in tags) {
                val chip = subcompose(tag.id) { TagChip(tag, onRemove = { onToggle(tag) }) }
                    .single().measure(Constraints())
                if (chipWidth + chip.width + gap + reserve > constraints.maxWidth) continue
                chips += chip
                chipWidth += chip.width + gap
            }
        }
        val hidden = tags.size - chips.size
        val label = when {
            chips.isEmpty() -> tagMenuLabel(tags.size)
            hidden > 99 -> "99+ more"
            hidden > 0 -> "+$hidden"
            else -> "+ Tag"
        }
        val menu = subcompose("editor") {
            Box {
                AnalysisAction(
                    { expanded = true },
                    Modifier.semantics { contentDescription = "Edit Tags, ${tags.size} assigned" },
                    label = "Edit Tags",
                ) {
                    Text(label, color = AppTheme.colors.accent, style = style, maxLines = 1)
                }
                TagEditorMenu(
                    expanded, allTags, tags.mapTo(mutableSetOf()) { it.id },
                    onToggle, onCreate, { expanded = false; onManage() }, { expanded = false },
                )
            }
        }.single().measure(Constraints(maxWidth = (constraints.maxWidth - chipWidth).coerceAtLeast(0)))
        val height = maxOf(chips.maxOfOrNull { it.height } ?: 0, menu.height)
        layout(chipWidth + menu.width, height) {
            var x = 0
            chips.forEach { chip ->
                chip.placeRelative(x, (height - chip.height) / 2)
                x += chip.width + gap
            }
            menu.placeRelative(x, (height - menu.height) / 2)
        }
    }
}
