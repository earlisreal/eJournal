package io.earlisreal.ejournal.ui.printing

import io.earlisreal.ejournal.data.repository.BarCoverage
import io.earlisreal.ejournal.data.repository.MarketDataRepository
import io.earlisreal.ejournal.domain.analytics.unambiguousEasternInstant
import io.earlisreal.ejournal.domain.marketdata.Bar
import io.earlisreal.ejournal.domain.marketdata.ChartTimeframe
import io.earlisreal.ejournal.domain.marketdata.PositionChartData
import io.earlisreal.ejournal.domain.marketdata.Timeframe
import io.earlisreal.ejournal.domain.model.Action
import io.earlisreal.ejournal.domain.model.ClosedPosition
import io.earlisreal.ejournal.domain.model.Market
import io.earlisreal.ejournal.domain.model.TradeDirection
import io.earlisreal.ejournal.domain.model.Transaction
import io.earlisreal.ejournal.ui.chart.canvas.markersFor
import java.awt.image.BufferedImage
import java.awt.print.Printable
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import org.apache.pdfbox.Loader
import kotlin.math.ceil
import kotlin.math.sin
import kotlin.test.*
import kotlin.time.Duration.Companion.seconds

class TradePrintingTest {
    @Test fun sheetsPaginateInSourceOrderAndKeepPartialPages() = runBlocking {
        val positions = List(9) { fixture("TEST${it + 1}") }
        for (count in listOf(1, 4, 5, 9)) {
            val pages = loadPrintPages(positions.take(count), PrintLayout.FOUR_TRADES, null, PositionChartData(ChartRepository()))
            assertEquals((count + 3) / 4, pages.size)
            assertEquals(positions.take(count), pages.flatten().map { it.position })
            assertTrue(pages.flatten().all { it.timeframe == ChartTimeframe.ONE_MIN })
        }
        for (layout in PrintLayout.entries) for (mm in listOf(5, 10, 15)) {
            val document = TradePrintDocument(layout, emptyList(), PrintStyle(marginMm = mm))
            val bounds = document.chartBounds()
            val margin = mmToPoints(mm)
            assertTrue(bounds.all { it.left >= margin && it.top >= margin && it.right <= layout.width - margin + 0.01f && it.bottom <= layout.height - margin + 0.01f })
            assertTrue(bounds.indices.all { first -> bounds.drop(first + 1).none { it.overlaps(bounds[first]) } })
        }
    }

    @Test fun absentIncompleteAndUnreadableHistoriesAreDistinct() = runBlocking {
        val position = fixture()
        val incomplete = ChartRepository(dropSecond = true)
        val source = PositionChartData(incomplete, cacheReads = true)
        val first = loadPrintPages(listOf(position), PrintLayout.DUAL_PORTRAIT, null, source).single()
        assertTrue(first.first().bars.isNotEmpty())
        assertEquals("10s data unavailable", first.last().unavailable)
        assertEquals(first, loadPrintPages(listOf(position), PrintLayout.DUAL_LANDSCAPE, null, source).single())
        assertEquals(2, incomplete.reads)
        val unavailable = loadPrintPages(listOf(position), PrintLayout.DUAL_PORTRAIT, null,
            PositionChartData(ChartRepository(readError = true))).single()
        assertEquals("Could not read 10s chart data", unavailable.last().unavailable)
        assertFalse(TradePrintDocument(PrintLayout.DUAL_PORTRAIT, listOf(unavailable), PrintStyle()).printable)
        val adjacent = loadPrintPages(listOf(position), PrintLayout.FULL_PAGE, ChartTimeframe.ONE_MIN,
            PositionChartData(ChartRepository(adjacentMinute = true))).single().single()
        assertEquals("1m data unavailable", adjacent.unavailable)
    }

