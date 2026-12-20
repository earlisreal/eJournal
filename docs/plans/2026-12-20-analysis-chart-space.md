# Give Analysis charts more space

**Implemented December 20, 2026**

Use one header row whenever it fits. Let the trader reclaim width by hiding Trades and Notes, and height by folding the fills table. Keep the current Position, chart controls and navigation accessible in every combination.

Offscreen desktop Compose measurements for the OMSW fixture in a 1737 × 925 Analysis content area improved from **594 px to 857 px** of chart height with the sidebar open and Fills collapsed. The collapsed sidebar returned another **281 px** of chart width, including the divider.

All 720 shared JVM tests passed. Offscreen desktop Compose tests covered keyboard navigation, each Day chart layout, menu behavior on resize, simulated Windows display scales from 100% to 150%, Position Note saving and Print Preview candle ranges. The build passed with the SQLDelight migration verifier excluded because its local Gradle worker could not extract SQLite under `C:\WINDOWS`.

## Header

| Area | Contents in the wide layout |
| --- | --- |
| Position | ← Dashboard · **OMSW** · **−$2.53 (−3.2%)** · Long · Day · 66 sh · December 18, 2026 |
| Tags | Assigned chips, then **+ Tag** |
| Chart controls | Layout picker, **Auto · 1m** picker, **Reset**, **VWAP**, printer icon |
| Trades heading | **Trades** · ◀ 1 / 8 ▶ · **»** |

Use the actual Back destination when present. Keep average prices, execution times and hold duration in the summary below the chart. Leave the global filters, left navigation and status bar unchanged.

- **Single** puts the timeframe and Reset beside the layout picker. Remove the separate strip above the plot. **Multiple charts** keep a compact timeframe picker and Reset on each pane. Each Reset targets only its own pane. Keep the shared VWAP toggle visible when any pane is intraday.
- **Print** uses a printer icon with the tooltip and accessible name **Print chart…**. Open the existing Print Preview with the first pane's resolved timeframe and the visible candle ranges of ready panes. Preserve [Use Analysis view](2026-12-15-interactive-print-preview.md#use-analysis-view).
- **Tags** use the space between the Position and controls. Show the chips that fit, then a clickable **+N** for remaining Tags. Keep removal, creation, assignment and management available through the existing editor. Editing Tags must not add a row or displace the chart tools.

Measure the available main column at the current text scale, including the space for navigation when the sidebar is closed. Use these layouts in order.

1. **One row.** Show the full labels when space permits.
2. **Compact row.** Shorten Back to an arrow with its destination in a tooltip, abbreviate the date, use the layout diagram with full names in its menu and collapse chips into **Tags (N)**. Keep the symbol and P&L readable.
3. **Two rows.** If the compact row would collide, keep Position details on the first row and put Tags and chart tools on the second. At very narrow widths, **More chart actions** holds Print and the Single chart's Reset. Keep the controls accessible without covering candles or clipping values.

## Trades and Notes

Replace **Focus charts** with a right sidebar toggle. This supersedes the Focus behavior in the [multi-chart plan](2026-12-09-analysis-multi-chart.md). Keep one set of navigation controls.

| Sidebar | Navigation and toggle | Chart area |
| --- | --- | --- |
| Open by default | Show ◀ 1 / 8 ▶ and **»** in the Trades heading. | Keep the current 280 dp sidebar with the list above Notes. |
| Closed | Move ◀ 1 / 8 ▶ and **«** to the right end of the symbol row. | Return the full sidebar width to the charts. Leave Fills unchanged. |

- Preserve the source list order, arrow-key navigation and wraparound. Disable stepping for a single Position. Save pending Position Note edits before hiding the editor, navigating or going Back. Reopening the sidebar must show the current Position's note.
- Keep symbol and signed P&L on the first line of each list item. On the second line show **Day · 09:13:52** or the Swing equivalent. Include a short entry date when the list spans dates. Use the verified opening time in the market's timezone. When the time is unavailable, show the date alone beside Day or Swing, without inventing a midnight time.
- On entry, selection change or sidebar reopening, scroll only as far as needed to reveal the selected item. Preserve the user's scroll position while the selection remains in view.

## Fills and summary

Start with a single summary line beneath the chart. For the reference Position it reads **▸ Fills (3)** · Avg entry 1.20 → Avg exit 1.16 · Avg diff −0.04 · Fees 0.00 · Entry 09:13:52 → Exit 09:15:47 · Hold 1m 55s.

Keep P&L and shares in the header only. On narrow windows prioritize the Fills toggle, average prices and hold time. Expose any remaining details on expansion. Preserve the existing precision, sign colors and **Unverified** hold state. Expanding Fills reveals the existing scrollable transaction table with all seven columns. Keep the summary and toggle available.

Save sidebar visibility and Fills expansion independently across Positions and app launches. Use two app-wide settings, separate from Day and Swing chart assignments. Only explicit toggles change the saved choices.

## Implementation and verification

1. **Capture the baseline.** Add an offscreen Analysis test using the [Compose scene pattern](../../shared/src/jvmTest/kotlin/io/earlisreal/ejournal/ui/MonthGridUiTest.kt). Record the chart bounds with the reference content before changing the layout.
2. **Separate the two preferences.** Extend `SettingsRepository` and the JVM `PreferencesSettingsRepository`. Test defaults and all four combinations after reopening. In [AnalysisScreen](../../shared/src/commonMain/kotlin/io/earlisreal/ejournal/ui/screen/AnalysisScreen.kt), reuse the note-saving navigation path and existing transaction table. Test rapid note edits followed by collapse, navigation and reopening.
3. **Arrange the controls.** Share the navigation controls with [TradesNavList](../../shared/src/commonMain/kotlin/io/earlisreal/ejournal/ui/components/TradesNavList.kt). Reuse [PositionTiming](../../shared/src/commonMain/kotlin/io/earlisreal/ejournal/domain/analytics/PositionTiming.kt) for list times. In [AnalysisCharts](../../shared/src/commonMain/kotlin/io/earlisreal/ejournal/ui/screen/AnalysisCharts.kt), keep pane identity stable across header changes, sidebar toggles and Fills expansion. Verify a panned or zoomed pane keeps its visible candles and Print Preview receives the same range.
4. **Check layout and behavior.** Compare the reference size, the 1440 × 900 dp default and the 1100 × 720 px minimum at 100%, 125% and 150% scaling. Check light and dark themes, long symbols, large P&L values, fractional shares, many Tags, repeated symbols, multiple dates, unverified times and long lists. Exercise Single, Dual, both three-chart layouts and four charts, plus Swing, missing data and Auto resolving to 10s or 1m. Confirm the chart gains space without clipped controls, duplicate navigation or lost Notes.
5. **Verify the implementation.** Run focused Analysis and preferences tests, then `./gradlew :shared:jvmTest` and `./gradlew build`. Check resizing and keyboard navigation in the desktop app. Update the README's Analysis and printing instructions when the controls ship.
