package io.earlisreal.ejournal.ui.viewmodel

import io.earlisreal.ejournal.domain.analytics.verifiedHoldSeconds
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.earlisreal.ejournal.data.repository.MarketDataRepository
import io.earlisreal.ejournal.domain.analytics.TradeType
import io.earlisreal.ejournal.domain.analytics.classifyTradeType
import io.earlisreal.ejournal.domain.marketdata.BarAggregator
import io.earlisreal.ejournal.domain.marketdata.ChartTimeframe
import io.earlisreal.ejournal.domain.marketdata.PositionChartData
import io.earlisreal.ejournal.domain.model.ClosedPosition
import io.earlisreal.ejournal.domain.model.Market
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class AnalysisViewModel(
    marketDataRepo: MarketDataRepository,
) : ViewModel() {

    private val chartData = PositionChartData(marketDataRepo)
    private val _state = MutableStateFlow(AnalysisState())
    val state: StateFlow<AnalysisState> = _state.asStateFlow()

    private var positions: List<ClosedPosition> = emptyList()
    private var loadJob: Job? = null
    private var loadGeneration = 0L
    private var availabilityJob: Job? = null
    private var availabilityGeneration = 0L

    fun init(positions: List<ClosedPosition>, index: Int, isDarkTheme: Boolean) {
        this.positions = positions
        val position = positions.getOrNull(index)
        if (position == null) {
            loadGeneration++
            loadJob?.cancel()
            availabilityJob?.cancel()
            availabilityGeneration++
            loadJob = null
            availabilityJob = null
            _state.value = AnalysisState(isDarkTheme = isDarkTheme)
            return
        }
        val defaultTf = defaultTimeframe(position)
        _state.value = AnalysisState(
            position        = position,
            currentIndex    = index,
            totalCount      = positions.size,
            activeTimeframe = defaultTf,
            vwapEnabled     = true,
            isDarkTheme     = isDarkTheme,
            loading         = true,
        )
        refreshAvailability(position, index)
        loadBars(position, defaultTf)
    }

    fun updateTheme(isDark: Boolean) {
        _state.value = _state.value.copy(isDarkTheme = isDark)
    }

    fun selectTimeframe(tf: ChartTimeframe) {
        val position = _state.value.position ?: return
        if (tf == ChartTimeframe.TEN_SEC && !_state.value.hasTenSecData) return
        if (tf in INTRADAY_MINUTE && !_state.value.has1MinData) return
        _state.value = _state.value.copy(
            activeTimeframe = tf, loading = true, chartData = null, noDataForTimeframe = false,
        )
        loadBars(position, tf)
    }

    fun toggleVwap() {
        _state.value = _state.value.copy(vwapEnabled = !_state.value.vwapEnabled)
    }

    // Wrap-around: from the first trade, prev jumps to the last; from the last, next jumps to
    // the first. Keeps the ◀ ▶ buttons and arrow keys cycling continuously.
    fun navigatePrev() {
        val size = positions.size
        if (size == 0) return
        navigateTo((_state.value.currentIndex - 1 + size) % size)
    }

    fun navigateNext() {
        val size = positions.size
        if (size == 0) return
        navigateTo((_state.value.currentIndex + 1) % size)
    }

    fun navigateTo(index: Int) {
        if (index < 0 || index >= positions.size) return
        val position = positions[index]
        val tf = defaultTimeframe(position)
        _state.value = _state.value.copy(
            position = position, currentIndex = index,
            activeTimeframe = tf, loading = true, chartData = null, noDataForTimeframe = false,
        )
        refreshAvailability(position, index)
        loadBars(position, tf)
    }

    private fun loadBars(position: ClosedPosition, tf: ChartTimeframe) {
        loadJob?.cancel()
        val generation = ++loadGeneration
        loadJob = viewModelScope.launch(Dispatchers.Default) {
            if (generation != loadGeneration) return@launch
            _state.update { it.copy(loading = true) }
            try {
                val rawBars = chartData.bars(position, tf)
                if (generation != loadGeneration) return@launch
                if (rawBars.isEmpty()) {
                    _state.update { it.copy(loading = false, noDataForTimeframe = true) }
                    return@launch
                }
                val aggregated = BarAggregator.aggregate(rawBars, tf)
                if (generation != loadGeneration) return@launch
                _state.update { it.copy(loading = false, chartData = aggregated, noDataForTimeframe = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (generation != loadGeneration) return@launch
                System.err.println("[analysis] loadBars error: $e")
                _state.update { it.copy(loading = false, noDataForTimeframe = true) }
            }
        }
    }

    private fun defaultTimeframe(position: ClosedPosition): ChartTimeframe =
        when {
            isSubMinuteDayPosition(position) -> ChartTimeframe.TEN_SEC
            classifyTradeType(position) == TradeType.DAY -> ChartTimeframe.ONE_MIN
            else -> ChartTimeframe.DAILY
        }

    private fun isSubMinuteDayPosition(position: ClosedPosition): Boolean =
        position.market == Market.US_STOCKS &&
            classifyTradeType(position) == TradeType.DAY &&
            position.verifiedHoldSeconds()?.let { it < 60.0 } == true

    private fun refreshAvailability(position: ClosedPosition, index: Int) {
        availabilityJob?.cancel()
        val generation = ++availabilityGeneration
        availabilityJob = viewModelScope.launch(Dispatchers.Default) {
            val has1Min = chartData.hasMinuteCoverage(position)
            val hasTenSec = chartData.nativeTenSecondBars(position).isNotEmpty()
            if (generation == availabilityGeneration && _state.value.currentIndex == index) {
                var fallBackToOneMinute = false
                _state.update { current ->
                    fallBackToOneMinute = isSubMinuteDayPosition(position) && !hasTenSec && current.activeTimeframe == ChartTimeframe.TEN_SEC
                    current.copy(
                        has1MinData = has1Min,
                        hasTenSecData = hasTenSec,
                        activeTimeframe = if (fallBackToOneMinute) ChartTimeframe.ONE_MIN else current.activeTimeframe,
                        loading = if (fallBackToOneMinute) true else current.loading,
                        chartData = if (fallBackToOneMinute) null else current.chartData,
                        noDataForTimeframe = if (fallBackToOneMinute) false else current.noDataForTimeframe,
                    )
                }
                if (fallBackToOneMinute) loadBars(position, ChartTimeframe.ONE_MIN)
            }
        }
    }

    private companion object {
        private val INTRADAY_MINUTE = setOf(
            ChartTimeframe.ONE_MIN,
            ChartTimeframe.FIVE_MIN,
            ChartTimeframe.FIFTEEN_MIN,
        )
    }
}
