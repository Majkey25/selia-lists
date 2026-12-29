package cz.teply.sheetset.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.os.ParcelFileDescriptor
import androidx.core.content.FileProvider
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoScoreTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun galleryPagesKeepTheirOrderAndOrientation() = runBlocking {
        val dir = File(context.cacheDir, "score-camera").apply { mkdirs() }
        val photos = listOf(File(dir, "portrait.jpg"), File(dir, "landscape.jpg"))
        val score = File.createTempFile("photo-test-", ".pdf", context.cacheDir)
        try {
            val uris = photos.mapIndexed { i, file ->
                val bitmap = createBitmap(240, 180)
                bitmap.eraseColor(if (i == 0) Color.RED else Color.BLUE)
                file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 98, it)) }
                bitmap.recycle()
                if (i == 0) ExifInterface(file.absolutePath).apply {
                    setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
                    saveAttributes()
                }
                FileProvider.getUriForFile(context, "${context.packageName}.files", file)
            }
            score.outputStream().use { writePhotoScore(context.contentResolver, uris, it) }
            PdfRenderer(ParcelFileDescriptor.open(score, ParcelFileDescriptor.MODE_READ_ONLY)).use { renderer ->
                assertEquals(2, renderer.pageCount)
                repeat(2) { i ->
                    renderer.openPage(i).use { page ->
                        assertEquals(i == 0, page.height > page.width)
                        val sample = createBitmap(20, 20)
                        page.render(sample, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val pixel = sample.getPixel(10, 10)
                        assertTrue((if (i == 0) Color.red(pixel) else Color.blue(pixel)) > 240)
                        sample.recycle()
                    }
                }
            }
        } finally {
            photos.forEach { it.delete() }
            score.delete()
        }
    }
}
