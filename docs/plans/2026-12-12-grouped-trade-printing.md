# Grouped trade chart printing

Add **By symbol and day** to the batch **Print charts…** preview. Trades close together can share candles on a full-width chart. The preview shows the resulting page count and adds panels or pages when the candles, fill markers, or fill key need more room.

The success case is a busy symbol with several trades in two short bursts. A landscape A4 sheet can carry two stacked execution charts with a key beside each chart. Ten selected trades would take three pages at four trades per page. The grouped layout should use fewer pages for this sample, with one page as the target if it passes the actual-size readability check.

## Batch preview and preferences

- Add **Per trade** and **By symbol and day** to the layout control in `TradePrintDialog.kt`. Use either batch entry point after selection. Trade Logs can pass checked rows directly or open the picker, and Reports uses the picker for its current group. Analysis uses its single-Position print flow.
- Save the last batch layout and grouped detail timeframe in `TradePrintPreferences.kt`. Older settings start in **Per trade**. Keep the individual layout’s saved trade count and timeframe assignments in their current fields. Use the batch’s selected orientation, with landscape as the initial grouped orientation when none has been saved.
- In grouped mode, show one detail timeframe picker with the existing intraday intervals and start at **1m**. Include **10s** in U.S. stock batches using native eTape bars. Continue to offer A4 orientation, margins, light or grayscale, **Show P&L**, and **Show entry/exit markers**. Apply the global volume overlap setting to grouped charts.
- Derive navigation and the enabled state of **Print…** and **Save PDF…** from the current rendered document. Key asynchronous work by the inputs it uses and cancel outdated loads, pagination, and renders. Changing layout, timeframe, selection, or paper geometry invalidates the previous page image and clamps the index once the new page count is ready. A canceled printer or PDF dialog returns to the same selection and settings.

## Selection, bars, and fill identity

### Build the symbol and date groups

Use the selected `ClosedPosition` values. A grouped Position must be fully closed (`isClosed`) and open and close on the same market-local calendar date (`classifyTradeType(position) == DAY`). Key each group by market, symbol, and that date within the active Portfolio. Both batch entry points already supply one Portfolio. Group headers use the stored market-local date, including New York for U.S. stocks. A one-Position group is valid. Overnight Positions and the realized portions of still-open Positions get individual charts at their usual timeframe.

Order groups by their first appearance in the selection. Within each group, number Positions by entry time, using selection order to break ties. Keep those numbers across panels and pages for the job. Build the printable fill list from the existing Transactions, preserving each scale-in and partial exit. Use Position direction with the Transaction’s buy or sell action to identify entry or exit.

A reversal can associate the same Transaction with the exit of one Position and the entry of another. Keep both references on one execution in the key. Distinct Transactions at the same time and price retain individual key entries. Treat all of these as print data derived from the selected Positions. The FIFO matcher and persisted Transaction model already provide the source data.

### Load and map chart data

1. Reuse `PositionChartData` and the market-data repository. Load each group's native source series once per print job and restrict grouped intraday windows to the group's date. Reuse its minute series through `BarAggregator` for 1m, 5m, and 15m. Preserve the current calendar and intraday framing path for individual charts.
2. For grouped 10s charts, read the stored native bars through `PositionChartData.bars`. Its `nativeTenSecondBars` method applies an all-fills coverage check for a single Position, so grouped print needs a coverage check for each proposed panel. Use the cached 1m series for fallback and for coarser overviews. Keep bar reads and prepared data separate from pagination so changing orientation or margins can reuse the data.
3. Map each timed Transaction to the candle with `start <= fill time < start + interval`, using sorted market-local bar timestamps. Reuse the containing-candle calculation from `PositionChartData` and `CanvasChartAdapter.kt` where applicable. The fill key uses the actual time and execution price, with seconds, any recorded fractional seconds, and price precision preserved. Prefer `verifiedExecutionInstant` converted using `marketClock`. Identify older stored intraday times as recorded times. For date-only fills or legacy midnight placeholders without a verified time, show **Time unavailable** and retain the price in the key. A verified execution at midnight uses its actual time.
4. Resolve fallback after proposing the detail windows. Keep native 10s for a window whose timed fills have containing candles. If 1m covers the whole affected window's timed fills, switch that window and label it **1m · 10s data unavailable**. With partial coverage across the two sources, preserve the native-covered fills and use 1m close-ups for fills that have only minute coverage. Keep the remaining fills in the key with **No candle** and give windows with missing bars a data-availability note. If a group contains only date-only fills, use available date-level context alongside its key. Distinguish read failures from absent data and propagate coroutine cancellation.

