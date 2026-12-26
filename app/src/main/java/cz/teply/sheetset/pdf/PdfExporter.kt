package cz.teply.sheetset.pdf

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.core.graphics.createBitmap
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.OutputStream
import kotlin.math.roundToInt
import kotlin.math.sqrt

class PdfExportLimitException : IllegalArgumentException("PDF exceeds the safe export budget")

internal const val MAX_EXPORT_PAGES = 1_000
private const val MAX_EXPORT_PIXELS = 64_000_000L

internal class PdfExportBudget(availableHeapBytes: Long) {
    // Reserve half the available heap for native/parser overhead. Include one extra live bitmap.
    private val maxPixels = minOf(MAX_EXPORT_PIXELS, availableHeapBytes.coerceAtLeast(0L) / 8L)
    private var pixels = 0L
    private var largestPage = 0L

    fun include(width: Int, height: Int) {
        val (bitmapWidth, bitmapHeight) = renderSize(width, height)
        val pagePixels = bitmapWidth.toLong() * bitmapHeight
        pixels += pagePixels
        largestPage = maxOf(largestPage, pagePixels)
        if (pixels + largestPage > maxPixels) throw PdfExportLimitException()
    }
}

private fun renderSize(width: Int, height: Int): Pair<Int, Int> {
    require(width > 0 && height > 0) { "Invalid PDF page size" }
    val scale = minOf(
        2f,
        4_096f / width,
        4_096f / height,
        sqrt(12_000_000f / (width.toFloat() * height)),
    )
    return (width * scale).roundToInt().coerceAtLeast(1) to
        (height * scale).roundToInt().coerceAtLeast(1)
}

object PdfExporter {
    suspend fun export(
        source: File,
        destination: () -> OutputStream,
        annotations: DocumentAnnotations,
        symbolTypeface: Typeface,
    ) {
        val context = currentCoroutineContext()
        context.ensureActive()
        ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                if (renderer.pageCount > MAX_EXPORT_PAGES) throw PdfExportLimitException()
                val runtime = Runtime.getRuntime()
                // Garbage still counts as used memory and would reject a PDF that fits.
                runtime.gc()
                val budget = PdfExportBudget(runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory()))
                repeat(renderer.pageCount) { index ->
                    context.ensureActive()
                    renderer.openPage(index).use { page ->
                        val (width, height) = page.outputSize(annotations.crops[index])
                        budget.include(width, height)
                    }
                }
                val document = PdfDocument()
                try {
                    repeat(renderer.pageCount) { index ->
                        context.ensureActive()
                        renderer.openPage(index).use { page ->
                            val crop = annotations.crops[index]
                            val (width, height) = page.outputSize(crop)
                            val bitmap = renderPage(page, crop, width, height)
                            try {
                                val outputPage = document.startPage(
                                    PdfDocument.PageInfo.Builder(width, height, index + 1).create(),
                                )
                                try {
                                    val bounds = RectF(0f, 0f, width.toFloat(), height.toFloat())
                                    val marks = annotations.pages[index].orEmpty()
                                    if (crop != FULL_PAGE && marks.isNotEmpty()) {
                                        // Flatten only the visible area. A PDF clip alone would retain hidden text.
                                        val canvas = Canvas(bitmap)
                                        val original = crop.originalBounds(bitmap.width, bitmap.height)
                                        marks.forEach { AnnotationRenderer.draw(canvas, it, original, symbolTypeface) }
                                    }
                                    outputPage.canvas.drawBitmap(bitmap, null, bounds, null)
                                    if (crop == FULL_PAGE) marks.forEach {
                                        AnnotationRenderer.draw(outputPage.canvas, it, bounds, symbolTypeface)
                                    }
                                } finally {
                                    document.finishPage(outputPage)
                                }
                            } finally {
                                bitmap.recycle()
                            }
                        }
                    }
                    context.ensureActive()
                    destination().use { output ->
                        context.ensureActive()
                        document.writeTo(output)
                        output.flush()
                    }
                } finally {
                    document.close()
                }
            }
        }
    }

    private fun PdfRenderer.Page.outputSize(crop: NormalizedRect): Pair<Int, Int> =
        (width * (crop.right - crop.left)).roundToInt().coerceAtLeast(1) to
            (height * (crop.bottom - crop.top)).roundToInt().coerceAtLeast(1)

    private fun NormalizedRect.originalBounds(width: Int, height: Int): RectF {
        val w = width / (right - left)
        val h = height / (bottom - top)
        return RectF(-left * w, -top * h, (1f - left) * w, (1f - top) * h)
    }

    private fun renderPage(page: PdfRenderer.Page, crop: NormalizedRect, width: Int, height: Int): Bitmap {
        val (w, h) = renderSize(width, height)
        val transform = if (crop == FULL_PAGE) null else Matrix().apply {
            setRectToRect(
                RectF(0f, 0f, page.width.toFloat(), page.height.toFloat()),
                crop.originalBounds(w, h),
                Matrix.ScaleToFit.FILL,
            )
        }
        val bitmap = createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.WHITE)
            page.render(bitmap, null, transform, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
            return bitmap
        } catch (failure: Throwable) {
            bitmap.recycle()
            throw failure
        }
    }

}
