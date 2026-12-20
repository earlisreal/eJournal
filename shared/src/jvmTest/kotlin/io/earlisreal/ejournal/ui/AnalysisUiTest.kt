package io.earlisreal.ejournal.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import io.earlisreal.ejournal.data.PreferencesSettingsRepository
import io.earlisreal.ejournal.data.SqlDelightMarketDataRepository
import io.earlisreal.ejournal.data.SqlDelightPortfolioRepository
import io.earlisreal.ejournal.data.SqlDelightPositionNoteRepository
import io.earlisreal.ejournal.data.SqlDelightTagRepository
import io.earlisreal.ejournal.data.SqlDelightTransactionRepository
import io.earlisreal.ejournal.data.database.JvmDatabaseFactory
import io.earlisreal.ejournal.domain.ClosedPositionService
import io.earlisreal.ejournal.domain.PositionNoteService
import io.earlisreal.ejournal.domain.PositionTagService
import io.earlisreal.ejournal.domain.analytics.unambiguousEasternInstant
import io.earlisreal.ejournal.domain.marketdata.Bar
import io.earlisreal.ejournal.domain.marketdata.Timeframe
import io.earlisreal.ejournal.domain.model.Action
import io.earlisreal.ejournal.domain.model.ClosedPosition
import io.earlisreal.ejournal.domain.model.Market
import io.earlisreal.ejournal.domain.model.Tag
import io.earlisreal.ejournal.domain.model.Transaction
import io.earlisreal.ejournal.ui.screen.AnalysisScreen
import io.earlisreal.ejournal.ui.printing.AnalysisPrintView
import io.earlisreal.ejournal.ui.shell.Destination
import io.earlisreal.ejournal.ui.theme.AppTheme
import io.earlisreal.ejournal.ui.viewmodel.AnalysisLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDateTime
import java.nio.file.Files
import java.util.prefs.Preferences
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class, ExperimentalCoroutinesApi::class)
class AnalysisUiTest {
    private val prefs = Preferences.userRoot().node("io/earlisreal/ejournal/analysis-ui-${System.nanoTime()}")
    private val db = JvmDatabaseFactory.create(Files.createTempDirectory("analysis-ui").toFile())
    private val trades = SqlDelightTransactionRepository(db)
    private val portfolios = SqlDelightPortfolioRepository(db)
    private val tags = SqlDelightTagRepository(db)
    private val marketData = SqlDelightMarketDataRepository(db)
    private val notes = PositionNoteService(SqlDelightPositionNoteRepository(db))
    private val positions = PositionTagService(ClosedPositionService(trades, portfolios), tags)
    private val settings = PreferencesSettingsRepository(prefs)

    @BeforeTest fun setup() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @AfterTest fun cleanup() {
        Dispatchers.resetMain()
        prefs.removeNode()
        prefs.flush()
    }

    @Test fun threeFillPositionGivesMostOfTheAnalysisHeightToTheChart() = runTest {
        val fixture = referencePosition()
        val scene = scene(fixture, 1737, 925)
        try {
            frame(scene)
            val plot = scene.plot()
            println("Analysis chart bounds: ${plot.size}")
            assertTrue(plot.size.height >= 810, "Chart bounds were ${plot.size} in a 1737 × 925 Analysis content area")
            val openWidth = plot.size.width
            val openHeight = plot.size.height
            scene.click("Show fills")
            frame(scene)
            assertTrue(scene.plot().size.height <= openHeight - 95)
            scene.click("Hide Trades and Notes")
            frame(scene)
            assertEquals(281, scene.plot().size.width - openWidth)
            assertTrue(scene.nodes().any { it.text() == "▾ Fills (3)" })
            assertTrue(scene.nodes().any { it.text() == "1 / 1" && it.positionInRoot.x < scene.plot().size.width })
            assertFalse(scene.nodes().any { it.text() == "Notes" })
        } finally {
            scene.close()
        }
    }

