package cz.teply.sheetset.ui

import android.view.KeyEvent
import cz.teply.sheetset.LoadedScore
import cz.teply.sheetset.ReaderUiState
import cz.teply.sheetset.loadedScore
import cz.teply.sheetset.toLoadedScore
import cz.teply.sheetset.pdf.PdfPageTarget
import cz.teply.sheetset.settings.ReaderLayout

enum class PageDirection { PREVIOUS, NEXT }

data class ReaderPosition(
    val scoreIndex: Int,
    val pageIndex: Int,
    val pagePart: Int = 0,
)

fun effectiveReaderLayout(layout: ReaderLayout, supportsTwoPage: Boolean): ReaderLayout =
    if (layout == ReaderLayout.TWO_PAGE && !supportsTwoPage) ReaderLayout.SINGLE else layout

fun pedalDirection(keyCode: Int, repeatCount: Int): PageDirection? {
    if (repeatCount != 0) return null
    return when (keyCode) {
        KeyEvent.KEYCODE_PAGE_UP,
        KeyEvent.KEYCODE_DPAD_LEFT,
        KeyEvent.KEYCODE_DPAD_UP,
        KeyEvent.KEYCODE_SPACE,
        -> PageDirection.PREVIOUS
        KeyEvent.KEYCODE_PAGE_DOWN,
        KeyEvent.KEYCODE_DPAD_RIGHT,
        KeyEvent.KEYCODE_DPAD_DOWN,
        KeyEvent.KEYCODE_ENTER,
        KeyEvent.KEYCODE_NUMPAD_ENTER,
        -> PageDirection.NEXT
        else -> null
    }
}

fun nextPosition(
    current: ReaderPosition,
    pageCounts: List<Int>,
    layout: ReaderLayout,
): ReaderPosition? {
    validatePosition(current, pageCounts)
    val count = pageCounts[current.scoreIndex]
    return when (layout) {
        ReaderLayout.SINGLE -> when {
            current.pageIndex + 1 < count -> current.copy(pageIndex = current.pageIndex + 1, pagePart = 0)
            current.scoreIndex + 1 < pageCounts.size -> ReaderPosition(current.scoreIndex + 1, 0)
            else -> null
        }
        ReaderLayout.HALF -> when {
            current.pagePart == 0 -> current.copy(pagePart = 1)
            current.pageIndex + 1 < count -> current.copy(pageIndex = current.pageIndex + 1, pagePart = 0)
            current.scoreIndex + 1 < pageCounts.size -> ReaderPosition(current.scoreIndex + 1, 0)
            else -> null
        }
        ReaderLayout.TWO_PAGE -> {
            val start = spreadStart(current.pageIndex)
            when {
                start + 2 < count -> current.copy(pageIndex = start + 2, pagePart = 0)
                current.scoreIndex + 1 < pageCounts.size -> ReaderPosition(current.scoreIndex + 1, 0)
                else -> null
            }
        }
    }
}

fun previousPosition(
    current: ReaderPosition,
    pageCounts: List<Int>,
    layout: ReaderLayout,
): ReaderPosition? {
    validatePosition(current, pageCounts)
    return when (layout) {
        ReaderLayout.SINGLE -> when {
            current.pageIndex > 0 -> current.copy(pageIndex = current.pageIndex - 1, pagePart = 0)
            current.scoreIndex > 0 -> ReaderPosition(
                current.scoreIndex - 1,
                pageCounts.lastPage(current.scoreIndex - 1),
            )
            else -> null
        }
        ReaderLayout.HALF -> when {
            current.pagePart == 1 -> current.copy(pagePart = 0)
            current.pageIndex > 0 -> current.copy(pageIndex = current.pageIndex - 1, pagePart = 1)
            current.scoreIndex > 0 -> ReaderPosition(
                current.scoreIndex - 1,
                pageCounts.lastPage(current.scoreIndex - 1),
                1,
            )
            else -> null
        }
        ReaderLayout.TWO_PAGE -> {
            val start = spreadStart(current.pageIndex)
            when {
                start > 0 -> current.copy(pageIndex = (start - 2).coerceAtLeast(0), pagePart = 0)
                current.scoreIndex > 0 -> ReaderPosition(
                    current.scoreIndex - 1,
                    spreadStart(pageCounts.lastPage(current.scoreIndex - 1)),
                )
                else -> null
            }
        }
    }
}

internal data class AdjacentPages(val previous: PdfPageTarget?, val next: PdfPageTarget?)

/** The pages one turn away, across score boundaries. [side] picks the left or right page of a spread. */
internal fun adjacentPages(reader: ReaderUiState, layout: ReaderLayout, side: Int = 0): AdjacentPages {
    val step = if (layout == ReaderLayout.TWO_PAGE) 2 else 1
    val start = reader.pageIndex - reader.pageIndex % step
    val current = reader.toLoadedScore()
    fun scoreAt(offset: Int): LoadedScore? =
        reader.scoreIds.getOrNull(reader.scoreIndex + offset)?.let(reader::loadedScore)
    fun LoadedScore.page(index: Int): PdfPageTarget? =
        if (index in 0 until pageCount) {
            PdfPageTarget(file, index, annotations.pages[index].orEmpty(), annotations.crops[index])
        } else null
    return AdjacentPages(
        previous = if (start >= step) {
            current.page(start - step + side)
        } else {
            scoreAt(-1)?.let { score ->
                val last = score.pageCount - 1
                score.page(last - last % step + side)
            }
        },
        next = if (start + step < current.pageCount) {
            current.page(start + step + side)
        } else {
            scoreAt(1)?.page(side)
        },
    )
}

fun spreadPages(position: ReaderPosition, pageCount: Int): List<Int> {
    require(pageCount > 0) { "Page count must be positive" }
    require(position.pageIndex in 0 until pageCount) { "Reader page is invalid" }
    val first = spreadStart(position.pageIndex)
    return listOfNotNull(first, (first + 1).takeIf { it < pageCount })
}

private fun spreadStart(pageIndex: Int): Int = pageIndex - pageIndex % 2

private fun List<Int>.lastPage(index: Int): Int {
    val count = this[index]
    require(count > 0) { "Page count must be positive" }
    return count - 1
}

private fun validatePosition(position: ReaderPosition, pageCounts: List<Int>) {
    require(position.scoreIndex in pageCounts.indices) { "Reader score is invalid" }
    require(position.pageIndex in 0 until pageCounts[position.scoreIndex]) { "Reader page is invalid" }
    require(position.pagePart in 0..1) { "Reader page part is invalid" }
}
