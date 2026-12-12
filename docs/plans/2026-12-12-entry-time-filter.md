# Entry Time filter

Add one shared Entry Time control for U.S. stock Portfolios on Dashboard, Trade Logs, Reports, and Calendar. Save the active choice per Portfolio. Existing Portfolios start with All times.

| Preset | Start ET | End ET |
|---|---:|---:|
| Pre-market | 04:00 | 09:30 |
| RTH | 09:30 | 16:00 |
| Post-market | 16:00 | 20:00 |
| Overnight | 20:00 | 04:00 |

Presets fill the editable Custom fields. Match the first verified opening fill in New York time with a recurring start-inclusive, end-exclusive window. Use the same clock on every date, including holidays and half-days. An end before the start wraps midnight. Equal endpoints are invalid. Include Positions with unverified entry times in All times and explain the requirement for a verified time in the filter dialog.

1. Reuse the verified entry timestamp and use one matcher for presets and Custom. Add the selection to the saved Portfolio filters and share it across the four views alongside their respective date, Day/Swing, and Tag filters.
2. Filter Calendar by the parent Position's opening fill. Place each realized amount on its exit date, including partial exits from Positions that are still open. Preserve the displayed month and any selected day or week on time filter changes.
3. Verify session boundaries, daylight saving, midnight crossover, unverified timestamps, saved Portfolio filters, and Calendar realization and navigation. Run shared JVM tests and desktop assembly.
