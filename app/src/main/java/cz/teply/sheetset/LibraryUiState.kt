package cz.teply.sheetset

import android.net.Uri
import cz.teply.sheetset.data.LibraryCatalog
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
)
