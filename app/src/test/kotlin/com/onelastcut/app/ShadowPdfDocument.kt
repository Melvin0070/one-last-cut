package com.onelastcut.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.pdf.PdfDocument
import java.io.OutputStream
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

/** Robolectric has no PDF writer. The page is drawn on a bitmap, and the file is only a header. */
@Implements(PdfDocument::class)
class ShadowPdfDocument {
    @Implementation
    fun startPage(info: PdfDocument.PageInfo): PdfDocument.Page {
        val canvas = Canvas(Bitmap.createBitmap(info.pageWidth, info.pageHeight, Bitmap.Config.ARGB_8888))
        return PdfDocument.Page::class.java.getDeclaredConstructor(Canvas::class.java, PdfDocument.PageInfo::class.java)
            .apply { isAccessible = true }.newInstance(canvas, info)
    }

    @Implementation
    fun finishPage(page: PdfDocument.Page) = check(page.info.pageNumber == 1)

    @Implementation
    fun writeTo(output: OutputStream) = output.write("%PDF-".toByteArray())

    @Implementation
    fun close() = Unit
}
