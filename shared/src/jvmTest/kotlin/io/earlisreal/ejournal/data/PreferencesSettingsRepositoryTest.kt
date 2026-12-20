package io.earlisreal.ejournal.data

import io.earlisreal.ejournal.domain.marketdata.ChartTimeframe
import io.earlisreal.ejournal.ui.printing.PrintLayout
import io.earlisreal.ejournal.ui.printing.PrintOrientation
import io.earlisreal.ejournal.ui.printing.PrintModePreferences
import io.earlisreal.ejournal.ui.printing.PrintStyle
import io.earlisreal.ejournal.ui.printing.PrintTimeframePreference
import io.earlisreal.ejournal.ui.printing.TradePrintPreferences
import io.earlisreal.ejournal.ui.printing.loadTradePrintPreferences
import io.earlisreal.ejournal.ui.printing.saveTradePrintPreferences
import io.earlisreal.ejournal.ui.theme.ThemeMode
import java.util.prefs.Preferences
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PreferencesSettingsRepositoryTest {

    private val node: Preferences =
        Preferences.userRoot().node("io/earlisreal/ejournal/test-${System.nanoTime()}")

    @AfterTest
    fun cleanup() {
        node.removeNode()
        node.flush()
    }

    @Test
    fun analysisSidebarAndFillsRestoreIndependently() {
        val settings = PreferencesSettingsRepository(node)
        assertEquals(true, settings.getAnalysisSidebarOpen())
        assertEquals(false, settings.getAnalysisFillsExpanded())

        for (open in listOf(true, false)) {
            for (expanded in listOf(false, true)) {
                settings.setAnalysisSidebarOpen(open)
                settings.setAnalysisFillsExpanded(expanded)
                val reopened = PreferencesSettingsRepository(node)
                assertEquals(open, reopened.getAnalysisSidebarOpen())
                assertEquals(expanded, reopened.getAnalysisFillsExpanded())
            }
        }
    }

    @Test
    fun overlapVolumeDefaultsToOffAndPersistsWhenChanged() {
        val settings = PreferencesSettingsRepository(node)
        assertEquals(false, settings.getOverlapVolume())
        settings.setOverlapVolume(true)
        assertEquals(true, PreferencesSettingsRepository(node).getOverlapVolume())
        settings.setOverlapVolume(false)
        assertEquals(false, PreferencesSettingsRepository(node).getOverlapVolume())
    }

    @Test
    fun defaultsToSystemWhenUnset() {
        val repo = PreferencesSettingsRepository(node)
        assertEquals(ThemeMode.SYSTEM, repo.getThemeMode())
    }

    @Test
    fun persistsAndReadsBackThemeMode() {
        val repo = PreferencesSettingsRepository(node)
        repo.setThemeMode(ThemeMode.DARK)
        assertEquals(ThemeMode.DARK, PreferencesSettingsRepository(node).getThemeMode())
    }

    @Test
    fun fallsBackToSystemOnCorruptValue() {
        node.put("theme_mode", "not-a-real-mode")
        assertEquals(ThemeMode.SYSTEM, PreferencesSettingsRepository(node).getThemeMode())
    }

    @Test
    fun persistsAndReadsBackEtapeDatabasePath() {
        val repo = PreferencesSettingsRepository(node)
        repo.setEtapeDbPath("C:/data/etape.db")

        assertEquals("C:/data/etape.db", PreferencesSettingsRepository(node).getEtapeDbPath())
    }

    @Test
    fun clearingEtapeDatabasePathRestoresUnsetState() {
        val repo = PreferencesSettingsRepository(node)
        repo.setEtapeDbPath("C:/data/etape.db")
        repo.setEtapeDbPath(null)

        assertNull(PreferencesSettingsRepository(node).getEtapeDbPath())
    }

    @Test
    fun networkPreferencesDefaultSafelyAndRoundTrip() {
        val repo = PreferencesSettingsRepository(node)
        assertEquals(false, repo.getOnlineMarketDataEnabled())
        assertEquals(true, repo.getAutomaticUpdateChecksEnabled())
        assertNull(repo.getNetworkDisclosureVersion())
        assertNull(repo.getLastUpdateCheckEpochMillis())

        repo.setOnlineMarketDataEnabled(true)
        repo.setAutomaticUpdateChecksEnabled(false)
        repo.setNetworkDisclosureVersion(1)
        repo.setLastUpdateCheckEpochMillis(123L)

        val restored = PreferencesSettingsRepository(node)
        assertEquals(true, restored.getOnlineMarketDataEnabled())
        assertEquals(false, restored.getAutomaticUpdateChecksEnabled())
        assertEquals(1, restored.getNetworkDisclosureVersion())
        assertEquals(123L, restored.getLastUpdateCheckEpochMillis())
    }

    @Test
    fun printPreferencesRestoreBothModesAndSharedOptions() {
        val repo = PreferencesSettingsRepository(node)
        val style = PrintStyle(
            marginMm = 15,
            grayscale = true,
            showPnl = true,
            showMarkers = false,
            widerRightChart = true,
            highlightExtendedHours = false,
        )
        val panels = listOf(ChartTimeframe.WEEKLY, ChartTimeframe.DAILY, ChartTimeframe.ONE_MIN, ChartTimeframe.TEN_SEC)
        val dual = listOf(ChartTimeframe.FIFTEEN_MIN, ChartTimeframe.ONE_MIN)
        val analysis = PrintModePreferences(1, 1, PrintOrientation.PORTRAIT, PrintTimeframePreference(), dualTimeframes = dual)
        val selectedTrades = PrintModePreferences(6, 2, PrintOrientation.LANDSCAPE,
            PrintTimeframePreference(ChartTimeframe.ONE_MIN), panelTimeframes = panels)

        repo.saveTradePrintPreferences(TradePrintPreferences(analysis, selectedTrades, style))

        val restored = PreferencesSettingsRepository(node).loadTradePrintPreferences()
        assertEquals(analysis, restored.mode(false))
        assertNull(restored.mode(false).timeframeFor(ChartTimeframe.DAILY))
        assertEquals(selectedTrades, restored.mode(true))
        assertEquals(ChartTimeframe.ONE_MIN, restored.mode(true).timeframeFor(null))
        assertEquals(style, restored.style)
        val reduced = restored.selectedTrades.withTradeCount(3, 4)
        assertEquals(PrintLayout(3, 2, PrintOrientation.LANDSCAPE), reduced.layoutFor(null))
        assertEquals(panels, reduced.panelTimeframes)
    }

    @Test
    fun legacyBatchPairsFollowTheSavedLayout() {
        val repo = PreferencesSettingsRepository(node)
        val singlePair = listOf(ChartTimeframe.ONE_MIN, ChartTimeframe.TEN_SEC)
        val twoTradePair = listOf(ChartTimeframe.DAILY, ChartTimeframe.FIFTEEN_MIN)
        val layouts = listOf(
            Triple("DUAL_PORTRAIT", PrintLayout(1, 2), singlePair),
            Triple("DUAL_LANDSCAPE", PrintLayout(1, 2, PrintOrientation.LANDSCAPE), singlePair),
            Triple("TWO_TRADES_DUAL", PrintLayout(2, 2), twoTradePair),
            Triple("FOUR_TRADES", PrintLayout(4, 1), twoTradePair),
        )
        for ((legacy, expected, pair) in layouts) {
            repo.setTradePrintPreferencesJson(
                """{
                    "analysis": {"layout": "DUAL_PORTRAIT"},
                    "selectedTrades": {"layout": "$legacy"},
                    "dualTimeframes": ["ONE_MIN", "TEN_SEC"],
                    "twoTradeTimeframes": ["DAILY", "FIFTEEN_MIN"]
                }""".trimIndent(),
            )
            val restored = repo.loadTradePrintPreferences()
            assertEquals(PrintLayout(1, 2), restored.analysis.layoutFor(null))
            assertEquals(singlePair, restored.analysis.dualTimeframes)
            assertEquals(expected, restored.selectedTrades.layoutFor(null))
            assertEquals(pair, restored.selectedTrades.dualTimeframes)
        }
    }

    @Test
    fun legacySingleTradeBatchKeepsItsImplicitPair() {
        val repo = PreferencesSettingsRepository(node)
        repo.setTradePrintPreferencesJson(
            """{"selectedTrades":{"layout":"DUAL_LANDSCAPE"},"twoTradeTimeframes":["DAILY","FIVE_MIN"]}""",
        )
        assertEquals(
            listOf(ChartTimeframe.ONE_MIN, ChartTimeframe.TEN_SEC),
            repo.loadTradePrintPreferences().selectedTrades.dualTimeframes,
        )
    }

    @Test
    fun retiredLayoutsRestoreAsFourTimeframesAndKeepOtherPreferences() {
        val repo = PreferencesSettingsRepository(node)
        repo.setTradePrintPreferencesJson(
            """{
                "analysis": {"layout": "CONTEXT", "timeframe": {"value": "FIVE_MIN"}},
                "selectedTrades": {"layout": "SEQUENCE"},
                "panelTimeframes": ["WEEKLY", "DAILY", "FIFTEEN_MIN", "ONE_MIN"],
                "style": {"widerExecution": true, "showPnl": true}
            }""".trimIndent(),
        )

        val restored = repo.loadTradePrintPreferences()
        assertEquals(PrintLayout(1, 4), restored.analysis.layoutFor(null))
        assertEquals(PrintLayout(1, 4), restored.selectedTrades.layoutFor(null))
        assertEquals(ChartTimeframe.FIVE_MIN, restored.analysis.timeframeFor(null))
        assertEquals(listOf(ChartTimeframe.WEEKLY, ChartTimeframe.DAILY, ChartTimeframe.FIFTEEN_MIN, ChartTimeframe.ONE_MIN), restored.analysis.panelTimeframes)
        assertEquals(restored.analysis.panelTimeframes, restored.selectedTrades.panelTimeframes)
        assertEquals(PrintStyle(showPnl = true, widerRightChart = true), restored.style)
        assertTrue(restored.style.highlightExtendedHours)
        assertNull(restored.analysis.dualTimeframes)
    }

    @Test
    fun changingOnlyPrintStyleKeepsTheOpenChartAsTheDefaultTimeframe() {
        val repo = PreferencesSettingsRepository(node)
        assertEquals(TradePrintPreferences(), repo.loadTradePrintPreferences())
        repo.saveTradePrintPreferences(repo.loadTradePrintPreferences().copy(style = PrintStyle(showPnl = true)))

        val restored = PreferencesSettingsRepository(node).loadTradePrintPreferences()
        assertEquals(ChartTimeframe.FIVE_MIN, restored.mode(false).timeframeFor(ChartTimeframe.FIVE_MIN))
        assertNull(restored.mode(false).layoutFor(null))
        assertNull(restored.mode(true).timeframeFor(null))
    }

    @Test
    fun invalidPrintPreferencesFallBackToUsableDefaults() {
        val repo = PreferencesSettingsRepository(node)
        repo.setTradePrintPreferencesJson("{")
        assertEquals(TradePrintPreferences(), repo.loadTradePrintPreferences())

        repo.setTradePrintPreferencesJson("""{"panelTimeframes":["ONE_MIN"],"dualTimeframes":["FIFTEEN_MIN"],"style":{"marginMm":0,"grayscale":true}}""")
        assertEquals(TradePrintPreferences(style = PrintStyle(grayscale = true)), repo.loadTradePrintPreferences())
    }
}
