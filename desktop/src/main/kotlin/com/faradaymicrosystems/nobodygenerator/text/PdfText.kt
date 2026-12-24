package com.faradaymicrosystems.nobodygenerator.text

import android.content.Context
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.text.PDFTextStripper
import java.io.File

/** Pulls the raw text out of a PDF. */
object PdfText {
    fun read(@Suppress("UNUSED_PARAMETER") context: Context, file: File): PdfPages {
        PDDocument.load(file).use { doc ->
            val stripper = PDFTextStripper().apply { lineSeparator = "\n" }
            val pages = (1..doc.numberOfPages).map { page ->
                stripper.startPage = page
                stripper.endPage = page
                stripper.getText(doc)
            }
            return PdfPages(doc.documentInformation?.title, pages)
        }
    }
}
