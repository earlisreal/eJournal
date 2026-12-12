package io.earlisreal.ejournal.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.earlisreal.ejournal.data.repository.TagRepository
import io.earlisreal.ejournal.domain.PositionTagService
import io.earlisreal.ejournal.domain.analytics.SortColumn
import io.earlisreal.ejournal.domain.analytics.SortDirection
import io.earlisreal.ejournal.domain.analytics.filterByTags
import io.earlisreal.ejournal.domain.analytics.filterPositions
import io.earlisreal.ejournal.domain.analytics.sortPositions
import io.earlisreal.ejournal.domain.model.ClosedPosition
import io.earlisreal.ejournal.domain.model.Tag
import io.earlisreal.ejournal.domain.model.defaultTagColors
import io.earlisreal.ejournal.ui.shell.FilterState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class TradeLogsState(
    val positions: List<ClosedPosition> = emptyList(),
    val allTags: List<Tag> = emptyList(),
    val sortColumn: SortColumn = SortColumn.EXIT,
    val sortDirection: SortDirection = SortDirection.DESC,
    val loading: Boolean = false,
    val filter: FilterState? = null,
    val selectedIds: Set<Long> = emptySet(),
) {
    val selectedPositions: List<ClosedPosition>
        get() = positions.filter { it.openingTransactionId in selectedIds }
}

class TradeLogsViewModel(
    private val positionTags: PositionTagService,
    private val tagRepository: TagRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(TradeLogsState())
    val state: StateFlow<TradeLogsState> = _state.asStateFlow()

    private var filtered: List<ClosedPosition> = emptyList()
    private var loadJob: Job? = null

    fun load(filter: FilterState) {
        loadJob?.cancel()
        val portfolioId = filter.portfolio?.id
        if (_state.value.filter?.portfolio?.id != portfolioId) clearSelection()
        if (portfolioId == null) {
            filtered = emptyList()
            _state.value = _state.value.copy(filter = filter, positions = emptyList(), allTags = emptyList(), loading = false)
            return
        }
        _state.value = _state.value.copy(filter = filter, loading = true)
        loadJob = viewModelScope.launch {
            val (positions, tags) = withContext(Dispatchers.IO) {
                val positions = positionTags.forPortfolio(portfolioId)
                val ranged = filterPositions(positions, filter.dateRange, filter.segment, filter.entryTime)
                filterByTags(ranged, filter.selectedTagIds, filter.tagMatch) to tagRepository.getAll(portfolioId)
            }
            filtered = positions
            val current = _state.value
            _state.value = current.copy(
                positions = sortPositions(filtered, current.sortColumn, current.sortDirection),
                allTags = tags,
                loading = false,
                selectedIds = current.selectedIds.intersect(positions.mapNotNull { it.openingTransactionId }),
            )
        }
    }

    private fun reload() {
        _state.value.filter?.let(::load)
    }

    fun toggleSelection(openingTxId: Long) {
        val current = _state.value
        if (current.loading || current.positions.none { it.openingTransactionId == openingTxId }) return
        val selected = current.selectedIds
        _state.value = current.copy(selectedIds = if (openingTxId in selected) selected - openingTxId else selected + openingTxId)
    }

    fun toggleAllSelections() {
        val current = _state.value
        if (current.loading) return
        val visibleIds = current.positions.mapNotNull { it.openingTransactionId }.toSet()
        _state.value = current.copy(selectedIds = if (current.selectedIds == visibleIds) emptySet() else visibleIds)
    }

    fun clearSelection() {
        _state.value = _state.value.copy(selectedIds = emptySet())
    }

    suspend fun applyTagChanges(portfolioId: Long, openingTxIds: Set<Long>, addTagIds: Set<Long>, removeTagIds: Set<Long>) {
        withContext(Dispatchers.IO) {
            tagRepository.updateAssignments(portfolioId, openingTxIds, addTagIds, removeTagIds)
        }
        if (_state.value.filter?.portfolio?.id == portfolioId) reload()
    }

    fun sortBy(column: SortColumn) {
        val direction = if (_state.value.sortColumn == column && _state.value.sortDirection == SortDirection.DESC)
            SortDirection.ASC else SortDirection.DESC
        _state.value = _state.value.copy(
            sortColumn = column,
            sortDirection = direction,
            positions = sortPositions(filtered, column, direction),
        )
    }

    /** Adds the tag if the position doesn't have it, else removes it; then reloads to reflect the change. */
    fun toggleTag(position: ClosedPosition, tag: Tag) {
        val portfolioId = _state.value.filter?.portfolio?.id ?: return
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                if (position.tags.any { it.id == tag.id }) positionTags.removeTag(portfolioId, position, tag.id)
                else positionTags.addTag(portfolioId, position, tag.id)
            }
            if (_state.value.filter?.portfolio?.id == portfolioId) reload()
        }
    }

    /** Quick-creates a tag (cycling the default palette) and assigns it to the position. */
    fun createAndAssignTag(position: ClosedPosition, name: String) {
        val portfolioId = _state.value.filter?.portfolio?.id ?: return
        val color = defaultTagColors[_state.value.allTags.size % defaultTagColors.size]
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                val id = try {
                    tagRepository.create(portfolioId, name, color)
                } catch (e: Exception) {
                    // Name already exists (case-insensitive) — assign the existing one instead.
                    tagRepository.getAll(portfolioId).firstOrNull { it.name.equals(name, ignoreCase = true) }?.id
                }
                if (id != null) positionTags.addTag(portfolioId, position, id)
            }
            if (_state.value.filter?.portfolio?.id == portfolioId) reload()
        }
    }

    /** Reload after the tag manager changed the vocabulary (rename/recolor/delete). */
    fun onTagsChanged() {
        reload()
    }
}
