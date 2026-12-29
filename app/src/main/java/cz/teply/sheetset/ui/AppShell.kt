@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package cz.teply.sheetset.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Button
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cz.teply.sheetset.R

enum class AppDestination { PDF, SETLISTS }

enum class WindowLayout {
    COMPACT,
    MEDIUM,
    EXPANDED;

    companion object {
        fun fromWidth(width: Dp): WindowLayout = when {
            width < 600.dp -> COMPACT
            width < 840.dp -> MEDIUM
            else -> EXPANDED
        }
    }
}

@Composable
fun SheetHeader(
    @StringRes title: Int,
    actionLabel: Int,
    actionDescription: Int,
    @DrawableRes actionIcon: Int,
    actionEnabled: Boolean = true,
    actionVisible: Boolean = true,
    onMenu: () -> Unit,
    onAction: () -> Unit,
) {
    val menuDescription = stringResource(R.string.menu)
    val resolvedActionDescription = stringResource(actionDescription)
    Surface(color = MaterialTheme.colorScheme.surface) {
        androidx.compose.foundation.layout.Column {
            Row(
                modifier = Modifier.fillMaxWidth()
                    .statusBarsPadding()
                    .sizeIn(minHeight = 64.dp)
                    .padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                        .semantics { contentDescription = menuDescription },
                    onClick = onMenu,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_menu_24),
                        contentDescription = null,
                        modifier = Modifier.size(24.dp),
                    )
                }
                Text(
                    stringResource(title),
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (actionVisible) Button(
                    enabled = actionEnabled,
                    modifier = Modifier.sizeIn(minHeight = 48.dp).semantics {
                        contentDescription = resolvedActionDescription
                    },
                    onClick = onAction,
                ) {
                    Icon(
                        painter = painterResource(actionIcon),
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                    )
                    Text(
                        text = stringResource(actionLabel),
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

@Composable
fun SheetNavigation(
    windowLayout: WindowLayout,
    destination: AppDestination,
    modifier: Modifier = Modifier,
    onDestination: (AppDestination) -> Unit,
) {
    val items = listOf(
        Triple(AppDestination.PDF, R.string.tab_pdf, R.drawable.ic_pdf_24),
        Triple(AppDestination.SETLISTS, R.string.tab_setlists, R.drawable.ic_setlist_24),
    )
    if (windowLayout == WindowLayout.COMPACT) {
        NavigationBar(modifier = modifier, containerColor = MaterialTheme.colorScheme.surface) {
            items.forEach { (item, label, icon) ->
                NavigationBarItem(
                    modifier = Modifier.semantics { role = Role.Tab },
                    selected = destination == item,
                    onClick = { onDestination(item) },
                    icon = { Icon(painterResource(icon), contentDescription = null) },
                    label = { Text(stringResource(label)) },
                )
            }
        }
    } else {
        val navigationDescription = stringResource(R.string.pdf_navigation)
        NavigationRail(
            modifier = modifier.fillMaxHeight().semantics {
                contentDescription = navigationDescription
            },
            containerColor = MaterialTheme.colorScheme.surface,
        ) {
            Spacer(Modifier.weight(1f))
            items.forEach { (item, label, icon) ->
                NavigationRailItem(
                    modifier = Modifier.semantics { role = Role.Tab },
                    selected = destination == item,
                    onClick = { onDestination(item) },
                    icon = { Icon(painterResource(icon), contentDescription = null) },
                    label = { Text(stringResource(label)) },
                    alwaysShowLabel = true,
                )
            }
            Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
fun ImportSourceSheet(
    onDismiss: () -> Unit,
    onFiles: () -> Unit,
    onScan: () -> Unit,
    onCamera: () -> Unit,
    onGallery: () -> Unit,
    seliaScan: Boolean,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        androidx.compose.foundation.layout.Column(Modifier.verticalScroll(rememberScrollState())) {
            Text(
                text = stringResource(R.string.add_score),
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                style = MaterialTheme.typography.headlineSmall,
            )
            ImportOptions(onFiles, onScan, onCamera, onGallery, seliaScan, onDismiss)
            Spacer(Modifier.navigationBarsPadding())
        }
    }
}

@Composable
internal fun ImportOptions(
    onFiles: () -> Unit,
    onScan: () -> Unit,
    onCamera: () -> Unit,
    onGallery: () -> Unit,
    seliaScan: Boolean,
    onDismiss: () -> Unit = {},
) {
    ImportOption(R.string.import_pdf, R.string.files_hint, R.drawable.ic_folder_open_24, onDismiss, onFiles)
    HorizontalDivider()
    ImportOption(
        if (seliaScan) R.string.scan_with_scanit else R.string.scan_document,
        R.string.scan_with_scanit_hint, R.drawable.ic_scan_document_24, onDismiss, onScan,
    )
    HorizontalDivider()
    ImportOption(R.string.take_photo, R.string.camera_hint, R.drawable.ic_camera_24, onDismiss, onCamera)
    HorizontalDivider()
    ImportOption(R.string.from_gallery, R.string.gallery_hint, R.drawable.ic_gallery_24, onDismiss, onGallery)
}

@Composable
private fun ImportOption(title: Int, hint: Int, @DrawableRes icon: Int, dismiss: () -> Unit, launch: () -> Unit) {
    ListItem(
        modifier = Modifier.clickable(role = Role.Button) {
            dismiss()
            launch()
        },
        headlineContent = { Text(stringResource(title)) },
        colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
        trailingContent = { Icon(painterResource(R.drawable.ic_chevron_right_24), null) },
        supportingContent = { Text(stringResource(hint)) },
        leadingContent = {
            Icon(painterResource(icon), null, tint = MaterialTheme.colorScheme.primary)
        },
    )
}
