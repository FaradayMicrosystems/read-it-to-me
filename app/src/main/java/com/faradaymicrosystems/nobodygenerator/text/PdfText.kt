package com.faradaymicrosystems.nobodygenerator.text

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File

/** Pulls the raw text out of a PDF. */
object PdfText {
    fun read(context: Context, file: File): PdfPages {
        PDFBoxResourceLoader.init(context.applicationContext)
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
