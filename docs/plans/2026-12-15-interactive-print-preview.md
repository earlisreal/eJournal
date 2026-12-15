# Interactive Print Preview

Choose which candles, prices and overlays appear on paper or in a PDF. Edit directly on the A4 preview from Analysis, Trade Logs or Reports, including regular batches and sheets grouped by symbol and day.

For example, keep a 5m overview wide enough to show the setup and turn on VWAP. Enlarge a 10s chart, zoom in on the entry and hide its volume. Return to the page to see both charts as they will print. Another 10s chart on the same sheet can show the exit.

## Editing a chart

Open with the existing automatic print layout and framing. Each Print Chart is independent, including repeated overviews on different sheets. Enlarging a chart preserves its printed proportions and visible ranges. Edits in either view take effect immediately.

| Action | Result |
| --- | --- |
| Roll the wheel over the plot | Zoom in time around the candle under the pointer. |
| Drag the plot | Pan across loaded candles. Vertical movement also shifts the price range and switches to manual price scaling. |
| Drag the time axis | Change candle spacing within the chart. |
| Drag the price axis | Stretch or compress the price range and switch to manual price scaling. |
| Choose **Auto price** | Fit prices to visible candles and enabled fill markers while retaining the time range. |
| Choose **Reset framing** | Restore the automatic print time range and Auto price for this chart. Keep its overlay choices. |
| Choose **Undo** or **Redo** | Step through chart edits, including changes made while enlarged. |

Start with Auto price. Once adjusted manually, the price range stays fixed during horizontal pan and zoom. Stop at the loaded history boundaries. Keep the chart area available for candles and omit dedicated note space.

Allow a close-up to exclude fills. With markers enabled, show a preview-only notice when a fill visible in the automatic view falls outside the edited time or price range. Clear it when those fills return. Suppress it when markers are hidden. A detail chart that originally covered only the entry should start without a warning about the exit.

## Use Analysis view

When the preview opens from Analysis, keep the existing first-pane timeframe behavior. Offer **Use Analysis view** on a Print Chart when a ready Analysis pane shows the same Position and timeframe. Use the actual timeframe selected by Auto.

- With one match, copy its visible candle range directly. With several matches, let the trader choose by pane number and visible times.
- Fit price to the copied range. Keep the print layout, overlays and other charts unchanged. Analysis itself stays untouched.
- Omit unavailable or still-loading panes. If the selected range cannot be matched in the print data, keep the current framing and explain why.

## VWAP and volume

Each preview starts with VWAP off and volume following **Settings → Appearance → Overlap volume**. Set defaults for the whole preview and override either setting on individual charts. Overrides survive changes to the defaults. Let each setting return to the preview default independently.

| Setting | Choices | Behavior |
| --- | --- | --- |
| VWAP | On or off | Available on intraday charts. Use the same values as Analysis, including available extended-hours bars. |
| Volume | Separate, overlapping or hidden | Hiding volume gives the price plot the available height. VWAP still uses the underlying volume. |

Keep the existing theme, extended-hours shading, P&L and marker controls. Preserve framing when changing appearance, with Auto price continuing to fit visible candles and enabled markers. Ensure the VWAP line remains distinguishable in grayscale.

## Page layout and output

- **Grouped sheets.** Use the selected candle spacing to lay out the initial pages. Manual zoom may pack candles more tightly. Keep chart assignments and page count fixed during chart edits. Update grouped time labels and the optional detail highlights on the corresponding sheet. Moving a detail range leaves the overview's own framing unchanged.
- **Layout changes.** When the trader changes orientation, margins, timeframes, selection, spacing or grouping, keep every edit with an unambiguous match. Before discarding unmatched edits, show how many edited charts would be affected and allow cancellation. Cancelling preserves the original settings, pages and edits.
- **Print and Save PDF.** Use the latest framing and overlays on every page. Exclude selection outlines, controls and notices. If a printer requires larger margins, fit the existing content proportionally within them and show the adjusted sheets for review. Labels and candle spacing may shrink. Preserve the layout and page count as described in [ADR 0006](../adr/0006-preserve-print-chart-framing.md).
- **Preview lifetime.** Keep edits through navigation, PDF saves, cancellations, print errors and successful prints. Return from printer review to the original editable preview. A new print opens a fresh printer dialog. Closing the preview discards custom framing, overlay changes and edit history. Existing saved print preferences keep their usual behavior.

## Implementation checkpoints

1. **Chart state and history.** In `shared`, keep the automatic document and temporary edits separate. Match ordinary charts by Position, actual timeframe and occurrence. For grouped charts include the group, original candle range and sheet context to distinguish repeated views. Never transfer an edit by page number alone. Build grouped rows and the page's chart list from the same edited charts. Test duplicates, cancellation and partial matches before connecting the UI.
2. **Interactive rendering.** Reuse the A4 geometry and chart drawing in `TradePageRenderer`. Map the pointer through the fitted page into the actual plot or axis. Keep the enlarged view at the same aspect ratio. Redraw the affected charts and highlights during interaction without encoding and decoding an entire page per movement. Test dense layouts, both orientations, empty slots and missing data.
3. **Price and overlays.** Wickplot 0.1.6 can refit prices around fills and overlapping volume. Apply manual bounds consistently to candles, markers, VWAP and price labels. Clip drawings at the plot edges. Retain the VWAP series from `BarAggregator` in both print loaders. Verify manual bounds in every volume mode and compare VWAP against Analysis at matching timestamps after panning.
4. **Analysis capture.** The current Wickplot component accepts an initial window but does not expose later changes. Make the chart adapter track each pane's actual visible candles while preserving Analysis gestures, hover and Reset. Pass the resolved timeframe and visible candle timestamps of ready panes through `TradePrintRequest`. Check duplicate panes, Auto, unavailable data and changing Positions.
5. **Output and printer review.** Use one immutable snapshot per output job and a shared page geometry for preview, PDF and printer. Apply any required margin adjustment once, then clear the temporary printer setup on success, cancellation or failure. Verify the final edit is included even when output starts immediately after a drag.

## Acceptance checks

- Frame entry and exit independently on two 10s charts. Enlarge one, edit it, undo and redo, navigate away and back, then reset its framing. Verify its overlays and the other chart survive.
- Zoom out past the chosen spacing on a grouped sheet. Check the time labels and highlights, then verify the repeated overview on another sheet retained its own view. Test a cropped fill with markers on and off.
- Change orientation and switch a timeframe. Verify the warning count, cancellation and retained edits. Hide volume and compare VWAP before and after a pan across extended hours and a date boundary. Include zero volume, missing 10s data and grayscale.
- Compare the preview, a saved PDF and printer output for the same selection, including larger printer margins. Cancel and retry printing, save again after printing, then close and reopen to verify the session ends.
- Extend the focused printing, Analysis and aggregation tests. Run `./gradlew :shared:jvmTest` and `./gradlew build` after implementation. Check drag, wheel and axis behavior in the desktop app and document the controls in the README.
