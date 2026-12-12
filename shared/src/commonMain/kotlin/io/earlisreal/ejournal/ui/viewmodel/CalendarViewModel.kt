package io.earlisreal.ejournal.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.earlisreal.ejournal.domain.PositionTagService
import io.earlisreal.ejournal.domain.analytics.CalendarEntry
import io.earlisreal.ejournal.domain.analytics.calendarEntries
import io.earlisreal.ejournal.domain.analytics.DateRange
import io.earlisreal.ejournal.domain.analytics.DaySummary
import io.earlisreal.ejournal.domain.analytics.EntryTimeFilter
import io.earlisreal.ejournal.domain.analytics.Segment
import io.earlisreal.ejournal.domain.analytics.TagMatch
import io.earlisreal.ejournal.domain.analytics.dailySummaries
import io.earlisreal.ejournal.domain.analytics.filterByTags
import io.earlisreal.ejournal.domain.analytics.filterPositions
import io.earlisreal.ejournal.domain.analytics.monthGrid
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.number
import kotlinx.datetime.plus

data class CalendarState(
    val year: Int,
    val month: Int,
    val grid: List<LocalDate> = emptyList(),
    val summaries: Map<LocalDate, DaySummary> = emptyMap(),
    val entriesByDay: Map<LocalDate, List<CalendarEntry>> = emptyMap(),
    val monthTotal: Double = 0.0,
    val selectedDate: LocalDate? = null,
    val selectedWeekStart: LocalDate? = null,
    val loading: Boolean = false,
    val availableYears: List<Int> = emptyList(),
    val canGoPrevious: Boolean = false,
    val canGoNext: Boolean = false,
)

/**
 * Loads the filtered realization history, then displays one month at a time.
 * Month navigation just re-slices the loaded data — no reload — since daily summaries cover all dates.
 */
