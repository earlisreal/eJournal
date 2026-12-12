package io.earlisreal.ejournal.ui.shell

import io.earlisreal.ejournal.domain.analytics.DateRange
import io.earlisreal.ejournal.domain.analytics.EntryTimeFilter
import io.earlisreal.ejournal.domain.analytics.Segment
import io.earlisreal.ejournal.domain.analytics.TagMatch
import io.earlisreal.ejournal.domain.model.Portfolio

/** The active Portfolio and its resolved filters, shared by the screens. */
data class FilterState(
    val portfolio: Portfolio?,
    val dateRange: DateRange,
    val segment: Segment,
    val selectedTagIds: Set<Long> = emptySet(),
    val tagMatch: TagMatch = TagMatch.ANY,
    val entryTime: EntryTimeFilter = EntryTimeFilter.Preset.ALL_TIMES,
)
