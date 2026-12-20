package io.earlisreal.ejournal.ui.components

import io.earlisreal.ejournal.domain.DecimalShares
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.number
import kotlinx.datetime.toInstant
import kotlin.math.abs

private val MONTHS = listOf(
    "January", "February", "March", "April", "May", "June",
    "July", "August", "September", "October", "November", "December",
)

private val MONTHS_SHORT = listOf(
    "Jan", "Feb", "Mar", "Apr", "May", "Jun",
    "Jul", "Aug", "Sep", "Oct", "Nov", "Dec",
)

fun monthName(month: Int): String = MONTHS[month - 1]

fun longDate(date: LocalDate): String = "${monthName(date.month.number)} ${date.day}, ${date.year}"

/** Compact date label, e.g. "Jun 18". */
fun shortDate(date: LocalDate): String = "${MONTHS_SHORT[date.month.number - 1]} ${date.day}"

internal fun formatClock(time: LocalDateTime): String =
    "%02d:%02d:%02d".format(time.hour, time.minute, time.second)

/**
 * Adaptive duration label from a second count: "2d 4h", "3h 12m 5s", "12m 30s", or "45s".
 * Sub-day holds include seconds; multi-day holds collapse to days/hours.
 * Used for the dashboard's average-hold metric, which can span day or swing trades.
 */
fun formatDuration(seconds: Double): String {
    val total = seconds.toLong().coerceAtLeast(0)
    val days = total / 86400
    val hours = (total % 86400) / 3600
    val minutes = (total % 3600) / 60
    val secs = total % 60
    return when {
        days > 0 -> "${days}d ${hours}h"
        hours > 0 -> "${hours}h ${minutes}m ${secs}s"
        minutes > 0 -> "${minutes}m ${secs}s"
        else -> "${secs}s"
    }
}

/** Signed money with a market symbol and two decimals, e.g. "+$1,240.00" / "−₱310.50". */
fun signedMoney(value: Double, symbol: String = "$"): String =
    (if (value < 0) "−" else "+") + symbol + "%,.2f".format(abs(value))

fun formatPriceDifference(value: Double): String =
    (if (value > 0) "+" else if (value < 0) "−" else "") + "%.2f".format(abs(value))

/** Preserve significant digits in precise report prices. */
internal fun formatSignificantDigits(value: Double): String {
    val parts = "%.15g".format(value).split('e')
    val mantissa = if (parts[0].contains('.') || parts[0].contains(',')) {
        parts[0].trimEnd('0').trimEnd('.', ',')
    } else parts[0]
    return if (parts.size == 1) mantissa else "${mantissa}e${parts[1]}"
}

internal data class ShareQuantityLabel(val text: String, val fullQuantity: String? = null)

internal fun formatShareQuantity(value: Double): ShareQuantityLabel {
    if (!value.isFinite()) return ShareQuantityLabel("—")
    val quantity = DecimalShares(value)
    val fullQuantity = quantity.toPlainString()
    val text = if (value > 0.0 && value < 0.000001) "<0.000001" else quantity.toPlainString(maxDecimals = 6)
    return ShareQuantityLabel(text, fullQuantity.takeIf { it != text })
}

/** Compact money for tight axis labels: "$3.4k", "−$640", "$2.5M", "$0". No leading plus sign. */
fun compactMoney(value: Double, symbol: String = "$"): String {
    val sign = if (value < 0) "−" else ""
    val a = abs(value)
    val mag = when {
        a >= 1_000_000 -> "%.1fM".format(a / 1_000_000)
        a >= 1_000 -> "%.1fk".format(a / 1_000)
        else -> "%.0f".format(a)
    }
    return "$sign$symbol$mag"
}

/**
 * Hold-duration label between two timestamps. Day trades show hours/minutes/seconds
 * ("2h 15m 30s"); swing trades collapse to whole days ("3d").
 */
fun formatHold(entry: LocalDateTime, exit: LocalDateTime, isDay: Boolean): String {
    val seconds = exit.toInstant(TimeZone.UTC).epochSeconds - entry.toInstant(TimeZone.UTC).epochSeconds
    return if (isDay) {
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        "${h}h ${m}m ${s}s"
    } else {
        "${seconds / 86400}d"
    }
}
