# Keep Calendar weeks from overlapping when maximized

**Implemented · December 20, 2026**

Offscreen verification at the reported size measured six 120 px rows with 4 px gaps and 1 px to spare. Both day and week selections opened the expected details at all three sizes below and in a 740 × 570 stacked layout. Automated tests covered scrolling, four to six weeks and 1×, 1.25× and 1.5× density. All 712 shared JVM tests passed. Physical display scaling and native window transitions remain unverified.

## Diagnosis

In November 2026, the row starting November 30 covers the trade counts in the row starting November 23. The last two Week P&L cells also overlap. The month correctly spans six Monday-to-Sunday weeks, October 26 through December 6.

An offscreen render of [CalendarScreen](../../shared/src/commonMain/kotlin/io/earlisreal/ejournal/ui/screen/CalendarScreen.kt) in Compose `ImageComposeScene` reproduced the overlap at 1× density with synthetic trades on November 23 and 30. Negative gaps indicate overlap.

| Calendar content area | Grid area | Monday gap | Week P&L gap |
| --- | --- | ---: | ---: |
| 1740 × 925 px | 1376 × 761 px | −24 px | −25 px |
| 1640 × 925 px | 1276 × 761 px | 4 px | 4 px |
| 1740 × 984 px | 1376 × 820 px | 5 px | 4 px |

The same collision occurs with the grid alone and no trades. December 2026 fits the original area with five rows. Maximizing exposes the problem whenever the width makes the rows too tall for the available height.

[MonthGrid.kt](../../shared/src/commonMain/kotlin/io/earlisreal/ejournal/ui/components/MonthGrid.kt) divides each week into eight equal-width columns. Both `DayCell` and `WeekPnlCell` enforce `aspectRatio(1.3f)`. At 1376 px wide, each cell is 168–169 px wide and 129–130 px tall. With a 16 px header and six 4 px gaps, the grid needs **820 px**. Only **761 px** are available. The first five weeks consume their full height, leaving 71 px for the sixth. Compose centers the oversized cells in that space, drawing into the previous week and up to 30 px past the grid bottom.

## Fix plan

1. **Capture the failure first.** Add `MonthGridUiTest` under `shared/src/jvmTest/kotlin/io/earlisreal/ejournal/ui/` using the existing `ImageComposeScene` pattern. Render November 2026 at 1376 × 761 with populated days in every week. Assert each cell's actual top and bottom using its position in the root and measured size. Check all eight columns for aligned edges, a full `Spacing.xs` gap between weeks and a final row inside the grid. Clipped bounds alone can conceal overflow.
2. **Let the grid size the weeks.** In `MonthGrid`, measure the header at its natural height, including any wrapping. Give the week body the remaining height after the header gap. Subtract the gaps between weeks and divide the remaining pixels by the actual week count. Keep the current width-based height as a preference when it fits. Set one height per row, remove both cell aspect ratios and make all eight cells fill the row height. Round down or distribute leftover pixels without exceeding the available space. At the reported size, six 120 px rows fit with 1 px to spare.
3. **Handle short windows.** Keep enough space for the date, amount, trade count and padding at the active text scale. If the rows cannot fit at that minimum, scroll the week body vertically with the weekday header fixed. Keep the month controls and details accessible. Preserve the 300 dp side panel at widths of 760 dp and above. Below that breakpoint, bound the grid height in `CalendarScreen` so the stacked detail panel retains room for its heading and at least one entry. Keep its list independently scrollable.

Keep date generation, filters, Calendar P&L, Weekly P&L, selection and Analysis navigation unchanged. The reported size must show all six weeks without scrolling.

## Verification

- Repeat the three sizes above. Test four weeks (February 2027), five (December 2026) and six (November 2026), including empty days and adjacent-month dates. Check that selecting November 23, November 30 and their weekly totals opens the correct details.
- Maximize, restore and resize through the side-by-side and stacked layouts. Check 100%, 125% and 150% display scaling. In a short viewport, scroll to the final week and confirm its figures and click targets remain accessible above the status bar.
- Run `./gradlew :shared:jvmTest --tests '*MonthGrid*' --tests '*Calendar*Test'` followed by `./gradlew :shared:jvmTest`. The existing date and view-model tests passed before the fix. The new layout test must fail before the change and pass afterward.
