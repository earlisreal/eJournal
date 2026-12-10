# Chart volume overlap

- Add one **Overlap volume** switch under **Settings → Appearance**. Save it across restarts and default it to off. All Analysis panes and all chart print entry points use the same setting.
- With overlap on, render volume in the bottom 25% of the plot at 50% opacity behind the candles. Scale prices with 8% top and bottom padding around visible candles and fills. With overlap off, use the existing reserved bands for Analysis and print.
- Implement the appearance option in Wickplot and update the eJournal dependency. Include the setting in the print document so preview, PDF, and direct printing use the same appearance.
- Verify both layouts, including out-of-range fills, preference persistence, compact panes, and grayscale printing. Run Wickplot and eJournal JVM tests and assemble the desktop app.
