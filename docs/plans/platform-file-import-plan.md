# Trading Platform File Import Plan

Status: agreed — design complete; parser implementation has not started.

Research: [native exports, public examples, and sample gaps](../research/platform-export-formats.md), investigated 2026-10-08 (Asia/Manila).

## Goal and agreed direction

Import executed Transactions from DAS Trader Pro, thinkorswim, and MetaTrader 5 using each platform's common structured export. Users should not have to convert a supported native report into a generic CSV.

- Deliver DAS and thinkorswim **US-stock executions first**. Defer MT5 and other instrument classes until their quantities, fees, currency, and P&L can be represented correctly.
- Prefer native formats: DAS execution CSV/Excel routes after verification, thinkorswim Account Statement CSV, and MT5 account-history HTML/HTM and Excel/Open XML reports.
- Support a named export dialect, account scope, locale, and asset class rather than promising that every file from a platform works.
- Retain import preview, explicit user import, portfolio isolation, existing broker imports, and manual Generic CSV fallback.
- Keep Transaction as the source of truth. Positions and FIFO P&L remain derived; do not persist a platform's closed-position summaries.
- README lists shipped support separately from proposed imports. Its supported-platforms section and the Broker/Trading Platform/Execution Export glossary are updated as part of this planning work.

## Import policies

| Policy | Agreed behavior |
| --- | --- |
| Missing session date or source timezone | Use explicit file timezone/offset first, then a verified export-format convention. Ask only when source timezone or session date remains unknown. A US-stock Portfolio establishes the New York market timezone, not the timezone used to record the file. |
| Fees absent from an otherwise valid stock export | Import fees as zero with an explicit warning that P&L excludes unreported costs. Distinguish unavailable costs from documented zero fees. Malformed or ambiguous fee data is reported rather than silently zeroed. |

The first-delivery design decisions are settled. Implementation begins with the native execution-fixture gate below; broader instrument support remains a separately staged design.

## Research and fixture gate

Official sources establish export capabilities and record semantics, but no complete first-party downloadable execution fixture for these platforms was verified. The research links a generated DAS CSV, public thinkorswim importer source, a simplified cash-only thinkorswim example, and a hand-built MT5 Positions example. Those examples must not become evidence of general native compatibility.

Before implementing a dialect, capture small native demo-account exports or obtain suitably redacted exports with permission. Record platform build, export menu/settings, account, live/simulation mode, language, extension/container, encoding, delimiter, session/date range, timezone, units, and fee conventions. Preserve structure while removing personal data. Keep each verified sample and its provenance under `.scratch/platform-file-import/samples/`; add minimal redacted or synthetic reproductions to the existing parser tests, which currently use inline data.

Required specimens:

| Platform | Specimens and checks |
| --- | --- |
| DAS | Trades-window export and Reports → Executions/Tickets. Determine which routes contain individual fills, full dates, execution IDs, account/currency, and fees. Verify time-only behavior and local-PC versus server clocks. Confirm actual Excel container; CSV being described as text does not prove a separate TXT dialect. |
| thinkorswim | Full native Account Statement CSV with Account Trade History, partial fills, and cash charges. Compare collapsed and expanded fill views; verify section boundaries, configured/reordered columns, timestamps, account scope, and exact fee references. |
| MT5 | HTML and Excel/Open XML reports for the same demo history, retaining Deals plus account currency and instrument specifications. Verify container/extension, netting versus hedging, lot versus unit volume, server timezone, deal IDs, partial closes, reversals, commissions, and swaps. Analytical PDF/HTML and Strategy Tester reports are separate report families. |

Write down a supported export recipe and exact expected Transactions/count/quantity/fees before parser code. A dialect without enough execution data stays a discovery item rather than being reconstructed from closed-position averages. Test variants such as BOM, CRLF, column order, repeated headers, and quoted fields only after establishing that baseline.

## First delivery: DAS and thinkorswim stocks

### 1. Add dedicated parsers and register them

Add DAS and thinkorswim parsers under `shared/src/commonMain/kotlin/io/earlisreal/ejournal/domain/parser/`, following `TransactionParser` and `MarketAwareParser` where the source mixes assets. Register them in `shared/src/jvmMain/kotlin/io/earlisreal/ejournal/AppDependencies.kt`; that list already supplies automatic detection and the manual selector. File import needs no new broker credentials, broker-sync service, or portfolio broker configuration.

