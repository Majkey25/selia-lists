package cz.teply.sheetset.ui

import cz.teply.sheetset.data.Bookmark
import cz.teply.sheetset.data.Score
import cz.teply.sheetset.data.Setlist
import java.util.Locale

enum class LibrarySort { TITLE, IMPORTED, LAST_VIEWED }
enum class SetlistSort { TITLE, CREATED }
enum class SortDirection { ASCENDING, DESCENDING }

sealed interface LibraryResult {
    val score: Score

    val key: String
        get() = when (this) {
            is ScoreResult -> "score-${score.id}"
            is BookmarkResult -> "bookmark-${score.id.length}:${score.id}${bookmark.id}"
        }

    data class ScoreResult(override val score: Score) : LibraryResult

    data class BookmarkResult(
        override val score: Score,
        val bookmark: Bookmark,
    ) : LibraryResult
}

internal fun sortScores(
    scores: List<Score>,
    sort: LibrarySort,
    direction: SortDirection,
): List<Score> = scores.sortedWith(sort.comparator(direction))

internal fun Setlist.matchesQuery(query: String): Boolean {
    val needle = query.trim()
    return name.contains(needle, ignoreCase = true) || labels.any { it.contains(needle, ignoreCase = true) }
}

internal fun Score.matchesTitleOrLabel(needle: String): Boolean =
    title.contains(needle, ignoreCase = true) || labels.any { it.contains(needle, ignoreCase = true) }

internal fun queryScores(scores: List<Score>, query: String): List<LibraryResult> {
    val needle = query.trim()
    if (needle.isEmpty()) return scores.map(LibraryResult::ScoreResult)
    return buildList {
        for (score in scores) {
            if (score.matchesTitleOrLabel(needle)) add(LibraryResult.ScoreResult(score))
            for (bookmark in score.bookmarks) {
                if (bookmark.title.contains(needle, ignoreCase = true)) {
                    add(LibraryResult.BookmarkResult(score, bookmark))
                }
            }
        }
    }
}

fun sortSetlists(
    setlists: List<Setlist>,
    sort: SetlistSort,
    direction: SortDirection,
): List<Setlist> = setlists.sortedWith(sort.comparator(direction))

private fun LibrarySort.comparator(direction: SortDirection): Comparator<Score> {
    val comparator = when (this) {
        LibrarySort.TITLE -> compareBy { it.title.lowercase(Locale.ROOT) }
        LibrarySort.IMPORTED -> compareBy(Score::importedAtEpochMs)
        LibrarySort.LAST_VIEWED -> compareBy(Score::lastViewedAtEpochMs)
    }
    return if (direction == SortDirection.ASCENDING) comparator else comparator.reversed()
}

private fun SetlistSort.comparator(direction: SortDirection): Comparator<Setlist> {
    val comparator = when (this) {
        SetlistSort.TITLE -> compareBy { it.name.lowercase(Locale.ROOT) }
        SetlistSort.CREATED -> compareBy(Setlist::createdAtEpochMs)
    }
    return if (direction == SortDirection.ASCENDING) comparator else comparator.reversed()
}
