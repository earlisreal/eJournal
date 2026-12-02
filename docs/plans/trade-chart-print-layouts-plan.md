# Trade Chart Printing Plan

Print closed Positions on A4 for handwritten chart analysis and side-by-side pattern recognition. Use compact labels for the symbol, trade date, and timeframe. Leave the charts and the back of the sheet available for handwritten annotations.

## First Release

| Layout | Page | Chart arrangement |
| --- | --- | --- |
| Dual timeframe portrait | One Position on A4 portrait | 1m above 10s. Use about 40% of the chart height for 1m and 60% for 10s. Default for a single intraday Position with both timeframes available. |
| Full-page chart | One Position on A4 landscape | One selectable timeframe. Start with the timeframe open in Analysis, or the Position’s usual available timeframe when launched from a list. |
| Four-trade sheet | Up to four Positions on A4 landscape | A 2 × 2 grid with one chart per Position. Default to 1m for intraday and daily for swing when those bars are available. Reveal the timeframe on every tile and let the user choose a common timeframe for like-for-like comparison. Keep partial pages in the same grid. |

### Print Workflow

- Add **Print chart…** in Analysis for the open Position. Add **Print charts…** in Trade Logs with a selection step that starts from the current filtered, sorted rows. Use the same flow in a selected Reports group so the overview and cohort screens can serve the same review workflow. Show the selected count before preview, keep the source order, and require an explicit selection before opening a batch.
- Show the actual page layout, page count, and controls for navigating pages. The layout determines the A4 orientation. Offer 5, 10, and 15 mm margins with 10 mm selected initially. If the printer requires a larger printable margin, show the adjusted page for review before printing. Return to preview with a message if the driver cannot use the layout’s A4 paper size or orientation.
- Offer **Light** and **Grayscale** using a white background, solid candlesticks, and subtle gridlines. Keep volume aligned with the candles and make rising and falling candles distinguishable in grayscale. Keep the header and axes readable on the four-trade sheet.
- Make **Show P&L** and **Show entry/exit markers** independent switches. Start with P&L hidden and markers visible. In blind review, eliminate outcome cues from the sheet, including P&L colors and outcome labels in headers or chart legends. Hiding markers also removes their influence on the printed price range. Keep notes and journaling prompts off the page.
- Give preview a **Print…** action that opens the system print dialog and a **Save PDF…** action that writes A4 pages in the previewed orientation. Refresh preview as settings change and keep the user’s selections when they cancel either dialog.

### Chart Data and Missing Timeframes

- Use locally stored market data through the same timeframe mapping, aggregation, and fill placement as Analysis. Reuse wickplot’s trade-centered framing with context around the entry and exit. Page and chart geometry determine the final view, so desktop window size and Analysis zoom do not affect print output. Keep timestamps consistent with Analysis and suppress unverified execution times from printed labels.
- Treat 10s as available only when native eTape bars satisfy Analysis coverage checks. In a fixed dual-timeframe layout, keep the available chart and label the missing panel **10s data unavailable**. Offer the full-page 1m layout from preview when 1m is present. For a batch, mark each missing chart in its original slot and let the user change timeframe or remove that Position. Disable printing when the job has no chart data at all. Keep loading, missing history, and read errors distinct.

## Implementation Checkpoints

1. **Prove the rendering and print path.** Use synthetic 1m and 10s bars to render a portrait sheet and a dense four-trade sheet. Wickplot 0.1.4 already exposes the drawing function used by its offscreen rendering tests. Use it to render physical page bounds in JVM code and verify those bounds through a Windows print-to-PDF device. Check 5 and 10 mm margins, axis legibility, the grayscale palette, and printer cancellation before wiring up the full UI.
2. **Build the shared page model.** Keep layout, pagination, chart input, and print options in the shared module. Share bar loading, availability checks, and fill mapping with Analysis while retaining Analysis’s existing timeframe and navigation behavior. Derive print data from the selected Positions and stored bars.
3. **Wire up preview and printing.** Drive preview and JVM printing from the same immutable page model and renderer. Render preview at display resolution and rasterize only the requested print page at a resolution suitable for A4 printing, starting with 300 DPI. Load data and render out of the UI thread, cancel stale work when inputs change, and reuse bar reads within the job. Validate the selected printer’s imageable area and keep the layout and margins consistent with preview. Handle missing print services and failed print jobs in the preview.
4. **Connect the entry points.** Start with Analysis and the two single-Position layouts. Add selection from Trade Logs and Reports and the four-trade layout once the print path is verified. Document where to start printing and where 10s data comes from in the README.

## Further Layouts

| Layout | Page | Chart arrangement |
| --- | --- | --- |
| Dual timeframe landscape | One Position on A4 landscape | 1m and 10s side by side. Offer equal widths or 35% for 1m and 65% for 10s. |
| Context and execution | One Position on A4 landscape | 5m for broad context, 1m for the setup, and the largest panel for 10s execution. |
| Execution sequence | One Position on A4 landscape | A 1m overview above three 10s views around first entry, final exit, and the period immediately after exit. Require verified fill times for the execution anchors and show an explicit unavailable state for any missing view. |
| Additional sheet densities | Multiple Positions on A4 landscape | Add 2, 6, and 8 per page after checking candle, marker, and axis legibility on paper at each density. |

## Release Checks

- Verify portraits and landscapes, all three margin presets, and page counts for 1, 4, 5, and 9 selected Positions. Compare preview with saved PDF and printer output at A4 actual size. Check that driver margins do not clip or silently shrink the layout.
- Check long, short, multiple-fill, swing, and date-only trades. Include premarket activity, native 10s with incomplete coverage, missing 1m data, and a chart read error. Compare fixture candles and fills against Analysis. Confirm that all four combinations of P&L and marker visibility behave independently and that changing settings cannot print stale pages.
- Print color and grayscale samples at actual size. Check readable axes, distinguishable candle bodies, and enough space to annotate. Verify repeat print, cancellation, and an unavailable printer without losing the preview selections.
- Run the targeted chart, page-layout, and print-flow tests while iterating, then run `./gradlew :shared:jvmTest` and `./gradlew build` per the README.