Use distinctive section/header combinations, not a generic `Symbol` or `Exec Time` match. Every representative file must match exactly one parser, including Schwab website CSVs, TradeZero files, and existing eToro workbooks. Manual selection still validates the selected format.

Reuse `BrokerCsv.kt` for named-column lookup/header location/money cleanup and `Csv.kt` for quoted comma-delimited cells. Extend a helper only for a verified dialect requiring a different delimiter, encoding, or multiline record. Do not build a general file-format framework or add a dependency merely for a small text variation.

Keep workbook/container readers in `jvmMain` and Transaction mapping in `commonMain`, following `EtoroXlsxParser`. Reuse `Xlsx.kt` if the verified DAS file is OOXML and within its supported subset. The current reader does not interpret styles/date serials; standalone XML, legacy XLS, and numeric Excel dates require their own verified handling rather than a renamed extension or guessed conversion.

### 2. Preserve execution semantics

- Emit one Transaction per actual stock execution, including partial fills. Do not emit an order summary alongside its child fills or substitute requested quantity for filled quantity. Reject insufficient summary-only exports with instructions for the supported route.
- Map buy/cover to BUY and sell/short to SELL only for side codes documented by the specimen. Store positive share quantities; validate consistency with any signed source quantity. Validate nonblank symbols, finite positive stock prices/quantities, and finite fees; retain legitimate rebates as credits.
- Import USD US-stock activity into a US Stocks Portfolio. Report options, futures, forex, CFDs, incompatible currencies/markets, cash movements, unfilled orders, totals, and malformed rows by reason. Never infer a stock solely from a symbol resembling a stock ticker.
- Require one brokerage account per file/selected import scope. Refuse a mixed-account history until it is explicitly separated; do not merge unrelated accounts into one Portfolio.
- Read only Account Trade History executions from thinkorswim. Cash rows may supply costs when references establish a reliable match; cash rows, Order History, and Positions must not become extra Transactions.
- Use exact per-fill costs when available. An exact order/ticket fee may be prorated by filled quantity only when its reference, currency, and complete fill set are verified; reconcile the allocated total and disclose that allocation. Leave unmatched/ambiguous/partial fee groups unapplied and visible. Do not join fees only by timestamp or count the same cash charge twice. Accept an otherwise valid execution with no exported costs using zero fees and a clear pre-import warning that P&L excludes unreported costs; malformed costs are reported rather than silently zeroed.

### 3. Make date/time requirements explicit

Separate the Export Timezone from the target market timezone. For validated US-stock activity, the US Stocks Portfolio supplies the New York market timezone used by current Transactions and chart bars. An instrument's venue can establish its market timezone, but a symbol cannot establish whether its export timestamp was recorded in exchange, computer-local, UTC, or broker-server time. DAS explicitly distinguishes local-PC log time from server-log time; verify the chosen export route rather than generalizing from the symbol. [DAS clock documentation](https://mirror.dastrader.com/docs/market-clock-and-time-sync-on-das-trader-pro/).

The agreed timezone policy minimizes prompts without guessing:

1. Use a valid explicit timezone or offset supplied by the file for that timestamp.
2. Otherwise use the supported export dialect's convention only if it is verified and independent of unknown user/account settings.
3. Ask for the affected file's Export Timezone only if neither source establishes it. Ask for a session date only when the file and its verified metadata do not supply one. Do not automatically accept a source timezone based on the symbol, computer's current timezone, or a plausible trading-hour match.

Resolve each execution to a verified Instant, then convert it to New York wall clock for the Transaction's ledger datetime. Preserve the verified execution Instant using the existing Transaction timing field. Handle daylight saving with `kotlinx.datetime.TimeZone`. Unknown, invalid, ambiguous, or conflicting temporal metadata must be resolved before the affected execution is eligible for import. Never substitute a fixed EST offset for a verified New York timezone.

