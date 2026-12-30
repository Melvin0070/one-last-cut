package com.onelastcut.app

import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.IOException
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

/** The ways a phone's PDF reader gives up on a file. Robolectric has no reader of its own to hand one to. */
@Implements(PdfRenderer::class)
class ShadowPdfRenderer {
    enum class Kind { NO_PAGES, NOT_A_PDF, LOCKED, BAD_PAGE, BAD_ARGUMENT }

    @Implementation
    @Suppress("ktlint:standard:function-naming", "FunctionName", "unused")
    fun __constructor__(file: ParcelFileDescriptor) {
        check(file.statSize > 0)
        if (kind == Kind.NOT_A_PDF) throw IOException("not a PDF")
        if (kind == Kind.LOCKED) throw SecurityException("password")
    }

    @Implementation
    fun getPageCount() = if (kind == Kind.NO_PAGES) 0 else 1

    @Implementation
    fun openPage(index: Int): PdfRenderer.Page = when (kind) {
        Kind.BAD_PAGE -> throw IllegalStateException("cannot load page $index")
        else -> throw IllegalArgumentException("Invalid page index")
    }

    @Implementation
    fun close() = Unit

    @Implementation
    fun finalize() = Unit

    companion object {
        var kind = Kind.NO_PAGES
    }
}
