package cz.teply.sheetset.ui

import android.graphics.Bitmap

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cz.teply.sheetset.R
import cz.teply.sheetset.data.MAX_LABEL_LENGTH
import cz.teply.sheetset.data.MAX_LABELS
import cz.teply.sheetset.data.MAX_TITLE_LENGTH
import cz.teply.sheetset.data.Score
import cz.teply.sheetset.data.SelectionRequest
import cz.teply.sheetset.data.Setlist
import java.util.UUID

private val scoreSortOptions = listOf(
    SortOption(LibrarySort.TITLE, R.string.sort_title, R.drawable.ic_alphabetical_24),
    SortOption(LibrarySort.IMPORTED, R.string.sort_imported, R.drawable.ic_download_24),
    SortOption(LibrarySort.LAST_VIEWED, R.string.sort_last_viewed, R.drawable.ic_clock_24),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    scores: List<Score>,
    onOpen: (Score, List<String>) -> Unit,
    onOpenBookmark: (Score, Int, List<String>) -> Unit,
    onRename: (String, String) -> Unit,
    onDelete: (String) -> Unit,
    onLabels: (String, List<String>) -> Unit,
    searching: Boolean,
    onSearchingChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    setlists: List<Setlist> = emptyList(),
    busy: Boolean = false,
    handleSelectionBack: Boolean = true,
    expanded: Boolean = false,
    preview: suspend (Score, Int, Boolean) -> Bitmap? = { _, _, _ -> null },
    selectionReceipts: List<String> = emptyList(),
    failedSelection: String? = null,
    onSelectionChange: (Boolean) -> Unit = {},
    onAddToSetlist: (String, List<String>, SelectionRequest) -> Unit = { _, _, _ -> },
    onCreateWithScores: (String, List<String>, SelectionRequest) -> Unit = { _, _, _ -> },
    emptyActions: @Composable () -> Unit = {},
) {
    var query by rememberSaveable { mutableStateOf("") }
    var bookmarkScoreId by rememberSaveable { mutableStateOf<String?>(null) }
    var menuScoreId by remember { mutableStateOf<String?>(null) }
    var renameScoreId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteScore by remember { mutableStateOf<Score?>(null) }
    var labelScoreId by rememberSaveable { mutableStateOf<String?>(null) }
    var sort by rememberSaveable { mutableStateOf(LibrarySort.IMPORTED) }
    var direction by rememberSaveable { mutableStateOf(SortDirection.ASCENDING) }
    val ordered = remember(scores, sort, direction) { sortScores(scores, sort, direction) }
    val visibleResults = remember(ordered, query) { queryScores(ordered, query) }
    val visibleScoreIds = remember(visibleResults) { visibleResults.map { it.score.id }.distinct() }
    val recent = remember(scores) {
        scores.maxByOrNull(Score::lastViewedAtEpochMs)?.takeIf { it.lastViewedAtEpochMs > 0 }
    }
    var selecting by rememberSaveable { mutableStateOf(false) }
    var destinationDraft by rememberSaveable { mutableStateOf<String?>(null) }
    var reviewOrder by rememberSaveable { mutableStateOf(false) }
    var pendingSave by rememberSaveable { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val selection = rememberScoreSelection(scores)
    fun cancelSelection() {
        pendingSave = null
        reviewOrder = false
        destinationDraft = null
        selecting = false
        selection.clear()
    }
    LaunchedEffect(selectionReceipts, pendingSave, selection.isEmpty()) {
        if (selection.isEmpty()) {
            destinationDraft = null
            reviewOrder = false
        }
        if (pendingSave in selectionReceipts) cancelSelection()
    }
    BackHandler(enabled = selecting && !searching && handleSelectionBack) { cancelSelection() }

    LaunchedEffect(searching) {
        if (!searching) query = ""
    }

    LaunchedEffect(selecting, scores.isEmpty()) {
        onSelectionChange(selecting && scores.isNotEmpty())
    }
    if (scores.isEmpty()) {
        FirstScore(expanded, modifier, emptyActions)
        return
    }
    var previewId by rememberSaveable { mutableStateOf<String?>(null) }
    val byId = remember(scores) { scores.associateBy(Score::id) }
    @Composable
    fun orderPane(modifier: Modifier) {
        SelectionOrder(
            byId, selection, modifier, enabled = !busy,
            move = { from, to ->
                if (from in selection.indices && to in selection.indices) selection.add(to, selection.removeAt(from))
            },
            remove = { selection.remove(it) },
        )
    }
    val previewScore = if (!expanded || selecting) null else {
        byId[previewId]?.takeIf { it.id in visibleScoreIds }
            ?: recent?.takeIf { it.id in visibleScoreIds }
            ?: visibleResults.firstOrNull()?.score
    }
    Row(modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).fillMaxSize()) {
            CatalogToolbar(
                options = scoreSortOptions,
                sort = sort,
                direction = direction,
                onSort = { sort = it },
                onDirection = { direction = it },
                searchLabel = R.string.search_pdfs,
                searching = searching,
                onSearchingChange = onSearchingChange,
                query = query,
                onQuery = { query = it },
                onSelect = if (selecting) null else ({ selecting = true }),
            )
            if (selecting) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    IconButton(enabled = !busy, onClick = ::cancelSelection) {
                        Icon(painterResource(R.drawable.ic_close_24), stringResource(R.string.cancel_selection))
                    }
                    if (!expanded) {
                        TextButton(enabled = selection.isNotEmpty() && !busy, onClick = { reviewOrder = true }) {
                            Text(stringResource(R.string.edit_order))
                        }
                    }
                    Button(
                        modifier = Modifier.weight(1f),
                        enabled = selection.isNotEmpty() && !busy,
                        onClick = { destinationDraft = UUID.randomUUID().toString() },
                    ) {
                        Text(stringResource(R.string.add_to_setlist_count, selection.size))
                    }
                }
            }
            if (visibleResults.isEmpty()) {
                AppEmptyState(R.string.no_search_results, R.string.score_search_hint)
            } else if (selecting) {
                val matches = remember(visibleResults) { visibleResults.map { it.score }.distinctBy(Score::id) }
                ScoreSelectionList(
                    matches, selection, Modifier.fillMaxSize().padding(horizontal = 20.dp),
                    state = listState, enabled = !busy,
                )
            } else {
                LazyColumn(state = listState, contentPadding = PaddingValues(horizontal = 20.dp)) {
                    if (!expanded && !searching && query.isEmpty() && recent != null) {
                        item(key = "resume") {
                            ListItem(
                                modifier = Modifier.clickable { onOpen(recent, visibleScoreIds) },
                                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                                leadingContent = { Icon(painterResource(R.drawable.ic_clock_24), null) },
                                headlineContent = {
                                    Text(stringResource(R.string.resume_score, recent.title), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                },
                                supportingContent = { Text(stringResource(R.string.pdf_page, recent.lastPageIndex + 1, recent.pageCount)) },
                                trailingContent = { Icon(painterResource(R.drawable.ic_arrow_forward_24), null) },
                            )
                        }
                    }
                    items(
                        visibleResults,
                        key = { it.key },
                    ) { result ->
                        when (result) {
                            is LibraryResult.ScoreResult -> {
                                val score = result.score
                                CatalogRow(
                                    icon = R.drawable.ic_music_note_24,
                                    cover = {
                                        ScoreCover(
                                            score, preview,
                                            onPreview = if (expanded) ({ previewId = score.id }) else null,
                                        )
                                    },
                                    previewed = score.id == previewScore?.id,
                                    onSelect = {
                                        selection.add(score.id)
                                        selecting = true
                                    },
                                    title = score.title,
                                    detail = if (score.lastPageIndex > 0) {
                                        stringResource(R.string.pdf_page, score.lastPageIndex + 1, score.pageCount)
                                    } else {
                                        pluralStringResource(R.plurals.page_count, score.pageCount, score.pageCount)
                                    },
                                    labels = score.labels,
                                    expanded = menuScoreId == score.id,
                                    onOpen = { onOpen(score, visibleScoreIds) },
                                    onMore = { menuScoreId = score.id },
                                    onDismissMenu = { menuScoreId = null },
                                    onRename = { menuScoreId = null; renameScoreId = score.id },
                                    onLabels = { menuScoreId = null; labelScoreId = score.id },
                                    onDelete = { menuScoreId = null; deleteScore = score },
                                ) {
                                    if (score.bookmarks.isNotEmpty()) {
                                        IconButton(onClick = { bookmarkScoreId = score.id }) {
                                            Icon(
                                                painterResource(R.drawable.ic_bookmark_24),
                                                contentDescription = stringResource(R.string.open_bookmarks, score.title),
                                            )
                                        }
                                    }
                                }
                            }
                            is LibraryResult.BookmarkResult -> {
                                BookmarkRow(result) {
                                    onOpenBookmark(result.score, result.bookmark.pageIndex, visibleScoreIds)
                                }
                                HorizontalDivider()
                            }
                        }
                    }
                }
            }
        }
        val side = Modifier.weight(1f).fillMaxSize()
        if (expanded && selecting) {
            orderPane(side)
        } else if (previewScore != null) {
            ScorePreviewPane(previewScore, side, preview) { page ->
                if (page == previewScore.lastPageIndex) onOpen(previewScore, visibleScoreIds)
                else onOpenBookmark(previewScore, page, visibleScoreIds)
            }
        }
    }
    if (reviewOrder && !expanded && selecting && selection.isNotEmpty()) {
        ModalBottomSheet(onDismissRequest = { reviewOrder = false }) {
            orderPane(Modifier.fillMaxWidth().weight(1f, fill = false))
            Button(
                enabled = !busy && selection.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                onClick = { reviewOrder = false; destinationDraft = UUID.randomUUID().toString() },
            ) {
                Text(stringResource(R.string.add_to_setlist))
            }
        }
    }
    val draft = destinationDraft
    if (draft != null && selection.isNotEmpty() && pendingSave !in selectionReceipts) key(draft) {
        val failed = pendingSave != null && pendingSave == failedSelection
        val dismiss = { destinationDraft = null; pendingSave = null }
        val claim = rememberSubmission(draft, busy, failed, selectionReceipts, ::cancelSelection)
        if (claim != null) {
            fun submit(destination: String, create: Boolean, save: (String, List<String>, SelectionRequest) -> Unit) {
                if (draft != destinationDraft || selection.isEmpty()) return
                val request = claim(if (create) "new:$destination" else "append:$destination", selection) ?: return
                pendingSave = request.id
                save(destination, selection.toList(), request)
            }
            SetlistDestinationDialog(
                setlists = setlists,
                selected = selection.toSet(),
                busy = busy,
                failed = failed,
                onDismiss = dismiss,
                onChoose = { submit(it.id, false, onAddToSetlist) },
                onCreate = { submit(it, true, onCreateWithScores) },
            )
        }
    }
    fun scoreById(id: String?) = if (id == null) null else scores.firstOrNull { it.id == id }
    scoreById(bookmarkScoreId)?.let { score ->
        BookmarkPicker(
            score = score,
            onOpen = { page ->
                bookmarkScoreId = null
                onOpenBookmark(score, page, visibleScoreIds)
            },
            onDismiss = { bookmarkScoreId = null },
        )
    }
    scoreById(renameScoreId)?.let { score ->
        NameDialog(
            title = stringResource(R.string.rename_score),
            label = stringResource(R.string.name),
            initialValue = score.title,
            onDismiss = { renameScoreId = null },
            onSave = { onRename(score.id, it); renameScoreId = null },
        )
    }
    deleteScore?.let { score ->
        ConfirmDeleteDialog(
            title = stringResource(R.string.delete_score),
            target = score.title,
            message = stringResource(R.string.delete_score_message),
            onDismiss = { deleteScore = null },
            onConfirm = { onDelete(score.id); deleteScore = null },
        )
    }
    scoreById(labelScoreId)?.let { score ->
        LabelsDialog(
            initialLabels = score.labels,
            onDismiss = { labelScoreId = null },
            onSave = { onLabels(score.id, it); labelScoreId = null },
        )
    }
}

