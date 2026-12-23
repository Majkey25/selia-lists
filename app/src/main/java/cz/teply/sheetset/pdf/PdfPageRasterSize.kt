package cz.teply.sheetset.pdf

import cz.teply.sheetset.settings.PageFit
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal const val MAX_PAGE_RASTER_PIXELS = 5_000_000
private const val MAX_PAGE_RASTER_SIDE = 3_072f
private const val MAX_PAGE_RASTER_ZOOM = 2f

internal data class PdfPageRasterSize(val width: Int, val height: Int)

/** Pixels for a whole page. Zoomed regions that need more detail are rendered separately. */
internal fun pdfPageRasterSize(
    pageWidth: Int,
    pageHeight: Int,
    viewWidth: Int,
    viewHeight: Int,
    pageFit: PageFit,
    zoom: Float,
    maxPixels: Int = MAX_PAGE_RASTER_PIXELS,
): PdfPageRasterSize {
    require(pageWidth > 0 && pageHeight > 0 && viewWidth > 0 && viewHeight > 0)
    require(zoom.isFinite() && zoom >= 1f)
    val fit = when (pageFit) {
        PageFit.PAGE -> minOf(viewWidth.toFloat() / pageWidth, viewHeight.toFloat() / pageHeight)
        PageFit.WIDTH -> viewWidth.toFloat() / pageWidth
    }
    val scale = minOf(
        fit * zoom,
        MAX_PAGE_RASTER_SIDE / pageWidth,
        MAX_PAGE_RASTER_SIDE / pageHeight,
        sqrt(maxPixels / (pageWidth.toFloat() * pageHeight)),
    )
    return PdfPageRasterSize(
        width = (pageWidth * scale).roundToInt().coerceAtLeast(1),
        height = (pageHeight * scale).roundToInt().coerceAtLeast(1),
    )
}

/** Rounds the zoom up to a few steps, so nearby zoom levels share one prepared page. */
internal fun pageRasterZoom(zoom: Float): Float = (ceil(zoom * 2f) / 2f).coerceIn(1f, MAX_PAGE_RASTER_ZOOM)