    @Test fun executionSnapshotsRequireVerifiedFills() = runBlocking {
        val position = fixture()
        val source = PositionChartData(ChartRepository(), cacheReads = true)
        val charts = loadPrintPages(listOf(position), PrintLayout.SEQUENCE, null, source).single()
        assertEquals(listOf(null, "First entry", "Final exit", "After exit"), charts.map { it.stage })
        assertTrue(charts.all { it.bars.isNotEmpty() })
        val after = charts.last()
        assertTrue(after.bars[after.window.startIndex].timestamp > position.exitDatetime)
        val unverified = position.copy(transactions = position.transactions.map { it.copy(verifiedExecutionInstant = null) })
        val unverifiedCharts = loadPrintPages(listOf(unverified), PrintLayout.SEQUENCE, null, source).single()
        assertTrue(unverifiedCharts.drop(1).all { it.unavailable == "Execution time unverified" })
    }

    @Test fun tenSecondChartsKeepAllFillsAndStopAtTheFirstPostExitGap() = runBlocking {
        val position = fixture()
        val cutoff = LocalDateTime(2026, 10, 12, 9, 30, 20)
        val missing = setOf(LocalDateTime(2026, 10, 12, 9, 30), LocalDateTime(2026, 10, 12, 9, 30, 30))
        val source = PositionChartData(ChartRepository(omitBar = { timeframe, time ->
            timeframe == Timeframe.TEN_SECONDS && time in missing
        }))
        val charts = loadPrintPages(listOf(position), PrintLayout.SEQUENCE, null, source).single()
        for (chart in charts.drop(1)) {
            assertEquals(cutoff, chart.bars.last().timestamp)
            assertEquals(position.transactions.size, markersFor(position, chart.bars, chart.timeframe).size)
        }
        val after = charts.last()
        assertEquals(cutoff, after.bars[after.window.startIndex].timestamp)
        assertEquals(1, after.window.visibleBars)

        val immediateGap = PositionChartData(ChartRepository(omitBar = { timeframe, time ->
            timeframe == Timeframe.TEN_SECONDS && time == cutoff
        }))
        val afterGap = loadPrintPages(listOf(position), PrintLayout.SEQUENCE, null, immediateGap).single().last()
        assertTrue(afterGap.bars.isEmpty())
        assertEquals("No 10s data after exit", afterGap.unavailable)
    }

    @Test fun gapsFollowThePrintedTimeframeAfterAggregation() = runBlocking {
        val position = fixture()
        val missingMinute = LocalDateTime(2026, 10, 12, 9, 32)
        val missingRange = LocalDateTime(2026, 10, 12, 9, 40)..LocalDateTime(2026, 10, 12, 9, 59)
        val source = PositionChartData(ChartRepository(omitBar = { timeframe, time ->
            timeframe == Timeframe.ONE_MINUTE && (time == missingMinute || time in missingRange)
        }), cacheReads = true)
        val charts = listOf(ChartTimeframe.ONE_MIN, ChartTimeframe.FIVE_MIN, ChartTimeframe.FIFTEEN_MIN).map { timeframe ->
            loadPrintPages(listOf(position), PrintLayout.FULL_PAGE, timeframe, source).single().single()
        }
        assertEquals(
            listOf(31, 35, 30).map { LocalDateTime(2026, 10, 12, 9, it) },
            charts.take(3).map { it.bars.last().timestamp },
        )
        for (timeframe in listOf(ChartTimeframe.DAILY, ChartTimeframe.WEEKLY)) {
            val chart = loadPrintPages(listOf(position), PrintLayout.FULL_PAGE, timeframe, source).single().single()
            assertTrue(chart.bars.last().timestamp.date > position.exitDatetime.date)
        }
    }

