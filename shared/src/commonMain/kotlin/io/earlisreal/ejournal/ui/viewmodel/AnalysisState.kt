package io.earlisreal.ejournal.ui.viewmodel

import io.earlisreal.ejournal.domain.marketdata.AggregatedChart
import io.earlisreal.ejournal.domain.marketdata.ChartTimeframe
import io.earlisreal.ejournal.domain.model.ClosedPosition

enum class AnalysisLayout(val label: String, val paneCount: Int) {
    SINGLE("Single", 1),
    DUAL("Dual", 2),
    THREE_LEFT("Three charts · Large left", 3),
    THREE_TOP("Three charts · Large top", 3),
    FOUR("Four charts", 4),
}

data class AnalysisPane(
    val timeframe: ChartTimeframe,
    val automatic: Boolean = false,
    val chartData: AggregatedChart? = null,
    val loading: Boolean = true,
    val resolvingTimeframe: Boolean = false,
)

data class AnalysisState(
    val position: ClosedPosition? = null,
    val currentIndex: Int = 0,
    val totalCount: Int = 0,
    val layout: AnalysisLayout = AnalysisLayout.SINGLE,
    val panes: List<AnalysisPane> = emptyList(),
    val positionVersion: Long = 0,
    val vwapEnabled: Boolean = true,
    val isDarkTheme: Boolean = true,
    val hasTenSecData: Boolean = false,
)
