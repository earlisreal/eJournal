# Flexible print preview

- Give Analysis and selected-trade previews their own A4 orientation and timeframe preferences. Preserve the orientation of existing saved layouts and the existing defaults for a fresh preview.
- Let batches choose 1, 2, 3, 4, 6, or 8 trades per page. Offer one or two timeframes for every count and four for at most two trades. Reuse the same timeframes for each trade and keep the four custom choices when falling back to two.
- Stack three trades vertically in portrait and arrange them across the page in landscape. Use side-by-side dual charts inside a trade for two trades in landscape or three trades in portrait. Stack the other multi-trade pairs. For two trades with four timeframes, stack two 2×2 groups.
- Keep one trade header per multi-chart group when printing multiple trades per page. Preserve chart slots for missing data and blank slots on partial pages. Use the same layout for preview, PDFs, and the system print job.
- Check legacy preferences, geometry for all supported combinations, pagination, and rendered output. Run the JVM suite and desktop build.
