package cz.teply.sheetset.pdf

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.core.graphics.createBitmap
import cz.teply.sheetset.settings.PageFit
import java.io.File

/** A PDF as it was when the reader opened it. A file replaced at the same path is another source. */
internal data class PdfSource(val file: File, val length: Long, val modified: Long) {
    constructor(file: File) : this(file, file.length(), file.lastModified())
}

internal data class PdfPageRequest(
    val source: PdfSource,
    val index: Int,
    val viewWidth: Int,
    val viewHeight: Int,
    val fit: PageFit,
    val zoom: Float,
)

/** A region of a page, in pixels of the page drawn at [pageWidth] by [pageHeight]. */
internal data class PdfDetailRequest(
    val source: PdfSource,
    val index: Int,
    val pageWidth: Int,
    val pageHeight: Int,
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
)

internal class RenderedPdfPage(val bitmap: Bitmap, val pageWidth: Int, val pageHeight: Int) {
    val bytes: Int = bitmap.allocationByteCount

    fun covers(request: PdfPageRequest, maxPixels: Int, atPageFit: Boolean = request.zoom == 1f): Boolean {
        val needed = pdfPageRasterSize(
            pageWidth, pageHeight, request.viewWidth, request.viewHeight, request.fit, request.zoom, maxPixels,
        )
        if (atPageFit) return bitmap.width == needed.width && bitmap.height == needed.height
        return bitmap.width >= needed.width && bitmap.height >= needed.height
    }
}

// All calls, including close, stay on the owning loader's serial executor.
internal class PdfPageRenderer : AutoCloseable {
    // Setlists move between short PDFs. Keep the previous, current and next one open.
    private val documents = LinkedHashMap<PdfSource, PdfRenderer>(4, 0.75f, true)

    /** Returns null when the page is missing or its bitmap would exceed [byteLimit]. */
    fun render(
        request: PdfPageRequest,
        maxPixels: Int = MAX_PAGE_RASTER_PIXELS,
        byteLimit: Long = Long.MAX_VALUE,
    ): RenderedPdfPage? {
        val document = open(request.source)
        if (request.index !in 0 until document.pageCount) return null
        return document.openPage(request.index).use { page ->
            val size = pdfPageRasterSize(
                page.width, page.height, request.viewWidth, request.viewHeight, request.fit, request.zoom, maxPixels,
            )
            if (size.width.toLong() * size.height * 4 > byteLimit) return null
            RenderedPdfPage(page.raster(size.width, size.height, null), page.width, page.height)
        }
    }

    fun renderDetail(request: PdfDetailRequest): Bitmap =
        open(request.source).openPage(request.index).use { page ->
            val transform = Matrix().apply {
                setScale(request.pageWidth.toFloat() / page.width, request.pageHeight.toFloat() / page.height)
                postTranslate(-request.left.toFloat(), -request.top.toFloat())
            }
            page.raster(request.width, request.height, transform)
        }

    private fun open(source: PdfSource): PdfRenderer {
        documents[source]?.let { return it }
        while (documents.size >= MAX_OPEN_DOCUMENTS) {
            val oldest = documents.entries.iterator()
            val renderer = oldest.next().value
            oldest.remove()
            renderer.close()
        }
        val descriptor = ParcelFileDescriptor.open(source.file, ParcelFileDescriptor.MODE_READ_ONLY)
        val renderer = try {
            PdfRenderer(descriptor)
        } catch (failure: Throwable) {
            descriptor.close()
            throw failure
        }
        documents[source] = renderer
        return renderer
    }

    private fun PdfRenderer.Page.raster(width: Int, height: Int, transform: Matrix?): Bitmap {
        val bitmap = createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.WHITE)
            render(bitmap, null, transform, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        } catch (failure: Throwable) {
            bitmap.recycle()
            throw failure
        }
        // Upload the pixels now, so the frame that first shows them does not wait for the GPU copy.
        bitmap.prepareToDraw()
        return bitmap
    }

    override fun close() {
        documents.values.forEach(PdfRenderer::close)
        documents.clear()
    }

    private companion object {
        const val MAX_OPEN_DOCUMENTS = 3
    }
}
