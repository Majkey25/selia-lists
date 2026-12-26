package cz.teply.sheetset.pdf

import cz.teply.sheetset.ui.dragCrop
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PageCropsTest {
    private val margins = NormalizedRect(0.1f, 0.2f, 0.9f, 0.85f)

    @Test
    fun eraserAndSelectionCannotReachPastACroppedEdge() {
        val area = NormalizedRect(0.2f, 0f, 0.8f, 1f)
        val point = NormalizedPoint(0.205f, 0.5f)
        val hidden = InkAnnotation("n", InkKind.PEN, 0.004f, listOf(NormalizedPoint(0.19f, 0.5f)))
        val visible = hidden.copy(id = "v", points = listOf(NormalizedPoint(0.208f, 0.5f)))
        val marks = listOf(visible, hidden)
        assertEquals(hidden, marks.topmostHit(point, FULL_PAGE.hitRadius(point, 0.025f)))
        assertEquals(visible, marks.topmostHit(point, area.hitRadius(point, 0.025f)))
    }

    @Test
    fun duplicateAndMoveRespectTheCroppedEdges() {
        val crop = NormalizedRect(.2f, .2f, .8f, .8f)
        val marks = listOf(ShapeAnnotation("edge", ShapeKind.LINE,
            NormalizedPoint(.778f, .5f), NormalizedPoint(.798f, .6f), .003f))
        val copy = marks.duplicateSelection(setOf("edge"), crop = crop) { "copy" }.last()
        assertTrue(copy.editableIn(crop))
        assertTrue((copy as ShapeAnnotation).end.x < .798f)
        val moved = marks.translateSelection(setOf("edge"), .5f, -.6f, crop = crop).single()
        assertTrue(moved.editableIn(crop))
        assertEquals(.8f, (moved as ShapeAnnotation).end.x, .0001f)
        assertEquals(.2f, moved.start.y, .0001f)
    }

    @Test
    fun croppedToolsIgnoreHiddenUnderlinesAndTheInsideOfClippedShapes() {
        val crop = NormalizedRect(.2f, .2f, .8f, .5f)
        val point = NormalizedPoint(.4f, .45f)
        val marks = listOf(
            MarkupAnnotation("u", MarkupKind.UNDERLINE, listOf(NormalizedRect(.3f, .4f, .7f, .6f))),
            ShapeAnnotation("r", ShapeKind.RECTANGLE, NormalizedPoint(.1f, .1f), NormalizedPoint(.9f, .6f), .003f),
        )
        assertEquals("r", marks.topmostHit(point, 0f)?.id)
        assertEquals(null, marks.topmostHit(point, 0f, crop = crop))
        assertEquals(emptySet<String>(), marks.lassoSelection(crop, crop = crop))
    }

    @Test
    fun fullDocumentCropAndSinglePageResetRoundTripWithoutMovingNotes() {
        val note = InkAnnotation("n", InkKind.PEN, 0.004f, listOf(NormalizedPoint(0.01f, 0.95f)))
        val original = DocumentAnnotations(mapOf(0 to listOf(note)))
        val originalJson = AnnotationJson.encode(original)
        assertEquals(3, JSONObject(originalJson).getInt("version"))
        assertEquals(FULL_PAGE, AnnotationJson.decode(originalJson).crops[0])

        val cropped = original.copy(crops = PageCrops(margins).withPage(1, FULL_PAGE))
        val encoded = AnnotationJson.encode(cropped)
        assertEquals(5, JSONObject(encoded).getInt("version"))
        val loaded = AnnotationJson.decode(encoded)
        assertEquals(margins, loaded.crops[0])
        assertEquals(FULL_PAGE, loaded.crops[1])
        assertEquals(margins, loaded.crops[1_000_000])
        assertEquals(margins, loaded.withPage(0, emptyList()).crops[0])
        assertEquals(originalJson, AnnotationJson.encode(loaded.copy(crops = PageCrops())))
    }

    @Test
    fun corruptCropCannotHideAnEntirePage() {
        val valid = JSONObject(AnnotationJson.encode(DocumentAnnotations(crops = PageCrops(margins))))
        for (page in listOf("-1", "3")) {
            val rect = if (page == "-1") "[0,0,1,1]" else "[0.49,0.2,0.5,0.8]"
            valid.put("crops", JSONObject("""{"$page":$rect}"""))
            assertThrows(IllegalArgumentException::class.java) { AnnotationJson.decode(valid.toString()) }
        }
    }

    @Test
    fun draggedCornersClampToPageAndKeepEnoughAreaToReadjust() {
        val inset = FULL_PAGE.dragCrop(-1, -1, 0.1f, 0.2f)
        assertEquals(margins, inset.dragCrop(1, 1, -0.1f, -0.15f))
        val smallest = margins.dragCrop(-1, 1, 1f, -1f)
        assertEquals(MIN_CROP_SIZE, smallest.right - smallest.left, 1e-6f)
        assertEquals(MIN_CROP_SIZE, smallest.bottom - smallest.top, 1e-6f)
        PageCrops(smallest)
        val moved = smallest.dragCrop(0, 0, -2f, 4f)
        assertEquals(0f, moved.left)
        assertEquals(1f, moved.bottom)
        assertEquals(MIN_CROP_SIZE, moved.bottom - moved.top, 1e-6f)
    }
}
