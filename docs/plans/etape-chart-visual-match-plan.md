# eTape Chart Visual Match Plan

Ready for implementation review.

## Goal

Make the eJournal Analysis chart feel familiar after trading in eTape. Start with eTape's candle colors, then bring wickplot's candle proportions, volume placement, and axis styling closer to the eTape chart. Use wickplot as the chart renderer and preserve eJournal's trade-centered review workflow.

## Reference and baseline

- Use eTape's candlestick chart defaults in `ui/src/render/chart/tvTheme.ts` and `chartTheme.ts`. Rising candles are teal `#089981` and falling candles are red `#F23645` in both themes.
- Compare both apps with the same recorded US-stock OHLCV bars, visible time range, pane dimensions, and display scale. Capture 1-minute and 10-second examples in light and dark mode at a normal zoom and a dense zoom. Include an extended-hours transition and a set of known fill prices. Use a daily chart to check date labels and swing framing.
- Capture the current eJournal chart before styling it. The application pins wickplot `0.1.3`. Reconcile the wickplot checkout with the published `0.1.3` source before editing it so the release's background-band support is present in the implementation branch.

## Phase 1 — Match the palette in eJournal

1. Set the eTape up and down colors in the Analysis chart adapter's `ChartColors` mapping. Scope the colors to the chart so the app's semantic colors still represent P&L and other financial values.
2. Keep eJournal's existing green VWAP in light and dark mode. Match the theme-appropriate grid, axis, crosshair, and extended-hours shading where wickplot already exposes the styling. Continue deriving session bands from the Position's market and the chart's timestamps.
3. Use the existing eTape fill colors for buy, long-exit, and short-entry diamonds. Keep wickplot's chart styling independent of the Position's direction except for the fill marker mapping.
4. Verify the palette in both themes, then capture the same 1-minute and 10-second panes again. Use these captures to isolate the remaining renderer differences for Phase 2.

Phase 1 can ship using the existing wickplot release.

## Phase 2 — Improve the rendering in wickplot

Add a small, opt-in appearance configuration for the confirmed differences. Keep the current public entry points available and route them through the existing defaults. Let eJournal supply the values it wants from eTape. Keep plot geometry shared between the drawing function and pointer handling so grid lines, candles, fill diamonds, and the crosshair agree.

1. **Volume placement.** Add an option to reserve a bottom band for volume. Use the bottom 25% for eJournal's eTape appearance. Keep each volume bar aligned with its candle, fit prices to the area above the band, and use the same price transform for candles, overlays, and fill markers. Compare with eTape with Volume Overlap turned off.
2. **Candle proportions.** Adjust candle width, gaps, and wick thickness against the baseline at normal and dense zoom. Keep small candle bodies and flat candles visible. Check crisp placement at common Windows display scales.
3. **Axes and crosshair styling.** Use the baseline to tune grid spacing, right-axis width and text, and the crosshair's line and labels. Place ticks at useful time or date boundaries, show seconds where the 10-second chart needs them, and increase label spacing when the pane is narrow. Use the chart's supplied timestamps so a styling change cannot shift a fill or session boundary.
4. **Execution diamonds.** Compare their size and outline with eTape after the other changes. Adjust their appearance only where the comparison shows a material visual difference. Verify that each diamond remains centered on its actual fill price and candle.

## Phase 3 — Integrate the wickplot release

1. Verify the candidate library in its sample chart and in eJournal Analysis with a locally staged build. Exercise pan, cursor-anchored zoom, Reset, timeframe switching, and navigation between Positions.
2. Run wickplot's platform CI. Release through its existing Maven Central workflow when ready, then update the `wickplot` entry in eJournal's Gradle version catalog and remove the temporary local build substitution.
3. Repeat the side-by-side comparison using the published dependency. Record which visual differences were resolved and any differences still visible at normal review zoom.

Local review used the sibling wickplot checkout. The release builds against wickplot 0.1.4 from Maven Central.

## Verification and acceptance

- In **eJournal**, extend `CanvasChartAdapterTest` and `SessionBackgroundBandsTest` as applicable. Verify the exact eTape candle colors and eJournal's existing green VWAP in both themes, direction-aware fill colors, and session shading. Run targeted tests, then `./gradlew :shared:jvmTest` and `./gradlew build`.
- In **wickplot**, use existing viewport tests and the Skia render harness. Cover both volume layouts, x/y alignment after resizing and zooming, candle and wick readability, and labels that fit narrow panes. Run targeted tests, `./gradlew jvmTest`, and the existing multi-target CI build.
- For the **visual review**, confirm that the 1-minute and 10-second comparisons show the same candle palette, similarly readable candle gaps and wicks, and volume separated below price in both apps. Check legibility in both themes. Include one narrow pane and at least two Windows display scales.
- For **trade review**, check a long Position, a short Position, a Position with multiple fills, and a swing Position. Verify fill prices, VWAP, timestamps, session shading, initial trade framing, and Reset against the data and review flow used before the change.
