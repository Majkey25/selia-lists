package cz.teply.sheetset.pdf

import android.graphics.Canvas
import android.graphics.Picture
import android.graphics.RectF
import android.graphics.Typeface
import java.util.IdentityHashMap
import kotlin.math.roundToInt

/** Replays each page's unchanged annotations instead of rebuilding their paths and text every frame. */
internal class AnnotationPictures(private val symbolTypeface: Typeface) {
    private val pictures = IdentityHashMap<List<PageAnnotation>, Picture>()

    fun draw(canvas: Canvas, annotations: List<PageAnnotation>, page: RectF) {
        if (annotations.isEmpty() || page.isEmpty) return
        val picture = pictures[annotations] ?: record(annotations, page).also {
            if (pictures.size >= MAX_PICTURES) pictures.clear()
            pictures[annotations] = it
        }
        canvas.drawPicture(picture, page)
    }

    private fun record(annotations: List<PageAnnotation>, page: RectF): Picture {
        val picture = Picture()
        val width = (page.width() / page.height() * RECORDED_HEIGHT).roundToInt().coerceAtLeast(1)
        val recording = picture.beginRecording(width, RECORDED_HEIGHT)
        val bounds = RectF(0f, 0f, width.toFloat(), RECORDED_HEIGHT.toFloat())
        annotations.forEach { AnnotationRenderer.draw(recording, it, bounds, symbolTypeface) }
        picture.endRecording()
        return picture
    }

    private companion object {
        // The shown page, both neighbors and one replaced list.
        const val MAX_PICTURES = 4
        const val RECORDED_HEIGHT = 4_096
    }
}
