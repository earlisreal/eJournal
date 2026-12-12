package io.earlisreal.ejournal.ui.printing

import io.earlisreal.ejournal.data.repository.BarCoverage
import io.earlisreal.ejournal.data.repository.MarketDataRepository
import io.earlisreal.ejournal.domain.FifoMatcher
import io.earlisreal.ejournal.domain.marketdata.Bar
import io.earlisreal.ejournal.domain.marketdata.ChartTimeframe
import io.earlisreal.ejournal.domain.marketdata.PositionChartData
import io.earlisreal.ejournal.domain.marketdata.Timeframe
import io.earlisreal.ejournal.domain.marketdata.containingCandle
import io.earlisreal.ejournal.domain.model.Action
import io.earlisreal.ejournal.domain.model.Market
import io.earlisreal.ejournal.domain.model.Transaction
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import org.apache.pdfbox.Loader
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.time.Duration.Companion.seconds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GroupedTradePrintingTest {
    @Test fun matchesOnlyTheContainingCandleAcrossAGap() {
        val bars = listOf(0, 20).map { second ->
            Bar("TEST", Timeframe.TEN_SECONDS, LocalDateTime(2026, 12, 11, 9, 30, second), 10.0, 11.0, 9.0, 10.0, 100)
        }
        assertEquals(0, containingCandle(bars, LocalDateTime(2026, 12, 11, 9, 30, 9), ChartTimeframe.TEN_SEC))
        assertEquals(null, containingCandle(bars, LocalDateTime(2026, 12, 11, 9, 30, 10), ChartTimeframe.TEN_SEC))
        assertEquals(1, containingCandle(bars, LocalDateTime(2026, 12, 11, 9, 30, 20), ChartTimeframe.TEN_SEC))
    }

    @Test fun tenTradesInTwoBurstsShareOneLandscapePage() = runBlocking<Unit> {
        val trades = FifoMatcher.computeClosedPositions(
            (0 until 10).flatMap { index ->
                val offset = if (index < 6) index * 60 else 4 * 3600 + (index - 6) * 60
                listOf(fill(index * 2 + 1, offset + 3, Action.BUY), fill(index * 2 + 2, offset + 24, Action.SELL))
            },
        )
        val items = loadGroupedPrintItems(trades, ChartTimeframe.TEN_SEC, source())
        val document = groupedDocument(items)
        val pages = checkNotNull(document.groupedPages)
        assertEquals(1, document.pageCount, pages.map { page -> page.map { it.bounds.height to it.marks.size } }.toString())
        val blocks = pages.single()
        assertEquals(2, blocks.size)
        assertEquals(listOf(12, 8), blocks.map { it.marks.size })
        assertTrue(blocks.all { it.panel?.timeframe == ChartTimeframe.TEN_SEC })
        assertTrue(blocks.all { it.bounds.left == document.margins.left })
        val output = Files.createTempFile("ejournal-grouped-print-", ".pdf")
        try {
            writeTradeChartsPdf(document, output)
            Loader.loadPDF(output.toFile()).use { pdf ->
                assertEquals(document.pageCount, pdf.numberOfPages)
                assertEquals(document.layout.width, pdf.getPage(0).mediaBox.width)
            }
        } finally {
            Files.deleteIfExists(output)
        }
        System.getenv("EJOURNAL_PRINT_SAMPLES")?.let { outputDirectory ->
            val directory = File(outputDirectory).apply { mkdirs() }
            ImageIO.write(renderTradePage(document, 0, 110), "png", File(directory, "grouped-bursts.png"))
            writeTradeChartsPdf(document, File(directory, "grouped-bursts.pdf").toPath())
        }
    }

    @Test fun oneWindowFallsBackAndTheLongHoldKeepsAnOverview() = runBlocking {
        val trades = FifoMatcher.computeClosedPositions(listOf(
            fill(1, 0, Action.BUY),
            fill(2, 7200, Action.SELL),
            fill(3, 14400, Action.BUY),
            fill(4, 14425, Action.SELL),
        ))
        val items = loadGroupedPrintItems(trades, ChartTimeframe.TEN_SEC, source(missing = setOf(14420)))
        val document = groupedDocument(items)
        val blocks = document.groupedPages!!.flatten()
        assertTrue(blocks.any { it.panel?.overview == true && it.panel.timeframe != ChartTimeframe.TEN_SEC })
        val details = blocks.filter { it.panel?.overview == false }
        assertEquals(4, details.sumOf { it.marks.size })
        assertEquals(1, details.count { it.panel?.message == "10s data unavailable" })
        assertEquals(2, details.count { it.panel?.timeframe == ChartTimeframe.TEN_SEC })
    }

    @Test fun reversalSharesOneAnchorAndBlindReviewHidesTheKey() = runBlocking {
        val trades = FifoMatcher.computeClosedPositions(listOf(
            fill(1, 5, Action.BUY),
            fill(2, 15, Action.SELL).copy(shares = 2.0),
            fill(3, 26, Action.BUY).copy(price = 12.25),
        ))
        val items = loadGroupedPrintItems(trades, ChartTimeframe.TEN_SEC, source())
        val visible = groupedDocument(items).groupedPages!!.single().single()
        assertEquals(3, visible.marks.size)
        assertTrue(visible.text.any { "1 Out / 2 In" in it.value })
        assertTrue(visible.text.any { "12.25" in it.value })
        val hidden = groupedDocument(items, PrintStyle(showPnl = true, showMarkers = false)).groupedPages!!.single().single()
        assertEquals(0, hidden.marks.size)
        assertEquals(2, hidden.text.count { "P&L" in it.value })
        assertFalse(hidden.text.any { "12.25" in it.value || "1 Out / 2 In" in it.value })
    }

    @Test fun differentPricesOnTheSameCandleStayIndividuallyReadable() = runBlocking {
        val trades = FifoMatcher.computeClosedPositions(listOf(
            fill(1, 1, Action.BUY).copy(price = 10.1200),
            fill(2, 4, Action.SELL).copy(price = 10.1201),
        ))
        val document = groupedDocument(loadGroupedPrintItems(trades, ChartTimeframe.TEN_SEC, source()))
        val details = document.groupedPages!!.flatten()
        assertEquals(listOf(1, 1), details.map { it.marks.size })
        assertTrue(details.last().panel?.continuation == true)
        assertTrue(details.last().text.any { "10.1201" in it.value })
    }

    private suspend fun groupedDocument(items: List<GroupedPrintItem>, style: PrintStyle = PrintStyle()): TradePrintDocument =
        layoutGroupedPrintDocument(items, PrintOrientation.LANDSCAPE, style, PrintMargins(mmToPoints(10)), false)

    private fun fill(id: Int, offset: Int, action: Action): Transaction {
        val price = if (action == Action.BUY) 10.12 else 10.39
        return Transaction(id.toLong(), 1, "TEST", time(offset), action, price, 1.0, 0.0)
    }

    private fun time(offset: Int): LocalDateTime =
        (LocalDateTime(2026, 12, 11, 9, 30).toInstant(TimeZone.UTC) + offset.seconds).toLocalDateTime(TimeZone.UTC)

    private fun source(missing: Set<Int> = emptySet()) = PositionChartData(object : MarketDataRepository {
        override suspend fun upsertBars(market: Market, bars: List<Bar>) = Unit
        override suspend fun getCoverage(symbol: String, timeframe: Timeframe, market: Market): BarCoverage? = null

        override suspend fun getBars(
            symbol: String, timeframe: Timeframe, market: Market, from: LocalDateTime, to: LocalDateTime,
        ): List<Bar> {
            val step = if (timeframe == Timeframe.TEN_SECONDS) 10 else 60
            return (0..15000 step step).filterNot { timeframe == Timeframe.TEN_SECONDS && it in missing }.map { offset ->
                val close = 10.0 + (offset / step % 6) * 0.1
                Bar(symbol, timeframe, time(offset), 10.1, 10.8, 9.8, close, 100)
            }
        }
    }, cacheReads = true)
}
