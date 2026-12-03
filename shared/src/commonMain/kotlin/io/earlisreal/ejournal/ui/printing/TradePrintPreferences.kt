package io.earlisreal.ejournal.ui.printing

import io.earlisreal.ejournal.data.repository.SettingsRepository
import io.earlisreal.ejournal.domain.marketdata.ChartTimeframe
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

internal val printMarginOptions = listOf(5, 10, 15)

@Serializable
internal data class TradePrintPreferences(
    val analysis: PrintModePreferences = PrintModePreferences(),
    val selectedTrades: PrintModePreferences = PrintModePreferences(),
    val panelTimeframes: List<ChartTimeframe>? = null,
    val style: PrintStyle = PrintStyle(),
) {
    fun mode(selectPositions: Boolean): PrintModePreferences = if (selectPositions) selectedTrades else analysis

    fun withMode(selectPositions: Boolean, mode: PrintModePreferences): TradePrintPreferences =
        if (selectPositions) copy(selectedTrades = mode) else copy(analysis = mode)
}

@Serializable
internal data class PrintModePreferences(
    val layout: PrintLayout? = null,
    val timeframe: PrintTimeframePreference? = null,
) {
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
        printPreferencesJson.decodeFromString<TradePrintPreferences>(json)
    } catch (_: SerializationException) {
        return defaults
    }
    return restored.copy(
        panelTimeframes = restored.panelTimeframes?.takeIf { it.size == 4 },
        style = restored.style.copy(
            marginMm = restored.style.marginMm.takeIf { it in printMarginOptions } ?: defaults.style.marginMm,
        ),
    )
}

internal fun SettingsRepository.saveTradePrintPreferences(preferences: TradePrintPreferences) {
    setTradePrintPreferencesJson(printPreferencesJson.encodeToString(preferences))
}
