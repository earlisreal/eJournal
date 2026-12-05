package io.earlisreal.ejournal.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import io.earlisreal.ejournal.domain.model.Tag
import io.earlisreal.ejournal.ui.theme.AppTheme
import io.earlisreal.ejournal.ui.theme.CardShape
import io.earlisreal.ejournal.ui.theme.Spacing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun BulkTagDialog(
    positionCount: Int,
    tags: List<Tag>,
    onApply: suspend (addTagIds: Set<Long>, removeTagIds: Set<Long>) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var addTagIds by remember { mutableStateOf(emptySet<Long>()) }
    var removeTagIds by remember { mutableStateOf(emptySet<Long>()) }
    var saving by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = { if (!saving) onDismiss() }) {
        Surface(shape = CardShape, color = AppTheme.colors.surface) {
            Column(
                Modifier.width(540.dp).padding(Spacing.xl),
                verticalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                val trades = if (positionCount == 1) "trade" else "trades"
                Text("Edit tags for $positionCount $trades", style = MaterialTheme.typography.headlineSmall)
                if (tags.isEmpty()) {
                    Text("Create a tag in Manage tags to get started.")
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
                        BulkTagChoices("Add", tags, addTagIds, removeTagIds, !saving, Modifier.weight(1f)) { id, checked ->
                            addTagIds = if (checked) addTagIds + id else addTagIds - id
                            saveFailed = false
                        }
                        BulkTagChoices("Remove", tags, removeTagIds, addTagIds, !saving, Modifier.weight(1f)) { id, checked ->
                            removeTagIds = if (checked) removeTagIds + id else removeTagIds - id
                            saveFailed = false
                        }
                    }
                }
                if (saveFailed) {
                    Text("Couldn’t save the tag changes. Try again.", color = MaterialTheme.colorScheme.error)
                }
                Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    AppTextButton("Cancel", onDismiss, enabled = !saving)
                    AppPrimaryButton(
                        text = if (saving) "Applying…" else "Apply",
                        enabled = positionCount > 0 && !saving && (addTagIds.isNotEmpty() || removeTagIds.isNotEmpty()),
                        onClick = {
                            saving = true
                            saveFailed = false
                            scope.launch {
                                try {
                                    onApply(addTagIds, removeTagIds)
                                    onDismiss()
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    saveFailed = true
                                } finally {
                                    saving = false
                                }
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun BulkTagChoices(
    title: String,
    tags: List<Tag>,
    selectedIds: Set<Long>,
    unavailableIds: Set<Long>,
    enabled: Boolean,
    modifier: Modifier,
    onToggle: (Long, Boolean) -> Unit,
) {
    Column(modifier) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 340.dp)) {
            items(tags, key = { it.id }) { tag ->
                val selected = tag.id in selectedIds
                val canToggle = enabled && tag.id !in unavailableIds
                Row(
                    Modifier.fillMaxWidth()
                        .toggleable(selected, enabled = canToggle, role = Role.Checkbox) { onToggle(tag.id, it) }
                        .padding(vertical = Spacing.sm),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(selected, onCheckedChange = null, enabled = canToggle)
                    Text(tag.name, color = if (canToggle) AppTheme.colors.textPrimary else AppTheme.colors.textMuted)
                }
            }
        }
    }
}
