package cz.teply.sheetset.pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoSizeTest {
    @Test fun smallPhotosAreNotUpscaledAndLargeBatchesAreBounded() {
        assertEquals(480 to 640, photoSize(480, 640, 1))
        assertEquals(3600 to 1, photoSize(Int.MAX_VALUE, 1, 1))
        val (w, h) = photoSize(8000, 12000, MAX_PHOTOS)
        assertTrue(w * h <= 1_502_000)
        assertEquals(2.0 / 3, w.toDouble() / h, .001)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsTooManyPages() {
        photoSize(600, 800, MAX_PHOTOS + 1)
    }
}
