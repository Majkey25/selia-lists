package cz.teply.sheetset.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cz.teply.sheetset.R
import cz.teply.sheetset.data.MAX_TITLE_LENGTH

internal data class SortOption<T>(val value: T, @StringRes val label: Int, @DrawableRes val icon: Int)

@Composable
internal fun <T> CatalogToolbar(
    options: List<SortOption<T>>,
    sort: T,
    direction: SortDirection,
    onSort: (T) -> Unit,
    onDirection: (SortDirection) -> Unit,
    @StringRes searchLabel: Int,
    searching: Boolean,
    onSearchingChange: (Boolean) -> Unit,
    query: String,
    onQuery: (String) -> Unit,
    onSelect: (() -> Unit)? = null,
) {
    var expanded by remember { mutableStateOf(false) }
    var focusOnOpen by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (searching) {
            val focus = remember { FocusRequester() }
            CatalogSearchField(query, onQuery, searchLabel, Modifier.weight(1f).focusRequester(focus))
            LaunchedEffect(Unit) {
                // Do not reopen the keyboard on return from the reader.
                if (focusOnOpen) focus.requestFocus()
                focusOnOpen = false
            }
            TextButton(onClick = { onSearchingChange(false) }) { Text(stringResource(R.string.cancel)) }
        } else {
            val sortName = stringResource(options.first { it.value == sort }.label)
            val sortDescription = stringResource(R.string.sort_state, sortName)
            Box(Modifier.weight(1f)) {
                Row(
                    Modifier.clickable(role = Role.Button) { expanded = true }
                        .semantics { contentDescription = sortDescription }
                        .heightIn(min = 48.dp).padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(painterResource(R.drawable.ic_sort_24), contentDescription = null)
                    Text(sortName, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    options.forEach { option ->
                        val active = option.value == sort
                        DropdownMenuItem(
                            modifier = Modifier.semantics { selected = active },
                            text = { Text(stringResource(option.label)) },
                            leadingIcon = { Icon(painterResource(option.icon), contentDescription = null) },
                            trailingIcon = {
                                if (active) Icon(painterResource(R.drawable.ic_done_24), contentDescription = null)
                            },
                            onClick = {
                                expanded = false
                                onSort(option.value)
                            },
                        )
                    }
                }
            }
            val ascending = direction == SortDirection.ASCENDING
            if (onSelect != null) {
                TextButton(onClick = onSelect) { Text(stringResource(R.string.select)) }
            }
            IconButton(
                onClick = { onDirection(if (ascending) SortDirection.DESCENDING else SortDirection.ASCENDING) },
            ) {
                Icon(
                    painterResource(if (ascending) R.drawable.ic_arrow_up_24 else R.drawable.ic_arrow_down_24),
                    contentDescription = stringResource(if (ascending) R.string.ascending else R.string.descending),
                )
            }
            IconButton(onClick = { focusOnOpen = true; onSearchingChange(true) }) {
                Icon(painterResource(R.drawable.ic_search_24), contentDescription = stringResource(searchLabel))
            }
        }
    }
}

@Composable
internal fun CatalogSearchField(
    query: String,
    onQuery: (String) -> Unit,
    @StringRes label: Int,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        modifier = modifier,
        value = query,
        onValueChange = { onQuery(it.take(MAX_TITLE_LENGTH)) },
        label = { Text(stringResource(label)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        leadingIcon = { Icon(painterResource(R.drawable.ic_search_24), contentDescription = null) },
        trailingIcon = if (query.isEmpty()) null else {
            {
                IconButton(onClick = { onQuery("") }) {
                    Icon(painterResource(R.drawable.ic_close_24), contentDescription = stringResource(R.string.clear_search))
                }
            }
        },
    )
}

@Composable
internal fun CatalogRow(
    @DrawableRes icon: Int,
    title: String,
    detail: String,
    labels: List<String>,
    expanded: Boolean,
    onOpen: () -> Unit,
    onMore: () -> Unit,
    onDismissMenu: () -> Unit,
    onRename: () -> Unit,
    onLabels: () -> Unit,
    onDelete: () -> Unit,
    onSelect: (() -> Unit)? = null,
    cover: (@Composable () -> Unit)? = null,
    previewed: Boolean = false,
    shortcut: @Composable () -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().then(
            if (previewed) Modifier.background(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.shapes.small)
                .semantics { selected = true } else Modifier,
        ).combinedClickable(
            onClick = onOpen,
            onLongClick = onSelect,
            onLongClickLabel = if (onSelect != null) stringResource(R.string.select) else null,
        ).padding(vertical = if (cover != null) 5.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (cover != null) {
            cover()
        } else {
            Icon(
                painterResource(icon),
                contentDescription = null,
                modifier = Modifier.padding(end = 16.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(
                (listOf(detail) + labels).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        shortcut()
        Box {
            IconButton(onClick = onMore) {
                Icon(painterResource(R.drawable.ic_more_vert_24), contentDescription = stringResource(R.string.more_options))
            }
            DropdownMenu(expanded = expanded, onDismissRequest = onDismissMenu) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.rename)) },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_edit_24), contentDescription = null) },
                    onClick = onRename,
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.labels)) },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_label_24), contentDescription = null) },
                    onClick = onLabels,
                )
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) },
                    leadingIcon = {
                        Icon(painterResource(R.drawable.ic_delete_24), contentDescription = null, tint = MaterialTheme.colorScheme.error)
                    },
                    onClick = onDelete,
                )
            }
        }
    }
    HorizontalDivider()
}
