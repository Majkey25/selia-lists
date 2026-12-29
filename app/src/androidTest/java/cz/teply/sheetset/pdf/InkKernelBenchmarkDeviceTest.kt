package cz.teply.sheetset.pdf

import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.random.Random
import kotlin.system.measureNanoTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class InkKernelBenchmarkDeviceTest {
    @Test
    fun compareAnnotatedPageQueries() {
        assumeTrue(System.getProperty("os.arch").orEmpty() in setOf("aarch64", "arm64"))
        assertTrue(InkKernel.available)
        val point = NormalizedPoint(0.52f, 0.5f)
        val rect = NormalizedRect(0.15f, 0.15f, 0.65f, 0.8f)
        for (kind in InkKind.entries) {
            val random = Random(412028)
            val page = List(300) { id ->
                InkAnnotation("$id", kind, 0.005f, List(64) { i ->
                    NormalizedPoint((id % 25 * 40 + i) / 1100f, (id / 25 * 40 + random.nextFloat() * 10) / 480f)
                })
            }
            compare("$kind hit", {
                page.filter { it.hitInKotlin(point, 0.02f, 1200f, 1800f) }
            }, {
                page.filter { it.hitTest(point, 0.02f, 1200f, 1800f) }
            })
            compare("$kind lasso", {
                page.filter { it.intersectsInKotlin(rect, 1200f, 1800f) }.mapTo(mutableSetOf()) { it.id }
            }, {
                page.lassoSelection(rect, 1200f, 1800f)
            })
        }
    }

    private fun compare(name: String, reference: () -> Any, actual: () -> Any) {
        val kotlinTimes = mutableListOf<Long>()
        val kernelTimes = mutableListOf<Long>()
        val expected = reference()
        fun sample(action: () -> Any, times: MutableList<Long>, warmup: Boolean) {
            val result: Any
            val elapsed = measureNanoTime { result = action() }
            assertEquals(expected, result)
            if (!warmup) times += elapsed
        }
        repeat(13) { index ->
            if (index % 2 == 0) {
                sample(reference, kotlinTimes, index < 4)
                sample(actual, kernelTimes, index < 4)
            } else {
                sample(actual, kernelTimes, index < 4)
                sample(reference, kotlinTimes, index < 4)
            }
        }
        val message = "$name median µs, Kotlin ${kotlinTimes.sorted()[4] / 1000}, integrated ${kernelTimes.sorted()[4] / 1000}"
        InstrumentationRegistry.getInstrumentation().sendStatus(2, Bundle().apply { putString("bloodTiming", message) })
    }
}
