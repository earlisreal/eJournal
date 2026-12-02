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
        append(Printable { _, _, _ -> Printable.NO_SUCH_PAGE }, requested, document.pages.size)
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
    PreparedTradePrint(margins) { printableDocument ->
        withContext(Dispatchers.IO) {
            job.setPageable(Book().apply {
                append(TradePrintable(printableDocument), validated, printableDocument.pages.size)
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
        orientation == if (layout.landscape) PageFormat.LANDSCAPE else PageFormat.PORTRAIT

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
        if (pageIndex !in document.pages.indices) return Printable.NO_SUCH_PAGE
        val margins = document.margins
        val available = format.margins()
        if (!format.matches(document.layout) ||
            available.left > margins.left + MARGIN_TOLERANCE || available.top > margins.top + MARGIN_TOLERANCE ||
            available.right > margins.right + MARGIN_TOLERANCE || available.bottom > margins.bottom + MARGIN_TOLERANCE
        ) throw PrinterException("The printer changed the page settings. Review the A4 layout and margins in the print dialog.")
        if (pageIndex != cachedIndex) {
            cachedPage = renderTradePage(document, pageIndex, dpi = 300)
            cachedIndex = pageIndex
        }
        val page = checkNotNull(cachedPage)
        // The graphics origin is the top-left of the physical page, including the device margins.
        val scale = 72.0 / 300
        (graphics as Graphics2D).drawImage(page, AffineTransform.getScaleInstance(scale, scale), null)
        return Printable.PAGE_EXISTS
    }
}

private const val MARGIN_TOLERANCE = 0.5f