class CalendarViewModel(
    private val positionTags: PositionTagService,
    initialYear: Int,
    initialMonth: Int,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    private data class LoadKey(val portfolioId: Long?, val segment: Segment, val tagIds: Set<Long>, val tagMatch: TagMatch)

    private val _state = MutableStateFlow(
        CalendarState(year = initialYear, month = initialMonth, grid = monthGrid(initialYear, initialMonth))
    )
    val state: StateFlow<CalendarState> = _state.asStateFlow()

    private var loadJob: Job? = null
    /**
     * The dataset currently displayed. Re-entering the calendar (e.g. coming back from Analysis)
     * re-runs [load] with the same key — we then keep the browsed month instead of snapping to the
     * latest. A genuine change (portfolio/segment switch, first load) snaps to the latest month.
     */
    private var loadedKey: LoadKey? = null
    private var loadedEntryTime: EntryTimeFilter = EntryTimeFilter.Preset.ALL_TIMES
    private var navigationDates: Set<LocalDate> = emptySet()

    fun load(
        portfolioId: Long?,
        segment: Segment,
        selectedTagIds: Set<Long> = emptySet(),
        tagMatch: TagMatch = TagMatch.ANY,
        entryTime: EntryTimeFilter = EntryTimeFilter.Preset.ALL_TIMES,
    ) {
        loadJob?.cancel()
        if (portfolioId == null) {
            loadedKey = null
            navigationDates = emptySet()
            _state.value = _state.value.copy(
                summaries = emptyMap(), entriesByDay = emptyMap(), monthTotal = 0.0, loading = false,
                selectedDate = null, selectedWeekStart = null, availableYears = emptyList(),
                canGoPrevious = false, canGoNext = false,
            )
            return
        }
        val key = LoadKey(portfolioId, segment, selectedTagIds, tagMatch)
        val snapToLatest = key != loadedKey
        val timeChanged = !snapToLatest && entryTime != loadedEntryTime
        _state.value = _state.value.copy(loading = true)
        loadJob = viewModelScope.launch(dispatcher) {
            val positions = filterByTags(
                filterPositions(positionTags.forPortfolio(portfolioId), DateRange(null, null), segment),
                selectedTagIds,
                tagMatch,
            )
            val allEntries = calendarEntries(positions)
            val dates = allEntries.mapTo(mutableSetOf()) { it.date }
            val entries = if (entryTime.range == null) allEntries else allEntries.filter { entryTime.matches(it.position) }
            val summaries = dailySummaries(entries)
            val entriesByDay = entries.groupBy { it.date }
            val availableYears = dates.map { it.year }.distinct().sorted()
            withContext(Dispatchers.Main.immediate) {
                val current = _state.value
                val latestDate = if (snapToLatest) dates.maxOrNull() else null
                val year = latestDate?.year ?: current.year
                val month = latestDate?.month?.number ?: current.month
                val keepSelection = !snapToLatest && (timeChanged || entriesByDay == current.entriesByDay)
                navigationDates = dates
                loadedKey = key
                loadedEntryTime = entryTime
                _state.value = current.copy(
                    year              = year,
                    month             = month,
                    grid              = monthGrid(year, month),
                    summaries         = summaries,
                    entriesByDay      = entriesByDay,
                    monthTotal        = monthTotal(summaries, year, month),
                    loading           = false,
                    availableYears    = availableYears,
                    selectedDate      = current.selectedDate.takeIf { keepSelection },
                    selectedWeekStart = current.selectedWeekStart.takeIf { keepSelection },
                    canGoPrevious     = canGoPreviousMonth(dates, year, month),
                    canGoNext         = canGoNextMonth(dates, year, month),
                )
            }
        }
    }

    fun previousMonth() { if (_state.value.canGoPrevious) shiftMonth(-1) }
    fun nextMonth() { if (_state.value.canGoNext) shiftMonth(1) }

    private fun shiftMonth(delta: Int) {
        val shifted = LocalDate(_state.value.year, _state.value.month, 1).plus(delta, DateTimeUnit.MONTH)
        applyMonth(shifted.year, shifted.month.number)
    }

    fun selectDay(date: LocalDate?) {
        if (date == null) {
            _state.value = _state.value.copy(selectedDate = null, selectedWeekStart = null)
            return
        }
        val current = _state.value
        if (date.year != current.year || date.month.number != current.month) {
            applyMonth(date.year, date.month.number)
        }
        _state.value = _state.value.copy(selectedDate = date, selectedWeekStart = null)
    }

    fun selectWeek(weekStart: LocalDate) {
        _state.value = _state.value.copy(selectedDate = null, selectedWeekStart = weekStart)
    }

    /** Returns daily exit rows on the seven dates beginning at the selected Monday. */
    fun entriesForWeek(weekStart: LocalDate): List<CalendarEntry> =
        (0 until 7)
            .flatMap { offset -> _state.value.entriesByDay[weekStart.plus(offset, DateTimeUnit.DAY)].orEmpty() }
            .sortedBy { it.exitDatetime }

    fun jumpToMonth(year: Int, month: Int) = applyMonth(year, month)

    private fun applyMonth(year: Int, month: Int) {
        val s = _state.value
        _state.value = s.copy(
            year          = year,
            month         = month,
            grid          = monthGrid(year, month),
            monthTotal    = monthTotal(s.summaries, year, month),
            selectedDate  = null,
            selectedWeekStart = null,
            canGoPrevious = canGoPreviousMonth(navigationDates, year, month),
            canGoNext     = canGoNextMonth(navigationDates, year, month),
        )
    }

    private fun monthTotal(summaries: Map<LocalDate, DaySummary>, year: Int, month: Int): Double =
        summaries.values.filter { it.date.year == year && it.date.month.number == month }.sumOf { it.netPnl }
}

/** Month index for ordering comparisons: contiguous and monotonic across year boundaries. */
internal fun monthIndex(year: Int, month: Int): Int = year * 12 + (month - 1)

/** Earliest..latest month (as [monthIndex]) that has a trade, or null when there are no trades. */
private fun tradeMonthBounds(dates: Set<LocalDate>): IntRange? {
    if (dates.isEmpty()) return null
    val indices = dates.map { monthIndex(it.year, it.month.number) }
    return indices.min()..indices.max()
}

/** Whether stepping back one month stays at or after the earliest month with a trade. */
internal fun canGoPreviousMonth(dates: Set<LocalDate>, year: Int, month: Int): Boolean {
    val bounds = tradeMonthBounds(dates) ?: return false
    return monthIndex(year, month) > bounds.first
}

/** Whether stepping forward one month stays at or before the latest month with a trade. */
internal fun canGoNextMonth(dates: Set<LocalDate>, year: Int, month: Int): Boolean {
    val bounds = tradeMonthBounds(dates) ?: return false
    return monthIndex(year, month) < bounds.last
}
