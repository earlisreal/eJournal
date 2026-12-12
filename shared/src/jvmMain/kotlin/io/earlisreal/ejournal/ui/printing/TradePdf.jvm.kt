package io.earlisreal.ejournal.ui.printing

import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.dialogs.openFileSaver
import io.github.vinceglb.filekit.path
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.apache.pdfbox.io.IOUtils
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory
import kotlin.coroutines.coroutineContext

internal actual suspend fun saveTradeChartsPdf(document: TradePrintDocument): Boolean {
    val file = FileKit.openFileSaver(suggestedName = "eJournal Trade Charts", defaultExtension = "pdf") ?: return false
    withContext(Dispatchers.IO) {
        val target = Path.of(file.path).toAbsolutePath()
        val temp = Files.createTempFile(target.parent, ".ejournal-charts-", ".pdf")
        try {
            writeTradeChartsPdf(document, temp)
            coroutineContext.ensureActive()
            Files.move(temp, target, REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temp)
        }
    }
    return true
}

internal suspend fun writeTradeChartsPdf(document: TradePrintDocument, file: Path) {
    PDDocument(IOUtils.createTempFileOnlyStreamCache()).use { pdf ->
        pdf.documentInformation.title = "eJournal Trade Charts"
        val width = document.layout.width
        val height = document.layout.height
        for (index in 0 until document.pageCount) {
            coroutineContext.ensureActive()
            val page = PDPage(PDRectangle(width, height))
            pdf.addPage(page)
            val image = LosslessFactory.createFromImage(pdf, renderTradePage(document, index, dpi = 300))
            PDPageContentStream(pdf, page).use { it.drawImage(image, 0f, 0f, width, height) }
        }
        pdf.save(file.toFile())
    }
}
