package io.earlisreal.ejournal.ui.viewmodel

import io.earlisreal.ejournal.data.repository.SettingsRepository
import io.earlisreal.ejournal.domain.analytics.TradeType
import io.earlisreal.ejournal.domain.marketdata.ChartTimeframe

internal data class AnalysisChartPreferences(
    val layout: AnalysisLayout,
    val timeframes: List<ChartTimeframe?>,
)

internal val DAY_TIMEFRAMES = ChartTimeframe.entries
internal val SWING_TIMEFRAMES = listOf(ChartTimeframe.DAILY, ChartTimeframe.WEEKLY)

internal fun SettingsRepository?.loadAnalysisChartPreferences(type: TradeType): AnalysisChartPreferences {
    val day = type == TradeType.DAY
    val allowed = if (day) DAY_TIMEFRAMES else SWING_TIMEFRAMES
    val defaults = if (day) {
        listOf(null, ChartTimeframe.FIVE_MIN, ChartTimeframe.FIFTEEN_MIN, ChartTimeframe.DAILY)
    } else {
        SWING_TIMEFRAMES
    }
    val values = this?.getAnalysisChartPreferences(day)?.split(',')
    val layout = AnalysisLayout.entries.firstOrNull { it.name == values?.firstOrNull() }
        ?.takeIf { it.paneCount <= defaults.size } ?: AnalysisLayout.SINGLE
    val timeframes = defaults.mapIndexed { index, default ->
        val value = values?.getOrNull(index + 1)
        if (day && value == "AUTO") null else allowed.firstOrNull { it.name == value } ?: default
    }
    return AnalysisChartPreferences(layout, timeframes)
}

internal fun SettingsRepository.saveAnalysisChartPreferences(type: TradeType, preferences: AnalysisChartPreferences) {
    val values = listOf(preferences.layout.name) + preferences.timeframes.map { it?.name ?: "AUTO" }
    setAnalysisChartPreferences(type == TradeType.DAY, values.joinToString(","))
}
