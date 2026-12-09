package io.earlisreal.ejournal.ui.viewmodel

import io.earlisreal.ejournal.data.repository.MarketDataRepository
import io.earlisreal.ejournal.data.repository.SettingsRepository
import io.earlisreal.ejournal.domain.marketdata.Bar
import io.earlisreal.ejournal.domain.marketdata.ChartTimeframe
import io.earlisreal.ejournal.domain.marketdata.Timeframe
import io.earlisreal.ejournal.domain.model.Action
import io.earlisreal.ejournal.domain.model.ClosedPosition
import io.earlisreal.ejournal.domain.model.Market
import io.earlisreal.ejournal.domain.model.Transaction
import io.earlisreal.ejournal.testutil.FakeSettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.LocalDateTime
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AnalysisViewModelTest {

    @BeforeTest
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `day chart assignments survive layout and trade type changes`() = runTest {
        val vm = analysisViewModel(FakeMarketDataRepository())
        vm.init(listOf(position(), position(exit = "2026-06-12T10:00:05")), 0, true)
        vm.selectLayout(AnalysisLayout.FOUR)
        assertEquals(
            listOf(ChartTimeframe.ONE_MIN, ChartTimeframe.FIVE_MIN, ChartTimeframe.FIFTEEN_MIN, ChartTimeframe.DAILY),
            vm.state.value.panes.map { it.timeframe },
        )
        vm.selectTimeframe(ChartTimeframe.WEEKLY, paneIndex = 3)
        vm.selectLayout(AnalysisLayout.DUAL)
        vm.navigateNext()
        vm.selectLayout(AnalysisLayout.DUAL)
        assertEquals(listOf(ChartTimeframe.DAILY, ChartTimeframe.WEEKLY), vm.state.value.panes.map { it.timeframe })
        vm.selectLayout(AnalysisLayout.THREE_TOP)
        assertEquals(AnalysisLayout.DUAL, vm.state.value.layout)
        vm.navigatePrev()
        assertEquals(AnalysisLayout.DUAL, vm.state.value.layout)
        vm.selectLayout(AnalysisLayout.FOUR)
        assertEquals(ChartTimeframe.WEEKLY, vm.state.value.panes[3].timeframe)
    }

    @Test
    fun `reopening restores an unavailable saved timeframe without blocking other panes`() = runTest {
        val settings = object : SettingsRepository by FakeSettingsRepository() {
            private val prefs = mutableMapOf<Boolean, String>()
            override fun getAnalysisChartPreferences(day: Boolean) = prefs[day]
            override fun setAnalysisChartPreferences(day: Boolean, value: String) {
                prefs[day] = value
            }
        }
        val day = position()
        val swing = position(exit = "2026-06-12T10:00:05")
        val vm = analysisViewModel(
            FakeMarketDataRepository(tenSecondBars = listOf(bar("2026-06-10T09:30"), bar("2026-06-10T10:00"))),
            settings,
        )
        vm.init(listOf(day, swing), 0, true)
        vm.selectLayout(AnalysisLayout.THREE_TOP)
        vm.state.first { it.hasTenSecData }
        vm.selectTimeframe(ChartTimeframe.TEN_SEC, paneIndex = 1)
        vm.navigateNext()
        vm.selectLayout(AnalysisLayout.DUAL)

        val repository = FakeMarketDataRepository(
            oneMinuteBars = listOf(bar("2026-06-10T09:30:00", Timeframe.ONE_MINUTE)),
        )
        val reopened = analysisViewModel(repository, settings)
        reopened.init(listOf(day, swing), 0, true)
        val result = reopened.state.first { it.panes.size == 3 && it.panes.none(AnalysisPane::loading) }

        assertEquals(AnalysisLayout.THREE_TOP, result.layout)
        assertEquals(ChartTimeframe.TEN_SEC, result.panes[1].timeframe)
        assertEquals(null, result.panes[1].chartData)
        assertTrue(result.panes[0].chartData != null)
        assertTrue(result.panes[2].chartData != null)
        assertEquals(1, repository.oneMinuteQueries.size)
        reopened.navigateNext()
        assertEquals(AnalysisLayout.DUAL, reopened.state.value.layout)
    }

    @Test
    fun `bars from a neighboring date do not make a pane available`() = runTest {
        val repository = FakeMarketDataRepository(
            oneMinuteBars = listOf(bar("2026-06-09T09:30", Timeframe.ONE_MINUTE)),
        )
        val vm = analysisViewModel(repository)
        vm.init(listOf(position()), 0, true)
        val loaded = vm.state.first { !it.panes.single().loading }
        assertEquals(null, loaded.panes.single().chartData)
    }

    @Test
    fun `sub-minute Position defaults to 10-second timeframe when complete data exists`() = runTest {
        val repository = FakeMarketDataRepository(
            tenSecondBars = listOf(
                bar("2026-06-10T09:30:00"),
                bar("2026-06-10T09:30:30"),
            ),
        )
        val vm = analysisViewModel(repository)
        vm.init(
            listOf(position(
                entry = "2026-06-10T09:30:05",
                exit = "2026-06-10T09:30:35",
            )),
            index = 0,
            isDarkTheme = true,
        )

        vm.state.first { it.hasTenSecData && it.panes.single().timeframe == ChartTimeframe.TEN_SEC && it.panes.single().chartData != null && !it.panes.single().loading }

        assertEquals(Timeframe.TEN_SECONDS, repository.tenSecondQueries.last().timeframe)
        assertEquals(ChartTimeframe.TEN_SEC, vm.state.value.panes.single().timeframe)
    }

    @Test
    fun `sub-minute Position falls back to one-minute timeframe without complete 10-second data`() = runTest {
        val repository = FakeMarketDataRepository(
            tenSecondBars = emptyList(),
            oneMinuteBars = listOf(bar("2026-06-10T09:30:00", Timeframe.ONE_MINUTE)),
        )
        val vm = analysisViewModel(repository)
        vm.init(
            listOf(position(
                entry = "2026-06-10T09:30:05",
                exit = "2026-06-10T09:30:35",
            )),
            index = 0,
            isDarkTheme = true,
        )

        vm.state.first { it.panes.single().timeframe == ChartTimeframe.ONE_MIN && !it.panes.single().loading }

        assertFalse(vm.state.value.hasTenSecData)
        assertTrue(repository.oneMinuteQueries.isNotEmpty())
        assertTrue(vm.state.value.panes.single().chartData != null)
    }

    @Test
    fun `60-second Position keeps one-minute default`() = runTest {
        val vm = analysisViewModel(FakeMarketDataRepository())
        vm.init(
            listOf(position(
                entry = "2026-06-10T09:30:00",
                exit = "2026-06-10T09:31:00",
            )),
            index = 0,
            isDarkTheme = true,
        )

        assertEquals(ChartTimeframe.ONE_MIN, vm.state.value.panes.single().timeframe)
    }

    @Test
    fun `empty Position list clears the previous Analysis selection`() = runTest {
        val vm = analysisViewModel(FakeMarketDataRepository())
        vm.init(listOf(position()), index = 0, isDarkTheme = true)
        assertEquals("AAPL", vm.state.value.position?.symbol)

        vm.init(emptyList(), index = 0, isDarkTheme = false)

        assertEquals(null, vm.state.value.position)
        assertEquals(0, vm.state.value.totalCount)
        assertTrue(vm.state.value.panes.isEmpty())
        assertFalse(vm.state.value.isDarkTheme)
    }

    @Test
    fun `10-second availability covers every fill and loads the entire Position date`() = runTest {
        val repository = FakeMarketDataRepository(
            tenSecondBars = listOf(
                bar("2026-06-10T09:30"),
                bar("2026-06-10T10:00"),
            ),
        )
        val vm = analysisViewModel(repository)
        vm.init(listOf(position()), index = 0, isDarkTheme = true)

        vm.state.first { it.hasTenSecData }
        vm.selectTimeframe(ChartTimeframe.TEN_SEC)
        vm.state.first { it.panes.single().chartData != null }

        assertEquals(Timeframe.TEN_SECONDS, repository.tenSecondQueries.last().timeframe)
        assertEquals(LocalDateTime.parse("2026-06-10T00:00"), repository.tenSecondQueries.last().from)
        assertEquals(LocalDateTime.parse("2026-06-10T23:59:59"), repository.tenSecondQueries.last().to)
        assertEquals(2, vm.state.value.panes.single().chartData!!.bars.size)
    }

    @Test
    fun `10-second timeframe stays disabled when a fill bucket is missing`() = runTest {
        val repository = FakeMarketDataRepository(tenSecondBars = listOf(bar("2026-06-10T09:30")))
        val vm = analysisViewModel(repository)
        vm.init(listOf(position()), index = 0, isDarkTheme = true)

        vm.state.first { !it.hasTenSecData && !it.panes.single().loading }
        vm.selectTimeframe(ChartTimeframe.TEN_SEC)

        assertFalse(vm.state.value.hasTenSecData)
        assertTrue(vm.state.value.panes.single().timeframe != ChartTimeframe.TEN_SEC)
    }

    private fun TestScope.analysisViewModel(
        repository: MarketDataRepository,
        settings: SettingsRepository? = null,
    ) = AnalysisViewModel(repository, settings, UnconfinedTestDispatcher(testScheduler))

    private fun position(
        entry: String = "2026-06-10T09:30:05",
        exit: String = "2026-06-10T10:00:05",
    ) = ClosedPosition(
        symbol = "AAPL",
        entryDatetime = LocalDateTime.parse(entry),
        exitDatetime = LocalDateTime.parse(exit),
        averageEntryPrice = 100.0,
        averageExitPrice = 101.0,
        shares = 10.0,
        fees = 1.0,
        profitLoss = 10.0,
        transactions = listOf(
            Transaction(1L, 1L, "AAPL", LocalDateTime.parse(entry), Action.BUY, 100.0, 10.0, 0.5, verifiedExecutionInstant = io.earlisreal.ejournal.domain.analytics.unambiguousEasternInstant(LocalDateTime.parse(entry))),
            Transaction(2L, 1L, "AAPL", LocalDateTime.parse(exit), Action.SELL, 101.0, 10.0, 0.5, verifiedExecutionInstant = io.earlisreal.ejournal.domain.analytics.unambiguousEasternInstant(LocalDateTime.parse(exit))),
        ),
        market = Market.US_STOCKS,
    )

    private fun bar(timestamp: String, timeframe: Timeframe = Timeframe.TEN_SECONDS) = Bar(
        symbol = "AAPL",
        timeframe = timeframe,
        timestamp = LocalDateTime.parse(timestamp),
        open = 100.0,
        high = 101.0,
        low = 99.0,
        close = 100.5,
        volume = 1_000L,
    )

    private class FakeMarketDataRepository(
        private val tenSecondBars: List<Bar> = emptyList(),
        private val oneMinuteBars: List<Bar> = emptyList(),
    ) : MarketDataRepository {
        data class Query(val timeframe: Timeframe, val from: LocalDateTime, val to: LocalDateTime)

        val tenSecondQueries = mutableListOf<Query>()
        val oneMinuteQueries = mutableListOf<Query>()

        override suspend fun upsertBars(market: Market, bars: List<Bar>) = Unit

        override suspend fun getCoverage(symbol: String, timeframe: Timeframe, market: Market) = null

        override suspend fun getBars(
            symbol: String,
            timeframe: Timeframe,
            market: Market,
            from: LocalDateTime,
            to: LocalDateTime,
        ): List<Bar> {
            when (timeframe) {
                Timeframe.TEN_SECONDS -> {
                    tenSecondQueries += Query(timeframe, from, to)
                    return tenSecondBars
                }
                Timeframe.ONE_MINUTE -> {
                    oneMinuteQueries += Query(timeframe, from, to)
                    return oneMinuteBars
                }
                Timeframe.DAILY -> return emptyList()
            }
        }
    }
}
