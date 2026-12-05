package io.earlisreal.ejournal.ui.viewmodel

import io.earlisreal.ejournal.data.SqlDelightPortfolioRepository
import io.earlisreal.ejournal.data.SqlDelightTagRepository
import io.earlisreal.ejournal.data.SqlDelightTransactionRepository
import io.earlisreal.ejournal.data.database.JvmDatabaseFactory
import io.earlisreal.ejournal.domain.ClosedPositionService
import io.earlisreal.ejournal.domain.PositionTagService
import io.earlisreal.ejournal.domain.analytics.DateRange
import io.earlisreal.ejournal.domain.analytics.Segment
import io.earlisreal.ejournal.domain.analytics.SortColumn
import io.earlisreal.ejournal.domain.model.Action
import io.earlisreal.ejournal.domain.model.Market
import io.earlisreal.ejournal.domain.model.Transaction
import io.earlisreal.ejournal.ui.shell.FilterState
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class TradeLogsViewModelTest {
    private val db = JvmDatabaseFactory.create(Files.createTempDirectory("trade-logs-test").toFile())
    private val portfolios = SqlDelightPortfolioRepository(db)
    private val transactions = SqlDelightTransactionRepository(db)
    private val tags = SqlDelightTagRepository(db)
    private val vm = TradeLogsViewModel(PositionTagService(ClosedPositionService(transactions, portfolios), tags), tags)

    @BeforeTest fun setup() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @AfterTest fun cleanup() = Dispatchers.resetMain()

    @Test
    fun selectAllUsesTheFullResultAndSelectionFollowsTableOrder() = runTest {
        val portfolio = portfolios.insert("Trading", Market.US_STOCKS)
        val older = (1..35).map { trade(portfolio.id, "STOCK$it", day = 10) }
        val newer = trade(portfolio.id, "NEWER", day = 11)
        val filter = FilterState(portfolio, DateRange(null, null), Segment.ALL)
        vm.load(filter)
        ready()

        vm.toggleAllSelections()
        assertEquals((older + newer).toSet(), vm.state.value.selectedIds)
        assertEquals(newer, vm.state.value.selectedPositions.first().openingTransactionId)
        vm.toggleSelection(older.last())
        assertEquals(35, vm.state.value.selectedPositions.size)

        vm.sortBy(SortColumn.EXIT)
        assertEquals(newer, vm.state.value.selectedPositions.last().openingTransactionId)
        vm.load(filter.copy(dateRange = DateRange(LocalDate(2026, 10, 11), LocalDate(2026, 10, 11))))
        assertEquals(listOf(newer), ready().selectedPositions.map { it.openingTransactionId })
        vm.load(filter)
        assertEquals(setOf(newer), ready().selectedIds)

        vm.toggleAllSelections()
        vm.toggleAllSelections()
        assertTrue(vm.state.value.selectedIds.isEmpty())
        vm.toggleSelection(newer)
        vm.load(filter.copy(portfolio = portfolios.insert("Other", Market.US_STOCKS)))
        assertTrue(ready().selectedIds.isEmpty())
    }

    @Test
    fun bulkTagEditPrunesSelectionAgainstTheActiveTagFilter() = runTest {
        val portfolio = portfolios.insert("Trading", Market.US_STOCKS)
        val first = trade(portfolio.id, "AAPL", day = 10)
        val second = trade(portfolio.id, "NVDA", day = 11)
        val needsReview = tags.create(portfolio.id, "Needs review", "#111111")
        val reviewed = tags.create(portfolio.id, "Reviewed", "#222222")
        tags.addTag(portfolio.id, first, needsReview)
        tags.addTag(portfolio.id, second, needsReview)
        val filter = FilterState(portfolio, DateRange(null, null), Segment.ALL, setOf(needsReview))
        vm.load(filter)
        ready()
        vm.toggleSelection(first)

        val selectedAtOpen = vm.state.value.selectedIds
        vm.applyTagChanges(portfolio.id, selectedAtOpen, setOf(reviewed), emptySet())
        assertEquals(setOf(first), ready().selectedIds)
        vm.applyTagChanges(portfolio.id, selectedAtOpen, emptySet(), setOf(needsReview))
        val state = ready()
        assertEquals(second, state.positions.single().openingTransactionId)
        assertTrue(state.selectedPositions.isEmpty())
        assertEquals(listOf(reviewed), tags.getTagsForOpeningTxIds(portfolio.id, listOf(first)).getValue(first).map { it.id })
    }

    private suspend fun ready() = withContext(Dispatchers.Default) { withTimeout(5000) { vm.state.first { !it.loading } } }

    private suspend fun trade(portfolioId: Long, symbol: String, day: Int): Long {
        val opening = Transaction(0, portfolioId, symbol, LocalDateTime(2026, 10, day, 9, 30), Action.BUY, 100.0, 1.0, 0.0)
        val id = checkNotNull(transactions.insert(opening))
        transactions.insert(opening.copy(datetime = LocalDateTime(2026, 10, day, 9, 31), action = Action.SELL))
        return id
    }
}
