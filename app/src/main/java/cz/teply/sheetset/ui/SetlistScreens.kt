package cz.teply.sheetset.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import cz.teply.sheetset.R
import cz.teply.sheetset.data.Score
import cz.teply.sheetset.data.SelectionRequest
import cz.teply.sheetset.data.Setlist
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import java.util.UUID

private data class SetlistScoreEntry(val key: String, val scoreId: String)
private val SetlistRowHeight = 68.dp

internal fun targetIndexForDrag(
    origin: Int,
    distance: Float,
    rowHeight: Float,
    lastIndex: Int,
): Int {
    require(origin in 0..lastIndex) { "Invalid drag origin" }
    require(rowHeight > 0f) { "Row height must be positive" }
    return (origin + (distance / rowHeight).roundToInt()).coerceIn(0, lastIndex)
}

internal fun setlistOccurrenceKeys(scoreIds: List<String>): List<String> {
    val occurrences = mutableMapOf<String, Int>()
    return scoreIds.map { id ->
        val occurrence = occurrences.getOrDefault(id, 0)
        occurrences[id] = occurrence + 1
        "$id-$occurrence"
    }
}

internal fun setlistDragScale(dragging: Boolean): Float = if (dragging) 0.96f else 1f

private fun List<String>.toSetlistEntries(): List<SetlistScoreEntry> =
    zip(setlistOccurrenceKeys(this)) { id, key -> SetlistScoreEntry(key, id) }

private fun <T> List<T>.moved(fromIndex: Int, toIndex: Int): List<T> =
    toMutableList().apply { add(toIndex, removeAt(fromIndex)) }

private val setlistSortOptions = listOf(
    SortOption(SetlistSort.TITLE, R.string.sort_title, R.drawable.ic_alphabetical_24),
    SortOption(SetlistSort.CREATED, R.string.sort_created, R.drawable.ic_clock_24),
)

@Composable
fun SetlistsScreen(
    setlists: List<Setlist>,
    onOpen: (Setlist) -> Unit,
    onRename: (String, String) -> Unit,
    onDelete: (String) -> Unit,
    onLabels: (String, List<String>) -> Unit,
    modifier: Modifier = Modifier,
    handleSearchBack: Boolean = true,
) {
    var menuSetlistId by remember { mutableStateOf<String?>(null) }
    var renameSetlistId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteSetlist by remember { mutableStateOf<Setlist?>(null) }
    var labelSetlistId by rememberSaveable { mutableStateOf<String?>(null) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf(SetlistSort.CREATED) }
    var direction by rememberSaveable { mutableStateOf(SortDirection.ASCENDING) }
    BackHandler(enabled = searching && handleSearchBack) {
        searching = false
        query = ""
    }
    if (setlists.isEmpty()) {
        AppEmptyState(
            R.string.no_setlists,
            R.string.setlist_hint,
            modifier,
        )
        return
    }
    val ordered = remember(setlists, sort, direction) { sortSetlists(setlists, sort, direction) }
    val visibleSetlists = remember(ordered, query) {
        if (query.isBlank()) ordered else ordered.filter { it.matchesQuery(query) }
    }
    Column(modifier.fillMaxSize()) {
        CatalogToolbar(
            options = setlistSortOptions,
            sort = sort,
            direction = direction,
            onSort = { sort = it },
            onDirection = { direction = it },
            searchLabel = R.string.search_setlists,
            searching = searching,
            onSearchingChange = {
                searching = it
                if (!it) query = ""
            },
            query = query,
            onQuery = { query = it },
        )
        if (visibleSetlists.isEmpty()) {
            AppEmptyState(
                R.string.no_search_results,
                R.string.setlist_search_hint,
                Modifier.weight(1f),
            )
        } else {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 20.dp),
            ) {
                itemsIndexed(visibleSetlists, key = { _, setlist -> setlist.id }) { _, setlist ->
                    CatalogRow(
                        icon = R.drawable.ic_setlist_24,
                        title = setlist.name,
                        detail = pluralStringResource(R.plurals.score_count, setlist.scoreIds.size, setlist.scoreIds.size),
                        labels = setlist.labels,
                        expanded = menuSetlistId == setlist.id,
                        onOpen = { onOpen(setlist) },
                        onMore = { menuSetlistId = setlist.id },
                        onDismissMenu = { menuSetlistId = null },
                        onRename = { menuSetlistId = null; renameSetlistId = setlist.id },
                        onLabels = { menuSetlistId = null; labelSetlistId = setlist.id },
                        onDelete = { menuSetlistId = null; deleteSetlist = setlist },
                    )
                }
            }
        }
    }
    fun setlistById(id: String?) = if (id == null) null else setlists.firstOrNull { it.id == id }
    setlistById(renameSetlistId)?.let { setlist ->
        NameDialog(
            title = stringResource(R.string.rename_setlist),
            label = stringResource(R.string.setlist_name),
            initialValue = setlist.name,
            onDismiss = { renameSetlistId = null },
            onSave = { onRename(setlist.id, it); renameSetlistId = null },
        )
    }
    deleteSetlist?.let { setlist ->
        ConfirmDeleteDialog(
            title = stringResource(R.string.delete_setlist),
            target = setlist.name,
            message = stringResource(R.string.delete_setlist_message),
            onDismiss = { deleteSetlist = null },
            onConfirm = { onDelete(setlist.id); deleteSetlist = null },
        )
    }
    setlistById(labelSetlistId)?.let { setlist ->
        LabelsDialog(
            initialLabels = setlist.labels,
            onDismiss = { labelSetlistId = null },
            onSave = { onLabels(setlist.id, it); labelSetlistId = null },
        )
    }
}

