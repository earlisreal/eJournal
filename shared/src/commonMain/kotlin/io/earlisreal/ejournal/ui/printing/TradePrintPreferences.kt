package io.earlisreal.ejournal.ui.printing

import io.earlisreal.ejournal.data.repository.SettingsRepository
import io.earlisreal.ejournal.domain.marketdata.ChartTimeframe
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement

internal val printMarginOptions = listOf(5, 10, 15)

@Serializable
internal enum class BatchPrintLayout(val label: String) {
    PER_TRADE("Per trade"),
    BY_SYMBOL_AND_DAY("By symbol and day"),
}

@Serializable
internal data class TradePrintPreferences(
    val analysis: PrintModePreferences = PrintModePreferences(),
    val selectedTrades: PrintModePreferences = PrintModePreferences(),
    val style: PrintStyle = PrintStyle(),
) {
    fun mode(selectPositions: Boolean): PrintModePreferences = if (selectPositions) selectedTrades else analysis

    fun withMode(selectPositions: Boolean, mode: PrintModePreferences): TradePrintPreferences =
        if (selectPositions) copy(selectedTrades = mode) else copy(analysis = mode)
}

@Serializable
internal data class PrintModePreferences(
    val tradesPerPage: Int? = null,
    val timeframesPerTrade: Int? = null,
    val orientation: PrintOrientation? = null,
    val timeframe: PrintTimeframePreference? = null,
    val dualTimeframes: List<ChartTimeframe>? = null,
    val panelTimeframes: List<ChartTimeframe>? = null,
    val batchLayout: BatchPrintLayout = BatchPrintLayout.PER_TRADE,
    val groupedTimeframe: ChartTimeframe = ChartTimeframe.ONE_MIN,
) {
    fun layoutFor(defaultLayout: PrintLayout?): PrintLayout? {
        val trades = tradesPerPage ?: defaultLayout?.perPage ?: return null
        val count = timeframesPerTrade ?: defaultLayout?.timeframesPerTrade ?: return null
        return PrintLayout(trades, count, orientation ?: defaultPrintOrientation(trades, count))
    }

    fun withTradeCount(trades: Int, count: Int): PrintModePreferences =
        copy(tradesPerPage = trades, timeframesPerTrade = count.coerceAtMost(timeframeCountOptions(trades).last()))

    fun validated(batch: Boolean): PrintModePreferences {
        val trades = tradesPerPage?.takeIf { it in tradesPerPageOptions && (batch || it == 1) }
        return copy(
            tradesPerPage = trades,
            timeframesPerTrade = timeframesPerTrade?.takeIf { it in timeframeCountOptions(trades ?: if (batch) DEFAULT_BATCH_TRADES_PER_PAGE else 1) },
            dualTimeframes = dualTimeframes?.takeIf { it.size == 2 },
            panelTimeframes = panelTimeframes?.takeIf { it.size == 4 },
            groupedTimeframe = groupedTimeframe.takeIf { it in groupedTimeframes } ?: ChartTimeframe.ONE_MIN,
        )
    }

    fun timeframeFor(openChartTimeframe: ChartTimeframe?): ChartTimeframe? =
        if (timeframe == null) openChartTimeframe else timeframe.value
}

// A present choice with a null value represents an explicit selection of Automatic.
@Serializable
internal data class PrintTimeframePreference(val value: ChartTimeframe? = null)

private val printPreferencesJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
}

internal fun SettingsRepository.loadTradePrintPreferences(): TradePrintPreferences {
    val defaults = TradePrintPreferences()
    val json = getTradePrintPreferencesJson() ?: return defaults
    val restored = try {
        val saved = printPreferencesJson.parseToJsonElement(json)
        printPreferencesJson.decodeFromJsonElement<TradePrintPreferences>(migratePrintLayouts(saved))
    } catch (_: SerializationException) {
        return defaults
    }
    return restored.copy(
        analysis = restored.analysis.validated(batch = false),
        selectedTrades = restored.selectedTrades.validated(batch = true),
        style = restored.style.copy(
            marginMm = restored.style.marginMm.takeIf { it in printMarginOptions } ?: defaults.style.marginMm,
        ),
    )
}

private fun migratePrintLayouts(saved: JsonElement): JsonElement {
    val preferences = saved as? JsonObject ?: return saved
    val updated = preferences.toMutableMap()
    for (key in listOf("analysis", "selectedTrades")) {
        val mode = (preferences[key] as? JsonObject).orEmpty().toMutableMap()
        val legacyName = (mode.remove("layout") as? JsonPrimitive)?.content
        val legacyLayout = when (legacyName) {
            "DUAL_PORTRAIT" -> PrintLayout(1, 2)
            "DUAL_LANDSCAPE" -> PrintLayout(1, 2, PrintOrientation.LANDSCAPE)
            "FULL_PAGE" -> PrintLayout(1, 1)
            "FOUR_TIMEFRAMES", "CONTEXT", "SEQUENCE" -> PrintLayout(1, 4)
            "TWO_TRADES" -> PrintLayout(2, 1)
            "TWO_TRADES_DUAL" -> PrintLayout(2, 2)
            "FOUR_TRADES" -> PrintLayout(4, 1)
            "SIX_TRADES" -> PrintLayout(6, 1)
            "EIGHT_TRADES" -> PrintLayout(8, 1)
            else -> null
        }
        if (legacyLayout != null) {
            mode.getOrPut("tradesPerPage") { JsonPrimitive(legacyLayout.perPage) }
            mode.getOrPut("timeframesPerTrade") { JsonPrimitive(legacyLayout.timeframesPerTrade) }
            mode.getOrPut("orientation") { printPreferencesJson.encodeToJsonElement(legacyLayout.orientation) }
        }
        val legacySinglePair = (preferences["dualTimeframes"] as? JsonArray)?.takeIf { it.size == 2 }
        val legacyBatchPair = (preferences["twoTradeTimeframes"] as? JsonArray)?.takeIf { it.size == 2 }
        val dual = when {
            key == "analysis" -> legacySinglePair
            legacyLayout?.perPage == 1 && legacyLayout.timeframesPerTrade == 2 ->
                legacySinglePair ?: printPreferencesJson.encodeToJsonElement(analysisDualTimeframes)
            else -> legacyBatchPair
        }
        if (dual != null) mode.getOrPut("dualTimeframes") { dual }
        preferences["panelTimeframes"]?.let { mode.getOrPut("panelTimeframes") { it } }
        updated[key] = JsonObject(mode)
    }
    return JsonObject(updated)
}

internal fun SettingsRepository.saveTradePrintPreferences(preferences: TradePrintPreferences) {
    setTradePrintPreferencesJson(printPreferencesJson.encodeToString(preferences))
}
