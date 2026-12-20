package io.earlisreal.ejournal.ui

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Density
import io.earlisreal.ejournal.domain.analytics.DaySummary
import io.earlisreal.ejournal.domain.analytics.monthGrid
import io.earlisreal.ejournal.ui.components.MonthGrid
import io.earlisreal.ejournal.ui.theme.AppTheme
import kotlinx.datetime.LocalDate
import kotlin.math.roundToInt
import kotlin.test.*

@OptIn(ExperimentalComposeUiApi::class)
class MonthGridUiTest {
    private fun SemanticsNode.tree(): List<SemanticsNode> = listOf(this) + children.flatMap { it.tree() }

    private fun List<SemanticsNode>.scrollRange() =
        mapNotNull { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) }.singleOrNull()

    private fun render(
        width: Int, height: Int, year: Int = 2026, month: Int = 11, scale: Float = 1f,
        onDay: (LocalDate) -> Unit = {}, onWeek: (LocalDate) -> Unit = {},
        scrollToEnd: Boolean = false,
        check: (List<SemanticsNode>) -> Unit,
    ) {
        val dates = monthGrid(year, month)
        val summaries = dates.associateWith { DaySummary(it, 2.5, 3) }
        val scene = ImageComposeScene(width, height, density = Density(scale)) {
            AppTheme(darkTheme = false) {
                MonthGrid(dates, summaries, year, month, LocalDate(2026, 12, 19), null, null, onDay, onWeek, "$")
            }
        }
        try {
            scene.render(0L).close()
            if (scrollToEnd) {
                scene.sendPointerEvent(PointerEventType.Scroll, Offset(100f, 100f), Offset(0f, 50f), type = PointerType.Mouse)
            }
            repeat(if (scrollToEnd) 30 else 1) { scene.render((it + 1) * 20_000_000L).close() }
            check(scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.tree() })
        } finally {
            scene.close()
        }
    }

    @Test fun shortWindowsScrollWithoutClippingTradeCounts() {
        var day: LocalDate? = null
        var week: LocalDate? = null
        render(720, 240, onDay = { day = it }, onWeek = { week = it }, scrollToEnd = true) { nodes ->
            val scroll = assertNotNull(nodes.scrollRange())
            val cells = nodes.filter { it.config.getOrNull(SemanticsActions.OnClick) != null }
            val last = cells.groupBy { it.positionInRoot.y }.toSortedMap().values.last().sortedBy { it.positionInRoot.x }
            assertTrue(scroll.maxValue() > 0)
            assertEquals(scroll.maxValue(), scroll.value())
            assertTrue(last.all { it.positionInRoot.y > 0 && it.positionInRoot.y + it.size.height <= 240 })
            last.first().config[SemanticsActions.OnClick].action!!.invoke()
            last.last().config[SemanticsActions.OnClick].action!!.invoke()
            assertEquals(LocalDate(2026, 11, 30), day)
            assertEquals(day, week)
            val counts = nodes.filter { it.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text == "3 trades" }
            assertEquals(42, counts.size)
            assertTrue(counts.all { it.size.height >= 16 })
        }
    }

    @Test fun allWeeksFitAboveTheBottomEdge() {
        fun checkSize(width: Int, height: Int, weeks: Int, year: Int = 2026, month: Int = 11, scale: Float = 1f) {
            render(width, height, year, month, scale) { nodes ->
                val cells = nodes.filter { it.config.getOrNull(SemanticsActions.OnClick) != null }
                val rows = cells.groupBy { it.positionInRoot.y }.toSortedMap()
                assertEquals(0f, nodes.scrollRange()?.maxValue?.invoke() ?: 0f)
                assertEquals(weeks, rows.size)
                var bottom = 0f
                for ((top, row) in rows) {
                    assertTrue(top - bottom >= (4 * scale).roundToInt(), "Gap at $top was ${top - bottom}")
                    assertEquals(8, row.size)
                    bottom = top + row.map { it.size.height }.distinct().single()
                }
                assertTrue(bottom <= height, "Last week ends at $bottom, viewport ends at $height")
            }
        }
        checkSize(1376, 761, 6)
        checkSize(1276, 761, 6)
        checkSize(1376, 820, 6)
        checkSize(1376, 761, 5, month = 12)
        checkSize(1376, 761, 4, year = 2027, month = 2)
        checkSize(1376, 761, 6, scale = 1.25f)
        checkSize(1376, 761, 6, scale = 1.5f)
    }
}
