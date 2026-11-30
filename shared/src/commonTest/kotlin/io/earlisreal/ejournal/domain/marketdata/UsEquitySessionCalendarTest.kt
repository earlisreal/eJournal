package io.earlisreal.ejournal.domain.marketdata

import io.earlisreal.ejournal.domain.analytics.marketClock
import io.earlisreal.ejournal.domain.model.Market
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.toLocalDateTime
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

class UsEquitySessionCalendarTest {
    @Test
    fun `ordinary trading day shades only pre-market and post-market`() {
        assertSession(
            "2026-07-02",
            tinted = listOf("04:00:00", "09:29:50", "16:00:00", "19:59:50"),
            plain = listOf("03:59:50", "09:30:00", "13:00:00", "15:59:50", "20:00:00", "21:00:00"),
        )
    }

    @Test
    fun `published early closes start and end the post-market band earlier`() {
        for (date in listOf("2016-11-25", "2026-11-27", "2028-07-03")) {
            assertSession(
                date,
                tinted = listOf("04:00:00", "13:00:00", "16:59:50"),
                plain = listOf("09:30:00", "12:59:50", "17:00:00"),
            )
        }
    }

    @Test
    fun `weekends holidays exceptional closures and dates outside coverage are untinted`() {
        for (date in listOf("2015-12-31", "2018-12-05", "2025-01-09", "2026-11-26", "2026-11-28", "2029-01-02")) {
            assertFalse(isUsEquityExtendedHours(LocalDateTime.parse("${date}T08:00:00")), date)
            assertFalse(isUsEquityExtendedHours(LocalDateTime.parse("${date}T16:30:00")), date)
        }
    }

    @Test
    fun `the New York open stays at 0930 across daylight saving time`() {
        val eastern = marketClock(Market.US_STOCKS)
        assertTrue(isUsEquityExtendedHours(Instant.parse("2026-03-06T14:29:50Z").toLocalDateTime(eastern)))
        assertFalse(isUsEquityExtendedHours(Instant.parse("2026-03-06T14:30:00Z").toLocalDateTime(eastern)))
        assertTrue(isUsEquityExtendedHours(Instant.parse("2026-03-09T13:29:50Z").toLocalDateTime(eastern)))
        assertFalse(isUsEquityExtendedHours(Instant.parse("2026-03-09T13:30:00Z").toLocalDateTime(eastern)))
    }

    private fun assertSession(date: String, tinted: List<String>, plain: List<String>) {
        for (time in tinted) {
            val timestamp = "${date}T$time"
            assertTrue(isUsEquityExtendedHours(LocalDateTime.parse(timestamp)), timestamp)
        }
        for (time in plain) {
            val timestamp = "${date}T$time"
            assertFalse(isUsEquityExtendedHours(LocalDateTime.parse(timestamp)), timestamp)
        }
    }
}
