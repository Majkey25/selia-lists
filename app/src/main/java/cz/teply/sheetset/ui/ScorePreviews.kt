package cz.teply.sheetset.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cz.teply.sheetset.R
import cz.teply.sheetset.data.Score

@Composable
internal fun ScoreCover(
    score: Score,
    load: suspend (Score, Int, Boolean) -> Bitmap?,
    onPreview: (() -> Unit)?,
) {
    val cover by produceState<Bitmap?>(null, score.id, score.fileName) { value = load(score, 0, false) }
    val shape = MaterialTheme.shapes.extraSmall
    val action = if (onPreview == null) Modifier else {
        val label = stringResource(R.string.preview_score, score.title)
        Modifier.semantics { contentDescription = label }.clickable(role = Role.Button, onClick = onPreview)
    }
    Box(
        Modifier.padding(end = 14.dp).size(48.dp, 62.dp).then(action)
            .background(MaterialTheme.colorScheme.surface, shape)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape).padding(2.dp),
        contentAlignment = Alignment.Center,
    ) {
        val bitmap = cover
        if (bitmap == null) Icon(painterResource(R.drawable.ic_music_note_24), null)
        else Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
    }
}

@Composable
internal fun ScorePreviewPane(
    score: Score,
    modifier: Modifier,
    load: suspend (Score, Int, Boolean) -> Bitmap?,
    onOpen: (Int) -> Unit,
) {
    var page by rememberSaveable(score.id, score.pageCount, score.lastPageIndex) {
        mutableIntStateOf(score.lastPageIndex)
    }
    Column(
        modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(score.title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        val label = stringResource(R.string.open_score_page, score.title, page + 1)
        Box(
            Modifier.fillMaxWidth().weight(1f).clickable(role = Role.Button, onClickLabel = label) { onOpen(page) },
            contentAlignment = Alignment.Center,
        ) {
            key(score, page) {
                val bitmap by produceState<Bitmap?>(null) { value = load(score, page, true) }
                val image = bitmap
                if (image != null) {
                    Image(image.asImageBitmap(), label, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                } else {
                    Icon(painterResource(R.drawable.ic_pdf_24), label, Modifier.size(48.dp))
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            IconButton(enabled = page > 0, onClick = { page-- }) {
                Icon(painterResource(R.drawable.ic_chevron_left_24), stringResource(R.string.previous))
            }
            Text(stringResource(R.string.pdf_page, page + 1, score.pageCount), style = MaterialTheme.typography.labelLarge)
            IconButton(enabled = page < score.pageCount - 1, onClick = { page++ }) {
                Icon(painterResource(R.drawable.ic_chevron_right_24), stringResource(R.string.next))
            }
        }
    }
}

@Composable
internal fun SelectionOrder(
    scores: Map<String, Score>,
    selected: List<String>,
    modifier: Modifier,
    enabled: Boolean,
    move: (Int, Int) -> Unit,
    remove: (String) -> Unit,
) {
    val listState = rememberLazyListState()
    var movingId by rememberSaveable { mutableStateOf<String?>(null) }
    Column(modifier.background(MaterialTheme.colorScheme.surface).padding(16.dp)) {
        Text(stringResource(R.string.score_order), style = MaterialTheme.typography.titleLarge)
        if (selected.isEmpty()) {
            Text(stringResource(R.string.select_in_order), Modifier.padding(top = 16.dp))
        } else if (selected.size > 2) {
            Text(
                stringResource(R.string.move_score_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        LazyColumn(state = listState) {
            itemsIndexed(selected, key = { _, id -> id }) { index, id ->
                val title = scores[id]?.title ?: return@itemsIndexed
                Row(Modifier.fillMaxWidth().heightIn(min = 60.dp), verticalAlignment = Alignment.CenterVertically) {
                    val moveLabel = stringResource(R.string.move_score, title)
                    TextButton(
                        onClick = { movingId = id },
                        enabled = enabled && selected.size > 1,
                        modifier = Modifier.widthIn(min = 48.dp).semantics { contentDescription = moveLabel },
                        contentPadding = PaddingValues(4.dp),
                    ) {
                        Text("${index + 1}", style = MaterialTheme.typography.titleMedium)
                    }
                    Text(title, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    IconButton(enabled = enabled && index > 0, onClick = { move(index, index - 1) }) {
                        Icon(painterResource(R.drawable.ic_arrow_up_24), stringResource(R.string.move_up) + " · " + title)
                    }
                    IconButton(enabled = enabled && index < selected.lastIndex, onClick = { move(index, index + 1) }) {
                        Icon(painterResource(R.drawable.ic_arrow_down_24), stringResource(R.string.move_down) + " · " + title)
                    }
                    IconButton(enabled = enabled, onClick = { remove(id) }) {
                        Icon(painterResource(R.drawable.ic_close_24), stringResource(R.string.remove) + " · " + title)
                    }
                }
                HorizontalDivider()
            }
        }
    }
    val id = movingId ?: return
    val title = scores[id]?.title ?: return
    val from = selected.indexOf(id)
    if (from < 0 || !enabled || selected.size < 2) return
    ScorePositionDialog(
        title, from, selected.size,
        onDismiss = { movingId = null },
        onMove = { to ->
            movingId = null
            if (selected.getOrNull(from) == id && to in selected.indices) {
                move(from, to)
                listState.requestScrollToItem(to)
            }
        },
    )
}

@Composable
private fun ScorePositionDialog(title: String, from: Int, count: Int, onDismiss: () -> Unit, onMove: (Int) -> Unit) {
    var value by rememberSaveable { mutableStateOf("") }
    val target = value.toIntOrNull()?.takeIf { it in 1..count }?.minus(1)
    val valid = target != null && target != from
    val focus = remember { FocusRequester() }
    fun applyMove() {
        if (target != null && target != from) onMove(target)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.move_score, title), maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { if (it.length <= 9 && it.all(Char::isDigit)) value = it },
                label = { Text(stringResource(R.string.score_position, count)) },
                placeholder = { Text((from + 1).toString()) },
                isError = value.isNotEmpty() && target == null,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { applyMove() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
            LaunchedEffect(focus) { focus.requestFocus() }
        },
        confirmButton = {
            TextButton(onClick = ::applyMove, enabled = valid) { Text(stringResource(R.string.move_score_action)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