@Composable
private fun BookmarkPicker(score: Score, onOpen: (Int) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(painterResource(R.drawable.ic_bookmark_24), contentDescription = null) },
        title = { Text(score.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            LazyColumn(Modifier.heightIn(max = 400.dp)) {
                items(score.bookmarks, key = { it.id }) { bookmark ->
                    ListItem(
                        modifier = Modifier.clickable { onOpen(bookmark.pageIndex) },
                        headlineContent = { Text(bookmark.title) },
                        supportingContent = { Text(stringResource(R.string.bookmark_page, bookmark.pageIndex + 1)) },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
private fun FirstScore(expanded: Boolean, modifier: Modifier, actions: @Composable () -> Unit) {
    val introduction: @Composable () -> Unit = {
        Icon(
            painterResource(R.drawable.ic_first_score), null,
            modifier = Modifier.size(if (expanded) 156.dp else 92.dp, if (expanded) 112.dp else 66.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Text(
            stringResource(R.string.no_pdfs),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            stringResource(R.string.import_hint),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val content = Modifier.widthIn(max = if (expanded) 900.dp else 480.dp).fillMaxWidth()
            .verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp)
        if (expanded) {
            Row(content, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(40.dp)) {
                Column(Modifier.weight(0.9f), verticalArrangement = Arrangement.spacedBy(12.dp)) { introduction() }
                Column(Modifier.weight(1.1f)) { actions() }
            }
        } else {
            Column(content, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                introduction()
                Column(Modifier.padding(top = 12.dp)) { actions() }
            }
        }
    }
}

@Composable
internal fun AppEmptyState(
    title: Int,
    message: Int,
    modifier: Modifier = Modifier,
    actions: @Composable () -> Unit = {},
) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier.widthIn(max = 480.dp).verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.Start,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val icon = when (title) {
                R.string.no_search_results -> R.drawable.ic_search_24
                R.string.no_setlists, R.string.no_scores_in_setlist -> R.drawable.ic_setlist_24
                else -> R.drawable.ic_pdf_24
            }
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(36.dp))
            Text(stringResource(title), style = MaterialTheme.typography.headlineSmall)
            Text(
                stringResource(message),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            actions()
        }
    }
}

@Composable
private fun BookmarkRow(result: LibraryResult.BookmarkResult, onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(painterResource(R.drawable.ic_bookmark_24), contentDescription = null, modifier = Modifier.width(28.dp))
        Column(Modifier.weight(1f)) {
            Text(result.bookmark.title, style = MaterialTheme.typography.titleMedium)
            Text(
                "${result.score.title} · " +
                    stringResource(R.string.bookmark_page, result.bookmark.pageIndex + 1),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun LabelsDialog(
    initialLabels: List<String>,
    onDismiss: () -> Unit,
    onSave: (List<String>) -> Unit,
) {
    var value by rememberSaveable(initialLabels) { mutableStateOf(initialLabels.joinToString(", ")) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.labels)) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it.take(MAX_LABELS * (MAX_LABEL_LENGTH + 2)) },
                label = { Text(stringResource(R.string.labels)) },
                supportingText = { Text(stringResource(R.string.labels_hint)) },
                singleLine = false,
                minLines = 2,
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(value.split(',')) }) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
internal fun NameDialog(
    title: String,
    label: String,
    initialValue: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
    busy: Boolean = false,
    failed: Boolean = false,
) {
    var value by rememberSaveable(initialValue) { mutableStateOf(initialValue) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it.take(MAX_TITLE_LENGTH) },
                enabled = !busy,
                isError = failed,
                supportingText = if (failed) ({ Text(stringResource(R.string.action_failed)) }) else null,
                label = { Text(label) },
                singleLine = true,
            )
        },
        confirmButton = {
            TextButton(enabled = !busy && value.isNotBlank(), onClick = { onSave(value) }) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
internal fun ConfirmDeleteDialog(
    title: String,
    target: String,
    message: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(target, style = MaterialTheme.typography.titleMedium)
                Text(message)
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}