## Chart windows and page fitting

### Choose the time windows

1. Start with each Position's entry-to-exit span, including the bars for every fill. When the holding span itself is too wide for a readable full-width detail chart, make a compact overview for that span and seed close-ups at all its fills, including scale-ins and partial exits. Use the finest available coarser intraday interval that fits the overview. When the detail choice is already 15m, use the available 15m data for a compact overview if it fits. Use consecutive overview panels for a span too wide at the coarsest interval. Label an unavailable overview and retain the available close-ups.
2. Build panels in time order. Merge nearby required spans when the chart and its key fit together. Treat a gap as flat if no selected Position is open during it. Start a fresh window across long flat stretches, and print a separate time axis and time range for each window. Within a window, mark material gaps in the stored bars. At the edges, take context from adjacent candles and stop at a data gap or the end of the market-local date.
3. When a proposed panel is crowded, shorten the optional lead-in and follow-through first. If the required candles, labels, or key still overflow, favor a break at the widest flat gap that leaves a readable panel. Use a candle boundary for continuous activity. Divide an exceptionally crowded candle across repeated detail charts and label the continuation. Keep each fill in one detail key and retain the relevant candle in every continuation. Overview charts may provide numbered references without repeating the detailed key.

### Measure in physical points

- Use the actual printable A4 width and height with the selected orientation and effective page margins. Budget for headers, time and price axes, volume, the fill key, and any displaced marker labels. Divide Wickplot's resolved plot width by the visible candle count to check spacing. Check the drawable price height and label bounds in the same final geometry. Evaluate the amount of time shown at the chosen interval when deciding whether a hold needs an overview, even when the feed has gaps.
- Start calibration at **1.5 mm between candle centers**, **45 mm of drawable price height** for detail charts, **8 pt** minimum key and callout text, and **two to six context candles** at each edge where contiguous data allows. Use **30 minutes flat** as the first long-gap cutoff. These are implementation starting points to adjust against the A4 sample. A candidate also needs room for readable price/time labels and distinct fill callouts. Overview panels use their own smaller measured height.
- Measure text with the same logical density and font sizes used for rendering. Prefer a compact key with one or two columns as width allows. Wrap full values when necessary. Include all key rows and continuation headings in the fit calculation.
- Stack full-width chart blocks in their stable order, keeping each detail chart and its key together. Put the next group on the same page when its heading and first block fit. Carry the symbol and date onto each continuation page. Use the same page packing for standalone Position charts in a mixed selection. Reuse the current guard that enables printing and PDF export when the document has at least one chart with bars.

## Renderer and print pipeline

### Exact fill anchors

`TradePageRenderer.kt` draws with Wickplot. The resolved price axis, drawable area, compact candle snapping, and fill-aware price bounds are computed inside Wickplot 0.1.6. Start with a focused Wickplot change that exposes its measured plot and bar and price projection to an offscreen caller. Reuse the same resolved layout for drawing. Provide a way to include fill prices in that layout while eJournal supplies the visible markers. Keep Wickplot's existing draw overloads and put the numbering, label placement, and fill key in eJournal. Carry the resulting dependency version through `gradle/libs.versions.toml`.

- Anchor a mark at the rendered candle center and true execution price. Include displayed fills in the local price range so an execution outside the candle's high or low is still visible. Fit the price scale and print ticks independently for every panel.
- Use stable references such as `3a` and `3b` for differing fills of Position 3. The key gives each reference its entry or exit role, time, and price. Give an exact same-candle, same-price group one anchor and identify all its executions in the key. Keep separate anchors for distinct prices and move labels into nearby free space with leader lines. When a multi-fill reference grows too wide, use one compact reference whose key still shows the Position numbers.
- Keep marker roles legible in grayscale using text or shape. With **Show entry/exit markers** off, hide fill anchors, their labels, and the fill key, and size the range from candles. With **Show P&L** on, show the Position's existing net result once using the current P&L format. These controls operate independently.

### Use one paginated document for all outputs