@Composable
fun SetlistDetail(
    setlist: Setlist,
    scores: List<Score>,
    actions: SheetSetActions,
    busy: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    embedded: Boolean = false,
    handleEditingBack: Boolean = true,
    selectionReceipts: List<String> = emptyList(),
    failedSelection: String? = null,
) {
    var addDraft by rememberSaveable(setlist.id) { mutableStateOf<String?>(null) }
    var pendingAdd by rememberSaveable(setlist.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(selectionReceipts, pendingAdd) {
        if (pendingAdd in selectionReceipts) {
            addDraft = null
            pendingAdd = null
        }
    }
    var editing by rememberSaveable(setlist.id) { mutableStateOf(false) }
    val scoreById = remember(scores) { scores.associateBy(Score::id) }
    val displayedScores = remember(setlist.id, setlist.scoreIds) {
        setlist.scoreIds.toSetlistEntries().toMutableStateList()
    }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val maxAutoScroll = with(LocalDensity.current) { 28.dp.toPx() }
    var rowHeight by remember { mutableFloatStateOf(0f) }
    var draggedIndex by remember { mutableIntStateOf(-1) }
    var dragOrigin by remember { mutableIntStateOf(-1) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    var dragPointerY by remember { mutableFloatStateOf(0f) }
    var dragSource by remember { mutableStateOf<Setlist?>(null) }
    var draggedKey by remember { mutableStateOf<String?>(null) }
    var autoScrollJob by remember { mutableStateOf<Job?>(null) }
    var autoScrollDelta by remember { mutableFloatStateOf(0f) }
    val interactionEnabled = !busy

    fun requestReorder(fromIndex: Int, toIndex: Int) {
        if (!interactionEnabled || dragSource != null || fromIndex == toIndex) return
        val scoreIds = setlist.scoreIds.moved(fromIndex, toIndex)
        if (scoreIds == setlist.scoreIds) return
        actions.reorderScores(setlist, scoreIds)
    }

    fun updateDragPreview() {
        val source = dragSource ?: return
        if (source.id != setlist.id || source.scoreIds != setlist.scoreIds) return
        val target = targetIndexForDrag(
            origin = dragOrigin,
            distance = dragOffset,
            rowHeight = rowHeight,
            lastIndex = source.scoreIds.lastIndex,
        )
        val current = draggedIndex
        if (target == current) return
        displayedScores.add(target, displayedScores.removeAt(current))
        draggedIndex = target
    }

    fun stopAutoScroll() {
        autoScrollJob?.cancel()
        autoScrollJob = null
        autoScrollDelta = 0f
    }

    fun startAutoScroll(delta: Float, origin: Int) {
        if (delta == 0f) {
            stopAutoScroll()
            return
        }
        autoScrollDelta = delta
        if (autoScrollJob?.isActive == true) return
        autoScrollJob = scope.launch {
            while (isActive && dragOrigin == origin && autoScrollDelta != 0f) {
                val scrolled = listState.scrollBy(autoScrollDelta)
                if (scrolled == 0f || dragOrigin != origin) break
                dragOffset += scrolled
                updateDragPreview()
                delay(16)
            }
            autoScrollJob = null
            autoScrollDelta = 0f
        }
    }

    fun finishDrag(commit: Boolean) {
        stopAutoScroll()
        val source = dragSource ?: return
        val from = dragOrigin
        val to = draggedIndex
        val scoreIds = displayedScores.map(SetlistScoreEntry::scoreId)
        if (commit && interactionEnabled && source.id == setlist.id &&
            source.scoreIds == setlist.scoreIds && from != to && scoreIds != source.scoreIds
        ) {
            actions.reorderScores(source, scoreIds)
        }
        displayedScores.clear()
        displayedScores.addAll(setlist.scoreIds.toSetlistEntries())
        draggedIndex = -1
        dragOrigin = -1
        dragOffset = 0f
        dragPointerY = 0f
        dragSource = null
        draggedKey = null
    }

    LaunchedEffect(setlist.id, setlist.scoreIds, busy) {
        if (dragSource != null) finishDrag(commit = false)
    }

    fun exitEditing() {
        if (dragOrigin >= 0) finishDrag(commit = false)
        editing = false
    }

    val navigateBack = if (editing) ::exitEditing else onBack
    BackHandler(enabled = editing && handleEditingBack && addDraft == null, onBack = ::exitEditing)

    fun dragBy(amount: Float) {
        val currentIndex = dragOrigin.takeIf { it >= 0 } ?: return
        dragOffset += amount
        dragPointerY += amount
        updateDragPreview()
        val layout = listState.layoutInfo
        val top = dragPointerY - rowHeight / 2f
        val bottom = dragPointerY + rowHeight / 2f
        val overflow = when {
            top < layout.viewportStartOffset -> top - layout.viewportStartOffset
            bottom > layout.viewportEndOffset -> bottom - layout.viewportEndOffset
            else -> 0f
        }
        startAutoScroll(
            overflow.coerceIn(-maxAutoScroll, maxAutoScroll),
            currentIndex,
        )
    }
    val detail: @Composable (Modifier) -> Unit = { contentModifier ->
        Column(contentModifier.fillMaxSize()) {
            FlowRow(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Button(
                    enabled = editing || interactionEnabled,
                    shape = MaterialTheme.shapes.small,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    onClick = { if (editing) exitEditing() else addDraft = UUID.randomUUID().toString() },
                ) {
                    Icon(
                        painterResource(if (editing) R.drawable.ic_done_24 else R.drawable.ic_add_24),
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        stringResource(if (editing) R.string.done else R.string.add_pdfs),
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
                if (editing || setlist.scoreIds.isNotEmpty()) {
                    TextButton(
                        enabled = interactionEnabled,
                        onClick = { if (editing) addDraft = UUID.randomUUID().toString() else editing = true },
                    ) {
                        Icon(
                            painterResource(if (editing) R.drawable.ic_add_24 else R.drawable.ic_drag_handle_24),
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            stringResource(if (editing) R.string.add_pdfs else R.string.edit_order),
                            modifier = Modifier.padding(start = 6.dp),
                        )
                    }
                }
            }
            HorizontalDivider()
            if (setlist.scoreIds.isEmpty()) {
                AppEmptyState(
                    R.string.no_scores_in_setlist,
                    if (scores.isEmpty()) R.string.import_first else R.string.choose_pdfs,
                )
            } else {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    state = listState,
                    contentPadding = PaddingValues(horizontal = 20.dp),
                ) {
                    itemsIndexed(
                        displayedScores,
                        key = { _, entry -> entry.key },
                    ) { index, entry ->
                        scoreById[entry.scoreId]?.let { score ->
                            SetlistScoreRow(
                                setlist = setlist,
                                score = score,
                                dragKey = entry.key,
                                index = index,
                                editing = editing,
                                enabled = interactionEnabled && (draggedKey == null || entry.key == draggedKey),
                                dragging = entry.key == draggedKey,
                                dragOffset = if (entry.key == draggedKey) {
                                    dragOffset - (draggedIndex - dragOrigin) * rowHeight
                                } else {
                                    0f
                                },
                                actions = actions,
                                onDragStart = start@{
                                    val item = listState.layoutInfo.visibleItemsInfo
                                        .firstOrNull { it.key == entry.key } ?: return@start
                                    rowHeight = item.size.toFloat()
                                    dragSource = setlist
                                    draggedKey = entry.key
                                    draggedIndex = index
                                    dragOrigin = index
                                    dragOffset = 0f
                                    dragPointerY = item.offset + item.size / 2f
                                },
                                onDrag = { amount -> dragBy(amount) },
                                onDragEnd = { finishDrag(commit = true) },
                                onDragCancel = { finishDrag(commit = false) },
                                onMove = { target -> requestReorder(index, target) },
                            )
                            HorizontalDivider()
                        }
                    }
                }
            }
        }
    }
    if (embedded) {
        Column(modifier.fillMaxSize()) {
            SetlistHeader(setlist.name, navigateBack, statusBarPadding = false)
            HorizontalDivider()
            detail(Modifier.weight(1f))
        }
    } else {
        Scaffold(
            modifier = modifier,
            topBar = { SetlistHeader(setlist.name, navigateBack) },
        ) { padding ->
            detail(Modifier.padding(padding))
        }
    }
    val draft = addDraft
    if (draft != null && pendingAdd !in selectionReceipts) key(draft) {
        val failed = pendingAdd != null && pendingAdd == failedSelection
        val dismiss = { addDraft = null; pendingAdd = null }
        val claim = rememberSubmission(draft, busy, failed, selectionReceipts, dismiss)
        if (claim != null) {
            AddScoresDialog(
                scores = scores,
                existing = remember(setlist.scoreIds) { setlist.scoreIds.toSet() },
                busy = busy,
                failed = failed,
                onDismiss = dismiss,
                onAdd = { selected ->
                    if (draft != addDraft) return@AddScoresDialog
                    val request = claim(setlist.id, selected) ?: return@AddScoresDialog
                    pendingAdd = request.id
                    actions.appendSelection(setlist.id, selected, request)
                },
            )
        }
    }
}

@Composable
private fun SetlistHeader(
    title: String,
    onBack: () -> Unit,
    statusBarPadding: Boolean = true,
) {
    val back = stringResource(R.string.back)
    Surface(color = MaterialTheme.colorScheme.surface) {
        Row(
            Modifier.fillMaxWidth()
                .then(if (statusBarPadding) Modifier.statusBarsPadding() else Modifier)
                .height(68.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                modifier = Modifier.semantics { contentDescription = back },
                onClick = onBack,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_left_24),
                    contentDescription = null,
                )
            }
            Text(
                title,
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                style = MaterialTheme.typography.headlineSmall,
            )
        }
    }
}

@Composable
private fun SetlistScoreRow(
    setlist: Setlist,
    score: Score,
    dragKey: String,
    index: Int,
    editing: Boolean,
    enabled: Boolean,
    dragging: Boolean,
    dragOffset: Float,
    actions: SheetSetActions,
    onDragStart: () -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
    onMove: (Int) -> Unit,
) {
    val up = stringResource(R.string.move_up)
    val down = stringResource(R.string.move_down)
    val remove = stringResource(R.string.remove)
    val reorder = stringResource(R.string.reorder)
    val currentOnDragStart by rememberUpdatedState(onDragStart)
    val currentOnDrag by rememberUpdatedState(onDrag)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)
    val currentOnDragCancel by rememberUpdatedState(onDragCancel)
    val dragScale by animateFloatAsState(setlistDragScale(dragging), label = "setlist-drag-scale")
    val rowShape = MaterialTheme.shapes.small
    Row(
        Modifier.fillMaxWidth().height(SetlistRowHeight)
            .zIndex(if (dragging) 1f else 0f)
            .graphicsLayer {
                translationY = if (dragging) dragOffset else 0f
                shape = rowShape
                shadowElevation = if (dragging) 8.dp.toPx() else 0f
                scaleX = dragScale
                scaleY = dragScale
            }
            .then(
                if (dragging) Modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh, rowShape)
                else Modifier,
            )
            .clickable(enabled = !editing && enabled) { actions.openSetlistScore(setlist.id, index) }
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            (index + 1).toString().padStart(2, '0'),
            modifier = Modifier.width(40.dp),
            fontWeight = FontWeight.Bold,
        )
        Text(
            score.title,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (editing) {
            val accessibilityActions = buildList {
                if (enabled && !dragging && index > 0) add(CustomAccessibilityAction(up) {
                    onMove(index - 1)
                    true
                })
                if (enabled && !dragging && index < setlist.scoreIds.lastIndex) {
                    add(CustomAccessibilityAction(down) {
                        onMove(index + 1)
                        true
                    })
                }
            }
            Box(
                Modifier.size(48.dp).semantics {
                    contentDescription = reorder
                    role = Role.Button
                    customActions = accessibilityActions
                }.pointerInput(dragKey, enabled) {
                    if (enabled) {
                        detectDragGestures(
                            onDragStart = { currentOnDragStart() },
                            onDragEnd = { currentOnDragEnd() },
                            onDragCancel = { currentOnDragCancel() },
                        ) { change, amount ->
                            change.consume()
                            currentOnDrag(amount.y)
                        }
                    }
                },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_drag_handle_24),
                    contentDescription = null,
                )
            }
            IconButton(
                modifier = Modifier.semantics { contentDescription = remove },
                enabled = enabled && !dragging,
                onClick = { actions.removeScore(setlist, index) },
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_remove_24),
                    contentDescription = null,
                )
            }
        }
    }
}