Preserve file names alongside bytes in one small import-file value type, shared by browse and drag/drop. Retain each file's supplied session date/timezone in import state and reparse when it changes. Thread this context through a backward-compatible parser entry point; existing parsers and MarketAwareParser dispatch must keep their current behavior. Each time-only file needs its own session date. Do not derive it from today, file modification time, or an arbitrary filename. Fields with missing required metadata stay out of the committable preview. Do not create a persisted import-job subsystem.

Document and validate the supported export recipe. Test overnight executions and both daylight-saving transitions. A blanket offset-stripping helper is insufficient for these new imports.

### 4. Preserve identity and report limitations

Prefer a stable execution identifier namespaced by platform and source account; an order ID alone cannot identify its partial fills. Keep IDs consistent across verified native formats of the same source. Do not use filenames or row indices as execution identities.

Where no fill ID exists, reuse `NaturalKeyFactory` only after testing the dialect's multiplicity and replay behavior. It truncates times to seconds and assigns ordinals within a file; changed overlapping subsets of identical-looking fills can shift those ordinals. Narrow the documented replay guarantee or require an export with adequate identity if the ambiguity cannot be resolved. Do not collapse legitimate same-time/same-size fills or promise universal overlap deduplication.

Same-source full-file reimport must add no duplicates. The current import path can enrich missing timing evidence on an exact match and preserves the recorded prices and fees. Automatic financial corrections are outside this delivery. Schwab website CSV and thinkorswim exports have different source identities, so document use of one source for overlapping activity unless a genuine common execution identity is verified.

Extend the existing parse results/summary only as needed to surface missing metadata, unavailable costs, malformed rows, and unsupported assets before import. `ImportViewModel.buildSummary()` currently omits `unparsed`; include it. Its off-market wording currently assumes only stocks versus crypto; make it accurate for the new parsers. Catch file-level parse failures without swallowing cancellation or losing valid previews from other files. Reuse the existing summary area, rather than building a separate reporting UI.

### 5. Reach all entry points and documentation

Update `ui/platform/FilePicker.kt`, `jvmMain/.../ui/platform/FilePicker.jvm.kt`, and `ui/screen/ImportScreen.kt` together for any changed file type or per-file metadata contract. Browse and drag/drop must accept the same verified formats. Replace CSV-only labels with platform-export wording where more formats are actually supported. Add extensions only when a parser for that native dialect exists; an extension alone does not determine format.

When each importer passes its checks, move it from README's planned table to supported, documenting export steps, assets/account scope, timezone/date inputs, execution granularity, missing fees, and replay limitations. Keep unrelated broker behavior intact.

## Later delivery: instrument model, then MT5

The current `Market` supports US Stocks, PH Stocks, and Crypto. `Transaction` contains symbol, local datetime, BUY/SELL, price, shares, fees, and external ID, with optional verified execution Instant and market date fields. `FifoMatcher` calculates price difference × matched shares minus prorated fees. MT5 lot-based P&L needs contract specifications and currency information. The current model also lacks source position identity for matching simultaneous long and short positions in a hedging account.

Hold a separate substantial design before changing that model. Resolve these prerequisites with native fixtures:

1. Supported forex/CFD/futures/option classes and accounts; lot/unit/contract quantities, contract sizes, tick values, and symbol specifications.
2. Account/profit/base currencies and historical conversion needed for realized/unrealized P&L and consistent dashboard/calendar totals.
3. Netting versus hedging. Simultaneous long and short MT5 positions in one symbol cannot be matched correctly by today's symbol-only FIFO; either explicitly reject that account mode or introduce the necessary position identity.
4. Commissions, rebates, separate Broker Fees, swaps/financing, and incomplete allocation. ADR-0004 governs Alpaca fees specifically; do not reuse its UTC-date rule for MT5.
5. Broker-server time/DST history, symbol suffixes/contract identity, chart-provider routing, labels such as shares/currency, and persisted metadata/migration compatibility.

That design must map the necessary changes across Transaction/Market/Position, FIFO and analytics, market-data lookup, SQLDelight schema/migrations/adapters, repositories, portfolio settings, UI formatting, and tests. Preserve existing stock results, Transaction identity, and ADR-0001's Position Note/Tag association. Record an ADR only for a consequential trade-off actually chosen; no new ADR is warranted for the reversible stock-parser work alone.

