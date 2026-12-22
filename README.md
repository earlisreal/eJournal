# eJournal

> Desktop trading journal that turns broker CSVs into closed positions, charts, and analytics — built with Kotlin & Compose Multiplatform.

eJournal is a **free, open-source, local-first desktop trading journal**. Import your broker's transaction CSV and it matches every fill into round-trip trades (FIFO), computes realized P&L, and gives you a performance dashboard, a P&L calendar, a sortable trade log, and a per-trade candlestick chart with your entries and exits plotted on it. eJournal operates no application server; journal data stays local except for the documented market-data and broker requests made to services you use.

## Screenshots

<!--
  Screenshots are hosted on GitHub's attachment CDN.
  To populate: open a new issue (or any comment box) on GitHub, drag-drop each
  screenshot into it, and GitHub mints a https://github.com/user-attachments/assets/<id>
  URL. Paste each URL over the REPLACE_WITH_* placeholders below.
  (You don't have to submit the issue — uploading the file is enough to mint the URL.)
-->

| Dashboard | P&L Calendar |
| --- | --- |
| ![Dashboard](https://github.com/user-attachments/assets/0841a809-5036-4271-9ec5-1f8a1ae20af8) | ![Calendar](https://github.com/user-attachments/assets/a5013294-1ec0-4959-bc26-01416ae30167) |

| Trade Log | Trade Analysis |
| --- | --- |
| ![Trade Log](https://github.com/user-attachments/assets/cad889b3-e82f-482a-9b17-f43e7a85bf11) | ![Analysis](https://github.com/user-attachments/assets/08e5f787-454d-4ee1-93c5-69ee7d1f9309) |

## Features

- **Automatic FIFO trade matching** — groups individual fills into round-trip trades; handles longs, shorts, scale-ins/outs, and position flips. Closed positions are recomputed from your transactions (never stored), so editing or deleting a transaction just works — no sync to manage.
- **Performance dashboard** — net & gross P&L, win rate, profit factor, expectancy, reward:risk, average win/loss, streaks, average hold time, top/worst trades, and an equity curve — all filterable by date range.
- **P&L calendar** — daily realized profit/loss on each sale or cover date, including partial exits, with Monday-through-Sunday weekly totals; click a day or week to see each position's daily exited quantity and P&L, then open the full position in Analysis. Period totals can differ from position-based Dashboard and Reports totals.
- **Per-trade analysis** — candlestick chart (10-second eTape bars by default for sub-minute Positions when available, 1/5/15-minute intraday, or daily/weekly for swing trades) with your entries and exits plotted, a VWAP toggle, a transaction breakdown, and arrow-key navigation between trades. Analysis and Print Preview give intraday setups more of the starting view, with roughly 65% of the surrounding candle allowance before entry.
- **Analysis workspace** — select **Fills** beneath the chart to view individual transactions. Use **»** in the Trades heading to hide the Trades list and Notes, and **«** in the chart header to restore them. Previous and next move to the chart header while the sidebar is closed. Analysis remembers the two settings independently across launches.
- **Trade chart printing** — select the printer icon in Analysis or **Print charts…** in Trade Logs or a Reports group. In very narrow Analysis windows, open **More chart actions** to find **Print chart…**. Preview A4 pages in portrait or landscape, then print or save a PDF. Batch printing supports 1, 2, 3, 4, 6, or 8 trades per page with one or two timeframes per trade. Choose four timeframes when printing one or two trades per page. Enable **Group by symbol and day** to share charts across positions and add detail pages automatically when candle spacing requires it. The grouped layout starts with 5m, 1m and 10s charts. Preview options include grayscale, extended-hours highlighting, P&L, and fill markers. 10-second charts use native bars imported from eTape.
- **Interactive Print Preview** — select any chart on the page or enlarge it. Use the wheel to zoom in time, drag the plot to pan, and drag either axis to adjust its scale. **Auto price** restores automatic price fitting. **Reset framing** restores the default view for that chart. **Use Analysis view** copies the visible candles from a matching Analysis pane. Set intraday VWAP and volume for the preview or override them on any chart. Print and Save PDF use the edited sheets. Chart edits last until you close the preview.
- **Sortable, filterable trade log** — every closed position with entry/exit times & prices, shares, P&L, fees, and hold duration. Click through to the chart.
- **Drag-and-drop import** — drop a broker CSV or eToro XLSX statement, let eJournal auto-detect the format, and preview parsed transactions before committing.
- **Opt-in market data** — Yahoo Finance and Alpaca requests are disabled by default and can be enabled in Settings; optional local eTape data remains available without network access.
- **Direct Alpaca synchronization** — read-only import of executed US stock fills from a Paper or Live trading account, including partial fills.
- **Direct Moomoo OpenD synchronization** — read-only, localhost-only import of live US stock orders, executions, and exact order fees.
- **Local-first & private** — everything lives in a single SQLite file under `~/.ejournal`; API keys are stored with owner-only permissions on your machine.
- **Light / dark / system themes.**

## Grouped performance reports

Reports opens with entry-time performance. Choose entry weekday, entry time, holding duration, symbol, direction, or the existing Tag comparison. The sortable table and compact net-P&L/count charts use the same exclusive groups. Selecting a populated group shows its exact Positions; opening Analysis uses that ordered list, and Back restores the report selection, sorting, and scroll position. Tag editing remains available in the cohort.

New grouped views include fully closed Positions in the selected Portfolio, saved final-exit-date range, Day/Swing segment, and Tag filter (Any/All). A partial exit inside the range with a final exit outside remains excluded. Calendar continues to recognize partial exits on their realization dates. The existing Tag comparison deliberately ignores the selected Tag filter and can count one Position under several Tags.

For US-stock Portfolios, **Entry price** groups Positions by their share-weighted average entry price. Five bands cover prices below $1. The chart and sortable table show winners, losers, and neutral Positions alongside net P&L. Scratch and break-even Positions count as neutral and are excluded from win rate.

Entry dates and 30-minute entry slots use America/New_York for US Stocks, Asia/Manila for PH Stocks, and UTC for crypto. Holding duration uses verified opening/final-closing execution Instants, including daylight-saving transitions; an elapsed day is 24 hours. Day buckets are <1m, 1–<5m, 5–<15m, 15–<60m, 1–<4h, and ≥4h. Swing buckets are <1d, 1–<3d, 3–<7d, 7–<30d, and ≥30d. Financial metrics retain existing fee and Scratch Position definitions.

Time reports show verified/total coverage. Unverified Positions remain in totals and explicit Time unverified groups. Held/Hold shows Unverified when elapsed duration lacks evidence; Dashboard average hold includes verified durations only and shows its coverage. An unverified US-stock Day Position defaults to one-minute bars.

New Alpaca fills preserve execution Instants. TradeZero preserves supported execution timestamps and actual trade dates, rejecting ambiguous/nonexistent Eastern execution clocks. Moomoo OpenD preserves exact timing only when every fill represented by an Order shares one unambiguous execution instant; otherwise a proven common exchange date can support weekday reports. [Moomoo documents securities timestamps in exchange time](https://openapi.moomoo.com/moomoo-api-doc/en/qa/trade.html). Moomoo/Webull Order CSV aggregates and other unsupported statement clocks remain unverified.

Existing database rows migrate with no timing proof. A source-backed reimport or normal broker refresh can fill missing facts only for an exact Portfolio/external-ID match with unchanged ledger datetime, symbol, action, price, and quantity. Inserted, timing-enriched, and conflicting counts are reported separately; conflicts retain established facts. Timing enrichment preserves financial history, fees, IDs, Tags, and Position Notes. There is no automatic full-history timing backfill. Changing a Portfolio's market clears date-only evidence while preserving absolute Instants.

## Supported trading platforms

Support applies to the specific export or synchronization method below. A broker's website export and its desktop trading platform can have different formats; Charles Schwab transaction CSV support does not currently include thinkorswim exports.

| Platform / broker | Import format | Status |
| --- | --- | --- |
| **Alpaca** | Trading API direct sync | ✅ Supported |
| **TradeZero** | TradeHistory CSV export (plus optional API sync) | ✅ Supported |
| **Moomoo** | OpenD direct sync or order history CSV export | ✅ Supported |
| **Charles Schwab** | Transaction history CSV (web "History" export) | ✅ Supported |
| **E\*TRADE** | Transaction history CSV (classic `DownloadTxnHistory.csv`) | ✅ Supported |
| **Robinhood** | Account activity report CSV | ✅ Supported |
| **Webull** | Order history CSV (`Webull_Orders_Records.csv`) | ✅ Supported |
| **Fidelity** | Accounts "History" transaction CSV | ✅ Supported |
| **Interactive Brokers** | Activity Statement CSV (Trades section) | ✅ Supported |
| **Tastytrade** | Transactions CSV export | ✅ Supported |
| **eToro** | Account statement XLSX (Account Activity sheet) | ✅ Supported |
| **Generic CSV** | `datetime, symbol, action, price, shares, fees` | ✅ Manual fallback |

The named file formats are auto-detected on drop (eToro by its workbook sheets, the CSV formats by their headers). **Generic CSV is selected manually.** Only **buy/sell** rows are imported; option legs and non-trade rows (dividends, interest, transfers, cancelled orders, eToro deposits/withdrawals/overnight fees) are detected and skipped, with the skipped count shown in the import summary. Most US web exports are date-only — same-day transactions land at midnight. TradeZero, Moomoo, Webull, Interactive Brokers, Tastytrade, and eToro carry intraday timestamps; some order exports provide an order timestamp and average fill price rather than individual execution times. Imported eToro transactions carry no fees; overnight financing fees are skipped.

Don't see your broker? Use the **Generic CSV** importer with any file that has the columns above, or open an issue/PR to add a parser.

### Planned platform imports

These imports are planned and are **not yet supported**. The plan favors each platform's normal structured export instead of requiring conversion to CSV.

| Platform | Export to investigate | Scope |
| --- | --- | --- |
| **DAS Trader Pro** | Trade-log / execution-report CSV; other native variants after sample verification | First delivery: US-stock executions |
| **thinkorswim** | Monitor → Account Statement CSV, Account Trade History section | First delivery: US-stock executions |
| **MetaTrader 5** | Account-history reports in Excel/Open XML and HTML/HTM | Later delivery: requires instrument, quantity, currency, and P&L support |

See the [platform import plan](./docs/plans/platform-file-import-plan.md) and [export-format research](./docs/research/platform-export-formats.md). Options, futures, forex, and CFD imports require more than a file parser; adding them must preserve correct quantities, fees, and realized P&L.

## Download

Public Windows artifacts do not bundle the Moomoo SDK or OpenD. The Moomoo integration speaks the documented JSON OpenD protocol directly and requires a separately installed OpenD service.

Grab the latest build from the [**Releases page**](https://github.com/earlisreal/eJournal/releases/latest):

- **Windows** — `.msi` installer, or the portable `.zip` (both bundle their own Java runtime).

The Windows release is currently unsigned pending SignPath acceptance. The built-in updater checks GitHub at most once per day when enabled and opens the release page; it never downloads or installs an MSI automatically. Windows users can install or upgrade the MSI through normal Windows Apps settings, or replace the extracted portable folder.

Linux and macOS packaging is intentionally dormant while Windows signing eligibility is completed. The previous workflow is preserved under `.github/workflows-disabled/` and makes no support claim.

### Code signing policy

eJournal is applying for SignPath Foundation sponsorship. Upon acceptance: **Free code signing provided by [SignPath.io](https://about.signpath.io/), certificate by [SignPath Foundation](https://signpath.org/).** Current releases must be treated as unsigned unless their release page explicitly states that the signing workflow completed successfully. See the full [code signing policy](./CODE_SIGNING_POLICY.md) and [privacy policy](./PRIVACY.md).

### Uninstall

- **MSI installation:** Open Windows **Settings → Apps → Installed apps**, find **eJournal**, and choose **Uninstall**.
- **Portable build:** Close eJournal and delete the extracted portable folder.

Uninstalling preserves journal data so a later installation can reuse it. To remove all local eJournal data and saved broker credentials, close the application and delete `%USERPROFILE%\.ejournal`. This cannot be undone.

## Alpaca and market data setup

Charts and unrealized P&L use OHLCV data fetched per imported trade — daily bars for swing trades, 1-minute bars for day trades, and optional native 10-second bars for sub-minute US stock day trades. Analysis defaults to 10-second bars for those Positions when complete data is available, then falls back to 1-minute bars. Three sources:

- **Yahoo Finance (opt-in, no setup).** Full daily history for daily bars after the user enables online market data or confirms a one-shot fetch.
- **Alpaca (optional, free).** Paper or Live keys can be used for 1-minute market-data history. Save global chart keys in **Settings → Alpaca Market Data**; configure broker keys and the matching **Paper** or **Live** environment per portfolio in **Manage Portfolios**. Paper and Live trading credentials are different. Create a free account at [alpaca.markets](https://alpaca.markets) (Paper/data keys need no funding), then follow steps 1 and 2 of [Alpaca's guide](https://alpaca.markets/learn/connect-to-alpaca-api).
- **eTape (optional, local).** When `~/.eTape/etape.db` exists, eJournal copies the complete available Position date of native `bars_10s` rows into its own database during market-data sync. Use **Settings → Sync → Choose eTape database…** for another file; the selected path is remembered. Imports are read-only, idempotent, and never synthesize bars from 1-minute data.

Alpaca synchronization only reads `/v2/account`, `/v2/assets`, `/v2/assets/{symbol}` for tickers missing from the bulk list, and legacy `/v2/account/activities/FILL` plus `FEE` data. It never places, modifies, or cancels orders. Phase 1 imports US stock fills only; options and crypto fills are skipped. Each execution, including partial fills, remains a separate eJournal transaction. Alpaca's aggregate CAT, REG, and TAF Broker Fees are preserved and allocated as eJournal-derived Fee Allocation across matching Alpaca Transactions: REG by sell notional, TAF by sell shares, and CAT by all executed shares. Fee Dates use Alpaca's UTC activity boundary, debits become positive journal fees, fractional cents are retained, and unsupported, contaminated, malformed, or unmatched buckets remain unapplied with warnings. The first sync reconciles full history; later syncs replay an inclusive 95-day window so recent corrections replace prior allocations. Startup synchronization is opt-in per Portfolio and runs every eligible Portfolio before market-data synchronization; when it changes the selected Portfolio, the Dashboard refreshes after synchronization completes.

Keys are stored only on your machine in `~/.ejournal/credentials.json` (owner-only permissions) and are sent to no one but Alpaca. Online market-data requests are off by default. Enable **Settings → Sync → Allow automatic online market data** for automatic requests, or use **Fetch online data once** for a one-shot confirmed request. Local eTape imports still run with online access disabled.

The market-data connection check uses IEX, while stock chart bars use SIP. Stock chart requests stop 16 minutes before the current time, so a trade from 10 minutes ago can be imported before its chart bars are available. If Alpaca rejects that cutoff because the computer clock is ahead, eJournal retries once using Alpaca's server time. Later fetches refresh the current day and overlap the last stored day when extending history, so delayed bars can be filled in. Rejected fetches show Alpaca's HTTP status and error reason.

## Moomoo OpenD setup

Direct Moomoo import requires the separately installed **Moomoo OpenD** application. eJournal does not bundle OpenD, OpenD native libraries, or the Moomoo SDK; it sends the minimum documented JSON protocol over localhost.

1. Install and start OpenD using Moomoo's official instructions, sign in, and authorize the live trading account you want to journal.
2. Keep OpenD on the same computer as eJournal. eJournal always connects to `127.0.0.1`; remote hosts are not accepted.
3. In eJournal, add or edit a US Stocks portfolio, choose **Moomoo**, enter OpenD's listening port (`11111` by default), and select **Discover accounts**.
4. Select an eligible account, save the portfolio, then use **Import Transactions → Sync Moomoo OpenD**. Startup synchronization is available but is opt-in for each portfolio.

Only active **REAL**, normal/non-master accounts authorized for the US market are selectable. The integration is read-only: it requests the account list, historical orders, historical deals, and exact order fees; it contains no order placement, modification, cancellation, or trade-unlock flow. OpenD credentials and passwords are never requested or stored. The selected account label, account ID, security firm, port, binding, and last completed sync date live in the portfolio settings database.

Every sync rereads the last 365 days of live US stock history in oldest-first 90-day windows and joins the results across windows. OpenD filters historical orders by creation date and executions by fill date, so this replay catches executions that occur long after an order was placed. Duplicate transactions are skipped. Filled and partially-filled-cancelled orders are aggregated to one transaction per order using the earliest execution time and exact total fee. Options, combos, prediction contracts, other markets, unsupported sides, zero fills, and malformed rows are skipped and reported.

## Building from source

eJournal is a Kotlin Multiplatform project targeting Desktop (JVM only). Building requires **JDK 25** (the Gradle toolchain resolves it automatically via foojay).

```bash
./gradlew :desktopApp:run            # run the app
./gradlew :desktopApp:hotRun --auto  # run with Compose hot reload
./gradlew :shared:jvmTest            # run all tests
./gradlew build                      # full build
./gradlew :desktopApp:packageMsi -PappVersion=1.2.3 -PofficialRelease=true -Pdistribution=msi  # Windows
```

The public Windows package is built on GitHub-hosted Windows runners by the [release workflow](https://github.com/earlisreal/eJournal/actions/workflows/release-windows.yml). The archived Linux/macOS workflow is not active.

Run a single JUnit test class or method with `--tests`:

```bash
./gradlew :shared:jvmTest --tests "io.earlisreal.ejournal.domain.FifoMatcherTest"
./gradlew :shared:jvmTest --tests "io.earlisreal.ejournal.domain.FifoMatcherTest.partial fill across multiple lots"
```

Almost all code lives in [`shared/`](./shared/src) (UI + business logic); [`desktopApp/`](./desktopApp/src) is a thin launcher. Contributor architecture and repository conventions are in [`AGENTS.md`](./AGENTS.md).

Learn more about [Kotlin Multiplatform](https://www.jetbrains.com/help/kotlin-multiplatform-dev/get-started.html) and [Compose Multiplatform](https://www.jetbrains.com/compose-multiplatform/).

## License

Released under the [MIT License](./LICENSE).
