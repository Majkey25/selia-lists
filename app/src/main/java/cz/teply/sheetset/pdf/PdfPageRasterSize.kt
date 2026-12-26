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
    // At 1080 px a full A4 page needs 6.6 MP for 2x sampling. Only use
    // that space when the existing cache still fits both neighboring pages.
    val fitPixels = if (zoom == 1f) 7_000_000 else MAX_PAGE_RASTER_PIXELS
    val limit = minOf(
        MAX_PAGE_RASTER_SIDE / pageWidth,
        MAX_PAGE_RASTER_SIDE / pageHeight,
        sqrt(minOf(maxPixels, fitPixels) / (pageWidth.toFloat() * pageHeight)),
    )
    // At fit, thin staff lines can fall between pixels. Average an exact 2x raster
    // where it fits. Otherwise keep a 1:1 raster instead of resampling by a fraction.
    val scale = if (zoom == 1f && fit * 2f <= limit) fit * 2f else minOf(fit * zoom, limit)
    return PdfPageRasterSize(
        width = (pageWidth * scale).roundToInt().coerceAtLeast(1),
        height = (pageHeight * scale).roundToInt().coerceAtLeast(1),
    )
}

/** Rounds the zoom up to a few steps, so nearby zoom levels share one prepared page. */
internal fun pageRasterZoom(zoom: Float): Float = (ceil(zoom * 2f) / 2f).coerceIn(1f, MAX_PAGE_RASTER_ZOOM)
