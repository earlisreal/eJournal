package io.earlisreal.ejournal.domain.marketdata

import io.earlisreal.ejournal.data.repository.MarketDataRepository
import io.earlisreal.ejournal.domain.analytics.TradeType
import io.earlisreal.ejournal.domain.analytics.classifyTradeType
import io.earlisreal.ejournal.domain.model.ClosedPosition
import io.earlisreal.ejournal.domain.model.Market
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.coroutines.coroutineContext

internal class PositionChartData(
    private val repository: MarketDataRepository,
    cacheReads: Boolean = false,
) {
    private val cache = if (cacheReads) LinkedHashMap<Query, List<Bar>>() else null
    private val cacheLock = Mutex()

    suspend fun bars(position: ClosedPosition, timeframe: ChartTimeframe): List<Bar> {
        val source = when (timeframe) {
            ChartTimeframe.TEN_SEC -> Timeframe.TEN_SECONDS
            ChartTimeframe.ONE_MIN, ChartTimeframe.FIVE_MIN, ChartTimeframe.FIFTEEN_MIN -> Timeframe.ONE_MINUTE
            ChartTimeframe.DAILY, ChartTimeframe.WEEKLY -> Timeframe.DAILY
        }
        val (from, to) = when (source) {
            Timeframe.TEN_SECONDS -> LocalDateTime(position.entryDatetime.date, LocalTime(0, 0)) to
                LocalDateTime(position.exitDatetime.date, LocalTime(23, 59, 59))
            Timeframe.ONE_MINUTE -> LocalDateTime(previousTradingDay(position.entryDatetime.date), LocalTime(0, 0)) to
                LocalDateTime(nextTradingDay(position.exitDatetime.date), LocalTime(23, 59))
            Timeframe.DAILY -> ALL_HISTORY
        }
        val query = Query(position.symbol, position.market, source, from, to)
        if (cache != null) cacheLock.withLock { cache[query] }?.let { return it }
        val bars = repository.getBars(query.symbol, query.timeframe, query.market, query.from, query.to)
        coroutineContext.ensureActive()
        if (cache != null) cacheLock.withLock {
            if (cache.size >= 32) cache.remove(cache.keys.first())
            cache[query] = bars
        }
        return bars
    }

    suspend fun hasMinuteCoverage(position: ClosedPosition): Boolean {
        val coverage = repository.getCoverage(position.symbol, Timeframe.ONE_MINUTE, position.market) ?: return false
        return position.entryDatetime.date in coverage.first.date..coverage.last.date
    }

    suspend fun nativeTenSecondBars(position: ClosedPosition): List<Bar> {
        if (position.market != Market.US_STOCKS || classifyTradeType(position) != TradeType.DAY) return emptyList()
        val bars = bars(position, ChartTimeframe.TEN_SEC)
        val times = position.transactions.map { it.datetime }.ifEmpty { listOf(position.entryDatetime, position.exitDatetime) }
        val covered = times.all { containingCandle(bars, it, ChartTimeframe.TEN_SEC) != null }
        return if (covered) bars else emptyList()
    }

    private data class Query(
        val symbol: String,
        val market: Market,
        val timeframe: Timeframe,
        val from: LocalDateTime,
        val to: LocalDateTime,
    )

    private companion object {
        val ALL_HISTORY = LocalDateTime(LocalDate(1900, 1, 1), LocalTime(0, 0)) to
            LocalDateTime(LocalDate(2100, 1, 1), LocalTime(0, 0))
    }
}

/** Matches a local timestamp to a candle in a series ordered by timestamp. */
internal fun containingCandle(bars: List<Bar>, time: LocalDateTime, timeframe: ChartTimeframe): Int? {
    val match = bars.binarySearchBy(time) { it.timestamp }
    val index = if (match >= 0) match else -match - 2
    val start = bars.getOrNull(index)?.timestamp ?: return null
    return index.takeIf { time.toInstant(TimeZone.UTC) < start.toInstant(TimeZone.UTC) + timeframe.barDuration }
}