@Composable
private fun AddScoresDialog(
    scores: List<Score>,
    existing: Set<String>,
    busy: Boolean,
    failed: Boolean,
    onDismiss: () -> Unit,
    onAdd: (List<String>) -> Unit,
) {
    val selected = rememberScoreSelection(scores)
    var query by rememberSaveable { mutableStateOf("") }
    val matches = remember(scores, query) {
        val needle = query.trim()
        if (needle.isEmpty()) scores else scores.filter { it.matchesTitleOrLabel(needle) }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(R.string.add_pdfs)) },
        text = {
            if (scores.isEmpty()) {
                Text(stringResource(R.string.import_first))
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (failed) Text(stringResource(R.string.action_failed), color = MaterialTheme.colorScheme.error)
                    CatalogSearchField(query, { query = it }, R.string.search_pdfs, Modifier.fillMaxWidth())
                    val repeated = selected.count { it in existing }
                    if (repeated > 0) Text(
                        stringResource(R.string.already_in_setlist, repeated),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (matches.isEmpty()) {
                        Text(stringResource(R.string.no_search_results))
                    } else {
                        ScoreSelectionList(matches, selected, Modifier.heightIn(max = 400.dp), enabled = !busy)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && selected.isNotEmpty(), onClick = { onAdd(selected.toList()) }) {
                Text(stringResource(R.string.add))
            }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
internal fun rememberScoreSelection(scores: List<Score>): SnapshotStateList<String> {
    val selected = rememberSaveable(
        saver = listSaver<SnapshotStateList<String>, String>(
            save = { it.toList() },
            restore = { it.toMutableStateList() },
        ),
    ) { mutableStateListOf<String>() }
    LaunchedEffect(scores) {
        if (selected.isNotEmpty()) selected.retainAll(scores.mapTo(hashSetOf(), Score::id))
    }
    return selected
}

@Composable
internal fun ScoreSelectionList(
    matches: List<Score>,
    selected: SnapshotStateList<String>,
    modifier: Modifier,
    state: LazyListState = rememberLazyListState(),
    enabled: Boolean = true,
) {
    val order = selected.withIndex().associate { it.value to it.index + 1 }
    LazyColumn(modifier, state = state) {
        items(matches, key = { "score-${it.id}" }) { score ->
            val position = order[score.id]
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
                    value = position != null,
                    enabled = enabled,
                    role = Role.Checkbox,
                    onValueChange = { checked ->
                        if (checked) {
                            if (score.id !in selected) selected.add(score.id)
                        } else selected.remove(score.id)
                    },
                ).padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Checkbox(checked = position != null, onCheckedChange = null)
                Column(Modifier.weight(1f)) {
                    Text(score.title, style = MaterialTheme.typography.titleMedium)
                    Text(
                        score.labels.joinToString(" · ").ifEmpty {
                            pluralStringResource(R.plurals.page_count, score.pageCount, score.pageCount)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (position != null) {
                    val order = stringResource(R.string.score_order)
                    Text(
                        position.toString(),
                        modifier = Modifier.semantics { stateDescription = "$order $position" },
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}

// A second tap can reach the same dialog before the busy state is drawn.
// The same draft, destination and ordered scores must identify the same write after a retry.
// Reopening a dismissed dialog creates a new draft, so a deliberate encore still works.
@Composable
internal fun rememberSubmission(
    draft: String,
    busy: Boolean,
    failed: Boolean,
    receipts: List<String>,
    onExpired: () -> Unit,
): ((String, List<String>) -> SelectionRequest?)? {
    // An empty history needs a saveable sentinel too, even after the process is recreated.
    val previous = rememberSaveable { receipts.lastOrNull().orEmpty() }.ifEmpty { null }
    if (!SelectionRequest.canVerify(previous, receipts)) {
        AlertDialog(
            onDismissRequest = onExpired,
            text = { Text(stringResource(R.string.selection_expired)) },
            confirmButton = { TextButton(onClick = onExpired) { Text(stringResource(R.string.close)) } },
        )
        return null
    }
    var submitted by remember { mutableStateOf(false) }
    LaunchedEffect(busy, failed, submitted) {
        if (!busy && failed) submitted = false
    }
    return { destination, ids ->
        if (busy || submitted) null else {
            submitted = true
            // Score IDs are restricted to letters, digits and hyphens.
            val key = "$draft:${ids.joinToString(",")}:$destination"
            SelectionRequest(UUID.nameUUIDFromBytes(key.toByteArray()).toString(), previous)
        }
    }
}

@Composable
internal fun SetlistDestinationDialog(
    setlists: List<Setlist>,
    selected: Set<String>,
    busy: Boolean,
    failed: Boolean,
    onDismiss: () -> Unit,
    onChoose: (Setlist) -> Unit,
    onCreate: (String) -> Unit,
) {
    var creating by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    if (creating || setlists.isEmpty()) {
        NameDialog(
            title = stringResource(R.string.new_setlist),
            label = stringResource(R.string.setlist_name),
            initialValue = "",
            onDismiss = { if (setlists.isEmpty()) onDismiss() else creating = false },
            onSave = onCreate,
            busy = busy,
            failed = failed,
        )
        return
    }
    val matches = remember(setlists, query) {
        sortSetlists(setlists, SetlistSort.TITLE, SortDirection.ASCENDING).filter { it.matchesQuery(query) }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(R.string.add_to_setlist)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (failed) Text(stringResource(R.string.action_failed), color = MaterialTheme.colorScheme.error)
                if (setlists.size > 5 || query.isNotEmpty()) {
                    CatalogSearchField(query, { query = it }, R.string.search_setlists, Modifier.fillMaxWidth())
                }
                if (matches.isEmpty()) Text(stringResource(R.string.no_search_results))
                LazyColumn(Modifier.heightIn(max = 400.dp)) {
                    items(matches, key = Setlist::id) { setlist ->
                        Row(
                            Modifier.fillMaxWidth().clickable(enabled = !busy, role = Role.Button) { onChoose(setlist) }
                                .heightIn(min = 56.dp).padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                                Text(setlist.name, style = MaterialTheme.typography.titleMedium)
                                val repeated = setlist.scoreIds.intersect(selected).size
                                if (repeated > 0) Text(
                                    stringResource(R.string.already_in_setlist, repeated),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                val count = setlist.scoreIds.size
                                Text(
                                    (listOf(pluralStringResource(R.plurals.score_count, count, count)) + setlist.labels)
                                        .joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(
                                stringResource(R.string.add),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = !busy, onClick = { creating = true }) { Text(stringResource(R.string.new_setlist)) } },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
