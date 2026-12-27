package cz.teply.sheetset

import android.net.Uri
import cz.teply.sheetset.data.LibraryCatalog
import cz.teply.sheetset.data.ReaderPositionUpdate
import cz.teply.sheetset.data.Score
import cz.teply.sheetset.pdf.DocumentAnnotations
import cz.teply.sheetset.settings.AppSettings
import java.io.File

/** A score the reader can show without touching storage. */
data class LoadedScore(
    val file: File,
    val pageCount: Int,
    val annotations: DocumentAnnotations,
)

data class ReaderUiState(
    val score: Score,
    val file: File,
    val scoreIds: List<String>,
    val scoreIndex: Int,
    val pageIndex: Int,
    val pagePart: Int = 0,
    val annotations: DocumentAnnotations,
    /** Neighbors in [scoreIds] by score ID. Their annotations stay as current as [annotations]. */
    val nearby: Map<String, LoadedScore> = emptyMap(),
)

internal fun ReaderUiState.toLoadedScore() = LoadedScore(file, score.pageCount, annotations)

/** The shown score or a neighbor that is already in memory. */
internal fun ReaderUiState.loadedScore(scoreId: String): LoadedScore? =
    if (scoreId == score.id) toLoadedScore() else nearby[scoreId]

internal fun ReaderUiState.neighborIds(): Set<String> =
    listOfNotNull(scoreIds.getOrNull(scoreIndex + 1), scoreIds.getOrNull(scoreIndex - 1))
        .filterTo(LinkedHashSet()) { it != score.id }

/** A turn needs only the current page count and, when crossing backwards, the previous one. */
internal fun ReaderUiState.pageCounts(catalog: LibraryCatalog): List<Int> = object : AbstractList<Int>() {
    override val size get() = scoreIds.size

    override fun get(index: Int): Int {
        val id = scoreIds[index]
        if (id == score.id) return score.pageCount
        return nearby[id]?.pageCount ?: catalog.scores.first { it.id == id }.pageCount
    }
}

/** Follows catalog edits made while reading. Deleting the shown score closes the reader. */
internal fun ReaderUiState.refreshed(catalog: LibraryCatalog): ReaderUiState? {
    val scores = catalog.scores.associateBy(Score::id)
    val current = scores[score.id] ?: return null
    return copy(
        score = current,
        scoreIds = scoreIds.filter(scores::containsKey),
        scoreIndex = scoreIds.subList(0, scoreIndex).count(scores::containsKey),
        nearby = nearby.filterKeys(scores::containsKey),
    )
}

data class LibraryUiState(
    val catalog: LibraryCatalog = LibraryCatalog(),
    val loading: Boolean = false,
    /** False until the first catalog read ends, so an unread library is not shown as an empty one. */
    val ready: Boolean = true,
    val error: Int? = null,
    val reader: ReaderUiState? = null,
    val settings: AppSettings = AppSettings(),
    val incomingPdfs: List<Uri> = emptyList(),
    val savedSelectionId: String? = null,
)

internal fun LibraryUiState.showReader(
    loaded: LoadedScore,
    scoreIds: List<String>,
    scoreIndex: Int,
    position: ReaderPositionUpdate,
): LibraryUiState {
    val (updated, score) = catalog.saveReaderPosition(position)
    val target = ReaderUiState(
        score = score,
        file = loaded.file,
        scoreIds = scoreIds,
        scoreIndex = scoreIndex,
        pageIndex = position.page,
        pagePart = position.part,
        annotations = loaded.annotations,
    )
    // Catalog edits refresh the active order. A new order or one held across an edit still needs filtering.
    val shown = if (scoreIds === reader?.scoreIds) target else requireNotNull(target.refreshed(updated))
    val neighborIds = shown.neighborIds()
    val nearby = reader?.let { it.nearby + (it.score.id to it.toLoadedScore()) }.orEmpty()
        .filterKeys { it in neighborIds }
    return copy(catalog = updated, reader = shown.copy(nearby = nearby))
}