- In `TradePrintDocument.kt`, give the document common A4 geometry and a page list. Retain `PrintLayout` for fixed per-trade slot geometry. A grouped page records its headings, chart windows, keys, and measured bounds in points. Keep grouping, window selection, and packing in `shared/commonMain`. Use the current JVM print text measurement and drawing code to supply the measured geometry.
- Branch on the page content in `TradePageRenderer.kt`. Use its same `renderTradePage` entry point for preview, `TradePdf.jvm.kt`, and `TradePrinter.jvm.kt`. Grouped bounds and label placement are determined once per document. The preview and the 300 DPI PDF and printer renders scale that document to their output resolutions.
- When the printer reports tighter margins, rebuild the grouped pages using those margins and the cached chart data. Show the adjusted page count and wait for the existing **Print adjusted pages** confirmation. If the printer dialog supplied a page range and repagination changed its mapping, reopen the dialog against the adjusted document so the range matches the preview. Render grouped jobs at actual size inside the validated bounds. If the driver reports materially tighter bounds during printing, surface that through the existing printer error path so it can be retried with a new preview.

## Implementation checkpoints

1. **Prove one grouped page.** Get the shared Wickplot geometry working in an offscreen A4 sample. Place several long and short entries and exits, including a fill outside the bar range and two labels that need to move. Verify the plot coordinates, grayscale legibility, and text at actual size before tuning density.
2. **Prepare grouped Positions and chart data.** Implement eligibility, numbering, Transaction references, cached source reads, and per-window coverage. Test the exact candle boundaries, reversal identity, date-only timing, and fallback independently of the UI.
3. **Plan pages and render them.** Implement detail windows, overview windows, key measurement, and ordered packing. Render the synthetic busy day, long hold, crowded fills, and mixed selection through the shared A4 renderer. Calibrate spacing and defaults on both orientations.
4. **Connect the preview and output.** Wire the grouped layout and preference through both batch callers. Exercise asynchronous settings changes, margin reflow, PDF, and direct printing using the same snapshots. Add grouped printing and its 10s fallback to the Trade chart printing entry in `README.md`.

## Verification

| Case | Expected result |
| --- | --- |
| Ten Positions of one symbol in two bursts | Fewer pages than four per page at the same timeframe, orientation, and margins. The gap between bursts is omitted. Each entry and exit can be located on the A4 output. |
| Dense 10s burst and a two-hour hold with several fills | The burst splits at readable spacing. The hold has coarser context and a detail view for every plotted fill. Panel labels show the actual interval. |
| Long, short, partial fills, and a reversal | Markers agree with the source Transaction candle and price. One reversal execution references both Positions. Same-price fills share an anchor and distinct prices keep their anchors. |
| One missing 10s panel, both bar sources missing, read error, and date-only fill | Fallback applies to the affected window. The key preserves the execution details known to eJournal and shows the appropriate status. Preview stays usable when another panel has data. |
| Mixed symbols, markets, dates, and Position status | Group boundaries use market, symbol, and market-local date, including fills near midnight and in extended hours. Only selected Positions appear. Overnight and still-open Positions have individual charts. Groups can share paper. |
| Portrait, landscape, 5/10/15 mm margins, printer adjustment, and page count changes | All blocks fit the effective margins and the chart stays with its key. The preview, PDF, and direct print match the settled page order and A4 geometry. |
| Preference restoration, existing print layouts, and visibility toggles | Older settings load in Per trade. Layout and timeframe choices round-trip. Analysis and fixed per-trade grids still pass their print tests. All four P&L and marker visibility combinations work in grouped print. |

Add `GroupedTradePrintingTest.kt` in `shared` for layout and fill cases, and extend `TradePrintingTest.kt` and `PreferencesSettingsRepositoryTest.kt` for renderer, PDF, and preference regressions. Reuse `EJOURNAL_PRINT_SAMPLES` to emit synthetic PNG and PDF samples during focused testing. Inspect at actual A4 size in color and grayscale, including a physical printer proof when available.

Run the targeted checks during implementation, then the JVM suite and build from the README.

```powershell
.\gradlew.bat :shared:jvmTest --tests "*GroupedTradePrintingTest" --tests "io.earlisreal.ejournal.ui.printing.TradePrintingTest" --tests "*PreferencesSettingsRepositoryTest"
.\gradlew.bat :shared:jvmTest
.\gradlew.bat build
```

## Implementation note

The grouped renderer uses a local projection bridge against the pinned Wickplot 0.1.6 artifact. The bridge shares the measured price axis and fill-aware range with drawing. It can move to Wickplot's public projection API when that API is released. The same-candle continuation test guards close fills whose anchors would otherwise overlap on paper.
