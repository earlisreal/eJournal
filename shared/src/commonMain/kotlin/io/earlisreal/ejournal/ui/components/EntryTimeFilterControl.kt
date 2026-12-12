package io.earlisreal.ejournal.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import io.earlisreal.ejournal.domain.analytics.EntryTimeFilter
import io.earlisreal.ejournal.domain.analytics.EntryTimeRange
import io.earlisreal.ejournal.ui.theme.AppTheme
import kotlinx.datetime.LocalTime
import kotlinx.datetime.format.char

private val entryTimeFormat = LocalTime.Format {
    hour()
    char(':')
    minute()
}

@Composable
fun EntryTimeFilterControl(
    filter: EntryTimeFilter,
    enabled: Boolean,
    onChange: (EntryTimeFilter) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(enabled) { if (!enabled) open = false }
    val label = when (filter) {
        is EntryTimeFilter.Preset -> filter.label
        is EntryTimeFilter.Custom -> "${filter.range.start}–${filter.range.end}"
    }
    Pill(
        text = "▾ Entry time · $label",
        modifier = Modifier.clickable(enabled = enabled, role = Role.Button, onClickLabel = "Choose entry time") {
            open = true
        },
    )
    if (open && enabled) {
        EntryTimeDialog(
            filter = filter,
            onDismiss = { open = false },
            onApply = { selection ->
                onChange(selection)
                open = false
            },
        )
    }
}

@Composable
private fun EntryTimeDialog(
    filter: EntryTimeFilter,
    onDismiss: () -> Unit,
    onApply: (EntryTimeFilter) -> Unit,
) {
    var preset by remember { mutableStateOf(filter as? EntryTimeFilter.Preset) }
    var startText by remember { mutableStateOf(filter.range?.start?.toString().orEmpty()) }
    var endText by remember { mutableStateOf(filter.range?.end?.toString().orEmpty()) }
    val start = entryTimeFormat.parseOrNull(startText)
    val end = entryTimeFormat.parseOrNull(endText)
    val custom = if (start != null && end != null && start != end) {
        EntryTimeFilter.Custom(EntryTimeRange(start, end))
    } else null
    val selection = preset ?: custom

    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = MaterialTheme.shapes.extraLarge, color = AppTheme.colors.surface) {
            Column(Modifier.width(460.dp).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Entry time (ET)", style = MaterialTheme.typography.titleMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (option in EntryTimeFilter.Preset.entries) {
                        FilterChip(
                            selected = preset == option,
                            onClick = {
                                preset = option
                                startText = option.range?.start?.toString().orEmpty()
                                endText = option.range?.end?.toString().orEmpty()
                            },
                            label = { Text(option.label) },
                        )
                    }
                    FilterChip(selected = preset == null, onClick = { preset = null }, label = { Text("Custom") })
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = startText,
                        onValueChange = {
                            startText = it
                            preset = null
                        },
                        label = { Text("Start (HH:mm)") },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        isError = startText.isNotEmpty() && start == null,
                    )
                    OutlinedTextField(
                        value = endText,
                        onValueChange = {
                            endText = it
                            preset = null
                        },
                        label = { Text("End (HH:mm)") },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        isError = endText.isNotEmpty() && end == null,
                    )
                }
                if (start != null && start == end) {
                    Text("Choose different start and end times.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                } else if (start != null && end != null && end < start) {
                    Text("Ends the next day.", style = MaterialTheme.typography.bodySmall)
                }
                Text(
                    "A time window requires a verified opening fill. All times includes Positions with missing entry times.",
                    color = AppTheme.colors.textMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    AppTextButton("Cancel", onClick = onDismiss)
                    AppPrimaryButton("Apply", enabled = selection != null, onClick = { selection?.let(onApply) })
                }
            }
        }
    }
}
