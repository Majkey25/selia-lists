package cz.teply.sheetset.pdf

import kotlin.math.min

internal object InkKernel {
    val available = try {
        if (System.getProperty("os.arch").orEmpty() in setOf("aarch64", "arm64")) {
            System.loadLibrary("seliaink_jni")
            version() == 1
        } else false
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    private external fun version(): Int
    private external fun query(
        path: FloatArray,
        pageWidth: Double,
        pageHeight: Double,
        halfWidth: Double,
        highlighter: Boolean,
        x: Double,
        y: Double,
        radius: Double,
        box: DoubleArray?,
    ): Int

    private fun InkAnnotation.coordinates(): FloatArray? {
        if (points.size < 16 || !available) return null
        val data = FloatArray(2 * points.size)
        points.forEachIndexed { index, p ->
            // The Kotlin polygon builder distinguishes signed zero in duplicate vertices.
            if (p.x.toRawBits() == Int.MIN_VALUE || p.y.toRawBits() == Int.MIN_VALUE) return null
            data[2 * index] = p.x
            data[2 * index + 1] = p.y
        }
        return data
    }

    /** Null leaves the existing Kotlin calculation in control. */
    fun hit(
        ink: InkAnnotation,
        pageWidth: Float,
        pageHeight: Float,
        x: Double,
        y: Double,
        radius: Double,
    ): Boolean? {
        val path = ink.coordinates() ?: return null
        val halfWidth = ink.width.toDouble() * min(pageWidth, pageHeight) / 2
        return when (query(path, pageWidth.toDouble(), pageHeight.toDouble(), halfWidth,
            ink.kind == InkKind.HIGHLIGHTER, x, y, radius, null)) {
            1 -> false
            2 -> true
            else -> null
        }
    }

    fun intersects(
        ink: InkAnnotation,
        pageWidth: Float,
        pageHeight: Float,
        bounds: NormalizedRect,
        lasso: NormalizedRect,
    ): Boolean? {
        val path = ink.coordinates() ?: return null
        val box = doubleArrayOf(
            bounds.left.toDouble() * pageWidth, bounds.top.toDouble() * pageHeight,
            bounds.right.toDouble() * pageWidth, bounds.bottom.toDouble() * pageHeight,
        )
        val halfWidth = ink.width.toDouble() * min(pageWidth, pageHeight) / 2
        val result = query(path, pageWidth.toDouble(), pageHeight.toDouble(), halfWidth,
            ink.kind == InkKind.HIGHLIGHTER, 0.0, 0.0, 0.0, box)
        if (result != 1) return null
        return box[0] <= lasso.right.toDouble() * pageWidth && box[2] >= lasso.left.toDouble() * pageWidth &&
            box[1] <= lasso.bottom.toDouble() * pageHeight && box[3] >= lasso.top.toDouble() * pageHeight
    }
}
