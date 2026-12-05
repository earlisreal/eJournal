package io.earlisreal.ejournal.domain.marketdata

import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

enum class ChartTimeframe(val label: String, internal val barDuration: Duration) {
    TEN_SEC("10s", 10.seconds),
    ONE_MIN("1m", 1.minutes),
    FIVE_MIN("5m", 5.minutes),
    FIFTEEN_MIN("15m", 15.minutes),
    DAILY("D", 1.days),
    WEEKLY("W", 7.days),
}
