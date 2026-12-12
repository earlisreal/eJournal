package io.earlisreal.ejournal.domain.analytics

import io.earlisreal.ejournal.domain.model.ClosedPosition
import io.earlisreal.ejournal.domain.model.Market
import kotlinx.datetime.LocalTime

data class EntryTimeRange(val start: LocalTime, val end: LocalTime) {
    init {
        require(start != end)
    }

    operator fun contains(time: LocalTime): Boolean =
        if (start < end) time in start..<end else time >= start || time < end
}

sealed interface EntryTimeFilter {
    val range: EntryTimeRange?

    enum class Preset(val label: String, override val range: EntryTimeRange? = null) : EntryTimeFilter {
        ALL_TIMES("All times"),
        PRE_MARKET("Pre-market", EntryTimeRange(LocalTime(4, 0), LocalTime(9, 30))),
        RTH("RTH", EntryTimeRange(LocalTime(9, 30), LocalTime(16, 0))),
        POST_MARKET("Post-market", EntryTimeRange(LocalTime(16, 0), LocalTime(20, 0))),
        OVERNIGHT("Overnight", EntryTimeRange(LocalTime(20, 0), LocalTime(4, 0))),
    }

    data class Custom(override val range: EntryTimeRange) : EntryTimeFilter

    fun matches(position: ClosedPosition): Boolean {
        val window = range ?: return true
        if (position.market != Market.US_STOCKS) return true
        return position.verifiedEntryTime()?.time?.let { it in window } == true
    }
}