    @Test fun missingExitCandleStopsAtTheLastAvailableBarOnTheTradeDates() = runBlocking {
        val position = fixture()
        val exitCandle = LocalDateTime(2026, 10, 12, 9, 30)
        val source = PositionChartData(ChartRepository(omitBar = { _, time -> time == exitCandle }))
        val chart = loadPrintPages(listOf(position), PrintLayout.FULL_PAGE, ChartTimeframe.ONE_MIN, source).single().single()
        assertEquals(LocalDateTime(2026, 10, 12, 9, 29), chart.bars.last().timestamp)

        val laterOnly = PositionChartData(ChartRepository(omitBar = { _, time -> time <= exitCandle }))
        val unavailable = loadPrintPages(listOf(position), PrintLayout.FULL_PAGE, ChartTimeframe.ONE_MIN, laterOnly).single().single()
        assertTrue(unavailable.bars.isEmpty())
        assertEquals("1m data unavailable", unavailable.unavailable)
    }

    @Test fun rendererHasPhysicalMarginsAndTwoIndependentVisibilityControls() = runBlocking<Unit> {
        val positions = listOf(fixture(), fixture("SHORT", TradeDirection.SHORT), fixture("GAP"), fixture("FOUR"))
        val source = PositionChartData(ChartRepository(dropSecond = false), cacheReads = true)
        val portraitPages = loadPrintPages(positions.take(1), PrintLayout.DUAL_PORTRAIT, null, source)
        val portrait = TradePrintDocument(PrintLayout.DUAL_PORTRAIT, portraitPages, PrintStyle(marginMm = 5))
        val fourPages = loadPrintPages(positions, PrintLayout.FOUR_TRADES, null, source)
        val four = TradePrintDocument(PrintLayout.FOUR_TRADES, fourPages, PrintStyle(grayscale = true))
        val images = listOf(false, true).flatMap { pnl ->
            listOf(false, true).map { marks ->
                renderTradePage(four.copy(style = four.style.copy(showPnl = pnl, showMarkers = marks)), 0, 72)
            }
        }
        val hashes = images.map { image -> image.getRGB(0, 0, image.width, image.height, null, 0, image.width).contentHashCode() }
        assertEquals(4, hashes.distinct().size)
        assertTrue(images.first().getRGB(0, 0, images.first().width, images.first().height, null, 0, images.first().width).all {
            val blue = it and 255
            blue == it.shr(8).and(255) && blue == it.shr(16).and(255)
        })
        val rendered = renderTradePage(portrait, 0, 144)
        assertEquals(ceil(portrait.layout.width * 2).toInt(), rendered.width)
        assertEquals(ceil(portrait.layout.height * 2).toInt(), rendered.height)
        assertEquals(-1, rendered.getRGB(20, 20))
        val graphics = BufferedImage(600, 850, BufferedImage.TYPE_INT_RGB).createGraphics()
        try {
            val printable = TradePrintable(portrait)
            assertEquals(Printable.PAGE_EXISTS, printable.print(graphics, a4Format(landscape = false), 0))
            assertEquals(Printable.NO_SUCH_PAGE, printable.print(graphics, a4Format(landscape = false), 1))
        } finally {
            graphics.dispose()
        }

        val multiPage = four.copy(pages = four.pages + listOf(four.pages.first().take(1)))
        val pdf = Files.createTempFile("ejournal-chart-test-", ".pdf")
        try {
            writeTradeChartsPdf(multiPage, pdf)
            Loader.loadPDF(pdf.toFile()).use {
                assertEquals(2, it.numberOfPages)
                for (page in it.pages) {
                    assertEquals(four.layout.width, page.mediaBox.width, 0.01f)
                    assertEquals(four.layout.height, page.mediaBox.height, 0.01f)
                    assertEquals(0, page.rotation)
                }
            }
        } finally {
            Files.deleteIfExists(pdf)
        }

        // Optional synthetic samples for visual acceptance checks.
        System.getenv("EJOURNAL_PRINT_SAMPLES")?.let { output ->
            val directory = File(output).apply { mkdirs() }
            val densePositions = positions + positions.map { it.copy(symbol = "X${it.symbol}") }
            val samples = listOf("portrait" to portrait, "four-trade" to four) + listOf(
                "two-trade" to PrintLayout.TWO_TRADES, "six-trade" to PrintLayout.SIX_TRADES, "eight-trade" to PrintLayout.EIGHT_TRADES,
                "full-page" to PrintLayout.FULL_PAGE, "dual-landscape" to PrintLayout.DUAL_LANDSCAPE,
                "context" to PrintLayout.CONTEXT, "sequence" to PrintLayout.SEQUENCE,
            ).map { (name, layout) ->
                val pages = loadPrintPages(densePositions.take(layout.perPage), layout, null, source)
                name to TradePrintDocument(layout, pages, PrintStyle(grayscale = true))
            }
            for ((name, document) in samples) {
                ImageIO.write(renderTradePage(document, 0, 110), "png", File(directory, "$name-preview.png"))
                writeTradeChartsPdf(document, File(directory, "$name.pdf").toPath())
            }
        }
    }

