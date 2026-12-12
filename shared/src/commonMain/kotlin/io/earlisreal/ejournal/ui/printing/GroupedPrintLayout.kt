package io.earlisreal.ejournal.ui.printing

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect

internal data class GroupedPrintText(val value: String, val at: Offset, val heading: Boolean = false)
internal data class GroupedPrintMark(val anchor: Offset, val label: GroupedPrintText)

internal data class GroupedPrintBlock(
    val bounds: Rect,
    val chartBounds: Rect,
    val panel: GroupedChartPanel? = null,
    val individual: PrintChart? = null,
    val text: List<GroupedPrintText> = emptyList(),
    val marks: List<GroupedPrintMark> = emptyList(),
) {
    val hasBars get() = panel?.bars?.isNotEmpty() ?: (individual?.bars?.isNotEmpty() == true)
}

internal fun packGroupedPrintBlocks(
    blocks: List<GroupedPrintBlock>,
    paper: PrintLayout,
    margins: PrintMargins,
): List<List<GroupedPrintBlock>> {
    val pages = mutableListOf<List<GroupedPrintBlock>>()
    var page = mutableListOf<GroupedPrintBlock>()
    var top = margins.top
    val bottom = paper.height - margins.bottom
    for (block in blocks) {
        if (page.isNotEmpty() && top + block.bounds.height > bottom) {
            pages.add(page)
            page = mutableListOf()
            top = margins.top
        }
        require(top + block.bounds.height <= bottom) { "The printable area is too small for the grouped chart." }
        page += block.copy(bounds = block.bounds.translate(Offset(margins.left, top)))
        top += block.bounds.height + mmToPoints(2)
    }
    if (page.isNotEmpty()) pages.add(page)
    return pages
}

internal expect suspend fun layoutGroupedPrintDocument(
    items: List<GroupedPrintItem>,
    orientation: PrintOrientation,
    style: PrintStyle,
    margins: PrintMargins,
    overlapVolume: Boolean,
): TradePrintDocument
