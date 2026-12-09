# Analysis multi-chart layouts

## Accepted design

- Every pane shows the selected Position and its fills. Trade navigation updates and reframes the whole grid.
- Day Positions offer Single, equal side-by-side Dual, full-height left with two stacked on the right, full-width top with two side by side below, and an equal 2×2 grid. Swing Positions offer Single and Dual.
- Start in Single. Save the last layout separately for Day and Swing Positions. Multi-chart layouts share ordered pane assignments within each trade type, including assignments for panes temporarily hidden by a smaller layout.
- Start Day multi-chart panes at Auto, 5m, 15m, and Daily in slot order. Swing Dual starts at Daily and Weekly. Single uses the automatic timeframe when opening each Position. For a sub-minute US-stock Day Position, Auto uses 10s with complete coverage or 1m otherwise.
- Give each pane a timeframe picker and Reset action. Allow duplicate timeframes and independent pan, zoom, and crosshairs. Preserve the viewport for panes that stay visible in a layout change. Reframe a pane when it appears or changes timeframe.
- Show unavailable market data in the affected pane and keep its picker accessible. Apply one VWAP toggle to visible intraday panes.
- Focus charts hides the trade list, note editor, and fill details while keeping the header and navigation. It stays active while stepping through Positions and defaults to off on reopening Analysis.
- Print opens the existing dialog using the first pane's actual timeframe. The dialog owns the print layout and its timeframe selections.

## Implementation and verification

1. Extend Analysis state and preferences through the existing ViewModel and settings repository. Use Position-scoped market-data caching and publish pane results as they load.
2. Arrange stable pane compositions inside the Analysis chart area and reuse the existing wickplot adapter. Flush a pending note before hiding the editor.
3. Exercise layout and preference restoration, missing pane data, and the existing 10s fallback with focused JVM tests. Run the shared JVM suite and assemble the desktop app.
