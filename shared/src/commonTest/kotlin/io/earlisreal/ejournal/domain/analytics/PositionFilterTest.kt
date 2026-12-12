package io.earlisreal.ejournal.domain.analytics

import io.earlisreal.ejournal.domain.model.Action
import io.earlisreal.ejournal.domain.model.ClosedPosition
import io.earlisreal.ejournal.domain.model.Transaction
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class PositionFilterTest {

    private fun pos(symbol: String, entry: String, exit: String) = ClosedPosition(
        symbol = symbol,
        entryDatetime = LocalDateTime.parse(entry),
        exitDatetime = LocalDateTime.parse(exit),
        averageEntryPrice = 10.0, averageExitPrice = 11.0,
        shares = 100.0, fees = 1.0, profitLoss = 99.0,
    )

    private val day = pos("AAPL", "2024-03-11T09:00", "2024-03-11T15:00")
    private val swing = pos("BDO", "2024-03-02T09:00", "2024-03-20T15:00")
    private val all = listOf(day, swing)

    @Test
    fun rangeFiltersByExitDateInclusive() {
        val r = DateRange(LocalDate(2024, 3, 11), LocalDate(2024, 3, 11))
        assertEquals(listOf(day), filterPositions(all, r, Segment.ALL))
    }

    @Test
    fun nullBoundsMeanUnbounded() {
        assertEquals(all, filterPositions(all, DateRange(null, null), Segment.ALL))
    }

    @Test
    fun segmentDayKeepsOnlyDayTrades() {
        assertEquals(listOf(day), filterPositions(all, DateRange(null, null), Segment.DAY))
    }

    @Test
    fun segmentSwingKeepsOnlySwings() {
        assertEquals(listOf(swing), filterPositions(all, DateRange(null, null), Segment.SWING))
    }

    @Test
    fun rangeAndSegmentCombine() {
        val r = DateRange(LocalDate(2024, 3, 1), LocalDate(2024, 3, 15))
        assertEquals(emptyList<ClosedPosition>(), filterPositions(all, r, Segment.SWING))
    }

    @Test
    fun overnightUsesVerifiedOpeningTimeAndWrapsAtMidnight() {
        val beforeStart = withOpeningFill("Before", "2024-03-11T23:59:59Z")
        val evening = withOpeningFill("Evening", "2024-03-12T00:00:00Z")
        val morning = withOpeningFill("Morning", "2024-03-12T07:59:59Z")
        val end = withOpeningFill("End", "2024-03-12T08:00:00Z")
        val unverified = day.copy(entryDatetime = LocalDateTime.parse("2024-03-11T00:00"))
        val positions = listOf(beforeStart, evening, morning, end, unverified)
        val result = filterPositions(positions, DateRange(null, null), Segment.ALL, EntryTimeFilter.Preset.OVERNIGHT)
        assertEquals(listOf(evening, morning), result)
        assertEquals(positions, filterPositions(positions, DateRange(null, null), Segment.ALL))
    }

    @Test
    fun rthUsesNewYorkTimeAcrossDaylightSavingAndOnHalfDays() {
        val winterOpen = withOpeningFill("Winter", "2024-03-08T14:30:00Z")
        val summerOpen = withOpeningFill("Summer", "2024-03-11T13:30:00Z")
        val halfDayAfternoon = withOpeningFill("Half day", "2024-11-29T19:00:00Z")
        val boundary = withOpeningFill("Boundary", "2024-03-11T20:00:00Z")
        val missingOpeningTime = summerOpen.copy(transactions = listOf(
            summerOpen.transactions.single().copy(verifiedExecutionInstant = null),
            summerOpen.transactions.single().copy(id = 2),
        ))
        val positions = listOf(winterOpen, summerOpen, halfDayAfternoon, boundary, missingOpeningTime)
        val date = LocalDate(2024, 3, 11)

        assertEquals(
            listOf(winterOpen, summerOpen, halfDayAfternoon),
            filterPositions(positions, DateRange(date, date), Segment.DAY, EntryTimeFilter.Preset.RTH),
        )
        assertEquals(
            listOf(boundary),
            filterPositions(positions, DateRange(null, null), Segment.ALL, EntryTimeFilter.Preset.POST_MARKET),
        )
    }

    private fun withOpeningFill(symbol: String, execution: String) = day.copy(
        symbol = symbol,
        transactions = listOf(
            Transaction(
                id = 1, portfolioId = 1, symbol = symbol, action = Action.BUY, price = 10.0, shares = 100.0, fees = 0.0,
                datetime = day.entryDatetime, externalId = symbol, verifiedExecutionInstant = Instant.parse(execution),
            ),
        ),
    )
}
