package io.earlisreal.ejournal.domain.marketdata

import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime

/**
 * U.S. equity session shading uses the bar's exchange-local start time. The upper
 * boundary of each session is exclusive, so the 09:30 bar uses the regular background.
 */
internal fun isUsEquityExtendedHours(start: LocalDateTime): Boolean {
    val date = start.date
    if (date.year !in 2016..2028 || date.dayOfWeek == DayOfWeek.SATURDAY ||
        date.dayOfWeek == DayOfWeek.SUNDAY || date in closedDates
    ) return false

    val time = start.time
    return time in preMarketOpen..<regularOpen ||
        if (date in earlyCloseDates) time in earlyClose..<earlyPostMarketClose
        else time in regularClose..<postMarketClose
}

private val preMarketOpen = LocalTime(4, 0)
private val regularOpen = LocalTime(9, 30)
private val regularClose = LocalTime(16, 0)
private val postMarketClose = LocalTime(20, 0)
private val earlyClose = LocalTime(13, 0)
private val earlyPostMarketClose = LocalTime(17, 0)

// Historical exceptions (2016–2025): pandas-market-calendars 5.7.0, NYSE schedule.
// Published dates (2026–2028): https://www.nyse.com/trade/hours-calendars
// Post-market cutoffs follow the main U.S. equity session convention, including on
// half-days: https://www.nasdaqtrader.com/TraderNews.aspx?id=ETA2026-69
private val closedDates = dates(
    """
    2016-01-01 2016-01-18 2016-02-15 2016-03-25 2016-05-30 2016-07-04 2016-09-05 2016-11-24 2016-12-26
    2017-01-02 2017-01-16 2017-02-20 2017-04-14 2017-05-29 2017-07-04 2017-09-04 2017-11-23 2017-12-25
    2018-01-01 2018-01-15 2018-02-19 2018-03-30 2018-05-28 2018-07-04 2018-09-03 2018-11-22 2018-12-05 2018-12-25
    2019-01-01 2019-01-21 2019-02-18 2019-04-19 2019-05-27 2019-07-04 2019-09-02 2019-11-28 2019-12-25
    2020-01-01 2020-01-20 2020-02-17 2020-04-10 2020-05-25 2020-07-03 2020-09-07 2020-11-26 2020-12-25
    2021-01-01 2021-01-18 2021-02-15 2021-04-02 2021-05-31 2021-07-05 2021-09-06 2021-11-25 2021-12-24
    2022-01-17 2022-02-21 2022-04-15 2022-05-30 2022-06-20 2022-07-04 2022-09-05 2022-11-24 2022-12-26
    2023-01-02 2023-01-16 2023-02-20 2023-04-07 2023-05-29 2023-06-19 2023-07-04 2023-09-04 2023-11-23 2023-12-25
    2024-01-01 2024-01-15 2024-02-19 2024-03-29 2024-05-27 2024-06-19 2024-07-04 2024-09-02 2024-11-28 2024-12-25
    2025-01-01 2025-01-09 2025-01-20 2025-02-17 2025-04-18 2025-05-26 2025-06-19 2025-07-04 2025-09-01 2025-11-27 2025-12-25
    2026-01-01 2026-01-19 2026-02-16 2026-04-03 2026-05-25 2026-06-19 2026-07-03 2026-09-07 2026-11-26 2026-12-25
    2027-01-01 2027-01-18 2027-02-15 2027-03-26 2027-05-31 2027-06-18 2027-07-05 2027-09-06 2027-11-25 2027-12-24
    2028-01-17 2028-02-21 2028-04-14 2028-05-29 2028-06-19 2028-07-04 2028-09-04 2028-11-23 2028-12-25
    """,
)

private val earlyCloseDates = dates(
    """
    2016-11-25
    2017-07-03 2017-11-24
    2018-07-03 2018-11-23 2018-12-24
    2019-07-03 2019-11-29 2019-12-24
    2020-11-27 2020-12-24
    2021-11-26
    2022-11-25
    2023-07-03 2023-11-24
    2024-07-03 2024-11-29 2024-12-24
    2025-07-03 2025-11-28 2025-12-24
    2026-11-27 2026-12-24
    2027-11-26
    2028-07-03 2028-11-24
    """,
)

private fun dates(values: String): Set<LocalDate> =
    values.trim().split(Regex("\\s+")).map { LocalDate.parse(it) }.toSet()
