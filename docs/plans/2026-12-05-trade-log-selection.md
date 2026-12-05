# Trade Logs selection

- Add row checkboxes and a three-state header checkbox. Select all covers the full filtered result, including rows outside the viewport. Show the selected count above the table.
- Preserve checked positions when sorting, printing, editing tags, and returning from Analysis. Drop checks for positions that leave the filtered result. Clear selection when switching portfolios, leaving for another main tab, or restarting.
- Print checked positions in table order by opening the existing batch preview directly. Keep its layouts, preferences, and option to skip missing charts for that print job. When nothing is checked, open the existing trade picker.
- Edit existing tags with separate Add and Remove lists. Apply both lists to the checked positions in a single save, preserve other assignments, and keep the dialog open on failure.
- Open Analysis on the first checked position and navigate the checked positions in table order. A regular row click opens Analysis with the full filtered list.

Verify ordered selection across sorting and filtering, atomic portfolio-scoped tag edits, and the selected and unselected print paths. Run the JVM tests and build checks.
