package cz.teply.sheetset.pdf

import cz.teply.sheetset.settings.PageFit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfPageRasterSizeTest {
    @Test
    fun fitSamplesThinStavesTwiceWhenTheCacheAllowsIt() {
        assertEquals(PdfPageRasterSize(1440, 2038), size(595, 842, 720, 1280))
        assertEquals(PdfPageRasterSize(720, 1019), size(595, 842, 360, 1280))
        assertEquals(PdfPageRasterSize(720, 1019),
            pdfPageRasterSize(595, 842, 720, 1280, PageFit.PAGE, 1f, 2_000_000))
    }

    @Test
    fun fullHdScoresOnlySupersampleWithEnoughRoomForNeighbors() {
        fun render(cacheMiB: Int) = pdfPageRasterSize(
            595, 842, 1080, 2310, PageFit.PAGE, 1f, cacheMiB * 1024 * 1024 / 3 / 4,
        )
        assertEquals(1080, render(64).width)
        assertEquals(2160, render(96).width)
        assertTrue(render(96).let { it.width * it.height * 4 * 3 } <= 96 * 1024 * 1024)
    }

    @Test
    fun landscapeAndHalfPageUseTheSelectedFit() {
        assertEquals(PdfPageRasterSize(1018, 1440), size(595, 842, 1280, 720))
        assertEquals(
            PdfPageRasterSize(1280, 1811),
            pdfPageRasterSize(595, 842, 1280, 720, PageFit.WIDTH, 1f),
        )
    }

    @Test
    fun largeTabletGetsOnePixelPerScreenPixel() {
        assertEquals(PdfPageRasterSize(1600, 2264), size(595, 842, 1600, 2560))
    }

    @Test
    fun zoomStepsShareOneRasterAndStayWithinThePixelLimit() {
        assertEquals(listOf(1f, 1.5f, 1.5f, 2f, 2f), listOf(1f, 1.01f, 1.5f, 1.6f, 5f).map(::pageRasterZoom))
        assertEquals(PdfPageRasterSize(1440, 2038), size(595, 842, 720, 1280, zoom = 2f))
        val limited = size(595, 842, 1080, 2310, zoom = 2f)
        assertTrue("$limited", limited.width * limited.height in 4_990_000..5_010_000)
        val small = pdfPageRasterSize(595, 842, 1080, 2310, PageFit.PAGE, 2f, maxPixels = 1_000_000)
        assertTrue("$small", small.width * small.height in 990_000..1_010_000)
    }

    @Test
    fun largeAndExtremePagesStayBoundedAndNonempty() {
        assertEquals(PdfPageRasterSize(2236, 2236), size(10_000, 10_000, 4000, 4000, zoom = 5f))
        assertEquals(PdfPageRasterSize(1, 3072), size(1, Int.MAX_VALUE, 720, 1280, zoom = 5f))
    }

    @Test(expected = IllegalArgumentException::class)
    fun nonfiniteZoomIsRejected() {
        size(595, 842, 720, 1280, Float.NaN)
    }

    private fun size(width: Int, height: Int, viewWidth: Int, viewHeight: Int, zoom: Float = 1f) =
        pdfPageRasterSize(width, height, viewWidth, viewHeight, PageFit.PAGE, zoom)
}
