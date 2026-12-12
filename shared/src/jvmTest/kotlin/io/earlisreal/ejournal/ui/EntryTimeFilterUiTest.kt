package io.earlisreal.ejournal.ui

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import io.earlisreal.ejournal.domain.analytics.EntryTimeFilter
import io.earlisreal.ejournal.domain.analytics.EntryTimeRange
import io.earlisreal.ejournal.ui.components.EntryTimeFilterControl
import io.earlisreal.ejournal.ui.theme.AppTheme
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, ExperimentalCoroutinesApi::class)
class EntryTimeFilterUiTest {
    @Test
    fun presetsFillEditableTimesAndEqualEndpointsCannotBeApplied() = runTest {
        val changes = mutableListOf<EntryTimeFilter>()
        val scene = ImageComposeScene(width = 720, height = 580, coroutineContext = coroutineContext) {
            AppTheme(darkTheme = true) {
                EntryTimeFilterControl(EntryTimeFilter.Preset.ALL_TIMES, enabled = true, onChange = { changes += it })
            }
        }
        var frameTime = 0L
        fun frame() = repeat(4) { runCurrent(); frameTime += 100_000_000; scene.render(frameTime) }
        fun nodes() = scene.semanticsOwners.flatMap { it.rootSemanticsNode.descendants() }
        fun withText(label: String) = nodes().single { node ->
            node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true
        }
        fun editTime(index: Int, before: String, after: String) {
            val field = nodes().filter { it.config.getOrNull(SemanticsActions.SetText) != null }[index]
            assertEquals(before, field.config[SemanticsProperties.EditableText].text)
            assertTrue(field.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(after)))
            frame()
        }

        try {
            frame()
            nodes().single { it.config.getOrNull(SemanticsActions.OnClick)?.label == "Choose entry time" }.click()
            frame()
            withText("Overnight").click()
            frame()
            assertTrue(changes.isEmpty())
            editTime(0, "20:00", "22:00")
            editTime(1, "04:00", "22:00")
            assertTrue(SemanticsProperties.Disabled in withText("Apply").config)
            editTime(1, "22:00", "02:00")
            withText("Apply").click()
            assertEquals(
                listOf<EntryTimeFilter>(EntryTimeFilter.Custom(EntryTimeRange(LocalTime(22, 0), LocalTime(2, 0)))),
                changes,
            )
        } finally {
            scene.close()
        }
    }

    private fun SemanticsNode.descendants(): List<SemanticsNode> =
        listOf(this) + children.flatMap { it.descendants() }

    private fun SemanticsNode.click() {
        val action = config.getOrNull(SemanticsActions.OnClick)?.action
        if (action != null) assertTrue(action()) else requireNotNull(parent).click()
    }
}