Once those prerequisites are agreed and tested, implement MT5 native report readers in `jvmMain` with common deal mapping. Parse **Deals**, ignoring duplicate Orders/Positions/Working Orders and balance-only operations as executions. Namespace deal identity by account/server; retain partial fills, exits, reversals, instrument metadata, and correct costs. Read HTML tables as inert local data without executing scripts or fetching linked resources. Preserve XML external-entity restrictions for Excel readers. Confirm native Excel container and date cells before extending the existing XLSX reader or adding a narrowly necessary reader/dependency through `gradle/libs.versions.toml` and `libs.*`.

Release only after the same MT5 history imported from HTML and Excel produces identical Transactions/derived results and reimport across formats is idempotent. Platform-reported P&L is a reconciliation check, not a substitute for Transactions. CSV variants may follow for a named, verified exporter; market Time & Sales CSV is not account history.

## Test checkpoints and acceptance

- Add per-platform parser tests beside existing `domain/parser/*ParserTest.kt`. Cover long/short/cover, scaling, partial fills/closes, fractional shares, fees/rebates, irrelevant sections, invalid numerics, malformed rows, and unsupported assets. Each verified specimen has exact expected execution counts, quantity, and fee reconciliation.
- Extend `ParserDetectionTest` with all new dialects and existing samples to prove single-parser detection. Extend `ImportParsingTest` for mixed files, manual override, market restrictions, metadata requirements, skip/warning aggregation, and file-level failure isolation. Prove timezone resolution priority: explicit file metadata, verified dialect convention, then user input only when unresolved; a US-stock symbol alone never supplies the Export Timezone.
- Extend `jvmTest/.../ui/viewmodel/ImportViewModelTest.kt` for required-input blocking, reparse, missing-cost warnings, duplicate counts, clearing previews, and portfolio selection. Market-specific validation must still hold if the target Portfolio changes after preview, since import currently re-stamps the selected Portfolio.
- Add workbook/HTML tests in `jvmTest` when their verified dialects land. Preserve eToro behavior; test encoding, blank/merged cells or date serials if present, malformed containers, inert HTML, and equivalent cross-format results.
- Verify same-source replay, overlapping ranges, repeated identical-looking executions, and incomplete fee groups. Prove any documented dedup limitation with a focused case rather than asserting a guarantee the source cannot support.
- Pass a small stock execution sequence through existing FIFO: multiple fills, partial exit, short cover, and fees produce the expected derived quantities and realized P&L. Confirm New York calendar dates/chart-marker times through timezone transitions.
- Manually check Windows browse/drop, per-file metadata prompts when needed, preview/warnings, manual selector, successful import, and reimport. Do not add a new UI-test framework.

Run targeted tests while implementing:

```powershell
.\gradlew.bat :shared:jvmTest --tests "io.earlisreal.ejournal.domain.parser.*" --tests "io.earlisreal.ejournal.ui.viewmodel.ImportParsingTest" --tests "io.earlisreal.ejournal.ui.viewmodel.ImportViewModelTest" --tests "io.earlisreal.ejournal.domain.FifoMatcherTest"
```

Before implementation handoff, run the README checks `.\gradlew.bat :shared:jvmTest` and `.\gradlew.bat build`. Verify JDK 25 availability. Tests/builds are not required for this documentation-only planning change; check the diff and document links instead. Follow AGENTS.md's conditional commit/push rule when an implementation plan is executed; this unexecuted plan does not trigger an automatic implementation commit.

## Boundaries and further candidates

First delivery excludes live broker connections, persisted closed Positions, instrument-model/schema changes, fee-ledger/correction machinery, arbitrary localized/exporter variants, and PDF/OCR imports when a structured native history exists. Additional native formats must contain adequate execution data; neither a renamed extension nor a visually similar statement establishes support.

Investigate TradeStation and Sterling Trader Pro next for stocks. NinjaTrader/Tradovate follow futures support; cTrader and MT4 follow forex/CFD support. TradingView needs a concrete broker/export combination. Sierra Chart is a further candidate with distinct tab-delimited routes, timezone, and price-scaling rules. These are recommendations in the [research shortlist](../research/platform-export-formats.md#additional-platforms-to-consider), not additions to the first delivery.