    private fun fixture(symbol: String = "TEST", direction: TradeDirection = TradeDirection.LONG): ClosedPosition {
        val entry = LocalDateTime(2026, 10, 12, 9, 29, 51)
        val exit = LocalDateTime(2026, 10, 12, 9, 30, 15)
        val entryAction = if (direction == TradeDirection.LONG) Action.BUY else Action.SELL
        val exitAction = if (direction == TradeDirection.LONG) Action.SELL else Action.BUY
        val fills = listOf(
            Transaction(1, 1, symbol, entry, entryAction, 10.7, 25.0, 0.1, verifiedExecutionInstant = unambiguousEasternInstant(entry)),
            Transaction(2, 1, symbol, exit, exitAction, 10.4, 10.0, 0.1, verifiedExecutionInstant = unambiguousEasternInstant(exit)),
            Transaction(3, 1, symbol, exit, exitAction, 10.5, 15.0, 0.1, verifiedExecutionInstant = unambiguousEasternInstant(exit)),
        )
        return ClosedPosition(symbol, entry, exit, 10.7, 10.5, 25.0, 0.3, -5.3, fills, direction)
    }

    private class ChartRepository(
        val dropSecond: Boolean = false,
        val readError: Boolean = false,
        val adjacentMinute: Boolean = false,
        val omitBar: (Timeframe, LocalDateTime) -> Boolean = { _, _ -> false },
    ) : MarketDataRepository {
        var reads = 0
        override suspend fun upsertBars(market: Market, bars: List<Bar>) = Unit
        override suspend fun getCoverage(symbol: String, timeframe: Timeframe, market: Market): BarCoverage? = null

        override suspend fun getBars(symbol: String, timeframe: Timeframe, market: Market, from: LocalDateTime, to: LocalDateTime): List<Bar> {
            reads++
            check(!readError)
            val start = LocalDateTime(2026, 10, if (adjacentMinute) 13 else 12, 9, 0).toInstant(TimeZone.UTC)
            val step = when (timeframe) {
                Timeframe.TEN_SECONDS -> 10
                Timeframe.ONE_MINUTE -> 60
                Timeframe.DAILY -> 86400
            }
            return List(if (timeframe == Timeframe.TEN_SECONDS) 275 else 90) { index ->
                val time = (start + (index * step).seconds).toLocalDateTime(TimeZone.UTC)
                val open = 10.3 + sin(index * 0.12) * 0.16 + index * 0.001
                val close = open + sin(index * 0.8) * 0.065
                Bar(symbol, timeframe, time, open, maxOf(open, close) + 0.025, minOf(open, close) - 0.02, close, 300L + index * (index % 7))
            }.filter {
                it.timestamp in from..to && !omitBar(timeframe, it.timestamp) &&
                    (!dropSecond || timeframe != Timeframe.TEN_SECONDS || it.timestamp != LocalDateTime(2026, 10, 12, 9, 30, 10))
            }
        }
    }
}
