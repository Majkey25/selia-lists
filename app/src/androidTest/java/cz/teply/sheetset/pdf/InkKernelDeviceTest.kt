package cz.teply.sheetset.pdf

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class InkKernelDeviceTest {
    @Test
    fun denseInkRetainsKotlinHitLassoCropAndUndoRules() {
        assumeTrue(System.getProperty("os.arch").orEmpty() in setOf("aarch64", "arm64"))
        assertTrue("The arm64 build must load the Blood kernel", InkKernel.available)
        val rng = Random(19731)
        fun point() = NormalizedPoint(rng.nextFloat(), rng.nextFloat())
        for (kind in InkKind.entries) {
            repeat(160) { index ->
                val points = List(1 + index % 12) { point() }
                val short = InkAnnotation("ink", kind, 0.07f, points)
                // Repeated samples do not move a cap or introduce a join. Use the short
                // Kotlin path as the reference for the same line with dense sampling.
                val dense = short.copy(points = points.flatMap { p -> List(20) { p } })
                val p = if (index % 4 == 0) points.first() else point()
                val width = if (index % 2 == 0) 2400f else 600f
                val height = 1200f
                val radius = (index % 5) * 0.01f
                compareQueries(short, dense, p, radius, width, height)
            }
        }
        val point = NormalizedPoint(0.5f, 0.5f)
        val stroke = InkAnnotation("line", InkKind.PEN, 0.01f, List(65) { NormalizedPoint(it / 64f, 0.5f) })
        assertEquals(null, listOf(stroke).topmostHit(point, 0f, crop = NormalizedRect(0.1f, 0f, 0.9f, 1f)))
        val erased = AnnotationHistory().add(stroke).erase(point, 0.01f)
        assertTrue(erased.annotations.isEmpty())
        assertEquals(listOf(stroke), erased.undo().annotations)
    }

    private fun compareQueries(
        short: InkAnnotation,
        dense: InkAnnotation,
        p: NormalizedPoint,
        radius: Float,
        width: Float,
        height: Float,
    ) {
        require(width == 600f || width == 2400f)
        val native = InkKernel.hit(dense, width, height, p.x.toDouble() * width,
            p.y.toDouble() * height, radius.toDouble() * minOf(width, height))
        assertNotNull(native)
        assertEquals(short.hitInKotlin(p, radius, width, height), native)
        val rect = NormalizedRect(0.35f, 0.1f, 0.45f, 0.3f)
        val selected = InkKernel.intersects(dense, width, height, dense.normalizedBounds(), rect)
        assertNotNull(selected)
        val reference = short.intersectsInKotlin(rect, width, height)
        assertEquals(reference, selected)
        assertEquals(reference, listOf(dense).lassoSelection(rect, width, height).isNotEmpty())
    }
}
