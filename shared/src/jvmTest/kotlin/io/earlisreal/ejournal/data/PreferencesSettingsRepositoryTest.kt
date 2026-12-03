package io.earlisreal.ejournal.data

import io.earlisreal.ejournal.domain.marketdata.ChartTimeframe
import io.earlisreal.ejournal.ui.printing.PrintLayout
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

class PreferencesSettingsRepositoryTest {

    private val node: Preferences =
        Preferences.userRoot().node("io/earlisreal/ejournal/test-${System.nanoTime()}")

    @AfterTest
    fun cleanup() {
        node.removeNode()
        node.flush()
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
        val analysis = PrintModePreferences(PrintLayout.FULL_PAGE, PrintTimeframePreference())
        val selectedTrades = PrintModePreferences(PrintLayout.SIX_TRADES, PrintTimeframePreference(ChartTimeframe.ONE_MIN))
        val style = PrintStyle(marginMm = 15, grayscale = true, showPnl = true, showMarkers = false, widerExecution = true)
        val panels = listOf(ChartTimeframe.WEEKLY, ChartTimeframe.DAILY, ChartTimeframe.ONE_MIN, ChartTimeframe.TEN_SEC)

        repo.saveTradePrintPreferences(repo.loadTradePrintPreferences().withMode(false, analysis))
        repo.saveTradePrintPreferences(repo.loadTradePrintPreferences().withMode(true, selectedTrades))
        repo.saveTradePrintPreferences(repo.loadTradePrintPreferences().copy(style = style, panelTimeframes = panels))

        val restored = PreferencesSettingsRepository(node).loadTradePrintPreferences()
        assertEquals(analysis, restored.mode(false))
        assertNull(restored.mode(false).timeframeFor(ChartTimeframe.DAILY))
        assertEquals(selectedTrades, restored.mode(true))
        assertEquals(ChartTimeframe.ONE_MIN, restored.mode(true).timeframeFor(null))
        assertEquals(style, restored.style)
        assertEquals(panels, restored.panelTimeframes)
    }

    @Test
    fun changingOnlyPrintStyleKeepsTheOpenChartAsTheDefaultTimeframe() {
        val repo = PreferencesSettingsRepository(node)
        assertEquals(TradePrintPreferences(), repo.loadTradePrintPreferences())
        repo.saveTradePrintPreferences(repo.loadTradePrintPreferences().copy(style = PrintStyle(showPnl = true)))

        val restored = PreferencesSettingsRepository(node).loadTradePrintPreferences()
        assertEquals(ChartTimeframe.FIVE_MIN, restored.mode(false).timeframeFor(ChartTimeframe.FIVE_MIN))
        assertNull(restored.mode(false).layout)
        assertNull(restored.mode(true).timeframeFor(null))
    }

    @Test
    fun invalidPrintPreferencesFallBackToUsableDefaults() {
        val repo = PreferencesSettingsRepository(node)
        repo.setTradePrintPreferencesJson("{")
        assertEquals(TradePrintPreferences(), repo.loadTradePrintPreferences())

        repo.setTradePrintPreferencesJson("""{"panelTimeframes":["ONE_MIN"],"style":{"marginMm":0,"grayscale":true}}""")
        assertEquals(TradePrintPreferences(style = PrintStyle(grayscale = true)), repo.loadTradePrintPreferences())
    }
}
