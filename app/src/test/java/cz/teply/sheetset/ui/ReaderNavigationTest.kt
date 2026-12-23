package cz.teply.sheetset.ui

import android.view.KeyEvent
import cz.teply.sheetset.LoadedScore
import cz.teply.sheetset.ReaderUiState
import cz.teply.sheetset.data.Score
import cz.teply.sheetset.pdf.DocumentAnnotations
import cz.teply.sheetset.pdf.PdfPageTarget
import cz.teply.sheetset.settings.ReaderLayout
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReaderNavigationTest {
    @Test
    fun `adjacent pages match the turn in every layout`() {
        val counts = listOf(3, 1, 5, 2)
        for (layout in ReaderLayout.entries) {
            for ((scoreIndex, count) in counts.withIndex()) {
                val pages = if (layout == ReaderLayout.TWO_PAGE) (0 until count step 2) else (0 until count)
                for (pageIndex in pages) {
                    val reader = reader(counts, scoreIndex, pageIndex)
                    // The last half turns to another page. The first half of a page follows the previous page.
                    val next = nextPosition(ReaderPosition(scoreIndex, pageIndex, layout.lastPart()), counts, layout)
                    val previous = previousPosition(ReaderPosition(scoreIndex, pageIndex), counts, layout)
                    val sides = if (layout == ReaderLayout.TWO_PAGE) listOf(0, 1) else listOf(0)
                    for (side in sides) {
                        val adjacent = adjacentPages(reader, layout, side)
                        val context = "$layout score=$scoreIndex page=$pageIndex side=$side"
                        assertEquals(context, next?.target(counts, side), adjacent.next)
                        assertEquals(context, previous?.target(counts, side), adjacent.previous)
                    }
                }
            }
        }
    }

    @Test
    fun `unloaded and repeated neighbors are resolved without storage`() {
        val reader = reader(listOf(1, 1), scoreIndex = 0, pageIndex = 0)
        assertNull(adjacentPages(reader.copy(nearby = emptyMap()), ReaderLayout.SINGLE).next)

        val repeated = reader.copy(scoreIds = listOf("score-0", "score-0"), nearby = emptyMap())
        assertEquals(PdfPageTarget(reader.file, 0), adjacentPages(repeated, ReaderLayout.SINGLE).next)
    }

    private fun ReaderLayout.lastPart() = if (this == ReaderLayout.HALF) 1 else 0

    private fun ReaderPosition.target(counts: List<Int>, side: Int): PdfPageTarget? =
        PdfPageTarget(File("score-$scoreIndex.pdf"), pageIndex + side).takeIf { it.pageIndex < counts[scoreIndex] }

    private fun reader(counts: List<Int>, scoreIndex: Int, pageIndex: Int): ReaderUiState {
        val scores = counts.mapIndexed { index, count -> Score("score-$index", "Score", "score-$index.pdf", count, 0) }
        val loaded = scores.associate { it.id to LoadedScore(File(it.fileName), it.pageCount, DocumentAnnotations()) }
        return ReaderUiState(
            score = scores[scoreIndex],
            file = File(scores[scoreIndex].fileName),
            scoreIds = scores.map(Score::id),
            scoreIndex = scoreIndex,
            pageIndex = pageIndex,
            annotations = DocumentAnnotations(),
            nearby = loaded - scores[scoreIndex].id,
        )
    }

    @Test
    fun `single pages cross score boundaries`() {
        val counts = listOf(2, 3)

        assertEquals(
            ReaderPosition(0, 1),
            nextPosition(ReaderPosition(0, 0), counts, ReaderLayout.SINGLE),
        )
        assertEquals(
            ReaderPosition(1, 0),
            nextPosition(ReaderPosition(0, 1), counts, ReaderLayout.SINGLE),
        )
        assertEquals(
            ReaderPosition(0, 1),
            previousPosition(ReaderPosition(1, 0), counts, ReaderLayout.SINGLE),
        )
        assertNull(previousPosition(ReaderPosition(0, 0), counts, ReaderLayout.SINGLE))
        assertNull(nextPosition(ReaderPosition(1, 2), counts, ReaderLayout.SINGLE))
    }

    @Test
    fun `half pages advance top bottom and score`() {
        val counts = listOf(2, 1)

        assertEquals(
            ReaderPosition(0, 0, 1),
            nextPosition(ReaderPosition(0, 0, 0), counts, ReaderLayout.HALF),
        )
        assertEquals(
            ReaderPosition(0, 1, 0),
            nextPosition(ReaderPosition(0, 0, 1), counts, ReaderLayout.HALF),
        )
        assertEquals(
            ReaderPosition(1, 0, 0),
            nextPosition(ReaderPosition(0, 1, 1), counts, ReaderLayout.HALF),
        )
        assertEquals(
            ReaderPosition(0, 1, 1),
            previousPosition(ReaderPosition(1, 0, 0), counts, ReaderLayout.HALF),
        )
    }

    @Test
    fun `two page spreads handle odd final page`() {
        val counts = listOf(5, 2)

        assertEquals(listOf(2, 3), spreadPages(ReaderPosition(0, 3), 5))
        assertEquals(listOf(4), spreadPages(ReaderPosition(0, 4), 5))
        assertEquals(
            ReaderPosition(0, 4),
            nextPosition(ReaderPosition(0, 2), counts, ReaderLayout.TWO_PAGE),
        )
        assertEquals(
            ReaderPosition(1, 0),
            nextPosition(ReaderPosition(0, 4), counts, ReaderLayout.TWO_PAGE),
        )
        assertEquals(
            ReaderPosition(0, 4),
            previousPosition(ReaderPosition(1, 0), counts, ReaderLayout.TWO_PAGE),
        )
    }

    @Test
    fun `duplicate score occurrences keep their index`() {
        val counts = listOf(2, 2, 2)

        assertEquals(
            ReaderPosition(1, 0),
            nextPosition(ReaderPosition(0, 1), counts, ReaderLayout.SINGLE),
        )
        assertEquals(
            ReaderPosition(2, 0),
            nextPosition(ReaderPosition(1, 1), counts, ReaderLayout.SINGLE),
        )
    }

    @Test
    fun `pedal keys use strict page direction allowlist`() {
        listOf(
            KeyEvent.KEYCODE_PAGE_UP,
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_SPACE,
        ).forEach { key -> assertEquals(PageDirection.PREVIOUS, pedalDirection(key, 0)) }
        listOf(
            KeyEvent.KEYCODE_PAGE_DOWN,
            KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER,
        ).forEach { key -> assertEquals(PageDirection.NEXT, pedalDirection(key, 0)) }
        assertNull(pedalDirection(KeyEvent.KEYCODE_VOLUME_UP, 0))
        assertNull(pedalDirection(KeyEvent.KEYCODE_MEDIA_PLAY, 0))
        assertNull(pedalDirection(KeyEvent.KEYCODE_PAGE_DOWN, 1))
    }

    @Test
    fun `two page layout falls back only on compact windows`() {
        assertEquals(
            ReaderLayout.SINGLE,
            effectiveReaderLayout(ReaderLayout.TWO_PAGE, supportsTwoPage = false),
        )
        assertEquals(
            ReaderLayout.TWO_PAGE,
            effectiveReaderLayout(ReaderLayout.TWO_PAGE, supportsTwoPage = true),
        )
        assertEquals(
            ReaderLayout.HALF,
            effectiveReaderLayout(ReaderLayout.HALF, supportsTwoPage = false),
        )
    }
}
