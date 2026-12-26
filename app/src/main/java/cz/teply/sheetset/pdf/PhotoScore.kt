package cz.teply.sheetset.pdf

import android.content.ContentResolver
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.net.Uri
import java.io.OutputStream
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal const val MAX_PHOTOS = 12

// A PdfDocument may retain native copies of its pages until writeTo finishes.
internal fun photoSize(width: Int, height: Int, count: Int): Pair<Int, Int> {
    require(width > 0 && height > 0 && count in 1..MAX_PHOTOS)
    val pixels = minOf(6_000_000, 18_000_000 / count)
    val scale = minOf(1.0, 3600.0 / maxOf(width, height), sqrt(pixels / (width.toDouble() * height)))
    return (width * scale).roundToInt().coerceAtLeast(1) to (height * scale).roundToInt().coerceAtLeast(1)
}

internal suspend fun writePhotoScore(resolver: ContentResolver, photos: List<Uri>, output: OutputStream) {
    require(photos.size in 1..MAX_PHOTOS)
    val context = currentCoroutineContext()
    val document = PdfDocument()
    try {
        photos.forEachIndexed { index, uri ->
            context.ensureActive()
            // ImageDecoder applies EXIF rotation before drawing, including mirrored camera photos.
            val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
                val (width, height) = photoSize(info.size.width, info.size.height, photos.size)
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetSize(width, height)
            }
            try {
                val points = 842f / maxOf(bitmap.width, bitmap.height)
                val width = (bitmap.width * points).roundToInt().coerceAtLeast(1)
                val height = (bitmap.height * points).roundToInt().coerceAtLeast(1)
                val page = document.startPage(PdfDocument.PageInfo.Builder(width, height, index + 1).create())
                try {
                    page.canvas.drawColor(Color.WHITE)
                    page.canvas.drawBitmap(bitmap, null, RectF(0f, 0f, width.toFloat(), height.toFloat()), null)
                } finally {
                    document.finishPage(page)
                }
            } finally {
                bitmap.recycle()
            }
        }
        context.ensureActive()
        document.writeTo(output)
    } finally {
        document.close()
    }
}
