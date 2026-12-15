package io.earlisreal.ejournal.ui.printing

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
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
import java.awt.print.PageFormat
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
    @Test fun previewFramesDuplicateChartsIndependentlyAndCanUndoAndReset() = runBlocking {
        val position = dayPosition(1, 10, 0, holdMinutes = 5)
        val layout = PrintLayout(1, 2)
        val source = PositionChartData(ChartRepository(fullDay = true))
        val document = TradePrintDocument(layout, loadPrintPages(
            listOf(position), layout, null, source, List(2) { ChartTimeframe.ONE_MIN },
        ), PrintStyle())
        val first = document.chartKeys()[0][0]
        val original = document.pages[0][0].window
        val cropped = original.copy(startIndex = original.startIndex + 36, visibleBars = 24)
        val edit = PrintChartEdit(window = cropped, volume = PrintVolume.HIDDEN)
        val session = PrintPreviewEdits().withChart(first, edit)
        assertEquals(listOf(cropped, original), session.document(document).pages.single().map { it.window })
        assertEquals(1, session.document(document).pages[0][0].croppedFills(document.pages[0][0], document.style))
        assertEquals(0, session.document(document).pages[0][0].croppedFills(
            document.pages[0][0], document.style.copy(showMarkers = false),
        ))
        assertEquals(document, session.undo().document(document))
        assertEquals(session.document(document), session.undo().redo().document(document))
        val reset = session.withChart(first, edit.copy(window = null, price = null)).document(document)
        assertEquals(original, reset.pages[0][0].window)
        assertEquals(PrintVolume.HIDDEN, reset.pages[0][0].volume)
    }

    @Test fun individualPrintGivesTheSetupThirtyFiveBarsAndTheExitTwenty() = runBlocking {
        val position = dayPosition(1, 10, 0, holdMinutes = 5)
        val chart = loadPrintPages(listOf(position), PrintLayout(1, 1), ChartTimeframe.ONE_MIN,
            PositionChartData(ChartRepository(fullDay = true))).single().single()

        assertEquals(60, chart.window.visibleBars)
        assertEquals(LocalDateTime(2026, 10, 12, 9, 25), chart.startTime)
        assertEquals(LocalDateTime(2026, 10, 12, 10, 25), chart.endTime)
    }

    @Test fun earlyPositionUsesOnlySameDayMinuteSetupAndAllowsPriorSessionOnFiveMinuteChart() = runBlocking {
        val position = dayPosition(1, 4, 12, holdMinutes = 5)
        val source = PositionChartData(ChartRepository(fullDay = true, previousSession = true))
        val charts = loadPrintPages(listOf(position), PrintLayout(1, 2), null, source,
            listOf(ChartTimeframe.ONE_MIN, ChartTimeframe.FIVE_MIN)).single()

        assertEquals(LocalDateTime(2026, 10, 12, 4, 0), charts[0].startTime)
        assertEquals(LocalDateTime(2026, 10, 12, 4, 37), charts[0].endTime)
        assertEquals(37, charts[0].window.visibleBars)
        assertEquals(LocalDateTime(2026, 10, 9, 17, 5), charts[1].startTime)
    }

    @Test fun changingOneDuplicateTimeframeKeepsTheOtherChartsOwnEdits() = runBlocking {
        val position = dayPosition(1, 10, 0)
        val layout = PrintLayout(1, 2)
        val source = PositionChartData(ChartRepository(fullDay = true))
        suspend fun sheets(first: ChartTimeframe) = TradePrintDocument(layout, loadPrintPages(
            listOf(position), layout, null, source, listOf(first, ChartTimeframe.ONE_MIN),
        ), PrintStyle())
        val previous = sheets(ChartTimeframe.ONE_MIN)
        val replacement = sheets(ChartTimeframe.FIVE_MIN)
        val keys = previous.chartKeys()
        val matches = matchPrintCharts(previous, keys, replacement, replacement.chartKeys())
        assertFalse(keys[0][0] in matches)
        val history = PrintPreviewEdits()
            .withChart(keys[0][0], PrintChartEdit(volume = PrintVolume.HIDDEN))
            .withChart(keys[0][1], PrintChartEdit(volume = PrintVolume.OVERLAP))
        val edited = history.retain(matches).document(replacement).pages.single()
        assertNull(edited[0].volume)
        assertEquals(PrintVolume.OVERLAP, edited[1].volume)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test fun desktopWheelAndDragEditOnlyTheChartUnderThePointer() = runBlocking {
        val position = dayPosition(1, 10, 0)
        val layout = PrintLayout(1, 2)
        val original = TradePrintDocument(layout, loadPrintPages(
            listOf(position), layout, null, PositionChartData(ChartRepository(fullDay = true)),
            List(2) { ChartTimeframe.ONE_MIN },
        ), PrintStyle())
        val keys = original.chartKeys().single()
        val history = mutableStateOf(PrintPreviewEdits())
        val selected = mutableStateOf<Int?>(null)
        val enlarged = mutableStateOf<Int?>(null)
        val frame = mutableStateOf<Pair<Int, PrintChartFraming>?>(null)
        val scene = ImageComposeScene(800, 900) {
            val edited = history.value.document(original)
            val shown = frame.value?.let { (index, framing) -> edited.withFraming(0, index, framing) } ?: edited
            PrintPreviewSurface(
                shown, 0, selected.value, enlarged.value, true,
                onSelect = { selected.value = it },
                onZoom = { index, factor, anchor ->
                    val chart = history.value.document(original).pages[0][index]
                    val window = chart.window.zoomForPrint(factor, anchor, chart.bars.size, wheelStep = true)
                    history.value = history.value.withChart(keys[index], PrintChartEdit(window = window))
                },
                onDrag = { index, framing -> frame.value = index to framing },
                onDragEnd = { apply ->
                    frame.value?.takeIf { apply }?.let { (index, framing) ->
                        history.value = history.value.withChart(keys[index], PrintChartEdit(framing.window, framing.price))
                    }
                    frame.value = null
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
        fun render() { scene.render().close() }
        fun mouse(type: PointerEventType, at: Offset, button: PointerButton? = null) =
            scene.sendPointerEvent(type, at, type = PointerType.Mouse, button = button)
        try {
            render()
            scene.sendPointerEvent(PointerEventType.Scroll, Offset(12f, 180f), Offset(0f, -1f), type = PointerType.Mouse)
            assertEquals(original, history.value.document(original))
            scene.sendPointerEvent(PointerEventType.Scroll, Offset(270f, 180f), Offset(0f, -1f), type = PointerType.Mouse)
            scene.sendPointerEvent(PointerEventType.Scroll, Offset(270f, 180f), Offset(0f, -1f), type = PointerType.Mouse)
            render()
            val zoomed = history.value.document(original).pages.single()
            assertEquals(0, selected.value)
            assertEquals(45, zoomed[0].window.visibleBars)
            assertEquals(original.pages[0][1], zoomed[1])

            enlarged.value = 1
            render()
            val start = Offset(270f, 385f)
            mouse(PointerEventType.Move, start)
            mouse(PointerEventType.Press, start, PointerButton.Primary)
            mouse(PointerEventType.Move, start + Offset(36f, 24f))
            mouse(PointerEventType.Move, start + Offset(100f, 50f))
            mouse(PointerEventType.Release, start + Offset(100f, 50f), PointerButton.Primary)
            render()
            val panned = history.value.document(original).pages.single()
            assertEquals(1, selected.value)
            assertTrue(panned[1].window.startIndex < zoomed[1].window.startIndex)
            assertNotNull(panned[1].price)
            assertEquals(zoomed[0], panned[0])
            assertEquals(zoomed, history.value.undo().document(original).pages.single())

            val axis = Offset(790f, 445f)
            mouse(PointerEventType.Move, axis)
            mouse(PointerEventType.Press, axis, PointerButton.Primary)
            mouse(PointerEventType.Move, axis - Offset(65f, 50f))
            mouse(PointerEventType.Release, axis - Offset(65f, 50f), PointerButton.Primary)
            render()
            val scaled = history.value.document(original).pages.single()[1]
            assertEquals(panned[1].window, scaled.window)
            assertTrue(checkNotNull(scaled.price).span < checkNotNull(panned[1].price).span)
        } finally {
            scene.close()
        }
    }

    @Test fun fittingEditedGroupedSheetsKeepsIndependentOverviewsAndUsesTheReviewedGeometry() = runBlocking {
        val positions = listOf(9, 10, 11, 12, 15).mapIndexed { index, hour -> dayPosition(index * 2L + 1, hour, 40) }
        val initial = grouped(positions, options = GroupedPrintPreferences(spacing = CandleSpacing.EXTRA_LARGE))
        val keys = initial.chartKeys()
        val first = initial.pages[0][0]
        val shifted = first.window.copy(startIndex = first.window.startIndex + 2, visibleBars = 20)
        val price = PrintPriceRange(10.55, 10.65)
        val edited = PrintPreviewEdits().withChart(
            keys[0][0], PrintChartEdit(window = shifted, price = price, vwap = true, volume = PrintVolume.HIDDEN),
        ).document(initial)
        assertEquals(shifted, edited.groupedPages.getValue(0).rows[0][0].window)
        assertEquals(first.window, edited.pages[1][0].window)
        assertEquals(price, edited.pages[0][0].price)
        assertEquals(first.vwap, edited.pages[0][0].vwap)
        val surviving = initial.copy(pages = initial.pages.take(1), groupedPages = initial.groupedPages.filterKeys { it == 0 })
        val matches = matchPrintCharts(initial, keys, surviving, surviving.chartKeys())
        assertEquals(surviving.chartKeys()[0][0], matches[keys[0][0]]?.key)
        assertTrue(keys[1][0] !in matches)
        val reviewed = edited.copy(printerMargins = PrintMargins(55f, 38f, 43f, 49f))
        assertEquals(edited.pages, reviewed.pages)
        assertTrue(reviewed.pageFit().scale < 1f)
        val preview = renderTradePage(reviewed, 0, 72)
        val printer = BufferedImage(preview.width, preview.height, BufferedImage.TYPE_INT_RGB)
        val format = a4Format(landscape = true).apply {
            paper = paper.apply { setImageableArea(38.0, 43.0, width - 87.0, height - 98.0) }
        }
        val graphics = printer.createGraphics()
        try {
            graphics.color = java.awt.Color.WHITE
            graphics.fillRect(0, 0, printer.width, printer.height)
            assertEquals(Printable.PAGE_EXISTS, TradePrintable(reviewed).print(graphics, format, 0))
        } finally {
            graphics.dispose()
        }
        val pdf = Files.createTempFile("ejournal-edited-group", ".pdf")
        try {
            writeTradeChartsPdf(reviewed, pdf)
            Loader.loadPDF(pdf.toFile()).use {
                assertEquals(initial.pages.size, it.numberOfPages)
                val saved = org.apache.pdfbox.rendering.PDFRenderer(it).renderImageWithDPI(0, 72f)
                assertTrue(kotlin.math.abs(preview.width - saved.width) <= 1)
                assertTrue(kotlin.math.abs(preview.height - saved.height) <= 1)
                for (image in listOf(preview, printer, saved)) {
                    assertEquals(-1, image.getRGB(30, 30))
                    assertTrue(image.getRGB(55, 38, 200, 150, null, 0, 200).any { it != -1 })
                }
            }
        } finally {
            Files.deleteIfExists(pdf)
        }
    }

    @Test fun groupedChartsUseAnalysisContextAndEverySelectedFill() = runBlocking {
        val morning = dayPosition(1, 10, 0)
        val nearby = dayPosition(3, 10, 12, direction = TradeDirection.SHORT)
        val unselected = dayPosition(5, 14, 0)
        val document = grouped(listOf(morning, nearby), listOf(unselected))
        val page = document.pages.single()
        assertEquals(listOf(ChartTimeframe.FIVE_MIN, ChartTimeframe.ONE_MIN, ChartTimeframe.TEN_SEC), page.map { it.timeframe })
        assertEquals(LocalDateTime(2026, 10, 12, 7, 0), page[0].startTime)
        assertEquals(LocalDateTime(2026, 10, 12, 12, 0), page[0].endTime)
        val minute = page[1]
        assertEquals(LocalDateTime(2026, 10, 12, 9, 24), minute.startTime)
        assertEquals(LocalDateTime(2026, 10, 12, 10, 36), minute.endTime)
        assertEquals(listOf(10.7, 10.5, 10.7, 10.5), minute.groupMarkers.map { it.marker.price })
        assertEquals(listOf(TradeDirection.LONG, TradeDirection.LONG, TradeDirection.SHORT, TradeDirection.SHORT),
            minute.groupMarkers.map { it.direction })
        val image = renderTradePage(document, 0, dpi = 110)
        val colors = image.getRGB(0, 0, image.width, image.height, null, 0, image.width)
            .map { java.awt.Color(it) }
        assertTrue(colors.any { it.blue > 215 && it.red < 105 && it.green in 135..200 })
        assertTrue(colors.any { it.red > 230 && it.blue in 165..212 && it.green in 135..190 })
        System.getenv("EJOURNAL_PRINT_SAMPLES")?.let { output ->
            val directory = File(output).apply { mkdirs() }
            ImageIO.write(image, "png", File(directory, "grouped-preview.png"))
        }

        val expanded = grouped(listOf(morning, nearby), listOf(unselected), GroupedPrintPreferences(includeAll = true))
        assertTrue(expanded.groupedPages.values.all { it.positions == listOf(morning, nearby, unselected) })
        assertTrue(expanded.pages.size > document.pages.size)
    }

    @Test fun widelySpacedPositionsFlowAcrossPagesAtLargeCandleSpacing() = runBlocking {
        val positions = listOf(9, 10, 11, 12, 15).mapIndexed { index, hour -> dayPosition(index * 2L + 1, hour, 40) }
        val repository = ChartRepository(fullDay = true, omitBar = { timeframe, time ->
            timeframe == Timeframe.ONE_MINUTE && time.hour == 15 && time.minute in 45..49
        })
        val document = grouped(positions, options = GroupedPrintPreferences(spacing = CandleSpacing.EXTRA_LARGE), repository = repository)
        assertEquals(5, document.pages.size)
        assertEquals((1..5).toList(), document.groupedPages.values.map { it.number })
        assertEquals(setOf(ChartTimeframe.FIFTEEN_MIN), document.pages.map { it.first().timeframe }.toSet())
        assertEquals(1, document.pages.map { it.first().window }.distinct().size)
        assertTrue(document.pages.first().first().endTime > LocalDateTime(2026, 10, 12, 16, 0))
        val executions = document.pages.flatMap { page -> page.filter { it.timeframe == ChartTimeframe.TEN_SEC } }
        assertEquals(10, executions.sumOf { chart ->
            chart.groupMarkers.count { it.marker.barIndex in chart.window.startIndex until chart.window.startIndex + chart.window.visibleBars }
        })
        val image = renderTradePage(document, 4, dpi = 110)
        assertTrue(image.width > image.height)
        val pdf = Files.createTempFile("ejournal-grouped-print", ".pdf")
        try {
            writeTradeChartsPdf(document, pdf)
            Loader.loadPDF(pdf.toFile()).use { assertEquals(5, it.numberOfPages) }
        } finally {
            Files.deleteIfExists(pdf)
        }
    }

    @Test fun longDayPositionKeepsMinuteContextAndUsesExecutionCloseUps() = runBlocking {
        val position = dayPosition(1, 9, 30, holdMinutes = 300)
        val doc = grouped(listOf(position))
        val minute = doc.pages.flatMap { page -> page.filter { it.timeframe == ChartTimeframe.ONE_MIN } }.distinct()
        assertTrue(minute.size >= 2)
        assertEquals(10, minute.first().window.startIndex + minute.first().window.visibleBars - minute[1].window.startIndex)
        assertTrue(minute.any { position.entryDatetime >= it.startTime && position.entryDatetime < it.endTime })
        assertTrue(minute.any { position.exitDatetime >= it.startTime && position.exitDatetime < it.endTime })
        val execution = doc.pages.flatMap { page -> page.filter { it.timeframe == ChartTimeframe.TEN_SEC } }
        assertEquals(2, execution.size)
        assertTrue(execution.all { it.window.visibleBars == 60 })
        assertTrue(doc.pages.any { page ->
            val context = page.singleOrNull { it.timeframe == ChartTimeframe.ONE_MIN }
            val detail = page.singleOrNull { it.timeframe == ChartTimeframe.TEN_SEC }
            context != null && detail != null &&
                position.exitDatetime >= maxOf(context.startTime, detail.startTime) &&
                position.exitDatetime < minOf(context.endTime, detail.endTime)
        })
    }

    @Test fun missingNativeBarsReclaimSpaceWithoutDroppingAvailableDetail() = runBlocking {
        val positions = listOf(dayPosition(1, 10, 0), dayPosition(3, 13, 0))
        val repository = ChartRepository(fullDay = true, omitBar = { tf, time ->
            tf == Timeframe.TEN_SECONDS && time.hour == 13
        })
        val doc = grouped(positions, repository = repository)
        assertTrue(doc.groupedPages.values.all { "10s data missing for 1 of 2 positions" in it.notices })
        assertEquals(1, doc.pages.flatten().count { it.timeframe == ChartTimeframe.TEN_SEC })
        val none = grouped(positions, repository = ChartRepository(fullDay = true, omitBar = { tf, _ ->
            tf == Timeframe.TEN_SECONDS
        }))
        assertTrue(none.pages.flatten().none { it.timeframe == ChartTimeframe.TEN_SEC })
        assertTrue(none.groupedPages.values.all { "10s data unavailable" in it.notices })
        val missingMinute = grouped(positions, repository = ChartRepository(fullDay = true, omitBar = { tf, time ->
            tf == Timeframe.ONE_MINUTE && time.hour == 13
        }))
        assertTrue(missingMinute.groupedPages.values.all { "1m data missing for 1 of 2 positions" in it.notices })
    }

    private suspend fun grouped(
        selected: List<ClosedPosition>,
        others: List<ClosedPosition> = emptyList(),
        options: GroupedPrintPreferences = GroupedPrintPreferences(),
        repository: ChartRepository = ChartRepository(fullDay = true),
    ) = loadGroupedPrintDocument(
        selected, selected + others, options, PositionChartData(repository, cacheReads = true),
        PrintStyle(), PrintMargins(mmToPoints(10)), overlapVolume = false,
    )

    private fun dayPosition(
        id: Long, hour: Int, minute: Int, holdMinutes: Int = 4, direction: TradeDirection = TradeDirection.LONG,
    ): ClosedPosition {
        val template = fixture(direction = direction)
        val entry = LocalDateTime(2026, 10, 12, hour, minute)
        val exit = (entry.toInstant(TimeZone.UTC) + (holdMinutes * 60 - 10).seconds).toLocalDateTime(TimeZone.UTC)
        return template.copy(
            entryDatetime = entry, exitDatetime = exit,
            transactions = listOf(
                template.transactions[0].copy(id = id, datetime = entry, verifiedExecutionInstant = unambiguousEasternInstant(entry)),
                template.transactions[2].copy(id = id + 1, datetime = exit, verifiedExecutionInstant = unambiguousEasternInstant(exit)),
            ),
        )
    }

    @Test fun sheetsPaginateInSourceOrderAndKeepPartialPages() = runBlocking {
        val positions = List(9) { fixture("TEST${it + 1}") }
        for (count in listOf(1, 4, 5, 9)) {
            val pages = loadPrintPages(positions.take(count), PrintLayout(4, 1), null, PositionChartData(ChartRepository()))
            assertEquals((count + 3) / 4, pages.size)
            assertEquals(positions.take(count), pages.flatten().map { it.position })
            assertTrue(pages.flatten().all { it.timeframe == ChartTimeframe.ONE_MIN })
        }
        val layouts = tradesPerPageOptions.flatMap { trades ->
            timeframeCountOptions(trades).flatMap { count ->
                PrintOrientation.entries.map { orientation -> PrintLayout(trades, count, orientation) }
            }
        }
        for (layout in layouts) for (mm in listOf(5, 10, 15)) {
            val document = TradePrintDocument(layout, emptyList(), PrintStyle(marginMm = mm))
            val bounds = document.chartBounds()
            assertEquals(layout.perPage * layout.timeframesPerTrade, bounds.size)
            assertTrue(bounds.all { it.width > 0 && it.height > 0 })
            val margin = mmToPoints(mm)
            assertTrue(bounds.all { it.left >= margin && it.top >= margin && it.right <= layout.width - margin + 0.01f && it.bottom <= layout.height - margin + 0.01f })
            assertTrue(bounds.indices.all { first -> bounds.drop(first + 1).none { it.overlaps(bounds[first]) } })
        }
    }

    @Test fun threeTradeDualReflowsChartPairsAndKeepsTheLastTradeOnItsOwnPage() = runBlocking {
        val positions = List(4) { fixture("TEST${it + 1}") }
        val source = PositionChartData(ChartRepository(dropSecond = true))
        val pair = listOf(ChartTimeframe.ONE_MIN, ChartTimeframe.TEN_SEC)
        for (orientation in PrintOrientation.entries) {
            val layout = PrintLayout(3, 2, orientation)
            val pages = loadPrintPages(positions, layout, null, source, pair)
            assertEquals(listOf(6, 2), pages.map { it.size })
            assertEquals(positions.flatMap { trade -> pair.map { trade to it } },
                pages.flatten().map { it.position to it.timeframe })
            val document = TradePrintDocument(layout, pages, PrintStyle())
            val headers = document.headerBounds()
            val bounds = document.chartBounds()
            assertEquals(3, headers.size)
            if (orientation == PrintOrientation.PORTRAIT) {
                assertTrue(headers.zipWithNext().all { (first, next) -> first.left == next.left && first.top < next.top })
                assertEquals(bounds[0].top, bounds[1].top)
                assertTrue(bounds[0].right < bounds[1].left)
            } else {
                assertTrue(headers.zipWithNext().all { (first, next) -> first.top == next.top && first.left < next.left })
                assertEquals(bounds[0].left, bounds[1].left)
                assertTrue(bounds[0].bottom < bounds[1].top)
            }
            assertTrue(document.printable)
            assertTrue(pages.flatten().filter { it.timeframe == ChartTimeframe.TEN_SEC }
                .all { it.unavailable == "10s data unavailable" })
        }
    }

    @Test fun denseDualSheetsRenderEveryTradeAtTheLargestMargin() = runBlocking {
        val positions = List(8) { fixture("TEST${it + 1}") }
        val source = PositionChartData(ChartRepository())
        for (orientation in PrintOrientation.entries) {
            val layout = PrintLayout(8, 2, orientation)
            val pages = loadPrintPages(positions, layout, null, source, batchDualTimeframes)
            val document = TradePrintDocument(layout, pages, PrintStyle(marginMm = 15))
            val rendered = renderTradePage(document, 0, 72)
            assertEquals(ceil(layout.width).toInt(), rendered.width)
            assertEquals(ceil(layout.height).toInt(), rendered.height)
            for (bounds in document.chartBounds()) {
                val width = bounds.width.toInt() - 2
                val height = bounds.height.toInt() - 2
                val pixels = rendered.getRGB(ceil(bounds.left).toInt(), ceil(bounds.top).toInt(), width, height, null, 0, width)
                assertTrue(pixels.any { pixel -> (pixel shr 16 and 255) != (pixel and 255) })
            }
        }
    }

    @Test fun absentIncompleteAndUnreadableHistoriesAreDistinct() = runBlocking {
        val position = fixture()
        val incomplete = ChartRepository(dropSecond = true)
        val source = PositionChartData(incomplete, cacheReads = true)
        val first = loadPrintPages(listOf(position), PrintLayout(1, 2), null, source, analysisDualTimeframes).single()
        assertTrue(first.first().bars.isNotEmpty())
        assertEquals("10s data unavailable", first.last().unavailable)
        assertEquals(first, loadPrintPages(listOf(position), PrintLayout(1, 2, PrintOrientation.LANDSCAPE), null, source, analysisDualTimeframes).single())
        assertEquals(2, incomplete.reads)
        val unavailable = loadPrintPages(listOf(position), PrintLayout(1, 2), null,
            PositionChartData(ChartRepository(readError = true)), analysisDualTimeframes).single()
        assertEquals("Could not read 10s chart data", unavailable.last().unavailable)
        assertFalse(TradePrintDocument(PrintLayout(1, 2), listOf(unavailable), PrintStyle()).printable)
        val adjacent = loadPrintPages(listOf(position), PrintLayout(1, 1), ChartTimeframe.ONE_MIN,
            PositionChartData(ChartRepository(adjacentMinute = true))).single().single()
        assertEquals("1m data unavailable", adjacent.unavailable)
    }

    @Test fun fourTimeframesKeepOneTradePerPageAndHonorPanelOrder() = runBlocking {
        val positions = listOf(fixture(), fixture("NEXT"))
        val source = PositionChartData(ChartRepository(dropSecond = true), cacheReads = true)
        val layout = PrintLayout(1, 4)
        val defaultPages = loadPrintPages(positions, layout, null, source, PrintTimeframePreset.EXECUTION.timeframes)
        assertEquals(positions, defaultPages.map { page -> page.map { it.position }.distinct().single() })
        assertEquals(PrintTimeframePreset.EXECUTION.timeframes, defaultPages.first().map { it.timeframe })
        assertTrue(defaultPages.all { it.last().unavailable == "10s data unavailable" })

        val custom = listOf(ChartTimeframe.ONE_MIN, ChartTimeframe.WEEKLY, ChartTimeframe.DAILY, ChartTimeframe.FIVE_MIN)
        val customPages = loadPrintPages(positions, layout, ChartTimeframe.TEN_SEC, source, panelTimeframes = custom)
        for (page in customPages) {
            assertEquals(custom, page.map { it.timeframe })
            assertTrue(page.all { it.bars.isNotEmpty() && it.unavailable == null })
        }
        val document = TradePrintDocument(layout, customPages, PrintStyle())
        val bounds = document.chartBounds()
        val header = document.headerBounds().single()
        val referenceGrid = TradePrintDocument(PrintLayout(4, 1), emptyList(), PrintStyle()).chartBounds()
        assertEquals(referenceGrid.map { it.left to it.right }, bounds.map { it.left to it.right })
        assertEquals(header.top, referenceGrid.first().top)
        assertEquals(header.bottom, bounds.first().top)
        assertEquals(referenceGrid.last().bottom, bounds.last().bottom, 0.01f)
    }

    @Test fun fourTimeframesRenderTradeDetailsOnlyInThePageHeader() = runBlocking {
        val position = fixture()
        val layout = PrintLayout(1, 4)
        val pages = loadPrintPages(listOf(position), layout, null, PositionChartData(ChartRepository(dropSecond = true)), PrintTimeframePreset.EXECUTION.timeframes)
        val document = TradePrintDocument(layout, pages, PrintStyle(showMarkers = false))
        val renamed = document.copy(pages = pages.map { page -> page.map { it.copy(position = position.copy(symbol = "NEXT")) } })
        val withPnl = document.copy(style = document.style.copy(showPnl = true))

        val original = renderTradePage(document, 0, 72)
        val chartTop = ceil(document.headerBounds().single().bottom).toInt()
        val headerPixels = original.getRGB(0, 0, original.width, chartTop, null, 0, original.width)
        val chartHeight = original.height - chartTop
        val chartPixels = original.getRGB(0, chartTop, original.width, chartHeight, null, 0, original.width)
        for (variant in listOf(renamed, withPnl)) {
            val rendered = renderTradePage(variant, 0, 72)
            assertFalse(headerPixels.contentEquals(rendered.getRGB(0, 0, rendered.width, chartTop, null, 0, rendered.width)))
            assertContentEquals(chartPixels, rendered.getRGB(0, chartTop, rendered.width, chartHeight, null, 0, rendered.width))
        }
    }

    @Test fun dualLayoutsUseTheSelectedPairInPanelOrderForEachTrade() = runBlocking {
        val positions = listOf(fixture(), fixture("NEXT"))
        val source = PositionChartData(ChartRepository(dropSecond = true), cacheReads = true)
        val pair = listOf(ChartTimeframe.FIFTEEN_MIN, ChartTimeframe.DAILY)
        for (layout in listOf(PrintLayout(1, 2), PrintLayout(1, 2, PrintOrientation.LANDSCAPE))) {
            val pages = loadPrintPages(positions, layout, ChartTimeframe.FIVE_MIN, source, pair)
            assertEquals(positions, pages.map { page -> page.map { it.position }.distinct().single() })
            for (page in pages) {
                assertEquals(pair, page.map { it.timeframe })
                assertTrue(page.all { it.bars.isNotEmpty() })
            }
        }
    }

    @Test fun defaultAnalysisLayoutChecksTheSavedPair() = runBlocking {
        val position = fixture()
        val source = PositionChartData(ChartRepository(dropSecond = true), cacheReads = true)
        assertEquals(PrintLayout(1, 1), defaultAnalysisPrintLayout(position, source, null))
        assertEquals(
            PrintLayout(1, 2),
            defaultAnalysisPrintLayout(position, source, listOf(ChartTimeframe.FIFTEEN_MIN, ChartTimeframe.ONE_MIN)),
        )
    }

    @Test fun twoTradeDualPagesKeepPairsTogetherAndRepackAfterRemoval() = runBlocking {
        val trades = listOf(fixture("FIRST"), fixture("SECOND"), fixture("THIRD"))
        val layout = PrintLayout(2, 2)
        val source = PositionChartData(ChartRepository(dropSecond = true))
        val defaults = listOf(ChartTimeframe.FIVE_MIN, ChartTimeframe.ONE_MIN)
        for (count in 1..3) {
            val selected = trades.take(count)
            val pages = loadPrintPages(selected, layout, null, source, defaults)
            assertEquals(selected.chunked(2), pages.map { page -> page.chunked(2).map { it.first().position } })
            assertEquals(selected.flatMap { trade -> defaults.map { trade to it } },
                pages.flatten().map { it.position to it.timeframe })
        }

        val remaining = listOf(trades.first(), trades.last())
        val pair = listOf(ChartTimeframe.ONE_MIN, ChartTimeframe.TEN_SEC)
        val pages = loadPrintPages(remaining, layout, null, source, pair)
        assertEquals(remaining.flatMap { trade -> pair.map { trade to it } },
            pages.single().map { it.position to it.timeframe })
        assertTrue(pages.single().chunked(2).all { (left, right) ->
            left.bars.isNotEmpty() && right.unavailable == "10s data unavailable"
        })
        assertTrue(TradePrintDocument(layout, pages, PrintStyle()).printable)
        val missing = loadPrintPages(trades, layout, null, PositionChartData(ChartRepository(readError = true)), batchDualTimeframes)
        assertFalse(TradePrintDocument(layout, missing, PrintStyle()).printable)
    }

    @Test fun twoTradeDualPdfKeepsTheLastRowBlank() = runBlocking<Unit> {
        val trades = listOf(fixture("FIRST"), fixture("SECOND"), fixture("THIRD"))
        val layout = PrintLayout(2, 2)
        val pages = loadPrintPages(trades, layout, null, PositionChartData(ChartRepository()), batchDualTimeframes)
        val document = TradePrintDocument(layout, pages, PrintStyle(showPnl = true))
        val blankRowTop = ceil(document.headerBounds().last().top).toInt()
        val full = renderTradePage(document, 0, 72)
        val partial = renderTradePage(document, 1, 72)
        fun bottomPixels(image: BufferedImage) =
            image.getRGB(0, blankRowTop, image.width, image.height - blankRowTop, null, 0, image.width)
        assertTrue(bottomPixels(full).any { it != java.awt.Color.WHITE.rgb })
        assertTrue(bottomPixels(partial).all { it == java.awt.Color.WHITE.rgb })

        val pdf = Files.createTempFile("ejournal-two-trade-dual-", ".pdf")
        try {
            writeTradeChartsPdf(document, pdf)
            Loader.loadPDF(pdf.toFile()).use {
                assertEquals(2, it.numberOfPages)
                for (page in it.pages) {
                    assertEquals(layout.width, page.mediaBox.width, 0.01f)
                    assertEquals(layout.height, page.mediaBox.height, 0.01f)
                }
            }
            System.getenv("EJOURNAL_PRINT_SAMPLES")?.let { output ->
                pdf.toFile().copyTo(File(File(output).apply { mkdirs() }, "two-trade-dual.pdf"), overwrite = true)
            }
        } finally {
            Files.deleteIfExists(pdf)
        }
    }

    @Test fun tenSecondChartsKeepAllFillsAndStopAtTheFirstPostExitGap() = runBlocking {
        val position = fixture()
        val lastVisible = LocalDateTime(2026, 10, 12, 9, 30, 20)
        val missing = setOf(LocalDateTime(2026, 10, 12, 9, 30), LocalDateTime(2026, 10, 12, 9, 30, 30))
        val source = PositionChartData(ChartRepository(omitBar = { timeframe, time ->
            timeframe == Timeframe.TEN_SECONDS && time in missing
        }))
        val chart = loadPrintPages(listOf(position), PrintLayout(1, 2), null, source, analysisDualTimeframes).single().last()
        assertEquals(LocalDateTime(2026, 10, 12, 9, 30, 30), chart.endTime)
        val visible = chart.window.startIndex until chart.window.startIndex + chart.window.visibleBars
        assertEquals(position.transactions.size, markersFor(position, chart.bars, chart.timeframe).count { it.barIndex in visible })

        val immediateGap = PositionChartData(ChartRepository(omitBar = { timeframe, time ->
            timeframe == Timeframe.TEN_SECONDS && time == lastVisible
        }))
        val afterGap = loadPrintPages(listOf(position), PrintLayout(1, 2), null, immediateGap, analysisDualTimeframes).single().last()
        assertEquals(lastVisible, afterGap.endTime)
    }

    @Test fun gapsFollowThePrintedTimeframeAfterAggregation() = runBlocking {
        val position = fixture()
        val missingMinute = LocalDateTime(2026, 10, 12, 9, 32)
        val missingRange = LocalDateTime(2026, 10, 12, 9, 40)..LocalDateTime(2026, 10, 12, 9, 59)
        val source = PositionChartData(ChartRepository(omitBar = { timeframe, time ->
            timeframe == Timeframe.ONE_MINUTE && (time == missingMinute || time in missingRange)
        }), cacheReads = true)
        val charts = listOf(ChartTimeframe.ONE_MIN, ChartTimeframe.FIVE_MIN, ChartTimeframe.FIFTEEN_MIN).map { timeframe ->
            loadPrintPages(listOf(position), PrintLayout(1, 1), timeframe, source).single().single()
        }
        assertEquals(
            listOf(32, 40, 45).map { LocalDateTime(2026, 10, 12, 9, it) },
            charts.take(3).map { it.endTime },
        )
        for (timeframe in listOf(ChartTimeframe.DAILY, ChartTimeframe.WEEKLY)) {
            val chart = loadPrintPages(listOf(position), PrintLayout(1, 1), timeframe, source).single().single()
            assertTrue(chart.bars.last().timestamp.date > position.exitDatetime.date)
        }
    }

    @Test fun missingExitCandleStopsAtTheLastAvailableBarOnTheTradeDates() = runBlocking {
        val position = fixture()
        val exitCandle = LocalDateTime(2026, 10, 12, 9, 30)
        val source = PositionChartData(ChartRepository(omitBar = { _, time -> time == exitCandle }))
        val chart = loadPrintPages(listOf(position), PrintLayout(1, 1), ChartTimeframe.ONE_MIN, source).single().single()
        assertEquals(exitCandle, chart.endTime)

        val laterOnly = PositionChartData(ChartRepository(omitBar = { _, time -> time <= exitCandle }))
        val unavailable = loadPrintPages(listOf(position), PrintLayout(1, 1), ChartTimeframe.ONE_MIN, laterOnly).single().single()
        assertTrue(unavailable.bars.isEmpty())
        assertEquals("1m data unavailable", unavailable.unavailable)
    }

    @Test fun directPrintingDrawsTheChartsWhenTheSpoolerReportsDifferentPageGeometry() = runBlocking {
        val layout = PrintLayout(1, 4)
        val pages = loadPrintPages(listOf(fixture()), layout, null, PositionChartData(ChartRepository()), PrintTimeframePreset.EXECUTION.timeframes)
        val document = TradePrintDocument(layout, pages, PrintStyle())
        val printable = TradePrintable(document)
        val reverseLandscape = a4Format(landscape = true).apply {
            orientation = PageFormat.REVERSE_LANDSCAPE
            paper = paper.apply { setImageableArea(10.0, 10.0, width - 20.0, height - 20.0) }
        }
        val tighterMargins = a4Format(landscape = true).apply {
            paper = paper.apply { setImageableArea(64.0, 48.0, width - 104.0, height - 128.0) }
        }
        for (format in listOf(reverseLandscape, tighterMargins)) {
            val sheet = BufferedImage(ceil(format.width).toInt(), ceil(format.height).toInt(), BufferedImage.TYPE_INT_RGB)
            val graphics = sheet.createGraphics()
            try {
                assertEquals(Printable.PAGE_EXISTS, printable.print(graphics, format, 0))
                assertEquals(Printable.NO_SUCH_PAGE, printable.print(graphics, format, 1))
            } finally {
                graphics.dispose()
            }
            val left = ceil(format.imageableX).toInt() + 2
            val top = ceil(format.imageableY).toInt() + 2
            val width = format.imageableWidth.toInt() - 4
            val height = format.imageableHeight.toInt() - 4
            // Color from the candles or volume bars confirms the chart reached the printable area.
            assertTrue(sheet.getRGB(left, top, width, height, null, 0, width).any { pixel ->
                val red = (pixel shr 16) and 255
                val green = (pixel shr 8) and 255
                val blue = pixel and 255
                maxOf(red, green, blue) - minOf(red, green, blue) > 40
            })
        }
    }

    @Test fun extendedHoursHighlightsCanBeTurnedOffInBothPrintThemes() = runBlocking {
        val layout = PrintLayout(1, 1)
        val source = PositionChartData(ChartRepository())
        val pages = loadPrintPages(listOf(fixture()), layout, ChartTimeframe.ONE_MIN, source)
        for (grayscale in listOf(false, true)) {
            val document = TradePrintDocument(layout, pages, PrintStyle(grayscale = grayscale))
            val highlighted = renderTradePage(document, 0, 72)
            val plain = renderTradePage(document.copy(style = document.style.copy(highlightExtendedHours = false)), 0, 72)
            val highlightedPixels = highlighted.getRGB(0, 0, highlighted.width, highlighted.height, null, 0, highlighted.width)
            val plainPixels = plain.getRGB(0, 0, plain.width, plain.height, null, 0, plain.width)
            val white = java.awt.Color.WHITE.rgb
            assertTrue(plainPixels.indices.any { pixel ->
                plainPixels[pixel] == white && highlightedPixels[pixel] != white
            })
        }
    }

    @Test fun volumeOverlapChangesCompactGrayscaleCharts() = runBlocking {
        val layout = PrintLayout(4, 1)
        val positions = listOf(fixture(), fixture("SHORT", TradeDirection.SHORT), fixture("THREE"), fixture("FOUR"))
        val source = PositionChartData(ChartRepository(dropSecond = false), cacheReads = true)
        val pages = loadPrintPages(positions, layout, null, source)
        val document = TradePrintDocument(layout, pages, PrintStyle(grayscale = true))
        val separate = renderTradePage(document, 0, 72)
        val overlap = renderTradePage(document.copy(overlapVolume = true), 0, 72)
        assertEquals(separate.width, overlap.width)
        assertEquals(separate.height, overlap.height)
        val pixels = overlap.getRGB(0, 0, overlap.width, overlap.height, null, 0, overlap.width)
        assertFalse(pixels.contentEquals(separate.getRGB(0, 0, separate.width, separate.height, null, 0, separate.width)))
        assertTrue(pixels.all { it.and(255) == it.shr(8).and(255) && it.and(255) == it.shr(16).and(255) })
    }

    @Test fun rendererHasPhysicalMarginsAndTwoIndependentVisibilityControls() = runBlocking<Unit> {
        val positions = listOf(fixture(), fixture("SHORT", TradeDirection.SHORT), fixture("GAP"), fixture("FOUR"))
        val source = PositionChartData(ChartRepository(dropSecond = false), cacheReads = true)
        val pair = listOf(ChartTimeframe.FIFTEEN_MIN, ChartTimeframe.ONE_MIN)
        val portraitPages = loadPrintPages(positions.take(1), PrintLayout(1, 2), null, source, pair)
        val portrait = TradePrintDocument(PrintLayout(1, 2), portraitPages, PrintStyle(marginMm = 5))
        val fourPages = loadPrintPages(positions, PrintLayout(4, 1), null, source)
        val four = TradePrintDocument(PrintLayout(4, 1), fourPages, PrintStyle(grayscale = true))
        val images = listOf(false, true).flatMap { pnl ->
            listOf(false, true).map { marks ->
                renderTradePage(four.copy(style = four.style.copy(showPnl = pnl, showMarkers = marks)), 0, 72)
            }
        }
        val hashes = images.map { image -> image.getRGB(0, 0, image.width, image.height, null, 0, image.width).contentHashCode() }
        assertEquals(4, hashes.distinct().size)
        val grayscaleImage = images.last()
        assertTrue(grayscaleImage.getRGB(0, 0, grayscaleImage.width, grayscaleImage.height, null, 0, grayscaleImage.width).all {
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
            for (document in listOf(multiPage, portrait)) {
                writeTradeChartsPdf(document, pdf)
                Loader.loadPDF(pdf.toFile()).use {
                    assertEquals(document.pages.size, it.numberOfPages)
                    for (page in it.pages) {
                        assertEquals(document.layout.width, page.mediaBox.width, 0.01f)
                        assertEquals(document.layout.height, page.mediaBox.height, 0.01f)
                        assertEquals(0, page.rotation)
                    }
                }
            }
        } finally {
            Files.deleteIfExists(pdf)
        }

        // Optional synthetic samples for visual acceptance checks.
        System.getenv("EJOURNAL_PRINT_SAMPLES")?.let { output ->
            val directory = File(output).apply { mkdirs() }
            val densePositions = positions + positions.map { it.copy(symbol = "X${it.symbol}") }
            val fourColor = four.copy(style = four.style.copy(grayscale = false))
            val samples = listOf("portrait" to portrait, "four-trade" to four, "four-trade-color" to fourColor) + listOf(
                "two-trade" to PrintLayout(2, 1), "six-trade" to PrintLayout(6, 1), "eight-trade" to PrintLayout(8, 1),
                "full-page" to PrintLayout(1, 1), "dual-landscape" to PrintLayout(1, 2, PrintOrientation.LANDSCAPE),
                "four-timeframes" to PrintLayout(1, 4),
            ).map { (name, layout) ->
                val panels = when (layout.timeframesPerTrade) {
                    2 -> pair
                    4 -> PrintTimeframePreset.EXECUTION.timeframes
                    else -> null
                }
                val pages = loadPrintPages(densePositions.take(layout.perPage), layout, null, source, panels)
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
        val fullDay: Boolean = false,
        val previousSession: Boolean = false,
    ) : MarketDataRepository {
        var reads = 0
        override suspend fun upsertBars(market: Market, bars: List<Bar>) = Unit
        override suspend fun getCoverage(symbol: String, timeframe: Timeframe, market: Market): BarCoverage? = null

        override suspend fun getBars(symbol: String, timeframe: Timeframe, market: Market, from: LocalDateTime, to: LocalDateTime): List<Bar> {
            reads++
            check(!readError)
            val start = LocalDateTime(2026, 10, if (adjacentMinute) 13 else 12, if (fullDay) 4 else 9, 0).toInstant(TimeZone.UTC)
            val step = when (timeframe) {
                Timeframe.TEN_SECONDS -> 10
                Timeframe.ONE_MINUTE -> 60
                Timeframe.DAILY -> 86400
            }
            val count = when {
                fullDay && timeframe != Timeframe.DAILY -> 16 * 3600 / step
                timeframe == Timeframe.TEN_SECONDS -> 275
                else -> 90
            }
            fun session(sessionStart: kotlin.time.Instant) = List(count) { index ->
                val time = (sessionStart + (index * step).seconds).toLocalDateTime(TimeZone.UTC)
                val minuteIndex = if (fullDay && timeframe == Timeframe.TEN_SECONDS) index / 6.0 else index.toDouble()
                val open = 10.3 + sin(minuteIndex * 0.12) * 0.16 + minuteIndex * 0.001
                val close = open + sin(index * 0.8) * 0.065
                Bar(symbol, timeframe, time, open, maxOf(open, close) + 0.025, minOf(open, close) - 0.02, close, 300L + index * (index % 7))
            }
            val current = session(start)
            val bars = if (previousSession) session(LocalDateTime(2026, 10, 9, 4, 0).toInstant(TimeZone.UTC)) + current else current
            return bars.filter {
                it.timestamp in from..to && !omitBar(timeframe, it.timestamp) &&
                    (!dropSecond || timeframe != Timeframe.TEN_SECONDS || it.timestamp != LocalDateTime(2026, 10, 12, 9, 30, 10))
            }
        }
    }
}
