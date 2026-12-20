package io.earlisreal.ejournal.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

internal val AnalysisActionMinWidth = 28.dp
internal val AnalysisActionHorizontalPadding = 4.dp
internal val LocalAnalysisMeasureOnly = staticCompositionLocalOf { false }

@Composable
internal fun AnalysisAction(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    label: String? = null,
    content: @Composable () -> Unit,
) {
    val measureOnly = LocalAnalysisMeasureOnly.current
    val actionModifier = if (measureOnly) Modifier else modifier.clickable(
        enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick,
    )
    val button: @Composable () -> Unit = {
        Box(
            actionModifier
                .sizeIn(minWidth = AnalysisActionMinWidth, minHeight = 30.dp)
                .padding(horizontal = AnalysisActionHorizontalPadding, vertical = 3.dp),
            contentAlignment = Alignment.Center,
        ) { content() }
    }
    if (label == null || measureOnly) button() else AnalysisTooltip(label, button)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AnalysisTooltip(label: String, content: @Composable () -> Unit) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState(),
        content = content,
    )
}
