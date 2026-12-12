package io.earlisreal.ejournal.ui.printing

import java.awt.Graphics2D
import java.awt.geom.AffineTransform
import java.awt.image.BufferedImage
import java.awt.print.Book
import java.awt.print.PageFormat
import java.awt.print.Paper
import java.awt.print.Printable
import java.awt.print.PrinterException
import java.awt.print.PrinterJob
import javax.print.attribute.HashPrintRequestAttributeSet
import javax.print.attribute.standard.DialogTypeSelection
import javax.print.attribute.standard.MediaPrintableArea
import javax.print.attribute.standard.MediaSizeName
import javax.print.attribute.standard.OrientationRequested
import javax.print.attribute.standard.PageRanges
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max

internal actual suspend fun chooseTradePrinter(document: TradePrintDocument): PreparedTradePrint? = withContext(Dispatchers.IO) {
    val job = PrinterJob.getPrinterJob()
    if (PrinterJob.lookupPrintServices().isEmpty()) throw PrinterException("No printers are available.")
    job.jobName = "eJournal Trade Charts"
    val layout = document.layout
    val orientation = if (layout.landscape) OrientationRequested.LANDSCAPE else OrientationRequested.PORTRAIT
    val attributes = HashPrintRequestAttributeSet().apply {
        add(MediaSizeName.ISO_A4)
        add(orientation)
        add(DialogTypeSelection.NATIVE)
    }
    val requested = a4Format(layout.landscape)
    job.setPageable(Book().apply {
        append(Printable { _, _, _ -> Printable.NO_SUCH_PAGE }, requested, document.pageCount)
    })
    if (!job.printDialog(attributes)) return@withContext null
    val chosen = job.getPageFormat(attributes)
    if (!chosen.matches(layout) || job.printService?.isAttributeValueSupported(MediaSizeName.ISO_A4, null, null) == false) {
        throw PrinterException("Choose A4 ${if (layout.landscape) "landscape" else "portrait"} in the print dialog.")
    }
    val validated = job.validatePage(requested)
    if (!validated.matches(layout)) throw PrinterException("The selected printer could not use this A4 layout.")
    val minimum = document.margins
    val device = validated.margins()
    val user = if (attributes.containsKey(MediaPrintableArea::class.java)) chosen.margins() else device
    val margins = PrintMargins(
        largestMargin(minimum.left, device.left, user.left),
        largestMargin(minimum.top, device.top, user.top),
        largestMargin(minimum.right, device.right, user.right),
        largestMargin(minimum.bottom, device.bottom, user.bottom),
    )
    if (layout.width - margins.left - margins.right < layout.width * 0.55f ||
        layout.height - margins.top - margins.bottom < layout.height * 0.55f
    ) throw PrinterException("The printer's printable area is too small for this layout.")
    PreparedTradePrint(margins, attributes.containsKey(PageRanges::class.java)) { printableDocument ->
        withContext(Dispatchers.IO) {
            job.setPageable(Book().apply {
                append(TradePrintable(printableDocument), validated, printableDocument.pageCount)
            })
            job.print(attributes)
        }
    }
}

private fun largestMargin(preset: Float, device: Float, selected: Float): Float =
    max(device, selected).takeIf { it > preset + MARGIN_TOLERANCE } ?: preset

internal fun a4Format(landscape: Boolean): PageFormat = PageFormat().apply {
    paper = Paper().apply {
        val width = mmToPoints(210).toDouble()
        val height = mmToPoints(297).toDouble()
        setSize(width, height)
        setImageableArea(0.0, 0.0, width, height)
    }
    orientation = if (landscape) PageFormat.LANDSCAPE else PageFormat.PORTRAIT
}

private fun PageFormat.matches(layout: PrintLayout): Boolean =
    abs(width - layout.width) < 2.0 && abs(height - layout.height) < 2.0 &&
        (orientation != PageFormat.PORTRAIT) == layout.landscape

private fun PageFormat.margins() = PrintMargins(
    imageableX.toFloat(), imageableY.toFloat(),
    (width - imageableX - imageableWidth).toFloat(),
    (height - imageableY - imageableHeight).toFloat(),
)

internal class TradePrintable(private val document: TradePrintDocument) : Printable {
    private var cachedIndex = -1
    private var cachedPage: BufferedImage? = null

    @Synchronized
    override fun print(graphics: java.awt.Graphics, format: PageFormat, pageIndex: Int): Int {
        if (pageIndex !in 0 until document.pageCount) return Printable.NO_SUCH_PAGE
        val layout = document.layout
        if (!format.matches(layout)) throw PrinterException("The printer changed the A4 paper size or orientation.")
        val margins = document.margins
        val contentWidth = layout.width.toDouble() - margins.left - margins.right
        val contentHeight = layout.height.toDouble() - margins.top - margins.bottom
        // The driver may report tighter margins when drawing the page. Keep the whole layout inside them.
        val left = maxOf(margins.left.toDouble(), format.imageableX)
        val top = maxOf(margins.top.toDouble(), format.imageableY)
        val right = minOf(format.width - margins.right, format.imageableX + format.imageableWidth)
        val bottom = minOf(format.height - margins.bottom, format.imageableY + format.imageableHeight)
        val width = right - left
        val height = bottom - top
        if (document.groupedPages != null && (width < contentWidth - MARGIN_TOLERANCE || height < contentHeight - MARGIN_TOLERANCE)) {
            throw PrinterException("The printer reported a smaller printable area. Increase the margins in Print preview and try again.")
        }
        val fit = if (document.groupedPages != null) 1.0 else minOf(1.0, width / contentWidth, height / contentHeight)
        if (!fit.isFinite() || fit <= 0.0) throw PrinterException("The printer reported no usable area for this A4 layout.")

        if (pageIndex != cachedIndex) {
            cachedPage = renderTradePage(document, pageIndex, dpi = PRINT_DPI)
            cachedIndex = pageIndex
        }
        val page = checkNotNull(cachedPage)
        val placement = AffineTransform().apply {
            translate(left + (width - contentWidth * fit) / 2, top + (height - contentHeight * fit) / 2)
            scale(fit, fit)
            translate(-margins.left.toDouble(), -margins.top.toDouble())
            scale(72.0 / PRINT_DPI, 72.0 / PRINT_DPI)
        }
        (graphics as Graphics2D).drawImage(page, placement, null)
        return Printable.PAGE_EXISTS
    }
}

private const val MARGIN_TOLERANCE = 0.5f
private const val PRINT_DPI = 300