    @Test fun closingSidebarSavesNotesAndKeyboardNavigationRemainsAvailable() = runTest {
        val fixture = referencePosition()
        val first = fixture.positions.single()
        val another = Transaction(0, fixture.portfolioId, "OMSW", LocalDateTime(2026, 12, 19, 9, 31), Action.BUY, 1.20, 66.0, 0.0)
        trades.insertOrEnrich(another.copy(externalId = "date-only-open"))
        trades.insertOrEnrich(another.copy(externalId = "date-only-close", action = Action.SELL, datetime = LocalDateTime(2026, 12, 19, 9, 33)))
        val cohort = positions.forPortfolio(fixture.portfolioId).sortedBy { it.entryDatetime }
        val scene = scene(fixture.copy(positions = cohort), 1260, 798)
        try {
            frame(scene)
            assertTrue(scene.nodes().any { it.text() == "Day · Dec 18 · 09:13:52" })
            assertTrue(scene.nodes().any { it.text().endsWith(" · Dec 19") })
            assertFalse(scene.nodes().any { it.text().contains("Dec 19 · 00:00:00") })
            val note = scene.nodes().single { it.config.getOrNull(SemanticsActions.SetText) != null }
            assertTrue(note.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("Saved before hiding")))
            scene.click("Hide Trades and Notes")
            frame(scene)
            assertEquals("Saved before hiding", notes.forPosition(first))
            assertFalse(settings.getAnalysisSidebarOpen())
            assertTrue(scene.sendKeyEvent(KeyEvent(Key.DirectionRight, KeyEventType.KeyDown)))
            frame(scene)
            assertTrue(scene.nodes().any { it.text() == "2 / 2" })
            scene.click("Next position")
            frame(scene)
            assertTrue(scene.nodes().any { it.text() == "1 / 2" })
            scene.click("Show Trades and Notes")
            frame(scene)
            val saved = scene.nodes().single { it.config.getOrNull(SemanticsProperties.EditableText) != null }
            assertEquals("Saved before hiding", saved.config[SemanticsProperties.EditableText].text)
        } finally {
            scene.close()
        }
    }

    @Test fun zoomedChartPrintRangeSurvivesSidebarAndFillsChanges() = runTest {
        val fixture = referencePosition()
        val bars = (0 until 240).map { minute ->
            Bar("OMSW", Timeframe.ONE_MINUTE, LocalDateTime(2026, 12, 18, 7 + minute / 60, minute % 60),
                1.20, 1.23, 1.14, 1.16, 1000L)
        }
        marketData.upsertBars(Market.US_STOCKS, bars)
        var printed = emptyList<AnalysisPrintView>()
        val scene = scene(fixture, 1260, 798, onPrint = { printed = it })
        try {
            frame(scene)
            for (attempt in 1..50) {
                if (scene.nodes().any { it.description() == "Reset chart 1" && it.config.getOrNull(SemanticsProperties.Disabled) == null }) break
                withContext(Dispatchers.Default) { delay(10) }
                frame(scene)
            }
            scene.click("Print chart…")
            val initial = printed.single()
            val plot = scene.plot()
            repeat(4) {
                scene.sendPointerEvent(PointerEventType.Scroll, plot.positionInRoot + Offset(190f, 100f),
                    Offset(0f, -1f), type = PointerType.Mouse)
                frame(scene)
            }
            scene.click("Print chart…")
            val zoomed = printed.single()
            assertNotEquals(initial, zoomed)
            scene.click("Show fills")
            frame(scene)
            scene.click("Hide Trades and Notes")
            frame(scene)
            scene.click("Print chart…")
            assertEquals(zoomed, printed.single())
            scene.clickDescription("Reset chart 1")
            frame(scene)
            scene.click("Print chart…")
            assertEquals(initial, printed.single())
        } finally {
            scene.close()
        }
    }

    @Test fun tradesListRevealsTheSelectedPositionAndRemembersItsScroll() = runTest {
        val fixture = referencePosition()
        val position = fixture.positions.single()
        val cohort = (1..30).map { index ->
            val label = "OMSW-$index"
            position.copy(symbol = label, transactions = position.transactions.map {
                it.copy(id = it.id + index * 10, symbol = label)
            })
        }
        val scene = scene(fixture.copy(positions = cohort), 1260, 700, initialIndex = 20)
        try {
            frame(scene)
            fun visiblePositions() = scene.nodes().filter { it.config.getOrNull(SemanticsProperties.Selected) != null }
                .flatMap { it.children.flatMap { child -> child.tree() } }
                .map { it.text() }
                .filter { it.startsWith("OMSW-") }

            val visible = visiblePositions()
            assertTrue("OMSW-21" in visible, "Visible Positions were $visible")
            assertFalse("OMSW-1" in visible)
            scene.click("Hide Trades and Notes")
            frame(scene)
            scene.click("Show Trades and Notes")
            frame(scene)
            assertEquals(visible, visiblePositions())
        } finally {
            scene.close()
        }
    }

    @Test fun narrowWindowsKeepTheChartAndControlsAccessible() = runTest {
        val fixture = referencePosition()
        val labeled = fixture.positions.single().copy(
            symbol = "LONG-SYMBOL-PERP", shares = 12345.1234567, profitLoss = 1234567.12,
            tags = (1L..14L).map { Tag(it, fixture.portfolioId, "Setup $it with a long name", "#6677DD") },
        )
        for ((width, height, scale) in listOf(
            Triple(1260, 798, 1f),
            Triple(920, 620, 1f),
            Triple(1020, 595, 1.25f),
            Triple(1004, 570, 1.5f),
        )) {
            val scene = scene(fixture.copy(positions = listOf(labeled)), width, height, scale)
            try {
                frame(scene)
                val plot = scene.plot()
                assertTrue(plot.size.height > 200, "Chart was ${plot.size} at $scale density")
                for (node in scene.nodes().filter { it.config.getOrNull(SemanticsActions.OnClick) != null }) {
                    assertTrue(node.positionInRoot.x >= 0 && node.positionInRoot.x + node.size.width <= width)
                }
                assertEquals(1, scene.nodes().count { it.description().startsWith("Chart 1 timeframe:") })
                assertTrue(scene.nodes().any { it.description() in listOf("Print chart…", "More chart actions") })
                assertTrue(scene.nodes().any { it.description() == "Edit Tags, 14 assigned" })
            } finally {
                scene.close()
            }
        }
    }

    @Test fun resizingClosesMenusFromTheOldHeaderAndKeepsTheTimeframeAccessible() = runTest {
        val scene = scene(referencePosition(), 1260, 798)
        try {
            frame(scene)
            val layout = "Layout: Single"
            scene.clickDescription(layout)
            frame(scene)
            assertTrue(scene.nodes().any { it.text() == "Dual" })
            scene.constraints = Constraints.fixed(600, 670)
            frame(scene)
            assertFalse(scene.nodes().any { it.text() == "Dual" })
            assertEquals(1, scene.nodes().count { it.description().startsWith("Chart 1 timeframe:") })
            assertTrue(scene.plot().size.height > 300)
        } finally {
            scene.close()
        }
    }

    @Test fun multipleChartsKeepTheirOwnTimeframeAndResetControls() = runTest {
        val scene = scene(referencePosition(), 1260, 798)
        try {
            frame(scene)
            var previous = AnalysisLayout.SINGLE
            for (layout in AnalysisLayout.entries.drop(1)) {
                scene.clickDescription("Layout: ${previous.label}")
                frame(scene)
                val option = scene.nodes().single { it.text() == layout.label }
                val button = generateSequence(option) { it.parent }
                    .first { it.config.getOrNull(SemanticsActions.OnClick) != null }
                invokeClick(button)
                frame(scene)
                previous = layout
                val nodes = scene.nodes()
                for (pane in 1..layout.paneCount) {
                    val plot = assertNotNull(nodes.singleOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == "analysis-plot-$pane" },
                        "$layout should display pane $pane. Visible controls ${nodes.map { it.description() }.filter { it.isNotEmpty() }}")
                    val timeframe = assertNotNull(nodes.singleOrNull { it.description().startsWith("Chart $pane timeframe:") }, "$layout timeframe $pane")
                    val reset = assertNotNull(nodes.singleOrNull { it.description() == "Reset chart $pane" }, "$layout reset $pane")
                    assertTrue(plot.size.height > 200, "$layout pane $pane has height ${plot.size.height}")
                    assertEquals(timeframe.positionInRoot.y, reset.positionInRoot.y)
                    assertTrue(timeframe.positionInRoot.x >= plot.positionInRoot.x)
                    assertTrue(reset.positionInRoot.x + reset.size.width <= plot.positionInRoot.x + plot.size.width)
                }
            }
        } finally {
            scene.close()
        }
    }

    private data class Fixture(val portfolioId: Long, val positions: List<ClosedPosition>)

    private suspend fun referencePosition(): Fixture {
        val portfolio = portfolios.insert("UI test", Market.US_STOCKS)
        val entry = Transaction(0, portfolio.id, "OMSW", LocalDateTime(2026, 12, 18, 9, 13, 52), Action.BUY, 1.20, 66.0, 0.0)
        testFill(entry)
        testFill(entry.copy(datetime = LocalDateTime(2026, 12, 18, 9, 15, 37), action = Action.SELL, shares = 33.0, price = 1.18))
        testFill(entry.copy(datetime = LocalDateTime(2026, 12, 18, 9, 15, 47), action = Action.SELL, shares = 33.0, price = 1.14))
        return Fixture(portfolio.id, positions.forPortfolio(portfolio.id))
    }

    private fun TestScope.scene(
        fixture: Fixture,
        width: Int,
        height: Int,
        scale: Float = 1f,
        initialIndex: Int = 0,
        onPrint: (List<AnalysisPrintView>) -> Unit = {},
    ) = ImageComposeScene(width, height, density = Density(scale), coroutineContext = coroutineContext) {
        val owner = remember {
            object : ViewModelStoreOwner {
                override val viewModelStore = ViewModelStore()
            }
        }
        DisposableEffect(owner) { onDispose { owner.viewModelStore.clear() } }
        CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
            AppTheme(darkTheme = scale > 1f) {
                AnalysisScreen(
                    fixture.positions, initialIndex, marketData, settings, notes, positions, tags, fixture.portfolioId,
                    isDarkTheme = scale > 1f, sourceDestination = Destination.DASHBOARD, onBack = {},
                    onPrint = { _, _, views -> onPrint(views) },
                )
            }
        }
    }

    private fun TestScope.frame(scene: ImageComposeScene) {
        repeat(3) {
            runCurrent()
            scene.render().close()
        }
    }

    private fun ImageComposeScene.plot() =
        nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == "analysis-plot-1" }

    private fun ImageComposeScene.click(label: String) =
        invokeClick(nodes().single { it.config.getOrNull(SemanticsActions.OnClick)?.label == label })

    private fun ImageComposeScene.clickDescription(label: String) =
        invokeClick(nodes().single { it.description() == label && it.config.getOrNull(SemanticsActions.OnClick) != null })

    private fun invokeClick(node: SemanticsNode) {
        assertTrue(assertNotNull(node.config[SemanticsActions.OnClick].action).invoke())
    }

    private suspend fun testFill(fill: Transaction) = trades.insertOrEnrich(
        fill.copy(externalId = fill.datetime.toString(), verifiedExecutionInstant = unambiguousEasternInstant(fill.datetime)),
    )

    private fun SemanticsNode.tree(): List<SemanticsNode> = listOf(this) + children.flatMap { it.tree() }
    private fun ImageComposeScene.nodes() = semanticsOwners.flatMap { it.unmergedRootSemanticsNode.tree() }
        .filter { it.boundsInRoot.width > 0 && it.boundsInRoot.height > 0 }
    private fun SemanticsNode.description() = config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString().orEmpty()
    private fun SemanticsNode.text() = config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }.orEmpty()
}
