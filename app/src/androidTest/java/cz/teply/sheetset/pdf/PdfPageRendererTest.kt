package cz.teply.sheetset.pdf

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import cz.teply.sheetset.settings.PageFit
import java.io.File
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PdfPageRendererTest {
    @Test
    fun turnsAndDocumentReplacementUseTheCurrentSourceAndFit() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val first = createPdf(context, Color.BLUE)
        val replacement = createPdf(context, Color.GREEN)
        try {
            PdfPageRenderer().use { renderer ->
                assertPage(renderer, first, 0, Color.BLUE)
                val bytes = 1440L * 2038 * 4
                assertNull(renderer.render(request(first, 1), byteLimit = bytes - 1))
                requireNotNull(renderer.render(request(first, 1), byteLimit = bytes)).bitmap.recycle()
                assertNull(renderer.render(request(first, 2)))
                assertPage(renderer, first, 1, Color.RED)
                assertPage(renderer, replacement, 0, Color.GREEN)
                assertPage(renderer, first, 0, Color.BLUE)

                val modified = first.lastModified()
                replacement.copyTo(first, overwrite = true)
                check(first.setLastModified(modified + 2_000))
                assertPage(renderer, first, 0, Color.GREEN)
                renderer.close()
                assertPage(renderer, first, 0, Color.GREEN)
            }
        } finally {
            first.delete()
            replacement.delete()
        }
    }

    @Test
    fun moreScoresThanOpenDocumentsKeepRendering() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val files = listOf(Color.BLUE, Color.GREEN, Color.CYAN, Color.MAGENTA).map { it to createPdf(context, it) }
        try {
            PdfPageRenderer().use { renderer ->
                repeat(2) { files.forEach { (color, file) -> assertPage(renderer, file, 0, color) } }
            }
        } finally {
            files.forEach { it.second.delete() }
        }
    }

    @Test
    fun detailShowsTheRequestedRegionOfTheEnlargedPage() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "detail-${UUID.randomUUID()}.pdf")
        val document = PdfDocument()
        try {
            val page = document.startPage(PdfDocument.PageInfo.Builder(100, 200, 1).create())
            page.canvas.drawRect(50f, 100f, 100f, 200f, Paint().apply { color = Color.RED })
            document.finishPage(page)
            file.outputStream().use(document::writeTo)
            PdfPageRenderer().use { renderer ->
                val request = PdfDetailRequest(PdfSource(file), 0, 1_000, 2_000, left = 400, top = 900, 300, 400)
                val bitmap = renderer.renderDetail(request)
                try {
                    assertEquals(300, bitmap.width)
                    assertEquals(400, bitmap.height)
                    assertEquals(Color.WHITE, bitmap.getPixel(95, 300))
                    assertEquals(Color.WHITE, bitmap.getPixel(200, 95))
                    assertEquals(Color.RED, bitmap.getPixel(105, 105))
                    assertEquals(Color.RED, bitmap.getPixel(299, 399))
                } finally {
                    bitmap.recycle()
                }
            }
        } finally {
            document.close()
            file.delete()
        }
    }

    private fun request(file: File, index: Int) = PdfPageRequest(PdfSource(file), index, 720, 1280, PageFit.PAGE, 1f)

    private fun assertPage(renderer: PdfPageRenderer, file: File, index: Int, color: Int) {
        val page = requireNotNull(renderer.render(request(file, index)))
        try {
            assertEquals(595, page.pageWidth)
            assertEquals(842, page.pageHeight)
            assertEquals(1440, page.bitmap.width)
            assertEquals(2038, page.bitmap.height)
            assertEquals(color, page.bitmap.getPixel(360, 509))
        } finally {
            page.bitmap.recycle()
        }
    }

    private fun createPdf(context: Context, firstPageColor: Int): File {
        val file = File(context.cacheDir, "raster-${UUID.randomUUID()}.pdf")
        val document = PdfDocument()
        try {
            repeat(2) { index ->
                val page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, index + 1).create())
                page.canvas.drawColor(if (index == 0) firstPageColor else Color.RED)
                document.finishPage(page)
            }
            file.outputStream().use(document::writeTo)
        } finally {
            document.close()
        }
        return file
    }
}
