package io.earlisreal.ejournal.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.earlisreal.ejournal.data.repository.MarketDataRepository
import io.earlisreal.ejournal.data.repository.SettingsRepository
import io.earlisreal.ejournal.domain.analytics.TradeType
import io.earlisreal.ejournal.domain.analytics.classifyTradeType
import io.earlisreal.ejournal.domain.analytics.verifiedHoldSeconds
import io.earlisreal.ejournal.domain.marketdata.AggregatedChart
import io.earlisreal.ejournal.domain.marketdata.Bar
import io.earlisreal.ejournal.domain.marketdata.BarAggregator
import io.earlisreal.ejournal.domain.marketdata.ChartTimeframe
import io.earlisreal.ejournal.domain.marketdata.PositionChartData
import io.earlisreal.ejournal.domain.model.ClosedPosition
import io.earlisreal.ejournal.domain.model.Market
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AnalysisViewModel(
    private val marketDataRepo: MarketDataRepository,
    private val settings: SettingsRepository? = null,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    private val _state = MutableStateFlow(AnalysisState())
    val state = _state.asStateFlow()

    private val preferences = TradeType.entries.associateWith { settings.loadAnalysisChartPreferences(it) }.toMutableMap()
    private var positions = emptyList<ClosedPosition>()
    private var loadJob: Job? = null
    private var availabilityJob: Job? = null
    private var chartData = PositionChartData(marketDataRepo, cacheReads = true)
    private val loadedCharts = mutableMapOf<ChartTimeframe, AggregatedChart?>()
    private var nativeBars: List<Bar>? = null
    private var singleTimeframe: ChartTimeframe? = null

    fun init(positions: List<ClosedPosition>, index: Int, isDarkTheme: Boolean) {
        this.positions = positions
        _state.update { it.copy(isDarkTheme = isDarkTheme, vwapEnabled = true) }
        openPosition(index)
    }

    fun updateTheme(isDark: Boolean) {
        _state.update { it.copy(isDarkTheme = isDark) }
    }

    fun selectLayout(layout: AnalysisLayout) {
        val type = _state.value.position?.let(::classifyTradeType) ?: return
        val prefs = preferences.getValue(type)
        if (layout == prefs.layout || layout.paneCount > prefs.timeframes.size) return
        singleTimeframe = null
        savePreferences(type, prefs.copy(layout = layout))
        loadPanes()
    }

    fun selectTimeframe(tf: ChartTimeframe?, paneIndex: Int = 0) {
        val current = _state.value
        val type = current.position?.let(::classifyTradeType) ?: return
        val prefs = preferences.getValue(type)
        if (paneIndex !in current.panes.indices || tf == ChartTimeframe.TEN_SEC && !current.hasTenSecData) return
        if (type != TradeType.DAY && tf !in SWING_TIMEFRAMES) return
        if (prefs.layout == AnalysisLayout.SINGLE) {
            if (singleTimeframe == tf) return
            singleTimeframe = tf
        } else {
            if (prefs.timeframes[paneIndex] == tf) return
            val timeframes = prefs.timeframes.toMutableList().apply { this[paneIndex] = tf }
            savePreferences(type, prefs.copy(timeframes = timeframes))
        }
        loadPanes()
    }

    fun toggleVwap() {
        _state.update { it.copy(vwapEnabled = !it.vwapEnabled) }
    }

    fun navigatePrev() {
        if (positions.isNotEmpty()) navigateTo((_state.value.currentIndex - 1 + positions.size) % positions.size)
    }

    fun navigateNext() {
        if (positions.isNotEmpty()) navigateTo((_state.value.currentIndex + 1) % positions.size)
    }

    fun navigateTo(index: Int) {
        if (index in positions.indices && index != _state.value.currentIndex) openPosition(index)
    }

    private fun openPosition(index: Int) {
        loadJob?.cancel()
        availabilityJob?.cancel()
        chartData = PositionChartData(marketDataRepo, cacheReads = true)
        loadedCharts.clear()
        nativeBars = null
        singleTimeframe = null
        val current = _state.value
        val position = positions.getOrNull(index)
        if (position == null) {
            _state.value = AnalysisState(isDarkTheme = current.isDarkTheme, positionVersion = current.positionVersion + 1)
        } else {
            loadPanes(
                current.copy(
                    position = position,
                    currentIndex = index,
                    totalCount = positions.size,
                    positionVersion = current.positionVersion + 1,
                    hasTenSecData = false,
                ),
            )
            refreshNativeCoverage(position)
        }
    }

    private fun savePreferences(type: TradeType, prefs: AnalysisChartPreferences) {
        preferences[type] = prefs
        settings?.saveAnalysisChartPreferences(type, prefs)
    }

    private fun loadPanes(initialState: AnalysisState = _state.value) {
        val position = initialState.position ?: return
        val type = classifyTradeType(position)
        val prefs = preferences.getValue(type)
        val selected = if (prefs.layout == AnalysisLayout.SINGLE) listOf(singleTimeframe)
            else prefs.timeframes.take(prefs.layout.paneCount)
        val source = chartData

        fun updatePanes(state: AnalysisState): AnalysisState {
            val auto = when {
                type != TradeType.DAY -> ChartTimeframe.DAILY
                position.market == Market.US_STOCKS &&
                    position.verifiedHoldSeconds()?.let { it < 60.0 } == true &&
                    nativeBars?.isEmpty() != true -> ChartTimeframe.TEN_SEC
                else -> ChartTimeframe.ONE_MIN
            }
            val panes = selected.map { assigned ->
                val tf = assigned ?: auto
                AnalysisPane(
                    timeframe = tf,
                    automatic = assigned == null,
                    chartData = loadedCharts[tf],
                    loading = tf !in loadedCharts,
                    resolvingTimeframe = assigned == null && tf == ChartTimeframe.TEN_SEC && nativeBars == null,
                )
            }
            return state.copy(layout = prefs.layout, panes = panes, hasTenSecData = !nativeBars.isNullOrEmpty())
        }

        loadJob?.cancel()
        _state.value = updatePanes(initialState)
        loadJob = viewModelScope.launch {
            for (tf in _state.value.panes.map { it.timeframe }.distinct()) {
                if (tf in loadedCharts) continue
                val validatedNative = nativeBars
                if (tf == ChartTimeframe.TEN_SEC && validatedNative == null) continue
                loadedCharts[tf] = withContext(dispatcher) {
                    readMarketData {
                        val bars = if (tf == ChartTimeframe.TEN_SEC) validatedNative.orEmpty() else source.bars(position, tf)
                        val covered = bars.any { it.timestamp.date in position.entryDatetime.date..position.exitDatetime.date }
                        if (covered) BarAggregator.aggregate(bars, tf) else null
                    }
                }
                _state.update(::updatePanes)
            }
        }
    }

    private fun refreshNativeCoverage(position: ClosedPosition) {
        val source = chartData
        availabilityJob = viewModelScope.launch {
            val bars = withContext(dispatcher) {
                readMarketData { source.nativeTenSecondBars(position) }.orEmpty()
            }
            nativeBars = bars
            if (_state.value.panes.any { it.timeframe == ChartTimeframe.TEN_SEC }) {
                loadPanes()
            } else {
                _state.update { it.copy(hasTenSecData = bars.isNotEmpty()) }
            }
        }
    }

    private suspend fun <T> readMarketData(read: suspend () -> T): T? = try {
        read()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        System.err.println("[analysis] loadBars error: $e")
        null
    }
}
